//! Pages of a track: header, systems of notation and tablature, footer. Floats follow the Kotlin order of operations.

use std::collections::{BTreeMap, BTreeSet, HashMap};

use guitarcraft_model::theory::{ChordDiagramShape, find_chord_diagram};
use guitarcraft_model::{
    BarlineStyle, Beat, Duration, ForcedAccidental, MasterBar, Note, Score, SlideType, TimeSignature, Track, lyric_syllables_by_beat,
};
use guitarcraft_notation::{
    BarLayout, BeamGroup, BeatLayout, MultirestGroup, NoteLayout, PercussionNoteHead, ScoreLayout, SystemLayout, TupletSpan, beam_count,
    collapse_multirests, dynamic_marks, layout, layout_all, midi_to_stave_pitch, multirest_groups, percussion_piece,
};

use crate::{Anchor, BarBox, BeatBox, Document, Op, PageSize, ScreenPage, ScreenView, Stroke, TrackStrip, estimate_text_width, take_utf16};

const COLOR_BG: u32 = 0xFF_FFFF;
/// The colour of the notation, for painters that recolour the page.
pub const COLOR_TEXT: u32 = 0x11_1827;
const COLOR_MUTED: u32 = 0x4B_5563;
const COLOR_LINE: u32 = 0x6B_7280;
const COLOR_BARLINE: u32 = 0x37_4151;
const COLOR_ACCENT: u32 = 0x1D_4ED8;
const COLOR_BEND: u32 = 0xB4_5309;
const COLOR_ARTICULATION: u32 = 0x1F_2937;

/// Pages are laid out in units of their own, with more room than points give, and exported this much smaller.
pub const PAGE_SCALE: f32 = 0.72;
const MARGIN_X: f32 = 50.0;
const NOTATION_STEP: f32 = 3.2;
const STAFF_SPACE: f32 = NOTATION_STEP * 2.0;
const NOTATION_HEIGHT: f32 = NOTATION_STEP * 8.0;
const NOTATION_TO_TAB_GAP: f32 = 26.0;
const OCTAVE_SIGN_FONT: f32 = 8.0;
const OCTAVE_SIGN_TREBLE_STEPS: f32 = 9.5;
const OCTAVE_SIGN_BASS_STEPS: f32 = 6.2;
/// How far notes may reach above the top staff line before the marks there rise.
const MARKS_FREE: f32 = 3.0;
/// Least room between the lowest note and the highest fret number or mark of the tablature, which drops to keep it.
const TAB_CLEAR: f32 = 4.0;
const GRAND_STAFF_GAP: f32 = 25.6;
const TAB_LINE_SPACING: f32 = STAFF_SPACE * 1.5;
const TAB_FONT: f32 = 11.0;
/// How far over the top tablature line bends end.
const BEND_TOP: f32 = STAFF_SPACE * 3.0;
const BEND_LABEL_ROW: f32 = 6.5;
/// Room under the tablature, and how far under it dynamic marks and lyrics start: the tablature alone has the rhythm there.
const BELOW_SPACE: f32 = 14.0;
const BELOW_SPACE_TAB_ONLY: f32 = 34.0;
const FOOTER_BOTTOM_PAD: f32 = 50.0;
const TITLE_BASELINE: f32 = 64.0;
const ARTIST_BASELINE: f32 = 84.0;
/// Line widths: staff and string lines, the line at the left of a system, barlines and the thick part of a repeat or final one.
const STAFF_LINE: f32 = 0.35;
const SYSTEM_LINE: f32 = 1.15;
const BARLINE: f32 = 1.0;
const THICK_BARLINE: f32 = 3.2;
/// How far inside its bar the thick and the thin line of a repeat or final barline stand; the thick one ends where a plain one does.
const THICK_BARLINE_INSET: f32 = 1.1;
const THIN_BARLINE_INSET: f32 = 5.9;
const LEDGER_LINE: f32 = 0.85;
/// How far ledger lines go beyond the head; their round ends add half their width.
const LEDGER_OVERHANG: f32 = 0.9;
const HEAD_RX: f32 = 4.2;
const HEAD_RY: f32 = 2.9;
const HEAD_ANGLE: f32 = -20.0;
/// Half the width of a head, as tilted, and of a whole note's.
const HEAD_HALF: f32 = 4.1;
const WHOLE_HEAD_HALF: f32 = 5.4;
/// How far the second of two heads a step apart stands right of the first: in a chord, and between two voices.
const HEAD_NUDGE: f32 = 7.4;
const VOICE_SHIFT: f32 = 8.6;
const STEM_WIDTH: f32 = 0.85;
/// From the middle of a head to its stem.
const STEM_X: f32 = 3.65;
/// From the last head to the end of the stem; under a beam the shortest one is at least the second.
const STEM_LENGTH: f32 = 21.8;
const BEAMED_STEM_LENGTH: f32 = 17.0;
const BEAM_THICKNESS: f32 = 3.2;
/// From one beam or flag to the next.
const BEAM_STEP: f32 = 4.86;
/// From the outermost note, stem or beam to a tuplet bracket.
const TUPLET_GAP: f32 = 6.0;
/// Accidentals nearer than this many steps stand in columns, so far apart.
const ACCIDENTAL_STEPS: i32 = 4;
const ACCIDENTAL_COLUMN: f32 = 7.4;
/// How much taller a system with dynamic marks is.
const DYNAMICS_ROW: f32 = 10.0;
/// Lyrics rows shown under the tablature, as in the Kotlin screen view, and the distance between their baselines.
const LYRIC_LINES: usize = 2;
const LYRIC_ROW: f32 = 12.0;
const LYRIC_FONT: f32 = 8.0;
const LYRIC_MIN_FONT: f32 = 5.5;
/// Room for the track's name when several tracks are shown.
const HEADING_HEIGHT: f32 = 12.0;
/// How far a bar's hit box reaches above its first staff.
const BAR_BOX_ABOVE: f32 = 14.0;
/// How much taller the row of chord names is when a chord diagram stands over a beat of the system.
const DIAGRAM_SHIFT: f32 = 36.0;
const TREBLE_CLEF: [[f32; 9]; 7] = [
    [1.3, 1.32, -0.45, 0.62, -0.3, 0.7, 0.82, 1.5, 0.84],
    [2.0, 1.5, 0.84, 2.85, 0.84, 2.8, -0.95, 1.5, -0.95],
    [2.1, 1.5, -0.95, -0.2, -0.95, -0.2, 0.95, 1.05, 2.0],
    [1.7, 1.05, 2.0, 1.9, 2.65, 2.15, 3.5, 1.8, 4.1],
    [1.3, 1.8, 4.1, 1.5, 4.5, 1.05, 3.6, 1.12, 2.9],
    [1.2, 1.12, 2.9, 1.25, 1.6, 1.6, -0.2, 1.8, -1.5],
    [1.2, 1.8, -1.5, 2.0, -2.6, 0.75, -2.85, 0.62, -2.1],
];
const BASS_CLEF: [[f32; 9]; 2] = [[1.2, 0.2, 0.1, 0.3, 1.0, 1.95, 1.35, 2.0, -0.05], [2.0, 2.0, -0.05, 2.0, -1.2, 1.1, -2.0, 0.1, -2.45]];
const NOTE_NAMES: [&str; 12] = ["C", "C#", "D", "D#", "E", "F", "F#", "G", "G#", "A", "A#", "B"];

#[allow(clippy::cast_precision_loss)]
fn fl(v: i32) -> f32 {
    v as f32
}

#[allow(clippy::cast_precision_loss)]
fn fu(v: usize) -> f32 {
    v as f32
}

/// The display list for `track_index` (the first track when there is no such track), with standard notation above the
/// tablature when `standard_notation` is set and the track is not drums.
///
/// This is the drawing of the Kotlin app's SVG and PDF writers, byte for byte: no lyrics, grace notes or fingerings.
/// [`render_annotated`] adds them.
pub fn render(score: &Score, track_index: usize, standard_notation: bool, page_size: PageSize) -> Document {
    document(score, track_index, (standard_notation, false), page_size)
}

/// [`render`] plus the lyrics under the tablature, grace notes, fingerings and the drum staff, as the Kotlin app's screen
/// and PNG draw them.
pub fn render_annotated(score: &Score, track_index: usize, standard_notation: bool, page_size: PageSize) -> Document {
    document(score, track_index, (standard_notation, true), page_size)
}

fn document(score: &Score, track_index: usize, shown: (bool, bool), page_size: PageSize) -> Document {
    let (pages, _) = paged(score, track_index, shown, Screen::default(), page_size);
    Document { page_size, pages: pages.into_iter().map(|ops| ops.into_iter().map(|op| op.scaled(PAGE_SCALE)).collect()).collect() }
}

/// Width and height of a page in the units it is laid out in.
fn page_units(page_size: PageSize) -> (f32, f32) {
    (fl(page_size.width_pt()) / PAGE_SCALE, fl(page_size.height_pt()) / PAGE_SCALE)
}

/// What the screen shows, as [`render_annotated`] draws it, with where its bars and beats are, for pointing at the score.
/// The units are those of the layout, not points. One track comes on A4 pages; several tracks one page a system, as tall as it needs; the horizontal view is one page
/// with a single system, as wide as it needs. The tracks of `hidden` are left out when several are shown; every index
/// stays the score's own.
pub fn render_screen(score: &Score, view: ScreenView, hidden: &BTreeSet<usize>) -> Vec<ScreenPage> {
    let many = view.all_tracks && score.tracks.len() > 1;
    if many || view.horizontal {
        return continuous(score, view, hidden, many);
    }
    let (pages, maps) = paged(score, view.track, (view.standard, true), Screen::of(view), PageSize::A4);
    let (width, height) = page_units(PageSize::A4);
    let strip = |bars| TrackStrip { track_index: view.track, top: 0.0, bottom: height, bars };
    pages.into_iter().zip(maps).map(|(ops, bars)| ScreenPage { width, height, ops, strips: vec![strip(bars)] }).collect()
}

/// What only the screen adds to a page.
#[derive(Clone, Copy, Default)]
struct Screen {
    multirests: bool,
    chord_diagrams: bool,
}

impl Screen {
    fn of(view: ScreenView) -> Self {
        Self { multirests: view.multirests, chord_diagrams: view.chord_diagrams }
    }
}

/// `track` laid out to `width`, with its runs of empty bars folded when the screen asks for it.
fn laid_out<'a>(score: &'a Score, track: &'a Track, width: f32, screen: Screen) -> (ScoreLayout<'a>, BTreeMap<usize, MultirestGroup>) {
    let layout = layout(score, track, width);
    if !screen.multirests {
        return (layout, BTreeMap::new());
    }
    let groups = multirest_groups(score, track);
    (collapse_multirests(layout, &groups, width), groups)
}

fn paged(score: &Score, track_index: usize, (standard, cues): (bool, bool), screen: Screen, page_size: PageSize) -> (Vec<Vec<Op>>, Vec<Vec<BarBox>>) {
    let (page_width, page_height) = page_units(page_size);
    let content_width = (page_width - MARGIN_X * 2.0).max(120.0);
    let track = score.tracks.get(track_index).or_else(|| score.tracks.first());
    let laid = track.map(|t| laid_out(score, t, content_width, screen));
    let strip = track.zip(laid.as_ref()).map(|(t, (l, groups))| Strip::new(score, t, l, (standard, cues)).on_screen(screen, groups.clone()));
    let info = track_info(score, track);

    let mut systems: Vec<Vec<Placed<'_>>> = vec![Vec::new()];
    let mut cursor = header_height(score);
    for system in strip.iter().flat_map(|s| s.layout.systems.iter().map(move |sys| (s, sys))) {
        let (strip, system) = system;
        let height = strip.height(system);
        if systems.last().is_some_and(|page| !page.is_empty()) && cursor + height > page_height - FOOTER_BOTTOM_PAD {
            systems.push(Vec::new());
            cursor = 52.0;
        }
        if let Some(page) = systems.last_mut() {
            page.push(strip.place(system, cursor, content_width));
        }
        cursor += height;
    }

    let count = systems.len();
    systems
        .iter()
        .enumerate()
        .map(|(index, systems)| {
            let mut p = Painter::default();
            header(&mut p, score, &info, page_width, index);
            match &strip {
                Some(strip) if !systems.is_empty() => systems.iter().for_each(|sys| strip.system(&mut p, sys)),
                _ if index == 0 => p.text(MARGIN_X, 160.0, "No bars to display.", 13.0, plain(COLOR_MUTED)),
                _ => {}
            }
            let footer = format!("Page {} / {count}", index + 1);
            p.text(page_width / 2.0, page_height - 25.0, footer, 11.0, (false, COLOR_MUTED, Anchor::Center));
            (p.ops, p.bars)
        })
        .unzip()
}

