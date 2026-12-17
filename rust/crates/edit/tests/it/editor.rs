//! Ported from the Kotlin `ScoreEditorTest`.

use guitarcraft_edit::{BeatPosition, BendPreset, CommandStack, MasterBarUpdate, ScoreCommand, ScoreCursor, ScoreEditor, TrackUpdate};
use guitarcraft_model::{
    Bar, BarDirection, Beat, BeatAutomation, BendPoint, BrushDirection, Duration, GraceNote, HarmonicType, LeftHandFinger, LyricLine, MasterBar,
    MidiChannel, Note, PickStroke, RightHandFinger, Score, SlideType, TimeSignature, Track, TripletFeel, Tuplet, Voice,
};
use guitarcraft_testkit::fixtures;

pub fn blank(bars: usize) -> Score {
    ScoreEditor::blank_score("Nova Tablatura", 120, bars)
}

pub fn editor(score: Score) -> ScoreEditor {
    ScoreEditor::new(score, ScoreCursor::default())
}

pub fn cur(track_index: usize, bar_index: usize, voice_index: usize, beat_index: usize, string: i32) -> ScoreCursor {
    ScoreCursor { track_index, bar_index, voice_index, beat_index, string }
}

pub fn beat(e: &ScoreEditor) -> &Beat {
    let c = e.cursor();
    &e.score().tracks[c.track_index].bars[c.bar_index].voices[c.voice_index].beats[c.beat_index]
}

fn note(e: &ScoreEditor) -> &Note {
    &beat(e).notes[0]
}

fn undo_all(e: &mut ScoreEditor) {
    while e.undo() {}
}

fn redo_all(e: &mut ScoreEditor) {
    while e.redo() {}
}

pub fn rest() -> Beat {
    Beat { is_rest: true, ..Beat::default() }
}

pub fn bar(index: i32, beats: Vec<Beat>) -> Bar {
    Bar { master_bar_index: index, voices: vec![Voice { beats }] }
}

fn ts(numerator: i32, denominator: i32) -> TimeSignature {
    TimeSignature { numerator, denominator }
}

fn bp(position: i32, value: i32) -> BendPoint {
    BendPoint { position, value, vibrato: false }
}

fn bars_update() -> MasterBarUpdate {
    MasterBarUpdate::default()
}

#[test]
fn blank_score_has_expected_defaults() {
    let score = ScoreEditor::blank_score("Test Tab", 140, 4);
    assert_eq!(score.title, "Test Tab");
    assert_eq!(score.tempo, 140);
    assert_eq!(score.master_bars.len(), 4);
    assert!(score.master_bars.iter().all(|m| m.time_signature == ts(4, 4)));
    assert_eq!(score.tracks.len(), 1);
    let track = &score.tracks[0];
    assert_eq!(track.name, "Guitar");
    assert_eq!(track.strings, [64, 59, 55, 50, 45, 40]);
    assert_eq!(track.bars.len(), 4);
    for (i, bar) in (0..).zip(&track.bars) {
        assert_eq!(bar.master_bar_index, i);
        assert_eq!(bar.voices.len(), 1);
        assert_eq!(bar.voices[0].beats.len(), 1);
        assert_eq!(bar.voices[0].beats[0].duration, Duration::Quarter);
        assert!(bar.voices[0].beats[0].is_rest);
    }
}

#[test]
fn cursor_navigation_across_strings_and_bar_boundaries() {
    let mut e = editor(blank(2));
    assert_eq!(e.cursor(), cur(0, 0, 0, 0, 1));
    e.move_up();
    e.move_left();
    assert_eq!(e.cursor(), cur(0, 0, 0, 0, 1));
    for _ in 0..10 {
        e.move_down();
    }
    assert_eq!(e.cursor().string, 6);
    e.move_up();
    assert_eq!(e.cursor().string, 5);

    e.set_cursor(0, 0, 2);
    e.insert_beat_after();
    assert_eq!(e.cursor(), cur(0, 0, 0, 1, 2));
    e.move_right();
    assert_eq!(e.cursor(), cur(0, 1, 0, 0, 2));
    e.move_right();
    assert_eq!(e.cursor(), cur(0, 1, 0, 0, 2));
    e.move_left();
    assert_eq!(e.cursor(), cur(0, 0, 0, 1, 2));
    e.move_left();
    assert_eq!(e.cursor(), cur(0, 0, 0, 0, 2));

    e.set_cursor(99, 99, 99);
    assert_eq!(e.cursor(), cur(0, 1, 0, 0, 6));
    e.select_track(99);
    assert_eq!(e.cursor().track_index, 0);
}

#[test]
fn set_fret_update_delete_note_and_toggle_rest() {
    let mut e = editor(blank(4));
    e.set_fret(5);
    assert!(!beat(&e).is_rest && !beat(&e).is_empty);
    assert_eq!(beat(&e).notes.len(), 1);
    assert_eq!((note(&e).fret, note(&e).string), (5, 1));

    e.set_fret(99);
    assert_eq!(beat(&e).notes.len(), 1);
    assert_eq!(note(&e).fret, 24);

    e.move_down();
    e.set_fret(7);
    assert_eq!(beat(&e).notes.iter().map(|n| n.fret).collect::<Vec<_>>(), [24, 7]);

    e.delete_note();
    assert_eq!(beat(&e).notes.len(), 1);
    assert_eq!(note(&e).string, 1);
    assert!(!beat(&e).is_rest);

    e.move_up();
    e.delete_note();
    assert!(beat(&e).notes.is_empty() && beat(&e).is_rest);

    e.set_fret(3);
    e.move_down();
    e.set_fret(5);
    e.toggle_rest();
    assert!(beat(&e).notes.is_empty() && beat(&e).is_rest);
}

#[test]
fn duration_dot_and_triplet_toggles() {
    let mut e = editor(blank(4));
    assert_eq!(beat(&e).duration, Duration::Quarter);
    assert!(!beat(&e).is_dotted);
    assert_eq!(beat(&e).tuplet, None);
    e.set_duration(Duration::Eighth);
    assert_eq!(beat(&e).duration, Duration::Eighth);
    e.toggle_dot();
    assert!(beat(&e).is_dotted);
    e.toggle_dot();
    assert!(!beat(&e).is_dotted);
    e.toggle_triplet();
    assert_eq!(beat(&e).tuplet, Some(Tuplet { enters: 3, times: 2 }));
    e.toggle_triplet();
    assert_eq!(beat(&e).tuplet, None);
}

#[test]
fn all_nine_note_effect_toggles_and_empty_string_no_op() {
    let mut e = editor(blank(4));
    let toggles: [fn(&mut ScoreEditor); 9] = [
        ScoreEditor::toggle_tie,
        ScoreEditor::toggle_dead,
        ScoreEditor::toggle_ghost,
        ScoreEditor::toggle_palm_mute,
        ScoreEditor::toggle_let_ring,
        ScoreEditor::toggle_vibrato,
        ScoreEditor::toggle_hammer_on_pull_off,
        ScoreEditor::toggle_slide,
        ScoreEditor::toggle_bend,
    ];
    for toggle in toggles {
        toggle(&mut e);
    }
    assert!(!e.can_undo());

    e.set_fret(12);
    let reads: [fn(&Note) -> bool; 8] = [
        |n| n.is_tied,
        |n| n.is_dead,
        |n| n.is_ghost,
        |n| n.effects.palm_mute,
        |n| n.effects.let_ring,
        |n| n.effects.vibrato,
        |n| n.effects.hammer_on_pull_off,
        |n| n.effects.slide_types.contains(&SlideType::Legato),
    ];
    for (toggle, read) in toggles.iter().zip(reads) {
        toggle(&mut e);
        assert!(read(note(&e)));
        toggle(&mut e);
        assert!(!read(note(&e)));
    }
    e.toggle_bend();
    assert_eq!(note(&e).effects.bend_points, [bp(0, 0), bp(50, 100), bp(100, 100)]);
    e.toggle_bend();
    assert!(note(&e).effects.bend_points.is_empty());
}

