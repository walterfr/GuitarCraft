//! Stacked RGBA PNG exporter via `craft-png` from a score's display list.
//!
//! Text is a built-in 5x7 bitmap font. Chinese, Japanese and Korean characters take their outlines from a font
//! installed on the machine, read when the image is drawn; without one they stay the box of an unknown character.

use std::collections::{BTreeMap, BTreeSet};

use guitarcraft_render::{Anchor, Document, Op, Stroke};

use crate::cjk::{Script, char_script, is_cjk, text_script};
use crate::glyphs::{Contours, SystemGlyphs};

const DEFAULT_SCALE: f32 = 2.0;
const MIN_SCALE: f32 = 0.5;
const MAX_SCALE: f32 = 4.0;
const PAGE_GAP_PT: f32 = 16.0;
const MAX_PIXELS: usize = 64_000_000;
const BG_MULTI_PAGE: u32 = 0xF3F4F6;
const PAGE_WHITE: u32 = 0xFFFFFF;
const PAGE_BORDER: u32 = 0xD1D5DB;

#[derive(Clone, Copy)]
struct Pt {
    x: f32,
    y: f32,
}

#[derive(Clone, Copy)]
struct RectSpec {
    x: f32,
    y: f32,
    w: f32,
    h: f32,
}

#[derive(Clone, Copy)]
struct SegmentSpec {
    a: Pt,
    b: Pt,
    color: u32,
    width: f32,
}

#[derive(Clone, Copy)]
struct OvalSpec {
    center: Pt,
    rx: f32,
    ry: f32,
    angle_deg: f32,
}

struct Canvas {
    w: u32,
    h: u32,
    pixels: Vec<u8>,
    /// Outlines of the document's CJK characters that a font has.
    cjk: BTreeMap<(char, Script), Contours>,
}

impl Canvas {
    fn new(w: u32, h: u32, bg: u32) -> Result<Self, String> {
        let count = usize::try_from(w)
            .ok()
            .and_then(|width| width.checked_mul(usize::try_from(h).ok()?))
            .filter(|&pixels| pixels > 0 && pixels <= MAX_PIXELS)
            .ok_or_else(|| format!("PNG dimensions {w}x{h} exceed limit"))?;
        let byte_len = count.checked_mul(4).ok_or_else(|| format!("PNG dimensions {w}x{h} overflow"))?;
        let [r, g, b] = rgb(bg);
        let mut pixels = Vec::with_capacity(byte_len);
        for _ in 0..count {
            pixels.extend_from_slice(&[r, g, b, 255]);
        }
        Ok(Self { w, h, pixels, cjk: BTreeMap::new() })
    }

    fn blend_pixel(&mut self, x: i32, y: i32, color: u32, alpha: f32) {
        if x < 0 || y < 0 {
            return;
        }
        let (ux, uy) = (x as u32, y as u32);
        if ux >= self.w || uy >= self.h || alpha <= 0.0 {
            return;
        }
        let idx = ((uy as usize) * (self.w as usize) + (ux as usize)) * 4;
        let a = alpha.clamp(0.0, 1.0);
        let [sr, sg, sb] = rgb(color);
        let inv = 1.0 - a;
        self.pixels[idx] = (f32::from(self.pixels[idx]) * inv + f32::from(sr) * a).round() as u8;
        self.pixels[idx + 1] = (f32::from(self.pixels[idx + 1]) * inv + f32::from(sg) * a).round() as u8;
        self.pixels[idx + 2] = (f32::from(self.pixels[idx + 2]) * inv + f32::from(sb) * a).round() as u8;
        self.pixels[idx + 3] = 255;
    }

    fn fill_rect(&mut self, rect: RectSpec, color: u32) {
        let min_x = (rect.x.floor() as i32).max(0);
        let min_y = (rect.y.floor() as i32).max(0);
        let max_x = ((rect.x + rect.w).ceil() as i32).min(self.w as i32);
        let max_y = ((rect.y + rect.h).ceil() as i32).min(self.h as i32);
        for py in min_y..max_y {
            for px in min_x..max_x {
                let cov_x = ((px as f32 + 1.0).min(rect.x + rect.w) - (px as f32).max(rect.x)).clamp(0.0, 1.0);
                let cov_y = ((py as f32 + 1.0).min(rect.y + rect.h) - (py as f32).max(rect.y)).clamp(0.0, 1.0);
                self.blend_pixel(px, py, color, cov_x * cov_y);
            }
        }
    }

