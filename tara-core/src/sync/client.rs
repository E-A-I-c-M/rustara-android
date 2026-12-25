//! Firefox Sync storage client (SPEC §7).
//!
//! Talks to the token server's `api_endpoint` with Hawk-signed requests:
//! collection reads with `X-Weave-Next-Offset` pagination, conflict-safe
//! conditional reads (`X-Last-Modified` / `X-If-Unmodified-Since`), single
//! record `PUT`s, atomic multi-record `POST`s, tombstone uploads and the
//! `crypto/keys` bootstrap. Redirects are never followed and non-HTTPS
//! endpoints are rejected before signing or sending.

use std::collections::HashMap;
use std::sync::Arc;

use base64::engine::general_purpose::STANDARD;
use base64::Engine;
use rand::RngCore;
use serde_json::{json, Value};
use url::Url;

use super::auth::SyncCredentials;
use super::crypto::{decrypt_bso, encrypt_bso, KeyBundle};
use super::hawk::{authorization, payload_hash, percent_encode_bso_id};
use super::SyncError;

/// Maximum pages followed for one full collection read.
pub const MAX_PAGES: usize = 50;

/// One outbound HTTP request after Hawk signing.
#[derive(Debug, Clone)]
pub struct StorageRequest {
    pub method: String,
    pub url: String,
    pub headers: Vec<(String, String)>,
    pub body: Option<Vec<u8>>,
}

/// Raw HTTP response. Header names are stored lowercase.
#[derive(Debug, Clone)]
pub struct StorageResponse {
    pub status: u16,
    pub headers: HashMap<String, String>,
    pub body: Vec<u8>,
}

impl StorageResponse {
    pub fn header(&self, name: &str) -> Option<&str> {
        self.headers.get(&name.to_ascii_lowercase()).map(String::as_str)
    }
}

/// Pluggable transport so the storage logic can be tested hermetically with a
/// mock server. Production uses [`ReqwestTransport`].
pub trait StorageTransport: Send + Sync {
    fn send(&self, request: StorageRequest) -> Result<StorageResponse, SyncError>;
}

/// Production transport using `reqwest` blocking, with redirects disabled.
pub struct ReqwestTransport {
    client: reqwest::blocking::Client,
}

impl ReqwestTransport {
    pub fn new() -> Result<Self, SyncError> {
        let client = reqwest::blocking::Client::builder()
            .redirect(reqwest::redirect::Policy::none())
            .timeout(std::time::Duration::from_secs(30))
            .connect_timeout(std::time::Duration::from_secs(15))
            .user_agent(concat!("TaraBrowser/", env!("CARGO_PKG_VERSION")))
            .build()
            .map_err(|e| SyncError::Network(e.to_string()))?;
        Ok(Self { client })
    }
}

impl StorageTransport for ReqwestTransport {
    fn send(&self, request: StorageRequest) -> Result<StorageResponse, SyncError> {
        let method = reqwest::Method::from_bytes(request.method.as_bytes())
            .map_err(|e| SyncError::Internal(format!("invalid HTTP method: {e}")))?;
        let mut builder = self.client.request(method, &request.url);
        for (name, value) in &request.headers {
            builder = builder.header(name, value);
        }
        if let Some(body) = request.body {
            builder = builder.body(body);
        }
        let resp = builder.send().map_err(|e| SyncError::Network(e.to_string()))?;
        let status = resp.status().as_u16();
        let mut headers = HashMap::new();
        for (name, value) in resp.headers() {
            if let Ok(text) = value.to_str() {
                headers.insert(name.as_str().to_ascii_lowercase(), text.to_string());
            }
        }
        let body = resp
            .bytes()
            .map_err(|e| SyncError::Network(e.to_string()))?
            .to_vec();
        Ok(StorageResponse {
            status,
            headers,
            body,
        })
    }
}

/// A decrypted-at-rest BSO row as delivered by a collection read.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct BsoRecord {
    pub id: String,
    /// Envelope JSON string from the server, when the record has one.
    pub payload: Option<String>,
}

/// A full paginated read together with the collection timestamp captured on
/// the first page (SPEC §7.2).
#[derive(Debug, Clone)]
pub struct CollectionRead {
    pub records: Vec<BsoRecord>,
    /// `X-Last-Modified` of the read, or `"0"` when the server sent none.
    pub last_modified: String,
}

/// Outcome of a conditional single-record PUT.
#[derive(Debug, Clone, PartialEq, Eq)]
pub enum PutOutcome {
    Applied,
    PreconditionFailed { last_modified: Option<String> },
}

/// Outcome of an atomic multi-record POST.
#[derive(Debug, Clone, PartialEq, Eq)]
pub enum PostOutcome {
    Applied,
    PreconditionFailed { last_modified: Option<String> },
    PartialFailure {
        success: Vec<String>,
        failed: HashMap<String, String>,
        missing_ids: Vec<String>,
    },
}

/// Sync key bundle for the root collection and any per-collection overrides.
#[derive(Debug, Clone)]
pub struct CollectionKeys {
    pub default: KeyBundle,
    pub collections: HashMap<String, KeyBundle>,
}

impl CollectionKeys {
    pub fn for_collection(&self, collection: &str) -> KeyBundle {
        self.collections
            .get(collection)
            .cloned()
            .unwrap_or_else(|| self.default.clone())
    }
}

/// `meta/global` write gate (SPEC §7.5 rule 1, fixture
/// `wire-meta-global-write-gate`).
pub fn meta_global_allows_writes(payload: Option<&str>) -> bool {
    let Some(payload) = payload else {
        return true;
    };
    let Ok(meta) = serde_json::from_str::<Value>(payload) else {
        return false;
    };
    let Some(meta_obj) = meta.as_object() else {
        return false;
    };
    if let Some(storage_version) = meta_obj.get("storageVersion") {
        match storage_version.as_f64() {
            Some(v) if storage_version.is_number() && v == 5.0 => {}
            _ => return false,
        }
    }
    let Some(engines) = meta_obj.get("engines") else {
        return true;
    };
    let Some(engines_obj) = engines.as_object() else {
        return false;
    };
    let Some(spaces) = engines_obj.get("spaces") else {
        return true;
    };
    let Some(spaces_obj) = spaces.as_object() else {
        return false;
    };
    let Some(version) = spaces_obj.get("version") else {
        return false;
    };
    match version.as_f64() {
        Some(v) if version.is_number() && v <= 3.0 => true,
        _ => false,
    }
}

