//! # AERON Browser — Rust core
//!
//! This crate is the native core of the AERON Android browser. It wraps
//! [`adblock`](https://github.com/brave/adblock-rust) (Brave's ad-blocking
//! engine) and exposes a small, stable FFI surface to Kotlin through UniFFI.
//!
//! Design notes:
//! * The engine is built once from a set of raw filter-rule lines and then
//!   queried on every network request. Building is relatively expensive, so
//!   callers should construct a single [`AdblockEngine`] and reuse it.
//! * Whitelisting is handled inside the engine (a per-host allow-set) so that
//!   re-building the whole engine is not required when a site is allowed.
//! * All public types are `Send + Sync` so they are safe to share across the
//!   UniFFI FFI boundary (which may call methods from background threads).

// UniFFI-exported methods must take owned `String` (the UDL `string` type maps
// to `String`), but in most cases we only read them. Clippy's
// `needless_pass_by_value` would otherwise fail the build under `-D warnings`.
#![allow(clippy::needless_pass_by_value)]
// The UniFFI-generated scaffolding (included via `include_scaffolding!`) trips
// several `clippy::all` lints we cannot edit. Allow them crate-wide so that
// `cargo clippy -D warnings` (run in CI) only flags our own code.
#![allow(clippy::let_and_return)]
#![allow(clippy::too_many_arguments)]
#![allow(clippy::missing_safety_doc)]
#![allow(clippy::should_implement_trait)]
#![allow(clippy::wrong_self_convention)]
#![allow(clippy::new_ret_no_self)]
#![allow(clippy::not_unsafe_ptr_arg_deref)]
#![allow(clippy::missing_panics_doc)]
#![allow(clippy::missing_errors_doc)]
#![allow(clippy::unnecessary_wraps)]
#![allow(clippy::type_complexity)]
// Further `clippy::all` lints the UniFFI scaffolding is known to trip; allowing
// them crate-wide keeps `-D warnings` focused on our own code.
#![allow(clippy::derive_partial_eq_without_eq)]
#![allow(clippy::extra_unused_lifetimes)]
#![allow(clippy::needless_lifetimes)]
#![allow(clippy::cloned_instead_of_copied)]
// UniFFI's generated scaffolding emits a doc comment followed by a blank line
// before the metadata const, which trips this lint under `-D warnings`.
#![allow(clippy::empty_line_after_doc_comments)]

use std::collections::{HashMap, HashSet};
use std::sync::RwLock;
use std::sync::RwLockReadGuard;
use std::sync::RwLockWriteGuard;

// URL utilities (normalization, host extraction, search engines, tracking-param
// stripping) — ported from the old Kotlin `UrlUtils` / `SearchEngine`. The
// `SearchEngine` record is re-exported at the crate root so UniFFI (UDL mode)
// can resolve it by name.
mod session;
pub use crate::session::{
    Action, BackAction, BrowserSession, Effect, PipState, TabGroup, TabSection, TabState,
    UiState, Update,
};

mod url;
pub use crate::url::SearchEngine;

// QR matrix generation for the page-QR dialog (v0.7.0 PR3). Rust builds the
// module matrix; Kotlin only draws it.
mod qr;
mod video;
mod permissions;
pub use crate::qr::QrMatrix;

// Persistent on-disk storage (history, bookmarks, settings, adblock whitelist)
// backed by rusqlite. Replaces the old Android Room / DataStore layer.
mod storage;
pub use crate::storage::{BookmarkRow, HistoryRow, Storage, StorageError, SuggestionRow};

// Vietnamese-first text utilities (diacritic stripping, Telex input method,
// fuzzy matching). Internal to the core; shared by the URL / search / history
// layers rather than exposed directly over the FFI.
pub mod text;

/// Result of evaluating a single network request.
///
/// Mirrors the UniFFI `BlockerResult` dictionary declared in `aeron_core.udl`.
#[derive(Debug, Clone)]
pub struct BlockerResult {
    pub matched: bool,
    pub important: bool,
}

/// One downloadable filter list (v0.6.2). Mirrors the UDL dictionary.
#[derive(Debug, Clone)]
pub struct FilterListInfo {
    pub id: String,
    pub name: String,
    pub url: String,
    pub hosts_format: bool,
}

