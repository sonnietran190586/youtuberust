use crate::audio_tap;
use crate::cutter::{build_cut_args, build_dash_mux_args, plan_cut_range};
use crate::downloader::RustDownloadManager;
use crate::handle_table::HandleSlab;
use crate::mpv_player::{
    is_libmpv_available, register_android_jvm, AspectMode, LibMpvBackend, MpvQueueItem,
    RustMpvController, StreamLoadRequest,
};
use crate::player::{extract_waveform_bars, RustAudioPlayer};
use crate::ytdlp_parser::parse_ytdlp_json;
use crate::ENGINE_VERSION;
use jni::objects::{GlobalRef, JByteArray, JClass, JObject, JString};
use jni::sys::{jboolean, jdouble, jint, jlong, jstring};
use jni::JNIEnv;
use once_cell::sync::Lazy;
use std::collections::HashMap;
use std::ffi::c_void;
use std::sync::atomic::{AtomicI64, Ordering};
use std::sync::Mutex;
use tokio::runtime::Runtime;

struct MpvSlot {
    controller: RustMpvController<LibMpvBackend>,
    surface_ref: Option<GlobalRef>,
}

static RUNTIME: Lazy<Runtime> =
    Lazy::new(|| Runtime::new().expect("Failed to create Tokio runtime"));
static DOWNLOADER: Lazy<RustDownloadManager> = Lazy::new(RustDownloadManager::new);
static PLAYERS: Lazy<Mutex<HashMap<i64, RustAudioPlayer>>> =
    Lazy::new(|| Mutex::new(HashMap::new()));
static MPV_PLAYERS: Lazy<Mutex<HandleSlab<MpvSlot>>> =
    Lazy::new(|| Mutex::new(HandleSlab::new()));
static NEXT_HANDLE: AtomicI64 = AtomicI64::new(1);

fn error_json(message: impl ToString) -> String {
    serde_json::json!({ "error": message.to_string() }).to_string()
}

fn to_jstring(env: &mut JNIEnv, value: &str) -> jstring {
    env.new_string(value)
        .map(|s| s.into_raw())
        .unwrap_or(std::ptr::null_mut())
}

#[no_mangle]
pub extern "system" fn Java_com_example_core_RustNativeBridge_nativeEngineVersion(
    mut env: JNIEnv,
    _class: JClass,
) -> jstring {
    to_jstring(&mut env, ENGINE_VERSION)
}

#[no_mangle]
pub extern "system" fn Java_com_example_core_RustNativeBridge_nativeParseYtDlpJson(
    mut env: JNIEnv,
    _class: JClass,
    raw_json: JString,
) -> jstring {
    let input: String = match env.get_string(&raw_json) {
        Ok(s) => s.into(),
        Err(e) => return to_jstring(&mut env, &error_json(e)),
    };
    match parse_ytdlp_json(&input) {
        Ok(items) => {
            let json = serde_json::to_string(&items).unwrap_or_else(|_| "[]".to_string());
            to_jstring(&mut env, &json)
        }
        Err(e) => to_jstring(&mut env, &error_json(e)),
    }
}

#[no_mangle]
pub extern "system" fn Java_com_example_core_RustNativeBridge_nativePlanCutRange(
    mut env: JNIEnv,
    _class: JClass,
    start_ms: jlong,
    end_ms: jlong,
    total_ms: jlong,
) -> jstring {
    match plan_cut_range(
        start_ms.max(0) as u64,
        end_ms.max(0) as u64,
        total_ms.max(0) as u64,
    ) {
        Ok(plan) => {
            let json = serde_json::to_string(&plan).unwrap_or_else(|_| "{}".to_string());
            to_jstring(&mut env, &json)
        }
        Err(e) => to_jstring(&mut env, &error_json(e)),
    }
}

#[no_mangle]
pub extern "system" fn Java_com_example_core_RustNativeBridge_nativeProbeUrl(
    mut env: JNIEnv,
    _class: JClass,
    url: JString,
) -> jstring {
    let url_str: String = match env.get_string(&url) {
        Ok(s) => s.into(),
        Err(e) => return to_jstring(&mut env, &error_json(e)),
    };
    let result = RUNTIME.block_on(DOWNLOADER.probe_url(&url_str));
    match result {
        Ok(probe) => {
            let json = serde_json::to_string(&probe).unwrap_or_else(|_| "{}".to_string());
            to_jstring(&mut env, &json)
        }
        Err(e) => to_jstring(&mut env, &error_json(e)),
    }
}

