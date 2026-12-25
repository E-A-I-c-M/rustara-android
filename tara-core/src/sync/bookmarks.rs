//! Bookmarks: local ("Custom") bookmarks saved on this device and the
//! read-only mirror of Firefox Sync's `bookmarks` collection (SPEC §7.6).
//!
//! The synced tree is decoded with the same rules as Zen: tombstones and
//! unsupported record kinds are dropped, reserved root ids (`toolbar`, `menu`,
//! `mobile`, `unfiled`, `places`) are never children, listed `children` order
//! wins over `dateAdded` order for unlisted records, orphans land under
//! "Other Bookmarks" and empty roots are hidden.

use std::collections::{HashMap, HashSet};

use serde_json::Value;

use crate::db::Database;
use crate::models::BookmarkItem;

use super::client::StorageClient;
use super::zen_mapper::{is_tombstone, new_uuid_v4};
use super::{now_unix, SyncError};

pub const BOOKMARKS_COLLECTION: &str = "bookmarks";

const PLACES: &str = "places";
const MOBILE: &str = "mobile";
const UNFILED: &str = "unfiled";

/// Visible roots in display order, with their fixed titles (server titles are
/// ignored, SPEC §7.6).
const ROOT_TITLES: [(&str, &str); 4] = [
    ("toolbar", "Bookmarks Toolbar"),
    ("menu", "Bookmarks Menu"),
    (MOBILE, "Mobile Bookmarks"),
    (UNFILED, "Other Bookmarks"),
];

