//! Host-side bindgen entry point used by `./build-rust.sh`:
//! `cargo run --bin uniffi-bindgen -- generate --library <libtara_core.so> --language kotlin --out-dir <dir>`

fn main() {
    uniffi::uniffi_bindgen_main();
}
