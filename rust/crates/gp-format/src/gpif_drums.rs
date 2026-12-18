//! GPIF names a drum sound by an element and a variation, the model by its MIDI key in `Note::fret`.

/// Element, variation, MIDI key.
const SOUNDS: [(i32, i32, i32); 20] = [
    (0, 0, 36),
    (1, 0, SNARE),
    (2, 0, 99),
    (3, 0, 56),
    (4, 0, 102),
    (5, 0, 43),
    (6, 0, 45),
    (7, 0, 47),
    (8, 0, 48),
    (9, 0, 50),
    (10, 0, 42),
    (11, 0, 44),
    (12, 0, 57),
    (13, 0, 49),
    (14, 0, 55),
    (15, 0, 51),
    (1, 1, 91),
    (10, 1, 92),
    (10, 2, 46),
    (15, 1, 93),
];
const SNARE: i32 = 38;

/// The nearest sound that has an element, for the keys that have none. Any other key is written as a snare.
fn nearest(key: i32) -> i32 {
    match key {
        35 => 36,      // acoustic bass drum: bass drum
        41 => 43,      // low floor tom: lowest tom
        52 => 57,      // china: medium crash
        53 | 59 => 51, // ride bell, ride 2: ride
        54 => 42,      // tambourine: closed hi-hat
        _ => SNARE,
    }
}

pub fn has_sound(key: i32) -> bool {
    SOUNDS.iter().any(|sound| sound.2 == key)
}

/// Element and variation of a key.
pub fn sound_of(key: i32) -> (i32, i32) {
    let find = |key| SOUNDS.iter().find(|sound| sound.2 == key).map(|sound| (sound.0, sound.1));
    find(key).or_else(|| find(nearest(key))).unwrap_or((1, 0))
}

/// An unknown variation sounds like the plain element, an unknown element like a snare.
pub fn key_of(element: i32, variation: i32) -> i32 {
    let find = |variation| SOUNDS.iter().find(|sound| (sound.0, sound.1) == (element, variation)).map(|sound| sound.2);
    find(variation).or_else(|| find(0)).unwrap_or(SNARE)
}