#[test]
fn insert_delete_beat_and_append_bar_across_tracks() {
    let track =
        |index: i32, name: &str, strings: Vec<i32>| Track { index, name: name.into(), strings, bars: vec![bar(0, vec![rest()])], ..Track::default() };
    let base = Score {
        title: "MultiTrack".into(),
        master_bars: vec![MasterBar { time_signature: ts(3, 4), key_signature: 2, ..MasterBar::default() }],
        tracks: vec![track(0, "Lead", vec![64, 59, 55, 50, 45, 40]), track(1, "Bass", vec![43, 38, 33, 28])],
        ..Score::default()
    };
    let mut e = editor(base);
    e.set_fret(5);
    e.insert_beat_after();
    assert_eq!(e.cursor(), cur(0, 0, 0, 1, 1));
    assert_eq!(e.score().tracks[0].bars[0].voices[0].beats.len(), 2);
    assert!(beat(&e).is_rest);

    e.set_fret(7);
    e.delete_beat();
    assert_eq!(e.score().tracks[0].bars[0].voices[0].beats.len(), 1);
    assert_eq!(e.cursor(), cur(0, 0, 0, 0, 1));
    assert_eq!(note(&e).fret, 5);

    e.delete_beat();
    assert_eq!(e.score().tracks[0].bars[0].voices[0].beats.len(), 1);
    assert!(beat(&e).is_rest && beat(&e).notes.is_empty());

    e.append_bar();
    assert_eq!(e.score().master_bars.len(), 2);
    let appended = &e.score().master_bars[1];
    assert_eq!((appended.index, appended.time_signature, appended.key_signature), (1, ts(3, 4), 2));
    assert_eq!(e.score().tracks[0].bars.len(), 2);
    assert_eq!(e.score().tracks[1].bars.len(), 2);
    assert_eq!(e.cursor(), cur(0, 1, 0, 0, 1));
}

#[test]
fn multi_step_undo_redo_and_redo_cleared_on_new_edit() {
    let mut e = editor(blank(2));
    assert!(!e.can_undo() && !e.can_redo());
    assert!(!e.undo() && !e.redo());
    let s0 = e.score().clone();
    e.set_fret(3);
    let s1 = e.score().clone();
    e.set_duration(Duration::Eighth);
    let s2 = e.score().clone();
    e.toggle_vibrato();
    let s3 = e.score().clone();
    e.insert_beat_after();
    let s4 = e.score().clone();
    assert!(e.can_undo() && !e.can_redo());

    assert!(e.undo());
    assert_eq!(e.score(), &s3);
    assert_eq!(e.cursor().beat_index, 0);
    assert!(e.can_redo());
    assert!(e.undo());
    assert_eq!(e.score(), &s2);
    assert!(e.redo());
    assert_eq!(e.score(), &s3);

    e.toggle_palm_mute();
    assert!(!e.can_redo());
    assert_eq!(e.redo_description(), None);
    assert!(note(&e).effects.palm_mute);
    assert_ne!(e.score(), &s4);

    for _ in 0..4 {
        assert!(e.undo());
    }
    assert_eq!(e.score(), &s0);
    assert_eq!(s1.tracks[0].bars[0].voices[0].beats[0].notes[0].fret, 3);
    assert!(!e.can_undo());

    e.set_fret(9);
    e.reset(s0, ScoreCursor::default());
    assert!(!e.can_undo() && !e.can_redo());
}

struct Tempo {
    description: &'static str,
    to: i32,
    from: i32,
}

impl ScoreCommand for Tempo {
    fn description(&self) -> &str {
        self.description
    }

    fn execute(&self, score: &Score) -> Score {
        Score { tempo: self.to, ..score.clone() }
    }

    fn undo(&self, score: &Score) -> Score {
        Score { tempo: self.from, ..score.clone() }
    }
}

#[test]
fn command_stack_respects_max_depth() {
    let mut stack = CommandStack::new(2);
    let mut current = ScoreEditor::blank_score("x", 120, 1);
    for (description, to, from) in [("c1", 101, 120), ("c2", 102, 101), ("c3", 103, 102)] {
        current = stack.apply(&current, Box::new(Tempo { description, to, from }));
    }
    assert_eq!(current.tempo, 103);
    assert_eq!(stack.undo_description(), Some("c3"));
    current = stack.undo(&current);
    assert_eq!(current.tempo, 102);
    current = stack.undo(&current);
    assert_eq!(current.tempo, 101);
    assert!(!stack.can_undo());
}

#[test]
fn edit_generated_gp5_fixture_and_undo_restores_original() {
    let original = fixtures().into_iter().find(|f| f.name == "gp5_v510_solo.gp5").unwrap().score;
    let mut e = editor(original.clone());
    e.set_cursor(0, 0, 1);
    e.set_fret(14);
    e.toggle_vibrato();
    e.append_bar();
    assert_eq!(e.score().master_bars.len(), original.master_bars.len() + 1);
    assert_eq!(e.score().tracks[0].bars[0].voices[0].beats[0].notes.iter().find(|n| n.string == 1).unwrap().fret, 14);
    undo_all(&mut e);
    assert_eq!(e.score(), &original);
    assert!(!e.can_undo());
}

#[test]
fn update_song_metadata_supports_undo_and_redo() {
    let original = ScoreEditor::blank_score("Old", 120, 4);
    let mut e = editor(original.clone());
    e.update_song_metadata(Some("New Title"), Some("Unplugged"), Some("GuitarCraft"), Some("Sessions"), Some(152));
    let s = e.score();
    assert_eq!(
        (s.title.as_str(), s.subtitle.as_str(), s.artist.as_str(), s.album.as_str(), s.tempo),
        ("New Title", "Unplugged", "GuitarCraft", "Sessions", 152)
    );
    assert!(e.undo());
    assert_eq!(e.score(), &original);
    assert!(e.redo());
    assert_eq!((e.score().title.as_str(), e.score().tempo), ("New Title", 152));
}