fn parse_headers_json(raw: &str) -> HashMap<String, String> {
    if raw.trim().is_empty() {
        return HashMap::new();
    }
    serde_json::from_str::<HashMap<String, String>>(raw).unwrap_or_default()
}

#[no_mangle]
pub extern "system" fn Java_com_example_core_RustNativeBridge_nativeProbeUrlWithHeaders(
    mut env: JNIEnv,
    _class: JClass,
    url: JString,
    headers_json: JString,
) -> jstring {
    let url_str: String = match env.get_string(&url) {
        Ok(s) => s.into(),
        Err(e) => return to_jstring(&mut env, &error_json(e)),
    };
    let headers_str: String = env
        .get_string(&headers_json)
        .map(|s| s.into())
        .unwrap_or_default();
    let headers = parse_headers_json(&headers_str);
    let result = RUNTIME.block_on(DOWNLOADER.probe_url_with_headers(&url_str, &headers));
    match result {
        Ok(probe) => {
            let json = serde_json::to_string(&probe).unwrap_or_else(|_| "{}".to_string());
            to_jstring(&mut env, &json)
        }
        Err(e) => to_jstring(&mut env, &error_json(e)),
    }
}

#[no_mangle]
pub extern "system" fn Java_com_example_core_RustNativeBridge_nativeDownloadSegmented(
    mut env: JNIEnv,
    _class: JClass,
    id: JString,
    url: JString,
    output_path: JString,
    threads: jint,
    speed_limit_kbps: jlong,
    headers_json: JString,
    resume: jboolean,
) -> jstring {
    let id_str: String = match env.get_string(&id) {
        Ok(s) => s.into(),
        Err(e) => return to_jstring(&mut env, &error_json(e)),
    };
    let url_str: String = match env.get_string(&url) {
        Ok(s) => s.into(),
        Err(e) => return to_jstring(&mut env, &error_json(e)),
    };
    let out_str: String = match env.get_string(&output_path) {
        Ok(s) => s.into(),
        Err(e) => return to_jstring(&mut env, &error_json(e)),
    };
    let headers_str: String = env
        .get_string(&headers_json)
        .map(|s| s.into())
        .unwrap_or_default();
    let headers = parse_headers_json(&headers_str);

    let result = RUNTIME.block_on(DOWNLOADER.download_segmented_with_options(
        id_str,
        url_str,
        out_str,
        threads.clamp(1, 8) as u32,
        speed_limit_kbps.max(0) as u64,
        headers,
        resume != 0,
    ));
    match result {
        Ok(snap) => {
            let json = serde_json::to_string(&snap).unwrap_or_else(|_| "{}".to_string());
            to_jstring(&mut env, &json)
        }
        Err(e) => to_jstring(&mut env, &error_json(e)),
    }
}

#[no_mangle]
pub extern "system" fn Java_com_example_core_RustNativeBridge_nativePauseDownload(
    mut env: JNIEnv,
    _class: JClass,
    id: JString,
) {
    if let Ok(id_str) = env.get_string(&id) {
        let id_owned: String = id_str.into();
        RUNTIME.block_on(DOWNLOADER.pause_download(&id_owned));
    }
}

#[no_mangle]
pub extern "system" fn Java_com_example_core_RustNativeBridge_nativeDownloadSnapshot(
    mut env: JNIEnv,
    _class: JClass,
    id: JString,
) -> jstring {
    let id_str: String = match env.get_string(&id) {
        Ok(s) => s.into(),
        Err(_) => return to_jstring(&mut env, "{}"),
    };
    let json = match RUNTIME.block_on(DOWNLOADER.snapshot(&id_str)) {
        Some(snap) => serde_json::to_string(&snap).unwrap_or_else(|_| "{}".to_string()),
        None => "{}".to_string(),
    };
    to_jstring(&mut env, &json)
}

