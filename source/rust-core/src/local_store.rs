use serde_json::{Map, Value};
use std::collections::HashMap;
use std::fs;
use std::path::{Path, PathBuf};
use std::sync::{Mutex, OnceLock};
use std::time::{SystemTime, UNIX_EPOCH};

const MAX_STATE_BYTES: u64 = 10 * 1024 * 1024;
const MAX_REPORT_BYTES: usize = 2 * 1024 * 1024;
const MAX_DIAGNOSTIC_REPORTS: usize = 5;
const RETENTION_SECS: u64 = 30 * 24 * 60 * 60;
const PERIODIC_FLUSH_SECS: u64 = 25;

struct CachedVideoStore {
    states: Map<String, Value>,
    dirty: bool,
    last_flush_secs: u64,
}

static VIDEO_STATE_CACHE: OnceLock<Mutex<HashMap<PathBuf, CachedVideoStore>>> = OnceLock::new();
static SAVED_VIDEOS_CACHE: OnceLock<Mutex<HashMap<PathBuf, Map<String, Value>>>> = OnceLock::new();

fn state_path(data_dir: &Path) -> PathBuf { data_dir.join("video_state.json") }
fn saved_videos_path(data_dir: &Path) -> PathBuf { data_dir.join("saved_videos.json") }

fn load_map_from_disk(path: &Path) -> Map<String, Value> {
    fs::read(path)
        .ok()
        .and_then(|b| serde_json::from_slice::<Value>(&b).ok())
        .and_then(|v| v.as_object().cloned())
        .unwrap_or_default()
}

fn non_empty_str(v: Option<&Value>) -> Option<&str> {
    v.and_then(Value::as_str).map(str::trim).filter(|s| !s.is_empty())
}

fn preserve_metadata_fields(old: &Value, next: &mut Value) {
    let (Some(old_obj), Some(next_obj)) = (old.as_object(), next.as_object_mut()) else {
        return;
    };
    for key in ["title", "author", "url", "thumbUrl"] {
        if non_empty_str(next_obj.get(key)).is_none() {
            if let Some(prev_val) = non_empty_str(old_obj.get(key)) {
                next_obj.insert(key.to_string(), Value::from(prev_val.to_string()));
            }
        }
    }
}

fn write_atomic(path: &Path, bytes: &[u8]) -> Result<(), String> {
    if let Some(parent) = path.parent() {
        let _ = fs::create_dir_all(parent);
    }
    let tmp = path.with_extension("json.tmp");
    fs::write(&tmp, bytes).map_err(|e| e.to_string())?;
    fs::rename(&tmp, path).map_err(|e| e.to_string())
}

fn load_states_from_disk(data_dir: &Path) -> Map<String, Value> {
    fs::read(state_path(data_dir))
        .ok()
        .and_then(|b| serde_json::from_slice::<Value>(&b).ok())
        .and_then(|v| v.as_object().cloned())
        .unwrap_or_default()
}

fn encode_with_eviction(states: &mut Map<String, Value>) -> Result<Vec<u8>, String> {
    let mut encoded = serde_json::to_vec(&Value::Object(states.clone())).map_err(|e| e.to_string())?;
    while encoded.len() as u64 > MAX_STATE_BYTES && !states.is_empty() {
        let oldest = states
            .iter()
            .min_by_key(|(_, v)| v.get("updatedAt").and_then(Value::as_u64).unwrap_or(0))
            .map(|(k, _)| k.clone());
        if let Some(key) = oldest {
            states.remove(&key);
        }
        encoded = serde_json::to_vec(&Value::Object(states.clone())).map_err(|e| e.to_string())?;
    }
    Ok(encoded)
}

pub fn load_video_state(data_dir: &Path, id: &str) -> String {
    let cache_map = VIDEO_STATE_CACHE.get_or_init(|| Mutex::new(HashMap::new()));
    let Ok(mut guard) = cache_map.lock() else {
        let parsed = load_states_from_disk(data_dir);
        return parsed.get(id).cloned().unwrap_or(Value::Null).to_string();
    };
    let entry = guard.entry(data_dir.to_path_buf()).or_insert_with(|| CachedVideoStore {
        states: load_states_from_disk(data_dir),
        dirty: false,
        last_flush_secs: now_secs(),
    });
    entry.states.get(id).cloned().unwrap_or(Value::Null).to_string()
}

