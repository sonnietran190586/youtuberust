//! Multiband dynamics: JamesDSP's `dynamic.c` with its default short-time Fourier analysis.
//! Each band's level above its slow average is scaled: positive amounts expand, negative compress.

use super::Effect;
use realfft::num_complex::Complex32;
use realfft::{ComplexToReal, RealFftPlanner, RealToComplex};
use serde::Deserialize;
use std::f64::consts::PI;
use std::sync::Arc;

const SIZE: usize = 2048;
const HOP: usize = SIZE / 8;
const BINS: usize = SIZE / 2 + 1;
pub const POINTS: usize = 7;
const FREQUENCIES: [f64; POINTS] = [95.0, 200.0, 400.0, 800.0, 1600.0, 3400.0, 7500.0];
/// How fast bands widen with frequency, from coarse to fine.
const WIDENING: [f64; 5] = [1.65, 1.45, 1.2, 1.15, 1.08];

#[derive(Debug, Clone, PartialEq, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct Settings {
    /// Seconds over which the average level adapts.
    pub time: f32,
    /// 0 (wide bands) to 4 (narrow bands).
    pub detail: usize,
    /// Amounts at 95 Hz to 7.5 kHz, -1.2 to 1.2.
    pub amounts: [f32; POINTS],
}

struct Band {
    first: usize,
    end: usize,
    amount: f32,
    average_db: f32,
    gain: f32,
}

pub struct Compressor {
    bands: Vec<Band>,
    /// For each processed bin: the band above it and the position between the two.
    weights: Vec<(usize, f32)>,
    headroom_db: f32,
    smoothing: f32,
    window: Vec<f32>,
    input: [Vec<f32>; 2],
    overlap: [Vec<f32>; 2],
    position: usize,
    spectra: [Vec<Complex32>; 2],
    magnitudes: Vec<f32>,
    time: Vec<f32>,
    scratch: Vec<Complex32>,
    forward: Arc<dyn RealToComplex<f32>>,
    inverse: Arc<dyn ComplexToReal<f32>>,
}

impl Compressor {
    pub fn new(settings: &Settings, sample_rate: f64) -> Self {
        let bins = ((24_000.0 / (sample_rate / SIZE as f64)) as usize + 1).min(BINS);
        let (ranges, levels) = layout(bins, WIDENING[settings.detail.min(WIDENING.len() - 1)]);
        let curve = Curve::new(&settings.amounts);
        // The factor 0.25 is the original's; it stretches the curve over the spectrum.
        let amounts: Vec<f32> = (0..bins)
            .map(|i| curve.at(i as f64 * sample_rate / SIZE as f64 * 0.25) as f32)
            .collect();
        let mut bands: Vec<Band> = ranges
            .iter()
            .map(|&(first, end)| Band {
                first,
                end,
                amount: mean(&amounts[first..end]).clamp(-1.2, 1.2),
                average_db: -20.0,
                gain: 1.0,
            })
            .collect();
        // The last grid point repeats the last band.
        let last = bands.len() - 1;
        bands[last].amount = bands[last - 1].amount;
        let weights = (0..bins)
            .map(|i| {
                let level = i as f32 * (1.0 / bins as f64) as f32;
                let above = levels.partition_point(|&l| l as f32 <= level);
                if above == 0 {
                    (1, 0.0)
                } else if above >= levels.len() {
                    (levels.len() - 1, 1.0)
                } else {
                    let (low, high) = (levels[above - 1], levels[above]);
                    (above, (level - low as f32) * (1.0 / (high - low)) as f32)
                }
            })
            .collect();
        let mut planner = RealFftPlanner::new();
        let (forward, inverse) = (planner.plan_fft_forward(SIZE), planner.plan_fft_inverse(SIZE));
        let scratch = vec![
            Complex32::default();
            forward.get_scratch_len().max(inverse.get_scratch_len())
        ];
        let hop_rate = sample_rate / HOP as f64;
        Self {
            headroom_db: bands.iter().fold(10.0, |m, b| m.max(b.amount * 12.0)),
            bands,
            weights,
            smoothing: (1.0 - (-1.0 / (f64::from(settings.time) * hop_rate)).exp()) as f32,
            window: (0..SIZE)
                .map(|i| (0.5 - 0.5 * (2.0 * PI * (i as f64 + 0.5) / SIZE as f64).cos()) as f32)
                .collect(),
            input: [vec![0.0; SIZE], vec![0.0; SIZE]],
            overlap: [vec![0.0; SIZE], vec![0.0; SIZE]],
            position: 0,
            spectra: [vec![Complex32::default(); BINS], vec![Complex32::default(); BINS]],
            magnitudes: vec![0.0; bins],
            time: vec![0.0; SIZE],
            scratch,
            forward,
            inverse,
        }
    }

