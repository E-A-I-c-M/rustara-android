# Tara Browser for Android

A fast, lightweight Android browser where **90% of the logic lives in Rust**
(`tara-core/`) and **10% lives in Kotlin / Jetpack Compose** (`android-app/`),
with two-way sync to **Zen Browser Spaces, Essentials, Pinned Tabs and open
tabs** through Mozilla Firefox Sync.

## Layout

```
tara-android/
├── build-rust.sh          # cargo-ndk build + UniFFI Kotlin binding generation
├── tara-core/             # Rust core (cdylib, UniFFI)
│   ├── Cargo.toml
│   └── src/
│       ├── lib.rs         # TaraEngine UniFFI object (API surface)
│       ├── models.rs      # ZenSpace, TabItem, SyncStatus records
│       ├── error.rs       # TaraError (uniffi::Error)
│       ├── db.rs          # SQLite schema, migrations, CRUD, unit tests
│       ├── adblock_engine.rs  # adblock::Engine wrapper + unit tests
│       └── bin/uniffi-bindgen.rs
├── android-app/           # Kotlin + Jetpack Compose shell (Phase 4)
├── STATUS.md              # Phase progress + environment notes + sync schema notes
└── AGENTS.md              # Engineering guardrails
```

## What works today

- **Phase 1 — `tara-core` foundation:** UniFFI records (`ZenSpace`, `TabItem`,
  `SyncStatus`), `TaraEngine` object with `ping`, Space and Tab CRUD, local
  SQLite initialization, and a working `uniffi-bindgen` setup (uniffi 0.33).
- **Phase 2 — Persistence + ad-blocker:** SQLite schema v1 (`spaces`, `tabs`,
  `sync_state`) behind a `PRAGMA user_version` migration runner; Brave's
  `adblock` engine wrapped in a thread-safe `AdblockEngine`;
  `TaraEngine.shouldBlockUrl(url, sourceUrl, resourceType)` and filter-list
  loading exported over UniFFI.

Phases 3 (Mozilla FxA + Zen Sync) and 4 (Compose shell) are next — see
[`STATUS.md`](STATUS.md).

## Building the Rust core

Prerequisites:

- Rust with the `aarch64-linux-android` target (`rustup target add aarch64-linux-android`)
- Android NDK (set `ANDROID_NDK_HOME`)
- `cargo-ndk` (`cargo install cargo-ndk`) for packaging the `.so`

```bash
# Unit tests (host)
cargo test --manifest-path tara-core/Cargo.toml --lib

# Cross-compile check for Android
export ANDROID_HOME=/path/to/android-sdk
export ANDROID_NDK_HOME=$ANDROID_HOME/ndk/<version>
export CC_aarch64_linux_android=$ANDROID_NDK_HOME/toolchains/llvm/prebuilt/darwin-x86_64/bin/aarch64-linux-android26-clang
export AR_aarch64_linux_android=$ANDROID_NDK_HOME/toolchains/llvm/prebuilt/darwin-x86_64/bin/llvm-ar
cargo check --manifest-path tara-core/Cargo.toml --target aarch64-linux-android

# Full build + Kotlin bindings (once android-app/ exists)
./build-rust.sh
```

## Architecture rules

- **UniFFI boundary:** only plain `#[derive(uniffi::Record)]` /
  `#[derive(uniffi::Enum)]` types, `#[derive(uniffi::Object)]` structs, and
  `#[uniffi::export]` methods. No lifetimes, generics, trait objects or raw
  pointers cross FFI.
- **Kotlin is UI only:** rendering, `WebView` hosting, and calling
  `TaraEngine`. Storage, ad-blocking, auth and sync stay in Rust.

## License

MPL-2.0
