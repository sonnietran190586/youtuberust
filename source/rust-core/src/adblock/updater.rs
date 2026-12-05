use std::path::Path;
use std::sync::Arc;
use std::time::{Duration, SystemTime, UNIX_EPOCH};

use reqwest::header::{ETAG, IF_MODIFIED_SINCE, IF_NONE_MATCH, LAST_MODIFIED};
use reqwest::StatusCode;

use super::{build_engine, collect_active_lists, AdblockState, FilterMetadata};

const UPDATE_INTERVAL_SECS: u64 = 6 * 60 * 60;
const METADATA_FILE: &str = "metadata.json";

pub struct FilterSource {
    pub file_name: &'static str,
    pub label: &'static str,
    pub url: &'static str,
}

const UBLOCK_SOURCES: &[FilterSource] = &[
    FilterSource {
        file_name: "uAssets_filters.txt",
        label: "uAssets Filters",
        url: "https://raw.githubusercontent.com/uBlockOrigin/uAssets/master/filters/filters.txt",
    },
    FilterSource {
        file_name: "uAssets_quick_fixes.txt",
        label: "uAssets Quick Fixes",
        url: "https://raw.githubusercontent.com/uBlockOrigin/uAssets/master/filters/quick-fixes.txt",
    },
    FilterSource {
        file_name: "uAssets_privacy.txt",
        label: "uAssets Privacy",
        url: "https://raw.githubusercontent.com/uBlockOrigin/uAssets/master/filters/privacy.txt",
    },
    FilterSource {
        file_name: "uAssets_badware.txt",
        label: "uAssets Badware",
        url: "https://raw.githubusercontent.com/uBlockOrigin/uAssets/master/filters/badware.txt",
    },
    FilterSource {
        file_name: "uAssets_unbreak.txt",
        label: "uAssets Unbreak",
        url: "https://raw.githubusercontent.com/uBlockOrigin/uAssets/master/filters/unbreak.txt",
    },
    FilterSource {
        file_name: "easylist.txt",
        label: "EasyList",
        url: "https://easylist.to/easylist/easylist.txt",
    },
    FilterSource {
        file_name: "easyprivacy.txt",
        label: "EasyPrivacy",
        url: "https://easylist.to/easylist/easyprivacy.txt",
    },
    FilterSource {
        file_name: "uAssets_annoyances.txt",
        label: "uAssets Annoyances",
        url: "https://raw.githubusercontent.com/uBlockOrigin/uAssets/master/filters/annoyances-others.txt",
    },
    FilterSource {
        file_name: "adguard_mobile.txt",
        label: "AdGuard Mobile Ads",
        url: "https://filters.adtidy.org/extension/ublock/filters/11.txt",
    },
    FilterSource {
        file_name: "abpvn.txt",
        label: "ABPVN (Quảng cáo Việt Nam)",
        url: "https://raw.githubusercontent.com/abpvn/abpvn/master/filter/abpvn_ublock.txt",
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

fn write_metadata(filters_dir: &Path, meta: &FilterMetadata) -> Result<(), String> {
    std::fs::create_dir_all(filters_dir).map_err(|e| e.to_string())?;
    let json = serde_json::to_string_pretty(meta).map_err(|e| e.to_string())?;
    std::fs::write(filters_dir.join(METADATA_FILE), json).map_err(|e| e.to_string())
}

/// Spawn a background loop on the Tokio runtime that keeps uBlock Origin uAssets fresh.
pub fn spawn_auto_updater(
    runtime: &tokio::runtime::Runtime,
    state: Arc<AdblockState>,
    filters_dir: std::path::PathBuf,
) {
    runtime.spawn(async move {
        let initial_stale = {
            let meta = state.metadata_snapshot();
            let age = now_epoch().saturating_sub(meta.last_updated_epoch);
            meta.last_updated_epoch == 0 || age >= UPDATE_INTERVAL_SECS
        };

        if initial_stale {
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

/// Download enabled uBlock Origin uAssets + EasyList/EasyPrivacy using ETag caching, then hot-swap Engine.
pub async fn update_filters_now(
    state: &AdblockState,
    filters_dir: &Path,
) -> Result<String, String> {
    tokio::fs::create_dir_all(filters_dir)
        .await
        .map_err(|e| e.to_string())?;

    let client = reqwest::Client::builder()
        .timeout(Duration::from_secs(25))
        .user_agent("YoutubeRustAndroid/0.1 (adblock-rust uAssets updater)")
        .build()
        .map_err(|e| e.to_string())?;

    let mut meta = state.metadata_snapshot();
    let enabled_lists = state.enabled_lists_snapshot();
    let mut updated_count = 0usize;
    let mut errors = Vec::new();

    for source in UBLOCK_SOURCES {
        if !enabled_lists.contains(source.file_name) {
            continue;
        }
        let dest_path = filters_dir.join(source.file_name);
        let mut req = client.get(source.url);
        if dest_path.exists() {
            if let Some(etag) = meta.etags.get(source.file_name) {
                req = req.header(IF_NONE_MATCH, etag);
            }
            if let Some(lm) = meta.last_modified.get(source.file_name) {
                req = req.header(IF_MODIFIED_SINCE, lm);
            }
        }

        match req.send().await {
            Ok(resp) => {
                if resp.status() == StatusCode::NOT_MODIFIED {
                    continue;
                }
                if !resp.status().is_success() {
                    errors.push(format!("{}: HTTP {}", source.file_name, resp.status()));
                    continue;
                }
                if let Some(etag) = resp.headers().get(ETAG).and_then(|v| v.to_str().ok()) {
                    meta.etags
                        .insert(source.file_name.to_string(), etag.to_string());
                }
                if let Some(lm) = resp
                    .headers()
                    .get(LAST_MODIFIED)
                    .and_then(|v| v.to_str().ok())
                {
                    meta.last_modified
                        .insert(source.file_name.to_string(), lm.to_string());
                }
                match resp.text().await {
                    Ok(body) if !body.is_empty() => {
                        let tmp_path = filters_dir.join(format!("{}.tmp", source.file_name));
                        if let Err(e) = tokio::fs::write(&tmp_path, &body).await {
                            errors.push(format!("{}: {}", source.file_name, e));
                            continue;
                        }
                        if let Err(e) = tokio::fs::rename(&tmp_path, &dest_path).await {
                            errors.push(format!("{}: {}", source.file_name, e));
                            continue;
                        }
                        updated_count += 1;
                    }
                    Ok(_) => errors.push(format!("{}: empty body", source.file_name)),
                    Err(e) => errors.push(format!("{}: {}", source.file_name, e)),
                }
            }
            Err(e) => errors.push(format!("{}: {}", source.file_name, e)),
        }
    }

    let filters_dir_owned = filters_dir.to_path_buf();
    let enabled_snapshot = state.enabled_lists_snapshot();
    let (engine, rule_lines, loaded_sources) = tokio::task::spawn_blocking(move || {
        let (lists, loaded_sources) = collect_active_lists(&filters_dir_owned, &enabled_snapshot);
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
