use crate::kernel_state::{compute_sar_fit_viewport, PlayerKernelState, ViewportRect};
use ferrodl_kernel::{frame_pacer, player_fsm};
use libloading::Library;
use serde::{Deserialize, Serialize};
use std::collections::HashMap;
use std::ffi::{c_char, c_double, c_int, c_void, CStr, CString};
use std::sync::{Arc, Once};
use std::time::Instant;
use thiserror::Error;

const MPV_FORMAT_FLAG: c_int = 3;
const MPV_FORMAT_INT64: c_int = 4;
const MPV_FORMAT_DOUBLE: c_int = 5;

const MPV_EVENT_NONE: c_int = 0;
const MPV_EVENT_LOG_MESSAGE: c_int = 2;
const MPV_EVENT_END_FILE: c_int = 7;
const MPV_END_FILE_REASON_ERROR: c_int = 4;

#[repr(C)]
struct MpvEvent {
    event_id: c_int,
    error: c_int,
    reply_userdata: u64,
    data: *mut c_void,
}

#[repr(C)]
struct MpvEventLogMessage {
    prefix: *const c_char,
    level: *const c_char,
    text: *const c_char,
    log_level: c_int,
}

#[repr(C)]
struct MpvEventEndFile {
    reason: c_int,
    error: c_int,
    playlist_entry_id: i64,
    playlist_insert_id: i64,
    playlist_insert_num_entries: c_int,
}

#[cfg(target_os = "android")]
#[link(name = "log")]
extern "C" {
    fn __android_log_write(prio: c_int, tag: *const c_char, text: *const c_char) -> c_int;
}

fn log_mpv_android(prio: c_int, msg: &str) {
    #[cfg(target_os = "android")]
    {
        let c_tag = to_cstring("FerroMpv");
        let c_msg = to_cstring(msg);
        // SAFETY: Both CStrings are valid NUL-terminated strings alive for the duration of the call.
        unsafe {
            let _ = __android_log_write(prio, c_tag.as_ptr(), c_msg.as_ptr());
        }
    }
    #[cfg(not(target_os = "android"))]
    {
        let _ = (prio, msg);
    }
}

#[derive(Debug, Error)]
pub enum MpvError {
    #[error("libmpv shared library unavailable: {0}")]
    LibraryUnavailable(String),
    #[error("mpv_create() returned null")]
    CreateFailed,
    #[error("mpv error ({code}): {message}")]
    ApiError { code: i32, message: String },
    #[error("invalid argument: {0}")]
    InvalidArgument(String),
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "SCREAMING_SNAKE_CASE")]
pub enum AspectMode {
    Fit,
    Fill,
    Zoom,
    Force16x9,
}

impl AspectMode {
    pub fn from_code(raw: &str) -> Self {
        match raw.trim().to_ascii_uppercase().as_str() {
            "FILL" => Self::Fill,
            "ZOOM" => Self::Zoom,
            "FORCE_16_9" | "16:9" | "FORCE16X9" => Self::Force16x9,
            _ => Self::Fit,
        }
    }

