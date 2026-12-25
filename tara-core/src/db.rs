//! Local SQLite persistence for Tara. All access goes through [`Database`],
//! which owns a single connection guarded by a mutex (UniFFI objects must be
//! `Send + Sync`).

use std::path::Path;
use std::sync::Mutex;

use rusqlite::{params, Connection, OptionalExtension, Row};

use crate::error::TaraError;
use crate::models::{BookmarkItem, SyncStatus, TabItem, ZenSpace};

/// Bump this and add a `if version < N` block in [`migrate`] for schema changes.
pub const SCHEMA_VERSION: i32 = 2;

/// Keys stored in the `sync_state` key/value table (FxA credentials + sync metadata).
pub const STATE_ACCOUNT_EMAIL: &str = "fxa.account_email";
pub const STATE_SESSION_TOKEN: &str = "fxa.session_token";
pub const STATE_UID: &str = "fxa.uid";
pub const STATE_REFRESH_TOKEN: &str = "fxa.refresh_token";
pub const STATE_ACCESS_TOKEN: &str = "fxa.access_token";
pub const STATE_ACCESS_TOKEN_EXPIRES_AT: &str = "fxa.access_token_expires_at";
pub const STATE_KB_HEX: &str = "sync.kb_hex";
pub const STATE_KSYNC_HEX: &str = "sync.ksync_hex";
pub const STATE_TABS_CLIENT_ID: &str = "sync.tabs_client_id";
pub const STATE_SCOPED_KEY_KID: &str = "sync.scoped_key_kid";
pub const STATE_OAUTH_PENDING: &str = "fxa.oauth_pending";
pub const STATE_SYNC_CREDENTIALS: &str = "sync.credentials";
pub const STATE_LAST_SYNCED_AT: &str = "sync.last_synced_at";
pub const STATE_LAST_ERROR: &str = "sync.last_error";

/// Schema v1.
///
/// * `spaces` — Zen Browser Spaces (workspace metadata + theme colors).
/// * `tabs` — every tab Tara knows about: pinned tabs (`is_pinned`), Zen
///   Essentials (`is_essential`), and regular locally-open tabs
///   (`is_pinned = 0 AND is_essential = 0`); rows with an empty `space_id`
///   belong to no Space.
/// * `sync_state` — key/value store for Mozilla Account credentials and Sync
///   state (`fxa.session_token`, `fxa.account_email`, `sync.last_synced_at`,
///   `sync.last_error`, plus any kSync/FxA keys added by the sync module).
const V1_SCHEMA: &str = r#"
CREATE TABLE IF NOT EXISTS spaces (
    id TEXT PRIMARY KEY NOT NULL,
    name TEXT NOT NULL,
    icon TEXT NOT NULL DEFAULT '',
    theme_colors TEXT NOT NULL DEFAULT '[]',
    is_default INTEGER NOT NULL DEFAULT 0,
    position INTEGER NOT NULL DEFAULT 0,
    synced_at INTEGER NOT NULL DEFAULT 0
);

CREATE TABLE IF NOT EXISTS tabs (
    id TEXT PRIMARY KEY NOT NULL,
    space_id TEXT NOT NULL DEFAULT '',
    url TEXT NOT NULL,
    title TEXT NOT NULL DEFAULT '',
    favicon_url TEXT NOT NULL DEFAULT '',
    is_pinned INTEGER NOT NULL DEFAULT 0,
    is_essential INTEGER NOT NULL DEFAULT 0,
    position INTEGER NOT NULL DEFAULT 0,
    last_accessed INTEGER NOT NULL DEFAULT 0,
    synced_at INTEGER NOT NULL DEFAULT 0
);

CREATE INDEX IF NOT EXISTS idx_tabs_space_position ON tabs (space_id, position);
CREATE INDEX IF NOT EXISTS idx_tabs_pinned ON tabs (is_pinned);

CREATE TABLE IF NOT EXISTS sync_state (
    key TEXT PRIMARY KEY NOT NULL,
    value TEXT NOT NULL
);
"#;

/// Schema v2: bookmarks — local ("Custom") bookmarks plus the read-only
/// mirror of Firefox Sync's `bookmarks` collection (`source = 'zen'`).
const V2_SCHEMA: &str = r#"
CREATE TABLE IF NOT EXISTS bookmarks (
    id TEXT PRIMARY KEY NOT NULL,
    title TEXT NOT NULL DEFAULT '',
    url TEXT NOT NULL,
    folder TEXT NOT NULL DEFAULT '',
    source TEXT NOT NULL DEFAULT 'local',
    position INTEGER NOT NULL DEFAULT 0,
    added_at INTEGER NOT NULL DEFAULT 0
);

CREATE INDEX IF NOT EXISTS idx_bookmarks_source_position ON bookmarks (source, position);
"#;

const BOOKMARK_COLUMNS: &str = "id, title, url, folder, source";

const SPACE_COLUMNS: &str = "id, name, icon, theme_colors, is_default, position";
const TAB_COLUMNS: &str =
    "id, space_id, url, title, favicon_url, is_pinned, is_essential, position, last_accessed";

