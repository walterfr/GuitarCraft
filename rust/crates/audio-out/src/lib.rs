//! The default audio output: a [`Player`] rendered on the audio thread through storytold's `cpal`, and what that
//! thread cost.
#![cfg_attr(not(test), deny(clippy::unwrap_used, clippy::expect_used, clippy::panic, clippy::unimplemented, clippy::todo, clippy::unreachable))]

use cpal::traits::{DeviceTrait, HostTrait, StreamTrait};
use guitarcraft_playback::Player;
use std::sync::atomic::{AtomicU64, Ordering};
use std::sync::{Arc, Mutex};
use std::time::{Duration, Instant};

/// Frames rendered per step inside one device callback; the buffers are allocated once, before the stream starts.
const CHUNK: usize = 4096;

/// What the audio thread measured.
#[derive(Default)]
struct Stats {
    callbacks: AtomicU64,
    frames: AtomicU64,
    busy_ns: AtomicU64,
    worst_ns: AtomicU64,
    worst_frames: AtomicU64,
    latency_us: AtomicU64,
    skipped: AtomicU64,
}

/// The player and its scratch buffers, owned by the audio callback.
struct Render {
    player: Arc<Mutex<Player>>,
    left: Vec<f32>,
    right: Vec<f32>,
}

impl Render {
    fn new(player: Arc<Mutex<Player>>) -> Self {
        Render { player, left: vec![0.0; CHUNK], right: vec![0.0; CHUNK] }
    }

    /// Fills interleaved `data` of `channels` channels: stereo as is, mono as the mean, extra channels silent.
    fn fill<T: cpal::SizedSample + cpal::FromSample<f32>>(&mut self, data: &mut [T], channels: usize) -> bool {
        let Ok(mut player) = self.player.try_lock() else {
            data.fill(T::EQUILIBRIUM);
            return false;
        };
        for out in data.chunks_mut(CHUNK * channels) {
            let frames = out.len() / channels;
            let (Some(left), Some(right)) = (self.left.get_mut(..frames), self.right.get_mut(..frames)) else { return true };
            player.render(left, right);
            for ((frame, &l), &r) in out.chunks_mut(channels).zip(left.iter()).zip(right.iter()) {
                for (c, sample) in frame.iter_mut().enumerate() {
                    let value = match (channels, c) {
                        (1, _) => (l + r) * 0.5,
                        (_, 0) => l,
                        (_, 1) => r,
                        _ => 0.0,
                    };
                    *sample = T::from_sample(value.clamp(-1.0, 1.0));
                }
            }
        }
        true
    }
}

fn stream<T: cpal::SizedSample + cpal::FromSample<f32>>(
    device: &cpal::Device,
    config: &cpal::StreamConfig,
    mut render: Render,
    stats: Arc<Stats>,
) -> Result<cpal::Stream, String> {
    let channels = usize::from(config.channels).max(1);
    let errors = Arc::clone(&stats);
    device
        .build_output_stream(
            *config,
            move |data: &mut [T], info: &cpal::OutputCallbackInfo| {
                let started = Instant::now();
                if !render.fill(data, channels) {
                    stats.skipped.fetch_add(1, Ordering::Relaxed);
                }
                let busy = u64::try_from(started.elapsed().as_nanos()).unwrap_or(u64::MAX);
                let frames = (data.len() / channels) as u64;
                stats.callbacks.fetch_add(1, Ordering::Relaxed);
                stats.frames.fetch_add(frames, Ordering::Relaxed);
                stats.busy_ns.fetch_add(busy, Ordering::Relaxed);
                if busy > stats.worst_ns.fetch_max(busy, Ordering::Relaxed) {
                    stats.worst_frames.store(frames, Ordering::Relaxed);
                }
                let t = info.timestamp();
                if let Some(ahead) = t.playback.checked_duration_since(t.callback) {
                    stats.latency_us.store(u64::try_from(ahead.as_micros()).unwrap_or(u64::MAX), Ordering::Relaxed);
                }
            },
            move |_e: cpal::Error| {
                errors.skipped.fetch_add(1, Ordering::Relaxed);
            },
            None,
        )
        .map_err(|e| format!("Cannot open the audio output: {e}"))
}

