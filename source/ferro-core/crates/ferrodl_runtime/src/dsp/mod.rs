//! Audio effects ported from JamesDSP (GPL). Tests compare them with output of the original C.

mod bass;
mod compressor;
mod convolver;
mod crossfeed;
mod crossover;
mod ddc;
pub mod equalizer;
mod extras;
mod graphic_eq;
mod limiter;
mod oversample;
mod reverb;
mod tube;
mod widening;

use equalizer::{Equalizer, BANDS};
use serde::Deserialize;
use std::path::{Path, PathBuf};

/// Length of the fade between two chains.
pub const FADE_FRAMES: usize = 1024;

/// What the user chose. An absent effect is off. Kotlin sends this as JSON.
#[derive(Debug, Clone, Default, PartialEq, Deserialize)]
#[serde(default, rename_all = "camelCase")]
pub struct DspConfig {
    pub enabled: bool,
    pub gains_db: [f32; BANDS],
    pub tube_db: Option<f32>,
    pub compressor: Option<compressor::Settings>,
    pub bass_db: Option<f32>,
    /// Points of a free-form curve, "GraphicEQ: 20 0; 100 6; ...".
    pub graphic_eq: Option<String>,
    /// Path of an impulse response in a WAV file.
    pub convolver: Option<PathBuf>,
    /// Path of a ViPER DDC file.
    pub ddc: Option<PathBuf>,
    pub crossfeed: Option<Crossfeed>,
    /// 0 (centre only) to 1 (sides only).
    pub widening: Option<f32>,
    pub reverb_preset: Option<usize>,
    /// Smaller effects, applied in this order.
    pub extras: Vec<Extra>,
}

/// One of the effects in `extras.rs` by name, with all of its settings.
#[derive(Debug, Clone, PartialEq, Deserialize)]
pub struct Extra {
    pub name: String,
    pub settings: Vec<f32>,
}

#[derive(Debug, Clone, PartialEq, Deserialize)]
#[serde(rename_all = "camelCase")]
pub enum Crossfeed {
    Light,
    Strong,
    /// Path of a four-channel impulse response measured on a head.
    Head(PathBuf),
}

impl DspConfig {
    /// Brings every number into its valid range.
    fn sanitized(&self) -> Self {
        // JSON has no NaN, but a value too large for `f32` reads as infinity.
        let within = |x: f32, low: f32, high: f32| if x.is_finite() { x.clamp(low, high) } else { 0.0 };
        Self {
            gains_db: self.gains_db.map(|g| within(g, -12.0, 12.0)),
            tube_db: self.tube_db.map(|x| within(x, -3.0, 12.0)),
            compressor: self.compressor.as_ref().map(|c| compressor::Settings {
                time: within(c.time, 0.06, 0.3).max(0.06),
                detail: c.detail,
                amounts: c.amounts.map(|a| within(a, -1.2, 1.2)),
            }),
            bass_db: self.bass_db.map(|x| within(x, 0.0, 15.0)),
            widening: self.widening.map(|x| within(x, 0.0, 1.0)),
            ..self.clone()
        }
    }
}

fn load(path: &Path, sample_rate: u32) -> Option<convolver::Convolver> {
    let bytes = std::fs::read(path).ok()?;
    convolver::Convolver::new(&convolver::read_wav(&bytes, sample_rate)?)
}

/// One step of the chain. Works on interleaved stereo and never allocates while processing.
trait Effect: Send {
    fn process(&mut self, samples: &mut [f32]);

    /// Delay the effect adds, in frames.
    fn latency_frames(&self) -> usize {
        0
    }
}

/// The effects for one output, in the original's order. Everything is allocated here, never while
/// processing.
pub struct DspChain {
    effects: Vec<Box<dyn Effect>>,
    scratch: Box<[f32]>,
}

