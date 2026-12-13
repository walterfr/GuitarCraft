use crate::{TunerReading, frequency_to_reading};

const SILENCE_RMS_THRESHOLD: f32 = 0.008;
const FALLBACK_CMND_THRESHOLD: f32 = 0.35;

/// YIN fundamental-frequency detector for one mono buffer.
#[derive(Clone, Debug)]
pub struct YinPitchDetector {
    pub sample_rate: i32,
    pub threshold: f32,
    pub min_freq_hz: f32,
    pub max_freq_hz: f32,
}

impl Default for YinPitchDetector {
    fn default() -> Self {
        Self { sample_rate: 44100, threshold: 0.15, min_freq_hz: 35.0, max_freq_hz: 1400.0 }
    }
}

impl YinPitchDetector {
    /// `None` for silence, a too short buffer or a signal that is not periodic enough.
    pub fn detect(&self, samples: &[f32], a4_hz: f32) -> Option<TunerReading> {
        let n = i64::try_from(samples.len()).ok()?;
        if n < 64 || self.sample_rate <= 0 {
            return None;
        }
        let sum_sq: f64 = samples.iter().map(|&s| f64::from(s) * f64::from(s)).sum();
        if ((sum_sq / n as f64).sqrt() as f32) < SILENCE_RMS_THRESHOLD {
            return None;
        }

        let sr = self.sample_rate as f32;
        let min_tau = ((sr / self.max_freq_hz) as i64).max(2);
        let desired_max_tau = (sr / self.min_freq_hz) as i64;
        // Keep windowSize >= 25% of buffer (or >= 128) while allowing low-frequency lag up to desiredMaxTau.
        let max_tau = desired_max_tau.min(n - 128.max(n / 4));
        if max_tau <= min_tau + 2 {
            return None;
        }
        let window = (n - max_tau).min(n / 2).max(1);

        let cmnd = cumulative_mean_normalized_difference(samples, max_tau as usize, window as usize);
        let (min_tau, max_tau) = (min_tau as usize, max_tau as usize);
        let best_tau = self.pick_tau(&cmnd, min_tau, max_tau)?;

        let refined = parabolic_interpolate(&cmnd, best_tau, max_tau);
        if refined <= 0.0 {
            return None;
        }
        let freq_hz = sr / refined;
        if freq_hz < self.min_freq_hz || freq_hz > self.max_freq_hz {
            return None;
        }
        let clarity = (1.0 - cmnd.get(best_tau).copied().unwrap_or(1.0)).clamp(0.0, 1.0);
        Some(frequency_to_reading(freq_hz, clarity, a4_hz))
    }

    fn pick_tau(&self, cmnd: &[f32], min_tau: usize, max_tau: usize) -> Option<usize> {
        // First local minimum below threshold.
        let at = |t: usize| cmnd.get(t).copied().unwrap_or(1.0);
        if let Some(first) = (min_tau..=max_tau).find(|&t| at(t) < self.threshold) {
            let mut tau = first;
            while tau < max_tau && at(tau + 1) < at(tau) {
                tau += 1;
            }
            return Some(tau);
        }
        // Fallback to the global minimum if periodic enough.
        let mut best = min_tau;
        let mut best_val = at(min_tau);
        for t in (min_tau + 1)..max_tau {
            if at(t) < best_val {
                best_val = at(t);
                best = t;
            }
        }
        (best_val < FALLBACK_CMND_THRESHOLD).then_some(best)
    }
}

/// Step 2 and 3 of YIN: squared difference per lag, normalised by its running mean.
fn cumulative_mean_normalized_difference(samples: &[f32], max_tau: usize, window: usize) -> Vec<f32> {
    let mut cmnd = vec![0.0_f32; max_tau + 1];
    cmnd[0] = 1.0;
    let mut running_sum = 0.0_f64;
    for (tau, slot) in cmnd.iter_mut().enumerate().skip(1) {
        let sum: f64 = samples
            .iter()
            .zip(samples.iter().skip(tau))
            .take(window)
            .map(|(&a, &b)| {
                let d = f64::from(a) - f64::from(b);
                d * d
            })
            .sum();
        running_sum += sum;
        *slot = if running_sum > 0.0 { ((sum * tau as f64) / running_sum) as f32 } else { 1.0 };
    }
    cmnd
}

fn parabolic_interpolate(cmnd: &[f32], tau: usize, max_tau: usize) -> f32 {
    if tau <= 1 || tau >= max_tau {
        return tau as f32;
    }
    let (s0, s1, s2) = (cmnd[tau - 1], cmnd[tau], cmnd[tau + 1]);
    let denom = 2.0 * (s0 - 2.0 * s1 + s2);
    if denom.abs() < 1e-12 {
        return tau as f32;
    }
    tau as f32 + ((s0 - s2) / denom).clamp(-0.5, 0.5)
}
