//! PDF 1.4: one page object and content stream per page, the two standard Helvetica fonts, no compression.
//!
//! Chinese, Japanese and Korean text uses non-embedded Adobe CID fonts with predefined `UTF16` CMaps (PDF 1.5): the
//! reader supplies the glyphs. Their objects follow the pages and exist only when a page needs them.

use std::collections::BTreeSet;
use std::fmt::Write;

use guitarcraft_render::{Anchor, Document, Op, Stroke, estimate_text_width};

use crate::cjk::{Script, char_script, is_cjk, text_script};
use crate::svg::coord;

/// The document as PDF bytes.
pub fn write_pdf(doc: &Document) -> Vec<u8> {
    let (width, height) = (doc.page_size.width_pt(), doc.page_size.height_pt());
    let count = doc.pages.len();

    // The content streams come first: they say which CJK fonts and characters the file needs.
    #[allow(clippy::cast_precision_loss)]
    let (page_w, page_h) = (width as f32, height as f32);
    let mut used = BTreeSet::new();
    let pages: Vec<(Vec<u8>, BTreeSet<Script>)> = doc
        .pages
        .iter()
        .map(|ops| {
            let mut canvas = Canvas {
                out: b"q\n1 J\n1 j\n".to_vec(),
                page_height: page_h,
                fill: None,
                stroke: None,
                width: None,
                scripts: BTreeSet::new(),
                chars: &mut used,
            };
            canvas.op(&Op::Rect { x: 0.0, y: 0.0, width: page_w, height: page_h, fill: Some(0xFF_FFFF), stroke: None });
            for op in ops {
                canvas.op(op);
            }
            canvas.out.extend_from_slice(b"Q\n");
            (canvas.out, canvas.scripts)
        })
        .collect();

    // After the pages: the ToUnicode map, then three objects for each CJK font.
    let scripts: Vec<Script> = pages.iter().flat_map(|(_, s)| s.iter().copied()).collect::<BTreeSet<_>>().into_iter().collect();
    let to_unicode = 5 + count * 2;
    let font_id = |script: Script| to_unicode + 1 + 3 * scripts.iter().position(|&s| s == script).unwrap_or(0);
    let total = if scripts.is_empty() { 4 + count * 2 } else { to_unicode + 3 * scripts.len() };
    let mut offsets = vec![0usize; total + 1];
    let version = if scripts.is_empty() { "4" } else { "5" };
    let mut pdf: Vec<u8> = format!("%PDF-1.{version}\n%").into_bytes();
    pdf.extend_from_slice(b"\xE2\xE3\xCF\xD3\n");

    offsets[1] = pdf.len();
    pdf.extend_from_slice(b"1 0 obj\n<< /Type /Catalog /Pages 2 0 R >>\nendobj\n");
    offsets[2] = pdf.len();
    let kids: Vec<String> = (0..count).map(|p| format!("{} 0 R", 5 + p * 2)).collect();
    pdf.extend_from_slice(format!("2 0 obj\n<< /Type /Pages /Kids [{}] /Count {count} >>\nendobj\n", kids.join(" ")).as_bytes());
    offsets[3] = pdf.len();
    pdf.extend_from_slice(b"3 0 obj\n<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica /Encoding /WinAnsiEncoding >>\nendobj\n");
    offsets[4] = pdf.len();
    pdf.extend_from_slice(b"4 0 obj\n<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica-Bold /Encoding /WinAnsiEncoding >>\nendobj\n");

    for (p, (stream, page_scripts)) in pages.iter().enumerate() {
        let (page_id, content_id) = (5 + p * 2, 6 + p * 2);
        let cjk: String = page_scripts.iter().map(|&s| format!(" {} {} 0 R", cid_font(s).resource, font_id(s))).collect();
        offsets[page_id] = pdf.len();
        pdf.extend_from_slice(
            format!(
                "{page_id} 0 obj\n<< /Type /Page /Parent 2 0 R /MediaBox [0 0 {width} {height}] /Resources << /Font << /F1 3 0 R /F2 4 0 R{cjk} >> >> /Contents {content_id} 0 R >>\nendobj\n"
            )
            .as_bytes(),
        );
        offsets[content_id] = pdf.len();
        pdf.extend_from_slice(format!("{content_id} 0 obj\n<< /Length {} >>\nstream\n", stream.len()).as_bytes());
        pdf.extend_from_slice(stream);
        pdf.extend_from_slice(b"\nendstream\nendobj\n");
    }

    if !scripts.is_empty() {
        let map = to_unicode_map(&used);
        offsets[to_unicode] = pdf.len();
        pdf.extend_from_slice(format!("{to_unicode} 0 obj\n<< /Length {} >>\nstream\n{map}\nendstream\nendobj\n", map.len()).as_bytes());
    }
    for &script in &scripts {
        let CidFont { name, cmap, ordering, supplement, widths, .. } = cid_font(script);
        let (type0, cid, descriptor) = (font_id(script), font_id(script) + 1, font_id(script) + 2);
        offsets[type0] = pdf.len();
        pdf.extend_from_slice(
            format!("{type0} 0 obj\n<< /Type /Font /Subtype /Type0 /BaseFont /{name}-{cmap} /Encoding /{cmap} /DescendantFonts [{cid} 0 R] /ToUnicode {to_unicode} 0 R >>\nendobj\n")
                .as_bytes(),
        );
        offsets[cid] = pdf.len();
        pdf.extend_from_slice(
            format!("{cid} 0 obj\n<< /Type /Font /Subtype /CIDFontType0 /BaseFont /{name} /CIDSystemInfo << /Registry (Adobe) /Ordering ({ordering}) /Supplement {supplement} >> /FontDescriptor {descriptor} 0 R /DW 1000{widths} >>\nendobj\n")
                .as_bytes(),
        );
        offsets[descriptor] = pdf.len();
        pdf.extend_from_slice(
            format!("{descriptor} 0 obj\n<< /Type /FontDescriptor /FontName /{name} /Flags 6 /FontBBox [0 -141 1000 859] /ItalicAngle 0 /Ascent 859 /Descent -141 /CapHeight 700 /StemV 80 >>\nendobj\n")
                .as_bytes(),
        );
    }

    let xref = pdf.len();
    let mut tail = format!("xref\n0 {}\n0000000000 65535 f \n", total + 1);
    for offset in &offsets[1..] {
        let _ = writeln!(tail, "{offset:010} 00000 n ");
    }
    let _ = write!(tail, "trailer\n<< /Size {} /Root 1 0 R >>\nstartxref\n{xref}\n%%EOF\n", total + 1);
    pdf.extend_from_slice(tail.as_bytes());
    pdf
}