impl DspChain {
    pub fn new(config: &DspConfig, sample_rate: u32) -> Self {
        let scratch = vec![0.0; 2 * FADE_FRAMES].into_boxed_slice();
        let mut effects: Vec<Box<dyn Effect>> = Vec::new();
        // A broken file can claim any rate, and the effects size their buffers by it
        if !config.enabled || !(8_000..=384_000).contains(&sample_rate) {
            return Self { effects, scratch };
        }
        let config = config.sanitized();
        let rate = f64::from(sample_rate);
        if let Some(drive) = config.tube_db {
            effects.push(Box::new(tube::Tube::new(drive, rate)));
        }
        if let Some(settings) = &config.compressor {
            effects.push(Box::new(compressor::Compressor::new(settings, rate)));
        }
        if let Some(gain) = config.bass_db {
            effects.push(Box::new(bass::BassBoost::new(gain, rate)));
        }
        effects.push(Box::new(Equalizer::new(&config.gains_db, rate)));
        if let Some(eq) = config.graphic_eq.and_then(|text| graphic_eq::build(&text, rate)) {
            effects.push(Box::new(eq));
        }
        if let Some(convolver) = config.convolver.and_then(|path| load(&path, sample_rate)) {
            effects.push(Box::new(convolver));
        }
        let ddc = config.ddc.and_then(|path| std::fs::read_to_string(path).ok());
        if let Some(ddc) = ddc.and_then(|text| ddc::Ddc::new(&text, rate)) {
            effects.push(Box::new(ddc));
        }
        for extra in &config.extras {
            effects.extend(extras::build(&extra.name, &extra.settings, sample_rate));
        }
        match config.crossfeed {
            Some(Crossfeed::Head(path)) => {
                if let Some(convolver) = load(&path, sample_rate) {
                    effects.push(Box::new(convolver));
                }
            }
            Some(level) => {
                let strong = level == Crossfeed::Strong;
                effects.push(Box::new(crossfeed::Crossfeed::new(strong, rate)));
            }
            None => {}
        }
        if let Some(mix) = config.widening {
            effects.push(Box::new(widening::Widening::new(mix, rate)));
        }
        if let Some(preset) = config.reverb_preset {
            effects.push(Box::new(reverb::Reverb::new(preset, sample_rate)));
        }
        effects.push(Box::new(limiter::Limiter::new(rate)));
        Self { effects, scratch }
    }

    /// Delay the chain adds, in frames.
    pub fn latency_frames(&self) -> usize {
        self.effects.iter().map(|e| e.latency_frames()).sum()
    }

    /// Filters interleaved stereo samples in place. Leaves them untouched when disabled.
    pub fn process(&mut self, samples: &mut [f32]) {
        if self.effects.is_empty() {
            return;
        }
        // One bad sample would stay in the filters' memory for good.
        samples.iter_mut().filter(|s| !s.is_finite()).for_each(|s| *s = 0.0);
        for effect in &mut self.effects {
            effect.process(samples);
        }
    }