/// Normalizes `api_endpoint`, rejecting non-HTTPS or unparsable URLs with the
/// contract error `insecure sync endpoint`.
pub fn validate_sync_endpoint(api_endpoint: &str) -> Result<String, SyncError> {
    let parsed = Url::parse(api_endpoint)
        .map_err(|_| SyncError::Network("insecure sync endpoint".into()))?;
    if parsed.scheme() != "https" || parsed.host_str().is_none() {
        return Err(SyncError::Network("insecure sync endpoint".into()));
    }
    Ok(api_endpoint.trim_end_matches('/').to_string())
}

pub struct StorageClient {
    endpoint: String,
    hawk_id: String,
    hawk_key: Vec<u8>,
    keys: Option<CollectionKeys>,
    transport: Arc<dyn StorageTransport>,
}

impl StorageClient {
    /// Opens the collections keys set: fetches `crypto/keys`, bootstraps it on
    /// an empty node (create-if-absent, re-read) and decrypts it with the sync
    /// key bundle.
    pub fn open(
        creds: &SyncCredentials,
        sync_keys: &KeyBundle,
        transport: Arc<dyn StorageTransport>,
    ) -> Result<Self, SyncError> {
        let endpoint = validate_sync_endpoint(&creds.api_endpoint)?;
        let client = Self {
            endpoint,
            hawk_id: creds.hawk_id.clone(),
            hawk_key: creds.hawk_key.as_bytes().to_vec(),
            keys: None,
            transport,
        };
        let keys = client.load_collection_keys(sync_keys)?;
        Ok(Self {
            keys: Some(keys),
            ..client
        })
    }

    /// Builds a client with already-known collection keys. Used after the
    /// bootstrap and by tests.
    pub fn with_keys(
        creds: &SyncCredentials,
        keys: CollectionKeys,
        transport: Arc<dyn StorageTransport>,
    ) -> Result<Self, SyncError> {
        Ok(Self {
            endpoint: validate_sync_endpoint(&creds.api_endpoint)?,
            hawk_id: creds.hawk_id.clone(),
            hawk_key: creds.hawk_key.as_bytes().to_vec(),
            keys: Some(keys),
            transport,
        })
    }

    pub fn key_for(&self, collection: &str) -> Result<KeyBundle, SyncError> {
        let keys = self
            .keys
            .as_ref()
            .ok_or_else(|| SyncError::Internal("collection keys not loaded".into()))?;
        Ok(keys.for_collection(collection))
    }

    pub fn default_key(&self) -> Result<KeyBundle, SyncError> {
        Ok(self
            .keys
            .as_ref()
            .ok_or_else(|| SyncError::Internal("collection keys not loaded".into()))?
            .default
            .clone())
    }

    // ------------------------------------------------------------ crypto/keys

    fn load_collection_keys(&self, sync_keys: &KeyBundle) -> Result<CollectionKeys, SyncError> {
        let raw = self.get_single_record("/storage/crypto/keys")?;
        if let Some(record) = raw {
            if let Some(payload) = record.payload.as_deref().filter(|p| !p.is_empty()) {
                return self.decrypt_collection_keys(payload, sync_keys);
            }
        }

        // Empty node: create the default collection keys with create-if-absent.
        let mut enc = [0u8; 32];
        let mut mac = [0u8; 32];
        rand::rngs::OsRng.fill_bytes(&mut enc);
        rand::rngs::OsRng.fill_bytes(&mut mac);
        let plaintext = json!({
            "default": [STANDARD.encode(enc), STANDARD.encode(mac)],
            "collections": {},
        })
        .to_string();
        let envelope = encrypt_bso(plaintext.as_bytes(), sync_keys)?;
        let body = json!({ "payload": envelope }).to_string();
        // 412 means another client won the bootstrap race; re-reading below
        // picks up the winner's keys.
        let _ = self.request_raw(
            "PUT",
            "/storage/crypto/keys",
            Some(body.into_bytes()),
            false,
            true,
            Some("0"),
        )?;

        let reread = self
            .get_single_record("/storage/crypto/keys")?
            .and_then(|r| r.payload)
            .filter(|p| !p.is_empty())
            .ok_or_else(|| SyncError::Crypto("crypto/keys".into()))?;
        self.decrypt_collection_keys(&reread, sync_keys)
    }

    fn decrypt_collection_keys(
        &self,
        payload: &str,
        sync_keys: &KeyBundle,
    ) -> Result<CollectionKeys, SyncError> {
        let plain = decrypt_bso(payload, sync_keys)?;
        let value: Value = serde_json::from_slice(&plain)
            .map_err(|_| SyncError::Crypto("crypto/keys".into()))?;
        let default = value
            .get("default")
            .ok_or_else(|| SyncError::Crypto("collection key".into()))?;
        let default = KeyBundle::from_collection_entry(default)?;
        let mut collections = HashMap::new();
        if let Some(cols) = value.get("collections") {
            let cols = cols
                .as_object()
                .ok_or_else(|| SyncError::Crypto("collection key".into()))?;
            for (name, entry) in cols {
                collections.insert(name.clone(), KeyBundle::from_collection_entry(entry)?);
            }
        }
        Ok(CollectionKeys {
            default,
            collections,
        })
    }

    /// Reads one BSO object at an explicit storage path (e.g. `crypto/keys`,
    /// `meta/global`). 404 is treated as absent.
    fn get_single_record(&self, path: &str) -> Result<Option<BsoRecord>, SyncError> {
        let resp = self.request_raw("GET", path, None, true, false, None)?;
        if resp.status == 404 || resp.body.is_empty() {
            return Ok(None);
        }
        let value: Value = match serde_json::from_slice(&resp.body) {
            Ok(v) => v,
            Err(_) => return Ok(None),
        };
        let Some(id) = value.get("id").and_then(|v| v.as_str()) else {
            return Ok(None);
        };
        let payload = value
            .get("payload")
            .and_then(|v| v.as_str())
            .map(ToString::to_string);
        Ok(Some(BsoRecord {
            id: id.to_string(),
            payload,
        }))
    }