#[test]
fn track_lifecycle_add_duplicate_update_delete_and_undo_redo() {
    let original = blank(2);
    let mut e = editor(original.clone());
    assert!(!e.delete_current_track());

    e.add_track("Bass", false, &[43, 38, 33, 28], 33);
    assert_eq!(e.score().tracks.len(), 2);
    assert_eq!(e.cursor().track_index, 1);
    assert_eq!(e.score().tracks[1].name, "Bass");
    assert_eq!(e.score().tracks[1].strings, [43, 38, 33, 28]);
    assert_eq!(e.score().tracks[1].bars.len(), 2);
    assert_eq!(e.score().midi_channels[1].instrument, 33);

    e.set_fret(5);
    e.duplicate_current_track();
    assert_eq!(e.score().tracks.len(), 3);
    assert_eq!(e.cursor().track_index, 2);
    assert_eq!(e.score().tracks[2].name, "Bass (Copy)");
    assert_eq!(beat(&e).notes.iter().find(|n| n.string == 1).unwrap().fret, 5);
    assert_eq!(e.score().midi_channels[2].instrument, 33);

    e.update_current_track(TrackUpdate {
        name: Some("Synth Bass".into()),
        capo: Some(2),
        fret_count: Some(21),
        color_rgb: Some(0x11_2233),
        midi_program: Some(38),
        ..TrackUpdate::default()
    });
    let updated = &e.score().tracks[2];
    assert_eq!((updated.name.as_str(), updated.capo, updated.fret_count, updated.color_rgb), ("Synth Bass", 2, 21, 0x11_2233));
    assert_eq!(e.score().midi_channels[2].instrument, 38);

    e.select_track(1);
    assert!(e.delete_current_track());
    assert_eq!(e.score().tracks.iter().map(|t| t.index).collect::<Vec<_>>(), [0, 1]);
    assert_eq!(e.score().tracks[1].name, "Synth Bass");

    undo_all(&mut e);
    assert_eq!(e.score(), &original);
    redo_all(&mut e);
    assert_eq!(e.score().tracks.len(), 2);
    assert_eq!(e.score().tracks[1].name, "Synth Bass");
}

#[test]
fn bar_lifecycle_insert_delete_and_update_master_bar_with_undo_redo() {
    let original = blank(2);
    let mut e = editor(original.clone());
    e.set_cursor(0, 0, 1);
    e.set_fret(3);
    e.set_cursor(1, 0, 1);
    e.set_fret(7);

    e.insert_bar_at(Some(1));
    let s = e.score();
    assert_eq!(s.master_bars.iter().map(|m| m.index).collect::<Vec<_>>(), [0, 1, 2]);
    assert_eq!(s.tracks[0].bars.iter().map(|b| b.master_bar_index).collect::<Vec<_>>(), [0, 1, 2]);
    assert_eq!(s.tracks[0].bars[0].voices[0].beats[0].notes[0].fret, 3);
    assert!(s.tracks[0].bars[1].voices[0].beats[0].is_rest);
    assert_eq!(s.tracks[0].bars[2].voices[0].beats[0].notes[0].fret, 7);

    e.update_master_bar(
        Some(1),
        MasterBarUpdate {
            time_signature: Some(ts(6, 8)),
            key_signature: Some(-2),
            is_repeat_start: Some(true),
            repeat_count: Some(2),
            alternate_ending_mask: Some(1),
            marker_title: Some("Bridge".into()),
            triplet_feel: Some(TripletFeel::Eighth),
            ..bars_update()
        },
    );
    let mb = &e.score().master_bars[1];
    assert_eq!((mb.time_signature, mb.key_signature, mb.is_repeat_start, mb.repeat_count, mb.alternate_ending_mask), (ts(6, 8), -2, true, 2, 1));
    assert_eq!(mb.marker.as_ref().map(|m| m.title.as_str()), Some("Bridge"));
    assert_eq!(mb.triplet_feel, TripletFeel::Eighth);

    e.update_master_bar(Some(1), MasterBarUpdate { clear_marker: true, ..bars_update() });
    assert_eq!(e.score().master_bars[1].marker, None);

    assert!(e.delete_bar_at(Some(1)));
    assert_eq!(e.score().master_bars.len(), 2);
    assert!(e.delete_bar_at(Some(1)));
    assert_eq!(e.score().master_bars.len(), 1);
    assert!(!e.delete_bar_at(Some(0)));
    undo_all(&mut e);
    assert_eq!(e.score(), &original);
}

#[test]
fn voice_selection_lazily_creates_voice_and_restores_on_undo() {
    let original = blank(1);
    let mut e = editor(original.clone());
    e.set_fret(5);
    assert_eq!(e.score().tracks[0].bars[0].voices.len(), 1);
    e.select_voice(1);
    assert_eq!(e.cursor().voice_index, 1);
    assert_eq!(e.score().tracks[0].bars[0].voices.len(), 2);
    assert!(beat(&e).is_rest);
    e.set_fret(12);
    assert_eq!(e.score().tracks[0].bars[0].voices[1].beats[0].notes[0].fret, 12);
    assert_eq!(e.score().tracks[0].bars[0].voices[0].beats[0].notes[0].fret, 5);
    e.select_voice(0);
    assert_eq!(e.cursor().voice_index, 0);
    assert_eq!(note(&e).fret, 5);
    undo_all(&mut e);
    assert_eq!(e.score(), &original);
    assert_eq!(e.cursor().voice_index, 0);
}

#[test]
fn bar_copy_paste_carries_all_voices_in_one_undo_step() {
    let mut e = editor(blank(2));
    e.set_fret(5);
    e.select_voice(1);
    e.set_fret(12);
    let copied = e.copy_current_bar().unwrap();
    assert_eq!(copied.voices.len(), 2);
    e.set_cursor(1, 0, 1);
    let before = e.score().clone();
    e.paste_bar(&copied, Some(1));
    let pasted = &e.score().tracks[0].bars[1];
    assert_eq!(pasted.voices[0].beats[0].notes[0].fret, 5);
    assert_eq!(pasted.voices[1].beats[0].notes[0].fret, 12);
    assert!(e.undo());
    assert_eq!(e.score(), &before);
}

#[test]
fn range_copy_from_voice_1_pastes_into_voice_2_and_undo_restores() {
    let mut e = editor(blank(1));
    e.set_fret(7);
    let copied = e.copy_selection();
    assert_eq!(copied.len(), 1);
    assert_eq!(e.score().tracks[0].bars[0].voices.len(), 1);
    e.select_voice(1);
    assert_eq!(e.score().tracks[0].bars[0].voices.len(), 2);
    let v1_before = e.score().tracks[0].bars[0].voices[0].clone();
    let before = e.score().clone();
    e.paste_selection(&copied);
    let voices = &e.score().tracks[0].bars[0].voices;
    assert_eq!(voices[1].beats[0].notes[0].fret, 7);
    assert_eq!(voices[0], v1_before);
    assert!(e.undo());
    assert_eq!(e.score(), &before);
}

#[test]
fn beat_metadata_and_note_expression_presets_with_undo_redo() {
    let original = blank(1);
    let mut e = editor(original.clone());
    e.set_fret(8);
    e.set_chord_name(Some("  Cmaj7  "));
    e.set_beat_text(Some("  Ring out "));
    e.set_beat_dynamic(111);
    e.set_tuplet(Some(Tuplet { enters: 5, times: 4 }));
    assert_eq!(beat(&e).chord_name.as_deref(), Some("Cmaj7"));
    assert_eq!(beat(&e).text.as_deref(), Some("Ring out"));
    assert_eq!((beat(&e).dynamic, note(&e).dynamic), (111, 111));
    assert_eq!(beat(&e).tuplet, Some(Tuplet { enters: 5, times: 4 }));

    e.set_chord_name(Some("   "));
    e.set_beat_text(None);
    e.set_tuplet(None);
    assert_eq!((beat(&e).chord_name.as_deref(), beat(&e).text.as_deref(), beat(&e).tuplet), (None, None, None));

    for preset in BendPreset::ALL {
        e.set_note_bend_preset(preset);
        assert_eq!(note(&e).effects.bend_points, preset.points());
    }
    e.set_note_bend_preset(BendPreset::Full);
    assert_eq!(note(&e).effects.bend_points, BendPreset::Full.points());
    e.set_note_bend_preset(BendPreset::None);
    assert!(note(&e).effects.bend_points.is_empty());

    e.set_note_slide(Some(SlideType::Shift));
    assert_eq!(note(&e).effects.slide_types, [SlideType::Shift].into());
    e.set_note_slide(None);
    assert!(note(&e).effects.slide_types.is_empty());
    e.set_note_harmonic(Some(HarmonicType::Pinch));
    assert_eq!(note(&e).effects.harmonic, Some(HarmonicType::Pinch));
    e.set_note_harmonic(None);
    assert_eq!(note(&e).effects.harmonic, None);

    e.toggle_staccato();
    assert!(note(&e).effects.staccato);
    e.toggle_accent();
    assert!(note(&e).effects.accent);
    e.toggle_heavy_accent();
    assert!(note(&e).effects.heavy_accent);

    undo_all(&mut e);
    assert_eq!(e.score(), &original);
    assert!(e.redo());
    assert_eq!(note(&e).fret, 8);
}