#[no_mangle]
pub extern "system" fn Java_com_example_core_RustNativeBridge_nativeBuildDashMuxArgs(
    mut env: JNIEnv,
    _class: JClass,
    video_path: JString,
    audio_path: JString,
    output_path: JString,
) -> jstring {
    let v: String = match env.get_string(&video_path) {
        Ok(s) => s.into(),
        Err(e) => return to_jstring(&mut env, &error_json(e)),
    };
    let a: String = match env.get_string(&audio_path) {
        Ok(s) => s.into(),
        Err(e) => return to_jstring(&mut env, &error_json(e)),
    };
    let o: String = match env.get_string(&output_path) {
        Ok(s) => s.into(),
        Err(e) => return to_jstring(&mut env, &error_json(e)),
    };
    match build_dash_mux_args(&v, &a, &o) {
        Ok(args) => {
            let json = serde_json::to_string(&args).unwrap_or_else(|_| "[]".to_string());
            to_jstring(&mut env, &json)
        }
        Err(e) => to_jstring(&mut env, &error_json(e)),
    }
}

#[no_mangle]
pub extern "system" fn Java_com_example_core_RustNativeBridge_nativeBuildCutArgs(
    mut env: JNIEnv,
    _class: JClass,
    input_path: JString,
    output_path: JString,
    start_ms: jlong,
    end_ms: jlong,
    total_ms: jlong,
) -> jstring {
    let inp: String = match env.get_string(&input_path) {
        Ok(s) => s.into(),
        Err(e) => return to_jstring(&mut env, &error_json(e)),
    };
    let out: String = match env.get_string(&output_path) {
        Ok(s) => s.into(),
        Err(e) => return to_jstring(&mut env, &error_json(e)),
    };
    match build_cut_args(
        &inp,
        &out,
        start_ms.max(0) as u64,
        end_ms.max(0) as u64,
        total_ms.max(0) as u64,
    ) {
        Ok(args) => {
            let json = serde_json::to_string(&args).unwrap_or_else(|_| "[]".to_string());
            to_jstring(&mut env, &json)
        }
        Err(e) => to_jstring(&mut env, &error_json(e)),
    }
}

#[no_mangle]
pub extern "system" fn Java_com_example_core_RustNativeBridge_nativePlayerOpen(
    mut env: JNIEnv,
    _class: JClass,
    file_path: JString,
) -> jlong {
    let path: String = match env.get_string(&file_path) {
        Ok(s) => s.into(),
        Err(_) => return -1,
    };
    match RustAudioPlayer::open(&path) {
        Ok(mut player) => {
            let telemetry = &player.telemetry;
            player.effects =
                audio_tap::PcmOutput::open(telemetry.sample_rate, usize::from(telemetry.channels));
            let handle = NEXT_HANDLE.fetch_add(1, Ordering::Relaxed);
            if let Ok(mut map) = PLAYERS.lock() {
                map.insert(handle, player);
                handle
            } else {
                -1
            }
        }
        Err(_) => -1,
    }
}

#[no_mangle]
pub extern "system" fn Java_com_example_core_RustNativeBridge_nativePlayerTelemetry(
    mut env: JNIEnv,
    _class: JClass,
    handle: jlong,
) -> jstring {
    let json = if let Ok(map) = PLAYERS.lock() {
        map.get(&handle)
            .and_then(|p| serde_json::to_string(&p.telemetry).ok())
            .unwrap_or_else(|| "{}".to_string())
    } else {
        "{}".to_string()
    };
    to_jstring(&mut env, &json)
}

#[no_mangle]
pub extern "system" fn Java_com_example_core_RustNativeBridge_nativePlayerReadPcm(
    env: JNIEnv,
    _class: JClass,
    handle: jlong,
    dest_array: JByteArray,
) -> jint {
    let len = match env.get_array_length(&dest_array) {
        Ok(l) if l > 0 => l as usize,
        _ => return 0,
    };
    let mut temp = vec![0u8; len];
    let read = if let Ok(mut map) = PLAYERS.lock() {
        map.get_mut(&handle)
            .and_then(|p| p.read_pcm_bytes(&mut temp).ok())
            .unwrap_or(0)
    } else {
        0
    };
    if read > 0 {
        let signed: Vec<i8> = temp[..read].iter().map(|&b| b as i8).collect();
        let _ = env.set_byte_array_region(&dest_array, 0, &signed);
    }
    read as jint
}