fn continuous(score: &Score, view: ScreenView, hidden: &BTreeSet<usize>, many: bool) -> Vec<ScreenPage> {
    let page_width = page_units(PageSize::A4).0;
    let content_width = page_width - MARGIN_X * 2.0;
    let system_width = if view.horizontal { f32::MAX } else { content_width };
    let shown: Vec<(usize, &Track)> =
        score.tracks.iter().enumerate().filter(|(i, _)| if many { !hidden.contains(i) } else { *i == view.track }).collect();
    let screen = Screen::of(view);
    let laid: Vec<(ScoreLayout<'_>, BTreeMap<usize, MultirestGroup>)> = if many {
        layout_all(score, shown.iter().map(|(_, t)| *t), system_width).into_iter().map(|l| (l, BTreeMap::new())).collect()
    } else {
        shown.iter().map(|(_, t)| laid_out(score, t, system_width, screen)).collect()
    };
    let strips: Vec<(usize, Strip<'_>)> = shown
        .iter()
        .zip(&laid)
        .enumerate()
        .map(|(row, (&(i, track), (layout, groups)))| {
            let mut strip = Strip::new(score, track, layout, (view.standard, true)).on_screen(screen, groups.clone());
            strip.is_first = row == 0;
            strip.heading = many.then(|| (format!("{}. {}", i + 1, track.name.trim()), i == view.track));
            (i, strip)
        })
        .collect();
    let info = track_info(score, shown.first().filter(|_| !many).map(|(_, t)| *t));
    let count = laid.iter().map(|(l, _)| l.systems.len()).max().unwrap_or(0);

    let mut pages = Vec::with_capacity(count.max(1));
    for index in 0..count.max(1) {
        let mut p = Painter::default();
        let mut y = 8.0;
        if index == 0 {
            header(&mut p, score, &info, page_width, 0);
            y = header_height(score);
        }
        let mut boxes = Vec::with_capacity(strips.len());
        let mut width = content_width;
        for (track_index, strip) in &strips {
            let Some(system) = strip.layout.systems.get(index) else { continue };
            let placed = strip.place(system, y, if view.horizontal { system.width } else { content_width });
            width = width.max(placed.width);
            strip.system(&mut p, &placed);
            let top = y;
            y += strip.height(system);
            boxes.push(TrackStrip { track_index: *track_index, top, bottom: y, bars: std::mem::take(&mut p.bars) });
        }
        if boxes.is_empty() {
            p.text(MARGIN_X, 160.0, "No bars to display.", 13.0, plain(COLOR_MUTED));
            y = y.max(200.0);
        }
        // One line down the left edge joins the tracks of a system.
        let edges = boxes.first().and_then(|b| b.bars.first()).zip(boxes.last().and_then(|b| b.bars.first()));
        if let Some((first, last)) = edges.filter(|_| many) {
            let top = first.top + BAR_BOX_ABOVE;
            p.fill_rect(MARGIN_X - SYSTEM_LINE / 2.0, top, SYSTEM_LINE, last.string_y(last.strings) - top, COLOR_BARLINE);
        }
        pages.push(ScreenPage { width: width + MARGIN_X * 2.0, height: y + 8.0, ops: p.ops, strips: boxes });
    }
    pages
}

fn info_baseline(score: &Score) -> f32 {
    if score.artist.trim().is_empty() { 88.0 } else { 106.0 }
}

fn header_height(score: &Score) -> f32 {
    info_baseline(score) + 12.0
}

/// Title, artist and `info` on the first page; a running title on the others. Text wider than the page is made smaller.
fn header(p: &mut Painter, score: &Score, info: &str, page_width: f32, index: usize) {
    let right_edge = page_width - MARGIN_X;
    let title = match score.title.trim() {
        "" => "Untitled Score",
        t => t,
    };
    let artist = score.artist.trim();
    let mut line = |x: f32, y: f32, text: &str, size: f32, style: (bool, u32, Anchor)| {
        let width = estimate_text_width(text, size, style.0).max(1.0);
        p.text(x, y, text, size.min(size * (right_edge - MARGIN_X) / width), style);
    };
    if index == 0 {
        let centre = page_width / 2.0;
        line(centre, TITLE_BASELINE, title, 24.0, bold_centered(COLOR_TEXT));
        if !artist.is_empty() {
            line(centre, ARTIST_BASELINE, artist, 13.0, (false, COLOR_MUTED, Anchor::Center));
        }
        line(MARGIN_X, info_baseline(score), info, 11.0, plain(COLOR_MUTED));
    } else {
        let running = if artist.is_empty() { title.to_owned() } else { format!("{title} - {artist}") };
        line(MARGIN_X, 36.0, &running, 10.0, plain(COLOR_MUTED));
    }
}

fn track_info(score: &Score, track: Option<&Track>) -> String {
    let Some(t) = track else { return format!("Tempo: {} BPM", score.tempo) };
    let name = match t.name.trim() {
        "" => format!("Track {}", t.index.wrapping_add(1)),
        n => n.to_owned(),
    };
    format!("{name}  |  {}  |  {} BPM", tuning(t), score.tempo)
}

#[derive(Default)]
struct Painter {
    ops: Vec<Op>,
    bars: Vec<BarBox>,
}

impl Painter {
    fn rect(&mut self, x: f32, y: f32, width: f32, height: f32, fill: Option<u32>, stroke: Option<Stroke>) {
        self.ops.push(Op::Rect { x, y, width, height, fill, stroke });
    }

    fn fill_rect(&mut self, x: f32, y: f32, width: f32, height: f32, fill: u32) {
        self.rect(x, y, width, height, Some(fill), None);
    }

    fn line(&mut self, x1: f32, y1: f32, x2: f32, y2: f32, color: u32, width: f32) {
        self.ops.push(Op::Line { x1, y1, x2, y2, color, width });
    }

    /// A thick line with upright ends, `width` measured upright.
    fn beam(&mut self, x1: f32, y1: f32, x2: f32, y2: f32, color: u32, width: f32) {
        self.ops.push(Op::Beam { x1, y1, x2, y2, color, width });
    }

    fn dot(&mut self, cx: f32, cy: f32, radius: f32, fill: u32) {
        self.ops.push(Op::Circle { cx, cy, radius, fill: Some(fill), stroke: None });
    }

    fn quad(&mut self, p: [f32; 6], color: u32, width: f32) {
        let [x0, y0, cx, cy, x1, y1] = p;
        self.ops.push(Op::Quad { x0, y0, cx, cy, x1, y1, color, width });
    }

    fn cubic(&mut self, p: [f32; 8], color: u32, width: f32) {
        let [x0, y0, c1x, c1y, c2x, c2y, x1, y1] = p;
        self.ops.push(Op::Cubic { x0, y0, c1x, c1y, c2x, c2y, x1, y1, color, width });
    }

    fn text(&mut self, x: f32, baseline_y: f32, text: impl Into<String>, font_size: f32, style: (bool, u32, Anchor)) {
        let (bold, color, anchor) = style;
        self.ops.push(Op::Text { x, baseline_y, text: text.into(), font_size, bold, color, anchor });
    }
}

const fn plain(color: u32) -> (bool, u32, Anchor) {
    (false, color, Anchor::Left)
}

const fn bold(color: u32) -> (bool, u32, Anchor) {
    (true, color, Anchor::Left)
}

const fn bold_centered(color: u32) -> (bool, u32, Anchor) {
    (true, color, Anchor::Center)
}

struct Placed<'a> {
    y_top: f32,
    above_space: f32,
    rows: MarkRows,
    /// How far the marks above the staff rise to clear the notes.
    rise: f32,
    /// How far the tablature moves down to clear the notes.
    drop: f32,
    system: &'a SystemLayout<'a>,
    width: f32,
    x_scale: f32,
}

/// One track's share of every system.
struct Strip<'a> {
    score: &'a Score,
    track: &'a Track,
    layout: &'a ScoreLayout<'a>,
    tab_strings: i32,
    standard: bool,
    grand_staff: bool,
    cues: bool,
    /// Per shown lyrics line: (bar, beat) -> syllable.
    lyrics: Vec<HashMap<(usize, usize), &'a str>>,
    /// (bar, beat of voice 1) -> dynamic mark.
    dynamics: HashMap<(usize, usize), &'static str>,
    /// Whether this is the top track, which carries the bar numbers, markers, directions, endings and repeat counts.
    is_first: bool,
    /// The track's name above its staff and whether it is the active one, when several tracks are shown.
    heading: Option<(String, bool)>,
    /// The runs of empty bars drawn as one bar, by their first bar.
    rests: BTreeMap<usize, MultirestGroup>,
    /// Whether a chord diagram stands over each beat that names a chord.
    diagrams: bool,
}

/// How far above the notes each row of marks over a system stands, from the nearest up, and the `height` of them all.
#[derive(Clone, Copy)]
struct MarkRows {
    text: f32,
    tempo: f32,
    ending: f32,
    marker: f32,
    directions: f32,
    height: f32,
}

/// Where one system's staves sit.
struct Staves {
    rows: MarkRows,
    top: f32,
    /// The line the marks above the staff stand on: `top`, raised over notes above the staff.
    marks: f32,
    notation_mid: f32,
    bass_top: Option<f32>,
    tab_top: f32,
    tab_bottom: f32,
}

impl Staves {
    fn bass_mid(&self) -> Option<f32> {
        self.bass_top.map(|t| t + 4.0 * NOTATION_STEP)
    }

    fn notation_mids(&self) -> Vec<f32> {
        std::iter::once(self.notation_mid).chain(self.bass_mid()).collect()
    }
}

impl<'a> Strip<'a> {
    fn new(score: &'a Score, track: &'a Track, layout: &'a ScoreLayout<'a>, (standard_notation, cues): (bool, bool)) -> Self {
        let standard = standard_notation && (cues || !track.is_percussion);
        let lyrics = track.lyrics.iter().take(if cues { LYRIC_LINES } else { 0 });
        Self {
            score,
            track,
            layout,
            tab_strings: if track.strings.is_empty() { 6 } else { i32::try_from(track.strings.len()).unwrap_or(i32::MAX) },
            standard,
            grand_staff: standard && layout.grand_staff,
            cues,
            lyrics: lyrics.map(|l| lyric_syllables_by_beat(track, l).into_iter().collect()).collect(),
            dynamics: dynamic_marks(track),
            is_first: true,
            heading: None,
            rests: BTreeMap::new(),
            diagrams: false,
        }
    }

    /// What only the screen shows: `rests` as multi-bar rests (the layout is folded already) and the chord diagrams.
    fn on_screen(mut self, screen: Screen, rests: BTreeMap<usize, MultirestGroup>) -> Self {
        self.rests = rests;
        self.diagrams = screen.chord_diagrams;
        self
    }

    /// The bars `bar` stands for when it is a multi-bar rest.
    fn rest_bars(&self, bar: &BarLayout<'_>) -> Option<usize> {
        self.rests.get(&bar.bar_index).map(|g| g.count).filter(|&n| n > 1)
    }

    fn has_diagram(&self, bar: &BarLayout<'_>) -> bool {
        self.diagrams && bar.beats.iter().any(|bl| bl.beat.chord_name.as_deref().and_then(find_chord_diagram).is_some())
    }

    /// Stacks the rows of marks above the staff that `system` has.
    fn mark_rows(&self, system: &SystemLayout<'_>) -> MarkRows {
        // Over the bar numbers, palm mutes and vibrato.
        let mut y = 15.0;
        let mut row = |height: f32, shown: &dyn Fn(&BarLayout<'_>) -> bool| {
            let at = y;
            if system.bars.iter().any(shown) {
                y += height;
            }
            at
        };
        let named = |bl: &BeatLayout<'_>| not_blank(bl.beat.chord_name.as_deref()) || not_blank(bl.beat.text.as_deref());
        let diagram = if system.bars.iter().any(|b| self.has_diagram(b)) { DIAGRAM_SHIFT } else { 0.0 };
        let text = row(10.0 + diagram, &|b| b.beats.iter().any(named));
        let tempo = row(10.0, &|b| b.beats.iter().any(|bl| bl.beat.automation.is_some_and(|a| a.tempo_bpm.is_some())));
        let ending = row(14.0, &|b| self.is_first && b.master_bar.alternate_ending_mask != 0);
        let marker = row(11.0, &|b| self.is_first && b.master_bar.marker.is_some());
        let directions = row(13.0, &|b| self.is_first && !b.master_bar.directions.is_empty());
        MarkRows { text, tempo, ending, marker, directions, height: y + 6.0 }
    }

    fn above_space(&self, system: &SystemLayout<'_>, rise: f32) -> f32 {
        self.mark_rows(system).height + rise + if self.heading.is_some() { HEADING_HEIGHT } else { 0.0 }
    }

    /// Room under the tablature without dynamic marks and lyrics; their first baseline is as far under it.
    fn below_space(&self) -> f32 {
        if self.standard { BELOW_SPACE } else { BELOW_SPACE_TAB_ONLY }
    }

