//! Ported from `ScoreSequencerTest`.
use guitarcraft_formats::load;
use guitarcraft_model::{
    BarDirection, Beat, BeatAutomation, BeatEffects, BendPoint, Duration, GraceNote, MasterBar, MidiChannel, Note, NoteEffects, Score, TimeSignature,
    Track, Tuplet,
};
use guitarcraft_playback::{
    MidiEvent, PPQ, SpeedTrainerConfig, TrackMixState, beat_at, beat_offset, compute_beat_ticks, expand_play_order, format_playback_time, notes_at,
    sequence, ticks_to_ms,
};
use guitarcraft_testkit::{fixtures, gpx_fixtures};

use crate::common::{bar, beat, guitar, master_bars, note, rest, whole_note_score};

fn note_ons(events: &[MidiEvent]) -> Vec<(i64, i32, i32, i32)> {
    events
        .iter()
        .filter_map(|e| {
            if let MidiEvent::NoteOn { tick, pitch, velocity, track_index, .. } = *e { Some((tick, pitch, velocity, track_index)) } else { None }
        })
        .collect()
}

fn note_offs(events: &[MidiEvent]) -> Vec<(i64, i32, i32)> {
    events
        .iter()
        .filter_map(|e| if let MidiEvent::NoteOff { tick, pitch, track_index, .. } = *e { Some((tick, pitch, track_index)) } else { None })
        .collect()
}

/// (tick, value) of the pitch bends of one beat.
fn bends(events: &[MidiEvent], beat_index: i32) -> Vec<(i64, i32)> {
    events
        .iter()
        .filter_map(
            |e| if let MidiEvent::PitchBend { tick, value, beat_index: b, .. } = *e { (b == beat_index).then_some((tick, value)) } else { None },
        )
        .collect()
}

fn marker_bars(events: &[MidiEvent]) -> Vec<i32> {
    events.iter().filter(|e| matches!(e, MidiEvent::BeatMarker { .. })).map(MidiEvent::bar_index).collect()
}

#[test]
fn tick_math_handles_standard_dotted_and_triplet_durations() {
    let ticks = |beat: Beat| compute_beat_ticks(&beat);
    assert_eq!(ticks(Beat::default()), 960);
    assert_eq!(ticks(Beat { is_dotted: true, ..Beat::default() }), 1440);
    assert_eq!(ticks(Beat { duration: Duration::Eighth, tuplet: Some(Tuplet { enters: 3, times: 2 }), ..Beat::default() }), 320);
    assert_eq!(ticks(Beat { duration: Duration::Half, ..Beat::default() }), 1920);
    assert_eq!(ticks(Beat { duration: Duration::Eighth, ..Beat::default() }), 480);
    assert_eq!(ticks(Beat { duration: Duration::Sixteenth, ..Beat::default() }), 240);
}

#[test]
fn repeat_and_alternate_endings_unroll_correctly() {
    let mut bars = master_bars(4);
    bars[0].is_repeat_start = true;
    bars[1].repeat_count = 2;
    bars[1].alternate_ending_mask = 0b01;
    bars[2].alternate_ending_mask = 0b10;
    assert_eq!(expand_play_order(&bars), [0, 1, 0, 2, 3]);

    let seq = sequence(&whole_note_score(bars));
    assert_eq!(marker_bars(&seq.events), [0, 1, 0, 2, 3]);
    assert_eq!(seq.total_ticks, 5 * 3840);
}

#[test]
fn ties_merge_into_a_single_note_on_with_combined_duration() {
    let beats =
        vec![beat(Duration::Quarter, vec![note(1, 5)]), beat(Duration::Quarter, vec![Note { is_tied: true, ..note(1, 5) }]), rest(Duration::Half)];
    let score = Score { tempo: 120, master_bars: master_bars(1), tracks: vec![guitar(0, vec![bar(0, beats)])], ..Score::default() };
    let seq = sequence(&score);
    assert_eq!(note_ons(&seq.events), [(0, 69, 95, 0)]);
    assert_eq!(note_offs(&seq.events), [(1920, 69, 0)]);
}