#[test]
fn copy_paste_beat_and_bar_across_tracks_with_clamping_and_undo_redo() {
    let original = blank(2);
    let mut e = editor(original.clone());
    e.set_cursor(0, 0, 1);
    e.set_fret(10);
    e.set_cursor(0, 0, 6);
    e.set_fret(12);
    e.set_chord_name(Some("Em"));
    let copied_beat = e.copy_current_beat().unwrap();
    let copied_bar = e.copy_current_bar().unwrap();

    e.set_cursor(1, 0, 1);
    e.paste_beat(&copied_beat);
    assert_eq!(beat(&e).chord_name.as_deref(), Some("Em"));
    assert_eq!(beat(&e).notes.iter().map(|n| n.fret).collect::<Vec<_>>(), [10, 12]);

    e.add_track("Bass", false, &[43, 38, 33, 28], 33);
    e.paste_bar(&copied_bar, Some(1));
    let bass = &e.score().tracks[1].bars[1].voices[0].beats[0];
    assert_eq!(bass.notes.len(), 1);
    assert_eq!((bass.notes[0].string, bass.notes[0].fret), (1, 10));
    undo_all(&mut e);
    assert_eq!(e.score(), &original);
}

fn string_frets(beat: &Beat) -> Vec<(i32, i32)> {
    beat.notes.iter().map(|n| (n.string, n.fret)).collect()
}

#[test]
fn transpose_track_and_score_preserves_percussion_and_finds_nearest_valid_string() {
    let n = |string, fret| Note { string, fret, ..Note::default() };
    let guitar = Track {
        name: "Guitar".into(),
        strings: vec![64, 59, 55, 50, 45, 40],
        bars: vec![bar(0, vec![Beat { notes: vec![n(1, 2), n(2, 0)], ..Beat::default() }])],
        ..Track::default()
    };
    let drums = Track {
        index: 1,
        name: "Drums".into(),
        is_percussion: true,
        strings: vec![64, 59, 55, 50, 45, 40],
        bars: vec![bar(0, vec![Beat { notes: vec![n(1, 36)], ..Beat::default() }])],
        ..Track::default()
    };
    let original = Score { title: "TransposeTest".into(), master_bars: vec![MasterBar::default()], tracks: vec![guitar, drums], ..Score::default() };
    let mut e = editor(original.clone());
    let first = |e: &ScoreEditor, t: usize| string_frets(&e.score().tracks[t].bars[0].voices[0].beats[0]);

    e.transpose_track(-2, Some(0));
    assert_eq!(first(&e, 0), [(1, 0), (3, 2)]);
    e.transpose_track(5, Some(1));
    assert_eq!(first(&e, 1), [(1, 36)]);
    e.transpose_score(3);
    assert_eq!(first(&e, 0), [(1, 3), (3, 5)]);
    assert_eq!(first(&e, 1), [(1, 36)]);
    assert!(e.undo());
    assert_eq!(first(&e, 0), [(1, 0), (3, 2)]);
    assert!(e.undo());
    assert_eq!(e.score(), &original);
    assert!(!e.can_undo());
}

#[test]
fn set_note_bend_points_normalizes_clears_and_supports_undo_redo() {
    let mut e = editor(blank(1));
    e.set_fret(12);
    let before = e.score().clone();
    e.set_note_bend_points(&[bp(130, 450), bp(-10, -5), BendPoint { position: 50, value: 100, vibrato: true }]);
    let expected = vec![bp(0, 0), BendPoint { position: 50, value: 100, vibrato: true }, bp(100, 300)];
    assert_eq!(note(&e).effects.bend_points, expected);
    e.set_note_bend_points(&[]);
    assert!(note(&e).effects.bend_points.is_empty());
    assert!(e.undo());
    assert_eq!(note(&e).effects.bend_points, expected);
    assert!(e.undo());
    assert_eq!(e.score(), &before);
    assert!(e.redo());
    assert_eq!(note(&e).effects.bend_points, expected);
}

#[test]
fn shift_note_to_adjacent_string_preserves_midi_pitch_and_supports_undo_redo() {
    let mut e = editor(blank(1));
    e.set_cursor(0, 0, 1);
    e.set_fret(5);
    let before = e.score().clone();
    assert!(e.shift_note_to_adjacent_string(1));
    assert_eq!(e.cursor().string, 2);
    assert_eq!(string_frets(beat(&e)), [(2, 10)]);
    assert!(!e.shift_note_to_adjacent_string(10));
    e.set_cursor(0, 0, 1);
    e.set_fret(5);
    assert!(!e.shift_note_to_adjacent_string(1));
    assert!(e.undo());
    assert!(e.undo());
    assert_eq!(e.score(), &before);
    assert!(e.redo());
    assert_eq!(string_frets(beat(&e)), [(2, 10)]);
}

#[test]
fn move_current_track_swaps_tracks_channels_and_supports_undo_redo() {
    let track = |index: i32, name: &str, strings: Vec<i32>, channel: i32| Track {
        index,
        name: name.into(),
        strings,
        channel,
        bars: vec![bar(0, vec![rest()])],
        ..Track::default()
    };
    let ch = |instrument, volume| MidiChannel { instrument, volume, balance: 64, chorus: 0, reverb: 0, phaser: 0, tremolo: 0 };
    let original = Score {
        master_bars: vec![MasterBar::default()],
        tracks: vec![track(0, "Lead", vec![64, 59, 55, 50, 45, 40], 1), track(1, "Bass", vec![43, 38, 33, 28], 2)],
        midi_channels: vec![ch(30, 100), ch(34, 90)],
        ..Score::default()
    };
    let mut e = editor(original.clone());
    let names = |e: &ScoreEditor| e.score().tracks.iter().map(|t| t.name.clone()).collect::<Vec<_>>();
    assert!(!e.move_current_track(-1));
    assert!(e.move_current_track(1));
    assert_eq!(e.cursor().track_index, 1);
    assert_eq!(names(&e), ["Bass", "Lead"]);
    assert_eq!(e.score().tracks.iter().map(|t| t.index).collect::<Vec<_>>(), [0, 1]);
    assert_eq!(e.score().midi_channels.iter().map(|c| c.instrument).collect::<Vec<_>>(), [34, 30]);
    assert!(!e.move_current_track(1));
    assert!(e.undo());
    assert_eq!(e.score(), &original);
    assert!(e.redo());
    assert_eq!(names(&e), ["Bass", "Lead"]);
}

