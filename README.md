# Rustara Browser for Android

The Rust edition of Tara Browser — a fast, lightweight Android browser where
**90% of the logic lives in Rust** (`tara-core/`) and **10% lives in Kotlin /
Jetpack Compose** (`android-app/`), with two-way sync to **Zen Browser Spaces,
Essentials, Pinned Tabs and open tabs** through Mozilla Firefox Sync, plus a
read-only mirror of your Zen bookmarks.

## Layout

```
tara-android/
├── build-rust.sh          # cargo-ndk build + UniFFI Kotlin binding generation
├── tara-core/             # Rust core (cdylib, UniFFI)
│   ├── Cargo.toml
│   └── src/
│       ├── lib.rs         # TaraEngine UniFFI object (API surface)
│       ├── models.rs      # ZenSpace, TabItem, BookmarkItem, SyncStatus records
│       ├── error.rs       # TaraError (uniffi::Error)
│       ├── db.rs          # SQLite schema, migrations, CRUD, unit tests
│       ├── adblock_engine.rs  # adblock::Engine wrapper + unit tests
│       ├── sync/          # FxA auth, BSO crypto, Hawk, StorageClient, Zen mapper, bookmarks
│       └── bin/uniffi-bindgen.rs
├── android-app/           # Kotlin + Jetpack Compose shell (UI only)
│   └── app/src/main/
│       ├── java/com/tara/browser/
│       │   ├── MainActivity.kt
│       │   ├── TaraViewModel.kt   # calls TaraEngine off the main thread
│       │   └── ui/                # Compose screens, sheets, WebView host, theme
│       └── res/font/              # Maple Mono NF (Regular/Medium/SemiBold/Bold)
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
- **Phase 3 — Mozilla FxA + Zen Sync:** authorization-code + PKCE login with
  scoped-key (`keys_jwe`) decryption and token-server Hawk credentials;
  encrypted Firefox Sync storage client (AES-256-CBC + HMAC-SHA256, collection
  key bootstrap, consistent paginated reads, conditional batched writes);
  Zen Spaces/Essentials/pinned/normal-tab pull into SQLite, conflict-safe save
  of tabs into a Space, and publishing of open mobile tabs to Firefox's `tabs`
  collection — all behind `TaraEngine` (`beginFxaLogin`, `completeFxaLogin`,
  `fxaLogout`, `syncNow`, `saveTabToSpace`).
- **Phase 4 — Compose shell:** `android-app/` whose UI follows the official
  Tara Browser design (Nebelwald fog, pages card deck + floating dock, Spaces
  pager with Essentials grid and icon switcher, bottom capsule browser chrome,
  Settings/Archive bottom sheets), with a WebView browser whose requests are
  checked against the Rust ad-blocker, Save-to-Space dialog (pinned / normal),
  FxA sign-in WebView, sync status and ad-block filter management. Typed in
  Maple Mono NF; R8-minified release build available.
- **Rustara edition additions:** local ("Custom") bookmarks + read-only Zen
  bookmarks from Firefox Sync's `bookmarks` collection (SQLite schema v2),
  bookmark pages behind the bookmark/ring glyphs in the Spaces switcher, a
  bookmark toggle in the browser address capsule, the left-edge black tab
  opening the on-device tabs, and a System / Light / Dark / **AMOLED black**
  appearance setting (Settings → Appearance → Theme).

See [`STATUS.md`](STATUS.md) for test counts and remaining follow-ups.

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

# Full build + Kotlin bindings (arm64-v8a .so + generated uniffi/tara_core/tara_core.kt)
export PATH="$HOME/.cargo/bin:$PATH"
./build-rust.sh
```

`build-rust.sh` writes the native library to
`android-app/app/src/main/jniLibs/arm64-v8a/` and the generated UniFFI
bindings to `android-app/app/src/main/java/uniffi/tara_core/`; both are
generated and git-ignored.

## Building the Android app

Prerequisites: JDK 17, the Android SDK (`platforms;android-35`,
`build-tools;35.0.0`), and `cargo-ndk` (`cargo install cargo-ndk`).

```bash
# Point Gradle at the Android SDK (or export ANDROID_HOME instead):
echo "sdk.dir=$ANDROID_HOME" > android-app/local.properties

./build-rust.sh
cd android-app && ./gradlew assembleDebug
# → app/build/outputs/apk/debug/app-debug.apk

# Optimized build (R8 + resource shrinking, signed with the debug key for sideloading)
./gradlew assembleRelease
# → app/build/outputs/apk/release/app-release.apk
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
