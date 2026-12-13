//! Rhythmic integrity, bar arrangement and scale-finding tools.
use std::collections::VecDeque;

use guitarcraft_model::theory::{NOTE_NAMES, SCALES, scale_pitch_classes};
use guitarcraft_model::{Bar, Beat, BeatEffects, Duration, MasterBar, Score, TimeSignature, Voice};

pub const PPQ: i64 = 960;
pub const WHOLE_TICKS: i64 = PPQ * 4;

/// A bar whose voice does not add up to the length of its time signature.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct BarDurationIssue {
    pub track_index: usize,
    pub bar_index: usize,
    pub voice_index: usize,
    pub expected_ticks: i64,
    pub actual_ticks: i64,
}

/// How well a scale covers the notes of a track.
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct ScaleMatch {
    pub root_pitch_class: i32,
    pub root_name: &'static str,
    pub scale_name: &'static str,
    pub matched_notes: usize,
    pub total_notes: usize,
    pub coverage: f32,
}

/// Length of a beat at 960 ticks a quarter: dots and tuplet included, at least 1.
pub fn beat_ticks(beat: &Beat) -> i64 {
    let mut ticks = WHOLE_TICKS / i64::from(beat.duration.denominator().max(1));
    ticks = beat.augment(ticks);
    if let Some(tuplet) = beat.tuplet
        && tuplet.enters > 0
        && tuplet.times > 0
    {
        ticks = ticks.wrapping_mul(i64::from(tuplet.times)) / i64::from(tuplet.enters);
    }
    ticks.max(1)
}

/// Length of a bar in `time_signature`, at least 1.
pub fn expected_bar_ticks(time_signature: &TimeSignature) -> i64 {
    let num = i64::from(time_signature.numerator.max(1));
    let den = i64::from(time_signature.denominator.max(1));
    (WHOLE_TICKS.wrapping_mul(num) / den).max(1)
}

/// The bars (voices 1 to 4) whose beats do not add up to the time signature, for one track or all. Voices after the first that are
/// empty are ignored, and so are free-time and pickup bars.
pub fn check_bar_durations(score: &Score, track_index: Option<usize>) -> Vec<BarDurationIssue> {
    let mut issues = Vec::new();
    for ti in target_tracks(score, track_index) {
        for (bi, bar) in score.tracks[ti].bars.iter().enumerate() {
            let Some(master_bar) = resolve_master_bar(score, bar, bi) else { continue };
            if has_flexible_length(master_bar) {
                continue;
            }
            let expected = expected_bar_ticks(&master_bar.time_signature);
            if bar.voices.is_empty() {
                issues.push(BarDurationIssue { track_index: ti, bar_index: bi, voice_index: 0, expected_ticks: expected, actual_ticks: 0 });
                continue;
            }
            for (vi, voice) in bar.voices.iter().enumerate().take(4) {
                if vi > 0 && is_voice_empty(voice) {
                    continue;
                }
                let actual = voice_ticks(voice);
                if actual != expected {
                    issues.push(BarDurationIssue { track_index: ti, bar_index: bi, voice_index: vi, expected_ticks: expected, actual_ticks: actual });
                }
            }
        }
    }
    issues.sort_by_key(|i| (i.track_index, i.bar_index, i.voice_index));
    issues
}

/// Pads short bars with rests and trims the beats that overflow, for one track or all.
pub fn complete_or_reduce_bars_with_rests(score: &Score, track_index: Option<usize>) -> Score {
    let targets = target_tracks(score, track_index);
    let mut out = score.clone();
    for ti in targets {
        for (bi, bar) in out.tracks[ti].bars.iter_mut().enumerate() {
            if let Some(master_bar) = resolve_master_bar(score, bar, bi)
                && !has_flexible_length(master_bar)
            {
                *bar = normalize_bar_voices(bar, expected_bar_ticks(&master_bar.time_signature));
            }
        }
    }
    out
}

