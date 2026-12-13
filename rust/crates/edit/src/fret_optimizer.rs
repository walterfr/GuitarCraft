//! Fret position optimizer: re-chooses string and fret of every note so the pitch stays and hand movement is minimal.
use std::collections::HashMap;
use std::ops::RangeInclusive;

use guitarcraft_model::{Note, SlideType, Track};

const MAX_STATES_PER_BEAT: usize = 64;
const HIGH_FRET_START: i32 = 5;
const HIGH_FRET_WEIGHT: f64 = 0.05;

/// One way to put the free notes of a beat on strings: its local cost and the mean non-zero fret (NaN when all are open).
struct Cand {
    assign: Vec<i32>,
    local: f64,
    pos: f64,
}

/// A Viterbi state: a candidate for a beat, the string of every note, the cost so far and the previous layer's state it came from.
struct State {
    full: Vec<i32>,
    cost: f64,
    pos: f64,
    prev: usize,
}

#[derive(Clone, Copy, PartialEq, Eq)]
enum Role {
    Free,
    Pinned,
    Linked,
}

/// A non-rest beat with notes: its bar, its index in the voice and its notes.
struct Pos<'a> {
    bar: usize,
    beat: usize,
    notes: &'a [Note],
}

type Changes = HashMap<(usize, usize, usize), Vec<Note>>;

/// The string-layout facts shared by every step of one voice.
struct VoiceCtx<'a> {
    seq: Vec<Pos<'a>>,
    open: &'a [i32],
    capo: i32,
    max_fret: i32,
    pitches: Vec<Vec<i32>>,
    /// `link[i][k]` = index of the note in `seq[i - 1]` that note `k` of `seq[i]` must share a string with (tie, hammer-on/pull-off
    /// or shift/legato slide into it).
    link: Vec<Vec<Option<usize>>>,
}

impl VoiceCtx<'_> {
    fn fret_on(&self, pitch: i32, string: i32) -> i32 {
        fret_on(self.open, self.capo, pitch, string)
    }
}

fn fret_on(open: &[i32], capo: i32, pitch: i32, string: i32) -> i32 {
    match usize::try_from(string.wrapping_sub(1)).ok().and_then(|s| open.get(s)) {
        Some(o) => pitch.wrapping_sub(*o).wrapping_sub(capo),
        None => -1,
    }
}

fn is_distinct(values: &[i32]) -> bool {
    values.iter().enumerate().all(|(i, v)| !values[..i].contains(v))
}

/// Re-chooses string/fret of every note in `bars` so the sounding pitch is unchanged but hand movement is minimal.
///
/// Viterbi over the non-rest beats of each voice. State cost = chord span (max - min non-zero fret) plus 0.05 per fret above 5;
/// transition cost = the difference of the mean non-zero fret. Open strings are free. Tied notes follow the string of the note they
/// tie from; notes that cannot be placed (out of range) keep their string and fret. Percussion tracks are returned untouched.
pub fn optimize_fret_positions(track: &Track, bars: RangeInclusive<usize>, max_fret: i32) -> Track {
    if track.is_percussion || track.strings.is_empty() {
        return track.clone();
    }
    let voice_count = track.bars.iter().map(|b| b.voices.len()).max().unwrap_or(0);
    let mut changes = Changes::new();
    for v in 0..voice_count {
        optimize_voice(track, v, &bars, max_fret, &mut changes);
    }
    if changes.is_empty() {
        return track.clone();
    }
    let mut out = track.clone();
    for (bi, bar) in out.bars.iter_mut().enumerate() {
        for (vi, voice) in bar.voices.iter_mut().enumerate() {
            for (ti, beat) in voice.beats.iter_mut().enumerate() {
                if let Some(notes) = changes.remove(&(bi, vi, ti)) {
                    beat.notes = notes;
                }
            }
        }
    }
    out
}