    /// How far fret numbers, hammer-ons, bends and right-hand fingers reach above the top tablature line.
    fn tab_reach(&self, bar: &BarLayout<'_>) -> f32 {
        let reach = |bl: &BeatLayout<'_>| {
            let bends = bl.notes.iter().filter_map(|n| bend_text(n.note)).collect::<BTreeSet<_>>().len();
            if bends > 0 {
                BEND_TOP + 6.0 + (fu(bends) - 1.0) * BEND_LABEL_ROW
            } else if bl.notes.iter().any(|n| n.note.string == 1 && n.note.effects.hammer_on_pull_off) {
                13.0
            } else if self.cues && bl.notes.iter().any(|n| n.note.effects.right_finger.is_some()) {
                10.0
            } else {
                4.0
            }
        };
        voices(bar).flat_map(|v| v.beats).map(reach).fold(4.0, f32::max)
    }

    /// How far the notes of `system` reach above its top line past what the marks there leave free, and below its bottom staff
    /// line past what the tablature leaves free: they are drawn with the top line at 0, at a scale of 1, and their outermost
    /// ink is taken.
    fn notes_reach(&self, system: &SystemLayout<'_>) -> (f32, f32) {
        if !self.standard {
            return (system.bars.iter().map(|b| self.tab_reach(b)).fold(MARKS_FREE, f32::max) - MARKS_FREE, 0.0);
        }
        let cue = GraceCtx { track: self.track, bass_clef: self.layout.use_bass_clef, octave_clef: self.layout.octave_clef, enabled: self.cues };
        let mid = 4.0 * NOTATION_STEP;
        let bass_top = NOTATION_HEIGHT + GRAND_STAFF_GAP;
        let notation_bottom = if self.grand_staff { bass_top } else { 0.0 } + NOTATION_HEIGHT;
        let (mut rise, mut drop) = (0.0f32, 0.0f32);
        for bar in system.bars.iter().filter(|b| self.rest_bars(b).is_none()) {
            let mut p = Painter::default();
            if self.grand_staff {
                notation_bar(&mut p, &bar.on_staff(false), (0.0, 1.0), mid, true, &cue);
                notation_bar(&mut p, &bar.on_staff(true), (0.0, 1.0), bass_top + mid, true, &cue);
            } else {
                notation_bar(&mut p, bar, (0.0, 1.0), mid, false, &cue);
            }
            let (top, bottom) =
                p.ops.iter().map(ink_extent).fold((0.0, 0.0), |(top, bottom): (f32, f32), (from, to)| (top.min(from), bottom.max(to)));
            rise = rise.max(-top - MARKS_FREE);
            drop = drop.max(bottom - notation_bottom + self.tab_reach(bar) + TAB_CLEAR - NOTATION_TO_TAB_GAP);
        }
        (rise, drop)
    }

    fn tab_height(&self) -> f32 {
        fl(self.tab_strings - 1) * TAB_LINE_SPACING
    }

    /// The room `system` needs for its dynamic marks.
    fn dynamics_row(&self, system: &SystemLayout<'_>) -> f32 {
        let marked = |b: &BarLayout<'_>| b.beats.iter().any(|bl| self.dynamics.contains_key(&(b.bar_index, bl.beat_index)));
        if system.bars.iter().any(marked) { DYNAMICS_ROW } else { 0.0 }
    }

    fn height(&self, system: &SystemLayout<'_>) -> f32 {
        let notation_block = if !self.standard {
            0.0
        } else if self.grand_staff {
            2.0 * NOTATION_HEIGHT + GRAND_STAFF_GAP + NOTATION_TO_TAB_GAP
        } else {
            NOTATION_HEIGHT + NOTATION_TO_TAB_GAP
        };
        let (rise, drop) = self.notes_reach(system);
        let rows = self.dynamics_row(system) + fu(self.lyrics.len()) * LYRIC_ROW;
        self.above_space(system, rise) + notation_block + self.tab_height() + self.below_space() + rows + drop
    }

    /// `system` with its top at `y_top`, shrunk to `max_width` when it is wider.
    fn place(&self, system: &'a SystemLayout<'a>, y_top: f32, max_width: f32) -> Placed<'a> {
        let x_scale = if system.width > max_width && system.width > 0.0 { max_width / system.width } else { 1.0 };
        let (rise, drop) = self.notes_reach(system);
        Placed {
            y_top,
            above_space: self.above_space(system, rise),
            rows: self.mark_rows(system),
            rise,
            drop,
            system,
            width: system.width * x_scale,
            x_scale,
        }
    }

    fn staves(&self, sys: &Placed<'_>) -> Staves {
        let top = sys.y_top + sys.above_space;
        let bass_top = self.grand_staff.then_some(top + NOTATION_HEIGHT + GRAND_STAFF_GAP);
        let notation_bottom = bass_top.unwrap_or(top) + NOTATION_HEIGHT;
        let tab_top = if self.standard { notation_bottom + NOTATION_TO_TAB_GAP + sys.drop } else { top };
        Staves {
            rows: sys.rows,
            top,
            marks: top - sys.rise,
            notation_mid: top + 4.0 * NOTATION_STEP,
            bass_top,
            tab_top,
            tab_bottom: tab_top + self.tab_height(),
        }
    }

    fn system(&self, p: &mut Painter, sys: &Placed<'_>) {
        let (layout, st) = (self.layout, &self.staves(sys));
        if let Some((name, active)) = &self.heading {
            p.text(MARGIN_X + 5.0, sys.y_top + HEADING_HEIGHT - 2.0, name, 9.0, bold(if *active { COLOR_ACCENT } else { COLOR_MUTED }));
        }
        let end_x = MARGIN_X + sys.width;
        if self.standard {
            for top in std::iter::once(st.top).chain(st.bass_top) {
                for line in 0..5 {
                    let y = top + fl(line) * (NOTATION_STEP * 2.0);
                    p.line(MARGIN_X, y, end_x, y, COLOR_LINE, STAFF_LINE);
                }
            }
            if let Some(bass_top) = st.bass_top {
                brace(p, MARGIN_X - 5.5, st.top, bass_top + NOTATION_HEIGHT);
            }
        }
        for s in 0..self.tab_strings {
            let y = st.tab_top + fl(s) * TAB_LINE_SPACING;
            p.line(MARGIN_X, y, end_x, y, COLOR_LINE, STAFF_LINE);
        }
        p.fill_rect(MARGIN_X - SYSTEM_LINE / 2.0, st.top, SYSTEM_LINE, st.tab_bottom - st.top, COLOR_BARLINE);
        self.clef_and_tab_label(p, layout, sys.system.bars.first(), sys.x_scale, st);

        let bars = &sys.system.bars;
        let cue = GraceCtx { track: self.track, bass_clef: layout.use_bass_clef, octave_clef: layout.octave_clef, enabled: self.cues };
        let mut last_diagram_right = f32::NEG_INFINITY;
        for (i, bar) in bars.iter().enumerate() {
            let bar_x = MARGIN_X + bar.x * sys.x_scale;
            let bar_end_x = bar_x + bar.width * sys.x_scale;
            let prev = bar.bar_index.checked_sub(1).and_then(|i| self.score.master_bars.get(i));
            let first = i == 0;
            self.bar_header(p, bar, prev, first, layout.use_bass_clef, sys.x_scale, (bar_x, bar_end_x), st);
            self.barlines(p, &bar.master_bar, prev, (first, sys.x_scale), (bar_x, bar_end_x), st);
            if let Some(count) = self.rest_bars(bar) {
                self.multirest_bar(p, bar, prev, (count, first), (bar_x, bar_end_x), st);
            } else {
                if self.standard {
                    match st.bass_top {
                        None => notation_bar(p, bar, (bar_x, sys.x_scale), st.notation_mid, false, &cue),
                        Some(bass_top) => {
                            notation_bar(p, &bar.on_staff(false), (bar_x, sys.x_scale), st.notation_mid, true, &cue);
                            notation_bar(p, &bar.on_staff(true), (bar_x, sys.x_scale), bass_top + 4.0 * NOTATION_STEP, true, &cue);
                        }
                    }
                }
                let tab = Tab { bars, index: i, x_scale: sys.x_scale, strings: self.tab_strings, cues: self.cues, standard: self.standard, st };
                tab.draw(p, self.diagrams.then_some(&mut last_diagram_right));
                for bl in &bar.beats {
                    if let Some(mark) = self.dynamics.get(&(bar.bar_index, bl.beat_index)) {
                        let x = bar_x + bl.x_in_bar * sys.x_scale + 4.5 * sys.x_scale;
                        p.text(x, st.tab_bottom + self.below_space(), *mark, 8.0, bold_centered(COLOR_TEXT));
                    }
                }
                self.lyrics_bar(p, bars, i, sys.x_scale, st.tab_bottom + self.dynamics_row(sys.system));
            }
            p.bars.push(bar_box(bar, bar_x, (sys.x_scale, self.rest_bars(bar).unwrap_or(1)), self.tab_strings, st));
        }
    }

    /// The syllables of `bars[index]` under `bottom`, the end of its tablature and dynamic marks; one that would run into the next is shrunk, then cut.
    fn lyrics_bar(&self, p: &mut Painter, bars: &[BarLayout<'_>], index: usize, x_scale: f32, bottom: f32) {
        let bar = &bars[index];
        let origin_x = MARGIN_X + bar.x * x_scale;
        for (row, line) in self.lyrics.iter().enumerate() {
            let y = bottom + self.below_space() + fu(row) * LYRIC_ROW;
            let sung: Vec<(f32, &str)> =
                bar.beats.iter().filter_map(|bl| line.get(&(bar.bar_index, bl.beat_index)).map(|s| (origin_x + bl.x_in_bar * x_scale, *s))).collect();
            let bar_end = origin_x + bar.width * x_scale;
            for (i, &(x, syllable)) in sung.iter().enumerate() {
                let room = (sung.get(i + 1).map_or(bar_end, |n| n.0) - x - 1.0).max(4.0);
                let mut size = LYRIC_FONT;
                let width = estimate_text_width(syllable, size, false);
                if width > room {
                    size = (size * room / width).max(LYRIC_MIN_FONT);
                }
                let mut text = syllable;
                let mut chars = syllable.chars().count();
                while chars > 1 && estimate_text_width(text, size, false) > room {
                    chars -= 1;
                    text = take_utf16(syllable, syllable.chars().take(chars).map(char::len_utf16).sum());
                }
                p.text(x, y, text, size, plain(COLOR_TEXT));
            }
        }
    }

    /// A run of `count` empty bars as one bar: a bar of rest with end caps on each staff and its count over it, and on the
    /// tablature, between the clef or time signature and the barline.
    fn multirest_bar(
        &self,
        p: &mut Painter,
        bar: &BarLayout<'_>,
        prev: Option<&MasterBar>,
        (count, first): (usize, bool),
        (bar_x, bar_end_x): (f32, f32),
        st: &Staves,
    ) {
        let mb = &bar.master_bar;
        let key = fl(mb.key_signature.wrapping_abs().min(7));
        let later = bar.bar_index > 0;
        let left_pad = 14.0
            + if mb.is_repeat_start { 10.0 } else { 0.0 }
            + if later && mb.shows_time_signature_after(prev) { 26.0 } else { 0.0 }
            + if later && prev.is_some_and(|p| p.key_signature != mb.key_signature) { key * 8.0 } else { 0.0 }
            + if first { 34.0 + key * 8.0 + if later { 0.0 } else { 26.0 } } else { 0.0 };
        let right_pad = 12.0 + if mb.repeat_count > 0 { 10.0 } else { 0.0 };
        let from = bar_x + left_pad + 6.0;
        let to = (bar_end_x - (right_pad + 6.0)).max(from + 24.0);
        let middle = (from + to) / 2.0;
        let text = count.to_string();
        if self.standard {
            for mid in st.notation_mids() {
                p.line(from, mid - 5.0, from, mid + 5.0, COLOR_TEXT, 1.8);
                p.line(to, mid - 5.0, to, mid + 5.0, COLOR_TEXT, 1.8);
                p.line(from, mid, to, mid, COLOR_TEXT, 4.6);
                p.text(middle, mid - 4.0 * NOTATION_STEP - 3.0, &text, 9.0, bold_centered(COLOR_TEXT));
            }
        }
        let mid = (st.tab_top + st.tab_bottom) / 2.0;
        p.fill_rect(from - 2.0, mid - 5.0, to - from + 4.0, 10.0, COLOR_BG);
        p.line(from, mid - 4.0, from, mid + 4.0, COLOR_TEXT, 1.8);
        p.line(to, mid - 4.0, to, mid + 4.0, COLOR_TEXT, 1.8);
        p.line(from, mid, to, mid, COLOR_TEXT, 3.2);
        let pill = estimate_text_width(&text, 9.0, true) + 8.0;
        p.fill_rect(middle - pill / 2.0, mid - 5.5, pill, 11.0, COLOR_BG);
        p.text(middle, mid + 3.2, &text, 9.0, bold_centered(COLOR_TEXT));
    }

    fn clef_and_tab_label(&self, p: &mut Painter, layout: &ScoreLayout<'_>, first_bar: Option<&BarLayout<'_>>, x_scale: f32, st: &Staves) {
        if self.standard {
            let clef_x = MARGIN_X + 3.8 * x_scale;
            if layout.is_percussion {
                percussion_clef(p, clef_x, st.notation_mid);
            } else if layout.use_bass_clef {
                bass_clef(p, clef_x, st.notation_mid);
            } else {
                treble_clef(p, clef_x, st.notation_mid);
            }
            if layout.octave_clef {
                octave_sign(p, clef_x, st.notation_mid, layout.use_bass_clef);
            }
            if let Some(mid) = st.bass_mid() {
                bass_clef(p, clef_x, mid);
            }
            if let Some(bar) = first_bar.filter(|b| b.master_bar.key_signature != 0 && !layout.is_percussion) {
                let staves = std::iter::once((st.notation_mid, layout.use_bass_clef)).chain(st.bass_mid().map(|m| (m, true)));
                for (mid, bass) in staves {
                    key_signature(p, bar.master_bar.key_signature, bass, MARGIN_X + 25.0 * x_scale, mid, 7.0 * x_scale);
                }
            }
        }
        let tab_mid = (st.tab_top + st.tab_bottom) / 2.0;
        let pitch = ((st.tab_bottom - st.tab_top) * 0.26).max(6.0);
        for (i, letter) in ["T", "A", "B"].into_iter().enumerate() {
            p.text(MARGIN_X + 11.0 * x_scale, tab_mid + (fu(i) - 1.0) * pitch + pitch * 0.38, letter, pitch * 1.05, bold_centered(COLOR_MUTED));
        }
    }

    /// Bar number, section marker, directions and alternate endings above the bar.
    fn bar_marks(&self, p: &mut Painter, bar: &BarLayout<'_>, (bar_x, bar_end_x): (f32, f32), st: &Staves) {
        let mb = &bar.master_bar;
        p.text(bar_x, st.marks - 4.0, (bar.bar_index + 1).to_string(), 8.0, (false, COLOR_MUTED, Anchor::Center));
        if let Some(marker) = mb.marker.as_ref().map(|m| m.title.as_str()).filter(|t| !t.trim().is_empty()) {
            p.text(bar_x + 18.0, st.marks - st.rows.marker, take_utf16(marker, 28), 8.0, bold(COLOR_ACCENT));
        }
        directions(p, mb, bar_x, bar_end_x, st.marks - st.rows.directions - 3.0);
        if mb.alternate_ending_mask != 0 {
            let endings: Vec<String> = (1..=30).filter(|i| mb.alternate_ending_mask & (1 << (i - 1)) != 0).map(|i| format!("{i}.")).collect();
            if !endings.is_empty() {
                let y = st.marks - st.rows.ending - 9.0;
                p.line(bar_x, y, bar_x, y + 7.0, COLOR_BARLINE, 0.9);
                p.line(bar_x, y, (bar_x + 10.0).max(bar_end_x - 3.0), y, COLOR_BARLINE, 0.9);
                p.text(bar_x + 3.0, y + 8.0, endings.join(", "), 7.5, bold(COLOR_TEXT));
            }
        }
    }

    #[allow(clippy::too_many_arguments)]
    fn bar_header(
        &self,
        p: &mut Painter,
        bar: &BarLayout<'_>,
        prev: Option<&MasterBar>,
        first: bool,
        use_bass_clef: bool,
        x_scale: f32,
        (bar_x, bar_end_x): (f32, f32),
        st: &Staves,
    ) {
        let mb = &bar.master_bar;
        if self.is_first {
            self.bar_marks(p, bar, (bar_x, bar_end_x), st);
        }
        let ts_changed = mb.shows_time_signature_after(prev);
        let key_changed = prev.is_some_and(|p| p.key_signature != mb.key_signature);
        // A drum staff has no key signature.
        let key_count = if self.standard && self.track.is_percussion { 0 } else { mb.key_signature.wrapping_abs().min(7) };
        // After the dots of a repeat.
        let signatures_x = if mb.is_repeat_start { 15.0 } else { 5.0 };
        if !first && key_changed && self.standard && key_count > 0 {
            for (mid, bass) in std::iter::once((st.notation_mid, use_bass_clef)).chain(st.bass_mid().map(|m| (m, true))) {
                key_signature(p, mb.key_signature, bass, bar_x + signatures_x * x_scale, mid, 7.0 * x_scale);
            }
        }
        if ts_changed {
            let ts_x = if first {
                bar_x + (35.0 + fl(key_count) * 7.0) * x_scale
            } else {
                bar_x + (signatures_x + 9.0 + if key_changed { fl(key_count) * 7.0 } else { 0.0 }) * x_scale
            };
            time_signature(p, mb.time_signature, ts_x, (st.top, st.notation_mid), st, self.standard);
            if let Some(bass_top) = st.bass_top {
                time_signature(p, mb.time_signature, ts_x, (bass_top, bass_top + 4.0 * NOTATION_STEP), st, true);
            }
        }
    }

    fn barlines(
        &self,
        p: &mut Painter,
        mb: &MasterBar,
        prev: Option<&MasterBar>,
        (first, x_scale): (bool, f32),
        (bar_x, bar_end_x): (f32, f32),
        st: &Staves,
    ) {
        let mids = if self.standard { st.notation_mids() } else { Vec::new() };
        // Each staff has its own piece of the line.
        let staves: Vec<(f32, f32)> =
            mids.iter().map(|mid| (mid - 4.0 * NOTATION_STEP, mid + 4.0 * NOTATION_STEP)).chain([(st.tab_top, st.tab_bottom)]).collect();
        let barline = |p: &mut Painter, x: f32, width: f32| {
            for (top, bottom) in &staves {
                p.fill_rect(x - width / 2.0, *top, width, bottom - top, if width > BARLINE { COLOR_TEXT } else { COLOR_BARLINE });
            }
        };
        // `to_bar` is 1 when the repeated bar is right of the line, -1 when it is left of it.
        let repeat = |p: &mut Painter, x: f32, to_bar: f32| {
            barline(p, x + to_bar * THICK_BARLINE_INSET, THICK_BARLINE);
            barline(p, x + to_bar * THIN_BARLINE_INSET, BARLINE);
            let dot_x = x + to_bar * 9.2;
            for mid in &mids {
                p.dot(dot_x, mid - NOTATION_STEP, 1.3, COLOR_TEXT);
                p.dot(dot_x, mid + NOTATION_STEP, 1.3, COLOR_TEXT);
            }
            // In gaps between lines: beside the middle one, or beside the middle line.
            let tab_mid = (st.tab_top + st.tab_bottom) / 2.0;
            let aside = if self.tab_strings % 2 == 0 { TAB_LINE_SPACING } else { TAB_LINE_SPACING / 2.0 };
            p.dot(dot_x, tab_mid - aside, 1.3, COLOR_TEXT);
            p.dot(dot_x, tab_mid + aside, 1.3, COLOR_TEXT);
        };
        if mb.is_repeat_start {
            // At the start of a system it stands after the clef and the signatures.
            let header = 30.0 + fl(mb.key_signature.wrapping_abs().min(7)) * 8.0 + if mb.shows_time_signature_after(prev) { 26.0 } else { 0.0 };
            repeat(p, if first { bar_x + header * x_scale } else { bar_x }, 1.0);
        }
        if mb.repeat_count > 0 {
            repeat(p, bar_end_x, -1.0);
            if mb.repeat_count > 1 && self.is_first {
                p.text(bar_end_x - 8.0, st.marks - 4.0, format!("x{}", mb.repeat_count), 7.5, (true, COLOR_ACCENT, Anchor::Right));
            }
            return;
        }
        match mb.end_barline() {
            BarlineStyle::Double => {
                barline(p, bar_end_x - 3.2, BARLINE);
                barline(p, bar_end_x, BARLINE);
            }
            BarlineStyle::Final => {
                barline(p, bar_end_x - THIN_BARLINE_INSET, BARLINE);
                barline(p, bar_end_x - THICK_BARLINE_INSET, THICK_BARLINE);
            }
            BarlineStyle::Dashed => {
                for &(top, bottom) in &staves {
                    let mut y = top;
                    while y < bottom {
                        p.fill_rect(bar_end_x - BARLINE / 2.0, y, BARLINE, (bottom - y).min(3.0), COLOR_BARLINE);
                        y += 6.0;
                    }
                }
            }
            BarlineStyle::Invisible => {}
            BarlineStyle::Normal => barline(p, bar_end_x, BARLINE),
        }
    }
}