pub struct Database {
    conn: Mutex<Connection>,
}

impl Database {
    /// Opens (creating if needed) the SQLite database at `path` and applies migrations.
    /// Pass `":memory:"` for an ephemeral in-memory database.
    pub fn open(path: &str) -> Result<Self, TaraError> {
        if path.trim().is_empty() {
            return Err(TaraError::InvalidInput("database path is empty".into()));
        }
        if path != ":memory:" {
            if let Some(parent) = Path::new(path).parent() {
                if !parent.as_os_str().is_empty() {
                    std::fs::create_dir_all(parent).map_err(|e| {
                        TaraError::Database(format!("cannot create database directory: {e}"))
                    })?;
                }
            }
        }
        let conn = Connection::open(path)?;
        conn.execute_batch(
            "PRAGMA foreign_keys = ON; PRAGMA journal_mode = WAL; PRAGMA synchronous = NORMAL;",
        )?;
        migrate(&conn)?;
        Ok(Self {
            conn: Mutex::new(conn),
        })
    }

    // ---------------------------------------------------------------- spaces

    pub fn list_spaces(&self) -> Result<Vec<ZenSpace>, TaraError> {
        let conn = self.conn.lock()?;
        let sql = format!(
            "SELECT {SPACE_COLUMNS} FROM spaces ORDER BY position ASC, name COLLATE NOCASE ASC, id ASC"
        );
        let mut stmt = conn.prepare(&sql)?;
        let rows = stmt.query_map([], row_to_space)?;
        Ok(rows.collect::<Result<Vec<_>, _>>()?)
    }

    pub fn get_space(&self, id: &str) -> Result<Option<ZenSpace>, TaraError> {
        let conn = self.conn.lock()?;
        let sql = format!("SELECT {SPACE_COLUMNS} FROM spaces WHERE id = ?1");
        Ok(conn
            .query_row(&sql, params![id], row_to_space)
            .optional()?)
    }

    pub fn upsert_space(&self, space: &ZenSpace) -> Result<(), TaraError> {
        if space.id.trim().is_empty() {
            return Err(TaraError::InvalidInput("space id must not be empty".into()));
        }
        let theme_colors = serde_json::to_string(&space.theme_colors)?;
        let mut conn = self.conn.lock()?;
        let tx = conn.transaction()?;
        if space.is_default {
            // Only one Space may be the default.
            tx.execute(
                "UPDATE spaces SET is_default = 0 WHERE id <> ?1",
                params![space.id],
            )?;
        }
        tx.execute(
            "INSERT INTO spaces (id, name, icon, theme_colors, is_default, position)
             VALUES (?1, ?2, ?3, ?4, ?5, ?6)
             ON CONFLICT(id) DO UPDATE SET
                name = excluded.name,
                icon = excluded.icon,
                theme_colors = excluded.theme_colors,
                is_default = excluded.is_default,
                position = excluded.position",
            params![
                space.id,
                space.name,
                space.icon,
                theme_colors,
                space.is_default as i64,
                space.position,
            ],
        )?;
        tx.commit()?;
        Ok(())
    }

    /// Deletes a Space and all tabs assigned to it. Returns `true` if the Space existed.
    pub fn delete_space(&self, id: &str) -> Result<bool, TaraError> {
        let mut conn = self.conn.lock()?;
        let tx = conn.transaction()?;
        tx.execute("DELETE FROM tabs WHERE space_id = ?1", params![id])?;
        let removed = tx.execute("DELETE FROM spaces WHERE id = ?1", params![id])?;
        tx.commit()?;
        Ok(removed > 0)
    }

    // ------------------------------------------------------------------ tabs

    pub fn list_tabs(&self) -> Result<Vec<TabItem>, TaraError> {
        let conn = self.conn.lock()?;
        let sql = format!(
            "SELECT {TAB_COLUMNS} FROM tabs ORDER BY position ASC, last_accessed DESC, id ASC"
        );
        let mut stmt = conn.prepare(&sql)?;
        let rows = stmt.query_map([], row_to_tab)?;
        Ok(rows.collect::<Result<Vec<_>, _>>()?)
    }

    pub fn list_tabs_for_space(&self, space_id: &str) -> Result<Vec<TabItem>, TaraError> {
        let conn = self.conn.lock()?;
        let sql = format!(
            "SELECT {TAB_COLUMNS} FROM tabs WHERE space_id = ?1
             ORDER BY is_essential DESC, is_pinned DESC, position ASC, last_accessed DESC, id ASC"
        );
        let mut stmt = conn.prepare(&sql)?;
        let rows = stmt.query_map(params![space_id], row_to_tab)?;
        Ok(rows.collect::<Result<Vec<_>, _>>()?)
    }

    pub fn get_tab(&self, id: &str) -> Result<Option<TabItem>, TaraError> {
        let conn = self.conn.lock()?;
        let sql = format!("SELECT {TAB_COLUMNS} FROM tabs WHERE id = ?1");
        Ok(conn
            .query_row(&sql, params![id], row_to_tab)
            .optional()?)
    }

