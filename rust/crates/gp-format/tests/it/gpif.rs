use std::path::Path;

use guitarcraft_gp_format::{Error, read_gp, read_gpif, read_gpif_counted, read_gpx, write_gp, write_gpif};
use guitarcraft_model::{
    Bar, BarDirection, BarlineStyle, Beat, BeatAutomation, BendPoint, Duration, ForcedAccidental, GraceNote, LeftHandFinger, LyricLine, MasterBar,
    MidiChannel, Note, NoteEffects, RightHandFinger, Score, SlideType, Track, TrackFx, TripletFeel, Voice, dump_score,
};
use guitarcraft_testkit::{bcfs, bcfz, fixtures, gpx_fixtures};

fn solo() -> Score {
    read_gpx(&gpx_fixtures()[0].bytes).unwrap()
}

#[test]
fn every_gpx_fixture_reads_like_the_kotlin_app() {
    let dumps = Path::new(env!("CARGO_MANIFEST_DIR")).join("../../../fixtures/dumps");
    for f in gpx_fixtures() {
        let score = read_gpx(&f.bytes).unwrap_or_else(|e| panic!("{}: {e}", f.name));
        let dump = std::fs::read_to_string(dumps.join(format!("{}.json", f.name))).unwrap();
        // Not assert_eq!: a failure would print both scores.
        assert!(dump_score(&score).unwrap() == dump, "{} reads differently from the Kotlin app", f.name);
        assert!(read_gp(&write_gp(&score).unwrap()).unwrap() == score, "{} changes when saved as .gp", f.name);
    }
}

#[test]
fn binary_scores_keep_their_notes_when_saved_as_gp() {
    let beats = |score: &Score| -> Vec<Beat> {
        let bars = score.tracks.iter().flat_map(|track| &track.bars);
        bars.flat_map(|bar| &bar.voices).flat_map(|voice| voice.beats.clone()).collect()
    };
    for f in fixtures() {
        let saved = read_gp(&write_gp(&f.score).unwrap()).unwrap();
        let (before, after) = (beats(&f.score), beats(&saved));
        assert_eq!(before.len(), after.len(), "{}", f.name);
        for (before, after) in before.iter().zip(&after) {
            assert_eq!((before.duration, before.tuplet, &before.chord_name), (after.duration, after.tuplet, &after.chord_name), "{}", f.name);
            let notes = |beat: &Beat| -> Vec<_> { beat.notes.iter().map(|n| (n.string, n.fret, n.is_tied, n.effects.harmonic)).collect() };
            assert_eq!(notes(before), notes(after), "{}", f.name);
        }
        let tunings = |score: &Score| -> Vec<_> {
            score.tracks.iter().map(|t| (t.strings.clone(), t.capo, t.is_percussion, t.channel, t.effect_channel)).collect()
        };
        assert_eq!(tunings(&f.score), tunings(&saved), "{}", f.name);
        let programs =
            |score: &Score| -> Vec<_> { score.tracks.iter().enumerate().map(|(i, t)| score.midi_channel_of(t, i).map(|c| c.instrument)).collect() };
        assert_eq!(programs(&f.score), programs(&saved), "{}", f.name);
    }
}

/// What the fixtures do not have.
#[test]
fn gp_round_trip_keeps_the_rest_of_the_model() {
    let mut score = solo();
    score.title = "\"Rock\" & <roll>".into();
    score.master_bars[0].is_anacrusis = true;
    score.master_bars[1] = MasterBar {
        is_free_time: true,
        barline: BarlineStyle::Dashed,
        width_scale: 1.5,
        triplet_feel: TripletFeel::Sixteenth,
        directions: [BarDirection::Segno, BarDirection::ToCoda, BarDirection::DsAlFine].into(),
        ..score.master_bars[1].clone()
    };
    score.master_bars[2].barline = BarlineStyle::Final;
    let track = &mut score.tracks[0];
    track.fx = TrackFx { low_db: -3.5, mid_db: 2.0, high_db: 12.0, drive: 0.4, reverb: 0.25 };
    track.grand_staff = true;
    track.strings = vec![69, 64, 60, 67, 45, 40];
    let voice = track.bars[0].voices[0].clone();
    track.bars[0].voices = vec![voice; 4];
    let beat = &mut track.bars[0].voices[1].beats[0];
    beat.is_double_dotted = true;
    beat.is_dotted = false;
    beat.text = Some("a < b".into());
    beat.chord_name = Some("C\"/G".into());
    beat.automation = Some(BeatAutomation { tempo_bpm: Some(90), volume: Some(80), balance: Some(10) });
    beat.effects.tremolo_bar =
        [(0, 0), (10, -4), (20, 2), (30, -1), (60, 0)].map(|(position, value)| BendPoint { position, value, vibrato: position == 20 }).into();
    let note = &mut beat.notes[0];
    note.forced_accidental = ForcedAccidental::Flat;
    note.effects.right_finger = Some(RightHandFinger::A);
    note.effects.tremolo_picking = Some(Duration::ThirtySecond);
    note.effects.slide_types = [SlideType::OutUp, SlideType::InBelow].into();
    note.effects.bend_points = [(0, 0), (25, 4), (75, 4), (100, 2)].map(|(position, value)| BendPoint { position, value, vibrato: false }).into();

    let saved = read_gp(&write_gp(&score).unwrap()).unwrap();
    assert_eq!(saved.master_bars, score.master_bars);
    assert_eq!(saved.tracks[0].bars[0], score.tracks[0].bars[0]);
    assert!(saved == score);
}

