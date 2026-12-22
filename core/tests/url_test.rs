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
fn https_detection() {
    assert!(is_https("https://example.com"));
    assert!(!is_https("http://example.com"));
    assert!(!is_https("example.com"));
    assert!(!is_https("ftp://example.com"));
}