/// A list file on disk to load (v0.6.2). Mirrors the UDL dictionary.
#[derive(Debug, Clone)]
pub struct FilterFile {
    pub id: String,
    pub path: String,
}

/// Per-list load outcome (v0.6.2). Mirrors the UDL dictionary.
#[derive(Debug, Clone)]
pub struct ListLoadResult {
    pub id: String,
    pub rules: i64,
    pub error: String,
}

/// Blocked-request count for one request domain on a page (v0.6.2).
#[derive(Debug, Clone)]
pub struct BlockedDomain {
    pub domain: String,
    pub count: i64,
}

/// One cache entry as reported by Kotlin (v0.6.2 PR3): the Rust core only
/// ever receives `{name, size, last_used_ms}` triples and decides totals /
/// evictions; all directory walking stays on the platform side.
#[derive(Debug, Clone)]
pub struct CacheEntry {
    pub name: String,
    pub size: i64,
    pub last_used_ms: i64,
}

/// Engine counters for the in-app diagnostics (v0.6.3 PR2): requests that
/// reached matching (`inspected`) and requests blocked so far (`blocked`).
#[derive(Debug, Clone)]
pub struct EngineStats {
    pub inspected: i64,
    pub blocked: i64,
}

/// Serialized-engine cache format version (v0.6.2 PR3). Bump when the cache
/// layout or the adblock engine version changes.
const ENGINE_CACHE_VERSION: u32 = 1;

/// Static filter-list registry (v0.6.2): (id, display name, URL, hosts-format).
/// The "custom" entry's URL is filled from the user setting at call time.
const FILTER_LISTS: &[(&str, &str, &str, bool)] = &[
    ("easylist", "EasyList", "https://easylist.to/easylist/easylist.txt", false),
    ("easyprivacy", "EasyPrivacy", "https://easylist.to/easylist/easyprivacy.txt", false),
    ("ublock-ads", "uBlock filters (Ads)", "https://raw.githubusercontent.com/uBlockOrigin/uAssets/master/filters/filters.txt", false),
    ("ublock-privacy", "uBlock filters (Privacy)", "https://raw.githubusercontent.com/uBlockOrigin/uAssets/master/filters/privacy.txt", false),
    ("ublock-unbreak", "uBlock filters (Unbreak)", "https://raw.githubusercontent.com/uBlockOrigin/uAssets/master/filters/unbreak.txt", false),
    ("ublock-badware", "uBlock filters (Badware)", "https://raw.githubusercontent.com/uBlockOrigin/uAssets/master/filters/badware.txt", false),
    ("abpvn", "ABPVN (Vietnamese)", "https://raw.githubusercontent.com/abpvn/abpvn/master/filter/abpvn.txt", false),
    ("adguard-base", "AdGuard Base", "https://filters.adtidy.org/extension/ublock/filters/2.txt", false),
    ("peterlowe", "Peter Lowe's Ad servers", "http://pgl.yoyo.org/adservers/serverlist.php?hostformat=hosts&showdetail=false&mimetype=plaintext&useip=0", true),
    ("custom", "Custom list", "", false),
];

/// Registry entries with the custom URL applied (v0.6.2).
pub fn filter_lists(custom_url: String) -> Vec<FilterListInfo> {
    FILTER_LISTS
        .iter()
        .map(|(id, name, url, hosts)| FilterListInfo {
            id: id.to_string(),
            name: name.to_string(),
            url: if *id == "custom" { custom_url.clone() } else { url.to_string() },
            hosts_format: *hosts,
        })
        .collect()
}

/// List ids enabled by a preset (v0.6.2; lang-aware since v0.6.3).
/// "balanced" (and unknown values) enable the defaults, with ABPVN only
/// for Vietnamese locales (`lang` starting with "vi"); "strong" adds every
/// built-in list; "custom" enables nothing by itself (manual toggles kept).
pub fn preset_list_ids(preset: String, lang: String) -> Vec<String> {
    match preset.as_str() {
        "strong" => FILTER_LISTS
            .iter()
            .filter(|(id, _, _, _)| *id != "custom")
            .map(|(id, _, _, _)| id.to_string())
            .collect(),
        "custom" => Vec::new(),
        _ => {
            let mut v: Vec<String> = ["easylist", "easyprivacy", "ublock-ads"]
                .iter()
                .map(|s| s.to_string())
                .collect();
            if lang.to_lowercase().starts_with("vi") {
                v.push("abpvn".to_string());
            }
            v
        }
    }
}