    fn process_hop(&mut self) {
        self.magnitudes.fill(0.0);
        for ch in 0..2 {
            for ((t, x), w) in self.time.iter_mut().zip(&self.input[ch]).zip(&self.window) {
                *t = x * w * (2.0 / SIZE as f32);
            }
            let spectrum = &mut self.spectra[ch];
            let _ =
                self.forward.process_with_scratch(&mut self.time, spectrum, &mut self.scratch);
            for (m, x) in self.magnitudes.iter_mut().zip(spectrum.iter()) {
                *m += 0.5 * magnitude(*x);
            }
            self.input[ch].copy_within(HOP.., 0);
        }
        self.magnitudes[0] = 0.5 * (self.spectra[0][0].re.abs() + self.spectra[1][0].re.abs());
        let count = self.bands.len();
        let mut level = 0.0;
        for (i, band) in self.bands.iter_mut().enumerate() {
            if i + 1 < count {
                level = mean(&self.magnitudes[band.first..band.end]);
            }
            let db = 20.0 * (level + 1e-5).log10();
            band.average_db += self.smoothing * (db - band.average_db);
            let change = (db - band.average_db).max(0.0) * band.amount;
            band.gain = 10f32.powf(change.min(self.headroom_db) / 20.0);
        }
        for ch in 0..2 {
            let spectrum = &mut self.spectra[ch];
            for (x, &(above, weight)) in spectrum.iter_mut().zip(&self.weights).skip(1) {
                let (low, high) = (self.bands[above - 1].gain, self.bands[above].gain);
                *x *= weight * (high - low) + low;
            }
            spectrum[0].im = 0.0;
            spectrum[BINS - 1].im = 0.0;
            let _ =
                self.inverse.process_with_scratch(spectrum, &mut self.time, &mut self.scratch);
            let overlap = &mut self.overlap[ch];
            overlap.copy_within(HOP.., 0);
            overlap[SIZE - HOP..].fill(0.0);
            for ((sum, t), w) in overlap.iter_mut().zip(&self.time).zip(&self.window) {
                *sum += t * w * (4.0 / 3.0 * 0.125);
            }
        }
    }
}

impl Effect for Compressor {
    fn latency_frames(&self) -> usize {
        SIZE
    }

    fn process(&mut self, samples: &mut [f32]) {
        for frame in samples.chunks_exact_mut(2) {
            for (ch, x) in frame.iter_mut().enumerate() {
                self.input[ch][SIZE - HOP + self.position] = *x;
                *x = self.overlap[ch][self.position];
            }
            self.position += 1;
            if self.position == HOP {
                self.position = 0;
                self.process_hop();
            }
        }
    }
}

fn mean(values: &[f32]) -> f32 {
    values.iter().sum::<f32>() * (1.0 / values.len() as f32)
}

/// The original's square-root-free estimate; its error is part of the sound.
fn magnitude(x: Complex32) -> f32 {
    let (a, b) = (x.re.abs(), x.im.abs());
    let (high, low) = (a.max(b), a.min(b));
    (127.0 / 128.0 * high + 3.0 / 16.0 * low).max(27.0 / 32.0 * high + 71.0 / 128.0 * low)
}

/// `initInterpolationList`: overlapping bands that widen by `ratio`, and each band's centre as a
/// fraction of the spectrum. The first two bands are single bins.
fn layout(bins: usize, ratio: f64) -> (Vec<(usize, usize)>, Vec<f64>) {
    let total = bins as f64;
    let mut ranges = vec![(0, 1), (1, 2)];
    let mut levels = vec![0.0, 1.0 / total];
    let (mut start, mut step) = (3usize, ratio);
    while start as f64 + step - 1.0 < total {
        let width = step.round();
        ranges.push((start - 1, (start + width as usize - 1).min(bins)));
        levels.push((start as f64 + (width - 1.0) * 0.5 - 1.0) / total);
        start += (width * 0.5).ceil() as usize;
        step *= ratio;
    }
    ranges.push((start - 1, bins));
    levels.push(((start + bins) as f64 * 0.5 - 1.0) / total);
    ranges.push((bins - 1, bins));
    levels.push((total - 1.0) / total);
    (ranges, levels)
}

/// Monotone cubic interpolation (`pchip`) through the amounts.
struct Curve {
    x: [f64; POINTS + 2],
    y: [f64; POINTS + 2],
    slope: [f64; POINTS + 2],
}

impl Curve {
    fn new(amounts: &[f32; POINTS]) -> Self {
        const N: usize = POINTS + 2;
        let x = std::array::from_fn(|i| match i {
            0 => 0.0,
            i if i == N - 1 => 24_000.0,
            i => FREQUENCIES[i - 1],
        });
        let y = std::array::from_fn(|i| f64::from(amounts[i.clamp(1, POINTS) - 1]));
        let rise = |i: usize| (y[i + 1] - y[i]) / (x[i + 1] - x[i]);
        let slope = std::array::from_fn(|i| {
            if i == 0 {
                return rise(0);
            }
            if i == N - 1 {
                return rise(N - 2);
            }
            let (before, after) = (rise(i - 1), rise(i));
            if before * after <= 0.0 {
                return 0.0;
            }
            let (h0, h1) = (x[i] - x[i - 1], x[i + 1] - x[i]);
            let (w1, w2) = (2.0 * h1 + h0, h1 + 2.0 * h0);
            (w1 + w2) / (w1 / before + w2 / after)
        });
        Self { x, y, slope }
    }

    fn at(&self, x: f64) -> f64 {
        let i = self.x.partition_point(|&p| p <= x).clamp(1, self.x.len() - 1);
        let (x0, y0, y1) = (self.x[i - 1], self.y[i - 1], self.y[i]);
        let dx = self.x[i] - x0;
        let t = ((x - x0) / dx).min(1.0);
        (1.0 - t).powi(2) * (y0 * (1.0 + 2.0 * t) + self.slope[i - 1] * t * dx)
            + t * t * (y1 * (3.0 - 2.0 * t) + dx * self.slope[i] * (t - 1.0))
    }
}
