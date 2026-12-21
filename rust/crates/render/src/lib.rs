//! The drawing of a score as a display list (layer 3): pages of lines, shapes, curves and text, in points, for the
//! exporters and printing to consume. Ported from the Kotlin app's `ScoreVectorRenderer`; the list must match its calls.
#![cfg_attr(not(test), deny(clippy::unwrap_used, clippy::expect_used, clippy::panic, clippy::unimplemented, clippy::todo, clippy::unreachable))]

mod page;
mod text;

pub use page::{COLOR_TEXT, PAGE_SCALE, note_head, render, render_annotated, render_screen};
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

/// One drawing operation; colours are 0xRRGGBB, coordinates from the page's top left (points in a [`Document`]).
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
    /// A thick line with upright ends; `width` is measured upright.
    Beam {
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

impl Op {
    /// The operation with every length `s` times as large.
    pub(crate) fn scaled(self, s: f32) -> Self {
        let outline = |stroke: Option<Stroke>| stroke.map(|k| Stroke { width: k.width * s, ..k });
        match self {
            Self::Rect { x, y, width, height, fill, stroke } => {
                Self::Rect { x: x * s, y: y * s, width: width * s, height: height * s, fill, stroke: outline(stroke) }
            }
            Self::Line { x1, y1, x2, y2, color, width } => Self::Line { x1: x1 * s, y1: y1 * s, x2: x2 * s, y2: y2 * s, color, width: width * s },
            Self::Beam { x1, y1, x2, y2, color, width } => Self::Beam { x1: x1 * s, y1: y1 * s, x2: x2 * s, y2: y2 * s, color, width: width * s },
            Self::Circle { cx, cy, radius, fill, stroke } => {
                Self::Circle { cx: cx * s, cy: cy * s, radius: radius * s, fill, stroke: outline(stroke) }
            }
            Self::Oval { cx, cy, rx, ry, angle_deg, fill, stroke } => {
                Self::Oval { cx: cx * s, cy: cy * s, rx: rx * s, ry: ry * s, angle_deg, fill, stroke: outline(stroke) }
            }
            Self::Quad { x0, y0, cx, cy, x1, y1, color, width } => {
                Self::Quad { x0: x0 * s, y0: y0 * s, cx: cx * s, cy: cy * s, x1: x1 * s, y1: y1 * s, color, width: width * s }
            }
            Self::Cubic { x0, y0, c1x, c1y, c2x, c2y, x1, y1, color, width } => Self::Cubic {
                x0: x0 * s,
                y0: y0 * s,
                c1x: c1x * s,
                c1y: c1y * s,
                c2x: c2x * s,
                c2y: c2y * s,
                x1: x1 * s,
                y1: y1 * s,
                color,
                width: width * s,
            },
            Self::Text { x, baseline_y, text, font_size, bold, color, anchor } => {
                Self::Text { x: x * s, baseline_y: baseline_y * s, text, font_size: font_size * s, bold, color, anchor }
            }
        }
    }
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
    /// Runs of empty bars of the one track shown as a single bar with their count. Not with several tracks.
    pub multirests: bool,
    /// Chord diagrams over the beats that name a chord.
    pub chord_diagrams: bool,
}

/// A page of the screen view, in layout units ([`PAGE_SCALE`] of a point).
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

/// Where one beat sits on its page, in layout units from the page's top left.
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
    /// The beats of voice 1.
    pub beats: Vec<BeatBox>,
    /// The beats of voices 2 to 4 (index 1 to 3) that are drawn in this bar.
    pub extra_voices: Vec<(usize, Vec<BeatBox>)>,
    /// How many bars this one stands for: more than one when it is a multi-bar rest.
    pub rest_bars: usize,
}

impl BarBox {
    /// Whether the point is on this bar.
    pub fn contains(&self, x: f32, y: f32) -> bool {
        (self.x..self.x + self.width).contains(&x) && (self.top..self.bottom).contains(&y)
    }

    /// How far the point is from this bar (0 on it).
    pub fn distance(&self, x: f32, y: f32) -> f32 {
        let dx = (self.x - x).max(x - (self.x + self.width)).max(0.0);
        let dy = (self.top - y).max(y - self.bottom).max(0.0);
        dx.hypot(dy)
    }

