//! Delivered image pixel centers start at (0,0). Like LivePreview, rotate
//! clockwise first and then reflect in the displayed axes. The platform
//! renderer supplies any required CFA halo around these step-one rectangles.
use super::{INVALID, Measurement, ZONES, optional_u64};
use serde_json::{Value, json};

pub(crate) fn zone(width: usize, height: usize, x: f64, y: f64) -> usize {
    let column = ((x + 0.5) * 3.0 / width as f64) as usize;
    let row = ((y + 0.5) * 3.0 / height as f64) as usize;
    row.min(2) * 3 + column.min(2)
}

#[derive(Clone, Copy)]
struct Rect {
    left: usize,
    top: usize,
    width: usize,
    height: usize,
}

#[derive(Clone, Copy, Default)]
pub(super) struct Orientation {
    rotation: u64,
    flip_h: bool,
    flip_v: bool,
}

impl Orientation {
    pub(super) fn parse(input: &Value) -> Measurement<Self> {
        let rotation = optional_u64(input, "rotation", 0)?;
        if !matches!(rotation, 0 | 90 | 180 | 270) {
            return Err(INVALID);
        }
        let flag = |key: &str| {
            input
                .get(key)
                .map_or(Ok(false), |v| v.as_bool().ok_or(INVALID))
        };
        Ok(Self {
            rotation,
            flip_h: flag("flipH")?,
            flip_v: flag("flipV")?,
        })
    }

    fn dimensions(self, w: usize, h: usize) -> (usize, usize) {
        if matches!(self.rotation, 90 | 270) {
            (h, w)
        } else {
            (w, h)
        }
    }

    fn reflect(self, w: usize, h: usize, x: f64, y: f64) -> (f64, f64) {
        let (dw, dh) = self.dimensions(w, h);
        let x = if self.flip_h { (dw - 1) as f64 - x } else { x };
        let y = if self.flip_v { (dh - 1) as f64 - y } else { y };
        (x, y)
    }

    fn display(self, w: usize, h: usize, x: f64, y: f64) -> (f64, f64) {
        let (u, v) = match self.rotation {
            90 => ((h - 1) as f64 - y, x),
            180 => ((w - 1) as f64 - x, (h - 1) as f64 - y),
            270 => (y, (w - 1) as f64 - x),
            _ => (x, y),
        };
        self.reflect(w, h, u, v)
    }

    fn source(self, w: usize, h: usize, x: f64, y: f64) -> (f64, f64) {
        let (u, v) = self.reflect(w, h, x, y);
        match self.rotation {
            90 => (v, (h - 1) as f64 - u),
            180 => ((w - 1) as f64 - u, (h - 1) as f64 - v),
            270 => ((w - 1) as f64 - v, u),
            _ => (u, v),
        }
    }

    pub(super) fn slot(self, index: usize) -> usize {
        let (x, y) = self.display(3, 3, (index % 3) as f64, (index / 3) as f64);
        y as usize * 3 + x as usize
    }

    fn describe(self, w: usize, h: usize, rect: Rect, index: Option<usize>) -> Value {
        let Rect {
            left,
            top,
            width,
            height,
        } = rect;
        let (a, b) = self.display(w, h, left as f64, top as f64);
        let (c, d) = self.display(w, h, (left + width - 1) as f64, (top + height - 1) as f64);
        let (dw, dh) = self.dimensions(width, height);
        let mut r = json!({
            "left":left,"top":top,"width":width,"height":height,
            "displayLeft":a.min(c) as usize,"displayTop":b.min(d) as usize,
            "displayWidth":dw,"displayHeight":dh,
        });
        if let Some(i) = index {
            r["index"] = json!(i);
            r["displayIndex"] = json!(self.slot(i));
        }
        r
    }