/// Convert one hosts-file line (`0.0.0.0 domain`) to an adblock rule (v0.6.2).
fn hosts_to_rule(line: &str) -> Option<String> {
    let mut parts = line.split_whitespace();
    let ip = parts.next()?;
    if ip != "0.0.0.0" && ip != "127.0.0.1" {
        return None;
    }
    let dom = parts.next()?;
    if dom.contains('.') && !dom.contains('/') && !dom.starts_with('#') {
        Some(format!("||{}^", dom.trim_end_matches('.')))
    } else {
        None
    }
}

/// A thread-safe ad-blocking engine.
///
/// Internally it holds an `adblock::Engine` behind an `RwLock` (many parallel
/// `check_network` calls only need a read lock; the engine is built once) and
/// the whitelist behind its own `RwLock`, plus per-page blocked-request
/// counters. Every lock recovers from poisoning instead of panicking, because a
/// panic would cross the UniFFI FFI boundary and abort the app.
pub struct AdblockEngine {
    inner: RwLock<adblock::Engine>,
    whitelist: RwLock<HashSet<String>>,
    // Per-page (source host) blocked-request counters. `blocked_count()` sums
    // them for a total; `blocked_count_for(host)` reports a single page.
    blocked: RwLock<HashMap<String, u64>>,
    // Blocked counts per (source host, request host) for the shield panel.
    blocked_domains: RwLock<HashMap<String, HashMap<String, u64>>>,
    // Cosmetic filtering master switch (v0.6.2); default on.
    cosmetic_enabled: RwLock<bool>,
    // Requests that reached engine matching since the last reset (v0.6.3).
    inspected: std::sync::atomic::AtomicU64,
}

impl AdblockEngine {
    /// Build the underlying `adblock::Engine` from raw rule lines. Shared by
    /// `new` and the reload paths so all of them validate rules identically.
    fn build_engine(rules: &[String]) -> adblock::Engine {
        let mut filter_set = adblock::lists::FilterSet::new(true);
        let joined = rules.join("\n");
        // adblock-rust 0.8: `add_filter_list` takes `(&str, ParseOptions)`.
        filter_set.add_filter_list(&joined, adblock::lists::ParseOptions::default());
        adblock::Engine::from_filter_set(filter_set, true)
    }

    /// Build an engine from raw filter-rule lines.
    ///
    /// Each entry of `rules` is a single line of an EasyList / uBlock Origin
    /// compatible filter list. Lines that fail to parse are silently ignored
    /// by `adblock-rust` (it logs a warning and continues), which keeps a
    /// single malformed rule from breaking the whole engine.
    pub fn new(rules: Vec<String>) -> Self {
        Self {
            inner: RwLock::new(Self::build_engine(&rules)),
            whitelist: RwLock::new(HashSet::new()),
            blocked: RwLock::new(HashMap::new()),
            blocked_domains: RwLock::new(HashMap::new()),
            cosmetic_enabled: RwLock::new(true),
            inspected: std::sync::atomic::AtomicU64::new(0),
        }
    }

