//! Runs of empty bars drawn as one multi-bar rest.

use std::collections::BTreeMap;

use guitarcraft_model::{Bar, BarlineStyle, MasterBar, Score, Track};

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