/// A running output stream. Dropping it stops the sound.
pub struct AudioOut {
    _stream: cpal::Stream,
    stats: Arc<Stats>,
    rate: u32,
    channels: u16,
}

impl AudioOut {
    /// Opens the default output and starts rendering the player `make` builds for the device's sample rate.
    pub fn start(make: impl FnOnce(u32) -> Result<Player, String>) -> Result<(AudioOut, Arc<Mutex<Player>>), String> {
        let device = cpal::default_host().default_output_device().ok_or("No audio output device")?;
        let supported = device.default_output_config().map_err(|e| format!("Cannot read the audio output's format: {e}"))?;
        let format = supported.sample_format();
        let config: cpal::StreamConfig = supported.into();
        let player = Arc::new(Mutex::new(make(config.sample_rate)?));
        let render = Render::new(Arc::clone(&player));
        let stats = Arc::new(Stats::default());
        let stream = match format {
            cpal::SampleFormat::I16 => stream::<i16>(&device, &config, render, Arc::clone(&stats)),
            cpal::SampleFormat::I32 => stream::<i32>(&device, &config, render, Arc::clone(&stats)),
            cpal::SampleFormat::F32 => stream::<f32>(&device, &config, render, Arc::clone(&stats)),
            other => return Err(format!("The audio output uses {other} samples, which this player does not write")),
        }?;
        stream.play().map_err(|e| format!("Cannot start the audio output: {e}"))?;
        Ok((AudioOut { _stream: stream, stats, rate: config.sample_rate, channels: config.channels }, player))
    }

    /// The device's sample rate.
    pub fn sample_rate(&self) -> u32 {
        self.rate
    }

    /// What the audio thread cost so far, for `wall` of playing.
    pub fn report(&self, wall: Duration) -> String {
        let stats = &self.stats;
        let rate = self.rate;
        let get = |a: &AtomicU64| a.load(Ordering::Relaxed);
        let (callbacks, frames, busy) = (get(&stats.callbacks), get(&stats.frames), get(&stats.busy_ns));
        let audio_s = frames as f64 / f64::from(rate.max(1));
        let worst_block_s = get(&stats.worst_frames) as f64 / f64::from(rate.max(1));
        let worst_share = if worst_block_s > 0.0 { get(&stats.worst_ns) as f64 / 1e9 / worst_block_s * 100.0 } else { 0.0 };
        format!(
            "Played {audio_s:.1} s in {:.1} s at {rate} Hz, {} channels.\n\
             Audio thread: {callbacks} callbacks of {} frames on average, {:.2} % of real time on average, \
             {worst_share:.1} % in the slowest callback; {} callbacks skipped or failed.\n\
             Output latency: {:.1} ms (device buffer to speaker, as the driver reports it).\n",
            wall.as_secs_f64(),
            self.channels,
            frames.checked_div(callbacks).unwrap_or(0),
            if audio_s > 0.0 { busy as f64 / 1e9 / audio_s * 100.0 } else { 0.0 },
            get(&stats.skipped),
            get(&stats.latency_us) as f64 / 1000.0,
        )
    }
}

/// Mono samples the microphone stream keeps: enough for the lowest bass note at any rate.
const INPUT_KEEP: usize = 16384;

/// The default input device, recording into a sliding window of the latest mono samples. Dropping it stops the capture.
pub struct AudioIn {
    _stream: cpal::Stream,
    window: Arc<Mutex<Vec<f32>>>,
    rate: u32,
}

fn input_stream<T: cpal::SizedSample>(
    device: &cpal::Device,
    config: &cpal::StreamConfig,
    window: Arc<Mutex<Vec<f32>>>,
    failed: Arc<AtomicU64>,
) -> Result<cpal::Stream, String>
where
    f32: cpal::FromSample<T>,
{
    let channels = usize::from(config.channels).max(1);
    device
        .build_input_stream(
            *config,
            move |data: &[T], _: &cpal::InputCallbackInfo| {
                let Ok(mut window) = window.try_lock() else { return };
                push_mono(&mut window, data.iter().map(|&s| <f32 as cpal::FromSample<T>>::from_sample_(s)), channels);
            },
            move |_e: cpal::Error| {
                failed.fetch_add(1, Ordering::Relaxed);
            },
            None,
        )
        .map_err(|e| format!("Cannot open the microphone: {e}"))
}