    /// Read-lock the engine, recovering from a poisoned lock instead of
    /// panicking (a panic would cross the FFI boundary and abort the app).
    fn engine(&self) -> RwLockReadGuard<'_, adblock::Engine> {
        match self.inner.read() {
            Ok(g) => g,
            Err(p) => p.into_inner(),
        }
    }

    /// Read-lock the whitelist (see [`Self::engine`] for the poison rationale).
    fn whitelist_read(&self) -> RwLockReadGuard<'_, HashSet<String>> {
        match self.whitelist.read() {
            Ok(g) => g,
            Err(p) => p.into_inner(),
        }
    }

    /// Write-lock the whitelist.
    fn whitelist_write(&self) -> RwLockWriteGuard<'_, HashSet<String>> {
        match self.whitelist.write() {
            Ok(g) => g,
            Err(p) => p.into_inner(),
        }
    }

    /// Evaluate a network request. Returns whether it should be blocked.
    ///
    /// The whitelist is checked first: if the request's `source_url` host (or
    /// any of its parent domains) is whitelisted, the request is always
    /// allowed regardless of the rules.
    ///
    /// Note: the UniFFI UDL `string` type maps to an owned `String`, so these
    /// parameters are `String` (not `&str`) to match the generated scaffolding.
    pub fn check_network(
        &self,
        url: String,
        source_url: String,
        request_type: String,
    ) -> BlockerResult {
        {
            let wl = self.whitelist_read();
            if is_whitelisted_host(&source_url, &wl) {
                return BlockerResult {
                    matched: false,
                    important: false,
                };
            }
        }

        // Never block a main-frame navigation (v0.6.2): the Kotlin side also
        // bypasses isForMainFrame; this is the Rust-side guarantee.
        if request_type == "document" {
            return BlockerResult { matched: false, important: false };
        }
        self.inspected
            .fetch_add(1, std::sync::atomic::Ordering::Relaxed);
        // Build a `Request`. If the URL cannot be parsed we allow the request
        // through rather than risk silently blocking legitimate traffic.
        let request = match adblock::request::Request::new(&url, &source_url, &request_type) {
            Ok(r) => r,
            Err(_) => return BlockerResult { matched: false, important: false },
        };
        // Parallel requests only need a read lock on the engine.
        let result = {
            let engine = self.engine();
            engine.check_network_request(&request)
        };

        // A request is blocked when a blocking rule matched AND no exception
        // (`@@`) rule matched. `matched`/`exception` are stable across all
        // 0.8.x releases.
        let matched = result.matched && result.exception.is_none();
        if matched {
            let host = match ::url::Url::parse(&source_url)
                .ok()
                .and_then(|u| u.host_str().map(str::to_string))
            {
                Some(h) => normalize_host(&h),
                None => normalize_host(&source_url),
            };
            let mut counts = self.blocked.write().unwrap_or_else(|p| p.into_inner());
            *counts.entry(host.clone()).or_insert(0) += 1;
            drop(counts);
            // Per-domain breakdown for the shield panel (bounded growth).
            if let Some(rh) = ::url::Url::parse(&url).ok().and_then(|u| u.host_str().map(str::to_string)) {
                let rh = normalize_host(&rh);
                let mut doms = self.blocked_domains.write().unwrap_or_else(|p| p.into_inner());
                let entry = doms.entry(host).or_default();
                if entry.len() < 256 || entry.contains_key(&rh) {
                    *entry.entry(rh).or_insert(0) += 1;
                }
            }
        }
        BlockerResult {
            matched,
            important: result.important,
        }
    }

    pub fn add_to_whitelist(&self, domain: String) {
        self.whitelist_write().insert(normalize_host(&domain));
    }

    pub fn remove_from_whitelist(&self, domain: String) {
        self.whitelist_write().remove(&normalize_host(&domain));
    }

    pub fn is_whitelisted(&self, domain: String) -> bool {
        let wl = self.whitelist_read();
        is_whitelisted_host(&domain, &wl)
    }

    /// Total blocked requests across all pages.
    pub fn blocked_count(&self) -> i64 {
        let counts = self.blocked.read().unwrap_or_else(|p| p.into_inner());
        counts.values().sum::<u64>() as i64
    }

    /// Blocked requests for a single page, keyed by its source host.
    pub fn blocked_count_for(&self, host: String) -> i64 {
        let h = normalize_host(&host);
        let counts = self.blocked.read().unwrap_or_else(|p| p.into_inner());
        *counts.get(&h).unwrap_or(&0) as i64
    }

    pub fn reset_stats(&self) {
        self.inspected
            .store(0, std::sync::atomic::Ordering::Relaxed);
        self.blocked_domains.write().unwrap_or_else(|p| p.into_inner()).clear();
        let mut counts = self.blocked.write().unwrap_or_else(|p| p.into_inner());
        counts.clear();
    }

    /// Rebuild the engine from the given list files (v0.6.2). Each file is
    /// validated on its own: blank/comment lines are skipped, hosts-format
    /// lines are converted to `||domain^` rules, and `$popup` rules are
    /// stripped when `block_popups` is false. A file that is missing or has
    /// no usable rules reports an error and contributes nothing; if EVERY
    /// file fails the previous engine is kept untouched. An empty `files`
    /// list (all lists disabled) builds an empty engine. The whitelist is
    /// preserved; per-page counters are reset on a successful rebuild.
    pub fn reload_from_files(&self, files: Vec<FilterFile>, block_popups: bool) -> Vec<ListLoadResult> {
        let mut results: Vec<ListLoadResult> = Vec::new();
        let mut all_rules: Vec<String> = Vec::new();
        for f in &files {
            let text = match std::fs::read_to_string(&f.path) {
                Ok(t) => t,
                Err(_) => {
                    results.push(ListLoadResult { id: f.id.clone(), rules: 0, error: "missing".to_string() });
                    continue;
                }
            };
            let mut converted: Vec<String> = Vec::new();
            for raw in text.lines() {
                let line = raw.trim();
                if line.is_empty() || line.starts_with('!') || line.starts_with('[')
                    || (line.starts_with('#') && !line.starts_with("##") && !line.starts_with("#@#"))
                {
                    continue;
                }
                if !block_popups && line.contains("$popup") {
                    continue;
                }
                match hosts_to_rule(line) {
                    Some(rule) => converted.push(rule),
                    None => converted.push(line.to_string()),
                }
            }
            if converted.is_empty() {
                results.push(ListLoadResult { id: f.id.clone(), rules: 0, error: "empty".to_string() });
            } else {
                results.push(ListLoadResult { id: f.id.clone(), rules: converted.len() as i64, error: String::new() });
                all_rules.extend(converted);
            }
        }
        if all_rules.is_empty() && !files.is_empty() {
            // Every enabled list failed validation: keep the previous engine
            // so a corrupt download cannot silently disable protection.
            return results;
        }
        let engine = Self::build_engine(&all_rules);
        {
            let mut g = self.inner.write().unwrap_or_else(|p| p.into_inner());
            *g = engine;
        }
        self.blocked.write().unwrap_or_else(|p| p.into_inner()).clear();
        self.blocked_domains.write().unwrap_or_else(|p| p.into_inner()).clear();
        results
    }

    /// Cosmetic CSS for `url` (v0.6.2): hide selectors as
    /// `selector{display:none!important}` rules, capped at 32 KiB. Empty
    /// when cosmetic filtering is off, the page is generic-hide, or no
    /// cosmetic rules apply.
    pub fn cosmetic_css(&self, url: String) -> String {
        let on = match self.cosmetic_enabled.read() {
            Ok(g) => *g,
            Err(p) => *p.into_inner(),
        };
        if !on {
            return String::new();
        }
        let res = self.engine().url_cosmetic_resources(&url);
        if res.generichide {
            return String::new();
        }
        let mut css = String::new();
        for sel in &res.hide_selectors {
            css.push_str(sel);
            css.push_str("{display:none!important}\n");
            if css.len() >= 32768 {
                break;
            }
        }
        if css.len() > 32768 {
            let mut n = 32768;
            while !css.is_char_boundary(n) {
                n -= 1;
            }
            css.truncate(n);
        }
        css
    }

    /// Toggle cosmetic filtering (v0.6.2). Persisted by the caller.
    /// Generic cosmetic CSS for the classes/ids actually present on the
    /// page (v0.6.3 PR2): `##.class` / `##id` rules only apply when the page
    /// uses them, honouring `#@#` exceptions and `$generichide`; capped at
    /// 32 KiB like `cosmetic_css`. Empty when cosmetic filtering is off.
    pub fn cosmetic_generic_css(
        &self,
        url: String,
        classes: Vec<String>,
        ids: Vec<String>,
    ) -> String {
        let on = match self.cosmetic_enabled.read() {
            Ok(g) => *g,
            Err(p) => *p.into_inner(),
        };
        if !on {
            return String::new();
        }
        let engine = self.engine();
        // adblock-rust's get_host_domain slicing can panic on IP-literal
        // hosts (observed via UniFFI); for IP pages skip host resources.
        let host = url
            .split("://")
            .nth(1)
            .unwrap_or("")
            .split(['/', '?', '#'])
            .next()
            .unwrap_or("")
            .rsplit('@')
            .next()
            .unwrap_or("");
        let host = host.strip_prefix('[').and_then(|h| h.split(']').next()).unwrap_or(host);
        let host = host.split(':').next().unwrap_or(host);
        let is_ip = host.parse::<std::net::IpAddr>().is_ok();
        let mut exceptions: std::collections::HashSet<String> = std::collections::HashSet::new();
        if !is_ip {
            let res = engine.url_cosmetic_resources(&url);
            if res.generichide {
                return String::new();
            }
            exceptions = res.exceptions;
        }
        let mut selectors = engine.hidden_class_id_selectors(
            classes.iter().map(|s| s.as_str()),
            ids.iter().map(|s| s.as_str()),
            &exceptions,
        );
        // Stable CSS across calls: identical text makes the Kotlin-side
        // apply step a no-op (avoids style-mutation feedback loops).
        selectors.sort();
        let mut css = String::new();
        for sel in &selectors {
            css.push_str(sel);
            css.push_str("{display:none!important}\n");
            if css.len() >= 32768 {
                break;
            }
        }
        if css.len() > 32768 {
            let mut n = 32768;
            while !css.is_char_boundary(n) {
                n -= 1;
            }
            css.truncate(n);
        }
        css
    }

    pub fn set_cosmetic_enabled(&self, enabled: bool) {
        *self.cosmetic_enabled.write().unwrap_or_else(|p| p.into_inner()) = enabled;
    }

    /// Blocked request domains counted while viewing `host` (v0.6.2 shield
    /// panel), most-blocked first, capped at 50 rows.
    pub fn blocked_domains_for(&self, host: String) -> Vec<BlockedDomain> {
        let h = normalize_host(&host);
        let doms = self.blocked_domains.read().unwrap_or_else(|p| p.into_inner());
        let mut out: Vec<BlockedDomain> = doms
            .get(&h)
            .map_or_default(|m| m.iter().map(|(d, c)| BlockedDomain { domain: d.clone(), count: *c as i64 }).collect());
        out.sort_by(|a, b| b.count.cmp(&a.count).then_with(|| a.domain.cmp(&b.domain)));
        out.truncate(50);
        out
    }

    /// Cheap staleness check for the cached filter list. True when the file is
    /// missing or was modified more than `max_age_secs` ago — i.e. it is time to
    /// re-download it. The actual download stays on the Kotlin/platform side;
    /// this only decides *whether* to.
    pub fn needs_update(&self, cache_path: String, max_age_secs: i64) -> bool {
        let modified = match std::fs::metadata(&cache_path).and_then(|m| m.modified()) {
            Ok(t) => t,
            Err(_) => return true,
        };
        match std::time::SystemTime::now().duration_since(modified) {
            Ok(age) => age.as_secs() as i64 > max_age_secs,
            Err(_) => true,
        }
    }

    /// Diagnostics counters (v0.6.3 PR2): inspected requests and blocked
    /// total, for the in-app diagnostics section.
    pub fn engine_stats(&self) -> EngineStats {
        EngineStats {
            inspected: self.inspected.load(std::sync::atomic::Ordering::Relaxed) as i64,
            blocked: self.blocked_count(),
        }
    }

    /// Popup-window decision (v0.6.3 PR2): block `window.open` when popup
    /// blocking is on and the open was not triggered by a user gesture.
    /// `$popup` rules are consulted (and counted) via `check_network`.
    pub fn should_block_popup(
        &self,
        url: String,
        source_url: String,
        is_user_gesture: bool,
        block_popups: bool,
    ) -> bool {
        if !block_popups || is_user_gesture {
            return false;
        }
        let _popup_rule = self
            .check_network(url, source_url, "popup".to_string())
            .matched;
        true
    }

    /// Serialize the current compiled engine to `path` (v0.6.2 PR3), tagged
    /// with [ENGINE_CACHE_VERSION] and a hash of the enabled-list file set,
    /// so a later load can tell whether the cache still matches.
    pub fn save_engine_cache(&self, path: String, files: Vec<FilterFile>, block_popups: bool) -> bool {
        let payload = {
            let g = self.engine();
            match g.serialize_raw() {
                Ok(b) => b,
                Err(_) => return false,
            }
        };
        let mut buf = Vec::with_capacity(12 + payload.len());
        buf.extend_from_slice(&ENGINE_CACHE_VERSION.to_le_bytes());
        buf.extend_from_slice(&Self::cache_key(&files, block_popups).to_le_bytes());
        buf.extend_from_slice(&payload);
        std::fs::write(&path, buf).is_ok()
    }

    /// Load a previously serialized engine from `path` if its version and
    /// enabled-list hash still match `files` (v0.6.2 PR3). Returns false
    /// (engine untouched) on any mismatch/corruption; Kotlin then rebuilds
    /// from the list files and re-saves. Counters reset on a successful load.
    pub fn load_engine_cache(&self, path: String, files: Vec<FilterFile>, block_popups: bool) -> bool {
        let data = match std::fs::read(&path) {
            Ok(d) => d,
            Err(_) => return false,
        };
        if data.len() < 12 {
            return false;
        }
        let version = u32::from_le_bytes([data[0], data[1], data[2], data[3]]);
        let key = u64::from_le_bytes([
            data[4], data[5], data[6], data[7], data[8], data[9], data[10], data[11],
        ]);
        if version != ENGINE_CACHE_VERSION || key != Self::cache_key(&files, block_popups) {
            return false;
        }
        {
            let mut g = self.inner.write().unwrap_or_else(|p| p.into_inner());
            if g.deserialize(&data[12..]).is_err() {
                return false;
            }
        }
        self.blocked.write().unwrap_or_else(|p| p.into_inner()).clear();
        self.blocked_domains.write().unwrap_or_else(|p| p.into_inner()).clear();
        true
    }

    /// FNV-1a hash of the enabled-list set (id + file length + mtime) and
    /// the popups flag: any list-file change yields a different cache key.
    fn cache_key(files: &[FilterFile], block_popups: bool) -> u64 {
        let mut h: u64 = 0xcbf2_9ce4_8422_2325;
        let mut mix = |bytes: &[u8]| {
            for &b in bytes {
                h ^= b as u64;
                h = h.wrapping_mul(0x0000_0100_0000_01b3);
            }
        };
        mix(if block_popups { b"popups=1" } else { b"popups=0" });
        for f in files {
            mix(f.id.as_bytes());
            let meta = std::fs::metadata(&f.path);
            let len = meta.as_ref().map(|m| m.len()).unwrap_or(0);
            mix(&len.to_le_bytes());
            let nanos: u128 = meta
                .as_ref()
                .ok()
                .and_then(|m| m.modified().ok())
                .and_then(|t| t.duration_since(std::time::UNIX_EPOCH).ok())
                .map(|d| d.as_nanos())
                .unwrap_or(0);
            mix(&nanos.to_le_bytes());
        }
        h
    }
}

