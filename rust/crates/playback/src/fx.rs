//! Stateful per-track effect chain: overdrive (tanh soft clip + makeup) -> 3-band EQ (RBJ low shelf 200 Hz,
//! peak 1 kHz, high shelf 4 kHz) -> Freeverb-style reverb (8 parallel damped combs + 4 series allpasses per side).
//! One processor per track; all-zero `TrackFx` is a bypass (identity).

use guitarcraft_model::TrackFx;
use std::f64::consts::PI;

const FEEDBACK: f32 = 0.84;
const DAMP: f32 = 0.2;
const INPUT_GAIN: f32 = 0.015;
const REVERB_WET_SCALE: f32 = 3.0;
const STEREO_SPREAD: usize = 23;
const COMB_TUNING: [usize; 8] = [1116, 1188, 1277, 1356, 1422, 1491, 1557, 1617];
const ALLPASS_TUNING: [usize; 4] = [556, 441, 341, 225];

pub struct TrackFxProcessor {
    drive: f32,
    drive_gain: f64,
    drive_makeup: f64,
    reverb_mix: f32,
    eq_l: Vec<Biquad>,
    eq_r: Vec<Biquad>,
    reverb: Option<Reverb>,
}

impl TrackFxProcessor {
    pub fn new(fx: TrackFx, sample_rate: u32) -> Self {
        let drive = fx.drive.clamp(0.0, 1.0);
        let drive_gain = 1.0 + f64::from(drive) * 24.0;
        let reverb_mix = fx.reverb.clamp(0.0, 1.0);
        Self {
            drive,
            drive_gain,
            drive_makeup: 1.0 / (drive_gain * 0.35).tanh(),
            reverb_mix,
            eq_l: build_eq(&fx, sample_rate),
            eq_r: build_eq(&fx, sample_rate),
            reverb: (reverb_mix > 0.0).then(|| Reverb::new(sample_rate)),
        }
    }

    /// Processes one stereo frame, returning `(left, right)`.
    pub fn process_frame(&mut self, l: f32, r: f32) -> (f32, f32) {
        let mut a = f64::from(l);
        let mut b = f64::from(r);
        if self.drive > 0.0 {
            a = (a * self.drive_gain).tanh() * self.drive_makeup;
            b = (b * self.drive_gain).tanh() * self.drive_makeup;
        }
        for f in &mut self.eq_l {
            a = f.process(a);
        }
        for f in &mut self.eq_r {
            b = f.process(b);
        }
        let mut ol = a as f32;
        let mut or = b as f32;
        if let Some(rv) = &mut self.reverb {
            let (wet_l, wet_r) = rv.process(ol, or);
            let dry = 1.0 - 0.5 * self.reverb_mix;
            let wet = self.reverb_mix * REVERB_WET_SCALE;
            ol = ol * dry + wet_l * wet;
            or = or * dry + wet_r * wet;
        }
        (ol, or)
    }

    /// In-place block processing; `right` `None` = mono (only `left` is touched).
    pub fn process(&mut self, left: &mut [f32], mut right: Option<&mut [f32]>) {
        for (i, l) in left.iter_mut().enumerate() {
            let r_in = right.as_ref().and_then(|r| r.get(i).copied()).unwrap_or(*l);
            let (out_l, out_r) = self.process_frame(*l, r_in);
            *l = out_l;
            if let Some(slot) = right.as_mut().and_then(|r| r.get_mut(i)) {
                *slot = out_r;
            }
        }
    }
}

fn build_eq(fx: &TrackFx, sample_rate: u32) -> Vec<Biquad> {
    let db = |v: f32| f64::from(v.clamp(-12.0, 12.0));
    let mut eq = Vec::new();
    if fx.low_db != 0.0 {
        eq.push(Biquad::low_shelf(sample_rate, 200.0, db(fx.low_db)));
    }
    if fx.mid_db != 0.0 {
        eq.push(Biquad::peak(sample_rate, 1000.0, 0.7, db(fx.mid_db)));
    }
    if fx.high_db != 0.0 {
        eq.push(Biquad::high_shelf(sample_rate, 4000.0, db(fx.high_db)));
    }
    eq
}

struct Biquad {
    nb0: f64,
    nb1: f64,
    nb2: f64,
    na1: f64,
    na2: f64,
    z1: f64,
    z2: f64,
}

impl Biquad {
    fn new(b: [f64; 3], a: [f64; 3]) -> Self {
        let a0 = a[0];
        Self { nb0: b[0] / a0, nb1: b[1] / a0, nb2: b[2] / a0, na1: a[1] / a0, na2: a[2] / a0, z1: 0.0, z2: 0.0 }
    }

    fn process(&mut self, x: f64) -> f64 {
        let y = self.nb0 * x + self.z1;
        self.z1 = self.nb1 * x - self.na1 * y + self.z2;
        self.z2 = self.nb2 * x - self.na2 * y;
        y
    }

