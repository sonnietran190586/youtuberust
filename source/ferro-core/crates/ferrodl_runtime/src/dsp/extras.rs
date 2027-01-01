//! The script effects that ship with JamesDSP (`assets/Liveprog/*.eel`), as native code.
//! Each keeps its script's arithmetic. Where a script is plainly broken (it mixes up or loses a
//! channel, or reads a variable that does not exist), the port does what the script set out to do;
//! those places say so.

use super::crossover::Bands;
use super::Effect;
use realfft::num_complex::Complex32;
use realfft::{ComplexToReal, RealFftPlanner, RealToComplex};
use std::f32::consts::PI;
use std::sync::Arc;

type Stereo = [f32; 2];
type Built = Box<dyn Effect>;

/// Every effect with the valid range of each of its settings.
#[rustfmt::skip]
pub const RANGES: &[(&str, &[(f32, f32)])] = &[
    ("gain", &[(-30.0, 15.0)]),
    ("swap", &[(-30.0, 10.0), (-30.0, 10.0)]),
    ("mono", &[]),
    ("polarity", &[(0.0, 3.0)]),
    ("dcRemove", &[]),
    ("syncDelay", &[(0.0, 1000.0)]),
    ("highPass", &[(10.0, 10_000.0), (0.1, 10.0)]),
    ("pureBass", &[(10.0, 10_000.0), (0.1, 10.0)]),
    ("viperBass", &[(0.0, 100.0), (0.0, 18.0)]),
    ("threeBand", &[(20.0, 24_000.0), (20.0, 24_000.0), (-30.0, 15.0), (-30.0, 15.0), (-30.0, 15.0)]),
    ("eightBand", &[
        (20.0, 24_000.0), (20.0, 24_000.0), (20.0, 24_000.0), (20.0, 24_000.0), (20.0, 24_000.0), (20.0, 24_000.0), (20.0, 24_000.0),
        (-30.0, 15.0), (-30.0, 15.0), (-30.0, 15.0), (-30.0, 15.0), (-30.0, 15.0), (-30.0, 15.0), (-30.0, 15.0), (-30.0, 15.0),
    ]),
    ("bandCut", &[(0.0, 24_000.0), (0.0, 24_000.0)]),
    ("midSide", &[(-15.0, 15.0), (-15.0, 15.0)]),
    ("stereoMatrix", &[(0.0, 6.0)]),
    ("stereoField", &[(-90.0, 90.0), (0.0, 200.0), (-100.0, 100.0), (-100.0, 100.0)]),
    ("autoWidth", &[
        (-60.0, 0.0), (-30.0, 24.0), (0.0, 50.0), (20.0, 2000.0), (0.0, 50.0), (50.0, 500.0), (0.0, 2.0), (0.0, 1.0),
        (20.0, 20_000.0), (20.0, 20_000.0),
    ]),
    ("depthSurround", &[(0.0, 1200.0)]),
    ("centreBoost", &[(-15.0, 15.0)]),
    ("centreCut", &[]),
    ("denoise", &[]),
    ("chorus", &[
        (20.0, 4000.0), (-120.0, 6.0), (-120.0, 6.0), (-120.0, 6.0), (-120.0, 6.0), (1.0, 1000.0), (0.0, 100.0),
    ]),
    ("echo", &[(2.0, 1024.0), (0.0, 0.99)]),
    ("hadamard", &[
        (0.01, 1.0), (0.0, 5.0), (0.0, 5.0), (0.1, 60.0), (0.1, 60.0), (1.0, 20.0), (0.0, 0.5), (-24.0, 24.0),
    ]),
    ("phaser", &[(10.0, 20_000.0), (10.0, 20_000.0), (0.0, 10.0), (0.0, 1.0), (0.0, 0.95)]),
    ("pitchDown", &[(0.0, 6.0), (0.0, 11.0)]),
    ("peakFollow", &[(0.0, 24_000.0), (0.0, 24_000.0), (0.0, 8.0), (-120.0, 24.0), (-120.0, 24.0), (0.0, 1000.0), (0.5, 1.5)]),
    ("decimate", &[(2.0, 16.0), (0.01, 1.0)]),
    ("lofi", &[
        (-24.0, 12.0), (-96.0, 12.0), (-96.0, 12.0), (125.0, 33_150.0), (0.0, 2.0), (0.0, 16.0), (3.0, 10.0), (0.0, 100.0),
        (0.0, 100.0), (0.0, 150.0), (0.0, 3.0),
    ]),
    ("glitch", &[
        (5.0, 4000.0), (0.0, 100.0), (1.0, 16.0), (0.0, 99.0), (0.0, 100.0), (0.0, 99.0), (0.0, 99.0), (0.0, 99.0),
        (0.0, 99.0), (0.0, 4.0),
    ]),
];