/// The highest and lowest y `op` reaches: the edges of a shape, the outermost control points of a curve, from three
/// quarters of its size above the baseline to a quarter below it for text.
fn ink_extent(op: &Op) -> (f32, f32) {
    match *op {
        Op::Rect { y, height, .. } => (y, y + height),
        Op::Line { y1, y2, width, .. } | Op::Beam { y1, y2, width, .. } => (y1.min(y2) - width / 2.0, y1.max(y2) + width / 2.0),
        Op::Circle { cy, radius, .. } => (cy - radius, cy + radius),
        Op::Oval { cy, rx, ry, .. } => (cy - rx.max(ry), cy + rx.max(ry)),
        Op::Quad { y0, cy, y1, .. } => (y0.min(cy).min(y1), y0.max(cy).max(y1)),
        Op::Cubic { y0, c1y, c2y, y1, .. } => (y0.min(c1y).min(c2y.min(y1)), y0.max(c1y).max(c2y.max(y1))),
        Op::Text { baseline_y, font_size, .. } => (baseline_y - font_size * 0.75, baseline_y + font_size * 0.25),
    }
}

fn not_blank(text: Option<&str>) -> bool {
    text.is_some_and(|t| !t.trim().is_empty())
}

fn directions(p: &mut Painter, mb: &MasterBar, bar_x: f32, bar_end_x: f32, baseline: f32) {
    let mut left = bar_x + 2.0;
    let mut right = bar_end_x - 2.0;
    for dir in &mb.directions {
        let (symbol, label) = (dir.symbol(), dir.label());
        let text = if !symbol.trim().is_empty() && !label.trim().is_empty() && symbol != label {
            format!("{symbol} {label}")
        } else if !label.trim().is_empty() {
            label.to_owned()
        } else {
            symbol.to_owned()
        };
        let text = text.trim();
        if text.is_empty() {
            continue;
        }
        let font_size = 7.2;
        let box_w = estimate_text_width(text, font_size, true) + 5.0;
        let lower = label.to_lowercase();
        let right_aligned = lower.contains("fine") || lower.starts_with("d.") || lower.starts_with("to ");
        let bx = if right_aligned {
            right -= box_w;
            let bx = right;
            right = bx - 3.0;
            bx
        } else {
            let bx = left;
            left += box_w + 3.0;
            bx
        };
        p.rect(bx, baseline - 7.5, box_w, 9.5, Some(0xEF_F6FF), Some(Stroke { color: COLOR_ACCENT, width: 0.5 }));
        p.text(bx + 2.5, baseline, text, font_size, bold(COLOR_ACCENT));
    }
}

/// Draws `strokes` with the origin at (`x`, `y`): each a width, then start, two control points and end, in staff spaces, y up.
fn strokes(p: &mut Painter, strokes: &[[f32; 9]], x: f32, y: f32) {
    let (at_x, at_y) = (|v: f32| x + v * STAFF_SPACE, |v: f32| y - v * STAFF_SPACE);
    for c in strokes {
        p.cubic([at_x(c[1]), at_y(c[2]), at_x(c[3]), at_y(c[4]), at_x(c[5]), at_y(c[6]), at_x(c[7]), at_y(c[8])], COLOR_TEXT, c[0]);
    }
}

/// `x` is the left edge, as for the other clefs.
fn treble_clef(p: &mut Painter, x: f32, mid: f32) {
    let g = mid + STAFF_SPACE;
    strokes(p, &TREBLE_CLEF, x, g);
    p.dot(x + 5.6, g + 13.2, 2.0, COLOR_TEXT);
}

/// The small 8 under a clef whose notes sound an octave lower than written.
fn octave_sign(p: &mut Painter, x: f32, mid: f32, bass_clef: bool) {
    let steps = if bass_clef { OCTAVE_SIGN_BASS_STEPS } else { OCTAVE_SIGN_TREBLE_STEPS };
    p.text(x + 9.0, mid + steps * NOTATION_STEP, "8", OCTAVE_SIGN_FONT, bold_centered(COLOR_TEXT));
}

fn bass_clef(p: &mut Painter, x: f32, mid: f32) {
    let f = mid - STAFF_SPACE;
    strokes(p, &BASS_CLEF, x, f);
    p.dot(x + 2.9, f, 2.3, COLOR_TEXT);
    p.dot(x + 16.2, f - NOTATION_STEP, 1.3, COLOR_TEXT);
    p.dot(x + 16.2, f + NOTATION_STEP, 1.3, COLOR_TEXT);
}

fn percussion_clef(p: &mut Painter, x: f32, mid: f32) {
    for x in [x + 5.0, x + 10.5] {
        p.fill_rect(x, mid - STAFF_SPACE, 3.0, 2.0 * STAFF_SPACE, COLOR_TEXT);
    }
}

/// A sharp (1), flat (-1) or natural (2) centred on `x`, its note's line or space at `y`.
fn accidental(p: &mut Painter, accidental: i32, x: f32, y: f32, color: u32) {
    match accidental {
        1 => {
            p.line(x - 1.3, y - 4.9, x - 1.3, y + 5.7, color, 0.9);
            p.line(x + 1.3, y - 5.7, x + 1.3, y + 4.9, color, 0.9);
            p.beam(x - 3.3, y - 1.1, x + 3.3, y - 2.9, color, 1.7);
            p.beam(x - 3.3, y + 2.9, x + 3.3, y + 1.1, color, 1.7);
        }
        -1 => {
            p.line(x - 2.2, y - 8.0, x - 2.2, y + 3.2, color, 0.9);
            p.cubic([x - 2.2, y - 1.2, x + 0.6, y - 4.4, x + 5.0, y - 1.6, x - 2.2, y + 3.2], color, 1.3);
        }
        2 => {
            p.line(x - 1.8, y - 5.7, x - 1.8, y + 2.6, color, 0.9);
            p.line(x + 1.8, y - 2.6, x + 1.8, y + 5.7, color, 0.9);
            p.beam(x - 1.8, y - 1.6, x + 1.8, y - 2.6, color, 1.6);
            p.beam(x - 1.8, y + 2.6, x + 1.8, y + 1.6, color, 1.6);
        }
        _ => {}
    }
}

fn key_signature(p: &mut Painter, key: i32, bass_clef: bool, start_x: f32, mid: f32, step_x: f32) {
    let count = key.wrapping_abs().min(7);
    let sharp = key > 0;
    let steps = if sharp { [4, 1, 5, 2, -1, 3, 0] } else { [0, 3, -1, 2, -2, 1, -3] };
    let shift = if bass_clef { -2 } else { 0 };
    for (i, step) in steps.iter().take(usize::try_from(count).unwrap_or(0)).enumerate() {
        let y = mid - fl(step + shift) * NOTATION_STEP;
        accidental(p, if sharp { 1 } else { -1 }, start_x + fu(i) * step_x + 3.4, y, COLOR_TEXT);
    }
}