    /// Like `process`, but `old` stays audible until this chain has filled up its latency, then
    /// fades out. `progress` is the number of frames this chain has had before. Returns whether
    /// `old` is no longer needed. Takes at most `FADE_FRAMES` frames.
    pub fn process_replacing(&mut self, old: &mut Self, samples: &mut [f32], progress: usize) -> bool {
        let start = self.latency_frames();
        let previous = &mut old.scratch[..samples.len()];
        previous.copy_from_slice(samples);
        old.effects.iter_mut().for_each(|effect| effect.process(previous));
        self.process(samples);
        for (i, (new, old)) in samples.iter_mut().zip(previous.iter()).enumerate() {
            let faded = (progress + i / 2).saturating_sub(start).min(FADE_FRAMES);
            *new = old + (*new - old) * (faded as f32 / FADE_FRAMES as f32);
        }
        progress + samples.len() / 2 >= start + FADE_FRAMES
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    const GAINS: [f32; BANDS] =
        [6.0, 5.0, 4.0, 2.0, 0.0, -3.0, -3.0, 0.0, 1.5, 3.0, 3.0, 0.0, -6.0, 8.0, 12.0];

    /// The same noise the C reference program feeds in (`tests/dsp_reference/main.c`).
    fn noise(frames: usize) -> Vec<f32> {
        let mut state = 1u32;
        (0..frames * 2)
            .map(|_| {
                state = state.wrapping_mul(1664525).wrapping_add(1013904223);
                (state >> 8) as f32 / 8388608.0 - 1.0
            })
            .collect()
    }

    fn enabled(gains_db: [f32; BANDS]) -> DspConfig {
        DspConfig { enabled: true, gains_db, ..DspConfig::default() }
    }

    #[test]
    fn equalizer_and_limiter_match_the_original_c() {
        let raw = include_bytes!("../../tests/dsp_reference/eq_limiter_48k.f32");
        let expected: Vec<f32> =
            raw.chunks_exact(4).map(|b| f32::from_le_bytes(b.try_into().unwrap())).collect();
        let mut actual = noise(expected.len() / 2);
        DspChain::new(&enabled(GAINS), 48_000).process(&mut actual);
        let worst = actual.iter().zip(&expected).map(|(a, b)| (a - b).abs()).fold(0.0, f32::max);
        assert!(expected.len() >= 8192 && worst < 1e-4, "worst difference {worst}");
    }

    #[test]
    fn disabled_chain_is_bit_exact() {
        let input = noise(5000);
        let mut output = input.clone();
        DspChain::new(&DspConfig { enabled: false, ..enabled(GAINS) }, 48_000).process(&mut output);
        assert_eq!(input, output);
    }

    #[test]
    fn a_rate_no_file_can_have_turns_the_effects_off() {
        for rate in [0, 1, u32::MAX] {
            let input = noise(5000);
            let mut output = input.clone();
            DspChain::new(&enabled(GAINS), rate).process(&mut output);
            assert_eq!(input, output);
        }
    }

    #[test]
    fn output_never_clips_and_stays_finite_at_every_rate() {
        for rate in [8_000, 22_050, 44_100, 48_000, 96_000, 192_000] {
            let mut samples = noise(rate as usize / 4);
            DspChain::new(&enabled([12.0; BANDS]), rate).process(&mut samples);
            assert!(samples.iter().all(|s| s.abs() <= 1.0001), "rate {rate}");
            let mut samples = noise(rate as usize / 4);
            DspChain::new(&enabled(GAINS), rate).process(&mut samples);
            assert!(samples.iter().all(|s| s.abs() <= 1.0001), "rate {rate}");
        }
    }

    #[test]
    fn a_new_chain_fades_in_from_the_old_sound() {
        let mut samples = vec![0.25f32; 6000];
        let mut old = DspChain::new(&DspConfig::default(), 48_000);
        let mut new = DspChain::new(&enabled([-12.0; BANDS]), 48_000);
        let mut progress = 0;
        for block in samples.chunks_mut(2 * FADE_FRAMES) {
            new.process_replacing(&mut old, block, progress);
            progress += block.len() / 2;
        }
        assert_eq!(samples[0], 0.25);
        let left: Vec<f32> = samples.iter().step_by(2).copied().collect();
        let biggest_jump = left.windows(2).map(|w| (w[0] - w[1]).abs()).fold(0.0, f32::max);
        assert!(biggest_jump < 0.01, "jump {biggest_jump}");
        assert!((samples[5998] - 0.25 * 10f32.powf(-0.6)).abs() < 1e-3);
    }

    fn reference(raw: &[u8]) -> Vec<f32> {
        raw.chunks_exact(4).map(|b| f32::from_le_bytes(b.try_into().unwrap())).collect()
    }

    /// Runs `effect` as `effects.c` does and compares the last 2048 of 16384 frames.
    fn assert_matches(name: &str, mut effect: impl Effect, raw: &[u8], tolerance: f32) {
        let expected = reference(raw);
        assert_eq!(expected.len(), 4096);
        // Our delay beyond the original's, which hands each block back at once.
        let extra = match name {
            "graphic eq" => effect.latency_frames() * 2,
            name if name.starts_with("compressor") => 256 * 2,
            _ => 0,
        };
        let mut actual = noise(16_384);
        actual.resize(actual.len() + extra, 0.0);
        // The size of the pieces must not matter.
        actual.chunks_mut(770).for_each(|piece| effect.process(piece));
        let tail = &actual[actual.len() - expected.len()..];
        let worst = tail.iter().zip(&expected).map(|(a, b)| (a - b).abs()).fold(0.0, f32::max);
        println!("{name}: worst difference {worst}");
        assert!(worst < tolerance, "{name}: worst difference {worst}");
    }

    macro_rules! original {
        ($name:literal) => {
            include_bytes!(concat!("../../tests/dsp_reference/", $name, ".f32"))
        };
    }

    const CURVE: &str = "GraphicEQ: 20 0; 100 6; 1000 -4.5; 8000 5; 20000 -12";

    fn asset(name: &str) -> PathBuf {
        let root = Path::new(env!("CARGO_MANIFEST_DIR"));
        root.join("../../../android-app/ferro/src/main/assets/effects").join(name)
    }

    #[test]
    fn graphic_eq_matches_the_original_c() {
        let eq = graphic_eq::build(CURVE, 48e3).unwrap();
        assert_matches("graphic eq", eq, original!("graphic_eq"), 1e-4);
        assert!(graphic_eq::build("GraphicEQ: 20", 48e3).is_none());
    }

    const DYNAMICS: [f32; compressor::POINTS] = [0.5, -0.4, 0.8, 0.0, -0.7, 0.3, 1.0];

    #[test]
    fn compressor_matches_the_original_c() {
        let make = |detail| {
            let settings = compressor::Settings { time: 0.22, detail, amounts: DYNAMICS };
            compressor::Compressor::new(&settings, 48e3)
        };
        assert_matches("compressor 0", make(0), original!("compressor0"), 1e-4);
        assert_matches("compressor 4", make(4), original!("compressor4"), 1e-4);
    }

    #[test]
    fn a_neutral_compressor_only_delays() {
        let settings = compressor::Settings { time: 0.1, detail: 2, amounts: [0.0; 7] };
        let mut effect = compressor::Compressor::new(&settings, 44_100.0);
        let input = noise(8000);
        let mut output = input.clone();
        effect.process(&mut output);
        let delay = effect.latency_frames() * 2;
        let worst = output[delay * 2..].iter().zip(&input[delay..])
            .map(|(a, b)| (a - b).abs()).fold(0.0, f32::max);
        assert!(worst < 1e-5, "worst difference {worst}");
    }

    #[test]
    fn convolver_equals_direct_convolution_on_every_path() {
        // Longer than two partitions, and different on each of the four paths.
        let responses: Vec<Vec<f32>> =
            noise(5000).chunks_exact(2500).map(|r| r.iter().map(|x| x * 0.05).collect()).collect();
        let input = noise(6000);
        let mut actual = input.clone();
        actual.resize(input.len() + 2048, 0.0);
        let mut effect = convolver::Convolver::new(&responses).unwrap();
        assert_eq!(effect.latency_frames(), 1024);
        actual.chunks_mut(386).for_each(|piece| effect.process(piece));
        for frame in (0..6000).step_by(97) {
            for to in 0..2 {
                let expected: f32 = (0..2)
                    .flat_map(|from| {
                        let response = &responses[from * 2 + to];
                        let input = &input;
                        (0..=frame.min(2499)).map(move |k| response[k] * input[(frame - k) * 2 + from])
                    })
                    .sum();
                let got = actual[(frame + 1024) * 2 + to];
                assert!((got - expected).abs() < 1e-4, "frame {frame} to {to}: {got} {expected}");
            }
        }
    }

    #[test]
    fn every_bundled_effect_file_loads() {
        for name in std::fs::read_dir(asset("impulse")).unwrap() {
            let path = name.unwrap().path();
            for rate in [44_100, 48_000] {
                assert!(load(&path, rate).is_some(), "{path:?} at {rate}");
            }
        }
        for name in std::fs::read_dir(asset("ddc")).unwrap() {
            let text = std::fs::read_to_string(name.unwrap().path()).unwrap();
            assert!(ddc::Ddc::new(&text, 48e3).is_some());
        }
    }

    #[test]
    fn resampling_moves_a_tone_to_the_new_rate_unchanged() {
        let tone = |rate: u32| -> Vec<f32> {
            (0..rate / 10).map(|i| (i as f32 * 1000.0 * std::f32::consts::TAU / rate as f32).sin()).collect()
        };
        for (from, to) in [(48_000u32, 44_100u32), (44_100, 48_000), (48_000, 96_000), (48_000, 22_050)] {
            // Responses are scaled so that the filter, not the waveform, keeps its level.
            let scale = to as f32 / from as f32;
            let actual = convolver::resample(&tone(from), from, to);
            let expected = tone(to);
            assert_eq!(actual.len(), expected.len());
            let middle = 200..expected.len() - 200;
            let worst = middle.map(|i| (actual[i] * scale - expected[i]).abs()).fold(0.0, f32::max);
            assert!(worst < 1e-3, "{from} to {to}: {worst}");
        }
    }

    #[test]
    fn resampled_responses_keep_their_gain_and_damaged_files_are_refused() {
        let bytes = std::fs::read(asset("impulse/CorredHRTF_Surround1.wav")).unwrap();
        let sum = |rate| -> f32 { convolver::read_wav(&bytes, rate).unwrap()[0].iter().sum() };
        assert!((sum(44_100) / sum(48_000) - 1.0).abs() < 0.02);
        for cut in 0..100 {
            let _ = convolver::read_wav(&bytes[..cut], 48_000);
        }
        assert!(convolver::read_wav(b"RIFF....WAVEjunk", 48_000).is_none());
    }

    #[test]
    fn tube_matches_the_original_c() {
        assert_matches("tube", tube::Tube::new(6.0, 48e3), original!("tube"), 1e-4);
    }

    #[test]
    fn bass_boost_matches_the_original_c() {
        assert_matches("bass", bass::BassBoost::new(9.0, 48e3), original!("bass"), 1e-4);
    }

    #[test]
    fn crossfeed_matches_the_original_c() {
        assert_matches("light", crossfeed::Crossfeed::new(false, 48e3), original!("bs2b0"), 1e-5);
        assert_matches("strong", crossfeed::Crossfeed::new(true, 48e3), original!("bs2b1"), 1e-5);
    }

    #[test]
    fn widening_matches_the_original_c() {
        assert_matches("widening", widening::Widening::new(0.7, 48e3), original!("widening"), 1e-4);
    }

    #[test]
    fn reverb_matches_the_original_c() {
        assert_matches("reverb 0", reverb::Reverb::new(0, 48_000), original!("reverb0"), 1e-3);
        assert_matches("reverb 15", reverb::Reverb::new(15, 48_000), original!("reverb15"), 1e-3);
    }

    #[test]
    fn ddc_matches_the_original_c() {
        let text = std::fs::read_to_string(asset("ddc/Butterworth.vdc")).unwrap();
        let ddc = |rate| ddc::Ddc::new(&text, rate).unwrap();
        assert_matches("ddc 44.1k", ddc(44_100.0), original!("ddc_44k"), 1e-5);
        assert_matches("ddc 48k", ddc(48_000.0), original!("ddc_48k"), 1e-5);
        assert!(ddc::Ddc::new("not a ddc file", 48_000.0).is_none());
        assert!(ddc::Ddc::new("SR_44100:1,2 SR_48000:", 48_000.0).is_none());
    }

    #[test]
    fn everything_at_once_stays_finite_and_below_full_scale_at_every_rate() {
        let check = |rate: u32| {
            for preset in 0..19 {
                let config = DspConfig {
                    tube_db: Some(12.0),
                    bass_db: Some(15.0),
                    compressor: Some(compressor::Settings { time: 0.06, detail: 4, amounts: [1.2; 7] }),
                    graphic_eq: Some(CURVE.to_owned()),
                    convolver: Some(asset("impulse/SwapChannels.wav")),
                    ddc: Some(asset("ddc/Butterworth.vdc")),
                    crossfeed: Some(Crossfeed::Head(asset("impulse/CorredHRTF_Surround1.wav"))),
                    widening: Some(1.0),
                    reverb_preset: Some(preset),
                    ..enabled(GAINS)
                };
                let mut samples = noise(rate as usize / 8 + 8192);
                DspChain::new(&config, rate).process(&mut samples);
                let finite = samples.iter().all(|s| s.is_finite());
                let peak = samples.iter().fold(0.0, |p: f32, s| p.max(s.abs()));
                assert!(finite && peak > 0.01 && peak <= 1.0001, "{rate} Hz, preset {preset}: {peak}");
            }
        };
        std::thread::scope(|scope| {
            for rate in [8_000, 11_025, 22_050, 32_000, 44_100, 48_000, 96_000, 192_000] {
                scope.spawn(move || check(rate));
            }
        });
    }

    #[test]
    fn bass_boost_reports_its_exact_delay() {
        let config = DspConfig { bass_db: Some(0.0), ..enabled([0.0; BANDS]) };
        let mut chain = DspChain::new(&config, 48_000);
        let mut samples = vec![0.0; 2000];
        samples[0] = 0.5;
        chain.process(&mut samples);
        assert_eq!(samples.iter().position(|s| s.abs() > 0.4), Some(chain.latency_frames() * 2));
    }

    #[test]
    fn settings_arrive_as_json() {
        let config: DspConfig = serde_json::from_str(
            r#"{"enabled":true,"bassDb":6,"crossfeed":"strong","reverbPreset":3,"tubeDb":null}"#,
        )
        .unwrap();
        let expected = DspConfig {
            enabled: true,
            bass_db: Some(6.0),
            crossfeed: Some(Crossfeed::Strong),
            reverb_preset: Some(3),
            ..DspConfig::default()
        };
        assert_eq!(config, expected);
    }

    /// Compares an extra with the last 2048 of 16384 frames from the original script.
    fn extra_difference(file: &str, name: &str, settings: &[f32], swapped: bool) -> f32 {
        let path = Path::new(env!("CARGO_MANIFEST_DIR"))
            .join("tests/dsp_reference/scripts").join(file).with_extension("f32");
        let expected = reference(&std::fs::read(path).unwrap());
        let mut effect = extras::build(name, settings, 48_000).expect(name);
        let mut actual = noise(16_384);
        actual.chunks_mut(770).for_each(|piece| effect.process(piece));
        let tail = &actual[actual.len() - expected.len()..];
        let swap = usize::from(swapped);
        (0..expected.len()).map(|i| (tail[i] - expected[i ^ swap]).abs()).fold(0.0, f32::max)
    }

    #[test]
    #[rustfmt::skip]
    fn extras_match_the_original_scripts() {
        let cases: &[(&str, &str, &[f32])] = &[
            ("gain", "gain", &[-8.0]), ("swap", "swap", &[3.0, -4.0]), ("mono", "mono", &[]), ("polarity", "polarity", &[1.0]),
            ("dcRemove", "dcRemove", &[]), ("syncDelay", "syncDelay", &[5.0]), ("pureBass", "pureBass", &[55.0, 2.0]),
            ("viperBass", "viperBass", &[100.0, 18.0]), ("viperBass3", "viperBass", &[60.0, 3.0]), ("viperBass4", "viperBass", &[100.0, 4.0]),
            ("threeBand", "threeBand", &[400.0, 10_000.0, -6.0, 0.0, -13.0]),
            ("eightBand", "eightBand", &[180.0, 800.0, 1600.0, 2700.0, 5600.0, 6500.0, 10_000.0, 6.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0]),
            ("bandCut", "bandCut", &[2343.75, 11_250.0]), ("midSide", "midSide", &[3.0, -2.0]), ("stereoMatrix", "stereoMatrix", &[2.0]),
            ("stereoField", "stereoField", &[20.0, 150.0, 10.0, -20.0]),
            ("autoWidth", "autoWidth", &[-18.0, -6.0, 1.0, 250.0, 0.0, 100.0, 0.0, 0.0, 20.0, 20_000.0]),
            ("autoWidth2", "autoWidth", &[-18.0, -6.0, 1.0, 250.0, 0.0, 100.0, 1.0, 1.0, 200.0, 5000.0]),
            ("centreBoost", "centreBoost", &[3.0]), ("centreCut", "centreCut", &[]), ("denoise", "denoise", &[]),
            ("chorus", "chorus", &[101.3, -6.0, -6.0, -6.0, 0.0, 500.0, 20.0]), ("echo", "echo", &[1000.0, 0.6]),
            ("hadamard", "hadamard", &[0.05, 2.0, 2.0, 30.0, 20.0, 10.0, 0.01, 0.0]),
            ("pitchDown", "pitchDown", &[1.0, 0.0]), ("pitchDown5", "pitchDown", &[0.0, 5.0]),
            ("peakFollow", "peakFollow", &[60.0, 8000.0, 2.0, 0.0, -120.0, 120.0, 1.29]),
            ("lofi", "lofi", &[0.0, -3.0, -3.0, 11_000.0, 1.0, 0.0, 8.0, 0.0, 75.0, 15.0, 1.0]),
            ("lofi2", "lofi", &[0.0, -3.0, -3.0, 33_150.0, 2.0, 3.4, 6.0, 40.0, 75.0, 15.0, 2.0]),
            ("lofi3", "lofi", &[0.0, -3.0, -3.0, 11_000.0, 1.0, 9.0, 10.0, 0.0, 75.0, 15.0, 3.0]),
            ("glitch", "glitch", &[10.3, 90.0, 8.0, 70.0, 40.0, 60.0, 60.0, 99.0, 15.0, 0.0]),
            ("glitch2", "glitch", &[10.3, 90.0, 8.0, 70.0, 5.0, 10.0, 18.0, 99.0, 15.0, 2.0]),
        ];
        let mut wrong = Vec::new();
        for (file, name, settings) in cases {
            // The script for `midSide` swaps the channels by mistake.
            let difference = extra_difference(file, name, settings, *name == "midSide");
            println!("{file}: {difference}");
            if !(difference < 1e-3) {
                wrong.push(format!("{file} {difference}"));
            }
        }
        assert!(wrong.is_empty(), "{wrong:?}");
    }

    fn extra(name: &str, settings: &[f32], samples: &mut [f32]) {
        extras::build(name, settings, 48_000).expect(name).process(samples);
    }

    fn energy(samples: &[f32], channel: usize) -> f32 {
        samples.iter().skip(channel).step_by(2).map(|x| x * x).sum()
    }

    /// The four extras that repair a broken script, so there is no original to compare with.
    #[test]
    fn repaired_extras_keep_the_channels_apart() {
        let left_only: Vec<f32> =
            noise(8000).iter().enumerate().map(|(i, x)| if i % 2 == 0 { *x } else { 0.0 }).collect();
        for (name, settings) in [
            ("decimate", &[16.0, 0.5][..]),
            ("highPass", &[250.0, 0.7]),
            ("phaser", &[440.0, 1600.0, 0.5, 1.0, 0.7]),
        ] {
            let mut samples = left_only.clone();
            extra(name, settings, &mut samples);
            assert!(energy(&samples, 0) > 0.3 * energy(&left_only, 0), "{name} loses the left");
            assert_eq!(energy(&samples, 1), 0.0, "{name} leaks into the right");
        }
        let mut samples = left_only.clone();
        extra("depthSurround", &[800.0], &mut samples);
        assert_eq!(samples[..38], left_only[..38], "the direct sound must pass");
        assert!(energy(&samples, 1) > 0.0, "the surround reaches the other side");
    }

    #[test]
    fn high_pass_removes_bass_and_keeps_treble() {
        let level = |hz: f32| {
            let mut samples: Vec<f32> = (0..48_000)
                .flat_map(|i| [(i as f32 * hz * std::f32::consts::TAU / 48e3).sin(); 2])
                .collect();
            let before = energy(&samples, 0);
            extra("highPass", &[250.0, 0.7], &mut samples);
            energy(&samples, 0) / before
        };
        assert!(level(30.0) < 0.001 && (level(4000.0) - 1.0).abs() < 0.02);
    }

    #[test]
    fn extras_survive_extreme_settings_and_silence_at_every_rate() {
        std::thread::scope(|scope| {
            for rate in [8_000, 22_050, 44_100, 48_000, 192_000] {
                scope.spawn(move || {
                    for (name, ranges) in extras::RANGES {
                        for part in [0.0, 1.0, 0.5] {
                            let pick = |r: &(f32, f32)| r.0 + (r.1 - r.0) * part;
                            let settings: Vec<f32> = ranges.iter().map(pick).collect();
                            let extra = Extra { name: name.to_string(), settings };
                            let config = DspConfig { extras: vec![extra], ..enabled([0.0; BANDS]) };
                            let mut chain = DspChain::new(&config, rate);
                            assert_eq!(chain.effects.len(), 3, "{name} is missing");
                            let mut samples = noise(12_000);
                            samples[6000..16_000].fill(0.0);
                            chain.process(&mut samples);
                            let good = samples.iter().all(|s| s.abs() <= 1.0001);
                            assert!(good, "{name} at {rate} Hz: {:?}", config.extras);
                        }
                    }
                });
            }
        });
    }

    #[test]
    fn unknown_or_damaged_extras_are_skipped() {
        assert!(extras::build("nothing", &[], 48_000).is_none());
        assert!(extras::build("gain", &[], 48_000).is_none());
        assert!(extras::build("gain", &[f32::INFINITY], 48_000).is_none());
    }
}
