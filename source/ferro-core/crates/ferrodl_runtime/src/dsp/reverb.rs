//! Reverb: Sean Connelly's sndfilter (MIT), as modified in JamesDSP's `reverb.c`.

use super::Effect;
use std::f32::consts::{LN_2, PI};

/// Early mix, early dB, dry dB, early size, early width, width, wet dB, wander, bass, spin,
/// input / bass / damping / output low-pass Hz, decay seconds, delay seconds.
type Preset = (usize, [f32; 16]);

#[rustfmt::skip]
const PRESETS: [Preset; 19] = [
    (1, [0.40, -9.0, -7.0, 1.6, 0.7, 1.0, 0.0, 0.25, 0.15, 0.7, 17000.0, 500.0, 7000.0, 10000.0, 3.2, 0.020]),
    (1, [0.30, -9.0, -7.0, 1.0, 0.7, 1.0, -8.0, 0.3, 0.25, 0.7, 18000.0, 600.0, 9000.0, 17000.0, 2.1, 0.010]),
    (1, [0.30, -9.0, -7.0, 1.0, 0.7, 1.0, -8.0, 0.25, 0.20, 0.5, 18000.0, 600.0, 7000.0, 9000.0, 2.3, 0.010]),
    (1, [0.30, -9.0, -7.0, 1.2, 0.7, 1.0, -8.0, 0.25, 0.20, 0.7, 18000.0, 500.0, 8000.0, 16000.0, 2.8, 0.010]),
    (1, [0.30, -9.0, -7.0, 1.2, 0.7, 1.0, -8.0, 0.2, 0.15, 0.5, 18000.0, 500.0, 6000.0, 8000.0, 2.9, 0.010]),
    (1, [0.20, -9.0, -7.0, 1.4, 0.7, 1.0, -8.0, 0.15, 0.20, 1.0, 18000.0, 400.0, 9000.0, 14000.0, 3.8, 0.018]),
    (1, [0.20, -9.0, -7.0, 1.5, 0.7, 1.0, -8.0, 0.20, 0.20, 0.5, 18000.0, 400.0, 5000.0, 7000.0, 4.2, 0.018]),
    (1, [0.70, -8.0, -7.0, 0.7, -0.4, 0.8, -8.0, 0.20, 0.30, 1.6, 18000.0, 1000.0, 18000.0, 18000.0, 0.5, 0.005]),
    (1, [0.70, -8.0, -7.0, 0.8, 0.6, 0.9, -8.0, 0.30, 0.30, 0.4, 18000.0, 300.0, 10000.0, 18000.0, 0.5, 0.005]),
    (1, [0.50, -8.0, -7.0, 1.2, -0.4, 0.8, -8.0, 0.20, 0.10, 1.6, 18000.0, 1000.0, 18000.0, 18000.0, 0.8, 0.008]),
    (1, [0.50, -8.0, -7.0, 1.2, 0.6, 0.9, -8.0, 0.30, 0.10, 0.4, 18000.0, 300.0, 10000.0, 18000.0, 1.2, 0.016]),
    (1, [0.20, -8.0, -7.0, 2.2, -0.4, 0.9, -8.0, 0.20, 0.10, 1.6, 18000.0, 1000.0, 16000.0, 18000.0, 1.8, 0.010]),
    (1, [0.20, -8.0, -7.0, 2.2, 0.6, 0.9, -8.0, 0.30, 0.10, 0.4, 18000.0, 500.0, 9000.0, 18000.0, 1.9, 0.020]),
    (1, [0.50, -7.0, -6.0, 1.2, -0.4, 0.8, -70.0, 0.20, 0.10, 1.6, 18000.0, 1000.0, 18000.0, 18000.0, 0.8, 0.008]),
    (1, [0.50, -7.0, -6.0, 1.2, 0.6, 0.9, -70.0, 0.30, 0.10, 0.4, 18000.0, 300.0, 10000.0, 18000.0, 1.2, 0.016]),
    (2, [0.00, -30.0, -12.0, 1.0, 1.0, 1.0, -8.0, 0.20, 0.10, 1.6, 18000.0, 1000.0, 16000.0, 18000.0, 1.8, 0.0]),
    (2, [0.00, -30.0, -12.0, 1.0, 1.0, 1.0, -8.0, 0.30, 0.20, 0.4, 18000.0, 500.0, 9000.0, 18000.0, 1.9, 0.0]),
    (2, [0.10, -16.0, -14.0, 1.0, 0.1, 1.0, -5.0, 0.35, 0.05, 1.0, 18000.0, 100.0, 10000.0, 18000.0, 12.0, 0.0]),
    (2, [0.10, -16.0, -14.0, 1.0, 0.1, 1.0, -5.0, 0.40, 0.05, 1.0, 18000.0, 100.0, 9000.0, 18000.0, 30.0, 0.0]),
];