    fn stroke_rect(&mut self, rect: RectSpec, stroke: Stroke) {
        let half = (stroke.width * 0.5).max(0.5);
        let (x0, y0, x1, y1) = (rect.x, rect.y, rect.x + rect.w, rect.y + rect.h);
        let segs = [
            (Pt { x: x0, y: y0 }, Pt { x: x1, y: y0 }),
            (Pt { x: x1, y: y0 }, Pt { x: x1, y: y1 }),
            (Pt { x: x1, y: y1 }, Pt { x: x0, y: y1 }),
            (Pt { x: x0, y: y1 }, Pt { x: x0, y: y0 }),
        ];
        for (a, b) in segs {
            self.draw_segment(SegmentSpec { a, b, color: stroke.color, width: half * 2.0 });
        }
    }

    /// Non-zero winding fill of closed contours, with four sample rows a pixel and exact cover along each.
    fn fill_contours(&mut self, contours: &[Vec<Pt>], color: u32) {
        const SAMPLES: u16 = 4;
        let points = || contours.iter().flatten();
        let top = points().fold(f32::MAX, |m, p| m.min(p.y)).floor().max(0.0) as i32;
        let bottom = points().fold(f32::MIN, |m, p| m.max(p.y)).ceil().min(self.h as f32) as i32;
        let left = points().fold(f32::MAX, |m, p| m.min(p.x)).floor().max(0.0) as i32;
        let right = points().fold(f32::MIN, |m, p| m.max(p.x)).ceil().min(self.w as f32) as i32;
        if right <= left {
            return;
        }
        let mut cover = vec![0.0f32; (right - left) as usize];
        for py in top..bottom {
            cover.fill(0.0);
            for sample in 0..SAMPLES {
                let y = py as f32 + (f32::from(sample) + 0.5) / f32::from(SAMPLES);
                let mut crossings: Vec<(f32, i32)> = Vec::new();
                for contour in contours {
                    for (a, b) in contour.iter().zip(contour.iter().cycle().skip(1)) {
                        if (a.y <= y) != (b.y <= y) {
                            crossings.push((a.x + (y - a.y) / (b.y - a.y) * (b.x - a.x), if b.y > a.y { 1 } else { -1 }));
                        }
                    }
                }
                crossings.sort_by(|a, b| a.0.total_cmp(&b.0));
                let mut winding = 0;
                for pair in crossings.windows(2) {
                    winding += pair[0].1;
                    if winding == 0 {
                        continue;
                    }
                    let (from, to) = (pair[0].0.max(left as f32), pair[1].0.min(right as f32));
                    for px in from.floor() as i32..to.ceil() as i32 {
                        let part = ((px as f32 + 1.0).min(to) - (px as f32).max(from)).max(0.0);
                        cover[(px - left) as usize] += part / f32::from(SAMPLES);
                    }
                }
            }
            for (px, &alpha) in (left..right).zip(&cover) {
                self.blend_pixel(px, py, color, alpha);
            }
        }
    }

    fn draw_segment(&mut self, seg: SegmentSpec) {
        let radius = (seg.width * 0.5).max(0.55);
        let pad = radius + 1.0;
        let min_x = (seg.a.x.min(seg.b.x) - pad).floor() as i32;
        let max_x = (seg.a.x.max(seg.b.x) + pad).ceil() as i32;
        let min_y = (seg.a.y.min(seg.b.y) - pad).floor() as i32;
        let max_y = (seg.a.y.max(seg.b.y) + pad).ceil() as i32;
        let dx = seg.b.x - seg.a.x;
        let dy = seg.b.y - seg.a.y;
        let len_sq = dx * dx + dy * dy;

        for py in min_y.max(0)..max_y.min(self.h as i32) {
            for px in min_x.max(0)..max_x.min(self.w as i32) {
                let cx = px as f32 + 0.5;
                let cy = py as f32 + 0.5;
                let t = if len_sq > 1e-6 { ((cx - seg.a.x) * dx + (cy - seg.a.y) * dy) / len_sq } else { 0.0 }.clamp(0.0, 1.0);
                let dist = (cx - (seg.a.x + dx * t)).hypot(cy - (seg.a.y + dy * t));
                let cov = (radius + 0.5 - dist).clamp(0.0, 1.0);
                if cov > 0.0 {
                    self.blend_pixel(px, py, seg.color, cov);
                }
            }
        }
    }