#[test]
fn beat_and_note_effect_toggles_and_text_record_undo_history() {
    let mut e = editor(blank(1));
    e.set_fret(7);
    let base = e.score().clone();
    e.toggle_beat_pick_stroke(PickStroke::Down);
    assert_eq!(beat(&e).effects.pick_stroke, PickStroke::Down);
    e.toggle_beat_pick_stroke(PickStroke::Down);
    assert_eq!(beat(&e).effects.pick_stroke, PickStroke::None);
    e.toggle_beat_brush(BrushDirection::Up);
    assert_eq!(beat(&e).effects.brush_direction, BrushDirection::Up);
    e.toggle_beat_arpeggio();
    assert!(beat(&e).effects.arpeggio);
    e.toggle_beat_tapping();
    assert!(beat(&e).effects.tapping);
    e.toggle_beat_slap();
    assert!(beat(&e).effects.slap);
    e.toggle_beat_pop();
    assert!(beat(&e).effects.pop);
    e.toggle_beat_fade_in();
    assert!(beat(&e).effects.fade_in);
    e.toggle_staccato();
    assert!(note(&e).effects.staccato);
    e.toggle_accent();
    assert!(note(&e).effects.accent);
    e.toggle_heavy_accent();
    assert!(note(&e).effects.heavy_accent);
    e.toggle_note_trill();
    assert_eq!(note(&e).effects.trill_fret, Some(9));
    e.toggle_note_trill();
    assert_eq!(note(&e).effects.trill_fret, None);
    e.toggle_note_tremolo_picking();
    assert_eq!(note(&e).effects.tremolo_picking, Some(Duration::Sixteenth));
    e.set_beat_text(Some("Palm mute riff"));
    assert_eq!(beat(&e).text.as_deref(), Some("Palm mute riff"));
    e.set_beat_text(Some("   "));
    assert_eq!(beat(&e).text, None);

    let mut undos = 0;
    while undos < 16 && e.undo() {
        undos += 1;
    }
    assert_eq!(undos, 16);
    assert_eq!(e.score(), &base);
    assert!(e.redo());
    assert_eq!(beat(&e).effects.pick_stroke, PickStroke::Down);
}

#[test]
fn set_midi_note_on_cursor_fretted_and_percussion_with_undo_redo() {
    let guitar = Track { name: "Guitar".into(), strings: vec![64, 59, 55, 50, 45, 40], bars: vec![bar(0, vec![rest()])], ..Track::default() };
    let drums = Track {
        index: 1,
        name: "Drums".into(),
        is_percussion: true,
        strings: vec![64, 59, 55, 50, 45, 40],
        channel: 10,
        bars: vec![bar(0, vec![rest()])],
        ..Track::default()
    };
    let mut e = editor(Score { master_bars: vec![MasterBar::default()], tracks: vec![guitar, drums], ..Score::default() });
    e.set_cursor(0, 0, 2);
    e.set_midi_note_on_cursor(62);
    assert_eq!(e.cursor().string, 2);
    assert_eq!(string_frets(beat(&e)), [(2, 3)]);
    e.set_midi_note_on_cursor(41);
    assert_eq!(e.cursor().string, 6);
    assert!(beat(&e).notes.iter().any(|n| n.string == 6 && n.fret == 1));
    e.select_track(1);
    e.set_midi_note_on_cursor(36);
    assert_eq!(e.cursor().string, 1);
    assert_eq!(string_frets(beat(&e)), [(1, 36)]);
    assert!(e.undo());
    assert!(beat(&e).is_rest);
}

fn drum_editor(lines: usize) -> ScoreEditor {
    let drums = Track {
        name: "Drums".into(),
        is_percussion: true,
        strings: vec![40; lines],
        channel: 10,
        bars: vec![bar(0, vec![rest()])],
        ..Track::default()
    };
    editor(Score { master_bars: vec![MasterBar::default()], tracks: vec![drums], ..Score::default() })
}

#[test]
fn drums_stack_on_free_lines_and_pads_toggle_them_off() {
    let mut e = drum_editor(6);
    e.toggle_drum_on_cursor(42);
    e.toggle_drum_on_cursor(36);
    assert_eq!(string_frets(beat(&e)), [(1, 42), (2, 36)]);
    assert_eq!(e.cursor().string, 2);

    e.set_midi_note_on_cursor(42);
    assert_eq!(string_frets(beat(&e)), [(1, 42), (2, 36)], "entering a present drum keeps it");
    e.toggle_drum_on_cursor(42);
    assert_eq!(string_frets(beat(&e)), [(2, 36)]);
    e.toggle_drum_on_cursor(36);
    assert!(beat(&e).is_rest && beat(&e).notes.is_empty());

    assert!(e.undo());
    assert_eq!(string_frets(beat(&e)), [(2, 36)]);
    assert!(e.undo());
    assert_eq!(string_frets(beat(&e)), [(1, 42), (2, 36)]);
}

#[test]
fn drum_never_overwrites_when_every_line_is_taken() {
    let mut e = drum_editor(2);
    e.toggle_drum_on_cursor(42);
    e.toggle_drum_on_cursor(38);
    let before = e.score().clone();
    e.toggle_drum_on_cursor(36);
    e.set_midi_note_on_cursor(49);
    assert_eq!(e.score(), &before);

    let mut bare = drum_editor(0);
    for midi in 35..42 {
        bare.toggle_drum_on_cursor(midi);
    }
    assert_eq!(beat(&bare).notes.len(), 6, "no strings counts as six lines");
}

#[test]
fn toggle_drum_is_ignored_on_pitched_tracks() {
    let mut e = editor(blank(1));
    let before = e.score().clone();
    e.toggle_drum_on_cursor(36);
    assert_eq!(e.score(), &before);
}

#[test]
fn complete_or_reduce_and_arrange_wrappers_are_undoable() {
    use guitarcraft_edit::{beat_ticks, check_bar_durations};
    let mut e = editor(blank(1));
    let initial = e.score().clone();
    e.complete_or_reduce_bars_with_rests(false);
    assert!(check_bar_durations(e.score(), None).is_empty());
    assert_eq!(e.score().tracks[0].bars[0].voices[0].beats.iter().map(beat_ticks).sum::<i64>(), 3840);
    assert!(e.undo());
    assert_eq!(e.score(), &initial);

    e.set_fret(0);
    for fret in 1..=4 {
        e.insert_beat_after();
        e.set_fret(fret);
    }
    let before = e.score().clone();
    e.arrange_current_track_bars();
    assert_eq!(e.score().master_bars.len(), 2);
    assert!(check_bar_durations(e.score(), None).is_empty());
    assert!(e.undo());
    assert_eq!(e.score(), &before);
}

fn pos(bar_index: usize, beat_index: usize) -> BeatPosition {
    BeatPosition { bar_index, beat_index }
}

fn fret_at(e: &ScoreEditor, bar: usize, beat: usize) -> i32 {
    e.score().tracks[0].bars[bar].voices[0].beats[beat].notes[0].fret
}

fn beat_at(e: &ScoreEditor, bar: usize, beat: usize) -> &Beat {
    &e.score().tracks[0].bars[bar].voices[0].beats[beat]
}