/// `None` for an unknown name or the wrong number of settings.
pub fn build(name: &str, settings: &[f32], sample_rate: u32) -> Option<Built> {
    let (_, ranges) = RANGES.iter().find(|(n, _)| *n == name)?;
    if ranges.len() != settings.len() || settings.iter().any(|x| !x.is_finite()) {
        return None;
    }
    let v: Vec<f32> = settings.iter().zip(*ranges).map(|(x, r)| x.clamp(r.0, r.1)).collect();
    let rate = sample_rate as f32;
    Some(match name {
        "gain" => {
            let gain = exp_db(v[0]);
            each(move |x| x.map(|x| x * gain))
        }
        "swap" => {
            let gains = [exp_db(v[0]), exp_db(v[1])];
            each(move |[l, r]| [r * gains[0], l * gains[1]])
        }
        "mono" => each(|[l, r]| [l / 2.0 + r / 2.0; 2]),
        "polarity" => {
            let sign = |bit| if v[0] as u32 & bit != 0 { -1.0 } else { 1.0 };
            let signs = [sign(1), sign(2)];
            each(move |[l, r]| [l * signs[0], r * signs[1]])
        }
        "dcRemove" => {
            let mut state = [(0.0, 0.0); 2];
            each(move |x| channels(|ch| {
                let (input, output) = &mut state[ch];
                *output = 0.999 * *output + x[ch] - *input;
                *input = x[ch];
                *output
            }))
        }
        "syncDelay" => {
            let mut line = vec![[0.0; 2]; (v[0] * rate * 0.001) as usize + 1];
            let mut at = 0;
            each(move |x| {
                line[at] = x;
                at = (at + 1) % line.len();
                line[at]
            })
        }
        // The script subtracts a filter of both channels' sum, which inverts the treble instead.
        "highPass" => {
            let mut filters = [Biquad::high_pass(v[0], v[1], rate); 2];
            each(move |x| channels(|ch| filters[ch].step(x[ch])))
        }
        "pureBass" => {
            let mut filter = Biquad::low_pass(v[0], v[1], rate);
            each(move |x| {
                let low = filter.step(x[0] + x[1]);
                x.map(|x| x + low)
            })
        }
        "viperBass" => viper_bass(v[0], v[1] as usize, rate),
        "threeBand" => split_bands::<3>(&v, rate),
        "eightBand" => split_bands::<8>(&v, rate),
        // The script takes its edges as positions in the spectrum although it labels them "Hz".
        "bandCut" => {
            let bin = |hz: f32| ((hz * 1024.0 / rate).round() as usize).min(513);
            let (first, end) = (bin(v[0].min(v[1])), bin(v[0].max(v[1])));
            let cut = db6(-80.0);
            Box::new(Spectral::new(1024, 1.5, move |bins| {
                bins.iter_mut().for_each(|b| b[first..end].iter_mut().for_each(|x| *x *= cut));
            }))
        }
        // The script swaps left and right on the way out.
        "midSide" => {
            let (mid, side) = (db20(v[0]), db20(v[1]));
            each(move |[l, r]| {
                let (m, s) = ((l + r) * 0.5 * mid, (l - r) * 0.5 * side);
                [m + s, m - s]
            })
        }
        "stereoMatrix" => {
            let width = v[0] * 0.5;
            each(move |[l, r]| {
                let (m, s) = ((l + r) * 0.5, (r - l) * width);
                [m - s, m + s]
            })
        }
        "stereoField" => stereo_field(&v),
        "autoWidth" => auto_width(&v, rate),
        "depthSurround" => depth_surround(v[0]),
        "centreBoost" => {
            let gain = db20(v[0]) - 1.0;
            Box::new(Spectral::new(4096, 2.0, move |bins| add_centre(bins, gain)))
        }
        "centreCut" => Box::new(Spectral::new(4096, 1.8, |bins| add_centre(bins, -1.0))),
        "denoise" => denoise(rate),
        "chorus" => chorus(&v, rate),
        "echo" => {
            // The script runs both channels through one line, so each hears half the delay.
            let mut line = vec![[0.0; 2]; (v[0] / 2.0).round().max(1.0) as usize];
            let (feedback, mut at) = (v[1], 0);
            each(move |x| {
                let out = line[at];
                line[at] = channels(|ch| x[ch] + out[ch] * feedback);
                at = (at + 1) % line.len();
                out
            })
        }
        "hadamard" => hadamard(&v, sample_rate),
        "phaser" => phaser(&v, rate),
        "pitchDown" => pitch_down(v[0].round() + v[1].round() / 12.0, rate),
        "peakFollow" => Box::new(PeakFollow::new(&v, rate)),
        // The script shares its counter between the channels, which loses the left one.
        "decimate" => {
            let (steps, speed) = (2f32.powf(v[0].round() - 1.0), v[1]);
            let (mut count, mut held) = (0.0, [0.0; 2]);
            each(move |x| {
                count += speed;
                if count >= 1.0 {
                    count -= 1.0;
                    held = x.map(|x| (x * steps).floor() / steps);
                }
                held
            })
        }
        "lofi" => lofi(&v, rate),
        "glitch" => glitch(&v, rate),
        _ => return None,
    })
}

/// An effect that turns one stereo frame into another.
struct Each<F>(F);

impl<F: FnMut(Stereo) -> Stereo + Send> Effect for Each<F> {
    fn process(&mut self, samples: &mut [f32]) {
        for frame in samples.chunks_exact_mut(2) {
            frame.copy_from_slice(&(self.0)([frame[0], frame[1]]));
        }
    }
}

fn each(f: impl FnMut(Stereo) -> Stereo + Send + 'static) -> Built {
    Box::new(Each(f))
}

fn channels(mut f: impl FnMut(usize) -> f32) -> Stereo {
    [f(0), f(1)]
}

/// The scripts convert decibels in three slightly different ways.
fn exp_db(db: f32) -> f32 {
    (db * 0.115_129_255).exp()
}

fn db20(db: f32) -> f32 {
    10f32.powf(db / 20.0)
}

fn db6(db: f32) -> f32 {
    2f32.powf(db / 6.0)
}

#[derive(Clone, Copy)]
struct Biquad {
    b: [f32; 3],
    a: Stereo,
    x: Stereo,
    y: Stereo,
}

impl Biquad {
    fn new(b: [f32; 3], a: [f32; 3]) -> Self {
        Self { b: b.map(|b| b / a[0]), a: [-a[1] / a[0], -a[2] / a[0]], x: [0.0; 2], y: [0.0; 2] }
    }

    fn low_pass(hz: f32, q: f32, rate: f32) -> Self {
        let (alpha, cos) = Self::angles(hz, q, rate);
        let half = (1.0 - cos) / 2.0;
        Self::new([half, 1.0 - cos, half], [1.0 + alpha, -2.0 * cos, 1.0 - alpha])
    }

    fn high_pass(hz: f32, q: f32, rate: f32) -> Self {
        let (alpha, cos) = Self::angles(hz, q, rate);
        let half = (1.0 + cos) / 2.0;
        Self::new([half, -(1.0 + cos), half], [1.0 + alpha, -2.0 * cos, 1.0 - alpha])
    }

    fn angles(hz: f32, q: f32, rate: f32) -> (f32, f32) {
        let x = hz.min(rate * 0.49) * 2.0 * PI / rate;
        (x.sin() / (q * 2.0), x.cos())
    }

    fn step(&mut self, x: f32) -> f32 {
        let y = x * self.b[0] + self.x[0] * self.b[1] + self.x[1] * self.b[2]
            + self.y[0] * self.a[0]
            + self.y[1] * self.a[1];
        self.x = [x, self.x[0]];
        self.y = [y, self.y[0]];
        y
    }
}

fn split_bands<const N: usize>(v: &[f32], rate: f32) -> Built {
    let mut corners: Vec<f64> = v[..N - 1].iter().map(|&f| f64::from(f)).collect();
    corners.sort_by(f64::total_cmp);
    let bands = Bands::<N>::new(f64::from(rate), &corners);
    let mut filters = [bands.clone(), bands];
    // Neighbouring Linkwitz-Riley bands only add up when every other one is inverted.
    let gains: [f32; N] =
        std::array::from_fn(|i| exp_db(v[N - 1 + i]) * if i % 2 == 1 { -1.0 } else { 1.0 });
    each(move |x| {
        channels(|ch| {
            let bands = filters[ch].process(f64::from(x[ch]));
            bands.iter().zip(gains).map(|(b, g)| *b as f32 * g).sum()
        })
    })
}