fn time_signature(p: &mut Painter, ts: TimeSignature, x: f32, (top, mid): (f32, f32), st: &Staves, standard: bool) {
    let (num, den) = (ts.numerator.to_string(), ts.denominator.to_string());
    let style = bold_centered(COLOR_TEXT);
    if standard {
        p.text(x, top + 12.3, num, 16.4, style);
        p.text(x, mid + 12.3, den, 16.4, style);
    } else {
        let tab_mid = (st.tab_top + st.tab_bottom) / 2.0;
        p.text(x, tab_mid - 0.6, num, 16.4, style);
        p.text(x, tab_mid + 12.8, den, 16.4, style);
    }
}

/// Piano brace: two mirrored S-curves meeting at a point on the left.
fn brace(p: &mut Painter, x: f32, top: f32, bottom: f32) {
    let mid = (top + bottom) / 2.0;
    let w = 5.0;
    for (from, to) in [(top, mid), (bottom, mid)] {
        p.cubic([x + w, from, x - w * 0.2, from + (to - from) * 0.25, x + w, from + (to - from) * 0.55, x - w, to], COLOR_TEXT, 1.6);
    }
}

/// Staff position of a note; a drum sits where the kit map puts it.
fn step_of(nl: &NoteLayout<'_>) -> i32 {
    if nl.is_percussion { percussion_piece(nl.midi_pitch).staff_step } else { nl.stave_pitch.staff_step }
}

fn average_step(notes: impl Iterator<Item = i32>) -> f32 {
    let (sum, n) = notes.fold((0.0f64, 0u32), |(s, n), v| (s + f64::from(v), n + 1));
    #[allow(clippy::cast_possible_truncation)]
    let avg = (sum / f64::from(n)) as f32;
    avg
}

/// One voice of a bar: voice 1 is 0.
#[derive(Clone, Copy)]
struct Voice<'b, 'a> {
    index: usize,
    beats: &'b [BeatLayout<'a>],
    beam_groups: &'b [BeamGroup],
    tuplet_spans: &'b [TupletSpan],
}

/// Voice 1, then the extra voices.
fn voices<'b, 'a>(bar: &'b BarLayout<'a>) -> impl Iterator<Item = Voice<'b, 'a>> {
    let first = Voice { index: 0, beats: &bar.beats, beam_groups: &bar.beam_groups, tuplet_spans: &bar.tuplet_spans };
    let extra = bar.extra_voices.iter();
    std::iter::once(first).chain(extra.map(|v| Voice {
        index: v.voice_index,
        beats: &v.beats,
        beam_groups: &v.beam_groups,
        tuplet_spans: &v.tuplet_spans,
    }))
}

fn beats_of<'b, 'a>(bar: &'b BarLayout<'a>, voice_index: usize) -> &'b [BeatLayout<'a>] {
    voices(bar).find(|v| v.index == voice_index).map_or(&[], |v| v.beats)
}

impl Voice<'_, '_> {
    fn plays(&self) -> bool {
        self.beats.iter().any(plays)
    }
}

fn plays(bl: &BeatLayout<'_>) -> bool {
    !bl.beat.is_rest && !bl.beat.is_empty && !bl.notes.is_empty()
}

fn start_together(a: &BeatLayout<'_>, b: &BeatLayout<'_>, x_scale: f32) -> bool {
    (a.x_in_bar - b.x_in_bar).abs() * x_scale <= 0.5
}

fn is_hollow(beat: &Beat) -> bool {
    matches!(beat.duration, Duration::Whole | Duration::Half)
}

/// The tick each beat starts at in the bar, then the tick the last one ends at.
fn starts(beats: &[BeatLayout<'_>]) -> Vec<i32> {
    std::iter::once(0)
        .chain(beats.iter().scan(0, |tick, bl| {
            *tick += bl.ticks;
            Some(*tick)
        }))
        .collect()
}

/// The staff step a rest of a shared bar is centred on: its ink 2 steps clear of the heads other voices sound while it
/// lasts, above them for voices 1 and 3 and below for 2 and 4, at least 4 steps from the middle line, on a line (even step).
fn rest_step(voice: Voice<'_, '_>, rest: &BeatLayout<'_>, voices: &[Voice<'_, '_>]) -> i32 {
    let from = starts(voice.beats).get(rest.beat_index).copied().unwrap_or(0);
    let to = from + rest.ticks;
    let steps: Vec<i32> = voices
        .iter()
        .filter(|other| other.index != voice.index)
        .flat_map(|other| other.beats.iter().zip(starts(other.beats)))
        .filter(|&(bl, start)| plays(bl) && start < to && start + bl.ticks > from)
        .flat_map(|(bl, _)| bl.notes.iter().map(step_of))
        .collect();
    let upper = voice.index.is_multiple_of(2);
    let clear = 2 + rest_half_height(rest.beat.duration);
    let step = if upper { steps.iter().max().map_or(4, |s| s + clear).max(4) } else { steps.iter().min().map_or(-4, |s| s - clear).min(-4) };
    if step % 2 == 0 { step } else { step + if upper { 1 } else { -1 } }
}

/// How far a rest reaches from its centre, in staff steps.
const fn rest_half_height(duration: Duration) -> i32 {
    match duration {
        Duration::Whole | Duration::Half => 1,
        Duration::Eighth => 2,
        Duration::Quarter | Duration::Sixteenth => 3,
        Duration::ThirtySecond => 4,
        Duration::SixtyFourth => 5,
    }
}

/// Whether heads of the two beats touch: a step apart, or on the same step and not alike.
fn heads_clash(a: &BeatLayout<'_>, b: &BeatLayout<'_>) -> bool {
    let shape = |n: &NoteLayout<'_>| (n.note.is_dead, n.is_percussion.then(|| percussion_piece(n.midi_pitch).note_head));
    let alike = is_hollow(a.beat) == is_hollow(b.beat) && a.beat.dot_count() == b.beat.dot_count();
    a.notes.iter().any(|na| {
        b.notes.iter().any(|nb| match step_of(na).abs_diff(step_of(nb)) {
            0 => !alike || shape(na) != shape(nb),
            1 => true,
            _ => false,
        })
    })
}

/// A voice as one staff draws it.
struct StaffVoice<'b, 'a> {
    voice: Voice<'b, 'a>,
    /// The fixed stem direction; none follows the notes.
    stem_up: Option<bool>,
    /// The y each rest beat is centred on.
    rest_mids: Vec<f32>,
    places: Vec<Place>,
}

/// Where a beat stands on the staff.
struct Place {
    center: f32,
    /// How far its heads and stem stand right of `center` to clear another voice.
    shift: f32,
    /// The column of each note's accidental, from the lowest note up.
    accidental_columns: Vec<usize>,
}

impl<'b, 'a> StaffVoice<'b, 'a> {
    fn head_x(&self, bl: &BeatLayout<'_>) -> f32 {
        self.places.get(bl.beat_index).map_or(0.0, |place| place.center + place.shift)
    }

    fn beamed(&self, group: &BeamGroup) -> Vec<&'b BeatLayout<'a>> {
        let beats = self.voice.beats;
        (group.start_beat_index..=group.end_beat_index).filter_map(|i| beats.get(i)).filter(|b| !b.notes.is_empty() && !b.beat.is_rest).collect()
    }

    fn stem_up(&self, average: f32) -> bool {
        self.stem_up.unwrap_or(average < 0.0)
    }
}

/// What a grace note needs to find its pitch on the staff.
struct GraceCtx<'a> {
    track: &'a Track,
    bass_clef: bool,
    octave_clef: bool,
    enabled: bool,
}

fn notation_bar(p: &mut Painter, bar: &BarLayout<'_>, (origin_x, x_scale): (f32, f32), mid: f32, grand_staff: bool, cue: &GraceCtx<'_>) {
    let voices: Vec<Voice<'_, '_>> = voices(bar).filter(|v| v.index == 0 || v.plays()).collect();
    let shared = voices.len() > 1;
    let fixed_stems = shared && (!grand_staff || voices.iter().filter(|v| v.plays()).count() > 1);
    for (i, &voice) in voices.iter().enumerate() {
        let upper = voice.index % 2 == 0;
        let lower_voices: Vec<&BeatLayout<'_>> = voices[..i].iter().flat_map(|v| v.beats).filter(|bl| plays(bl)).collect();
        let place = |bl: &BeatLayout<'_>| {
            let together: Vec<&BeatLayout<'_>> = lower_voices.iter().copied().filter(|l| start_together(l, bl, x_scale)).collect();
            let aside = plays(bl) && together.iter().any(|l| heads_clash(l, bl));
            let center = origin_x + bl.x_in_bar * x_scale + 4.5 * x_scale;
            Place { center, shift: if aside { VOICE_SHIFT } else { 0.0 }, accidental_columns: accidental_columns(&together, bl) }
        };
        let drawn = StaffVoice {
            voice,
            stem_up: fixed_stems.then_some(upper),
            rest_mids: voice.beats.iter().map(|bl| if shared { mid - fl(rest_step(voice, bl, &voices)) * NOTATION_STEP } else { mid }).collect(),
            places: voice.beats.iter().map(place).collect(),
        };
        staff_voice(p, bar, &drawn, mid, cue);
    }
}

fn sorted_notes<'b, 'a>(bl: &'b BeatLayout<'a>) -> Vec<&'b NoteLayout<'a>> {
    let mut notes: Vec<_> = bl.notes.iter().collect();
    notes.sort_by_key(|n| step_of(n));
    notes
}

fn drawn_step(nl: &NoteLayout<'_>) -> i32 {
    step_of(nl).clamp(-22, 22)
}

/// The columns, from the heads to the left, of the accidentals of `bl`, which starts together with `others`, from its lowest
/// note up: for each the first one with room beside the accidentals placed before it.
fn accidental_columns(others: &[&BeatLayout<'_>], bl: &BeatLayout<'_>) -> Vec<usize> {
    let mut taken: Vec<Vec<i32>> = Vec::new();
    let mut place = |nl: &NoteLayout<'_>| {
        if nl.stave_pitch.accidental == 0 {
            return 0;
        }
        let step = drawn_step(nl);
        let free = taken.iter().position(|column| !column.iter().any(|s| (1..ACCIDENTAL_STEPS).contains(&(s - step).abs())));
        let column = free.unwrap_or(taken.len());
        if free.is_none() {
            taken.push(Vec::new());
        }
        taken[column].push(step);
        column
    };
    for nl in others.iter().flat_map(|b| sorted_notes(b)) {
        place(nl);
    }
    sorted_notes(bl).into_iter().map(place).collect()
}

/// The highest and lowest y of the heads and stem, or the rest, of each beat drawn so far.
type Reach = Vec<Option<(f32, f32)>>;

fn extend_reach(reach: &mut Reach, bl: &BeatLayout<'_>, y: f32) {
    if let Some(Some((top, bottom))) = reach.get_mut(bl.beat_index) {
        *top = top.min(y);
        *bottom = bottom.max(y);
    }
}

fn staff_voice(p: &mut Painter, bar: &BarLayout<'_>, voice: &StaffVoice<'_, '_>, mid: f32, cue: &GraceCtx<'_>) {
    let mut beamed = std::collections::HashSet::new();
    for group in voice.voice.beam_groups {
        // A group left with under two notated beats (grand staff split) keeps plain stems and flags.
        if voice.beamed(group).len() >= 2 {
            beamed.extend(group.start_beat_index..=group.end_beat_index);
        }
    }
    let mut reach: Reach = vec![None; voice.voice.beats.len()];
    for (index, bl) in voice.voice.beats.iter().enumerate() {
        let beat = bl.beat;
        let cx = voice.head_x(bl);
        if beat.is_rest {
            let rest_mid = voice.rest_mids.get(bl.beat_index).copied().unwrap_or(mid);
            standard_rest(p, beat.duration, cx, rest_mid);
            for d in 0..beat.dot_count() {
                p.dot(cx + 6.5 + f32::from(d) * 3.0, rest_mid - NOTATION_STEP, 1.1, COLOR_TEXT);
            }
            let half = fl(rest_half_height(beat.duration)) * NOTATION_STEP;
            reach[index] = Some((rest_mid - half, rest_mid + half));
            continue;
        }
        if beat.is_empty || bl.notes.is_empty() {
            continue;
        }
        notation_heads(p, bar, bl, (&voice.places[index], mid), cue);
        let (y_min, y_max) = head_range(bl, mid);
        reach[index] = Some((y_min - NOTATION_STEP, y_max + NOTATION_STEP));
        if !beamed.contains(&bl.beat_index) && beat.duration != Duration::Whole {
            let up = voice.stem_up(average_step(bl.notes.iter().map(step_of)));
            let tip = stem_and_flags(p, beat.duration, cx, (y_min, y_max, mid), up);
            extend_reach(&mut reach, bl, tip);
        }
    }
    for group in voice.voice.beam_groups {
        notation_beam_group(p, voice, group, mid, &mut reach);
    }
    staff_tuplets(p, voice, &reach);
}