#[test]
fn tuning_capo_percussion_and_articulation_effects_calculate_correctly() {
    let bend = NoteEffects {
        bend_points: vec![BendPoint { position: 0, value: 0, vibrato: false }, BendPoint { position: 60, value: 100, vibrato: false }],
        ..NoteEffects::default()
    };
    let dynamic = |string, fret, effects| Note { dynamic: 100, effects, ..note(string, fret) };
    let beats = vec![
        beat(Duration::Quarter, vec![dynamic(1, 3, bend)]),
        beat(Duration::Quarter, vec![Note { is_dead: true, is_ghost: true, ..dynamic(6, 0, NoteEffects::default()) }]),
        beat(Duration::Quarter, vec![dynamic(5, 2, NoteEffects { palm_mute: true, ..NoteEffects::default() })]),
        beat(Duration::Quarter, vec![dynamic(4, 2, NoteEffects { staccato: true, ..NoteEffects::default() })]),
    ];
    let midi_channel = |instrument| MidiChannel { instrument, volume: 100, balance: 64, chorus: 0, reverb: 0, phaser: 0, tremolo: 0 };
    let drums = Track {
        index: 1,
        name: "Drums".into(),
        is_percussion: true,
        channel: 10,
        bars: vec![bar(0, vec![beat(Duration::Quarter, vec![note(1, 36)])])],
        ..Track::default()
    };
    let score = Score {
        tempo: 100,
        master_bars: master_bars(1),
        midi_channels: vec![midi_channel(27), midi_channel(0)],
        tracks: vec![Track { capo: 2, ..guitar(0, vec![bar(0, beats)]) }, drums],
        ..Score::default()
    };
    let seq = sequence(&score);
    let ons: Vec<_> = note_ons(&seq.events).into_iter().filter(|n| n.3 == 0).collect();
    let offs: Vec<_> = note_offs(&seq.events).into_iter().filter(|n| n.2 == 0).collect();

    assert_eq!(ons.iter().map(|n| n.1).collect::<Vec<_>>(), [69, 42, 49, 54]);
    // Dead + ghost velocity: 100 * 0.7 * 0.6 = 42
    assert_eq!(ons[1].2, 42);
    // Gates: 960, 60, 528 (55%), 432 (45%)
    assert_eq!(offs.iter().zip(&ons).map(|(off, on)| off.0 - on.0).collect::<Vec<_>>(), [960, 60, 528, 432]);

    let bends: Vec<_> = seq.events.iter().filter(|e| matches!(e, MidiEvent::PitchBend { track_index: 0, .. })).collect();
    assert!(bends.len() >= 3, "expected bend ramp plus reset");
    assert!(bends.iter().any(|e| matches!(e, MidiEvent::PitchBend { value, .. } if *value > 8192)), "expected upward pitch bend");
    assert!(matches!(bends.last(), Some(MidiEvent::PitchBend { value: 8192, tick: 960, .. })));

    let drum_on = seq.events.iter().find(|e| matches!(e, MidiEvent::NoteOn { track_index: 1, .. }));
    assert!(matches!(drum_on, Some(MidiEvent::NoteOn { channel: 9, pitch: 36, .. })));
}

#[test]
fn generated_fixtures_sequence_with_monotonic_ticks_and_balanced_note_events() {
    let wanted = ["gp5_v510_solo.gp5", "gp5_v500_band.gp5", "gpx_band.gpx"];
    for fixture in fixtures().into_iter().chain(gpx_fixtures()).filter(|f| wanted.contains(&f.name)) {
        let name = fixture.name;
        let seq = sequence(&load(&fixture.bytes).unwrap());
        assert!(seq.total_ticks > 0, "{name}: expected totalTicks > 0");
        let ons = note_ons(&seq.events);
        assert!(!ons.is_empty(), "{name}: expected NoteOn events");
        assert!(seq.events.windows(2).all(|w| w[0].tick() <= w[1].tick()), "{name}: non-monotonic ticks");

        let channel_pitch = |e: &MidiEvent| match *e {
            MidiEvent::NoteOn { channel, pitch, .. } | MidiEvent::NoteOff { channel, pitch, .. } => Some((channel, pitch)),
            _ => None,
        };
        let count = |on: bool| {
            let mut counts = std::collections::BTreeMap::new();
            for key in seq.events.iter().filter(|e| matches!(e, MidiEvent::NoteOn { .. }) == on).filter_map(channel_pitch) {
                *counts.entry(key).or_insert(0) += 1;
            }
            counts
        };
        assert_eq!(count(true), count(false), "{name}: unbalanced NoteOn/NoteOff counts");
    }
}

