# AERON Browser

<p align="center">
  <img src="branding/logo.png" alt="AERON logo" width="160" />
</p>

**AERON** is an open-source Android web browser that is light, fast and
privacy-first. Its main difference: **ad blocking is built into the core**, written
in **Rust** (Brave's `adblock-rust`) and connected to Android through **UniFFI**.
Pages are rendered by Android System WebView; AERON does not ship its own
Chromium engine.

- No login required, no user data collected.
- No fake features or buttons that do nothing.
- Priorities: performance, APK size and maintainability.

> Status: **version 0.7.4** (the Latest release). Most logic has moved to Rust and CI
> runs a cold-start smoke test on an emulator, but the app has **not yet been fully
> tested on real devices**. See [`TODO.md`](TODO.md) and [`CHANGELOG.md`](CHANGELOG.md).

## Architecture: Rust owns the logic, Kotlin only draws

AERON uses a one-way data flow: Kotlin sends events into Rust, and Rust returns the
new state plus the actions that must be carried out.

```
Kotlin (Compose + WebView)  ──Action──▶  Rust core  ──▶  Update { UiState, Effects }
        ▲                                                         │
        └──────────── draw UiState, execute Effects ◀─────────────┘
```

- **Rust** (`core/`): tabs and session, Back-button policy, URL / search-term
  parsing, Vietnamese-aware text search, SQLite storage, ad blocking.
- **Kotlin** (`app/`): Compose UI, animation, WebView bridge, downloads, Android
  permissions. No business logic lives here.
- Android System WebView and Compose require Kotlin, so a 100% Rust app is not
  possible. The practical goal is logic in Rust with a thin Kotlin layer. Kotlin
  is formatted with Spotless/ktlint (120 columns, enforced in CI), and code size
  is measured on the formatted sources with `bash scripts/loc.sh`: the Rust core
  must stay at least 3x the size of the Kotlin logic layer.

Details: [`docs/ARCHITECTURE.md`](docs/ARCHITECTURE.md).

## Features

### Available
- WebView browsing with a compact address bar: bare-host label (Rust-built),
  shield icon with the per-page blocked-ad count, copy / clear / paste buttons,
  accent-insensitive omnibox suggestions from bookmarks and history, and
  multiple search engines.
- Back, forward, reload, stop, a loading progress bar and a connection-error page.
- Multiple tabs, **incognito tabs**, and **tab restore after the app is closed**.
- Tab grid with live page previews (4:3, undistorted), **tab groups**, **pinned
  tabs**, close others / all / blank tabs, recently-closed tab restore, and
  swipe-to-close / long-press reorder. Repeated "new tab" taps reuse the blank
  tab instead of stacking empty ones.
- **Ad and tracker blocking** with `adblock-rust` (EasyList / uBlock Origin syntax):
  on/off switch, per-site allowlist, blocked-request counter, custom filter-list
  URL, and an on-disk cache of the filter lists.
  Multiple lists (EasyList, EasyPrivacy, uBlock Ads/Privacy/Unbreak/Badware,
  ABPVN, AdGuard Base, Peter Lowe hosts format, plus your custom URL) with
  Balanced/Strong/Custom presets, per-list toggles with rule counts and
  update dates, cosmetic (element-hiding) filtering, a per-page shield
  panel showing blocked domains, and daily background updates. Note: since
  blocking happens inside Android WebView, in-stream video ads (e.g.
  YouTube) and service-worker requests cannot be blocked; same-origin
  (first-party) ad banners can only be hidden by cosmetic filtering, not
  by network rules. See AGENTS.md for the full list of WebView limits.
- **Caching & fast startup**: the compiled filter engine is serialized to a
  versioned on-disk cache (warm load instead of a full rebuild), tab
  previews and favicons are size-capped with oldest-first eviction, and
  the WebView cache policy is decided in Rust (online: default; offline:
  serve saved pages with a "saved copy" label; incognito: no cache, wiped
  on tab close). Settings → Cache shows sizes per type and can clear the
  web cache / previews / everything without touching history, bookmarks,
  settings or cookies.
- **Find in page**: a sliding find bar (menu → "Find in page") with match
  counts ("3/12"), previous/next stepping, and Back-to-close. The bar state
  lives in Rust; the search tries the query as typed first, then its
  diacritic-stripped form, so Vietnamese text is findable with or without
  tones.
- **Desktop site**: per-host toggle in the menu (remembered in Rust, never
  for incognito tabs). Rust decides the desktop User-Agent; the page reloads
  with a wide viewport.
- **Site information panel**: tap the shield/lock in the address bar for the
  host name, the connection security class (HTTPS/HTTP/local file, classified
  in Rust), how many requests were blocked on the page with the top blocked
  domains, and a per-site blocking on/off toggle.
- **Share & QR**: share the page via the system share sheet, copy the link,
  or show a QR code of the current page (the matrix is generated in Rust with
  the `qrcode` crate and drawn by Kotlin) with save/share-image actions.
- **Swipe the address bar sideways to switch tabs** (wraps around; Rust picks
  the target tab).
- **Video experience**: HTML5 fullscreen done properly — immersive system
  bars, display-cutout support, screen stays on, sensor-landscape (portrait
  videos are never forced sideways), and Back exits fullscreen first.
  An **autoplay
  toggle**, fullscreen **touch gestures** (left-half swipe = brightness,
  right-half swipe = volume, double-tap sides = ∓10s seek), on-screen
  **playback-speed** chips (0.5×–2×, snapped to the menu in Rust) and an
  **orientation-lock** button (all optional in Settings → Video).
- **Open from other apps & web features**: links and shared text from
  other apps land in the selected tab (cold or warm start); direct media
  links can be handed to another app from the menu. File uploads,
  JavaScript dialogs, pull-to-refresh, printing / save-as-PDF via the
  system print framework, and **per-site camera/microphone/location
  permissions** (default: ask; decisions remembered per origin, parsed
  in Rust).
- History: browse, search (works for Vietnamese without diacritics), delete.
  Bookmarks: add, rename, search.
- **Backup & restore** (Settings → Data & backup): export the whole profile
  (history, bookmarks with folders, settings, whitelist, desktop sites,
  site permissions, ad-block options) to a JSON file, then restore it with a
  two-step flow — preview first (entry counts, skipped rows, newer-version
  warning), then Merge (additive) or Replace (atomic, with a safety snapshot
  taken before anything is overwritten). Corrupt or foreign files are
  rejected without touching existing data. Bookmarks can also be imported
  from and exported to Chrome/Netscape HTML, preserving folders.
- Settings: System / Light / Dark / AMOLED theme, search engine, JavaScript.
- **Languages**: the UI is available in English and Vietnamese and follows
  the system language automatically (other system languages fall back to
  English; on Android 13+ AERON also appears in the system per-app language
  settings). The Rust core returns only ids and error codes — all display
  text is localized by Android resources.
- **Downloads manager**: a real in-app downloads screen backed by a
  Rust-side ledger — day groups (Today / Yesterday / This week / Older),
  live progress with speed and ETA while downloading, open / retry / cancel /
  delete per row, and clear-finished. Filenames are planned in Rust
  (sanitized and de-duplicated), executable files (`.apk`, `.exe`, …) need
  an explicit confirmation, and a completion notification deep-links back
  into the screen. The transfer itself still uses Android's DownloadManager.
- Ships both `app-debug.apk` and an R8-optimized `app-release.apk` in every
  release (same signing key, so the release build installs over the debug one).
- A crash-report dialog when the app failed on its previous run.
- Data from version 0.5.3 is migrated automatically on update.

### Planned (logic written in Rust)
Background audio playback (foreground service + media session; split out of
0.7.1 because its behaviour varies too much across Android versions/OEMs to
verify on an emulator), reader mode (article extraction), QR scanning with
the camera, a home page with shortcuts. See [`TODO.md`](TODO.md).

## Tech stack

| Component            | Technology                                              |
|----------------------|---------------------------------------------------------|
| Core                 | Rust (`core/`, crate `aeron-core`)                      |
| Rust–Kotlin bridge   | UniFFI 0.27.3 (UDL file, generated Kotlin bindings)     |
| Ad blocking          | `adblock-rust` 0.8.12 (by Brave)                        |
| Storage              | `rusqlite` (bundled SQLite), file `aeron.db`            |
| UI                   | Kotlin, Jetpack Compose, Material 3                     |
| Rendering engine     | Android System WebView                                  |
| Build / CI           | Gradle, GitHub Actions (ARM64 + ARMv7 APK, API 26+)     |

## Project layout

```
AERON/
├── app/                  # Android: Compose UI, WebView, downloads
├── core/                 # Rust core
│   ├── src/lib.rs        #   ad blocking (AdblockEngine)
│   ├── src/session.rs    #   tabs, session, Back, dispatch(Action) → Update
│   ├── src/storage.rs    #   SQLite: history, bookmarks, settings, backup
│   ├── src/downloads.rs  #   download ledger, filename policy, speed meter
│   ├── src/url.rs        #   URL / search-term parsing, search engines
│   ├── src/text.rs       #   Vietnamese text normalization, fuzzy search
│   ├── src/qr.rs         #   QR module matrix for the page-QR dialog
│   ├── src/video.rs      #   PiP gate, fullscreen orientation, gesture levels
│   ├── src/aeron_core.udl
│   └── tests/
├── docs/ARCHITECTURE.md
├── scripts/              # build-rust-android.sh, loc.sh, setup-dev.sh
├── .github/workflows/    # android-build, android-test, build-and-test,
│                         # release, smoke-test (emulator)
├── branding/             # logo
└── AGENTS.md  TODO.md  CHANGELOG.md  LICENSE  THIRD_PARTY_LICENSES.md
```

## Building

AERON builds its APK on **GitHub Actions**, so you do not need the Android SDK/NDK
on your own machine. Every PR runs Rust checks (fmt, clippy, tests), an Android
compile, an APK build and a cold-start smoke test on an emulator. Merging into
`main` creates a **Latest** release with the APK attached.

### Local build (needs Android SDK + NDK + Rust)

> The repository includes the Gradle wrapper (`gradlew`, `gradlew.bat`,
> `gradle/wrapper/`), so no separate Gradle install is needed.

```bash
# 1. Build the Rust core for Android and generate the Kotlin bindings
export ANDROID_NDK_HOME=$ANDROID_HOME/ndk/26.1.10909125
bash scripts/build-rust-android.sh

# 2. Build the debug APK
./gradlew :app:assembleDebug
```

### Testing

```bash
cd core && cargo test             # Rust core tests (tabs, storage, URL, ad blocking)
bash scripts/loc.sh               # Rust vs. Kotlin line counts
./gradlew :app:testDebugUnitTest  # Android unit tests
```

## Installing the APK

1. Open the **Releases** page and download `app-debug.apk` from the **Latest**
   release (the newest versioned release — it carries the "Latest" label;
   versioned releases are always published as Latest, not pre-releases).
   (Alternatively: **Actions** → **Android Build (Debug APK)** →
   artifact `aeron-debug-apk`.)
2. Copy `app-debug.apk` to an Android device (API 26+).
3. Allow installing from unknown sources in Android settings.
4. Open the file and install.

> **Update note (since 0.4.1):** the debug APK is signed with a fixed keystore kept
> in the repo (`app/debug.keystore`) so new builds install over old ones. Version
> 0.4.1 changed the signing key compared with older pre-releases, so **you must
> uninstall an older build once**. After that, updates install over the existing
> app and **keep your data** (history, bookmarks, settings).

## License

Licensed under **MPL-2.0**. Third-party libraries keep their original licenses; see
[`THIRD_PARTY_LICENSES.md`](THIRD_PARTY_LICENSES.md).

## Known limitations

Some requests (from Service Workers, preload) do not pass through WebView's
interception API, so they cannot be blocked with the current approach. Details in
[`AGENTS.md`](AGENTS.md).

Video notes: background playback (keeping audio going with the screen off)
is **not** in 0.7.4 — it is planned for a later release. In-stream video ads
(e.g. YouTube) cannot be blocked, because media requests do not pass through
WebView's interception API.