pub fn save_video_state(data_dir: &Path, id: &str, payload: &str) -> Result<(), String> {
    if id.is_empty() || id.len() > 128 { return Err("invalid video id".into()); }
    let mut state: Value = serde_json::from_str(payload).map_err(|e| e.to_string())?;
    let now = now_secs();
    {
        let obj = state.as_object_mut().ok_or("video state must be an object")?;
        obj.insert("updatedAt".into(), Value::from(now));
    }

    let cache_map = VIDEO_STATE_CACHE.get_or_init(|| Mutex::new(HashMap::new()));
    let mut guard = cache_map.lock().map_err(|_| "video state lock poisoned".to_string())?;
    let entry = guard.entry(data_dir.to_path_buf()).or_insert_with(|| CachedVideoStore {
        states: load_states_from_disk(data_dir),
        dirty: false,
        last_flush_secs: 0,
    });

    let prev = entry.states.get(id);
    if let Some(old) = prev {
        preserve_metadata_fields(old, &mut state);
    }
    let important_change = match prev {
        None => true,
        Some(old) => {
            old.get("rotationDeg") != state.get("rotationDeg")
                || old.get("playbackRate") != state.get("playbackRate")
                || (non_empty_str(old.get("title")).is_none() && non_empty_str(state.get("title")).is_some())
        }
    };

    entry.states.insert(id.into(), state);
    entry.states.retain(|_, v| {
        v.get("updatedAt")
            .and_then(Value::as_u64)
            .map(|t| now.saturating_sub(t) <= RETENTION_SECS)
            .unwrap_or(false)
    });
    entry.dirty = true;

    let periodic_due = now.saturating_sub(entry.last_flush_secs) >= PERIODIC_FLUSH_SECS;
    if important_change || periodic_due {
        let encoded = encode_with_eviction(&mut entry.states)?;
        write_atomic(&state_path(data_dir), &encoded)?;
        entry.dirty = false;
        entry.last_flush_secs = now;
    }
    Ok(())
}

pub fn flush_video_state(data_dir: &Path) -> Result<(), String> {
    let Some(cache_map) = VIDEO_STATE_CACHE.get() else {
        return Ok(());
    };
    let mut guard = cache_map.lock().map_err(|_| "video state lock poisoned".to_string())?;
    let Some(entry) = guard.get_mut(data_dir) else {
        return Ok(());
    };
    if !entry.dirty {
        return Ok(());
    }
    let encoded = encode_with_eviction(&mut entry.states)?;
    write_atomic(&state_path(data_dir), &encoded)?;
    entry.dirty = false;
    entry.last_flush_secs = now_secs();
    Ok(())
}

pub fn list_video_history(data_dir: &Path) -> String {
    let now = now_secs();
    let cache_map = VIDEO_STATE_CACHE.get_or_init(|| Mutex::new(HashMap::new()));
    let states = match cache_map.lock() {
        Ok(mut guard) => {
            let entry = guard.entry(data_dir.to_path_buf()).or_insert_with(|| CachedVideoStore {
                states: load_states_from_disk(data_dir),
                dirty: false,
                last_flush_secs: now,
            });
            entry.states.retain(|_, v| {
                v.get("updatedAt")
                    .and_then(Value::as_u64)
                    .map(|t| now.saturating_sub(t) <= RETENTION_SECS)
                    .unwrap_or(false)
            });
            entry.states.clone()
        }
        Err(_) => load_states_from_disk(data_dir),
    };

    let mut items: Vec<(u64, Value)> = states
        .into_iter()
        .filter_map(|(video_id, val)| {
            let mut obj = val.as_object()?.clone();
            let updated_at = obj.get("updatedAt").and_then(Value::as_u64).unwrap_or(0);
            if now.saturating_sub(updated_at) > RETENTION_SECS {
                return None;
            }
            obj.insert("videoId".into(), Value::from(video_id));
            Some((updated_at, Value::Object(obj)))
        })
        .collect();
    items.sort_by(|a, b| b.0.cmp(&a.0));
    let out: Vec<Value> = items.into_iter().map(|(_, v)| v).collect();
    serde_json::to_string(&out).unwrap_or_else(|_| "[]".to_string())
}