    /// Upright slices, at most a pixel wide.
    fn draw_beam(&mut self, beam: SegmentSpec) {
        let (a, b) = if beam.a.x <= beam.b.x { (beam.a, beam.b) } else { (beam.b, beam.a) };
        let mut x = a.x.max(0.0);
        let right = b.x.min(self.w as f32);
        while x < right {
            let next = (x.floor() + 1.0).min(right);
            let y = a.y + (b.y - a.y) * ((x + next) / 2.0 - a.x) / (b.x - a.x);
            self.fill_rect(RectSpec { x, y: y - beam.width / 2.0, w: next - x, h: beam.width }, beam.color);
            x = next;
        }
    }

    fn draw_oval(&mut self, oval: OvalSpec, fill: Option<u32>, stroke: Option<Stroke>) {
        if oval.rx <= 0.0 || oval.ry <= 0.0 {
            return;
        }
        let rad = oval.angle_deg.to_radians();
        let (sin_a, cos_a) = rad.sin_cos();
        let stroke_half = stroke.map_or(0.0, |s| (s.width * 0.5).max(0.5));
        let bound = oval.rx.max(oval.ry) + stroke_half + 1.5;
        let min_x = ((oval.center.x - bound).floor() as i32).max(0);
        let max_x = ((oval.center.x + bound).ceil() as i32).min(self.w as i32);
        let min_y = ((oval.center.y - bound).floor() as i32).max(0);
        let max_y = ((oval.center.y + bound).ceil() as i32).min(self.h as i32);

        for py in min_y..max_y {
            for px in min_x..max_x {
                let vx = px as f32 + 0.5 - oval.center.x;
                let vy = py as f32 + 0.5 - oval.center.y;
                let lx = vx * cos_a + vy * sin_a;
                let ly = -vx * sin_a + vy * cos_a;
                let d = sdf_ellipse(lx, ly, oval.rx, oval.ry);
                if let Some(color) = fill {
                    self.blend_pixel(px, py, color, (0.5 - d).clamp(0.0, 1.0));
                }
                if let Some(s) = stroke {
                    self.blend_pixel(px, py, s.color, (stroke_half + 0.5 - d.abs()).clamp(0.0, 1.0));
                }
            }
        }
    }

    fn draw_quad(&mut self, pts: [Pt; 3], color: u32, width: f32) {
        const STEPS: usize = 20;
        let mut prev = pts[0];
        for step in 1..=STEPS {
            let t = step as f32 / STEPS as f32;
            let u = 1.0 - t;
            let next = Pt {
                x: u * u * pts[0].x + 2.0 * u * t * pts[1].x + t * t * pts[2].x,
                y: u * u * pts[0].y + 2.0 * u * t * pts[1].y + t * t * pts[2].y,
            };
            self.draw_segment(SegmentSpec { a: prev, b: next, color, width });
            prev = next;
        }
    }

    fn draw_cubic(&mut self, pts: [Pt; 4], color: u32, width: f32) {
        const STEPS: usize = 24;
        let mut prev = pts[0];
        for step in 1..=STEPS {
            let t = step as f32 / STEPS as f32;
            let u = 1.0 - t;
            let (u2, t2) = (u * u, t * t);
            let next = Pt {
                x: u2 * u * pts[0].x + 3.0 * u2 * t * pts[1].x + 3.0 * u * t2 * pts[2].x + t2 * t * pts[3].x,
                y: u2 * u * pts[0].y + 3.0 * u2 * t * pts[1].y + 3.0 * u * t2 * pts[2].y + t2 * t * pts[3].y,
            };
            self.draw_segment(SegmentSpec { a: prev, b: next, color, width });
            prev = next;
        }
    }

