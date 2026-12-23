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

/// Many threads hammer `check_network` (read-locked engine) and the whitelist
/// (read/write-locked set) at the same time. A contended or re-entrant lock must
/// NOT deadlock the suite: a watchdog fails the test after 15s instead of
/// hanging CI. Per project rules every concurrent test carries its own timeout.
#[test]
fn concurrent_check_network_no_deadlock() {
    use std::sync::mpsc;
    use std::sync::Arc;
    use std::thread;
    use std::time::Duration;

    let engine = Arc::new(AdblockEngine::new(sample_rules()));
    let (done_tx, done_rx) = mpsc::channel();
    let mut handles = Vec::new();
    for t in 0..8usize {
        let e = engine.clone();
        handles.push(thread::spawn(move || {
            for _ in 0..2000 {
                let _ = e.check_network(
                    "https://securepub.ad.doubleclick.net/foo/bar".to_string(),
                    "https://news.example.org/article".to_string(),
                    "script".to_string(),
                );
            }
            // Also churn the whitelist from several threads.
            if t % 2 == 0 {
                e.add_to_whitelist("news.example.org".to_string());
            } else {
                e.remove_from_whitelist("news.example.org".to_string());
            }
            let _ = e.is_whitelisted("news.example.org".to_string());
            let _ = e.blocked_count();
        }));
    }
    // Watchdog: join all workers, then signal; main fails fast if it never does.
    thread::spawn(move || {
        for h in handles {
            let _ = h.join();
        }
        let _ = done_tx.send(());
    });
    match done_rx.recv_timeout(Duration::from_secs(15)) {
        Ok(_) => {}
        Err(_) => panic!("DEADLOCK: concurrent check_network did not finish within 15s"),
    }
}

// --- v0.6.2: multi-list management, request types, cosmetic, shield ---

fn temp_file(name: &str, body: &str) -> String {
    let path = std::env::temp_dir().join(format!("aeron_test_{}_{}.txt", std::process::id(), name));
    std::fs::write(&path, body).expect("write temp list");
    path.to_string_lossy().into_owned()
}

#[test]
fn guess_request_types_from_extension_accept_and_xhr() {
    use uniffi_aeron_core::guess_request_type;
    let g = |u: &str, a: &str, main: bool, xhr: bool| guess_request_type(u.to_string(), a.to_string(), main, xhr);
    assert_eq!(g("https://a.com/x.js?v=2", "*/*", false, false), "script");
    assert_eq!(g("https://a.com/style.css", "*/*", false, false), "stylesheet");
    assert_eq!(g("https://a.com/img/banner.PNG", "", false, false), "image");
    assert_eq!(g("https://a.com/font.woff2", "", false, false), "font");
    assert_eq!(g("https://a.com/movie.mp4", "", false, false), "media");
    assert_eq!(g("https://a.com/frame.html", "", false, false), "subdocument");
    assert_eq!(g("https://a.com/api", "application/json", false, true), "xmlhttprequest");
    assert_eq!(g("https://a.com/noext", "text/javascript", false, false), "script");
    assert_eq!(g("https://a.com/", "text/html", true, false), "document");
    assert_eq!(g("https://a.com/beacon", "", false, false), "other");
}

#[test]
fn document_requests_are_never_blocked() {
    let engine = AdblockEngine::new(vec!["||example.org^".to_string()]);
    let res = engine.check_network(
        "https://example.org/".to_string(),
        "https://example.org/".to_string(),
        "document".to_string(),
    );
    assert!(!res.matched, "main-frame document must never match");
}

#[test]
fn third_party_option_uses_registrable_domain() {
    let engine = AdblockEngine::new(vec!["||ads.example.com^$third-party".to_string()]);
    let from_other_site = engine.check_network(
        "https://ads.example.com/x.js".to_string(),
        "https://news.site.org/".to_string(),
        "script".to_string(),
    );
    assert!(from_other_site.matched, "third-party context must block");
    let from_same_registrable = engine.check_network(
        "https://ads.example.com/x.js".to_string(),
        "https://www.ads.example.com/page".to_string(),
        "script".to_string(),
    );
    assert!(!from_same_registrable.matched, "same registrable domain is first-party");
}