#[no_mangle]
pub extern "system" fn Java_com_example_core_RustNativeBridge_nativePlayerSeek(
    _env: JNIEnv,
    _class: JClass,
    handle: jlong,
    position_ms: jlong,
) -> jboolean {
    if let Ok(mut map) = PLAYERS.lock() {
        if let Some(player) = map.get_mut(&handle) {
            return if player.seek_ms(position_ms.max(0) as u64).is_ok() {
                1
            } else {
                0
            };
        }
    }
    0
}

#[no_mangle]
pub extern "system" fn Java_com_example_core_RustNativeBridge_nativePlayerClose(
    _env: JNIEnv,
    _class: JClass,
    handle: jlong,
) {
    if let Ok(mut map) = PLAYERS.lock() {
        map.remove(&handle);
    }
}

#[no_mangle]
pub extern "system" fn Java_com_example_core_RustNativeBridge_nativeExtractWaveform(
    mut env: JNIEnv,
    _class: JClass,
    file_path: JString,
    bars: jint,
) -> jstring {
    let path: String = match env.get_string(&file_path) {
        Ok(s) => s.into(),
        Err(_) => return to_jstring(&mut env, "[]"),
    };
    let samples = extract_waveform_bars(&path, bars.max(16) as usize).unwrap_or_default();
    let json = serde_json::to_string(&samples).unwrap_or_else(|_| "[]".to_string());
    to_jstring(&mut env, &json)
}

#[no_mangle]
pub extern "system" fn Java_com_example_core_RustNativeBridge_nativeMpvIsAvailable(
    _env: JNIEnv,
    _class: JClass,
) -> jboolean {
    if is_libmpv_available() { 1 } else { 0 }
}

#[no_mangle]
pub extern "system" fn Java_com_example_core_RustNativeBridge_nativeMpvCreate(
    env: JNIEnv,
    _class: JClass,
) -> jlong {
    if let Ok(vm) = env.get_java_vm() {
        register_android_jvm(vm.get_java_vm_pointer() as *mut c_void);
    }
    let backend = match LibMpvBackend::new() {
        Ok(b) => b,
        Err(_) => return -1,
    };
    let controller = match RustMpvController::new(backend) {
        Ok(c) => c,
        Err(_) => return -1,
    };
    let mut slab = match MPV_PLAYERS.lock() {
        Ok(s) => s,
        Err(_) => return -1,
    };
    match slab.insert(MpvSlot {
        controller,
        surface_ref: None,
    }) {
        Some(handle) => handle as jlong,
        None => -1,
    }
}

#[no_mangle]
pub extern "system" fn Java_com_example_core_RustNativeBridge_nativeMpvAttachSurface(
    env: JNIEnv,
    _class: JClass,
    handle: jlong,
    surface: JObject,
) -> jboolean {
    if handle <= 0 {
        return 0;
    }
    let mut slab = match MPV_PLAYERS.lock() {
        Ok(m) => m,
        Err(_) => return 0,
    };
    let slot = match slab.get_mut(handle as u64) {
        Some(s) => s,
        None => return 0,
    };

    if surface.is_null() {
        // Detach `vo=null` + `wid=0` + bump `surface_epoch` synchronously BEFORE dropping `GlobalRef`.
        let ok = slot.controller.attach_surface_wid(0).is_ok();
        slot.surface_ref = None;
        return if ok { 1 } else { 0 };
    }

    let global_ref = match env.new_global_ref(surface) {
        Ok(g) => g,
        Err(_) => return 0,
    };
    let wid = global_ref.as_raw() as usize as i64;
    // Keep any previous GlobalRef alive until `attach_surface_wid` has switched `vo=null`
    // and detached the old Surface, preventing a JNI Use-After-Free in libmpv's VO thread.
    let old_surface_ref = slot.surface_ref.replace(global_ref);
    let ok = slot.controller.attach_surface_wid(wid).is_ok();
    drop(old_surface_ref);
    if ok { 1 } else { 0 }
}

#[no_mangle]
pub extern "system" fn Java_com_example_core_RustNativeBridge_nativeMpvSetSurfaceSize(
    _env: JNIEnv,
    _class: JClass,
    handle: jlong,
    width: jint,
    height: jint,
) -> jboolean {
    if handle <= 0 {
        return 0;
    }
    if let Ok(mut slab) = MPV_PLAYERS.lock() {
        if let Some(slot) = slab.get_mut(handle as u64) {
            return if slot.controller.set_surface_size(width, height).is_ok() {
                1
            } else {
                0
            };
        }
    }
    0
}