/// The Kotlin app reads a bar's targets before its jumps and keeps that order, which the exports show.
#[test]
fn directions_come_back_targets_first_in_file_order() {
    let mut score = solo();
    score.master_bars[0].directions = vec![BarDirection::Dc, BarDirection::Fine, BarDirection::Segno];
    let saved = read_gp(&write_gp(&score).unwrap()).unwrap();
    assert_eq!(saved.master_bars[0].directions, [BarDirection::Fine, BarDirection::Segno, BarDirection::Dc]);
}

#[test]
fn both_jump_spellings_and_chord_working_sets_are_read() {
    let jumps = vec![BarDirection::DcAlCoda, BarDirection::Ds, BarDirection::DsAlCoda, BarDirection::DsAlFine];
    let chord = Beat { chord_name: Some("Em".into()), ..beat(Note::default()) };
    let bars = vec![Bar { master_bar_index: 0, voices: vec![Voice { beats: vec![chord] }] }];
    let mut score = one_track(Track { strings: vec![64, 59], bars, ..Track::default() }, 1);
    score.master_bars[0].directions = jumps.clone();
    let gpif = write_gpif(&score);
    // Guitar Pro 8 prints nothing for "DalSegno", which older GuitarCraft files have.
    assert!(!gpif.contains("DalSegno"));
    for (set, jump) in
        [("DiagramWorkingSet", "DaSegno"), ("ChordCollection", "DalSegno"), ("ChordWorkingSet", "DaSegno"), ("DiagramCollection", "DaSegno")]
    {
        let read = read_gpif(gpif.replace("DiagramCollection", set).replace("DaSegno", jump).as_bytes()).unwrap();
        assert_eq!(read.master_bars[0].directions, jumps);
        assert_eq!(read.tracks[0].bars[0].voices[0].beats[0].chord_name.as_deref(), Some("Em"), "{set}");
    }
}

/// Pitches of one bar of quarter notes, a trailing `~` for a tie, as a track without strings.
fn read_pitches(instrument: &str, beats: &[&str]) -> Score {
    read_pitches_counted(instrument, beats).0
}

fn read_pitches_counted(instrument: &str, beats: &[&str]) -> (Score, usize) {
    let mut notes = String::new();
    let mut beat_list = String::new();
    let mut id = 0;
    for (i, beat) in beats.iter().enumerate() {
        let mut ids = Vec::new();
        for token in beat.split_whitespace() {
            let pitch: i32 = token.trim_end_matches('~').parse().unwrap();
            notes += &format!(
                "<Note id='{id}'><Tie origin='false' destination='{}'/><Properties><Property name='Tone'><Step>{}</Step></Property>
                 <Property name='Octave'><Number>{}</Number></Property></Properties></Note>",
                token.ends_with('~'),
                pitch % 12,
                pitch / 12
            );
            ids.push(id.to_string());
            id += 1;
        }
        beat_list += &format!("<Beat id='{i}'><Notes>{}</Notes></Beat>", ids.join(" "));
    }
    let ids: Vec<_> = (0..beats.len()).map(|i| i.to_string()).collect();
    let body = format!(
        "<MasterBars><MasterBar><Time>4/4</Time><Bars>0</Bars></MasterBar></MasterBars><Bars><Bar id='0'><Voices>0</Voices></Bar></Bars>
         <Voices><Voice id='0'><Beats>{}</Beats></Voice></Voices><Beats>{beat_list}</Beats><Notes>{notes}</Notes>",
        ids.join(" ")
    );
    read_gpif_counted(&gpif(&format!("<Track id='0'><Name>Solo</Name><Instrument ref='{instrument}'/></Track>"), &body)).unwrap()
}

fn sounding(score: &Score) -> Vec<Vec<i32>> {
    let track = &score.tracks[0];
    let pitch = |note: &Note| track.strings[usize::try_from(note.string - 1).unwrap()] + track.capo + note.fret;
    track.bars[0].voices[0].beats.iter().map(|beat| beat.notes.iter().map(pitch).collect()).collect()
}

#[test]
fn notes_without_a_string_keep_their_pitch() {
    let flute = read_pitches("flt-c", &["64", "79 67 72", "62", "64 62~"]);
    assert_eq!(flute.tracks[0].strings, [64, 59, 55, 50, 45, 40]);
    assert_eq!(sounding(&flute), [vec![64], vec![79, 67, 72], vec![62], vec![64, 62]]);
    // Eight notes from the lowest key of a piano up need more strings.
    let piano = read_pitches("a-piano-gs", &["21 28 36 48 60 64 67 108", "60 60"]);
    assert_eq!(sounding(&piano), [vec![21, 28, 36, 48, 60, 64, 67, 108], vec![60, 60]]);
    for score in [flute, piano] {
        for beat in &score.tracks[0].bars[0].voices[0].beats {
            let strings: std::collections::BTreeSet<_> = beat.notes.iter().map(|note| note.string).collect();
            assert_eq!(strings.len(), beat.notes.len(), "one note a string");
            assert!(beat.notes.iter().all(|note| (0..=24).contains(&note.fret)));
        }
        assert!(read_gp(&write_gp(&score).unwrap()).unwrap() == score);
    }
    // A tie goes on only on its string, though another has a lower fret.
    let tied = read_pitches("flt-c", &["65 60", "60~"]);
    let strings: Vec<_> = tied.tracks[0].bars[0].voices[0].beats.iter().map(|beat| beat.notes[beat.notes.len() - 1].string).collect();
    assert_eq!(strings, [2, 2]);
    let tied = read_pitches("flt-c", &["67 65", "65~"]);
    assert_eq!(tied.tracks[0].bars[0].voices[0].beats[1].notes[0].string, 2);
    // No key of the widest tuning: left out, not another pitch.
    let low = read_pitches("a-piano-gs", &["5 60", "5"]);
    assert_eq!(sounding(&low), [vec![60], vec![]]);
    assert!(low.tracks[0].bars[0].voices[0].beats[1].is_rest);
}

