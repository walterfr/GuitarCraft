//! The drawing of a score as a display list (layer 3): pages of lines, shapes, curves and text, in points, for the
//! exporters and printing to consume. Ported from the Kotlin app's `ScoreVectorRenderer`; the list must match its calls.
#![cfg_attr(not(test), deny(clippy::unwrap_used, clippy::expect_used, clippy::panic, clippy::unimplemented, clippy::todo, clippy::unreachable))]

mod page;
mod text;

pub use page::{COLOR_TEXT, note_head, render, render_annotated, render_screen};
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

/// What [`render_screen`] draws.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct ScreenView {
    /// The active track; the only one shown unless `all_tracks` is set.
    pub track: usize,
    pub all_tracks: bool,
    pub standard: bool,
    /// All bars in one line instead of systems under each other.
    pub horizontal: bool,
}

/// A page of the screen view, in points.
#[derive(Clone, Debug, PartialEq)]
pub struct ScreenPage {
    pub width: f32,
    pub height: f32,
    pub ops: Vec<Op>,
    /// The tracks on the page, from the top.
    pub strips: Vec<TrackStrip>,
}

/// One track's part of a page.
#[derive(Clone, Debug, PartialEq)]
pub struct TrackStrip {
    pub track_index: usize,
    pub top: f32,
    pub bottom: f32,
    pub bars: Vec<BarBox>,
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
            let pages = render_screen(&f.score, ScreenView { track: 0, all_tracks: false, standard: true, horizontal: false });
            let bars: Vec<_> = pages.iter().flat_map(|p| &p.strips).flat_map(|s| &s.bars).collect();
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

    fn band() -> guitarcraft_model::Score {
        guitarcraft_testkit::fixtures().into_iter().find(|f| f.name == "gp5_v510_band.gp5").unwrap().score
    }

    #[test]
    fn all_tracks_share_the_place_of_every_bar_and_do_not_overlap() {
        let mut score = band();
        score.tracks[1].bars.truncate(3);
        let view = ScreenView { track: 0, all_tracks: true, standard: true, horizontal: false };
        let pages = render_screen(&score, view);
        assert!(pages.len() > 1);
        for page in &pages {
            assert_eq!(page.strips.len(), score.tracks.len());
            let places = |s: &TrackStrip| s.bars.iter().map(|b| (b.bar_index, b.x, b.width)).collect::<Vec<_>>();
            for pair in page.strips.windows(2) {
                assert_eq!(places(&pair[0]), places(&pair[1]));
                assert!(pair[0].bottom <= pair[1].top);
            }
            assert!(page.strips.iter().flat_map(|s| &s.bars).all(|b| b.x + b.width <= page.width && b.bottom <= page.height));
            assert!(
                page.strips.iter().flat_map(|s| &s.bars).flat_map(|b| b.beats.iter().map(move |t| (b, t))).all(|(b, t)| t.center_x < b.x + b.width)
            );
        }
    }

    #[test]
    fn the_horizontal_view_is_one_system_with_every_bar_in_order() {
        let score = band();
        for all_tracks in [false, true] {
            let pages = render_screen(&score, ScreenView { track: 0, all_tracks, standard: true, horizontal: true });
            assert_eq!(pages.len(), 1);
            for strip in &pages[0].strips {
                assert_eq!(strip.bars.len(), score.master_bars.len());
                assert!(strip.bars.windows(2).all(|b| b[0].x < b[1].x && b[0].top == b[1].top));
            }
        }
    }

    #[test]
    fn drums_get_a_staff_with_their_own_heads_on_screen_only() {
        let score = band();
        let drums = score.tracks.iter().position(|t| t.is_percussion).unwrap();
        let count = |doc: &Document, pick: fn(&Op) -> bool| doc.pages.iter().flatten().filter(|op| pick(op)).count();
        let oval = |op: &Op| matches!(op, Op::Oval { .. });
        assert!(count(&render_annotated(&score, drums, true, PageSize::A4), oval) > 0, "kicks and snares");
        assert_eq!(count(&render_annotated(&score, drums, false, PageSize::A4), oval), 0);
        assert_eq!(count(&render(&score, drums, true, PageSize::A4), oval), 0, "render stays the Kotlin vector drawing");
    }

    fn texts(doc: &Document) -> Vec<(String, f32)> {
        doc.pages
            .iter()
            .flatten()
            .filter_map(|op| match op {
                Op::Text { text, baseline_y, .. } => Some((text.clone(), *baseline_y)),
                _ => None,
            })
            .collect()
    }

    #[test]
    fn lyrics_grace_notes_and_fingerings_are_drawn_below_or_beside_the_tab_only_when_present() {
        use guitarcraft_model::{GraceNote, LeftHandFinger, RightHandFinger};
        let mut score = guitarcraft_testkit::fixtures().into_iter().map(|f| f.score).find(|s| s.tracks.iter().any(|t| !t.lyrics.is_empty())).unwrap();
        let track = score.tracks.iter().position(|t| !t.lyrics.is_empty()).unwrap();
        let first = &mut score.tracks[track].bars[0].voices[0].beats.iter_mut().find(|b| !b.is_rest && !b.notes.is_empty()).unwrap().notes[0];
        first.effects.grace_note = Some(GraceNote { fret: 17, is_hopo: true, ..GraceNote::default() });
        first.effects.left_finger = Some(LeftHandFinger::Ring);
        first.effects.right_finger = Some(RightHandFinger::M);

        let with = render_annotated(&score, track, true, PageSize::A4);
        let with_texts = texts(&with);
        let pages = render_screen(&score, ScreenView { track, all_tracks: false, standard: true, horizontal: false });
        for syllable in ["la", "sol"] {
            let (_, y) = with_texts.iter().find(|(t, _)| t.starts_with(syllable)).unwrap();
            assert!(*y > pages[0].strips[0].bars[0].bottom, "{syllable} sits below the stems");
        }
        for cue in ["17", "3", "m"] {
            assert!(with_texts.iter().any(|(t, _)| t == cue), "{cue}");
        }

        let mut bare = score.clone();
        bare.tracks[track].lyrics.clear();
        let without = texts(&render_annotated(&bare, track, true, PageSize::A4));
        assert!(
            !texts(&render(&score, track, true, PageSize::A4)).iter().any(|(t, _)| t == "17" || t.starts_with("sol")),
            "render stays the Kotlin vector drawing"
        );
        assert!(!without.iter().any(|(t, _)| t.starts_with("sol")));
        assert!(without.iter().any(|(t, _)| t == "17"), "cues stay without lyrics");
    }
}
