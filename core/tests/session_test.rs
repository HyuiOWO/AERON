//! Integration tests for the tab/session/navigation model ported from the
//! Kotlin `BrowserViewModel`, `SessionDataStore`/`SessionSerializer` (Gson)
//! and `NavigationPolicy`. Run on the host with `cargo test` (no Android
//! needed). The hard cases from the old Kotlin suite (Back 100×, close last
//! tab, corrupt session restore, 50 tabs) are covered here.

use uniffi_aeron_core::BackAction;
use uniffi_aeron_core::BrowserSession;

#[test]
fn starts_with_one_blank_tab() {
    let s = BrowserSession::new();
    assert_eq!(s.tabs().len(), 1);
    assert!(s.on_home());
    assert_eq!(s.selected_tab_id(), s.tabs()[0].id);
}

#[test]
fn new_tab_is_selected_and_appended() {
    let s = BrowserSession::new();
    let first = s.selected_tab_id();
    // v0.6.1: "new tab" on the blank seed tab dedupes instead, so give the
    // seed a page first (as a real user would).
    s.navigate(first.clone(), "example.com".to_string(), "google".to_string());
    let t = s.new_tab(false);
    assert_ne!(t.id, first);
    assert_eq!(s.selected_tab_id(), t.id);
    assert_eq!(s.tabs().len(), 2);
    assert!(!t.is_incognito);
}

#[test]
fn new_incognito_tab_is_marked() {
    let s = BrowserSession::new();
    let t = s.new_tab(true);
    assert!(t.is_incognito);
}

#[test]
fn close_last_tab_keeps_one() {
    let s = BrowserSession::new();
    let only = s.selected_tab_id();
    s.close_tab(only.clone());
    assert_eq!(s.tabs().len(), 1);
    // The kept tab must be a fresh blank one, not the closed id.
    assert_ne!(s.selected_tab_id(), only);
}

#[test]
fn close_selected_picks_neighbour() {
    let s = BrowserSession::new();
    // [A, B, C] with A selected. Each tab gets a page before the next is
    // created (v0.6.1 blank-tab dedup would otherwise reuse it).
    let a0 = s.selected_tab_id();
    s.navigate(a0, "a.example".to_string(), "google".to_string());
    let b = s.new_tab(false);
    s.navigate(b.id.clone(), "b.example".to_string(), "google".to_string());
    let c = s.new_tab(false);
    s.navigate(c.id.clone(), "c.example".to_string(), "google".to_string());
    let a = s.tabs()[0].id.clone();
    // Select B, then close it -> selection falls to the next tab (C).
    s.select_tab(b.id.clone());
    assert_eq!(s.selected_tab_id(), b.id);
    s.close_tab(b.id.clone());
    assert_eq!(s.selected_tab_id(), c.id);
    // Close A (non-selected) -> selection stays on C.
    s.close_tab(a.clone());
    assert_eq!(s.selected_tab_id(), c.id);
}

#[test]
fn navigate_resolves_url_and_leaves_home() {
    let s = BrowserSession::new();
    let id = s.selected_tab_id();
    let url = s.navigate(id.clone(), "example.com".to_string(), "google".to_string());
    assert_eq!(url, "https://example.com");
    assert_eq!(s.display_url(), "https://example.com");
    assert!(!s.on_home());
    assert_eq!(s.selected_tab().unwrap().url, "https://example.com");
}

#[test]
fn go_home_clears_page() {
    let s = BrowserSession::new();
    let id = s.selected_tab_id();
    s.navigate(id.clone(), "example.com".to_string(), "google".to_string());
    assert!(!s.on_home());
    s.go_home(id.clone());
    assert!(s.on_home());
    assert_eq!(s.display_url(), "");
}

#[test]
fn back_policy_four_branches() {
    let s = BrowserSession::new();
    let id = s.selected_tab_id();
    // 1) expanded address bar collapses first.
    assert_eq!(s.decide_back_action(true), BackAction::CollapseAddressBar);
    // 2) on a real page that can go back -> GoBack.
    s.navigate(id.clone(), "example.com".to_string(), "google".to_string());
    s.set_can_go_back(true);
    assert_eq!(s.decide_back_action(false), BackAction::GoBack);
    // 3) on a real page that cannot go back -> GoHome.
    s.set_can_go_back(false);
    assert_eq!(s.decide_back_action(false), BackAction::GoHome);
    // 4) on Home -> MinimizeApp (even if canGoBack were true).
    s.go_home(id.clone());
    s.set_can_go_back(true);
    assert_eq!(s.decide_back_action(false), BackAction::MinimizeApp);
}

