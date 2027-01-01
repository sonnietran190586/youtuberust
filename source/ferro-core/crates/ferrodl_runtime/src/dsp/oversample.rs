//! JamesDSP's `digitalFilters.c` rate converter: a 16th-order Butterworth low-pass.

const STAGES: usize = 8;

#[derive(Clone)]
struct LowPass {
    coefficients: [(f64, f64); STAGES],
    x1: f64,
    x2: f64,
    y1: [f64; STAGES],
    y2: [f64; STAGES],
}

impl LowPass {
    fn step(&mut self, input: f64) -> f64 {
        let (mut x, mut x1, mut x2) = (input, self.x1, self.x2);
        for (i, (a1, a2)) in self.coefficients.iter().enumerate() {
            let y = x + 2.0 * x1 + x2 + a1 * self.y1[i] + a2 * self.y2[i];
            (x, x1, x2) = (y, self.y1[i], self.y2[i]);
            self.y2[i] = self.y1[i];
            self.y1[i] = y;
        }
        self.x2 = self.x1;
        self.x1 = input;
        x
    }
}

#[derive(Clone)]
pub struct Oversampler {
    pub factor: usize,
    gain: f32,
    up: LowPass,
    down: LowPass,
}

impl Oversampler {
    pub fn new(factor: usize) -> Self {
        let order = 2 * STAGES;
        let cutoff = 2.0 * (std::f64::consts::PI * 0.89 / (2 * factor) as f64).tan();
        let mut gain = 1.0;
        let coefficients = std::array::from_fn(|k| {
            let theta = (2 * k + 1) as f64 * std::f64::consts::PI / (2 * order) as f64;
            // One pole of the conjugate pair, moved to the z-plane by the bilinear transform.
            let (re, im) = (-theta.sin() * cutoff, theta.cos() * cutoff);
            let size = (2.0 - re).powi(2) + im * im;
            gain *= cutoff * cutoff / size;
            let z = ((4.0 - re * re - im * im) / size, 4.0 * im / size);
            (2.0 * z.0, -(z.0 * z.0 + z.1 * z.1))
        });
        let filter =
            LowPass { coefficients, x1: 0.0, x2: 0.0, y1: [0.0; STAGES], y2: [0.0; STAGES] };
        Self { factor, gain: gain as f32, up: filter.clone(), down: filter }
    }

    /// The `index`-th of the `factor` output samples for one input sample.
    pub fn up(&mut self, input: f32, index: usize) -> f32 {
        let x = if index == 0 { input * self.factor as f32 } else { 0.0 };
        self.up.step(f64::from(x)) as f32 * self.gain
    }

    /// Low-passes one sample at the high rate; the caller keeps every `factor`-th result.
    pub fn down(&mut self, input: f32) -> f32 {
        (self.down.step(f64::from(input)) * f64::from(self.gain)) as f32
    }
}
