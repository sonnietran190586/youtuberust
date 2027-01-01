//! Runs the DSP chain on mpv's audio, in place, inside mpv's own AAudio output.
//!
//! The bundled `libmpv` has no audio filters. Its `ao=aaudio` resolves every AAudio function
//! through `dlsym` and is pulled by a data callback, so redirecting `libmpv.so`'s `dlsym` import
//! lets us wrap that callback. mpv stays the clock owner; the chain's latency is reported to it by
//! moving the presentation timestamp back, so A/V sync needs no manual offset.

use crate::dsp::{DspChain, DspConfig, FADE_FRAMES};
use std::ptr;
use std::sync::atomic::{AtomicPtr, AtomicUsize, Ordering};
use std::sync::{Arc, Mutex, Weak};

/// Hands chains between the control threads and the audio callback without locks, allocation or
/// frees on the audio thread.
///
/// A new chain first hears the sound for as long as its latency while the old one stays audible.
/// Only then does it fade in, because until then its output is silence.
pub struct ChainSlot {
    /// Built by a control thread, not yet picked up by the callback.
    pending: AtomicPtr<DspChain>,
    /// Retired by the callback, freed by the next control thread. The callback can finish one
    /// change and make another before that happens, hence two.
    retired: [AtomicPtr<DspChain>; 2],
    /// Owned by the callback.
    active: AtomicPtr<DspChain>,
    /// Owned by the callback: the chain that `active` is replacing.
    leaving: AtomicPtr<DspChain>,
    /// Frames since `active` arrived, while there is a `leaving` chain.
    progress: AtomicUsize,
}

impl ChainSlot {
    pub const fn new() -> Self {
        Self {
            pending: AtomicPtr::new(ptr::null_mut()),
            retired: [AtomicPtr::new(ptr::null_mut()), AtomicPtr::new(ptr::null_mut())],
            active: AtomicPtr::new(ptr::null_mut()),
            leaving: AtomicPtr::new(ptr::null_mut()),
            progress: AtomicUsize::new(0),
        }
    }

    /// Queues `chain` for the callback. Called from control threads only.
    pub fn publish(&self, chain: DspChain) {
        for slot in &self.retired {
            free_chain(slot.swap(ptr::null_mut(), Ordering::AcqRel));
        }
        let fresh = Box::into_raw(Box::new(chain));
        free_chain(self.pending.swap(fresh, Ordering::AcqRel));
    }

    /// Latency of the chain that is heard now, in frames.
    ///
    /// # Safety
    /// Only the audio callback may call this.
    pub unsafe fn latency_frames(&self) -> usize {
        let active = self.active.load(Ordering::Acquire);
        if active.is_null() {
            return 0;
        }
        let latency = (*active).latency_frames();
        let leaving = self.leaving.load(Ordering::Acquire);
        if !leaving.is_null() && self.progress.load(Ordering::Relaxed) < latency + FADE_FRAMES / 2 {
            return (*leaving).latency_frames();
        }
        latency
    }

    /// Filters interleaved stereo `samples` in place.
    ///
    /// # Safety
    /// Only one thread, the audio callback, may call this at a time.
    pub unsafe fn process(&self, samples: &mut [f32]) {
        for block in samples.chunks_mut(2 * FADE_FRAMES) {
            self.process_block(block);
        }
    }

    unsafe fn process_block(&self, block: &mut [f32]) {
        let free = self.retired.iter().find(|slot| slot.load(Ordering::Acquire).is_null());
        let mut leaving = self.leaving.load(Ordering::Acquire);
        // Without a free place to retire the old chain to, a new one has to wait.
        if leaving.is_null() && free.is_some() {
            let fresh = self.pending.swap(ptr::null_mut(), Ordering::AcqRel);
            if !fresh.is_null() {
                leaving = self.active.swap(fresh, Ordering::AcqRel);
                self.leaving.store(leaving, Ordering::Release);
                self.progress.store(0, Ordering::Relaxed);
            }
        }
        let active = self.active.load(Ordering::Acquire);
        if active.is_null() {
            return;
        }
        if leaving.is_null() {
            (*active).process(block);
            return;
        }
        let progress = self.progress.load(Ordering::Relaxed);
        let done = (*active).process_replacing(&mut *leaving, block, progress);
        self.progress.store(progress + block.len() / 2, Ordering::Relaxed);
        if let (true, Some(slot)) = (done, free) {
            slot.store(leaving, Ordering::Release);
            self.leaving.store(ptr::null_mut(), Ordering::Release);
        }
    }
}