#[test]
fn reload_from_files_validates_hosts_and_popups() {
    let engine = AdblockEngine::new(sample_rules());
    let hosts = temp_file("hosts", "0.0.0.0 ads.tracker.example\n127.0.0.1 pixel.example.net\n# comment\n");
    let popup = temp_file("popup", "||promo.example.com^$popup\n");
    let files = vec![
        uniffi_aeron_core::FilterFile { id: "hosts".to_string(), path: hosts.clone() },
        uniffi_aeron_core::FilterFile { id: "popup".to_string(), path: popup.clone() },
    ];
    // Popups disabled: $popup rule is stripped, hosts rules still converted.
    let results = engine.reload_from_files(files.clone(), false);
    assert_eq!(results.len(), 2);
    assert_eq!(results[0].rules, 2, "hosts lines converted: {:?}", results[0].error);
    assert!(results[0].error.is_empty());
    let blocked = engine.check_network(
        "https://ads.tracker.example/x.js".to_string(),
        "https://news.example.org/".to_string(),
        "script".to_string(),
    );
    assert!(blocked.matched, "hosts-converted rule must block");
    let popup_req = engine.check_network(
        "https://promo.example.com/pop".to_string(),
        "https://news.example.org/".to_string(),
        "subdocument".to_string(),
    );
    assert!(!popup_req.matched, "$popup rule stripped when popups are off");
    // Empty file: error reported, previous engine kept.
    let empty = temp_file("empty", "\n# only a comment\n");
    let results = engine.reload_from_files(
        vec![uniffi_aeron_core::FilterFile { id: "empty".to_string(), path: empty }],
        true,
    );
    assert_eq!(results[0].error, "empty");
    assert_eq!(results[0].rules, 0);
    let still = engine.check_network(
        "https://ads.tracker.example/x.js".to_string(),
        "https://news.example.org/".to_string(),
        "script".to_string(),
    );
    assert!(still.matched, "previous engine survives an all-invalid reload");
    let _ = std::fs::remove_file(&hosts);
    let _ = std::fs::remove_file(&popup);
}

#[test]
fn cosmetic_css_hides_selectors_and_respects_exceptions_and_toggle() {
    // Hostname-specific hide rules are returned as CSS for the page.
    // (Generic `##` class rules need the page's classes via
    // `hidden_class_id_selectors`, which the WebView bridge does not fetch.)
    let engine = AdblockEngine::new(vec![
        "example.org##.ad-banner".to_string(),
        "other.org##.track-box".to_string(),
    ]);
    let css = engine.cosmetic_css("https://example.org/article".to_string());
    assert!(css.contains(".ad-banner"), "domain hide selector present: {css}");
    assert!(!css.contains(".track-box"), "other-domain selector must not leak: {css}");
    // A #@# exception unhides the selector for that domain.
    let engine = AdblockEngine::new(vec![
        "example.org##.ad-banner".to_string(),
        "example.org#@#.ad-banner".to_string(),
    ]);
    assert!(
        engine.cosmetic_css("https://example.org/".to_string()).is_empty(),
        "exception must remove the domain selector"
    );
    // $generichide suppresses cosmetic hiding for the domain entirely.
    let engine = AdblockEngine::new(vec![
        "example.org##.ad-banner".to_string(),
        "@@||example.org$generichide".to_string(),
    ]);
    assert!(
        engine.cosmetic_css("https://example.org/".to_string()).is_empty(),
        "generichide must suppress cosmetic CSS"
    );
    // The cosmetic master switch empties the result.
    engine.set_cosmetic_enabled(false);
    assert!(engine.cosmetic_css("https://example.org/".to_string()).is_empty());
}

