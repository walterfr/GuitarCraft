//! The whammy bar curve of the beat under the cursor: 6 tones down to 3 up.

use super::curve::{Curve, CurveBody};
use super::{Body, beat_under_cursor};
use guitarcraft_engine::Document;

/// Preset names are English keys; the curve dialog translates them for display.
pub(super) const PRESETS: &[(&str, &[(i32, i32)])] = &[
    ("Clear", &[]),
    ("Dip (-1)", &[(0, 0), (50, -100), (100, 0)]),
    ("Dive (-3)", &[(0, 0), (50, -300), (100, -300)]),
    ("Dive bomb (-6)", &[(0, 0), (100, -600)]),
    ("Scoop", &[(0, -150), (25, 0), (100, 0)]),
    ("Pull (+1)", &[(0, 0), (50, 100), (100, 100)]),
];

pub fn open(doc: &Document) -> Result<Box<dyn Body>, String> {
    let beat = beat_under_cursor(doc).ok_or("Put the cursor on a beat to edit its whammy bar")?;
    let curve = Curve::new(&beat.effects.tremolo_bar, -600, 300);
    Ok(Box::new(CurveBody { title: "Whammy bar", command: "beat.set_tremolo_bar", presets: PRESETS, curve }))
}
