//! Music theory catalog: scales, chord diagrams, General MIDI instruments and tuning presets. Mirrors `MusicTheory.kt`.

/// A named musical scale, as semitone intervals from the root (0..11).
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct ScaleDef {
    pub name: &'static str,
    pub intervals: &'static [i32],
}

/// A guitar chord fingering. `frets` runs from the low string to the high string: -1 muted, 0 open, above 0 a fret number.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct ChordDiagramShape {
    pub name: &'static str,
    pub root: &'static str,
    pub quality: &'static str,
    pub base_fret: i32,
    pub frets: &'static [i32],
    pub fingers: &'static [i32],
}

pub const NOTE_NAMES: [&str; 12] = ["C", "C#", "D", "D#", "E", "F", "F#", "G", "G#", "A", "A#", "B"];

pub const SCALES: &[ScaleDef] = &[
    ScaleDef { name: "Major", intervals: &[0, 2, 4, 5, 7, 9, 11] },
    ScaleDef { name: "Natural Minor", intervals: &[0, 2, 3, 5, 7, 8, 10] },
    ScaleDef { name: "Minor Pentatonic", intervals: &[0, 3, 5, 7, 10] },
    ScaleDef { name: "Major Pentatonic", intervals: &[0, 2, 4, 7, 9] },
    ScaleDef { name: "Blues", intervals: &[0, 3, 5, 6, 7, 10] },
    ScaleDef { name: "Dorian", intervals: &[0, 2, 3, 5, 7, 9, 10] },
    ScaleDef { name: "Phrygian", intervals: &[0, 1, 3, 5, 7, 8, 10] },
    ScaleDef { name: "Lydian", intervals: &[0, 2, 4, 6, 7, 9, 11] },
    ScaleDef { name: "Mixolydian", intervals: &[0, 2, 4, 5, 7, 9, 10] },
    ScaleDef { name: "Harmonic Minor", intervals: &[0, 2, 3, 5, 7, 8, 11] },
    ScaleDef { name: "Melodic Minor", intervals: &[0, 2, 3, 5, 7, 9, 11] },
    ScaleDef { name: "Locrian", intervals: &[0, 1, 3, 5, 6, 8, 10] },
];

const fn chord(
    name: &'static str,
    root: &'static str,
    quality: &'static str,
    base_fret: i32,
    frets: &'static [i32],
    fingers: &'static [i32],
) -> ChordDiagramShape {
    ChordDiagramShape { name, root, quality, base_fret, frets, fingers }
}

