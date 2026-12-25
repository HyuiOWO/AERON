//! URL utilities: normalization, host extraction, display formatting,
//! search-engine dispatch, and tracking-parameter stripping.
//!
//! This module ports the logic that used to live in
//! `app/src/main/kotlin/.../util/UrlUtils.kt` and
//! `app/src/main/kotlin/.../model/SearchEngine.kt`. Keeping it in Rust means
//! the Kotlin UI layer carries no URL business logic of its own: every caller
//! goes through the free functions exposed via UniFFI (see `src/lib.rs`).

use url::Url;

/// A search engine the address bar can dispatch a query to.
///
/// Mirrors the old `SearchEngine` data class: `search_url` already ends with
/// the query separator, and the (URL-encoded) query is appended to it by
/// [`build_search_url`]. This struct is also the UniFFI `SearchEngine`
/// dictionary declared in `src/aeron_core.udl`.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct SearchEngine {
    pub id: String,
    pub name: String,
    pub search_url: String,
}

/// The full registry of selectable search engines (Google is the default).
///
/// The list is internationalised on purpose: it mixes the global defaults with
/// regional engines (CocCoc, Baidu, Seznam, Yandex) and privacy-focused ones
/// (Startpage, Mojeek, SearXNG) so users in different markets get a sensible
/// default set. Every `search_url` already ends with the query separator, and
/// [`build_search_url`] appends the URL-encoded query to it.
pub fn search_engines() -> Vec<SearchEngine> {
    vec![
        SearchEngine {
            id: "google".into(),
            name: "Google".into(),
            search_url: "https://www.google.com/search?q=".into(),
        },
        SearchEngine {
            id: "duckduckgo".into(),
            name: "DuckDuckGo".into(),
            search_url: "https://duckduckgo.com/?q=".into(),
        },
        SearchEngine {
            id: "bing".into(),
            name: "Bing".into(),
            search_url: "https://www.bing.com/search?q=".into(),
        },
        SearchEngine {
            id: "brave".into(),
            name: "Brave".into(),
            search_url: "https://search.brave.com/search?q=".into(),
        },
        SearchEngine {
            id: "ecosia".into(),
            name: "Ecosia".into(),
            search_url: "https://www.ecosia.org/search?q=".into(),
        },
        SearchEngine {
            id: "startpage".into(),
            name: "Startpage".into(),
            search_url: "https://www.startpage.com/sp/search?query=".into(),
        },
        SearchEngine {
            id: "mojeek".into(),
            name: "Mojeek".into(),
            search_url: "https://www.mojeek.com/search?q=".into(),
        },
        SearchEngine {
            id: "yandex".into(),
            name: "Yandex".into(),
            search_url: "https://yandex.com/search/?text=".into(),
        },
        SearchEngine {
            id: "qwant".into(),
            name: "Qwant".into(),
            search_url: "https://www.qwant.com/?q=".into(),
        },
        SearchEngine {
            id: "seznam".into(),
            name: "Seznam".into(),
            search_url: "https://search.seznam.cz/?q=".into(),
        },
        SearchEngine {
            id: "baidu".into(),
            name: "Baidu".into(),
            search_url: "https://www.baidu.com/s?wd=".into(),
        },
        SearchEngine {
            id: "coccoc".into(),
            name: "Cốc Cốc".into(),
            search_url: "https://coccoc.com/search?query=".into(),
        },
        SearchEngine {
            id: "yahoo".into(),
            name: "Yahoo".into(),
            search_url: "https://search.yahoo.com/search?p=".into(),
        },
        SearchEngine {
            id: "wikipedia".into(),
            name: "Wikipedia".into(),
            search_url: "https://en.wikipedia.org/w/index.php?search=".into(),
        },
        SearchEngine {
            id: "youtube".into(),
            name: "YouTube".into(),
            search_url: "https://www.youtube.com/results?search_query=".into(),
        },
        SearchEngine {
            id: "searx".into(),
            name: "SearXNG".into(),
            search_url: "https://searx.be/search?q=".into(),
        },
    ]
}

/// The engine id used when none (or an unknown id) is configured. Always a
/// valid entry in [`search_engines`], so it is safe to fall back to.
pub fn default_engine_id() -> String {
    "google".into()
}

/// True when `id` names a registered engine.
pub fn is_known_engine(id: &str) -> bool {
    search_engines().iter().any(|e| e.id == id)
}

