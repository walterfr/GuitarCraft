//! Proportional beat spacing, systems filled to a width and justified, beams, tuplet brackets and staff positions.
//!
//! Every float is computed in the same order as the Kotlin app does it, so both lay a score out to the same bits.

use std::borrow::Cow;
use std::collections::HashMap;

use guitarcraft_model::{Beat, Duration, ForcedAccidental, MasterBar, Note, Score, TimeSignature, Track, Tuplet, Voice, lyric_syllables_by_beat};

use crate::room::{LYRIC_LINES, lead_room, lyric_width};

pub const PPQ: i32 = 960;
pub const WHOLE_TICKS: i32 = PPQ * 4;
/// System width the app lays out to when none is given.
pub const DEFAULT_SYSTEM_WIDTH: f32 = 920.0;

const MIN_BEAT_WIDTH: f32 = 18.0;
const MAX_BEAT_WIDTH: f32 = 140.0;
const BASE_BEAT_PAD: f32 = 10.0;
const QUARTER_BEAT_SLOPE: f32 = 26.0;
const BASE_BAR_LEFT_PAD: f32 = 14.0;
const BASE_BAR_RIGHT_PAD: f32 = 12.0;
const SYSTEM_HEADER_BASE_PAD: f32 = 34.0;
const EMPTY_BAR_WIDTH: f32 = 76.0;
const LAST_SYSTEM_JUSTIFY_THRESHOLD: f32 = 0.65;

/// Diatonic staff position and accidental. `staff_step` counts from the middle line: B4 = 0 on a treble staff, D3 = 0 on
/// a bass staff. `accidental`: 0 none, 1 sharp, -1 flat, 2 natural sign.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct StavePitch {
    pub staff_step: i32,
    pub accidental: i32,
}

#[derive(Clone, Debug, PartialEq)]
pub struct NoteLayout<'a> {
    pub note: &'a Note,
    pub midi_pitch: i32,
    pub stave_pitch: StavePitch,
    pub is_percussion: bool,
    /// Grand staff only: the note is on the lower (bass) staff, and `stave_pitch` counts from that staff.
    pub on_bass_staff: bool,
}

#[derive(Clone, Debug, PartialEq)]
pub struct BeatLayout<'a> {
    pub beat_index: usize,
    pub beat: &'a Beat,
    pub x_in_bar: f32,
    pub width: f32,
    pub ticks: i32,
    pub notes: Vec<NoteLayout<'a>>,
}

/// Beats `start..=end` share a beam; `max_beams` is the most beams any of them has.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct BeamGroup {
    pub start_beat_index: usize,
    pub end_beat_index: usize,
    pub max_beams: i32,
}

/// Beats `start..=end` sit under one tuplet bracket numbered `enters`.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct TupletSpan {
    pub start_beat_index: usize,
    pub end_beat_index: usize,
    pub enters: i32,
}

/// One of voices 2 to 4 (`voice_index` 1..=3), its beats placed at the x of their time in the bar.
#[derive(Clone, Debug, PartialEq)]
pub struct VoiceLayout<'a> {
    pub voice_index: usize,
    pub beats: Vec<BeatLayout<'a>>,
    pub beam_groups: Vec<BeamGroup>,
    pub tuplet_spans: Vec<TupletSpan>,
}

#[derive(Clone, Debug, PartialEq)]
pub struct BarLayout<'a> {
    pub bar_index: usize,
    pub master_bar: Cow<'a, MasterBar>,
    pub x: f32,
    pub width: f32,
    pub beats: Vec<BeatLayout<'a>>,
    pub beam_groups: Vec<BeamGroup>,
    pub tuplet_spans: Vec<TupletSpan>,
    /// Voices 2 to 4 that play a note in this bar; `beats` and the rest above are voice 1.
    pub extra_voices: Vec<VoiceLayout<'a>>,
}

impl BarLayout<'_> {
    /// This bar on one staff of a grand staff: the other staff's notes go (beats stay, so positions and beams do not
    /// move); rests stay, so both staves show the silence.
    #[must_use]
    pub fn on_staff(&self, bass: bool) -> Self {
        let mut bar = self.clone();
        for b in bar.beats.iter_mut().chain(bar.extra_voices.iter_mut().flat_map(|v| &mut v.beats)).filter(|b| !b.beat.is_rest) {
            b.notes.retain(|n| n.on_bass_staff == bass);
        }
        bar
    }
}