pub fn remove_video_history_item(data_dir: &Path, id: &str) -> Result<(), String> {
    if id.is_empty() || id.len() > 128 {
        return Err("invalid video id".into());
    }
    let cache_map = VIDEO_STATE_CACHE.get_or_init(|| Mutex::new(HashMap::new()));
    let mut guard = cache_map.lock().map_err(|_| "video state lock poisoned".to_string())?;
    let entry = guard.entry(data_dir.to_path_buf()).or_insert_with(|| CachedVideoStore {
        states: load_states_from_disk(data_dir),
        dirty: false,
        last_flush_secs: 0,
    });
    if entry.states.remove(id).is_some() {
        let encoded = encode_with_eviction(&mut entry.states)?;
        write_atomic(&state_path(data_dir), &encoded)?;
        entry.dirty = false;
        entry.last_flush_secs = now_secs();
    }
    Ok(())
}

pub fn clear_video_history(data_dir: &Path) -> Result<(), String> {
    let cache_map = VIDEO_STATE_CACHE.get_or_init(|| Mutex::new(HashMap::new()));
    let mut guard = cache_map.lock().map_err(|_| "video state lock poisoned".to_string())?;
    let entry = guard.entry(data_dir.to_path_buf()).or_insert_with(|| CachedVideoStore {
        states: load_states_from_disk(data_dir),
        dirty: false,
        last_flush_secs: 0,
    });
    entry.states.clear();
    let encoded = serde_json::to_vec(&Value::Object(Map::new())).map_err(|e| e.to_string())?;
    write_atomic(&state_path(data_dir), &encoded)?;
    entry.dirty = false;
    entry.last_flush_secs = now_secs();
    Ok(())
}

pub fn list_saved_videos(data_dir: &Path) -> String {
    let cache_map = SAVED_VIDEOS_CACHE.get_or_init(|| Mutex::new(HashMap::new()));
    let saved = match cache_map.lock() {
        Ok(mut guard) => guard
            .entry(data_dir.to_path_buf())
            .or_insert_with(|| load_map_from_disk(&saved_videos_path(data_dir)))
            .clone(),
        Err(_) => load_map_from_disk(&saved_videos_path(data_dir)),
    };
    let mut items: Vec<(u64, Value)> = saved
        .into_iter()
        .filter_map(|(video_id, val)| {
            let mut obj = val.as_object()?.clone();
            let saved_at = obj.get("savedAt").and_then(Value::as_u64).unwrap_or(0);
            obj.insert("videoId".into(), Value::from(video_id));
            Some((saved_at, Value::Object(obj)))
        })
        .collect();
    items.sort_by(|a, b| b.0.cmp(&a.0));
    let out: Vec<Value> = items.into_iter().map(|(_, v)| v).collect();
    serde_json::to_string(&out).unwrap_or_else(|_| "[]".to_string())
}

pub fn save_video_bookmark(data_dir: &Path, id: &str, payload: &str) -> Result<(), String> {
    if id.is_empty() || id.len() > 128 {
        return Err("invalid video id".into());
    }
    let mut item: Value = serde_json::from_str(payload).map_err(|e| e.to_string())?;
    let now = now_secs();
    {
        let obj = item.as_object_mut().ok_or("saved video must be an object")?;
        obj.insert("videoId".into(), Value::from(id.to_string()));
        obj.insert("savedAt".into(), Value::from(now));
    }
    let cache_map = SAVED_VIDEOS_CACHE.get_or_init(|| Mutex::new(HashMap::new()));
    let mut guard = cache_map.lock().map_err(|_| "saved videos lock poisoned".to_string())?;
    let map = guard
        .entry(data_dir.to_path_buf())
        .or_insert_with(|| load_map_from_disk(&saved_videos_path(data_dir)));
    if let Some(old) = map.get(id) {
        preserve_metadata_fields(old, &mut item);
    }
    map.insert(id.to_string(), item);
    let encoded = serde_json::to_vec(&Value::Object(map.clone())).map_err(|e| e.to_string())?;
    write_atomic(&saved_videos_path(data_dir), &encoded)?;
    Ok(())
}

