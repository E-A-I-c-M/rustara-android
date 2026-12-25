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

- **Phase 4 — Kotlin / Jetpack Compose shell (complete):**
  - `android-app/` Gradle project (AGP 8.7.3, Kotlin 2.1.0, Compose BOM 2024.12.01, Gradle wrapper 8.11.1, `compileSdk`/`targetSdk` 35, `minSdk` 26, applicationId `com.tara.browser`); `net.java.dev.jna:jna:5.15.0@aar` for the UniFFI 0.33 Kotlin bindings.
  - `build-rust.sh` fixed to run both `cargo ndk` and `uniffi-bindgen` from inside `tara-core/`; produces `android-app/app/src/main/jniLibs/arm64-v8a/libtara_core.so` and `android-app/app/src/main/java/uniffi/tara_core/tara_core.kt` (both git-ignored).
  - `TaraViewModel.kt`: thin coroutine wrapper around `TaraEngine` (all engine calls on `Dispatchers.IO`); state flows for spaces/tabs/sync status/adblock count/busy/message/login URL; friendly mapping of `TaraException` variants; local open-tab recording (`upsertTab` with `spaceId = ""`), save-to-space, sync, login/logout, adblock filter management.
  - `MainActivity.kt` + `ui/`: `TaraTheme` (Material 3 light/dark), `TaraApp` with 4-tab navigation:
    - **Browser**: address bar (search fallback DuckDuckGo), WebView with JavaScript/DOM storage, `shouldInterceptRequest` checks `TaraEngine.shouldBlockUrl` (main frame + guessed subresource type), page finished records local tab, back handling.
    - **Spaces**: Essentials chips + Zen Spaces cards (accent color, theme swatches, pinned/normal counts); tapping opens the space's tabs.
    - **Tabs**: space filter chips, Essentials row, pinned and normal tab lists, local "Open on this device" tabs with close.
    - **Sync & Settings**: Mozilla Account card (sign in via in-app OAuth WebView that intercepts the `accounts.firefox.com/oauth/success/3c49430b43dfba77` redirect → `completeFxaLogin`, sync now, sign out, last-sync time/error), ad-block card (paste/clear filter lists, active count), sync explainer.
  - Save-to-Space dialog (top-bar "Save" in Browser): chooses Space + Pinned/Normal, reports fallback-to-pinned in the snackbar.
  - Verified: `./build-rust.sh` produced `libtara_core.so` (arm64-v8a, 12.3 MB); `cd android-app && ./gradlew --no-daemon assembleDebug` → **BUILD SUCCESSFUL**; `app-debug.apk` (23 MB) contains `lib/arm64-v8a/libtara_core.so`, JNA `libjnidispatch.so`, manifest `com.tara.browser` minSdk 26/targetSdk 35. No device/emulator was attached, so runtime on-device verification is still pending.

## UI clone + performance pass (after Phase 4)
- **Official Tara look:** reworked `android-app` to mirror the real Tara Browser (`../Tara-Browser`):
  - **Pages overview (launch screen):** Nebelwald fog, top-right gear, glass card carousel for open local tabs with close, floating dock (`archive` · `+` capsule · `spaces`), Archive bottom sheet.
  - **Spaces view:** horizontal `HorizontalPager` between Spaces, fixed 4-column (AUTOMATIC rule) Essentials grid, fixed Space header with synced Zen vector icons (copied `zen_*.xml` drawables + `ic_app_mark`/adaptive launcher icon from the reference), pinned/normal tab rows with `data:image/*` favicon decoding, left-edge browser-card pill, icon-only bottom Space switcher (0.35 opacity for unselected, leading pages glyph + rule), per-space theme-color radial backdrop.
  - **Browser:** bottom capsule address bar (back/forward/lock+domain/reload) + dock (pages · `+` · save) matching official `MiniBrowserBar`; composer mode rides the keyboard.
  - **Settings sheet:** bottom sheet with grab handle, large title, X, grouped rows (`Zen Sync` → account/sync controls, `Ad blocking`, `About`) and sub-pages.
- **Performance:** LRU favicon cache (off-main decode, 72px cap, no coroutine on cache hit), `drawWithCache` Nebelwald, memoized tab groupings, stabilized Compose callbacks so only the tab flow refreshes after page loads, fast-path ad-block interceptor, neighbour page pre-composition. Added R8 + resource-shrunk **release** build signed with the debug key (`assembleRelease`, `proguard-rules.pro` keeps JNA/UniFFI). `gfxinfo` swipe test (6 vertical flings + 3 horizontal space swipes): debug ~26% janky frames → release 10% cold / **4.9% warm (90th pct 16 ms)**.
- **Dynamic Essentials:** pinned grid above the Spaces pager (stays put while tabs swipe between Spaces), Expressive tile press (scale 0.94, alpha 0.58, corner tightens 16→8dp, spring release), staggered spring pop-in on entry, and real logos for every synced icon by decoding ICO (largest frame) and rasterizing SVG data URLs with AndroidSVG 1.4 (all 11 synced Essentials show their real marks instead of letter tiles).
- **Font:** bundled **Maple Mono NF** v7.9 (Regular/Medium/SemiBold/Bold in `res/font/`) as `MapleMonoNF`; all `ZenType` styles, Browser styles and the Material `Typography` use it. Release APK ~20 MB (fonts ~9.5 MB).
- On-device: release APK installed on OPPO Reno 15f (CPH2801, Android 16, arm64-v8a); Spaces view, theme backdrop, Zen icons, favicons and Maple Mono NF verified by screenshots. `com.tara.browser` already had real synced data (6 Spaces, 89 tabs, 11 Essentials) from an earlier in-app sign-in, confirming the Phase 3 sync path end-to-end.

