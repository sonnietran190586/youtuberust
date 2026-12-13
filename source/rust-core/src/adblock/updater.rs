use std::path::Path;
use std::sync::Arc;
use std::time::{Duration, SystemTime, UNIX_EPOCH};

use reqwest::header::{ETAG, IF_MODIFIED_SINCE, IF_NONE_MATCH, LAST_MODIFIED};
use reqwest::StatusCode;

use super::{build_engine, collect_active_lists, AdblockState, FilterMetadata};

const UPDATE_INTERVAL_SECS: u64 = 6 * 60 * 60;
const METADATA_FILE: &str = "metadata.json";
const MAX_LIST_BYTES: usize = 20 * 1024 * 1024;

pub struct FilterSource {
    pub file_name: &'static str,
    pub label: &'static str,
    pub url: &'static str,
    pub default_enabled: bool,
}

const UBLOCK_SOURCES: &[FilterSource] = &[
    FilterSource {
        file_name: "uAssets_filters.txt",
        label: "uAssets Filters",
        url: "https://raw.githubusercontent.com/uBlockOrigin/uAssets/master/filters/filters.txt",
        default_enabled: true,
    },
    FilterSource {
        file_name: "uAssets_quick_fixes.txt",
        label: "uAssets Quick Fixes",
        url: "https://raw.githubusercontent.com/uBlockOrigin/uAssets/master/filters/quick-fixes.txt",
        default_enabled: true,
    },
    FilterSource {
        file_name: "uAssets_privacy.txt",
        label: "uAssets Privacy",
        url: "https://raw.githubusercontent.com/uBlockOrigin/uAssets/master/filters/privacy.txt",
        default_enabled: true,
    },
    FilterSource {
        file_name: "uAssets_badware.txt",
        label: "uAssets Badware (nặng / mở rộng)",
        url: "https://raw.githubusercontent.com/uBlockOrigin/uAssets/master/filters/badware.txt",
        default_enabled: false,
    },
    FilterSource {
        file_name: "uAssets_unbreak.txt",
        label: "uAssets Unbreak",
        url: "https://raw.githubusercontent.com/uBlockOrigin/uAssets/master/filters/unbreak.txt",
        default_enabled: true,
    },
    FilterSource {
        file_name: "uAssets_resource_abuse.txt",
        label: "uAssets Resource Abuse (mở rộng)",
        url: "https://raw.githubusercontent.com/uBlockOrigin/uAssets/master/filters/resource-abuse.txt",
        default_enabled: false,
    },
    FilterSource {
        file_name: "easylist.txt",
        label: "EasyList (nặng / mở rộng)",
        url: "https://easylist.to/easylist/easylist.txt",
        default_enabled: false,
    },
    FilterSource {
        file_name: "easyprivacy.txt",
        label: "EasyPrivacy (nặng / mở rộng)",
        url: "https://easylist.to/easylist/easyprivacy.txt",
        default_enabled: false,
    },
    FilterSource {
        file_name: "peter_lowe.txt",
        label: "Peter Lowe's Ad & Tracking List",
        url: "https://pgl.yoyo.org/adservers/serverlist.php?hostformat=adblockplus&showintro=1&mimetype=plaintext",
        default_enabled: false,
    },
    FilterSource {
        file_name: "uAssets_annoyances.txt",
        label: "uAssets Annoyances (mở rộng)",
        url: "https://raw.githubusercontent.com/uBlockOrigin/uAssets/master/filters/annoyances-others.txt",
        default_enabled: false,
    },
    FilterSource {
        file_name: "uAssets_annoyances_cookies.txt",
        label: "uAssets Cookie Notices (mở rộng)",
        url: "https://raw.githubusercontent.com/uBlockOrigin/uAssets/master/filters/annoyances-cookies.txt",
        default_enabled: false,
    },
    FilterSource {
        file_name: "adguard_mobile.txt",
        label: "AdGuard Mobile Ads",
        url: "https://filters.adtidy.org/extension/ublock/filters/11.txt",
        default_enabled: true,
    },
    FilterSource {
        file_name: "adguard_annoyances.txt",
        label: "AdGuard Annoyances (4 MB / nặng)",
        url: "https://filters.adtidy.org/extension/ublock/filters/14.txt",
        default_enabled: false,
    },
    FilterSource {
        file_name: "abpvn.txt",
        label: "ABPVN (Quảng cáo Việt Nam)",
        url: "https://raw.githubusercontent.com/abpvn/abpvn/master/filter/abpvn_ublock.txt",
        default_enabled: true,
    },
];