#[no_mangle]
pub extern "system" fn Java_com_example_core_RustNativeBridge_nativeMpvSetQueue(
    mut env: JNIEnv,
    _class: JClass,
    handle: jlong,
    items_json: JString,
    start_index: jint,
) -> jstring {
    if handle <= 0 {
        return to_jstring(&mut env, &error_json("invalid mpv handle"));
    }
    let raw: String = match env.get_string(&items_json) {
        Ok(s) => s.into(),
        Err(e) => return to_jstring(&mut env, &error_json(e)),
    };
    let items: Vec<MpvQueueItem> = match serde_json::from_str(&raw) {
        Ok(v) => v,
        Err(e) => return to_jstring(&mut env, &error_json(e)),
    };
    let result = if let Ok(mut slab) = MPV_PLAYERS.lock() {
        if let Some(slot) = slab.get_mut(handle as u64) {
            slot.controller.set_queue(items, start_index.max(0) as usize)
        } else {
            return to_jstring(&mut env, &error_json("invalid mpv handle"));
        }
    } else {
        return to_jstring(&mut env, &error_json("mpv lock poisoned"));
    };
    match result {
        Ok(()) => to_jstring(&mut env, r#"{"ok":true}"#),
        Err(e) => to_jstring(&mut env, &error_json(e)),
    }
}

#[no_mangle]
pub extern "system" fn Java_com_example_core_RustNativeBridge_nativeMpvNext(
    _env: JNIEnv,
    _class: JClass,
    handle: jlong,
) -> jboolean {
    if handle <= 0 {
        return 0;
    }
    if let Ok(mut slab) = MPV_PLAYERS.lock() {
        if let Some(slot) = slab.get_mut(handle as u64) {
            return if slot.controller.next_in_queue().unwrap_or(false) {
                1
            } else {
                0
            };
        }
    }
    0
}

#[no_mangle]
pub extern "system" fn Java_com_example_core_RustNativeBridge_nativeMpvPrev(
    _env: JNIEnv,
    _class: JClass,
    handle: jlong,
) -> jboolean {
    if handle <= 0 {
        return 0;
    }
    if let Ok(mut slab) = MPV_PLAYERS.lock() {
        if let Some(slot) = slab.get_mut(handle as u64) {
            return if slot.controller.prev_in_queue().unwrap_or(false) {
                1
            } else {
                0
            };
        }
    }
    0
}

#[no_mangle]
pub extern "system" fn Java_com_example_core_RustNativeBridge_nativeMpvLoadMedia(
    mut env: JNIEnv,
    _class: JClass,
    handle: jlong,
    url: JString,
    audio_url: JString,
    headers_json: JString,
    title: JString,
) -> jstring {
    if handle <= 0 {
        return to_jstring(&mut env, &error_json("invalid mpv handle"));
    }
    let url_str: String = match env.get_string(&url) {
        Ok(s) => s.into(),
        Err(e) => return to_jstring(&mut env, &error_json(e)),
    };
    let audio_str: Option<String> = if audio_url.is_null() {
        None
    } else {
        env.get_string(&audio_url)
            .ok()
            .map(String::from)
            .filter(|s| !s.trim().is_empty())
    };
    let headers_str: String = if headers_json.is_null() {
        String::new()
    } else {
        env.get_string(&headers_json)
            .map(String::from)
            .unwrap_or_default()
    };
    let title_str: String = if title.is_null() {
        String::new()
    } else {
        env.get_string(&title).map(String::from).unwrap_or_default()
    };

    let req = StreamLoadRequest {
        media_url: url_str,
        audio_url: audio_str,
        headers: parse_headers_json(&headers_str),
        title: title_str,
    };

    let result = if let Ok(mut slab) = MPV_PLAYERS.lock() {
        if let Some(slot) = slab.get_mut(handle as u64) {
            slot.controller.load_stream(req)
        } else {
            return to_jstring(&mut env, &error_json("invalid mpv handle"));
        }
    } else {
        return to_jstring(&mut env, &error_json("mpv lock poisoned"));
    };

    match result {
        Ok(()) => to_jstring(&mut env, r#"{"ok":true}"#),
        Err(e) => to_jstring(&mut env, &error_json(e)),
    }
}

#[no_mangle]
pub extern "system" fn Java_com_example_core_RustNativeBridge_nativeMpvPlay(
    _env: JNIEnv,
    _class: JClass,
    handle: jlong,
) -> jboolean {
    if handle <= 0 {
        return 0;
    }
    if let Ok(mut slab) = MPV_PLAYERS.lock() {
        if let Some(slot) = slab.get_mut(handle as u64) {
            return if slot.controller.play().is_ok() { 1 } else { 0 };
        }
    }
    0
}

#[no_mangle]
pub extern "system" fn Java_com_example_core_RustNativeBridge_nativeMpvPause(
    _env: JNIEnv,
    _class: JClass,
    handle: jlong,
) -> jboolean {
    if handle <= 0 {
        return 0;
    }
    if let Ok(mut slab) = MPV_PLAYERS.lock() {
        if let Some(slot) = slab.get_mut(handle as u64) {
            return if slot.controller.pause().is_ok() { 1 } else { 0 };
        }
    }
    0
}

#[no_mangle]
pub extern "system" fn Java_com_example_core_RustNativeBridge_nativeMpvSeek(
    _env: JNIEnv,
    _class: JClass,
    handle: jlong,
    position_ms: jlong,
) -> jboolean {
    if handle <= 0 {
        return 0;
    }
    if let Ok(mut slab) = MPV_PLAYERS.lock() {
        if let Some(slot) = slab.get_mut(handle as u64) {
            return if slot.controller.seek_ms(position_ms.max(0) as u64).is_ok() {
                1
            } else {
                0
            };
        }
    }
    0
}

#[no_mangle]
pub extern "system" fn Java_com_example_core_RustNativeBridge_nativeMpvSetSpeed(
    _env: JNIEnv,
    _class: JClass,
    handle: jlong,
    speed: jdouble,
) -> jboolean {
    if handle <= 0 {
        return 0;
    }
    if let Ok(mut slab) = MPV_PLAYERS.lock() {
        if let Some(slot) = slab.get_mut(handle as u64) {
            return if slot.controller.set_speed(speed).is_ok() { 1 } else { 0 };
        }
    }
    0
}

#[no_mangle]
pub extern "system" fn Java_com_example_core_RustNativeBridge_nativeMpvSetVolume(
    _env: JNIEnv,
    _class: JClass,
    handle: jlong,
    volume: jdouble,
) -> jboolean {
    if handle <= 0 {
        return 0;
    }
    if let Ok(mut slab) = MPV_PLAYERS.lock() {
        if let Some(slot) = slab.get_mut(handle as u64) {
            return if slot.controller.set_volume(volume).is_ok() { 1 } else { 0 };
        }
    }
    0
}

#[no_mangle]
pub extern "system" fn Java_com_example_core_RustNativeBridge_nativeMpvSetAbLoop(
    _env: JNIEnv,
    _class: JClass,
    handle: jlong,
    start_ms: jlong,
    end_ms: jlong,
    enabled: jboolean,
) -> jboolean {
    if handle <= 0 {
        return 0;
    }
    if let Ok(mut slab) = MPV_PLAYERS.lock() {
        if let Some(slot) = slab.get_mut(handle as u64) {
            let start = if start_ms >= 0 { Some(start_ms as u64) } else { None };
            let end = if end_ms >= 0 { Some(end_ms as u64) } else { None };
            return if slot.controller.set_ab_loop(start, end, enabled != 0).is_ok() {
                1
            } else {
                0
            };
        }
    }
    0
}

#[no_mangle]
pub extern "system" fn Java_com_example_core_RustNativeBridge_nativeMpvSetAspectMode(
    mut env: JNIEnv,
    _class: JClass,
    handle: jlong,
    mode: JString,
) -> jboolean {
    if handle <= 0 {
        return 0;
    }
    let mode_str: String = env.get_string(&mode).map(String::from).unwrap_or_default();
    let parsed = AspectMode::from_code(&mode_str);
    if let Ok(mut slab) = MPV_PLAYERS.lock() {
        if let Some(slot) = slab.get_mut(handle as u64) {
            return if slot.controller.set_aspect_mode(parsed).is_ok() {
                1
            } else {
                0
            };
        }
    }
    0
}

#[no_mangle]
pub extern "system" fn Java_com_example_core_RustNativeBridge_nativeMpvSetVideoShader(
    mut env: JNIEnv,
    _class: JClass,
    handle: jlong,
    path: JString,
) -> jboolean {
    if handle <= 0 {
        return 0;
    }
    let path: String = env.get_string(&path).map(String::from).unwrap_or_default();
    if let Ok(mut slab) = MPV_PLAYERS.lock() {
        if let Some(slot) = slab.get_mut(handle as u64) {
            return slot.controller.set_video_shader(&path).is_ok() as jboolean;
        }
    }
    0
}

#[no_mangle]
pub extern "system" fn Java_com_example_core_RustNativeBridge_nativeMpvSetBackgroundAudio(
    _env: JNIEnv,
    _class: JClass,
    handle: jlong,
    on: jboolean,
) {
    if handle <= 0 {
        return;
    }
    if let Ok(mut slab) = MPV_PLAYERS.lock() {
        if let Some(slot) = slab.get_mut(handle as u64) {
            slot.controller.set_background_audio(on != 0);
        }
    }
}

#[no_mangle]
pub extern "system" fn Java_com_example_core_RustNativeBridge_nativeMpvSetVideoRotate(
    _env: JNIEnv,
    _class: JClass,
    handle: jlong,
    degrees: jint,
) -> jboolean {
    if handle <= 0 {
        return 0;
    }
    if let Ok(mut slab) = MPV_PLAYERS.lock() {
        if let Some(slot) = slab.get_mut(handle as u64) {
            return if slot.controller.set_video_rotate(degrees as i64).is_ok() {
                1
            } else {
                0
            };
        }
    }
    0
}

#[no_mangle]
pub extern "system" fn Java_com_example_core_RustNativeBridge_nativeSetAudioEffects(
    mut env: JNIEnv,
    _class: JClass,
    config_json: JString,
) -> jboolean {
    let Ok(json) = env.get_string(&config_json).map(String::from) else {
        let _ = env.exception_clear();
        return false.into();
    };
    match serde_json::from_str(&json) {
        Ok(config) => {
            audio_tap::set_config(config);
            true.into()
        }
        Err(_) => false.into(),
    }
}

#[no_mangle]
pub extern "system" fn Java_com_example_core_RustNativeBridge_nativeWriteAudioTags(
    mut env: JNIEnv,
    _class: JClass,
    path: JString,
    title: JString,
    artist: JString,
    album: JString,
) -> jboolean {
    let mut read = |text: &JString| env.get_string(text).map(String::from).ok();
    let (Some(path), Some(title), Some(artist), Some(album)) =
        (read(&path), read(&title), read(&artist), read(&album))
    else {
        return false.into();
    };
    crate::audio_tags::write(&path, &title, &artist, &album).is_ok().into()
}

#[no_mangle]
pub extern "system" fn Java_com_example_core_RustNativeBridge_nativeEqualizerActive(
    _env: JNIEnv,
    _class: JClass,
) -> jboolean {
    audio_tap::is_active().into()
}

#[no_mangle]
pub extern "system" fn Java_com_example_core_RustNativeBridge_nativeMpvSnapshot(
    mut env: JNIEnv,
    _class: JClass,
    handle: jlong,
) -> jstring {
    let json = if handle <= 0 {
        "{}".to_string()
    } else if let Ok(mut slab) = MPV_PLAYERS.lock() {
        slab.get_mut(handle as u64)
            .and_then(|slot| serde_json::to_string(&slot.controller.snapshot()).ok())
            .unwrap_or_else(|| "{}".to_string())
    } else {
        "{}".to_string()
    };
    to_jstring(&mut env, &json)
}

#[no_mangle]
pub extern "system" fn Java_com_example_core_RustNativeBridge_nativeMpvDestroy(
    _env: JNIEnv,
    _class: JClass,
    handle: jlong,
) {
    if handle <= 0 {
        return;
    }
    let removed = if let Ok(mut slab) = MPV_PLAYERS.lock() {
        slab.remove(handle as u64)
    } else {
        None
    };
    if let Some(mut slot) = removed {
        slot.controller.destroy();
        slot.surface_ref = None;
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn error_json_properly_escapes_special_characters() {
        let raw = "Invalid \"quote\" \\ backslash\nnewline";
        let serialized = error_json(raw);
        let parsed: serde_json::Value = serde_json::from_str(&serialized).unwrap();
        assert_eq!(parsed["error"].as_str().unwrap(), raw);
    }
}