/// Lower-case and strip a leading `www.` for stable host comparison.
fn normalize_host(host: &str) -> String {
    let h = host.trim().to_lowercase();
    h.strip_prefix("www.").unwrap_or(&h).to_string()
}

/// True when `source` resolves to a whitelisted host or one of its parents.
fn is_whitelisted_host(source: &str, whitelist: &HashSet<String>) -> bool {
    let host = match ::url::Url::parse(source).ok().and_then(|u| u.host_str().map(str::to_string)) {
        Some(h) => normalize_host(&h),
        None => normalize_host(source),
    };
    if whitelist.contains(&host) {
        return true;
    }
    // Also match parent domains, e.g. whitelist "example.com" allows
    // "sub.example.com".
    whitelist
        .iter()
        .any(|d| host == *d || host.ends_with(&format!(".{d}")))
}

// --- URL utilities (ported from Kotlin UrlUtils / SearchEngine) ---
//
// These are exposed as top-level UniFFI namespace functions so the Kotlin UI
// layer carries no URL business logic of its own — it only forwards user input
// and renders the result. The implementation lives in `src/url.rs`.

pub fn search_engines() -> Vec<SearchEngine> {
    crate::url::search_engines()
}

pub fn search_url(engine_id: String, query: String) -> String {
    crate::url::search_url(&engine_id, &query)
}