    fn hit(self, w: usize, h: usize, block: usize, point: &Value) -> Measurement<Value> {
        let x = point["x"].as_f64().ok_or(INVALID)?;
        let y = point["y"].as_f64().ok_or(INVALID)?;
        let inside = |x: f64, y: f64, w: usize, h: usize| {
            x >= -0.5 && y >= -0.5 && x < w as f64 - 0.5 && y < h as f64 - 0.5
        };
        let (sx, sy, i) = if let Some(slot) = point.get("index") {
            let display = slot.as_u64().ok_or(INVALID)?;
            if display >= ZONES as u64 || block == 0 || !inside(x, y, block, block) {
                return Ok(Value::Null);
            }
            let (col, row) = self.source(3, 3, (display % 3) as f64, (display / 3) as f64);
            let i = row as usize * 3 + col as usize;
            let area = tile(w, h, block, i);
            let (u, v) = self.source(block, block, x, y);
            (area.left as f64 + u, area.top as f64 + v, i)
        } else {
            let (dw, dh) = self.dimensions(w, h);
            if !inside(x, y, dw, dh) {
                return Ok(Value::Null);
            }
            let (u, v) = self.source(w, h, x, y);
            (u, v, zone(w, h, u, v))
        };
        Ok(
            json!({"x":sx, "y":sy, "index":i, "displayIndex":self.slot(i),
            "region":zone(w,h,sx,sy)}),
        )
    }
}

fn tile(w: usize, h: usize, p: usize, i: usize) -> Rect {
    let start = |size: usize, pos: usize| (size - p) * pos / 2;
    Rect {
        left: start(w, i % 3),
        top: start(h, i / 3),
        width: p,
        height: p,
    }
}

fn region(w: usize, h: usize, i: usize) -> Rect {
    // Integer centers belonging to continuous thirds of the image extent.
    // This partitions even odd-sized frames with no overlap or omitted pixels.
    let split = |size: usize, column: usize| (size * column + 1) / 3;
    let (x, y) = (i % 3, i / 3);
    let (left, top) = (split(w, x), split(h, y));
    Rect {
        left,
        top,
        width: split(w, x + 1) - left,
        height: split(h, y + 1) - top,
    }
}

fn window_axis(
    input: &Value,
    key: &str,
    span: &str,
    size: usize,
    default: u64,
) -> Measurement<(usize, usize)> {
    let center = input.get(key).map_or(Ok((size - 1) as f64 / 2.0), |v| {
        v.as_f64().filter(|n| n.is_finite()).ok_or(INVALID)
    })?;
    let extent = optional_u64(input, span, default)?.min(size as u64) as usize;
    if extent == 0 {
        return Err(INVALID);
    }
    let start = (center - (extent - 1) as f64 / 2.0)
        .floor()
        .clamp(0.0, (size - extent) as f64);
    Ok((start as usize, extent))
}