#[test]
fn range_selection_extend_left_right_and_clear_on_navigation_or_track_change() {
    let original = blank(3);
    let mut e = editor(original.clone());
    e.set_cursor(0, 0, 1);
    e.set_fret(1);
    e.insert_beat_after();
    e.set_fret(2);
    e.set_cursor(1, 0, 1);
    e.set_fret(3);
    e.insert_beat_after();
    e.set_fret(4);
    e.add_track("Bass", false, &[43, 38, 33, 28], 33);
    e.select_track(0);

    e.set_cursor(0, 1, 1);
    assert_eq!(e.selection(), None);
    e.extend_selection_right();
    let sel = e.selection().unwrap();
    assert_eq!((sel.anchor, sel.focus), (pos(0, 1), pos(1, 0)));
    assert_eq!((e.cursor().bar_index, e.cursor().beat_index), (1, 0));

    e.extend_selection_right();
    let fwd = e.selection().unwrap();
    assert_eq!((fwd.start(), fwd.end()), (pos(0, 1), pos(1, 1)));
    assert!(!fwd.contains(0, 0) && fwd.contains(0, 1) && fwd.contains(1, 0) && fwd.contains(1, 1) && !fwd.contains(2, 0));

    for _ in 0..3 {
        e.extend_selection_left();
    }
    let back = e.selection().unwrap();
    assert_eq!((back.anchor, back.focus, back.start(), back.end()), (pos(0, 1), pos(0, 0), pos(0, 0), pos(0, 1)));
    assert!(back.contains(0, 0) && back.contains(0, 1));

    e.clear_selection();
    assert_eq!(e.selection(), None);
    e.extend_selection_right();
    assert!(e.selection().is_some());
    e.select_track(1);
    assert_eq!(e.selection(), None);
    e.extend_selection_right();
    assert!(e.selection().is_some());
    e.move_left();
    assert_eq!(e.selection(), None);
    e.extend_selection_right();
    assert!(e.selection().is_some());
    e.reset(original, ScoreCursor::default());
    assert_eq!(e.selection(), None);
}

#[test]
fn range_selection_copy_cut_paste_delete_with_undo_redo() {
    let mut e = editor(blank(2));
    e.set_cursor(0, 0, 1);
    e.set_fret(3);
    e.insert_beat_after();
    e.set_fret(5);
    e.set_duration(Duration::Eighth);
    e.toggle_dot();
    e.insert_beat_after();
    e.set_fret(7);
    e.toggle_triplet();
    e.set_cursor(1, 0, 1);
    e.set_fret(9);
    e.insert_beat_after();
    e.set_fret(11);
    let before = e.score().clone();

    e.set_cursor(0, 1, 1);
    e.extend_selection_right();
    e.extend_selection_right();
    let copied = e.copy_selection();
    assert_eq!(copied.iter().map(|b| b.notes[0].fret).collect::<Vec<_>>(), [5, 7, 9]);
    assert_eq!(e.score(), &before);

    let cut = e.cut_selection();
    assert_eq!(cut, copied);
    assert_eq!(e.score().tracks[0].bars[0].voices[0].beats.len(), 3);
    let (b01, b02, b10) = (beat_at(&e, 0, 1), beat_at(&e, 0, 2), beat_at(&e, 1, 0));
    assert!(b01.is_rest && b01.duration == Duration::Eighth && b01.is_dotted);
    assert!(b02.is_rest && b02.tuplet == Some(Tuplet { enters: 3, times: 2 }));
    assert!(b10.is_rest && b10.duration == Duration::Quarter);
    assert_eq!((fret_at(&e, 0, 0), fret_at(&e, 1, 1)), (3, 11));
    assert!(e.undo());
    assert_eq!(e.score(), &before);
    assert!(e.redo());
    assert!(beat_at(&e, 0, 1).is_rest);

    e.set_cursor(1, 1, 1);
    e.paste_selection(&copied);
    let bar1 = &e.score().tracks[0].bars[1].voices[0].beats;
    assert_eq!(bar1.len(), 4);
    assert!(bar1[0].is_rest);
    assert_eq!(bar1[1..].iter().map(|b| b.notes[0].fret).collect::<Vec<_>>(), [5, 7, 9]);
    assert!(e.undo());
    assert_eq!(e.score().tracks[0].bars[1].voices[0].beats.len(), 2);
    assert_eq!(fret_at(&e, 1, 1), 11);

    assert!(e.undo());
    assert_eq!(e.score(), &before);
    e.set_cursor(0, 0, 1);
    e.delete_selection();
    assert!(beat_at(&e, 0, 0).is_rest);
    assert!(e.undo());
    assert_eq!(fret_at(&e, 0, 0), 3);
}

#[test]
fn transpose_selection_clamps_frets_and_supports_undo_redo() {
    let mut e = editor(blank(2));
    e.set_cursor(0, 0, 1);
    e.set_fret(2);
    e.insert_beat_after();
    e.set_fret(22);
    e.set_cursor(1, 0, 1);
    e.set_fret(5);
    e.insert_beat_after();
    e.set_fret(12);
    let before = e.score().clone();
    e.set_cursor(0, 1, 1);
    e.extend_selection_right();
    e.transpose_selection(4);
    assert_eq!([fret_at(&e, 0, 0), fret_at(&e, 0, 1), fret_at(&e, 1, 0), fret_at(&e, 1, 1)], [2, 24, 9, 12]);
    e.clear_selection();
    e.set_cursor(0, 0, 1);
    e.transpose_selection(-5);
    assert_eq!(fret_at(&e, 0, 0), 0);
    assert!(e.undo());
    assert_eq!(fret_at(&e, 0, 0), 2);
    assert!(e.undo());
    assert_eq!(e.score(), &before);
    assert!(e.redo());
    assert_eq!(fret_at(&e, 0, 1), 24);
}

#[test]
fn toggle_master_bar_direction_records_undo_history() {
    let original = blank(2);
    let mut e = editor(original.clone());
    let dirs = |e: &ScoreEditor| e.score().master_bars[1].directions.clone();
    e.set_cursor(1, 0, 1);
    e.toggle_master_bar_direction(BarDirection::Segno);
    e.toggle_master_bar_direction(BarDirection::ToCoda);
    assert_eq!(dirs(&e), [BarDirection::Segno, BarDirection::ToCoda]);
    e.toggle_master_bar_direction(BarDirection::Segno);
    assert_eq!(dirs(&e), [BarDirection::ToCoda]);
    assert!(e.undo());
    assert_eq!(dirs(&e), [BarDirection::Segno, BarDirection::ToCoda]);
    assert!(e.undo());
    assert_eq!(dirs(&e), [BarDirection::Segno]);
    assert!(e.undo());
    assert_eq!(e.score(), &original);
    assert!(e.redo());
    assert_eq!(dirs(&e), [BarDirection::Segno]);
}

#[test]
fn set_beat_automation_and_tremolo_bar_support_undo_redo() {
    let mut e = editor(blank(1));
    e.set_fret(7);
    let base = e.score().clone();
    let auto = BeatAutomation { tempo_bpm: Some(148), volume: Some(110), balance: Some(64) };
    e.set_beat_automation(Some(auto));
    assert_eq!(beat(&e).automation, Some(auto));
    let expected = vec![bp(0, -600), BendPoint { position: 50, value: -200, vibrato: true }, bp(100, 300)];
    e.set_beat_tremolo_bar(&[bp(120, 400), bp(-10, -700), BendPoint { position: 50, value: -200, vibrato: true }]);
    assert_eq!(beat(&e).effects.tremolo_bar, expected);
    e.set_beat_automation(None);
    e.set_beat_tremolo_bar(&[]);
    assert_eq!(beat(&e).automation, None);
    assert!(beat(&e).effects.tremolo_bar.is_empty());
    assert!(e.undo());
    assert_eq!(beat(&e).effects.tremolo_bar, expected);
    assert!(e.undo());
    assert_eq!(beat(&e).automation, Some(auto));
    assert!(e.undo());
    assert!(beat(&e).effects.tremolo_bar.is_empty());
    assert!(e.undo());
    assert_eq!(e.score(), &base);
    assert!(e.redo());
    assert_eq!(beat(&e).automation, Some(auto));
}