    // -------------------------------------------------------------- meta/global

    /// The plain-JSON `meta/global` payload, or `None` when the record is
    /// absent or has no payload.
    pub fn meta_global_payload(&self) -> Result<Option<String>, SyncError> {
        let resp = self.request_raw("GET", "/storage/meta/global", None, true, false, None)?;
        if resp.status == 404 || resp.body.is_empty() {
            return Ok(None);
        }
        let value: Value = match serde_json::from_slice(&resp.body) {
            Ok(v) => v,
            Err(_) => return Ok(Some(String::new())),
        };
        match value.get("payload") {
            None | Some(Value::Null) => Ok(None),
            Some(Value::String(s)) => Ok(Some(s.clone())),
            Some(_) => Ok(Some(String::new())),
        }
    }

    /// Fails with `unsupported sync version` when `meta/global` blocks writes.
    pub fn ensure_writable(&self) -> Result<(), SyncError> {
        let payload = self.meta_global_payload()?;
        if meta_global_allows_writes(payload.as_deref()) {
            Ok(())
        } else {
            Err(SyncError::UnsupportedVersion(
                "meta/global blocks writing to the spaces collection".into(),
            ))
        }
    }

    // ------------------------------------------------------------- collection

    /// Display read: follows `X-Weave-Next-Offset` up to [`MAX_PAGES`] pages.
    /// Malformed pages are errors; a 404 collection is empty.
    pub fn get_records(&self, collection: &str) -> Result<Vec<BsoRecord>, SyncError> {
        let mut records = Vec::new();
        let mut offset: Option<String> = None;
        for _ in 0..MAX_PAGES {
            let path = page_path(collection, offset.as_deref());
            let resp = self.request_raw("GET", &path, None, true, false, None)?;
            let (page, next) = parse_page(&resp, false)?;
            let page_empty = page.is_empty();
            records.extend(page);
            // Display read stops when the server signals no next offset, the
            // page is empty, or the next offset equals the previous one.
            if page_empty {
                break;
            }
            let Some(next) = next.filter(|n| !n.is_empty()) else {
                break;
            };
            if next == offset.clone().unwrap_or_default() {
                break;
            }
            offset = Some(next);
        }
        Ok(records)
    }

    /// Conflict-safe full read (SPEC §7.2): pages share one `X-Last-Modified`
    /// condition, a mid-read 412 restarts once, and a truncated read is an
    /// [`SyncError::IncompleteRead`].
    pub fn get_collection_consistent(&self, collection: &str) -> Result<CollectionRead, SyncError> {
        let mut restarts = 0u8;
        loop {
            let mut records = Vec::new();
            let mut offset: Option<String> = None;
            let mut last_modified: Option<String> = None;
            let mut precondition_failed = false;
            let mut complete = false;

            for _ in 0..MAX_PAGES {
                let path = page_path(collection, offset.as_deref());
                let condition = if offset.is_some() {
                    Some(last_modified.as_deref().unwrap_or("0"))
                } else {
                    None
                };
                let resp =
                    self.request_raw("GET", &path, None, true, true, condition)?;
                if resp.status == 412 {
                    precondition_failed = true;
                    break;
                }
                if last_modified.is_none() {
                    if resp.status == 404 {
                        last_modified = Some("0".to_string());
                    } else {
                        last_modified = resp
                            .header("x-last-modified")
                            .map(ToString::to_string);
                    }
                }
                let (page, next) = parse_page(&resp, true)?;
                records.extend(page);
                match next.filter(|n| !n.is_empty()) {
                    None => {
                        complete = true;
                        break;
                    }
                    Some(next) => {
                        if Some(next.as_str()) == offset.as_deref() {
                            break;
                        }
                        offset = Some(next);
                    }
                }
            }
            if !precondition_failed {
                if !complete {
                    return Err(SyncError::IncompleteRead(format!(
                        "collection {collection} did not finish pagination within {MAX_PAGES} pages"
                    )));
                }
                return Ok(CollectionRead {
                    records,
                    last_modified: last_modified.unwrap_or_else(|| "0".to_string()),
                });
            }
            if restarts >= 1 {
                return Err(SyncError::Conflict(format!(
                    "collection '{collection}' changed while reading"
                )));
            }
            restarts += 1;
        }
    }

    /// Decrypts one record. With `require_payload`, a missing payload is an
    /// [`SyncError::IncompleteRead`] so a write never plans from a record that
    /// was not fully read (SPEC §7.5 rule 2).
    pub fn decrypt_record(
        &self,
        collection: &str,
        record: &BsoRecord,
        require_payload: bool,
    ) -> Result<Value, SyncError> {
        let payload = record.payload.as_deref().filter(|p| !p.is_empty());
        let Some(payload) = payload else {
            if require_payload {
                return Err(SyncError::IncompleteRead(format!(
                    "record {} has no payload",
                    record.id
                )));
            }
            return Ok(json!({}));
        };
        let key = self.key_for(collection)?;
        let plain = decrypt_bso(payload, &key)?;
        serde_json::from_slice(&plain)
            .map_err(|_| SyncError::Crypto("record payload is not JSON".into()))
    }

    // ------------------------------------------------------------------ writes

    fn encrypt_record_body(&self, collection: &str, cleartext: &Value) -> Result<String, SyncError> {
        let key = self.key_for(collection)?;
        let envelope = encrypt_bso(cleartext.to_string().as_bytes(), &key)?;
        Ok(json!({ "payload": envelope }).to_string())
    }

    /// Unconditional single-record PUT.
    pub fn put_record(&self, collection: &str, id: &str, cleartext: &Value) -> Result<(), SyncError> {
        let body = self.encrypt_record_body(collection, cleartext)?;
        let path = format!("/storage/{collection}/{}", percent_encode_bso_id(id));
        self.request_raw("PUT", &path, Some(body.into_bytes()), false, false, None)?;
        Ok(())
    }

