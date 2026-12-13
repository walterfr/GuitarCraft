//! Playback without a GUI: the 960 PPQ sequencer, per-track mix and effects, MIDI and WAV
//! rendering, and the waveform peaks of a backing track.

mod fx;
mod midi;
mod sequencer;
mod waveform;

pub use fx::TrackFxProcessor;
pub use waveform::extract_peaks;