#[test]
fn set_tuplet_across_selection_and_single_beat_with_undo_redo() {
    let five = Some(Tuplet { enters: 5, times: 4 });
    let mut e = editor(blank(2));
    e.set_cursor(0, 0, 1);
    e.set_fret(3);
    e.insert_beat_after();
    e.set_fret(5);
    e.set_cursor(1, 0, 1);
    e.set_fret(7);
    let before = e.score().clone();
    e.set_cursor(0, 0, 1);
    e.extend_selection_right();
    e.extend_selection_right();
    e.set_tuplet(five);
    let tuplets = |e: &ScoreEditor| [beat_at(e, 0, 0).tuplet, beat_at(e, 0, 1).tuplet, beat_at(e, 1, 0).tuplet];
    assert_eq!(tuplets(&e), [five; 3]);
    assert!(e.undo());
    assert_eq!(e.score(), &before);
    assert!(e.redo());
    assert_eq!(beat_at(&e, 1, 0).tuplet, five);
    e.set_tuplet(None);
    assert_eq!(tuplets(&e), [None; 3]);
    e.clear_selection();
    e.set_cursor(0, 1, 1);
    e.set_tuplet(Some(Tuplet { enters: 7, times: 4 }));
    assert_eq!(beat_at(&e, 0, 0).tuplet, None);
    assert_eq!(beat_at(&e, 0, 1).tuplet, Some(Tuplet { enters: 7, times: 4 }));
}

#[test]
fn set_note_grace_left_and_right_fingering_support_undo_redo_and_empty_string_no_op() {
    let mut e = editor(blank(1));
    let grace = GraceNote { fret: 10, duration: Duration::ThirtySecond, on_beat: true, is_slide: true, ..GraceNote::default() };
    e.set_note_grace(Some(grace));
    e.set_note_left_finger(Some(LeftHandFinger::Index));
    e.set_note_right_finger(Some(RightHandFinger::P));
    assert!(!e.can_undo());

    e.set_fret(12);
    let with_note = e.score().clone();
    e.set_note_grace(Some(grace));
    assert_eq!(note(&e).effects.grace_note, Some(grace));
    e.set_note_left_finger(Some(LeftHandFinger::Ring));
    assert_eq!(note(&e).effects.left_finger, Some(LeftHandFinger::Ring));
    e.set_note_right_finger(Some(RightHandFinger::M));
    assert_eq!(note(&e).effects.right_finger, Some(RightHandFinger::M));
    e.set_note_grace(None);
    e.set_note_left_finger(None);
    e.set_note_right_finger(None);
    let fx = &note(&e).effects;
    assert_eq!((fx.grace_note, fx.left_finger, fx.right_finger), (None, None, None));

    assert!(e.undo());
    assert_eq!(note(&e).effects.right_finger, Some(RightHandFinger::M));
    assert!(e.undo());
    assert_eq!(note(&e).effects.left_finger, Some(LeftHandFinger::Ring));
    assert!(e.undo());
    assert_eq!(note(&e).effects.grace_note, Some(grace));
    for _ in 0..3 {
        assert!(e.undo());
    }
    assert_eq!(e.score(), &with_note);
    assert!(e.redo());
    assert_eq!(note(&e).effects.grace_note, Some(grace));
}

#[test]
fn list_sections_and_jump_to_next_prev_section_navigate_and_clear_selection() {
    let mut e = editor(blank(5));
    assert!(e.list_sections().is_empty());
    assert!(!e.jump_to_next_section() && !e.jump_to_prev_section());
    for (bar, title) in [(0, "Intro"), (2, "Verse"), (4, "Solo")] {
        e.update_master_bar(Some(bar), MasterBarUpdate { marker_title: Some(title.into()), ..bars_update() });
    }
    e.set_cursor(2, 0, 1);
    e.insert_beat_after();
    assert_eq!(e.cursor().beat_index, 1);
    let sections: Vec<_> = e.list_sections().into_iter().map(|(bar, m)| (bar, m.title)).collect();
    assert_eq!(sections, [(0, "Intro".to_string()), (2, "Verse".into()), (4, "Solo".into())]);

    e.set_cursor(0, 0, 1);
    e.set_cursor(2, 0, 1);
    e.extend_selection_right();
    assert!(e.selection().is_some());
    assert!(e.jump_to_next_section());
    assert_eq!(e.selection(), None);
    assert_eq!((e.cursor().bar_index, e.cursor().beat_index), (4, 0));
    assert!(!e.jump_to_next_section());
    e.set_cursor(4, 0, 1);
    assert!(e.jump_to_prev_section());
    assert_eq!((e.cursor().bar_index, e.cursor().beat_index), (2, 0));
    assert!(e.jump_to_prev_section());
    assert_eq!((e.cursor().bar_index, e.cursor().beat_index), (0, 0));
    assert!(!e.jump_to_prev_section());
}

#[test]
fn extend_selection_to_spans_bars_from_anchor_and_flips_backward() {
    let mut e = editor(blank(3));
    e.set_cursor(1, 0, 1);
    e.extend_selection_to(2, 0);
    let sel = e.selection().unwrap();
    assert_eq!((sel.anchor, sel.focus), (pos(1, 0), pos(2, 0)));
    e.extend_selection_to(0, 0);
    let sel = e.selection().unwrap();
    assert_eq!((sel.anchor, sel.start()), (pos(1, 0), pos(0, 0)));
    assert!(sel.contains(0, 0));
}

#[test]
fn shrinking_strings_drops_notes_in_one_undo_step_and_keeps_order() {
    let mut e = editor(ScoreEditor::blank_score("T", 120, 1));
    e.set_cursor(0, 0, 6);
    e.set_fret(3);
    e.insert_beat_after();
    e.set_cursor(0, 1, 5);
    e.set_fret(4);
    e.set_cursor(0, 1, 1);
    e.set_fret(2);
    let before = e.score().clone();
    e.update_current_track(TrackUpdate { strings: Some(vec![64, 59, 55, 50]), ..TrackUpdate::default() });
    assert_eq!(e.score().tracks[0].strings, [64, 59, 55, 50]);
    assert!(beat_at(&e, 0, 0).is_rest && beat_at(&e, 0, 0).notes.is_empty());
    assert_eq!(beat_at(&e, 0, 1).notes.iter().map(|n| n.string).collect::<Vec<_>>(), [1]);
    assert!(e.undo());
    assert_eq!(e.score(), &before);
    e.update_current_track(TrackUpdate { strings: Some(vec![67, 64, 60, 69]), ..TrackUpdate::default() });
    assert_eq!(e.score().tracks[0].strings, [67, 64, 60, 69]);
}

#[test]
fn set_current_track_lyrics_is_undoable_and_drops_blank_lines() {
    let mut e = editor(blank(4));
    let before = e.score().clone();
    let line = |start_bar, text: &str| LyricLine { start_bar, text: text.into() };
    e.set_current_track_lyrics(&[line(1, "la-la"), line(3, "  ")]);
    assert_eq!(e.score().tracks[0].lyrics, [line(1, "la-la")]);
    assert!(e.undo());
    assert_eq!(e.score(), &before);
}