/// `(delay in seconds, gain)` of the early reflections, left and right.
#[rustfmt::skip]
const EARLY: [[(f32, f32); 18]; 2] = [
    [(0.0043, 0.841), (0.0215, 0.504), (0.0225, 0.491), (0.0268, 0.379), (0.0270, 0.380), (0.0298, 0.346),
     (0.0458, 0.289), (0.0485, 0.272), (0.0572, 0.192), (0.0587, 0.193), (0.0595, 0.217), (0.0612, 0.181),
     (0.0707, 0.180), (0.0708, 0.181), (0.0726, 0.176), (0.0741, 0.142), (0.0753, 0.167), (0.0797, 0.134)],
    [(0.0053, 0.842), (0.0225, 0.506), (0.0235, 0.489), (0.0278, 0.382), (0.0290, 0.300), (0.0288, 0.346),
     (0.0468, 0.290), (0.0475, 0.271), (0.0582, 0.193), (0.0577, 0.192), (0.0575, 0.217), (0.0622, 0.195),
     (0.0697, 0.192), (0.0718, 0.166), (0.0736, 0.186), (0.0751, 0.131), (0.0763, 0.168), (0.0817, 0.133)],
];
const DIFFUSERS: [[usize; 10]; 2] = [
    [617, 535, 434, 347, 218, 162, 144, 122, 109, 74],
    [603, 547, 416, 364, 236, 162, 140, 131, 111, 79],
];
const CROSS: [[usize; 4]; 2] = [[430, 341, 264, 174], [447, 324, 247, 191]];
/// Output taps, in units of the size factor.
const TAPS: [[usize; 16]; 2] = [
    [1, 40, 192, 276, 321, 110, 468, 1572, 121, 480, 103, 26, 780, 1200, 310, 780],
    [625, 468, 312, 24, 36, 790, 189, 8, 10, 359, 30, 10, 109, 1310, 800, 10],
];

fn next_prime(mut n: usize) -> usize {
    let is_prime = |n: usize| n >= 2 && (2..).take_while(|d| d * d <= n).all(|d| n % d != 0);
    while !is_prime(n) {
        n += 1;
    }
    n
}

fn linear(db: f32) -> f32 {
    10f32.powf(0.05 * db)
}

/// A circular buffer. `get(1)` is the last value written, `oldest` the next one overwritten.
#[derive(Clone)]
struct Line {
    buffer: Vec<f32>,
    position: usize,
}

impl Line {
    fn new(size: usize) -> Self {
        Self { buffer: vec![0.0; size.max(1)], position: 0 }
    }

    fn oldest(&self) -> f32 {
        self.buffer[self.position]
    }

    fn get(&self, offset: usize) -> f32 {
        let size = self.buffer.len();
        self.buffer[(self.position + size - offset.clamp(1, size)) % size]
    }

    fn push(&mut self, x: f32) -> f32 {
        let out = std::mem::replace(&mut self.buffer[self.position], x);
        self.position += 1;
        if self.position == self.buffer.len() {
            self.position = 0;
        }
        out
    }
}

#[derive(Clone, Copy)]
struct OnePole {
    b1: f32,
    b2: f32,
    a: f32,
    state: f32,
}