/// The stem, with its flags, of heads from `y_min` to `y_max`; returns the y of its tip.
fn stem_and_flags(p: &mut Painter, duration: Duration, cx: f32, (y_min, y_max, mid): (f32, f32, f32), up: bool) -> f32 {
    let flags = beam_count(duration);
    let stem_x = if up { cx + STEM_X } else { cx - STEM_X };
    let length = STEM_LENGTH + fl((flags - 2).max(0)) * BEAM_STEP;
    let tip = if up { (y_min - length).min(mid) } else { (y_max + length).max(mid) };
    p.line(stem_x, if up { y_max } else { y_min }, stem_x, tip, COLOR_TEXT, STEM_WIDTH);
    let dir = if up { 1.0 } else { -1.0 };
    for i in 0..flags {
        let fy = tip + fl(i) * BEAM_STEP * dir;
        // Two strokes that meet at the end: wide at the stem, thin at the tip.
        for from in [0.0, 2.0] {
            let end = [stem_x + 4.4, fy + 13.0 * dir];
            p.cubic([stem_x, fy + from * dir, stem_x + 0.6, fy + (from + 4.5) * dir, stem_x + 7.0, fy + 6.0 * dir, end[0], end[1]], COLOR_TEXT, 1.1);
        }
    }
    tip
}

/// The y of the highest and of the lowest head.
fn head_range(bl: &BeatLayout<'_>, mid: f32) -> (f32, f32) {
    let steps = bl.notes.iter().map(drawn_step);
    (mid - fl(steps.clone().max().unwrap_or(0)) * NOTATION_STEP, mid - fl(steps.min().unwrap_or(0)) * NOTATION_STEP)
}

/// Ledger lines, accidentals, heads, dots and grace notes of a beat.
fn notation_heads(p: &mut Painter, bar: &BarLayout<'_>, bl: &BeatLayout<'_>, (place, mid): (&Place, f32), cue: &GraceCtx<'_>) {
    let duration = bl.beat.duration;
    let cx = place.center + place.shift;
    let notes = sorted_notes(bl);
    let (Some(lowest), Some(highest)) = (notes.first(), notes.last()) else { return };
    let head_half = if duration == Duration::Whole { WHOLE_HEAD_HALF } else { HEAD_HALF };
    // Of two heads a step apart the upper one stands aside.
    let mut nudges = vec![false; notes.len()];
    for i in 1..notes.len() {
        nudges[i] = !nudges[i - 1] && drawn_step(notes[i]) - drawn_step(notes[i - 1]) == 1;
    }
    let right_edge = cx + head_half + if nudges.contains(&true) { HEAD_NUDGE } else { 0.0 };

    let below = (6..=-drawn_step(lowest)).step_by(2).map(|step| -step);
    for step in (6..=drawn_step(highest)).step_by(2).chain(below) {
        let y = mid - fl(step) * NOTATION_STEP;
        p.line(cx - head_half - LEDGER_OVERHANG, y, right_edge + LEDGER_OVERHANG, y, COLOR_BARLINE, LEDGER_LINE);
    }

    for (i, nl) in notes.iter().enumerate() {
        let step = drawn_step(nl);
        let nx = if nudges[i] { cx + HEAD_NUDGE } else { cx };
        let ny = mid - fl(step) * NOTATION_STEP;
        let color = if nl.note.is_ghost { COLOR_MUTED } else { COLOR_TEXT };
        let accidental_x = place.center - head_half - 4.6 - fu(place.accidental_columns[i]) * ACCIDENTAL_COLUMN;
        accidental(p, nl.stave_pitch.accidental, accidental_x, ny, color);
        if let Some(grace) = nl.note.effects.grace_note.filter(|_| cue.enabled && !nl.is_percussion) {
            let open = usize::try_from(nl.note.string - 1).ok().and_then(|s| cue.track.strings.get(s));
            let midi = match open {
                Some(open) => open + cue.track.capo + grace.fret,
                None => nl.midi_pitch - nl.note.fret + grace.fret,
            };
            let bass = cue.bass_clef || nl.on_bass_staff;
            let prefer_flats = bar.master_bar.key_signature < 0;
            let midi = if cue.octave_clef { midi + 12 } else { midi };
            let step = midi_to_stave_pitch(midi, bass, prefer_flats, ForcedAccidental::None).staff_step.clamp(-22, 22);
            let gx = if nl.stave_pitch.accidental == 0 { place.center - head_half - 4.5 } else { accidental_x - 7.0 };
            grace_head(p, gx, mid - fl(step) * NOTATION_STEP, (nx, ny));
        }
        if nl.note.is_dead {
            let r = 3.2;
            p.line(nx - r, ny - r, nx + r, ny + r, color, 1.1);
            p.line(nx - r, ny + r, nx + r, ny - r, color, 1.1);
        } else {
            let head = if nl.is_percussion { percussion_piece(nl.midi_pitch).note_head } else { PercussionNoteHead::Normal };
            p.ops.extend(note_head(head, (nx, ny), duration, color));
        }
        for d in 0..bl.beat.dot_count() {
            let dot_y = if step % 2 == 0 { ny - NOTATION_STEP * 0.7 } else { ny };
            p.dot(right_edge + 2.5 + f32::from(d) * 3.0, dot_y, 1.1, color);
        }
    }
}

