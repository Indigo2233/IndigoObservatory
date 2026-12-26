use serde_json::{Value, json};
use std::collections::{HashMap, HashSet};
use std::fs::{File, OpenOptions};
use std::io::{Read, Seek, SeekFrom, Write};
use std::path::Path;

const IOAI_MAGIC: &[u8; 4] = b"IOAI";
const IOAI_VERSION: u8 = 1;
const IOAI_HEADER_LEN: usize = 18;
const IOAI_ENTRY_LEN: usize = 30;
const HASH_PREFIX_LEN: usize = 8;

const ZIP_LFH_SIG: u32 = 0x0403_4b50;
const ZIP_CDH_SIG: u32 = 0x0201_4b50;
const ZIP_EOCD_SIG: u32 = 0x0605_4b50;
const ZIP_MAX_EOCD_SEARCH: u64 = 65_557;

const DEFAULT_MERGE_GAP_BYTES: u64 = 65_536;
const DEFAULT_MIN_REUSE_BYTES: u64 = 262_144;
const DEFAULT_MAX_RANGES: usize = 32;
const MAX_COALESCE_GAP_BYTES: u64 = 4 * 1024 * 1024;
const IO_BUFFER_LEN: usize = 65_536;

#[derive(Debug, Clone, PartialEq, Eq)]
struct RemoteIndexEntry {
    offset: u32,
    lfh_len: u16,
    comp_size: u32,
    crc32: u32,
    payload_hash: [u8; HASH_PREFIX_LEN],
    lfh_hash: [u8; HASH_PREFIX_LEN],
}

#[derive(Debug, Clone, PartialEq, Eq)]
struct RemoteIndex {
    apk_size: u64,
    entries: Vec<RemoteIndexEntry>,
}

