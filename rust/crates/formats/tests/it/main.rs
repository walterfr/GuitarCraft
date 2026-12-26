use std::path::{Path, PathBuf};

use craft_zip::{Compression, Writer};
use guitarcraft_formats::{Error, load, load_counted, musicxml_left_out, read_json_tab, read_musicxml, write_musicxml};
use guitarcraft_gp_format::{read_gp, read_gpif, write_gp, write_gpif};
use guitarcraft_model::{Bar, BarDirection, Beat, Duration, LyricLine, MasterBar, MidiChannel, Note, Score, Track, Voice, dump_score, dynamic_name};
use guitarcraft_testkit::{fixtures, gpx_fixtures};
use sha2::{Digest, Sha256};

fn repo(path: &str) -> PathBuf {
    Path::new(env!("CARGO_MANIFEST_DIR")).join("../../..").join(path)
}

fn sha256(bytes: &[u8]) -> String {
    Sha256::digest(bytes).iter().map(|b| format!("{b:02x}")).collect()
}

fn samples() -> Vec<(String, Vec<u8>)> {
    let mut out: Vec<_> = std::fs::read_dir(repo("fixtures/formats"))
        .unwrap()
        .map(|e| e.unwrap().path())
        .map(|p| (p.file_name().unwrap().to_string_lossy().into_owned(), std::fs::read(&p).unwrap()))
        .collect();
    out.sort();
    out
}

#[test]
fn hand_written_samples_read_like_the_kotlin_app() {
    let samples = samples();
    assert!(samples.iter().any(|(n, _)| n.ends_with(".json")) && samples.iter().any(|(n, _)| n.ends_with(".musicxml")));
    for (name, bytes) in samples {
        let score = load(&bytes).unwrap_or_else(|e| panic!("{name}: {e}"));
        let dump = std::fs::read_to_string(repo(&format!("fixtures/dumps/{name}.json"))).unwrap();
        // Not assert_eq!: a failure would print both dumps.
        assert!(dump_score(&score).unwrap() == dump, "{name} reads differently from the Kotlin app");
    }
}

#[test]
fn fixtures_saved_as_musicxml_match_the_kotlin_app() {
    let sums = std::fs::read_to_string(repo("fixtures/dumps/MUSICXML_SHA256SUMS.txt")).unwrap();
    let expected = |name: String| sums.lines().find_map(|l| l.strip_suffix(&format!("  {name}"))).map(str::to_owned);
    for f in fixtures().into_iter().chain(gpx_fixtures()) {
        let xml = write_musicxml(&load(&f.bytes).unwrap());
        assert_eq!(Some(sha256(xml.as_bytes())), expected(format!("{}.musicxml", f.name)), "{} saves differently", f.name);
        let back = dump_score(&load(xml.as_bytes()).unwrap()).unwrap();
        assert_eq!(Some(sha256(back.as_bytes())), expected(format!("{}.musicxml.json", f.name)), "{} reads back differently", f.name);
    }
}

/// GPIF stores one of eight dynamics per beat, and of the MIDI channels we write only the instrument.
fn storable(mut score: Score) -> Score {
    for beat in score.tracks.iter_mut().flat_map(|t| &mut t.bars).flat_map(|b| &mut b.voices).flat_map(|v| &mut v.beats) {
        let levels = [15, 31, 47, 63, 79, 95, 111, 127];
        beat.dynamic = levels.into_iter().find(|level| dynamic_name(*level) == dynamic_name(beat.dynamic)).unwrap();
        beat.notes.iter_mut().for_each(|note| note.dynamic = beat.dynamic);
    }
    for channel in &mut score.midi_channels {
        *channel = MidiChannel { instrument: channel.instrument, volume: 100, balance: 64, chorus: 0, reverb: 0, phaser: 0, tremolo: 0 };
    }
    score
}

