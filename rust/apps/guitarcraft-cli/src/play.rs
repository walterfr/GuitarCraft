//! `play`: the score through the default audio output, then what the audio thread cost.
// ponytail: device code lives in the CLI until the desktop app needs it too; then move it to its own crate.

use cpal::traits::{DeviceTrait, HostTrait, StreamTrait};
use guitarcraft_engine::Document;
use guitarcraft_playback::{Player, PluckSynth, Sampler, Synth, sequence};
use std::sync::atomic::{AtomicU64, Ordering};
use std::sync::{Arc, Mutex};
use std::time::{Duration, Instant};

/// Frames rendered per step inside one device callback; the buffers are allocated once, here.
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

fn synth(soundfont: Option<&str>, rate: u32) -> Result<Box<dyn Synth>, String> {
    let Some(path) = soundfont else { return Ok(Box::new(PluckSynth::new(rate))) };
    let bytes = std::fs::read(path).map_err(|e| format!("{path}: {e}"))?;
    let font = craft_sf2::read(&bytes).map_err(|e| format!("{path}: {e}"))?;
    Ok(Box::new(Sampler::new(Arc::new(font), rate)))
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

/// Plays `doc` (with the SoundFont at `soundfont`, else the plucked-string synth) to its end and reports the cost.
pub fn play(doc: &Document, soundfont: Option<&str>) -> Result<String, String> {
    let device = cpal::default_host().default_output_device().ok_or("No audio output device")?;
    let supported = device.default_output_config().map_err(|e| format!("Cannot read the audio output's format: {e}"))?;
    let format = supported.sample_format();
    let config: cpal::StreamConfig = supported.into();
    let rate = config.sample_rate;
    let mut player = Player::new(synth(soundfont, rate)?, rate);
    player.load(sequence(doc.score()));
    player.play();
    let player = Arc::new(Mutex::new(player));
    let render = Render { player: Arc::clone(&player), left: vec![0.0; CHUNK], right: vec![0.0; CHUNK] };
    let stats = Arc::new(Stats::default());
    let stream = match format {
        cpal::SampleFormat::I16 => stream::<i16>(&device, &config, render, Arc::clone(&stats)),
        cpal::SampleFormat::I32 => stream::<i32>(&device, &config, render, Arc::clone(&stats)),
        cpal::SampleFormat::F32 => stream::<f32>(&device, &config, render, Arc::clone(&stats)),
        other => return Err(format!("The audio output uses {other} samples, which this player does not write")),
    }?;
    stream.play().map_err(|e| format!("Cannot start the audio output: {e}"))?;
    let started = Instant::now();
    while player.lock().map(|p| !p.is_finished()).unwrap_or(false) {
        std::thread::sleep(Duration::from_millis(50));
    }
    drop(stream);
    Ok(report(&stats, rate, config.channels, started.elapsed()))
}

fn report(stats: &Stats, rate: u32, channels: u16, wall: Duration) -> String {
    let get = |a: &AtomicU64| a.load(Ordering::Relaxed);
    let (callbacks, frames, busy) = (get(&stats.callbacks), get(&stats.frames), get(&stats.busy_ns));
    let audio_s = frames as f64 / f64::from(rate.max(1));
    let worst_block_s = get(&stats.worst_frames) as f64 / f64::from(rate.max(1));
    let worst_share = if worst_block_s > 0.0 { get(&stats.worst_ns) as f64 / 1e9 / worst_block_s * 100.0 } else { 0.0 };
    format!(
        "Played {audio_s:.1} s in {:.1} s at {rate} Hz, {channels} channels.\n\
         Audio thread: {callbacks} callbacks of {} frames on average, {:.2} % of real time on average, \
         {worst_share:.1} % in the slowest callback; {} callbacks skipped or failed.\n\
         Output latency: {:.1} ms (device buffer to speaker, as the driver reports it).\n",
        wall.as_secs_f64(),
        frames.checked_div(callbacks).unwrap_or(0),
        if audio_s > 0.0 { busy as f64 / 1e9 / audio_s * 100.0 } else { 0.0 },
        get(&stats.skipped),
        get(&stats.latency_us) as f64 / 1000.0,
    )
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn fill_writes_both_sides_of_every_frame_and_folds_mono() {
        let fixture = guitarcraft_testkit::fixtures().into_iter().find(|f| f.name == "gp5_v510_solo.gp5").unwrap();
        let doc = Document::new(fixture.score);
        let mut player = Player::new(Box::new(PluckSynth::new(8000)), 8000);
        player.load(sequence(doc.score()));
        player.play();
        let player = Arc::new(Mutex::new(player));
        let mut render = Render { player: Arc::clone(&player), left: vec![0.0; CHUNK], right: vec![0.0; CHUNK] };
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
