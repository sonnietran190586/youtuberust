//! FerroDL Rust Core (`librustdl_core`)
//!
//! Architectural boundary (ADR-0001):
//! - `yt-dlp` remains the external extractor layer kept fresh via GitHub Releases.
//! - Everything else runs here in Rust for minimal RAM and zero-GC performance:
//!   1. `player`: Symphonia demuxer + decoder -> 16-bit PCM pull pipeline + waveform sampler
//!   2. `mpv_player`: Rust-owned video/audio stream player driving `libmpv` via dynamic FFI
//!   3. `downloader`: Tokio + Reqwest multi-segment HTTP Range downloader & queue manager
//!   4. `ytdlp_parser`: High-speed Serde parser for large `yt-dlp --dump-json` playlist payloads
//!   5. `cutter`: Lossless timestamp/chapter cut range planner
//!   6. `jni_bridge`: Android JNI exports consumed by `com.example.core.RustNativeBridge`

pub mod audio_tags;
pub mod audio_tap;
pub mod cutter;
pub mod downloader;
pub mod dsp;
pub mod ffi_guards;
pub mod handle_table;
pub mod jni_bridge;
pub mod kernel_state;
pub mod mpv_player;
pub mod player;
pub mod ytdlp_parser;

pub const ENGINE_VERSION: &str = "0.2.0-ferrodl-v2";

/// Returns the verified `ferrodl_kernel` ABI version linked into `librustdl_core.so`.
pub fn kernel_abi_version() -> u64 {
    ferrodl_kernel::kernel_abi_version()
}
