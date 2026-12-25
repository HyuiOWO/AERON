//! Integration tests for the URL utilities ported from Kotlin `UrlUtils`.
//!
//! These run on the host (`cargo test`) with no Android dependency and verify
//! the normalization / host-extraction behaviour the app depends on, including
//! the hard cases (Vietnamese, IDN, IPv6, port, no-scheme, whitespace) that the
//! Kotlin suite already exercised plus the new tracking-strip / https checks.
//!
//! The public UniFFI functions take owned `String` (the UDL `string` type maps
//! to `String`), so the `&str` test helpers below wrap each call. The function
//! bodies read naturally with string literals while still exercising the real
//! exported API.

use uniffi_aeron_core::SearchEngine;

// `&str` test helpers that delegate to the exported `String`-taking functions.
fn looks_like_url(s: &str) -> bool {
    uniffi_aeron_core::looks_like_url(s.to_string())
}
fn normalize(s: &str, e: &str) -> String {
    uniffi_aeron_core::normalize(s.to_string(), e.to_string())
}
fn host_of(s: &str) -> Option<String> {
    uniffi_aeron_core::host_of(s.to_string())
}
fn pretty_host(s: &str) -> String {
    uniffi_aeron_core::pretty_host(s.to_string())
}
fn search_engines() -> Vec<SearchEngine> {
    uniffi_aeron_core::search_engines()
}
fn search_url(e: &str, q: &str) -> String {
    uniffi_aeron_core::search_url(e.to_string(), q.to_string())
}
fn strip_tracking_params(s: &str) -> String {
    uniffi_aeron_core::strip_tracking_params(s.to_string())
}
fn is_https(s: &str) -> bool {
    uniffi_aeron_core::is_https(s.to_string())
}
fn site_security(s: &str) -> String {
    uniffi_aeron_core::site_security(s.to_string())
}
fn user_agent_for(s: &str, desktop: bool) -> String {
    uniffi_aeron_core::user_agent_for(s.to_string(), desktop)
}

#[test]
fn detects_plain_domain_as_url() {
    assert!(looks_like_url("example.com"));
    assert!(looks_like_url("sub.example.co.uk"));
}

#[test]
fn detects_search_query_with_spaces() {
    assert!(!looks_like_url("hello world"));
    assert!(!looks_like_url("how to cook rice"));
}

#[test]
fn detects_explicit_schemes() {
    assert!(looks_like_url("https://example.com"));
    assert!(looks_like_url("about:blank"));
    assert!(looks_like_url("data:text/plain,hi"));
    assert!(looks_like_url("file:///sdcard/x"));
    assert!(looks_like_url("javascript:void(0)"));
}

#[test]
fn detects_bare_ipv4_as_url() {
    assert!(looks_like_url("192.168.1.1"));
    assert!(looks_like_url("10.0.0.255"));
}

#[test]
fn vietnamese_telex_query_is_search_not_url() {
    // Typing a Vietnamese sentence (with spaces) must be sent to search.
    assert!(!looks_like_url("xin chào thế giới"));
    assert!(!looks_like_url("tôi đang ăn cơm"));
    // Telex-style input with tones is still just text.
    assert!(!looks_like_url("toi dang an com"));
}

#[test]
fn bare_host_with_new_tld_like_suffix_is_url() {
    // Accented-domain-like input with a dot and letter suffix counts as a URL.
    assert!(looks_like_url("trangchủ.vn"));
    assert!(looks_like_url("sub.domain.info"));
    // Unicode (Cyrillic) TLD-like suffix also counts, matching Kotlin's
    // Unicode-aware `isLetter()`.
    assert!(looks_like_url("юникод.рф"));
}

#[test]
fn normalizes_url_adds_scheme() {
    assert_eq!(normalize("example.com", "google"), "https://example.com");
    assert_eq!(normalize("https://example.com", "google"), "https://example.com");
    assert_eq!(normalize("  example.com  ", "google"), "https://example.com");
    assert_eq!(normalize("192.168.1.1", "google"), "https://192.168.1.1");
}

#[test]
fn normalizes_query_to_search_engine() {
    let out = normalize("kotlin tutorial", "google");
    assert!(out.starts_with("https://www.google.com/search?q="));
    assert!(out.contains("kotlin+tutorial") || out.contains("kotlin%20tutorial"));

    let out_vi = normalize("cách nấu phở", "google");
    assert!(out_vi.starts_with("https://www.google.com/search?q="));

    // Whitespace-only input is not a URL, so it becomes a (bare) search query.
    assert_eq!(normalize("", "google"), "https://www.google.com/search?q=");
}

#[test]
fn extracts_host_from_url() {
    assert_eq!(host_of("https://example.com/path?x=1#frag"), Some("example.com".into()));
    assert_eq!(host_of("http://example.com"), Some("example.com".into()));
    assert_eq!(host_of("https://EXAMPLE.COM:8080/path"), Some("example.com".into()));
    assert_eq!(host_of("http://example.com:443"), Some("example.com".into()));
    assert_eq!(host_of("  https://Example.COM  "), Some("example.com".into()));
}

#[test]
fn host_of_handles_ipv6_and_no_scheme() {
    // IPv6 literals keep their brackets; the port is dropped.
    assert_eq!(host_of("https://[::1]:8080/path"), Some("[::1]".into()));
    assert_eq!(host_of("https://[2001:db8::1]/"), Some("[2001:db8::1]".into()));
    // A scheme-less host gets https:// prepended before parsing.
    assert_eq!(host_of("example.com:8080"), Some("example.com".into()));
    // Empty input yields no host (matches Kotlin's null).
    assert_eq!(host_of(""), None);
}