impl Default for ChainSlot {
    fn default() -> Self {
        Self::new()
    }
}

impl Drop for ChainSlot {
    fn drop(&mut self) {
        let [first, second] = &self.retired;
        for slot in [&self.pending, first, second, &self.active, &self.leaving] {
            free_chain(slot.swap(ptr::null_mut(), Ordering::AcqRel));
        }
    }
}

fn free_chain(chain: *mut DspChain) {
    if !chain.is_null() {
        // SAFETY: every pointer stored in a `ChainSlot` comes from `Box::into_raw`, and the atomic
        // swap that produced `chain` made this the only owner.
        drop(unsafe { Box::from_raw(chain) });
    }
}

static CONFIG: Mutex<Option<DspConfig>> = Mutex::new(None);

/// Stores the settings and rebuilds the chain of every open output.
pub fn set_config(config: DspConfig) {
    if let Ok(mut current) = CONFIG.lock() {
        *current = Some(config);
    }
    for output in live_outputs() {
        output.rebuild();
    }
    #[cfg(target_os = "android")]
    hook::rebuild_all();
}

fn build_chain(sample_rate: u32) -> DspChain {
    let config = CONFIG.lock().ok().and_then(|c| c.clone()).unwrap_or_default();
    DspChain::new(&config, sample_rate)
}

/// The effects for audio that does not go through mpv: local music decoded by `player.rs`.
pub struct PcmOutput {
    sample_rate: u32,
    channels: usize,
    slot: ChainSlot,
}

static OUTPUTS: Mutex<Vec<Weak<PcmOutput>>> = Mutex::new(Vec::new());

fn live_outputs() -> Vec<Arc<PcmOutput>> {
    OUTPUTS.lock().map(|list| list.iter().filter_map(Weak::upgrade).collect()).unwrap_or_default()
}

impl PcmOutput {
    /// `None` for anything but mono and stereo. Follows later settings until it is dropped.
    pub fn open(sample_rate: u32, channels: usize) -> Option<Arc<Self>> {
        if !matches!(channels, 1 | 2) || sample_rate == 0 {
            return None;
        }
        let output = Arc::new(Self { sample_rate, channels, slot: ChainSlot::new() });
        if let Ok(mut list) = OUTPUTS.lock() {
            list.retain(|o| o.strong_count() > 0);
            list.push(Arc::downgrade(&output));
        }
        // After joining the list, so that a change made meanwhile is not missed.
        output.rebuild();
        Some(output)
    }

    fn rebuild(&self) {
        self.slot.publish(build_chain(self.sample_rate));
    }

    /// Filters interleaved 16-bit little-endian samples in place.
    ///
    /// # Safety
    /// Only one thread may call this at a time.
    pub unsafe fn process(&self, bytes: &mut [u8]) {
        // Mono is played to both sides of the chain and mixed down again.
        let copies = 2 / self.channels;
        let mut samples: Vec<f32> = bytes
            .chunks_exact(2)
            .flat_map(|b| {
                let x = f32::from(i16::from_le_bytes([b[0], b[1]])) / 32_768.0;
                std::iter::repeat_n(x, copies)
            })
            .collect();
        self.slot.process(&mut samples);
        for (b, x) in bytes.chunks_exact_mut(2).zip(samples.chunks_exact(copies)) {
            let mean = x.iter().sum::<f32>() / copies as f32;
            // The cast saturates, so full scale cannot wrap around.
            b.copy_from_slice(&((mean * 32_768.0).round() as i16).to_le_bytes());
        }
    }
}

/// Whether an open output passes through the effects.
pub fn is_active() -> bool {
    if !live_outputs().is_empty() {
        return true;
    }
    #[cfg(target_os = "android")]
    return hook::is_active();
    #[cfg(not(target_os = "android"))]
    false
}

#[cfg(target_os = "android")]
pub use hook::install;

#[cfg(target_os = "android")]
mod hook {
    use super::*;
    use std::cell::Cell;
    use std::ffi::{c_char, c_int, c_void, CStr};
    use std::sync::atomic::{AtomicBool, AtomicI32};
    use std::sync::Once;

