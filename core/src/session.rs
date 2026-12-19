//! Tab, session, navigation and address-bar model for AERON Browser.
//!
//! This module ports the business logic that used to live in the Kotlin
//! `BrowserViewModel`, `SessionDataStore`/`SessionSerializer` (Gson) and
//! `NavigationPolicy`. The Kotlin UI layer now holds no tab/navigation state
//! of its own: it forwards events to a `BrowserSession` and renders the
//! `TabState` list it returns, executing the WebView side-effects (load,
//! goBack, …) itself.
//!
//! All methods take `&self` and mutate interior state behind a `Mutex`, so the
//! object is safe to share across the UniFFI FFI boundary (WebView callbacks
//! may arrive on background threads). No method panics: a poisoned lock is
//! recovered and out-of-range accesses fall back to safe defaults.

use std::sync::Mutex;
use std::sync::MutexGuard;
use std::sync::atomic::{AtomicU64, Ordering};
use std::time::{SystemTime, UNIX_EPOCH};

/// The decision for a single system Back press.
///
/// Mirrors the old Kotlin `BackAction` enum. Returned by
/// [`BrowserSession::decide_back_action`].
#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Enum)]
pub enum BackAction {
    CollapseAddressBar,
    GoBack,
    GoHome,
    MinimizeApp,
}

/// A single browser tab's lightweight metadata (the page itself lives in a
/// WebView owned by Kotlin).
///
/// This is the UniFFI `TabState` dictionary declared in `src/aeron_core.udl`.
#[derive(Debug, Clone)]
pub struct TabState {
    pub id: String,
    pub url: String,
    pub title: String,
    pub is_incognito: bool,
    pub on_home: bool,
}

impl TabState {
    fn new(incognito: bool) -> Self {
        TabState {
            id: new_id(),
            url: String::new(),
            title: String::new(),
            is_incognito: incognito,
            on_home: true,
        }
    }
}

impl Default for TabState {
    fn default() -> Self {
        TabState::new(false)
    }
}

/// Internal JSON shape for (de)serializing a saved session. Kept deliberately
/// small and identical to the old Gson format so previously-saved sessions
/// restore without data migration.
#[derive(serde::Serialize, serde::Deserialize)]
struct SessionFile {
    selected_tab_id: String,
    tabs: Vec<SessionTab>,
}

#[derive(serde::Serialize, serde::Deserialize)]
struct SessionTab {
    id: String,
    url: String,
    title: String,
}

/// Mutable session state, behind a `Mutex` so the exported `BrowserSession`
/// methods can share one instance across threads.
struct SessionInner {
    tabs: Vec<TabState>,
    selected_index: usize,
    address_expanded: bool,
    address_text: String,
    can_go_back: bool,
}

impl Default for SessionInner {
    fn default() -> Self {
        SessionInner {
            tabs: vec![TabState::default()],
            selected_index: 0,
            address_expanded: false,
            address_text: String::new(),
            can_go_back: false,
        }
    }
}

/// Thread-safe, UniFFI-exported browser session.
///
/// Constructed once per app (in `BrowserViewModel`) and shared for the whole
/// process. See `src/aeron_core.udl` for the exact interface.
pub struct BrowserSession {
    inner: Mutex<SessionInner>,
}

impl BrowserSession {
    /// Create a session seeded with a single, blank, non-incognito tab.
    pub fn new() -> Self {
        BrowserSession {
            inner: Mutex::new(SessionInner::default()),
        }
    }

    /// Lock the inner state, recovering from a poisoned lock rather than
    /// panicking (a panic here would cross the FFI boundary and abort the app).
    fn lock(&self) -> MutexGuard<SessionInner> {
        match self.inner.lock() {
            Ok(g) => g,
            Err(p) => p.into_inner(),
        }
    }

    // --- Tab lifecycle ---

    /// Create a new tab (optionally incognito), select it, and return it.
    pub fn new_tab(&self, incognito: bool) -> TabState {
        let tab = TabState::new(incognito);
        let mut inner = self.lock();
        inner.tabs.push(tab.clone());
        inner.selected_index = inner.tabs.len() - 1;
        drop(inner);
        tab
    }