#[derive(Debug, Clone)]
struct LocalEntryMeta {
    offset: u64,
    lfh_len: u64,
    comp_size: u32,
    crc32: u32,
    payload_hash: Option<[u8; HASH_PREFIX_LEN]>,
    lfh_hash: Option<[u8; HASH_PREFIX_LEN]>,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
struct CopySpan {
    dest_start: u64,
    dest_end: u64,
    src_start: u64,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
struct ByteRange {
    start: u64,
    end: u64,
}

#[derive(Debug, Clone)]
struct DeltaPlan {
    apk_size: u64,
    reused_bytes: u64,
    download_bytes: u64,
    matched_entries: usize,
    total_entries: usize,
    local_spans: Vec<CopySpan>,
    ranges: Vec<ByteRange>,
}

pub fn build_index(input: &Value) -> Result<Value, String> {
    let apk_path = require_str(input, "apkPath")?;
    let mut file =
        File::open(apk_path).map_err(|err| format!("failed to open APK '{apk_path}': {err}"))?;
    let apk_size = file
        .metadata()
        .map_err(|err| format!("failed to stat APK '{apk_path}': {err}"))?
        .len();
    if apk_size == 0 || apk_size >= u32::MAX as u64 {
        return Err(format!("unsupported APK size for IOAI v1: {apk_size}"));
    }

    let apk_sha256 = sha256_file(&mut file)?;
    let mut local_entries = parse_zip_entries(&mut file, apk_size)?;
    local_entries.sort_by_key(|entry| entry.offset);

    let mut index_entries = Vec::with_capacity(local_entries.len());
    let mut prev_end = 0u64;
    for entry in &local_entries {
        if entry.lfh_len < 30 || entry.lfh_len > u16::MAX as u64 {
            continue;
        }
        let Some(end) = entry
            .offset
            .checked_add(entry.lfh_len)
            .and_then(|v| v.checked_add(entry.comp_size as u64))
        else {
            return Err("ZIP entry offset overflow".to_string());
        };
        if end > apk_size || entry.offset < prev_end {
            return Err("ZIP entries overlap or exceed APK size".to_string());
        }
        let lfh_hash = hash_prefix_slice(&mut file, entry.offset, entry.lfh_len)?;
        let payload_hash = hash_prefix_slice(
            &mut file,
            entry.offset + entry.lfh_len,
            entry.comp_size as u64,
        )?;
        index_entries.push(RemoteIndexEntry {
            offset: u32::try_from(entry.offset)
                .map_err(|_| "entry offset exceeds u32".to_string())?,
            lfh_len: u16::try_from(entry.lfh_len)
                .map_err(|_| "entry LFH length exceeds u16".to_string())?,
            comp_size: entry.comp_size,
            crc32: entry.crc32,
            payload_hash,
            lfh_hash,
        });
        prev_end = end;
    }

    let remote_index = RemoteIndex {
        apk_size,
        entries: index_entries,
    };
    let raw = encode_index(&remote_index)?;
    let index_sha256 = hex_lower(&sha256_bytes(&raw));
    let index_base64 = base64_encode(&raw);

    Ok(json!({
        "apkSize": apk_size,
        "apkSha256": apk_sha256,
        "entryCount": remote_index.entries.len(),
        "indexSha256": index_sha256,
        "indexBase64": index_base64,
    }))
}

pub fn prepare(input: &Value) -> Result<Value, String> {
    let local_apk_path = require_str(input, "localApkPath")?;
    let index_base64 = require_str(input, "indexBase64")?;
    let expected_index_sha256 = input
        .get("indexSha256")
        .and_then(Value::as_str)
        .map(str::trim)
        .filter(|s| !s.is_empty());
    let merge_gap_bytes = input
        .get("mergeGapBytes")
        .and_then(Value::as_u64)
        .unwrap_or(DEFAULT_MERGE_GAP_BYTES);
    let min_reuse_bytes = input
        .get("minReuseBytes")
        .and_then(Value::as_u64)
        .unwrap_or(DEFAULT_MIN_REUSE_BYTES);
    let max_ranges = input
        .get("maxRanges")
        .and_then(Value::as_u64)
        .and_then(|v| usize::try_from(v).ok())
        .filter(|&v| v > 0)
        .unwrap_or(DEFAULT_MAX_RANGES);
    let apply_local_copies = input
        .get("applyLocalCopies")
        .and_then(Value::as_bool)
        .unwrap_or(false);
    let part_path = input.get("partPath").and_then(Value::as_str);

    let raw_index = base64_decode(index_base64)?;
    if let Some(expected) = expected_index_sha256 {
        let actual = hex_lower(&sha256_bytes(&raw_index));
        if !actual.eq_ignore_ascii_case(expected) {
            return Err("delta index SHA-256 mismatch".to_string());
        }
    }

    let remote_index = decode_index(&raw_index)?;

    let mut local_file = File::open(local_apk_path)
        .map_err(|err| format!("failed to open local APK '{local_apk_path}': {err}"))?;
    let local_size = local_file
        .metadata()
        .map_err(|err| format!("failed to stat local APK '{local_apk_path}': {err}"))?
        .len();
    let local_entries = parse_zip_entries(&mut local_file, local_size)?;

    let plan = plan_delta(
        &remote_index,
        &mut local_file,
        local_entries,
        merge_gap_bytes,
        max_ranges,
    )?;

    let reusable = plan.reused_bytes >= min_reuse_bytes;
    if apply_local_copies && reusable {
        let destination = part_path
            .ok_or_else(|| "partPath is required when applyLocalCopies is true".to_string())?;
        apply_copies(&mut local_file, Path::new(destination), &plan)?;
    }

    let ranges_json: Vec<Value> = plan
        .ranges
        .iter()
        .map(|range| json!({ "start": range.start, "end": range.end }))
        .collect();

    Ok(json!({
        "apkSize": plan.apk_size,
        "reusedBytes": plan.reused_bytes,
        "downloadBytes": plan.download_bytes,
        "matchedEntries": plan.matched_entries,
        "totalEntries": plan.total_entries,
        "reusable": reusable,
        "ranges": ranges_json,
    }))
}

fn plan_delta(
    remote: &RemoteIndex,
    local_file: &mut File,
    local_entries: Vec<LocalEntryMeta>,
    initial_merge_gap: u64,
    max_ranges: usize,
) -> Result<DeltaPlan, String> {
    let remote_keys: HashSet<(u32, u32)> = remote
        .entries
        .iter()
        .map(|entry| (entry.comp_size, entry.crc32))
        .collect();

    let mut buckets: HashMap<(u32, u32), Vec<LocalEntryMeta>> = HashMap::new();
    for entry in local_entries {
        let key = (entry.comp_size, entry.crc32);
        if remote_keys.contains(&key) {
            buckets.entry(key).or_default().push(entry);
        }
    }

    let mut raw_local_spans = Vec::with_capacity(remote.entries.len());
    let mut matched_entries = 0usize;

    for rem in &remote.entries {
        let key = (rem.comp_size, rem.crc32);
        let Some(candidates) = buckets.get_mut(&key) else {
            continue;
        };

        let mut payload_match_idx: Option<usize> = None;
        let mut full_match_idx: Option<usize> = None;

        for (idx, candidate) in candidates.iter_mut().enumerate() {
            let pay_hash = match candidate.payload_hash {
                Some(h) => h,
                None => {
                    let h = hash_prefix_slice(
                        local_file,
                        candidate.offset + candidate.lfh_len,
                        candidate.comp_size as u64,
                    )?;
                    candidate.payload_hash = Some(h);
                    h
                }
            };
            if pay_hash != rem.payload_hash {
                continue;
            }
            if payload_match_idx.is_none() {
                payload_match_idx = Some(idx);
            }

            if candidate.lfh_len == rem.lfh_len as u64 {
                let lfh_hash = match candidate.lfh_hash {
                    Some(h) => h,
                    None => {
                        let h = hash_prefix_slice(local_file, candidate.offset, candidate.lfh_len)?;
                        candidate.lfh_hash = Some(h);
                        h
                    }
                };
                if lfh_hash == rem.lfh_hash {
                    full_match_idx = Some(idx);
                    break;
                }
            }
        }

        if let Some(idx) = full_match_idx {
            let src = &candidates[idx];
            let len = rem.lfh_len as u64 + rem.comp_size as u64;
            if len > 0 {
                raw_local_spans.push(CopySpan {
                    dest_start: rem.offset as u64,
                    dest_end: rem.offset as u64 + len,
                    src_start: src.offset,
                });
                matched_entries += 1;
            }
        } else if let Some(idx) = payload_match_idx {
            let src = &candidates[idx];
            let len = rem.comp_size as u64;
            if len > 0 {
                let dest_start = rem.offset as u64 + rem.lfh_len as u64;
                raw_local_spans.push(CopySpan {
                    dest_start,
                    dest_end: dest_start + len,
                    src_start: src.offset + src.lfh_len,
                });
                matched_entries += 1;
            }
        }
    }

    let raw_gaps = complement_ranges(remote.apk_size, &raw_local_spans)?;

    let mut gap_limit = initial_merge_gap;
    let mut merged_ranges = coalesce_ranges(&raw_gaps, gap_limit);
    while merged_ranges.len() > max_ranges && gap_limit < MAX_COALESCE_GAP_BYTES {
        gap_limit = gap_limit
            .saturating_mul(2)
            .clamp(1024, MAX_COALESCE_GAP_BYTES);
        merged_ranges = coalesce_ranges(&raw_gaps, gap_limit);
    }

    let kept_local_spans = filter_spans_outside_ranges(&raw_local_spans, &merged_ranges)?;
    let reused_bytes: u64 = kept_local_spans
        .iter()
        .map(|s| s.dest_end - s.dest_start)
        .sum();
    let download_bytes: u64 = merged_ranges.iter().map(|r| r.end - r.start).sum();

    if reused_bytes + download_bytes != remote.apk_size {
        return Err(format!(
            "delta plan byte accounting mismatch: reused={reused_bytes}, download={download_bytes}, apkSize={}",
            remote.apk_size
        ));
    }

    Ok(DeltaPlan {
        apk_size: remote.apk_size,
        reused_bytes,
        download_bytes,
        matched_entries,
        total_entries: remote.entries.len(),
        local_spans: kept_local_spans,
        ranges: merged_ranges,
    })
}

fn complement_ranges(total_size: u64, spans: &[CopySpan]) -> Result<Vec<ByteRange>, String> {
    let mut gaps = Vec::new();
    let mut cursor = 0u64;
    for span in spans {
        if span.dest_start < cursor
            || span.dest_end > total_size
            || span.dest_end <= span.dest_start
        {
            return Err("invalid local copy span order".to_string());
        }
        if span.dest_start > cursor {
            gaps.push(ByteRange {
                start: cursor,
                end: span.dest_start,
            });
        }
        cursor = span.dest_end;
    }
    if cursor < total_size {
        gaps.push(ByteRange {
            start: cursor,
            end: total_size,
        });
    }
    Ok(gaps)
}

fn coalesce_ranges(gaps: &[ByteRange], merge_gap_bytes: u64) -> Vec<ByteRange> {
    let mut merged: Vec<ByteRange> = Vec::with_capacity(gaps.len());
    for &gap in gaps {
        if let Some(last) = merged.last_mut()
            && gap.start.saturating_sub(last.end) <= merge_gap_bytes
        {
            last.end = gap.end;
            continue;
        }
        merged.push(gap);
    }
    merged
}

fn filter_spans_outside_ranges(
    spans: &[CopySpan],
    ranges: &[ByteRange],
) -> Result<Vec<CopySpan>, String> {
    let mut kept = Vec::with_capacity(spans.len());
    let mut range_idx = 0usize;
    for &span in spans {
        while range_idx < ranges.len() && ranges[range_idx].end <= span.dest_start {
            range_idx += 1;
        }
        if range_idx < ranges.len() {
            let range = ranges[range_idx];
            if span.dest_start >= range.start && span.dest_end <= range.end {
                continue;
            }
            if span.dest_end > range.start && span.dest_start < range.end {
                return Err("local copy span partially overlaps coalesced remote range".to_string());
            }
        }
        kept.push(span);
    }
    Ok(kept)
}

fn apply_copies(local_file: &mut File, part_path: &Path, plan: &DeltaPlan) -> Result<(), String> {
    if let Some(parent) = part_path.parent() {
        std::fs::create_dir_all(parent)
            .map_err(|err| format!("failed to create part parent directory: {err}"))?;
    }
    let mut out = OpenOptions::new()
        .create(true)
        .write(true)
        .truncate(true)
        .open(part_path)
        .map_err(|err| format!("failed to create part file: {err}"))?;
    out.set_len(plan.apk_size)
        .map_err(|err| format!("failed to size part file to {} bytes: {err}", plan.apk_size))?;

    let mut buffer = vec![0u8; IO_BUFFER_LEN];
    for span in &plan.local_spans {
        let mut remaining = span.dest_end - span.dest_start;
        local_file
            .seek(SeekFrom::Start(span.src_start))
            .map_err(|err| format!("failed to seek local APK: {err}"))?;
        out.seek(SeekFrom::Start(span.dest_start))
            .map_err(|err| format!("failed to seek part file: {err}"))?;

        while remaining > 0 {
            let chunk_len = remaining.min(buffer.len() as u64) as usize;
            local_file
                .read_exact(&mut buffer[..chunk_len])
                .map_err(|err| format!("failed to read local APK bytes: {err}"))?;
            out.write_all(&buffer[..chunk_len])
                .map_err(|err| format!("failed to write part file bytes: {err}"))?;
            remaining -= chunk_len as u64;
        }
    }

    out.flush()
        .map_err(|err| format!("failed to flush part file: {err}"))?;
    Ok(())
}

fn encode_index(index: &RemoteIndex) -> Result<Vec<u8>, String> {
    let count =
        u32::try_from(index.entries.len()).map_err(|_| "entry count exceeds u32".to_string())?;
    let mut buf = Vec::with_capacity(IOAI_HEADER_LEN + index.entries.len() * IOAI_ENTRY_LEN);
    buf.extend_from_slice(IOAI_MAGIC);
    buf.push(IOAI_VERSION);
    buf.push(0u8);
    buf.extend_from_slice(&count.to_le_bytes());
    buf.extend_from_slice(&index.apk_size.to_le_bytes());
    for entry in &index.entries {
        buf.extend_from_slice(&entry.offset.to_le_bytes());
        buf.extend_from_slice(&entry.lfh_len.to_le_bytes());
        buf.extend_from_slice(&entry.comp_size.to_le_bytes());
        buf.extend_from_slice(&entry.crc32.to_le_bytes());
        buf.extend_from_slice(&entry.payload_hash);
        buf.extend_from_slice(&entry.lfh_hash);
    }
    Ok(buf)
}

fn decode_index(raw: &[u8]) -> Result<RemoteIndex, String> {
    if raw.len() < IOAI_HEADER_LEN {
        return Err("delta index is shorter than IOAI header".to_string());
    }
    if &raw[0..4] != IOAI_MAGIC {
        return Err("delta index magic mismatch".to_string());
    }
    if raw[4] != IOAI_VERSION {
        return Err(format!("unsupported delta index version: {}", raw[4]));
    }
    if raw[5] != 0 {
        return Err(format!("unsupported delta index flags: {}", raw[5]));
    }
    let entry_count = read_u32_le(raw, 6) as usize;
    let apk_size = read_u64_le(raw, 10);
    if apk_size == 0 || apk_size >= u32::MAX as u64 {
        return Err(format!("invalid delta index apkSize: {apk_size}"));
    }
    let expected_len = IOAI_HEADER_LEN
        .checked_add(
            entry_count
                .checked_mul(IOAI_ENTRY_LEN)
                .ok_or_else(|| "delta index entry count overflow".to_string())?,
        )
        .ok_or_else(|| "delta index length overflow".to_string())?;
    if raw.len() != expected_len {
        return Err(format!(
            "delta index byte length mismatch: expected {expected_len}, got {}",
            raw.len()
        ));
    }

    let mut entries = Vec::with_capacity(entry_count);
    let mut prev_end = 0u64;
    for i in 0..entry_count {
        let base = IOAI_HEADER_LEN + i * IOAI_ENTRY_LEN;
        let offset = read_u32_le(raw, base);
        let lfh_len = read_u16_le(raw, base + 4);
        let comp_size = read_u32_le(raw, base + 6);
        let crc32 = read_u32_le(raw, base + 10);
        let mut payload_hash = [0u8; HASH_PREFIX_LEN];
        payload_hash.copy_from_slice(&raw[base + 14..base + 22]);
        let mut lfh_hash = [0u8; HASH_PREFIX_LEN];
        lfh_hash.copy_from_slice(&raw[base + 22..base + 30]);

        if lfh_len < 30 {
            return Err("delta index contains invalid LFH length".to_string());
        }
        let end = (offset as u64)
            .checked_add(lfh_len as u64)
            .and_then(|v| v.checked_add(comp_size as u64))
            .ok_or_else(|| "delta index entry span overflow".to_string())?;
        if end > apk_size || (offset as u64) < prev_end {
            return Err(
                "delta index entries are unsorted, overlapping, or out of bounds".to_string(),
            );
        }
        prev_end = end;

        entries.push(RemoteIndexEntry {
            offset,
            lfh_len,
            comp_size,
            crc32,
            payload_hash,
            lfh_hash,
        });
    }

    Ok(RemoteIndex { apk_size, entries })
}

fn parse_zip_entries(file: &mut File, file_size: u64) -> Result<Vec<LocalEntryMeta>, String> {
    if file_size < 22 {
        return Err("file is too small to be a ZIP archive".to_string());
    }
    let tail_len = file_size.min(ZIP_MAX_EOCD_SEARCH) as usize;
    let tail_start = file_size - tail_len as u64;
    let mut tail = vec![0u8; tail_len];
    file.seek(SeekFrom::Start(tail_start))
        .map_err(|err| format!("failed to seek ZIP tail: {err}"))?;
    file.read_exact(&mut tail)
        .map_err(|err| format!("failed to read ZIP tail: {err}"))?;

    let mut eocd_pos: Option<usize> = None;
    let mut pos = tail_len.saturating_sub(22);
    loop {
        if read_u32_le(&tail, pos) == ZIP_EOCD_SIG {
            let comment_len = read_u16_le(&tail, pos + 20) as usize;
            if pos + 22 + comment_len == tail_len {
                eocd_pos = Some(pos);
                break;
            }
        }
        if pos == 0 {
            break;
        }
        pos -= 1;
    }

    let eocd_rel = eocd_pos.ok_or_else(|| "ZIP End of Central Directory not found".to_string())?;
    let eocd_file_offset = tail_start + eocd_rel as u64;

    let disk_number = read_u16_le(&tail, eocd_rel + 4);
    let cd_disk = read_u16_le(&tail, eocd_rel + 6);
    if disk_number != 0 || cd_disk != 0 {
        return Err("multi-disk ZIP archives are not supported".to_string());
    }

    let total_entries = read_u16_le(&tail, eocd_rel + 10);
    let cd_size = read_u32_le(&tail, eocd_rel + 12);
    let cd_offset = read_u32_le(&tail, eocd_rel + 16);
    if total_entries == u16::MAX || cd_size == u32::MAX || cd_offset == u32::MAX {
        return Err("ZIP64 archives are not supported".to_string());
    }

    let cd_end = (cd_offset as u64)
        .checked_add(cd_size as u64)
        .ok_or_else(|| "ZIP Central Directory offset overflow".to_string())?;
    if cd_end > eocd_file_offset {
        return Err("ZIP Central Directory exceeds EOCD offset".to_string());
    }

    let mut cd = vec![0u8; cd_size as usize];
    file.seek(SeekFrom::Start(cd_offset as u64))
        .map_err(|err| format!("failed to seek ZIP Central Directory: {err}"))?;
    file.read_exact(&mut cd)
        .map_err(|err| format!("failed to read ZIP Central Directory: {err}"))?;

    let mut entries = Vec::with_capacity(total_entries as usize);
    let mut cursor = 0usize;
    let mut lfh_header = [0u8; 30];

    for _ in 0..total_entries {
        if cursor + 46 > cd.len() {
            return Err("truncated ZIP Central Directory entry".to_string());
        }
        if read_u32_le(&cd, cursor) != ZIP_CDH_SIG {
            return Err("invalid ZIP Central Directory signature".to_string());
        }
        let crc32 = read_u32_le(&cd, cursor + 16);
        let comp_size = read_u32_le(&cd, cursor + 20);
        let uncomp_size = read_u32_le(&cd, cursor + 24);
        let name_len = read_u16_le(&cd, cursor + 28) as usize;
        let extra_len = read_u16_le(&cd, cursor + 30) as usize;
        let comment_len = read_u16_le(&cd, cursor + 32) as usize;
        let local_header_offset = read_u32_le(&cd, cursor + 42);

        if comp_size == u32::MAX || uncomp_size == u32::MAX || local_header_offset == u32::MAX {
            return Err("ZIP64 entry is not supported".to_string());
        }

        let record_len = 46 + name_len + extra_len + comment_len;
        if cursor + record_len > cd.len() {
            return Err("truncated ZIP Central Directory variable fields".to_string());
        }
        cursor += record_len;

        let offset = local_header_offset as u64;
        if offset + 30 > file_size {
            return Err("ZIP Local File Header exceeds file bounds".to_string());
        }
        file.seek(SeekFrom::Start(offset))
            .map_err(|err| format!("failed to seek ZIP Local File Header: {err}"))?;
        file.read_exact(&mut lfh_header)
            .map_err(|err| format!("failed to read ZIP Local File Header: {err}"))?;
        if read_u32_le(&lfh_header, 0) != ZIP_LFH_SIG {
            return Err("invalid ZIP Local File Header signature".to_string());
        }
        let lfh_name_len = read_u16_le(&lfh_header, 26) as u64;
        let lfh_extra_len = read_u16_le(&lfh_header, 28) as u64;
        let lfh_len = 30 + lfh_name_len + lfh_extra_len;
        let entry_end = offset
            .checked_add(lfh_len)
            .and_then(|v| v.checked_add(comp_size as u64))
            .ok_or_else(|| "ZIP entry span overflow".to_string())?;
        if entry_end > file_size {
            return Err("ZIP entry data exceeds file bounds".to_string());
        }

        entries.push(LocalEntryMeta {
            offset,
            lfh_len,
            comp_size,
            crc32,
            payload_hash: None,
            lfh_hash: None,
        });
    }

    Ok(entries)
}

fn hash_prefix_slice(
    file: &mut File,
    offset: u64,
    length: u64,
) -> Result<[u8; HASH_PREFIX_LEN], String> {
    file.seek(SeekFrom::Start(offset))
        .map_err(|err| format!("failed to seek for hash: {err}"))?;
    let mut hasher = Sha256::new();
    let mut buffer = [0u8; IO_BUFFER_LEN];
    let mut remaining = length;
    while remaining > 0 {
        let chunk = remaining.min(buffer.len() as u64) as usize;
        file.read_exact(&mut buffer[..chunk])
            .map_err(|err| format!("failed to read bytes for hash: {err}"))?;
        hasher.update(&buffer[..chunk]);
        remaining -= chunk as u64;
    }
    let full = hasher.finalize();
    let mut prefix = [0u8; HASH_PREFIX_LEN];
    prefix.copy_from_slice(&full[..HASH_PREFIX_LEN]);
    Ok(prefix)
}

fn sha256_file(file: &mut File) -> Result<String, String> {
    file.seek(SeekFrom::Start(0))
        .map_err(|err| format!("failed to seek file for SHA-256: {err}"))?;
    let mut hasher = Sha256::new();
    let mut buffer = [0u8; IO_BUFFER_LEN];
    loop {
        let read = file
            .read(&mut buffer)
            .map_err(|err| format!("failed to read file for SHA-256: {err}"))?;
        if read == 0 {
            break;
        }
        hasher.update(&buffer[..read]);
    }
    Ok(hex_lower(&hasher.finalize()))
}

fn require_str<'a>(input: &'a Value, key: &str) -> Result<&'a str, String> {
    input
        .get(key)
        .and_then(Value::as_str)
        .filter(|value| !value.is_empty())
        .ok_or_else(|| format!("missing required string field '{key}'"))
}