pub fn looks_like_url(input: String) -> bool {
    crate::url::looks_like_url(&input)
}

pub fn normalize(input: String, engine_id: String) -> String {
    crate::url::normalize(&input, &engine_id)
}

pub fn host_of(input: String) -> Option<String> {
    crate::url::host_of(&input)
}

pub fn pretty_host(url: String) -> String {
    crate::url::pretty_host(&url)
}

pub fn display_host(input: String) -> String {
    crate::url::display_host(&input)
}

pub fn guess_request_type(url: String, accept: String, is_main_frame: bool, is_xhr: bool) -> String {
    crate::url::guess_request_type(&url, &accept, is_main_frame, is_xhr)
}

pub fn cache_mode_for(url: String, online: bool, incognito: bool, allow_saved: bool) -> String {
    crate::url::cache_mode_for(&url, online, incognito, allow_saved)
}

/// Total bytes of Kotlin-reported cache entries (v0.6.2 PR3).
pub fn cache_total_size(entries: Vec<CacheEntry>) -> i64 {
    entries.iter().map(|e| e.size).sum()
}

/// Names to delete so the remaining entries fit `cap_bytes`, oldest first
/// (v0.6.2 PR3). Empty when already under the cap.
pub fn cache_evictions(entries: Vec<CacheEntry>, cap_bytes: i64) -> Vec<String> {
    let mut sorted: Vec<&CacheEntry> = entries.iter().collect();
    sorted.sort_by_key(|e| e.last_used_ms);
    let mut total: i64 = entries.iter().map(|e| e.size).sum();
    let mut out = Vec::new();
    for e in sorted {
        if total <= cap_bytes {
            break;
        }
        total -= e.size;
        out.push(e.name.clone());
    }
    out
}