#[test]
fn notes_that_are_left_out_are_counted() {
    assert_eq!(read_pitches_counted("flt-c", &["64", "79 67 72"]).1, 0);
    // Too low for any tuning, and more notes in a beat than there are strings that reach the key (four).
    assert_eq!(read_pitches_counted("a-piano-gs", &["5 60", "5"]).1, 2);
    assert_eq!(read_pitches_counted("a-piano-gs", &["60 60 60 60 60 60 60 60 60 60 60 60"]).1, 12 - 4);
    // A fifth voice, and a grace note that another one follows before their note.
    let body =
        "<MasterBars><MasterBar><Time>4/4</Time><Bars>0</Bars></MasterBar></MasterBars><Bars><Bar id='0'><Voices>0 0 0 0 0</Voices></Bar></Bars>
         <Voices><Voice id='0'><Beats>1 1 0</Beats></Voice></Voices>
         <Beats><Beat id='0'><Notes>0</Notes></Beat><Beat id='1'><GraceNotes>BeforeBeat</GraceNotes><Notes>0</Notes></Beat></Beats>
         <Notes><Note id='0'/></Notes>";
    let (score, left_out) = read_gpif_counted(&gpif("<Track id='0'><Name>Solo</Name></Track>", body)).unwrap();
    assert_eq!(score.tracks[0].bars[0].voices.len(), 4);
    // One grace note in each of the four voices; the fifth has a note and two grace notes.
    assert_eq!(left_out, 4 + 3);
}

fn bent(points: &[(i32, i32)]) -> Score {
    let mut note = Note { string: 1, fret: 5, ..Note::default() };
    note.effects.bend_points = points.iter().map(|&(position, value)| BendPoint { position, value, vibrato: false }).collect();
    let bars = vec![Bar { master_bar_index: 0, voices: vec![Voice { beats: vec![beat(note)] }] }];
    one_track(Track { strings: vec![64], bars, ..Track::default() }, 1)
}

fn bend_of(gpif: &str) -> Vec<(i32, i32)> {
    let score = read_gpif(gpif.as_bytes()).unwrap();
    score.tracks[0].bars[0].voices[0].beats[0].notes[0].effects.bend_points.iter().map(|p| (p.position, p.value)).collect()
}

/// Offsets of the format go to 100. Ours go to 60 unless one is larger, and come back from `GcBendPoints` as they were.
#[test]
fn bends_are_written_on_the_scale_of_the_format() {
    let check = |points: &[(i32, i32)], written: &[(&str, i32)]| {
        let gpif = write_gpif(&bent(points));
        assert_eq!(bend_of(&gpif), points);
        for (name, value) in written {
            assert!(gpif.contains(&format!("\"Bend{name}\"><Float>{value}.0<")), "{name} of {points:?}");
        }
        gpif
    };
    // Up to a full tone and held, as GP5 files have it.
    let held = check(&[(0, 0), (30, 100), (60, 100)], &[("OriginOffset", 0), ("DestinationOffset", 50), ("DestinationValue", 100)]);
    assert!(!held.contains("BendMiddle"));
    let release = [("MiddleOffset1", 25), ("MiddleOffset2", 50), ("MiddleValue", 100), ("DestinationOffset", 75), ("DestinationValue", 0)];
    check(&[(0, 0), (15, 100), (30, 100), (45, 0), (60, 0)], &release);
    check(&[(0, 0), (40, 100), (100, 0)], &[("MiddleOffset1", 40)]);
    check(&[(0, 50), (5, 0), (10, 100), (15, 0), (20, 100), (90, 25)], &[]);
    check(&[(i32::MIN, 1), (i32::MIN, 1)], &[]);
}

