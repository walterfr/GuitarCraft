//! The drawing of a score as a display list (layer 3): pages of lines, shapes, curves and text, in points, for the
//! exporters and printing to consume. Ported from the Kotlin app's `ScoreVectorRenderer`; the list must match its calls.
#![cfg_attr(not(test), deny(clippy::unwrap_used, clippy::expect_used, clippy::panic, clippy::unimplemented, clippy::todo, clippy::unreachable))]

mod page;
mod text;

pub use page::{COLOR_TEXT, render, render_with_map};
pub use text::{estimate_text_width, take_utf16};

/// Print page sizes in points (72 to the inch).
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum PageSize {
    A4,
    Letter,
}

impl PageSize {
    pub fn width_pt(self) -> i32 {
        match self {
            Self::A4 => 595,
            Self::Letter => 612,
        }
    }

    pub fn height_pt(self) -> i32 {
        match self {
            Self::A4 => 842,
            Self::Letter => 792,
        }
    }
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Anchor {
    Left,
    Center,
    Right,
}

/// An outline: colour (0xRRGGBB) and width.
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct Stroke {
    pub color: u32,
    pub width: f32,
}

/// One drawing operation; colours are 0xRRGGBB, coordinates in points from the page's top left.
#[derive(Clone, Debug, PartialEq)]
pub enum Op {
    Rect {
        x: f32,
        y: f32,
        width: f32,
        height: f32,
        fill: Option<u32>,
        stroke: Option<Stroke>,
    },
    Line {
        x1: f32,
        y1: f32,
        x2: f32,
        y2: f32,
        color: u32,
        width: f32,
    },
    Circle {
        cx: f32,
        cy: f32,
        radius: f32,
        fill: Option<u32>,
        stroke: Option<Stroke>,
    },
    /// An ellipse turned by `angle_deg` around its centre.
    Oval {
        cx: f32,
        cy: f32,
        rx: f32,
        ry: f32,
        angle_deg: f32,
        fill: Option<u32>,
        stroke: Option<Stroke>,
    },
    Quad {
        x0: f32,
        y0: f32,
        cx: f32,
        cy: f32,
        x1: f32,
        y1: f32,
        color: u32,
        width: f32,
    },
    Cubic {
        x0: f32,
        y0: f32,
        c1x: f32,
        c1y: f32,
        c2x: f32,
        c2y: f32,
        x1: f32,
        y1: f32,
        color: u32,
        width: f32,
    },
    Text {
        x: f32,
        baseline_y: f32,
        text: String,
        font_size: f32,
        bold: bool,
        color: u32,
        anchor: Anchor,
    },
}

#[derive(Clone, Debug, PartialEq)]
pub struct Document {
    pub page_size: PageSize,
    pub pages: Vec<Vec<Op>>,
}

/// Where one beat sits on its page, in points from the page's top left.
#[derive(Clone, Debug, PartialEq)]
pub struct BeatBox {
    pub beat_index: usize,
    pub x: f32,
    pub width: f32,
    /// Where the fret numbers and stem are drawn.
    pub center_x: f32,
}

/// Where one bar sits on its page, with the tablature lines of its system.
#[derive(Clone, Debug, PartialEq)]
pub struct BarBox {
    pub bar_index: usize,
    pub x: f32,
    pub width: f32,
    /// From above the first staff to below the stems.
    pub top: f32,
    pub bottom: f32,
    /// The highest tablature line (string 1) and the gap between lines.
    pub tab_top: f32,
    pub tab_line_spacing: f32,
    pub strings: i32,
    pub beats: Vec<BeatBox>,
}

impl BarBox {
    /// Whether the point is on this bar.
    pub fn contains(&self, x: f32, y: f32) -> bool {
        (self.x..self.x + self.width).contains(&x) && (self.top..self.bottom).contains(&y)
    }

    /// The beat whose centre is nearest to `x`.
    pub fn beat_at(&self, x: f32) -> Option<usize> {
        self.beats.iter().min_by(|a, b| (a.center_x - x).abs().total_cmp(&(b.center_x - x).abs())).map(|b| b.beat_index)
    }

    /// The string (1 = highest) whose line is nearest to `y`.
    #[allow(clippy::cast_possible_truncation)]
    pub fn string_at(&self, y: f32) -> i32 {
        let line = ((y - self.tab_top) / self.tab_line_spacing).round().clamp(0.0, (self.strings - 1).max(0) as f32);
        line as i32 + 1
    }

    /// The y of the line of `string` (1 = highest).
    #[allow(clippy::cast_precision_loss)]
    pub fn string_y(&self, string: i32) -> f32 {
        self.tab_top + (string - 1) as f32 * self.tab_line_spacing
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn every_beat_is_found_again_from_its_own_centre_and_first_string() {
        for f in guitarcraft_testkit::fixtures() {
            let (doc, maps) = render_with_map(&f.score, 0, true, PageSize::A4);
            assert_eq!(doc.pages.len(), maps.len());
            let bars: Vec<_> = maps.iter().flatten().collect();
            assert!(!bars.is_empty(), "{}", f.name);
            for bar in bars {
                for beat in &bar.beats {
                    let y = bar.string_y(1);
                    assert!(bar.contains(beat.center_x, y), "{} bar {}", f.name, bar.bar_index);
                    assert_eq!(bar.beat_at(beat.center_x), Some(beat.beat_index));
                    assert_eq!(bar.string_at(y), 1);
                    assert_eq!(bar.string_at(bar.string_y(bar.strings) + 100.0), bar.strings);
                }
            }
        }
    }
}