pub fn strip_tracking_params(input: String) -> String {
    crate::url::strip_tracking_params(&input)
}

pub fn is_https(input: String) -> bool {
    crate::url::is_https(&input)
}

/// Origin-security class for the site-info panel (v0.7.0): "https" | "http"
/// | "file" | "other". Kotlin localizes the returned code.
pub fn site_security(input: String) -> String {
    crate::url::site_security(&input)
}

/// Desktop/mobile User-Agent decision (v0.7.0): `desktop` false returns the
/// platform UA unchanged; true rewrites it to a desktop-shaped UA.
pub fn user_agent_for(mobile_ua: String, desktop: bool) -> String {
    crate::url::user_agent_for(&mobile_ua, desktop)
}

/// QR module matrix for `text` (v0.7.0 PR3): row-major dark/light modules
/// without the quiet zone; size 0 when the input cannot be encoded.
/// Whether PiP may be entered (v0.7.1): fullscreen + playing + setting on.
pub fn should_enter_pip(fullscreen: bool, playing: bool, setting_enabled: bool) -> bool {
    crate::video::should_enter_pip(fullscreen, playing, setting_enabled)
}

/// PiP flavour from fullscreen/playing/setting (v0.7.2): "fullscreen" |
/// "video_only" | "none" (Kotlin executes the platform side).
pub fn pip_mode(fullscreen: bool, playing: bool, setting_enabled: bool) -> String {
    crate::video::pip_mode(fullscreen, playing, setting_enabled)
}