    pub fn as_code(self) -> &'static str {
        match self {
            Self::Fit => "FIT",
            Self::Fill => "FILL",
            Self::Zoom => "ZOOM",
            Self::Force16x9 => "FORCE_16_9",
        }
    }
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct StreamLoadRequest {
    pub media_url: String,
    pub audio_url: Option<String>,
    #[serde(default)]
    pub headers: HashMap<String, String>,
    #[serde(default)]
    pub title: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct MpvQueueItem {
    pub url: String,
    pub audio_url: Option<String>,
    #[serde(default)]
    pub headers: HashMap<String, String>,
    #[serde(default)]
    pub title: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct MpvStateSnapshot {
    pub is_initialized: bool,
    pub is_loaded: bool,
    pub is_playing: bool,
    pub eof_reached: bool,
    pub position_ms: u64,
    pub duration_ms: u64,
    pub speed: f64,
    pub volume: f64,
    pub loop_start_ms: Option<u64>,
    pub loop_end_ms: Option<u64>,
    pub is_ab_loop_enabled: bool,
    pub aspect_mode: String,
    pub video_width: i64,
    pub video_height: i64,
    pub sample_rate_hz: i64,
    pub channels: i64,
    pub video_codec: String,
    pub audio_codec: String,
    pub hwdec_current: String,
    pub vo_current: String,
    pub video_rotate: i64,
    pub has_video: bool,
    pub session_epoch: u64,
    pub surface_epoch: u64,
    pub kernel_phase: u8,
    pub stall_recoveries: u32,
    pub seeking: bool,
    /// Playback stands still because the network does not keep up.
    pub buffering: bool,
    pub cache_ms: u64,
    pub current_url: String,
    pub audio_url: Option<String>,
    pub queue_len: usize,
    pub queue_index: usize,
    pub last_error: Option<String>,
}

pub trait MpvBackend {
    fn set_option_string(&mut self, name: &str, value: &str) -> Result<(), MpvError>;
    fn set_option_i64(&mut self, name: &str, value: i64) -> Result<(), MpvError>;
    fn set_property_string(&mut self, name: &str, value: &str) -> Result<(), MpvError>;
    fn set_property_i64(&mut self, name: &str, value: i64) -> Result<(), MpvError>;
    fn set_property_f64(&mut self, name: &str, value: f64) -> Result<(), MpvError>;
    fn set_property_flag(&mut self, name: &str, value: bool) -> Result<(), MpvError>;
    fn get_property_i64(&self, name: &str) -> Option<i64>;
    fn get_property_f64(&self, name: &str) -> Option<f64>;
    fn get_property_flag(&self, name: &str) -> Option<bool>;
    fn get_property_string(&self, name: &str) -> Option<String>;
    fn command(&mut self, args: &[&str]) -> Result<(), MpvError>;
    fn initialize(&mut self) -> Result<(), MpvError>;
    fn terminate(&mut self);
    fn drain_events(&mut self) -> Option<String> {
        None
    }
}

fn to_cstring(s: &str) -> CString {
    let cleaned = s.replace('\0', "");
    CString::new(cleaned).unwrap_or_else(|_| CString::new("").unwrap())
}

fn open_libmpv_library() -> Result<Library, MpvError> {
    let candidates = ["libmpv.so", "libmpv.so.2", "libmpv.so.1"];
    let mut last_err = String::new();
    for name in candidates {
        // SAFETY: Loading a standard system/APK shared library by name.
        match unsafe { Library::new(name) } {
            Ok(lib) => return Ok(lib),
            Err(e) => last_err = e.to_string(),
        }
    }
    Err(MpvError::LibraryUnavailable(last_err))
}

pub fn is_libmpv_available() -> bool {
    open_libmpv_library().is_ok()
}

static JVM_INIT_ONCE: Once = Once::new();

/// Registers the Android `JavaVM*` with FFmpeg's `libavcodec` (`av_jni_set_java_vm`)
/// so `libmpv`'s `MediaCodec` hardware decoder and Android `Surface` binding can attach threads.
pub fn register_android_jvm(java_vm: *mut c_void) {
    if java_vm.is_null() {
        return;
    }
    JVM_INIT_ONCE.call_once(|| {
        type AvJniSetJavaVmFn = unsafe extern "C" fn(*mut c_void, *mut c_void) -> c_int;
        for lib_name in ["libavcodec.so", "libmpv.so"] {
            // SAFETY: Resolving standard FFmpeg JNI symbol if present in loaded APK libraries.
            if let Ok(lib) = unsafe { Library::new(lib_name) } {
                if let Ok(sym) = unsafe { lib.get::<AvJniSetJavaVmFn>(b"av_jni_set_java_vm\0") } {
                    unsafe {
                        sym(java_vm, std::ptr::null_mut());
                    }
                    // Keep library handle alive for the lifetime of the process.
                    std::mem::forget(lib);
                    break;
                }
            }
        }
    });
}

type MpvCreateFn = unsafe extern "C" fn() -> *mut c_void;
type MpvInitializeFn = unsafe extern "C" fn(*mut c_void) -> c_int;
type MpvTerminateDestroyFn = unsafe extern "C" fn(*mut c_void);
type MpvSetOptionStringFn = unsafe extern "C" fn(*mut c_void, *const c_char, *const c_char) -> c_int;
type MpvSetOptionFn = unsafe extern "C" fn(*mut c_void, *const c_char, c_int, *mut c_void) -> c_int;
type MpvSetPropertyStringFn =
    unsafe extern "C" fn(*mut c_void, *const c_char, *const c_char) -> c_int;
type MpvSetPropertyFn =
    unsafe extern "C" fn(*mut c_void, *const c_char, c_int, *mut c_void) -> c_int;
type MpvGetPropertyFn =
    unsafe extern "C" fn(*mut c_void, *const c_char, c_int, *mut c_void) -> c_int;
type MpvGetPropertyStringFn = unsafe extern "C" fn(*mut c_void, *const c_char) -> *mut c_char;
type MpvFreeFn = unsafe extern "C" fn(*mut c_void);
type MpvCommandFn = unsafe extern "C" fn(*mut c_void, *const *const c_char) -> c_int;
type MpvErrorStringFn = unsafe extern "C" fn(c_int) -> *const c_char;
type MpvRequestLogMessagesFn = unsafe extern "C" fn(*mut c_void, *const c_char) -> c_int;
type MpvWaitEventFn = unsafe extern "C" fn(*mut c_void, c_double) -> *const MpvEvent;

struct MpvVTable {
    mpv_initialize: MpvInitializeFn,
    mpv_terminate_destroy: MpvTerminateDestroyFn,
    mpv_set_option_string: MpvSetOptionStringFn,
    mpv_set_option: MpvSetOptionFn,
    mpv_set_property_string: MpvSetPropertyStringFn,
    mpv_set_property: MpvSetPropertyFn,
    mpv_get_property: MpvGetPropertyFn,
    mpv_get_property_string: MpvGetPropertyStringFn,
    mpv_free: MpvFreeFn,
    mpv_command: MpvCommandFn,
    mpv_error_string: MpvErrorStringFn,
    mpv_request_log_messages: Option<MpvRequestLogMessagesFn>,
    mpv_wait_event: Option<MpvWaitEventFn>,
}

pub struct LibMpvBackend {
    _lib: Arc<Library>,
    vt: MpvVTable,
    ctx: *mut c_void,
}

// SAFETY: `LibMpvBackend` is only accessed while holding the outer `Mutex` in `jni_bridge.rs`,
// and `libmpv` client handles (`mpv_handle*`) are documented thread-safe across threads.
unsafe impl Send for LibMpvBackend {}

impl LibMpvBackend {
    pub fn new() -> Result<Self, MpvError> {
        let lib = Arc::new(open_libmpv_library()?);
        #[cfg(target_os = "android")]
        if !crate::audio_tap::install() {
            log_mpv_android(5, "audio effects unavailable: dlsym import not found in libmpv.so");
        }
        // SAFETY: All symbols match the stable `mpv/client.h` C ABI.
        let (create_fn, vt) = unsafe {
            let mpv_create: MpvCreateFn = *lib
                .get::<MpvCreateFn>(b"mpv_create\0")
                .map_err(|e| MpvError::LibraryUnavailable(e.to_string()))?;
            let mpv_initialize: MpvInitializeFn = *lib
                .get::<MpvInitializeFn>(b"mpv_initialize\0")
                .map_err(|e| MpvError::LibraryUnavailable(e.to_string()))?;
            let mpv_terminate_destroy: MpvTerminateDestroyFn = *lib
                .get::<MpvTerminateDestroyFn>(b"mpv_terminate_destroy\0")
                .map_err(|e| MpvError::LibraryUnavailable(e.to_string()))?;
            let mpv_set_option_string: MpvSetOptionStringFn = *lib
                .get::<MpvSetOptionStringFn>(b"mpv_set_option_string\0")
                .map_err(|e| MpvError::LibraryUnavailable(e.to_string()))?;
            let mpv_set_option: MpvSetOptionFn = *lib
                .get::<MpvSetOptionFn>(b"mpv_set_option\0")
                .map_err(|e| MpvError::LibraryUnavailable(e.to_string()))?;
            let mpv_set_property_string: MpvSetPropertyStringFn = *lib
                .get::<MpvSetPropertyStringFn>(b"mpv_set_property_string\0")
                .map_err(|e| MpvError::LibraryUnavailable(e.to_string()))?;
            let mpv_set_property: MpvSetPropertyFn = *lib
                .get::<MpvSetPropertyFn>(b"mpv_set_property\0")
                .map_err(|e| MpvError::LibraryUnavailable(e.to_string()))?;
            let mpv_get_property: MpvGetPropertyFn = *lib
                .get::<MpvGetPropertyFn>(b"mpv_get_property\0")
                .map_err(|e| MpvError::LibraryUnavailable(e.to_string()))?;
            let mpv_get_property_string: MpvGetPropertyStringFn = *lib
                .get::<MpvGetPropertyStringFn>(b"mpv_get_property_string\0")
                .map_err(|e| MpvError::LibraryUnavailable(e.to_string()))?;
            let mpv_free: MpvFreeFn = *lib
                .get::<MpvFreeFn>(b"mpv_free\0")
                .map_err(|e| MpvError::LibraryUnavailable(e.to_string()))?;
            let mpv_command: MpvCommandFn = *lib
                .get::<MpvCommandFn>(b"mpv_command\0")
                .map_err(|e| MpvError::LibraryUnavailable(e.to_string()))?;
            let mpv_error_string: MpvErrorStringFn = *lib
                .get::<MpvErrorStringFn>(b"mpv_error_string\0")
                .map_err(|e| MpvError::LibraryUnavailable(e.to_string()))?;
            let mpv_request_log_messages = lib
                .get::<MpvRequestLogMessagesFn>(b"mpv_request_log_messages\0")
                .ok()
                .map(|s| *s);
            let mpv_wait_event = lib
                .get::<MpvWaitEventFn>(b"mpv_wait_event\0")
                .ok()
                .map(|s| *s);
            (
                mpv_create,
                MpvVTable {
                    mpv_initialize,
                    mpv_terminate_destroy,
                    mpv_set_option_string,
                    mpv_set_option,
                    mpv_set_property_string,
                    mpv_set_property,
                    mpv_get_property,
                    mpv_get_property_string,
                    mpv_free,
                    mpv_command,
                    mpv_error_string,
                    mpv_request_log_messages,
                    mpv_wait_event,
                },
            )
        };

        // SAFETY: `create_fn` is a valid `mpv_create` function pointer from `libmpv`.
        let ctx = unsafe { create_fn() };
        if ctx.is_null() {
            return Err(MpvError::CreateFailed);
        }
        if let Some(req_log) = vt.mpv_request_log_messages {
            // Keep log subscription quiet enough that verbose log spam never crowds out END_FILE events.
            let lvl = to_cstring("warn");
            // SAFETY: `ctx` is a valid non-null mpv handle and `lvl` is a valid C string.
            unsafe {
                let _ = req_log(ctx, lvl.as_ptr());
            }
        }

        Ok(Self {
            _lib: lib,
            vt,
            ctx,
        })
    }

    fn check(&self, code: c_int) -> Result<(), MpvError> {
        if code >= 0 {
            return Ok(());
        }
        // SAFETY: `mpv_error_string` returns a static NUL-terminated C string.
        let msg = unsafe {
            let ptr = (self.vt.mpv_error_string)(code);
            if ptr.is_null() {
                "unknown mpv error".to_string()
            } else {
                CStr::from_ptr(ptr).to_string_lossy().into_owned()
            }
        };
        Err(MpvError::ApiError { code, message: msg })
    }
}

impl Drop for LibMpvBackend {
    fn drop(&mut self) {
        self.terminate();
    }
}

impl MpvBackend for LibMpvBackend {
    fn set_option_string(&mut self, name: &str, value: &str) -> Result<(), MpvError> {
        if self.ctx.is_null() {
            return Err(MpvError::CreateFailed);
        }
        let c_name = to_cstring(name);
        let c_val = to_cstring(value);
        // SAFETY: `self.ctx` is a valid non-null mpv handle and both CStrings live for the call.
        let rc = unsafe { (self.vt.mpv_set_option_string)(self.ctx, c_name.as_ptr(), c_val.as_ptr()) };
        self.check(rc)
    }

    fn set_option_i64(&mut self, name: &str, value: i64) -> Result<(), MpvError> {
        if self.ctx.is_null() {
            return Err(MpvError::CreateFailed);
        }
        let c_name = to_cstring(name);
        let mut val = value;
        // SAFETY: `val` is a valid stack `i64` matching `MPV_FORMAT_INT64`.
        let rc = unsafe {
            (self.vt.mpv_set_option)(
                self.ctx,
                c_name.as_ptr(),
                MPV_FORMAT_INT64,
                &mut val as *mut i64 as *mut c_void,
            )
        };
        self.check(rc)
    }

    fn set_property_string(&mut self, name: &str, value: &str) -> Result<(), MpvError> {
        if self.ctx.is_null() {
            return Err(MpvError::CreateFailed);
        }
        let c_name = to_cstring(name);
        let c_val = to_cstring(value);
        // SAFETY: `self.ctx` is valid and both CStrings live for the call.
        let rc =
            unsafe { (self.vt.mpv_set_property_string)(self.ctx, c_name.as_ptr(), c_val.as_ptr()) };
        self.check(rc)
    }

    fn set_property_i64(&mut self, name: &str, value: i64) -> Result<(), MpvError> {
        if self.ctx.is_null() {
            return Err(MpvError::CreateFailed);
        }
        let c_name = to_cstring(name);
        let mut val = value;
        // SAFETY: `val` matches `MPV_FORMAT_INT64`.
        let rc = unsafe {
            (self.vt.mpv_set_property)(
                self.ctx,
                c_name.as_ptr(),
                MPV_FORMAT_INT64,
                &mut val as *mut i64 as *mut c_void,
            )
        };
        self.check(rc)
    }

    fn set_property_f64(&mut self, name: &str, value: f64) -> Result<(), MpvError> {
        if self.ctx.is_null() {
            return Err(MpvError::CreateFailed);
        }
        let c_name = to_cstring(name);
        let mut val: c_double = value;
        // SAFETY: `val` matches `MPV_FORMAT_DOUBLE`.
        let rc = unsafe {
            (self.vt.mpv_set_property)(
                self.ctx,
                c_name.as_ptr(),
                MPV_FORMAT_DOUBLE,
                &mut val as *mut c_double as *mut c_void,
            )
        };
        self.check(rc)
    }

    fn set_property_flag(&mut self, name: &str, value: bool) -> Result<(), MpvError> {
        if self.ctx.is_null() {
            return Err(MpvError::CreateFailed);
        }
        let c_name = to_cstring(name);
        let mut val: c_int = if value { 1 } else { 0 };
        // SAFETY: `val` matches `MPV_FORMAT_FLAG` (`int`).
        let rc = unsafe {
            (self.vt.mpv_set_property)(
                self.ctx,
                c_name.as_ptr(),
                MPV_FORMAT_FLAG,
                &mut val as *mut c_int as *mut c_void,
            )
        };
        self.check(rc)
    }

    fn get_property_i64(&self, name: &str) -> Option<i64> {
        if self.ctx.is_null() {
            return None;
        }
        let c_name = to_cstring(name);
        let mut out: i64 = 0;
        // SAFETY: `out` matches `MPV_FORMAT_INT64`.
        let rc = unsafe {
            (self.vt.mpv_get_property)(
                self.ctx,
                c_name.as_ptr(),
                MPV_FORMAT_INT64,
                &mut out as *mut i64 as *mut c_void,
            )
        };
        if rc >= 0 { Some(out) } else { None }
    }

    fn get_property_f64(&self, name: &str) -> Option<f64> {
        if self.ctx.is_null() {
            return None;
        }
        let c_name = to_cstring(name);
        let mut out: c_double = 0.0;
        // SAFETY: `out` matches `MPV_FORMAT_DOUBLE`.
        let rc = unsafe {
            (self.vt.mpv_get_property)(
                self.ctx,
                c_name.as_ptr(),
                MPV_FORMAT_DOUBLE,
                &mut out as *mut c_double as *mut c_void,
            )
        };
        if rc >= 0 { Some(out) } else { None }
    }

    fn get_property_flag(&self, name: &str) -> Option<bool> {
        if self.ctx.is_null() {
            return None;
        }
        let c_name = to_cstring(name);
        let mut out: c_int = 0;
        // SAFETY: `out` matches `MPV_FORMAT_FLAG`.
        let rc = unsafe {
            (self.vt.mpv_get_property)(
                self.ctx,
                c_name.as_ptr(),
                MPV_FORMAT_FLAG,
                &mut out as *mut c_int as *mut c_void,
            )
        };
        if rc >= 0 { Some(out != 0) } else { None }
    }

    fn get_property_string(&self, name: &str) -> Option<String> {
        if self.ctx.is_null() {
            return None;
        }
        let c_name = to_cstring(name);
        // SAFETY: `mpv_get_property_string` returns a heap C string freed via `mpv_free`.
        unsafe {
            let ptr = (self.vt.mpv_get_property_string)(self.ctx, c_name.as_ptr());
            if ptr.is_null() {
                return None;
            }
            let s = CStr::from_ptr(ptr).to_string_lossy().into_owned();
            (self.vt.mpv_free)(ptr as *mut c_void);
            Some(s)
        }
    }

    fn command(&mut self, args: &[&str]) -> Result<(), MpvError> {
        if self.ctx.is_null() {
            return Err(MpvError::CreateFailed);
        }
        let c_args: Vec<CString> = args.iter().map(|a| to_cstring(a)).collect();
        let mut ptrs: Vec<*const c_char> = c_args.iter().map(|s| s.as_ptr()).collect();
        ptrs.push(std::ptr::null());
        // SAFETY: `ptrs` is a NULL-terminated array of valid C string pointers alive for the call.
        let rc = unsafe { (self.vt.mpv_command)(self.ctx, ptrs.as_ptr()) };
        self.check(rc)
    }

    fn initialize(&mut self) -> Result<(), MpvError> {
        if self.ctx.is_null() {
            return Err(MpvError::CreateFailed);
        }
        // SAFETY: `self.ctx` is a valid newly-created mpv handle.
        let rc = unsafe { (self.vt.mpv_initialize)(self.ctx) };
        self.check(rc)
    }

    fn terminate(&mut self) {
        if !self.ctx.is_null() {
            let ptr = self.ctx;
            self.ctx = std::ptr::null_mut();
            // SAFETY: `ptr` is terminated exactly once.
            unsafe { (self.vt.mpv_terminate_destroy)(ptr) };
        }
    }

    fn drain_events(&mut self) -> Option<String> {
        if self.ctx.is_null() {
            return None;
        }
        let wait_fn = self.vt.mpv_wait_event?;
        let mut last_err: Option<String> = None;
        for _ in 0..1024 {
            // SAFETY: `self.ctx` is a valid non-null mpv handle; `mpv_wait_event(ctx, 0.0)` is non-blocking
            // and returns a pointer valid until the next `mpv_wait_event` call.
            let ev_ptr = unsafe { wait_fn(self.ctx, 0.0) };
            if ev_ptr.is_null() {
                break;
            }
            let (ev_id, data) = unsafe { ((*ev_ptr).event_id, (*ev_ptr).data) };
            if ev_id == MPV_EVENT_NONE {
                break;
            }
            if ev_id == MPV_EVENT_LOG_MESSAGE && !data.is_null() {
                // SAFETY: `data` points to `mpv_event_log_message` for `MPV_EVENT_LOG_MESSAGE`.
                let (prefix, level, text) = unsafe {
                    let lm = &*(data as *const MpvEventLogMessage);
                    let p = if lm.prefix.is_null() {
                        ""
                    } else {
                        CStr::from_ptr(lm.prefix).to_str().unwrap_or("")
                    };
                    let l = if lm.level.is_null() {
                        ""
                    } else {
                        CStr::from_ptr(lm.level).to_str().unwrap_or("")
                    };
                    let t = if lm.text.is_null() {
                        ""
                    } else {
                        CStr::from_ptr(lm.text).to_str().unwrap_or("").trim_end()
                    };
                    (p, l, t)
                };
                let prio = match level {
                    "fatal" | "error" => 6, // ANDROID_LOG_ERROR
                    "warn" => 5,            // ANDROID_LOG_WARN
                    "info" => 4,            // ANDROID_LOG_INFO
                    _ => 3,                 // ANDROID_LOG_DEBUG
                };
                if prio >= 4
                    || prefix.contains("ffmpeg")
                    || prefix.contains("stream")
                    || prefix.contains("cplayer")
                    || prefix.contains("vo")
                    || prefix.contains("vd")
                    || prefix.contains("ao")
                {
                    log_mpv_android(prio, &format!("[{level}][{prefix}] {text}"));
                }
            } else if ev_id == MPV_EVENT_END_FILE && !data.is_null() {
                // SAFETY: `data` points to `mpv_event_end_file` for `MPV_EVENT_END_FILE`.
                let (reason, err_code) = unsafe {
                    let ef = &*(data as *const MpvEventEndFile);
                    (ef.reason, ef.error)
                };
                let err_str = if err_code < 0 {
                    // SAFETY: `mpv_error_string` returns a static NUL-terminated C string.
                    unsafe {
                        let ptr = (self.vt.mpv_error_string)(err_code);
                        if ptr.is_null() {
                            "unknown".to_string()
                        } else {
                            CStr::from_ptr(ptr).to_string_lossy().into_owned()
                        }
                    }
                } else {
                    "ok".to_string()
                };
                log_mpv_android(
                    if reason == MPV_END_FILE_REASON_ERROR { 6 } else { 4 },
                    &format!("END_FILE reason={reason} error={err_code} ({err_str})"),
                );
                if reason == MPV_END_FILE_REASON_ERROR {
                    last_err = Some(format!("mpv load failed ({err_code}): {err_str}"));
                }
            }
        }
        last_err
    }
}

/// Rust-owned playback controller driving `libmpv` directly onto Android `SurfaceView` (ADR-0003).
/// Owns playback state gated by `ferrodl_kernel::{player_fsm, frame_pacer}`, queue, stream URLs,
/// custom HTTP headers, dual video+audio sync, playback speed, Audio Focus volume ducking,
/// A-B loop bounds, and aspect ratio mode. Zero GLES `mpv_render_context` compositing.
pub struct RustMpvController<B: MpvBackend> {
    backend: B,
    kernel: PlayerKernelState,
    is_initialized: bool,
    is_loaded: bool,
    is_playing: bool,
    surface_wid: i64,
    /// The app is off screen and the video goes on as sound.
    background_audio: bool,
    /// The picture track to turn back on, while it is off because nothing shows it.
    hidden_track: Option<String>,
    /// The picture is drawn on a surface nobody sees.
    unseen: bool,
    vo_current: String,
    last_pts_ms: Option<u64>,
    pts_unchanged_ms: u64,
    moving_ms: u64,
    last_stall_ms: Option<u64>,
    last_poll_instant: Option<Instant>,
    stall_recoveries: u32,
    speed: f64,
    volume: f64,
    loop_start_ms: Option<u64>,
    loop_end_ms: Option<u64>,
    is_ab_loop_enabled: bool,
    aspect_mode: AspectMode,
    current_url: String,
    audio_url: Option<String>,
    current_headers: HashMap<String, String>,
    queue: Vec<MpvQueueItem>,
    queue_index: usize,
    last_error: Option<String>,
}

const HWDEC: &str = "mediacodec,mediacodec-copy";

impl<B: MpvBackend> RustMpvController<B> {
    pub fn new(mut backend: B) -> Result<Self, MpvError> {
        // Configure direct Android SurfaceView + MediaCodec defaults before `mpv_initialize`.
        let defaults = [
            ("vo", "null"),
            ("gpu-context", "android"),
            ("opengl-es", "yes"),
            // Decoded frames go straight to the GPU. Copying them through the CPU held 4K at 60 fps down to
            // about 18 fps and made the lists on top stutter. The copy stays for what cannot go direct.
            ("hwdec", HWDEC),
            ("hwdec-codecs", "all"),
            // `aaudio` is the output the effects run in (`audio_tap`); it needs float stereo.
            ("ao", "aaudio,audiotrack,opensles"),
            ("audio-format", "float"),
            ("audio-channels", "stereo"),
            ("ytdl", "no"),
            ("tls-verify", "yes"),
            ("keep-open", "yes"),
            ("cache", "yes"),
            // Match upstream YTDLnis VideoPlayerUtil buffer policy (~50s forward, ~3 min back-buffer).
            ("cache-secs", "50"),
            ("demuxer-max-bytes", "96MiB"),
            ("demuxer-max-back-bytes", "64MiB"),
            ("network-timeout", "20"),
            // Without this FFmpeg reads through any gap smaller than the phone's TCP buffer (6 MB) instead
            // of asking for the new spot. YouTube paces sound at about 30 KB/s, so resuming a few minutes
            // in froze the video for up to three minutes.
            ("stream-lavf-o", "short_seek_size=262144"),
            ("force-window", "no"),
            ("audio-file-auto", "no"),
            ("sub-auto", "fuzzy"),
            ("video-sync", "audio"),
        ];
        for (k, v) in defaults {
            let _ = backend.set_option_string(k, v);
        }
        // Written by TrustedCertificates.kt; without it every HTTPS stream is refused.
        if let Ok(path) = std::env::var("FERRO_CA_FILE") {
            let _ = backend.set_option_string("tls-ca-file", &path);
        }
        backend.initialize()?;

        Ok(Self {
            backend,
            kernel: PlayerKernelState::new(),
            is_initialized: true,
            is_loaded: false,
            is_playing: false,
            surface_wid: 0,
            background_audio: false,
            hidden_track: None,
            unseen: false,
            vo_current: "null".to_string(),
            last_pts_ms: None,
            pts_unchanged_ms: 0,
            moving_ms: 0,
            last_stall_ms: None,
            last_poll_instant: None,
            stall_recoveries: 0,
            speed: 1.0,
            volume: 100.0,
            loop_start_ms: None,
            loop_end_ms: None,
            is_ab_loop_enabled: false,
            aspect_mode: AspectMode::Fit,
            current_url: String::new(),
            audio_url: None,
            current_headers: HashMap::new(),
            queue: Vec::new(),
            queue_index: 0,
            last_error: None,
        })
    }

    pub fn attach_surface_wid(&mut self, wid: i64) -> Result<(), MpvError> {
        let prev_wid = self.surface_wid;
        if wid != 0 {
            // Past the last frame there is nothing left to decode for the new screen: go back for a picture.
            // Asked before the screen changes, because the change itself makes mpv seek.
            let ended = self.backend.get_property_flag("eof-reached").unwrap_or(false);
            // Detach any previously active Android surface before switching `wid`
            // so libmpv releases the old ANativeWindow cleanly (e.g. fullscreen transition).
            if prev_wid != 0 && prev_wid != wid {
                let _ = self.backend.set_property_string("vo", "null");
            }
            self.backend.set_property_i64("wid", wid)?;
            let _ = self.backend.set_property_string("force-window", "yes");
            self.backend.set_property_string("vo", "gpu")?;
            self.vo_current = "gpu".to_string();
            self.surface_wid = wid;
            // Only coming back may touch the sound: not leaving, and not going to or from fullscreen.
            let was_unseen = std::mem::replace(&mut self.unseen, self.background_audio);
            let returned = (self.show_picture() || was_unseen) && !self.background_audio;
            if ended {
                // Standing still: played, that second would sound again and end the video a second time.
                let _ = self.backend.set_property_flag("pause", true);
                let _ = self.backend.command(&["seek", "-1", "relative+exact"]);
            } else if returned {
                // The decoder starts at a keyframe behind the sound: line both up.
                let _ = self.backend.command(&["seek", "0", "relative+exact"]);
            }
            self.kernel = self
                .kernel
                .transition(player_fsm::EVENT_ATTACH_SURFACE, false, 0);
            if self.kernel.phase == player_fsm::PHASE_PLAYING && !ended {
                let _ = self.backend.set_property_flag("pause", false);
                self.is_playing = true;
            }
        } else {
            // A video with no sound has nothing to play for a screen that is off.
            let sounds_on = self.background_audio
                && self.is_loaded
                && self.backend.get_property_string("audio-codec-name").is_some_and(|c| !c.is_empty());
            if sounds_on {
                self.hide_picture();
            }
            let _ = self.backend.set_property_string("vo", "null");
            let _ = self.backend.set_property_i64("wid", 0);
            self.surface_wid = 0;
            self.vo_current = "null".to_string();
            self.kernel = self
                .kernel
                .transition(player_fsm::EVENT_DETACH_SURFACE, false, 0);
            if !sounds_on && self.kernel.is_video_stream && self.kernel.phase == player_fsm::PHASE_PAUSED {
                let _ = self.backend.set_property_flag("pause", true);
                self.is_playing = false;
            }
        }
        self.pts_unchanged_ms = 0;
        self.last_poll_instant = None;
        Ok(())
    }

    /// Off screen the picture track is off: nothing is decoded or fetched for it.
    fn hide_picture(&mut self) {
        if self.hidden_track.is_none() {
            self.hidden_track = self.backend.get_property_string("vid").filter(|t| t != "no");
            if self.hidden_track.is_some() {
                let _ = self.backend.set_property_string("vid", "no");
            }
        }
    }

    /// Returns whether the picture was hidden.
    fn show_picture(&mut self) -> bool {
        let Some(track) = self.hidden_track.take() else { return false };
        let _ = self.backend.set_property_string("vid", &track);
        true
    }

    /// While on, losing the surface leaves the sound playing instead of pausing the video.
    pub fn set_background_audio(&mut self, on: bool) {
        self.background_audio = on;
    }

    pub fn set_surface_size(&mut self, width: i32, height: i32) -> Result<(), MpvError> {
        if width <= 0 || height <= 0 {
            return Err(MpvError::InvalidArgument(
                "surface dimensions must be positive".to_string(),
            ));
        }
        let size_str = format!("{}x{}", width, height);
        self.backend
            .set_property_string("android-surface-size", &size_str)
    }

    pub fn load_stream(&mut self, req: StreamLoadRequest) -> Result<(), MpvError> {
        let media_url = req.media_url.trim().to_string();
        if media_url.is_empty() {
            return Err(MpvError::InvalidArgument(
                "media_url cannot be empty".to_string(),
            ));
        }

        // Discard any stale END_FILE(ERROR) queued from a prior stream before loading the new one.
        let _ = self.backend.drain_events();

        // Apply custom HTTP headers (User-Agent, Referer, Cookie, Authorization, etc.)
        self.apply_http_headers(&req.headers);

        // Configure dual video+audio sync for DASH streams using `change-list` so URLs
        // containing POSIX path-list colons (`https://...`) are never split by mpv.
        let clean_audio = req
            .audio_url
            .as_deref()
            .map(str::trim)
            .filter(|s| !s.is_empty())
            .map(str::to_string);

        let _ = self.backend.command(&["change-list", "audio-files", "clr", ""]);
        if let Some(ref audio) = clean_audio {
            self.backend
                .command(&["change-list", "audio-files", "append", audio])?;
        }

        // Reset previous A-B loop bounds and manual rotation for the new stream
        self.loop_start_ms = None;
        self.loop_end_ms = None;
        self.is_ab_loop_enabled = false;
        let _ = self.backend.set_property_string("ab-loop-a", "no");
        let _ = self.backend.set_property_string("ab-loop-b", "no");
        let _ = self.backend.set_property_string("video-rotate", "no");

        self.kernel = self
            .kernel
            .transition(player_fsm::EVENT_LOAD_STREAM, true, 0);
        self.last_pts_ms = None;
        self.pts_unchanged_ms = 0;
        self.last_poll_instant = None;
        // The last video's fallback decoder must not stay for this one
        if self.stall_recoveries > 1 {
            let _ = self.backend.set_property_string("hwdec", HWDEC);
        }
        self.stall_recoveries = 0;
        self.moving_ms = 0;
        self.last_stall_ms = None;

        // A retry or the next video while the screen is off: sound only, until a surface is attached.
        let sound_only = self.background_audio && !self.kernel.surface_attached;
        let _ = self.backend.set_property_string("vid", if sound_only { "no" } else { "auto" });
        self.hidden_track = sound_only.then(|| "1".to_string());

        self.backend.command(&["loadfile", &media_url, "replace"])?;
        let _ = self.backend.set_property_f64("speed", self.speed);
        let _ = self.backend.set_property_f64("volume", self.volume);
        let _ = self.backend.set_property_flag("mute", false);
        let _ = self.backend.set_property_string("aid", "auto");

        self.kernel = self.kernel.transition(
            player_fsm::EVENT_ON_PREPARED,
            false,
            self.kernel.session_epoch,
        );
        if self.kernel.surface_attached {
            let _ = self.backend.set_property_flag("pause", false);
            self.is_playing = true;
        } else {
            self.kernel = self
                .kernel
                .transition(player_fsm::EVENT_PLAY, false, 0);
            let _ = self.backend.set_property_flag("pause", !sound_only);
            self.is_playing = sound_only;
        }

        self.current_url = media_url;
        self.audio_url = clean_audio;
        self.current_headers = req.headers;
        self.is_loaded = true;
        self.last_error = None;
        Ok(())
    }

    fn apply_http_headers(&mut self, headers: &HashMap<String, String>) {
        let mut extra_fields: Vec<String> = Vec::new();
        let mut user_agent: Option<String> = None;
        let mut referrer: Option<String> = None;

        // Sort keys for deterministic option formatting
        let mut keys: Vec<&String> = headers.keys().collect();
        keys.sort();

        for key in keys {
            let val = &headers[key];
            let k_clean = key.trim().replace(['\r', '\n'], "");
            let v_clean = val.trim().replace(['\r', '\n'], "");
            if k_clean.is_empty() || v_clean.is_empty() {
                continue;
            }
            if k_clean.eq_ignore_ascii_case("user-agent") {
                user_agent = Some(v_clean);
            } else if k_clean.eq_ignore_ascii_case("referer")
                || k_clean.eq_ignore_ascii_case("referrer")
            {
                referrer = Some(v_clean);
            } else if k_clean.eq_ignore_ascii_case("accept-encoding")
                || k_clean.eq_ignore_ascii_case("host")
                || k_clean.eq_ignore_ascii_case("connection")
                || k_clean.eq_ignore_ascii_case("range")
                || k_clean.eq_ignore_ascii_case("content-length")
            {
                // Let FFmpeg/libavformat manage transport framing, compression, and byte ranges.
                continue;
            } else {
                extra_fields.push(format!("{}: {}", k_clean, v_clean));
            }
        }

        // Always reset user-agent and referrer so previous stream headers never leak.
        let _ = self
            .backend
            .set_property_string("user-agent", user_agent.as_deref().unwrap_or("libmpv"));
        let _ = self
            .backend
            .set_property_string("referrer", referrer.as_deref().unwrap_or(""));

        // Use `change-list` so header values containing commas (e.g. Cookie / Accept)
        // are appended verbatim without delimiter splitting.
        let _ = self
            .backend
            .command(&["change-list", "http-header-fields", "clr", ""]);
        for field in &extra_fields {
            let _ = self
                .backend
                .command(&["change-list", "http-header-fields", "append", field]);
        }
    }

    pub fn set_queue(&mut self, items: Vec<MpvQueueItem>, start_index: usize) -> Result<(), MpvError> {
        self.queue = items;
        if self.queue.is_empty() {
            self.queue_index = 0;
            return Ok(());
        }
        self.queue_index = start_index.min(self.queue.len() - 1);
        let item = self.queue[self.queue_index].clone();
        self.load_stream(StreamLoadRequest {
            media_url: item.url,
            audio_url: item.audio_url,
            headers: item.headers,
            title: item.title,
        })
    }

    pub fn next_in_queue(&mut self) -> Result<bool, MpvError> {
        if self.queue_index + 1 >= self.queue.len() {
            return Ok(false);
        }
        self.queue_index += 1;
        let item = self.queue[self.queue_index].clone();
        self.load_stream(StreamLoadRequest {
            media_url: item.url,
            audio_url: item.audio_url,
            headers: item.headers,
            title: item.title,
        })?;
        Ok(true)
    }

    pub fn prev_in_queue(&mut self) -> Result<bool, MpvError> {
        if self.queue.is_empty() || self.queue_index == 0 {
            return Ok(false);
        }
        self.queue_index -= 1;
        let item = self.queue[self.queue_index].clone();
        self.load_stream(StreamLoadRequest {
            media_url: item.url,
            audio_url: item.audio_url,
            headers: item.headers,
            title: item.title,
        })?;
        Ok(true)
    }

    pub fn play(&mut self) -> Result<(), MpvError> {
        if let Some(err) = self.backend.drain_events() {
            self.last_error = Some(err);
            self.is_playing = false;
            self.kernel = self.kernel.transition(
                player_fsm::EVENT_ON_ERROR,
                false,
                self.kernel.session_epoch,
            );
            return Ok(());
        }
        self.kernel = self
            .kernel
            .transition(player_fsm::EVENT_PLAY, false, 0);
        self.backend.set_property_flag("pause", false)?;
        self.last_error = None;
        self.is_playing = true;
        self.pts_unchanged_ms = 0;
        self.last_poll_instant = None;
        Ok(())
    }

    pub fn pause(&mut self) -> Result<(), MpvError> {
        self.kernel = self
            .kernel
            .transition(player_fsm::EVENT_PAUSE, false, 0);
        self.backend.set_property_flag("pause", true)?;
        self.is_playing = false;
        self.pts_unchanged_ms = 0;
        self.last_poll_instant = None;
        Ok(())
    }

    pub fn seek_ms(&mut self, position_ms: u64) -> Result<(), MpvError> {
        let secs = format!("{:.3}", position_ms as f64 / 1000.0);
        self.backend.command(&["seek", &secs, "absolute", "exact"])
    }

    pub fn set_speed(&mut self, speed: f64) -> Result<(), MpvError> {
        let clamped = speed.clamp(0.25, 4.0);
        self.backend.set_property_f64("speed", clamped)?;
        let slower = clamped < self.speed;
        self.speed = clamped;
        if slower {
            self.catch_up_with_sound();
        }
        Ok(())
    }

    /// Faster than the decoder can go, the picture falls far behind the sound, and back at a normal speed it
    /// would chase it for minutes at a few frames a second. Jump to where the sound is instead.
    fn catch_up_with_sound(&mut self) {
        let sound = self.backend.get_property_f64("audio-pts").filter(|v| v.is_finite());
        let picture = self.backend.get_property_f64("time-pos").filter(|v| v.is_finite());
        if let (Some(sound), Some(picture)) = (sound, picture) {
            if sound - picture > 1.0 {
                let _ = self.backend.command(&["seek", &format!("{sound:.3}"), "absolute+keyframes"]);
            }
        }
    }

    pub fn set_volume(&mut self, volume: f64) -> Result<(), MpvError> {
        let clamped = volume.clamp(0.0, 100.0);
        self.backend.set_property_f64("volume", clamped)?;
        self.volume = clamped;
        Ok(())
    }

    pub fn set_ab_loop(
        &mut self,
        start_ms: Option<u64>,
        end_ms: Option<u64>,
        enabled: bool,
    ) -> Result<(), MpvError> {
        if !enabled {
            self.is_ab_loop_enabled = false;
            self.loop_start_ms = start_ms;
            self.loop_end_ms = end_ms;
            self.backend.set_property_string("ab-loop-a", "no")?;
            self.backend.set_property_string("ab-loop-b", "no")?;
            return Ok(());
        }

        let (start, end) = match (start_ms, end_ms) {
            (Some(s), Some(e)) if e > s => (s, e),
            _ => {
                return Err(MpvError::InvalidArgument(
                    "A-B loop requires end_ms > start_ms".to_string(),
                ));
            }
        };

        let a_str = format!("{:.3}", start as f64 / 1000.0);
        let b_str = format!("{:.3}", end as f64 / 1000.0);
        self.backend.set_property_string("ab-loop-a", &a_str)?;
        self.backend.set_property_string("ab-loop-b", &b_str)?;
        self.loop_start_ms = Some(start);
        self.loop_end_ms = Some(end);
        self.is_ab_loop_enabled = true;
        Ok(())
    }

    pub fn set_aspect_mode(&mut self, mode: AspectMode) -> Result<(), MpvError> {
        match mode {
            AspectMode::Fit => {
                self.backend.set_property_f64("panscan", 0.0)?;
                self.backend.set_property_f64("video-zoom", 0.0)?;
                self.backend.set_property_string("video-aspect-override", "no")?;
                let _ = self.backend.set_property_string("keepaspect", "yes");
            }
            AspectMode::Fill => {
                self.backend.set_property_f64("panscan", 1.0)?;
                self.backend.set_property_f64("video-zoom", 0.0)?;
                self.backend.set_property_string("video-aspect-override", "no")?;
                let _ = self.backend.set_property_string("keepaspect", "yes");
            }
            AspectMode::Zoom => {
                self.backend.set_property_f64("panscan", 0.0)?;
                self.backend.set_property_f64("video-zoom", 0.25)?;
                self.backend.set_property_string("video-aspect-override", "no")?;
                let _ = self.backend.set_property_string("keepaspect", "yes");
            }
            AspectMode::Force16x9 => {
                self.backend.set_property_f64("panscan", 0.0)?;
                self.backend.set_property_f64("video-zoom", 0.0)?;
                self.backend.set_property_string("video-aspect-override", "16:9")?;
                let _ = self.backend.set_property_string("keepaspect", "yes");
            }
        }
        self.aspect_mode = mode;
        Ok(())
    }

    /// Applies an explicit clockwise video rotation in degrees (normalized to `0..359`)
    /// directly via `libmpv`'s `video-rotate` property so video frames themselves rotate.
    pub fn set_video_rotate(&mut self, degrees: i64) -> Result<(), MpvError> {
        let normalized = degrees.rem_euclid(360);
        self.backend.set_property_i64("video-rotate", normalized)?;
        Ok(())
    }

    /// Runs one user shader file in mpv's own renderer; an empty path removes it.
    pub fn set_video_shader(&mut self, path: &str) -> Result<(), MpvError> {
        self.backend.set_property_string("glsl-shaders", path)
    }

    #[allow(clippy::too_many_arguments)]
    pub fn compute_viewport(
        &self,
        container_w: u32,
        container_h: u32,
        video_w: u32,
        video_h: u32,
        sar_num: u32,
        sar_den: u32,
        rotation_deg: i32,
    ) -> ViewportRect {
        compute_sar_fit_viewport(
            container_w,
            container_h,
            video_w,
            video_h,
            sar_num,
            sar_den,
            rotation_deg,
            matches!(self.aspect_mode, AspectMode::Fill),
        )
    }

    /// Evaluates the Anneal-verified `frame_pacer::decide_frame_action` watchdog and
    /// triggers epoch-gated fallback from `mediacodec_embed` to `vo=gpu` + `mediacodec-copy`
    /// if video PTS stays frozen while playing on an attached surface.
    pub fn check_pts_stall(
        &mut self,
        pos_ms: u64,
        has_video: bool,
        is_playing: bool,
        eof: bool,
        elapsed_ms: u64,
    ) -> u8 {
        let active_video = is_playing && has_video && self.kernel.surface_attached && !eof;
        if active_video {
            if self.last_pts_ms == Some(pos_ms) && (pos_ms > 0 || self.pts_unchanged_ms > 0) {
                self.pts_unchanged_ms = self.pts_unchanged_ms.saturating_add(elapsed_ms);
                self.moving_ms = 0;
            } else {
                self.pts_unchanged_ms = 0;
                self.moving_ms = self.moving_ms.saturating_add(elapsed_ms);
                // It was only a slow seek: the decoder plays on
                if self.stall_recoveries == 1 && self.moving_ms >= 5_000 {
                    self.stall_recoveries = 0;
                }
            }
        } else {
            self.pts_unchanged_ms = 0;
        }
        self.last_pts_ms = Some(pos_ms);

        let pts_us = (pos_ms as i64).saturating_mul(1_000);
        let action = frame_pacer::decide_frame_action(
            pts_us,
            pts_us,
            self.pts_unchanged_ms,
            active_video,
        );
        if action == frame_pacer::PACE_STALL_RECOVER {
            let cur_surf_epoch = self.kernel.surface_epoch;
            if self.kernel.is_current_surface_epoch(cur_surf_epoch)
                && self.surface_wid != 0
                && self.stall_recoveries < 3
            {
                // Stuck at the same picture again: restarting did not help, go on to another decoder
                if self.stall_recoveries == 0 && self.last_stall_ms.is_some_and(|p| p.abs_diff(pos_ms) <= 2_000) {
                    self.stall_recoveries = 1;
                }
                self.last_stall_ms = Some(pos_ms);
                self.stall_recoveries = self.stall_recoveries.saturating_add(1);
                self.pts_unchanged_ms = 0;
                // Keep `vo=gpu` bound to the active ANativeWindow (never detach `vo=null` mid-play).
                // First only restart on a keyframe: a long seek in 4K looks the same as a stuck decoder.
                // Then other decoders, never without end. Software cannot keep up with more than 1080p.
                let video_h = self.backend.get_property_i64("video-params/h").unwrap_or(0);
                let video_w = self.backend.get_property_i64("video-params/w").unwrap_or(0);
                match self.stall_recoveries {
                    1 => {}
                    3 if video_h.min(video_w) <= 1080 => {
                        let _ = self.backend.set_property_string("hwdec", "no");
                    }
                    _ => {
                        let _ = self.backend.set_property_string("hwdec", "mediacodec-copy");
                    }
                }
                // A new decoder can only start on a keyframe; fed mid-group it rejects every packet.
                // Stay there: decoding on to the exact spot is what a slow decoder just failed at.
                let secs = format!("{:.3}", pos_ms as f64 / 1000.0);
                let _ = self.backend.command(&["seek", &secs, "absolute+keyframes"]);
            }
        }
        action
    }

    pub fn snapshot(&mut self) -> MpvStateSnapshot {
        if let Some(err) = self.backend.drain_events() {
            self.last_error = Some(err);
            self.is_playing = false;
            self.kernel = self.kernel.transition(
                player_fsm::EVENT_ON_ERROR,
                false,
                self.kernel.session_epoch,
            );
        }
        let pos_sec = self
            .backend
            .get_property_f64("time-pos")
            .filter(|v| v.is_finite() && *v >= 0.0)
            .unwrap_or(0.0);
        let dur_sec = self
            .backend
            .get_property_f64("duration")
            .filter(|v| v.is_finite() && *v >= 0.0)
            .unwrap_or(0.0);
        let paused = self.backend.get_property_flag("pause").unwrap_or(!self.is_playing);
        let eof = self.backend.get_property_flag("eof-reached").unwrap_or(false);
        let video_w = self.backend.get_property_i64("video-params/w").unwrap_or(0).max(0);
        let video_h = self.backend.get_property_i64("video-params/h").unwrap_or(0).max(0);
        let video_rotate = self.backend.get_property_i64("video-params/rotate").unwrap_or(0);
        let sample_rate = self
            .backend
            .get_property_i64("audio-params/samplerate")
            .unwrap_or(48000)
            .max(0);
        let channels = self
            .backend
            .get_property_i64("audio-params/channel-count")
            .unwrap_or(2)
            .max(0);
        let video_codec = self.backend.get_property_string("video-codec").unwrap_or_default();
        let audio_codec = self
            .backend
            .get_property_string("audio-codec-name")
            .unwrap_or_default();
        let hwdec = self
            .backend
            .get_property_string("hwdec-current")
            .unwrap_or_default();
        let vo_current = self
            .backend
            .get_property_string("current-vo")
            .unwrap_or_else(|| self.vo_current.clone());
        let has_video = (video_w > 0 && video_h > 0) || !video_codec.is_empty();
        let position_ms = (pos_sec * 1000.0).round() as u64;

        self.is_playing = self.is_loaded && !paused && !eof && self.last_error.is_none();

        let now = Instant::now();
        let elapsed_ms = self
            .last_poll_instant
            .map(|prev| now.saturating_duration_since(prev).as_millis() as u64)
            .unwrap_or(0);
        self.last_poll_instant = Some(now);
        let paused_for_cache = self.backend.get_property_flag("paused-for-cache").unwrap_or(false);
        let seeking = self.backend.get_property_flag("seeking").unwrap_or(false);
        let cache_sec = self
            .backend
            .get_property_f64("demuxer-cache-duration")
            .filter(|v| v.is_finite() && *v >= 0.0)
            .unwrap_or(0.0);
        // After a seek the picture stands still until data arrives. That is the network, not the
        // decoder, so the watchdog must not swap decoders for it.
        let waiting_for_data = paused_for_cache || (seeking && cache_sec < 2.0);
        // An exact seek also decodes everything since the keyframe, seconds of work in 4K. Swapping
        // then ends in software decoding at a few frames a second, so a seek gets three times as long.
        let elapsed_ms = if seeking { elapsed_ms / 3 } else { elapsed_ms };
        let _ = self.check_pts_stall(
            position_ms,
            has_video,
            self.is_playing && !waiting_for_data,
            eof,
            elapsed_ms,
        );

        MpvStateSnapshot {
            is_initialized: self.is_initialized,
            is_loaded: self.is_loaded,
            is_playing: self.is_playing,
            eof_reached: eof,
            position_ms,
            duration_ms: (dur_sec * 1000.0).round() as u64,
            speed: self.speed,
            volume: self.volume,
            loop_start_ms: self.loop_start_ms,
            loop_end_ms: self.loop_end_ms,
            is_ab_loop_enabled: self.is_ab_loop_enabled,
            aspect_mode: self.aspect_mode.as_code().to_string(),
            video_width: video_w,
            video_height: video_h,
            sample_rate_hz: sample_rate,
            channels,
            video_codec,
            audio_codec,
            hwdec_current: hwdec,
            vo_current,
            video_rotate,
            has_video,
            session_epoch: self.kernel.session_epoch,
            surface_epoch: self.kernel.surface_epoch,
            kernel_phase: self.kernel.phase,
            stall_recoveries: self.stall_recoveries,
            seeking,
            buffering: paused_for_cache,
            cache_ms: (cache_sec * 1000.0).round() as u64,
            current_url: self.current_url.clone(),
            audio_url: self.audio_url.clone(),
            queue_len: self.queue.len(),
            queue_index: self.queue_index,
            last_error: self.last_error.clone(),
        }
    }

    pub fn destroy(&mut self) {
        let _ = self.attach_surface_wid(0);
        self.backend.terminate();
        self.kernel = self
            .kernel
            .transition(player_fsm::EVENT_RESET, false, 0);
        self.is_initialized = false;
        self.is_loaded = false;
        self.is_playing = false;
    }

    #[cfg(test)]
    pub fn backend(&self) -> &B {
        &self.backend
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[derive(Default)]
    struct MockMpvBackend {
        options: HashMap<String, String>,
        props_str: HashMap<String, String>,
        props_i64: HashMap<String, i64>,
        props_f64: HashMap<String, f64>,
        props_flag: HashMap<String, bool>,
        prop_history: Vec<(String, String)>,
        commands: Vec<Vec<String>>,
        initialized: bool,
        terminated: bool,
        pending_error: Option<String>,
    }

    impl MpvBackend for MockMpvBackend {
        fn set_option_string(&mut self, name: &str, value: &str) -> Result<(), MpvError> {
            self.options.insert(name.to_string(), value.to_string());
            Ok(())
        }
        fn set_option_i64(&mut self, name: &str, value: i64) -> Result<(), MpvError> {
            self.props_i64.insert(name.to_string(), value);
            Ok(())
        }
        fn set_property_string(&mut self, name: &str, value: &str) -> Result<(), MpvError> {
            self.props_str.insert(name.to_string(), value.to_string());
            self.prop_history.push((name.to_string(), value.to_string()));
            Ok(())
        }
        fn set_property_i64(&mut self, name: &str, value: i64) -> Result<(), MpvError> {
            self.props_i64.insert(name.to_string(), value);
            self.prop_history.push((name.to_string(), value.to_string()));
            Ok(())
        }
        fn set_property_f64(&mut self, name: &str, value: f64) -> Result<(), MpvError> {
            self.props_f64.insert(name.to_string(), value);
            Ok(())
        }
        fn set_property_flag(&mut self, name: &str, value: bool) -> Result<(), MpvError> {
            self.props_flag.insert(name.to_string(), value);
            Ok(())
        }
        fn get_property_i64(&self, name: &str) -> Option<i64> {
            self.props_i64.get(name).copied()
        }
        fn get_property_f64(&self, name: &str) -> Option<f64> {
            self.props_f64.get(name).copied()
        }
        fn get_property_flag(&self, name: &str) -> Option<bool> {
            self.props_flag.get(name).copied()
        }
        fn get_property_string(&self, name: &str) -> Option<String> {
            self.props_str.get(name).cloned()
        }
        fn command(&mut self, args: &[&str]) -> Result<(), MpvError> {
            self.commands
                .push(args.iter().map(|s| s.to_string()).collect());
            Ok(())
        }
        fn initialize(&mut self) -> Result<(), MpvError> {
            self.initialized = true;
            Ok(())
        }
        fn terminate(&mut self) {
            self.terminated = true;
        }
        fn drain_events(&mut self) -> Option<String> {
            self.pending_error.take()
        }
    }

    #[test]
    fn initializes_with_android_mediacodec_and_audiotrack_defaults() {
        let ctrl = RustMpvController::new(MockMpvBackend::default()).unwrap();
        let b = ctrl.backend();
        assert!(b.initialized);
        assert_eq!(b.options.get("gpu-context").map(String::as_str), Some("android"));
        assert_eq!(
            b.options.get("hwdec").map(String::as_str),
            Some("mediacodec,mediacodec-copy")
        );
        assert_eq!(b.options.get("stream-lavf-o").map(String::as_str), Some("short_seek_size=262144"));
        assert_eq!(b.options.get("tls-verify").map(String::as_str), Some("yes"));
        assert_eq!(b.options.get("ao").map(String::as_str), Some("aaudio,audiotrack,opensles"));
        assert_eq!(b.options.get("video-sync").map(String::as_str), Some("audio"));
        assert_eq!(b.options.get("ytdl").map(String::as_str), Some("no"));
        assert_eq!(b.options.get("vo").map(String::as_str), Some("null"));
        assert_eq!(b.options.get("cache-secs").map(String::as_str), Some("50"));
        assert_eq!(b.options.get("demuxer-max-bytes").map(String::as_str), Some("96MiB"));
        assert_eq!(b.options.get("demuxer-max-back-bytes").map(String::as_str), Some("64MiB"));
    }

    #[test]
    fn snapshot_marks_error_and_stops_playing_on_end_file_error() {
        let mut mock = MockMpvBackend::default();
        mock.props_flag.insert("pause".to_string(), false);
        mock.props_flag.insert("eof-reached".to_string(), false);

        let mut ctrl = RustMpvController::new(mock).unwrap();
        ctrl.attach_surface_wid(0x7f333333).unwrap();
        ctrl.load_stream(StreamLoadRequest {
            media_url: "https://rr1.googlevideo.com/videoplayback".to_string(),
            audio_url: None,
            headers: HashMap::new(),
            title: "YT Error".to_string(),
        })
        .unwrap();
        assert!(ctrl.is_playing);

        // Inject END_FILE(ERROR) after loadfile, matching async libmpv delivery.
        ctrl.backend.pending_error = Some("mpv load failed (-13): loading failed".to_string());

        let snap = ctrl.snapshot();
        assert!(!snap.is_playing);
        assert_eq!(snap.kernel_phase, player_fsm::PHASE_ERROR);
        assert_eq!(
            snap.last_error.as_deref(),
            Some("mpv load failed (-13): loading failed")
        );

        // Subsequent poll without new error must stay stopped until reloaded/played.
        let snap2 = ctrl.snapshot();
        assert!(!snap2.is_playing);
        assert_eq!(
            snap2.last_error.as_deref(),
            Some("mpv load failed (-13): loading failed")
        );
    }

    #[test]
    fn load_stream_drains_stale_end_file_error_from_previous_stream() {
        let mut mock = MockMpvBackend::default();
        mock.props_flag.insert("pause".to_string(), false);
        mock.props_flag.insert("eof-reached".to_string(), false);
        mock.pending_error = Some("mpv load failed (-13): stale error".to_string());

        let mut ctrl = RustMpvController::new(mock).unwrap();
        ctrl.attach_surface_wid(0x7f444444).unwrap();
        ctrl.load_stream(StreamLoadRequest {
            media_url: "https://rr2.googlevideo.com/videoplayback".to_string(),
            audio_url: None,
            headers: HashMap::new(),
            title: "YT Retry".to_string(),
        })
        .unwrap();

        let snap = ctrl.snapshot();
        assert!(snap.is_playing);
        assert_eq!(snap.last_error, None);
    }

    #[test]
    fn attach_and_detach_surface_switches_wid_and_vo() {
        let mut ctrl = RustMpvController::new(MockMpvBackend::default()).unwrap();
        ctrl.attach_surface_wid(0x7f123456).unwrap();
        let epoch_attached = ctrl.kernel.surface_epoch;
        assert!(epoch_attached > 0);
        assert_eq!(ctrl.backend().props_i64.get("wid"), Some(&0x7f123456));
        assert_eq!(
            ctrl.backend().props_str.get("vo").map(String::as_str),
            Some("gpu")
        );

        // Load a stream while surface is attached -> enters PLAYING immediately
        ctrl.load_stream(StreamLoadRequest {
            media_url: "/sdcard/demo.mp4".to_string(),
            audio_url: None,
            headers: HashMap::new(),
            title: "Demo".to_string(),
        })
        .unwrap();
        assert_eq!(ctrl.kernel.phase, player_fsm::PHASE_PLAYING);
        assert!(ctrl.is_playing);

        // Re-attaching a new surface must reset vo=null BEFORE switching wid
        let history_before = ctrl.backend().prop_history.len();
        ctrl.attach_surface_wid(0x7f999999).unwrap();
        let reattach_seq = &ctrl.backend().prop_history[history_before..];
        assert_eq!(reattach_seq[0], ("vo".to_string(), "null".to_string()));
        assert_eq!(reattach_seq[1], ("wid".to_string(), 0x7f999999i64.to_string()));
        assert_eq!(
            ctrl.backend().props_str.get("vo").map(String::as_str),
            Some("gpu")
        );

        ctrl.set_surface_size(1920, 1080).unwrap();
        assert_eq!(
            ctrl.backend().props_str.get("android-surface-size").map(String::as_str),
            Some("1920x1080")
        );
        assert!(ctrl.set_surface_size(0, 1080).is_err());

        // Detaching synchronously sets vo=null, wid=0, bumps surface_epoch, and pauses video
        ctrl.attach_surface_wid(0).unwrap();
        assert_eq!(ctrl.backend().props_i64.get("wid"), Some(&0));
        assert_eq!(ctrl.backend().props_str.get("vo").map(String::as_str), Some("null"));
        assert_eq!(ctrl.backend().props_flag.get("pause"), Some(&true));
        assert!(ctrl.kernel.surface_epoch > epoch_attached);
        assert_eq!(ctrl.kernel.phase, player_fsm::PHASE_PAUSED);
        assert!(ctrl.kernel.pending_play);

        // Re-attaching resumes automatically because pending_play was preserved
        ctrl.attach_surface_wid(0x7faaaaaa).unwrap();
        assert_eq!(ctrl.kernel.phase, player_fsm::PHASE_PLAYING);
        assert_eq!(ctrl.backend().props_flag.get("pause"), Some(&false));
    }

    #[test]
    fn a_video_that_ended_gets_its_last_picture_back_on_a_new_screen() {
        let mut ctrl = RustMpvController::new(MockMpvBackend::default()).unwrap();
        ctrl.attach_surface_wid(0x7f111111).unwrap();
        let seeks = |c: &RustMpvController<MockMpvBackend>| c.backend().commands.iter().filter(|c| c[0] == "seek").count();
        ctrl.attach_surface_wid(0).unwrap();
        ctrl.attach_surface_wid(0x7f222222).unwrap();
        assert_eq!(seeks(&ctrl), 0, "a video that has not ended is left where it is");

        ctrl.backend.props_flag.insert("eof-reached".to_string(), true);
        ctrl.attach_surface_wid(0).unwrap();
        ctrl.attach_surface_wid(0x7f333333).unwrap();
        assert_eq!(seeks(&ctrl), 1);
        assert_eq!(ctrl.backend().props_flag.get("pause"), Some(&true), "it waits on that picture");
    }

    #[test]
    fn going_unseen_leaves_the_sound_alone_and_coming_back_lines_the_picture_up() {
        let mut mock = MockMpvBackend::default();
        mock.props_str.insert("audio-codec-name".to_string(), "aac".to_string());
        let mut ctrl = RustMpvController::new(mock).unwrap();
        ctrl.attach_surface_wid(0x7f123456).unwrap();
        ctrl.load_stream(StreamLoadRequest {
            media_url: "/sdcard/demo.mp4".to_string(),
            audio_url: None,
            headers: HashMap::new(),
            title: "Demo".to_string(),
        })
        .unwrap();
        let seeks = |c: &RustMpvController<MockMpvBackend>| c.backend().commands.iter().filter(|c| c[0] == "seek").count();
        let before = seeks(&ctrl);

        ctrl.set_background_audio(true);
        ctrl.attach_surface_wid(0x7f000016).unwrap();
        assert!(ctrl.is_playing);
        assert_eq!(seeks(&ctrl), before);

        ctrl.set_background_audio(false);
        ctrl.attach_surface_wid(0x7f999999).unwrap();
        assert_eq!(seeks(&ctrl), before + 1);

        // To fullscreen
        ctrl.attach_surface_wid(0x7f888888).unwrap();
        assert_eq!(seeks(&ctrl), before + 1);
    }

    #[test]
    fn off_screen_the_sound_goes_on_and_the_picture_track_is_off() {
        let demo = || StreamLoadRequest {
            media_url: "/sdcard/demo.mp4".to_string(),
            audio_url: None,
            headers: HashMap::new(),
            title: "Demo".to_string(),
        };
        let vid = |c: &RustMpvController<MockMpvBackend>| c.backend().props_str.get("vid").cloned().unwrap_or_default();
        let mut mock = MockMpvBackend::default();
        mock.props_str.insert("audio-codec-name".to_string(), "aac".to_string());
        let mut ctrl = RustMpvController::new(mock).unwrap();
        ctrl.attach_surface_wid(0x7f123456).unwrap();
        ctrl.load_stream(demo()).unwrap();

        ctrl.set_background_audio(true);
        ctrl.attach_surface_wid(0).unwrap();
        assert_eq!(ctrl.backend().props_flag.get("pause"), Some(&false));
        assert!(ctrl.is_playing);
        assert_eq!(vid(&ctrl), "no");

        // The next stream opened meanwhile plays as sound too
        ctrl.load_stream(demo()).unwrap();
        assert_eq!(ctrl.backend().props_flag.get("pause"), Some(&false));
        assert_eq!(vid(&ctrl), "no");

        // Paused from the notification: coming back shows the picture and stays paused
        ctrl.pause().unwrap();
        ctrl.set_background_audio(false);
        ctrl.attach_surface_wid(0x7f999999).unwrap();
        assert_eq!(vid(&ctrl), "1");
        assert_eq!(ctrl.backend().props_flag.get("pause"), Some(&true));
    }

    #[test]
    fn loads_dash_stream_with_headers_and_dual_audio_sync() {
        let mut ctrl = RustMpvController::new(MockMpvBackend::default()).unwrap();
        let mut headers = HashMap::new();
        headers.insert("User-Agent".to_string(), "FerroDL/2.0".to_string());
        headers.insert("Referer".to_string(), "https://www.youtube.com/".to_string());
        headers.insert("Cookie".to_string(), "a=1, b=2".to_string());

        ctrl.load_stream(StreamLoadRequest {
            media_url: "https://cdn.example.com/video_av1_4k.webm".to_string(),
            audio_url: Some("https://cdn.example.com/audio_opus.webm".to_string()),
            headers,
            title: "4K AV1 Demo".to_string(),
        })
        .unwrap();

        let b = ctrl.backend();
        assert_eq!(b.props_str.get("user-agent").map(String::as_str), Some("FerroDL/2.0"));
        assert_eq!(b.props_str.get("referrer").map(String::as_str), Some("https://www.youtube.com/"));
        assert!(b.commands.contains(&vec![
            "change-list".to_string(),
            "http-header-fields".to_string(),
            "append".to_string(),
            "Cookie: a=1, b=2".to_string(),
        ]));
        assert!(b.commands.contains(&vec![
            "change-list".to_string(),
            "audio-files".to_string(),
            "append".to_string(),
            "https://cdn.example.com/audio_opus.webm".to_string(),
        ]));
        assert_eq!(b.props_flag.get("mute"), Some(&false));
        assert_eq!(b.props_str.get("aid").map(String::as_str), Some("auto"));
        assert_eq!(
            b.commands.last(),
            Some(&vec![
                "loadfile".to_string(),
                "https://cdn.example.com/video_av1_4k.webm".to_string(),
                "replace".to_string()
            ])
        );

        // Loading a second stream with no headers must reset stale referrer and user-agent
        ctrl.load_stream(StreamLoadRequest {
            media_url: "/sdcard/local.mkv".to_string(),
            audio_url: None,
            headers: HashMap::new(),
            title: "Local".to_string(),
        })
        .unwrap();
        assert_eq!(ctrl.backend().props_str.get("referrer").map(String::as_str), Some(""));
        assert_eq!(ctrl.backend().props_str.get("user-agent").map(String::as_str), Some("libmpv"));
    }

    #[test]
    fn rejects_empty_media_url() {
        let mut ctrl = RustMpvController::new(MockMpvBackend::default()).unwrap();
        let res = ctrl.load_stream(StreamLoadRequest {
            media_url: "   ".to_string(),
            audio_url: None,
            headers: HashMap::new(),
            title: String::new(),
        });
        assert!(res.is_err());
    }

    #[test]
    fn clamps_speed_volume_and_validates_ab_loop() {
        let mut ctrl = RustMpvController::new(MockMpvBackend::default()).unwrap();
        ctrl.set_speed(10.0).unwrap();
        assert_eq!(ctrl.backend().props_f64.get("speed"), Some(&4.0));
        ctrl.set_speed(0.1).unwrap();
        assert_eq!(ctrl.backend().props_f64.get("speed"), Some(&0.25));

        ctrl.set_volume(25.0).unwrap();
        assert_eq!(ctrl.backend().props_f64.get("volume"), Some(&25.0));
        ctrl.set_volume(200.0).unwrap();
        assert_eq!(ctrl.backend().props_f64.get("volume"), Some(&100.0));

        // Invalid inverted A-B loop rejected
        assert!(ctrl.set_ab_loop(Some(10_000), Some(5_000), true).is_err());

        // Valid A-B loop applied
        ctrl.set_ab_loop(Some(5_500), Some(18_250), true).unwrap();
        assert_eq!(ctrl.backend().props_str.get("ab-loop-a").map(String::as_str), Some("5.500"));
        assert_eq!(ctrl.backend().props_str.get("ab-loop-b").map(String::as_str), Some("18.250"));

        // Disable A-B loop clears mpv properties
        ctrl.set_ab_loop(Some(5_500), Some(18_250), false).unwrap();
        assert_eq!(ctrl.backend().props_str.get("ab-loop-a").map(String::as_str), Some("no"));
        assert_eq!(ctrl.backend().props_str.get("ab-loop-b").map(String::as_str), Some("no"));
    }

    #[test]
    fn switches_aspect_modes_and_navigates_queue() {
        let mut ctrl = RustMpvController::new(MockMpvBackend::default()).unwrap();
        ctrl.set_aspect_mode(AspectMode::Fill).unwrap();
        assert_eq!(ctrl.backend().props_f64.get("panscan"), Some(&1.0));
        assert_eq!(ctrl.backend().props_f64.get("video-zoom"), Some(&0.0));
        ctrl.set_aspect_mode(AspectMode::Zoom).unwrap();
        assert_eq!(ctrl.backend().props_f64.get("panscan"), Some(&0.0));
        assert_eq!(ctrl.backend().props_f64.get("video-zoom"), Some(&0.25));
        ctrl.set_aspect_mode(AspectMode::Force16x9).unwrap();
        assert_eq!(ctrl.backend().props_f64.get("video-zoom"), Some(&0.0));
        assert_eq!(
            ctrl.backend().props_str.get("video-aspect-override").map(String::as_str),
            Some("16:9")
        );

        let queue = vec![
            MpvQueueItem {
                url: "/sdcard/a.mkv".to_string(),
                audio_url: None,
                headers: HashMap::new(),
                title: "A".to_string(),
            },
            MpvQueueItem {
                url: "/sdcard/b.mp4".to_string(),
                audio_url: None,
                headers: HashMap::new(),
                title: "B".to_string(),
            },
        ];
        ctrl.set_queue(queue, 0).unwrap();
        assert!(!ctrl.prev_in_queue().unwrap());
        assert!(ctrl.next_in_queue().unwrap());
        assert!(!ctrl.next_in_queue().unwrap());
        assert!(ctrl.prev_in_queue().unwrap());
    }

    #[test]
    fn snapshot_merges_live_mpv_telemetry() {
        let mut mock = MockMpvBackend::default();
        mock.props_f64.insert("time-pos".to_string(), 42.5);
        mock.props_f64.insert("duration".to_string(), 180.0);
        mock.props_flag.insert("pause".to_string(), false);
        mock.props_flag.insert("eof-reached".to_string(), false);
        mock.props_i64.insert("video-params/w".to_string(), 3840);
        mock.props_i64.insert("video-params/h".to_string(), 2160);
        mock.props_i64.insert("audio-params/samplerate".to_string(), 48000);
        mock.props_i64.insert("audio-params/channel-count".to_string(), 6);
        mock.props_str.insert("video-codec".to_string(), "hevc".to_string());
        mock.props_str.insert("audio-codec-name".to_string(), "opus".to_string());
        mock.props_str.insert("hwdec-current".to_string(), "mediacodec-copy".to_string());

        let mut ctrl = RustMpvController::new(mock).unwrap();
        ctrl.attach_surface_wid(0x7f111111).unwrap();
        ctrl.load_stream(StreamLoadRequest {
            media_url: "/sdcard/movie.mkv".to_string(),
            audio_url: None,
            headers: HashMap::new(),
            title: "Movie".to_string(),
        })
        .unwrap();

        let snap = ctrl.snapshot();
        assert!(snap.is_loaded);
        assert!(snap.is_playing);
        assert!(snap.has_video);
        assert_eq!(snap.position_ms, 42_500);
        assert_eq!(snap.duration_ms, 180_000);
        assert_eq!(snap.video_width, 3840);
        assert_eq!(snap.video_height, 2160);
        assert_eq!(snap.video_codec, "hevc");
        assert_eq!(snap.audio_codec, "opus");
        assert_eq!(snap.hwdec_current, "mediacodec-copy");
        assert!(snap.session_epoch > 0);
        assert!(snap.surface_epoch > 0);
    }

    #[test]
    fn snapshot_sanitizes_non_finite_duration_and_position() {
        let mut mock = MockMpvBackend::default();
        mock.props_f64.insert("time-pos".to_string(), f64::NAN);
        mock.props_f64.insert("duration".to_string(), f64::INFINITY);
        let mut ctrl = RustMpvController::new(mock).unwrap();
        let snap = ctrl.snapshot();
        assert_eq!(snap.position_ms, 0);
        assert_eq!(snap.duration_ms, 0);
    }

    #[test]
    fn video_shader_is_set_and_cleared() {
        let mut ctrl = RustMpvController::new(MockMpvBackend::default()).unwrap();
        ctrl.set_video_shader("/data/fx/vivid.glsl").unwrap();
        assert_eq!(ctrl.backend().props_str.get("glsl-shaders").map(String::as_str), Some("/data/fx/vivid.glsl"));
        ctrl.set_video_shader("").unwrap();
        assert_eq!(ctrl.backend().props_str.get("glsl-shaders").map(String::as_str), Some(""));
    }

    #[test]
    fn slowing_down_brings_a_picture_that_fell_behind_back_to_the_sound() {
        let seeks = |sound: f64, from: f64, to: f64| {
            let mut mock = MockMpvBackend::default();
            mock.props_f64.insert("time-pos".to_string(), 100.0);
            mock.props_f64.insert("audio-pts".to_string(), sound);
            let mut ctrl = RustMpvController::new(mock).unwrap();
            ctrl.set_speed(from).unwrap();
            ctrl.backend.commands.clear();
            ctrl.set_speed(to).unwrap();
            ctrl.backend.commands.clone()
        };
        assert_eq!(seeks(160.0, 3.0, 1.25), vec![vec!["seek", "160.000", "absolute+keyframes"]]);
        assert!(seeks(100.3, 3.0, 1.25).is_empty());
        assert!(seeks(160.0, 1.25, 3.0).is_empty());
    }

    #[test]
    fn stall_watchdog_leaves_the_decoder_alone_while_a_seek_waits_for_data() {
        let run = |cache_sec: f64, polls: u32| {
            let mut mock = MockMpvBackend::default();
            mock.props_f64.insert("time-pos".to_string(), 9597.8);
            mock.props_f64.insert("duration".to_string(), 11966.6);
            mock.props_f64.insert("demuxer-cache-duration".to_string(), cache_sec);
            mock.props_flag.insert("pause".to_string(), false);
            mock.props_flag.insert("seeking".to_string(), true);
            mock.props_i64.insert("video-params/w".to_string(), 1280);
            mock.props_i64.insert("video-params/h".to_string(), 720);
            let mut ctrl = RustMpvController::new(mock).unwrap();
            ctrl.attach_surface_wid(0x7f222222).unwrap();
            ctrl.load_stream(StreamLoadRequest {
                media_url: "https://cdn.example.com/v".to_string(),
                audio_url: None,
                headers: HashMap::new(),
                title: "V".to_string(),
            })
            .unwrap();
            ctrl.backend.props_flag.insert("pause".to_string(), false);
            ctrl.backend.commands.clear();
            for _ in 0..polls {
                ctrl.last_poll_instant = Instant::now().checked_sub(std::time::Duration::from_secs(3));
                ctrl.snapshot();
            }
            (ctrl.stall_recoveries, ctrl.backend.commands.iter().any(|c| c[0] == "seek" && c[2] == "absolute+keyframes"))
        };
        assert_eq!(run(0.0, 9), (0, false));
        // An exact seek decodes from the keyframe on, which takes a 4K60 picture many seconds
        assert_eq!(run(20.0, 4), (0, false));
        // Data is there and still nothing moves: the decoder is stuck, restart it on a keyframe
        let (recoveries, reseeked) = run(20.0, 9);
        assert!(recoveries >= 1 && reseeked);
    }

    #[test]
    fn pts_stall_watchdog_triggers_epoch_gated_recovery_after_timeout() {
        let mut ctrl = RustMpvController::new(MockMpvBackend::default()).unwrap();
        ctrl.attach_surface_wid(0x7f222222).unwrap();
        ctrl.load_stream(StreamLoadRequest {
            media_url: "https://cdn.example.com/live.m3u8".to_string(),
            audio_url: None,
            headers: HashMap::new(),
            title: "Live".to_string(),
        })
        .unwrap();

        // First observation seeds last_pts_ms without tripping recovery
        let a0 = ctrl.check_pts_stall(1_000, true, true, false, 500);
        assert_eq!(a0, frame_pacer::PACE_PRESENT);
        assert_eq!(ctrl.stall_recoveries, 0);

        // Stalled below timeout -> still PACE_PRESENT
        let a1 = ctrl.check_pts_stall(1_000, true, true, false, 2_000);
        assert_eq!(a1, frame_pacer::PACE_PRESENT);
        assert_eq!(ctrl.stall_recoveries, 0);

        // Reaching 4000ms unchanged PTS: restart on a keyframe, same decoder (never detaches vo)
        let hwdec = |c: &RustMpvController<MockMpvBackend>| c.backend().props_str.get("hwdec").cloned();
        assert_eq!(ctrl.check_pts_stall(1_000, true, true, false, 2_000), frame_pacer::PACE_STALL_RECOVER);
        assert_eq!((ctrl.stall_recoveries, hwdec(&ctrl)), (1, None));
        assert_eq!(ctrl.backend().props_str.get("vo").map(String::as_str), Some("gpu"));

        // Playing on for a while proves the decoder: the next slow seek starts over
        ctrl.check_pts_stall(2_000, true, true, false, 3_000);
        ctrl.check_pts_stall(3_000, true, true, false, 3_000);
        assert_eq!(ctrl.stall_recoveries, 0);

        // Stuck at that same picture again: copy at once, then software, then no more
        ctrl.check_pts_stall(1_000, true, true, false, 500);
        ctrl.check_pts_stall(1_000, true, true, false, 4_000);
        assert_eq!((ctrl.stall_recoveries, hwdec(&ctrl).as_deref()), (2, Some("mediacodec-copy")));
        for _ in 0..2 {
            ctrl.check_pts_stall(1_000, true, true, false, 4_000);
        }
        assert_eq!((ctrl.stall_recoveries, hwdec(&ctrl).as_deref()), (3, Some("no")));

        // The next video starts with the fast decoder again
        ctrl.load_stream(StreamLoadRequest {
            media_url: "https://cdn.example.com/next.m3u8".to_string(),
            audio_url: None,
            headers: HashMap::new(),
            title: "Next".to_string(),
        })
        .unwrap();
        assert_eq!((ctrl.stall_recoveries, hwdec(&ctrl).as_deref()), (0, Some(HWDEC)));
    }

    #[test]
    fn a_stuck_4k_picture_never_falls_to_software() {
        let mut mock = MockMpvBackend::default();
        mock.props_i64.insert("video-params/w".to_string(), 3840);
        mock.props_i64.insert("video-params/h".to_string(), 2160);
        let mut ctrl = RustMpvController::new(mock).unwrap();
        ctrl.attach_surface_wid(0x7f222222).unwrap();
        for _ in 0..6 {
            ctrl.check_pts_stall(1_000, true, true, false, 4_000);
        }
        assert_eq!(ctrl.stall_recoveries, 3);
        assert_eq!(ctrl.backend().props_str.get("hwdec").map(String::as_str), Some("mediacodec-copy"));
    }

    #[test]
    fn preserves_speed_across_load_stream_and_applies_aspect_directly() {
        let mut ctrl = RustMpvController::new(MockMpvBackend::default()).unwrap();
        ctrl.set_speed(2.4).unwrap();
        ctrl.set_aspect_mode(AspectMode::Fill).unwrap();
        assert_eq!(ctrl.backend().props_f64.get("panscan"), Some(&1.0));

        // Loading a new stream preserves the user's playback speed
        ctrl.load_stream(StreamLoadRequest {
            media_url: "https://cdn.example.com/v720.mp4".to_string(),
            audio_url: None,
            headers: HashMap::new(),
            title: "720p".to_string(),
        })
        .unwrap();
        assert_eq!(ctrl.backend().props_f64.get("speed"), Some(&2.4));
        assert_eq!(ctrl.snapshot().speed, 2.4);

        // Aspect mode delegates cleanly to compute_sar_fit_viewport for Fill mode
        let fill = ctrl.compute_viewport(1080, 2400, 1920, 1080, 1, 1, 0);
        assert_eq!(fill.bottom - fill.top, 2400);
        assert_eq!(fill.right - fill.left, 4266);
    }

    #[test]
    fn strips_hop_by_hop_and_accept_encoding_headers_for_youtube_streams() {
        let mut ctrl = RustMpvController::new(MockMpvBackend::default()).unwrap();
        let mut headers = HashMap::new();
        headers.insert("User-Agent".to_string(), "Mozilla/5.0".to_string());
        headers.insert("Referer".to_string(), "https://www.youtube.com/".to_string());
        headers.insert("Accept-Encoding".to_string(), "gzip, deflate".to_string());
        headers.insert("Connection".to_string(), "keep-alive".to_string());
        headers.insert("Host".to_string(), "rr4.googlevideo.com".to_string());
        headers.insert("Accept-Language".to_string(), "en-US,en;q=0.9".to_string());
        ctrl.load_stream(StreamLoadRequest {
            media_url: "https://rr4.googlevideo.com/videoplayback".to_string(),
            audio_url: None,
            headers,
            title: "YT".to_string(),
        })
        .unwrap();

        assert_eq!(
            ctrl.backend().props_str.get("user-agent").map(String::as_str),
            Some("Mozilla/5.0")
        );
        assert_eq!(
            ctrl.backend().props_str.get("referrer").map(String::as_str),
            Some("https://www.youtube.com/")
        );
        let appended: Vec<String> = ctrl
            .backend()
            .commands
            .iter()
            .filter(|c| c.len() == 4 && c[0] == "change-list" && c[1] == "http-header-fields" && c[2] == "append")
            .map(|c| c[3].clone())
            .collect();
        assert_eq!(appended, vec!["Accept-Language: en-US,en;q=0.9".to_string()]);
    }

    #[test]
    fn normalizes_and_applies_video_rotate_and_resets_on_load_stream() {
        let mut ctrl = RustMpvController::new(MockMpvBackend::default()).unwrap();
        ctrl.set_video_rotate(90).unwrap();
        assert_eq!(ctrl.backend().props_i64.get("video-rotate"), Some(&90));

        ctrl.set_video_rotate(450).unwrap();
        assert_eq!(ctrl.backend().props_i64.get("video-rotate"), Some(&90));

        ctrl.set_video_rotate(-90).unwrap();
        assert_eq!(ctrl.backend().props_i64.get("video-rotate"), Some(&270));

        ctrl.load_stream(StreamLoadRequest {
            media_url: "https://cdn.example.com/next.mp4".to_string(),
            audio_url: None,
            headers: HashMap::new(),
            title: "Next".to_string(),
        })
        .unwrap();
        assert_eq!(
            ctrl.backend().props_str.get("video-rotate").map(String::as_str),
            Some("no")
        );
    }
}