struct CidFont {
    resource: &'static str,
    name: &'static str,
    cmap: &'static str,
    ordering: &'static str,
    supplement: u8,
    widths: &'static str,
}

fn cid_font(script: Script) -> CidFont {
    let (resource, name, cmap, ordering, supplement, widths) = match script {
        Script::Chinese => ("/F3", "STSong-Light", "UniGB-UTF16-H", "GB1", 4, ""),
        // CIDs 327 to 389 are the half-width katakana.
        Script::Japanese => ("/F4", "HeiseiMin-W3", "UniJIS-UTF16-H", "Japan1", 4, " /W [327 389 500]"),
        Script::Korean => ("/F5", "HYSMyeongJo-Medium", "UniKS-UTF16-H", "Korea1", 1, ""),
    };
    CidFont { resource, name, cmap, ordering, supplement, widths }
}

fn utf16_hex(c: char) -> String {
    c.encode_utf16(&mut [0; 2]).iter().map(|unit| format!("{unit:04X}")).collect()
}

/// The codes of the CJK fonts are UTF-16, so each character maps to itself.
fn to_unicode_map(chars: &BTreeSet<char>) -> String {
    let mut map = String::from(
        "/CIDInit /ProcSet findresource begin\n12 dict begin\nbegincmap\n\
         /CIDSystemInfo << /Registry (Adobe) /Ordering (UCS) /Supplement 0 >> def\n\
         /CMapName /Adobe-Identity-UCS def\n/CMapType 2 def\n\
         3 begincodespacerange\n<0000> <D7FF>\n<D800DC00> <DBFFDFFF>\n<E000> <FFFF>\nendcodespacerange\n",
    );
    let chars: Vec<char> = chars.iter().copied().collect();
    for block in chars.chunks(100) {
        let _ = writeln!(map, "{} beginbfchar", block.len());
        for &c in block {
            let code = utf16_hex(c);
            let _ = writeln!(map, "<{code}> <{code}>");
        }
        map.push_str("endbfchar\n");
    }
    map.push_str("endcmap\nCMapName currentdict /CMap defineresource pop\nend\nend");
    map
}

/// A content stream; colours and line width are set only when they change.
struct Canvas<'a> {
    out: Vec<u8>,
    page_height: f32,
    fill: Option<u32>,
    stroke: Option<u32>,
    width: Option<f32>,
    /// CJK fonts of this page.
    scripts: BTreeSet<Script>,
    /// CJK characters of the whole file.
    chars: &'a mut BTreeSet<char>,
}