#[test]
fn bends_of_other_programs_and_of_older_guitarcraft_files() {
    let gpif = write_gpif(&bent(&[(0, 0), (100, 0)]));
    let (before, rest) = gpif.split_once("<Property name=\"BendOriginOffset").unwrap();
    let after = &rest[rest.find("</Properties>").unwrap()..];
    let read = |numbers: &[(&str, &str)]| {
        let bend: String = numbers.iter().map(|(name, value)| format!("<Property name=\"Bend{name}\"><Float>{value}</Float></Property>")).collect();
        bend_of(&[before, &bend, after].concat())
    };
    let up = [("OriginValue", "0"), ("MiddleOffset1", "12"), ("MiddleOffset2", "12"), ("DestinationValue", "100")];
    let with = |more: &[(&'static str, &'static str)]| read(&[&up[..], more].concat());
    // Held to the end of the note, which also tells that the offsets go to 100.
    assert_eq!(with(&[("DestinationOffset", "25")]), [(0, 0), (25, 100), (100, 100)]);
    assert_eq!(with(&[("MiddleValue", "50"), ("DestinationOffset", "25")]), [(0, 0), (12, 50), (25, 100), (100, 100)]);
    // The middle of a short bend lies past its end: not a point of the curve.
    assert_eq!(with(&[("MiddleValue", "50"), ("DestinationOffset", "8")]), [(0, 0), (8, 100), (100, 100)]);
    assert_eq!(read(&[("OriginValue", "100"), ("DestinationValue", "0"), ("DestinationOffset", "99")]), [(0, 100), (99, 0)]);
    assert_eq!(read(&[]), []);
    // Written by GuitarCraft before `GcBendPoints`: the points of a GP5 file, 0 to 60.
    let old = [("OriginOffset", "0.0"), ("OriginValue", "0.0"), ("DestinationOffset", "60.0"), ("DestinationValue", "100.0")];
    assert_eq!(read(&old), [(0, 0), (60, 100)]);
}

#[test]
fn syllables_of_the_beats_win_over_the_text_of_the_track() {
    let line = |start_bar, text: &str| LyricLine { start_bar, text: text.into() };
    let bar = |master_bar_index| Bar { master_bar_index, voices: vec![Voice { beats: vec![beat(Note::default()); 2] }] };
    let lyrics = vec![line(1, "one  two"), line(0, " o  ver")];
    let track = Track { strings: vec![64], bars: (0..3).map(bar).collect(), lyrics: lyrics.clone(), ..Track::default() };
    let gpif = write_gpif(&one_track(track, 3));
    let read = |gpif: &str| read_gpif(gpif.as_bytes()).unwrap().tracks[0].lyrics.clone();
    assert_eq!(read(&gpif), lyrics);
    assert_eq!(read(&gpif.replace("one  two", "one two")), lyrics);
    let (before, rest) = gpif.split_once("<Lyrics dispatched").unwrap();
    assert_eq!(read(&[before, rest.split_once("</Lyrics>").unwrap().1].concat()), lyrics);
}

/// The Kotlin test looks at the XML.
#[test]
fn a_grand_staff_has_a_bar_for_each_staff_and_comes_back_as_one_track() {
    let chord = |notes: &[(i32, i32)]| Beat {
        is_rest: notes.is_empty(),
        notes: notes.iter().map(|&(string, fret)| Note { string, fret, ..Note::default() }).collect(),
        ..Beat::default()
    };
    // Open strings with the capo: 78, 66, 54, 42.
    let tempo = BeatAutomation { tempo_bpm: Some(90), ..BeatAutomation::default() };
    let both = Beat { text: Some("both".into()), chord_name: Some("Em".into()), automation: Some(tempo), ..chord(&[(4, 0), (1, 1), (3, 2)]) };
    let mut hammer = chord(&[(3, 5)]);
    hammer.notes[0].effects.hammer_on_pull_off = true;
    hammer.notes[0].effects.grace_note = Some(GraceNote { fret: 4, ..GraceNote::default() });
    let mut tied = chord(&[(3, 7), (1, 0)]);
    tied.notes[1].is_tied = true;
    let crossing = Voice { beats: vec![both, hammer, tied, chord(&[])] };
    let low = Voice { beats: vec![chord(&[(4, 3)]), Beat { text: Some("low".into()), ..chord(&[(4, 3)]) }] };
    let high = Voice { beats: vec![chord(&[(2, 0)])] };
    let bar = |master_bar_index, voices: &[&Voice]| Bar { master_bar_index, voices: voices.iter().map(|voice| (*voice).clone()).collect() };
    let lyrics = vec![LyricLine { start_bar: 0, text: "one two three four".into() }];
    let piano = Track {
        strings: vec![76, 64, 52, 40],
        capo: 2,
        grand_staff: true,
        lyrics,
        bars: vec![bar(0, &[&crossing, &low, &high]), bar(1, &[&low]), bar(2, &[&Voice { beats: vec![chord(&[])] }]), bar(3, &[])],
        ..Track::default()
    };
    let mut score = one_track(piano, 4);
    for (at, strings) in [(0, vec![64, 59, 55]), (2, vec![43, 38, 33, 28])] {
        score.tracks.insert(at, Track { strings, bars: (0..4).map(|i| bar(i, &[&high])).collect(), ..Track::default() });
        score.midi_channels.push(score.midi_channels[0]);
    }
    for (index, track) in (0..).zip(&mut score.tracks) {
        track.index = index;
    }
    let gpif = write_gpif(&score);
    assert!(read_gpif(gpif.as_bytes()).unwrap() == score);

    // What Guitar Pro saves has none of our elements: the voices of both staves.
    let mut foreign = String::new();
    for line in gpif.lines().filter(|line| !line.contains("\"GraceNote\"")) {
        foreign += line.split("<Gc").next().unwrap();
        foreign += if line.contains("<GcVoices>") { "</Bar>" } else { "" };
    }
    let read = read_gpif(foreign.as_bytes()).unwrap().tracks;
    assert_eq!(read.iter().map(|track| track.grand_staff).collect::<Vec<_>>(), [false, true, false]);
    let sounding = |track: &Track| {
        let notes = track.bars[0].voices.iter().flat_map(|voice| &voice.beats).flat_map(|beat| &beat.notes);
        let mut pitches: Vec<_> = notes.map(|n| track.strings[usize::try_from(n.string - 1).unwrap()] + track.capo + n.fret).collect();
        pitches.sort_unstable();
        pitches
    };
    assert_eq!(sounding(&read[1]), sounding(&score.tracks[1]));
    assert!(read[2].bars == score.tracks[2].bars);
}

