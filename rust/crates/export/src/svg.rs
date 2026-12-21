//! SVG pages stacked in one image, with a grey gap between pages.

use std::fmt::Write;

use guitarcraft_render::{Anchor, Document, Op, Stroke};

/// The document as one SVG image; coordinates rounded to 0.01 pt.
pub fn write_svg(doc: &Document) -> String {
    let (width, height) = (doc.page_size.width_pt(), doc.page_size.height_pt());
    let count = i32::try_from(doc.pages.len()).unwrap_or(i32::MAX);
    let gap = if count > 1 { 16 } else { 0 };
    let total = count * height + (count - 1) * gap;
    let mut out = String::with_capacity(16384);
    out.push_str("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n");
    let _ = writeln!(out, "<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"{width}\" height=\"{total}\" viewBox=\"0 0 {width} {total}\">");
    if count > 1 {
        let _ = writeln!(out, "  <rect x=\"0\" y=\"0\" width=\"{width}\" height=\"{total}\" fill=\"#F3F4F6\"/>");
    }
    for (i, ops) in (0..).zip(&doc.pages) {
        let _ = writeln!(out, "  <g transform=\"translate(0,{})\">", i * (height + gap));
        let _ = writeln!(
            out,
            "    <rect x=\"0\" y=\"0\" width=\"{width}\" height=\"{height}\" fill=\"#FFFFFF\" stroke=\"#D1D5DB\" stroke-width=\"0.75\"/>"
        );
        for op in ops {
            op_svg(&mut out, op);
        }
        out.push_str("  </g>\n");
    }
    out.push_str("</svg>\n");
    out
}

fn op_svg(out: &mut String, op: &Op) {
    let c = coord;
    match op {
        Op::Rect { x, y, width, height, fill, stroke } => {
            let _ = write!(
                out,
                "    <rect x=\"{}\" y=\"{}\" width=\"{}\" height=\"{}\" fill=\"{}\"",
                c(*x),
                c(*y),
                c(*width),
                c(*height),
                fill_attr(*fill)
            );
            close_shape(out, *stroke);
        }
        Op::Line { x1, y1, x2, y2, color, width } => {
            let _ = writeln!(
                out,
                "    <line x1=\"{}\" y1=\"{}\" x2=\"{}\" y2=\"{}\" stroke=\"{}\" stroke-width=\"{}\" stroke-linecap=\"round\"/>",
                c(*x1),
                c(*y1),
                c(*x2),
                c(*y2),
                hex(*color),
                c(*width)
            );
        }
        Op::Beam { x1, y1, x2, y2, color, width } => {
            let h = width / 2.0;
            let (x1, x2) = (c(*x1), c(*x2));
            let _ = writeln!(
                out,
                "    <path d=\"M{x1} {} L{x2} {} L{x2} {} L{x1} {} Z\" fill=\"{}\"/>",
                c(y1 - h),
                c(y2 - h),
                c(y2 + h),
                c(y1 + h),
                hex(*color)
            );
        }
        Op::Circle { cx, cy, radius, fill, stroke } => {
            let _ = write!(out, "    <circle cx=\"{}\" cy=\"{}\" r=\"{}\" fill=\"{}\"", c(*cx), c(*cy), c(*radius), fill_attr(*fill));
            close_shape(out, *stroke);
        }
        Op::Oval { cx, cy, rx, ry, angle_deg, fill, stroke } => {
            let (x, y) = (c(*cx), c(*cy));
            let _ = write!(
                out,
                "    <ellipse cx=\"{x}\" cy=\"{y}\" rx=\"{}\" ry=\"{}\" transform=\"rotate({} {x} {y})\" fill=\"{}\"",
                c(*rx),
                c(*ry),
                c(*angle_deg),
                fill_attr(*fill)
            );
            close_shape(out, *stroke);
        }
        Op::Quad { x0, y0, cx, cy, x1, y1, color, width } => {
            let d = format!("M{} {} Q{} {} {} {}", c(*x0), c(*y0), c(*cx), c(*cy), c(*x1), c(*y1));
            path(out, &d, *color, *width);
        }
        Op::Cubic { x0, y0, c1x, c1y, c2x, c2y, x1, y1, color, width } => {
            let d = format!("M{} {} C{} {} {} {} {} {}", c(*x0), c(*y0), c(*c1x), c(*c1y), c(*c2x), c(*c2y), c(*x1), c(*y1));
            path(out, &d, *color, *width);
        }
        Op::Text { x, baseline_y, text, font_size, bold, color, anchor } => {
            let _ = write!(
                out,
                "    <text x=\"{}\" y=\"{}\" font-family=\"Helvetica, Arial, sans-serif\" font-size=\"{}\"",
                c(*x),
                c(*baseline_y),
                c(*font_size)
            );
            if *bold {
                out.push_str(" font-weight=\"bold\"");
            }
            match anchor {
                Anchor::Left => {}
                Anchor::Center => out.push_str(" text-anchor=\"middle\""),
                Anchor::Right => out.push_str(" text-anchor=\"end\""),
            }
            let _ = writeln!(out, " fill=\"{}\">{}</text>", hex(*color), escape(text));
        }
    }
}

