//! Per-site permission store tests (v0.7.2 PR4): origin canonicalization,
//! decision lookup (default ASK), and store rewriting.

use uniffi_aeron_core::{origin_of, permission_decision, permission_with_decision};

fn decision(store: &str, origin: &str, resource: &str) -> String {
    permission_decision(store.to_string(), origin.to_string(), resource.to_string())
}

#[test]
fn origin_is_canonicalized() {
    assert_eq!(origin_of("https://EXAMPLE.com:443/path?q=1".to_string()), "https://example.com");
    assert_eq!(origin_of("http://Example.COM:80/".to_string()), "http://example.com");
    // Non-default ports survive.
    assert_eq!(origin_of("http://a.test:8080/x".to_string()), "http://a.test:8080");
    assert_eq!(origin_of("https://a.test:8443".to_string()), "https://a.test:8443");
    // Userinfo is dropped.
    assert_eq!(origin_of("https://user:pw@a.test/".to_string()), "https://a.test");
    // IPv6 literal keeps brackets, port rules still apply.
    assert_eq!(origin_of("https://[::1]:8443/x".to_string()), "https://[::1]:8443");
    assert_eq!(origin_of("https://[::1]:443/x".to_string()), "https://[::1]");
    // No scheme / no host: not storable.
    assert_eq!(origin_of("example.com/path".to_string()), "");
    assert_eq!(origin_of("".to_string()), "");
    assert_eq!(origin_of("https:///path".to_string()), "");
}

#[test]
fn default_decision_is_ask() {
    assert_eq!(decision("", "https://a.test", "camera"), "ask");
    assert_eq!(decision("", "https://a.test", "microphone"), "ask");
    assert_eq!(decision("", "https://a.test", "location"), "ask");
    // Unknown resource / empty origin can never be pre-decided.
    assert_eq!(decision("", "https://a.test", "notifications"), "ask");
    assert_eq!(decision("", "", "camera"), "ask");
}

#[test]
fn store_round_trip_and_overwrite() {
    let s0 = String::new();
    let s1 = permission_with_decision(s0, "https://a.test".into(), "camera".into(), "allow".into());
    assert_eq!(decision(&s1, "https://a.test", "camera"), "allow");
    // Other resources/origins unaffected.
    assert_eq!(decision(&s1, "https://a.test", "microphone"), "ask");
    assert_eq!(decision(&s1, "https://b.test", "camera"), "ask");
    // Second entry appends; overwrite replaces in place.
    let s2 = permission_with_decision(s1, "https://a.test".into(), "location".into(), "deny".into());
    assert_eq!(decision(&s2, "https://a.test", "camera"), "allow");
    assert_eq!(decision(&s2, "https://a.test", "location"), "deny");
    let s3 = permission_with_decision(s2.clone(), "https://a.test".into(), "camera".into(), "deny".into());
    assert_eq!(decision(&s3, "https://a.test", "camera"), "deny");
    assert_eq!(decision(&s3, "https://a.test", "location"), "deny");
    // "ask" removes the entry (back to prompting) and keeps the rest.
    let s4 = permission_with_decision(s3, "https://a.test".into(), "camera".into(), "ask".into());
    assert_eq!(decision(&s4, "https://a.test", "camera"), "ask");
    assert_eq!(decision(&s4, "https://a.test", "location"), "deny");
}

#[test]
fn invalid_inputs_leave_store_unchanged() {
    let store = "https://a.test|camera|allow";
    // Unknown resource.
    assert_eq!(
        permission_with_decision(store.into(), "https://a.test".into(), "geolocation".into(), "deny".into()),
        store
    );
    // Unknown decision.
    assert_eq!(
        permission_with_decision(store.into(), "https://a.test".into(), "camera".into(), "maybe".into()),
        store
    );
    // Empty origin.
    assert_eq!(
        permission_with_decision(store.into(), "".into(), "camera".into(), "deny".into()),
        store
    );
    // Malformed pre-existing entries are ignored by lookups, not fatal.
    assert_eq!(decision("garbage;;|a|b|https://x.test|camera|allow", "https://x.test", "camera"), "allow");
}