#[test]
fn scores_saved_as_gp_match_the_kotlin_app_and_come_back() {
    let sums = std::fs::read_to_string(repo("fixtures/dumps/GPIF_SHA256SUMS.txt")).unwrap();
    let generated = fixtures().into_iter().chain(gpx_fixtures()).map(|f| (f.name.to_owned(), f.bytes));
    for (name, bytes) in generated.chain(samples()) {
        let score = load(&bytes).unwrap();
        let gpif = write_gpif(&score);
        let sum = format!("{}  {name}.gpif", sha256(gpif.as_bytes()));
        assert!(sums.lines().any(|line| line == sum), "{name} saves differently");
        let back = read_gpif(gpif.as_bytes()).unwrap();
        // The binary formats have more than GPIF stores: velocities of single notes, points of a bend, marker colours.
        if ![".gp3", ".gp4", ".gp5"].iter().any(|binary| name.ends_with(binary)) {
            assert!(back == storable(score), "{name} changes when saved");
        }
        assert!(read_gpif(write_gpif(&back).as_bytes()).unwrap() == back, "{name} changes when saved again");
    }
}

fn zip(entries: &[(&str, &[u8])]) -> Vec<u8> {
    let mut zip = Writer::new();
    for (name, data) in entries {
        zip.add(name, data, Compression::Deflated).unwrap();
    }
    zip.finish().unwrap()
}

#[test]
fn mxl_archives_read_their_rootfile() {
    let xml = std::fs::read(repo("fixtures/formats/musicxml_directions.musicxml")).unwrap();
    let expected = read_musicxml(&xml).unwrap();
    let container = br#"<container><rootfiles><rootfile full-path="/inner/song.musicxml"/></rootfiles></container>"#;
    let named = zip(&[("META-INF/container.xml", container), ("inner/song.musicxml", &xml), ("score.xml", b"<score-partwise/>")]);
    assert!(load(&named).unwrap() == expected);
    assert!(load(&zip(&[("musicxml.xml", &xml)])).unwrap() == expected);
    // An archive with a score.gpif is a .gp file, whatever else it holds.
    let gp = write_gp(&load(&fixtures()[0].bytes).unwrap()).unwrap();
    assert!(load(&gp).unwrap() == read_gp(&gp).unwrap());
    assert!(matches!(load(&zip(&[("META-INF/container.xml", container)])), Err(Error::Unsupported(_))));
}

#[test]
fn the_loader_refuses_what_it_does_not_know() {
    let refused = |bytes: &[u8]| matches!(load(bytes), Err(Error::Unsupported(_)));
    assert!(refused(b"<a"));
    assert!(refused(b"\x00\x01\x02\x03 binary"));
    assert!(refused(b"\x18FICHIER GUITAR PRO v6.00 and more"));
    assert!(refused(b"<?xml version=\"1.0\"?><!-- c --><html/>"));
    assert!(refused(b"[1, 2, 3]"));
    assert!(refused(b"{\"title\": \"no tracks\"}"));
    assert!(matches!(load(b"{\"tracks\": [}"), Err(Error::Json(_))));
    // Leading declarations, comments and a byte order mark are skipped.
    let xml = std::fs::read(repo("fixtures/formats/musicxml_two_staff.musicxml")).unwrap();
    let decorated = [b"\xEF\xBB\xBF \n<!-- note -->\n<!DOCTYPE score-partwise>\n".as_slice(), &xml].concat();
    assert!(load(&decorated).unwrap() == read_musicxml(&xml).unwrap());
}

/// Directions keep the order of the file, as in the Kotlin app.
#[test]
fn a_musicxml_part_without_a_tuning_keeps_its_pitches() {
    for (octaves, strings) in [([2, 4], 6), ([1, 2], 4), ([1, 5], 10)] {
        let notes = octaves.map(|o| format!("<note><pitch><step>E</step><octave>{o}</octave></pitch><duration>1</duration></note>")).concat();
        let xml = format!(
            r#"<score-partwise><part-list><score-part id="P1"/></part-list><part id="P1"><measure>
            <attributes><divisions>1</divisions></attributes>{notes}</measure></part></score-partwise>"#
        );
        let score = read_musicxml(xml.as_bytes()).unwrap();
        let track = &score.tracks[0];
        let notes = track.bars[0].voices[0].beats.iter().flat_map(|beat| &beat.notes);
        let pitches: Vec<i32> = notes.map(|note| track.strings[usize::try_from(note.string - 1).unwrap()] + note.fret).collect();
        assert_eq!(pitches, octaves.map(|o| 12 * o + 16));
        assert_eq!(track.strings.len(), strings);
    }
}

