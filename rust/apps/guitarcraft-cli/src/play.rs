//! `play`: the score through the default audio output, then what the audio thread cost.

use guitarcraft_audio_out::AudioOut;
use guitarcraft_engine::Document;
use guitarcraft_playback::{Player, PluckSynth, Sampler, Synth, sequence};
use std::sync::Arc;
use std::time::{Duration, Instant};

fn synth(soundfont: Option<&str>, rate: u32) -> Result<Box<dyn Synth>, String> {
    let Some(path) = soundfont else { return Ok(Box::new(PluckSynth::new(rate))) };
    let bytes = std::fs::read(path).map_err(|e| format!("{path}: {e}"))?;
    let font = craft_sf2::read(&bytes).map_err(|e| format!("{path}: {e}"))?;
    Ok(Box::new(Sampler::new(Arc::new(font), rate)))
}

/// Plays `doc` (with the SoundFont at `soundfont`, else the plucked-string synth) to its end and reports the cost.
pub fn play(doc: &Document, soundfont: Option<&str>) -> Result<String, String> {
    let (out, player) = AudioOut::start(|rate| {
        let mut player = Player::new(synth(soundfont, rate)?, rate);
        player.load(sequence(doc.score()));
        player.play();
        Ok(player)
    })?;
    let started = Instant::now();
    while player.lock().map(|p| !p.is_finished()).unwrap_or(false) {
        std::thread::sleep(Duration::from_millis(50));
    }
    Ok(out.report(started.elapsed()))
}
