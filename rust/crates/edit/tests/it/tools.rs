//! Ported from `ScoreToolsTest`.
use guitarcraft_edit::{BarDurationIssue, arrange_bars, beat_ticks, check_bar_durations, complete_or_reduce_bars_with_rests, find_matching_scales};
use guitarcraft_model::{Bar, Beat, Duration, MasterBar, Note, Score, TimeSignature, Track, Tuplet, Voice};

const STANDARD_TUNING: [i32; 6] = [64, 59, 55, 50, 45, 40];

fn quarter_note(string: i32, fret: i32) -> Beat {
    Beat { duration: Duration::Quarter, notes: vec![Note { string, fret, ..Note::default() }], ..Beat::default() }
}

fn quarter_rest() -> Beat {
    Beat { duration: Duration::Quarter, is_rest: true, ..Beat::default() }
}

fn beat(duration: Duration) -> Beat {
    Beat { duration, ..Beat::default() }
}

fn master_bar(index: i32, numerator: i32, denominator: i32) -> MasterBar {
    MasterBar { index, time_signature: TimeSignature { numerator, denominator }, ..MasterBar::default() }
}

fn bar(master_bar_index: i32, voices: Vec<Vec<Beat>>) -> Bar {
    Bar { master_bar_index, voices: voices.into_iter().map(|beats| Voice { beats }).collect() }
}

fn score(master_bars: Vec<MasterBar>, name: &str, bars: Vec<Bar>) -> Score {
    Score { master_bars, tracks: vec![Track { name: name.into(), strings: STANDARD_TUNING.to_vec(), bars, ..Track::default() }], ..Score::default() }
}

fn ticks(beats: &[Beat]) -> i64 {
    beats.iter().map(beat_ticks).sum()
}

#[test]
fn check_bar_durations_detects_short_long_and_valid_bars() {
    let triplet = || Beat { duration: Duration::Eighth, tuplet: Some(Tuplet { enters: 3, times: 2 }), ..Beat::default() };
    let s = score(
        vec![master_bar(0, 4, 4), master_bar(1, 4, 4), master_bar(2, 3, 4)],
        "Guitar",
        vec![
            // Valid 4/4 (1440 + 480 + 1920 = 3840) plus an empty voice 1 that must be ignored.
            bar(
                0,
                vec![
                    vec![Beat { duration: Duration::Quarter, is_dotted: true, ..Beat::default() }, beat(Duration::Eighth), beat(Duration::Half)],
                    vec![Beat { duration: Duration::Quarter, is_empty: true, ..Beat::default() }],
                ],
            ),
            // Too short in voice 0 (1920 < 3840), too long in the active voice 1 (4800 > 3840).
            bar(1, vec![vec![quarter_note(1, 0), quarter_rest()], (0..5).map(|_| quarter_note(6, 0)).collect()]),
            // Valid 3/4: triplet (3 * 320 = 960) + half (1920) = 2880.
            bar(2, vec![vec![triplet(), triplet(), triplet(), beat(Duration::Half)]]),
        ],
    );
    let issues = check_bar_durations(&s, None);
    assert_eq!(issues.len(), 2);
    assert_eq!(issues[0], BarDurationIssue { track_index: 0, bar_index: 1, voice_index: 0, expected_ticks: 3840, actual_ticks: 1920 });
    assert_eq!(issues[1], BarDurationIssue { track_index: 0, bar_index: 1, voice_index: 1, expected_ticks: 3840, actual_ticks: 4800 });
    assert_eq!(check_bar_durations(&s, Some(0)), issues);
    assert!(check_bar_durations(&s, Some(7)).is_empty());
}