#[test]
fn back_policy_repeatable_100_times() {
    let s = BrowserSession::new();
    let id = s.selected_tab_id();
    s.navigate(id.clone(), "example.com".to_string(), "google".to_string());
    s.set_can_go_back(true);
    for _ in 0..100 {
        assert_eq!(s.decide_back_action(false), BackAction::GoBack);
    }
}

#[test]
fn session_round_trips_and_drops_incognito() {
    let s = BrowserSession::new();
    // Seed a normal tab with content.
    let id = s.selected_tab_id();
    s.navigate(id.clone(), "https://a.com".to_string(), "google".to_string());
    s.set_title(id.clone(), "Site A".to_string());
    // Add an incognito tab; it must NOT be persisted.
    let inc = s.new_tab(true);
    s.select_tab(inc.id.clone());
    let json = s.save();
    // A fresh session restores from the JSON.
    let s2 = BrowserSession::new();
    assert!(s2.restore(json));
    let tabs = s2.tabs();
    assert_eq!(tabs.len(), 1, "incognito tab must not be saved");
    assert_eq!(tabs[0].url, "https://a.com");
    assert_eq!(tabs[0].title, "Site A".to_string());
    assert!(!tabs[0].is_incognito);
    // Selected id survives the round-trip.
    assert_eq!(s2.selected_tab_id(), tabs[0].id);
}

#[test]
fn restore_preserves_selected_id() {
    let s = BrowserSession::new();
    let a = s.selected_tab_id();
    s.navigate(a.clone(), "a.example".to_string(), "google".to_string());
    let b = s.new_tab(false).id;
    s.select_tab(b.clone());
    let json = s.save();
    let s2 = BrowserSession::new();
    assert!(s2.restore(json));
    assert_eq!(s2.selected_tab_id(), b);
    assert_ne!(s2.selected_tab_id(), a);
}

#[test]
fn restore_tolerant_of_corrupt_data() {
    let s = BrowserSession::new();
    assert!(!s.restore("".to_string()));
    assert!(!s.restore("not json".to_string()));
    assert!(!s.restore("{\"tabs\":[]}".to_string()));
    assert!(!s.restore("{\"selected_tab_id\":\"x\",\"tabs\":[{\"id\":\"x\"]}".to_string()));
    // State unchanged: still the single default tab.
    assert_eq!(s.tabs().len(), 1);
}

#[test]
fn open_fifty_tabs_no_crash() {
    let s = BrowserSession::new();
    for _ in 0..50 {
        // Navigate each new tab so the next "new tab" is not deduped
        // against a blank selected tab (v0.6.1).
        let t = s.new_tab(false);
        s.navigate(t.id.clone(), "example.com".to_string(), "google".to_string());
    }
    assert!(s.tabs().len() >= 50);
}

/// Many threads mix tab create/close/select, navigate, Back policy, and
/// save/restore on a single `BrowserSession` at once. The session's single
/// `Mutex` must never deadlock under this interleaving; a watchdog fails the
/// test after 10s instead of hanging CI. Per project rules every concurrent test
/// carries its own timeout.
#[test]
fn concurrent_session_mixed_no_deadlock() {
    use std::sync::mpsc;
    use std::sync::Arc;
    use std::thread;
    use std::time::Duration;

    let session = Arc::new(BrowserSession::new());
    let (done_tx, done_rx) = mpsc::channel();
    let mut handles = Vec::new();
    for i in 0..8usize {
        let s = session.clone();
        handles.push(thread::spawn(move || {
            for n in 0..500 {
                let id = s.selected_tab_id();
                s.new_tab(i % 2 == 0);
                s.navigate(id.clone(), "example.com".to_string(), "google".to_string());
                s.set_can_go_back(true);
                let _ = s.decide_back_action(n % 2 == 0);
                s.go_home(id.clone());
                s.close_tab(id.clone());
                let json = s.save();
                let _ = s.restore(json);
            }
        }));
    }
    thread::spawn(move || {
        for h in handles {
            let _ = h.join();
        }
        let _ = done_tx.send(());
    });
    match done_rx.recv_timeout(Duration::from_secs(10)) {
        Ok(_) => {}
        Err(_) => panic!("DEADLOCK: concurrent BrowserSession ops did not finish within 10s"),
    }
}
