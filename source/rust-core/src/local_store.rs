use serde_json::{Map, Value};
use std::fs;
use std::path::{Path, PathBuf};
use std::time::{SystemTime, UNIX_EPOCH};

const MAX_STATE_BYTES: u64 = 10 * 1024 * 1024;
const RETENTION_SECS: u64 = 30 * 24 * 60 * 60;

fn state_path(data_dir: &Path) -> PathBuf { data_dir.join("video_state.json") }

fn write_atomic(path: &Path, bytes: &[u8]) -> Result<(), String> {
    let tmp = path.with_extension("json.tmp");
    fs::write(&tmp, bytes).map_err(|e| e.to_string())?;
    fs::rename(&tmp, path).map_err(|e| e.to_string())
}

pub fn load_video_state(data_dir: &Path, id: &str) -> String {
    let parsed = fs::read(state_path(data_dir)).ok()
        .and_then(|b| serde_json::from_slice::<Value>(&b).ok()).unwrap_or_else(|| Value::Object(Map::new()));
    parsed.get(id).cloned().unwrap_or(Value::Null).to_string()
}

pub fn save_video_state(data_dir: &Path, id: &str, payload: &str) -> Result<(), String> {
    if id.is_empty() || id.len() > 128 { return Err("invalid video id".into()); }
    let mut states = fs::read(state_path(data_dir)).ok()
        .and_then(|b| serde_json::from_slice::<Value>(&b).ok())
        .and_then(|v| v.as_object().cloned()).unwrap_or_default();
    let mut state: Value = serde_json::from_str(payload).map_err(|e| e.to_string())?;
    let obj = state.as_object_mut().ok_or("video state must be an object")?;
    obj.insert("updatedAt".into(), Value::from(now_secs()));
    states.insert(id.into(), state);
    let now = now_secs();
    states.retain(|_, v| v.get("updatedAt").and_then(Value::as_u64).map(|t| now.saturating_sub(t) <= RETENTION_SECS).unwrap_or(false));
    let path = state_path(data_dir);
    let mut encoded = serde_json::to_vec(&Value::Object(states.clone())).map_err(|e| e.to_string())?;
    while encoded.len() as u64 > MAX_STATE_BYTES && !states.is_empty() {
        let oldest = states.iter().min_by_key(|(_, v)| v.get("updatedAt").and_then(Value::as_u64).unwrap_or(0)).map(|(k, _)| k.clone());
        if let Some(key) = oldest { states.remove(&key); }
        encoded = serde_json::to_vec(&Value::Object(states.clone())).map_err(|e| e.to_string())?;
    }
    write_atomic(&path, &encoded)
}

pub fn save_report(data_dir: &Path, payload: &str) -> Result<String, String> {
    let dir = data_dir.join("diagnostics");
    fs::create_dir_all(&dir).map_err(|e| e.to_string())?;
    let stamp = SystemTime::now().duration_since(UNIX_EPOCH).unwrap_or_default().as_millis();
    let path = dir.join(format!("report-{stamp}.json"));
    let value: Value = serde_json::from_str(payload).map_err(|e| e.to_string())?;
    let bytes = serde_json::to_vec_pretty(&value).map_err(|e| e.to_string())?;
    fs::write(&path, bytes).map_err(|e| e.to_string())?;
    Ok(path.file_name().and_then(|n| n.to_str()).unwrap_or("report.json").to_string())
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
}