#[derive(Clone, Debug, PartialEq)]
pub struct SystemLayout<'a> {
    pub system_index: usize,
    pub bars: Vec<BarLayout<'a>>,
    pub width: f32,
}

#[derive(Clone, Debug, PartialEq)]
pub struct ScoreLayout<'a> {
    pub track_index: i32,
    pub string_count: usize,
    pub is_percussion: bool,
    pub use_bass_clef: bool,
    /// Two notation staves, treble over bass; `use_bass_clef` is then false.
    pub grand_staff: bool,
    /// Notes are written an octave above their sound, as for guitar; the clef carries an 8 below.
    pub octave_clef: bool,
    pub systems: Vec<SystemLayout<'a>>,
    pub total_width: f32,
}

/// Grand staff split: middle C (MIDI 60) and up on the treble staff, the rest on the bass staff.
pub fn is_bass_staff_pitch(midi_pitch: i32) -> bool {
    midi_pitch < 60
}

/// Lays `track` out in systems at most `max_system_width` wide (the default width when it is not a positive number).
pub fn layout<'a>(score: &'a Score, track: &'a Track, max_system_width: f32) -> ScoreLayout<'a> {
    let ctx = BarContext::of(track);
    let raw = raw_bars(score, &ctx, track.bars.len());
    ctx.score_layout(pack(raw, usable_width(max_system_width)))
}

/// Lays `tracks` out so that the same bars share each system, at the same x and width: a bar is as wide as the
/// fullest of them needs. A track with fewer bars than the score gets empty ones.
pub fn layout_all<'a>(score: &'a Score, tracks: impl Iterator<Item = &'a Track>, max_system_width: f32) -> Vec<ScoreLayout<'a>> {
    let count = score.tracks.iter().map(|t| t.bars.len()).max().unwrap_or(0).max(score.master_bars.len());
    let contexts: Vec<BarContext<'_>> = tracks.map(BarContext::of).collect();
    let mut tracks: Vec<Vec<RawBar<'_>>> = contexts.iter().map(|ctx| raw_bars(score, ctx, count)).collect();
    for i in 0..count {
        let content = tracks.iter().map(|bars| bars[i].content()).fold(1.0, f32::max);
        let pads = tracks.iter().map(|bars| bars[i].pads()).fold([0.0f32; 3], |a, b| [a[0].max(b[0]), a[1].max(b[1]), a[2].max(b[2])]);
        for bars in &mut tracks {
            bars[i].fit(pads, content);
        }
    }
    let width = usable_width(max_system_width);
    contexts.iter().zip(tracks).map(|(ctx, raw)| ctx.score_layout(pack(raw, width))).collect()
}

fn usable_width(max_system_width: f32) -> f32 {
    if max_system_width.is_finite() && max_system_width > 0.0 { max_system_width } else { DEFAULT_SYSTEM_WIDTH }
}

/// The first `count` bars of the track, empty past its end.
fn raw_bars<'a>(score: &'a Score, ctx: &BarContext<'a>, count: usize) -> Vec<RawBar<'a>> {
    let track = ctx.track;
    let master_bar = |bar_index: usize| {
        let own = track.bars.get(bar_index).and_then(|b| usize::try_from(b.master_bar_index).ok()).and_then(|i| score.master_bars.get(i));
        own.or_else(|| score.master_bars.get(bar_index))
    };
    (0..count)
        .map(|bar_index| {
            let mb = master_bar(bar_index)
                .map_or_else(|| Cow::Owned(MasterBar { index: i32::try_from(bar_index).unwrap_or(i32::MAX), ..MasterBar::default() }), Cow::Borrowed);
            let prev = bar_index.checked_sub(1).and_then(master_bar);
            let voices = track.bars.get(bar_index).map_or(&[][..], |b| &b.voices);
            raw_bar(bar_index, voices, mb, prev, ctx)
        })
        .collect()
}

struct BarContext<'a> {
    track: &'a Track,
    /// Per shown lyrics line: (bar, beat of voice 1) -> syllable.
    lyrics: Vec<HashMap<(usize, usize), &'a str>>,
    use_bass_clef: bool,
    grand_staff: bool,
}

impl<'a> BarContext<'a> {
    fn of(track: &'a Track) -> Self {
        let grand_staff = track.grand_staff && !track.is_percussion;
        let lyrics = track.lyrics.iter().take(LYRIC_LINES).map(|line| lyric_syllables_by_beat(track, line).into_iter().collect()).collect();
        Self { track, lyrics, use_bass_clef: track.uses_bass_clef(), grand_staff }
    }

