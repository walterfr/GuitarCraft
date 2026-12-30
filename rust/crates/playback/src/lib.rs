//! Playback without a GUI: the 960 PPQ sequencer, per-track mix and effects, MIDI and WAV
//! rendering, and the waveform peaks of a backing track.
#![cfg_attr(not(test), deny(clippy::unwrap_used, clippy::expect_used, clippy::panic, clippy::unimplemented, clippy::todo, clippy::unreachable))]

mod fx;
mod midi;
mod player;
mod pluck;
mod sampler;
mod sequencer;
mod synth;
mod wav;
mod waveform;

pub use fx::TrackFxProcessor;
pub use midi::{write_midi, write_midi_sequence};
pub use player::{BackingTrack, MAX_SCALE, MIN_SCALE, MetronomeTickCursor, Player};
pub use pluck::PluckSynth;
pub use sampler::Sampler;
pub use sequencer::{
    BarTickRange, MasterMix, MidiEvent, PPQ, SequencedScore, SpeedTrainerConfig, TrackMixState, beat_at, beat_offset, compute_beat_ticks,
    expand_play_order, format_playback_time, notes_at, sequence, ticks_to_ms, track_fx,
};
pub use synth::{BEND_UNITS_PER_SEMITONE, MAX_CHANNEL_GAIN, PERCUSSION_CHANNEL, Synth};
pub use wav::{DEFAULT_SAMPLE_RATE, render_wav, render_wav_sequence};
pub use waveform::extract_peaks;