    pub fn upsert_tab(&self, tab: &TabItem) -> Result<(), TaraError> {
        if tab.id.trim().is_empty() {
            return Err(TaraError::InvalidInput("tab id must not be empty".into()));
        }
        if tab.url.trim().is_empty() {
            return Err(TaraError::InvalidInput("tab url must not be empty".into()));
        }
        let conn = self.conn.lock()?;
        conn.execute(
            "INSERT INTO tabs (id, space_id, url, title, favicon_url, is_pinned, is_essential, position, last_accessed)
             VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9)
             ON CONFLICT(id) DO UPDATE SET
                space_id = excluded.space_id,
                url = excluded.url,
                title = excluded.title,
                favicon_url = excluded.favicon_url,
                is_pinned = excluded.is_pinned,
                is_essential = excluded.is_essential,
                position = excluded.position,
                last_accessed = excluded.last_accessed",
            params![
                tab.id,
                tab.space_id,
                tab.url,
                tab.title,
                tab.favicon_url,
                tab.is_pinned as i64,
                tab.is_essential as i64,
                tab.position,
                tab.last_accessed,
            ],
        )?;
        Ok(())
    }

    /// Regular local (mobile) tabs that have never been replaced by a remote
    /// mirror: unpinned, non-essential and `synced_at = 0`. These are the tabs
    /// published to the standard Firefox `tabs` collection.
    pub fn list_local_regular_tabs(&self) -> Result<Vec<TabItem>, TaraError> {
        let conn = self.conn.lock()?;
        let sql = format!(
            "SELECT {TAB_COLUMNS} FROM tabs
             WHERE is_pinned = 0 AND is_essential = 0 AND synced_at = 0
             ORDER BY position ASC, last_accessed DESC, id ASC"
        );
        let mut stmt = conn.prepare(&sql)?;
        let rows = stmt.query_map([], row_to_tab)?;
        Ok(rows.collect::<Result<Vec<_>, _>>()?)
    }

    /// Upserts a tab and stamps its `synced_at` column (milliseconds). Used
    /// for rows mirrored from Firefox Sync and for tabs just pushed remotely.
    pub fn upsert_synced_tab(&self, tab: &TabItem, synced_at: i64) -> Result<(), TaraError> {
        if tab.id.trim().is_empty() {
            return Err(TaraError::InvalidInput("tab id must not be empty".into()));
        }
        if tab.url.trim().is_empty() {
            return Err(TaraError::InvalidInput("tab url must not be empty".into()));
        }
        let conn = self.conn.lock()?;
        conn.execute(
            "INSERT INTO tabs (id, space_id, url, title, favicon_url, is_pinned, is_essential, position, last_accessed, synced_at)
             VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9, ?10)
             ON CONFLICT(id) DO UPDATE SET
                space_id = excluded.space_id,
                url = excluded.url,
                title = excluded.title,
                favicon_url = excluded.favicon_url,
                is_pinned = excluded.is_pinned,
                is_essential = excluded.is_essential,
                position = excluded.position,
                last_accessed = excluded.last_accessed,
                synced_at = excluded.synced_at",
            params![
                tab.id,
                tab.space_id,
                tab.url,
                tab.title,
                tab.favicon_url,
                tab.is_pinned as i64,
                tab.is_essential as i64,
                tab.position,
                tab.last_accessed,
                synced_at,
            ],
        )?;
        Ok(())
    }

    /// Atomically replaces the remote mirror (Spaces and synced tabs) with a
    /// freshly pulled snapshot. Local regular tabs (`synced_at = 0`) are left
    /// untouched, and saved/pinned tabs that were never pushed also survive.
    pub fn apply_spaces_pull(
        &self,
        spaces: &[ZenSpace],
        tabs: &[TabItem],
        pulled_at_ms: i64,
    ) -> Result<(), TaraError> {
        use std::collections::HashSet;

        let space_ids: HashSet<&str> = spaces.iter().map(|s| s.id.as_str()).collect();
        let tab_ids: HashSet<&str> = tabs.iter().map(|t| t.id.as_str()).collect();
        let mut conn = self.conn.lock()?;
        let tx = conn.transaction()?;

        // Drop spaces that disappeared remotely (and their mirrored tabs).
        let existing_space_ids: Vec<String> = {
            let mut stmt = tx.prepare("SELECT id FROM spaces")?;
            let rows = stmt.query_map([], |row| row.get::<_, String>(0))?;
            rows.collect::<Result<Vec<_>, _>>()?
        };
        for id in existing_space_ids {
            if !space_ids.contains(id.as_str()) {
                tx.execute(
                    "DELETE FROM tabs WHERE space_id = ?1 AND (synced_at > 0 OR is_pinned = 1 OR is_essential = 1)",
                    params![id],
                )?;
                tx.execute("DELETE FROM spaces WHERE id = ?1", params![id])?;
            }
        }

        // Upsert remote spaces.
        for space in spaces {
            let theme_colors = serde_json::to_string(&space.theme_colors)?;
            tx.execute(
                "INSERT INTO spaces (id, name, icon, theme_colors, is_default, position, synced_at)
                 VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7)
                 ON CONFLICT(id) DO UPDATE SET
                    name = excluded.name,
                    icon = excluded.icon,
                    theme_colors = excluded.theme_colors,
                    is_default = excluded.is_default,
                    position = excluded.position,
                    synced_at = excluded.synced_at",
                params![
                    space.id,
                    space.name,
                    space.icon,
                    theme_colors,
                    space.is_default as i64,
                    space.position,
                    pulled_at_ms,
                ],
            )?;
        }

        // Drop mirrored tabs that are no longer present remotely.
        let existing_synced_ids: Vec<String> = {
            let mut stmt = tx.prepare("SELECT id FROM tabs WHERE synced_at > 0")?;
            let rows = stmt.query_map([], |row| row.get::<_, String>(0))?;
            rows.collect::<Result<Vec<_>, _>>()?
        };
        for id in existing_synced_ids {
            if !tab_ids.contains(id.as_str()) {
                tx.execute("DELETE FROM tabs WHERE id = ?1", params![id])?;
            }
        }

        // Upsert mirrored tabs. Keep any existing local `last_accessed` when the
        // remote record has none.
        for tab in tabs {
            tx.execute(
                "INSERT INTO tabs (id, space_id, url, title, favicon_url, is_pinned, is_essential, position, last_accessed, synced_at)
                 VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9, ?10)
                 ON CONFLICT(id) DO UPDATE SET
                    space_id = excluded.space_id,
                    url = excluded.url,
                    title = excluded.title,
                    favicon_url = excluded.favicon_url,
                    is_pinned = excluded.is_pinned,
                    is_essential = excluded.is_essential,
                    position = excluded.position,
                    last_accessed = CASE WHEN excluded.last_accessed > 0 THEN excluded.last_accessed ELSE tabs.last_accessed END,
                    synced_at = excluded.synced_at",
                params![
                    tab.id,
                    tab.space_id,
                    tab.url,
                    tab.title,
                    tab.favicon_url,
                    tab.is_pinned as i64,
                    tab.is_essential as i64,
                    tab.position,
                    tab.last_accessed,
                    pulled_at_ms,
                ],
            )?;
        }
        tx.commit()?;
        Ok(())
    }

    /// Returns `true` if the tab existed.
    pub fn delete_tab(&self, id: &str) -> Result<bool, TaraError> {
        let conn = self.conn.lock()?;
        let removed = conn.execute("DELETE FROM tabs WHERE id = ?1", params![id])?;
        Ok(removed > 0)
    }

    // ------------------------------------------------------------- bookmarks

    /// All bookmarks: local ("Custom") bookmarks first, then the synced Zen
    /// bookmarks, each group in display order.
    pub fn list_bookmarks(&self) -> Result<Vec<BookmarkItem>, TaraError> {
        let conn = self.conn.lock()?;
        let sql = format!(
            "SELECT {BOOKMARK_COLUMNS} FROM bookmarks
             ORDER BY CASE source WHEN 'local' THEN 0 ELSE 1 END, position ASC, title COLLATE NOCASE ASC, id ASC"
        );
        let mut stmt = conn.prepare(&sql)?;
        let rows = stmt.query_map([], row_to_bookmark)?;
        Ok(rows.collect::<Result<Vec<_>, _>>()?)
    }

    pub fn local_bookmark_by_url(&self, url: &str) -> Result<Option<BookmarkItem>, TaraError> {
        let conn = self.conn.lock()?;
        let sql = format!(
            "SELECT {BOOKMARK_COLUMNS} FROM bookmarks WHERE source = 'local' AND url = ?1 LIMIT 1"
        );
        Ok(conn
            .query_row(&sql, params![url], row_to_bookmark)
            .optional()?)
    }

    /// Adds a local bookmark (or returns the existing one for the same URL).
    pub fn add_local_bookmark(
        &self,
        id: &str,
        title: &str,
        url: &str,
        added_at: i64,
    ) -> Result<BookmarkItem, TaraError> {
        let mut conn = self.conn.lock()?;
        let tx = conn.transaction()?;
        let existing_sql = format!(
            "SELECT {BOOKMARK_COLUMNS} FROM bookmarks WHERE source = 'local' AND url = ?1 LIMIT 1"
        );
        if let Some(existing) = tx
            .query_row(&existing_sql, params![url], row_to_bookmark)
            .optional()?
        {
            return Ok(existing);
        }
        let position: i32 = tx.query_row(
            "SELECT COALESCE(MAX(position) + 1, 0) FROM bookmarks WHERE source = 'local'",
            [],
            |row| row.get(0),
        )?;
        tx.execute(
            "INSERT INTO bookmarks (id, title, url, folder, source, position, added_at)
             VALUES (?1, ?2, ?3, '', 'local', ?4, ?5)
             ON CONFLICT(id) DO UPDATE SET title = excluded.title, url = excluded.url",
            params![id, title, url, position, added_at],
        )?;
        tx.commit()?;
        Ok(BookmarkItem {
            id: id.to_string(),
            title: title.to_string(),
            url: url.to_string(),
            folder: String::new(),
            is_local: true,
        })
    }

    /// Deletes a local bookmark. Returns `true` if it existed.
    pub fn remove_local_bookmark(&self, id: &str) -> Result<bool, TaraError> {
        let conn = self.conn.lock()?;
        let removed = conn.execute(
            "DELETE FROM bookmarks WHERE id = ?1 AND source = 'local'",
            params![id],
        )?;
        Ok(removed > 0)
    }

    /// Replaces the mirrored Zen bookmarks (transactional). Entries are
    /// `(id, title, url, folder)` in display order.
    pub fn replace_zen_bookmarks(
        &self,
        bookmarks: &[(String, String, String, String)],
        pulled_at: i64,
    ) -> Result<(), TaraError> {
        let mut conn = self.conn.lock()?;
        let tx = conn.transaction()?;
        tx.execute("DELETE FROM bookmarks WHERE source = 'zen'", [])?;
        for (index, (id, title, url, folder)) in bookmarks.iter().enumerate() {
            tx.execute(
                "INSERT INTO bookmarks (id, title, url, folder, source, position, added_at)
                 VALUES (?1, ?2, ?3, ?4, 'zen', ?5, ?6)
                 ON CONFLICT(id) DO UPDATE SET
                    title = excluded.title, url = excluded.url, folder = excluded.folder,
                    source = 'zen', position = excluded.position",
                params![id, title, url, folder, index as i32, pulled_at],
            )?;
        }
        tx.commit()?;
        Ok(())
    }

    // ------------------------------------------------------------ sync state

    pub fn get_state(&self, key: &str) -> Result<Option<String>, TaraError> {
        let conn = self.conn.lock()?;
        get_state(&conn, key)
    }

    pub fn set_state(&self, key: &str, value: &str) -> Result<(), TaraError> {
        let conn = self.conn.lock()?;
        set_state(&conn, key, value)
    }

    pub fn delete_state(&self, key: &str) -> Result<(), TaraError> {
        let conn = self.conn.lock()?;
        conn.execute("DELETE FROM sync_state WHERE key = ?1", params![key])?;
        Ok(())
    }

    pub fn sync_status(&self) -> Result<SyncStatus, TaraError> {
        let conn = self.conn.lock()?;
        let email = get_state(&conn, STATE_ACCOUNT_EMAIL)?;
        let session = get_state(&conn, STATE_SESSION_TOKEN)?;
        let refresh = get_state(&conn, STATE_REFRESH_TOKEN)?;
        let access = get_state(&conn, STATE_ACCESS_TOKEN)?;
        let last_synced_at = get_state(&conn, STATE_LAST_SYNCED_AT)?
            .and_then(|value| value.parse::<i64>().ok());
        let error_message = get_state(&conn, STATE_LAST_ERROR)?;
        let is_logged_in = [session, refresh, access]
            .iter()
            .any(|t| t.as_deref().is_some_and(|v| !v.is_empty()));
        Ok(SyncStatus {
            is_logged_in,
            account_email: email.filter(|e| !e.is_empty()),
            last_synced_at,
            error_message: error_message.filter(|e| !e.is_empty()),
        })
    }
}