#[test]
fn musicxml_directions_keep_their_order() {
    let mut score = load(&fixtures()[0].bytes).unwrap();
    score.master_bars[1].directions = vec![BarDirection::Fine, BarDirection::Segno, BarDirection::DcAlCoda];
    let read = read_musicxml(write_musicxml(&score).as_bytes()).unwrap();
    assert_eq!(read.master_bars[1].directions, [BarDirection::Fine, BarDirection::Segno, BarDirection::DcAlCoda]);
}

#[test]
fn damaged_and_hostile_files_fail_cleanly() {
    for (_, bytes) in samples() {
        for cut in (0..bytes.len()).step_by(7) {
            let _ = load(&bytes[..cut]);
        }
        let mut flipped = bytes.clone();
        for i in (0..flipped.len()).step_by(11) {
            flipped[i] ^= 0x55;
        }
        let _ = load(&flipped);
    }
    // Deep nesting is refused, not a stack overflow.
    let deep = format!("{}{}", "[".repeat(100_000), "]".repeat(100_000));
    assert!(matches!(read_json_tab(deep.as_bytes()), Err(Error::Json(_))));
    // Huge gaps and durations stay bounded.
    let gaps = r#"<score-partwise><part-list><score-part id="P1"/></part-list><part id="P1"><measure>
        <attributes><divisions>2147483647</divisions></attributes>
        <forward><duration>2147483647</duration></forward><note><pitch><step>E</step><octave>4</octave></pitch><duration>2147483647</duration></note>
        <backup><duration>-2147483648</duration></backup><note><rest/><duration>2147483647</duration><time-modification><actual-notes>2147483647</actual-notes><normal-notes>1</normal-notes></time-modification></note>
        </measure></part></score-partwise>"#;
    let score = read_musicxml(gaps.as_bytes()).unwrap();
    // Each note: at most 16 rests before it.
    assert!(score.tracks[0].bars[0].voices[0].beats.len() <= 34);
}

/// A played beat without a syllable is skipped, a rest is not counted.
#[test]
fn musicxml_lyrics_keep_their_beats() {
    let beat = |is_rest| Beat { is_rest, notes: if is_rest { vec![] } else { vec![Note::default()] }, ..Beat::default() };
    let bar = |master_bar_index| Bar { master_bar_index, voices: vec![Voice { beats: [false, true, false, false].map(beat).to_vec() }] };
    let line = |start_bar, text: &str| LyricLine { start_bar, text: text.into() };
    let lyrics = vec![line(0, "Hel-lo-o world"), line(1, "la la"), line(0, "  a-  b")];
    let track = Track { strings: vec![64, 59], bars: vec![bar(0), bar(1)], lyrics: lyrics.clone(), ..Track::default() };
    let score = Score {
        tempo: 120,
        master_bars: vec![MasterBar::default(), MasterBar { index: 1, ..MasterBar::default() }],
        tracks: vec![track],
        ..Score::default()
    };
    assert_eq!(read_musicxml(write_musicxml(&score).as_bytes()).unwrap().tracks[0].lyrics, lyrics);
}

fn note_at(track: &Track, pitch: i32) -> Note {
    // Find the string that plays `pitch` without going past the 24th fret.
    let (string, open) = track.strings.iter().enumerate().find(|(_, open)| (0..=24).contains(&(pitch - **open))).unwrap();
    Note { string: i32::try_from(string).unwrap() + 1, fret: pitch - open, ..Note::default() }
}

