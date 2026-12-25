# Current Status

## Done
- Reference repos cloned; workspace guardrails (`AGENTS.md`, `.opencodeignore`, `SKILL.md`) created.
- **Phase 1 — `tara-core` foundation (complete):**
  - `tara-core/Cargo.toml`: `cdylib` + `lib` crate, `uniffi-bindgen` bin target; deps `uniffi 0.33` (cli, tokio), `tokio`, `serde`, `serde_json`, `rusqlite 0.44` (bundled), `thiserror 2`, `reqwest 0.12` (rustls-tls, json), `adblock 0.14`.
  - `src/models.rs`: `ZenSpace`, `TabItem`, `SyncStatus` UniFFI records.
  - `src/error.rs`: `TaraError` (`uniffi::Error`, `thiserror::Error`).
  - `src/db.rs`: SQLite open + `PRAGMA user_version` migration runner; schema v1 with `spaces`, `tabs`, `sync_state`; CRUD for spaces/tabs and state get/set/delete.
  - `src/lib.rs`: `TaraEngine` UniFFI object — `new(db_path)`, `ping()`, `sync_status()`, Space CRUD (`list_spaces`, `get_space`, `upsert_space`, `delete_space`), Tab CRUD (`list_tabs`, `list_tabs_for_space`, `get_tab`, `upsert_tab`, `delete_tab`).
  - `src/bin/uniffi-bindgen.rs`: `uniffi::uniffi_bindgen_main()`.
  - Verified: `cargo check --manifest-path tara-core/Cargo.toml --target aarch64-linux-android` passes (also host `cargo check` and host cdylib build).
  - Verified: `uniffi-bindgen generate --library <cdylib> --language kotlin` emits `uniffi/tara_core/tara_core.kt` with `TaraEngine`, `ZenSpace`, `TabItem`, `SyncStatus`.
  - `build-rust.sh` fixed: bindgen must run from inside `tara-core/` (uniffi 0.33 invokes `cargo metadata` in cwd); added `--no-format` (ktlint not installed).
- **Phase 2 — SQLite persistence + Rust ad-blocker (complete):**
  - `adblock` dependency now uses `default-features = false, features = ["embedded-domain-resolver", "full-regex-handling"]` (drops `single-thread` so `adblock::Engine` is `Send + Sync`, required by UniFFI objects).
  - `src/adblock_engine.rs`: `AdblockEngine` (`RwLock`-guarded engine + raw filter lists so adding a list rebuilds the engine); `add_filter_list`, `clear`, `list_count`, `should_block_url(url, source_url, resource_type) -> bool`. Resource types are normalized ("main_frame"→"document", "IMG"→"image", "xhr"/"xmlhttprequest"→"xhr", etc.); malformed URLs are never blocked; invalid source URLs fall back to empty source.
  - `TaraEngine` exports `should_block_url`, `add_adblock_filter_list(list_text)`, `clear_adblock_filters()`, `adblock_list_count() -> u32` (Kotlin names: `shouldBlockUrl`, `addAdblockFilterList`, `clearAdblockFilters`, `adblockListCount`).
  - `src/db.rs`: documented schema v1 (`spaces`, `tabs` = pinned + essential + regular local tabs, `sync_state` = FxA/Sync tokens + metadata) with `PRAGMA user_version` migration runner.
  - Tests: `cargo test --manifest-path tara-core/Cargo.toml --lib` → **24 passed** (15 SQLite CRUD/migration/state tests in `db.rs`, 9 ad-block matching tests in `adblock_engine.rs`). `cargo check --target aarch64-linux-android` passes. Kotlin bindings regenerated on host and confirmed to contain `shouldBlockUrl`, `addAdblockFilterList`, `clearAdblockFilters`, `adblockListCount`.
