use std::fmt::Write;
use std::path::{Path, PathBuf};

use guitarcraft_formats::load;
use guitarcraft_model::{Bar, BarDirection, Beat, MasterBar, Note, Score, TimeSignature, Track, Voice};
use guitarcraft_notation::{
    ACCIDENTAL_COLUMN, BeatLayout, HEAD_HALF, PercussionNoteHead, collapse_multirests, layout, legend_summary, multirest_groups, percussion_piece,
};
use guitarcraft_testkit::{fixtures, gpx_fixtures};

fn repo(path: &str) -> PathBuf {
    Path::new(env!("CARGO_MANIFEST_DIR")).join("../../..").join(path)
}

fn dump_beats(out: &mut String, beats: &[BeatLayout<'_>]) {
    for b in beats {
        let _ = write!(out, "beat {} x {:08x} width {:08x} ticks {} notes", b.beat_index, b.x_in_bar.to_bits(), b.width.to_bits(), b.ticks);
        for n in &b.notes {
            let _ = write!(out, " {}:{}:{}:{}", n.midi_pitch, n.stave_pitch.staff_step, n.stave_pitch.accidental, u8::from(n.on_bass_staff));
        }
        out.push('\n');
    }
}

/// The same text as `dumpLayout` in the Kotlin `ScoreDumpTest`.
fn dump(score: &Score) -> String {
    let f = |v: f32| format!("{:08x}", v.to_bits());
    let mut out = String::new();
    for width in [920.0f32, 400.0] {
        for track in &score.tracks {
            let l = layout(score, track, width);
            let _ = writeln!(
                out,
                "track {} width {} strings {} percussion {} bass {} grand {} octave {} total {}",
                track.index,
                f(width),
                l.string_count,
                l.is_percussion,
                l.use_bass_clef,
                l.grand_staff,
                l.octave_clef,
                f(l.total_width)
            );
            for g in multirest_groups(score, track).values() {
                let _ = writeln!(out, "multirest {} {}", g.start_bar_index, g.count);
            }
            for sys in &l.systems {
                let _ = writeln!(out, "system {} width {}", sys.system_index, f(sys.width));
                for bar in &sys.bars {
                    let _ = write!(out, "bar {} master {} x {} width {} beams", bar.bar_index, bar.master_bar.index, f(bar.x), f(bar.width));
                    for g in &bar.beam_groups {
                        let _ = write!(out, " {}-{}/{}", g.start_beat_index, g.end_beat_index, g.max_beams);
                    }
                    out.push_str(" tuplets");
                    for t in &bar.tuplet_spans {
                        let _ = write!(out, " {}-{}/{}", t.start_beat_index, t.end_beat_index, t.enters);
                    }
                    out.push('\n');
                    dump_beats(&mut out, &bar.beats);
                    for v in &bar.extra_voices {
                        let _ = write!(out, "voice {} beams", v.voice_index);
                        for g in &v.beam_groups {
                            let _ = write!(out, " {}-{}/{}", g.start_beat_index, g.end_beat_index, g.max_beams);
                        }
                        out.push_str(" tuplets");
                        for t in &v.tuplet_spans {
                            let _ = write!(out, " {}-{}/{}", t.start_beat_index, t.end_beat_index, t.enters);
                        }
                        out.push('\n');
                        dump_beats(&mut out, &v.beats);
                    }
                }
            }
        }
    }
    out
}

#[test]
fn layouts_match_the_kotlin_app_to_the_bit() {
    let mut inputs: Vec<(String, Vec<u8>)> = fixtures().into_iter().chain(gpx_fixtures()).map(|f| (f.name.to_owned(), f.bytes)).collect();
    for entry in std::fs::read_dir(repo("fixtures/formats")).unwrap() {
        let path = entry.unwrap().path();
        inputs.push((path.file_name().unwrap().to_string_lossy().into_owned(), std::fs::read(&path).unwrap()));
    }
    assert_eq!(inputs.len(), 21);
    for (name, bytes) in inputs {
        let expected = std::fs::read_to_string(repo(&format!("fixtures/dumps/{name}.layout.txt"))).unwrap();
        let actual = dump(&load(&bytes).unwrap());
        if actual != expected {
            let line = actual.lines().zip(expected.lines()).position(|(a, e)| a != e).unwrap_or(0);
            panic!(
                "{name} lays out differently from the Kotlin app at line {}:\n  rust:   {:?}\n  kotlin: {:?}",
                line + 1,
                actual.lines().nth(line),
                expected.lines().nth(line)
            );
        }
    }
}

fn bar_of(beats: Vec<Beat>, master_bar_index: i32) -> Bar {
    Bar { master_bar_index, voices: vec![Voice { beats }] }
}

#[test]
fn empty_bars_collapse_into_multirests_until_something_is_marked() {
    let rest = || Beat { is_rest: true, ..Beat::default() };
    let note = || Beat { notes: vec![Note { string: 1, fret: 3, ..Note::default() }], ..Beat::default() };
    let mut master_bars: Vec<MasterBar> = (0..9).map(|i| MasterBar { index: i, ..MasterBar::default() }).collect();
    master_bars[4].add_direction(BarDirection::Segno);
    for mb in &mut master_bars[7..] {
        mb.time_signature = TimeSignature { numerator: 3, denominator: 4 };
    }
    let beats = [vec![rest()], vec![rest()], vec![rest()], vec![note()], vec![rest()], vec![], vec![rest()], vec![rest()], vec![rest()]];
    let bars = beats.into_iter().enumerate().map(|(i, b)| bar_of(b, i32::try_from(i).unwrap())).collect();
    let score = Score { master_bars, tracks: vec![Track { strings: vec![64], bars, ..Track::default() }], ..Score::default() };
    let groups: Vec<_> = multirest_groups(&score, &score.tracks[0]).into_values().map(|g| (g.start_bar_index, g.count)).collect();
    // 0-2 rest; 3 plays; 4 has a segno; 5-6 rest; 7-8 rest in 3/4.
    assert_eq!(groups, [(0, 3), (5, 2), (7, 2)]);
}

#[test]
fn a_multirest_leaves_one_wide_bar_and_the_others_keep_their_place_in_the_run() {
    let rest = || Beat { is_rest: true, ..Beat::default() };
    let note = || Beat { notes: vec![Note { string: 1, fret: 3, ..Note::default() }], ..Beat::default() };
    let master_bars: Vec<MasterBar> = (0..8).map(|i| MasterBar { index: i, ..MasterBar::default() }).collect();
    let beats = [vec![note()], vec![rest()], vec![rest()], vec![rest()], vec![note()], vec![note()], vec![note()], vec![note()]];
    let bars = beats.into_iter().enumerate().map(|(i, b)| bar_of(b, i32::try_from(i).unwrap())).collect();
    let score = Score { master_bars, tracks: vec![Track { strings: vec![64], bars, ..Track::default() }], ..Score::default() };
    let track = &score.tracks[0];
    let groups = multirest_groups(&score, track);
    assert_eq!(groups.values().map(|g| (g.start_bar_index, g.count)).collect::<Vec<_>>(), [(1, 3)]);
    let collapsed = collapse_multirests(layout(&score, track, 920.0), &groups, 920.0);
    let shown: Vec<usize> = collapsed.systems.iter().flat_map(|s| s.bars.iter().map(|b| b.bar_index)).collect();
    assert_eq!(shown, [0, 1, 4, 5, 6, 7], "bars 2 and 3 are inside the rest that bar 1 starts");
    for system in &collapsed.systems {
        let mut x = 0.0;
        for bar in &system.bars {
            assert_eq!(bar.x, x, "bars follow each other");
            x += bar.width;
        }
        assert_eq!(system.width, x);
    }
    let rest_bar = collapsed.systems.iter().flat_map(|s| &s.bars).find(|b| b.bar_index == 1).unwrap();
    assert!(rest_bar.width >= 96.0, "room for the count");
    assert_eq!(collapse_multirests(layout(&score, track, 920.0), &Default::default(), 920.0), layout(&score, track, 920.0));
}

#[test]
fn drum_map_knows_the_kit_and_falls_back_for_the_rest() {
    assert_eq!(percussion_piece(46).note_head, PercussionNoteHead::CircleCross);
    let unknown = percussion_piece(80);
    assert_eq!((unknown.name.as_ref(), unknown.staff_step), ("Percussion 80", 80 % 7 - 3));
    assert_eq!(percussion_piece(58).note_head, PercussionNoteHead::Cross);
    assert_eq!(legend_summary().iter().map(|p| p.midi).collect::<Vec<_>>(), [36, 38, 47, 42, 46, 49, 53]);
}

#[test]
fn what_stands_left_of_the_first_notes_of_a_bar_keeps_clear_of_its_start() {
    let score = load(&std::fs::read(repo("fixtures/formats/musicxml_crowded.musicxml")).unwrap()).unwrap();
    let mut plain = score.clone();
    for beat in plain.tracks[0].bars.iter_mut().flat_map(|bar| &mut bar.voices[0].beats) {
        beat.notes.truncate(1);
        beat.notes[0].effects.grace_note = None;
    }
    // Wide enough for one system, so only the first bar has a header.
    let first_notes = |score: &Score| -> Vec<f32> {
        let layout = layout(score, &score.tracks[0], 1e5);
        layout.systems[0].bars.iter().map(|bar| bar.beats[0].x_in_bar).collect()
    };
    let (crowded, plain) = (first_notes(&score), first_notes(&plain));
    assert!(crowded[0] == plain[0], "a bar without them starts where it did");
    // From the middle of the heads: a sharp beside them, then the grace note or a second sharp in its column.
    let reach = HEAD_HALF + 2.0 * ACCIDENTAL_COLUMN;
    let repeat_dots = 10.5;
    assert!(crowded[1] > plain[1] && crowded[1] + 4.5 - reach > 0.0, "grace note and sharp after a barline: {crowded:?}");
    assert!(crowded[2] > plain[2] && crowded[2] + 4.5 - reach > repeat_dots, "two sharps after repeat dots: {crowded:?}");
    assert!(crowded[3] > plain[3], "grace note after a key signature: {crowded:?}");
}