    /// `voice` (from 0) if its own beats are in this bar, else voice 1 (0), which then stands in for it.
    pub fn shown_voice(&self, voice: usize) -> usize {
        if self.extra_voices.iter().any(|(v, _)| *v == voice) { voice } else { 0 }
    }

    /// The beats of [`Self::shown_voice`].
    pub fn beats_of(&self, voice: usize) -> &[BeatBox] {
        self.extra_voices.iter().find(|(v, _)| *v == voice).map_or(&self.beats, |(_, beats)| beats)
    }

    /// The beat of [`Self::beats_of`] the voice whose centre is nearest to `x`.
    pub fn beat_at(&self, voice: usize, x: f32) -> Option<usize> {
        self.beats_of(voice).iter().min_by(|a, b| (a.center_x - x).abs().total_cmp(&(b.center_x - x).abs())).map(|b| b.beat_index)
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
    use std::collections::BTreeSet;

    #[test]
    fn every_beat_is_found_again_from_its_own_centre_and_first_string() {
        for f in guitarcraft_testkit::fixtures() {
            let pages = render_screen(
                &f.score,
                ScreenView { track: 0, all_tracks: false, standard: true, horizontal: false, multirests: false, chord_diagrams: false },
                &BTreeSet::new(),
            );
            let bars: Vec<_> = pages.iter().flat_map(|p| &p.strips).flat_map(|s| &s.bars).collect();
            assert!(!bars.is_empty(), "{}", f.name);
            for bar in bars {
                for voice in 0..4 {
                    for beat in bar.beats_of(voice) {
                        let y = bar.string_y(1);
                        assert!(bar.contains(beat.center_x, y), "{} bar {}", f.name, bar.bar_index);
                        assert_eq!(bar.beat_at(voice, beat.center_x), Some(beat.beat_index));
                        assert_eq!(bar.string_at(y), 1);
                        assert_eq!(bar.string_at(bar.string_y(bar.strings) + 100.0), bar.strings);
                    }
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
        let view = ScreenView { track: 0, all_tracks: true, standard: true, horizontal: false, multirests: false, chord_diagrams: false };
        let pages = render_screen(&score, view, &BTreeSet::new());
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
    fn the_cursor_place_of_every_note_is_where_its_number_is_drawn() {
        let score = band();
        for all_tracks in [false, true] {
            let view = ScreenView { track: 0, all_tracks, standard: true, horizontal: false, multirests: false, chord_diagrams: false };
            for page in render_screen(&score, view, &BTreeSet::new()) {
                for (strip, bar) in page.strips.iter().flat_map(|s| s.bars.iter().map(move |b| (s, b))) {
                    let beats = &score.tracks[strip.track_index].bars[bar.bar_index].voices[0].beats;
                    for note in bar.beats.iter().flat_map(|b| beats[b.beat_index].notes.iter().map(move |n| (b.center_x, n.string))) {
                        let (x, y) = (note.0, bar.string_y(note.1));
                        let drawn = |op: &Op| matches!(op, Op::Text { x: tx, baseline_y, font_size, .. } if (tx - x).abs() < 0.1 && (y..y + font_size / 2.0).contains(baseline_y));
                        assert!(page.ops.iter().any(drawn), "bar {} string {}", bar.bar_index, note.1);
                    }
                }
            }
        }
    }

    #[test]
    fn the_horizontal_view_is_one_system_with_every_bar_in_order() {
        let score = band();
        for all_tracks in [false, true] {
            let pages = render_screen(
                &score,
                ScreenView { track: 0, all_tracks, standard: true, horizontal: true, multirests: false, chord_diagrams: false },
                &BTreeSet::new(),
            );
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
        let pages = render_screen(
            &score,
            ScreenView { track, all_tracks: false, standard: true, horizontal: false, multirests: false, chord_diagrams: false },
            &BTreeSet::new(),
        );
        for syllable in ["la", "sol"] {
            let (_, y) = with_texts.iter().find(|(t, _)| t.starts_with(syllable)).unwrap();
            assert!(*y > pages[0].strips[0].bars[0].bottom * PAGE_SCALE, "{syllable} sits below the stems");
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

    /// One guitar track of `bars` bars: each is a rest-only bar, or a bar that plays when listed in `plays`.
    fn sparse(bars: usize, plays: &[usize]) -> guitarcraft_model::Score {
        use guitarcraft_model::{Bar, Beat, MasterBar, Note, Score, Track, Voice};
        let beat = |play: bool| match play {
            true => Beat { notes: vec![Note { string: 1, fret: 3, ..Note::default() }], ..Beat::default() },
            false => Beat { is_rest: true, ..Beat::default() },
        };
        let master_bars = (0..bars).map(|i| MasterBar { index: i32::try_from(i).unwrap(), ..MasterBar::default() }).collect();
        let bars = (0..bars)
            .map(|i| Bar { master_bar_index: i32::try_from(i).unwrap(), voices: vec![Voice { beats: vec![beat(plays.contains(&i))] }] })
            .collect();
        Score { master_bars, tracks: vec![Track { strings: vec![64, 59, 55, 50, 45, 40], bars, ..Track::default() }], ..Score::default() }
    }

    fn view(multirests: bool, chord_diagrams: bool) -> ScreenView {
        ScreenView { track: 0, all_tracks: false, standard: true, horizontal: false, multirests, chord_diagrams }
    }

    #[test]
    fn empty_bars_fold_into_one_bar_that_knows_how_many_it_stands_for() {
        let score = sparse(10, &[0, 7, 8, 9]);
        let bars = |on: bool| {
            render_screen(&score, view(on, false), &BTreeSet::new()).into_iter().flat_map(|p| p.strips).flat_map(|s| s.bars).collect::<Vec<_>>()
        };
        assert_eq!(bars(false).len(), 10);
        let folded = bars(true);
        assert_eq!(folded.iter().map(|b| (b.bar_index, b.rest_bars)).collect::<Vec<_>>(), [(0, 1), (1, 6), (7, 1), (8, 1), (9, 1)]);
        let rest = &folded[1];
        assert!(rest.width >= 96.0 && folded.windows(2).all(|w| w[0].x < w[1].x || w[0].top < w[1].top));
        let count = |on: bool| {
            let pages = render_screen(&score, view(on, false), &BTreeSet::new());
            pages.iter().flat_map(|p| &p.ops).filter(|op| matches!(op, Op::Text { text, bold: true, .. } if text == "6")).count()
        };
        assert_eq!(count(false), 0);
        assert!(count(true) >= 2, "the count over the staff and on the tablature");
        // Several tracks never fold: each would need its own run.
        let mut many = score.clone();
        many.tracks.push(many.tracks[0].clone());
        let all = ScreenView { all_tracks: true, ..view(true, false) };
        assert!(render_screen(&many, all, &BTreeSet::new()).iter().flat_map(|p| &p.strips).flat_map(|s| &s.bars).all(|b| b.rest_bars == 1));
    }

    #[test]
    fn a_chord_diagram_stands_over_its_beat_and_makes_room_above_the_system() {
        let mut score = sparse(2, &[0, 1]);
        score.tracks[0].bars[1].voices[0].beats[0].chord_name = Some("Am".to_owned());
        let first_bar = |on: bool| render_screen(&score, view(false, on), &BTreeSet::new())[0].strips[0].bars[0].top;
        assert!(first_bar(true) > first_bar(false), "the system is taller by the diagram");
        let ops = |on: bool| render_screen(&score, view(false, on), &BTreeSet::new()).remove(0).ops;
        let dots = |ops: &[Op]| ops.iter().filter(|op| matches!(op, Op::Circle { fill: Some(_), radius, .. } if *radius < 1.5)).count();
        assert!(dots(&ops(true)) >= 3, "the fingering of Am");
        assert_eq!(dots(&ops(false)), 0);
        let page = &render_screen(&score, view(false, true), &BTreeSet::new())[0];
        let bar = &page.strips[0].bars[1];
        let name = page.ops.iter().find_map(|op| match op {
            Op::Text { x, baseline_y, text, .. } if text == "Am" => Some((*x, *baseline_y)),
            _ => None,
        });
        let (x, y) = name.unwrap();
        assert!(y < bar.top && bar.beats[0].x - 4.0 <= x && x <= bar.beats[0].x + bar.beats[0].width, "the name sits over the beat");
        let plain = texts(&render_annotated(&score, 0, true, PageSize::A4));
        assert!(plain.iter().any(|(t, _)| t == "Am"), "the other drawings keep the chord as text");
    }
}
