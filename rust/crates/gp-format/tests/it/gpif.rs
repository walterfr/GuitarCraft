use std::path::Path;

use guitarcraft_gp_format::{Error, read_gp, read_gpif, read_gpx, write_gp};
use guitarcraft_model::{
    BarDirection, BarlineStyle, Beat, BeatAutomation, BendPoint, Duration, ForcedAccidental, MasterBar, RightHandFinger, Score, SlideType, TrackFx,
    TripletFeel, dump_score,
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
        let tunings = |score: &Score| -> Vec<_> { score.tracks.iter().map(|t| (t.strings.clone(), t.capo, t.is_percussion)).collect() };
        assert_eq!(tunings(&f.score), tunings(&saved), "{}", f.name);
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
            <Property name='Element'><Element>38</Element></Property></Properties></Note>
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
    assert_eq!((kit[0].beats[0].notes[0].string, kit[0].beats[0].notes[0].fret, kit[1].beats.len()), (4, 38, 0));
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