fn migrate(conn: &Connection) -> Result<(), TaraError> {
    let version: i32 = conn.query_row("PRAGMA user_version", [], |row| row.get(0))?;
    if version < 1 {
        conn.execute_batch(V1_SCHEMA)?;
    }
    if version < 2 {
        conn.execute_batch(V2_SCHEMA)?;
    }
    if version < SCHEMA_VERSION {
        conn.pragma_update(None, "user_version", SCHEMA_VERSION)?;
    }
    Ok(())
}

fn get_state(conn: &Connection, key: &str) -> Result<Option<String>, TaraError> {
    Ok(conn
        .query_row(
            "SELECT value FROM sync_state WHERE key = ?1",
            params![key],
            |row| row.get::<_, String>(0),
        )
        .optional()?)
}

fn set_state(conn: &Connection, key: &str, value: &str) -> Result<(), TaraError> {
    conn.execute(
        "INSERT INTO sync_state (key, value) VALUES (?1, ?2)
         ON CONFLICT(key) DO UPDATE SET value = excluded.value",
        params![key, value],
    )?;
    Ok(())
}

fn row_to_space(row: &Row<'_>) -> rusqlite::Result<ZenSpace> {
    let theme_colors: String = row.get(3)?;
    Ok(ZenSpace {
        id: row.get(0)?,
        name: row.get(1)?,
        icon: row.get(2)?,
        theme_colors: serde_json::from_str(&theme_colors).unwrap_or_default(),
        is_default: row.get::<_, i64>(4)? != 0,
        position: row.get(5)?,
    })
}

