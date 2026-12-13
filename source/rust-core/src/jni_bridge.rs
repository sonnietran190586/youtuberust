use std::path::PathBuf;
use std::sync::{Arc, OnceLock};

use jni::objects::{JClass, JString};
use jni::sys::{jboolean, jlong, jstring, JNI_FALSE, JNI_TRUE};
use jni::JNIEnv;

use crate::adblock::{
    is_allowed_in_app, is_google_auth_subresource_url, is_google_auth_url,
    is_sponsorblock_api_url, updater, AdblockState,
};
use crate::local_store;

struct CoreHandle {
    state: Arc<AdblockState>,
    filters_dir: PathBuf,
    data_dir: PathBuf,
    runtime: tokio::runtime::Runtime,
}

static CORE: OnceLock<Arc<CoreHandle>> = OnceLock::new();

fn read_jstring(env: &mut JNIEnv, input: &JString) -> String {
    env.get_string(input)
        .map(|s| s.to_string_lossy().into_owned())
        .unwrap_or_default()
}

fn make_jstring(env: &mut JNIEnv, value: &str) -> jstring {
    env.new_string(value)
        .map(|s| s.into_raw())
        .unwrap_or(std::ptr::null_mut())
}

#[no_mangle]
pub extern "system" fn Java_com_youtuberust_android_RustBridge_nativeInit(
    mut env: JNIEnv,
    _class: JClass,
    filters_dir_jstr: JString,
) -> jboolean {
    let dir_str = read_jstring(&mut env, &filters_dir_jstr);
    if dir_str.is_empty() {
        return JNI_FALSE;
    }

    let handle = CORE.get_or_init(|| {
        let filters_dir = PathBuf::from(&dir_str);
        let data_dir = filters_dir.parent().unwrap_or(&filters_dir).to_path_buf();
        let state = Arc::new(AdblockState::load_seed_only(&filters_dir));
        let runtime = tokio::runtime::Builder::new_multi_thread()
            .worker_threads(2)
            .enable_all()
            .build()
            .expect("tokio runtime");
        updater::spawn_auto_updater(&runtime, state.clone(), filters_dir.clone());
        Arc::new(CoreHandle {
            state,
            filters_dir,
            data_dir,
            runtime,
        })
    });

    let _ = handle;
    JNI_TRUE
}

#[no_mangle]
pub extern "system" fn Java_com_youtuberust_android_RustBridge_nativeSaveVideoState(
    mut env: JNIEnv, _class: JClass, id: JString, payload: JString,
) -> jstring {
    let Some(core) = CORE.get() else { return make_jstring(&mut env, "not initialized"); };
    let result = local_store::save_video_state(&core.data_dir, &read_jstring(&mut env, &id), &read_jstring(&mut env, &payload));
    make_jstring(&mut env, result.err().as_deref().unwrap_or(""))
}

#[no_mangle]
pub extern "system" fn Java_com_youtuberust_android_RustBridge_nativeLoadVideoState(
    mut env: JNIEnv, _class: JClass, id: JString,
) -> jstring {
    let Some(core) = CORE.get() else { return make_jstring(&mut env, "null"); };
    let result = local_store::load_video_state(&core.data_dir, &read_jstring(&mut env, &id));
    make_jstring(&mut env, &result)
}

#[no_mangle]
pub extern "system" fn Java_com_youtuberust_android_RustBridge_nativeFlushVideoState(
    _env: JNIEnv, _class: JClass,
) {
    if let Some(core) = CORE.get() {
        let _ = local_store::flush_video_state(&core.data_dir);
    }
}

#[no_mangle]
pub extern "system" fn Java_com_youtuberust_android_RustBridge_nativeListVideoHistory(
    mut env: JNIEnv, _class: JClass,
) -> jstring {
    let Some(core) = CORE.get() else { return make_jstring(&mut env, "[]"); };
    let result = local_store::list_video_history(&core.data_dir);
    make_jstring(&mut env, &result)
}

#[no_mangle]
pub extern "system" fn Java_com_youtuberust_android_RustBridge_nativeRemoveVideoHistory(
    mut env: JNIEnv, _class: JClass, id: JString,
) -> jstring {
    let Some(core) = CORE.get() else { return make_jstring(&mut env, "not initialized"); };
    let result = local_store::remove_video_history_item(&core.data_dir, &read_jstring(&mut env, &id));
    make_jstring(&mut env, result.err().as_deref().unwrap_or(""))
}

#[no_mangle]
pub extern "system" fn Java_com_youtuberust_android_RustBridge_nativeClearVideoHistory(
    mut env: JNIEnv, _class: JClass,
) -> jstring {
    let Some(core) = CORE.get() else { return make_jstring(&mut env, "not initialized"); };
    let result = local_store::clear_video_history(&core.data_dir);
    make_jstring(&mut env, result.err().as_deref().unwrap_or(""))
}

