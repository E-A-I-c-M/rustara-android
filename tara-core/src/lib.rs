//! Tara Browser for Android — Rust core.
//!
//! Everything business-related lives here: local SQLite persistence, the
//! ad-blocker, Mozilla Account (FxA) auth and Zen Browser / Firefox Sync.
//! Kotlin only renders UI and hosts the `WebView`.

pub mod adblock_engine;
pub mod db;
pub mod error;
pub mod models;
pub mod sync;

use std::sync::Arc;

use adblock_engine::AdblockEngine;
use db::Database;
use error::TaraError;
use models::{AddTabOutcome, BookmarkItem, SaveKind, SyncStatus, SyncSummary, TabItem, ZenSpace};

uniffi::setup_scaffolding!();

/// The single object Kotlin holds on to. Exported to UniFFI as `TaraEngine`
/// (an `Arc<TaraEngine>`-backed object).
#[derive(uniffi::Object)]
pub struct TaraEngine {
    db: Database,
    adblock: AdblockEngine,
}

/// Exported API surface. Every `pub` method in this block becomes a Kotlin
/// method on `TaraEngine`.
#[uniffi::export]
impl TaraEngine {
    /// Opens (or creates) the local SQLite database at `db_path`
    /// (e.g. `/data/user/0/<pkg>/files/tara.db`).
    #[uniffi::constructor]
    pub fn new(db_path: String) -> Result<Arc<Self>, TaraError> {
        Ok(Arc::new(Self {
            db: Database::open(&db_path)?,
            adblock: AdblockEngine::new(),
        }))
    }

    /// Liveness probe for the Kotlin ↔ Rust bridge.
    pub fn ping(&self) -> String {
        format!("tara-core {} ready", env!("CARGO_PKG_VERSION"))
    }

    // ---------------------------------------------------------------- spaces

    /// All Spaces ordered by `position`, then name.
    pub fn list_spaces(&self) -> Result<Vec<ZenSpace>, TaraError> {
        self.db.list_spaces()
    }

    pub fn get_space(&self, id: String) -> Result<Option<ZenSpace>, TaraError> {
        self.db.get_space(&id)
    }

    /// Inserts or updates a Space. If `space.is_default` is true, it becomes
    /// the only default Space.
    pub fn upsert_space(&self, space: ZenSpace) -> Result<(), TaraError> {
        self.db.upsert_space(&space)
    }

    /// Deletes a Space and its tabs. Returns `true` if the Space existed.
    pub fn delete_space(&self, id: String) -> Result<bool, TaraError> {
        self.db.delete_space(&id)
    }

    // ------------------------------------------------------------------ tabs

    /// All tabs (pinned, essentials and regular) ordered by position.
    pub fn list_tabs(&self) -> Result<Vec<TabItem>, TaraError> {
        self.db.list_tabs()
    }

    /// Tabs assigned to one Space (essentials first, then pinned, then regular).
    pub fn list_tabs_for_space(&self, space_id: String) -> Result<Vec<TabItem>, TaraError> {
        self.db.list_tabs_for_space(&space_id)
    }

    pub fn get_tab(&self, id: String) -> Result<Option<TabItem>, TaraError> {
        self.db.get_tab(&id)
    }

    /// Inserts or updates a tab.
    pub fn upsert_tab(&self, tab: TabItem) -> Result<(), TaraError> {
        self.db.upsert_tab(&tab)
    }

    /// Returns `true` if the tab existed.
    pub fn delete_tab(&self, id: String) -> Result<bool, TaraError> {
        self.db.delete_tab(&id)
    }

    // ---------------------------------------------------- Mozilla Account / sync

    /// Mozilla Account / Sync status for the UI.
    pub fn sync_status(&self) -> Result<SyncStatus, TaraError> {
        self.db.sync_status()
    }