fn row_to_bookmark(row: &Row<'_>) -> rusqlite::Result<BookmarkItem> {
    let source: String = row.get(4)?;
    Ok(BookmarkItem {
        id: row.get(0)?,
        title: row.get(1)?,
        url: row.get(2)?,
        folder: row.get(3)?,
        is_local: source == "local",
    })
}

fn row_to_tab(row: &Row<'_>) -> rusqlite::Result<TabItem> {
    Ok(TabItem {
        id: row.get(0)?,
        space_id: row.get(1)?,
        url: row.get(2)?,
        title: row.get(3)?,
        favicon_url: row.get(4)?,
        is_pinned: row.get::<_, i64>(5)? != 0,
        is_essential: row.get::<_, i64>(6)? != 0,
        position: row.get(7)?,
        last_accessed: row.get(8)?,
    })
}

#[cfg(test)]
mod tests {
    use std::path::PathBuf;
    use std::sync::atomic::{AtomicU64, Ordering};

    use super::*;

    static NEXT_ID: AtomicU64 = AtomicU64::new(0);

    /// File-backed database in the OS temp dir, removed (with WAL/SHM files) on drop.
    struct TempDb {
        path: PathBuf,
    }

    impl TempDb {
        fn new(name: &str) -> Self {
            let mut path = std::env::temp_dir();
            path.push(format!(
                "tara-core-{name}-{}-{}.db",
                std::process::id(),
                NEXT_ID.fetch_add(1, Ordering::Relaxed)
            ));
            let _ = std::fs::remove_file(&path);
            Self { path }
        }

