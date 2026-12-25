//! Mozilla Account (FxA) authentication and Firefox Sync engine.
//!
//! * [`crypto`] — PICL key derivation, BSO AES-256-CBC/HMAC-SHA256 envelopes
//!   and the FxA OAuth scoped-keys JWE (ECDH-ES + A256GCM) decryption.
//! * [`hawk`] — Hawk request signing (SPEC §5) and BSO id encoding (§6).
//! * [`auth`] — FxA OAuth authorization-code + PKCE login flow, token server
//!   credentials and error-body mapping (§7.1).
//! * [`client`] — Firefox Sync storage client (`spaces`, `prefs`, `meta/global`,
//!   `crypto/keys`, `tabs`) with conditional reads/writes (§7.2–§7.5).
//! * [`zen_mapper`] — pulls Zen Spaces, Essentials and pinned tabs into SQLite,
//!   pushes new pinned tabs into the matching Space, and syncs regular mobile
//!   tabs through the standard Firefox `tabs` collection.

pub mod auth;
pub mod bookmarks;
pub mod client;
pub mod crypto;
pub mod hawk;
pub mod zen_mapper;

use std::sync::PoisonError;

use crate::error::TaraError;

/// Internal error type used by every sync module. It maps onto the public
/// [`TaraError`] at the UniFFI boundary.
#[derive(Debug, thiserror::Error)]
pub enum SyncError {
    #[error("crypto error: {0}")]
    Crypto(String),
    #[error("network error: {0}")]
    Network(String),
    #[error("auth error: {0}")]
    Auth(String),
    #[error("two-step authentication required")]
    TotpRequired,
    #[error("session expired: {0}")]
    SessionInvalid(String),
    #[error("unauthorized: {0}")]
    Unauthorized(String),
    #[error("conflict: {0}")]
    Conflict(String),
    #[error("target missing: {0}")]
    TargetMissing(String),
    #[error("incomplete read: {0}")]
    IncompleteRead(String),
    #[error("unsupported sync version: {0}")]
    UnsupportedVersion(String),
    #[error("not found: {0}")]
    NotFound(String),
    #[error("not signed in")]
    NotSignedIn,
    #[error("invalid input: {0}")]
    InvalidInput(String),
    #[error("database error: {0}")]
    Database(String),
    #[error("internal error: {0}")]
    Internal(String),
}

impl From<SyncError> for TaraError {
    fn from(err: SyncError) -> Self {
        match err {
            SyncError::Crypto(msg) => TaraError::Crypto(msg),
            SyncError::Network(msg) | SyncError::Conflict(msg) => TaraError::Network(msg),
            SyncError::Auth(msg) | SyncError::Unauthorized(msg) => TaraError::Auth(msg),
            SyncError::SessionInvalid(msg) => TaraError::SessionInvalid(msg),
            SyncError::TotpRequired => TaraError::TotpRequired,
            SyncError::UnsupportedVersion(msg) | SyncError::InvalidInput(msg) => {
                TaraError::InvalidInput(msg)
            }
            SyncError::NotSignedIn => TaraError::InvalidInput("not signed in".into()),
            SyncError::TargetMissing(msg) | SyncError::NotFound(msg) => TaraError::NotFound(msg),
            SyncError::IncompleteRead(msg) => TaraError::Internal(msg),
            SyncError::Database(msg) => TaraError::Database(msg),
            SyncError::Internal(msg) => TaraError::Internal(msg),
        }
    }
}

impl From<TaraError> for SyncError {
    fn from(err: TaraError) -> Self {
        match err {
            TaraError::Auth(msg) => SyncError::Auth(msg),
            TaraError::SessionInvalid(msg) => SyncError::SessionInvalid(msg),
            TaraError::TotpRequired => SyncError::TotpRequired,
            TaraError::Database(msg) => SyncError::Database(msg),
            TaraError::NotFound(msg) => SyncError::NotFound(msg),
            TaraError::InvalidInput(msg) => SyncError::InvalidInput(msg),
            TaraError::Network(msg) => SyncError::Network(msg),
            TaraError::Crypto(msg) => SyncError::Crypto(msg),
            TaraError::Internal(msg) => SyncError::Internal(msg),
        }
    }
}

impl From<rusqlite::Error> for SyncError {
    fn from(err: rusqlite::Error) -> Self {
        SyncError::Database(err.to_string())
    }
}

impl From<serde_json::Error> for SyncError {
    fn from(err: serde_json::Error) -> Self {
        SyncError::Internal(format!("json error: {err}"))
    }
}

impl<T> From<PoisonError<T>> for SyncError {
    fn from(_: PoisonError<T>) -> Self {
        SyncError::Internal("lock poisoned".into())
    }
}

impl From<reqwest::Error> for SyncError {
    fn from(err: reqwest::Error) -> Self {
        SyncError::Network(err.to_string())
    }
}

/// Current Unix time in seconds.
pub(crate) fn now_unix() -> i64 {
    std::time::SystemTime::now()
        .duration_since(std::time::UNIX_EPOCH)
        .map(|d| d.as_secs() as i64)
        .unwrap_or(0)
}

/// HTTP client used for auth, token server and storage requests.
///
/// Redirects are never followed (SPEC §7): a redirect could leak Hawk
/// credentials or downgrade transport.
pub(crate) fn http_client() -> Result<reqwest::blocking::Client, SyncError> {
    reqwest::blocking::Client::builder()
        .redirect(reqwest::redirect::Policy::none())
        .timeout(std::time::Duration::from_secs(30))
        .connect_timeout(std::time::Duration::from_secs(15))
        .user_agent(concat!("TaraBrowser/", env!("CARGO_PKG_VERSION")))
        .build()
        .map_err(|e| SyncError::Network(e.to_string()))
}