#[test]
fn ds_al_coda_navigates_segno_to_coda_and_coda() {
    let mut bars = master_bars(6);
    bars[1].directions = vec![BarDirection::Segno];
    bars[2].directions = vec![BarDirection::ToCoda];
    bars[3].directions = vec![BarDirection::DsAlCoda];
    bars[4].directions = vec![BarDirection::Coda];
    let order = expand_play_order(&bars);
    assert_eq!(order, [0, 1, 2, 3, 1, 2, 4, 5]);

    let seq = sequence(&whole_note_score(bars));
    let played: Vec<_> = seq.bar_tick_ranges.iter().map(|r| r.bar_index as usize).collect();
    assert_eq!(played, order);
}

#[test]
fn dc_al_fine_jumps_to_start_and_stops_at_fine() {
    let mut bars = master_bars(4);
    bars[1].directions = vec![BarDirection::Fine];
    bars[2].directions = vec![BarDirection::DcAlFine];
    assert_eq!(expand_play_order(&bars), [0, 1, 2, 0, 1]);
}

#[test]
fn dc_al_coda_plays_from_the_start_and_leaves_for_the_coda() {
    let mut bars = master_bars(5);
    bars[1].directions = vec![BarDirection::ToCoda];
    bars[2].directions = vec![BarDirection::DcAlCoda];
    bars[4].directions = vec![BarDirection::Coda];
    assert_eq!(expand_play_order(&bars), [0, 1, 2, 0, 1, 4]);
}

#[test]
fn beat_automation_emits_tempo_change_and_scales_note_velocity() {
    let loud = |fret| Note { dynamic: 100, ..note(1, fret) };
    let beats = vec![
        Beat { dynamic: 100, ..beat(Duration::Quarter, vec![loud(0)]) },
        Beat {
            dynamic: 100,
            automation: Some(BeatAutomation { tempo_bpm: Some(160), volume: Some(64), balance: None }),
            ..beat(Duration::Quarter, vec![loud(2)])
        },
        Beat { automation: Some(BeatAutomation { tempo_bpm: Some(999), ..BeatAutomation::default() }), ..rest(Duration::Quarter) },
    ];
    let score = Score { tempo: 120, master_bars: master_bars(1), tracks: vec![guitar(0, vec![bar(0, beats)])], ..Score::default() };
    let seq = sequence(&score);

    let tempos: Vec<_> = seq
        .events
        .iter()
        .filter_map(|e| if let MidiEvent::TempoChange { tick, tempo_bpm, .. } = *e { Some((tick, tempo_bpm)) } else { None })
        .collect();
    assert_eq!(tempos, [(960, 160), (1920, 400)]);
    let velocities: Vec<_> = note_ons(&seq.events).iter().map(|n| n.2).collect();
    assert_eq!(velocities, [100, 50]);
}

#[test]
fn tremolo_bar_emits_interpolated_pitch_bends_and_resets_at_beat_end() {
    let point = |position, value| BendPoint { position, value, vibrato: false };
    let bent = NoteEffects { bend_points: vec![point(0, 0), point(60, 100)], ..NoteEffects::default() };
    let beats = vec![
        Beat {
            effects: BeatEffects { tremolo_bar: vec![point(0, 0), point(30, -100), point(60, -100)], ..BeatEffects::default() },
            ..beat(Duration::Quarter, vec![note(1, 5)])
        },
        Beat {
            effects: BeatEffects { tremolo_bar: vec![point(0, 0), point(60, -100)], ..BeatEffects::default() },
            ..beat(Duration::Quarter, vec![Note { effects: bent, ..note(1, 7) }])
        },
    ];
    let score = Score { tempo: 120, master_bars: master_bars(1), tracks: vec![guitar(0, vec![bar(0, beats)])], ..Score::default() };
    let seq = sequence(&score);

    let first = bends(&seq.events, 0);
    assert!(first.len() >= 3, "expected interpolated tremolo bar ramp plus reset");
    assert!(first.iter().any(|b| b.1 < 8192), "expected downward whammy pitch bend");
    assert_eq!(first.last(), Some(&(960, 8192)));

    let second = bends(&seq.events, 1);
    assert!(second.iter().any(|b| b.1 > 8192), "note bendPoints should override tremoloBar");
    assert!(second.iter().all(|b| b.1 >= 8192), "tremoloBar should not emit when note has bendPoints");
}