#[test]
fn grand_staff_notes_go_to_their_staff_and_come_back() {
    let mut track = Track { name: "Piano".into(), strings: vec![76, 64, 52, 40, 28], grand_staff: true, ..Track::default() };
    let pitches = [72, 48, 64, 36];
    let beats = pitches.iter().map(|&p| Beat { notes: vec![note_at(&track, p)], ..Beat::default() }).collect();
    track.bars = vec![Bar { master_bar_index: 0, voices: vec![Voice { beats }] }];
    let score = Score { master_bars: vec![Default::default()], tracks: vec![track], ..Score::default() };

    let xml = write_musicxml(&score);
    assert!(xml.contains("<staves>2</staves>") && xml.contains("<staff>2</staff>"));
    let back = read_musicxml(xml.as_bytes()).unwrap();
    let back_track = &back.tracks[0];
    assert!(back_track.grand_staff);
    // Treble notes in the first voice, bass notes in the second; every string and fret kept. The tuning is not
    // kept (notation staves have none), so pitches come from the written tuning.
    let strings = &score.tracks[0].strings;
    let sounding = |voice: &Voice| -> Vec<i32> {
        voice.beats.iter().flat_map(|b| &b.notes).map(|n| strings[usize::try_from(n.string - 1).unwrap()] + n.fret).collect()
    };
    let voices = &back_track.bars[0].voices;
    assert_eq!(voices.len(), 2);
    assert_eq!(sounding(&voices[0]), [72, 64]);
    assert_eq!(sounding(&voices[1]), [48, 36]);
    assert!(voices.iter().flat_map(|v| &v.beats).all(|b| b.duration == Duration::Quarter));
}

#[test]
fn notes_that_are_left_out_of_a_file_are_counted() {
    for (name, bytes) in samples() {
        assert_eq!(load_counted(&bytes).unwrap().1, 0, "{name}");
    }
    for f in fixtures().into_iter().chain(gpx_fixtures()) {
        for bytes in [write_musicxml(&f.score).into_bytes(), write_gp(&f.score).unwrap(), f.bytes] {
            assert_eq!(load_counted(&bytes).unwrap().1, 0, "{}", f.name);
        }
    }

    let note = |voice: usize, extra: &str| {
        format!("<note>{extra}<pitch><step>C</step><octave>4</octave></pitch><duration>4</duration><voice>{voice}</voice></note>")
    };
    let part = |notes: String, clef: &str| {
        format!("<score-partwise><part id='P1'><measure number='1'><attributes>{clef}</attributes>{notes}</measure></part></score-partwise>")
    };
    let voices: String = (1..=6).map(|v| note(v, "") + "<backup><duration>4</duration></backup>").collect();
    assert_eq!(load_counted(part(voices, "").as_bytes()).unwrap().1, 2);
    // A drum part takes no grace notes.
    let grace = note(1, "<grace/>") + &note(1, "");
    assert_eq!(load_counted(part(grace.clone(), "").as_bytes()).unwrap().1, 0);
    assert_eq!(load_counted(part(grace, "<clef><sign>percussion</sign></clef>").as_bytes()).unwrap().1, 1);

    let beat = r#"{"notes": [{"string": 1, "fret": 2}]}"#;
    let voices = vec![format!("[{beat}]"); 5].join(",");
    let tab = format!(r#"{{"measures": [{{"voices": [{voices}]}}, {{"beats": [{{"rest": true, "notes": [{{"fret": 1}}]}}]}}]}}"#);
    assert_eq!(load_counted(tab.as_bytes()).unwrap().1, 2);
}

#[test]
fn musicxml_tells_the_grace_notes_of_drum_tracks_it_does_not_write() {
    let grace = Some(guitarcraft_model::GraceNote { fret: 38, ..Default::default() });
    let note = Note { string: 1, fret: 36, effects: guitarcraft_model::NoteEffects { grace_note: grace, ..Default::default() }, ..Note::default() };
    let voices = vec![Voice { beats: vec![Beat { notes: vec![note], ..Beat::default() }] }];
    let mut track = Track { is_percussion: true, bars: vec![Bar { master_bar_index: 0, voices }], ..Track::default() };
    let score = |track: &Track| Score { master_bars: vec![Default::default()], tracks: vec![track.clone()], ..Score::default() };
    assert_eq!(musicxml_left_out(&score(&track)), 1);
    assert!(!write_musicxml(&score(&track)).contains("<grace"));
    track.is_percussion = false;
    assert_eq!(musicxml_left_out(&score(&track)), 0);
}