fn read_u16_le(bytes: &[u8], offset: usize) -> u16 {
    u16::from_le_bytes([bytes[offset], bytes[offset + 1]])
}

fn read_u32_le(bytes: &[u8], offset: usize) -> u32 {
    u32::from_le_bytes([
        bytes[offset],
        bytes[offset + 1],
        bytes[offset + 2],
        bytes[offset + 3],
    ])
}

fn read_u64_le(bytes: &[u8], offset: usize) -> u64 {
    u64::from_le_bytes([
        bytes[offset],
        bytes[offset + 1],
        bytes[offset + 2],
        bytes[offset + 3],
        bytes[offset + 4],
        bytes[offset + 5],
        bytes[offset + 6],
        bytes[offset + 7],
    ])
}

fn hex_lower(bytes: &[u8]) -> String {
    const HEX: &[u8; 16] = b"0123456789abcdef";
    let mut out = String::with_capacity(bytes.len() * 2);
    for &byte in bytes {
        out.push(HEX[(byte >> 4) as usize] as char);
        out.push(HEX[(byte & 0x0f) as usize] as char);
    }
    out
}

fn base64_encode(input: &[u8]) -> String {
    const TABLE: &[u8; 64] = b"ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/";
    let mut out = String::with_capacity(input.len().div_ceil(3) * 4);
    let mut i = 0;
    while i < input.len() {
        let b0 = input[i];
        let b1 = if i + 1 < input.len() { input[i + 1] } else { 0 };
        let b2 = if i + 2 < input.len() { input[i + 2] } else { 0 };
        out.push(TABLE[(b0 >> 2) as usize] as char);
        out.push(TABLE[(((b0 & 0x03) << 4) | (b1 >> 4)) as usize] as char);
        if i + 1 < input.len() {
            out.push(TABLE[(((b1 & 0x0f) << 2) | (b2 >> 6)) as usize] as char);
        } else {
            out.push('=');
        }
        if i + 2 < input.len() {
            out.push(TABLE[(b2 & 0x3f) as usize] as char);
        } else {
            out.push('=');
        }
        i += 3;
    }
    out
}

