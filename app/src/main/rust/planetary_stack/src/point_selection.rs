use std::cmp::Ordering;
use std::collections::BinaryHeap;

#[derive(Clone, Copy, Debug)]
pub(crate) struct AlignmentPoint {
    pub x: f64,
    pub y: f64,
    pub radius: usize,
}

#[derive(Clone, Copy, Debug)]
struct Candidate {
    score: f64,
    priority: u64,
}

impl Candidate {
    fn frame(self) -> i64 {
        i64::from(self.priority as u32)
    }

    fn better_than(self, other: Self) -> bool {
        self.score
            .total_cmp(&other.score)
            .then_with(|| other.priority.cmp(&self.priority))
            .is_gt()
    }
}

impl PartialEq for Candidate {
    fn eq(&self, other: &Self) -> bool {
        self.score.to_bits() == other.score.to_bits() && self.priority == other.priority
    }
}

impl Eq for Candidate {}

impl PartialOrd for Candidate {
    fn partial_cmp(&self, other: &Self) -> Option<Ordering> {
        Some(self.cmp(other))
    }
}

impl Ord for Candidate {
    fn cmp(&self, other: &Self) -> Ordering {
        if self.better_than(*other) {
            Ordering::Less
        } else if other.better_than(*self) {
            Ordering::Greater
        } else {
            Ordering::Equal
        }
    }
}

pub(crate) struct SelectionSession {
    pub(crate) width: usize,
    pub(crate) height: usize,
    pixels: usize,
    points: Vec<AlignmentPoint>,
    keep: usize,
    heaps: Vec<BinaryHeap<Candidate>>,
    finalized_entries: Option<Vec<(u32, u16)>>,
    finalized_frames: Option<Vec<i64>>,
}

impl SelectionSession {
    pub(crate) fn new(
        width: usize,
        height: usize,
        points: Vec<AlignmentPoint>,
        keep: usize,
    ) -> Option<Self> {
        let pixels = width.checked_mul(height)?;
        if width < 12
            || height < 12
            || points.is_empty()
            || keep == 0
            || points.iter().any(|point| {
                !point.x.is_finite()
                    || !point.y.is_finite()
                    || point.x < 0.0
                    || point.y < 0.0
                    || point.x >= width as f64
                    || point.y >= height as f64
                    || point.radius == 0
                    || point.radius > width.min(height) / 2
            })
        {
            return None;
        }
        let initial_capacity = keep.min(256);
        Some(Self {
            width,
            height,
            pixels,
            heaps: (0..points.len())
                .map(|_| BinaryHeap::with_capacity(initial_capacity))
                .collect(),
            points,
            keep,
            finalized_entries: None,
            finalized_frames: None,
        })
    }

    pub(crate) fn measure_and_add(
        &mut self,
        frame: &[f32],
        frame_index: i64,
        quality_rank: u16,
        global_dx: f64,
        global_dy: f64,
        mut cancelled: impl FnMut() -> bool,
    ) -> Result<(), String> {
        if self.finalized_entries.is_some() {
            return Err("point selection is already finalized".to_string());
        }
        if frame.len() < self.pixels {
            return Err("truncated point-selection frame".to_string());
        }
        if frame_index < 0
            || frame_index > i64::from(u32::MAX)
            || !global_dx.is_finite()
            || !global_dy.is_finite()
        {
            return Err("non-finite point-selection shift".to_string());
        }
        let priority = (u64::from(u16::MAX - quality_rank) << 32) | frame_index as u64;
        for (index, point) in self.points.iter().enumerate() {
            if cancelled() {
                return Err("cancelled".to_string());
            }
            let score = self.measure_point(frame, *point, global_dx, global_dy)?;
            let candidate = Candidate { score, priority };
            let heap = &mut self.heaps[index];
            if heap.len() < self.keep {
                heap.push(candidate);
            } else if let Some(worst) = heap.peek() {
                if candidate.better_than(*worst) {
                    heap.pop();
                    heap.push(candidate);
                }
            }
        }
        Ok(())
    }

    fn measure_point(
        &self,
        frame: &[f32],
        point: AlignmentPoint,
        global_dx: f64,
        global_dy: f64,
    ) -> Result<f64, String> {
        let radius = point.radius as isize;
        let cx = point.x.round() as isize;
        let cy = point.y.round() as isize;
        let mut total = 0.0;
        let mut samples = 0_u32;
        for y in (cy - radius).max(1)..(cy + radius).min(self.height as isize - 1) {
            for x in (cx - radius).max(1)..(cx + radius).min(self.width as isize - 1) {
                if (x - cx).rem_euclid(2) != 0 || (y - cy).rem_euclid(2) != 0 {
                    continue;
                }
                let mut sample = |sx: isize, sy: isize| {
                    sample_bilinear(
                        frame,
                        self.width,
                        self.height,
                        sx as f64 + global_dx,
                        sy as f64 + global_dy,
                    )
                };
                let center = smooth(&mut sample, x, y);
                let left = smooth(&mut sample, x - 1, y);
                let right = smooth(&mut sample, x + 1, y);
                let top = smooth(&mut sample, x, y - 1);
                let bottom = smooth(&mut sample, x, y + 1);
                if !center.is_finite()
                    || !left.is_finite()
                    || !right.is_finite()
                    || !top.is_finite()
                    || !bottom.is_finite()
                {
                    continue;
                }
                let gx = (right - left) * 0.5;
                let gy = (bottom - top) * 0.5;
                total += gx * gx + gy * gy;
                samples += 1;
            }
        }
        Ok(if samples == 0 {
            0.0
        } else {
            total / f64::from(samples)
        })
    }