fn optimize_voice(track: &Track, v: usize, range: &RangeInclusive<usize>, max_fret: i32, changes: &mut Changes) {
    let mut seq = Vec::new();
    for (bi, bar) in track.bars.iter().enumerate() {
        let Some(voice) = bar.voices.get(v) else { continue };
        for (ti, b) in voice.beats.iter().enumerate() {
            if !b.is_rest && !b.notes.is_empty() {
                seq.push(Pos { bar: bi, beat: ti, notes: &b.notes });
            }
        }
    }
    let open = &track.strings[..];
    let pitch = |note: &Note| match usize::try_from(note.string.wrapping_sub(1)).ok().and_then(|s| open.get(s)) {
        Some(o) => o.wrapping_add(track.capo).wrapping_add(note.fret),
        None => -1,
    };
    let pitches: Vec<Vec<i32>> = seq.iter().map(|p| p.notes.iter().map(pitch).collect()).collect();
    let in_range: Vec<bool> = seq.iter().map(|p| range.contains(&p.bar)).collect();
    let link = build_links(&seq);
    let ctx = VoiceCtx { seq, open, capo: track.capo, max_fret, pitches, link };

    let mut res: Vec<Option<Vec<i32>>> = vec![None; ctx.seq.len()];
    if let Some(first) = in_range.iter().position(|x| *x) {
        let last = in_range.iter().rposition(|x| *x).unwrap_or(first);
        let Some(layers) = build_layers(&ctx, first, last) else { return };
        backtrack(&layers, first, &mut res);
    }
    follow_ties_past_range(&ctx, in_range.iter().rposition(|x| *x), &mut res);
    collect_changes(&ctx, v, &res, changes);
}

fn build_links(seq: &[Pos]) -> Vec<Vec<Option<usize>>> {
    seq.iter()
        .enumerate()
        .map(|(i, p)| {
            p.notes
                .iter()
                .map(|note| {
                    let j = if i == 0 { None } else { seq[i - 1].notes.iter().position(|n| n.string == note.string) };
                    let legato_from = j.is_some_and(|j| {
                        let e = &seq[i - 1].notes[j].effects;
                        e.hammer_on_pull_off || e.slide_types.contains(&SlideType::Shift) || e.slide_types.contains(&SlideType::Legato)
                    });
                    if note.is_tied || legato_from { j } else { None }
                })
                .collect()
        })
        .collect()
}

/// The Viterbi layers for `seq[first..=last]`, or None when a tie conflict cannot be satisfied (the voice is then left unchanged).
fn build_layers(ctx: &VoiceCtx, first: usize, last: usize) -> Option<Vec<Vec<State>>> {
    let mut layers: Vec<Vec<State>> = Vec::new();
    for i in first..=last {
        let (roles, options) = roles_and_options(ctx, i, first);
        let top = top_candidates(ctx, i, &roles, &options);
        let states = states_for_layer(ctx, i, &roles, &top, layers.last());
        if states.is_empty() {
            return None;
        }
        layers.push(states);
    }
    Some(layers)
}

/// The role of every note of `seq[i]` and, for free notes, the strings it can be played on.
fn roles_and_options(ctx: &VoiceCtx, i: usize, first: usize) -> (Vec<Role>, Vec<Vec<i32>>) {
    let notes = ctx.seq[i].notes;
    let mut roles: Vec<Role> = notes
        .iter()
        .enumerate()
        .map(|(k, note)| {
            if ctx.link[i][k].is_some() && i > first {
                Role::Linked
            } else if ctx.pitches[i][k] < 0 || note.is_tied {
                Role::Pinned
            } else if note.effects.grace_note.is_some() || note.effects.trill_fret.is_some() || note.effects.harmonic.is_some() {
                // Grace/trill frets and harmonics are tied to the note's current string.
                Role::Pinned
            } else {
                Role::Free
            }
        })
        .collect();
    let n = i32::try_from(ctx.open.len()).unwrap_or(i32::MAX);
    let options: Vec<Vec<i32>> = roles
        .iter()
        .enumerate()
        .map(|(k, role)| {
            if *role != Role::Free {
                return Vec::new();
            }
            (1..=n).filter(|s| (0..=ctx.max_fret).contains(&ctx.fret_on(ctx.pitches[i][k], *s))).collect()
        })
        .collect();
    for (k, role) in roles.iter_mut().enumerate() {
        if *role == Role::Free && options[k].is_empty() {
            *role = Role::Pinned;
        }
    }
    (roles, options)
}

