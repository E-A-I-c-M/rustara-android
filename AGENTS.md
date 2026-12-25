# Tara Android Rewrite (Rust + Kotlin + Zen Sync)
- **Architecture:** Keep 90% of logic in `tara-core/` (Rust: sync, storage, adblock, state) and 10% in `android-app/` (Kotlin + Jetpack Compose + Android `WebView`).
- **UniFFI Boundary:** Only export `#[derive(uniffi::Record)]`, `#[derive(uniffi::Enum)]`, and `Arc<Object>` methods via `#[uniffi::export]`. Never expose lifetimes, generics, or complex traits across FFI.
- **Reference Repos:** Read `../Tara-Browser`, `../zen-desktop`, `../application-services`, `../adblock-rust`, `../uniffi-rs`, or `../nrb-zen-sync` when verifying schemas or crate APIs instead of guessing.
- **Build & Verify:** Always run `./build-rust.sh` after editing Rust code and fix all compiler errors before finishing a task. Never edit generated UniFFI `.kt` files manually.
- **Workflow:** Read `STATUS.md` first, make small atomic edits, and update `STATUS.md` when a step is complete.