    const AAUDIO_FORMAT_PCM_FLOAT: i32 = 2;
    /// Marks a stream address whose close is in progress; stream pointers are always even.
    const CLOSING: usize = 1;
    const DT_STRTAB: i64 = 5;
    const DT_SYMTAB: i64 = 6;
    const DT_PLTRELSZ: i64 = 2;
    const DT_JMPREL: i64 = 23;

    type DataCallback = unsafe extern "C" fn(*mut c_void, *mut c_void, *mut c_void, i32) -> i32;
    type SetDataCallback = unsafe extern "C" fn(*mut c_void, DataCallback, *mut c_void);
    type OpenStream = unsafe extern "C" fn(*mut c_void, *mut *mut c_void) -> i32;
    type CloseStream = unsafe extern "C" fn(*mut c_void) -> i32;
    type GetTimestamp = unsafe extern "C" fn(*mut c_void, c_int, *mut i64, *mut i64) -> i32;
    type GetI32 = unsafe extern "C" fn(*mut c_void) -> i32;

    /// One `setDataCallback` registration. AAudio holds its address through the builder and through
    /// any stream opened from it, so it is freed only once both are gone.
    struct Tap {
        /// 0 once deleted.
        builder: AtomicUsize,
        /// 0 while closed.
        stream: AtomicUsize,
        callback: DataCallback,
        user: *mut c_void,
        /// 0 until the stream is open and known to be float stereo.
        sample_rate: AtomicI32,
        slot: ChainSlot,
    }
    // SAFETY: `user` is only handed back to mpv's callback; every other field is atomic.
    unsafe impl Send for Tap {}
    unsafe impl Sync for Tap {}

    static HOOKED: AtomicBool = AtomicBool::new(false);
    static REAL_SET_CALLBACK: AtomicUsize = AtomicUsize::new(0);
    static REAL_OPEN: AtomicUsize = AtomicUsize::new(0);
    static REAL_CLOSE: AtomicUsize = AtomicUsize::new(0);
    static REAL_TIMESTAMP: AtomicUsize = AtomicUsize::new(0);
    static REAL_DELETE_BUILDER: AtomicUsize = AtomicUsize::new(0);
    static GET_SAMPLE_RATE: AtomicUsize = AtomicUsize::new(0);
    static GET_FORMAT: AtomicUsize = AtomicUsize::new(0);
    static GET_CHANNEL_COUNT: AtomicUsize = AtomicUsize::new(0);
    /// Boxed so the address given to AAudio stays put while the list grows.
    #[allow(clippy::vec_box)]
    static TAPS: Mutex<Vec<Box<Tap>>> = Mutex::new(Vec::new());

    thread_local! {
        /// Latency of the chain serving the callback that is running on this thread.
        static LATENCY: Cell<i64> = const { Cell::new(0) };
    }

    unsafe extern "C" fn data_callback(
        stream: *mut c_void,
        user: *mut c_void,
        data: *mut c_void,
        frames: i32,
    ) -> i32 {
        let tap = &*(user as *const Tap);
        let live = tap.sample_rate.load(Ordering::Acquire) > 0;
        LATENCY.with(|l| l.set(if live { tap.slot.latency_frames() as i64 } else { 0 }));
        let result = (tap.callback)(stream, tap.user, data, frames);
        LATENCY.with(|l| l.set(0));
        if live && !data.is_null() && frames > 0 {
            // SAFETY: AAudio passes a buffer of `frames` float stereo frames; the format was
            // checked before `sample_rate` was set.
            tap.slot.process(std::slice::from_raw_parts_mut(data as *mut f32, frames as usize * 2));
        }
        result
    }

    unsafe extern "C" fn set_data_callback(builder: *mut c_void, callback: DataCallback, user: *mut c_void) {
        let real: SetDataCallback = std::mem::transmute(REAL_SET_CALLBACK.load(Ordering::Acquire));
        let tap = Box::new(Tap {
            builder: AtomicUsize::new(builder as usize),
            stream: AtomicUsize::new(0),
            callback,
            user,
            sample_rate: AtomicI32::new(0),
            slot: ChainSlot::new(),
        });
        let address = &*tap as *const Tap as *mut c_void;
        match TAPS.lock() {
            Ok(mut taps) => {
                taps.push(tap);
                real(builder, data_callback, address);
            }
            Err(_) => real(builder, callback, user),
        }
    }