fn base64_decode(input: &str) -> Result<Vec<u8>, String> {
    let cleaned: Vec<u8> = input.bytes().filter(|b| !b.is_ascii_whitespace()).collect();
    if !cleaned.len().is_multiple_of(4) {
        return Err("invalid base64 length".to_string());
    }
    let mut out = Vec::with_capacity((cleaned.len() / 4) * 3);
    for chunk in cleaned.chunks_exact(4) {
        let v0 = b64_val(chunk[0])?;
        let v1 = b64_val(chunk[1])?;
        let pad2 = chunk[2] == b'=';
        let pad3 = chunk[3] == b'=';
        if pad2 && !pad3 {
            return Err("invalid base64 padding".to_string());
        }
        let v2 = if pad2 { 0 } else { b64_val(chunk[2])? };
        let v3 = if pad3 { 0 } else { b64_val(chunk[3])? };

        out.push((v0 << 2) | (v1 >> 4));
        if !pad2 {
            out.push((v1 << 4) | (v2 >> 2));
        }
        if !pad3 {
            out.push((v2 << 6) | v3);
        }
    }
    Ok(out)
}

fn b64_val(byte: u8) -> Result<u8, String> {
    match byte {
        b'A'..=b'Z' => Ok(byte - b'A'),
        b'a'..=b'z' => Ok(byte - b'a' + 26),
        b'0'..=b'9' => Ok(byte - b'0' + 52),
        b'+' => Ok(62),
        b'/' => Ok(63),
        _ => Err(format!("invalid base64 character: 0x{byte:02x}")),
    }
}