impl Canvas<'_> {
    fn push(&mut self, s: &str) {
        self.out.extend_from_slice(s.as_bytes());
    }

    /// x and y flipped to PDF's bottom-left origin.
    fn xy(&self, x: f32, y: f32) -> String {
        format!("{} {}", coord(x), coord(self.page_height - y))
    }

    fn op(&mut self, op: &Op) {
        match *op {
            Op::Rect { x, y, width, height, fill, stroke } => {
                if fill.is_none() && stroke.is_none() {
                    return;
                }
                self.paint(fill, stroke);
                let s = format!(
                    "{} {} {} {} re {}",
                    coord(x),
                    coord(self.page_height - y - height),
                    coord(width),
                    coord(height),
                    paint_op(fill, stroke, "")
                );
                self.push(&s);
            }
            Op::Line { x1, y1, x2, y2, color, width } => {
                self.paint(None, Some(Stroke { color, width }));
                let s = format!("{} m {} l S\n", self.xy(x1, y1), self.xy(x2, y2));
                self.push(&s);
            }
            Op::Beam { x1, y1, x2, y2, color, width } => {
                self.paint(Some(color), None);
                let h = width / 2.0;
                let s = format!("{} m {} l {} l {} l h f\n", self.xy(x1, y1 - h), self.xy(x2, y2 - h), self.xy(x2, y2 + h), self.xy(x1, y1 + h));
                self.push(&s);
            }
            Op::Circle { cx, cy, radius, fill, stroke } => self.oval(cx, cy, radius, radius, 0.0, fill, stroke),
            Op::Oval { cx, cy, rx, ry, angle_deg, fill, stroke } => self.oval(cx, cy, rx, ry, angle_deg, fill, stroke),
            Op::Quad { x0, y0, cx, cy, x1, y1, color, width } => {
                let t = 2.0f32 / 3.0;
                let c = [x0 + t * (cx - x0), y0 + t * (cy - y0), x1 + t * (cx - x1), y1 + t * (cy - y1)];
                self.cubic([x0, y0, c[0], c[1], c[2], c[3], x1, y1], color, width);
            }
            Op::Cubic { x0, y0, c1x, c1y, c2x, c2y, x1, y1, color, width } => self.cubic([x0, y0, c1x, c1y, c2x, c2y, x1, y1], color, width),
            Op::Text { x, baseline_y, ref text, font_size, bold, color, anchor } => {
                let text = win_ansi(text);
                let w = estimate_text_width(&text, font_size, bold);
                let start = match anchor {
                    Anchor::Left => x,
                    Anchor::Center => x - w / 2.0,
                    Anchor::Right => x - w,
                };
                self.paint(Some(color), None);
                self.show(&text, font_size, bold, &self.xy(start, baseline_y));
            }
        }
    }

    /// `BT` to `ET`: Helvetica for Latin runs, a CID font for CJK runs; each run goes on where the last one ended.
    fn show(&mut self, text: &str, font_size: f32, bold: bool, at: &str) {
        let latin = if bold { "/F2" } else { "/F1" };
        let base = text_script(text);
        let mut runs: Vec<(Option<Script>, String)> = Vec::new();
        for c in text.chars() {
            let script = is_cjk(c).then(|| char_script(c, base));
            match runs.last_mut() {
                Some((last, run)) if *last == script => run.push(c),
                _ => runs.push((script, c.to_string())),
            }
        }
        if runs.is_empty() {
            runs.push((None, String::new()));
        }
        self.push("BT ");
        for (i, (script, run)) in runs.iter().enumerate() {
            let font = script.map_or(latin, |s| cid_font(s).resource);
            let position = if i == 0 { format!("{at} Td ") } else { String::new() };
            self.push(&format!("{font} {} Tf {position}", coord(font_size)));
            if let Some(script) = *script {
                self.scripts.insert(script);
                self.chars.extend(run.chars());
                let hex: String = run.chars().map(utf16_hex).collect();
                self.push(&format!("<{hex}> Tj "));
                continue;
            }
            self.out.push(b'(');
            for ch in run.chars() {
                match ch {
                    '\\' => self.push("\\\\"),
                    '(' => self.push("\\("),
                    ')' => self.push("\\)"),
                    // win_ansi leaves only U+0020..U+00FF outside CJK runs.
                    #[allow(clippy::cast_possible_truncation)]
                    c => self.out.push(u32::from(c) as u8),
                }
            }
            self.push(") Tj ");
        }
        self.push("ET\n");
    }

    fn cubic(&mut self, p: [f32; 8], color: u32, width: f32) {
        self.paint(None, Some(Stroke { color, width }));
        let s = format!("{} m {} {} {} c S\n", self.xy(p[0], p[1]), self.xy(p[2], p[3]), self.xy(p[4], p[5]), self.xy(p[6], p[7]));
        self.push(&s);
    }

    #[allow(clippy::too_many_arguments)]
    fn oval(&mut self, cx: f32, cy: f32, rx: f32, ry: f32, angle_deg: f32, fill: Option<u32>, stroke: Option<Stroke>) {
        if fill.is_none() && stroke.is_none() {
            return;
        }
        self.paint(fill, stroke);
        let p = ellipse_beziers(cx, cy, rx, ry, angle_deg);
        let mut s = format!("{} m\n", self.xy(p[0], p[1]));
        for seg in p[2..].as_chunks::<6>().0 {
            let _ = writeln!(s, "{} {} {} c", self.xy(seg[0], seg[1]), self.xy(seg[2], seg[3]), self.xy(seg[4], seg[5]));
        }
        s.push_str(&paint_op(fill, stroke, "h "));
        self.push(&s);
    }

    fn paint(&mut self, fill: Option<u32>, stroke: Option<Stroke>) {
        if let Some(rgb) = fill.map(|c| c & 0xFF_FFFF)
            && self.fill != Some(rgb)
        {
            self.fill = Some(rgb);
            let s = format!("{} rg\n", rgb_string(rgb));
            self.push(&s);
        }
        if let Some(Stroke { color, width }) = stroke {
            let rgb = color & 0xFF_FFFF;
            if self.stroke != Some(rgb) {
                self.stroke = Some(rgb);
                let s = format!("{} RG\n", rgb_string(rgb));
                self.push(&s);
            }
            let w = width.max(0.1);
            if self.width != Some(w) {
                self.width = Some(w);
                let s = format!("{} w\n", coord(w));
                self.push(&s);
            }
        }
    }
}

