//! Runs of empty bars drawn as one multi-bar rest.

use std::collections::BTreeMap;

use guitarcraft_model::{Bar, BarlineStyle, MasterBar, Score, Track};

use crate::layout::{BarLayout, ScoreLayout, SystemLayout};

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct MultirestGroup {
    pub start_bar_index: usize,
    pub count: usize,
}

/// Runs of at least two bars of `track` with nothing to play and nothing marked, under the same time and key signature,
/// by their first bar.
pub fn multirest_groups(score: &Score, track: &Track) -> BTreeMap<usize, MultirestGroup> {
    let mut groups = BTreeMap::new();
    if score.master_bars.len() < 2 {
        return groups;
    }
    let mut run: Option<(usize, usize, &MasterBar)> = None;
    let mut flush = |run: &mut Option<(usize, usize, &MasterBar)>| {
        if let Some((start, count, _)) = run.take()
            && count >= 2
        {
            groups.insert(start, MultirestGroup { start_bar_index: start, count });
        }
    };
    for (i, mb) in score.master_bars.iter().enumerate() {
        if !collapsible(mb, find_bar(track, i)) {
            flush(&mut run);
            continue;
        }
        match &mut run {
            Some((_, count, first)) if first.time_signature == mb.time_signature && first.key_signature == mb.key_signature => *count += 1,
            _ => {
                flush(&mut run);
                run = Some((i, 1, mb));
            }
        }
    }
    flush(&mut run);
    groups
}

fn find_bar(track: &Track, master_bar_index: usize) -> Option<&Bar> {
    let is_it = |b: &&Bar| usize::try_from(b.master_bar_index).is_ok_and(|i| i == master_bar_index);
    track.bars.get(master_bar_index).filter(is_it).or_else(|| track.bars.iter().find(is_it))
}

fn collapsible(mb: &MasterBar, bar: Option<&Bar>) -> bool {
    let marked = mb.is_repeat_start
        || mb.repeat_count != 0
        || mb.alternate_ending_mask != 0
        || mb.end_barline() != BarlineStyle::Normal
        || mb.is_free_time
        || mb.is_anacrusis
        || mb.marker.is_some()
        || !mb.directions.is_empty();
    !marked
        && bar.is_none_or(|bar| {
            bar.voices.iter().flat_map(|v| &v.beats).all(|b| {
                (b.is_rest || b.is_empty || b.notes.is_empty())
                    && b.text.as_deref().is_none_or(str::is_empty)
                    && b.chord_name.as_deref().is_none_or(str::is_empty)
                    && b.automation.is_none()
            })
        })
}

/// The narrowest a multi-bar rest is drawn, and the narrowest any bar gets when its neighbours are folded away.
const MIN_REST_WIDTH: f32 = 96.0;
const MIN_BAR_WIDTH: f32 = 48.0;

/// `layout` with each run in `groups` folded into the one bar that starts it, and the remaining bars packed into systems of
/// at most `max_system_width` again. As the Kotlin screen view does it: the packed systems are not justified, and a bar
/// that opens a system pays its clef and key signature room again.
pub fn collapse_multirests<'a>(layout: ScoreLayout<'a>, groups: &BTreeMap<usize, MultirestGroup>, max_system_width: f32) -> ScoreLayout<'a> {
    let is_run = |g: &&MultirestGroup| g.count > 1;
    let covered = |bar: usize| groups.values().filter(is_run).any(|g| bar > g.start_bar_index && bar < g.start_bar_index + g.count);
    if layout.systems.is_empty() || !groups.values().any(|g| is_run(&g)) {
        return layout;
    }
    struct Kept<'a> {
        bar: BarLayout<'a>,
        base_width: f32,
        header_pad: f32,
        was_first_pad: f32,
        opens_run: bool,
    }
    let mut kept: Vec<Kept<'a>> = Vec::new();
    for system in layout.systems {
        for (i, bar) in system.bars.into_iter().enumerate() {
            if covered(bar.bar_index) {
                continue;
            }
            let key_accidentals = f32::from(u8::try_from(bar.master_bar.key_signature.unsigned_abs().min(7)).unwrap_or(7));
            let header_pad = 34.0 + key_accidentals * 8.0 + if bar.bar_index == 0 { 26.0 } else { 0.0 };
            let was_first_pad = if i == 0 { header_pad } else { 0.0 };
            let opens_run = groups.get(&bar.bar_index).is_some_and(|g| g.count > 1);
            let raw = (bar.width - was_first_pad).max(MIN_BAR_WIDTH);
            let base_width = if opens_run { raw.max(MIN_REST_WIDTH) } else { raw };
            kept.push(Kept { bar, base_width, header_pad, was_first_pad, opens_run });
        }
    }
    let mut rows: Vec<Vec<Kept<'a>>> = Vec::new();
    let mut current: Vec<Kept<'a>> = Vec::new();
    let mut current_width = 0.0f32;
    for item in kept {
        let extra = if current.is_empty() { item.header_pad } else { 0.0 };
        if !current.is_empty() && current_width + item.base_width + extra > max_system_width {
            current_width = item.base_width + item.header_pad;
            rows.push(std::mem::replace(&mut current, vec![item]));
        } else {
            current_width += item.base_width + extra;
            current.push(item);
        }
    }
    if !current.is_empty() {
        rows.push(current);
    }
    let systems: Vec<SystemLayout<'a>> = rows
        .into_iter()
        .enumerate()
        .map(|(system_index, row)| {
            let mut x = 0.0f32;
            let bars = row
                .into_iter()
                .enumerate()
                .map(|(i, item)| {
                    let extra = if i == 0 { item.header_pad } else { 0.0 };
                    let shift = extra - item.was_first_pad;
                    let mut bar = item.bar;
                    if !item.opens_run && shift != 0.0 {
                        bar.beats.iter_mut().chain(bar.extra_voices.iter_mut().flat_map(|v| &mut v.beats)).for_each(|b| b.x_in_bar += shift);
                    }
                    bar.x = x;
                    bar.width = item.base_width + extra;
                    x += bar.width;
                    bar
                })
                .collect();
            SystemLayout { system_index, bars, width: x }
        })
        .collect();
    let total_width = systems.iter().map(|s| s.width).fold(0.0, f32::max);
    ScoreLayout { systems, total_width, ..layout }
}