#[test]
fn set_current_track_fx_is_undoable_and_clamped() {
    let mut e = editor(blank(4));
    let before = e.score().clone();
    e.set_current_track_fx(guitarcraft_model::TrackFx { high_db: 30.0, drive: 0.5, ..Default::default() });
    assert_eq!(e.score().tracks[0].fx.high_db, 12.0);
    assert!(e.undo());
    assert_eq!(e.score(), &before);
}

#[test]
fn four_voices_selection_editing_undo_redo_and_bar_copy_paste() {
    let original = blank(2);
    let mut e = editor(original.clone());
    let voices = |e: &ScoreEditor, bar: usize| e.score().tracks[0].bars[bar].voices.clone();
    e.set_fret(3);
    e.select_voice(2);
    assert_eq!(e.cursor().voice_index, 2);
    assert_eq!(voices(&e, 0).len(), 3);
    assert!(voices(&e, 0)[1].beats[0].is_rest);
    assert!(beat(&e).is_rest);
    e.set_fret(7);
    assert_eq!(voices(&e, 0)[2].beats[0].notes[0].fret, 7);
    e.select_voice(3);
    assert_eq!(e.cursor().voice_index, 3);
    assert_eq!(voices(&e, 0).len(), 4);
    e.set_fret(12);
    assert_eq!(voices(&e, 0)[3].beats[0].notes[0].fret, 12);

    let copied = e.copy_current_bar().unwrap();
    assert_eq!(copied.voices.len(), 4);
    e.set_cursor(1, 0, 1);
    let before_paste = e.score().clone();
    e.paste_bar(&copied, Some(1));
    let pasted = voices(&e, 1);
    assert_eq!(pasted.len(), 4);
    assert_eq!(pasted[0].beats[0].notes[0].fret, 3);
    assert!(pasted[1].beats[0].is_rest);
    assert_eq!((pasted[2].beats[0].notes[0].fret, pasted[3].beats[0].notes[0].fret), (7, 12));

    assert!(e.undo());
    assert_eq!(e.score(), &before_paste);
    undo_and_redo_voices(&mut e, &original);
}

/// From the score built above: undoes each voice edit back to `original`, then redoes them all.
fn undo_and_redo_voices(e: &mut ScoreEditor, original: &Score) {
    let voices = |e: &ScoreEditor, bar: usize| e.score().tracks[0].bars[bar].voices.clone();
    e.set_cursor(0, 0, 1);
    e.select_voice(3);
    assert!(e.undo());
    assert!(e.undo());
    assert_eq!(voices(e, 0).len(), 3);
    assert_eq!(e.cursor().voice_index, 2);
    assert!(e.undo());
    assert!(e.undo());
    assert_eq!(voices(e, 0).len(), 1);
    assert_eq!(e.cursor().voice_index, 0);
    assert!(e.undo());
    assert_eq!(e.score(), original);
    assert!(!e.can_undo());
    for _ in 0..5 {
        assert!(e.redo());
    }
    assert_eq!(voices(e, 0).len(), 4);
    assert_eq!((voices(e, 0)[2].beats[0].notes[0].fret, voices(e, 0)[3].beats[0].notes[0].fret), (7, 12));
}

#[test]
fn bar_toggles_are_undoable() {
    use guitarcraft_model::BarlineStyle;
    let mut e = editor(blank(2));
    e.toggle_free_time();
    assert!(e.score().master_bars[0].is_free_time);
    e.toggle_anacrusis();
    assert!(e.score().master_bars[0].is_anacrusis);
    e.set_barline(BarlineStyle::Final);
    assert_eq!(e.score().master_bars[0].end_barline(), BarlineStyle::Final);
    e.set_barline(BarlineStyle::Double);
    assert!(e.score().master_bars[0].is_double_bar);
    e.set_barline(BarlineStyle::Normal);
    assert!(!e.score().master_bars[0].is_double_bar);
    for _ in 0..5 {
        assert!(e.undo());
    }
    let mb = &e.score().master_bars[0];
    assert!(!mb.is_free_time && !mb.is_anacrusis);
    assert_eq!(mb.end_barline(), BarlineStyle::Normal);
}

#[test]
fn bar_width_scale_is_one_undoable_command_over_selection_and_clamped() {
    let mut e = editor(blank(3));
    let widths = |e: &ScoreEditor| e.score().master_bars.iter().map(|m| m.width_scale).collect::<Vec<_>>();
    e.set_bar_width_scale(1.5, None);
    assert_eq!(widths(&e), [1.5, 1.0, 1.0]);
    e.set_bar_width_scale(99.0, Some(1..=2));
    assert_eq!(widths(&e), [1.5, MasterBar::MAX_WIDTH_SCALE, MasterBar::MAX_WIDTH_SCALE]);
    e.undo();
    assert_eq!(widths(&e), [1.5, 1.0, 1.0]);
    e.reset_bar_width_scale(None);
    assert_eq!(e.score().master_bars[0].width_scale, 1.0);
    e.undo();
    e.undo();
    assert_eq!(widths(&e), [1.0, 1.0, 1.0]);
}

#[test]
fn optimize_fingering_is_one_undo_step() {
    let n = |string, fret| Note { string, fret, ..Note::default() };
    let beats = [n(6, 5), n(5, 12), n(4, 2), n(3, 14), n(2, 3)].into_iter().map(|x| Beat { notes: vec![x], ..Beat::default() }).collect();
    let score = Score {
        master_bars: vec![MasterBar::default()],
        tracks: vec![Track { name: "t".into(), strings: vec![64, 59, 55, 50, 45, 40], bars: vec![bar(0, beats)], ..Track::default() }],
        ..Score::default()
    };
    let mut e = editor(score.clone());
    e.optimize_fingering(false);
    assert_ne!(e.score(), &score);
    assert_eq!(e.undo_description(), Some("Optimize fingering"));
    e.undo();
    assert_eq!(e.score(), &score);
    e.redo();
    e.optimize_fingering(false);
    assert_eq!(e.undo_description(), Some("Optimize fingering"));
    assert!(e.undo());
    assert!(!e.can_undo());
}

#[test]
fn extreme_transpositions_clamp_instead_of_overflowing() {
    let mut e = editor(blank(1));
    e.set_fret(5);
    for semitones in [i32::MAX, i32::MIN] {
        e.transpose_score(semitones);
        e.transpose_track(semitones, None);
        e.transpose_selection(semitones);
        assert!((0..=24).contains(&note(&e).fret));
    }
}

#[test]
fn switching_a_track_to_drums_and_back_moves_off_and_on_channel_ten_in_one_undo_step() {
    let mut e = editor(blank(1));
    e.add_track("Lead", false, &[], 25);
    let before = e.score().clone();
    let drums = |on| TrackUpdate { is_percussion: Some(on), ..TrackUpdate::default() };
    e.update_current_track(drums(true));
    let t = &e.score().tracks[1];
    assert!(t.is_percussion && t.channel == 10);
    assert!(e.undo());
    assert_eq!(e.score(), &before);
    e.update_current_track(drums(true));
    e.update_current_track(drums(false));
    let t = &e.score().tracks[1];
    assert!(!t.is_percussion && t.channel != 10);
    assert_ne!(t.channel, e.score().tracks[0].channel);
}