impl OnePole {
    fn new(rate: f32, frequency: f32, high: bool) -> Self {
        let t = (PI * frequency.clamp(0.0, rate * 0.5) / rate).tan();
        let (b1, b2) =
            if high { (1.0 / (1.0 + t), -1.0 / (1.0 + t)) } else { (t / (1.0 + t), t / (1.0 + t)) };
        Self { b1, b2, a: (1.0 - t) / (1.0 + t), state: 0.0 }
    }

    fn step(&mut self, x: f32) -> f32 {
        let y = x * self.b1 + self.state;
        self.state = y * self.a + x * self.b2;
        y
    }
}

#[derive(Clone, Copy)]
struct Biquad {
    b: [f32; 3],
    a: [f32; 2],
    x: [f32; 2],
    y: [f32; 2],
}

impl Biquad {
    fn low_pass(cosine: f32, alpha: f32) -> Self {
        let scale = 1.0 / (1.0 + alpha);
        let b = scale * (1.0 - cosine) * 0.5;
        let a = [scale * -2.0 * cosine, scale * (1.0 - alpha)];
        Self { b: [b, 2.0 * b, b], a, x: [0.0; 2], y: [0.0; 2] }
    }

    fn all_pass(cosine: f32, alpha: f32) -> Self {
        let scale = 1.0 / (1.0 + alpha);
        let a = [scale * -2.0 * cosine, scale * (1.0 - alpha)];
        Self { b: [a[1], a[0], scale * (1.0 + alpha)], a, x: [0.0; 2], y: [0.0; 2] }
    }

    /// Cosine and alpha for a bandwidth in octaves. Stays below Nyquist, where sin is zero.
    fn octaves(rate: f32, frequency: f32, bandwidth: f32) -> (f32, f32) {
        let omega = 2.0 * PI * frequency.min(rate * 0.49) / rate;
        let sine = omega.sin();
        (omega.cos(), sine * (LN_2 * 0.5 * bandwidth * omega / sine).sinh())
    }

    fn step(&mut self, x: f32) -> f32 {
        let y = x * self.b[0] + self.x[0] * self.b[1] + self.x[1] * self.b[2]
            - self.y[0] * self.a[0]
            - self.y[1] * self.a[1];
        self.x = [x, self.x[0]];
        self.y = [y, self.y[0]];
        y
    }
}

#[derive(Clone)]
struct AllPass {
    line: Line,
    feedback: f32,
    decay: f32,
}

impl AllPass {
    fn new(size: usize, feedback: f32, decay: f32) -> Self {
        Self { line: Line::new(size), feedback, decay }
    }

    /// Feeds `x` in; `inner` transforms what enters the line. Nesting this gives the original's
    /// second- and third-order all-passes.
    fn step(&mut self, x: f32, inner: impl FnOnce(f32) -> f32) -> f32 {
        let old = self.line.oldest();
        let v = x + self.feedback * old;
        self.line.push(inner(v));
        self.decay * old - self.feedback * v
    }
}

/// A line whose read position moves with `modulation` (-1 to 1).
#[derive(Clone)]
struct Moving {
    buffer: Vec<f32>,
    write: usize,
    read: usize,
    depth: usize,
}

impl Moving {
    fn new(size: usize, depth: usize) -> Self {
        let depth = depth.clamp(1, size.max(1));
        let size = size.max(1) + depth;
        Self { buffer: vec![0.0; size], write: 0, read: (depth * 2) % size, depth }
    }

    /// The two neighbouring samples at the moved position and the fraction between them.
    fn read(&self, modulation: f32) -> (f32, f32, f32) {
        let offset = (modulation + 1.0) * self.depth as f32;
        let whole = offset.floor();
        let size = self.buffer.len() as i64;
        let at = (self.read as i64 - whole as i64).rem_euclid(size);
        let before = (at - 1).rem_euclid(size);
        (self.buffer[at as usize], self.buffer[before as usize], offset - whole)
    }

    fn get(&self, offset: usize) -> f32 {
        let size = self.buffer.len();
        self.buffer[(self.read + size - offset.clamp(1, size)) % size]
    }