    /// Close the tab with `id`. Never leaves the list empty (a fresh blank tab
    /// is added if the last one is closed) and keeps `selected_index` pointing
    /// at a sensible neighbour when the selected tab is removed.
    pub fn close_tab(&self, id: String) {
        let mut inner = self.lock();
        let Some(idx) = inner.tabs.iter().position(|t| t.id == id) else {
            return;
        };
        inner.tabs.remove(idx);
        if inner.tabs.is_empty() {
            inner.tabs.push(TabState::default());
        }
        if idx < inner.selected_index {
            inner.selected_index = inner.selected_index.saturating_sub(1);
        } else if idx == inner.selected_index {
            inner.selected_index = idx.min(inner.tabs.len() - 1);
        }
        inner.selected_index = inner.selected_index.min(inner.tabs.len() - 1);
    }

    /// Select the tab with `id` (no-op if it does not exist).
    pub fn select_tab(&self, id: String) {
        let mut inner = self.lock();
        if let Some(i) = inner.tabs.iter().position(|t| t.id == id) {
            inner.selected_index = i;
        }
    }

    /// Resolve `input` (via the URL/search normalization in `url.rs`) and apply
    /// it to the tab `id`, marking it as a real web page (not Home). Returns the
    /// resolved URL so Kotlin can ask its WebView to load it.
    pub fn navigate(&self, id: String, input: String, engine_id: String) -> String {
        let url = crate::url::normalize(&input, &engine_id);
        let mut inner = self.lock();
        if let Some(t) = inner.tabs.iter_mut().find(|t| t.id == id) {
            t.url = url.clone();
            t.on_home = false;
        }
        url
    }

    /// Return the tab `id` to its Home overlay (clears url/title, sets on_home).
    pub fn go_home(&self, id: String) {
        let mut inner = self.lock();
        if let Some(t) = inner.tabs.iter_mut().find(|t| t.id == id) {
            t.url = String::new();
            t.title = String::new();
            t.on_home = true;
        }
    }

    // --- WebView reports ---

    /// Record whether the active tab's WebView `canGoBack` (drives the Back
    /// policy). Kotlin calls this from its navigation-sync step.
    pub fn set_can_go_back(&self, can: bool) {
        self.lock().can_go_back = can;
    }

    /// The page URL changed for `id` (page started / SPA history push).
    pub fn set_page_url(&self, id: String, url: String) {
        let mut inner = self.lock();
        if let Some(t) = inner.tabs.iter_mut().find(|t| t.id == id) {
            t.url = url;
        }
    }

    /// The page title changed for `id`.
    pub fn set_title(&self, id: String, title: String) {
        let mut inner = self.lock();
        if let Some(t) = inner.tabs.iter_mut().find(|t| t.id == id) {
            t.title = title;
        }
    }

    // --- Address bar ---

    pub fn set_address_expanded(&self, expanded: bool) {
        self.lock().address_expanded = expanded;
    }

    pub fn set_address_text(&self, text: String) {
        self.lock().address_text = text;
    }

    // --- Queries ---

    /// All tabs (used by the tab list UI).
    pub fn tabs(&self) -> Vec<TabState> {
        self.lock().tabs.clone()
    }

    /// Id of the currently selected tab.
    pub fn selected_tab_id(&self) -> String {
        let inner = self.lock();
        inner
            .tabs
            .get(inner.selected_index)
            .map(|t| t.id.clone())
            .unwrap_or_default()
    }

    /// The selected tab, if any.
    pub fn selected_tab(&self) -> Option<TabState> {
        self.lock().tabs.get(self.inner_selected()).cloned()
    }

    /// True when the selected tab is on its Home overlay.
    pub fn on_home(&self) -> bool {
        self.lock()
            .tabs
            .get(self.inner_selected())
            .map(|t| t.on_home)
            .unwrap_or(true)
    }

    /// True when the selected tab can go back *and* is not on Home (matches the
    /// old `canGoBack = canGoBack && !onHome` business rule).
    pub fn can_go_back_active(&self) -> bool {
        let inner = self.lock();
        let on_home = inner
            .tabs
            .get(inner.selected_index)
            .map(|t| t.on_home)
            .unwrap_or(true);
        inner.can_go_back && !on_home
    }