/// Two chains of four one-pole low-passes that split the sound into low, middle and high.
#[derive(Clone, Copy)]
struct Poles {
    angles: Stereo,
    stages: [[f32; 4]; 2],
    input: [f32; 3],
}

impl Poles {
    fn new(low: f32, high: f32, rate: f32) -> Self {
        // Above 1 the stages would overshoot and blow up, which only low sample rates reach.
        let angle = |hz: f32| (hz * PI / rate).min(1.0);
        Self { angles: [angle(low), angle(high)], stages: [[0.0; 4]; 2], input: [0.0; 3] }
    }

    fn step(&mut self, x: f32) -> [f32; 3] {
        let oldest = self.input[2];
        self.input = [x, self.input[0], self.input[1]];
        for (stages, angle) in self.stages.iter_mut().zip(self.angles) {
            let mut value = x;
            for stage in stages {
                *stage += angle * (value - *stage);
                value = *stage;
            }
        }
        let (low, high) = (self.stages[0][3], self.stages[1][3]);
        [low, oldest - high, high - low]
    }
}

/// ViPER's headphone presets: filter 1 from and to, filter 2 from and to, side gains 1 and 2.
#[rustfmt::skip]
const VIPER: [[f32; 6]; 19] = [
    [140.0, 6200.0, 40.0, 60.0, 10.0, 80.0], [180.0, 5800.0, 55.0, 80.0, 10.0, 70.0],
    [300.0, 5600.0, 60.0, 105.0, 10.0, 50.0], [600.0, 5400.0, 60.0, 105.0, 10.0, 20.0],
    [100.0, 5600.0, 40.0, 80.0, 50.0, 50.0], [1200.0, 6200.0, 40.0, 80.0, 0.0, 20.0],
    [1000.0, 6200.0, 40.0, 80.0, 0.0, 10.0], [800.0, 6200.0, 40.0, 80.0, 10.0, 0.0],
    [400.0, 6200.0, 40.0, 80.0, 10.0, 0.0], [1200.0, 6200.0, 50.0, 90.0, 15.0, 10.0],
    [1000.0, 6200.0, 50.0, 90.0, 30.0, 10.0], [1100.0, 6200.0, 60.0, 100.0, 20.0, 0.0],
    [1200.0, 6200.0, 50.0, 100.0, 10.0, 50.0], [1200.0, 6200.0, 60.0, 100.0, 0.0, 30.0],
    [1200.0, 6200.0, 40.0, 80.0, 0.0, 30.0], [1000.0, 6200.0, 60.0, 100.0, 0.0, 0.0],
    [1000.0, 6200.0, 60.0, 120.0, 0.0, 0.0], [1000.0, 6200.0, 80.0, 140.0, 0.0, 0.0],
    [800.0, 6200.0, 80.0, 140.0, 0.0, 0.0],
];

fn viper_bass(strength: f32, preset: usize, rate: f32) -> Built {
    let [x1, x2, y1, y2, side_x, side_y] = VIPER[preset];
    let gain = (strength * 20.0 + 100.0) * 0.01;
    if x1 <= 120.0 {
        let peak = ((gain - 1.0) / 20.0 * 1600.0).min(1600.0);
        let mut filter = Biquad::low_pass(55.0, peak / 666.0 + 0.5, rate);
        return each(move |x| {
            let low = filter.step(x[0] + x[1]);
            x.map(|x| x + low)
        });
    }
    let (side_x, side_y) = (side_x * 0.01, side_y * 0.01);
    let mut filters = [(Poles::new(x1, x2, rate), Poles::new(y1, y2, rate)); 2];
    each(move |x| {
        channels(|ch| {
            let (first, second) = &mut filters[ch];
            let a = first.step(x[ch]);
            let b = second.step(gain * a[0]);
            a[1] + b[2] + side_x * b[1] + side_y * b[0] + a[2]
        })
    })
}

fn stereo_field(v: &[f32]) -> Built {
    let rotation = v[0] * 0.017_453_292;
    let width = v[1] / 200.0;
    let (centre, side) = ((v[2] / 100.0 + 1.0).min(1.0), 1.0 - v[2] / 100.0);
    let balance = v[3] / 100.0;
    let (left, right) = (-balance.min(0.0), balance.max(0.0));
    let (left1, right1) = (-(balance - 1.0).max(-1.0), (1.0 + balance).min(1.0));
    each(move |[l, r]| {
        let angle = l.atan2(r) - rotation;
        let radius = (l * l + r * r).sqrt();
        let (l, r) = (angle.sin() * radius, angle.cos() * radius);
        let (mono, stereo) = ((l + r) / 2.0 * centre, (l - r) * side);
        [
            (mono + (stereo * left1 - stereo * right) * width) / width.max(1.0),
            (mono + (-stereo * right1 + stereo * left) * width) / width.max(1.0),
        ]
    })
}

fn auto_width(v: &[f32], rate: f32) -> Built {
    let (bottom, top) = (v[0], if v[1] > v[0] { v[1] } else { v[0] + 1.0 });
    let time = |ms: f32| (ms / 1000.0 * rate).ceil().max(1.0);
    let (attack, release) = (time(v[2]), time(v[3]));
    let (narrow, wide, source, reverse) = (v[4] / 100.0, v[5] / 100.0, v[6] as u32, v[7] >= 0.5);
    let (low, high) = if reverse { (1.0 - wide, 1.0 - narrow) } else { (narrow, wide) };
    let mut high_pass = (v[8] > 20.0)
        .then(|| [Biquad::high_pass(v[8], std::f32::consts::FRAC_1_SQRT_2, rate); 2]);
    let mut low_pass = (v[9] < 20_000.0).then(|| [Biquad::low_pass(v[9], 1.0, rate); 2]);
    let mut width = 0f32;
    each(move |x| {
        let mut heard = x;
        for filters in [&mut high_pass, &mut low_pass].into_iter().flatten() {
            heard = channels(|ch| filters[ch].step(heard[ch]));
        }
        let centre = match source {
            0 => (x[0] + x[1]) / 2.0,
            1 => x[0],
            _ => x[1],
        };
        let level = 6.0 * ((heard[0].abs() + heard[1].abs()) / 2.0).ln() / 2f32.ln();
        let change = (level - bottom) / (top - bottom) - width;
        width += change / if change > 0.0 { attack } else { release };
        width = width.min(high).max(low);
        let amount = if reverse { 1.0 - width } else { width };
        x.map(|x| amount * x + (1.0 - amount) * centre)
    })
}