/// Appends the mean of each `channels`-wide frame to `window`, keeping the latest [`INPUT_KEEP`].
fn push_mono(window: &mut Vec<f32>, samples: impl Iterator<Item = f32>, channels: usize) {
    let mut frame = 0.0;
    let mut seen = 0;
    for s in samples {
        frame += s;
        seen += 1;
        if seen == channels {
            window.push(frame / channels as f32);
            frame = 0.0;
            seen = 0;
        }
    }
    if let Some(excess) = window.len().checked_sub(INPUT_KEEP).filter(|&e| e > 0) {
        window.drain(..excess);
    }
}

impl AudioIn {
    /// Opens the default input device. Errors say what is missing: no device, or the system refusing access.
    pub fn start() -> Result<AudioIn, String> {
        let device = cpal::default_host().default_input_device().ok_or("No microphone found")?;
        let supported = device.default_input_config().map_err(|e| format!("Cannot read the microphone's format (is access allowed?): {e}"))?;
        let format = supported.sample_format();
        let config: cpal::StreamConfig = supported.into();
        let window = Arc::new(Mutex::new(Vec::with_capacity(INPUT_KEEP + 4096)));
        let failed = Arc::new(AtomicU64::new(0));
        let stream = match format {
            cpal::SampleFormat::I16 => input_stream::<i16>(&device, &config, Arc::clone(&window), failed),
            cpal::SampleFormat::I32 => input_stream::<i32>(&device, &config, Arc::clone(&window), failed),
            cpal::SampleFormat::F32 => input_stream::<f32>(&device, &config, Arc::clone(&window), failed),
            other => return Err(format!("The microphone uses {other} samples, which this tuner does not read")),
        }?;
        stream.play().map_err(|e| format!("Cannot start the microphone (is access allowed?): {e}"))?;
        Ok(AudioIn { _stream: stream, window, rate: config.sample_rate })
    }

    /// The device's sample rate.
    pub fn sample_rate(&self) -> u32 {
        self.rate
    }

    /// The latest `count` mono samples (fewer until that many arrived).
    pub fn latest(&self, count: usize) -> Vec<f32> {
        let Ok(window) = self.window.lock() else { return Vec::new() };
        window.get(window.len().saturating_sub(count)..).map(<[f32]>::to_vec).unwrap_or_default()
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use guitarcraft_playback::{PluckSynth, sequence};

    #[test]
    fn the_input_window_averages_channels_and_keeps_only_the_latest() {
        let mut window = Vec::new();
        push_mono(&mut window, [1.0, 3.0, 5.0, 7.0].into_iter(), 2);
        assert_eq!(window, [2.0, 6.0]);
        push_mono(&mut window, (0..INPUT_KEEP).map(|i| i as f32), 1);
        assert_eq!(window.len(), INPUT_KEEP);
        assert_eq!(window.last().copied(), Some((INPUT_KEEP - 1) as f32));
    }

    #[test]
    fn fill_writes_both_sides_of_every_frame_and_folds_mono() {
        let fixture = guitarcraft_testkit::fixtures().into_iter().find(|f| f.name == "gp5_v510_solo.gp5").unwrap();
        let mut player = Player::new(Box::new(PluckSynth::new(8000)), 8000);
        player.load(sequence(&fixture.score));
        player.play();
        let player = Arc::new(Mutex::new(player));
        let mut render = Render::new(Arc::clone(&player));
        // More than one chunk, with a partial last chunk.
        let mut stereo = vec![0.0_f32; (CHUNK * 2 + 100) * 2];
        assert!(render.fill(&mut stereo, 2));
        assert!(stereo.chunks(2).skip(CHUNK + 50).any(|f| f[0] != 0.0 && f[1] != 0.0), "the second chunk sounds on both sides");
        let mut mono = vec![0_i16; CHUNK];
        assert!(render.fill(&mut mono, 1));
        assert!(mono.iter().any(|&s| s != 0));
        let _held = player.lock().unwrap();
        let mut busy = vec![1.0_f32; 64];
        assert!(!render.fill(&mut busy, 2));
        assert!(busy.iter().all(|&s| s == 0.0), "a busy player gives silence, not stale samples");
    }
}