/// The number and bracket of each tuplet, on the side its stems point to.
fn staff_tuplets(p: &mut Painter, voice: &StaffVoice<'_, '_>, reach: &Reach) {
    for span in voice.voice.tuplet_spans {
        let beats: Vec<(&BeatLayout<'_>, (f32, f32))> = (span.start_beat_index..=span.end_beat_index)
            .filter_map(|i| Some((voice.voice.beats.get(i)?, reach.get(i).copied().flatten()?)))
            .collect();
        let Some(&(lead, _)) = beats.iter().find(|(bl, _)| plays(bl)) else { continue };
        let group = voice.voice.beam_groups.iter().find(|g| (g.start_beat_index..=g.end_beat_index).contains(&lead.beat_index));
        let stemmed = group.map_or_else(|| vec![lead], |g| voice.beamed(g));
        let up = voice.stem_up(average_step(stemmed.iter().flat_map(|b| &b.notes).map(step_of)));
        let y = if up {
            beats.iter().fold(f32::INFINITY, |y, (_, r)| y.min(r.0)) - TUPLET_GAP
        } else {
            beats.iter().fold(f32::NEG_INFINITY, |y, (_, r)| y.max(r.1)) + TUPLET_GAP
        };
        let x1 = voice.head_x(beats[0].0) - HEAD_HALF;
        let x2 = voice.head_x(beats[beats.len() - 1].0) + HEAD_HALF;
        if beats.len() > 1 {
            tuplet_bracket(p, (x1, x2), y, if up { 3.0 } else { -3.0 }, (span.enters, 8.0));
        } else {
            p.text((x1 + x2) / 2.0, y + 2.8, span.enters.to_string(), 8.0, bold_centered(COLOR_MUTED));
        }
    }
}

/// A notehead centred on (`cx`, `cy`), in any of the shapes of a drum staff.
pub fn note_head(head: PercussionNoteHead, (cx, cy): (f32, f32), duration: Duration, color: u32) -> Vec<Op> {
    let hollow = matches!(duration, Duration::Whole | Duration::Half);
    let line = |x1: f32, y1: f32, x2: f32, y2: f32, width: f32| Op::Line { x1: cx + x1, y1: cy + y1, x2: cx + x2, y2: cy + y2, color, width };
    let cross = |r: f32| vec![line(-r, -r, r, r, 1.2), line(-r, r, r, -r, 1.2)];
    // Outline through `points`; filled, also rows from the left to the right edge, `half` wide either side.
    let polygon = |points: &[(f32, f32)], ry: f32, half: &dyn Fn(f32) -> f32| {
        let next = points.iter().cycle().skip(1);
        let mut ops: Vec<Op> = points.iter().zip(next).map(|(a, b)| line(a.0, a.1, b.0, b.1, 0.9)).collect();
        if !hollow {
            ops.extend((-2..=2i8).map(|i| f32::from(i) * ry / 3.0).map(|y| line(-half(y), y, half(y), y, 1.3)));
        }
        ops
    };
    let oval = |rx: f32, ry: f32, angle_deg: f32, outline: Option<f32>| Op::Oval {
        cx,
        cy,
        rx,
        ry,
        angle_deg,
        fill: Some(if outline.is_some() { COLOR_BG } else { color }),
        stroke: outline.map(|width| Stroke { color, width }),
    };
    match head {
        PercussionNoteHead::Normal => vec![match duration {
            Duration::Whole => oval(4.7, 2.4, 0.0, Some(1.4)),
            Duration::Half => oval(HEAD_RX - 0.6, HEAD_RY - 0.6, HEAD_ANGLE, Some(1.2)),
            _ => oval(HEAD_RX, HEAD_RY, HEAD_ANGLE, None),
        }],
        PercussionNoteHead::Cross => cross(3.1),
        PercussionNoteHead::CircleCross => {
            let mut ops = cross(2.4);
            ops.push(Op::Circle { cx, cy, radius: 4.1, fill: None, stroke: Some(Stroke { color, width: 0.9 }) });
            ops
        }
        PercussionNoteHead::Diamond => {
            let (rx, ry) = (4.1, 3.2);
            polygon(&[(0.0, -ry), (rx, 0.0), (0.0, ry), (-rx, 0.0)], ry, &|y| rx * (1.0 - y.abs() / ry))
        }
        PercussionNoteHead::Triangle => {
            let (rx, ry) = (4.1, 3.0);
            polygon(&[(0.0, -ry), (rx, ry), (-rx, ry)], ry, &|y| rx * (y + ry) / (2.0 * ry))
        }
    }
}

/// A small notehead with a stem, flag and slur to the main note at (`nx`, `ny`).
fn grace_head(p: &mut Painter, gx: f32, gy: f32, (nx, ny): (f32, f32)) {
    p.ops.push(Op::Oval { cx: gx, cy: gy, rx: 2.6, ry: 1.8, angle_deg: HEAD_ANGLE, fill: Some(COLOR_ACCENT), stroke: None });
    p.line(gx + 2.3, gy, gx + 2.3, gy - 12.0, COLOR_ACCENT, 0.7);
    p.line(gx, gy - 5.5, gx + 5.0, gy - 10.0, COLOR_ACCENT, 0.7);
    p.quad([gx, gy + 3.0, (gx + nx) / 2.0, gy.max(ny) + 7.0, nx - 2.0, ny + 4.0], COLOR_ACCENT, 0.65);
}

fn notation_beam_group(p: &mut Painter, voice: &StaffVoice<'_, '_>, group: &BeamGroup, mid: f32, reach: &mut Reach) {
    let beats = voice.beamed(group);
    let (Some(first), Some(last)) = (beats.first(), beats.last()) else { return };
    if beats.len() < 2 {
        return;
    }
    let up = voice.stem_up(average_step(beats.iter().flat_map(|b| &b.notes).map(step_of)));
    let stem_offset = if up { STEM_X } else { -STEM_X };
    let first_avg = average_step(first.notes.iter().map(step_of));
    let last_avg = average_step(last.notes.iter().map(step_of));
    let slope = ((first_avg - last_avg) * NOTATION_STEP).clamp(-STAFF_SPACE, STAFF_SPACE);
    let stem_x = |bl: &BeatLayout<'_>| voice.head_x(bl) + stem_offset;
    let x0 = stem_x(first);
    let x1 = stem_x(last);
    let dx = (x1 - x0).max(1.0);

    let length = BEAMED_STEM_LENGTH + fl((group.max_beams - 2).max(0)) * BEAM_STEP;
    let mut y0 = if up { f32::INFINITY } else { f32::NEG_INFINITY };
    for bl in &beats {
        let at = slope * ((stem_x(bl) - x0) / dx);
        let (y_min, y_max) = head_range(bl, mid);
        y0 = if up { y0.min((y_min - length).min(mid) - at) } else { y0.max((y_max + length).max(mid) - at) };
    }
    for bl in &beats {
        let bx = stem_x(bl);
        let by = y0 + slope * ((bx - x0) / dx);
        let (y_min, y_max) = head_range(bl, mid);
        p.line(bx, if up { y_max } else { y_min }, bx, by, COLOR_TEXT, STEM_WIDTH);
        extend_reach(reach, bl, if up { by - BEAM_THICKNESS / 2.0 } else { by + BEAM_THICKNESS / 2.0 });
    }
    for level in 1..=group.max_beams {
        let shift = fl(level - 1) * BEAM_STEP * if up { 1.0 } else { -1.0 };
        for (start, end) in runs(&beats, level) {
            let sx = stem_x(beats[start]);
            let ex = if end > start {
                stem_x(beats[end])
            } else if start == 0 {
                sx + 7.0
            } else {
                sx - 7.0
            };
            let sy = y0 + slope * ((sx - x0) / dx) + shift;
            let ey = y0 + slope * ((ex - x0) / dx) + shift;
            // To the outer edges of the stems.
            let edge = if ex > sx { STEM_WIDTH / 2.0 } else { -STEM_WIDTH / 2.0 };
            p.beam(sx - edge, sy, ex + edge, ey, COLOR_TEXT, BEAM_THICKNESS);
        }
    }
}

/// Runs of consecutive beats with at least `level` beams, as (first, last) indices.
fn runs(beats: &[&BeatLayout<'_>], level: i32) -> Vec<(usize, usize)> {
    let mut out = Vec::new();
    let mut start = None;
    for (i, bl) in beats.iter().enumerate() {
        if beam_count(bl.beat.duration) >= level {
            start.get_or_insert(i);
        } else if let Some(s) = start.take() {
            out.push((s, i - 1));
        }
    }
    if let Some(s) = start {
        out.push((s, beats.len() - 1));
    }
    out
}

fn standard_rest(p: &mut Painter, duration: Duration, cx: f32, mid: f32) {
    match duration {
        Duration::Whole => p.fill_rect(cx - 3.8, mid - STAFF_SPACE, 7.6, 3.2, COLOR_TEXT),
        Duration::Half => p.fill_rect(cx - 3.8, mid - 3.2, 7.6, 3.2, COLOR_TEXT),
        Duration::Quarter => {
            p.line(cx - 2.2, mid - 8.2, cx + 2.4, mid - 3.0, COLOR_TEXT, 1.4);
            p.line(cx + 2.4, mid - 3.0, cx - 1.6, mid + 1.6, COLOR_TEXT, 2.6);
            p.line(cx - 1.6, mid + 1.6, cx + 2.8, mid + 6.2, COLOR_TEXT, 1.4);
            p.quad([cx + 2.8, mid + 6.2, cx - 4.4, mid + 4.2, cx - 0.4, mid + 9.0], COLOR_TEXT, 1.6);
        }
        _ => {
            let hooks = beam_count(duration).max(1);
            let half = 5.5 + fl(hooks - 1) * 2.4;
            let top = mid - half;
            p.line(cx + 2.6, top, cx - 2.6, mid + half, COLOR_TEXT, 1.1);
            for i in 0..hooks {
                let hy = top + fl(i) * 4.8;
                let hx = cx + 2.6 - 2.6 * (fl(i) * 4.8) / half;
                p.dot(hx - 4.2, hy + 0.9, 1.6, COLOR_TEXT);
                p.quad([hx - 4.2, hy + 2.0, hx - 1.4, hy + 3.2, hx, hy], COLOR_TEXT, 1.0);
            }
        }
    }
}

fn bar_box(bar: &BarLayout<'_>, bar_x: f32, (x_scale, rest_bars): (f32, usize), strings: i32, st: &Staves) -> BarBox {
    let boxes = |beats: &[BeatLayout<'_>]| {
        beats
            .iter()
            .map(|bl| {
                let x = bar_x + (bl.x_in_bar - 2.0) * x_scale;
                BeatBox { beat_index: bl.beat_index, x, width: (bl.width.max(9.0) + 2.0) * x_scale, center_x: bar_x + (bl.x_in_bar + 4.5) * x_scale }
            })
            .collect()
    };
    BarBox {
        bar_index: bar.bar_index,
        x: bar_x,
        width: bar.width * x_scale,
        top: st.top - BAR_BOX_ABOVE,
        // Short of the next system's box.
        bottom: st.tab_bottom + if st.tab_top > st.top { 10.0 } else { 20.0 },
        tab_top: st.tab_top,
        tab_line_spacing: TAB_LINE_SPACING,
        strings,
        beats: boxes(&bar.beats),
        extra_voices: bar.extra_voices.iter().map(|v| (v.voice_index, boxes(&v.beats))).collect(),
        rest_bars,
    }
}

/// What drawing the tablature of `bars[index]`, a bar of a system, needs.
struct Tab<'b, 'a> {
    bars: &'b [BarLayout<'a>],
    index: usize,
    x_scale: f32,
    strings: i32,
    cues: bool,
    /// Whether a staff above has the rhythm.
    standard: bool,
    st: &'b Staves,
}

impl<'a> Tab<'_, 'a> {
    fn origin_x(&self) -> f32 {
        MARGIN_X + self.bars[self.index].x * self.x_scale
    }

    fn draw(&self, p: &mut Painter, mut diagrams: Option<&mut f32>) {
        let (origin_x, x_scale, bottom) = (self.origin_x(), self.x_scale, self.st.tab_bottom);
        let bar = &self.bars[self.index];
        // The staff has the rhythm; without it voice 1 does, or when that plays nothing, the lowest voice that does.
        let rhythm = voices(bar).find(Voice::plays).or_else(|| voices(bar).next()).filter(|_| !self.standard);
        for voice in voices(bar) {
            for bl in voice.beats {
                let beat_x = origin_x + bl.x_in_bar * x_scale;
                if voice.index == 0 {
                    tab_beat_texts(p, bl, beat_x, self.st, diagrams.as_deref_mut());
                } else if !plays(bl) {
                    continue;
                }
                self.beat(p, voice.index, bl, beat_x);
                if let Some(voice) = rhythm.filter(|r| r.index == voice.index && plays(bl)) {
                    self.stem(p, voice, bl, beat_x + 4.5 * x_scale);
                }
            }
        }
        if let Some(voice) = rhythm {
            tab_beams(p, voice, origin_x, x_scale, bottom);
            tuplet_brackets(p, voice, origin_x, x_scale, bottom + 25.0);
        }
    }

    fn beat(&self, p: &mut Painter, voice_index: usize, bl: &BeatLayout<'a>, beat_x: f32) {
        let beat = bl.beat;
        let center = beat_x + 4.5 * self.x_scale;
        let mut right_fingers: Vec<&str> = Vec::new();
        for symbol in bl.notes.iter().filter_map(|n| n.note.effects.right_finger.map(|f| f.symbol())) {
            if !right_fingers.contains(&symbol) {
                right_fingers.push(symbol);
            }
        }
        if self.cues && !right_fingers.is_empty() {
            let y = self.st.tab_top - 4.5;
            // The fingers of lower voices at the same time stand under these.
            let fingered = |l: &&BeatLayout<'_>| l.notes.iter().any(|n| n.note.effects.right_finger.is_some());
            let row = self.lower_beats(&self.bars[self.index], voice_index, bl).filter(fingered).count();
            let y = y - fu(row) * 6.5;
            p.text(center, y, right_fingers.concat(), 6.2, (true, COLOR_ACCENT, Anchor::Center));
        }
        let palm_mute = bl.notes.iter().any(|n| n.note.effects.palm_mute);
        if palm_mute {
            p.text(beat_x, self.st.marks - 4.0, "P.M.", 6.5, bold(COLOR_ARTICULATION));
        }
        if beat.effects.vibrato || bl.notes.iter().any(|n| n.note.effects.vibrato) {
            let y = self.st.marks - if palm_mute { 10.8 } else { 4.5 };
            vibrato_wave(p, beat_x, beat_x + 11.0f32.max(bl.width * self.x_scale * 0.7), y);
        }
        if beat.is_rest && self.standard {
            return;
        }
        if beat.is_rest {
            // The numbers another voice plays at that time would run into the rest.
            let extra = &self.bars[self.index].extra_voices;
            if extra.iter().flat_map(|v| &v.beats).any(|e| plays(e) && start_together(e, bl, self.x_scale)) {
                return;
            }
            let tab_mid = (self.st.tab_top + self.st.tab_bottom) / 2.0;
            match beat.duration {
                Duration::Whole => p.fill_rect(center - 2.8, tab_mid - 3.6, 5.6, 2.0, COLOR_TEXT),
                Duration::Half => p.fill_rect(center - 2.8, tab_mid - 2.0, 5.6, 2.0, COLOR_TEXT),
                _ => {
                    p.fill_rect(center - 3.2, tab_mid - 4.0, 6.4, 8.0, COLOR_BG);
                    p.text(center, tab_mid + 2.8, "r", 7.5, (false, COLOR_MUTED, Anchor::Center));
                }
            }
            return;
        }
        if beat.is_empty {
            return;
        }
        let mut bend_labels = Vec::new();
        for nl in &bl.notes {
            self.note(p, voice_index, bl, nl.note, center, &mut bend_labels);
        }
    }

    fn stem(&self, p: &mut Painter, voice: Voice<'_, '_>, bl: &BeatLayout<'_>, center: f32) {
        let beat = bl.beat;
        if beat.duration == Duration::Whole || voice.beam_groups.iter().any(|g| (g.start_beat_index..=g.end_beat_index).contains(&bl.beat_index)) {
            return;
        }
        let stem_top = if beat.duration == Duration::Half { self.st.tab_bottom + 9.5 } else { self.st.tab_bottom + 5.0 };
        let stem_bottom = self.st.tab_bottom + 18.5;
        p.line(center, stem_top, center, stem_bottom, COLOR_TEXT, 0.9);
        for i in 0..beam_count(beat.duration) {
            let fy = stem_bottom - fl(i) * 2.8;
            p.line(center, fy, center + 4.5, fy - 3.0, COLOR_TEXT, 1.1);
        }
        for d in 0..beat.dot_count() {
            p.dot(center + 3.5 + f32::from(d) * 3.0, stem_bottom - 3.0, 1.1, COLOR_TEXT);
        }
    }

    /// The beats lower voices play when `bl` of voice `voice_index` starts.
    fn lower_beats<'c>(&'c self, bar: &'c BarLayout<'a>, voice_index: usize, bl: &'c BeatLayout<'a>) -> impl Iterator<Item = &'c BeatLayout<'a>> {
        voices(bar).take_while(move |v| v.index < voice_index).flat_map(|v| v.beats).filter(move |l| plays(l) && start_together(l, bl, self.x_scale))
    }

    /// The note a lower voice has on `string` when `bl` of voice `voice_index` starts.
    fn lower_voice_note(&self, bar: &BarLayout<'a>, voice_index: usize, bl: &BeatLayout<'a>, string: i32) -> Option<&'a Note> {
        self.lower_beats(bar, voice_index, bl).find_map(|l| l.notes.iter().find(|n| n.note.string == string).map(|n| n.note))
    }

    /// How far the number of `note` stands right of its beat to clear a lower voice's on the same string.
    fn shift(&self, bar: &BarLayout<'a>, voice_index: usize, bl: &BeatLayout<'a>, note: &Note) -> f32 {
        match self.lower_voice_note(bar, voice_index, bl, note.string) {
            Some(lower) if lower.fret != note.fret => note_half_width(lower) + note_half_width(note),
            _ => 0.0,
        }
    }

    fn note(&self, p: &mut Painter, voice_index: usize, bl: &BeatLayout<'a>, note: &Note, beat_center: f32, bend_labels: &mut Vec<String>) {
        if !(1..=self.strings).contains(&note.string) {
            return;
        }
        let ny = self.st.tab_top + fl(note.string - 1) * TAB_LINE_SPACING;
        let label = tab_label(note);
        let half = note_half_width(note);
        let mask_w = estimate_text_width(&label, TAB_FONT, false) + 3.8;
        let color = if note.is_ghost { COLOR_MUTED } else { COLOR_TEXT };
        let bar = &self.bars[self.index];
        let center = beat_center + self.shift(bar, voice_index, bl, note);
        // The same number in a lower voice is already there.
        if self.lower_voice_note(bar, voice_index, bl, note.string).is_none_or(|lower| lower.fret != note.fret) {
            p.fill_rect(center - mask_w / 2.0, ny - 1.0, mask_w, 2.0, COLOR_BG);
            p.text(center, ny + 3.9, label, TAB_FONT, (false, color, Anchor::Center));
        }

        let mut left_edge = center - mask_w / 2.0;
        if let Some(grace) = note.effects.grace_note.filter(|_| self.cues) {
            let text = grace.fret.to_string();
            let w = estimate_text_width(&text, 7.5, true);
            let gx = left_edge - w / 2.0 - 0.5;
            p.fill_rect(gx - w / 2.0 - 1.0, ny - 1.0, w + 2.0, 2.0, COLOR_BG);
            p.text(gx, ny + 2.7, text, 7.5, (true, COLOR_ACCENT, Anchor::Center));
            if grace.is_hopo {
                p.quad([gx, ny - 3.8, (gx + center) / 2.0, ny - 8.0, center - 1.0, ny - 4.6], COLOR_ACCENT, 0.85);
            } else if grace.is_slide {
                p.line(gx + w / 2.0 + 0.3, ny + 1.5, left_edge + 1.7, ny - 1.5, COLOR_ARTICULATION, 0.85);
            }
            left_edge = gx - w / 2.0 - 1.5;
        }
        if let Some(finger) = note.effects.left_finger.filter(|_| self.cues) {
            p.text(left_edge - 0.5, ny - 1.8, finger.symbol(), 6.5, (true, COLOR_MUTED, Anchor::Right));
        }

        let right_x = center + half;
        if let Some(text) = bend_text(note) {
            let end_y = self.st.tab_top - BEND_TOP;
            bend(p, right_x, ny, end_y);
            if !bend_labels.contains(&text) {
                p.text(right_x + 7.5, end_y - 1.5 - fu(bend_labels.len()) * BEND_LABEL_ROW, text.as_str(), 6.0, bold_centered(COLOR_BEND));
                bend_labels.push(text);
            }
        }
        if !note.effects.slide_types.is_empty() {
            self.slide(p, note, voice_index, bl, (center - half, right_x, ny));
        }
        if note.is_tied {
            let y = ny - 2.5;
            let end_x = center - half;
            let previous = self.adjacent_note(voice_index, bl.beat_index, note.string, false);
            let from_x = previous.map_or(end_x - 8.0, |(from, x)| x + note_half_width(from));
            p.quad([from_x, y, (from_x + end_x) / 2.0, y - 5.0, end_x, y], COLOR_ARTICULATION, 0.85);
        }
        if note.effects.hammer_on_pull_off {
            let next = self.adjacent_note(voice_index, bl.beat_index, note.string, true);
            let arc_y = ny - 2.5;
            let end_x = next.map_or(right_x + 9.0, |(to, x)| x - note_half_width(to));
            let mid_x = (right_x + end_x) / 2.0;
            p.quad([right_x, arc_y, mid_x, arc_y - 5.0, end_x, arc_y], COLOR_ACCENT, 0.85);
            let label = match next {
                Some((n, _)) if n.fret > note.fret => "H",
                Some((n, _)) if n.fret < note.fret => "P",
                _ => "H/P",
            };
            if note.string > 1 {
                let gap = estimate_text_width(label, 6.0, true) + 2.0;
                p.fill_rect(mid_x - gap / 2.0, ny - TAB_LINE_SPACING - 1.0, gap, 2.0, COLOR_BG);
            }
            p.text(mid_x, arc_y - 4.0, label, 6.0, bold_centered(COLOR_ACCENT));
        }
    }

    fn slide(&self, p: &mut Painter, note: &Note, voice_index: usize, bl: &BeatLayout<'_>, (left_x, right_x, ny): (f32, f32, f32)) {
        let (bar, x_scale) = (&self.bars[self.index], self.x_scale);
        let types = &note.effects.slide_types;
        let connecting = types.contains(&SlideType::Shift) || types.contains(&SlideType::Legato);
        let next_beat = beats_of(bar, voice_index).get(bl.beat_index + 1);
        let next = next_beat.and_then(|b| b.notes.iter().find(|n| n.note.string == note.string).map(|n| (b, n.note)));
        match next {
            Some((nb, nn)) if connecting => {
                let end_x = (self.origin_x() + nb.x_in_bar * x_scale + 4.5 * x_scale + self.shift(bar, voice_index, nb, nn) - note_half_width(nn))
                    .max(right_x + 3.0);
                let dy = match nn.fret.cmp(&note.fret) {
                    std::cmp::Ordering::Greater => -3.6,
                    std::cmp::Ordering::Less => 3.6,
                    std::cmp::Ordering::Equal => 0.0,
                };
                p.line(right_x, ny - dy * 0.5, end_x, ny + dy * 0.5, COLOR_ARTICULATION, 0.95);
            }
            _ => {
                let slope = if types.contains(&SlideType::OutUp) || types.contains(&SlideType::InBelow) { -3.0 } else { 3.0 };
                let sx = if types.contains(&SlideType::InBelow) || types.contains(&SlideType::InAbove) { left_x - 6.5 } else { right_x };
                p.line(sx, ny - slope, sx + 6.5, ny + slope, COLOR_ARTICULATION, 0.95);
            }
        }
    }

    /// The note on `string` in the beat of the same voice before (or after) this one, in this bar or the neighbouring bar of
    /// the system, and its x. A neighbouring beat without such a note gives none.
    fn adjacent_note(&self, voice_index: usize, beat_index: usize, string: i32, forward: bool) -> Option<(&'a Note, f32)> {
        let x_scale = self.x_scale;
        let at = |bar: &BarLayout<'a>, bl: &BeatLayout<'a>| {
            let note = bl.notes.iter().find(|n| n.note.string == string)?.note;
            Some((note, MARGIN_X + (bar.x + bl.x_in_bar) * x_scale + 4.5 * x_scale + self.shift(bar, voice_index, bl, note)))
        };
        let step = |i: usize| if forward { Some(i + 1) } else { i.checked_sub(1) };
        let bar = &self.bars[self.index];
        if let Some(bl) = step(beat_index).and_then(|i| beats_of(bar, voice_index).get(i)) {
            return at(bar, bl);
        }
        let adjacent = step(self.index).and_then(|i| self.bars.get(i))?;
        let beats = beats_of(adjacent, voice_index);
        at(adjacent, if forward { beats.first() } else { beats.last() }?)
    }
}