/// Look up a search engine by `id`, falling back to Google (the default).
pub fn by_id(id: &str) -> SearchEngine {
    let fallback = default_engine_id();
    let wanted = if is_known_engine(id) { id } else { fallback.as_str() };
    search_engines()
        .into_iter()
        .find(|e| e.id == wanted)
        .expect("the default engine is always registered")
}

/// Append a URL-encoded `query` to a search engine's template.
pub fn build_search_url(engine: &SearchEngine, query: &str) -> String {
    format!("{}{}", engine.search_url, encode_query(query))
}

/// Build the final search URL for `query` using the engine identified by `id`.
pub fn search_url(engine_id: &str, query: &str) -> String {
    build_search_url(&by_id(engine_id), query)
}

/// Decide whether `input` is a URL (open directly) or a search query.
///
/// Mirrors `UrlUtils.looksLikeUrl` exactly: explicit schemes, bare IPv4
/// addresses, and dotted names with an alphabetic TLD-like suffix count as
/// URLs; anything containing a space is treated as a search phrase.
pub fn looks_like_url(input: &str) -> bool {
    let t = input.trim();
    if t.is_empty() {
        return false;
    }
    let lower = t.to_lowercase();
    if lower.starts_with("http://")
        || lower.starts_with("https://")
        || t.starts_with("about:")
        || t.starts_with("data:")
        || t.starts_with("file:")
        || t.starts_with("javascript:")
    {
        return true;
    }
    if t.contains(' ') {
        return false;
    }
    if is_bare_ipv4(t) {
        return true;
    }
    if let Some((_, tld)) = t.rsplit_once('.') {
        // Kotlin uses `isLetter()`, which is Unicode-aware, so a Cyrillic/Vietnamese
        // TLD-like suffix also counts as a URL (e.g. `trangchủ.vn`, `юникод.рф`).
        if (2..=24).contains(&tld.len()) && tld.chars().all(|c| c.is_alphabetic()) {
            return true;
        }
    }
    false
}

/// Normalise user input into a loadable URL, falling back to a search query
/// built with the engine identified by `engine_id`.
///
/// Mirrors `UrlUtils.normalize`: if the input looks like a URL, return it
/// as-is when it already has an `http(s)` scheme, otherwise prefix
/// `https://`; otherwise build a search-engine query URL.
pub fn normalize(input: &str, engine_id: &str) -> String {
    let t = input.trim();
    // NOTE: Kotlin's `UrlUtils.normalize` has no empty-input short-circuit — an
    // empty/whitespace-only string is not a URL, so it falls through to the
    // search engine and yields the bare template (e.g. ".../search?q="). We
    // replicate that exactly rather than returning "".
    if looks_like_url(t) {
        if t.to_lowercase().starts_with("http") {
            t.to_string()
        } else {
            format!("https://{}", t)
        }
    } else {
        search_url(engine_id, t)
    }
}

/// Whether `url` points straight at a media file (v0.7.2 PR3): the
/// path (query/fragment stripped, case-insensitive) ends with a known
/// media extension. Drives the "Open with another app" menu item for
/// direct video/audio links; page URLs never match.
pub fn is_direct_media(url: &str) -> bool {
    let path = url
        .split(['?', '#'])
        .next()
        .unwrap_or(url)
        .to_lowercase();
    const EXTS: [&str; 13] = [
        ".mp4", ".webm", ".mkv", ".mov", ".avi", ".flv", ".3gp", ".m3u8", ".mp3", ".m4a",
        ".aac", ".ogg", ".wav",
    ];
    EXTS.iter().any(|ext| path.ends_with(ext))
}

/// Extract the host from a URL, or `None` if it cannot be parsed.
///
/// Mirrors `UrlUtils.hostOf` exactly, including its quirks: a missing scheme
/// is assumed to be `https`, an explicit port is dropped, and IPv6 literals
/// keep their brackets.
pub fn host_of(input: &str) -> Option<String> {
    let t = input.trim();
    if t.is_empty() {
        return None;
    }
    let url = if t.to_lowercase().starts_with("http") {
        t.to_string()
    } else {
        format!("https://{}", t)
    };
    // `substringAfter("://", url)`: if "://" is absent, this is the whole url.
    let after_scheme = match url.split_once("://") {
        Some((_, after)) => after,
        None => &url[..],
    };
    // Authority runs up to the first '/', '?' or '#'.
    let authority = substring_before(
        substring_before(substring_before(after_scheme, '/'), '?'),
        '#',
    );
    // Drop any explicit port. IPv6 literals are wrapped in '[...]'; keep the
    // brackets so the colon inside the address is not mistaken for a port.
    let host = if authority.starts_with('[') {
        format!("{}]", substring_before(authority, ']'))
    } else {
        substring_before(authority, ':').to_string()
    };
    if host.is_empty() {
        None
    } else {
        Some(host.to_lowercase())
    }
}