pub const CHORD_LIBRARY: &[ChordDiagramShape] = &[
    chord("C", "C", "Major", 1, &[-1, 3, 2, 0, 1, 0], &[0, 3, 2, 0, 1, 0]),
    chord("Cm", "C", "Minor", 1, &[-1, 3, 5, 5, 4, 3], &[0, 1, 3, 4, 2, 1]),
    chord("C7", "C", "7", 1, &[-1, 3, 2, 3, 1, 0], &[0, 3, 2, 4, 1, 0]),
    chord("Cmaj7", "C", "maj7", 1, &[-1, 3, 2, 0, 0, 0], &[0, 3, 2, 0, 0, 0]),
    chord("Cadd9", "C", "add9", 1, &[-1, 3, 2, 0, 3, 3], &[0, 2, 1, 0, 3, 4]),
    chord("C5", "C", "5", 1, &[-1, 3, 5, 5, -1, -1], &[0, 1, 3, 4, 0, 0]),
    chord("D", "D", "Major", 1, &[-1, -1, 0, 2, 3, 2], &[0, 0, 0, 1, 3, 2]),
    chord("Dm", "D", "Minor", 1, &[-1, -1, 0, 2, 3, 1], &[0, 0, 0, 2, 3, 1]),
    chord("D7", "D", "7", 1, &[-1, -1, 0, 2, 1, 2], &[0, 0, 0, 2, 1, 3]),
    chord("Dmaj7", "D", "maj7", 1, &[-1, -1, 0, 2, 2, 2], &[0, 0, 0, 1, 1, 1]),
    chord("Dsus2", "D", "sus2", 1, &[-1, -1, 0, 2, 3, 0], &[0, 0, 0, 1, 3, 0]),
    chord("Dsus4", "D", "sus4", 1, &[-1, -1, 0, 2, 3, 3], &[0, 0, 0, 1, 2, 3]),
    chord("D5", "D", "5", 1, &[-1, -1, 0, 2, 3, -1], &[0, 0, 0, 1, 2, 0]),
    chord("E", "E", "Major", 1, &[0, 2, 2, 1, 0, 0], &[0, 2, 3, 1, 0, 0]),
    chord("Em", "E", "Minor", 1, &[0, 2, 2, 0, 0, 0], &[0, 2, 3, 0, 0, 0]),
    chord("E7", "E", "7", 1, &[0, 2, 0, 1, 0, 0], &[0, 2, 0, 1, 0, 0]),
    chord("Em7", "E", "m7", 1, &[0, 2, 0, 0, 0, 0], &[0, 2, 0, 0, 0, 0]),
    chord("E5", "E", "5", 1, &[0, 2, 2, -1, -1, -1], &[0, 1, 2, 0, 0, 0]),
    chord("F", "F", "Major", 1, &[1, 3, 3, 2, 1, 1], &[1, 3, 4, 2, 1, 1]),
    chord("Fm", "F", "Minor", 1, &[1, 3, 3, 1, 1, 1], &[1, 3, 4, 1, 1, 1]),
    chord("F7", "F", "7", 1, &[1, 3, 1, 2, 1, 1], &[1, 3, 1, 2, 1, 1]),
    chord("Fmaj7", "F", "maj7", 1, &[-1, -1, 3, 2, 1, 0], &[0, 0, 3, 2, 1, 0]),
    chord("F5", "F", "5", 1, &[1, 3, 3, -1, -1, -1], &[1, 3, 4, 0, 0, 0]),
    chord("G", "G", "Major", 1, &[3, 2, 0, 0, 0, 3], &[2, 1, 0, 0, 0, 3]),
    chord("Gm", "G", "Minor", 1, &[3, 5, 5, 3, 3, 3], &[1, 3, 4, 1, 1, 1]),
    chord("G7", "G", "7", 1, &[3, 2, 0, 0, 0, 1], &[3, 2, 0, 0, 0, 1]),
    chord("G5", "G", "5", 1, &[3, 5, 5, -1, -1, -1], &[1, 3, 4, 0, 0, 0]),
    chord("A", "A", "Major", 1, &[-1, 0, 2, 2, 2, 0], &[0, 0, 1, 2, 3, 0]),
    chord("Am", "A", "Minor", 1, &[-1, 0, 2, 2, 1, 0], &[0, 0, 2, 3, 1, 0]),
    chord("A7", "A", "7", 1, &[-1, 0, 2, 0, 2, 0], &[0, 0, 2, 0, 3, 0]),
    chord("Am7", "A", "m7", 1, &[-1, 0, 2, 0, 1, 0], &[0, 0, 2, 0, 1, 0]),
    chord("Asus2", "A", "sus2", 1, &[-1, 0, 2, 2, 0, 0], &[0, 0, 1, 2, 0, 0]),
    chord("Asus4", "A", "sus4", 1, &[-1, 0, 2, 2, 3, 0], &[0, 0, 1, 2, 3, 0]),
    chord("A5", "A", "5", 1, &[-1, 0, 2, 2, -1, -1], &[0, 0, 1, 2, 0, 0]),
    chord("B", "B", "Major", 1, &[-1, 2, 4, 4, 4, 2], &[0, 1, 2, 3, 4, 1]),
    chord("Bm", "B", "Minor", 1, &[-1, 2, 4, 4, 3, 2], &[0, 1, 3, 4, 2, 1]),
    chord("B7", "B", "7", 1, &[-1, 2, 1, 2, 0, 2], &[0, 2, 1, 3, 0, 4]),
    chord("B5", "B", "5", 1, &[-1, 2, 4, 4, -1, -1], &[0, 1, 3, 4, 0, 0]),
];