    /// The URL shown in the address bar for the selected tab.
    pub fn display_url(&self) -> String {
        self.lock()
            .tabs
            .get(self.inner_selected())
            .map(|t| t.url.clone())
            .unwrap_or_default()
    }

    pub fn address_expanded(&self) -> bool {
        self.lock().address_expanded
    }

    pub fn address_text(&self) -> String {
        self.lock().address_text.clone()
    }

    // --- Back policy ---

    /// Decide how a system Back press should be handled, following the order:
    /// collapse an expanded address bar → go back on a real page → go Home →
    /// minimise the app.
    pub fn decide_back_action(&self, address_bar_expanded: bool) -> BackAction {
        if address_bar_expanded {
            return BackAction::CollapseAddressBar;
        }
        let inner = self.lock();
        let on_home = inner
            .tabs
            .get(inner.selected_index)
            .map(|t| t.on_home)
            .unwrap_or(true);
        let can_go_back = inner.can_go_back && !on_home;
        drop(inner);
        if can_go_back {
            BackAction::GoBack
        } else if !on_home {
            BackAction::GoHome
        } else {
            BackAction::MinimizeApp
        }
    }

    // --- Session (de)serialization (serde_json, Gson-format compatible) ---

    /// Serialize the non-incognito tabs + selected id to the same JSON shape
    /// the old Gson `SessionSerializer` produced, so previously-saved sessions
    /// restore without migration.
    pub fn save(&self) -> String {
        let inner = self.lock();
        let tabs: Vec<SessionTab> = inner
            .tabs
            .iter()
            .filter(|t| !t.is_incognito)
            .map(|t| SessionTab {
                id: t.id.clone(),
                url: t.url.clone(),
                title: t.title.clone(),
            })
            .collect();
        let selected = inner
            .tabs
            .get(inner.selected_index)
            .map(|t| t.id.clone())
            .unwrap_or_default();
        drop(inner);
        serde_json::to_string(&SessionFile {
            selected_tab_id: selected,
            tabs,
        })
        .unwrap_or_else(|_| "{\"selected_tab_id\":\"\",\"tabs\":[]}".to_string())
    }

    /// Restore a previously-saved session. Returns `false` (leaving the current
    /// session untouched) when the data is missing, empty, or corrupt — callers
    /// then keep their default tab.
    pub fn restore(&self, json: String) -> bool {
        let parsed: SessionFile = match serde_json::from_str::<SessionFile>(&json) {
            Ok(f) if !f.tabs.is_empty() => f,
            _ => return false,
        };
        // The old Gson decoder never set `on_home`, so restored tabs default to
        // `true`; we replicate that to preserve exact prior behaviour, and force
        // incognito off (secrets are never restored).
        let mut tabs: Vec<TabState> = parsed
            .tabs
            .into_iter()
            .map(|t| TabState {
                id: t.id,
                url: t.url,
                title: t.title,
                is_incognito: false,
                on_home: true,
            })
            .collect();
        let sel = if parsed.selected_tab_id.is_empty() {
            0
        } else {
            tabs
                .iter()
                .position(|t| t.id == parsed.selected_tab_id)
                .unwrap_or(0)
        };
        let mut inner = self.lock();
        inner.tabs = tabs;
        inner.selected_index = sel.min(inner.tabs.len() - 1);
        drop(inner);
        true
    }

    /// Helper: the selected index, clamped to a valid range (defensive).
    fn inner_selected(&self) -> usize {
        let inner = self.lock();
        inner.selected_index.min(inner.tabs.len().saturating_sub(1))
    }
}

impl Default for BrowserSession {
    fn default() -> Self {
        BrowserSession {
            inner: Mutex::new(SessionInner::default()),
        }
    }
}

/// Generate a process-unique tab id without pulling in a UUID crate: a counter
/// combined with the current nanosecond timestamp, hex-encoded.
fn new_id() -> String {
    static COUNTER: AtomicU64 = AtomicU64::new(0);
    let n = COUNTER.fetch_add(1, Ordering::Relaxed);
    let nanos = SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.as_nanos())
        .unwrap_or(0);
    format!("{:x}{:x}", nanos, n)
}