    fn octave_clef(&self) -> bool {
        !self.grand_staff && !self.track.is_percussion
    }

    fn score_layout(&self, systems: Vec<SystemLayout<'a>>) -> ScoreLayout<'a> {
        ScoreLayout {
            track_index: self.track.index,
            string_count: self.track.strings.len().max(1),
            is_percussion: self.track.is_percussion,
            use_bass_clef: self.use_bass_clef,
            octave_clef: self.octave_clef(),
            grand_staff: self.grand_staff,
            total_width: systems.iter().map(|s| s.width).fold(None, |m: Option<f32>, w| Some(m.map_or(w, |m| m.max(w)))).unwrap_or(0.0),
            systems,
        }
    }
}

struct RawBar<'a> {
    bar_index: usize,
    master_bar: Cow<'a, MasterBar>,
    base_left_pad: f32,
    system_start_extra_pad: f32,
    right_pad: f32,
    natural_width: f32,
    beats: Vec<BeatLayout<'a>>,
    beam_groups: Vec<BeamGroup>,
    tuplet_spans: Vec<TupletSpan>,
    extra_voices: Vec<VoiceLayout<'a>>,
}

impl RawBar<'_> {
    /// Width between the paddings.
    fn content(&self) -> f32 {
        1.0f32.max(self.natural_width - self.base_left_pad - self.right_pad)
    }

    /// Left, system start and right padding.
    fn pads(&self) -> [f32; 3] {
        [self.base_left_pad, self.system_start_extra_pad, self.right_pad]
    }

    /// Takes these paddings and stretches the beats over a content of `content`.
    fn fit(&mut self, [left, start, right]: [f32; 3], content: f32) {
        let scale = content / self.content();
        for b in self.beats.iter_mut().chain(self.extra_voices.iter_mut().flat_map(|v| &mut v.beats)) {
            b.x_in_bar = left + (b.x_in_bar - self.base_left_pad) * scale;
            b.width *= scale;
        }
        (self.base_left_pad, self.system_start_extra_pad, self.right_pad) = (left, start, right);
        self.natural_width = left + content + right;
    }
}