    fn draw_text(&mut self, origin: Pt, text: &str, font_size: f32, bold: bool, color: u32, anchor: Anchor) {
        // A digit or capital is about 0.72 of the font size tall.
        let cell = (font_size * 0.72 / 7.0).max(0.6);
        // A CJK character with an outline is an em wide; any other takes a cell of the bitmap font.
        let base = text_script(text);
        let glyphs: Vec<_> = text.chars().map(|ch| (ch, self.cjk.get(&(ch, char_script(ch, base))).cloned())).collect();
        let advance = cell * 6.0;
        let em = |ch: char| font_size * crate::cjk::width_em(ch);
        let outlined: f32 = glyphs.iter().filter(|(_, c)| c.is_some()).map(|(ch, _)| em(*ch)).sum();
        let boxed = glyphs.iter().filter(|(_, c)| c.is_none()).count();
        let trailing = if glyphs.last().is_some_and(|(_, c)| c.is_none()) { cell } else { 0.0 };
        let total_w = (boxed as f32) * advance + outlined - trailing;
        let start_x = match anchor {
            Anchor::Left => origin.x,
            Anchor::Center => origin.x - total_w * 0.5,
            Anchor::Right => origin.x - total_w,
        };
        let top_y = origin.y - cell * 7.0;
        let (mut cells, mut ems) = (0usize, 0.0f32);
        for (ch, contours) in glyphs {
            let gx = start_x + (cells as f32) * advance + ems;
            for x in [Some(gx), bold.then(|| gx + (cell * 0.55).max(0.6))].into_iter().flatten() {
                if let Some(contours) = &contours {
                    let placed: Vec<Vec<Pt>> = contours
                        .iter()
                        .map(|c| c.iter().map(|&(px, py)| Pt { x: x + px * font_size, y: origin.y - py * font_size }).collect())
                        .collect();
                    self.fill_contours(&placed, color);
                } else {
                    let (cols, mark) = marked_glyph(ch);
                    self.draw_glyph(cols, Pt { x, y: top_y }, cell, color);
                    if let Some((mark, row)) = mark {
                        self.draw_glyph(mark, Pt { x, y: top_y + row * cell }, cell, color);
                    }
                }
            }
            if contours.is_some() {
                ems += em(ch);
            } else {
                cells += 1;
            }
        }
    }

    fn draw_glyph(&mut self, cols: [u8; 5], pos: Pt, cell: f32, color: u32) {
        for (col, bits) in cols.iter().enumerate() {
            for row in 0..7 {
                if (bits >> row) & 1 != 0 {
                    let rect = RectSpec { x: pos.x + (col as f32) * cell, y: pos.y + (row as f32) * cell, w: cell.max(1.0), h: cell.max(1.0) };
                    self.fill_rect(rect, color);
                }
            }
        }
    }

    fn draw_op(&mut self, op: &Op, y_off: f32, scale: f32) {
        match op {
            Op::Rect { x, y, width, height, fill, stroke } => {
                let rect = RectSpec { x: *x * scale, y: *y * scale + y_off, w: *width * scale, h: *height * scale };
                if let Some(color) = fill {
                    self.fill_rect(rect, *color);
                }
                if let Some(s) = stroke {
                    self.stroke_rect(rect, Stroke { color: s.color, width: s.width * scale });
                }
            }
            Op::Line { x1, y1, x2, y2, color, width } => self.draw_segment(SegmentSpec {
                a: Pt { x: *x1 * scale, y: *y1 * scale + y_off },
                b: Pt { x: *x2 * scale, y: *y2 * scale + y_off },
                color: *color,
                width: *width * scale,
            }),
            Op::Beam { x1, y1, x2, y2, color, width } => self.draw_beam(SegmentSpec {
                a: Pt { x: *x1 * scale, y: *y1 * scale + y_off },
                b: Pt { x: *x2 * scale, y: *y2 * scale + y_off },
                color: *color,
                width: *width * scale,
            }),
            Op::Circle { cx, cy, radius, fill, stroke } => {
                let oval =
                    OvalSpec { center: Pt { x: *cx * scale, y: *cy * scale + y_off }, rx: *radius * scale, ry: *radius * scale, angle_deg: 0.0 };
                let s = stroke.map(|st| Stroke { color: st.color, width: st.width * scale });
                self.draw_oval(oval, *fill, s);
            }
            Op::Oval { cx, cy, rx, ry, angle_deg, fill, stroke } => {
                let oval =
                    OvalSpec { center: Pt { x: *cx * scale, y: *cy * scale + y_off }, rx: *rx * scale, ry: *ry * scale, angle_deg: *angle_deg };
                let s = stroke.map(|st| Stroke { color: st.color, width: st.width * scale });
                self.draw_oval(oval, *fill, s);
            }
            Op::Quad { x0, y0, cx, cy, x1, y1, color, width } => self.draw_quad(
                [
                    Pt { x: *x0 * scale, y: *y0 * scale + y_off },
                    Pt { x: *cx * scale, y: *cy * scale + y_off },
                    Pt { x: *x1 * scale, y: *y1 * scale + y_off },
                ],
                *color,
                *width * scale,
            ),
            Op::Cubic { x0, y0, c1x, c1y, c2x, c2y, x1, y1, color, width } => self.draw_cubic(
                [
                    Pt { x: *x0 * scale, y: *y0 * scale + y_off },
                    Pt { x: *c1x * scale, y: *c1y * scale + y_off },
                    Pt { x: *c2x * scale, y: *c2y * scale + y_off },
                    Pt { x: *x1 * scale, y: *y1 * scale + y_off },
                ],
                *color,
                *width * scale,
            ),
            Op::Text { x, baseline_y, text, font_size, bold, color, anchor } => {
                self.draw_text(Pt { x: *x * scale, y: *baseline_y * scale + y_off }, text, *font_size * scale, *bold, *color, *anchor)
            }
        }
    }
}

