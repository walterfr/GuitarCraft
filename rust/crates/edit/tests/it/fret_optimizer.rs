//! Ported from `FretOptimizerTest`.
use guitarcraft_edit::optimize_fret_positions;
use guitarcraft_model::{Bar, Beat, GraceNote, Note, NoteEffects, Track, Voice};
use guitarcraft_testkit::{fixtures, gpx_fixtures};

const GUITAR: [i32; 6] = [64, 59, 55, 50, 45, 40];

fn note(string: i32, fret: i32) -> Note {
    Note { string, fret, ..Note::default() }
}

fn track(strings: &[i32], beats: Vec<Beat>, capo: i32) -> Track {
    Track {
        name: "t".into(),
        strings: strings.to_vec(),
        capo,
        bars: vec![Bar { master_bar_index: 0, voices: vec![Voice { beats }] }],
        ..Track::default()
    }
}

fn beat(notes: Vec<Note>) -> Beat {
    Beat { notes, ..Beat::default() }
}

fn beats_of(notes: Vec<Note>) -> Vec<Beat> {
    notes.into_iter().map(|n| beat(vec![n])).collect()
}

fn optimize(t: &Track) -> Track {
    optimize_fret_positions(t, 0..=t.bars.len().saturating_sub(1), t.fret_count)
}

fn pitches(t: &Track) -> Vec<Vec<Vec<Vec<i32>>>> {
    t.bars
        .iter()
        .map(|b| {
            b.voices
                .iter()
                .map(|v| {
                    v.beats
                        .iter()
                        .map(|bt| {
                            let mut p: Vec<i32> = bt
                                .notes
                                .iter()
                                .map(|n| usize::try_from(n.string - 1).ok().and_then(|s| t.strings.get(s)).map_or(-1, |s| s + t.capo + n.fret))
                                .collect();
                            p.sort_unstable();
                            p
                        })
                        .collect()
                })
                .collect()
        })
        .collect()
}

fn movement(t: &Track) -> f64 {
    let mut last: Option<f64> = None;
    let mut total = 0.0;
    for b in &t.bars {
        for bt in &b.voices[0].beats {
            let nz: Vec<f64> = bt.notes.iter().map(|n| f64::from(n.fret)).filter(|f| *f > 0.0).collect();
            if nz.is_empty() {
                continue;
            }
            let p = nz.iter().sum::<f64>() / nz.len() as f64;
            if let Some(l) = last {
                total += (p - l).abs();
            }
            last = Some(p);
        }
    }
    total
}

fn first_voice_beats(t: &Track) -> &[Beat] {
    &t.bars[0].voices[0].beats
}

#[test]
fn fixtures_keep_pitch_and_stay_valid() {
    let mut checked = 0;
    for fx in fixtures().into_iter().chain(gpx_fixtures()) {
        let score = guitarcraft_formats::load(&fx.bytes).unwrap();
        for t in score.tracks.iter().filter(|t| !t.is_percussion && !t.strings.is_empty()) {
            let o = optimize(t);
            assert!(pitches(t) == pitches(&o), "{} {}", fx.name, t.name);
            for bt in o.bars.iter().flat_map(|b| &b.voices).flat_map(|v| &v.beats) {
                let mut strings: Vec<i32> = bt.notes.iter().map(|n| n.string).collect();
                strings.sort_unstable();
                strings.dedup();
                assert_eq!(bt.notes.len(), strings.len(), "{} dup string", fx.name);
                for n in &bt.notes {
                    assert!((1..=t.strings.len() as i32).contains(&n.string) && (0..=t.fret_count).contains(&n.fret), "{} range {n:?}", fx.name);
                }
            }
            checked += 1;
        }
    }
    assert!(checked > 0);
}