/// The script reads the dry sound from variables it never sets, and puts both delays in the same
/// memory. This is the ViPER effect it reimplements.
fn depth_surround(strength: f32) -> Built {
    let gain = 10f32.powf((strength / 1000.0 * 10.0 - 15.0) / 20.0).min(1.0);
    let gains = [gain, if strength >= 500.0 { -gain } else { gain }];
    let mut lines = [vec![0.0; 20], vec![0.0; 140]];
    let (mut at, mut previous) = ([0; 2], 0.0);
    each(move |x| {
        if strength == 0.0 {
            return x;
        }
        channels(|ch| {
            let line = &mut lines[ch];
            let delayed = std::mem::replace(&mut line[at[ch]], x[ch] + previous);
            at[ch] = (at[ch] + 1) % line.len();
            previous = gains[ch] * delayed;
            x[ch] + previous
        })
    })
}

fn chorus(v: &[f32], rate: f32) -> Built {
    let length = (v[0] * rate / 1000.0).min(500_000.0);
    let (feedback, wet, clean, dry) = (db6(v[1]), db6(v[2]), db6(v[3]), db6(v[4]));
    let step = PI / (v[5] * rate * 0.001);
    let depth = ((v[6] / v[0]).clamp(0.0, 1.0) * length * 0.5 - 1.0).max(0.0);
    let mut line = vec![[0.0f32; 2]; length as usize + 2];
    let (mut position, mut phase) = (0usize, 0f32);
    each(move |x| {
        phase += step;
        if phase > 2.0 * PI {
            phase -= 2.0 * PI;
        }
        let mut from = position as f32 - (phase.sin() + 1.0) * depth - 1.0;
        if from < 0.0 {
            from += length;
        }
        let first = from as usize;
        let fraction = from - first as f32;
        let second = if first as f32 >= length - 1.0 { 0 } else { first + 1 };
        let (a, b, old) = (line[first], line[second], line[position]);
        line[position] = channels(|ch| (x[ch] + old[ch] * feedback).clamp(-4.0, 4.0));
        position += 1;
        if position as f32 >= length {
            position = 0;
        }
        channels(|ch| {
            x[ch] * dry + (a[ch] * (1.0 - fraction) + fraction * b[ch]) * wet + old[ch] * clean
        })
    })
}

/// Four delay lines that feed each other through a Hadamard matrix.
struct Hadamard {
    lines: [Vec<f32>; 4],
    position: usize,
    delays: [f32; 4],
    smooth: [f32; 4],
    feedback: [f32; 4],
    input: [f32; 4],
    x: [f32; 4],
    y: [f32; 4],
}

impl Hadamard {
    fn new(size: usize, amounts: [f32; 4]) -> Self {
        Self {
            lines: std::array::from_fn(|_| vec![0.0; size]),
            position: 0,
            delays: [0.0; 4],
            smooth: [0.0; 4],
            feedback: amounts.map(|a| (1.0 - a) * 0.5),
            input: amounts.map(|a| a * 0.5),
            x: [0.0; 4],
            y: [0.0; 4],
        }
    }

    fn step(&mut self, input: [f32; 4]) {
        let size = self.lines[0].len();
        for i in 0..4 {
            self.smooth[i] += 0.0001 * (self.delays[i] - self.smooth[i]);
            self.lines[i][self.position] = self.feedback[i] * self.y[i] + input[i] * self.input[i];
            let from = ((self.position + size) as f32 - self.smooth[i]).max(0.0);
            let whole = from.floor();
            let (a, b) = (whole as usize % size, (whole as usize + 1) % size);
            let (a, b) = (self.lines[i][a], self.lines[i][b]);
            self.x[i] = a + (from - whole) * (b - a);
        }
        let [a, b, c, d] = self.x;
        self.y = [
            (a + b) + (c + d),
            (a - b) + (c - d),
            (a + b) - (c + d),
            (a - b) - (c - d),
        ];
        self.position = (self.position + 1) % size;
    }
}

fn hadamard(v: &[f32], sample_rate: u32) -> Built {
    let rate = sample_rate as f32;
    let size = 65_536 * (sample_rate as usize).div_ceil(48_000);
    let (chorus, reverb) = (1.0 / (1.0 + v[1]), 1.0 / (1.0 + v[2]));
    let mut first = Hadamard::new(size, [1.0, 1.0, 1.17, 1.27].map(|a| a * chorus));
    let mut second = Hadamard::new(size, [1.0, 1.0, 1.27, 1.30].map(|a| a * reverb));
    let base = rate * v[0];
    let short = [0.3, 0.4, 1.5, 2.0].map(|a: f32| a * base * (1.0 / v[5]));
    let long = [1.13, 0.83, 1.32, 0.57].map(|a: f32| a * base);
    let speeds = [1.13 * (v[5] / v[3]), 0.90 * (v[5] / v[4]), 1.0 / v[3], 1.0 / v[4]]
        .map(|s: f32| s * 2.0 * PI / rate);
    let mut phases = [0f32; 4];
    let (depth, gain) = (v[6], db6(v[7]));
    each(move |x| {
        first.step([x[0], x[1], 0.49 * second.y[2], 0.49 * second.y[3]]);
        second.step(first.y);
        for (phase, speed) in phases.iter_mut().zip(speeds) {
            *phase += speed;
            if *phase > PI {
                *phase -= 2.0 * PI;
            }
        }
        let [a, b, c, d] = phases;
        let swing = [a.sin(), b.sin(), a.cos(), b.cos()];
        first.delays = std::array::from_fn(|i| short[i] * (1.0 + depth * swing[i]));
        let swing = [c.sin(), d.cos(), c.sin(), d.cos()];
        second.delays = std::array::from_fn(|i| long[i] * (1.0 + depth * swing[i]));
        [
            gain * (second.y[0] + first.y[0] + first.x[0]),
            gain * (second.y[1] - first.y[1] + first.x[1]),
        ]
    })
}

