//! Which characters are Chinese, Japanese or Korean, and which of the three the text around them reads as.

/// A CJK character collection. The order is the order of the PDF font objects.
#[derive(Clone, Copy, Debug, PartialEq, Eq, PartialOrd, Ord, Hash)]
pub(crate) enum Script {
    /// Adobe-GB1, the default for Han characters and punctuation.
    Chinese,
    /// Adobe-Japan1: kana, and everything CJK in a text that has kana.
    Japanese,
    /// Adobe-Korea1: hangul, and everything CJK but kana in a text that has hangul.
    Korean,
}

/// Radicals, CJK punctuation, kana, bopomofo, hangul, Han, compatibility and full-width forms.
pub(crate) fn is_cjk(c: char) -> bool {
    matches!(u32::from(c), 0x2E80..=0x2FDF | 0x3000..=0x9FFF | 0xAC00..=0xD7A3 | 0xF900..=0xFAFF | 0xFE30..=0xFE4F | 0xFF00..=0xFFEF | 0x2_0000..=0x3_FFFF)
}

/// Advance in ems: half-width katakana and jamo take half.
pub(crate) fn width_em(c: char) -> f32 {
    if matches!(u32::from(c), 0xFF61..=0xFFDC) { 0.5 } else { 1.0 }
}

fn is_kana(c: char) -> bool {
    matches!(u32::from(c), 0x3040..=0x30FF | 0x31F0..=0x31FF | 0xFF66..=0xFF9F)
}

fn is_hangul(c: char) -> bool {
    matches!(u32::from(c), 0x3130..=0x318F | 0xAC00..=0xD7A3 | 0xFFA0..=0xFFDC)
}

/// What the Han characters and punctuation of `text` read as.
pub(crate) fn text_script(text: &str) -> Script {
    if text.chars().any(is_kana) {
        Script::Japanese
    } else if text.chars().any(is_hangul) {
        Script::Korean
    } else {
        Script::Chinese
    }
}

/// The collection of a CJK character in a text read as `text`.
pub(crate) fn char_script(c: char, text: Script) -> Script {
    if is_kana(c) {
        Script::Japanese
    } else if is_hangul(c) {
        Script::Korean
    } else {
        text
    }
}