/// Enumerates string assignments of the free notes of one beat.
struct Gen<'a> {
    free: Vec<usize>,
    options: &'a [Vec<i32>],
    free_pitches: Vec<i32>,
    pinned_frets: Vec<i32>,
    open: &'a [i32],
    capo: i32,
    cur: Vec<i32>,
    cands: Vec<Cand>,
}

impl Gen<'_> {
    fn run(&mut self, d: usize, mask: u64) {
        if d == self.free.len() {
            self.push_candidate();
            return;
        }
        for idx in 0..self.options[self.free[d]].len() {
            let s = self.options[self.free[d]][idx];
            if mask & 1u64.wrapping_shl(s as u32) != 0 {
                continue;
            }
            self.cur[d] = s;
            self.run(d + 1, mask | 1u64.wrapping_shl(s as u32));
        }
    }

    fn push_candidate(&mut self) {
        let mut nz: Vec<i32> = self.pinned_frets.clone();
        nz.extend(self.free_pitches.iter().zip(&self.cur).map(|(p, s)| fret_on(self.open, self.capo, *p, *s)));
        nz.retain(|f| *f > 0);
        let span = match (nz.iter().max(), nz.iter().min()) {
            (Some(max), Some(min)) if nz.len() > 1 => max.wrapping_sub(*min),
            _ => 0,
        };
        let high = nz.iter().fold(0i32, |acc, f| acc.wrapping_add(f.wrapping_sub(HIGH_FRET_START).max(0))) as f64 * HIGH_FRET_WEIGHT;
        let pos = if nz.is_empty() { f64::NAN } else { nz.iter().fold(0.0, |acc, f| acc + f64::from(*f)) / nz.len() as f64 };
        self.cands.push(Cand { assign: self.cur.clone(), local: f64::from(span) + high, pos });
    }
}

/// The best candidates of beat `i` by local cost (stable, so ties keep generation order).
fn top_candidates(ctx: &VoiceCtx, i: usize, roles: &[Role], options: &[Vec<i32>]) -> Vec<Cand> {
    let notes = ctx.seq[i].notes;
    let free: Vec<usize> = (0..notes.len()).filter(|k| roles[*k] == Role::Free).collect();
    let mut pinned_mask = 0u64;
    for (k, note) in notes.iter().enumerate() {
        if roles[k] == Role::Pinned && (1..=ctx.open.len() as i64).contains(&i64::from(note.string)) {
            pinned_mask |= 1u64.wrapping_shl(note.string as u32);
        }
    }
    let pinned_frets = (0..notes.len()).filter(|k| roles[*k] == Role::Pinned).map(|k| notes[k].fret).collect();
    let free_pitches = free.iter().map(|k| ctx.pitches[i][*k]).collect();
    let cur = vec![0; free.len()];
    let mut gen_ = Gen { free, options, free_pitches, pinned_frets, open: ctx.open, capo: ctx.capo, cur, cands: Vec::new() };
    gen_.run(0, pinned_mask);
    let mut cands = gen_.cands;
    cands.sort_by(|a, b| a.local.total_cmp(&b.local));
    cands.truncate(MAX_STATES_PER_BEAT);
    cands
}