fn is_reserved(id: &str) -> bool {
    matches!(id, "toolbar" | "menu" | "mobile" | "unfiled" | "places")
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Kind {
    Folder,
    Bookmark,
    Separator,
}

#[derive(Debug, Clone)]
pub struct BookmarkRecord {
    pub id: String,
    pub parent_id: Option<String>,
    pub kind: Kind,
    pub title: String,
    pub url: Option<String>,
    pub children: Vec<String>,
    pub date_added: i64,
}

/// Decodes one decrypted `bookmarks` cleartext (SPEC §7.6). Tombstones,
/// unknown record kinds, missing ids/parents and bookmarks without `bmkUri`
/// are dropped, never guessed at.
pub fn decode_bookmark_record(cleartext: &Value) -> Option<BookmarkRecord> {
    if is_tombstone(cleartext) {
        return None;
    }
    let obj = cleartext.as_object()?;
    let id = obj.get("id")?.as_str()?.to_string();
    if id.is_empty() {
        return None;
    }
    let parent_id = match obj.get("parentid") {
        Some(Value::String(parent)) if !parent.is_empty() => Some(parent.clone()),
        // The root `places` is the only record without a parent.
        _ if id == PLACES => None,
        _ => return None,
    };
    let kind = match obj.get("type")?.as_str()? {
        "bookmark" => Kind::Bookmark,
        "folder" => Kind::Folder,
        "separator" => Kind::Separator,
        _ => return None,
    };
    let url = if kind == Kind::Bookmark {
        Some(
            obj.get("bmkUri")
                .and_then(Value::as_str)
                .filter(|s| !s.is_empty())?
                .to_string(),
        )
    } else {
        None
    };
    let children = match obj.get("children") {
        Some(Value::Array(items)) => items
            .iter()
            .filter_map(|v| v.as_str().map(ToString::to_string))
            .collect(),
        _ => Vec::new(),
    };
    let title = obj
        .get("title")
        .and_then(Value::as_str)
        .unwrap_or("")
        .to_string();
    let date_added = match obj.get("dateAdded") {
        Some(Value::Number(n)) => n.as_i64().unwrap_or(0),
        Some(Value::String(s)) => s.parse::<i64>().unwrap_or(0),
        _ => 0,
    };
    Some(BookmarkRecord {
        id,
        parent_id,
        kind,
        title,
        url,
        children,
        date_added,
    })
}

struct Tree {
    by_id: HashMap<String, usize>,
    records: Vec<BookmarkRecord>,
    by_parent: HashMap<String, Vec<usize>>,
}

impl Tree {
    fn build(records: Vec<BookmarkRecord>) -> Self {
        let mut by_id: HashMap<String, usize> = HashMap::new();
        let mut kept: Vec<BookmarkRecord> = Vec::new();
        for record in records {
            // First record wins for a duplicated id.
            if by_id.contains_key(&record.id) {
                continue;
            }
            by_id.insert(record.id.clone(), kept.len());
            kept.push(record);
        }
        let mut by_parent: HashMap<String, Vec<usize>> = HashMap::new();
        for (idx, record) in kept.iter().enumerate() {
            if let Some(parent) = &record.parent_id {
                by_parent.entry(parent.clone()).or_default().push(idx);
            }
        }
        Self {
            by_id,
            records: kept,
            by_parent,
        }
    }

    /// Listed `children` order first, then unlisted children by
    /// `dateAdded`/id; reserved root ids and self-references never appear.
    fn ordered(&self, folder: &BookmarkRecord) -> Vec<usize> {
        let mut listed: Vec<usize> = Vec::new();
        let mut listed_ids: HashSet<&str> = HashSet::new();
        for child_id in &folder.children {
            listed_ids.insert(child_id.as_str());
            if let Some(&idx) = self.by_id.get(child_id) {
                let child = &self.records[idx];
                if !is_reserved(&child.id) && child.id != folder.id {
                    listed.push(idx);
                }
            }
        }
        let mut unlisted: Vec<usize> = self
            .by_parent
            .get(&folder.id)
            .map(Vec::as_slice)
            .unwrap_or(&[])
            .iter()
            .copied()
            .filter(|&idx| {
                let record = &self.records[idx];
                !listed_ids.contains(record.id.as_str()) && !is_reserved(&record.id)
            })
            .collect();
        unlisted.sort_by(|&a, &b| {
            let ra = &self.records[a];
            let rb = &self.records[b];
            (ra.date_added, &ra.id).cmp(&(rb.date_added, &rb.id))
        });
        listed.extend(unlisted);
        listed
    }
}

#[allow(clippy::too_many_arguments)]
fn walk(
    tree: &Tree,
    idx: usize,
    folder_path: &str,
    title_override: Option<&str>,
    visited: &mut HashSet<String>,
    depth: usize,
    out: &mut Vec<BookmarkItem>,
) {
    if depth > 48 {
        return;
    }
    let record = &tree.records[idx];
    if !visited.insert(record.id.clone()) {
        return;
    }
    match record.kind {
        Kind::Bookmark => {
            if let Some(url) = &record.url {
                let title = if record.title.trim().is_empty() {
                    url.clone()
                } else {
                    record.title.trim().to_string()
                };
                out.push(BookmarkItem {
                    id: format!("zen-{}", record.id),
                    title,
                    url: url.clone(),
                    folder: folder_path.to_string(),
                    is_local: false,
                });
            }
        }
        Kind::Folder => {
            let title = title_override
                .map(ToString::to_string)
                .unwrap_or_else(|| {
                    let trimmed = record.title.trim();
                    if trimmed.is_empty() {
                        "Folder".to_string()
                    } else {
                        trimmed.to_string()
                    }
                });
            let path = if folder_path.is_empty() {
                title
            } else {
                format!("{folder_path} / {title}")
            };
            for child in tree.ordered(record) {
                walk(tree, child, &path, None, visited, depth + 1, out);
            }
        }
        Kind::Separator => {}
    }
}

/// Flattens the decoded bookmark records into display-ordered [`BookmarkItem`]s
/// with folder paths (e.g. "Mobile Bookmarks / rust lang").
pub fn flatten_zen_bookmarks(decoded: Vec<BookmarkRecord>) -> Vec<BookmarkItem> {
    let tree = Tree::build(decoded);
    let mut visited: HashSet<String> = HashSet::new();
    let mut out: Vec<BookmarkItem> = Vec::new();

    // Orphans: records whose parent is missing or is not a kept folder.
    let mut orphans: Vec<usize> = tree
        .records
        .iter()
        .enumerate()
        .filter(|(_, record)| !is_reserved(&record.id))
        .filter(|(_, record)| match &record.parent_id {
            Some(parent) => tree
                .by_id
                .get(parent)
                .map(|&idx| tree.records[idx].kind != Kind::Folder)
                .unwrap_or(true),
            None => false,
        })
        .map(|(idx, _)| idx)
        .collect();
    orphans.sort_by(|&a, &b| {
        let ra = &tree.records[a];
        let rb = &tree.records[b];
        (ra.date_added, &ra.id).cmp(&(rb.date_added, &rb.id))
    });

    let listed_by_unfiled: HashSet<&str> = tree
        .by_id
        .get(UNFILED)
        .map(|&idx| {
            tree.records[idx]
                .children
                .iter()
                .map(String::as_str)
                .collect()
        })
        .unwrap_or_default();
    let appended_orphans: Vec<usize> = orphans
        .iter()
        .copied()
        .filter(|&idx| !listed_by_unfiled.contains(tree.records[idx].id.as_str()))
        .collect();

    let unfiled_is_folder = tree
        .by_id
        .get(UNFILED)
        .map(|&idx| tree.records[idx].kind == Kind::Folder)
        .unwrap_or(false);

    for (root_id, root_title) in ROOT_TITLES {
        let Some(&idx) = tree.by_id.get(root_id) else {
            continue;
        };
        if tree.records[idx].kind != Kind::Folder {
            continue;
        }
        // A root with no children is hidden.
        if tree.ordered(&tree.records[idx]).is_empty() {
            continue;
        }
        walk(&tree, idx, "", Some(root_title), &mut visited, 0, &mut out);
        if root_id == UNFILED {
            for orphan in &appended_orphans {
                walk(&tree, *orphan, root_title, None, &mut visited, 1, &mut out);
            }
        }
    }

    // No kept `unfiled` folder but orphans exist: show them under a
    // display-only "Other Bookmarks" root.
    if !unfiled_is_folder && !orphans.is_empty() {
        for orphan in &orphans {
            walk(&tree, *orphan, "Other Bookmarks", None, &mut visited, 0, &mut out);
        }
    }

    out
}

/// Pulls the `bookmarks` collection (read-only) and replaces the local mirror
/// of Zen bookmarks transactionally. Decrypt failures skip the single record;
/// collection/network errors leave the previous mirror untouched.
pub fn pull_bookmarks_with_client(
    client: &StorageClient,
    db: &Database,
) -> Result<u32, SyncError> {
    let records = client.get_records(BOOKMARKS_COLLECTION)?;
    let mut decoded: Vec<BookmarkRecord> = Vec::new();
    for record in &records {
        if record.id.is_empty() {
            continue;
        }
        let cleartext = match client.decrypt_record(BOOKMARKS_COLLECTION, record, false) {
            Ok(value) => value,
            Err(_) => continue,
        };
        if let Some(parsed) = decode_bookmark_record(&cleartext) {
            decoded.push(parsed);
        }
    }
    let flat = flatten_zen_bookmarks(decoded);
    let rows: Vec<(String, String, String, String)> = flat
        .iter()
        .map(|b| (b.id.clone(), b.title.clone(), b.url.clone(), b.folder.clone()))
        .collect();
    db.replace_zen_bookmarks(&rows, now_unix())?;
    Ok(flat.len() as u32)
}

/// Saves the current page as a local ("Custom") bookmark. Re-adding the same
/// URL returns the existing bookmark.
pub fn add_local_bookmark(
    db: &Database,
    url: &str,
    title: &str,
) -> Result<BookmarkItem, SyncError> {
    let url = url.trim();
    if url.is_empty() || !(url.starts_with("http://") || url.starts_with("https://")) {
        return Err(SyncError::InvalidInput(
            "bookmark url must be an http(s) address".into(),
        ));
    }
    let title = title.trim();
    let title = if title.is_empty() {
        url.to_string()
    } else {
        title.to_string()
    };
    if let Some(existing) = db.local_bookmark_by_url(url)? {
        return Ok(existing);
    }
    let id = format!("local-{}", new_uuid_v4());
    Ok(db.add_local_bookmark(&id, &title, url, now_unix())?)
}

/// Removes a local bookmark. Returns `true` when it existed.
pub fn remove_local_bookmark(db: &Database, id: &str) -> Result<bool, SyncError> {
    Ok(db.remove_local_bookmark(id)?)
}

#[cfg(test)]
mod tests {
    use super::*;
    use serde_json::json;

    fn record(id: &str, parent: Option<&str>, kind: &str, title: &str) -> BookmarkRecord {
        BookmarkRecord {
            id: id.to_string(),
            parent_id: parent.map(ToString::to_string),
            kind: match kind {
                "folder" => Kind::Folder,
                "separator" => Kind::Separator,
                _ => Kind::Bookmark,
            },
            title: title.to_string(),
            url: if kind == "bookmark" {
                Some(format!("https://{id}.example/"))
            } else {
                None
            },
            children: Vec::new(),
            date_added: 0,
        }
    }

    fn folder(mut rec: BookmarkRecord, children: &[&str]) -> BookmarkRecord {
        rec.kind = Kind::Folder;
        rec.url = None;
        rec.children = children.iter().map(ToString::to_string).collect();
        rec
    }

    #[test]
    fn decodes_valid_records_and_drops_hostile_ones() {
        let bookmark = json!({
            "id": "b1", "parentid": "mobile", "type": "bookmark",
            "title": "Rust", "bmkUri": "https://rust-lang.org/", "dateAdded": 42
        });
        let rec = decode_bookmark_record(&bookmark).unwrap();
        assert_eq!(rec.id, "b1");
        assert_eq!(rec.parent_id.as_deref(), Some("mobile"));
        assert_eq!(rec.kind, Kind::Bookmark);
        assert_eq!(rec.url.as_deref(), Some("https://rust-lang.org/"));
        assert_eq!(rec.date_added, 42);

        let places = json!({"id": "places", "type": "folder", "title": "root", "children": []});
        assert!(decode_bookmark_record(&places).is_some());

        let mut deleted = bookmark.clone();
        deleted["deleted"] = json!(true);
        assert!(decode_bookmark_record(&deleted).is_none());

        let mut deleted_string = bookmark.clone();
        deleted_string["deleted"] = json!("true");
        assert!(decode_bookmark_record(&deleted_string).is_some());

        let mut missing_uri = bookmark.clone();
        missing_uri["bmkUri"] = json!("");
        assert!(decode_bookmark_record(&missing_uri).is_none());

        let mut missing_parent = bookmark.clone();
        missing_parent["parentid"] = json!("");
        assert!(decode_bookmark_record(&missing_parent).is_none());

        let unsupported = json!({"id": "q1", "parentid": "mobile", "type": "query", "title": "x"});
        assert!(decode_bookmark_record(&unsupported).is_none());
    }

    #[test]
    fn flattens_tree_in_display_order_with_folder_paths() {
        let records = vec![
            folder(record("toolbar", Some("places"), "folder", "Toolbar"), &["b1", "f1"]),
            record("b1", Some("toolbar"), "bookmark", "One"),
            folder(record("f1", Some("toolbar"), "folder", "Folder A"), &["b2"]),
            record("b2", Some("f1"), "bookmark", "Two"),
            folder(record("mobile", Some("places"), "folder", "Mobile"), &["b3"]),
            record("b3", Some("mobile"), "bookmark", "Three"),
            record("b4", Some("mobile"), "bookmark", "Four"),
            record("b5", Some("gone"), "bookmark", "Orphan"),
            // Empty root must be hidden.
            folder(record("menu", Some("places"), "folder", "Menu"), &[]),
            // `places` is never shown as a child even if listed.
            folder(record("places", None, "folder", "root"), &["toolbar", "mobile"]),
        ];
        let flat = flatten_zen_bookmarks(records);
        let titles: Vec<&str> = flat.iter().map(|b| b.title.as_str()).collect();
        // toolbar: b1, f1/b2; mobile: b3 then unlisted b4 (sorted by id); orphan b5
        // under the synthetic "Other Bookmarks" root. Empty "menu" root hidden.
        assert_eq!(titles, vec!["One", "Two", "Three", "Four", "Orphan"]);
        assert_eq!(flat[0].folder, "Bookmarks Toolbar");
        assert_eq!(flat[1].folder, "Bookmarks Toolbar / Folder A");
        assert_eq!(flat[2].folder, "Mobile Bookmarks");
        assert_eq!(flat[3].folder, "Mobile Bookmarks");
        assert_eq!(flat[4].folder, "Other Bookmarks");
        assert_eq!(flat[0].id, "zen-b1");
        assert!(!flat[0].is_local);
        // `places` was not emitted as a folder/bookmark.
        assert!(flat.iter().all(|b| !b.url.contains("places")));
    }

    #[test]
    fn existing_unfiled_root_takes_orphans_and_cycles_terminate() {
        let mut f1 = folder(record("f1", Some("unfiled"), "folder", "Loop"), &["f1", "b2"]);
        f1.children.push("f1".into());
        let records = vec![
            folder(record("unfiled", Some("places"), "folder", "Ignored server title"), &["b1", "f1"]),
            record("b1", Some("unfiled"), "bookmark", "Listed"),
            f1,
            record("b2", Some("f1"), "bookmark", "Inside loop"),
            record("orphan", Some("missing-parent"), "bookmark", "Appended"),
        ];
        let flat = flatten_zen_bookmarks(records);
        let titles: Vec<&str> = flat.iter().map(|b| b.title.as_str()).collect();
        assert_eq!(titles, vec!["Listed", "Inside loop", "Appended"]);
        // Server title is ignored for roots.
        assert_eq!(flat[0].folder, "Other Bookmarks");
        assert_eq!(flat[1].folder, "Other Bookmarks / Loop");
        assert_eq!(flat[2].folder, "Other Bookmarks");
    }

    #[test]
    fn local_bookmarks_add_dedupe_remove() {
        let db = Database::open(":memory:").unwrap();
        let first = add_local_bookmark(&db, "https://example.com/", " Example ").unwrap();
        assert!(first.id.starts_with("local-"));
        assert_eq!(first.title, "Example");
        assert!(first.is_local);
        let again = add_local_bookmark(&db, "https://example.com/", "Other title").unwrap();
        assert_eq!(again.id, first.id);
        assert_eq!(db.list_bookmarks().unwrap().len(), 1);

        let second = add_local_bookmark(&db, "https://rust-lang.org/", "").unwrap();
        assert_eq!(second.title, "https://rust-lang.org/");
        let all = db.list_bookmarks().unwrap();
        assert_eq!(all.len(), 2);
        assert!(all.iter().all(|b| b.is_local));

        assert!(matches!(
            add_local_bookmark(&db, "about:blank", "nope"),
            Err(SyncError::InvalidInput(_))
        ));

        assert!(remove_local_bookmark(&db, &first.id).unwrap());
        assert!(!remove_local_bookmark(&db, &first.id).unwrap());
        assert_eq!(db.list_bookmarks().unwrap().len(), 1);
    }

    #[test]
    fn zen_replace_keeps_local_bookmarks_separate() {
        let db = Database::open(":memory:").unwrap();
        let local = add_local_bookmark(&db, "https://local.example/", "Local").unwrap();
        db.replace_zen_bookmarks(
            &[(
                "zen-b1".into(),
                "Zen One".into(),
                "https://zen.example/".into(),
                "Mobile Bookmarks".into(),
            )],
            1,
        )
        .unwrap();
        let all = db.list_bookmarks().unwrap();
        assert_eq!(all.len(), 2);
        assert!(all[0].is_local);
        assert_eq!(all[0].id, local.id);
        assert!(!all[1].is_local);
        assert_eq!(all[1].folder, "Mobile Bookmarks");

        // Replacing the Zen mirror removes old Zen rows but never local ones.
        db.replace_zen_bookmarks(
            &[(
                "zen-b2".into(),
                "Zen Two".into(),
                "https://zen2.example/".into(),
                "Bookmarks Toolbar".into(),
            )],
            2,
        )
        .unwrap();
        let all = db.list_bookmarks().unwrap();
        assert_eq!(all.len(), 2);
        assert!(all.iter().any(|b| b.is_local && b.id == local.id));
        assert!(all.iter().any(|b| !b.is_local && b.title == "Zen Two"));
        assert!(!all.iter().any(|b| b.title == "Zen One"));
    }
}
