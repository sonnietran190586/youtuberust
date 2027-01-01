//! Headphone correction from ViPER DDC files: JamesDSP's `vdc.c`.

use super::Effect;

#[derive(Clone, Copy, Debug, PartialEq)]
struct Section {
    b: [f64; 3],
    a: [f64; 2],
    state: [[f64; 2]; 2],
}

pub struct Ddc {
    sections: Vec<Section>,
}

impl Ddc {
    /// `None` when `text` is not a usable DDC file.
    pub fn new(text: &str, sample_rate: f64) -> Option<Self> {
        let sections = if sample_rate == 44_100.0 {
            parse(text, "SR_44100")?
        } else {
            let sections = parse(text, "SR_48000")?;
            sections.into_iter().map(|s| s.at_rate(48_000.0, sample_rate)).collect()
        };
        Some(Self { sections })
    }
}

fn parse(text: &str, label: &str) -> Option<Vec<Section>> {
    let start = text.find(label)? + label.len();
    let list = &text[start..];
    let list = &list[..list.find("SR_").unwrap_or(list.len())];
    let numbers: Vec<f64> = list
        .split(|c: char| !(c.is_ascii_alphanumeric() || "+-.".contains(c)))
        .filter_map(|n| n.parse().ok())
        .filter(|n: &f64| n.is_finite())
        .collect();
    let sections: Vec<Section> = numbers
        .chunks_exact(5)
        .map(|n| Section { b: [n[0], n[1], n[2]], a: [-n[3], -n[4]], state: [[0.0; 2]; 2] })
        .collect();
    (!sections.is_empty()).then_some(sections)
}

impl Section {
    /// Moves the filter to another sample rate through the bilinear transform. The original
    /// refits peaking filters instead, which silences files made of other filter types.
    fn at_rate(self, from: f64, to: f64) -> Self {
        if from == to {
            return self;
        }
        let c = (from - to) / (from + to);
        let convert = |p: [f64; 3]| {
            [
                p[0] + p[1] * c + p[2] * c * c,
                2.0 * c * (p[0] + p[2]) + p[1] * (1.0 + c * c),
                p[0] * c * c + p[1] * c + p[2],
            ]
        };
        let (b, a) = (convert(self.b), convert([1.0, self.a[0], self.a[1]]));
        Self { b: b.map(|x| x / a[0]), a: [a[1] / a[0], a[2] / a[0]], state: self.state }
    }
}

impl Effect for Ddc {
    fn process(&mut self, samples: &mut [f32]) {
        for frame in samples.chunks_exact_mut(2) {
            for (ch, sample) in frame.iter_mut().enumerate() {
                let mut x = f64::from(*sample);
                for s in &mut self.sections {
                    let [v1, v2] = s.state[ch];
                    let w = x - s.a[0] * v1 - s.a[1] * v2;
                    x = s.b[0] * w + s.b[1] * v1 + s.b[2] * v2;
                    s.state[ch] = [w, v1];
                }
                *sample = x as f32;
            }
        }
    }
}