#[no_mangle]
pub extern "system" fn Java_com_youtuberust_android_RustBridge_nativeListSavedVideos(
    mut env: JNIEnv, _class: JClass,
) -> jstring {
    let Some(core) = CORE.get() else { return make_jstring(&mut env, "[]"); };
    let result = local_store::list_saved_videos(&core.data_dir);
    make_jstring(&mut env, &result)
}

#[no_mangle]
pub extern "system" fn Java_com_youtuberust_android_RustBridge_nativeSaveVideoBookmark(
    mut env: JNIEnv, _class: JClass, id: JString, payload: JString,
) -> jstring {
    let Some(core) = CORE.get() else { return make_jstring(&mut env, "not initialized"); };
    let result = local_store::save_video_bookmark(
        &core.data_dir,
        &read_jstring(&mut env, &id),
        &read_jstring(&mut env, &payload),
    );
    make_jstring(&mut env, result.err().as_deref().unwrap_or(""))
}

#[no_mangle]
pub extern "system" fn Java_com_youtuberust_android_RustBridge_nativeRemoveVideoBookmark(
    mut env: JNIEnv, _class: JClass, id: JString,
) -> jstring {
    let Some(core) = CORE.get() else { return make_jstring(&mut env, "not initialized"); };
    let result = local_store::remove_video_bookmark(&core.data_dir, &read_jstring(&mut env, &id));
    make_jstring(&mut env, result.err().as_deref().unwrap_or(""))
}

#[no_mangle]
pub extern "system" fn Java_com_youtuberust_android_RustBridge_nativeIsVideoSaved(
    mut env: JNIEnv, _class: JClass, id: JString,
) -> jboolean {
    let Some(core) = CORE.get() else { return JNI_FALSE; };
    if local_store::is_video_saved(&core.data_dir, &read_jstring(&mut env, &id)) {
        JNI_TRUE
    } else {
        JNI_FALSE
    }
}

#[no_mangle]
pub extern "system" fn Java_com_youtuberust_android_RustBridge_nativeSaveDiagnosticReport(
    mut env: JNIEnv, _class: JClass, payload: JString,
) -> jstring {
    let Some(core) = CORE.get() else { return make_jstring(&mut env, "not initialized"); };
    match local_store::save_report(&core.data_dir, &read_jstring(&mut env, &payload)) {
        Ok(name) => make_jstring(&mut env, &name),
        Err(err) => make_jstring(&mut env, &format!("error:{err}")),
    }
}

#[no_mangle]
pub extern "system" fn Java_com_youtuberust_android_RustBridge_nativeShouldBlockUrl(
    mut env: JNIEnv,
    _class: JClass,
    url_jstr: JString,
    source_url_jstr: JString,
    resource_type_jstr: JString,
) -> jboolean {
    let Some(core) = CORE.get() else {
        return JNI_FALSE;
    };
    let url = read_jstring(&mut env, &url_jstr);
    let source_url = read_jstring(&mut env, &source_url_jstr);
    let resource_type = read_jstring(&mut env, &resource_type_jstr);

    if is_google_auth_url(&url)
        || is_google_auth_url(&source_url)
        || is_google_auth_subresource_url(&url)
        || is_sponsorblock_api_url(&url)
    {
        return JNI_FALSE;
    }

    if core.state.should_block_url(&url, &source_url, &resource_type) {
        JNI_TRUE
    } else {
        JNI_FALSE
    }
}

#[no_mangle]
pub extern "system" fn Java_com_youtuberust_android_RustBridge_nativeGetBlockedCount(
    _env: JNIEnv,
    _class: JClass,
) -> jlong {
    CORE.get()
        .map(|c| c.state.blocked_total() as jlong)
        .unwrap_or(0)
}

#[no_mangle]
pub extern "system" fn Java_com_youtuberust_android_RustBridge_nativeSetAdblockEnabled(
    _env: JNIEnv,
    _class: JClass,
    enabled: jboolean,
) {
    if let Some(core) = CORE.get() {
        core.state.set_enabled(enabled == JNI_TRUE);
    }
}

#[no_mangle]
pub extern "system" fn Java_com_youtuberust_android_RustBridge_nativeGetStatusJson(
    mut env: JNIEnv,
    _class: JClass,
) -> jstring {
    let json = CORE
        .get()
        .map(|c| c.state.status_json())
        .unwrap_or_else(|| "{}".to_string());
    make_jstring(&mut env, &json)
}

#[no_mangle]
pub extern "system" fn Java_com_youtuberust_android_RustBridge_nativeSetListEnabled(
    mut env: JNIEnv,
    _class: JClass,
    list_id_jstr: JString,
    enabled: jboolean,
) -> jstring {
    let Some(core) = CORE.get() else {
        return make_jstring(&mut env, "{}");
    };
    let list_id = read_jstring(&mut env, &list_id_jstr);
    match core
        .state
        .set_list_enabled(&list_id, enabled == JNI_TRUE, &core.filters_dir)
    {
        Ok(json) => make_jstring(&mut env, &json),
        Err(err) => {
            core.state.set_last_error(Some(err));
            make_jstring(&mut env, &core.state.status_json())
        }
    }
}

