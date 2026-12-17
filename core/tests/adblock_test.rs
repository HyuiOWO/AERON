//! Integration tests for the AERON Rust core.
//!
//! These run on the host (`cargo test`) and verify the blocking behaviour
//! that the Android app depends on. They do NOT require a network or an
//! Android device.

use uniffi_aeron_core::AdblockEngine;

fn sample_rules() -> Vec<String> {
    vec![
        // A classic third-party ad domain.
        "||doubleclick.net^".to_string(),
        // Block google ads scripts.
        "||googlesyndication.com^".to_string(),
        // An exception rule for a whitelisted partner.
        "@@||example.com^$script".to_string(),
    ]
}

#[test]
fn blocks_known_ad_domain() {
    let engine = AdblockEngine::new(sample_rules());
    let res = engine.check_network(
        "https://securepub.ad.doubleclick.net/foo/bar".to_string(),
        "https://news.example.org/article".to_string(),
        "script".to_string(),
    );
    assert!(res.matched, "doubleclick request should be blocked");
    assert_eq!(engine.blocked_count(), 1);
}

#[test]
fn allows_first_party_and_unknown() {
    let engine = AdblockEngine::new(sample_rules());
    let res = engine.check_network(
        "https://news.example.org/style.css".to_string(),
        "https://news.example.org/article".to_string(),
        "stylesheet".to_string(),
    );
    assert!(!res.matched, "first-party stylesheet must not be blocked");
    assert_eq!(engine.blocked_count(), 0);
}

#[test]
fn whitelist_disables_blocking_for_site() {
    let engine = AdblockEngine::new(sample_rules());
    engine.add_to_whitelist("example.org".to_string());

    let res = engine.check_network(
        "https://securepub.ad.doubleclick.net/foo/bar".to_string(),
        "https://news.example.org/article".to_string(),
        "script".to_string(),
    );
    assert!(!res.matched, "whitelisted site must not be blocked");
    assert!(engine.is_whitelisted("news.example.org".to_string()));
    assert_eq!(engine.blocked_count(), 0);
}

#[test]
fn parent_domain_whitelist_matches_subdomain() {
    let engine = AdblockEngine::new(sample_rules());
    engine.add_to_whitelist("example.org".to_string());
    assert!(engine.is_whitelisted("sub.news.example.org".to_string()));
    engine.remove_from_whitelist("example.org".to_string());
    assert!(!engine.is_whitelisted("sub.news.example.org".to_string()));
}

#[test]
fn reset_stats_clears_counter() {
    let engine = AdblockEngine::new(sample_rules());
    let _ = engine.check_network(
        "https://securepub.ad.doubleclick.net/x".to_string(),
        "https://a.b/abc".to_string(),
        "image".to_string(),
    );
    assert_eq!(engine.blocked_count(), 1);
    engine.reset_stats();
    assert_eq!(engine.blocked_count(), 0);
}