/// Chord name, diagram or text, and tempo, above a beat.
fn tab_beat_texts(p: &mut Painter, bl: &BeatLayout<'_>, beat_x: f32, st: &Staves, diagrams: Option<&mut f32>) {
    let beat = bl.beat;
    let chord_or_text = beat.chord_name.as_deref().filter(|t| !t.trim().is_empty()).or_else(|| beat.text.as_deref().filter(|t| !t.trim().is_empty()));
    let name = beat.chord_name.as_deref().filter(|t| !t.trim().is_empty());
    let diagram = name.zip(diagrams).and_then(|(n, right)| find_chord_diagram(n).map(|shape| (n, shape, right)));
    if let Some((name, shape, right)) = diagram {
        if beat_x >= *right + 2.0 {
            *right = chord_diagram(p, name, shape, beat_x, st.marks - st.rows.text - 5.0);
        } else {
            // The diagram before this one is in the way: the name alone.
            p.text(beat_x, st.marks - st.rows.text - 35.0, take_utf16(name, 14), 8.0, bold(COLOR_ACCENT));
        }
        if let Some(text) = beat.text.as_deref().filter(|t| !t.trim().is_empty() && *t != name) {
            p.text(beat_x, st.marks - st.rows.text, take_utf16(text, 14), 8.0, bold(COLOR_TEXT));
        }
    } else if let Some(t) = chord_or_text {
        p.text(beat_x, st.marks - st.rows.text, take_utf16(t, 16), 8.0, bold(COLOR_TEXT));
    }
    if let Some(bpm) = beat.automation.and_then(|a| a.tempo_bpm).filter(|&b| b > 0) {
        p.text(beat_x, st.marks - st.rows.tempo, format!("{bpm} bpm"), 7.2, bold(COLOR_ACCENT));
    }
}

fn tab_beams(p: &mut Painter, voice: Voice<'_, '_>, origin_x: f32, x_scale: f32, tab_bottom: f32) {
    let stem_top = tab_bottom + 5.0;
    let beam_y = tab_bottom + 18.5;
    let thickness = 1.9;
    for group in voice.beam_groups {
        let beats: Vec<&BeatLayout<'_>> = (group.start_beat_index..=group.end_beat_index)
            .filter_map(|i| voice.beats.get(i))
            .filter(|b| !b.beat.is_rest && !b.beat.is_empty)
            .collect();
        if beats.len() < 2 {
            continue;
        }
        let x = |bl: &BeatLayout<'_>| origin_x + bl.x_in_bar * x_scale + 4.5 * x_scale;
        for bl in &beats {
            let sx = x(bl);
            p.line(sx, stem_top, sx, beam_y, COLOR_TEXT, 0.9);
            for d in 0..bl.beat.dot_count() {
                p.dot(sx + 3.2 + f32::from(d) * 3.0, beam_y - 3.8, 1.1, COLOR_TEXT);
            }
        }
        p.line(x(beats[0]), beam_y, x(beats[beats.len() - 1]), beam_y, COLOR_TEXT, thickness);
        for level in 2..=group.max_beams {
            let ly = beam_y - fl(level - 1) * 2.8;
            for (start, end) in runs(&beats, level) {
                let sx = x(beats[start]);
                let ex = if end > start {
                    x(beats[end])
                } else if start == 0 {
                    sx + 5.5
                } else {
                    sx - 5.5
                };
                p.line(sx, ly, ex, ly, COLOR_TEXT, thickness * 0.85);
            }
        }
    }
}

fn tuplet_brackets(p: &mut Painter, voice: Voice<'_, '_>, origin_x: f32, x_scale: f32, y: f32) {
    for span in voice.tuplet_spans {
        let (Some(first), Some(last)) = (voice.beats.get(span.start_beat_index), voice.beats.get(span.end_beat_index)) else { continue };
        let x1 = origin_x + first.x_in_bar * x_scale + 1.5;
        let x2 = origin_x + last.x_in_bar * x_scale + 7.5 * x_scale;
        if x2 > x1 {
            tuplet_bracket(p, (x1, x2), y, -3.0, (span.enters, 6.5));
        }
    }
}

/// A line at `y` broken around the number, its ends turned by `hook`.
fn tuplet_bracket(p: &mut Painter, (x1, x2): (f32, f32), y: f32, hook: f32, (enters, font_size): (i32, f32)) {
    let mid_x = (x1 + x2) / 2.0;
    let label = enters.to_string();
    let gap = estimate_text_width(&label, font_size, false) / 2.0 + 2.0;
    p.line(x1, y + hook, x1, y, COLOR_MUTED, 0.75);
    p.line(x2, y + hook, x2, y, COLOR_MUTED, 0.75);
    if mid_x - gap > x1 {
        p.line(x1, y, mid_x - gap, y, COLOR_MUTED, 0.75);
    }
    if x2 > mid_x + gap {
        p.line(mid_x + gap, y, x2, y, COLOR_MUTED, 0.75);
    }
    p.text(mid_x, y + font_size * 0.35, label, font_size, bold_centered(COLOR_MUTED));
}

/// An arrow from beside a fret number up to `end_y`.
fn bend(p: &mut Painter, x: f32, y: f32, end_y: f32) {
    let end_x = x + 7.5;
    p.quad([x, y, end_x - 0.4, y - 0.8, end_x, end_y], COLOR_BEND, 0.95);
    p.line(end_x, end_y, end_x - 2.0, end_y + 2.8, COLOR_BEND, 0.95);
    p.line(end_x, end_y, end_x + 2.0, end_y + 2.8, COLOR_BEND, 0.95);
}

fn bend_text(note: &Note) -> Option<String> {
    note.effects.bend_points.iter().map(|b| b.value).max().map(bend_label)
}

/// From the middle of a fret number to where lines and curves beside it start.
fn note_half_width(note: &Note) -> f32 {
    estimate_text_width(&tab_label(note), TAB_FONT, false) / 2.0 + 1.5
}

fn vibrato_wave(p: &mut Painter, start: f32, end: f32, y: f32) {
    let (step, amp) = (2.8f32, 1.3f32);
    let mut x = start;
    let mut up = true;
    while x + step <= end {
        let next = x + step;
        p.quad([x, y, x + step / 2.0, y + if up { -amp } else { amp }, next, y], COLOR_ACCENT, 0.85);
        x = next;
        up = !up;
    }
}

fn tab_label(note: &Note) -> String {
    if note.is_dead {
        "x".to_owned()
    } else if note.is_ghost {
        format!("({})", note.fret)
    } else if note.effects.harmonic.is_some() {
        format!("<{}>", note.fret)
    } else {
        note.fret.to_string()
    }
}

fn bend_label(value: i32) -> String {
    match value {
        25 => "1/4".into(),
        50 => "1/2".into(),
        75 => "3/4".into(),
        100 => "Full".into(),
        125 => "1 1/4".into(),
        150 => "1 1/2".into(),
        200 => "2".into(),
        _ => {
            let (whole, frac) = (value / 100, value % 100);
            if frac == 0 {
                whole.to_string()
            } else if whole == 0 {
                format!("{}/4", frac / 25)
            } else {
                format!("{whole}.{}", frac / 10)
            }
        }
    }
}

fn tuning(track: &Track) -> String {
    if track.is_percussion {
        return "Percussion".into();
    }
    if track.strings.is_empty() {
        return "Standard".into();
    }
    let notes: Vec<String> = track
        .strings
        .iter()
        .rev()
        .map(|&m| {
            let m = m.clamp(0, 127);
            #[allow(clippy::cast_sign_loss)]
            let name = NOTE_NAMES[(m % 12) as usize];
            format!("{name}{}", m / 12 - 1)
        })
        .collect();
    let notes = notes.join(" ");
    if track.capo > 0 { format!("Tuning: {notes} (Capo {})", track.capo) } else { format!("Tuning: {notes}") }
}

/// A chord's fingering on a small grid, its name above, with `x` the left edge and `grid_bottom` the lowest fret wire. Returns
/// how far right it reaches.
fn chord_diagram(p: &mut Painter, label: &str, shape: &ChordDiagramShape, x: f32, grid_bottom: f32) -> f32 {
    let (string_gap, fret_gap) = (3.0, 3.8);
    let grid_top = grid_bottom - 4.0 * fret_gap;
    let (left, right) = (x + 1.0, x + 1.0 + 5.0 * string_gap);
    let marks_y = grid_top - 3.6;
    let name = take_utf16(label, 14);
    p.text(x, marks_y - 3.5, name, 8.0, bold(COLOR_ACCENT));
    for s in 0..6 {
        let sx = left + fl(s) * string_gap;
        p.line(sx, grid_top, sx, grid_bottom, COLOR_LINE, 0.8);
    }
    for f in 0..5 {
        let fy = grid_top + fl(f) * fret_gap;
        let nut = f == 0 && shape.base_fret <= 1;
        p.line(left, fy, right, fy, if nut { COLOR_TEXT } else { COLOR_LINE }, if nut { 2.2 } else { 0.8 });
    }
    let mut reach = right.max(x + estimate_text_width(name, 8.0, true));
    if shape.base_fret > 1 {
        let (label, fx) = (format!("{}fr", shape.base_fret), right + 2.0);
        p.text(fx, grid_top + fret_gap * 0.5 + 2.3, &label, 6.5, plain(COLOR_MUTED));
        reach = reach.max(fx + estimate_text_width(&label, 6.5, false));
    }
    for (i, &fret) in shape.frets.iter().take(6).enumerate() {
        let sx = left + fl(i32::try_from(i).unwrap_or(0)) * string_gap;
        match fret {
            f if f < 0 => {
                p.line(sx - 1.2, marks_y - 1.2, sx + 1.2, marks_y + 1.2, COLOR_MUTED, 0.9);
                p.line(sx - 1.2, marks_y + 1.2, sx + 1.2, marks_y - 1.2, COLOR_MUTED, 0.9);
            }
            0 => p.ops.push(Op::Circle { cx: sx, cy: marks_y, radius: 1.25, fill: None, stroke: Some(Stroke { color: COLOR_TEXT, width: 0.9 }) }),
            f => {
                let fret_row = if shape.base_fret > 1 { f - shape.base_fret + 1 } else { f };
                if (1..=4).contains(&fret_row) {
                    p.dot(sx, grid_top + (fl(fret_row) - 0.5) * fret_gap, 1.35, COLOR_TEXT);
                }
            }
        }
    }
    reach
}
