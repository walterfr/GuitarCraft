//! The mixer: mute, solo and volume (0-150 %) per track, as the player takes them. The model has no pan, so there is none here.

use egui::Ui;
use guitarcraft_model::Score;
use guitarcraft_playback::TrackMixState;

const DEFAULT_VOLUME: i32 = 100;
const MAX_VOLUME: i32 = 150;

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct TrackMix {
    pub muted: bool,
    pub solo: bool,
    /// Percent of the track's own level.
    pub volume: i32,
}

impl Default for TrackMix {
    fn default() -> Self {
        Self { muted: false, solo: false, volume: DEFAULT_VOLUME }
    }
}

/// The mix of every track, by track index.
#[derive(Default)]
pub struct Mix {
    tracks: Vec<TrackMix>,
}

impl Mix {
    /// Keeps one entry per track: new tracks start unmuted at 100 %.
    pub fn sync(&mut self, tracks: usize) {
        self.tracks.resize(tracks, TrackMix::default());
    }

    pub fn state(&self) -> TrackMixState {
        let mut state = TrackMixState::default();
        for (i, t) in (0..).zip(&self.tracks) {
            if t.muted {
                state.muted_tracks.insert(i);
            }
            if t.solo {
                state.solo_tracks.insert(i);
            }
            if t.volume != DEFAULT_VOLUME {
                state.track_volumes.insert(i, t.volume as f32 / 100.0);
            }
        }
        state
    }

    /// One row per track; true when the mix changed.
    pub fn show(&mut self, ui: &mut Ui, score: &Score) -> bool {
        self.sync(score.tracks.len());
        let mut changed = false;
        egui::ScrollArea::vertical().auto_shrink([false, true]).show(ui, |ui| {
            for (i, (track, mix)) in score.tracks.iter().zip(&mut self.tracks).enumerate() {
                ui.horizontal(|ui| {
                    ui.label(format!("{}. {}", i + 1, track.name));
                    if let Some(on) = super::toggle(ui, "Mute", ("mute", i), mix.muted) {
                        mix.muted = on;
                        changed = true;
                    }
                    if let Some(on) = super::toggle(ui, "Solo", ("solo", i), mix.solo) {
                        mix.solo = on;
                        changed = true;
                    }
                    if let Some(v) = super::number(ui, "Volume %", mix.volume, 0..=MAX_VOLUME) {
                        mix.volume = v;
                        changed = true;
                    }
                });
            }
        });
        changed
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn solo_silences_the_others_and_volume_scales_the_rest() {
        let mut mix = Mix::default();
        mix.sync(3);
        mix.tracks[0].muted = true;
        mix.tracks[1].solo = true;
        mix.tracks[1].volume = 150;
        let state = mix.state();
        assert!(!state.is_audible(0) && !state.is_audible(2));
        assert!((state.effective_gain(1) - 1.5).abs() < 1e-6);
        assert_eq!(Mix { tracks: vec![TrackMix::default(); 2] }.state(), TrackMixState::default());
    }
}