    fn push(&mut self, x: f32) {
        self.buffer[self.write] = x;
        self.write = (self.write + 1) % self.buffer.len();
        self.read = (self.read + 1) % self.buffer.len();
    }
}

#[derive(Clone)]
struct MovingAllPass {
    line: Moving,
    feedback: f32,
    decay: f32,
    state: f32,
}

impl MovingAllPass {
    fn new(size: usize, depth: usize, feedback: f32, decay: f32) -> Self {
        Self { line: Moving::new(size, depth), feedback, decay, state: 0.0 }
    }

    fn step(&mut self, x: f32, modulation: f32, feedback_modulation: f32) -> f32 {
        let feedback = self.feedback + feedback_modulation;
        let (at, before, fraction) = self.line.read(modulation);
        self.state = before + (1.0 - fraction) * (at - self.state);
        let v = x + self.state * feedback;
        self.line.push(v);
        self.decay * self.state - v * feedback
    }
}

struct Lfo {
    re: f32,
    im: f32,
    sin: f32,
    cos: f32,
    count: u32,
}

impl Lfo {
    fn new(rate: f32, frequency: f32) -> Self {
        let theta = 2.0 * PI * frequency / rate;
        Self { re: 1.0, im: 0.0, sin: theta.sin(), cos: theta.cos(), count: 0 }
    }

    fn step(&mut self) -> f32 {
        let out = self.im;
        let (re, im) =
            (self.re * self.cos - self.im * self.sin, self.re * self.sin + self.im * self.cos);
        // Rounding slowly changes the amplitude, so it is reset now and then.
        let scale = if self.count > 100_000 { 1.0 / (re * re + im * im).sqrt() } else { 1.0 };
        self.count = if self.count > 100_000 { 0 } else { self.count + 1 };
        (self.re, self.im) = (re * scale, im * scale);
        out
    }
}

const NOISE: usize = 1 << 11;

/// Fractal noise, generated a block at a time.
struct Noise {
    buffer: Box<[f32]>,
    position: usize,
    seed: u32,
    counter: u32,
}

impl Noise {
    fn random(&mut self) -> f32 {
        const M: u32 = 0x5bd1_e995;
        let k = self.counter.wrapping_mul(M);
        self.counter = self.counter.wrapping_add(1);
        self.seed = (k ^ (k >> 24) ^ self.seed.wrapping_mul(M)).wrapping_mul(M);
        f32::from_bits(0x3F80_0000 | ((self.seed ^ (self.seed >> 13)) & 0x007F_FFFF)) - 1.0
    }

    fn step(&mut self) -> f32 {
        if self.position >= NOISE {
            self.position = 0;
            self.buffer[0] = 0.0;
            let (mut length, mut roughness) = (NOISE, 0.8);
            while length > 1 {
                let mut left = 0.0;
                for i in (0..NOISE / length).rev() {
                    let right = left;
                    left = self.buffer[i * length];
                    let v = (left + right) * 0.5 + roughness * (2.0 * self.random() - 1.0);
                    self.buffer[i * length + length / 2] = v.clamp(-1.0, 1.0);
                }
                length /= 2;
                roughness *= std::f32::consts::FRAC_1_SQRT_2;
            }
        }
        self.position += 1;
        self.buffer[self.position - 1]
    }
}

struct EarlyChannel {
    line: Line,
    taps: [(usize, f32); 18],
    cross_delay: Line,
    cross_pass: Biquad,
    pass: Biquad,
    high: OnePole,
    low: OnePole,
}

struct Channel {
    early: EarlyChannel,
    upsample: Biquad,
    /// The original's shortest delay line still holds the direct sound back by one sample.
    direct: f32,
    dc: (f32, f32),
    diffusers: Vec<MovingAllPass>,
    cross: Vec<AllPass>,
    cross_low: OnePole,
    bass_pass: Biquad,
    bass_low: Biquad,
    damp_low: OnePole,
    damp1: MovingAllPass,
    damp_delay: Line,
    damp2: MovingAllPass,
    delay1: Line,
    second: [AllPass; 2],
    delay2: Line,
    third_line: Moving,
    third_feedback: f32,
    third_decay: f32,
    third: [AllPass; 2],
    loop_delay: Line,
    comb: Line,
    last_low: Biquad,
    last_delay: Line,
}