fn paint_op(fill: Option<u32>, stroke: Option<Stroke>, prefix: &str) -> String {
    let op = match (fill, stroke) {
        (Some(_), Some(_)) => "B",
        (Some(_), None) => "f",
        _ => "S",
    };
    format!("{prefix}{op}\n")
}

#[allow(clippy::cast_precision_loss)]
fn rgb_string(rgb: u32) -> String {
    let channel = |shift: u32| coord(((rgb >> shift) & 0xFF) as f32 / 255.0);
    format!("{} {} {}", channel(16), channel(8), channel(0))
}

/// Start point and four cubic segments (c1, c2, end) of an ellipse turned by `angle_deg`, as the Kotlin app computes them.
#[allow(clippy::cast_possible_truncation)]
fn ellipse_beziers(cx: f32, cy: f32, rx: f32, ry: f32, angle_deg: f32) -> [f32; 26] {
    let rad = (f64::from(angle_deg) * std::f64::consts::PI / 180.0) as f32;
    let (cos, sin) = (f64::from(rad).cos() as f32, f64::from(rad).sin() as f32);
    let k = 0.552_284_8f32;
    let (kx, ky) = (rx * k, ry * k);
    let t = |lx: f32, ly: f32| [cx + lx * cos - ly * sin, cy + lx * sin + ly * cos];
    let points = [
        t(rx, 0.0),
        t(rx, ky),
        t(kx, ry),
        t(0.0, ry),
        t(-kx, ry),
        t(-rx, ky),
        t(-rx, 0.0),
        t(-rx, -ky),
        t(-kx, -ry),
        t(0.0, -ry),
        t(kx, -ry),
        t(rx, -ky),
        t(rx, 0.0),
    ];
    let mut out = [0.0; 26];
    for (slot, v) in out.iter_mut().zip(points.iter().flatten()) {
        *slot = *v;
    }
    out
}

/// Text the standard fonts can show (WinAnsi): typographic punctuation to ASCII, segno and coda to `%` and `O`,
/// line ends to spaces, CJK kept for the CID fonts, anything else outside Latin-1 to `?`.
fn win_ansi(text: &str) -> String {
    let mut out = String::with_capacity(text.len());
    for ch in text.chars() {
        match ch {
            '\u{1D10B}' => out.push('%'),
            '\u{1D10C}' => out.push('O'),
            '\r' | '\n' | '\t' => out.push(' '),
            '\u{2013}' | '\u{2014}' => out.push('-'),
            '\u{2018}' | '\u{2019}' => out.push('\''),
            '\u{201C}' | '\u{201D}' => out.push('"'),
            '\u{2026}' => out.push_str("..."),
            '\u{266F}' => out.push('#'),
            '\u{266D}' => out.push('b'),
            '\u{266E}' => out.push('n'),
            '\u{2669}' => out.push('q'),
            '\u{2192}' => out.push_str("->"),
            ' '..='~' | '\u{A0}'..='\u{FF}' => out.push(ch),
            c if u32::from(c) < 0x20 => {}
            c if is_cjk(c) => out.push(c),
            _ => out.push('?'),
        }
    }
    out
}