    unsafe extern "C" fn open_stream(builder: *mut c_void, out: *mut *mut c_void) -> i32 {
        let real: OpenStream = std::mem::transmute(REAL_OPEN.load(Ordering::Acquire));
        let result = real(builder, out);
        if result < 0 || out.is_null() || (*out).is_null() {
            return result;
        }
        let stream = *out;
        let query = |getter: &AtomicUsize| -> i32 {
            match getter.load(Ordering::Acquire) {
                0 => -1,
                f => std::mem::transmute::<usize, GetI32>(f)(stream),
            }
        };
        let rate = query(&GET_SAMPLE_RATE);
        let usable = query(&GET_FORMAT) == AAUDIO_FORMAT_PCM_FLOAT
            && query(&GET_CHANNEL_COUNT) == 2
            && rate > 0;
        if let Ok(taps) = TAPS.lock() {
            if let Some(tap) = taps.iter().find(|t| t.builder.load(Ordering::Acquire) == builder as usize) {
                tap.stream.store(stream as usize, Ordering::Release);
                if usable {
                    rebuild(tap, rate);
                    tap.sample_rate.store(rate, Ordering::Release);
                }
            }
        }
        result
    }

    unsafe extern "C" fn close_stream(stream: *mut c_void) -> i32 {
        let real: CloseStream = std::mem::transmute(REAL_CLOSE.load(Ordering::Acquire));
        // Forget the address first: once closed, AAudio may reuse it for a new stream.
        if let Ok(taps) = TAPS.lock() {
            for tap in taps.iter().filter(|t| t.stream.load(Ordering::Acquire) == stream as usize) {
                tap.stream.store(stream as usize | CLOSING, Ordering::Release);
            }
        }
        // Returns after the last callback.
        let result = real(stream);
        if let Ok(mut taps) = TAPS.lock() {
            for tap in taps.iter().filter(|t| t.stream.load(Ordering::Acquire) == stream as usize | CLOSING) {
                tap.sample_rate.store(0, Ordering::Release);
                tap.stream.store(0, Ordering::Release);
            }
            free_unused(&mut taps);
        }
        result
    }

    unsafe extern "C" fn delete_builder(builder: *mut c_void) -> i32 {
        let real: CloseStream = std::mem::transmute(REAL_DELETE_BUILDER.load(Ordering::Acquire));
        if let Ok(mut taps) = TAPS.lock() {
            for tap in taps.iter().filter(|t| t.builder.load(Ordering::Acquire) == builder as usize) {
                tap.builder.store(0, Ordering::Release);
            }
            free_unused(&mut taps);
        }
        real(builder)
    }

    #[allow(clippy::vec_box)]
    fn free_unused(taps: &mut Vec<Box<Tap>>) {
        taps.retain(|t| t.builder.load(Ordering::Acquire) != 0 || t.stream.load(Ordering::Acquire) != 0);
    }

    unsafe extern "C" fn get_timestamp(
        stream: *mut c_void,
        clock: c_int,
        frames: *mut i64,
        time: *mut i64,
    ) -> i32 {
        let real: GetTimestamp = std::mem::transmute(REAL_TIMESTAMP.load(Ordering::Acquire));
        let result = real(stream, clock, frames, time);
        if result >= 0 && !frames.is_null() {
            *frames -= LATENCY.with(|l| l.get());
        }
        result
    }

    unsafe extern "C" fn dlsym_wrapper(handle: *mut c_void, name: *const c_char) -> *mut c_void {
        let real = libc::dlsym(handle, name);
        if name.is_null() {
            return real;
        }
        if real.is_null() {
            // mpv looks for this one in `libmediandk.so` only, where recent Android no longer finds it.
            // Without it no decoded frame can go straight to the GPU.
            if CStr::from_ptr(name).to_bytes() == b"ANativeWindow_toSurface" {
                let android = libc::dlopen(c"libandroid.so".as_ptr(), libc::RTLD_NOW);
                if !android.is_null() {
                    return libc::dlsym(android, name);
                }
            }
            return real;
        }
        let (slot, ours) = match CStr::from_ptr(name).to_bytes() {
            b"AAudioStreamBuilder_setDataCallback" => {
                (&REAL_SET_CALLBACK, set_data_callback as SetDataCallback as *mut c_void)
            }
            b"AAudioStreamBuilder_openStream" => (&REAL_OPEN, open_stream as OpenStream as *mut c_void),
            b"AAudioStream_close" => (&REAL_CLOSE, close_stream as CloseStream as *mut c_void),
            b"AAudioStream_getTimestamp" => {
                (&REAL_TIMESTAMP, get_timestamp as GetTimestamp as *mut c_void)
            }
            b"AAudioStreamBuilder_delete" => {
                (&REAL_DELETE_BUILDER, delete_builder as CloseStream as *mut c_void)
            }
            b"AAudioStream_getSampleRate" => (&GET_SAMPLE_RATE, real),
            b"AAudioStream_getFormat" => (&GET_FORMAT, real),
            b"AAudioStream_getChannelCount" => (&GET_CHANNEL_COUNT, real),
            _ => return real,
        };
        slot.store(real as usize, Ordering::Release);
        ours
    }

