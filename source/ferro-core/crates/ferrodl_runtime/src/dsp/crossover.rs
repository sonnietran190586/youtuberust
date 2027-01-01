//! Linkwitz-Riley crossovers from JamesDSP's `generalFdesign.c`.

#[derive(Clone, Copy)]
pub struct Split {
    b1: f64,
    b2: f64,
    low: (f64, f64),
    high: (f64, f64),
    low_state: (f64, f64),
    high_state: (f64, f64),
}

impl Split {
    pub fn new(sample_rate: f64, corner: f64) -> Self {
        Self::build(sample_rate, corner, false)
    }

    pub fn all_pass(sample_rate: f64, corner: f64) -> Self {
        Self::build(sample_rate, corner, true)
    }

    fn build(sample_rate: f64, corner: f64, all_pass: bool) -> Self {
        // The original assumes 44.1 kHz or more; a corner above Nyquist would be unstable.
        let half = std::f64::consts::PI * corner.min(sample_rate * 0.49);
        let w = 2.0 * half;
        let k = w / (half / sample_rate).tan();
        let (w2, k2, wk) = (w * w, k * k, 2.0 * w * k);
        let sum = k2 + w2 + wk;
        let low = if all_pass {
            ((2.0 * w2 + 2.0 * k2) / sum, (w2 - k2) / sum)
        } else {
            (2.0 * w2 / sum, w2 / sum)
        };
        Self {
            b1: (2.0 * w2 - 2.0 * k2) / sum,
            b2: (k2 + w2 - wk) / sum,
            low,
            high: (-2.0 * k2 / sum, k2 / sum),
            low_state: (0.0, 0.0),
            high_state: (0.0, 0.0),
        }
    }

    pub fn low(&mut self, x: f64) -> f64 {
        Self::step(self.b1, self.b2, self.low, &mut self.low_state, x)
    }

    pub fn high(&mut self, x: f64) -> f64 {
        Self::step(self.b1, self.b2, self.high, &mut self.high_state, x)
    }

    fn step(b1: f64, b2: f64, a: (f64, f64), state: &mut (f64, f64), x: f64) -> f64 {
        let y = a.1 * x + state.0;
        state.0 = a.0 * x - b1 * y + state.1;
        state.1 = a.1 * x - b2 * y;
        y
    }
}

/// `N` bands from `N - 1` corners. Each band also passes through all-passes at every corner above
/// it, which keeps the bands in phase with each other.
#[derive(Clone)]
pub struct Bands<const N: usize> {
    splits: Vec<Split>,
    all_passes: Vec<Vec<Split>>,
}

impl<const N: usize> Bands<N> {
    pub fn new(sample_rate: f64, corners: &[f64]) -> Self {
        assert_eq!(corners.len() + 1, N);
        Self {
            splits: corners.iter().map(|&c| Split::new(sample_rate, c)).collect(),
            all_passes: (1..N)
                .map(|i| corners[i..].iter().map(|&c| Split::all_pass(sample_rate, c)).collect())
                .collect(),
        }
    }

    pub fn process(&mut self, x: f64) -> [f64; N] {
        let mut out = [0.0; N];
        let mut rest = x;
        for i in 0..N - 1 {
            let low = self.splits[i].low(rest);
            rest = self.splits[i].high(rest);
            out[i] = self.all_passes[i].iter_mut().fold(low, |v, a| a.low(v));
        }
        out[N - 1] = rest;
        out
    }
}