        fn path_str(&self) -> String {
            self.path.to_str().expect("temp path is UTF-8").to_string()
        }
    }

    impl Drop for TempDb {
        fn drop(&mut self) {
            let _ = std::fs::remove_file(&self.path);
            for suffix in ["-wal", "-shm"] {
                let _ = std::fs::remove_file(format!("{}{}", self.path.display(), suffix));
            }
        }
    }

    fn memory_db() -> Database {
        Database::open(":memory:").expect("open in-memory db")
    }

    fn space(id: &str, name: &str, position: i32) -> ZenSpace {
        ZenSpace {
            id: id.to_string(),
            name: name.to_string(),
            icon: "briefcase".to_string(),
            theme_colors: vec!["#1e40af".to_string(), "#0ea5e9".to_string()],
            is_default: false,
            position,
        }
    }

    fn tab(id: &str, space_id: &str, url: &str) -> TabItem {
        TabItem {
            id: id.to_string(),
            space_id: space_id.to_string(),
            url: url.to_string(),
            title: format!("Title {id}"),
            favicon_url: String::new(),
            is_pinned: false,
            is_essential: false,
            position: 0,
            last_accessed: 0,
        }
    }

    // ------------------------------------------------------------- spaces

    #[test]
    fn spaces_roundtrip_and_order() {
        let db = memory_db();
        assert!(db.list_spaces().unwrap().is_empty());

        let mut work = space("s-work", "Work", 1);
        work.is_default = true;
        work.theme_colors = vec!["#ff0000".into()];
        db.upsert_space(&work).unwrap();
        db.upsert_space(&space("s-play", "Play", 0)).unwrap();
        db.upsert_space(&space("s-read", "Read", 2)).unwrap();

        // Ordered by position.
        let ids: Vec<_> = db.list_spaces().unwrap().into_iter().map(|s| s.id).collect();
        assert_eq!(ids, vec!["s-play", "s-work", "s-read"]);

        // Full record round-trip (including JSON-encoded theme colors).
        let loaded = db.get_space("s-work").unwrap().unwrap();
        assert_eq!(loaded, work);
        assert!(db.get_space("missing").unwrap().is_none());
    }

    #[test]
    fn upsert_space_updates_existing_row() {
        let db = memory_db();
        db.upsert_space(&space("s1", "Old name", 0)).unwrap();
        let updated = ZenSpace {
            id: "s1".into(),
            name: "New name".into(),
            icon: "dollar".into(),
            theme_colors: vec!["#00ff00".into()],
            is_default: true,
            position: 5,
        };
        db.upsert_space(&updated).unwrap();

        let all = db.list_spaces().unwrap();
        assert_eq!(all.len(), 1);
        assert_eq!(all[0], updated);
    }

    #[test]
    fn only_one_space_is_default() {
        let db = memory_db();
        let mut first = space("s1", "First", 0);
        first.is_default = true;
        db.upsert_space(&first).unwrap();

        let mut second = space("s2", "Second", 1);
        second.is_default = true;
        db.upsert_space(&second).unwrap();

        assert!(!db.get_space("s1").unwrap().unwrap().is_default);
        assert!(db.get_space("s2").unwrap().unwrap().is_default);

        // Updating a non-default space does not disturb the default.
        db.upsert_space(&space("s3", "Third", 2)).unwrap();
        assert!(db.get_space("s2").unwrap().unwrap().is_default);
        assert!(!db.get_space("s3").unwrap().unwrap().is_default);
    }

    #[test]
    fn upsert_space_rejects_empty_id() {
        let db = memory_db();
        assert!(matches!(
            db.upsert_space(&space("  ", "Nameless", 0)),
            Err(TaraError::InvalidInput(_))
        ));
        assert!(db.list_spaces().unwrap().is_empty());
    }

