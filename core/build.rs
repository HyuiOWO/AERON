//! Build script: generate the UniFFI scaffolding and Kotlin bindings.
//!
//! * `uniffi::generate_scaffolding` reads `src/aeron_core.udl` and emits
//!   `OUT_DIR/aeron_core.uniffi.rs`, which `lib.rs` includes via
//!   `uniffi::include_scaffolding!`.
//! * `uniffi_bindgen::generate_bindings` emits the Kotlin source consumed by the
//!   Android app into `../app/src/main/kotlin/uniffi/aeron_core`.
//!
//! We generate the bindings here (rather than with the `uniffi-bindgen` CLI)
//! because the standalone `uniffi-bindgen-cli` crate is not published for the
//! 0.27.x series, so there is no `cargo install uniffi-bindgen-cli` that works
//! with this runtime. Generating from the `uniffi_bindgen` library keeps the
//! version locked to the rest of the UniFFI 0.27 toolchain.

use camino::Utf8PathBuf;

fn main() {
    // 1) Rust scaffolding (included by lib.rs).
    uniffi::generate_scaffolding("src/aeron_core.udl").unwrap();

    // 2) Kotlin bindings for the Android app.
    let udl = Utf8PathBuf::from("src/aeron_core.udl");
    let out_dir = Utf8PathBuf::from("../app/src/main/kotlin/uniffi/aeron_core");
    std::fs::create_dir_all(&out_dir).expect("create Kotlin bindings directory");

    uniffi_bindgen::generate_bindings(
        &udl,
        None,
        uniffi_bindgen::BindingGeneratorDefault {
            target_languages: vec![uniffi_bindgen::bindings::TargetLanguage::Kotlin],
            try_format_code: false,
        },
        Some(&out_dir),
        None,
        None,
        false,
    )
    .expect("generate Kotlin bindings");

    println!("cargo:rerun-if-changed=src/aeron_core.udl");
    println!("cargo:rerun-if-changed=src/lib.rs");
}
