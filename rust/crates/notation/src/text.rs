//! Text helpers that count like the Kotlin app (UTF-16 units, Helvetica-like widths).

/// Rough width of `text` in Helvetica at `font_size`, without font metrics.
#[allow(clippy::cast_precision_loss)]
pub fn estimate_text_width(text: &str, font_size: f32, bold: bool) -> f32 {
    let mut units = 0.0f32;
    for ch in text.chars() {
        units += match ch {
            _ if u32::from(ch) > 0xFFFF => 0.72,
            ' ' | '.' | ',' | '\'' | '`' | '|' | ':' | ';' | '!' | 'i' | 'l' | 'I' => 0.28,
            '(' | ')' | '[' | ']' | 'f' | 'j' | 'r' | 't' | '-' | '/' => 0.35,
            'M' | 'W' | 'm' | 'w' | '@' => 0.82,
            '\u{2E80}'..='\u{D7FF}' | '\u{F900}'..='\u{FFEF}' => 1.0,
            '0'..='9' => 0.556,
            'A'..='Z' => {
                if bold {
                    0.70
                } else {
                    0.67
                }
            }
            _ => {
                if bold {
                    0.56
                } else {
                    0.53
                }
            }
        };
    }
    units * font_size
}

/// The first `count` UTF-16 units of `text` (a character cut in half is dropped), as Kotlin's `take`.
pub fn take_utf16(text: &str, count: usize) -> &str {
    let mut units = 0;
    for (i, ch) in text.char_indices() {
        units += ch.len_utf16();
        if units > count {
            return &text[..i];
        }
    }
    text
}