#[test]
fn host_of_handles_idn_and_unicode() {
    // IDN / Unicode hosts are extracted as-is (the old Kotlin `URI` path could
    // not, but the ported behaviour is the correct one).
    assert_eq!(host_of("https://юникод.рф/"), Some("юникод.рф".into()));
    assert_eq!(host_of("https://trangchủ.vn/x"), Some("trangchủ.vn".into()));
}

#[test]
fn pretty_host_falls_back_to_url() {
    assert_eq!(pretty_host("https://example.com/x"), "example.com");
    // When no host can be extracted, the URL itself is returned.
    assert_eq!(pretty_host("not a url"), "not a url");
    assert_eq!(pretty_host(""), "");
}

#[test]
fn search_engines_registry_is_complete() {
    let engines = search_engines();
    assert_eq!(engines.len(), 16);
    let ids: Vec<&str> = engines.iter().map(|e| e.id.as_str()).collect();
    for id in [
        "google",
        "duckduckgo",
        "bing",
        "brave",
        "ecosia",
        "startpage",
        "mojeek",
        "yandex",
        "qwant",
        "seznam",
        "baidu",
        "coccoc",
        "yahoo",
        "wikipedia",
        "youtube",
        "searx",
    ] {
        assert!(ids.contains(&id), "missing engine {id}");
    }
    // Unknown id falls back to the default (Google).
    assert!(search_url("does-not-exist", "x").starts_with("https://www.google.com/search?q="));
    // A real engine builds the correct query URL.
    let duck = search_url("duckduckgo", "rust lang");
    assert!(duck.starts_with("https://duckduckgo.com/?q="));
    assert!(duck.contains("rust+lang"));
}

#[test]
fn strips_tracking_parameters() {
    assert_eq!(
        strip_tracking_params("https://example.com/path?utm_source=news&q=1"),
        "https://example.com/path?q=1"
    );
    assert_eq!(
        strip_tracking_params("https://example.com/?fbclid=abc&gclid=def&id=5"),
        "https://example.com/?id=5"
    );
    // Only a tracking param -> no trailing '?'.
    assert_eq!(
        strip_tracking_params("https://example.com/?utm_medium=social"),
        "https://example.com/"
    );
    // No tracking params -> returned unchanged (fragment preserved).
    assert_eq!(
        strip_tracking_params("https://example.com/?a=1#frag"),
        "https://example.com/?a=1#frag"
    );
    // No query at all -> unchanged.
    assert_eq!(
        strip_tracking_params("https://example.com/no-query"),
        "https://example.com/no-query"
    );
}

#[test]
fn site_security_classes() {
    assert_eq!(site_security("https://example.com/a"), "https");
    assert_eq!(site_security("http://example.com"), "http");
    assert_eq!(site_security("file:///sdcard/a.html"), "file");
    assert_eq!(site_security("about:blank"), "other");
    assert_eq!(site_security("not a url"), "other");
}

#[test]
fn user_agent_for_desktop() {
    let mobile = "Mozilla/5.0 (Linux; Android 13; Pixel 7; wv) AppleWebKit/537.36 (KHTML, like Gecko) Version/4.0 Chrome/120.0.0.0 Mobile Safari/537.36";
    // Mobile mode returns the platform UA untouched.
    assert_eq!(user_agent_for(mobile, false), mobile);
    let desktop = user_agent_for(mobile, true);
    assert!(desktop.contains("X11; Linux x86_64"), "got: {desktop}");
    assert!(!desktop.contains("Android"), "got: {desktop}");
    assert!(!desktop.contains("Mobile"), "got: {desktop}");
    assert!(!desktop.contains("wv"), "got: {desktop}");
    assert!(!desktop.contains("Version/4.0"), "got: {desktop}");
    assert!(desktop.contains("Chrome/120.0.0.0"), "engine kept: {desktop}");
    // Empty UA stays empty; a paren-less UA only loses " Mobile".
    assert_eq!(user_agent_for("", true), "");
    assert_eq!(user_agent_for("SomeAgent Mobile", true), "SomeAgent");
}

#[test]
fn https_detection() {
    assert!(is_https("https://example.com"));
    assert!(!is_https("http://example.com"));
    assert!(!is_https("example.com"));
    assert!(!is_https("ftp://example.com"));
}

#[test]
fn direct_media_extension_check() {
    // v0.7.2 PR3: drives "Open with another app" for direct media links.
    let yes = [
        "https://cdn.example.com/movie.mp4",
        "http://x.test/a/b.WebM",
        "https://x.test/clip.mp4?token=abc",
        "https://x.test/stream.m3u8#frag",
        "https://x.test/song.mp3",
        "https://x.test/path/movie.mkv?x=.html",
    ];
    let no = [
        "https://example.com/watch?v=abc.mp4",
        "https://example.com/",
        "https://www.youtube.com/watch?v=dQw4w9WgXcQ",
        "https://x.test/page.html",
        "https://x.test/noext",
        "about:blank",
        "",
    ];
    for u in yes {
        assert!(uniffi_aeron_core::is_direct_media(u.to_string()), "want media: {u}");
    }
    for u in no {
        assert!(!uniffi_aeron_core::is_direct_media(u.to_string()), "want page: {u}");
    }
}
