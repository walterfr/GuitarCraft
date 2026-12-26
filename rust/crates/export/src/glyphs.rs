//! Outlines of CJK characters from the fonts installed on the machine, read at run time and never shipped.

use std::collections::HashMap;

use craft_font_catalog::{Catalog, FontData, FontOutline, GlyphPen};

use crate::cjk::Script;

/// A glyph as closed polygons, in ems, y up from the baseline.
pub(crate) type Contours = Vec<Vec<(f32, f32)>>;

/// Families of Windows, macOS and Linux, in the order tried.
const FAMILIES: [(Script, &[&str]); 3] = [
    (
        Script::Chinese,
        &["Microsoft YaHei", "SimSun", "PingFang SC", "Noto Sans CJK SC", "Noto Sans SC", "Droid Sans Fallback", "WenQuanYi Micro Hei"],
    ),
    (Script::Japanese, &["Yu Gothic", "Meiryo", "MS Gothic", "Hiragino Sans", "Noto Sans CJK JP", "Noto Sans JP"]),
    (Script::Korean, &["Malgun Gothic", "Apple SD Gothic Neo", "Noto Sans CJK KR", "Noto Sans KR", "NanumGothic"]),
];

/// A face's data and the axis values of its named instance.
type Face = (FontData, Vec<([u8; 4], f32)>);

/// Faces loaded so far; the fonts are only looked for once a character is asked.
#[derive(Default)]
pub(crate) struct SystemGlyphs {
    faces: HashMap<&'static str, Option<Face>>,
}

impl SystemGlyphs {
    /// `ch` from the first family of `script` that has it, else from one of the others.
    pub(crate) fn outline(&mut self, ch: char, script: Script) -> Option<Contours> {
        let own = FAMILIES.iter().filter(|(s, _)| *s == script);
        let others = FAMILIES.iter().filter(|(s, _)| *s != script);
        own.chain(others).flat_map(|(_, families)| families.iter().copied()).find_map(|family| {
            let (data, variations) = self.faces.entry(family).or_insert_with(|| load(family)).as_ref()?;
            let font = FontOutline::new(data, variations).ok()?;
            let glyph = font.glyph_for(ch).filter(|&id| id != 0)?;
            let mut pen = Flatten { scale: 1.0 / f32::from(font.metrics().units_per_em.max(1)), contours: Vec::new(), points: 0 };
            font.draw_to(glyph, &mut pen).ok()?;
            (pen.points < MAX_POINTS && !pen.contours.is_empty()).then_some(pen.contours)
        })
    }
}

fn load(family: &str) -> Option<Face> {
    let catalog = Catalog::global();
    let (face, _) = catalog.resolve(family, "Regular")?;
    let data = catalog.load(&face).ok()?;
    Some((data, face.variations.clone()))
}

/// Curves are cut into this many lines, plenty for text a few dozen pixels high.
const STEPS: u8 = 8;
/// A malformed font cannot make a glyph larger than this.
const MAX_POINTS: usize = 100_000;

struct Flatten {
    scale: f32,
    contours: Contours,
    points: usize,
}

impl Flatten {
    fn add(&mut self, x: f32, y: f32) {
        if self.points < MAX_POINTS
            && let Some(contour) = self.contours.last_mut()
        {
            contour.push((x * self.scale, y * self.scale));
            self.points += 1;
        }
    }

    /// The end of the last contour, in font units.
    fn last(&self) -> (f32, f32) {
        let (x, y) = self.contours.last().and_then(|c| c.last()).copied().unwrap_or_default();
        (x / self.scale, y / self.scale)
    }

    fn curve(&mut self, at: impl Fn(f32, f32) -> (f32, f32)) {
        for step in 1..=STEPS {
            let t = f32::from(step) / f32::from(STEPS);
            let (x, y) = at(t, 1.0 - t);
            self.add(x, y);
        }
    }
}

impl GlyphPen for Flatten {
    fn move_to(&mut self, x: f32, y: f32) {
        if self.points < MAX_POINTS {
            self.contours.push(Vec::new());
            self.add(x, y);
        }
    }
    fn line_to(&mut self, x: f32, y: f32) {
        self.add(x, y);
    }
    fn quad_to(&mut self, x1: f32, y1: f32, x: f32, y: f32) {
        let (x0, y0) = self.last();
        self.curve(|t, u| (u * u * x0 + 2.0 * u * t * x1 + t * t * x, u * u * y0 + 2.0 * u * t * y1 + t * t * y));
    }
    fn curve_to(&mut self, x1: f32, y1: f32, x2: f32, y2: f32, x: f32, y: f32) {
        let (x0, y0) = self.last();
        self.curve(|t, u| {
            let (a, b, c, d) = (u * u * u, 3.0 * u * u * t, 3.0 * u * t * t, t * t * t);
            (a * x0 + b * x1 + c * x2 + d * x, a * y0 + b * y1 + c * y2 + d * y)
        });
    }
    fn close(&mut self) {}
}
