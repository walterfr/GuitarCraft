//! The drawing of a score as a display list (layer 3): pages of lines, shapes, curves and text, in points, for the
//! exporters and printing to consume. Ported from the Kotlin app's `ScoreVectorRenderer`; the list must match its calls.
#![cfg_attr(not(test), deny(clippy::unwrap_used, clippy::expect_used, clippy::panic, clippy::unimplemented, clippy::todo, clippy::unreachable))]

mod page;
mod text;

pub use page::render;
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