#[allow(clippy::cast_precision_loss)]
fn raw_bar<'a>(bar_index: usize, voices: &'a [Voice], mb: Cow<'a, MasterBar>, prev: Option<&MasterBar>, ctx: &BarContext<'a>) -> RawBar<'a> {
    let beats = voices.first().map_or(&[][..], |v| &v.beats);
    let plays = |v: &Voice| v.beats.iter().any(|b| !b.is_rest && !b.is_empty && !b.notes.is_empty());
    let extras: Vec<(usize, &[Beat])> = voices.iter().enumerate().skip(1).filter(|(_, v)| plays(v)).map(|(i, v)| (i, &v.beats[..])).collect();
    let time_change = mb.shows_time_signature_after(prev);
    let key_change = prev.is_none_or(|p| p.key_signature != mb.key_signature);
    let key_accidentals = mb.key_signature.wrapping_abs().min(7);
    let later = bar_index > 0;

    let base_left_pad = BASE_BAR_LEFT_PAD
        + if mb.is_repeat_start { 10.0 } else { 0.0 }
        + if later && time_change { 26.0 } else { 0.0 }
        + if later && key_change && key_accidentals > 0 { key_accidentals as f32 * 8.0 } else { 0.0 };
    let system_start_extra_pad = SYSTEM_HEADER_BASE_PAD + key_accidentals as f32 * 8.0 + if later { 0.0 } else { 26.0 };
    let right_pad = BASE_BAR_RIGHT_PAD + if mb.repeat_count > 0 { 10.0 } else { 0.0 };
    // A manual width scales the content only; the paddings stay.
    let width_scale = mb.width_scale.clamp(MasterBar::MIN_WIDTH_SCALE, MasterBar::MAX_WIDTH_SCALE);

    let mut raw = RawBar {
        bar_index,
        master_bar: mb,
        base_left_pad,
        system_start_extra_pad,
        right_pad,
        natural_width: 0.0,
        beats: Vec::new(),
        beam_groups: Vec::new(),
        tuplet_spans: Vec::new(),
        extra_voices: Vec::new(),
    };
    let pads = base_left_pad + right_pad;
    let empty_content = EMPTY_BAR_WIDTH.max(pads + 48.0) - base_left_pad - right_pad;
    if beats.is_empty() && extras.is_empty() {
        raw.natural_width = pads + empty_content * width_scale;
        return raw;
    }

    let prefer_flats = raw.master_bar.key_signature < 0;
    let track = ctx.track;
    let note_layouts = |beat: &'a Beat| -> Vec<NoteLayout<'a>> {
        beat.notes
            .iter()
            .map(|note| {
                let midi = midi_pitch(track, note);
                let on_bass = ctx.grand_staff && is_bass_staff_pitch(midi);
                let stave_pitch = if track.is_percussion {
                    percussion_stave_pitch(midi)
                } else {
                    midi_to_stave_pitch(
                        if ctx.octave_clef() { midi + 12 } else { midi },
                        ctx.use_bass_clef || on_bass,
                        prefer_flats,
                        note.forced_accidental,
                    )
                };
                NoteLayout { note, midi_pitch: midi, stave_pitch, is_percussion: track.is_percussion, on_bass_staff: on_bass }
            })
            .collect()
    };
    // A key signature ends nearer to the notes than a barline, repeat dots or a time signature do.
    let free = if later && key_change && !time_change && key_accidentals > 0 { 13.8 + key_accidentals as f32 } else { 18.0 };
    let first: Vec<BeatLayout<'a>> = std::iter::once(beats)
        .chain(extras.iter().map(|(_, beats)| *beats))
        .filter_map(<[Beat]>::first)
        .filter(|b| !b.is_rest && !b.is_empty && !b.notes.is_empty())
        .map(|beat| BeatLayout { beat_index: 0, beat, x_in_bar: 0.0, width: 0.0, ticks: 0, notes: note_layouts(beat) })
        .collect();
    raw.base_left_pad = base_left_pad + lead_room(&first, free);
    let mut cursor = raw.base_left_pad;
    let widths = beat_widths(bar_index, beats, &extras, (width_scale, right_pad), ctx);
    // Where voice 1 puts each time of the bar; the other voices are placed between these points.
    let mut anchors: Vec<(i64, f32)> = Vec::with_capacity(beats.len() + 2);
    let mut tick = 0i64;
    for (i, beat) in beats.iter().enumerate() {
        let ticks = beat_ticks(beat);
        let end = tick + i64::from(ticks);
        let width = widths[i];
        anchors.push((tick, cursor));
        raw.beats.push(BeatLayout { beat_index: i, beat, x_in_bar: cursor, width, ticks, notes: note_layouts(beat) });
        cursor += width;
        tick = end;
    }
    anchors.push((tick, cursor));
    let last_tick = extras.iter().map(|(_, beats)| beats.iter().map(|b| i64::from(beat_ticks(b))).sum()).max().unwrap_or(0);
    if last_tick > tick {
        // Another voice goes on after voice 1 ended.
        let needed = room_needed(&extras, tick, last_tick);
        cursor += if beats.is_empty() { needed.max(empty_content) } else { needed } * width_scale;
        anchors.push((last_tick, cursor));
    }
    let time_signature = raw.master_bar.time_signature;
    for (voice_index, beats) in extras {
        let mut start = 0i64;
        let placed: Vec<BeatLayout<'a>> = beats
            .iter()
            .enumerate()
            .map(|(beat_index, beat)| {
                let ticks = beat_ticks(beat);
                let x = x_at(&anchors, start);
                start += i64::from(ticks);
                BeatLayout { beat_index, beat, x_in_bar: x, width: x_at(&anchors, start) - x, ticks, notes: note_layouts(beat) }
            })
            .collect();
        raw.extra_voices.push(VoiceLayout {
            voice_index,
            beam_groups: beam_groups(&placed, time_signature),
            tuplet_spans: tuplet_spans(beats),
            beats: placed,
        });
    }
    raw.beam_groups = beam_groups(&raw.beats, time_signature);
    raw.tuplet_spans = tuplet_spans(beats);
    raw.natural_width = cursor + right_pad;
    raw
}