pub struct Reverb {
    channels: [Channel; 2],
    oversampling: usize,
    dc_gain: f32,
    noise: Noise,
    lfo1: Lfo,
    lfo1_low: OnePole,
    lfo2: Lfo,
    lfo2_low: OnePole,
    taps: [[usize; 16]; 2],
    early_mix: f32,
    early_wet: f32,
    early_width: [f32; 2],
    dry: f32,
    wet: [f32; 2],
    wander: f32,
    bass: f32,
    loop_decay: f32,
}

impl Reverb {
    pub fn new(preset: usize, sample_rate: u32) -> Self {
        let (oversampling, p) = PRESETS[preset.min(PRESETS.len() - 1)];
        let [early_mix, early_db, dry_db, early_size, early_width, width, wet_db, wander, bass, spin, input_low, bass_low, damp_low, output_low, rt60, delay] =
            p;
        let base_rate = sample_rate as f32;
        let os_rate = sample_rate as usize * oversampling;
        let rate = os_rate as f32;
        // The original always runs at 44.1 or 48 kHz and caps its buffers for that.
        let factor = (os_rate / 34_125).max(1);
        let room = (sample_rate as usize).div_ceil(48_000);
        let line = |size: usize, cap: usize| Line::new(size.min(cap * room));
        let sized = |size: usize, cap: usize| next_prime(size * factor).min(cap * room);
        let depth = next_prime(10 * os_rate / 34_125).min(137 * room);
        let decay = |x: f32| 10f32.powf(x.log10() / rt60);
        let (decay1, decay2, decay3) = (decay(0.938), decay(0.844), decay(0.906));
        let octaves = |f, bandwidth| Biquad::octaves(rate, f, bandwidth);
        let early_pass = |f| {
            let (c, a) = Biquad::octaves(base_rate, f, 4.0);
            Biquad::all_pass(c, a)
        };
        let channel = |ch: usize| {
            let pick = |left: usize, right: usize| if ch == 0 { left } else { right };
            let early_factor = early_size * base_rate;
            let taps = EARLY[ch].map(|(seconds, gain)| ((seconds * early_factor) as usize, gain));
            let moving = |size, cap: usize, depth, feedback, decay| {
                MovingAllPass::new(sized(size, cap), depth, feedback, decay)
            };
            let damp_depth = next_prime(32 * factor).min(137 * room);
            let up = 2.0 * PI / (2 * oversampling) as f32;
            let (bass_pass, bass_filter) = (octaves(150.0, 4.0), octaves(bass_low, 2.0));
            let last = octaves(output_low, 1.0);
            Channel {
                early: EarlyChannel {
                    line: line(taps[17].0 + 10, 3000),
                    taps,
                    cross_delay: line((0.0002 * base_rate) as usize, 3000),
                    cross_pass: early_pass(740.0),
                    pass: early_pass(150.0),
                    high: OnePole::new(base_rate, 4.0, true),
                    low: OnePole::new(base_rate, 20_000.0, false),
                },
                upsample: Biquad::low_pass(up.cos(), up.sin() * 2.0 * 0.577_350_26),
                direct: 0.0,
                dc: (0.0, 0.0),
                diffusers: DIFFUSERS[ch].map(|s| moving(s, 3600, depth, -0.78, 1.0)).to_vec(),
                cross: CROSS[ch].map(|s| AllPass::new(sized(s, 3400), 0.78, 1.0)).to_vec(),
                cross_low: OnePole::new(rate, input_low, false),
                bass_pass: Biquad::all_pass(bass_pass.0, bass_pass.1),
                bass_low: Biquad::low_pass(bass_filter.0, bass_filter.1),
                damp_low: OnePole::new(rate, damp_low, false),
                damp1: moving(pick(239, 205), 3600, damp_depth, 0.375, decay2),
                damp_delay: Line::new(sized(pick(2, 1), 3000)),
                damp2: moving(pick(392, 329), 3600, damp_depth, 0.312, decay3),
                delay1: Line::new(sized(pick(1055, 1460), 3000)),
                second: [
                    AllPass::new(sized(pick(1944, 2032), 4200), 0.250, decay1),
                    AllPass::new(sized(pick(612, 368), 3000), 0.406, decay2),
                ],
                delay2: Line::new(sized(pick(344, 500), 3000)),
                third_line: Moving::new(
                    sized(pick(1212, 1452), 4000),
                    sized(pick(121, 5), 600),
                ),
                third_feedback: 0.250,
                third_decay: decay1,
                third: [
                    AllPass::new(sized(pick(816, 688), 2000), 0.250, decay1),
                    AllPass::new(sized(pick(1264, 1340), 3000), 0.406, decay2),
                ],
                loop_delay: Line::new(sized(pick(1572, 16), 3000)),
                comb: line(next_prime(22 * os_rate / 1000), 1500),
                last_low: Biquad::low_pass(last.0, last.1),
                last_delay: line((rate * delay) as usize, 3000),
            }
        };
        let angle = 2.0 * PI * 5.0 / rate;
        let root3 = 1.732_050_8_f32;
        let wet = linear(wet_db);
        Self {
            channels: [channel(0), channel(1)],
            oversampling,
            dc_gain: (root3 - 2.0 * angle.sin()) / (angle.sin() + root3 * angle.cos()),
            noise: Noise {
                buffer: vec![0.0; NOISE].into_boxed_slice(),
                position: NOISE,
                seed: 123,
                counter: 456,
            },
            lfo1: Lfo::new(rate, spin),
            lfo1_low: OnePole::new(rate, 20.0, false),
            lfo2: Lfo::new(rate, (100.0 - (10.0 - spin) * (10.0 - spin)).sqrt() * 0.5),
            lfo2_low: OnePole::new(rate, 12.0, false),
            taps: TAPS.map(|side| side.map(|t| t * factor)),
            early_mix,
            early_wet: linear(early_db),
            early_width: [early_width * 0.5 + 0.5, (1.0 - early_width) * 0.5],
            dry: linear(dry_db),
            wet: [wet * (width * 0.5 + 0.5), wet * ((1.0 - width) * 0.5)],
            wander,
            bass,
            loop_decay: decay(0.237),
        }
    }