pub fn remove_video_bookmark(data_dir: &Path, id: &str) -> Result<(), String> {
    if id.is_empty() || id.len() > 128 {
        return Err("invalid video id".into());
    }
    let cache_map = SAVED_VIDEOS_CACHE.get_or_init(|| Mutex::new(HashMap::new()));
    let mut guard = cache_map.lock().map_err(|_| "saved videos lock poisoned".to_string())?;
    let map = guard
        .entry(data_dir.to_path_buf())
        .or_insert_with(|| load_map_from_disk(&saved_videos_path(data_dir)));
    if map.remove(id).is_some() {
        let encoded = serde_json::to_vec(&Value::Object(map.clone())).map_err(|e| e.to_string())?;
        write_atomic(&saved_videos_path(data_dir), &encoded)?;
    }
    Ok(())
}

pub fn is_video_saved(data_dir: &Path, id: &str) -> bool {
    if id.is_empty() || id.len() > 128 {
        return false;
    }
    let cache_map = SAVED_VIDEOS_CACHE.get_or_init(|| Mutex::new(HashMap::new()));
    match cache_map.lock() {
        Ok(mut guard) => guard
            .entry(data_dir.to_path_buf())
            .or_insert_with(|| load_map_from_disk(&saved_videos_path(data_dir)))
            .contains_key(id),
        Err(_) => load_map_from_disk(&saved_videos_path(data_dir)).contains_key(id),
    }
}

pub fn save_report(data_dir: &Path, payload: &str) -> Result<String, String> {
    if payload.len() > MAX_REPORT_BYTES {
        return Err(format!(
            "diagnostic report payload exceeds {} bytes limit",
            MAX_REPORT_BYTES
        ));
    }
    let value: Value = serde_json::from_str(payload).map_err(|e| e.to_string())?;
    let bytes = serde_json::to_vec_pretty(&value).map_err(|e| e.to_string())?;

    let dir = data_dir.join("diagnostics");
    fs::create_dir_all(&dir).map_err(|e| e.to_string())?;

    let stamp = SystemTime::now().duration_since(UNIX_EPOCH).unwrap_or_default().as_millis();
    let mut path = dir.join(format!("report-{stamp}.json"));
    let mut seq = 0u32;
    while path.exists() {
        seq += 1;
        path = dir.join(format!("report-{stamp}-{seq}.json"));
    }

    fs::write(&path, bytes).map_err(|e| e.to_string())?;
    prune_old_reports(&dir);
    Ok(path.file_name().and_then(|n| n.to_str()).unwrap_or("report.json").to_string())
}

fn parse_report_sort_key(name: &str) -> (u128, u32) {
    let Some(stem) = name.strip_prefix("report-").and_then(|s| s.strip_suffix(".json")) else {
        return (0, 0);
    };
    if let Some((ts_str, seq_str)) = stem.split_once('-') {
        (ts_str.parse::<u128>().unwrap_or(0), seq_str.parse::<u32>().unwrap_or(0))
    } else {
        (stem.parse::<u128>().unwrap_or(0), 0)
    }
}