pub fn layout(input: &Value) -> Result<Value, String> {
    let size = |key: &str| {
        input[key]
            .as_u64()
            .filter(|&v| (1..=i32::MAX as u64).contains(&v))
            .map(|v| v as usize)
            .ok_or(INVALID)
    };
    let (w, h) = (size("width")?, size("height")?);
    let requested = optional_u64(input, "blockSize", 256)?;
    if !matches!(requested, 128 | 256 | 512) {
        return Err(INVALID.into());
    }
    let orientation = Orientation::parse(input)?;
    let (dw, dh) = orientation.dimensions(w, h);
    let block = (requested as usize).min(w / 3).min(h / 3);
    let mut tiles = Vec::new();
    let mut regions = Vec::new();
    if block > 0 {
        for i in 0..ZONES {
            tiles.push(orientation.describe(w, h, tile(w, h, block, i), Some(i)));
            regions.push(orientation.describe(w, h, region(w, h, i), Some(i)));
        }
    }
    let (left, width) = window_axis(input, "centerX", "windowWidth", w, requested)?;
    let (top, height) = window_axis(input, "centerY", "windowHeight", h, requested)?;
    let window = orientation.describe(
        w,
        h,
        Rect {
            left,
            top,
            width,
            height,
        },
        None,
    );
    let hit = input
        .get("hit")
        .map_or(Ok(Value::Null), |v| orientation.hit(w, h, block, v))?;
    Ok(json!({
        "width":w,"height":h,"displayWidth":dw,"displayHeight":dh,
        "rotation":orientation.rotation,"flipH":orientation.flip_h,"flipV":orientation.flip_v,
        "blockSize":block,"tiles":tiles,"regions":regions,"window":window,"hit":hit,
    }))
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn each_tile_matches_delivered_pixels_after_every_orientation() {
        for (w, h) in [(101, 80), (80, 101), (97, 95), (96, 64)] {
            let p = (w / 3).min(h / 3);
            let image: Vec<usize> = (0..w * h).collect();
            for rotation in [0, 90, 180, 270] {
                for (flip_h, flip_v) in [(false, false), (true, false), (false, true), (true, true)]
                {
                    let transform = Orientation {
                        rotation,
                        flip_h,
                        flip_v,
                    };
                    let input = json!({"width":w,"height":h,"rotation":rotation,
                        "flipH":flip_h,"flipV":flip_v});
                    let value = crate::dispatch("starQuality.layout", &input).unwrap();
                    assert_eq!(value["blockSize"], p);
                    let mut covered = vec![0_u8; w * h];
                    let mut slots = [false; 9];
                    let (dw, dh) = transform.dimensions(w, h);
                    let mut display = vec![0; dw * dh];
                    for y in 0..h {
                        for x in 0..w {
                            let (u, v) = match rotation {
                                90 => (h - 1 - y, x),
                                180 => (w - 1 - x, h - 1 - y),
                                270 => (y, w - 1 - x),
                                _ => (x, y),
                            };
                            let u = if flip_h { dw - 1 - u } else { u };
                            let v = if flip_v { dh - 1 - v } else { v };
                            display[v * dw + u] = image[y * w + x];
                        }
                    }
                    for i in 0..9 {
                        let metadata = &value["tiles"][i];
                        let slot = metadata["displayIndex"].as_u64().unwrap() as usize;
                        assert!(!slots[slot]);
                        slots[slot] = true;
                        let left = metadata["displayLeft"].as_u64().unwrap() as usize;
                        let top = metadata["displayTop"].as_u64().unwrap() as usize;
                        let area = tile(w, h, p, i);
                        let stats = region(w, h, i);
                        for y in stats.top..stats.top + stats.height {
                            for x in stats.left..stats.left + stats.width {
                                assert_eq!(zone(w, h, x as f64, y as f64), i);
                                covered[y * w + x] += 1;
                            }
                        }
                        for y in 0..p {
                            for x in 0..p {
                                let (sx, sy) = transform.source(p, p, x as f64, y as f64);
                                let source = (area.top + sy as usize) * w + area.left + sx as usize;
                                assert_eq!(display[(top + y) * dw + left + x], image[source]);
                            }
                        }
                        let hit = transform
                            .hit(w, h, p, &json!({"index":slot,"x":0,"y":p-1}))
                            .unwrap();
                        let sx = hit["x"].as_f64().unwrap() as usize;
                        let sy = hit["y"].as_f64().unwrap() as usize;
                        assert_eq!(hit["index"], i);
                        assert_eq!(image[sy * w + sx], display[(top + p - 1) * dw + left]);
                    }
                    assert!(covered.iter().all(|&n| n == 1));
                }
            }
        }
    }

    #[test]
    fn bounded_window_and_subpixel_hits_round_trip() {
        for block in [128, 256, 512] {
            let value = layout(&json!({"width":4001,"height":3000,"blockSize":block,
                "centerX":4005.2,"centerY":-22,"windowWidth":80,"windowHeight":100,
                "rotation":90,"flipH":true,"hit":{"x":140.125,"y":203.75}}))
            .unwrap();
            assert_eq!(value["tiles"][0]["left"], 0);
            assert_eq!(value["tiles"][4]["top"], (3000 - block) / 2);
            assert_eq!(value["tiles"][4]["left"], (4001 - block) / 2);
            assert_eq!(value["tiles"][8]["left"], 4001 - block);
            assert_eq!(value["tiles"][8]["top"], 3000 - block);
            assert_eq!(value["window"]["left"], 3921);
            assert_eq!(value["window"]["top"], 0);
            assert_eq!(value["window"]["displayWidth"], 100);
            assert_eq!(value["hit"]["x"], 203.75);
            assert_eq!(value["hit"]["y"], 140.125);
        }
        let tiny = layout(&json!({"width":2, "height":50,"hit":{"index":0,"x":0,"y":0}})).unwrap();
        assert_eq!(tiny["tiles"], json!([]));
        assert!(tiny["hit"].is_null());
        assert_eq!(tiny["window"]["width"], 2);
        assert_eq!(tiny["window"]["height"], 50);
        for (key, bad) in [
            ("rotation", 15),
            ("blockSize", 8192),
            ("width", 0),
            ("height", -1),
            ("windowHeight", 0),
        ] {
            let mut input = json!({"width":3000,"height":1000});
            input[key] = json!(bad);
            assert!(layout(&input).is_err());
        }
    }
}