#[test]
fn complete_or_reduce_bars_with_rests_fixes_short_and_overflowing_bars() {
    let s = score(
        vec![master_bar(0, 4, 4), master_bar(1, 4, 4), master_bar(2, 4, 4)],
        "Guitar",
        vec![
            // Short: 1920 ticks in 4/4 completes with a half rest.
            bar(0, vec![vec![quarter_note(1, 5), quarter_note(1, 7)]]),
            // Excess: 5 quarters trim to 4.
            bar(1, vec![(0..5).map(|i| quarter_note(1, i)).collect()]),
            // Overflowing beat boundary: 3 quarters + half trims the half, adds a quarter rest.
            bar(
                2,
                vec![vec![
                    quarter_note(1, 0),
                    quarter_note(1, 2),
                    quarter_note(1, 3),
                    Beat { duration: Duration::Half, notes: vec![Note { string: 1, fret: 5, ..Note::default() }], ..Beat::default() },
                ]],
            ),
        ],
    );
    let fixed = complete_or_reduce_bars_with_rests(&s, None);
    assert!(check_bar_durations(&fixed, None).is_empty());

    let bar0 = &fixed.tracks[0].bars[0].voices[0].beats;
    assert_eq!(bar0.len(), 3);
    assert_eq!(bar0[2].duration, Duration::Half);
    assert!(bar0[2].is_rest);
    assert_eq!(ticks(bar0), 3840);

    let bar1 = &fixed.tracks[0].bars[1].voices[0].beats;
    assert_eq!(bar1.iter().map(|b| b.notes[0].fret).collect::<Vec<_>>(), [0, 1, 2, 3]);

    let bar2 = &fixed.tracks[0].bars[2].voices[0].beats;
    assert_eq!(bar2.len(), 4);
    assert!(bar2[3].is_rest);
    assert_eq!(bar2[3].duration, Duration::Quarter);
}

#[test]
fn arrange_bars_packs_sequential_beats_and_adds_master_bars_when_needed() {
    let s = score(vec![master_bar(0, 4, 4)], "Lead", vec![bar(0, vec![(0..6).map(|i| quarter_note(1, i)).collect()])]);
    let arranged = arrange_bars(&s, 0);
    assert_eq!(arranged.master_bars.len(), 2);
    assert_eq!(arranged.tracks[0].bars.len(), 2);
    assert!(check_bar_durations(&arranged, None).is_empty());

    let bar0 = &arranged.tracks[0].bars[0].voices[0].beats;
    assert_eq!(bar0.iter().map(|b| b.notes[0].fret).collect::<Vec<_>>(), [0, 1, 2, 3]);

    let bar1 = &arranged.tracks[0].bars[1].voices[0].beats;
    assert_eq!(bar1.len(), 3);
    assert_eq!(bar1[0].notes[0].fret, 4);
    assert_eq!(bar1[1].notes[0].fret, 5);
    assert!(bar1[2].is_rest);
    assert_eq!(bar1[2].duration, Duration::Half);
}

#[test]
fn find_matching_scales_identifies_e_minor_pentatonic_and_c_major() {
    let eighths = |string: i32, frets: &[i32]| -> Score {
        let beats = frets
            .iter()
            .map(|&f| Beat { duration: Duration::Eighth, notes: vec![Note { string, fret: f, ..Note::default() }], ..Beat::default() })
            .collect();
        score(vec![MasterBar::default()], "Guitar", vec![bar(0, vec![beats])])
    };

    // E minor pentatonic on the high E string: E G A B D.
    let top = find_matching_scales(&eighths(1, &[0, 3, 5, 7, 10]), 0).remove(0);
    assert_eq!(top.root_name, "E");
    assert_eq!(top.scale_name, "Minor Pentatonic");
    assert_eq!((top.matched_notes, top.total_notes), (5, 5));
    assert_eq!(top.coverage, 1.0);

    // C major on the B string: B C D E F G A.
    let top = find_matching_scales(&eighths(2, &[0, 1, 3, 5, 6, 8, 10]), 0).remove(0);
    assert_eq!(top.root_name, "C");
    assert_eq!(top.scale_name, "Major");
    assert_eq!((top.matched_notes, top.total_notes), (7, 7));
    assert_eq!(top.coverage, 1.0);
}

#[test]
fn flexible_bars_are_not_checked_and_unknown_tracks_have_no_scales() {
    let mut s = score(vec![MasterBar { is_anacrusis: true, ..master_bar(0, 4, 4) }], "G", vec![bar(0, vec![vec![quarter_note(1, 0)]])]);
    assert!(check_bar_durations(&s, None).is_empty());
    assert_eq!(complete_or_reduce_bars_with_rests(&s, None), s);
    assert!(find_matching_scales(&s, 3).is_empty());
    s.tracks[0].is_percussion = true;
    assert!(find_matching_scales(&s, 0).is_empty());
}