/// The script runs both channels through the same six filters and drops the feedback.
fn phaser(v: &[f32], rate: f32) -> Built {
    let edge = |hz: f32| (hz / (rate / 2.0)).min(0.98);
    let (low, high) = (edge(v[0].min(v[1])), edge(v[0].max(v[1])));
    let (step, depth, feedback) = (2.0 * PI * (v[2] / rate), v[3], v[4]);
    let mut phase = 0f32;
    let mut state = [([0f32; 6], 0f32); 2];
    each(move |x| {
        let delay = low + (high - low) * ((phase.sin() + 1.0) / 2.0);
        let a = (1.0 - delay) / (1.0 + delay);
        phase += step;
        if phase >= 2.0 * PI {
            phase -= 2.0 * PI;
        }
        channels(|ch| {
            let (stages, last) = &mut state[ch];
            let mut value = x[ch] + *last * feedback;
            for stage in stages {
                let y = value * -a + *stage;
                *stage = y * a + value;
                value = y;
            }
            *last = value;
            x[ch] + value * depth
        })
    })
}

/// One of the pitch shifter's overlapping loops.
struct PitchLoop {
    buffer: Vec<Stereo>,
    position: usize,
    size: f32,
    second: usize,
    fade: f32,
}

fn pitch_down(octaves: f32, rate: f32) -> Built {
    let speed = 2f32.powf(-octaves);
    let mut size = ((rate * 0.001 * 250.0) as u32 & 65_534) as f32;
    let mut fade = 0.5 * (size - (speed.max(0.5) * size).floor());
    let mut second = (speed * size) as usize;
    let mut loops: Vec<PitchLoop> = (0..4)
        .map(|_| {
            let one = PitchLoop {
                buffer: vec![[0.0; 2]; size as usize + 512],
                position: 0,
                size,
                second,
                fade,
            };
            size *= 0.9;
            fade *= 0.9;
            second = (second as f32 * 0.9) as usize;
            one
        })
        .collect();
    each(move |x| {
        let mut sum = [0.0; 2];
        for l in &mut loops {
            let at = (l.position as f32 * speed) as usize;
            let ahead = l.buffer.get(l.second + at).copied().unwrap_or_default();
            l.buffer[l.position] = x;
            let here = l.buffer[at];
            let position = l.position as f32;
            let mix = if position < l.fade { position / l.fade } else { 1.0 };
            for ch in 0..2 {
                sum[ch] += here[ch] * mix + ahead[ch] * (1.0 - mix);
            }
            l.position += 1;
            if l.position as f32 >= l.size {
                l.position = 0;
            }
        }
        sum.map(|s| s * 0.25)
    })
}

/// Bit patterns from bit 0 up (1 keeps, 0 clears, -1 inverts) and the loudness that suits each.
#[rustfmt::skip]
const PATTERNS: [([i8; 8], f32); 17] = [
    ([1, 1, 1, 1, 1, 1, 1, 1], 1.0), ([0, 1, 1, 1, 1, 1, 1, 1], 1.0), ([-1, 1, 1, 1, 1, 1, 1, 1], 1.0),
    ([1, 0, 1, 1, 1, 1, 1, 1], 1.0), ([1, -1, 1, 1, 1, 1, 1, 1], 1.0), ([1, 0, 0, 1, 1, 1, 1, 1], 1.0),
    ([-1, -1, 1, 1, 1, 1, 1, 1], 1.0), ([1, 1, 1, 1, -1, 1, 1, 1], 0.4), ([1, 1, 1, 1, 1, 0, 1, 1], 0.08),
    ([1, -1, 0, -1, 0, 1, -1, 0], 0.5), ([1, -1, 1, -1, 1, 1, -1, -1], 0.08), ([0, 0, 0, 1, 0, 0, 0, 0], 1.5),
    ([1, 0, -1, 0, 0, 0, 0, 0], 3.0), ([1, -1, 0, 0, 1, 1, 0, 0], 0.2), ([-1, 0, -1, 1, 1, 0, 0, 0], 2.0),
    ([-1, -1, 1, 1, 0, 0, 0, 0], 1.0), ([1, 1, 1, 1, 0, 0, 0, 0], 1.0),
];

fn lofi(v: &[f32], rate: f32) -> Built {
    let (gain, dry_gain, wet_gain) = (db6(v[0]), db6(v[1]), db6(v[2]));
    let resample = v[3] < 33_150.0;
    let target = rate / v[3];
    let crusher = v[4].round() as u32;
    let bits = v[6].round() as usize;
    let (steps, range) = (2f32.powi(bits as i32 - 1), 2f32.powi(bits as i32));
    let left = v[5] as usize;
    let mix = v[5] - left as f32;
    let right = if mix > 0.0 { left + 1 } else { left };
    let masks = |pattern: usize| {
        let (mut clear, mut invert) = (0i32, 0i32);
        for i in 0..bits {
            // Shallower depths drop the pattern's low bits, deeper ones add kept bits below it.
            match (i + 8).checked_sub(bits).map_or(1, |bit| PATTERNS[pattern].0[bit]) {
                0 => clear |= 1 << i,
                -1 => invert |= 1 << i,
                _ => {}
            }
        }
        (1023 - clear, invert)
    };
    let mangled = v[5] > 0.0;
    let mangles = [masks(left), masks(right)];
    let pattern_gain = PATTERNS[left].1 * (1.0 - mix) + PATTERNS[right].1 * mix;
    let amount = v[7] / 100.0;
    let gate = v[7] > 0.0;
    let open_time = (0.05 + (1.0 - amount) * 0.3) * rate;
    let (fade_point, threshold) = (open_time * 0.5, 0.15 + amount * 0.25);
    let leakage = if amount > 0.5 { 0.0 } else { (1.0 - amount) * 0.2 };
    let (love, jive, attitude) = (v[8], v[9], v[10].round() as u32);
    let low = (0.5f32.powf(5.0 - love / 25.0), 0.5f32.powf(jive / 40.0 - 0.6));
    let high = (0.5f32.powf(5.0 - love / 32.0), 0.5f32.powf(3.0 - jive / 40.0));
    let shape = |amount: f32, x: f32| (1.0 + amount) * x / (1.0 + amount * x.abs());

    let (mut per_sample, mut clock, mut next) = (0f32, 0f32, 0f32);
    let (mut detector, mut open) = (0f32, 0f32);
    let mut held = [0f32; 2];
    let (mut low_state, mut high_state) = ([(0f32, 0f32); 2], [(0f32, 0f32); 2]);
    let mut dc = [(0f32, 0f32); 2];
    each(move |x| {
        per_sample = 0.9995 * per_sample + 0.0005 * target;
        // The script lets both counters grow until, after minutes, adding 1 no longer changes them.
        if clock >= 32_768.0 {
            next -= clock;
            clock = 0.0;
        }
        clock += 1.0;
        if clock >= next || !resample {
            next = if resample { next + per_sample } else { clock };
            let mut s = x.map(|x| x * gain);
            if gate {
                detector = s[0].abs() * 0.15 + s[1].abs() * 0.15 + detector * 0.7;
                if detector > threshold {
                    open = open_time;
                }
                let level = if open > fade_point {
                    1.0
                } else if open <= 0.0 {
                    leakage
                } else {
                    leakage + (1.0 - leakage) * (fade_point - open) / fade_point
                };
                open -= 1.0;
                s = s.map(|s| s * level);
            }
            held = s.map(|s| {
                let s = shape(0.857, s).clamp(-0.95, 0.95);
                if crusher == 0 {
                    return s;
                }
                let mut whole = if crusher == 2 {
                    ((1.0 + s) * steps) as i32
                } else {
                    let whole = (s * steps) as i32;
                    if whole < 0 { whole + (1 << bits) } else { whole }
                } as f32;
                if mangled {
                    let [a, b] = mangles.map(|(keep, invert)| {
                        let kept = whole as i32 & keep;
                        ((kept & (1023 - invert)) | ((1023 - kept) & invert)) as f32
                    });
                    whole = a * (1.0 - mix) + b * mix;
                }
                if crusher == 2 {
                    whole / steps - 1.0
                } else if whole >= steps {
                    (whole - range) / steps
                } else {
                    whole / steps
                }
            });
        }
        channels(|ch| {
            let mut s = held[ch];
            if attitude == 1 || attitude == 2 {
                let (v0, v1) = &mut low_state[ch];
                let rc = low.0 * low.1;
                *v0 = (1.0 - rc) * *v0 - low.0 * (*v1 - s);
                *v1 = (1.0 - rc) * *v1 + low.0 * *v0;
                s = *v1;
            }
            if attitude >= 2 {
                let (v0, v1) = &mut high_state[ch];
                let rc = high.0 * high.1;
                *v0 = (1.0 - rc) * *v0 - high.0 * (*v1 - s);
                *v1 = (1.0 - rc) * *v1 + high.0 * *v0;
                s -= *v1;
            }
            s = shape(0.9, wet_gain * s);
            let (input, output) = &mut dc[ch];
            *output = 0.99 * *output + s - *input;
            *input = s;
            let wet = if crusher > 0 { *output * pattern_gain } else { *output };
            wet + x[ch] * dry_gain
        })
    })
}