#[test]
fn registry_and_presets() {
    let lists = uniffi_aeron_core::filter_lists("https://my.example/list.txt".to_string());
    let ids: Vec<&str> = lists.iter().map(|l| l.id.as_str()).collect();
    assert!(ids.contains(&"easylist") && ids.contains(&"abpvn") && ids.contains(&"peterlowe") && ids.contains(&"custom"));
    let custom = lists.iter().find(|l| l.id == "custom").unwrap();
    assert_eq!(custom.url, "https://my.example/list.txt");
    let peter = lists.iter().find(|l| l.id == "peterlowe").unwrap();
    assert!(peter.hosts_format);
    // v0.6.3: balanced is language-aware — ABPVN only for Vietnamese locales.
    let balanced_vi = uniffi_aeron_core::preset_list_ids("balanced".to_string(), "vi".to_string());
    assert!(balanced_vi.contains(&"easylist".to_string()) && balanced_vi.contains(&"abpvn".to_string()));
    let balanced_en = uniffi_aeron_core::preset_list_ids("balanced".to_string(), "en".to_string());
    assert!(balanced_en.contains(&"easylist".to_string()) && !balanced_en.contains(&"abpvn".to_string()));
    let balanced_vn = uniffi_aeron_core::preset_list_ids("balanced".to_string(), "vi-VN".to_string());
    assert!(balanced_vn.contains(&"abpvn".to_string()));
    let strong = uniffi_aeron_core::preset_list_ids("strong".to_string(), "en".to_string());
    assert!(strong.len() > balanced_vi.len() && strong.contains(&"abpvn".to_string()) && !strong.contains(&"custom".to_string()));
    assert!(uniffi_aeron_core::preset_list_ids("bogus".to_string(), "en".to_string()) == balanced_en);
    assert!(uniffi_aeron_core::preset_list_ids("custom".to_string(), "vi".to_string()).is_empty());
}

#[test]
fn blocked_domains_breakdown_per_page() {
    let engine = AdblockEngine::new(sample_rules());
    for _ in 0..3 {
        engine.check_network(
            "https://securepub.ad.doubleclick.net/foo".to_string(),
            "https://news.example.org/a".to_string(),
            "script".to_string(),
        );
    }
    engine.check_network(
        "https://securepub.ad.doubleclick.net/foo".to_string(),
        "https://other.example.net/b".to_string(),
        "script".to_string(),
    );
    let doms = engine.blocked_domains_for("news.example.org".to_string());
    assert_eq!(doms.len(), 1);
    assert_eq!(doms[0].domain, "securepub.ad.doubleclick.net");
    assert_eq!(doms[0].count, 3);
    assert!(engine.blocked_domains_for("other.example.net".to_string())[0].count == 1);
}

#[test]
fn perf_measurements_print() {
    // Prints machine-readable PERF lines for docs/PERF.md (CI greps them).
    // Bounds are deliberately loose (CI runners vary); the printed numbers
    // are the record, not a tight gate.
    let mut rules: Vec<String> = Vec::new();
    for i in 0..2000 {
        rules.push(format!("||ads{i}.example.com^"));
        rules.push(format!("||tracker{i}.example.net^$script"));
        rules.push(format!("example{i}.org##.ad-banner-{i}"));
    }
    let t0 = std::time::Instant::now();
    let engine = AdblockEngine::new(rules);
    let load_ms = t0.elapsed().as_millis();
    for i in 0..2000 {
        engine.check_network(
            format!("https://ads{}.example.com/x.js", i % 97),
            "https://news.example.org/".to_string(),
            "script".to_string(),
        );
    }
    let n = 20000u64;
    let mut durs: Vec<u64> = Vec::with_capacity(n as usize);
    for i in 0..n {
        let url = if i % 3 == 0 {
            format!("https://ads{}.example.com/banner.js", i % 2000)
        } else {
            format!("https://cdn.example.org/lib{}.js", i % 500)
        };
        let t = std::time::Instant::now();
        engine.check_network(url, "https://news.example.org/article".to_string(), "script".to_string());
        durs.push(t.elapsed().as_nanos() as u64);
    }
    durs.sort_unstable();
    let avg = durs.iter().sum::<u64>() / n;
    let p99 = durs[(n as f64 * 0.99) as usize];
    eprintln!(
        "PERF check_network_avg_us={} check_network_p99_us={} n={} engine_build_ms={} rules=6000",
        avg / 1000,
        p99 / 1000,
        n,
        load_ms
    );
    assert!(avg < 5_000_000, "average check too slow: {avg}ns");
}