/// The width of each beat of voice 1. A syllable has the beats up to the next one, or to the end of the bar; its own beat
/// makes up for what they lack.
fn beat_widths(
    bar_index: usize,
    beats: &[Beat],
    extras: &[(usize, &[Beat])],
    (width_scale, right_pad): (f32, f32),
    ctx: &BarContext<'_>,
) -> Vec<f32> {
    let mut start = 0i64;
    let mut widths: Vec<f32> = beats
        .iter()
        .map(|beat| {
            let ticks = beat_ticks(beat);
            let from = start;
            start += i64::from(ticks);
            beat_width(ticks).max(room_needed(extras, from, start)) * width_scale
        })
        .collect();
    for line in &ctx.lyrics {
        let sung: Vec<(usize, &str)> = (0..beats.len()).filter_map(|i| Some((i, *line.get(&(bar_index, i))?))).collect();
        for (k, &(i, syllable)) in sung.iter().enumerate() {
            let next = sung.get(k + 1).map(|(next, _)| *next);
            let spare = if next.is_none() { right_pad } else { 0.0 };
            let room = widths[i..next.unwrap_or(beats.len())].iter().fold(spare, |room, width| room + width);
            let needed = lyric_width(syllable, MAX_BEAT_WIDTH);
            if needed > room {
                widths[i] += needed - room;
            }
        }
    }
    widths
}

/// Room the `voices` need between two times: each beat's own width, by the part of it that falls there.
#[allow(clippy::cast_precision_loss)]
fn room_needed(voices: &[(usize, &[Beat])], from: i64, to: i64) -> f32 {
    let room = |beats: &[Beat]| {
        let (mut start, mut sum) = (0i64, 0.0f32);
        for beat in beats {
            let ticks = beat_ticks(beat);
            let end = start + i64::from(ticks);
            let overlap = to.min(end) - from.max(start);
            if overlap > 0 {
                sum += beat_width(ticks) * (overlap as f32 / ticks as f32);
            }
            start = end;
        }
        sum
    };
    voices.iter().map(|(_, beats)| room(beats)).fold(0.0, f32::max)
}

/// The x of time `tick` between the anchors (time, x), which are in order.
#[allow(clippy::cast_precision_loss)]
fn x_at(anchors: &[(i64, f32)], tick: i64) -> f32 {
    let next = anchors.partition_point(|(t, _)| *t <= tick);
    match (next.checked_sub(1).and_then(|i| anchors.get(i)), anchors.get(next)) {
        (Some(&(t0, x0)), Some(&(t1, x1))) => x0 + (x1 - x0) * ((tick - t0) as f32 / (t1 - t0) as f32),
        (Some(&(_, x)), None) | (None, Some(&(_, x))) => x,
        (None, None) => 0.0,
    }
}