    #[test]
    fn delete_space_cascades_to_its_tabs_only() {
        let db = memory_db();
        db.upsert_space(&space("s1", "One", 0)).unwrap();
        db.upsert_space(&space("s2", "Two", 1)).unwrap();
        db.upsert_tab(&tab("t1", "s1", "https://one.test/")).unwrap();
        let mut pinned = tab("t2", "s1", "https://pinned.test/");
        pinned.is_pinned = true;
        db.upsert_tab(&pinned).unwrap();
        db.upsert_tab(&tab("t3", "s2", "https://two.test/")).unwrap();

        assert!(db.delete_space("s1").unwrap());
        assert!(!db.delete_space("s1").unwrap(), "second delete removes nothing");
        assert!(db.get_space("s1").unwrap().is_none());

        let remaining: Vec<_> = db.list_tabs().unwrap().into_iter().map(|t| t.id).collect();
        assert_eq!(remaining, vec!["t3"]);
        assert_eq!(db.list_spaces().unwrap().len(), 1);
    }

    // --------------------------------------------------------------- tabs

    #[test]
    fn tabs_roundtrip_and_update() {
        let db = memory_db();
        let mut t = tab("t1", "s1", "https://example.com/");
        t.title = "Example".into();
        t.favicon_url = "https://example.com/favicon.ico".into();
        t.is_pinned = true;
        t.is_essential = false;
        t.position = 3;
        t.last_accessed = 1_700_000_000;
        db.upsert_tab(&t).unwrap();

        assert_eq!(db.get_tab("t1").unwrap().unwrap(), t);
        assert!(db.get_tab("missing").unwrap().is_none());

        let mut updated = t.clone();
        updated.title = "Example — updated".into();
        updated.is_essential = true;
        updated.is_pinned = false;
        updated.position = 0;
        db.upsert_tab(&updated).unwrap();

        let all = db.list_tabs().unwrap();
        assert_eq!(all, vec![updated], "upsert must update, not duplicate");
    }

    #[test]
    fn tabs_with_no_space_are_allowed() {
        let db = memory_db();
        db.upsert_tab(&tab("local-1", "", "https://news.test/")).unwrap();
        let loaded = db.get_tab("local-1").unwrap().unwrap();
        assert_eq!(loaded.space_id, "");
        assert!(db.list_tabs_for_space("").unwrap().len() == 1);
    }

    #[test]
    fn list_tabs_is_ordered_by_position_then_recency() {
        let db = memory_db();
        let mut a = tab("a", "s1", "https://a.test/");
        a.position = 1;
        a.last_accessed = 10;
        let mut b = tab("b", "s1", "https://b.test/");
        b.position = 0;
        b.last_accessed = 5;
        let mut c = tab("c", "s1", "https://c.test/");
        c.position = 1;
        c.last_accessed = 99;
        for t in [&a, &b, &c] {
            db.upsert_tab(t).unwrap();
        }
        let ids: Vec<_> = db.list_tabs().unwrap().into_iter().map(|t| t.id).collect();
        assert_eq!(ids, vec!["b", "c", "a"]);
    }

    #[test]
    fn list_tabs_for_space_puts_essentials_then_pinned_then_regular() {
        let db = memory_db();
        let mut regular = tab("regular", "s1", "https://regular.test/");
        regular.position = 0;
        let mut pinned = tab("pinned", "s1", "https://pinned.test/");
        pinned.is_pinned = true;
        pinned.position = 5;
        let mut essential = tab("essential", "s1", "https://essential.test/");
        essential.is_essential = true;
        essential.position = 9;
        let other = tab("other-space", "s2", "https://other.test/");
        for t in [&regular, &pinned, &essential, &other] {
            db.upsert_tab(t).unwrap();
        }

        let ids: Vec<_> = db
            .list_tabs_for_space("s1")
            .unwrap()
            .into_iter()
            .map(|t| t.id)
            .collect();
        assert_eq!(ids, vec!["essential", "pinned", "regular"]);
        assert_eq!(db.list_tabs_for_space("s2").unwrap().len(), 1);
        assert!(db.list_tabs_for_space("unknown").unwrap().is_empty());
        assert_eq!(db.list_tabs().unwrap().len(), 4);
    }

    #[test]
    fn upsert_tab_rejects_empty_id_or_url() {
        let db = memory_db();
        assert!(matches!(
            db.upsert_tab(&tab("", "s1", "https://example.com/")),
            Err(TaraError::InvalidInput(_))
        ));
        assert!(matches!(
            db.upsert_tab(&tab("t1", "s1", "   ")),
            Err(TaraError::InvalidInput(_))
        ));
        assert!(db.list_tabs().unwrap().is_empty());
    }

    #[test]
    fn delete_tab_reports_whether_row_existed() {
        let db = memory_db();
        db.upsert_tab(&tab("t1", "s1", "https://example.com/")).unwrap();
        assert!(db.delete_tab("t1").unwrap());
        assert!(!db.delete_tab("t1").unwrap());
        assert!(db.list_tabs().unwrap().is_empty());
    }

    // ---------------------------------------------------- migration / state