// ===== v0.6.2 PR3: engine cache / cache_mode_for / eviction / index =====

#[test]
fn cache_mode_policy() {
    assert_eq!(
        uniffi_aeron_core::cache_mode_for("https://a.b/".into(), true, true, true),
        "no_cache"
    );
    assert_eq!(
        uniffi_aeron_core::cache_mode_for("https://a.b/".into(), true, false, true),
        "default"
    );
    assert_eq!(
        uniffi_aeron_core::cache_mode_for("https://a.b/".into(), false, false, true),
        "cache_else_network"
    );
    // saved pages disabled -> default policy even offline
    assert_eq!(
        uniffi_aeron_core::cache_mode_for("https://a.b/".into(), false, false, false),
        "default"
    );
    // incognito wins even offline
    assert_eq!(
        uniffi_aeron_core::cache_mode_for("https://a.b/".into(), false, true, true),
        "no_cache"
    );
}

#[test]
fn cache_eviction_oldest_first() {
    let entries = vec![
        uniffi_aeron_core::CacheEntry {
            name: "a".into(),
            size: 100,
            last_used_ms: 300,
        },
        uniffi_aeron_core::CacheEntry {
            name: "b".into(),
            size: 100,
            last_used_ms: 100,
        },
        uniffi_aeron_core::CacheEntry {
            name: "c".into(),
            size: 100,
            last_used_ms: 200,
        },
    ];
    assert_eq!(uniffi_aeron_core::cache_total_size(entries.clone()), 300);
    // under cap: nothing evicted
    assert!(uniffi_aeron_core::cache_evictions(entries.clone(), 300).is_empty());
    assert!(uniffi_aeron_core::cache_evictions(entries.clone(), 500).is_empty());
    // cap 200 -> evict oldest (b)
    assert_eq!(
        uniffi_aeron_core::cache_evictions(entries.clone(), 200),
        vec!["b".to_string()]
    );
    // cap 100 -> evict b, c (oldest first)
    assert_eq!(
        uniffi_aeron_core::cache_evictions(entries.clone(), 100),
        vec!["b".to_string(), "c".to_string()]
    );
    // cap 0 -> evict all, oldest first
    assert_eq!(
        uniffi_aeron_core::cache_evictions(entries, 0),
        vec!["b".to_string(), "c".to_string(), "a".to_string()]
    );
}

fn write_rule_file(dir: &std::path::Path, name: &str, content: &str) -> String {
    let p = dir.join(name);
    std::fs::write(&p, content).expect("write rules");
    p.to_string_lossy().into_owned()
}

#[test]
fn engine_cache_round_trip_and_invalidation() {
    let dir = std::env::temp_dir().join(format!(
        "aeron_engine_cache_test_{}",
        std::process::id()
    ));
    let _ = std::fs::remove_dir_all(&dir);
    std::fs::create_dir_all(&dir).expect("temp dir");
    let f1 = write_rule_file(&dir, "list-a.txt", "||ads.example.com^\n");
    let cache = dir.join("engine.cache").to_string_lossy().into_owned();
    let files = vec![uniffi_aeron_core::FilterFile {
        id: "a".into(),
        path: f1.clone(),
    }];

    let engine = uniffi_aeron_core::AdblockEngine::new(vec![]);
    let results = engine.reload_from_files(files.clone(), true);
    assert_eq!(results.len(), 1);
    assert!(results[0].error.is_empty(), "reload error: {}", results[0].error);
    assert!(engine.save_engine_cache(cache.clone(), files.clone(), true));

    // Fresh engine: check_network blocks nothing, cache load restores rules.
    let fresh = uniffi_aeron_core::AdblockEngine::new(vec![]);
    assert!(!fresh
        .check_network(
            "https://ads.example.com/banner.js".into(),
            "https://site.example/".into(),
            "script".into()
        )
        .matched);
    assert!(fresh.load_engine_cache(cache.clone(), files.clone(), true));
    assert!(fresh
        .check_network(
            "https://ads.example.com/banner.js".into(),
            "https://site.example/".into(),
            "script".into()
        )
        .matched);

    // Different popups flag -> hash mismatch -> refuse.
    let fresh2 = uniffi_aeron_core::AdblockEngine::new(vec![]);
    assert!(!fresh2.load_engine_cache(cache.clone(), files.clone(), false));

    // File changed (mtime/length) -> hash mismatch -> refuse.
    write_rule_file(
        &dir,
        "list-a.txt",
        "||ads.example.com^\n||tracker.example.net^\n",
    );
    let fresh3 = uniffi_aeron_core::AdblockEngine::new(vec![]);
    assert!(!fresh3.load_engine_cache(cache.clone(), files.clone(), true));

    // Missing cache file -> refuse (no panic).
    let fresh4 = uniffi_aeron_core::AdblockEngine::new(vec![]);
    assert!(!fresh4.load_engine_cache(
        dir.join("nope.cache").to_string_lossy().into_owned(),
        files,
        true
    ));

    let _ = std::fs::remove_dir_all(&dir);
}