pub fn list_catalog() -> &'static [FilterSource] {
    UBLOCK_SOURCES
}

fn now_epoch() -> u64 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.as_secs())
        .unwrap_or(0)
}

pub fn read_metadata(filters_dir: &Path) -> Option<FilterMetadata> {
    let path = filters_dir.join(METADATA_FILE);
    let raw = std::fs::read_to_string(path).ok()?;
    serde_json::from_str(&raw).ok()
}

pub(crate) fn write_metadata(filters_dir: &Path, meta: &FilterMetadata) -> Result<(), String> {
    std::fs::create_dir_all(filters_dir).map_err(|e| e.to_string())?;
    let json = serde_json::to_string_pretty(meta).map_err(|e| e.to_string())?;
    std::fs::write(filters_dir.join(METADATA_FILE), json).map_err(|e| e.to_string())
}

/// Spawn a background loop on the Tokio runtime that first hydrates disk lists async and keeps uAssets fresh.
pub fn spawn_auto_updater(
    runtime: &tokio::runtime::Runtime,
    state: Arc<AdblockState>,
    filters_dir: std::path::PathBuf,
) {
    runtime.spawn(async move {
        // Let WebView cold-start page load & JS parse finish first without CPU/I/O contention.
        tokio::time::sleep(Duration::from_secs(4)).await;
        let dir_for_disk = filters_dir.clone();
        let enabled_snap = state.enabled_lists_snapshot();
        let custom_snap = state.custom_lists_snapshot();
        if let Ok((engine, rule_lines, loaded_sources)) = tokio::task::spawn_blocking(move || {
            let (lists, loaded_sources) =
                collect_active_lists(&dir_for_disk, &enabled_snap, &custom_snap);
            let (engine, rule_lines) = build_engine(&lists);
            (engine, rule_lines, loaded_sources)
        })
        .await
        {
            let mut meta = state.metadata_snapshot();
            meta.active_rule_lines = rule_lines;
            meta.loaded_sources = loaded_sources;
            state.swap_engine(engine, meta);
        }

        let initial_stale = {
            let meta = state.metadata_snapshot();
            let age = now_epoch().saturating_sub(meta.last_updated_epoch);
            meta.last_updated_epoch == 0 || age >= UPDATE_INTERVAL_SECS
        };

        if initial_stale {
            // Delay network filter downloads so they never compete with initial YouTube playback.
            tokio::time::sleep(Duration::from_secs(20)).await;
            if let Err(err) = update_filters_now(&state, &filters_dir).await {
                state.set_last_error(Some(err));
            }
        }

        let mut ticker = tokio::time::interval(Duration::from_secs(UPDATE_INTERVAL_SECS));
        ticker.tick().await;
        loop {
            ticker.tick().await;
            if let Err(err) = update_filters_now(&state, &filters_dir).await {
                state.set_last_error(Some(err));
            }
        }
    });
}

async fn read_response_bounded(
    mut resp: reqwest::Response,
    max_bytes: usize,
) -> Result<Vec<u8>, String> {
    if let Some(len) = resp.content_length() {
        if len > max_bytes as u64 {
            return Err(format!("exceeds {} bytes limit (content-length={})", max_bytes, len));
        }
    }
    let mut buf = Vec::new();
    while let Some(chunk) = resp.chunk().await.map_err(|e| e.to_string())? {
        if buf.len().saturating_add(chunk.len()) > max_bytes {
            return Err(format!("exceeds {} bytes limit", max_bytes));
        }
        buf.extend_from_slice(&chunk);
    }
    Ok(buf)
}