    /// Shared RBJ shelf terms: `(a, cos w, 2 sqrt(a) alpha)`.
    fn shelf_terms(sr: u32, f0: f64, db: f64) -> (f64, f64, f64) {
        let a = 10.0_f64.powf(db / 40.0);
        let w = 2.0 * PI * f0 / f64::from(sr);
        let alpha = w.sin() / 2.0 * 2.0_f64.sqrt();
        (a, w.cos(), 2.0 * a.sqrt() * alpha)
    }

    fn low_shelf(sr: u32, f0: f64, db: f64) -> Self {
        let (a, cs, t) = Self::shelf_terms(sr, f0, db);
        Self::new(
            [a * ((a + 1.0) - (a - 1.0) * cs + t), 2.0 * a * ((a - 1.0) - (a + 1.0) * cs), a * ((a + 1.0) - (a - 1.0) * cs - t)],
            [(a + 1.0) + (a - 1.0) * cs + t, -2.0 * ((a - 1.0) + (a + 1.0) * cs), (a + 1.0) + (a - 1.0) * cs - t],
        )
    }

    fn high_shelf(sr: u32, f0: f64, db: f64) -> Self {
        let (a, cs, t) = Self::shelf_terms(sr, f0, db);
        Self::new(
            [a * ((a + 1.0) + (a - 1.0) * cs + t), -2.0 * a * ((a - 1.0) + (a + 1.0) * cs), a * ((a + 1.0) + (a - 1.0) * cs - t)],
            [(a + 1.0) - (a - 1.0) * cs + t, 2.0 * ((a - 1.0) - (a + 1.0) * cs), (a + 1.0) - (a - 1.0) * cs - t],
        )
    }

    fn peak(sr: u32, f0: f64, q: f64, db: f64) -> Self {
        let a = 10.0_f64.powf(db / 40.0);
        let w = 2.0 * PI * f0 / f64::from(sr);
        let cs = w.cos();
        let alpha = w.sin() / (2.0 * q);
        Self::new([1.0 + alpha * a, -2.0 * cs, 1.0 - alpha * a], [1.0 + alpha / a, -2.0 * cs, 1.0 - alpha / a])
    }
}

struct Comb {
    buf: Vec<f32>,
    idx: usize,
    store: f32,
}

impl Comb {
    fn new(size: usize) -> Self {
        Self { buf: vec![0.0; size], idx: 0, store: 0.0 }
    }

    fn process(&mut self, x: f32) -> f32 {
        let o = self.buf[self.idx];
        self.store = o * (1.0 - DAMP) + self.store * DAMP;
        self.buf[self.idx] = x + self.store * FEEDBACK;
        self.idx += 1;
        if self.idx >= self.buf.len() {
            self.idx = 0;
        }
        o
    }
}

struct Allpass {
    buf: Vec<f32>,
    idx: usize,
}

impl Allpass {
    fn new(size: usize) -> Self {
        Self { buf: vec![0.0; size], idx: 0 }
    }

    fn process(&mut self, x: f32) -> f32 {
        let b = self.buf[self.idx];
        self.buf[self.idx] = x + b * 0.5;
        self.idx += 1;
        if self.idx >= self.buf.len() {
            self.idx = 0;
        }
        b - x
    }
}

struct Reverb {
    combs_l: Vec<Comb>,
    combs_r: Vec<Comb>,
    all_l: Vec<Allpass>,
    all_r: Vec<Allpass>,
}

impl Reverb {
    fn new(sample_rate: u32) -> Self {
        let scale = f64::from(sample_rate) / 44100.0;
        let n = |len: usize| ((len as f64 * scale) as usize).max(1);
        Self {
            combs_l: COMB_TUNING.iter().map(|&t| Comb::new(n(t))).collect(),
            combs_r: COMB_TUNING.iter().map(|&t| Comb::new(n(t + STEREO_SPREAD))).collect(),
            all_l: ALLPASS_TUNING.iter().map(|&t| Allpass::new(n(t))).collect(),
            all_r: ALLPASS_TUNING.iter().map(|&t| Allpass::new(n(t + STEREO_SPREAD))).collect(),
        }
    }

    /// Returns the wet `(left, right)` for one input frame.
    fn process(&mut self, l: f32, r: f32) -> (f32, f32) {
        let input = (l + r) * INPUT_GAIN;
        let mut a = 0.0_f32;
        let mut b = 0.0_f32;
        for c in &mut self.combs_l {
            a += c.process(input);
        }
        for c in &mut self.combs_r {
            b += c.process(input);
        }
        for p in &mut self.all_l {
            a = p.process(a);
        }
        for p in &mut self.all_r {
            b = p.process(b);
        }
        (a, b)
    }
}