    fn early(&mut self, input: [f32; 2]) -> [f32; 2] {
        let wet: [f32; 2] = std::array::from_fn(|ch| {
            let e = &mut self.channels[ch].early;
            e.line.push(input[ch]);
            e.taps.iter().map(|&(offset, gain)| gain * e.line.get(offset)).sum()
        });
        std::array::from_fn(|ch| {
            let e = &mut self.channels[ch].early;
            let crossed = e.cross_delay.push(input[1 - ch] + wet[1 - ch]);
            let crossed = e.cross_pass.step(crossed);
            let x = e.pass.step(self.early_width[0] * wet[ch] + self.early_width[1] * crossed);
            e.low.step(e.high.step(x))
        })
    }

    /// One step of the late reverb at the oversampled rate.
    fn late(&mut self, input: [f32; 2]) -> [f32; 2] {
        let noise = self.noise.step();
        let lfo = self.lfo1_low.step((self.lfo1.step() + 0.09 * noise) * self.wander);
        let noise = noise * 0.06;
        let mut out = input;
        let mut crossed = [0.0; 2];
        for (ch, c) in self.channels.iter_mut().enumerate() {
            let y = input[ch] - c.dc.0 + self.dc_gain * c.dc.1;
            c.dc = (input[ch], y);
            out[ch] = y;
            for (i, diffuser) in c.diffusers.iter_mut().enumerate() {
                let sign = if i % 2 == 0 { -1.0 } else { 1.0 };
                let (m, f) = if ch == 0 { (lfo * sign, noise) } else { (lfo, noise * sign) };
                out[ch] = diffuser.step(out[ch], m, f);
            }
            crossed[ch] = c.cross.iter_mut().fold(out[ch], |x, a| a.step(x, |v| v));
        }
        let looped = [self.channels[0].loop_delay.oldest(), self.channels[1].loop_delay.oldest()];
        for (ch, c) in self.channels.iter_mut().enumerate() {
            let other = looped[1 - ch];
            let sign = if ch == 0 { 1.0 } else { -1.0 };
            let x = c.cross_low.step(out[ch] + 0.4 * crossed[1 - ch])
                + self.loop_decay
                    * (other + self.bass * c.bass_low.step(c.bass_pass.step(other)));
            let x = c.damp1.step(c.damp_low.step(x), sign * lfo, sign * noise);
            let x = c.damp2.step(c.damp_delay.push(x), -sign * lfo, -sign * noise);
            let [inner, outer] = &mut c.second;
            let x = outer.step(c.delay1.push(x), |v| inner.step(v, |v| v));
            let [middle, outer] = &mut c.third;
            let (line, feedback, decay) = (&mut c.third_line, c.third_feedback, c.third_decay);
            let x = outer.step(c.delay2.push(x), |v| {
                middle.step(v, |v| {
                    let (at, before, fraction) = line.read(sign * lfo);
                    let old = before * fraction + at * (1.0 - fraction);
                    let v = v + feedback * old;
                    line.push(v);
                    decay * old - feedback * v
                })
            });
            c.loop_delay.push(x);
        }
        let lfo = self.lfo2_low.step(self.lfo2.step() * self.wander);
        let mixed: [f32; 2] = std::array::from_fn(|ch| {
            let (a, b, t) = (&self.channels[ch], &self.channels[1 - ch], &self.taps[ch]);
            let second = a.delay2.get(t[1]) - b.delay2.get(t[2]) + a.delay2.get(t[3])
                - b.loop_delay.get(t[4])
                - b.delay1.get(t[5])
                - b.delay2.get(t[6]);
            let first = a.delay1.get(t[0]);
            let third = a.loop_delay.get(t[7]) + a.second[0].line.get(t[8])
                + a.second[1].line.get(t[9])
                - b.second[1].line.get(t[10])
                + a.third_line.get(t[11])
                + a.third[0].line.get(t[12])
                + a.third[1].line.get(t[13])
                - b.third[0].line.get(t[14]);
            first * 0.469 + second * 0.219 + third * 0.064 + a.loop_delay.get(t[15]) * 0.045
        });
        for (ch, c) in self.channels.iter_mut().enumerate() {
            let feedback = if ch == 0 { lfo } else { -lfo };
            let x = c.comb.oldest() * feedback + mixed[ch];
            c.comb.push(x);
            out[ch] = c.last_delay.push(c.last_low.step(x));
        }
        out
    }
}

impl Effect for Reverb {
    fn process(&mut self, samples: &mut [f32]) {
        for frame in samples.chunks_exact_mut(2) {
            let input = [frame[0], frame[1]];
            let early = self.early(input);
            let mut kept = [0.0; 2];
            for step in 0..self.oversampling {
                let x: [f32; 2] = std::array::from_fn(|ch| {
                    let x = early[ch] * self.early_mix + input[ch];
                    match (self.oversampling, step) {
                        (1, _) => x,
                        (n, 0) => self.channels[ch].upsample.step(x * n as f32),
                        _ => self.channels[ch].upsample.step(0.0),
                    }
                });
                let late = self.late(x);
                let direct: [f32; 2] = std::array::from_fn(|ch| {
                    std::mem::replace(&mut self.channels[ch].direct, x[ch])
                });
                // As in the original, only the first of the oversampled results is used.
                if step == 0 {
                    kept = std::array::from_fn(|ch| {
                        late[ch] * self.wet[0] + late[1 - ch] * self.wet[1] + direct[ch] * self.dry
                    });
                }
            }
            for ch in 0..2 {
                frame[ch] = kept[ch] + early[ch] * self.early_wet + input[ch] * self.dry;
            }
        }
    }
}
