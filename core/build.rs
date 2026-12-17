//! Build script: generate the UniFFI scaffolding from the UDL definition.
//!
//! `uniffi::generate_scaffolding` reads `src/aeron_core.udl` and emits
//! `OUT_DIR/aeron_core.uniffi.rs`, which `uniffi::include_scaffolding!` in
//! `lib.rs` then includes. Without this step the `include_scaffolding!` macro
//! fails with "This macro assumes the crate has a build.rs script".

fn main() {
    uniffi::generate_scaffolding("src/aeron_core.udl").unwrap();
}