/// Download enabled uBlock Origin uAssets + EasyList/EasyPrivacy + custom lists using ETag caching, then hot-swap Engine.
pub async fn update_filters_now(
    state: &AdblockState,
    filters_dir: &Path,
) -> Result<String, String> {
    tokio::fs::create_dir_all(filters_dir)
        .await
        .map_err(|e| e.to_string())?;

    let client = reqwest::Client::builder()
        .https_only(true)
        .timeout(Duration::from_secs(25))
        .user_agent("YoutubeRustAndroid/0.1 (adblock-rust uAssets updater)")
        .build()
        .map_err(|e| e.to_string())?;

    let mut meta = state.metadata_snapshot();
    let enabled_lists = state.enabled_lists_snapshot();
    let custom_lists = state.custom_lists_snapshot();
    let mut targets: Vec<(String, String)> = UBLOCK_SOURCES
        .iter()
        .map(|s| (s.file_name.to_string(), s.url.to_string()))
        .collect();
    for custom in &custom_lists {
        targets.push((custom.file_name.clone(), custom.url.clone()));
    }

    let mut updated_count = 0usize;
    let mut errors = Vec::new();

    for (file_name, url) in targets {
        if !enabled_lists.contains(&file_name) {
            continue;
        }
        let dest_path = filters_dir.join(&file_name);
        let mut req = client.get(&url);
        if dest_path.exists() {
            if let Some(etag) = meta.etags.get(&file_name) {
                req = req.header(IF_NONE_MATCH, etag);
            }
            if let Some(lm) = meta.last_modified.get(&file_name) {
                req = req.header(IF_MODIFIED_SINCE, lm);
            }
        }

        match req.send().await {
            Ok(resp) => {
                if resp.status() == StatusCode::NOT_MODIFIED {
                    continue;
                }
                if !resp.status().is_success() {
                    errors.push(format!("{}: HTTP {}", file_name, resp.status()));
                    continue;
                }
                let next_etag = resp
                    .headers()
                    .get(ETAG)
                    .and_then(|v| v.to_str().ok())
                    .map(|s| s.to_string());
                let next_lm = resp
                    .headers()
                    .get(LAST_MODIFIED)
                    .and_then(|v| v.to_str().ok())
                    .map(|s| s.to_string());

                match read_response_bounded(resp, MAX_LIST_BYTES).await {
                    Ok(bytes) => {
                        let body = String::from_utf8_lossy(&bytes);
                        if body.trim().is_empty() {
                            errors.push(format!("{}: empty body", file_name));
                            continue;
                        }
                        let tmp_path = filters_dir.join(format!("{}.tmp", file_name));
                        if let Err(e) = tokio::fs::write(&tmp_path, body.as_bytes()).await {
                            let _ = tokio::fs::remove_file(&tmp_path).await;
                            errors.push(format!("{}: {}", file_name, e));
                            continue;
                        }
                        if let Err(e) = tokio::fs::rename(&tmp_path, &dest_path).await {
                            let _ = tokio::fs::remove_file(&tmp_path).await;
                            errors.push(format!("{}: {}", file_name, e));
                            continue;
                        }
                        if let Some(etag) = next_etag {
                            meta.etags.insert(file_name.clone(), etag);
                        }
                        if let Some(lm) = next_lm {
                            meta.last_modified.insert(file_name.clone(), lm);
                        }
                        updated_count += 1;
                    }
                    Err(e) => errors.push(format!("{}: {}", file_name, e)),
                }
            }
            Err(e) => errors.push(format!("{}: {}", file_name, e)),
        }
    }

    let filters_dir_owned = filters_dir.to_path_buf();
    let enabled_snapshot = state.enabled_lists_snapshot();
    let custom_snapshot = state.custom_lists_snapshot();
    let (engine, rule_lines, loaded_sources) = tokio::task::spawn_blocking(move || {
        let (lists, loaded_sources) =
            collect_active_lists(&filters_dir_owned, &enabled_snapshot, &custom_snapshot);
        let (engine, rule_lines) = build_engine(&lists);
        (engine, rule_lines, loaded_sources)
    })
    .await
    .map_err(|e| e.to_string())?;

    meta.last_updated_epoch = now_epoch();
    meta.active_rule_lines = rule_lines;
    meta.loaded_sources = loaded_sources;
    meta.last_error = if errors.is_empty() {
        None
    } else {
        Some(errors.join("; "))
    };

    write_metadata(filters_dir, &meta)?;
    state.swap_engine(engine, meta);

    Ok(format!(
        "updated={} lists, total_rules={}",
        updated_count, rule_lines
    ))
}