/// A short, human-friendly label for a URL: the host, or the URL itself when
/// no host can be extracted. Mirrors `UrlUtils.prettyHost`.
pub fn pretty_host(url: &str) -> String {
    host_of(url).unwrap_or_else(|| url.to_string())
}

/// Collapsed-omnibox label (v0.6.1): the bare host — scheme, `www.` prefix,
/// port and path stripped (all handled by [`host_of`], which lowercases).
/// Returns "" for a blank/unparseable input so the UI can show its hint.
/// Guess the adblock request type for a subresource (v0.6.2): file
/// extension first (strongest signal), then the `Accept` header, then the
/// XHR marker. Main-frame navigations report "document" (the engine never
/// blocks those). Returns one of document/script/stylesheet/image/font/
/// media/subdocument/xmlhttprequest/other.
pub fn guess_request_type(url: &str, accept: &str, is_main_frame: bool, is_xhr: bool) -> String {
    if is_main_frame {
        return "document".to_string();
    }
    let lower = url.split(['?', '#']).next().unwrap_or(url).to_lowercase();
    let ext = lower.rsplit('.').next().unwrap_or("");
    match ext {
        "js" | "mjs" => return "script".to_string(),
        "css" => return "stylesheet".to_string(),
        "png" | "jpg" | "jpeg" | "gif" | "webp" | "svg" | "avif" | "ico" | "bmp" => return "image".to_string(),
        "woff" | "woff2" | "ttf" | "otf" | "eot" => return "font".to_string(),
        "mp4" | "webm" | "mov" | "mp3" | "wav" | "ogg" | "m3u8" | "ts" => return "media".to_string(),
        "html" | "htm" => return "subdocument".to_string(),
        _ => {}
    }
    let a = accept.to_lowercase();
    if a.contains("javascript") {
        return "script".to_string();
    }
    if a.contains("text/css") {
        return "stylesheet".to_string();
    }
    if a.contains("image/") {
        return "image".to_string();
    }
    if a.contains("font") {
        return "font".to_string();
    }
    if a.contains("video/") || a.contains("audio/") {
        return "media".to_string();
    }
    if a.contains("text/html") {
        return "subdocument".to_string();
    }
    if is_xhr || a.contains("json") || a.contains("xml") {
        return "xmlhttprequest".to_string();
    }
    "other".to_string()
}

/// WebView cache policy (v0.6.2 PR3): returns "no_cache" for incognito,
/// "cache_else_network" while offline when saved pages are allowed (serve
/// the stored copy), and "default" otherwise (online, or saved pages
/// disabled). Pure decision; Kotlin applies it to `WebSettings.cacheMode`.
pub fn cache_mode_for(_url: &str, online: bool, incognito: bool, allow_saved: bool) -> String {
    if incognito {
        return "no_cache".to_string();
    }
    if online || !allow_saved {
        "default".to_string()
    } else {
        "cache_else_network".to_string()
    }
}

pub fn display_host(url: &str) -> String {
    match host_of(url) {
        Some(h) => h.strip_prefix("www.").map(str::to_string).unwrap_or(h),
        None => String::new(),
    }
}