/// Renders all stacked pages of `doc` to RGBA PNG bytes at 2x resolution (`1190px` wide on A4).
pub fn write_png(doc: &Document) -> Result<Vec<u8>, String> {
    write_png_scaled(doc, DEFAULT_SCALE)
}

/// Renders all stacked pages of `doc` to RGBA PNG bytes scaled by `scale` (clamped to `0.5..=4.0`).
pub fn write_png_scaled(doc: &Document, scale: f32) -> Result<Vec<u8>, String> {
    write_png_reporting(doc, scale).map(|(png, _)| png)
}

/// [`write_png_scaled`], and the CJK characters no installed font had: the image shows them as boxes.
pub fn write_png_reporting(doc: &Document, scale: f32) -> Result<(Vec<u8>, Vec<char>), String> {
    let mut fonts = SystemGlyphs::default();
    write_png_with(doc, scale, &mut |ch, script| fonts.outline(ch, script))
}

fn write_png_with(doc: &Document, scale: f32, outline: &mut dyn FnMut(char, Script) -> Option<Contours>) -> Result<(Vec<u8>, Vec<char>), String> {
    if !scale.is_finite() {
        return Err("PNG scale must be finite".to_owned());
    }
    let scale = scale.clamp(MIN_SCALE, MAX_SCALE);
    let page_w = ((doc.page_size.width_pt() as f32) * scale).round().max(1.0) as u32;
    let page_h = ((doc.page_size.height_pt() as f32) * scale).round().max(1.0) as u32;
    let pages = doc.pages.len().max(1) as u32;
    let gap = if pages > 1 { (PAGE_GAP_PT * scale).round() as u32 } else { 0 };
    let total_h = pages.saturating_mul(page_h).saturating_add((pages - 1).saturating_mul(gap));

    let bg = if pages > 1 { BG_MULTI_PAGE } else { PAGE_WHITE };
    let mut canvas = Canvas::new(page_w, total_h, bg)?;
    let mut missing = BTreeSet::new();
    for op in doc.pages.iter().flatten() {
        let Op::Text { text, .. } = op else { continue };
        let base = text_script(text);
        for ch in text.chars().filter(|&c| is_cjk(c)) {
            let script = char_script(ch, base);
            if canvas.cjk.contains_key(&(ch, script)) {
                continue;
            }
            match outline(ch, script) {
                Some(contours) => {
                    canvas.cjk.insert((ch, script), contours);
                }
                None => {
                    missing.insert(ch);
                }
            }
        }
    }
    for (i, ops) in doc.pages.iter().enumerate() {
        let y_off = (i as u32).saturating_mul(page_h.saturating_add(gap)) as f32;
        canvas.fill_rect(RectSpec { x: 0.0, y: y_off, w: page_w as f32, h: page_h as f32 }, PAGE_WHITE);
        canvas.stroke_rect(RectSpec { x: 0.0, y: y_off, w: page_w as f32, h: page_h as f32 }, Stroke { color: PAGE_BORDER, width: 0.75 * scale });
        for op in ops {
            canvas.draw_op(op, y_off, scale);
        }
    }

    let mut out = Vec::new();
    craft_png::write_8bit(&mut out, canvas.w, canvas.h, craft_png::Layout::Rgba, &canvas.pixels).map_err(|e| e.to_string())?;
    Ok((out, missing.into_iter().collect()))
}

fn rgb(color: u32) -> [u8; 3] {
    [((color >> 16) & 0xFF) as u8, ((color >> 8) & 0xFF) as u8, (color & 0xFF) as u8]
}

fn sdf_ellipse(x: f32, y: f32, rx: f32, ry: f32) -> f32 {
    let nx = x / rx;
    let ny = y / ry;
    let k0 = nx.hypot(ny);
    if k0 < 1e-6 {
        return -rx.min(ry);
    }
    let gx = nx / rx;
    let gy = ny / ry;
    let grad = gx.hypot(gy);
    0.5 * (k0 * k0 - 1.0) / grad.max(1e-6)
}