#[test]
fn custom_tuplets_compute_exact_beat_ticks_and_sequence() {
    let ticks = |duration, enters, times| compute_beat_ticks(&Beat { duration, tuplet: Some(Tuplet { enters, times }), ..Beat::default() });
    assert_eq!(ticks(Duration::Quarter, 5, 4), 768);
    assert_eq!(ticks(Duration::Quarter, 7, 4), 548);
    assert_eq!(ticks(Duration::Eighth, 5, 4), 384);

    let beats = (0..5).map(|fret| Beat { tuplet: Some(Tuplet { enters: 5, times: 4 }), ..beat(Duration::Quarter, vec![note(1, fret)]) }).collect();
    let score = Score { tempo: 120, master_bars: master_bars(1), tracks: vec![guitar(0, vec![bar(0, beats)])], ..Score::default() };
    let seq = sequence(&score);
    let markers: Vec<_> = seq.events.iter().filter(|e| matches!(e, MidiEvent::BeatMarker { .. })).map(MidiEvent::tick).collect();
    assert_eq!(markers, [0, 768, 1536, 2304, 3072]);
    assert_eq!(seq.total_ticks, 3840);
}

fn grace_beat(string: i32, fret: i32, grace_fret: i32, on_beat: bool) -> Beat {
    let effects = NoteEffects { grace_note: Some(GraceNote { fret: grace_fret, on_beat, ..GraceNote::default() }), ..NoteEffects::default() };
    beat(Duration::Quarter, vec![Note { effects, ..note(string, fret) }])
}

/// `On:pitch@tick` / `Off:pitch@tick` of the guitar's note events on one beat.
fn note_events_of_beat(events: &[MidiEvent], beat_index: i32) -> Vec<String> {
    events
        .iter()
        .filter(|e| e.beat_index() == beat_index)
        .filter_map(|e| match *e {
            MidiEvent::NoteOn { tick, pitch, track_index: 0, .. } => Some(format!("On:{pitch}@{tick}")),
            MidiEvent::NoteOff { tick, pitch, track_index: 0, .. } => Some(format!("Off:{pitch}@{tick}")),
            _ => None,
        })
        .collect()
}

#[test]
fn grace_notes_emit_pre_beat_and_on_beat_events_and_skip_percussion_and_dead_notes() {
    let mut dead = grace_beat(4, 5, 3, false);
    dead.notes[0].is_dead = true;
    // Beat 0 starts at tick 0, so its pre-beat grace note falls back to on-beat.
    let beats = vec![grace_beat(1, 5, 3, false), grace_beat(2, 7, 5, false), grace_beat(3, 9, 7, true), dead];
    let drums = Track {
        index: 1,
        name: "Drums".into(),
        is_percussion: true,
        channel: 10,
        bars: vec![bar(0, vec![grace_beat(1, 36, 38, true)])],
        ..Track::default()
    };
    let score = Score {
        tempo: 120,
        master_bars: master_bars(1),
        tracks: vec![Track { capo: 2, ..guitar(0, vec![bar(0, beats)]) }, drums],
        ..Score::default()
    };
    let seq = sequence(&score);

    assert_eq!(note_events_of_beat(&seq.events, 0), ["On:69@0", "Off:69@120", "On:71@120", "Off:71@960"]);
    assert_eq!(note_events_of_beat(&seq.events, 1), ["On:66@840", "Off:66@960", "On:68@960", "Off:68@1920"]);
    assert_eq!(note_events_of_beat(&seq.events, 2), ["On:64@1920", "Off:64@2040", "On:66@2040", "Off:66@2880"]);
    // A dead note has no grace note; neither has a percussion note.
    assert_eq!(note_events_of_beat(&seq.events, 3).iter().filter(|e| e.starts_with("On")).count(), 1);
    let drum_ons: Vec<_> = note_ons(&seq.events).into_iter().filter(|n| n.3 == 1).collect();
    assert_eq!(drum_ons.iter().map(|n| n.1).collect::<Vec<_>>(), [36]);
}