/// For every candidate, the cheapest way to reach it from the previous layer (the first one on ties).
fn states_for_layer(ctx: &VoiceCtx, i: usize, roles: &[Role], top: &[Cand], prev_layer: Option<&Vec<State>>) -> Vec<State> {
    let mut states = Vec::new();
    for c in top {
        let mut best: Option<State> = None;
        let prevs: Vec<Option<&State>> = match prev_layer {
            Some(layer) => layer.iter().map(Some).collect(),
            None => vec![None],
        };
        for (pi, p) in prevs.into_iter().enumerate() {
            let Some(full) = full_assignment(ctx, i, roles, c, p) else { continue };
            let trans = match p {
                Some(p) if !p.pos.is_nan() && !c.pos.is_nan() => (c.pos - p.pos).abs(),
                _ => 0.0,
            };
            let cost = p.map_or(0.0, |p| p.cost) + c.local + trans;
            if best.as_ref().is_none_or(|b| cost < b.cost) {
                let pos = if c.pos.is_nan() { p.map_or(f64::NAN, |p| p.pos) } else { c.pos };
                best = Some(State { full, cost, pos, prev: pi });
            }
        }
        states.extend(best);
    }
    states
}

/// The string of every note when candidate `c` follows state `p`, or None when a linked note falls off the neck or two notes collide.
fn full_assignment(ctx: &VoiceCtx, i: usize, roles: &[Role], c: &Cand, p: Option<&State>) -> Option<Vec<i32>> {
    let notes = ctx.seq[i].notes;
    let mut full = vec![0; notes.len()];
    let mut fi = 0;
    for (k, note) in notes.iter().enumerate() {
        full[k] = match roles[k] {
            Role::Free => {
                fi += 1;
                c.assign[fi - 1]
            }
            Role::Pinned => note.string,
            Role::Linked => {
                let j = ctx.link[i][k]?;
                p?.full[j]
            }
        };
        if roles[k] == Role::Linked && !(0..=ctx.max_fret).contains(&ctx.fret_on(ctx.pitches[i][k], full[k])) {
            return None;
        }
    }
    is_distinct(&full).then_some(full)
}

/// Walks the cheapest path back from the last layer, storing the strings in `res`.
fn backtrack(layers: &[Vec<State>], first: usize, res: &mut [Option<Vec<i32>>]) {
    let Some(last) = layers.last() else { return };
    let mut idx = 0;
    for (k, s) in last.iter().enumerate() {
        if s.cost < last[idx].cost {
            idx = k;
        }
    }
    for l in (0..layers.len()).rev() {
        let s = &layers[l][idx];
        res[first + l] = Some(s.full.clone());
        idx = s.prev;
    }
}

/// Tie chains that continue past the range follow the moved note.
fn follow_ties_past_range(ctx: &VoiceCtx, last_in_range: Option<usize>, res: &mut [Option<Vec<i32>>]) {
    let start = last_in_range.map_or(0, |l| l + 1).max(1);
    for i in start..ctx.seq.len() {
        let Some(prev) = res[i - 1].clone() else { continue };
        let notes = ctx.seq[i].notes;
        let mut full: Vec<i32> = notes.iter().map(|n| n.string).collect();
        let mut changed = false;
        for k in 0..notes.len() {
            if let Some(j) = ctx.link[i][k]
                && prev[j] != notes[k].string
            {
                full[k] = prev[j];
                changed = true;
            }
        }
        let fits = (0..notes.len()).all(|k| (0..=ctx.max_fret).contains(&ctx.fret_on(ctx.pitches[i][k], full[k])) || full[k] == notes[k].string);
        if changed && is_distinct(&full) && fits {
            res[i] = Some(full);
        }
    }
}

fn collect_changes(ctx: &VoiceCtx, v: usize, res: &[Option<Vec<i32>>], changes: &mut Changes) {
    for (i, full) in res.iter().enumerate() {
        let Some(full) = full else { continue };
        let old = ctx.seq[i].notes;
        let mut moved: Vec<Note> = old
            .iter()
            .enumerate()
            .map(|(k, note)| {
                if full[k] == note.string || ctx.pitches[i][k] < 0 {
                    note.clone()
                } else {
                    Note { string: full[k], fret: ctx.fret_on(ctx.pitches[i][k], full[k]), ..note.clone() }
                }
            })
            .collect();
        moved.sort_by_key(|n| n.string);
        if moved != old {
            changes.insert((ctx.seq[i].bar, v, ctx.seq[i].beat), moved);
        }
    }
}