// ===== v0.6.3 PR2: generic cosmetic, stats, popup, offline samples =====

#[test]
fn cosmetic_generic_hides_present_class_and_id() {
    let engine = AdblockEngine::new(vec![
        "##.ad-banner".to_string(),
        "###adpromo".to_string(),
        "##.keep-me".to_string(),
    ]);
    let css = engine.cosmetic_generic_css(
        "https://site.example/".to_string(),
        vec!["ad-banner".to_string(), "content".to_string()],
        vec!["adpromo".to_string(), "main".to_string()],
    );
    assert!(css.contains(".ad-banner"), "present class must hide: {css}");
    assert!(css.contains("#adpromo"), "present id must hide: {css}");
    assert!(!css.contains(".content"), "unruled class must stay: {css}");
    assert!(!css.contains(".keep-me"), "absent class must not be emitted: {css}");
    // Cosmetic master switch off -> no generic CSS either.
    engine.set_cosmetic_enabled(false);
    let css = engine.cosmetic_generic_css(
        "https://site.example/".to_string(),
        vec!["ad-banner".to_string()],
        vec![],
    );
    assert!(css.is_empty(), "cosmetic off must yield empty CSS: {css}");
}

#[test]
fn cosmetic_generic_respects_exceptions_and_generichide() {
    // Hostname-scoped exception: .ad-banner is un-hidden on example.com
    // (adblock-rust routes host-scoped #@# into the exceptions set).
    let engine = AdblockEngine::new(vec![
        "##.ad-banner".to_string(),
        "example.com#@#.ad-banner".to_string(),
    ]);
    let css = engine.cosmetic_generic_css(
        "https://example.com/".to_string(),
        vec!["ad-banner".to_string()],
        vec![],
    );
    assert!(!css.contains(".ad-banner"), "exception must win: {css}");

    // $generichide for the host: no generic rules at all.
    let engine = AdblockEngine::new(vec![
        "##.ad-banner".to_string(),
        "@@||site.example^$generichide".to_string(),
    ]);
    let css = engine.cosmetic_generic_css(
        "https://site.example/page".to_string(),
        vec!["ad-banner".to_string()],
        vec![],
    );
    assert!(css.is_empty(), "generichide must suppress generic CSS: {css}");
    // Other hosts are unaffected.
    let css = engine.cosmetic_generic_css(
        "https://other.example/".to_string(),
        vec!["ad-banner".to_string()],
        vec![],
    );
    assert!(css.contains(".ad-banner"), "generichide is host-scoped: {css}");
}

#[test]
fn cosmetic_generic_works_on_ip_page() {
    // Loopback/IP pages must not blow up url_cosmetic_resources.
    let engine = AdblockEngine::new(vec!["##.ad-banner".to_string()]);
    let css = engine.cosmetic_generic_css(
        "http://127.0.0.1:8080/".to_string(),
        vec!["ad-banner".to_string()],
        vec![],
    );
    assert!(css.contains(".ad-banner"), "IP page generic CSS: {css}");
}