/// The script engine's Mersenne Twister, so that tests can follow its choices.
struct Random {
    state: Vec<u32>,
    at: usize,
}

impl Random {
    fn new() -> Self {
        let mut state = vec![0x4141_f00du32];
        for i in 1..624u32 {
            let last = state[i as usize - 1];
            state.push((last ^ (last >> 30)).wrapping_mul(1_812_433_253).wrapping_add(i));
        }
        Self { state, at: 624 }
    }

    fn up_to(&mut self, amplitude: f32) -> f32 {
        if self.at >= 624 {
            self.at = 0;
            for k in 0..624 {
                let y = (self.state[k] & 0x8000_0000) | (self.state[(k + 1) % 624] & 0x7fff_ffff);
                let twist = if y & 1 == 1 { 0x9908_b0df } else { 0 };
                self.state[k] = self.state[(k + 397) % 624] ^ (y >> 1) ^ twist;
            }
        }
        let mut y = self.state[self.at];
        self.at += 1;
        y ^= y >> 11;
        y ^= (y << 7) & 0x9d2c_5680;
        y ^= (y << 15) & 0xefc6_0000;
        y ^= y >> 18;
        y as f32 * (1.0 / u32::MAX as f32) * amplitude
    }
}

/// Repeats, reverses and speeds up short recordings of the sound whenever it gets quiet.
fn glitch(v: &[f32], rate: f32) -> Built {
    let length = v[0] * rate / 1000.0;
    let (mix, count) = (v[1] / 100.0, v[2].round());
    let (repeat, pitch, reverse, fade) = (v[3], v[4], v[5], v[6]);
    let (threshold, attack) = (v[7], v[8] / 100_000.0);
    let notes: &'static [f32] = match v[9].round() as u32 {
        1 => &[1.0, 1.259_93, 1.498_30, 2.0],
        2 => &[1.0, 1.189_20, 1.498_30, 2.0],
        3 => &[1.0, 1.498_30, 2.0],
        4 => &[1.0, 2.0, 3.0],
        _ => &[],
    };
    let mut buffers = vec![vec![[0f32; 2]; length as usize + 3]; count as usize];
    let pick = move |random: &mut Random| (random.up_to(count) as usize).min(count as usize - 1);
    let mut random = Random::new();
    let mut recording: Option<(usize, usize)> = None;
    let (mut playing, mut cursor, mut speed, mut note) = (0usize, 0f32, 1f32, 0usize);
    let (mut level, mut loudest, mut gain) = (0f32, 0f32, 0f32);
    each(move |x| {
        recording = match recording {
            Some((buffer, at)) => {
                buffers[buffer][at] = x;
                ((at + 1) as f32 <= length).then_some((buffer, at + 1))
            }
            None => Some((pick(&mut random), 0)),
        };
        if cursor.floor() > length {
            cursor = 0.0;
            if random.up_to(100.0) > repeat {
                playing = pick(&mut random);
            }
            if notes.is_empty() {
                speed = if random.up_to(100.0) > 110.0 - pitch { 2.0 } else { 1.0 };
            } else {
                speed = notes[note];
                note = (note + 1) % notes.len();
            }
            let buffer = &mut buffers[playing];
            if random.up_to(100.0) > 105.0 - reverse {
                for i in 0..(length / 2.0 - 2.0).ceil().max(0.0) as usize {
                    buffer.swap(i, (length - i as f32 - 1.0) as usize);
                }
            }
            if random.up_to(100.0) > 105.0 - fade {
                buffer[..length.ceil() as usize].iter_mut().for_each(|x| *x = x.map(|x| x * 0.85));
            }
        }
        let at = cursor.floor();
        let edge = if at < 48.0 {
            at / 48.0
        } else if at > length - 48.0 {
            (length - at - 1.0) / 48.0
        } else {
            1.0
        };
        let glitched = buffers[playing][at as usize].map(|x| x * edge);
        cursor += speed;
        let peak = x[0].abs().max(x[1].abs());
        let speed_of_level = if peak > level { 0.1 } else { 0.02 };
        level = level * (1.0 - speed_of_level) + speed_of_level * peak;
        let target =
            if level > (threshold / 100.0).max(loudest * threshold / 65.0) { 1.0 } else { 1.0 - mix };
        loudest = if level > loudest { loudest * 0.1 + level * 0.9 } else { loudest * 0.999_98 };
        gain = if target > gain {
            gain * 0.95 + 0.05 * target
        } else {
            gain * (1.0 - attack) + attack * target
        };
        channels(|ch| x[ch] * gain + glitched[ch] * (1.0 - gain))
    })
}

