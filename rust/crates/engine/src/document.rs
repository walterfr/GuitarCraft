//! The open score: its editor and whether it changed since it was opened or saved, plus writing it in every format.

use guitarcraft_edit::{ScoreCursor, ScoreEditor};
use guitarcraft_model::{Bar, Beat, Score};
use guitarcraft_playback::{MAX_SCALE, MIN_SCALE, TrackMixState};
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
    left_out: usize,
}

impl Document {
    pub fn new(score: Score) -> Self {
        Self {
            saved: score.clone(),
            editor: ScoreEditor::new(score, ScoreCursor::default()),
            clipboard: Vec::new(),
            bar_clipboard: None,
            left_out: 0,
        }
    }

    /// Reads any format the loader knows (`.gp3 .gp4 .gp5 .gpx .gp .musicxml .xml .mxl .json`).
    pub fn from_bytes(bytes: &[u8]) -> Result<Self, String> {
        let (score, left_out) = guitarcraft_formats::load_counted(bytes).map_err(|e| e.to_string())?;
        Ok(Self { left_out, ..Self::new(score) })
    }

    /// Takes over what was copied in `other`, so it can be pasted here.
    pub fn share_clipboard(&mut self, other: &Self) {
        self.clipboard.clone_from(&other.clipboard);
        self.bar_clipboard.clone_from(&other.bar_clipboard);
    }

    /// Notes of the file read by [`Self::from_bytes`] that the score does not hold.
    pub fn left_out_notes(&self) -> usize {
        self.left_out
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

/// What the page and audio formats of [`export`] show: the Kotlin app writes the active track, the current notation view and the live mixer.
#[derive(Clone, Debug, PartialEq)]
pub struct ExportOptions {
    /// Track written by `.txt .svg .pdf .png` (0-based).
    pub track: usize,
    /// Standard notation above the tablature in `.svg .pdf .png`.
    pub standard_notation: bool,
    pub page_size: PageSize,
    /// Mute, solo and volumes of `.wav`.
    pub mix: TrackMixState,
    /// Playback speed of `.wav`: 1.0 is the written tempo; within the limits of the player ([`MIN_SCALE`] to [`MAX_SCALE`]).
    pub tempo_scale: f32,
}

impl Default for ExportOptions {
    /// Track 0, standard notation, A4, every track audible, original tempo.
    fn default() -> Self {
        Self { track: 0, standard_notation: true, page_size: PageSize::A4, mix: TrackMixState::default(), tempo_scale: 1.0 }
    }
}

/// Notes of `score` that [`export`] does not write in the format of `extension`.
pub fn export_left_out(score: &Score, extension: &str) -> usize {
    if extension.eq_ignore_ascii_case("musicxml") { guitarcraft_formats::musicxml_left_out(score) } else { 0 }
}

/// The score written in the format of `extension` (case ignored, no dot); `.txt` has 4 bars a line, `.wav` is 44.1 kHz stereo.
/// An out-of-range `track` (page formats) or a bad `tempo_scale` (`.wav`) is an error, not a fallback.
pub fn export(score: &Score, extension: &str, options: &ExportOptions) -> Result<Vec<u8>, String> {
    let extension = extension.to_ascii_lowercase();
    if matches!(extension.as_str(), "txt" | "svg" | "pdf" | "png") && options.track >= score.tracks.len() {
        return Err(format!("Track {} does not exist: the score has {} track(s)", options.track + 1, score.tracks.len()));
    }
    if extension == "wav" && !(MIN_SCALE..=MAX_SCALE).contains(&options.tempo_scale) {
        return Err(format!("Tempo factor must be between {MIN_SCALE} and {MAX_SCALE}, got {}", options.tempo_scale));
    }
    let page = || render(score, options.track, options.standard_notation, options.page_size);
    match extension.as_str() {
        "gp" => guitarcraft_gp_format::write_gp(score).map_err(|e| e.to_string()),
        "musicxml" => Ok(guitarcraft_formats::write_musicxml(score).into_bytes()),
        "txt" => Ok(guitarcraft_export::write_ascii(score, options.track, 4).into_bytes()),
        "svg" => Ok(guitarcraft_export::write_svg(&page()).into_bytes()),
        "pdf" => Ok(guitarcraft_export::write_pdf(&page())),
        "png" => guitarcraft_export::write_png(&page()),
        "mid" => Ok(guitarcraft_playback::write_midi(score)),
        "wav" => Ok(guitarcraft_playback::render_wav(score, guitarcraft_playback::DEFAULT_SAMPLE_RATE, &options.mix, options.tempo_scale)),
        other => Err(format!("Unsupported output extension '.{other}' (use .gp .musicxml .mid .wav .txt .svg .pdf .png)")),
    }
}
