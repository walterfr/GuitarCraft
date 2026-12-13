//! Ported from `MusicTheoryTest`.
use guitarcraft_model::theory::*;

fn scale(name: &str) -> &'static ScaleDef {
    SCALES.iter().find(|s| s.name == name).unwrap()
}

fn set(v: &[i32]) -> std::collections::BTreeSet<i32> {
    v.iter().copied().collect()
}

#[test]
fn note_names_contain_twelve_chromatic_pitch_classes() {
    assert_eq!(NOTE_NAMES.len(), 12);
    assert_eq!(NOTE_NAMES.iter().collect::<std::collections::BTreeSet<_>>().len(), 12);
    assert_eq!(NOTE_NAMES[0], "C");
    assert_eq!(NOTE_NAMES[11], "B");
}

#[test]
fn scales_cover_all_twelve_named_modes_and_intervals() {
    let expected = [
        "Major",
        "Natural Minor",
        "Minor Pentatonic",
        "Major Pentatonic",
        "Blues",
        "Dorian",
        "Phrygian",
        "Lydian",
        "Mixolydian",
        "Harmonic Minor",
        "Melodic Minor",
        "Locrian",
    ];
    assert_eq!(SCALES.iter().map(|s| s.name).collect::<Vec<_>>(), expected);
    for s in SCALES {
        assert_eq!(s.intervals[0], 0, "Scale {} must start at root 0", s.name);
        assert!(s.intervals.iter().all(|i| (0..=11).contains(i)));
        assert_eq!(s.intervals.len(), set(s.intervals).len());
    }
}

#[test]
fn scale_pitch_classes_and_fret_in_scale_work_across_roots() {
    let major = scale("Major");
    let natural_minor = scale("Natural Minor");
    let minor_pent = scale("Minor Pentatonic");

    assert_eq!(set(&scale_pitch_classes(0, major)), set(&[0, 2, 4, 5, 7, 9, 11]));
    assert_eq!(set(&scale_pitch_classes(0, major)), set(&scale_pitch_classes(9, natural_minor)));
    assert_eq!(scale_pitch_classes(9, natural_minor), scale_pitch_classes(-3, natural_minor));
    // Scale order is kept, like Kotlin's LinkedHashSet.
    assert_eq!(scale_pitch_classes(4, minor_pent), [4, 7, 9, 11, 2]);

    // Open low E (MIDI 40) in E minor pentatonic.
    let in_scale: Vec<i32> = (0..=12).filter(|&f| fret_in_scale(40, f, 4, minor_pent)).collect();
    assert_eq!(in_scale, [0, 3, 5, 7, 10, 12]);
    assert!(!fret_in_scale(40, -1, 4, minor_pent));
}

#[test]
fn chord_library_contains_essential_shapes_and_lookup_is_case_insensitive_trimmed() {
    let expected = [
        "C", "Cm", "C7", "Cmaj7", "D", "Dm", "D7", "Dmaj7", "E", "Em", "E7", "F", "Fm", "F7", "Fmaj7", "G", "Gm", "G7", "A", "Am", "A7", "Am7", "B",
        "Bm", "B7", "C5", "D5", "E5", "F5", "G5", "A5", "B5", "Asus2", "Asus4", "Dsus2", "Dsus4", "Em7", "Cadd9",
    ];
    assert!(CHORD_LIBRARY.len() >= 36);
    let standard_low_to_high = [40, 45, 50, 55, 59, 64];
    for name in expected {
        let shape = find_chord_diagram(name).unwrap_or_else(|| panic!("Missing chord {name}"));
        assert_eq!(shape.frets.len(), 6, "Expected 6 strings for {name}");
        assert_eq!(shape.fingers.len(), 6, "Expected 6 finger entries for {name}");
        assert!(shape.base_fret >= 1);
        assert!(shape.frets.iter().all(|f| (-1..=24).contains(f)));

        let root_pc = NOTE_NAMES.iter().position(|n| *n == shape.root).unwrap_or_else(|| panic!("Unknown root {}", shape.root)) as i32;
        let sounded: Vec<i32> = shape.frets.iter().enumerate().filter(|(_, f)| **f >= 0).map(|(i, f)| (standard_low_to_high[i] + f) % 12).collect();
        assert!(sounded.contains(&root_pc), "Root {} not sounded in {name}", shape.root);
    }
    assert_eq!(find_chord_diagram("Cmaj7"), find_chord_diagram("  cmaj7 "));
    assert!(find_chord_diagram("Cmaj7").is_some());
    assert_eq!(find_chord_diagram("Am7"), find_chord_diagram("AM7"));
    assert!(find_chord_diagram("   ").is_none());
    assert!(find_chord_diagram("Hmaj9").is_none());
}

#[test]
fn gm_instruments_and_tuning_presets_match_expected_specifications() {
    assert_eq!(GM_INSTRUMENTS.len(), 15);
    assert_eq!(set(&GM_INSTRUMENTS.iter().map(|i| i.0).collect::<Vec<_>>()).len(), 15);
    assert!(GM_INSTRUMENTS.contains(&(25, "Steel Guitar")));
    assert!(GM_INSTRUMENTS.contains(&(33, "Finger Bass")));
    assert!(GM_INSTRUMENTS.contains(&(48, "String Ensemble")));

    assert_eq!(TUNING_PRESETS.len(), 15);
    let preset = |name: &str| TUNING_PRESETS.iter().find(|p| p.0 == name).map(|p| p.1);
    assert_eq!(preset("Standard E 6c"), Some(&[64, 59, 55, 50, 45, 40][..]));
    assert_eq!(preset("Drop D"), Some(&[64, 59, 55, 50, 45, 38][..]));
    assert_eq!(preset("Eb Standard"), Some(&[63, 58, 54, 49, 44, 39][..]));
    assert_eq!(preset("D Standard"), Some(&[62, 57, 53, 48, 43, 38][..]));
    assert_eq!(preset("Drop C"), Some(&[62, 57, 53, 48, 43, 36][..]));
    assert_eq!(preset("Open G"), Some(&[62, 59, 55, 50, 43, 38][..]));
    assert_eq!(preset("Open D"), Some(&[62, 57, 54, 50, 45, 38][..]));
    assert_eq!(preset("DADGAD"), Some(&[62, 57, 55, 50, 45, 38][..]));
    assert_eq!(preset("7-String Standard"), Some(&[64, 59, 55, 50, 45, 40, 35][..]));
    assert_eq!(preset("4-String Bass"), Some(&[43, 38, 33, 28][..]));
    assert_eq!(preset("5-String Bass"), Some(&[43, 38, 33, 28, 23][..]));
    assert_eq!(preset("Cavaquinho (D G B D)"), Some(&[74, 71, 67, 62][..]));
    assert_eq!(preset("Ukulele (G C E A)"), Some(&[69, 64, 60, 67][..]));
    assert_eq!(preset("Ukulele Baritone (D G B E)"), Some(&[64, 59, 55, 50][..]));
    assert_eq!(preset("Mandolin (G D A E)"), Some(&[76, 69, 62, 55][..]));
}
