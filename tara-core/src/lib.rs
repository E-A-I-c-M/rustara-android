//! Tara Browser for Android — Rust core.
//!
//! Everything business-related lives here: local SQLite persistence, the
//! ad-blocker, Mozilla Account (FxA) auth and Zen Browser / Firefox Sync.
//! Kotlin only renders UI and hosts the `WebView`.

pub mod adblock_engine;
pub mod db;
pub mod error;
pub mod models;

use std::sync::Arc;

use adblock_engine::AdblockEngine;
use db::Database;
use error::TaraError;
use models::{SyncStatus, TabItem, ZenSpace};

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

    // ------------------------------------------------------------ sync state

    /// Mozilla Account / Sync status for the UI.
    pub fn sync_status(&self) -> Result<SyncStatus, TaraError> {
        self.db.sync_status()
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