/// Remove common tracking/analytics query parameters (`utm_*`, `fbclid`,
/// `gclid`) and return the cleaned URL. If there is no query string, or no
/// tracking parameters are present, the input is returned unchanged.
///
/// This is new (the Kotlin layer never had it) but belongs in the core so the
/// later navigation/storage stages can strip tracking on save and on share.
pub fn strip_tracking_params(input: &str) -> String {
    let (base, query, fragment) = split_query(input);
    if query.is_empty() {
        return input.to_string();
    }
    let mut kept: Vec<&str> = Vec::new();
    let mut removed = false;
    for part in query.split('&') {
        if part.is_empty() {
            continue;
        }
        let key = substring_before(part, '=');
        if is_tracking_param(key) {
            removed = true;
        } else {
            kept.push(part);
        }
    }
    if !removed {
        return input.to_string();
    }
    let new_query = kept.join("&");
    let mut out = String::with_capacity(base.len() + new_query.len() + 1 + fragment.len() + 1);
    out.push_str(base);
    if !new_query.is_empty() {
        out.push('?');
        out.push_str(&new_query);
    }
    if !fragment.is_empty() {
        out.push('#');
        out.push_str(fragment);
    }
    out
}

/// True when the URL uses the `https` scheme. A URL is considered safe only
/// over HTTPS. Malformed input (or a missing scheme) yields `false`.
///
/// New in the core (the Kotlin layer never had an explicit safe-URL check);
/// the later navigation stage uses it to badge the address bar.
pub fn is_https(input: &str) -> bool {
    match Url::parse(input) {
        Ok(u) => u.scheme() == "https",
        Err(_) => false,
    }
}

/// Classify a URL's origin security for the site-info panel (v0.7.0):
/// "https" | "http" | "file" | "other". Kotlin maps the code to a localized
/// label and icon; the classification itself is Rust's.
pub fn site_security(input: &str) -> String {
    match Url::parse(input.trim()) {
        Ok(u) => match u.scheme() {
            "https" => "https".to_string(),
            "http" => "http".to_string(),
            "file" => "file".to_string(),
            _ => "other".to_string(),
        },
        Err(_) => "other".to_string(),
    }
}

/// Desktop-mode User-Agent (v0.7.0): with `desktop` false the platform UA is
/// returned untouched; with true an Android mobile UA is rewritten to a
/// desktop-shaped one — the platform segment becomes "X11; Linux x86_64" and
/// the WebView tokens ("wv", "Version/4.0", "Mobile") are dropped — so sites
/// serve their desktop layout. A UA without a parenthesised segment only
/// loses the " Mobile" token.
pub fn user_agent_for(mobile_ua: &str, desktop: bool) -> String {
    if !desktop || mobile_ua.is_empty() {
        return mobile_ua.to_string();
    }
    let mut ua = mobile_ua.to_string();
    if let Some(open) = ua.find('(') {
        if let Some(close_rel) = ua[open..].find(')') {
            let close = open + close_rel;
            ua = format!("{}X11; Linux x86_64{}", &ua[..=open], &ua[close..]);
        }
    }
    ua = ua.replace("Version/4.0 ", "");
    ua = ua.replace(" Mobile", "");
    ua
}

/// URL-encode a query the way `java.net.URLEncoder.encode(q, "UTF-8")` does:
/// `application/x-www-form-urlencoded`, i.e. space becomes `+` and everything
/// outside `[A-Za-z0-9._*-]` is percent-encoded as UTF-8.
fn encode_query(query: &str) -> String {
    url::form_urlencoded::byte_serialize(query.as_bytes()).collect()
}

/// True for the tracking parameters we strip: `utm_*` plus `fbclid`/`gclid`
/// (case-insensitive on the key).
fn is_tracking_param(key: &str) -> bool {
    let k = key.to_lowercase();
    k == "fbclid" || k == "gclid" || k.starts_with("utm_")
}

/// Split a URL into `(base, query, fragment)` around the first `?` and `#`.
fn split_query(input: &str) -> (&str, &str, &str) {
    let (base, after_q) = input.split_once('?').unwrap_or((input, ""));
    let (query, fragment) = after_q.split_once('#').unwrap_or((after_q, ""));
    (base, query, fragment)
}

/// Return the substring before the first occurrence of `c`, or the whole
/// string when `c` is absent. Mirrors Kotlin's `substringBefore`.
fn substring_before(s: &str, c: char) -> &str {
    s.split_once(c).map(|(a, _)| a).unwrap_or(s)
}

/// True when `t` is a bare IPv4 address (`\d{1,3}(\.\d{1,3}){3}`, anchored).
fn is_bare_ipv4(t: &str) -> bool {
    let mut parts = t.split('.');
    parts.clone().count() == 4
        && parts.all(|p| !p.is_empty() && p.len() <= 3 && p.chars().all(|c| c.is_ascii_digit()))
}