/// Short-time Fourier processing with the script engine's windows: a long one for analysis and a
/// short one, a quarter of the size, for synthesis, which keeps the delay at half the size.
struct Spectral<F> {
    size: usize,
    analysis: Vec<f32>,
    synthesis: Vec<f32>,
    input: [Vec<f32>; 2],
    output: [Vec<f32>; 2],
    position: usize,
    bins: [Vec<Complex32>; 2],
    time: Vec<f32>,
    scratch: Vec<Complex32>,
    forward: Arc<dyn RealToComplex<f32>>,
    inverse: Arc<dyn ComplexToReal<f32>>,
    change: F,
}

impl<F: FnMut(&mut [Vec<Complex32>; 2]) + Send> Spectral<F> {
    /// `change` receives the spectra of both channels, twice as large as the plain transform's.
    fn new(size: usize, sharpness: f64, change: F) -> Self {
        let hop = size / 4;
        let (k, m) = (size as f64, hop as f64);
        let raised = |x: f64, n: f64| 0.5 * (1.0 - (2.0 * std::f64::consts::PI * x / n).cos());
        let analysis: Vec<f32> = (0..size)
            .map(|i| {
                let i = i as f64;
                if i < k - m {
                    raised(i + 1.0, (k - m) * 2.0 + 2.0).powf(sharpness) as f32
                } else {
                    let x = raised(m + i - (k - m) + 1.0, m * 2.0 + 2.0);
                    x.sqrt().powf(sharpness.min(1.02)) as f32
                }
            })
            .collect();
        let synthesis = (0..2 * hop)
            .map(|i| {
                let window = raised(i as f64, 2.0 * m) as f32 / analysis[size - 2 * hop + i];
                window * 0.5 / size as f32
            })
            .collect();
        let mut planner = RealFftPlanner::new();
        let (forward, inverse) = (planner.plan_fft_forward(size), planner.plan_fft_inverse(size));
        let scratch = forward.get_scratch_len().max(inverse.get_scratch_len());
        let bins = vec![Complex32::default(); size / 2 + 1];
        Self {
            size,
            analysis,
            synthesis,
            input: [vec![0.0; size], vec![0.0; size]],
            output: [vec![0.0; 2 * hop], vec![0.0; 2 * hop]],
            position: 0,
            bins: [bins.clone(), bins],
            time: vec![0.0; size],
            scratch: vec![Complex32::default(); scratch],
            forward,
            inverse,
            change,
        }
    }

    fn process_hop(&mut self) {
        let hop = self.size / 4;
        for ch in 0..2 {
            for ((t, x), w) in self.time.iter_mut().zip(&self.input[ch]).zip(&self.analysis) {
                *t = 2.0 * x * w;
            }
            let bins = &mut self.bins[ch];
            let _ = self.forward.process_with_scratch(&mut self.time, bins, &mut self.scratch);
            self.input[ch].copy_within(hop.., 0);
        }
        (self.change)(&mut self.bins);
        for ch in 0..2 {
            let bins = &mut self.bins[ch];
            bins[0].im = 0.0;
            bins[self.size / 2].im = 0.0;
            let _ = self.inverse.process_with_scratch(bins, &mut self.time, &mut self.scratch);
            let output = &mut self.output[ch];
            output.copy_within(hop.., 0);
            output[hop..].fill(0.0);
            let tail = &self.time[self.size - 2 * hop..];
            for ((out, t), w) in output.iter_mut().zip(tail).zip(&self.synthesis) {
                *out += t * w;
            }
        }
    }
}

impl<F: FnMut(&mut [Vec<Complex32>; 2]) + Send> Effect for Spectral<F> {
    fn latency_frames(&self) -> usize {
        self.size / 2
    }

    fn process(&mut self, samples: &mut [f32]) {
        let hop = self.size / 4;
        for frame in samples.chunks_exact_mut(2) {
            for (ch, x) in frame.iter_mut().enumerate() {
                self.input[ch][self.size - hop + self.position] = *x;
                *x = self.output[ch][self.position];
            }
            self.position += 1;
            if self.position == hop {
                self.position = 0;
                self.process_hop();
            }
        }
    }
}

/// Finds what both channels have in common, usually the voice, and adds `gain` times that.
fn add_centre(bins: &mut [Vec<Complex32>; 2], gain: f32) {
    let [left, right] = bins;
    for (l, r) in left.iter_mut().zip(right) {
        let (sum, difference) = (*l + *r, *l - *r);
        if sum.norm_sqr() > f32::EPSILON {
            let share = 0.5 - (difference.norm_sqr() / sum.norm_sqr()).sqrt() * 0.5;
            let centre = sum * share * gain;
            *l += centre;
            *r += centre;
        }
    }
}

/// A function sampled at regular steps, read with linear interpolation.
struct Table {
    start: f32,
    step: f32,
    values: Vec<f32>,
}

impl Table {
    fn new(start: f64, step: f64, end: f64, f: impl Fn(f64) -> f64) -> Self {
        let count = ((end - start) / step).round() as usize + 2;
        let values = (0..count).map(|i| f(start + step * i as f64) as f32).collect();
        Self { start: start as f32, step: step as f32, values }
    }

    fn at(&self, x: f32) -> f32 {
        let place = ((x - self.start) / self.step).max(0.0);
        let i = (place as usize).min(self.values.len() - 2);
        self.values[i] + (self.values[i + 1] - self.values[i]) * (place - i as f32).min(1.0)
    }
}

/// exp(E1(x) / 2), the log-spectral amplitude estimator's gain.
fn exp_half_expint(x: f64) -> f64 {
    let integral = if x < 1.0 {
        let (mut sum, mut term) = (-0.577_215_664_901_532_9 - x.ln(), -1.0);
        for k in 1..30 {
            term *= -x / f64::from(k);
            sum += term / f64::from(k);
        }
        sum
    } else {
        // Continued fraction, evaluated from the inside out.
        let inner = (1..200).rev().fold(0.0, |f, k| {
            let k = f64::from(k);
            k / (1.0 + k / (x + f))
        });
        (-x).exp() / (x + inner)
    };
    (0.5 * integral).exp()
}