#[test]
fn scale_run_collapses_to_one_position() {
    // A minor pentatonic run (A3..A4) written all over the neck.
    let notes = vec![note(6, 12), note(5, 15), note(4, 12), note(2, 5), note(1, 3), note(3, 14), note(1, 3), note(2, 5)];
    let t = track(&GUITAR, beats_of(notes), 0);
    let o = optimize(&t);
    assert!(pitches(&t) == pitches(&o));
    assert!(movement(&o) < movement(&t), "{} < {}", movement(&o), movement(&t));
    let frets: Vec<i32> = first_voice_beats(&o).iter().flat_map(|b| &b.notes).map(|n| n.fret).collect();
    let (max, min) = (frets.iter().max().unwrap(), frets.iter().min().unwrap());
    assert!(max - min <= 5, "frets={frets:?}");
}

#[test]
fn notes_with_string_bound_effects_stay_put() {
    // The 15th-fret note carries a grace note: it must keep string 5.
    let grace =
        Note { effects: NoteEffects { grace_note: Some(GraceNote { fret: 13, ..GraceNote::default() }), ..NoteEffects::default() }, ..note(5, 15) };
    let notes = vec![note(6, 12), grace.clone(), note(4, 12), note(2, 5), note(1, 3)];
    let o = optimize(&track(&GUITAR, beats_of(notes), 0));
    assert_eq!(first_voice_beats(&o)[1].notes, [grace]);
}

#[test]
fn hammer_on_target_stays_on_source_string() {
    let src = Note { effects: NoteEffects { hammer_on_pull_off: true, ..NoteEffects::default() }, ..note(5, 12) };
    let notes = vec![note(1, 3), src, note(5, 14), note(2, 5), note(1, 3)];
    let o = optimize(&track(&GUITAR, beats_of(notes), 0));
    let beats = first_voice_beats(&o);
    assert_eq!(beats[1].notes[0].string, beats[2].notes[0].string);
}

#[test]
fn tie_chain_stays_on_one_string() {
    let tied = || Note { is_tied: true, ..note(6, 12) };
    let t = track(&GUITAR, beats_of(vec![note(6, 12), tied(), tied(), note(5, 7)]), 0);
    let o = optimize(&t);
    let b = first_voice_beats(&o);
    let mut strings: Vec<i32> = b.iter().take(3).map(|x| x.notes[0].string).collect();
    strings.dedup();
    assert_eq!(strings.len(), 1);
    let mut frets: Vec<i32> = b.iter().take(3).map(|x| x.notes[0].fret).collect();
    frets.dedup();
    assert_eq!(frets.len(), 1);
    assert!(b[1].notes[0].is_tied && b[2].notes[0].is_tied);
    assert!(pitches(&t) == pitches(&o));
}

#[test]
fn re_entrant_ukulele() {
    let uke = [67, 60, 64, 69]; // G4 C4 E4 A4
    let t = track(&uke, vec![beat(vec![note(1, 0)]), beat(vec![note(4, 3)]), beat(vec![note(3, 5), note(2, 7)]), beat(vec![note(2, 0)])], 0);
    let o = optimize(&t);
    assert!(pitches(&t) == pitches(&o));
    for bt in first_voice_beats(&o) {
        let mut strings: Vec<i32> = bt.notes.iter().map(|n| n.string).collect();
        strings.sort_unstable();
        strings.dedup();
        assert_eq!(bt.notes.len(), strings.len());
        assert!(bt.notes.iter().all(|n| (0..=24).contains(&n.fret)));
    }
}

#[test]
fn percussion_untouched_and_capo_respected() {
    let perc = Track { is_percussion: true, ..track(&GUITAR, vec![beat(vec![note(1, 3)])], 0) };
    assert_eq!(optimize(&perc), perc);
    let t = track(&GUITAR, vec![beat(vec![note(6, 12)]), beat(vec![note(1, 7)])], 2);
    assert!(pitches(&t) == pitches(&optimize(&t)));
}

#[test]
fn track_without_bars_or_with_an_empty_range_is_returned_unchanged() {
    let empty = Track { strings: GUITAR.to_vec(), ..Track::default() };
    assert_eq!(optimize(&empty), empty);
    let t = track(&GUITAR, beats_of(vec![note(6, 12), note(1, 3)]), 0);
    let (from, to) = (5, 4);
    assert_eq!(optimize_fret_positions(&t, from..=to, 24), t);
}