    fn finalize(&mut self) {
        if self.finalized_entries.is_some() {
            return;
        }
        let mut entries = Vec::with_capacity(self.heaps.iter().map(BinaryHeap::len).sum::<usize>());
        for (point, heap) in self.heaps.iter().enumerate() {
            entries.extend(
                heap.iter()
                    .map(|candidate| (candidate.frame() as u32, point as u16)),
            );
        }
        entries.sort_unstable();
        entries.dedup();
        let mut frames: Vec<i64> = entries.iter().map(|(frame, _)| i64::from(*frame)).collect();
        frames.dedup();
        self.heaps.clear();
        self.heaps.shrink_to_fit();
        self.finalized_entries = Some(entries);
        self.finalized_frames = Some(frames);
    }

    fn ensure_finalized_frames(&mut self) -> &[i64] {
        self.finalize();
        self.finalized_frames.as_deref().unwrap_or_default()
    }

    pub(crate) fn selected_frame_count(&mut self) -> usize {
        self.ensure_finalized_frames().len()
    }

    pub(crate) fn copy_selected_frames(&mut self, output: &mut [i64]) -> Option<usize> {
        let frames = self.ensure_finalized_frames();
        if output.len() < frames.len() {
            return None;
        }
        output[..frames.len()].copy_from_slice(frames);
        Some(frames.len())
    }

    #[cfg(test)]
    pub(crate) fn selected_frames(&mut self) -> Vec<i64> {
        self.ensure_finalized_frames().to_vec()
    }

    pub(crate) fn selected_points(&mut self, frame: i64, output: &mut [i32]) -> usize {
        self.finalize();
        let Ok(frame) = u32::try_from(frame) else {
            return 0;
        };
        let entries = self.finalized_entries.as_deref().unwrap_or_default();
        let start = entries.partition_point(|(candidate, _)| *candidate < frame);
        let end = entries.partition_point(|(candidate, _)| *candidate <= frame);
        let count = end - start;
        if output.len() < count {
            return usize::MAX;
        }
        for (output_point, (_, point)) in output.iter_mut().zip(&entries[start..end]) {
            *output_point = i32::from(*point);
        }
        count
    }
}

fn smooth(sample: &mut impl FnMut(isize, isize) -> f64, x: isize, y: isize) -> f64 {
    (sample(x, y) * 4.0
        + sample(x - 1, y) * 2.0
        + sample(x + 1, y) * 2.0
        + sample(x, y - 1) * 2.0
        + sample(x, y + 1) * 2.0
        + sample(x - 1, y - 1)
        + sample(x + 1, y - 1)
        + sample(x - 1, y + 1)
        + sample(x + 1, y + 1))
        / 16.0
}

fn sample_bilinear(frame: &[f32], width: usize, height: usize, x: f64, y: f64) -> f64 {
    if x < 0.0 || y < 0.0 || x > width as f64 - 1.0 || y > height as f64 - 1.0 {
        return f64::NAN;
    }
    let ix = x as usize;
    let iy = y as usize;
    let nx = (ix + 1).min(width - 1);
    let ny = (iy + 1).min(height - 1);
    let fx = x - ix as f64;
    let fy = y - iy as f64;
    let top = frame[iy * width + ix] as f64 * (1.0 - fx) + frame[iy * width + nx] as f64 * fx;
    let bottom = frame[ny * width + ix] as f64 * (1.0 - fx) + frame[ny * width + nx] as f64 * fx;
    top * (1.0 - fy) + bottom * fy
}

#[cfg(test)]
mod tests {
    use super::{AlignmentPoint, SelectionSession};

    fn textured(width: usize, height: usize, offset: usize) -> Vec<f32> {
        let mut values = vec![0.1_f32; width * height];
        for y in 0..height {
            for x in 0..width {
                let shifted = x + offset;
                values[y * width + x] =
                    (0.2 + 0.15 * ((shifted * 17 + y * 13) % 37) as f32 / 37.0).max(0.0);
            }
        }
        values
    }

    #[test]
    fn keeps_exactly_k_candidates_with_rank_and_frame_tie_breaks() {
        let mut session = SelectionSession::new(
            64,
            64,
            vec![AlignmentPoint {
                x: 32.0,
                y: 32.0,
                radius: 12,
            }],
            2,
        )
        .expect("selection");
        session
            .measure_and_add(&textured(64, 64, 0), 10, 5, 0.0, 0.0, || false)
            .unwrap();
        session
            .measure_and_add(&textured(64, 64, 0), 11, 5, 0.0, 0.0, || false)
            .unwrap();
        session
            .measure_and_add(&textured(64, 64, 0), 12, 7, 0.0, 0.0, || false)
            .unwrap();
        let mut points = [0_i32; 1];
        assert_eq!(session.selected_points(12, &mut points), 1);
        assert_eq!(session.selected_points(10, &mut points), 1);
        assert_eq!(session.selected_points(11, &mut points), 0);
        assert_eq!(session.selected_frames(), vec![10, 12]);
    }

    #[test]
    fn cancellation_preserves_existing_candidates() {
        let mut session = SelectionSession::new(
            64,
            64,
            vec![AlignmentPoint {
                x: 32.0,
                y: 32.0,
                radius: 12,
            }],
            1,
        )
        .expect("selection");
        session
            .measure_and_add(&textured(64, 64, 0), 2, 4, 0.0, 0.0, || false)
            .unwrap();
        assert_eq!(
            session
                .measure_and_add(&textured(64, 64, 1), 3, 5, 0.0, 0.0, || true)
                .unwrap_err(),
            "cancelled"
        );
        assert_eq!(session.selected_frames(), vec![2]);
    }
}