/// Letters with a mark, the letters without it, and the mark: two rows, drawn over the letter.
const MARKED: [(&str, &str, [u8; 5]); 5] = [
    ("áéíóúýÁÉÍÓÚÝ", "aeiouyAEIOUY", [0, 0, 2, 1, 0]),
    ("àèìòùÀÈÌÒÙ", "aeiouAEIOU", [0, 1, 2, 0, 0]),
    ("âêîôûÂÊÎÔÛ", "aeiouAEIOU", [0, 2, 1, 2, 0]),
    ("ãõñÃÕÑ", "aonAON", [2, 1, 1, 2, 1]),
    ("äëïöüÿÄËÏÖÜ", "aeiouyAEIOU", [0, 1, 0, 1, 0]),
];

/// The glyph of a character, and the mark on or under it with the row where that starts.
fn marked_glyph(ch: char) -> ([u8; 5], Option<([u8; 5], f32)>) {
    if let 'ç' | 'Ç' = ch {
        return (glyph_5x7(if ch == 'ç' { 'c' } else { 'C' }), Some(([0, 2, 3, 0, 0], 7.0)));
    }
    for (letters, bases, mark) in MARKED {
        if let Some((_, base)) = letters.chars().zip(bases.chars()).find(|(letter, _)| *letter == ch) {
            // One free row under the mark; a small letter starts at row 2, and an i loses its dot.
            return if base.is_ascii_uppercase() {
                (glyph_5x7(base), Some((mark, -3.0)))
            } else {
                (glyph_5x7(base).map(|col| col & !3), Some((mark, -1.0)))
            };
        }
    }
    (glyph_5x7(ch), None)
}

/// Minimal 5x7 column bitmap font (LSB = top row) for ASCII 0x20..=0x7E and common music symbols.
fn glyph_5x7(ch: char) -> [u8; 5] {
    match ch {
        '\u{266F}' => [0x14, 0x7F, 0x14, 0x7F, 0x14], // sharp
        '\u{266D}' => [0x00, 0x7F, 0x48, 0x44, 0x38], // flat
        '\u{266E}' => [0x3E, 0x28, 0x28, 0x7C, 0x00], // natural
        '\u{2013}' | '\u{2014}' => [0x08, 0x08, 0x08, 0x08, 0x08],
        '\u{00B7}' => [0x00, 0x00, 0x18, 0x18, 0x00],
        '\u{00B0}' => [0x00, 0x06, 0x09, 0x06, 0x00],
        '\u{2018}' | '\u{2019}' => glyph_5x7('\''),
        '\u{201C}' | '\u{201D}' => glyph_5x7('"'),
        c if (' '..='~').contains(&c) => ASCII_5X7[(c as usize) - 0x20],
        c if c.is_whitespace() => [0; 5],
        _ => [0x7F, 0x41, 0x41, 0x41, 0x7F],
    }
}