#[test]
fn sequencing_an_empty_score_gives_no_events_and_a_tempo_of_at_least_one() {
    let seq = sequence(&Score { tempo: 0, ..Score::default() });
    assert_eq!((seq.tempo_bpm, seq.ppq, seq.total_ticks, seq.events.len()), (1, PPQ, 0, 0));
}

#[test]
fn free_time_and_pickup_bars_last_as_long_as_their_beats() {
    let mut bars = master_bars(2);
    bars[0].is_anacrusis = true;
    bars[0].time_signature = TimeSignature { numerator: 4, denominator: 4 };
    let beats = |count| (0..count).map(|f| beat(Duration::Quarter, vec![note(1, f)])).collect();
    let score = Score { tempo: 120, master_bars: bars, tracks: vec![guitar(0, vec![bar(0, beats(1)), bar(1, beats(4))])], ..Score::default() };
    let ranges: Vec<_> = sequence(&score).bar_tick_ranges.iter().map(|r| (r.start_tick, r.end_tick)).collect();
    assert_eq!(ranges, [(0, 960), (960, 4800)]);
}

#[test]
fn tick_for_position_and_bar_ranges_follow_the_played_order() {
    let mut bars = vec![
        MasterBar { is_repeat_start: true, ..MasterBar::default() },
        MasterBar { index: 1, repeat_count: 2, ..MasterBar::default() },
        MasterBar { index: 2, time_signature: TimeSignature { numerator: 3, denominator: 4 }, ..MasterBar::default() },
    ];
    bars[0].index = 0;
    let track = guitar(
        0,
        vec![
            bar(0, vec![beat(Duration::Quarter, vec![note(1, 0)]), beat(Duration::Quarter, vec![note(1, 2)]), rest(Duration::Half)]),
            bar(1, vec![beat(Duration::Whole, vec![note(1, 3)])]),
            bar(2, vec![Beat { is_dotted: true, ..beat(Duration::Half, vec![note(1, 5)]) }]),
        ],
    );
    let seq = sequence(&Score { tempo: 120, master_bars: bars, tracks: vec![track], ..Score::default() });

    assert_eq!(seq.tick_for_position(0, 0), 0);
    assert_eq!(seq.tick_for_position(0, 1), 960);
    assert_eq!(seq.tick_for_position(0, 2), 1920);
    assert_eq!(seq.tick_for_position(1, 0), 3840);
    // Bars 0, 1, 0, 1 play first, so bar 2 starts at 4 * 3840.
    assert_eq!(seq.tick_for_position(2, 0), 15360);
    // A beat that does not exist falls back to the bar's last marker (of its last pass), and a bar that does not play to 0.
    assert_eq!(seq.tick_for_position(0, 9), 7680 + 1920);
    assert_eq!(seq.tick_for_position(7, 0), 0);

    assert_eq!(seq.tick_range_for_bars(0, 1), Some((0, 7680)));
    assert_eq!(seq.tick_range_for_bars(1, 1), Some((3840, 7680)));
    assert_eq!(seq.tick_range_for_bars(0, 2), Some((0, 18240)));
    assert_eq!(seq.tick_range_for_bars(2, 0), Some((0, 18240)));
    assert_eq!(seq.tick_range_for_bars(5, 6), None);
}