- GitHub repository created and pushed (`main`): https://github.com/E-A-I-c-M/tara-android (private).
- **Phase 3 — Mozilla FxA auth & Zen Browser sync engine (complete):**
  - `tara-core/src/sync/mod.rs`: `SyncError` (+ `Unauthorized`, `UnsupportedVersion`, `SessionInvalid`, `TotpRequired`, `TargetMissing`, `IncompleteRead`, `Conflict`, ...), mapped to/from `TaraError` (`Auth`, `SessionInvalid`, `TotpRequired`, `InvalidInput`, ...); `now_unix`, `http_client`.
  - `src/sync/crypto.rs`: HKDF-SHA256 (`namespaced_hkdf`), `KeyBundle::from_kb` / `from_parts` / `from_collection_entry`, AES-256-CBC + HMAC-SHA256 BSO `encrypt_bso` / `decrypt_bso`, scoped-keys JWE (P-256 ECDH + AES-256-GCM + ConcatKDF) decrypt, base64url helpers. 10 tests incl. contract fixtures + own JWE vector.
  - `src/sync/hawk.rs`: Hawk `authorization` signing + payload hash + BSO id percent-encoding. 4 tests incl. fixtures.
  - `src/sync/auth.rs`: FxA OAuth authorization-code + PKCE (ephemeral P-256 `keys_jwk`), pending login persisted in `sync_state`, `begin_login` → URL, `complete_login(redirect_url)` (token exchange, JWE scoped-key decrypt: 64-byte kSync or 32-byte kB + oldsync HKDF, profile fetch, token-server credentials), `sync_key_bundle`, `token_server_credentials(force_refresh)`, `kb`, `logout`. 8 tests.
  - `src/sync/client.rs`: `StorageTransport` trait + `ReqwestTransport` (HTTPS only, no redirects, 30s timeout), `StorageClient::{open, with_keys}` bootstrap/decrypt `storage/crypto/keys` collection keys, `meta_global` write gate, lenient paginated `get_records`, strict `get_collection_consistent` (412 restart→Conflict, pagination cap→IncompleteRead), `decrypt_record`, `put_record`/`put_record_conditional`, `put_tombstone`, batched `post_records` (partial failure detection), Hawk-signed `request_raw`, 401→`Unauthorized`. 17 tests.
  - `src/sync/zen_mapper.rs`: ZenSpaces wire decoder (spaces/tabs/folders/splits/layout, theme dots/colors, tolerant flags, live folders, tombstones, ignored records), `synced_prefs` + `NormalTabsCapability` tri-state, `load_snapshot` (spaces order from layout, pinned/normal buckets, folders/splits/unplaced tabs, gated normal tabs, essentials buckets + orphans, capability inference, decrypt-failure guard), `snapshot_to_local`, `pull_with_client`, `push_tab_with_client` (meta/global gate, normal→pinned fallback, conditional 2-record `POST` with one retry on 412/partial failure, local SQLite mirror), `push_regular_tabs` (standard Firefox `tabs` record in `tabs` collection), `sync_now` / `sync_now_with_transport`, `with_storage_client` (401 → force-refresh credentials once, never signs out). 22 tests (contract fixtures + mock Sync server).
  - `src/db.rs`: `STATE_KSYNC_HEX`, `STATE_TABS_CLIENT_ID`, etc. sync-state constants; `apply_spaces_pull` transactional mirror replacement preserving local regular tabs (`synced_at = 0`), `upsert_synced_tab`, `list_local_regular_tabs`.
  - `src/models.rs` / `src/error.rs`: `SaveKind`, `AddTabOutcome`, `SyncSummary`; `TaraError::{Auth, SessionInvalid, TotpRequired}`.
  - `src/lib.rs`: `TaraEngine` exports `begin_fxa_login`, `complete_fxa_login`, `fxa_logout`, `sync_now`, `save_tab_to_space` (Kotlin: `beginFxaLogin`, `completeFxaLogin`, `fxaLogout`, `syncNow`, `saveTabToSpace`).
  - Verified: `cargo test --lib` → **88 passed**; `cargo check --lib --target aarch64-linux-android` passes; host cdylib + `uniffi-bindgen` emits Kotlin bindings with all new methods/types.