/// As GuitarCraft saved a grand staff before it had two bars.
#[test]
fn a_grand_staff_of_an_older_file_has_one_bar() {
    let tuning = "<Properties><Property name='Tuning'><Pitches>40 64</Pitches></Property></Properties>";
    let tracks =
        format!("<Track id='0'><Instrument ref='e-gtr6'/>{tuning}<GcGrandStaff/></Track><Track id='1'><Instrument ref='s-gtr6'/>{tuning}</Track>");
    let body = "<MasterBars><MasterBar><Time>4/4</Time><Bars>0 1</Bars></MasterBar></MasterBars>
        <Bars><Bar id='0'><Voices>0</Voices></Bar><Bar id='1'><Voices>-1</Voices></Bar></Bars>
        <Voices><Voice id='0'><Beats>0</Beats></Voice></Voices><Beats><Beat id='0'><Notes>0</Notes></Beat></Beats>
        <Notes><Note id='0'><Properties><Property name='String'><String>0</String></Property>
          <Property name='Fret'><Fret>3</Fret></Property></Properties></Note></Notes>";
    let score = read_gpif(&gpif(&tracks, body)).unwrap();
    let [piano, guitar] = &score.tracks[..] else { panic!("two tracks") };
    assert!(piano.grand_staff && !guitar.grand_staff && guitar.bars[0].voices.is_empty());
    let [voice] = &piano.bars[0].voices[..] else { panic!("one voice") };
    assert_eq!((voice.beats[0].notes[0].string, voice.beats[0].notes[0].fret), (2, 3));
}

/// Our score marks a dynamic where it changes, from f on. The Kotlin test looks at the bytes.
#[test]
fn a_stylesheet_shows_dynamics_where_our_score_does() {
    let has_stylesheet = |dynamics: &[i32]| {
        let rest = Beat { is_rest: true, dynamic: 31, ..Beat::default() };
        let beats = dynamics.iter().map(|&dynamic| Beat { dynamic, ..beat(Note::default()) }).chain([rest]).collect();
        let bars = vec![Bar { master_bar_index: 0, voices: vec![Voice { beats }] }];
        let gp = write_gp(&one_track(Track { strings: vec![64], bars, ..Track::default() }, 1)).unwrap();
        gp.windows(24).any(|name| name == b"Content/BinaryStylesheet")
    };
    assert!(!has_stylesheet(&[95, 95]));
    assert!(has_stylesheet(&[95, 47]));
}

fn one_track(track: Track, master_bars: i32) -> Score {
    Score {
        tempo: 120,
        master_bars: (0..master_bars).map(|index| MasterBar { index, ..MasterBar::default() }).collect(),
        tracks: vec![track],
        midi_channels: vec![MidiChannel { instrument: 0, volume: 100, balance: 64, chorus: 0, reverb: 0, phaser: 0, tremolo: 0 }],
        ..Score::default()
    }
}

fn beat(note: Note) -> Beat {
    Beat { notes: vec![note], ..Beat::default() }
}

#[test]
fn every_drum_key_and_string_comes_back() {
    for strings in [vec![], vec![64, 59, 55, 50, 45, 40]] {
        let beats = (0..128).map(|key| beat(Note { string: key % 6 + 1, fret: key, ..Note::default() })).collect();
        let score = one_track(
            Track {
                name: "Kit ]]> & co".into(),
                is_percussion: true,
                strings,
                capo: 1,
                fret_count: 12,
                channel: 10,
                effect_channel: 10,
                bars: vec![Bar { master_bar_index: 0, voices: vec![Voice { beats }] }],
                ..Track::default()
            },
            1,
        );
        assert!(read_gp(&write_gp(&score).unwrap()).unwrap() == score);
    }
}

/// The track form Guitar Pro 8 opens. The Kotlin test looks at more of it; both apps write the same XML.
#[test]
fn drum_tracks_have_no_tuning_and_their_notes_an_element() {
    let gpif = write_gpif(&gpx_fixtures()[1].score);
    let tracks: Vec<_> = gpif.split("<Track id=").skip(1).collect();
    for track in &tracks {
        let drums = track.contains("ref=\"drmkt\"");
        assert_eq!(drums, track.contains("<TranspositionPitch>0<"));
        assert_ne!(drums, track.contains("<TranspositionPitch>-12<") && track.contains("\"Tuning\""));
    }
    assert_eq!(tracks.iter().filter(|track| track.contains("drmkt")).count(), 1);
    assert_eq!(gpif.matches("<Bar id=").count(), gpif.matches("<Clef>").count());
    for note in gpif.split("<Note id=").skip(1) {
        assert_ne!(note.contains("\"Fret\""), note.contains("\"Element\"") && note.contains("\"Variation\""));
    }
}

