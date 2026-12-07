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

fn state_path(data_dir: &Path) -> PathBuf { data_dir.join("video_state.json") }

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
    let important_change = match prev {
        None => true,
        Some(old) => {
            old.get("rotationDeg") != state.get("rotationDeg")
                || old.get("playbackRate") != state.get("playbackRate")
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
}
