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