#[test]
fn ties_and_hammer_ons_name_both_notes() {
    let note = |string, fret| Note { string, fret, ..Note::default() };
    let hammer = Note { effects: NoteEffects { hammer_on_pull_off: true, ..NoteEffects::default() }, ..note(1, 5) };
    let tied = Note { is_tied: true, ..note(1, 7) };
    let bar = |index, notes: [Note; 2]| Bar { master_bar_index: index, voices: vec![Voice { beats: notes.map(beat).into() }] };
    let bars = vec![bar(0, [hammer, note(2, 3)]), bar(1, [note(1, 7), tied])];
    let score = one_track(Track { strings: vec![64, 59], bars, ..Track::default() }, 2);
    let gpif = write_gpif(&score);
    let marks: Vec<_> = gpif
        .split("<Note id=")
        .skip(1)
        .map(|note| ["HopoOrigin", "HopoDestination", "origin=\"true\"", "destination=\"true\""].map(|mark| note.contains(mark)))
        .collect();
    assert_eq!(marks, [[true, false, false, false], [false; 4], [false, true, true, false], [false, false, false, true]]);
    assert!(read_gpif(gpif.as_bytes()).unwrap() == score);
}

#[test]
fn grace_notes_are_also_a_beat_before_their_own() {
    let grace_note = Some(GraceNote { fret: 3, duration: Duration::ThirtySecond, on_beat: true, is_slide: true, is_hopo: false });
    let effects = NoteEffects { grace_note, left_finger: Some(LeftHandFinger::Pinky), ..NoteEffects::default() };
    let tempo = BeatAutomation { tempo_bpm: Some(90), ..BeatAutomation::default() };
    let beats =
        vec![beat(Note { string: 2, fret: 5, effects, ..Note::default() }), Beat { is_rest: true, automation: Some(tempo), ..Beat::default() }];
    let bars = vec![Bar { master_bar_index: 0, voices: vec![Voice { beats }] }];
    let score = one_track(Track { strings: vec![64, 59], bars, ..Track::default() }, 1);
    let gpif = write_gpif(&score);
    assert_eq!((gpif.matches("<Beat id=").count(), gpif.matches("<GraceNotes>OnBeat</GraceNotes>").count()), (3, 1));
    assert!(gpif.contains("<LeftFingering>C</LeftFingering>"));
    assert!(read_gpif(gpif.as_bytes()).unwrap() == score);
}

/// Other programs' files have only the grace beats.
#[test]
fn grace_beats_of_other_files_are_read_as_grace_notes() {
    let beat = |id: i32, notes: &str, grace: &str| format!("<Beat id='{id}'>{grace}<Rhythm ref='0'/><Notes>{notes}</Notes></Beat>");
    let note = |id: i32, string: i32, fret: i32| {
        format!(
            "<Note id='{id}'><Properties><Property name='String'><String>{string}</String></Property>
             <Property name='Fret'><Fret>{fret}</Fret></Property><Property name='HopoDestination'><Enable/></Property></Properties></Note>"
        )
    };
    let before = "<GraceNotes>BeforeBeat</GraceNotes>";
    let beats = [
        beat(0, "0", before),
        beat(1, "1", before),
        beat(2, "2 3", ""),
        beat(3, "0", "<GraceNotes>OnBeat</GraceNotes>"),
        beat(4, "2", ""),
        beat(5, "1", before),
    ];
    let body = format!(
        "<MasterBars><MasterBar><Time>4/4</Time><Bars>0</Bars></MasterBar></MasterBars>
         <Bars><Bar id='0'><Voices>0</Voices></Bar></Bars><Voices><Voice id='0'><Beats>0 1 2 3 4 5</Beats></Voice></Voices>
         <Beats>{}</Beats><Notes>{}{}{}{}</Notes>",
        beats.concat(),
        note(0, 0, 1),
        note(1, 0, 2),
        note(2, 1, 7),
        note(3, 0, 8)
    );
    let track = "<Track id='0'><Properties><Property name='Tuning'><Pitches>59 64</Pitches></Property></Properties></Track>";
    let score = read_gpif(&gpif(track, &body)).unwrap();
    let beats = &score.tracks[0].bars[0].voices[0].beats;
    let graces: Vec<Vec<_>> = beats
        .iter()
        .map(|beat| beat.notes.iter().map(|note| note.effects.grace_note.as_ref().map(|g| (g.fret, g.duration, g.on_beat))).collect())
        .collect();
    // The last one before the beat, on the note of its string; else on the first note. One at the end is dropped.
    assert_eq!(graces, [vec![None, Some((2, Duration::Half, false))], vec![Some((1, Duration::Half, true))]]);
    assert_eq!(beats[1].automation.and_then(|a| a.tempo_bpm), Some(100), "positions count only real beats");
    assert!(beats.iter().flat_map(|beat| &beat.notes).all(|note| !note.effects.hammer_on_pull_off), "a destination is not a hammer-on");
}