/// Repacks the first voice of a track into bars of the master bars' lengths (splitting beats across barlines with ties), adding master
/// bars when the music needs them. Other tracks get the same bar count, padded with rests.
pub fn arrange_bars(score: &Score, track_index: usize) -> Score {
    let Some(track) = score.tracks.get(track_index) else { return score.clone() };
    let base: Vec<MasterBar> = if score.master_bars.is_empty() { vec![MasterBar::default()] } else { score.master_bars.clone() };
    let last_time_signature = base.last().map_or(TimeSignature { numerator: 4, denominator: 4 }, |m| m.time_signature);

    let mut queue: VecDeque<Beat> = VecDeque::new();
    for bar in &track.bars {
        let Some(v0) = bar.voices.first() else { continue };
        for beat in &v0.beats {
            if beat.is_empty && beat.notes.is_empty() && beat.text.is_none() && beat.chord_name.is_none() {
                continue;
            }
            queue.push_back(beat.clone());
        }
    }

    let mut packed: Vec<Vec<Beat>> = Vec::new();
    let mut bar_idx = 0;
    while bar_idx < base.len() || !queue.is_empty() {
        let time_signature = base.get(bar_idx).map_or(last_time_signature, |m| m.time_signature);
        packed.push(pack_bar(&mut queue, expected_bar_ticks(&time_signature)));
        bar_idx += 1;
    }

    let total_bars = base.len().max(packed.len());
    let template = base.last().cloned().unwrap_or_default();
    let master_bars: Vec<MasterBar> = (0..total_bars)
        .map(|idx| match base.get(idx) {
            Some(m) => MasterBar { index: to_i32(idx), ..m.clone() },
            None => MasterBar {
                index: to_i32(idx),
                time_signature: template.time_signature,
                key_signature: template.key_signature,
                triplet_feel: template.triplet_feel,
                ..MasterBar::default()
            },
        })
        .collect();

    let mut out = score.clone();
    for (ti, t) in out.tracks.iter_mut().enumerate() {
        let old_bars = std::mem::take(&mut t.bars);
        t.bars = (0..total_bars)
            .map(|bi| {
                let existing = old_bars.get(bi);
                let expected = expected_bar_ticks(&master_bars[bi].time_signature);
                if ti == track_index {
                    let secondary = existing
                        .into_iter()
                        .flat_map(|b| b.voices.iter().skip(1).take(3))
                        .filter(|v| !is_voice_empty(v))
                        .map(|v| normalize_voice(v, expected));
                    let mut voices = vec![Voice { beats: packed[bi].clone() }];
                    voices.extend(secondary);
                    Bar { master_bar_index: to_i32(bi), voices }
                } else if let Some(b) = existing {
                    Bar { master_bar_index: to_i32(bi), ..b.clone() }
                } else {
                    Bar { master_bar_index: to_i32(bi), voices: vec![Voice { beats: rest_beats_for_ticks(expected) }] }
                }
            })
            .collect();
    }
    out.master_bars = master_bars;
    out
}

/// Takes beats off the front of `queue` until a bar of `capacity` ticks is full.
fn pack_bar(queue: &mut VecDeque<Beat>, capacity: i64) -> Vec<Beat> {
    let mut remaining = capacity;
    let mut bar_beats: Vec<Beat> = Vec::new();
    while remaining > 0 {
        let Some(next) = queue.front() else { break };
        let ticks = beat_ticks(next);
        if ticks <= remaining {
            remaining -= ticks;
            bar_beats.extend(queue.pop_front());
        } else if let Some((first, second)) = try_split_beat(next, remaining, ticks) {
            queue.pop_front();
            bar_beats.extend(first);
            for beat in second.into_iter().rev() {
                queue.push_front(beat);
            }
            remaining = 0;
        } else if bar_beats.is_empty() {
            // Unsplittable tuplet remainder alone in the bar: keep it whole.
            bar_beats.extend(queue.pop_front());
            remaining = 0;
        } else {
            // Pad the gap and move the beat to the next bar.
            if remaining >= 60 {
                bar_beats.extend(rest_beats_for_ticks(remaining));
            }
            remaining = 0;
        }
    }
    if remaining > 0 {
        bar_beats.extend(rest_beats_for_ticks(remaining));
    }
    if bar_beats.is_empty() {
        bar_beats.push(quarter_rest());
    }
    bar_beats
}