    /// Conditional single-record PUT (SPEC §7.2).
    pub fn put_record_conditional(
        &self,
        collection: &str,
        id: &str,
        cleartext: &Value,
        if_unmodified_since: &str,
    ) -> Result<PutOutcome, SyncError> {
        let body = self.encrypt_record_body(collection, cleartext)?;
        let path = format!("/storage/{collection}/{}", percent_encode_bso_id(id));
        let resp = self.request_raw(
            "PUT",
            &path,
            Some(body.into_bytes()),
            false,
            true,
            Some(if_unmodified_since),
        )?;
        if resp.status == 412 {
            return Ok(PutOutcome::PreconditionFailed {
                last_modified: resp.header("x-last-modified").map(ToString::to_string),
            });
        }
        Ok(PutOutcome::Applied)
    }

    /// Uploads a Weave tombstone: encrypted `{ "id": id, "deleted": true }`.
    pub fn put_tombstone(&self, collection: &str, id: &str) -> Result<(), SyncError> {
        self.put_record(collection, id, &json!({ "id": id, "deleted": true }))
    }

    /// Atomic multi-record POST (SPEC §7.2): `records` is `(id, cleartext)`.
    pub fn post_records(
        &self,
        collection: &str,
        records: &[(String, Value)],
        if_unmodified_since: Option<&str>,
    ) -> Result<PostOutcome, SyncError> {
        let mut array = Vec::with_capacity(records.len());
        let mut requested_ids = Vec::with_capacity(records.len());
        for (id, cleartext) in records {
            if id.is_empty() {
                return Err(SyncError::InvalidInput(
                    "post_records: every record needs an id".into(),
                ));
            }
            let body = self.encrypt_record_body(collection, cleartext)?;
            let envelope: Value = serde_json::from_str(&body)
                .map_err(|e| SyncError::Internal(format!("envelope json: {e}")))?;
            let payload = envelope
                .get("payload")
                .cloned()
                .unwrap_or(Value::Null);
            requested_ids.push(id.clone());
            array.push(json!({ "id": id, "payload": payload }));
        }
        let body = serde_json::to_vec(&Value::Array(array))?;
        let path = format!("/storage/{collection}");
        let resp = self.request_raw(
            "POST",
            &path,
            Some(body),
            false,
            if_unmodified_since.is_some(),
            if_unmodified_since,
        )?;
        if resp.status == 412 {
            return Ok(PostOutcome::PreconditionFailed {
                last_modified: resp.header("x-last-modified").map(ToString::to_string),
            });
        }
        let parsed: Value = serde_json::from_slice(&resp.body).unwrap_or(Value::Null);
        let mut success: Vec<String> = parsed
            .get("success")
            .and_then(|v| v.as_array())
            .map(|arr| {
                arr.iter()
                    .filter_map(|v| v.as_str().map(ToString::to_string))
                    .collect()
            })
            .unwrap_or_default();
        let mut failed: HashMap<String, String> = parsed
            .get("failed")
            .and_then(|v| v.as_object())
            .map(|obj| {
                obj.iter()
                    .map(|(k, v)| {
                        let reason = v
                            .as_str()
                            .map(ToString::to_string)
                            .unwrap_or_else(|| v.to_string());
                        (k.clone(), reason)
                    })
                    .collect()
            })
            .unwrap_or_default();
        // SPEC §7.2: a requested id that is in `failed` or missing from
        // `success` was not written. `missing_ids` tracks the ones the server
        // did not mention in either list.
        let missing_ids: Vec<String> = requested_ids
            .iter()
            .filter(|id| !success.contains(id) && !failed.contains_key(*id))
            .cloned()
            .collect();
        if !failed.is_empty() || !missing_ids.is_empty() {
            // Keep `success` limited to ids we asked for, but preserve order.
            success.retain(|id| requested_ids.contains(id));
            let _ = &mut failed;
            return Ok(PostOutcome::PartialFailure {
                success,
                failed,
                missing_ids,
            });
        }
        Ok(PostOutcome::Applied)
    }

    // ------------------------------------------------------------------ HTTP

    /// Signed request with the shared status handling. `allow_missing` lets a
    /// 404 return to the caller; `allow_precondition` lets a 412 return.
    fn request_raw(
        &self,
        method: &str,
        path: &str,
        body: Option<Vec<u8>>,
        allow_missing: bool,
        allow_precondition: bool,
        if_unmodified_since: Option<&str>,
    ) -> Result<StorageResponse, SyncError> {
        let full_url = format!("{}{}", self.endpoint, path);
        let parsed = Url::parse(&full_url).map_err(|_| SyncError::Network("insecure sync endpoint".into()))?;
        if parsed.scheme() != "https" {
            return Err(SyncError::Network("insecure sync endpoint".into()));
        }
        // Hawk signs the verbatim request-line path and query (SPEC §5).
        let after_scheme = full_url
            .split_once("://")
            .map(|(_, rest)| rest)
            .unwrap_or(full_url.as_str());
        let resource = match after_scheme.find('/') {
            Some(idx) => &after_scheme[idx..],
            None => "/",
        };
        let host = parsed
            .host_str()
            .ok_or_else(|| SyncError::Network("insecure sync endpoint".into()))?;
        let port = parsed.port_or_known_default().unwrap_or(443);

        let mut headers: Vec<(String, String)> = Vec::new();
        headers.push((
            "User-Agent".to_string(),
            concat!("TaraBrowser/", env!("CARGO_PKG_VERSION")).to_string(),
        ));
        headers.push(("Accept".to_string(), "application/json".to_string()));
        if let Some(condition) = if_unmodified_since {
            headers.push(("X-If-Unmodified-Since".to_string(), condition.to_string()));
        }
        let hash = match &body {
            Some(bytes) if !bytes.is_empty() => {
                headers.push(("Content-Type".to_string(), "application/json".to_string()));
                Some(payload_hash(bytes))
            }
            _ => None,
        };
        let auth = authorization(
            method,
            host,
            port,
            resource,
            &self.hawk_id,
            &self.hawk_key,
            hash.as_deref(),
        );
        headers.push(("Authorization".to_string(), auth));

        let response = self.transport.send(StorageRequest {
            method: method.to_string(),
            url: full_url,
            headers,
            body,
        })?;
        let status = response.status;
        if status == 412 && allow_precondition {
            return Ok(response);
        }
        if status == 404 && allow_missing {
            return Ok(response);
        }
        if status == 401 {
            return Err(SyncError::Unauthorized(format!("HTTP 401 {method} {path}")));
        }
        if !(200..300).contains(&status) {
            let detail_text = String::from_utf8_lossy(&response.body);
            let detail_text: String = detail_text.chars().take(400).collect();
            let mut detail = format!("HTTP {status} {method} {path}: {detail_text}");
            for (header_name, label) in [
                ("www-authenticate", "WWW-Authenticate"),
                ("x-timestamp", "X-Timestamp"),
            ] {
                if let Some(value) = response.header(header_name) {
                    detail.push_str(&format!(" | {label}: {value}"));
                }
            }
            return Err(SyncError::Network(detail));
        }
        Ok(response)
    }
}

