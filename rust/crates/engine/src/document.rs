//! The open score: its editor and whether it changed since it was opened or saved, plus writing it in every format.

use guitarcraft_edit::{ScoreCursor, ScoreEditor};
use guitarcraft_model::{Bar, Beat, Score};
use guitarcraft_playback::TrackMixState;
use guitarcraft_render::{PageSize, render};

/// Output extensions [`export`] writes, lower case and without the dot.
pub const EXPORT_EXTENSIONS: &[&str] = &["gp", "musicxml", "mid", "wav", "txt", "svg", "pdf", "png"];

/// One open score.
pub struct Document {
    editor: ScoreEditor,
    saved: Score,
    /// Beats copied or cut by `edit.copy` / `edit.cut`.
    pub(crate) clipboard: Vec<Beat>,
    /// The bar copied by `bar.copy`.
    pub(crate) bar_clipboard: Option<Bar>,
}

impl Document {
    pub fn new(score: Score) -> Self {
        Self { saved: score.clone(), editor: ScoreEditor::new(score, ScoreCursor::default()), clipboard: Vec::new(), bar_clipboard: None }
    }

    /// Reads any format the loader knows (`.gp3 .gp4 .gp5 .gpx .gp .musicxml .xml .mxl .json`).
    pub fn from_bytes(bytes: &[u8]) -> Result<Self, String> {
        guitarcraft_formats::load(bytes).map(Self::new).map_err(|e| e.to_string())
    }

    pub fn score(&self) -> &Score {
        self.editor.score()
    }

    pub fn editor(&self) -> &ScoreEditor {
        &self.editor
    }

    pub fn editor_mut(&mut self) -> &mut ScoreEditor {
        &mut self.editor
    }

    /// Whether the score differs from the one opened or last saved.
    pub fn is_dirty(&self) -> bool {
        self.editor.score() != &self.saved
    }

    pub fn mark_saved(&mut self) {
        self.saved = self.editor.score().clone();
    }
}

/// The score written in the format of `extension` (case ignored, no dot), with the defaults of the Kotlin app:
/// track 0, standard notation, A4 pages and 4 bars a line of text tablature. WAV is 44.1 kHz stereo with every track audible at full tempo.
pub fn export(score: &Score, extension: &str) -> Result<Vec<u8>, String> {
    match extension.to_ascii_lowercase().as_str() {
        "gp" => guitarcraft_gp_format::write_gp(score).map_err(|e| e.to_string()),
        "musicxml" => Ok(guitarcraft_formats::write_musicxml(score).into_bytes()),
        "txt" => Ok(guitarcraft_export::write_ascii(score, 0, 4).into_bytes()),
        "svg" => Ok(guitarcraft_export::write_svg(&render(score, 0, true, PageSize::A4)).into_bytes()),
        "pdf" => Ok(guitarcraft_export::write_pdf(&render(score, 0, true, PageSize::A4))),
        "png" => guitarcraft_export::write_png(&render(score, 0, true, PageSize::A4)),
        "mid" => Ok(guitarcraft_playback::write_midi(score)),
        "wav" => Ok(guitarcraft_playback::render_wav(score, guitarcraft_playback::DEFAULT_SAMPLE_RATE, &TrackMixState::default(), 1.0)),
        other => Err(format!("Unsupported output extension '.{other}' (use .gp .musicxml .mid .wav .txt .svg .pdf .png)")),
    }
}