/// General MIDI program number and display name.
pub const GM_INSTRUMENTS: &[(i32, &str)] = &[
    (24, "Nylon Guitar"),
    (25, "Steel Guitar"),
    (26, "Jazz Guitar"),
    (27, "Clean Electric"),
    (28, "Muted Electric"),
    (29, "Overdriven Guitar"),
    (30, "Distortion Guitar"),
    (32, "Acoustic Bass"),
    (33, "Finger Bass"),
    (34, "Pick Bass"),
    (35, "Fretless Bass"),
    (36, "Slap Bass"),
    (0, "Acoustic Piano"),
    (16, "Hammond Organ"),
    (48, "String Ensemble"),
];

/// Tuning name and MIDI pitches, high string first. The ukulele is re-entrant: strings stay ordered by index, not by pitch.
pub const TUNING_PRESETS: &[(&str, &[i32])] = &[
    ("Standard E 6c", &[64, 59, 55, 50, 45, 40]),
    ("Drop D", &[64, 59, 55, 50, 45, 38]),
    ("Eb Standard", &[63, 58, 54, 49, 44, 39]),
    ("D Standard", &[62, 57, 53, 48, 43, 38]),
    ("Drop C", &[62, 57, 53, 48, 43, 36]),
    ("Open G", &[62, 59, 55, 50, 43, 38]),
    ("Open D", &[62, 57, 54, 50, 45, 38]),
    ("DADGAD", &[62, 57, 55, 50, 45, 38]),
    ("7-String Standard", &[64, 59, 55, 50, 45, 40, 35]),
    ("4-String Bass", &[43, 38, 33, 28]),
    ("5-String Bass", &[43, 38, 33, 28, 23]),
    ("Cavaquinho (D G B D)", &[74, 71, 67, 62]),
    ("Ukulele (G C E A)", &[69, 64, 60, 67]),
    ("Ukulele Baritone (D G B E)", &[64, 59, 55, 50]),
    ("Mandolin (G D A E)", &[76, 69, 62, 55]),
];

fn normalize_pitch_class(pitch_class: i32) -> i32 {
    pitch_class.wrapping_rem(12).wrapping_add(12).wrapping_rem(12)
}

/// The pitch classes of `scale` from `root_pitch_class`, in scale order and without repeats.
pub fn scale_pitch_classes(root_pitch_class: i32, scale: &ScaleDef) -> Vec<i32> {
    let root = normalize_pitch_class(root_pitch_class);
    let mut out: Vec<i32> = Vec::with_capacity(scale.intervals.len());
    for &interval in scale.intervals {
        let pc = normalize_pitch_class(root.wrapping_add(interval));
        if !out.contains(&pc) {
            out.push(pc);
        }
    }
    out
}

/// Whether the note at `fret` on a string tuned to `open_string_midi` belongs to the scale.
pub fn fret_in_scale(open_string_midi: i32, fret: i32, root_pitch_class: i32, scale: &ScaleDef) -> bool {
    if fret < 0 {
        return false;
    }
    let pitch_class = normalize_pitch_class(open_string_midi.wrapping_add(fret));
    scale_pitch_classes(root_pitch_class, scale).contains(&pitch_class)
}

/// The chord shape named `name`, ignoring case and surrounding whitespace.
pub fn find_chord_diagram(name: &str) -> Option<&'static ChordDiagramShape> {
    let query = name.trim();
    if query.is_empty() {
        return None;
    }
    CHORD_LIBRARY.iter().find(|c| c.name.to_lowercase() == query.to_lowercase())
}