## Toolchain setup (this machine)
- Rust: `~/.cargo/bin` (rustup shim). Installed target `aarch64-linux-android` via `rustup target add aarch64-linux-android` (put `~/.cargo/bin` on PATH).
- Android SDK: `/opt/homebrew/share/android-commandlinetools` (brew cask `android-commandlinetools`); installed `platform-tools`, `platforms;android-35`, `build-tools;35.0.0`, `ndk;27.2.12479018`.
- `cargo check` for Android needs the NDK C compiler for `rusqlite` bundled SQLite:
  ```bash
  export ANDROID_HOME=/opt/homebrew/share/android-commandlinetools
  export ANDROID_NDK_HOME=$ANDROID_HOME/ndk/27.2.12479018
  export CC_aarch64_linux_android=$ANDROID_NDK_HOME/toolchains/llvm/prebuilt/darwin-x86_64/bin/aarch64-linux-android26-clang
  export AR_aarch64_linux_android=$ANDROID_NDK_HOME/toolchains/llvm/prebuilt/darwin-x86_64/bin/llvm-ar
  cargo check --manifest-path tara-core/Cargo.toml --target aarch64-linux-android
  ```
- Not yet installed: `cargo-ndk` (needed for `./build-rust.sh` in Phase 4).

## Next
- **Phase 4:** `android-app/` Compose shell (WebView + Spaces/Essentials sidebar, tab list, sign-in screen using `beginFxaLogin`/`completeFxaLogin`, sync button), install `cargo-ndk`, run `./build-rust.sh`, `./gradlew -p android-app assembleDebug`.
- Deferred follow-ups: full two-way Sync of local deletions/tombstones for Zen tabs, bookmark sync, background periodic sync (WorkManager), FxA token refresh on 401 already retried inside `with_storage_client`.

## Phase 3 notes (from reference repos)
- `../Tara-Browser` (Kotlin `sync/` + Swift `Shared/Sync/`) is the reference for Zen Sync:
  - Zen Spaces live in Firefox Sync collection `spaces` (not `bookmarks`), plus `prefs` (keys `zen.spaces-sync.normal-tabs`, `zen.workspaces.separate-essentials`), standard `bookmarks`, and `tabs` (for unpinned mobile tabs). BSOs are keyed by record id; cleartext `{kind, data}` with kinds `space|tab|folder|split|layout|container`; tombstone `deleted: true`.
  - `space.data`: `uuid, name, icon, theme{gradientColors:[...], type, opacity, texture, lightness}, containerGuid, children[]`.
  - `tab.data`: `tabId, url, title, icon, containerGuid, essential, workspaceUuid, folderId, staticLabel, hasStaticIcon, defaultContainer, pinned` (`pinned=false` → normal tab, only shown when pref enabled).
  - `folder.data`: `folderId, name, icon, workspaceUuid, parentFolderId, children[], live{type, state{url}}`. `layout.data`: `spaces[]`, `essentials{uuid: [ids]}`.
  - BSO crypto: `{ciphertext, IV, hmac}`; AES-256-CBC/PKCS7; HMAC-SHA256 (hex) over base64 ciphertext; key bundle = HKDF-SHA256(kB, `identity.mozilla.com/picl/v1/oldsync`, 64) → enc(32)+mac(32).
  - FxA: auth `https://api.accounts.firefox.com/v1`, token server `https://token.services.mozilla.com/1.0/sync/1.5`, scope `https://identity.mozilla.com/apps/oldsync`; Sync storage `/storage/<collection>?full=1&limit=2500`, batch writes via `POST /storage/<collection>`.
- `../nrb-zen-sync/zen_pins.py`: local Zen profile backup/restore CLI (`zenWorkspace`, `zenEssential`, `zenPinnedIcon`, folders, spaces) — data-model reference only, not Sync.
- `../adblock-rust`: `adblock 0.14.0`, `Engine::new_with_list_text`, `Request::new(url, source_url, request_type, method)`, `Engine::check_network_request`.
- `../uniffi-rs`: 0.33.0; `uniffi::setup_scaffolding!()`, `#[derive(uniffi::Object)]`, `#[uniffi::export]`, bin uses `uniffi::uniffi_bindgen_main()` with `cli` feature.