/// The 15 best scales for the notes of a track: by coverage, then matched notes, then smaller scales, then catalog order, then root.
pub fn find_matching_scales(score: &Score, track_index: usize) -> Vec<ScaleMatch> {
    let Some(track) = score.tracks.get(track_index) else { return Vec::new() };
    if track.is_percussion || track.strings.is_empty() {
        return Vec::new();
    }
    let mut pitch_classes: Vec<i32> = Vec::new();
    for beat in track.bars.iter().flat_map(|b| &b.voices).flat_map(|v| &v.beats) {
        if beat.is_empty || beat.is_rest {
            continue;
        }
        for note in beat.notes.iter().filter(|n| !n.is_dead) {
            let Some(open) = usize::try_from(note.string.wrapping_sub(1)).ok().and_then(|s| track.strings.get(s)) else { continue };
            let midi = open.wrapping_add(track.capo).wrapping_add(note.fret);
            pitch_classes.push(midi.wrapping_rem(12).wrapping_add(12).wrapping_rem(12));
        }
    }
    let total_notes = pitch_classes.len();
    if total_notes == 0 {
        return Vec::new();
    }

    // (match, scale size, scale index)
    let mut ranked: Vec<(ScaleMatch, usize, usize)> = Vec::with_capacity(12 * SCALES.len());
    for root in 0..12 {
        for (scale_idx, scale) in SCALES.iter().enumerate() {
            let scale_set = scale_pitch_classes(root, scale);
            let matched = pitch_classes.iter().filter(|pc| scale_set.contains(pc)).count();
            if matched == 0 {
                continue;
            }
            let coverage = matched as f32 / total_notes as f32;
            let m = ScaleMatch {
                root_pitch_class: root,
                root_name: NOTE_NAMES[root as usize],
                scale_name: scale.name,
                matched_notes: matched,
                total_notes,
                coverage,
            };
            ranked.push((m, scale.intervals.len(), scale_idx));
        }
    }
    ranked.sort_by(|a, b| {
        b.0.coverage
            .total_cmp(&a.0.coverage)
            .then(b.0.matched_notes.cmp(&a.0.matched_notes))
            .then(a.1.cmp(&b.1))
            .then(a.2.cmp(&b.2))
            .then(a.0.root_pitch_class.cmp(&b.0.root_pitch_class))
    });
    ranked.into_iter().take(15).map(|r| r.0).collect()
}

fn to_i32(n: usize) -> i32 {
    i32::try_from(n).unwrap_or(i32::MAX)
}

fn target_tracks(score: &Score, track_index: Option<usize>) -> Vec<usize> {
    match track_index {
        None => (0..score.tracks.len()).collect(),
        Some(i) if i < score.tracks.len() => vec![i],
        Some(_) => Vec::new(),
    }
}

fn resolve_master_bar<'a>(score: &'a Score, bar: &Bar, fallback_index: usize) -> Option<&'a MasterBar> {
    usize::try_from(bar.master_bar_index).ok().and_then(|i| score.master_bars.get(i)).or_else(|| score.master_bars.get(fallback_index))
}

/// Free-time and pickup bars have no fixed length.
fn has_flexible_length(master_bar: &MasterBar) -> bool {
    master_bar.is_free_time || master_bar.is_anacrusis
}

fn is_voice_empty(voice: &Voice) -> bool {
    voice.beats.iter().all(|b| b.is_empty)
}

fn voice_ticks(voice: &Voice) -> i64 {
    voice.beats.iter().fold(0i64, |acc, b| acc.wrapping_add(beat_ticks(b)))
}

fn quarter_rest() -> Beat {
    Beat { duration: Duration::Quarter, is_rest: true, ..Beat::default() }
}

fn normalize_bar_voices(bar: &Bar, expected_ticks: i64) -> Bar {
    if bar.voices.is_empty() {
        let mut beats = rest_beats_for_ticks(expected_ticks);
        if beats.is_empty() {
            beats.push(quarter_rest());
        }
        return Bar { voices: vec![Voice { beats }], ..bar.clone() };
    }
    let voices = bar
        .voices
        .iter()
        .enumerate()
        .map(|(vi, v)| if vi > 0 && is_voice_empty(v) { v.clone() } else { normalize_voice(v, expected_ticks) })
        .collect();
    Bar { voices, ..bar.clone() }
}

