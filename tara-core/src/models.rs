//! UniFFI records shared with Kotlin. Keep every field a plain owned type
//! (String, bool, integers, Vec<String>, Option<...>) — no lifetimes/generics.

/// A Zen Browser Space (workspace), mirrored into local SQLite.
#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct ZenSpace {
    /// Zen workspace UUID (also the Firefox Sync BSO id in the `spaces` collection).
    pub id: String,
    pub name: String,
    /// Zen icon identifier (e.g. "briefcase", "dollar", or a custom emoji).
    pub icon: String,
    /// Hex accent colors derived from the Zen space theme gradient dots.
    pub theme_colors: Vec<String>,
    pub is_default: bool,
    pub position: i32,
}

/// A tab: pinned, essential, or a regular open tab.
/// `space_id` is empty for tabs that do not belong to any Space.
#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct TabItem {
    pub id: String,
    pub space_id: String,
    pub url: String,
    pub title: String,
    pub favicon_url: String,
    pub is_pinned: bool,
    pub is_essential: bool,
    pub position: i32,
    /// Unix timestamp in seconds (0 when unknown).
    pub last_accessed: i64,
}

/// Mozilla Account / Sync connection state for the UI.
#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct SyncStatus {
    pub is_logged_in: bool,
    pub account_email: Option<String>,
    /// Unix timestamp in seconds of the last successful sync, if any.
    pub last_synced_at: Option<i64>,
    pub error_message: Option<String>,
}

/// How a saved tab is published to Zen Browser's `spaces` collection.
#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Enum)]
pub enum SaveKind {
    /// A pinned tab in the Space (Zen's classic pinned tab; the default).
    Pinned,
    /// A normal (unpinned) tab, only written when the synced desktop pref
    /// proves the browser supports normal-tab syncing. Otherwise the write
    /// falls back to [`SaveKind::Pinned`].
    Normal,
}

/// Result of saving a tab into a Zen Space through Firefox Sync.
#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct AddTabOutcome {
    /// The new Firefox Sync record id (lowercase UUID v4, also the Zen `tabId`).
    pub record_id: String,
    /// The kind actually written (may differ from the requested kind after a
    /// fallback to pinned).
    pub kind: SaveKind,
    /// `true` when a [`SaveKind::Normal`] request was written as pinned because
    /// the desktop browser's normal-tabs capability was not proven enabled.
    pub fell_back_to_pinned: bool,
}

/// Result of one full sync run.
#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct SyncSummary {
    pub spaces: u32,
    pub pinned_tabs: u32,
    pub normal_tabs: u32,
    pub essentials: u32,
    /// Regular unpinned local tabs published to Firefox's `tabs` collection.
    pub regular_tabs_pushed: u32,
    /// Unix timestamp in seconds when this sync completed.
    pub last_synced_at: i64,
}

/// A bookmark shown in the Spaces view's bookmark pages.
#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct BookmarkItem {
    /// Stable id: `local-<uuid>` for on-device bookmarks, `zen-<guid>` for
    /// bookmarks pulled from Firefox Sync's `bookmarks` collection.
    pub id: String,
    pub title: String,
    pub url: String,
    /// Folder path for synced bookmarks (e.g. "Mobile Bookmarks / rust lang");
    /// empty for local bookmarks.
    pub folder: String,
    /// `true` for bookmarks saved on this device (the "Custom" page).
    pub is_local: bool,
}