/// Pure-Rust FIPS 180-4 SHA-256 implementation (no external crate required).
struct Sha256 {
    state: [u32; 8],
    buffer: [u8; 64],
    buffer_len: usize,
    total_len: u64,
}

impl Sha256 {
    const K: [u32; 64] = [
        0x428a_2f98,
        0x7137_4491,
        0xb5c0_fbcf,
        0xe9b5_dba5,
        0x3956_c25b,
        0x59f1_11f1,
        0x923f_82a4,
        0xab1c_5ed5,
        0xd807_aa98,
        0x1283_5b01,
        0x2431_85be,
        0x550c_7dc3,
        0x72be_5d74,
        0x80de_b1fe,
        0x9bdc_06a7,
        0xc19b_f174,
        0xe49b_69c1,
        0xefbe_4786,
        0x0fc1_9dc6,
        0x240c_a1cc,
        0x2de9_2c6f,
        0x4a74_84aa,
        0x5cb0_a9dc,
        0x76f9_88da,
        0x983e_5152,
        0xa831_c66d,
        0xb003_27c8,
        0xbf59_7fc7,
        0xc6e0_0bf3,
        0xd5a7_9147,
        0x06ca_6351,
        0x1429_2967,
        0x27b7_0a85,
        0x2e1b_2138,
        0x4d2c_6dfc,
        0x5338_0d13,
        0x650a_7354,
        0x766a_0abb,
        0x81c2_c92e,
        0x9272_2c85,
        0xa2bf_e8a1,
        0xa81a_664b,
        0xc24b_8b70,
        0xc76c_51a3,
        0xd192_e819,
        0xd699_0624,
        0xf40e_3585,
        0x106a_a070,
        0x19a4_c116,
        0x1e37_6c08,
        0x2748_774c,
        0x34b0_bcb5,
        0x391c_0cb3,
        0x4ed8_aa4a,
        0x5b9c_ca4f,
        0x682e_6ff3,
        0x748f_82ee,
        0x78a5_636f,
        0x84c8_7814,
        0x8cc7_0208,
        0x90be_fffa,
        0xa450_6ceb,
        0xbef9_a3f7,
        0xc671_78f2,
    ];

