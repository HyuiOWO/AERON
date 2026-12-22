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
    Action, BackAction, BrowserSession, Effect, TabGroup, TabSection, TabState, UiState, Update,
};

mod url;
pub use crate::url::SearchEngine;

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
}

impl AdblockEngine {
    /// Build the underlying `adblock::Engine` from raw rule lines. Shared by
    /// `new` and `reload_from_file` so both paths validate rules identically.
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
            *counts.entry(host).or_insert(0) += 1;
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
        let mut counts = self.blocked.write().unwrap_or_else(|p| p.into_inner());
        counts.clear();
    }

    /// Rebuild the rule engine from an on-disk cache file (the filter list the
    /// Kotlin side downloaded). Blank lines and adblock comment/metadata lines
    /// (starting with `!`) are skipped as part of rule validation. Returns
    /// false (leaving the engine untouched) if the file is missing or unreadable.
    /// The whitelist is preserved; the per-page counters are reset.
    pub fn reload_from_file(&self, path: String) -> bool {
        let text = match std::fs::read_to_string(&path) {
            Ok(t) => t,
            Err(_) => return false,
        };
        let rules: Vec<String> = text
            .lines()
            .map(|l| l.trim().to_string())
            .filter(|l| !l.is_empty() && !l.starts_with('!'))
            .collect();
        let engine = Self::build_engine(&rules);
        {
            let mut g = self.inner.write().unwrap_or_else(|p| p.into_inner());
            *g = engine;
        }
        {
            let mut counts = self.blocked.write().unwrap_or_else(|p| p.into_inner());
            counts.clear();
        }
        true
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

pub fn strip_tracking_params(input: String) -> String {
    crate::url::strip_tracking_params(&input)
}

pub fn is_https(input: String) -> bool {
    crate::url::is_https(&input)
}

// Wire the UniFFI scaffolding. The UDL file at `src/aeron_core.udl` describes
// the exact interface; this macro generates the C-compatible glue and embeds
// the metadata that `uniffi-bindgen` reads to produce the Kotlin bindings.
uniffi::include_scaffolding!("aeron_core");
