//! Dynamic bass boost: JamesDSP's `dbb.c`. A peaking filter follows the loudest bass frequency.

use super::{oversample::Oversampler, Effect};
use std::f64::consts::PI;

const POINTS: usize = 16;
const BINS: usize = POINTS / 2 + 1;

pub struct BassBoost {
    max_gain_db: f32,
    sample_rate: f64,
    detector: Oversampler,
    position: usize,
    /// The latest `POINTS` samples at the low rate, newest first.
    history: [f32; POINTS],
    cosines: [f32; POINTS],
    bin_width: f32,
    frequency_smoothing: f32,
    gain_smoothing: f32,
    frequency: f32,
    boost_db: f32,
    delay: Box<[[f32; 2]]>,
    delay_position: usize,
    g: f32,
    r: f32,
    k: f32,
    z1: [f32; 2],
    z2: [f32; 2],
}

impl BassBoost {
    pub fn new(max_gain_db: f32, sample_rate: f64) -> Self {
        let factor = (sample_rate / 500.0).round().max(1.0) as usize;
        let smoothing = |ms: f64| (1.0 - (-1.0 / (ms / 1000.0 * sample_rate)).exp()) as f32;
        let lag = factor + (2.0 * sample_rate / 1000.0) as usize;
        Self {
            max_gain_db: max_gain_db.max(0.0),
            sample_rate,
            detector: Oversampler::new(factor),
            position: 0,
            history: [0.0; POINTS],
            cosines: std::array::from_fn(|i| (2.0 * PI * i as f64 / POINTS as f64).cos() as f32),
            bin_width: (sample_rate / factor as f64 / POINTS as f64) as f32,
            frequency_smoothing: smoothing(0.5),
            gain_smoothing: smoothing(2.0),
            frequency: 0.0,
            boost_db: 0.0,
            delay: vec![[0.0; 2]; lag].into_boxed_slice(),
            delay_position: 0,
            g: 1.0,
            r: 1.0,
            k: 0.0,
            z1: [0.0; 2],
            z2: [0.0; 2],
        }
    }

    fn magnitude(&self, bin: usize) -> f32 {
        let (mut re, mut im) = (0.0, 0.0);
        for (i, x) in self.history.iter().enumerate() {
            re += x * self.cosines[(i * bin) % POINTS];
            im += x * self.cosines[(i * bin + POINTS / 4) % POINTS];
        }
        (re * re + im * im).sqrt()
    }

    fn retune(&mut self) {
        let first = self.magnitude(0);
        let (mut loudest, mut quietest, mut loudest_bin) = (first, first, 0);
        for bin in 1..BINS {
            let magnitude = self.magnitude(bin);
            if magnitude > loudest {
                (loudest, loudest_bin) = (magnitude, bin);
            }
            quietest = quietest.min(magnitude);
        }
        let db = |x: f32| 20.0 * (x + f32::EPSILON).log10();
        let gain = (db(loudest) - db(quietest)).min(self.max_gain_db);
        self.boost_db = gain * self.gain_smoothing + self.boost_db * (1.0 - self.gain_smoothing);
        self.frequency = loudest_bin as f32 * self.bin_width * self.frequency_smoothing
            + self.frequency * (1.0 - self.frequency_smoothing);
        self.g = (PI * f64::from(self.frequency) / self.sample_rate).tan() as f32;
        self.r = 0.25; // Q = 2
        self.k = (10f64.powf(f64::from(self.boost_db) / 20.0) - 1.0) as f32;
    }
}

impl Effect for BassBoost {
    fn latency_frames(&self) -> usize {
        self.delay.len()
    }

    fn process(&mut self, samples: &mut [f32]) {
        for frame in samples.chunks_exact_mut(2) {
            let low = self.detector.down((frame[0] + frame[1]) * 0.5);
            self.position += 1;
            if self.position == self.detector.factor {
                self.position = 0;
                self.history.rotate_right(1);
                self.history[0] = low;
                self.retune();
            }
            let delayed = &mut self.delay[self.delay_position];
            let input = std::mem::replace(delayed, [frame[0], frame[1]]);
            self.delay_position = (self.delay_position + 1) % self.delay.len();
            let scale = 1.0 / (1.0 + 2.0 * self.r * self.g + self.g * self.g);
            for ch in 0..2 {
                let x = input[ch];
                let high = (x - (2.0 * self.r + self.g) * self.z1[ch] - self.z2[ch]) * scale;
                let band = high * self.g + self.z1[ch];
                let low = band * self.g + self.z2[ch];
                self.z1[ch] = self.g * high + band;
                self.z2[ch] = self.g * band + low;
                frame[ch] = x + 2.0 * self.r * band * self.k;
            }
        }
    }
}
