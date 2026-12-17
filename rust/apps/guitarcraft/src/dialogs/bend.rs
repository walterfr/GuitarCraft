//! The bend curve of the note under the cursor: 0 to 3 tones.

use super::curve::{Curve, CurveBody};
use super::{Body, note_under_cursor};
use guitarcraft_engine::Document;

/// Preset names are English keys; the curve dialog translates them for display.
pub(super) const PRESETS: &[(&str, &[(i32, i32)])] = &[
    ("Clear", &[]),
    ("1/2", &[(0, 0), (50, 50), (100, 50)]),
    ("Full", &[(0, 0), (50, 100), (100, 100)]),
    ("Full and release", &[(0, 0), (40, 100), (80, 0), (100, 0)]),
    ("Pre-bend", &[(0, 100), (100, 100)]),
    ("Pre-bend and release", &[(0, 100), (40, 100), (80, 0), (100, 0)]),
    ("1 1/2", &[(0, 0), (50, 150), (100, 150)]),
];

pub fn open(doc: &Document) -> Result<Box<dyn Body>, String> {
    let note = note_under_cursor(doc).ok_or("Put the cursor on a note to edit its bend")?;
    let curve = Curve::new(&note.effects.bend_points, 0, 300);
    Ok(Box::new(CurveBody { title: "Bend curve", command: "note.set_bend_points", presets: PRESETS, curve }))
}