    fn new() -> Self {
        Self {
            state: [
                0x6a09_e667,
                0xbb67_ae85,
                0x3c6e_f372,
                0xa54f_f53a,
                0x510e_527f,
                0x9b05_688c,
                0x1f83_d9ab,
                0x5be0_cd19,
            ],
            buffer: [0u8; 64],
            buffer_len: 0,
            total_len: 0,
        }
    }

    fn update(&mut self, mut data: &[u8]) {
        self.total_len = self.total_len.wrapping_add(data.len() as u64);
        if self.buffer_len > 0 {
            let take = (64 - self.buffer_len).min(data.len());
            self.buffer[self.buffer_len..self.buffer_len + take].copy_from_slice(&data[..take]);
            self.buffer_len += take;
            data = &data[take..];
            if self.buffer_len == 64 {
                let block = self.buffer;
                self.compress(&block);
                self.buffer_len = 0;
            }
        }
        while data.len() >= 64 {
            let mut block = [0u8; 64];
            block.copy_from_slice(&data[..64]);
            self.compress(&block);
            data = &data[64..];
        }
        if !data.is_empty() {
            self.buffer[..data.len()].copy_from_slice(data);
            self.buffer_len = data.len();
        }
    }

    fn finalize(mut self) -> [u8; 32] {
        let total_bits = self.total_len.wrapping_mul(8);
        self.update(&[0x80]);
        if self.buffer_len > 56 {
            let pad = 64 - self.buffer_len;
            self.update(&vec![0u8; pad]);
        }
        let pad_zeros = 56 - self.buffer_len;
        if pad_zeros > 0 {
            self.update(&vec![0u8; pad_zeros]);
        }
        self.update(&total_bits.to_be_bytes());

        let mut out = [0u8; 32];
        for (i, word) in self.state.iter().enumerate() {
            out[i * 4..i * 4 + 4].copy_from_slice(&word.to_be_bytes());
        }
        out
    }

    fn compress(&mut self, block: &[u8; 64]) {
        let mut w = [0u32; 64];
        for i in 0..16 {
            w[i] = u32::from_be_bytes([
                block[i * 4],
                block[i * 4 + 1],
                block[i * 4 + 2],
                block[i * 4 + 3],
            ]);
        }
        for i in 16..64 {
            let s0 = w[i - 15].rotate_right(7) ^ w[i - 15].rotate_right(18) ^ (w[i - 15] >> 3);
            let s1 = w[i - 2].rotate_right(17) ^ w[i - 2].rotate_right(19) ^ (w[i - 2] >> 10);
            w[i] = w[i - 16]
                .wrapping_add(s0)
                .wrapping_add(w[i - 7])
                .wrapping_add(s1);
        }

        let [mut a, mut b, mut c, mut d, mut e, mut f, mut g, mut h] = self.state;
        for (k, word) in Self::K.iter().zip(w.iter()) {
            let s1 = e.rotate_right(6) ^ e.rotate_right(11) ^ e.rotate_right(25);
            let ch = (e & f) ^ ((!e) & g);
            let temp1 = h
                .wrapping_add(s1)
                .wrapping_add(ch)
                .wrapping_add(*k)
                .wrapping_add(*word);
            let s0 = a.rotate_right(2) ^ a.rotate_right(13) ^ a.rotate_right(22);
            let maj = (a & b) ^ (a & c) ^ (b & c);
            let temp2 = s0.wrapping_add(maj);

            h = g;
            g = f;
            f = e;
            e = d.wrapping_add(temp1);
            d = c;
            c = b;
            b = a;
            a = temp1.wrapping_add(temp2);
        }

        self.state[0] = self.state[0].wrapping_add(a);
        self.state[1] = self.state[1].wrapping_add(b);
        self.state[2] = self.state[2].wrapping_add(c);
        self.state[3] = self.state[3].wrapping_add(d);
        self.state[4] = self.state[4].wrapping_add(e);
        self.state[5] = self.state[5].wrapping_add(f);
        self.state[6] = self.state[6].wrapping_add(g);
        self.state[7] = self.state[7].wrapping_add(h);
    }
}