fn close_shape(out: &mut String, stroke: Option<Stroke>) {
    if let Some(s) = stroke {
        let _ = write!(out, " stroke=\"{}\" stroke-width=\"{}\"", hex(s.color), coord(s.width));
    }
    out.push_str("/>\n");
}

fn path(out: &mut String, d: &str, color: u32, width: f32) {
    let _ = writeln!(out, "    <path d=\"{d}\" fill=\"none\" stroke=\"{}\" stroke-width=\"{}\" stroke-linecap=\"round\"/>", hex(color), coord(width));
}

fn fill_attr(fill: Option<u32>) -> String {
    fill.map_or_else(|| "none".to_owned(), hex)
}

fn hex(rgb: u32) -> String {
    format!("#{:06X}", rgb & 0xFF_FFFF)
}

/// XML text: markup characters as entities, control characters other than tab and line ends dropped.
fn escape(text: &str) -> String {
    let mut out = String::with_capacity(text.len());
    for ch in text.chars() {
        match ch {
            '&' => out.push_str("&amp;"),
            '<' => out.push_str("&lt;"),
            '>' => out.push_str("&gt;"),
            '"' => out.push_str("&quot;"),
            '\'' => out.push_str("&apos;"),
            '\t' | '\n' | '\r' => out.push(ch),
            c if u32::from(c) < 0x20 => {}
            c => out.push(c),
        }
    }
    out
}

/// A coordinate to 0.01, without trailing zeros ("12", "12.5", "12.05"); halves round to even, as Kotlin's `round`.
pub(crate) fn coord(value: f32) -> String {
    if !value.is_finite() {
        return "0".into();
    }
    #[allow(clippy::cast_possible_truncation)]
    let scaled = (f64::from(value) * 100.0).round_ties_even() as i64;
    if scaled == 0 {
        return "0".into();
    }
    let sign = if scaled < 0 { "-" } else { "" };
    let abs = scaled.unsigned_abs();
    let (int, frac) = (abs / 100, abs % 100);
    match frac {
        0 => format!("{sign}{int}"),
        f if f % 10 == 0 => format!("{sign}{int}.{}", f / 10),
        f if f < 10 => format!("{sign}{int}.0{f}"),
        f => format!("{sign}{int}.{f}"),
    }
}

#[cfg(test)]
mod tests {
    use super::coord;

    #[test]
    fn coordinates_print_like_the_kotlin_app() {
        assert_eq!(
            [coord(12.0), coord(12.5), coord(12.05), coord(-0.004), coord(-3.25), coord(f32::NAN)],
            ["12", "12.5", "12.05", "0", "-3.25", "0"]
        );
        // 0.125 * 100 = 12.5 exactly: halves go to the even neighbour.
        assert_eq!([coord(0.125), coord(0.375)], ["0.12", "0.38"]);
    }
}
