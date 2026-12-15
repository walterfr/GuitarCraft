//! What the live player drives: a synthesizer that takes MIDI-like channel messages and renders
//! stereo blocks. Two implement it: the SoundFont sampler and the plucked-string synth.

use guitarcraft_model::TrackFx;

use crate::fx::TrackFxProcessor;

/// Pitch-bend units per semitone: the sequencer writes 8192 ± 2048 per semitone (±4 semitones).
pub const BEND_UNITS_PER_SEMITONE: f64 = 2048.0;

/// Highest channel gain: a track's volume goes up to 1.5 (150 %).
pub const MAX_CHANNEL_GAIN: f32 = 1.5;

/// MIDI channel 10 (0-based 9) plays drums (General MIDI percussion keys).
pub const PERCUSSION_CHANNEL: u8 = 9;

/// A synthesizer at a fixed sample rate. Calls come from the audio thread: no allocation and no
/// locking in `render`, and no method may panic.
pub trait Synth: Send {
    /// Starts `key` (0..=127) on `channel` (0..=15) at `velocity` (1..=127).
    fn note_on(&mut self, channel: u8, key: u8, velocity: u8);
    /// Releases every sounding `key` on `channel`.
    fn note_off(&mut self, channel: u8, key: u8);
    /// General MIDI program (0..=127) for the next notes on `channel`.
    fn program_change(&mut self, channel: u8, program: u8);
    /// 0..=16383, 8192 = no bend; see [`BEND_UNITS_PER_SEMITONE`]. Applies to sounding notes.
    fn pitch_bend(&mut self, channel: u8, value: u16);
    /// Linear gain (0..=[`MAX_CHANNEL_GAIN`]) and pan (-1 left ..= 1 right) of `channel`, applied to sounding notes.
    fn set_channel_mix(&mut self, channel: u8, gain: f32, pan: f32);
    /// Per-channel effect chain (`TrackFx::default()` = neutral bypass, resets any effect state).
    fn set_channel_fx(&mut self, _channel: u8, _fx: &TrackFx) {}
    /// Releases every note now (stop, seek, loop jump).
    fn all_notes_off(&mut self);
    /// Adds the next `left.len()` frames to `left` and `right` (same length).
    fn render(&mut self, left: &mut [f32], right: &mut [f32]);
}

/// Builds a processor for non-neutral `fx`, or `None` when `fx` is neutral/bypass.
pub(crate) fn build_channel_fx(fx: &TrackFx, sample_rate: u32) -> Option<TrackFxProcessor> {
    let finite = |v: f32| if v.is_finite() { v } else { 0.0 };
    let clean = TrackFx {
        low_db: finite(fx.low_db),
        mid_db: finite(fx.mid_db),
        high_db: finite(fx.high_db),
        drive: finite(fx.drive).clamp(0.0, 1.0),
        reverb: finite(fx.reverb).clamp(0.0, 1.0),
    };
    (clean != TrackFx::default()).then(|| TrackFxProcessor::new(clean, sample_rate.max(1)))
}