#[test]
fn track_mix_state_computes_effective_gain_and_audibility() {
    let default_mix = TrackMixState::default();
    assert_eq!(default_mix.effective_gain(0), 1.0);
    assert!(default_mix.is_audible(0));

    let muted =
        TrackMixState { muted_tracks: [1].into(), track_volumes: [(0, 1.25), (1, 1.0), (2, 2.5), (3, -0.5)].into(), ..TrackMixState::default() };
    assert_eq!(muted.effective_gain(0), 1.25);
    assert_eq!(muted.effective_gain(1), 0.0);
    assert!(!muted.is_audible(1));
    assert_eq!(muted.effective_gain(2), 1.5);
    assert_eq!(muted.effective_gain(3), 0.0);
    assert!(!muted.is_audible(3));

    let solo = TrackMixState {
        muted_tracks: [2].into(),
        solo_tracks: [1, 2].into(),
        track_volumes: [(1, 0.8), (2, 1.0)].into(),
        ..TrackMixState::default()
    };
    assert_eq!(solo.effective_gain(0), 0.0);
    assert_eq!(solo.effective_gain(1), 0.8);
    assert_eq!(solo.effective_gain(2), 0.0);
}

#[test]
fn speed_trainer_steps_up_to_the_end_scale_only_when_enabled() {
    let off = SpeedTrainerConfig::default();
    assert_eq!(off.next_scale(0.7), 0.7);
    let on = SpeedTrainerConfig { enabled: true, ..off };
    assert!((on.next_scale(0.7) - 0.75).abs() < 1e-6);
    assert_eq!(on.next_scale(0.98), 1.0);
}

#[test]
fn playback_time_formats_and_converts_ticks_to_milliseconds() {
    assert_eq!(format_playback_time(-5), "00:00");
    assert_eq!(format_playback_time(61_999), "01:01");
    assert_eq!(format_playback_time(6_000_000), "100:00");
    // A quarter note at 120 BPM lasts 500 ms; half speed doubles it; ticks below zero and a zero scale are clamped.
    assert_eq!(ticks_to_ms(960, 120, PPQ, 1.0), 500);
    assert_eq!(ticks_to_ms(960, 120, PPQ, 0.5), 1000);
    assert_eq!(ticks_to_ms(-1, 120, PPQ, 1.0), 0);
    assert_eq!(ticks_to_ms(960, 120, PPQ, 0.0), ticks_to_ms(960, 120, PPQ, 0.01));
}

#[test]
fn notes_at_a_tick_follow_the_rhythm_of_each_track_and_voice() {
    let quarters = |frets: [i32; 4]| frets.map(|f| beat(Duration::Quarter, vec![note(1, f)])).to_vec();
    let mut first = guitar(0, vec![bar(0, quarters([1, 2, 3, 4]))]);
    first.bars[0].voices.push(guitarcraft_model::Voice { beats: vec![rest(Duration::Half), beat(Duration::Half, vec![note(6, 9)])] });
    let second = guitar(1, vec![bar(0, vec![beat(Duration::Half, vec![note(2, 7)]), rest(Duration::Half)])]);
    let score = Score { master_bars: master_bars(1), tracks: vec![first, second], ..Score::default() };
    let seq = sequence(&score);
    let at = |track: usize, quarter: i64| -> Vec<(i32, i32)> {
        notes_at(&score, &seq.bar_tick_ranges, track, quarter * i64::from(PPQ) + 1).iter().map(|n| (n.string, n.fret)).collect()
    };
    assert_eq!(at(0, 1), [(1, 2)]);
    assert_eq!(at(0, 3), [(1, 4), (6, 9)], "both voices");
    let beat = |track, quarter: i64| beat_at(&score, &seq.bar_tick_ranges, track, quarter * i64::from(PPQ) + 1);
    assert_eq!((beat(0, 1), beat(1, 1), beat(1, 2)), (Some((0, 1)), Some((0, 0)), Some((0, 1))), "each track counts its own beats");
    assert_eq!(beat(0, 9), Some((0, 3)), "past the end: the last beat");
    assert_eq!((beat_offset(&score, 0, 0, 1), beat_offset(&score, 1, 0, 1)), (i64::from(PPQ), 2 * i64::from(PPQ)));
    assert_eq!(at(1, 1), [(2, 7)], "the second quarter of the first track is still the first beat here");
    assert!(at(1, 2).is_empty(), "a rest");
    assert!(at(0, 4).is_empty() && at(5, 0).is_empty(), "past the end, or no such track");
}