/// As GuitarCraft wrote `.gp` files up to 2.4.0-alpha.2.
#[test]
fn files_from_older_versions_still_open() {
    let track = |id: i32, kind: &str, channel: i32| {
        format!(
            "<Track id=\"{id}\"><Name>T{id}</Name><Color>1 2 3</Color>
              <InstrumentSet><Type>{kind}</Type></InstrumentSet>
              <GeneralMidi><PrimaryChannel>{channel}</PrimaryChannel><Program>29</Program></GeneralMidi>
              <MidiConnection><PrimaryChannel>{channel}</PrimaryChannel></MidiConnection>
              <Staves><Staff><Properties>
                <Property name=\"Tuning\"><Pitches>40 45 50 55 59 64</Pitches></Property>
                <Property name=\"CapoFret\"><Fret>0</Fret></Property>
                <Property name=\"FretCount\"><Number>24</Number></Property>
              </Properties></Staff></Staves></Track>"
        )
    };
    let note = |id: i32, string: i32, fret: i32| {
        format!(
            "<Note id=\"{id}\"><Properties>
              <Property name=\"String\"><String>{string}</String></Property>
              <Property name=\"Fret\"><Fret>{fret}</Fret></Property>
            </Properties><Tie destination=\"true\" /></Note>"
        )
    };
    let body = format!(
        "<MasterBars><MasterBar><Time>4/4</Time><Bars>0 1</Bars></MasterBar></MasterBars>
         <Bars><Bar id='0'><Voices>0 -1 -1 -1</Voices></Bar><Bar id='1'><Voices>1 -1 -1 -1</Voices></Bar></Bars>
         <Voices><Voice id='0'><Beats>0</Beats></Voice><Voice id='1'><Beats>1</Beats></Voice></Voices>
         <Beats><Beat id='0'><Notes>0</Notes></Beat><Beat id='1'><Notes>1 2</Notes></Beat></Beats>
         <Notes>{}{}{}</Notes>",
        note(0, 5, 7),
        note(1, 0, 36),
        note(2, 3, 38)
    );
    let score = read_gpif(&gpif(&(track(0, "electricGuitar", 1) + &track(1, "drumKit", 10)), &body)).unwrap();
    let tracks: Vec<_> = score.tracks.iter().map(|t| (t.channel, t.effect_channel, t.is_percussion, &t.strings[..])).collect();
    let strings = &[64, 59, 55, 50, 45, 40][..];
    assert_eq!(tracks, [(1, 2, false, strings), (10, 2, true, strings)]);
    let notes = score.tracks.iter().flat_map(|t| &t.bars[0].voices[0].beats[0].notes);
    assert_eq!(notes.map(|n| (n.string, n.fret, n.is_tied)).collect::<Vec<_>>(), [(1, 7, true), (6, 36, true), (3, 38, true)]);
    assert!(read_gp(&write_gp(&score).unwrap()).unwrap() == score);
}

fn gpif(tracks: &str, body: &str) -> Vec<u8> {
    format!(
        "<?xml version=\"1.0\"?><GPIF><MasterTrack><Automations>
           <Automation><Type>Tempo</Type><Bar>0</Bar><Position>0</Position><Value>90 3</Value></Automation>
           <Automation><Type>Tempo</Type><Bar>0</Bar><Position>1</Position><Value>100 2</Value></Automation>
         </Automations></MasterTrack><Tracks>{tracks}</Tracks>{body}
         <Rhythms><Rhythm id=\"0\"><NoteValue>Half</NoteValue></Rhythm></Rhythms></GPIF>"
    )
    .into_bytes()
}

/// Written by hand, so that it does not depend on our writer.
#[test]
fn version_6_and_7_layouts_and_two_staff_tracks() {
    let properties = "<Properties><Property name='Tuning'><Pitches>40 45 50</Pitches></Property>
        <Property name='CapoFret'><Fret>2</Fret></Property></Properties>";
    let tracks = format!(
        "<Track id='0'><Name>Old</Name>{properties}</Track>
         <Track id='1'><Name>Piano</Name><Staves><Staff>{properties}</Staff><Staff/></Staves></Track>
         <Track id='2'><Name>Kit</Name><InstrumentSet><Type>drumKit</Type></InstrumentSet></Track>"
    );
    let body = "<MasterBars><MasterBar><Time>7/8</Time><Bars>0 1 2 3</Bars></MasterBar></MasterBars>
        <Bars><Bar id='0'><Voices>0 -1 -1 -1</Voices></Bar><Bar id='1'><Voices>1</Voices></Bar><Bar id='2'><Voices>2</Voices></Bar>
              <Bar id='3'><Voices>3 99</Voices></Bar></Bars>
        <Voices><Voice id='0'><Beats>0 77 0</Beats></Voice><Voice id='1'><Beats>1</Beats></Voice><Voice id='2'><Beats>0</Beats></Voice>
              <Voice id='3'><Beats>2</Beats></Voice></Voices>
        <Beats><Beat id='0'><Rhythm ref='0'/><Notes>0</Notes></Beat><Beat id='1'><Dynamic>PP</Dynamic></Beat>
              <Beat id='2'><Notes>1</Notes></Beat></Beats>
        <Notes>
          <Note id='0'><Tie origin='false' destination='true'/><Properties>
            <Property name='String'><String>2</String></Property><Property name='Fret'><Fret>7</Fret></Property>
            <Property name='Bended'><Enable/></Property><Property name='BendDestinationValue'><Float>3.6</Float></Property></Properties></Note>
          <Note id='1'><Properties><Property name='String'><String>3</String></Property>
            <Property name='Element'><Element>10</Element></Property><Property name='Variation'><Variation>2</Variation></Property></Properties></Note>
        </Notes>";
    let score = read_gpif(&gpif(&tracks, body)).unwrap();
    assert_eq!(score.tempo, 135, "90 dotted quarters per minute");
    let [old, piano, kit] = &score.tracks[..] else { panic!("three tracks") };
    for track in [old, piano] {
        assert_eq!((&track.strings[..], track.capo), (&[50, 45, 40][..], 2));
    }
    assert!(piano.grand_staff && !old.grand_staff && kit.is_percussion);

    let beats = &old.bars[0].voices[0].beats;
    assert_eq!(beats.len(), 2, "unknown ids are skipped");
    let note = &beats[0].notes[0];
    assert_eq!((note.string, note.fret, note.is_tied), (1, 7, true));
    let ends: Vec<_> = note.effects.bend_points.iter().map(|p| (p.position, p.value)).collect();
    assert_eq!(ends, [(0, 0), (100, 4)]);
    assert_eq!(beats[0].duration, Duration::Half);
    assert_eq!(beats[0].automation, None);
    assert_eq!(beats[1].automation.and_then(|a| a.tempo_bpm), Some(100));

    let piano = &piano.bars[0].voices;
    assert_eq!(piano.len(), 2, "one voice from each staff");
    assert!(piano[0].beats[0].is_rest && !piano[1].beats[0].is_rest);
    assert_eq!(piano[0].beats[0].dynamic, 31);
    let kit = &kit.bars[0].voices;
    assert_eq!((kit[0].beats[0].notes[0].string, kit[0].beats[0].notes[0].fret, kit[1].beats.len()), (4, 46, 0));
    assert_eq!(score.tracks.iter().map(|t| t.channel).collect::<Vec<_>>(), [1, 2, 2], "counted from 0, but not in an old file of ours");
}

