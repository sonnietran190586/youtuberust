//! Stereo widening: JamesDSP's `stereoEnhancement.c` over its warped polyphase filterbank.

use super::Effect;
use std::f64::consts::PI;

const BANDS: usize = 5;
const PHASES: usize = 2 * BANDS;
const TAPS: usize = 2 * PHASES;

/// First half of the symmetric prototype filter, from the original `cos_fib_paraunitary1(5, 2, ..)`.
const PROTOTYPE: [f64; TAPS / 2] = [
    -0.0099733636621080965, -0.01673054300679671, -0.012701302289824384, 0.014942637538718074,
    0.076971251531703977, 0.17620142979130649, 0.3033858897784722, 0.43727726104668124,
    0.54965858021502301, 0.61391004396366988,
];

pub struct Widening {
    mix: f32,
    gain: f32,
    warp: f32,
    /// Each band is only computed every `periods[band]` samples.
    periods: [u32; BANDS],
    counters: [u32; BANDS],
    smoothing: [f32; BANDS],
    sums: [f32; BANDS],
    differences: [f32; BANDS],
    prototype: [f32; TAPS],
    modulation: [[f32; PHASES]; BANDS],
    analysis: [[f32; TAPS]; 2],
    synthesis1: [[f32; TAPS]; 2],
    synthesis2: [[f32; TAPS]; 2],
}

impl Widening {
    /// `mix` runs from 0 (centre only) over 0.5 (unchanged) to 1 (sides only).
    pub fn new(mix: f32, sample_rate: f64) -> Self {
        let mix = mix.clamp(0.0, 1.0);
        let warp = (1.048 * (2.0 / PI * (0.07212 * sample_rate / 1000.0).atan()).sqrt() - 0.1957)
            .min(0.99);
        let periods = periods(-warp);
        Self {
            mix,
            gain: if mix > 0.5 { 3.0 - mix * 2.0 } else { mix * 2.0 + 1.0 },
            warp: warp as f32,
            periods,
            counters: periods,
            smoothing: periods.map(|p| {
                let rate = sample_rate as f32 / p as f32;
                1.0 - 10f32.powf(0.5f32.log10() / (1.2 / 1000.0) / rate)
            }),
            sums: [0.0; BANDS],
            differences: [0.0; BANDS],
            prototype: std::array::from_fn(|i| {
                let h = PROTOTYPE[i.min(TAPS - 1 - i)] as f32;
                if i / PHASES % 2 == 1 { -h } else { h }
            }),
            modulation: std::array::from_fn(|band| {
                std::array::from_fn(|i| {
                    let shift = if band % 2 == 0 { PI / 4.0 } else { -PI / 4.0 };
                    let step = (2.0 * band as f64 + 1.0) * PI / (2.0 * BANDS as f64);
                    (2.0 * (step * (i as f64 - (TAPS as f64 - 1.0) / 2.0) + shift).cos()) as f32
                })
            }),
            analysis: [[0.0; TAPS]; 2],
            synthesis1: [[0.0; TAPS]; 2],
            synthesis2: [[0.0; TAPS]; 2],
        }
    }

    fn analyse(&mut self, ch: usize, x: f32) -> [f32; BANDS] {
        let line = &mut self.analysis[ch];
        let mut previous = std::mem::replace(&mut line[0], x);
        let mut value = x;
        for slot in &mut line[1..] {
            let old = *slot;
            value = (old - value) * self.warp + previous;
            previous = old;
            *slot = value;
        }
        let mut bands = [0.0; BANDS];
        for i in 0..PHASES {
            let folded = line[i] * self.prototype[i] + line[i + PHASES] * self.prototype[i + PHASES];
            for (band, out) in bands.iter_mut().enumerate() {
                *out += self.modulation[band][i] * folded;
            }
        }
        std::array::from_fn(|band| bands[band] * self.periods[band] as f32)
    }

    fn synthesise(&mut self, ch: usize, bands: &[f32; BANDS], due: &[bool; BANDS]) -> f32 {
        let mut taps = [0.0; TAPS];
        for i in 0..PHASES {
            let mut x = 0.0;
            for band in 0..BANDS {
                if due[band] {
                    x += self.modulation[band][i] * bands[band];
                }
            }
            taps[i] = x * self.prototype[i];
            taps[i + PHASES] = x * self.prototype[i + PHASES];
        }
        let mut value = taps[0];
        for i in 0..TAPS - 1 {
            let previous = std::mem::replace(&mut self.synthesis1[ch][i], value);
            value = (self.synthesis2[ch][i] - value) * self.warp + previous;
            self.synthesis2[ch][i] = value;
            value += taps[i + 1];
        }
        value / (4 * BANDS) as f32
    }
}

impl Effect for Widening {
    fn process(&mut self, samples: &mut [f32]) {
        for frame in samples.chunks_exact_mut(2) {
            let mut left = self.analyse(0, frame[0]);
            let mut right = self.analyse(1, frame[1]);
            let due = std::array::from_fn(|band| self.counters[band] == self.periods[band]);
            for band in (0..BANDS).filter(|&band| due[band]) {
                let sum = left[band] + right[band];
                let difference = left[band] - right[band];
                let a = self.smoothing[band];
                self.sums[band] = self.sums[band] * (1.0 - a) + sum * sum * a;
                self.differences[band] =
                    self.differences[band] * (1.0 - a) + difference * difference * a;
                let centre = if sum * sum > f32::EPSILON {
                    (0.5 - (self.differences[band] / self.sums[band]).sqrt() * 0.5) * sum
                } else {
                    0.0
                };
                for x in [&mut left[band], &mut right[band]] {
                    *x = (*x - centre) * self.mix + centre * (1.0 - self.mix);
                }
            }
            frame[0] = self.synthesise(0, &left, &due) * self.gain;
            frame[1] = self.synthesise(1, &right, &due) * self.gain;
            for (counter, period) in self.counters.iter_mut().zip(self.periods) {
                *counter = if *counter >= period { 1 } else { *counter + 1 };
            }
        }
    }
}

/// `subsamplingCal`: the slowest rate that keeps each warped band free of aliasing.
fn periods(warp: f64) -> [u32; BANDS] {
    let warped = |w: f64| (w - 2.0 * (warp * w.sin() / (warp * w.cos() - 1.0)).atan()) / (2.0 * PI);
    let edge = |i: usize| warped(PI * i as f64 / BANDS as f64);
    std::array::from_fn(|band| {
        let (low, high) = match band {
            0 => (edge(0), warped(1.5 * PI / BANDS as f64)),
            b if b == BANDS - 1 => (edge(b - 1), edge(b + 1)),
            b => (edge(b - 1), edge(b + 2)),
        };
        // Bands reaching down to 0 Hz run at the full rate: the original computes 0 / 0 for them.
        if low <= 0.0 {
            return 1;
        }
        let width = high - low;
        let mut period = 1;
        for n in 0..(high / width) as u32 {
            let upper = (f64::from(n + 1) / (2.0 * high)) as u32;
            let lower = (f64::from(n) / (2.0 * low)).ceil().max(1.0) as u32;
            for candidate in lower..=upper {
                if f64::from(candidate) * width <= 0.5 {
                    period = period.max(candidate);
                }
            }
        }
        period
    })
}