fn pack(raw: Vec<RawBar<'_>>, max_width: f32) -> Vec<SystemLayout<'_>> {
    let mut groups: Vec<Vec<RawBar<'_>>> = Vec::new();
    let mut current: Vec<RawBar<'_>> = Vec::new();
    let mut current_width = 0.0f32;
    for bar in raw {
        let effective = if current.is_empty() { bar.natural_width + bar.system_start_extra_pad } else { bar.natural_width };
        if !current.is_empty() && current_width + effective > max_width {
            current_width = bar.natural_width + bar.system_start_extra_pad;
            groups.push(std::mem::replace(&mut current, vec![bar]));
        } else {
            current_width += effective;
            current.push(bar);
        }
    }
    if !current.is_empty() {
        groups.push(current);
    }

    let last = groups.len().saturating_sub(1);
    groups.into_iter().enumerate().map(|(system_index, group)| justify(system_index, group, system_index == last, max_width)).collect()
}

#[allow(clippy::cast_possible_truncation)]
fn justify(system_index: usize, group: Vec<RawBar<'_>>, is_last: bool, max_width: f32) -> SystemLayout<'_> {
    let natural_total =
        group.iter().enumerate().fold(0.0f32, |acc, (i, raw)| acc + raw.natural_width + if i == 0 { raw.system_start_extra_pad } else { 0.0 });
    let justify = natural_total < max_width && (!is_last || natural_total >= max_width * LAST_SYSTEM_JUSTIFY_THRESHOLD);
    let total_extra = if justify { max_width - natural_total } else { 0.0 };
    let total_content = (group.iter().map(|raw| f64::from(raw.content())).sum::<f64>() as f32).max(1.0);

    let mut bar_x = 0.0f32;
    let mut bars = Vec::with_capacity(group.len());
    for (i, raw) in group.into_iter().enumerate() {
        let header_extra = if i == 0 { raw.system_start_extra_pad } else { 0.0 };
        let left_pad = raw.base_left_pad + header_extra;
        let content_natural = raw.content();
        let bar_extra = total_extra * (content_natural / total_content);
        let width = raw.natural_width + header_extra + bar_extra;
        let target = (width - left_pad - raw.right_pad).max(content_natural);
        let scale = target / content_natural;
        let (mut beats, mut extra_voices) = (raw.beats, raw.extra_voices);
        for b in beats.iter_mut().chain(extra_voices.iter_mut().flat_map(|v| &mut v.beats)) {
            b.x_in_bar = left_pad + (b.x_in_bar - raw.base_left_pad) * scale;
            b.width *= scale;
        }
        bars.push(BarLayout {
            bar_index: raw.bar_index,
            master_bar: raw.master_bar,
            x: bar_x,
            width,
            beats,
            beam_groups: raw.beam_groups,
            tuplet_spans: raw.tuplet_spans,
            extra_voices,
        });
        bar_x += width;
    }
    SystemLayout { system_index, bars, width: bar_x }
}

/// Length of a beat at 960 ticks a quarter: dots and tuplet included, at least 1.
#[allow(clippy::cast_possible_truncation)]
pub fn beat_ticks(beat: &Beat) -> i32 {
    let base = WHOLE_TICKS / beat.duration.denominator().max(1);
    let dotted = beat.augment(i64::from(base)) as i32;
    match beat.tuplet {
        Some(Tuplet { enters, times }) if enters > 0 && times > 0 => (dotted.wrapping_mul(times) / enters).max(1),
        _ => dotted.max(1),
    }
}

/// Width given to a beat of `ticks`, before justification.
#[allow(clippy::cast_precision_loss)]
pub fn beat_width(ticks: i32) -> f32 {
    (BASE_BEAT_PAD + (ticks as f32 / PPQ as f32) * QUARTER_BEAT_SLOPE).clamp(MIN_BEAT_WIDTH, MAX_BEAT_WIDTH)
}

/// Sounding pitch of a note: string tuning + capo + fret, or the fret itself (drums, or a string the track lacks).
pub fn midi_pitch(track: &Track, note: &Note) -> i32 {
    match usize::try_from(note.string).ok().filter(|_| !track.is_percussion).and_then(|s| s.checked_sub(1)).and_then(|s| track.strings.get(s)) {
        Some(open) => open.wrapping_add(track.capo).wrapping_add(note.fret),
        None => note.fret,
    }
}

pub fn midi_to_stave_pitch(midi_pitch: i32, bass_clef: bool, prefer_flats: bool, forced: ForcedAccidental) -> StavePitch {
    let m = midi_pitch.clamp(0, 127);
    let (octave, pc) = (m / 12, m % 12);
    let reference = if bass_clef { 29 } else { 41 };
    // A white key spelt B#/E# (forced sharp) or Cb/Fb (forced flat).
    let enharmonic = match (forced, pc) {
        (ForcedAccidental::Sharp, 0) => Some((octave * 7 - 1, 1)),
        (ForcedAccidental::Sharp, 5) => Some((octave * 7 + 2, 1)),
        (ForcedAccidental::Flat, 4) => Some((octave * 7 + 3, -1)),
        (ForcedAccidental::Flat, 11) => Some((octave * 7 + 7, -1)),
        _ => None,
    };
    if let Some((step, accidental)) = enharmonic {
        return StavePitch { staff_step: step - reference, accidental };
    }
    let flats = match forced {
        ForcedAccidental::Flat => true,
        ForcedAccidental::Sharp => false,
        _ => prefer_flats,
    };
    const SHARPS: [(i32, i32); 12] = [(0, 0), (0, 1), (1, 0), (1, 1), (2, 0), (3, 0), (3, 1), (4, 0), (4, 1), (5, 0), (5, 1), (6, 0)];
    const FLATS: [(i32, i32); 12] = [(0, 0), (1, -1), (1, 0), (2, -1), (2, 0), (3, 0), (4, -1), (4, 0), (5, -1), (5, 0), (6, -1), (6, 0)];
    #[allow(clippy::cast_sign_loss)]
    let (step, accidental) = if flats { FLATS } else { SHARPS }[pc as usize];
    let is_black = matches!(pc, 1 | 3 | 6 | 8 | 10);
    let accidental = if forced == ForcedAccidental::Natural && !is_black { 2 } else { accidental };
    // B4 (MIDI 71) = 5 * 7 + 6 = 41; D3 (MIDI 50) = 4 * 7 + 1 = 29.
    StavePitch { staff_step: octave * 7 + step - reference, accidental }
}

/// Staff position of a drum note in the layout (the legend uses `percussion_piece`).
pub fn percussion_stave_pitch(midi_pitch: i32) -> StavePitch {
    let staff_step = match midi_pitch {
        35 | 36 => -3,
        41 | 43 => -2,
        38 | 40 => 1,
        45 => 0,
        47 => 2,
        48 | 50 => 3,
        42 | 44 | 46 => 5,
        49 | 55 | 57 => 6,
        51 | 53 | 59 => 4,
        _ => midi_pitch % 7 - 3,
    };
    StavePitch { staff_step, accidental: 0 }
}

pub fn beam_count(duration: Duration) -> i32 {
    match duration {
        Duration::Eighth => 1,
        Duration::Sixteenth => 2,
        Duration::ThirtySecond => 3,
        Duration::SixtyFourth => 4,
        _ => 0,
    }
}

fn beam_unit_ticks(ts: TimeSignature) -> i32 {
    let num = ts.numerator.max(1);
    let den = ts.denominator.max(1);
    match () {
        // Compound meters (3/8, 6/8, 9/8, 12/8): three eighths a beam.
        () if den == 8 && num % 3 == 0 => 1440,
        () if den == 16 && num % 3 == 0 => 720,
        () if den <= 4 => (WHOLE_TICKS / den).max(PPQ),
        () => PPQ,
    }
}

/// Runs of beamable beats (eighths and shorter) within one beat unit of the time signature.
pub fn beam_groups(beats: &[BeatLayout<'_>], time_signature: TimeSignature) -> Vec<BeamGroup> {
    let mut groups = Vec::new();
    if beats.len() < 2 {
        return groups;
    }
    let unit_ticks = beam_unit_ticks(time_signature);
    // (start, unit, most beams)
    let mut open: Option<(usize, i32, i32)> = None;
    let mut flush = |open: &mut Option<(usize, i32, i32)>, end: Option<usize>| {
        if let (Some((start, _, max_beams)), Some(end)) = (open.take(), end)
            && end > start
        {
            groups.push(BeamGroup { start_beat_index: start, end_beat_index: end, max_beams });
        }
    };
    let mut tick = 0i32;
    for (i, bl) in beats.iter().enumerate() {
        let beat = bl.beat;
        let beams = if beat.is_rest || beat.is_empty { 0 } else { beam_count(beat.duration) };
        let unit = tick / unit_ticks;
        match &mut open {
            Some((_, group_unit, max_beams)) if beams > 0 && *group_unit == unit => *max_beams = (*max_beams).max(beams),
            _ => {
                flush(&mut open, i.checked_sub(1));
                if beams > 0 {
                    open = Some((i, unit, beams));
                }
            }
        }
        tick = tick.wrapping_add(bl.ticks);
    }
    flush(&mut open, beats.len().checked_sub(1));
    groups
}

/// Runs of beats with the same tuplet; a run of one note value closes once it holds `enters` beats.
pub fn tuplet_spans(beats: &[Beat]) -> Vec<TupletSpan> {
    let mut spans = Vec::new();
    if beats.len() < 2 {
        return spans;
    }
    struct Run {
        tuplet: Tuplet,
        start: usize,
        count: i32,
        first: Duration,
        uniform: bool,
    }
    let mut run: Option<Run> = None;
    let mut flush = |run: &mut Option<Run>, end: Option<usize>| {
        if let (Some(r), Some(end)) = (run.take(), end)
            && end > r.start
        {
            spans.push(TupletSpan { start_beat_index: r.start, end_beat_index: end, enters: r.tuplet.enters });
        }
    };
    for (i, beat) in beats.iter().enumerate() {
        let Some(t) = beat.tuplet.filter(|t| t.enters > 1) else {
            flush(&mut run, i.checked_sub(1));
            continue;
        };
        match &mut run {
            Some(r) if r.tuplet == t => {
                if beat.duration.denominator() != r.first.denominator() {
                    r.uniform = false;
                }
                r.count += 1;
                if r.uniform && r.count == t.enters {
                    flush(&mut run, Some(i));
                }
            }
            _ => {
                flush(&mut run, i.checked_sub(1));
                run = Some(Run { tuplet: t, start: i, count: 1, first: beat.duration, uniform: true });
            }
        }
    }
    flush(&mut run, beats.len().checked_sub(1));
    spans
}