    fn rebuild(tap: &Tap, rate: i32) {
        tap.slot.publish(build_chain(rate as u32));
    }

    pub(super) fn rebuild_all() {
        if let Ok(taps) = TAPS.lock() {
            for tap in taps.iter() {
                let rate = tap.sample_rate.load(Ordering::Acquire);
                if rate > 0 {
                    rebuild(tap, rate);
                }
            }
        }
    }

    pub(super) fn is_active() -> bool {
        TAPS.lock().is_ok_and(|taps| taps.iter().any(|t| t.sample_rate.load(Ordering::Acquire) > 0))
    }

    /// Redirects `libmpv.so`'s `dlsym` import. Call once `libmpv.so` is loaded, before `mpv_create`.
    /// Returns false when the import is not found; playback then simply has no effects.
    pub fn install() -> bool {
        static ONCE: Once = Once::new();
        ONCE.call_once(|| {
            // SAFETY: `patch_dlsym` only reads the loader's own tables for a mapped library.
            unsafe { libc::dl_iterate_phdr(Some(patch_dlsym), ptr::null_mut()) };
        });
        HOOKED.load(Ordering::Acquire)
    }

    unsafe extern "C" fn patch_dlsym(
        info: *mut libc::dl_phdr_info,
        _size: libc::size_t,
        _data: *mut c_void,
    ) -> c_int {
        let info = &*info;
        if info.dlpi_name.is_null() || !CStr::from_ptr(info.dlpi_name).to_bytes().ends_with(b"libmpv.so") {
            return 0;
        }
        let base = info.dlpi_addr as usize;
        let headers = std::slice::from_raw_parts(info.dlpi_phdr, info.dlpi_phnum as usize);
        let Some(dynamic) = headers.iter().find(|h| h.p_type == libc::PT_DYNAMIC) else { return 1 };

        let (mut strings, mut symbols, mut relocs, mut relocs_len) = (0usize, 0usize, 0usize, 0usize);
        let mut entry = (base + dynamic.p_vaddr as usize) as *const [i64; 2];
        while (*entry)[0] != 0 {
            let value = (*entry)[1] as usize;
            match (*entry)[0] {
                DT_STRTAB => strings = base + value,
                DT_SYMTAB => symbols = base + value,
                DT_JMPREL => relocs = base + value,
                DT_PLTRELSZ => relocs_len = value,
                _ => {}
            }
            entry = entry.add(1);
        }
        if strings == 0 || symbols == 0 || relocs == 0 {
            return 1;
        }
        // Elf64_Rela is { offset, info, addend }; Elf64_Sym is 24 bytes and starts with st_name.
        for rela in std::slice::from_raw_parts(relocs as *const [u64; 3], relocs_len / 24) {
            let symbol = (symbols + (rela[1] >> 32) as usize * 24) as *const u32;
            if CStr::from_ptr((strings + *symbol as usize) as *const c_char).to_bytes() != b"dlsym" {
                continue;
            }
            let target = base + rela[0] as usize;
            let page_size = libc::sysconf(libc::_SC_PAGESIZE) as usize;
            let page = (target & !(page_size - 1)) as *mut c_void;
            // The slot sits in RELRO, read-only since the library was linked.
            if libc::mprotect(page, page_size, libc::PROT_READ | libc::PROT_WRITE) == 0 {
                let ours = dlsym_wrapper as unsafe extern "C" fn(*mut c_void, *const c_char) -> *mut c_void;
                (*(target as *const AtomicUsize)).store(ours as usize, Ordering::Release);
                libc::mprotect(page, page_size, libc::PROT_READ);
                HOOKED.store(true, Ordering::Release);
            }
            break;
        }
        1
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    const BURST: usize = 192 * 2;

    /// A chain that leaves a steady level alone but delays it by 2048 frames, or by nothing.
    fn chain(delayed: bool, gain_db: f32) -> DspChain {
        let compressor = if delayed {
            r#", "compressor": {"time": 0.2, "detail": 0, "amounts": [0, 0, 0, 0, 0, 0, 0]}"#
        } else {
            ""
        };
        let gains = vec![gain_db.to_string(); 15].join(",");
        let json = format!(r#"{{"enabled": true, "gainsDb": [{gains}]{compressor}}}"#);
        DspChain::new(&serde_json::from_str(&json).unwrap(), 48_000)
    }

    fn play(slot: &ChainSlot, bursts: usize) -> Vec<f32> {
        (0..bursts)
            .flat_map(|_| {
                let mut samples = vec![0.25f32; BURST];
                // SAFETY: the test is the only caller.
                unsafe { slot.process(&mut samples) };
                samples
            })
            .collect()
    }

    #[test]
    fn swapping_chains_never_interrupts_the_sound() {
        for (before, after) in [(true, true), (false, true), (true, false)] {
            let slot = ChainSlot::new();
            slot.publish(chain(before, 0.0));
            play(&slot, 100);
            slot.publish(chain(after, 0.0));
            let lowest = play(&slot, 100).into_iter().fold(1.0, f32::min);
            assert!(lowest > 0.24, "delay {before} to {after} drops to {lowest}");
        }
    }

    #[test]
    fn dragging_a_slider_keeps_the_sound_and_ends_on_the_last_setting() {
        let slot = ChainSlot::new();
        slot.publish(chain(true, 0.0));
        play(&slot, 100);
        for step in 1..=12 {
            slot.publish(chain(true, -0.5 * step as f32));
            let lowest = play(&slot, 3).into_iter().fold(1.0, f32::min);
            assert!(lowest > 0.12, "step {step} drops to {lowest}");
        }
        let end = play(&slot, 100);
        let expected = 0.25 * 10f32.powf(-6.0 / 20.0);
        assert!((end[end.len() - 1] - expected).abs() < 1e-3, "{}", end[end.len() - 1]);
    }

    /// One test, because the settings are shared by the whole process.
    #[test]
    fn local_music_follows_the_settings_in_mono_and_stereo() {
        let set = |json: &str| set_config(serde_json::from_str(json).unwrap());
        let input: Vec<u8> = (0..8192i32)
            .flat_map(|i| ((i * 7919 % 16_000 - 8000) as i16).to_le_bytes())
            .collect();
        let play = |output: &PcmOutput| -> Vec<u8> {
            let mut bytes = input.clone();
            // SAFETY: the test is the only caller.
            bytes.chunks_mut(4096).for_each(|part| unsafe { output.process(part) });
            bytes
        };
        let peak = |bytes: &[u8]| {
            let tail = &bytes[bytes.len() / 2..];
            tail.chunks_exact(2).map(|b| i16::from_le_bytes([b[0], b[1]]).unsigned_abs()).max().unwrap()
        };
        assert!(PcmOutput::open(48_000, 6).is_none());
        for channels in [1, 2] {
            set(r#"{"enabled": false}"#);
            let output = PcmOutput::open(48_000, channels).unwrap();
            assert!(is_active());
            assert!(play(&output) == input, "switched off, the samples stay as they are");
            set(r#"{"enabled": true, "gainsDb": [-12,-12,-12,-12,-12,-12,-12,-12,-12,-12,-12,-12,-12,-12,-12]}"#);
            play(&output);
            let ratio = f32::from(peak(&play(&output))) / f32::from(peak(&input));
            assert!((ratio - 0.251).abs() < 0.005, "{channels} channels: {ratio}");
        }
        assert!(!is_active(), "closed outputs no longer count");
    }

    #[test]
    fn latency_follows_the_chain_that_is_heard() {
        let slot = ChainSlot::new();
        // SAFETY: the test is the only caller.
        let latency = || unsafe { slot.latency_frames() };
        slot.publish(chain(false, 0.0));
        play(&slot, 10);
        assert_eq!(latency(), 0);
        slot.publish(chain(true, 0.0));
        play(&slot, 2);
        assert_eq!(latency(), 0, "the old chain is still the one heard");
        play(&slot, 100);
        assert_eq!(latency(), 2048);
    }
}