/// Learns the steady noise in each band and turns down what does not rise above it.
/// The script misspells the sample rate, which freezes its smoothing; here it works.
fn denoise(rate: f32) -> Built {
    const SIZE: usize = 2048;
    let hop = (SIZE / 2) as f32 / rate;
    let (cap, smoothing) = ((-hop / 0.01).exp(), (-hop / 0.9).exp());
    let tables = [(0.001, 0.001, 0.5), (0.5, 0.004, 1.5), (1.5, 0.016, 3.5), (3.5, 0.128, 7.0)]
        .map(|(start, step, end)| (end as f32, Table::new(start, step, end, exp_half_expint)));
    let absence = Table::new(-9.9, 0.01, 0.0, |x| 1.0 / (1.0 + (1.0 + 10f64.powf(1.5)) * x.exp()));
    let amplitude = move |x: f32| {
        if x < 0.001 {
            return 23.706_984;
        }
        tables.iter().find(|(end, _)| x < *end).map_or(1.0, |(_, table)| table.at(x))
    };
    let mut state = [vec![(0.5f32, 1f32); SIZE / 2 + 1], vec![(0.5f32, 1f32); SIZE / 2 + 1]];
    Box::new(Spectral::new(SIZE, 1.0, move |bins| {
        for (bins, state) in bins.iter_mut().zip(&mut state) {
            for (bin, (noise, previous)) in bins.iter_mut().zip(state) {
                let power = bin.norm_sqr();
                let ratio = -0.969_346_6 * power / *noise;
                let quiet = if ratio < -9.9 {
                    1.0
                } else if ratio > -0.0001 {
                    0.029_744_6
                } else {
                    absence.at(ratio)
                };
                let quiet = quiet.min(cap);
                let estimate = (1.0 - quiet) * power + quiet * *noise;
                // Kept above zero, so that digital silence cannot divide by zero later.
                *noise = (0.95 * *noise + 0.015 * estimate).max(f32::MIN_POSITIVE);
                let above = power / *noise;
                let signal = smoothing * *previous + (1.0 - smoothing) * (above - 1.0).max(0.0);
                let gain = if signal < f32::EPSILON || above < f32::EPSILON {
                    0.0
                } else {
                    let share = signal / (1.0 + signal);
                    (share * amplitude(share * above)).min(1.0)
                };
                *previous = above * gain * gain;
                *bin *= gain;
            }
        }
    }))
}

/// Keeps only the surroundings of the strongest frequency and follows it.
struct PeakFollow {
    window: Vec<f32>,
    /// Both channels as one complex signal: the block being heard and the one before it.
    current: Vec<Complex32>,
    last: Vec<Complex32>,
    next: Vec<Complex32>,
    position: usize,
    centre: f32,
    first: usize,
    end: usize,
    slope: f32,
    width: f32,
    attack: f32,
    peak_gain: f32,
    other_gain: f32,
    forward: Arc<dyn rustfft::Fft<f32>>,
    inverse: Arc<dyn rustfft::Fft<f32>>,
    scratch: Vec<Complex32>,
}

impl PeakFollow {
    const SIZE: usize = 2048;

    fn new(v: &[f32], rate: f32) -> Self {
        let half = Self::SIZE / 2;
        let bin = |hz: f32| ((half as f32 * hz * 2.0 / rate) as usize).min(half - 1);
        let mut planner = rustfft::FftPlanner::new();
        let forward = planner.plan_fft_forward(Self::SIZE);
        let inverse = planner.plan_fft_inverse(Self::SIZE);
        let scratch = forward.get_inplace_scratch_len().max(inverse.get_inplace_scratch_len());
        let zeros = vec![Complex32::default(); Self::SIZE];
        let scale = 1.0 / Self::SIZE as f32;
        Self {
            window: (0..half)
                .map(|i| {
                    let x = i as f32 * (PI / half as f32);
                    0.42 - 0.50 * x.cos() + 0.08 * (2.0 * x).cos()
                })
                .collect(),
            current: zeros.clone(),
            last: zeros.clone(),
            next: zeros,
            position: 0,
            centre: -1.0,
            first: bin(v[0].min(v[1])),
            end: bin(v[0].max(v[1])),
            width: v[2],
            peak_gain: db6(v[3]) * scale,
            other_gain: db6(v[4]) * scale,
            attack: if v[5] < 1.0 { 0.0 } else { (-(half as f32) / (v[5] * 0.001 * rate)).exp() },
            slope: v[6] / half as f32,
            forward,
            inverse,
            scratch: vec![Complex32::default(); scratch],
        }
    }

    fn process_block(&mut self) {
        let half = Self::SIZE / 2;
        std::mem::swap(&mut self.last, &mut self.current);
        self.current.copy_from_slice(&self.next);
        self.next.copy_within(half.., 0);
        self.forward.process_with_scratch(&mut self.current, &mut self.scratch);
        let (mut peak, mut peak_power) = (self.centre, 2f32.powf(-90.0 / 6.0));
        let mut weight = 0.0;
        for i in 0..(self.end - self.first).max(1) {
            let power = self.current[self.first + i].norm_sqr() * weight * weight;
            weight += self.slope;
            if power > peak_power {
                (peak, peak_power) = ((self.first + i) as f32, power);
            }
        }
        self.centre = if self.centre < 0.0 {
            peak
        } else {
            self.centre * self.attack + peak * (1.0 - self.attack)
        };
        let (left, right) = (self.centre * self.width * 0.25, self.centre * self.width * 0.5);
        for i in 0..half {
            let distance = i as f32 - self.centre;
            let reach = if distance < 0.0 { left } else { right };
            let gain = if self.centre < 0.0 {
                self.other_gain
            } else if left <= 1.0 {
                if i == (self.centre + 0.5) as usize { self.peak_gain } else { self.other_gain }
            } else if distance.abs() <= reach {
                let x = distance / reach;
                self.peak_gain * (1.0 - x * x) + self.other_gain * x * x
            } else {
                self.other_gain
            };
            self.current[i] *= gain;
            self.current[Self::SIZE - 1 - i] *= gain;
        }
        self.inverse.process_with_scratch(&mut self.current, &mut self.scratch);
    }
}

impl Effect for PeakFollow {
    fn latency_frames(&self) -> usize {
        Self::SIZE
    }

    fn process(&mut self, samples: &mut [f32]) {
        let half = Self::SIZE / 2;
        for frame in samples.chunks_exact_mut(2) {
            if self.position == half {
                self.position = 0;
                self.process_block();
            }
            let i = self.position;
            self.next[half + i] = Complex32::new(frame[0], frame[1]);
            let w = self.window[i];
            let out = self.current[i] * w + self.last[half + i] * (1.0 - w);
            (frame[0], frame[1]) = (out.re, out.im);
            self.position += 1;
        }
    }
}
