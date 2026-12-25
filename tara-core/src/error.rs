use std::sync::PoisonError;

/// Error type crossing the UniFFI boundary. Every variant carries a plain
/// `String` so the generated Kotlin is a simple sealed exception hierarchy.
#[derive(Debug, thiserror::Error, uniffi::Error)]
pub enum TaraError {
    #[error("database error: {0}")]
    Database(String),
    #[error("not found: {0}")]
    NotFound(String),
    #[error("invalid input: {0}")]
    InvalidInput(String),
    #[error("network error: {0}")]
    Network(String),
    #[error("crypto error: {0}")]
    Crypto(String),
    #[error("internal error: {0}")]
    Internal(String),
}

impl From<rusqlite::Error> for TaraError {
    fn from(err: rusqlite::Error) -> Self {
        TaraError::Database(err.to_string())
    }
}

impl From<serde_json::Error> for TaraError {
    fn from(err: serde_json::Error) -> Self {
        TaraError::Database(format!("json error: {err}"))
    }
}

impl<T> From<PoisonError<T>> for TaraError {
    fn from(_: PoisonError<T>) -> Self {
        TaraError::Internal("database lock poisoned".to_string())
    }
}