fn prune_old_reports(dir: &Path) {
    let Ok(entries) = fs::read_dir(dir) else {
        return;
    };
    let mut reports: Vec<(SystemTime, u128, u32, String, PathBuf)> = entries
        .filter_map(|res| res.ok())
        .filter_map(|entry| {
            let file_name = entry.file_name().to_str()?.to_string();
            if !file_name.starts_with("report-") || !file_name.ends_with(".json") {
                return None;
            }
            let meta = entry.metadata().ok()?;
            if !meta.is_file() {
                return None;
            }
            let modified = meta.modified().unwrap_or(UNIX_EPOCH);
            let (ts, seq) = parse_report_sort_key(&file_name);
            Some((modified, ts, seq, file_name, entry.path()))
        })
        .collect();

    reports.sort_by(|a, b| {
        b.0.cmp(&a.0)
            .then_with(|| b.1.cmp(&a.1))
            .then_with(|| b.2.cmp(&a.2))
            .then_with(|| b.3.cmp(&a.3))
    });

    for (_, _, _, _, old_path) in reports.into_iter().skip(MAX_DIAGNOSTIC_REPORTS) {
        let _ = fs::remove_file(old_path);
    }
}

fn now_secs() -> u64 { SystemTime::now().duration_since(UNIX_EPOCH).unwrap_or_default().as_secs() }

#[cfg(test)]
mod tests {
    use super::*;

    fn temp_dir() -> PathBuf {
        let stamp = SystemTime::now().duration_since(UNIX_EPOCH).unwrap_or_default().as_nanos();
        let path = std::env::temp_dir().join(format!("yr-store-test-{}-{stamp}", std::process::id()));
        fs::create_dir_all(&path).unwrap();
        path
    }