#[no_mangle]
pub extern "system" fn Java_com_youtuberust_android_RustBridge_nativeUpdateFiltersNow(
    mut env: JNIEnv,
    _class: JClass,
) -> jstring {
    let Some(core) = CORE.get() else {
        return make_jstring(&mut env, "{\"ok\":false,\"error\":\"Core not initialized\"}");
    };
    let result = core.runtime.block_on(updater::update_filters_now(
        &core.state,
        &core.filters_dir,
    ));
    let payload = match result {
        Ok(summary) => serde_json::json!({
            "ok": true,
            "summary": summary,
            "status": serde_json::from_str::<serde_json::Value>(&core.state.status_json()).unwrap_or_default()
        })
        .to_string(),
        Err(err) => {
            core.state.set_last_error(Some(err.clone()));
            serde_json::json!({
                "ok": false,
                "error": err,
                "status": serde_json::from_str::<serde_json::Value>(&core.state.status_json()).unwrap_or_default()
            })
            .to_string()
        }
    };
    make_jstring(&mut env, &payload)
}

#[no_mangle]
pub extern "system" fn Java_com_youtuberust_android_RustBridge_nativeGetCosmeticCss(
    mut env: JNIEnv,
    _class: JClass,
    url_jstr: JString,
) -> jstring {
    let Some(core) = CORE.get() else {
        return make_jstring(&mut env, "");
    };
    let url = read_jstring(&mut env, &url_jstr);
    if is_google_auth_url(&url) {
        return make_jstring(&mut env, "");
    }
    let (selectors, _) = core.state.cosmetic_for_url(&url);
    if selectors.is_empty() {
        return make_jstring(&mut env, "");
    }
    let css = format!("{} {{ display: none !important; }}", selectors.join(", "));
    make_jstring(&mut env, &css)
}

#[no_mangle]
pub extern "system" fn Java_com_youtuberust_android_RustBridge_nativeGetCosmeticScript(
    mut env: JNIEnv,
    _class: JClass,
    url_jstr: JString,
) -> jstring {
    let Some(core) = CORE.get() else {
        return make_jstring(&mut env, "");
    };
    let url = read_jstring(&mut env, &url_jstr);
    if is_google_auth_url(&url) {
        return make_jstring(&mut env, "");
    }
    let (_, injected_script) = core.state.cosmetic_for_url(&url);
    make_jstring(&mut env, &injected_script)
}

#[no_mangle]
pub extern "system" fn Java_com_youtuberust_android_RustBridge_nativeAddCustomFilterList(
    mut env: JNIEnv,
    _class: JClass,
    url_jstr: JString,
    label_jstr: JString,
) -> jstring {
    let Some(core) = CORE.get() else {
        return make_jstring(&mut env, "error:Core not initialized");
    };
    let url = read_jstring(&mut env, &url_jstr);
    let label = read_jstring(&mut env, &label_jstr);
    match core.state.add_custom_list(&url, &label, &core.filters_dir) {
        Ok(json) => make_jstring(&mut env, &json),
        Err(err) => make_jstring(&mut env, &format!("error:{err}")),
    }
}

#[no_mangle]
pub extern "system" fn Java_com_youtuberust_android_RustBridge_nativeRemoveCustomFilterList(
    mut env: JNIEnv,
    _class: JClass,
    list_id_jstr: JString,
) -> jstring {
    let Some(core) = CORE.get() else {
        return make_jstring(&mut env, "error:Core not initialized");
    };
    let list_id = read_jstring(&mut env, &list_id_jstr);
    match core.state.remove_custom_list(&list_id, &core.filters_dir) {
        Ok(json) => make_jstring(&mut env, &json),
        Err(err) => make_jstring(&mut env, &format!("error:{err}")),
    }
}

#[no_mangle]
pub extern "system" fn Java_com_youtuberust_android_RustBridge_nativeIsGoogleAuthUrl(
    mut env: JNIEnv,
    _class: JClass,
    url_jstr: JString,
) -> jboolean {
    let url = read_jstring(&mut env, &url_jstr);
    if is_google_auth_url(&url) {
        JNI_TRUE
    } else {
        JNI_FALSE
    }
}

#[no_mangle]
pub extern "system" fn Java_com_youtuberust_android_RustBridge_nativeIsAllowedInApp(
    mut env: JNIEnv,
    _class: JClass,
    url_jstr: JString,
) -> jboolean {
    let url = read_jstring(&mut env, &url_jstr);
    if is_allowed_in_app(&url) {
        JNI_TRUE
    } else {
        JNI_FALSE
    }
}