fn normalize_voice(voice: &Voice, expected_ticks: i64) -> Voice {
    let actual = voice_ticks(voice);
    if actual == expected_ticks {
        return voice.clone();
    }
    if actual < expected_ticks {
        let mut beats = voice.beats.clone();
        beats.extend(rest_beats_for_ticks(expected_ticks - actual));
        return Voice { beats };
    }
    // Trim overflowing trailing beats cleanly, then pad any remaining deficit with standard rests.
    let mut kept: Vec<Beat> = Vec::with_capacity(voice.beats.len());
    let mut accumulated = 0i64;
    for beat in &voice.beats {
        let t = beat_ticks(beat);
        if accumulated.wrapping_add(t) <= expected_ticks {
            kept.push(beat.clone());
            accumulated = accumulated.wrapping_add(t);
        } else {
            break;
        }
    }
    let deficit = expected_ticks - accumulated;
    if deficit > 0 {
        kept.extend(rest_beats_for_ticks(deficit));
    }
    if kept.is_empty() {
        kept.push(quarter_rest());
    }
    Voice { beats: kept }
}

/// Splits `beat` (of `total_ticks`) into a part of `first_part_ticks` and the rest, each as standard durations; the later pieces of a
/// note are tied to it. None when either part is not a sum of standard durations.
fn try_split_beat(beat: &Beat, first_part_ticks: i64, total_ticks: i64) -> Option<(Vec<Beat>, Vec<Beat>)> {
    let second_part_ticks = total_ticks - first_part_ticks;
    if first_part_ticks <= 0 || second_part_ticks <= 0 {
        return None;
    }
    let first_durations = durations_for_exact_ticks(first_part_ticks)?;
    let second_durations = durations_for_exact_ticks(second_part_ticks)?;
    let plain = |duration| Beat { is_rest: beat.is_rest, is_empty: beat.is_empty, duration, ..Beat::default() };
    let tied = |duration| Beat {
        duration,
        is_dotted: false,
        is_double_dotted: false,
        tuplet: None,
        text: None,
        chord_name: None,
        notes: beat.notes.iter().map(|n| guitarcraft_model::Note { is_tied: true, ..n.clone() }).collect(),
        effects: BeatEffects::default(),
        ..beat.clone()
    };
    let rest_or_empty = beat.is_rest || beat.is_empty;
    let first = first_durations
        .into_iter()
        .enumerate()
        .map(|(idx, d)| {
            if rest_or_empty {
                plain(d)
            } else if idx == 0 {
                Beat { duration: d, is_dotted: false, is_double_dotted: false, tuplet: None, ..beat.clone() }
            } else {
                tied(d)
            }
        })
        .collect();
    let second = second_durations.into_iter().map(|d| if rest_or_empty { plain(d) } else { tied(d) }).collect();
    Some((first, second))
}

/// `ticks` as standard durations, longest first, or None when it is not an exact sum of them.
fn durations_for_exact_ticks(target_ticks: i64) -> Option<Vec<Duration>> {
    if target_ticks <= 0 {
        return None;
    }
    let (durations, remaining) = greedy_durations(target_ticks);
    (remaining == 0).then_some(durations)
}

fn rest_beats_for_ticks(total_ticks: i64) -> Vec<Beat> {
    if total_ticks <= 0 {
        return Vec::new();
    }
    greedy_durations(total_ticks).0.into_iter().map(|duration| Beat { duration, is_rest: true, ..Beat::default() }).collect()
}

/// Whole notes down to 64ths while they fit: the durations and the ticks left over.
fn greedy_durations(mut remaining: i64) -> (Vec<Duration>, i64) {
    let mut result = Vec::new();
    for duration in Duration::ALL {
        let dur_ticks = WHOLE_TICKS / i64::from(duration.denominator());
        while remaining >= dur_ticks {
            result.push(duration);
            remaining -= dur_ticks;
        }
    }
    (result, remaining)
}