    #[test]
    fn video_state_round_trips_and_expired_entries_are_removed() {
        let dir = temp_dir();
        let path = state_path(&dir);
        fs::write(&path, br#"{"old":{"updatedAt":1,"positionSec":42}}"#).unwrap();
        save_video_state(&dir, "new", r#"{"positionSec":17.5,"rotationDeg":90}"#).unwrap();
        let loaded: Value = serde_json::from_str(&load_video_state(&dir, "new")).unwrap();
        assert_eq!(loaded["positionSec"], 17.5);
        assert_eq!(loaded["rotationDeg"], 90);
        assert_eq!(load_video_state(&dir, "old"), "null");
        let _ = fs::remove_dir_all(dir);
    }

    #[test]
    fn video_state_removes_oldest_records_when_over_ten_megabytes() {
        let dir = temp_dir();
        let large = "x".repeat(6 * 1024 * 1024);
        let first = serde_json::json!({ "positionSec": 1, "payload": large }).to_string();
        let second = serde_json::json!({ "positionSec": 2, "payload": "y".repeat(6 * 1024 * 1024) }).to_string();
        save_video_state(&dir, "first", &first).unwrap();
        save_video_state(&dir, "second", &second).unwrap();
        assert_eq!(load_video_state(&dir, "first"), "null");
        assert!(load_video_state(&dir, "second").contains("\"positionSec\":2"));
        let _ = fs::remove_dir_all(dir);
    }

    #[test]
    fn save_report_rejects_over_two_mib_and_retains_five_newest() {
        let dir = temp_dir();
        let oversized = format!(r#"{{"blob":"{}"}}"#, "a".repeat(MAX_REPORT_BYTES + 1));
        assert!(save_report(&dir, &oversized).is_err());
        assert!(!dir.join("diagnostics").exists());

        let mut saved_names = Vec::new();
        for idx in 0..7 {
            let name = save_report(&dir, &format!(r#"{{"index":{idx}}}"#)).unwrap();
            saved_names.push(name);
            std::thread::sleep(std::time::Duration::from_millis(2));
        }

        let remaining: Vec<String> = fs::read_dir(dir.join("diagnostics"))
            .unwrap()
            .filter_map(|e| e.ok())
            .filter_map(|e| e.file_name().to_str().map(str::to_string))
            .collect();
        assert_eq!(remaining.len(), 5);
        for old_name in &saved_names[..2] {
            assert!(!remaining.contains(old_name));
        }
        for newest_name in &saved_names[2..] {
            assert!(remaining.contains(newest_name));
        }

        let _ = fs::remove_dir_all(dir);
    }

    #[test]
    fn video_state_ram_cache_flushes_on_rotation_and_explicit_flush() {
        let dir = temp_dir();
        save_video_state(&dir, "vid1", r#"{"positionSec":10,"rotationDeg":0,"playbackRate":1.0}"#).unwrap();
        // Position-only update right away stays in RAM without rewriting disk yet
        save_video_state(&dir, "vid1", r#"{"positionSec":15,"rotationDeg":0,"playbackRate":1.0}"#).unwrap();
        let mem: Value = serde_json::from_str(&load_video_state(&dir, "vid1")).unwrap();
        assert_eq!(mem["positionSec"], 15);
        // Explicit flush persists updated position to disk
        flush_video_state(&dir).unwrap();
        let on_disk: Value = serde_json::from_slice(&fs::read(state_path(&dir)).unwrap()).unwrap();
        assert_eq!(on_disk["vid1"]["positionSec"], 15);
        // Rotation change flushes immediately to disk
        save_video_state(&dir, "vid1", r#"{"positionSec":18,"rotationDeg":90,"playbackRate":1.0}"#).unwrap();
        let on_disk2: Value = serde_json::from_slice(&fs::read(state_path(&dir)).unwrap()).unwrap();
        assert_eq!(on_disk2["vid1"]["rotationDeg"], 90);
        let _ = fs::remove_dir_all(dir);
    }

    #[test]
    fn video_history_lists_newest_first_preserves_metadata_and_removes() {
        let dir = temp_dir();
        let now = now_secs();
        let expired = now.saturating_sub(RETENTION_SECS + 100);
        let seed = serde_json::json!({
            "expired_vid": { "positionSec": 10, "updatedAt": expired },
            "older_vid": { "positionSec": 20, "title": "Older", "updatedAt": now.saturating_sub(60) }
        });
        fs::write(state_path(&dir), serde_json::to_vec(&seed).unwrap()).unwrap();

        save_video_state(
            &dir,
            "fresh_vid",
            r#"{"positionSec":35,"durationSec":120,"title":"Fresh Title","author":"Channel A"}"#,
        )
        .unwrap();
        // Partial update with empty title must preserve existing title & author
        save_video_state(&dir, "fresh_vid", r#"{"positionSec":50,"title":"","author":""}"#).unwrap();

        let list: Vec<Value> = serde_json::from_str(&list_video_history(&dir)).unwrap();
        assert_eq!(list.len(), 2);
        assert_eq!(list[0]["videoId"], "fresh_vid");
        assert_eq!(list[0]["title"], "Fresh Title");
        assert_eq!(list[0]["author"], "Channel A");
        assert_eq!(list[0]["positionSec"], 50);
        assert_eq!(list[1]["videoId"], "older_vid");

        remove_video_history_item(&dir, "older_vid").unwrap();
        let list_after: Vec<Value> = serde_json::from_str(&list_video_history(&dir)).unwrap();
        assert_eq!(list_after.len(), 1);
        assert_eq!(list_after[0]["videoId"], "fresh_vid");

        clear_video_history(&dir).unwrap();
        let list_empty: Vec<Value> = serde_json::from_str(&list_video_history(&dir)).unwrap();
        assert!(list_empty.is_empty());
        let _ = fs::remove_dir_all(dir);
    }

    #[test]
    fn saved_videos_bookmarks_round_trip_and_remove() {
        let dir = temp_dir();
        assert!(!is_video_saved(&dir, "abc12345678"));
        save_video_bookmark(
            &dir,
            "abc12345678",
            r#"{"title":"Saved One","author":"Maker","url":"https://m.youtube.com/watch?v=abc12345678"}"#,
        )
        .unwrap();
        assert!(is_video_saved(&dir, "abc12345678"));

        save_video_bookmark(
            &dir,
            "def12345678",
            r#"{"title":"Saved Two","author":"Maker 2","url":"https://m.youtube.com/watch?v=def12345678"}"#,
        )
        .unwrap();
        let list: Vec<Value> = serde_json::from_str(&list_saved_videos(&dir)).unwrap();
        assert_eq!(list.len(), 2);

        remove_video_bookmark(&dir, "abc12345678").unwrap();
        assert!(!is_video_saved(&dir, "abc12345678"));
        assert!(is_video_saved(&dir, "def12345678"));
        let _ = fs::remove_dir_all(dir);
    }
}
