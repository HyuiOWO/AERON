# AERON Core (Rust)

The native core of AERON Browser. It wraps
[`adblock-rust`](https://github.com/brave/adblock-rust) (Brave's ad-blocking
engine) and exposes a small, stable FFI surface to the Kotlin/Android layer
through [UniFFI](https://github.com/mozilla/uniffi-rs).

## What it does

* Builds an ad-blocking engine from raw EasyList / uBlock Origin compatible
  filter-rule lines.
* Evaluates individual network requests (`check_network`) returning whether
  they should be blocked.
* Maintains a per-host whitelist (`add_to_whitelist`, `is_whitelisted`, ...).
* Counts blocked requests (`blocked_count`, `reset_stats`).

## Layout

```
core/
├── Cargo.toml
├── src/
│   ├── lib.rs            # Engine implementation + UniFFI glue
│   ├── aeron_core.udl    # FFI interface description
│   └── ...
├── tests/
│   └── adblock_test.rs   # Host integration tests (`cargo test`)
└── README.md
```

## Local development

```bash
# Run the unit/integration tests on the host (no Android needed):
cargo test

# Build the cdylib for the host (useful for generating bindings manually):
cargo build

# Cross-compile for Android and generate the Kotlin bindings:
../scripts/build-rust-android.sh
```

The Android app does not compile the Rust core itself; the CI pipeline
(`.github/workflows/android-build.yml`) cross-compiles it for `arm64-v8a` and
`armeabi-v7a`. The Kotlin bindings are generated automatically by `build.rs`
(which calls `uniffi_bindgen::generate_bindings`), writing the resulting `.so`
libraries + `.kt` files into the `app` module. No separate `uniffi-bindgen` CLI
install is needed (the `uniffi-bindgen-cli` crate is not published for 0.27.x).

## License

MPL-2.0. Third-party crate licenses (adblock-rust, uniffi, url, …) are
retained and listed in the root `README.md`.