fn sha256_bytes(data: &[u8]) -> [u8; 32] {
    let mut hasher = Sha256::new();
    hasher.update(data);
    hasher.finalize()
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::time::{SystemTime, UNIX_EPOCH};

    fn crc32(bytes: &[u8]) -> u32 {
        let mut crc = 0xffff_ffffu32;
        for &byte in bytes {
            crc ^= byte as u32;
            for _ in 0..8 {
                let mask = (crc & 1).wrapping_neg();
                crc = (crc >> 1) ^ (0xedb8_8320 & mask);
            }
        }
        !crc
    }

    fn build_synthetic_apk(entries: &[(&str, &[u8], &[u8])], signing_block: &[u8]) -> Vec<u8> {
        let mut out = Vec::new();
        let mut cd = Vec::new();
        for (name, payload, extra) in entries {
            let name_bytes = name.as_bytes();
            let offset = out.len() as u32;
            let crc = crc32(payload);
            let comp_size = payload.len() as u32;

            out.extend_from_slice(&ZIP_LFH_SIG.to_le_bytes());
            out.extend_from_slice(&20u16.to_le_bytes());
            out.extend_from_slice(&0u16.to_le_bytes());
            out.extend_from_slice(&0u16.to_le_bytes());
            out.extend_from_slice(&0u16.to_le_bytes());
            out.extend_from_slice(&0u16.to_le_bytes());
            out.extend_from_slice(&crc.to_le_bytes());
            out.extend_from_slice(&comp_size.to_le_bytes());
            out.extend_from_slice(&comp_size.to_le_bytes());
            out.extend_from_slice(&(name_bytes.len() as u16).to_le_bytes());
            out.extend_from_slice(&(extra.len() as u16).to_le_bytes());
            out.extend_from_slice(name_bytes);
            out.extend_from_slice(extra);
            out.extend_from_slice(payload);

            cd.extend_from_slice(&ZIP_CDH_SIG.to_le_bytes());
            cd.extend_from_slice(&20u16.to_le_bytes());
            cd.extend_from_slice(&20u16.to_le_bytes());
            cd.extend_from_slice(&0u16.to_le_bytes());
            cd.extend_from_slice(&0u16.to_le_bytes());
            cd.extend_from_slice(&0u16.to_le_bytes());
            cd.extend_from_slice(&0u16.to_le_bytes());
            cd.extend_from_slice(&crc.to_le_bytes());
            cd.extend_from_slice(&comp_size.to_le_bytes());
            cd.extend_from_slice(&comp_size.to_le_bytes());
            cd.extend_from_slice(&(name_bytes.len() as u16).to_le_bytes());
            cd.extend_from_slice(&0u16.to_le_bytes());
            cd.extend_from_slice(&0u16.to_le_bytes());
            cd.extend_from_slice(&0u16.to_le_bytes());
            cd.extend_from_slice(&0u16.to_le_bytes());
            cd.extend_from_slice(&0u32.to_le_bytes());
            cd.extend_from_slice(&offset.to_le_bytes());
            cd.extend_from_slice(name_bytes);
        }

        out.extend_from_slice(signing_block);

        let cd_offset = out.len() as u32;
        let cd_size = cd.len() as u32;
        out.extend_from_slice(&cd);

        out.extend_from_slice(&ZIP_EOCD_SIG.to_le_bytes());
        out.extend_from_slice(&0u16.to_le_bytes());
        out.extend_from_slice(&0u16.to_le_bytes());
        out.extend_from_slice(&(entries.len() as u16).to_le_bytes());
        out.extend_from_slice(&(entries.len() as u16).to_le_bytes());
        out.extend_from_slice(&cd_size.to_le_bytes());
        out.extend_from_slice(&cd_offset.to_le_bytes());
        out.extend_from_slice(&0u16.to_le_bytes());
        out
    }

    fn temp_dir(label: &str) -> std::path::PathBuf {
        let nanos = SystemTime::now()
            .duration_since(UNIX_EPOCH)
            .unwrap()
            .as_nanos();
        let dir = std::env::temp_dir().join(format!("indigo-apk-delta-{label}-{nanos}"));
        std::fs::create_dir_all(&dir).unwrap();
        dir
    }

    #[test]
    fn sha256_matches_fips_vectors() {
        assert_eq!(
            hex_lower(&sha256_bytes(b"")),
            "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855"
        );
        assert_eq!(
            hex_lower(&sha256_bytes(b"abc")),
            "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"
        );
        assert_eq!(
            hex_lower(&sha256_bytes(
                b"abcdbcdecdefdefgefghfghighijhijkijkljklmklmnlmnomnopnopq"
            )),
            "248d6a61d20638b8e5c026930c3e6039a33ce45964ff2167f6ecedd419db06c1"
        );
    }

    #[test]
    fn base64_round_trips() {
        for sample in [b"".as_slice(), b"a", b"ab", b"abc", b"Indigo Observatory!"] {
            let encoded = base64_encode(sample);
            let decoded = base64_decode(&encoded).unwrap();
            assert_eq!(decoded, sample);
        }
    }

    #[test]
    fn delta_reconstructs_new_apk_byte_for_byte_including_lfh_extra_change() {
        let dir = temp_dir("reconstruct");
        let old_path = dir.join("old.apk");
        let new_path = dir.join("new.apk");
        let part_path = dir.join("new.apk.part");

        let lib_static: Vec<u8> = (0..400_000).map(|i| ((i * 37) % 251) as u8).collect();
        let stellarium: Vec<u8> = (0..300_000).map(|i| ((i * 17 + 9) % 251) as u8).collect();
        let old_dex: Vec<u8> = (0..120_000).map(|i| (i % 199) as u8).collect();
        let new_dex: Vec<u8> = (0..135_000).map(|i| ((i + 5) % 199) as u8).collect();

        let old_bytes = build_synthetic_apk(
            &[
                ("classes.dex", &old_dex, b""),
                ("lib/arm64-v8a/libtoupcam.so", &lib_static, b""),
                ("assets/stellarium/data.bin", &stellarium, b"\x00\x00"),
            ],
            b"APK_SIG_BLOCK_V2_OLD_0123456789ABCDEF",
        );
        let new_bytes = build_synthetic_apk(
            &[
                ("classes.dex", &new_dex, b""),
                ("lib/arm64-v8a/libtoupcam.so", &lib_static, b""),
                (
                    "assets/stellarium/data.bin",
                    &stellarium,
                    b"\x00\x00\x00\x00",
                ),
            ],
            b"APK_SIG_BLOCK_V2_NEW_FEDCBA9876543210",
        );
        std::fs::write(&old_path, &old_bytes).unwrap();
        std::fs::write(&new_path, &new_bytes).unwrap();

        let idx = build_index(&json!({ "apkPath": new_path.to_str().unwrap() })).unwrap();
        let prep = prepare(&json!({
            "localApkPath": old_path.to_str().unwrap(),
            "partPath": part_path.to_str().unwrap(),
            "indexBase64": idx["indexBase64"].as_str().unwrap(),
            "indexSha256": idx["indexSha256"].as_str().unwrap(),
            "mergeGapBytes": 4096,
            "minReuseBytes": 100_000,
            "applyLocalCopies": true,
        }))
        .unwrap();

        assert_eq!(prep["reusable"].as_bool(), Some(true));
        assert_eq!(prep["matchedEntries"].as_u64(), Some(2));
        let reused = prep["reusedBytes"].as_u64().unwrap();
        let download = prep["downloadBytes"].as_u64().unwrap();
        assert_eq!(reused + download, new_bytes.len() as u64);
        assert!(
            reused >= 700_000,
            "expected >= 700000 reused bytes, got {reused}"
        );
        assert!(
            download < 150_000,
            "expected < 150000 download bytes, got {download}"
        );

        let mut out = OpenOptions::new()
            .read(true)
            .write(true)
            .open(&part_path)
            .unwrap();
        for range in prep["ranges"].as_array().unwrap() {
            let start = range["start"].as_u64().unwrap() as usize;
            let end = range["end"].as_u64().unwrap() as usize;
            out.seek(SeekFrom::Start(start as u64)).unwrap();
            out.write_all(&new_bytes[start..end]).unwrap();
        }
        out.flush().unwrap();

        let assembled = std::fs::read(&part_path).unwrap();
        assert_eq!(assembled, new_bytes);
        assert_eq!(
            hex_lower(&sha256_bytes(&assembled)),
            idx["apkSha256"].as_str().unwrap()
        );

        let _ = std::fs::remove_dir_all(&dir);
    }

    #[test]
    fn coalescing_caps_range_count_and_preserves_byte_accounting() {
        let dir = temp_dir("coalesce");
        let old_path = dir.join("old.apk");
        let new_path = dir.join("new.apk");
        let part_path = dir.join("new.apk.part");

        let mut old_entries: Vec<(String, Vec<u8>)> = Vec::new();
        let mut new_entries: Vec<(String, Vec<u8>)> = Vec::new();
        old_entries.push(("big.so".to_string(), vec![0x5Au8; 400_000]));
        new_entries.push(("big.so".to_string(), vec![0x5Au8; 400_000]));
        for i in 0..20 {
            old_entries.push((
                format!("changed_{i}.bin"),
                vec![(i as u8).wrapping_add(1); 2000],
            ));
            new_entries.push((
                format!("changed_{i}.bin"),
                vec![(i as u8).wrapping_add(99); 2000],
            ));
            old_entries.push((
                format!("same_{i}.bin"),
                vec![(i as u8).wrapping_add(50); 2000],
            ));
            new_entries.push((
                format!("same_{i}.bin"),
                vec![(i as u8).wrapping_add(50); 2000],
            ));
        }

        let old_refs: Vec<(&str, &[u8], &[u8])> = old_entries
            .iter()
            .map(|(n, d)| (n.as_str(), d.as_slice(), b"".as_slice()))
            .collect();
        let new_refs: Vec<(&str, &[u8], &[u8])> = new_entries
            .iter()
            .map(|(n, d)| (n.as_str(), d.as_slice(), b"".as_slice()))
            .collect();

        let old_bytes = build_synthetic_apk(&old_refs, b"SIG_OLD");
        let new_bytes = build_synthetic_apk(&new_refs, b"SIG_NEW");
        std::fs::write(&old_path, &old_bytes).unwrap();
        std::fs::write(&new_path, &new_bytes).unwrap();

        let idx = build_index(&json!({ "apkPath": new_path.to_str().unwrap() })).unwrap();
        let prep = prepare(&json!({
            "localApkPath": old_path.to_str().unwrap(),
            "partPath": part_path.to_str().unwrap(),
            "indexBase64": idx["indexBase64"].as_str().unwrap(),
            "indexSha256": idx["indexSha256"].as_str().unwrap(),
            "mergeGapBytes": 1024,
            "maxRanges": 4,
            "minReuseBytes": 100_000,
            "applyLocalCopies": true,
        }))
        .unwrap();

        let ranges = prep["ranges"].as_array().unwrap();
        assert!(
            ranges.len() <= 4,
            "expected <= 4 ranges, got {}",
            ranges.len()
        );

        let mut out = OpenOptions::new()
            .read(true)
            .write(true)
            .open(&part_path)
            .unwrap();
        for range in ranges {
            let start = range["start"].as_u64().unwrap() as usize;
            let end = range["end"].as_u64().unwrap() as usize;
            out.seek(SeekFrom::Start(start as u64)).unwrap();
            out.write_all(&new_bytes[start..end]).unwrap();
        }
        out.flush().unwrap();
        assert_eq!(std::fs::read(&part_path).unwrap(), new_bytes);

        let _ = std::fs::remove_dir_all(&dir);
    }

    #[test]
    fn rejects_corrupted_index_checksum() {
        let dir = temp_dir("badhash");
        let old_path = dir.join("old.apk");
        let old_bytes = build_synthetic_apk(&[("a.bin", b"hello", b"")], b"");
        std::fs::write(&old_path, &old_bytes).unwrap();

        let idx = build_index(&json!({ "apkPath": old_path.to_str().unwrap() })).unwrap();
        let err = prepare(&json!({
            "localApkPath": old_path.to_str().unwrap(),
            "indexBase64": idx["indexBase64"].as_str().unwrap(),
            "indexSha256": "0".repeat(64),
        }))
        .unwrap_err();
        assert!(err.contains("SHA-256"), "unexpected error: {err}");

        let _ = std::fs::remove_dir_all(&dir);
    }
}