## Rustara Browser additions
- **Renamed** user-facing branding to **Rustara Browser** (launcher label, About, README); package id and DB path stay `com.tara.browser` / `files/tara.db` to keep existing synced data.
- **Bookmarks (SQLite schema v2):** new `bookmarks` table (`source` = `local` | `zen`, folder path, position). Rust `sync::bookmarks`: decoder for the `bookmarks` collection (SPEC §7.6 drop rules), tree/orphan/folder flattening (`Mobile Bookmarks / rust lang` paths, fixed root titles, empty roots hidden, cycle-safe), read-only pull during `syncNow` (best-effort, never aborts Spaces sync), and local add/dedupe/remove. UniFFI: `listBookmarks`, `addLocalBookmark`, `removeLocalBookmark`, `BookmarkItem` record. 94 Rust tests passing (6 new bookmark tests + v1→v2 migration test).
- **Spaces view:** two bookmark pages lead the pager (0 = **Bookmarks** local, 1 = **Zen Bookmarks** synced) with the outline bookmark and Zen ring glyphs in the bottom switcher before the divider, exactly like official; the small black tab on the left edge opens the on-device tabs overview. Browser address capsule gained a bookmark toggle (filled when the page is saved locally).
- **AMOLED black theme:** Settings → Appearance → Theme: System / Light / Dark / AMOLED black (persisted in `rustara_ui` SharedPreferences, status/nav icon appearance updated, pure `#000000` grounds, `#0E0E0E` cards, faint Nebelwald glow). Verified on device in AMOLED black.
- **Cleartext HTTP allowed** (`usesCleartextTraffic="true"`) so LAN/http sites such as Syncthing UI (`http://127.0.0.1:8384/`) load in the browser.
- **Zen bookmark favicons load without opening a tab:** `BookmarkFavicons` loader (memory LRU → disk cache in `cacheDir/favicons` → site `/favicon.ico` → Google s2 for public hosts only; private/LAN/loopback hosts never query the public service), `SiteIcon(loadFromWeb = true)` for bookmark rows with a cache `tick` for live updates, and a ViewModel background prefetch (4 workers) after every bookmark load/sync. Verified on device: synced Zen Bookmarks page shows real favicons immediately.
- **New tab in each Zen Space:** every Space's list ends with a "+ New tab in <space>" row; it opens the browser composer with a pending-space state and the first loaded http(s) page is saved into that Space via `saveTabToSpace` (Normal → Pinned fallback), so it stays open on the phone and syncs to Zen. Pending state clears on any other navigation.
- **In-app navigation fix:** `BrowserController.detach` + `AndroidView.onRelease` release the old WebView so the next URL is queued for the fresh WebView instead of loading into a stale detached one; `setSupportMultipleWindows(false)` / `javaScriptCanOpenWindowsAutomatically = false` keep `target=_blank`/`window.open` links inside Rustara. Verified Zen Bookmarks sync + favicons on-device after full sync (Last synced updated, bookmarks from Bookmarks Toolbar rendered with real icons).

## Next
- **GeckoView + Firefox extensions (planned):** `org.mozilla.geckoview:geckoview:162.0.20261218144139` is available on `maven.mozilla.org` (AAR 251 MB; arm64-only native libs → APK ~100–120 MB). Plan: replace the main browser's WebView host with a GeckoView session (`GeckoRuntime`/`GeckoSession`, Navigation/Progress/Content delegates feeding the same bottom-capsule chrome, FxA sign-in WebView kept), route ad-blocking through WebExtensions (uBlock Origin) plus the Rust engine where useful, and add **Settings → Extensions**: list installed extensions (`webExtensionController.list()`), enable/disable/remove, and a Firefox Add-ons (AMO) store list (AMO API v5, Android-compatible extensions) with one-tap install via `webExtensionController.install(...)`; users can still browse addons.mozilla.org in-app.
- **On-device smoke test:** install `android-app/app/build/outputs/apk/debug/app-debug.apk` on an arm64 Android device/emulator (`adb install`), verify launch, browsing with ad-block, Firefox sign-in redirect interception, and a real sync against a Zen Firefox Account.
- **Phase 5 / follow-ups:** full two-way Sync of local deletions/tombstones for Zen tabs, bookmark sync, background periodic sync (WorkManager), FxA token refresh on 401 already retried inside `with_storage_client`, release signing/ProGuard verification, launcher icon/branding.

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