#[test]
fn other_files_are_refused() {
    assert!(matches!(read_gpif(b"<score-partwise/>"), Err(Error::Corrupt(_))));
    assert!(matches!(read_gpif(b""), Err(Error::Xml(_))));
    assert!(matches!(read_gpx(b"PK\x03\x04"), Err(Error::Corrupt(_))));
    assert!(matches!(read_gpx(&bcfs(&[("misc.xml", b"<a/>")])), Err(Error::Corrupt(_))));
    assert!(matches!(read_gp(b"PK\x03\x04"), Err(Error::Zip(_))));
    // A container cut in the middle of the score.
    let uncompressed = &gpx_fixtures()[2].bytes;
    assert!(matches!(read_gpx(&uncompressed[..0x8000]), Err(Error::Corrupt(_))));
}

/// Small files that stand for huge scores.
#[test]
fn bombs_are_refused() {
    let many = |id: &str, n| format!("{id} ").repeat(n);
    let body = format!(
        "<MasterBars>{}</MasterBars><Bars><Bar id='0'><Voices>0 0 0 0</Voices></Bar></Bars>
         <Voices><Voice id='0'><Beats>{}</Beats></Voice></Voices>
         <Beats><Beat id='0'><Notes>{}</Notes></Beat></Beats><Notes><Note id='0'/></Notes>",
        "<MasterBar><Bars>0</Bars></MasterBar>".repeat(5000),
        many("0", 5000),
        many("0", 5000)
    );
    let bomb = gpif("<Track/>", &body);
    assert_eq!(read_gpif(&bomb), Err(Error::TooLarge));
    assert_eq!(read_gpx(&bcfz(&bcfs(&[("score.gpif", &bomb)]))), Err(Error::TooLarge));
    // Claims to expand to 4 GB.
    assert_eq!(read_gpx(b"BCFZ\xFF\xFF\xFF\xFF\0\0"), Err(Error::TooLarge));
    // A back-reference to before the start.
    assert!(matches!(read_gpx(b"BCFZ\x10\0\0\0\xFF\xFF\xFF"), Err(Error::Corrupt(_))));
}

/// Any result is fine; a panic or a hang is not.
#[test]
fn damaged_files_never_panic() {
    let compressed = &gpx_fixtures()[0].bytes;
    let plain = &gpx_fixtures()[2].bytes;
    let gp = write_gp(&solo()).unwrap();
    type Reader = fn(&[u8]) -> Result<Score, Error>;
    for (bytes, read) in [(compressed, read_gpx as Reader), (plain, read_gpx), (&gp, read_gp)] {
        let step = bytes.len() / 300 + 1;
        for at in (0..bytes.len()).step_by(step) {
            let _ = read(&bytes[..at]);
            for patch in [0xFF, 0x80, 0] {
                let mut damaged = bytes.clone();
                damaged[at..(at + 4).min(bytes.len())].fill(patch);
                let _ = read(&damaged);
            }
        }
    }
    // Every field of the entries of the file system.
    for sector in 1..4 {
        for at in (0..0xA0).chain([0xFFC]).map(|at| 4 + sector * 0x1000 + at) {
            for value in [-1_i32, i32::MIN, i32::MAX, 1, 2, 3] {
                let mut damaged = plain.clone();
                damaged[at..at + 4].copy_from_slice(&value.to_le_bytes());
                let _ = read_gpx(&damaged);
            }
        }
    }
}