    /// Starts the Mozilla Account OAuth (PKCE + scoped keys) sign-in flow.
    /// Returns the `https://accounts.firefox.com/authorization?...` URL to load
    /// in the sign-in WebView. The pending state is persisted in SQLite so the
    /// flow survives process death.
    pub fn begin_fxa_login(&self) -> Result<String, TaraError> {
        Ok(sync::auth::begin_login(&self.db)?)
    }

    /// Completes sign-in from the OAuth redirect URL captured by the WebView
    /// (`https://accounts.firefox.com/oauth/success/...?code=...&state=...`).
    /// Exchanges the code, decrypts the scoped Sync key and stores the session.
    pub fn complete_fxa_login(&self, redirect_url: String) -> Result<SyncStatus, TaraError> {
        Ok(sync::auth::complete_login(&self.db, &redirect_url)?)
    }

    /// Signs out of Mozilla Account and clears all Sync keys/credentials.
    pub fn fxa_logout(&self) -> Result<(), TaraError> {
        Ok(sync::auth::logout(&self.db)?)
    }

    /// Runs a full sync: pulls Zen Spaces, Essentials and pinned/normal tabs
    /// into SQLite, then publishes regular mobile tabs to the standard Firefox
    /// `tabs` collection. On failure records `sync.last_error` and returns it.
    pub fn sync_now(&self) -> Result<SyncSummary, TaraError> {
        Ok(sync::zen_mapper::sync_now(&self.db)?)
    }

    // -------------------------------------------------------------- bookmarks

    /// All bookmarks: local ("Custom") bookmarks saved on this device first,
    /// then the read-only mirror of Zen's Firefox Sync bookmarks.
    pub fn list_bookmarks(&self) -> Result<Vec<BookmarkItem>, TaraError> {
        Ok(self.db.list_bookmarks()?)
    }

    /// Saves a local bookmark for the current page (deduplicated by URL).
    pub fn add_local_bookmark(&self, url: String, title: String) -> Result<BookmarkItem, TaraError> {
        Ok(sync::bookmarks::add_local_bookmark(&self.db, &url, &title)?)
    }

    /// Removes a local bookmark. Returns `true` when it existed.
    pub fn remove_local_bookmark(&self, id: String) -> Result<bool, TaraError> {
        Ok(sync::bookmarks::remove_local_bookmark(&self.db, &id)?)
    }

    /// Saves a tab into a Zen Space. `folder_id` is optional and ignored for
    /// normal tabs. A [`SaveKind::Normal`] write falls back to pinned when the
    /// desktop does not prove the normal-tabs capability.
    pub fn save_tab_to_space(
        &self,
        url: String,
        title: String,
        space_id: String,
        folder_id: Option<String>,
        kind: SaveKind,
    ) -> Result<AddTabOutcome, TaraError> {
        Ok(sync::zen_mapper::push_tab(
            &self.db,
            &url,
            &title,
            &space_id,
            folder_id.as_deref(),
            kind,
        )?)
    }

    // --------------------------------------------------------------- ad block

    /// Returns `true` if the WebView should block a request for `url` made
    /// from `source_url` with the given resource type ("script", "image",
    /// "stylesheet", "xhr", "document", ...). Malformed URLs are never blocked.
    pub fn should_block_url(&self, url: String, source_url: String, resource_type: String) -> bool {
        self.adblock.should_block_url(&url, &source_url, &resource_type)
    }

    /// Adds an EasyList-compatible filter list (e.g. the bundled EasyList)
    /// to the engine. May be called more than once for multiple lists.
    pub fn add_adblock_filter_list(&self, list_text: String) -> Result<(), TaraError> {
        self.adblock.add_filter_list(&list_text)
    }

    /// Removes all ad-block filter lists.
    pub fn clear_adblock_filters(&self) -> Result<(), TaraError> {
        self.adblock.clear()
    }

    /// Number of filter lists currently loaded into the ad-blocker.
    pub fn adblock_list_count(&self) -> u32 {
        self.adblock.list_count()
    }
}

/// Non-exported helpers (added to as later phases need them).
#[allow(dead_code)]
impl TaraEngine {
    fn db(&self) -> &Database {
        &self.db
    }
}