    #[test]
    fn file_database_persists_across_reopen_and_sets_schema_version() {
        let temp = TempDb::new("persist");
        {
            let db = Database::open(&temp.path_str()).unwrap();
            db.upsert_space(&space("s1", "Persisted", 0)).unwrap();
            db.upsert_tab(&tab("t1", "s1", "https://example.com/")).unwrap();
        }
        {
            // Re-opening runs the migration runner again; it must be a no-op.
            let db = Database::open(&temp.path_str()).unwrap();
            assert_eq!(db.list_spaces().unwrap().len(), 1);
            assert_eq!(db.list_tabs().unwrap().len(), 1);
            let conn = db.conn.lock().unwrap();
            let version: i32 = conn
                .query_row("PRAGMA user_version", [], |row| row.get(0))
                .unwrap();
            assert_eq!(version, SCHEMA_VERSION);
        }
    }

    #[test]
    fn open_rejects_empty_path_and_creates_parent_dirs() {
        assert!(matches!(Database::open(""), Err(TaraError::InvalidInput(_))));

        let temp = TempDb::new("nested");
        let nested_dir = temp.path.with_extension("dir");
        let nested_db = nested_dir.join("deep").join("tara.db");
        {
            let db = Database::open(nested_db.to_str().unwrap()).unwrap();
            db.upsert_space(&space("s1", "Nested", 0)).unwrap();
        }
        assert!(nested_db.exists());
        let _ = std::fs::remove_dir_all(&nested_dir);
    }

    #[test]
    fn list_spaces_tolerates_corrupt_theme_colors() {
        let db = memory_db();
        db.upsert_space(&space("s1", "Corrupt", 0)).unwrap();
        db.conn
            .lock()
            .unwrap()
            .execute("UPDATE spaces SET theme_colors = 'not json' WHERE id = 's1'", [])
            .unwrap();
        let loaded = db.get_space("s1").unwrap().unwrap();
        assert!(loaded.theme_colors.is_empty());
    }

    #[test]
    fn sync_state_roundtrip_and_status() {
        let db = memory_db();
        let status = db.sync_status().unwrap();
        assert!(!status.is_logged_in);
        assert_eq!(status.account_email, None);
        assert_eq!(status.last_synced_at, None);
        assert_eq!(status.error_message, None);

        db.set_state(STATE_ACCOUNT_EMAIL, "tara@example.com").unwrap();
        db.set_state(STATE_SESSION_TOKEN, "session-token").unwrap();
        db.set_state(STATE_LAST_SYNCED_AT, "1700000000").unwrap();
        db.set_state(STATE_LAST_ERROR, "network down").unwrap();

        let status = db.sync_status().unwrap();
        assert!(status.is_logged_in);
        assert_eq!(status.account_email.as_deref(), Some("tara@example.com"));
        assert_eq!(status.last_synced_at, Some(1_700_000_000));
        assert_eq!(status.error_message.as_deref(), Some("network down"));

        // Overwriting a key updates it in place.
        db.set_state(STATE_LAST_ERROR, "").unwrap();
        assert_eq!(db.sync_status().unwrap().error_message, None);
        assert_eq!(db.get_state(STATE_LAST_ERROR).unwrap().as_deref(), Some(""));

        // Deleting the session token logs out but keeps the email.
        db.delete_state(STATE_SESSION_TOKEN).unwrap();
        let status = db.sync_status().unwrap();
        assert!(!status.is_logged_in);
        assert_eq!(status.account_email.as_deref(), Some("tara@example.com"));
    }

    #[test]
    fn unlocked_tables_match_schema() {
        let db = memory_db();
        let conn = db.conn.lock().unwrap();
        let mut stmt = conn
            .prepare("SELECT name FROM sqlite_master WHERE type = 'table' ORDER BY name")
            .unwrap();
        let tables: Vec<String> = stmt
            .query_map([], |row| row.get(0))
            .unwrap()
            .collect::<Result<_, _>>()
            .unwrap();
        assert_eq!(tables, vec!["bookmarks", "spaces", "sync_state", "tabs"]);
    }

    #[test]
    fn v1_database_migrates_to_v2_with_bookmarks_table() {
        let path = std::env::temp_dir().join(format!(
            "tara-migrate-{}-{}.db",
            std::process::id(),
            std::time::SystemTime::now()
                .duration_since(std::time::UNIX_EPOCH)
                .unwrap()
                .as_nanos()
        ));
        let path_str = path.to_str().unwrap().to_string();
        {
            let conn = Connection::open(&path_str).unwrap();
            conn.execute_batch(V1_SCHEMA).unwrap();
            conn.execute(
                "INSERT INTO spaces (id, name, icon, theme_colors, is_default, position) VALUES ('s1', 'Old', '', '[]', 1, 0)",
                [],
            )
            .unwrap();
            conn.pragma_update(None, "user_version", 1).unwrap();
        }
        let db = Database::open(&path_str).unwrap();
        assert_eq!(db.list_spaces().unwrap().len(), 1);
        assert!(db.list_bookmarks().unwrap().is_empty());
        {
            let conn = db.conn.lock().unwrap();
            let version: i32 = conn.query_row("PRAGMA user_version", [], |row| row.get(0)).unwrap();
            assert_eq!(version, SCHEMA_VERSION);
        }
        let _ = std::fs::remove_file(&path);
    }
}