fn page_path(collection: &str, offset: Option<&str>) -> String {
    let mut path = format!("/storage/{collection}?full=1&limit=2500");
    if let Some(offset) = offset.filter(|o| !o.is_empty()) {
        path.push_str("&offset=");
        path.push_str(&percent_encode_bso_id(offset));
    }
    path
}

/// Parses a collection page. `strict` rejects zero-byte bodies and non-object
/// list elements (`[null]`) for write-planning reads (SPEC §7.6 rule 2).
fn parse_page(
    resp: &StorageResponse,
    strict: bool,
) -> Result<(Vec<BsoRecord>, Option<String>), SyncError> {
    if resp.status == 404 {
        return Ok((Vec::new(), None));
    }
    let next_offset = resp
        .header("x-weave-next-offset")
        .filter(|s| !s.is_empty())
        .map(ToString::to_string);
    if resp.body.is_empty() {
        if strict {
            return Err(SyncError::Network("malformed collection page".into()));
        }
        return Ok((Vec::new(), next_offset));
    }
    let value: Value = serde_json::from_slice(&resp.body)
        .map_err(|_| SyncError::Network("malformed collection page".into()))?;
    let Some(arr) = value.as_array() else {
        return Err(SyncError::Network("malformed collection page".into()));
    };
    let mut records = Vec::with_capacity(arr.len());
    for element in arr {
        let Some(obj) = element.as_object() else {
            if strict {
                return Err(SyncError::Network("malformed collection page".into()));
            }
            continue;
        };
        let id = obj
            .get("id")
            .and_then(|v| v.as_str())
            .unwrap_or("")
            .to_string();
        let payload = obj
            .get("payload")
            .and_then(|v| v.as_str())
            .map(ToString::to_string);
        records.push(BsoRecord { id, payload });
    }
    Ok((records, next_offset))
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::sync::Mutex;

    fn fixture(name: &str) -> Value {
        let path = format!(
            "{}/tests/contract-fixtures/{name}",
            env!("CARGO_MANIFEST_DIR")
        );
        let text = std::fs::read_to_string(&path)
            .unwrap_or_else(|e| panic!("read fixture {path}: {e}"));
        serde_json::from_str(&text).unwrap()
    }

    fn creds(endpoint: &str) -> SyncCredentials {
        SyncCredentials {
            uid: "uid".into(),
            api_endpoint: endpoint.into(),
            hawk_id: "hawk-id".into(),
            hawk_key: "hawk-key".into(),
            duration: 3600,
            obtained_at: 0,
        }
    }

    fn keys() -> CollectionKeys {
        let bundle = KeyBundle::from_kb(&[3u8; 32]).unwrap();
        CollectionKeys {
            default: bundle.clone(),
            collections: HashMap::from([("spaces".to_string(), bundle)]),
        }
    }

    struct MockTransport {
        requests: Mutex<Vec<StorageRequest>>,
        responder: Box<dyn Fn(&StorageRequest, usize) -> Result<StorageResponse, SyncError> + Send + Sync>,
    }

    impl MockTransport {
        fn new<F>(responder: F) -> Arc<Self>
        where
            F: Fn(&StorageRequest, usize) -> Result<StorageResponse, SyncError> + Send + Sync + 'static,
        {
            Arc::new(Self {
                requests: Mutex::new(Vec::new()),
                responder: Box::new(responder),
            })
        }
        fn requests(&self) -> Vec<StorageRequest> {
            self.requests.lock().unwrap().clone()
        }
    }

    impl StorageTransport for MockTransport {
        fn send(&self, request: StorageRequest) -> Result<StorageResponse, SyncError> {
            let idx = {
                let mut reqs = self.requests.lock().unwrap();
                reqs.push(request.clone());
                reqs.len() - 1
            };
            (self.responder)(&request, idx)
        }
    }

    fn resp(status: u16, headers: &[(&str, &str)], body: Value) -> StorageResponse {
        StorageResponse {
            status,
            headers: headers
                .iter()
                .map(|(k, v)| (k.to_ascii_lowercase(), v.to_string()))
                .collect(),
            body: if body.is_null() {
                Vec::new()
            } else {
                body.to_string().into_bytes()
            },
        }
    }

    #[test]
    fn meta_global_write_gate_matches_fixture() {
        let f = fixture("wire-meta-global-write-gate.json");
        for case in f["cases"].as_array().unwrap() {
            let id = case["id"].as_str().unwrap();
            let payload = case["input"]["payload"].as_str();
            let expected = case["expect"]["writesAllowed"].as_bool().unwrap();
            assert_eq!(
                meta_global_allows_writes(payload),
                expected,
                "case {id}"
            );
        }
    }

    #[test]
    fn endpoint_validation_rejects_non_https() {
        assert_eq!(
            validate_sync_endpoint("http://sync.example.com/1.5/1").unwrap_err().to_string(),
            "network error: insecure sync endpoint"
        );
        assert_eq!(
            validate_sync_endpoint("not a url").unwrap_err().to_string(),
            "network error: insecure sync endpoint"
        );
        assert_eq!(
            validate_sync_endpoint("https://sync.example.com/1.5/1/").unwrap(),
            "https://sync.example.com/1.5/1"
        );
    }

    #[test]
    fn get_records_paginates_and_stops_on_stuck_offset() {
        let transport = MockTransport::new(|req, _| {
            if req.url.contains("offset=1700000200") {
                // Stuck: same offset again.
                Ok(resp(
                    200,
                    &[("X-Weave-Next-Offset", "1700000200")],
                    json!([{ "id": "b", "payload": "x" }]),
                ))
            } else {
                Ok(resp(
                    200,
                    &[("X-Weave-Next-Offset", "1700000200")],
                    json!([{ "id": "a", "payload": "y" }]),
                ))
            }
        });
        let client = StorageClient::with_keys(&creds("https://sync.test/1.5/1"), keys(), transport.clone()).unwrap();
        let records = client.get_records("spaces").unwrap();
        // Both pages are returned; the guard only stops the third request
        // when the server echoes the offset it was just given.
        assert_eq!(records.len(), 2);
        assert_eq!(records[0].id, "a");
        assert_eq!(records[1].id, "b");
        let reqs = transport.requests();
        assert_eq!(reqs.len(), 2);
        assert_eq!(reqs[0].url, "https://sync.test/1.5/1/storage/spaces?full=1&limit=2500");
        assert!(reqs[1].url.ends_with("&offset=1700000200"));
        assert!(reqs[0].headers.iter().any(|(k, v)| k == "Authorization" && v.starts_with("Hawk id=\"hawk-id\", ts=\"")));
        // First page GET has no payload hash.
        assert!(reqs[0]
            .headers
            .iter()
            .all(|(k, _)| k != "X-If-Unmodified-Since"));
    }

    #[test]
    fn get_records_404_is_empty_and_malformed_page_is_error() {
        let transport = MockTransport::new(|req, _| {
            if req.url.contains("missing") {
                Ok(resp(404, &[], Value::Null))
            } else if req.url.contains("bad") {
                Ok(resp(200, &[], json!({"not": "array"})))
            } else if req.url.contains("nulls") {
                Ok(resp(200, &[], json!([null, {"id": "ok", "payload": "p"}])))
            } else {
                Ok(resp(200, &[], Value::Null))
            }
        });
        let client = StorageClient::with_keys(&creds("https://sync.test"), keys(), transport).unwrap();
        assert!(client.get_records("missing").unwrap().is_empty());
        assert_eq!(
            client.get_records("bad").unwrap_err().to_string(),
            "network error: malformed collection page"
        );
        // Lenient display read drops non-object list elements.
        assert_eq!(client.get_records("nulls").unwrap().len(), 1);
        // Zero-byte 200 is an empty page for a display read.
        assert!(client.get_records("empty").unwrap().is_empty());
    }

    #[test]
    fn consistent_read_conditions_every_following_page() {
        let transport = MockTransport::new(|req, _| {
            if req.url.contains("offset=next") {
                assert!(req
                    .headers
                    .iter()
                    .any(|(k, v)| k == "X-If-Unmodified-Since" && v == "1700000100.00"));
                Ok(resp(
                    200,
                    &[("X-Last-Modified", "1700000100.00")],
                    json!([{ "id": "b", "payload": "p2" }]),
                ))
            } else {
                Ok(resp(
                    200,
                    &[
                        ("X-Last-Modified", "1700000100.00"),
                        ("X-Weave-Next-Offset", "next"),
                    ],
                    json!([{ "id": "a", "payload": "p1" }]),
                ))
            }
        });
        let client = StorageClient::with_keys(&creds("https://sync.test"), keys(), transport).unwrap();
        let read = client.get_collection_consistent("spaces").unwrap();
        assert_eq!(read.records.len(), 2);
        assert_eq!(read.last_modified, "1700000100.00");
    }

    #[test]
    fn consistent_read_restarts_once_on_412_then_conflicts() {
        let transport = MockTransport::new(|req, _| {
            if req.url.contains("offset=next") {
                // Server says collection changed mid-read.
                Ok(resp(412, &[("X-Last-Modified", "1700000200.00")], Value::Null))
            } else if req.method == "GET" {
                Ok(resp(
                    200,
                    &[("X-Last-Modified", "1700000100.00"), ("X-Weave-Next-Offset", "next")],
                    json!([]),
                ))
            } else {
                Ok(resp(500, &[], Value::Null))
            }
        });
        let client = StorageClient::with_keys(&creds("https://sync.test"), keys(), transport).unwrap();
        assert!(matches!(
            client.get_collection_consistent("spaces").unwrap_err(),
            SyncError::Conflict(_)
        ));
    }

    #[test]
    fn consistent_read_stuck_offset_is_incomplete() {
        let transport = MockTransport::new(|req, _| {
            Ok(resp(
                200,
                &[("X-Weave-Next-Offset", "same"), ("X-Last-Modified", "1")],
                if req.url.contains("offset=same") {
                    json!([])
                } else {
                    json!([{ "id": "a", "payload": "p" }])
                },
            ))
        });
        let client = StorageClient::with_keys(&creds("https://sync.test"), keys(), transport).unwrap();
        assert!(matches!(
            client.get_collection_consistent("spaces").unwrap_err(),
            SyncError::IncompleteRead(_)
        ));
    }

    #[test]
    fn consistent_read_does_not_stop_on_empty_page_with_next_offset() {
        // SPEC §7.5 rule 2: an empty page advertising a next offset is not the
        // end; page 2 has the record and terminates.
        let transport = MockTransport::new(|req, _| {
            if req.url.contains("offset=p2") {
                Ok(resp(
                    200,
                    &[("X-Last-Modified", "10.00")],
                    json!([{ "id": "a", "payload": "p" }]),
                ))
            } else {
                Ok(resp(
                    200,
                    &[("X-Last-Modified", "10.00"), ("X-Weave-Next-Offset", "p2")],
                    json!([]),
                ))
            }
        });
        let client = StorageClient::with_keys(&creds("https://sync.test"), keys(), transport).unwrap();
        let read = client.get_collection_consistent("spaces").unwrap();
        assert_eq!(read.records.len(), 1);
        assert_eq!(read.last_modified, "10.00");
    }

    #[test]
    fn put_record_encodes_id_encrypts_payload_and_sets_condition() {
        let transport = MockTransport::new(|_req, _| {
            Ok(resp(
                200,
                &[("X-Last-Modified", "1700000200.00")],
                Value::Null,
            ))
        });
        let client = StorageClient::with_keys(&creds("https://sync.test/1.5/1"), keys(), transport.clone()).unwrap();
        let out = client
            .put_record_conditional(
                "spaces",
                "{abc}",
                &json!({"id": "{abc}", "kind": "tab", "data": {"url": "https://a"}}),
                "1700000100.00",
            )
            .unwrap();
        assert_eq!(out, PutOutcome::Applied);
        let reqs = transport.requests();
        assert_eq!(reqs.len(), 1);
        assert_eq!(reqs[0].method, "PUT");
        assert_eq!(
            reqs[0].url,
            "https://sync.test/1.5/1/storage/spaces/%7Babc%7D"
        );
        assert!(reqs[0]
            .headers
            .iter()
            .any(|(k, v)| k == "X-If-Unmodified-Since" && v == "1700000100.00"));
        // Body decrypts back to the cleartext with the spaces key.
        let body: Value = serde_json::from_slice(reqs[0].body.as_ref().unwrap()).unwrap();
        let envelope = body["payload"].as_str().unwrap();
        let key = client.key_for("spaces").unwrap();
        let plain = decrypt_bso(envelope, &key).unwrap();
        let cleartext: Value = serde_json::from_slice(&plain).unwrap();
        assert_eq!(cleartext["kind"], "tab");
        // Authorization carries a payload hash because a body was sent.
        let auth = reqs[0]
            .headers
            .iter()
            .find(|(k, _)| k == "Authorization")
            .unwrap()
            .1
            .clone();
        assert!(auth.contains(", hash=\""));
    }

    #[test]
    fn conditional_put_412_reports_last_modified() {
        let transport = MockTransport::new(|_, _| {
            Ok(resp(412, &[("X-Last-Modified", "1700000100.12")], Value::Null))
        });
        let client = StorageClient::with_keys(&creds("https://sync.test"), keys(), transport).unwrap();
        let out = client
            .put_record_conditional("spaces", "abc", &json!({"id": "abc"}), "1700000000.00")
            .unwrap();
        assert_eq!(
            out,
            PutOutcome::PreconditionFailed {
                last_modified: Some("1700000100.12".into())
            }
        );
    }

    #[test]
    fn post_records_reports_success_failed_and_missing() {
        let transport = MockTransport::new(|_, _| {
            Ok(resp(
                200,
                &[],
                json!({"modified": 1700000200.0, "success": ["tab-1"], "failed": {"space-1": "conflict"}}),
            ))
        });
        let client = StorageClient::with_keys(&creds("https://sync.test"), keys(), transport.clone()).unwrap();
        let records = vec![
            ("tab-1".to_string(), json!({"id": "tab-1"})),
            ("space-1".to_string(), json!({"id": "space-1"})),
            ("tab-2".to_string(), json!({"id": "tab-2"})),
        ];
        let out = client
            .post_records("spaces", &records, Some("1700000000.00"))
            .unwrap();
        match out {
            PostOutcome::PartialFailure {
                success,
                failed,
                missing_ids,
            } => {
                assert_eq!(success, vec!["tab-1".to_string()]);
                assert_eq!(failed.get("space-1").map(String::as_str), Some("conflict"));
                assert_eq!(missing_ids, vec!["tab-2".to_string()]);
            }
            other => panic!("expected partial failure, got {other:?}"),
        }
        let reqs = transport.requests();
        assert_eq!(reqs[0].method, "POST");
        assert!(reqs[0].url.ends_with("/storage/spaces"));
        let body: Value = serde_json::from_slice(reqs[0].body.as_ref().unwrap()).unwrap();
        assert_eq!(body.as_array().unwrap().len(), 3);
        assert_eq!(body[0]["id"], "tab-1");
        assert!(body[0]["payload"].as_str().unwrap().contains("ciphertext"));
    }

    #[test]
    fn post_records_412_is_precondition_failed() {
        let transport = MockTransport::new(|_, _| {
            Ok(resp(412, &[("X-Last-Modified", "1700000500.00")], Value::Null))
        });
        let client = StorageClient::with_keys(&creds("https://sync.test"), keys(), transport).unwrap();
        let out = client
            .post_records(
                "spaces",
                &[("a".into(), json!({"id": "a"}))],
                Some("0"),
            )
            .unwrap();
        assert_eq!(
            out,
            PostOutcome::PreconditionFailed {
                last_modified: Some("1700000500.00".into())
            }
        );
    }

    #[test]
    fn bootstrap_crypto_keys_creates_and_reads_back() {
        let sync_bundle = KeyBundle::from_kb(&[5u8; 32]).unwrap();
        let state = Arc::new(Mutex::new(Option::<String>::None));
        let state_for_resp = state.clone();
        let sync_bundle_for_resp = sync_bundle.clone();

        let transport = MockTransport::new(move |req, _| {
            if req.method == "GET" {
                let payload = state_for_resp.lock().unwrap().clone();
                let body = match payload {
                    Some(p) => json!({"id": "crypto/keys", "payload": p}),
                    None => json!({}),
                };
                return Ok(resp(200, &[], body));
            }
            assert_eq!(req.method, "PUT");
            assert_eq!(req.url, "https://sync.test/storage/crypto/keys");
            assert!(req
                .headers
                .iter()
                .any(|(k, v)| k == "X-If-Unmodified-Since" && v == "0"));
            let body: Value = serde_json::from_slice(req.body.as_ref().unwrap()).unwrap();
            let envelope = body["payload"].as_str().unwrap();
            // The bootstrap payload decrypts with the sync key bundle.
            let plain = decrypt_bso(envelope, &sync_bundle_for_resp).unwrap();
            let keys_json: Value = serde_json::from_slice(&plain).unwrap();
            assert_eq!(keys_json["default"].as_array().unwrap().len(), 2);
            *state_for_resp.lock().unwrap() = Some(envelope.to_string());
            Ok(resp(200, &[("X-Last-Modified", "1.00")], Value::Null))
        });

        let client = StorageClient::open(
            &creds("https://sync.test"),
            &sync_bundle,
            transport.clone(),
        )
        .unwrap();
        let keys = transport.requests();
        assert_eq!(keys.len(), 3); // GET missing → PUT → GET payload
        // Default key bundle matches what was encrypted.
        let envelope = state.lock().unwrap().clone().unwrap();
        let plain = decrypt_bso(&envelope, &sync_bundle).unwrap();
        let keys_json: Value = serde_json::from_slice(&plain).unwrap();
        let expected_enc = keys_json["default"][0].as_str().unwrap();
        assert_eq!(
            STANDARD.encode(client.default_key().unwrap().enc_key),
            expected_enc
        );
    }

    #[test]
    fn collection_key_record_validation_and_per_collection_keys() {
        let sync_bundle = KeyBundle::from_kb(&[6u8; 32]).unwrap();
        let ports = [1u8, 2u8];
        let mut enc = [0u8; 32];
        enc[0] = ports[0];
        let mut mac = [0u8; 32];
        mac[0] = ports[1];
        let spaces_enc = [9u8; 32];
        let spaces_mac = [8u8; 32];
        let plain = json!({
            "default": [STANDARD.encode(enc), STANDARD.encode(mac)],
            "collections": {
                "spaces": [STANDARD.encode(spaces_enc), STANDARD.encode(spaces_mac)],
            },
        })
        .to_string();
        let envelope = encrypt_bso(plain.as_bytes(), &sync_bundle).unwrap();
        let envelope_for_resp = envelope.clone();
        let transport = MockTransport::new(move |_, _| {
            Ok(resp(
                200,
                &[("X-Last-Modified", "1.00")],
                json!({"id": "crypto/keys", "payload": envelope_for_resp}),
            ))
        });
        let client = StorageClient::open(&creds("https://sync.test"), &sync_bundle, transport).unwrap();
        assert_eq!(client.key_for("spaces").unwrap().enc_key, spaces_enc);
        assert_eq!(client.key_for("tabs").unwrap().enc_key, enc);

        // Malformed bundle entry → crypto error "collection key".
        let bad_plain = json!({"default": ["abc", "def"]}).to_string();
        let bad_envelope = encrypt_bso(bad_plain.as_bytes(), &sync_bundle).unwrap();
        let bad_transport = MockTransport::new(move |_, _| {
            Ok(resp(
                200,
                &[],
                json!({"id": "crypto/keys", "payload": bad_envelope}),
            ))
        });
        let err = StorageClient::open(&creds("https://sync.test"), &sync_bundle, bad_transport)
            .err()
            .unwrap();
        assert_eq!(err.to_string(), "crypto error: collection key");
    }

    #[test]
    fn meta_global_reads_payload_and_gate() {
        let transport = MockTransport::new(|req, _| {
            assert_eq!(req.url, "https://sync.test/storage/meta/global");
            Ok(resp(
                200,
                &[],
                json!({"id": "meta", "payload": "{\"storageVersion\":5,\"engines\":{\"spaces\":{\"version\":4}}}"}),
            ))
        });
        let client = StorageClient::with_keys(&creds("https://sync.test"), keys(), transport).unwrap();
        assert_eq!(
            client.meta_global_payload().unwrap().as_deref(),
            Some("{\"storageVersion\":5,\"engines\":{\"spaces\":{\"version\":4}}}")
        );
        assert!(matches!(
            client.ensure_writable().unwrap_err(),
            SyncError::UnsupportedVersion(_)
        ));
    }

    #[test]
    fn storage_401_is_unauthorized_and_500_lists_hawk_headers() {
        let transport = MockTransport::new(|req, _| {
            if req.url.contains("unauth") {
                Ok(resp(401, &[], Value::Null))
            } else {
                Ok(resp(
                    500,
                    &[
                        ("WWW-Authenticate", "Hawk ts=\"1700000050.00\", ttl=\"60\", nonce=\"dGVzdG5vbmNl\""),
                        ("X-Timestamp", "1700000050.00"),
                    ],
                    Value::Null,
                ))
            }
        });
        let client = StorageClient::with_keys(&creds("https://sync.test"), keys(), transport).unwrap();
        assert!(matches!(
            client.get_records("unauth").unwrap_err(),
            SyncError::Unauthorized(_)
        ));
        let err = client.get_records("boom").unwrap_err().to_string();
        assert!(err.contains("HTTP 500"));
        assert!(err.contains("WWW-Authenticate"));
        assert!(err.contains("X-Timestamp: 1700000050.00"));
    }

    #[test]
    fn decrypt_record_requires_payload_for_writes_and_uses_collection_key() {
        let transport = MockTransport::new(|_, _| Ok(resp(200, &[], Value::Null)));
        let client = StorageClient::with_keys(&creds("https://sync.test"), keys(), transport).unwrap();
        let empty = BsoRecord {
            id: "x".into(),
            payload: None,
        };
        // Display read tolerates a missing payload as an empty object.
        assert_eq!(client.decrypt_record("spaces", &empty, false).unwrap(), json!({}));
        assert!(matches!(
            client.decrypt_record("spaces", &empty, true).unwrap_err(),
            SyncError::IncompleteRead(_)
        ));

        let key = client.key_for("spaces").unwrap();
        let envelope = encrypt_bso(br#"{"id":"x","kind":"space"}"#, &key).unwrap();
        let rec = BsoRecord {
            id: "x".into(),
            payload: Some(envelope),
        };
        let plain = client.decrypt_record("spaces", &rec, true).unwrap();
        assert_eq!(plain["kind"], "space");
    }
}