#[test]
fn path_rule_matches_loopback_requests() {
    let engine = AdblockEngine::new(vec!["/ads/".to_string()]);
    assert!(engine
        .check_network(
            "http://127.0.0.1:8080/ads/banner.gif".to_string(),
            "http://localhost:8080/".to_string(),
            "image".to_string(),
        )
        .matched);
    assert!(engine
        .check_network(
            "http://localhost:8080/ads/ad.js".to_string(),
            "http://127.0.0.1:8080/".to_string(),
            "script".to_string(),
        )
        .matched);
    assert!(!engine
        .check_network(
            "http://127.0.0.1:8080/content/story.html".to_string(),
            "http://localhost:8080/".to_string(),
            "image".to_string(),
        )
        .matched);
}

#[test]
fn engine_stats_counts_inspected_and_blocked() {
    let engine = AdblockEngine::new(sample_rules());
    let s0 = engine.engine_stats();
    assert_eq!(s0.inspected, 0);
    assert_eq!(s0.blocked, 0);
    let _ = engine.check_network(
        "https://www.doubleclick.net/banner.js".into(),
        "https://site.example/".into(),
        "script".into(),
    );
    let _ = engine.check_network(
        "https://site.example/app.js".into(),
        "https://site.example/".into(),
        "script".into(),
    );
    let s1 = engine.engine_stats();
    assert_eq!(s1.inspected, 2, "both subresource checks are inspected");
    assert!(s1.blocked >= 1, "the doubleclick request blocks: {s1:?}");
    // Document requests never reach matching and are not inspected.
    let _ = engine.check_network(
        "https://www.doubleclick.net/".into(),
        "https://site.example/".into(),
        "document".into(),
    );
    assert_eq!(engine.engine_stats().inspected, 2);
    engine.reset_stats();
    assert_eq!(engine.engine_stats().inspected, 0);
    assert_eq!(engine.engine_stats().blocked, 0);
}

#[test]
fn popup_decision_gesture_and_toggle() {
    let engine = AdblockEngine::new(vec!["||pop.example^$popup".to_string()]);
    // Toggle on + no gesture -> blocked (popup rule or generic toggle).
    assert!(engine.should_block_popup(
        "https://pop.example/x".into(),
        "https://site.example/".into(),
        false,
        true
    ));
    assert!(engine.should_block_popup(
        "https://unrelated.example/landing".into(),
        "https://site.example/".into(),
        false,
        true
    ));
    // User gesture -> allowed.
    assert!(!engine.should_block_popup(
        "https://pop.example/x".into(),
        "https://site.example/".into(),
        true,
        true
    ));
    // Toggle off -> allowed.
    assert!(!engine.should_block_popup(
        "https://pop.example/x".into(),
        "https://site.example/".into(),
        false,
        false
    ));
}

#[test]
fn offline_sample_rules_block_ads_not_content() {
    // Trimmed sample mirroring real EasyList/ABPVN rule shapes (always runs,
    // no network) — the live counterpart is core/tests/live_lists_test.rs.
    let engine = AdblockEngine::new(vec![
        "||pagead2.googlesyndication.com^".to_string(),
        "||doubleclick.net^".to_string(),
        "||listnhacai88.com^*.gif$image".to_string(),
        "/ads/*.gif".to_string(),
    ]);
    let blocked = |url: &str, ty: &str| {
        engine
            .check_network(url.into(), "https://example.com/".into(), ty.into())
            .matched
    };
    assert!(blocked("https://pagead2.googlesyndication.com/pagead/js/adsbygoogle.js", "script"));
    assert!(blocked("https://www.doubleclick.net/doubleclick.js", "script"));
    assert!(blocked("https://listnhacai88.com/banner.gif", "image"));
    assert!(blocked("https://example.com/ads/promo.gif", "image"));
    assert!(!blocked("https://developer.android.com/js/main.js", "script"));
    assert!(!blocked("https://www.wikipedia.org/static/js/main.js", "script"));
}