const ASCII_5X7: [[u8; 5]; 95] = [
    [0x00, 0x00, 0x00, 0x00, 0x00], // ' '
    [0x00, 0x00, 0x5F, 0x00, 0x00], // '!'
    [0x00, 0x07, 0x00, 0x07, 0x00], // '"'
    [0x14, 0x7F, 0x14, 0x7F, 0x14], // '#'
    [0x24, 0x2A, 0x7F, 0x2A, 0x12], // '$'
    [0x23, 0x13, 0x08, 0x64, 0x62], // '%'
    [0x36, 0x49, 0x55, 0x22, 0x50], // '&'
    [0x00, 0x05, 0x03, 0x00, 0x00], // '\''
    [0x00, 0x1C, 0x22, 0x41, 0x00], // '('
    [0x00, 0x41, 0x22, 0x1C, 0x00], // ')'
    [0x14, 0x08, 0x3E, 0x08, 0x14], // '*'
    [0x08, 0x08, 0x3E, 0x08, 0x08], // '+'
    [0x00, 0x50, 0x30, 0x00, 0x00], // ','
    [0x08, 0x08, 0x08, 0x08, 0x08], // '-'
    [0x00, 0x60, 0x60, 0x00, 0x00], // '.'
    [0x20, 0x10, 0x08, 0x04, 0x02], // '/'
    [0x3E, 0x51, 0x49, 0x45, 0x3E], // '0'
    [0x00, 0x42, 0x7F, 0x40, 0x00], // '1'
    [0x42, 0x61, 0x51, 0x49, 0x46], // '2'
    [0x21, 0x41, 0x45, 0x4B, 0x31], // '3'
    [0x18, 0x14, 0x12, 0x7F, 0x10], // '4'
    [0x27, 0x45, 0x45, 0x45, 0x39], // '5'
    [0x3C, 0x4A, 0x49, 0x49, 0x30], // '6'
    [0x01, 0x71, 0x09, 0x05, 0x03], // '7'
    [0x36, 0x49, 0x49, 0x49, 0x36], // '8'
    [0x06, 0x49, 0x49, 0x29, 0x1E], // '9'
    [0x00, 0x36, 0x36, 0x00, 0x00], // ':'
    [0x00, 0x56, 0x36, 0x00, 0x00], // ';'
    [0x08, 0x14, 0x22, 0x41, 0x00], // '<'
    [0x14, 0x14, 0x14, 0x14, 0x14], // '='
    [0x00, 0x41, 0x22, 0x14, 0x08], // '>'
    [0x02, 0x01, 0x51, 0x09, 0x06], // '?'
    [0x32, 0x49, 0x79, 0x41, 0x3E], // '@'
    [0x7E, 0x11, 0x11, 0x11, 0x7E], // 'A'
    [0x7F, 0x49, 0x49, 0x49, 0x36], // 'B'
    [0x3E, 0x41, 0x41, 0x41, 0x22], // 'C'
    [0x7F, 0x41, 0x41, 0x22, 0x1C], // 'D'
    [0x7F, 0x49, 0x49, 0x49, 0x41], // 'E'
    [0x7F, 0x09, 0x09, 0x09, 0x01], // 'F'
    [0x3E, 0x41, 0x49, 0x49, 0x7A], // 'G'
    [0x7F, 0x08, 0x08, 0x08, 0x7F], // 'H'
    [0x00, 0x41, 0x7F, 0x41, 0x00], // 'I'
    [0x20, 0x40, 0x41, 0x3F, 0x01], // 'J'
    [0x7F, 0x08, 0x14, 0x22, 0x41], // 'K'
    [0x7F, 0x40, 0x40, 0x40, 0x40], // 'L'
    [0x7F, 0x02, 0x0C, 0x02, 0x7F], // 'M'
    [0x7F, 0x04, 0x08, 0x10, 0x7F], // 'N'
    [0x3E, 0x41, 0x41, 0x41, 0x3E], // 'O'
    [0x7F, 0x09, 0x09, 0x09, 0x06], // 'P'
    [0x3E, 0x41, 0x51, 0x21, 0x5E], // 'Q'
    [0x7F, 0x09, 0x19, 0x29, 0x46], // 'R'
    [0x46, 0x49, 0x49, 0x49, 0x31], // 'S'
    [0x01, 0x01, 0x7F, 0x01, 0x01], // 'T'
    [0x3F, 0x40, 0x40, 0x40, 0x3F], // 'U'
    [0x1F, 0x20, 0x40, 0x20, 0x1F], // 'V'
    [0x3F, 0x40, 0x38, 0x40, 0x3F], // 'W'
    [0x63, 0x14, 0x08, 0x14, 0x63], // 'X'
    [0x07, 0x08, 0x70, 0x08, 0x07], // 'Y'
    [0x61, 0x51, 0x49, 0x45, 0x43], // 'Z'
    [0x00, 0x7F, 0x41, 0x41, 0x00], // '['
    [0x02, 0x04, 0x08, 0x10, 0x20], // '\\'
    [0x00, 0x41, 0x41, 0x7F, 0x00], // ']'
    [0x04, 0x02, 0x01, 0x02, 0x04], // '^'
    [0x40, 0x40, 0x40, 0x40, 0x40], // '_'
    [0x00, 0x01, 0x02, 0x04, 0x00], // '`'
    [0x20, 0x54, 0x54, 0x54, 0x78], // 'a'
    [0x7F, 0x48, 0x44, 0x44, 0x38], // 'b'
    [0x38, 0x44, 0x44, 0x44, 0x20], // 'c'
    [0x38, 0x44, 0x44, 0x48, 0x7F], // 'd'
    [0x38, 0x54, 0x54, 0x54, 0x18], // 'e'
    [0x08, 0x7E, 0x09, 0x01, 0x02], // 'f'
    [0x0C, 0x52, 0x52, 0x52, 0x3E], // 'g'
    [0x7F, 0x08, 0x04, 0x04, 0x78], // 'h'
    [0x00, 0x44, 0x7D, 0x40, 0x00], // 'i'
    [0x20, 0x40, 0x44, 0x3D, 0x00], // 'j'
    [0x7F, 0x10, 0x28, 0x44, 0x00], // 'k'
    [0x00, 0x41, 0x7F, 0x40, 0x00], // 'l'
    [0x7C, 0x04, 0x18, 0x04, 0x78], // 'm'
    [0x7C, 0x08, 0x04, 0x04, 0x78], // 'n'
    [0x38, 0x44, 0x44, 0x44, 0x38], // 'o'
    [0x7C, 0x14, 0x14, 0x14, 0x08], // 'p'
    [0x08, 0x14, 0x14, 0x18, 0x7C], // 'q'
    [0x7C, 0x08, 0x04, 0x04, 0x08], // 'r'
    [0x48, 0x54, 0x54, 0x54, 0x20], // 's'
    [0x04, 0x3F, 0x44, 0x40, 0x20], // 't'
    [0x3C, 0x40, 0x40, 0x20, 0x7C], // 'u'
    [0x1C, 0x20, 0x40, 0x20, 0x1C], // 'v'
    [0x3C, 0x40, 0x30, 0x40, 0x3C], // 'w'
    [0x44, 0x28, 0x10, 0x28, 0x44], // 'x'
    [0x0C, 0x50, 0x50, 0x50, 0x3C], // 'y'
    [0x44, 0x64, 0x54, 0x4C, 0x44], // 'z'
    [0x00, 0x08, 0x36, 0x41, 0x00], // '{'
    [0x00, 0x00, 0x7F, 0x00, 0x00], // '|'
    [0x00, 0x41, 0x36, 0x08, 0x00], // '}'
    [0x10, 0x08, 0x08, 0x10, 0x08], // '~'
];

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn accented_letters_are_drawn_and_differ() {
        let unknown = marked_glyph('\u{4E00}');
        let mut seen = vec![unknown];
        for ch in "aeioucnáàâãäéèêëíìîïóòôõöúùûüçñÁÀÂÃÉÊÍÓÔÕÚÇÑ".chars() {
            let glyph = marked_glyph(ch);
            assert!(!seen.contains(&glyph), "{ch}");
            seen.push(glyph);
        }
    }

    #[test]
    fn special_spaces_are_blank() {
        for ch in ['\u{A0}', '\u{2009}', '\u{202F}'] {
            assert_eq!(marked_glyph(ch), marked_glyph(' '), "{ch:?}");
        }
    }

    #[test]
    fn cjk_is_drawn_from_the_font_given_and_reported_without_one() {
        let text = |text: &str| Document {
            page_size: guitarcraft_render::PageSize::A4,
            pages: vec![vec![Op::Text {
                x: 100.0,
                baseline_y: 100.0,
                text: text.to_owned(),
                font_size: 40.0,
                bold: false,
                color: 0,
                anchor: Anchor::Center,
            }]],
        };
        // A square with a square hole, wound the other way, as font outlines are.
        let ring = vec![vec![(0.1, 0.0), (0.9, 0.0), (0.9, 0.8), (0.1, 0.8)], vec![(0.3, 0.2), (0.3, 0.6), (0.7, 0.6), (0.7, 0.2)]];
        let mut asked = Vec::new();
        let mut font = |ch: char, _| {
            asked.push(ch);
            Some(ring.clone())
        };
        let (drawn, missing) = write_png_with(&text("A 歌歌"), 1.0, &mut font).unwrap();
        assert!(missing.is_empty());
        assert_eq!(asked, ['歌']);
        let (boxed, missing) = write_png_with(&text("A 歌歌"), 1.0, &mut |_, _| None).unwrap();
        assert_eq!(missing, ['歌']);
        assert_ne!(drawn, boxed);

        let mut canvas = Canvas::new(20, 20, PAGE_WHITE).unwrap();
        let square = |from: f32, to: f32| vec![Pt { x: from, y: from }, Pt { x: to, y: from }, Pt { x: to, y: to }, Pt { x: from, y: to }];
        let mut hole = square(6.0, 14.0);
        hole.reverse();
        canvas.fill_contours(&[square(2.0, 18.0), hole], 0);
        let red = |x: usize, y: usize| canvas.pixels[(y * 20 + x) * 4];
        assert!(red(3, 10) < red(10, 10) && red(10, 10) == red(0, 0));
    }
}