/// Fullscreen orientation code from setting + video dims (v0.7.1):
/// `"landscape"` / `"portrait"` / `"unspecified"` (Kotlin maps to ActivityInfo).
pub fn orientation_for(setting: String, video_width: i32, video_height: i32) -> String {
    crate::video::orientation_for(&setting, video_width, video_height)
}

/// Playback-speed menu options for the fullscreen overlay (v0.7.2 PR3).
pub fn speed_options() -> Vec<f32> {
    crate::video::speed_options()
}

/// Whether a URL points straight at a media file (v0.7.2 PR3).
pub fn is_direct_media(url: String) -> bool {
    crate::url::is_direct_media(&url)
}

/// Canonical origin for permission keys (v0.7.2 PR4).
pub fn origin_of(url: String) -> String {
    crate::permissions::origin_of(&url)
}

/// Stored per-site decision: "allow" / "deny" / "ask" (v0.7.2 PR4).
pub fn permission_decision(serialized: String, origin: String, resource: String) -> String {
    crate::permissions::permission_decision(&serialized, &origin, &resource)
}

/// Rewrite the serialized permission store with one decision (v0.7.2 PR4).
pub fn permission_with_decision(
    serialized: String,
    origin: String,
    resource: String,
    decision: String,
) -> String {
    crate::permissions::permission_with_decision(&serialized, &origin, &resource, &decision)
}

/// Gesture level after a vertical swipe (v0.7.1): start + drag fraction,
/// clamped to [0, 1].
pub fn adjust_level(current: f32, delta_fraction: f32) -> f32 {
    crate::video::adjust_level(current, delta_fraction)
}

pub fn qr_matrix(text: String) -> QrMatrix {
    crate::qr::qr_matrix(&text)
}

// Wire the UniFFI scaffolding. The UDL file at `src/aeron_core.udl` describes
// the exact interface; this macro generates the C-compatible glue and embeds
// the metadata that `uniffi-bindgen` reads to produce the Kotlin bindings.
uniffi::include_scaffolding!("aeron_core");
