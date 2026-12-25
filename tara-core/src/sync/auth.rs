//! Mozilla Account (FxA) authentication.
//!
//! Implements the OAuth 2.0 authorization-code flow with PKCE and FxA scoped
//! keys:
//!
//! 1. [`begin_login`] creates a pending flow (state, PKCE verifier, ephemeral
//!    P-256 key for `keys_jwk`), persists it, and returns the authorization
//!    URL for Kotlin to load in the sign-in `WebView`.
//! 2. The WebView intercepts the redirect to
//!    `https://accounts.firefox.com/oauth/success/<client_id>?code=…&state=…`
//!    and passes the URL to [`complete_login`], which exchanges the code at
//!    the FxA token endpoint, decrypts `keys_jwe` to obtain the Sync master
//!    key `kSync` (`kB`), and stores the refresh token, access token and
//!    profile email.
//! 3. [`token_server_credentials`] exchanges the OAuth access token at
//!    Mozilla's Sync token server for Hawk storage credentials, validating
//!    that the returned `api_endpoint` is HTTPS.
//! 4. [`map_fxa_error`] maps FxA error bodies per SPEC §7.1 (`errno` 103 →
//!    `totpRequired`, 401 + `errno` 110 on a session-signed request →
//!    session invalid).

use base64::engine::general_purpose::URL_SAFE_NO_PAD;
use base64::Engine;
use rand::RngCore;
use serde::{Deserialize, Serialize};
use sha2::{Digest, Sha256};
use url::Url;

use crate::db::{
    Database, STATE_ACCESS_TOKEN, STATE_ACCESS_TOKEN_EXPIRES_AT, STATE_ACCOUNT_EMAIL, STATE_KB_HEX,
    STATE_KSYNC_HEX, STATE_LAST_ERROR, STATE_OAUTH_PENDING, STATE_REFRESH_TOKEN,
    STATE_SCOPED_KEY_KID, STATE_SESSION_TOKEN, STATE_SYNC_CREDENTIALS, STATE_TABS_CLIENT_ID,
    STATE_UID,
};
use crate::models::SyncStatus;

use super::crypto::{
    client_state_b64url, decrypt_scoped_key, hkdf_sha256, namespaced_hkdf, KeyBundle,
    ScopedKeysFlow,
};
use super::{http_client, now_unix, SyncError};

/// FxA OAuth client used by Tara. This is the Mozilla example/CLI public
/// client which is registered for the `https://accounts.firefox.com/oauth/success/…`
/// redirect and allows the `oldsync` + `profile` scopes.
pub const FXA_OAUTH_CLIENT_ID: &str = "3c49430b43dfba77";
pub const FXA_OAUTH_REDIRECT_URI: &str =
    "https://accounts.firefox.com/oauth/success/3c49430b43dfba77";
pub const FXA_OAUTH_AUTHORIZATION_URL: &str = "https://accounts.firefox.com/authorization";
pub const FXA_OAUTH_TOKEN_URL: &str = "https://oauth.accounts.firefox.com/v1/token";
pub const FXA_USERINFO_URL: &str = "https://profile.accounts.firefox.com/v1/profile";
pub const FXA_SCOPE_OLDSYNC: &str = "https://identity.mozilla.com/apps/oldsync";
pub const FXA_SCOPE_PROFILE: &str = "profile";
pub const FXA_OAUTH_SCOPE: &str = "https://identity.mozilla.com/apps/oldsync profile";
pub const TOKEN_SERVER_URL: &str = "https://token.services.mozilla.com/1.0/sync/1.5";

/// Pending OAuth flow persisted between [`begin_login`] and [`complete_login`].
#[derive(Debug, Serialize, Deserialize)]
struct PendingOAuth {
    state: String,
    code_verifier: String,
    /// Unpadded base64url of the ephemeral P-256 private scalar.
    private_key_b64: String,
}

/// Token-server credentials used by the Sync storage client.
#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
pub struct SyncCredentials {
    pub uid: String,
    pub api_endpoint: String,
    pub hawk_id: String,
    pub hawk_key: String,
    pub duration: i64,
    /// Unix seconds when these credentials were obtained.
    pub obtained_at: i64,
}

/// FxA error kind per SPEC §7.1.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum FxaErrorKind {
    TotpRequired,
    Auth,
}

impl FxaErrorKind {
    /// Canonical fixture string (`totpRequired` / `auth`).
    pub fn as_str(&self) -> &'static str {
        match self {
            FxaErrorKind::TotpRequired => "totpRequired",
            FxaErrorKind::Auth => "auth",
        }
    }
}

/// Result of mapping an FxA HTTP error response.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct MappedFxaError {
    pub kind: FxaErrorKind,
    pub message: String,
    pub session_invalid: bool,
}

impl From<MappedFxaError> for SyncError {
    fn from(mapped: MappedFxaError) -> Self {
        match mapped.kind {
            FxaErrorKind::TotpRequired => SyncError::TotpRequired,
            FxaErrorKind::Auth if mapped.session_invalid => {
                SyncError::SessionInvalid(mapped.message)
            }
            FxaErrorKind::Auth => SyncError::Auth(mapped.message),
        }
    }
}

/// Maps an FxA HTTP >= 400 response body to the contract error kind.
///
/// * `errno` 103 → `totpRequired`.
/// * Any other errno → plain `auth` carrying `message`, then `error`, then
///   `HTTP <status>`.
/// * HTTP 401 with `errno` 110 → `sessionInvalid` (only meaningful when the
///   request was signed with the stored session token; see
///   [`map_fxa_error_signed`]).
/// * Statuses below 400 → `None`.
pub fn map_fxa_error(http_status: u16, body: Option<&serde_json::Value>) -> Option<MappedFxaError> {
    if http_status < 400 {
        return None;
    }
    let errno = body
        .and_then(|b| b.get("errno"))
        .and_then(|v| v.as_i64());
    let fallback = format!("HTTP {http_status}");
    let body_message = body
        .and_then(|b| {
            b.get("message")
                .and_then(|v| v.as_str())
                .filter(|s| !s.is_empty())
                .or_else(|| b.get("error").and_then(|v| v.as_str()).filter(|s| !s.is_empty()))
        })
        .unwrap_or(fallback.as_str())
        .to_string();

    if errno == Some(103) {
        return Some(MappedFxaError {
            kind: FxaErrorKind::TotpRequired,
            message: body_message,
            session_invalid: false,
        });
    }
    Some(MappedFxaError {
        kind: FxaErrorKind::Auth,
        message: body_message,
        session_invalid: http_status == 401 && errno == Some(110),
    })
}

/// Like [`map_fxa_error`], but only marks `session_invalid` for HTTP 401
/// `errno` 110 when the failed request was signed with the stored session
/// token (SPEC §7.1). OAuth-token requests are not session-signed.
pub fn map_fxa_error_signed(
    http_status: u16,
    body: Option<&serde_json::Value>,
    session_signed: bool,
) -> Option<MappedFxaError> {
    let mut mapped = map_fxa_error(http_status, body)?;
    if !session_signed {
        mapped.session_invalid = false;
    }
    Some(mapped)
}

fn random_b64url(bytes: usize) -> String {
    let mut buf = vec![0u8; bytes];
    rand::rngs::OsRng.fill_bytes(&mut buf);
    URL_SAFE_NO_PAD.encode(buf)
}

fn pkce_challenge(verifier: &str) -> String {
    URL_SAFE_NO_PAD.encode(Sha256::digest(verifier.as_bytes()))
}

/// Parses the OAuth redirect URL and returns `(code, state)`.
///
/// Also recognises an FxA `error` parameter and surfaces it as an auth error.
pub fn parse_oauth_redirect(redirect_url: &str) -> Result<(String, String), SyncError> {
    let url = Url::parse(redirect_url)
        .map_err(|_| SyncError::InvalidInput("invalid OAuth redirect URL".into()))?;
    let mut code = None;
    let mut state = None;
    let mut error = None;
    let mut error_description = None;
    for (key, value) in url.query_pairs() {
        match key.as_ref() {
            "code" => code = Some(value.into_owned()),
            "state" => state = Some(value.into_owned()),
            "error" => error = Some(value.into_owned()),
            "error_description" => error_description = Some(value.into_owned()),
            _ => {}
        }
    }
    if let Some(err) = error {
        let detail = error_description.unwrap_or(err);
        return Err(SyncError::Auth(detail));
    }
    match (code, state) {
        (Some(c), Some(s)) if !c.is_empty() && !s.is_empty() => Ok((c, s)),
        _ => Err(SyncError::InvalidInput(
            "OAuth redirect is missing code or state".into(),
        )),
    }
}

/// Starts a new OAuth login flow, persists the pending state and returns the
/// authorization URL for Kotlin's WebView.
pub fn begin_login(db: &Database) -> Result<String, SyncError> {
    let state = random_b64url(16);
    let code_verifier = random_b64url(32);
    let challenge = pkce_challenge(&code_verifier);
    let flow = ScopedKeysFlow::generate()?;
    let pending = PendingOAuth {
        state: state.clone(),
        code_verifier,
        private_key_b64: URL_SAFE_NO_PAD.encode(flow.secret_bytes()),
    };
    db.set_state(STATE_OAUTH_PENDING, &serde_json::to_string(&pending)?)?;

    let mut url = Url::parse(FXA_OAUTH_AUTHORIZATION_URL)
        .map_err(|e| SyncError::Internal(e.to_string()))?;
    url.query_pairs_mut()
        .append_pair("client_id", FXA_OAUTH_CLIENT_ID)
        .append_pair("scope", FXA_OAUTH_SCOPE)
        .append_pair("response_type", "code")
        .append_pair("redirect_uri", FXA_OAUTH_REDIRECT_URI)
        .append_pair("state", &state)
        .append_pair("code_challenge_method", "S256")
        .append_pair("code_challenge", &challenge)
        .append_pair("access_type", "offline")
        .append_pair("keys_jwk", &flow.public_jwk_b64url())
        .append_pair("service", "sync");
    Ok(url.to_string())
}

#[derive(Debug, Deserialize)]
struct OAuthTokenResponse {
    access_token: String,
    #[serde(default)]
    refresh_token: Option<String>,
    #[serde(default)]
    keys_jwe: Option<String>,
    #[serde(default)]
    expires_in: Option<i64>,
}

fn post_token_request(body: &serde_json::Value) -> Result<OAuthTokenResponse, SyncError> {
    let client = http_client()?;
    let resp = client.post(FXA_OAUTH_TOKEN_URL).json(body).send()?;
    let status = resp.status().as_u16();
    let text = resp.text()?;
    let parsed: Option<serde_json::Value> = serde_json::from_str(&text).ok();
    if status >= 400 {
        if let Some(mapped) = map_fxa_error(status, parsed.as_ref()) {
            return Err(mapped.into());
        }
        return Err(SyncError::Auth(format!("OAuth token request failed: HTTP {status}")));
    }
    let parsed = parsed.ok_or_else(|| SyncError::Internal("OAuth token response was not JSON".into()))?;
    let token: OAuthTokenResponse = serde_json::from_value(parsed)
        .map_err(|e| SyncError::Internal(format!("malformed OAuth token response: {e}")))?;
    if token.access_token.is_empty() {
        return Err(SyncError::Auth("OAuth response without access_token".into()));
    }
    Ok(token)
}

#[derive(Debug, Deserialize)]
struct ProfileResponse {
    #[serde(default)]
    email: Option<String>,
    #[serde(default)]
    uid: Option<String>,
}

/// Completes the OAuth flow from the redirect URL intercepted by Kotlin.
///
/// Exchanges the authorization code, decrypts `keys_jwe` for `kSync`, persists
/// the session and returns the new [`SyncStatus`].
pub fn complete_login(db: &Database, redirect_url: &str) -> Result<SyncStatus, SyncError> {
    let (code, state) = parse_oauth_redirect(redirect_url)?;
    let pending_raw = db
        .get_state(STATE_OAUTH_PENDING)?
        .ok_or_else(|| SyncError::InvalidInput("no OAuth login in progress".into()))?;
    let pending: PendingOAuth = serde_json::from_str(&pending_raw)?;
    if pending.state != state {
        return Err(SyncError::InvalidInput("OAuth state mismatch".into()));
    }
    let private_bytes = URL_SAFE_NO_PAD
        .decode(&pending.private_key_b64)
        .map_err(|_| SyncError::Crypto("invalid pending login key".into()))?;
    let flow = ScopedKeysFlow::from_secret_bytes(&private_bytes)?;

    let body = serde_json::json!({
        "grant_type": "authorization_code",
        "client_id": FXA_OAUTH_CLIENT_ID,
        "code": code,
        "code_verifier": pending.code_verifier,
    });
    let token = post_token_request(&body)?;
    let keys_jwe = token
        .keys_jwe
        .as_deref()
        .ok_or_else(|| SyncError::Auth("OAuth response is missing the sync scoped key".into()))?;
    let scoped_key = decrypt_scoped_key(&flow, keys_jwe, FXA_SCOPE_OLDSYNC)?;
    // The FxA oldsync scoped key `k` is the 64-byte sync key bundle
    // (encryption key || hmac key) for current servers. Older/contract test
    // vectors hand back the 32-byte master key kB, from which the bundle is
    // derived with HKDF (`identity.mozilla.com/picl/v1/oldsync`).
    let (ksync, kb_hex) = match scoped_key.key_bytes.len() {
        64 => (scoped_key.key_bytes.clone(), None),
        32 => {
            let derived = hkdf_sha256(
                &scoped_key.key_bytes,
                &[],
                b"identity.mozilla.com/picl/v1/oldsync",
                64,
            )?;
            (derived, Some(hex::encode(&scoped_key.key_bytes)))
        }
        other => {
            return Err(SyncError::Crypto(format!(
                "scoped sync key is {other} bytes, expected 32 or 64"
            )))
        }
    };
    let expires_in = token.expires_in.unwrap_or(3600);

    db.set_state(STATE_KSYNC_HEX, &hex::encode(&ksync))?;
    match &kb_hex {
        Some(kb_hex) => db.set_state(STATE_KB_HEX, kb_hex)?,
        None => db.delete_state(STATE_KB_HEX)?,
    }
    db.set_state(
        STATE_REFRESH_TOKEN,
        token
            .refresh_token
            .as_deref()
            .ok_or_else(|| SyncError::Auth("OAuth response without refresh_token".into()))?,
    )?;
    db.set_state(STATE_ACCESS_TOKEN, &token.access_token)?;
    db.set_state(
        STATE_ACCESS_TOKEN_EXPIRES_AT,
        &(now_unix() + expires_in - 60).to_string(),
    )?;
    let kid = scoped_key.kid.unwrap_or_else(|| {
        let decoded_kb = kb_hex.as_deref().and_then(|h| hex::decode(h).ok());
        let state_src: &[u8] = decoded_kb.as_deref().unwrap_or(&scoped_key.key_bytes);
        format!("0-{}", client_state_b64url(state_src))
    });
    db.set_state(STATE_SCOPED_KEY_KID, &kid)?;
    db.delete_state(STATE_OAUTH_PENDING)?;
    db.delete_state(STATE_SYNC_CREDENTIALS)?;
    db.delete_state(STATE_LAST_ERROR)?;

    // Profile fetch is best-effort: a network blip must not throw away a
    // successful sign-in, and the email is only used for display.
    let client = http_client()?;
    if let Ok(resp) = client
        .get(FXA_USERINFO_URL)
        .bearer_auth(&token.access_token)
        .send()
    {
        if resp.status().is_success() {
            if let Ok(profile) = resp.json::<ProfileResponse>() {
                if let Some(email) = profile.email.filter(|e| !e.is_empty()) {
                    db.set_state(STATE_ACCOUNT_EMAIL, &email)?;
                }
                if let Some(uid) = profile.uid.filter(|u| !u.is_empty()) {
                    db.set_state(STATE_UID, &uid)?;
                }
            }
        }
    }

    Ok(db.sync_status()?)
}

/// Cached `kB` (Sync master key) bytes, or `not signed in`.
pub fn kb(db: &Database) -> Result<Vec<u8>, SyncError> {
    let stored = db
        .get_state(STATE_KB_HEX)?
        .filter(|s| !s.is_empty())
        .ok_or(SyncError::NotSignedIn)?;
    Ok(hex::decode(&stored).map_err(|_| SyncError::Crypto("invalid hex".into()))?)
}

/// The 64-byte Sync key bundle material (`encryptionKey || hmacKey`) used to
/// encrypt/decrypt BSO envelopes and bootstrap `crypto/keys`.
pub fn sync_key_bundle(db: &Database) -> Result<KeyBundle, SyncError> {
    if let Some(stored) = db.get_state(STATE_KSYNC_HEX)?.filter(|s| !s.is_empty()) {
        let bytes = hex::decode(&stored).map_err(|_| SyncError::Crypto("invalid hex".into()))?;
        if bytes.len() != 64 {
            return Err(SyncError::Crypto("sync key bundle is not 64 bytes".into()));
        }
        return KeyBundle::from_parts(bytes[..32].to_vec(), bytes[32..64].to_vec());
    }
    let kb_bytes = kb(db)?;
    if kb_bytes.len() != 32 {
        return Err(SyncError::Crypto("kB is not 32 bytes".into()));
    }
    let material = namespaced_hkdf(&kb_bytes, "oldsync", 64)?;
    KeyBundle::from_parts(material[..32].to_vec(), material[32..64].to_vec())
}

/// Returns a valid OAuth access token, refreshing it through the stored
/// refresh token when it is missing, expired, or `force_refresh` is set.
pub fn access_token(db: &Database, force_refresh: bool) -> Result<String, SyncError> {
    let cached = db.get_state(STATE_ACCESS_TOKEN)?;
    let expires_at = db
        .get_state(STATE_ACCESS_TOKEN_EXPIRES_AT)?
        .and_then(|s| s.parse::<i64>().ok())
        .unwrap_or(0);
    if !force_refresh {
        if let Some(token) = cached.filter(|t| !t.is_empty()) {
            if expires_at > now_unix() + 30 {
                return Ok(token);
            }
        }
    }
    let refresh_token = db
        .get_state(STATE_REFRESH_TOKEN)?
        .filter(|s| !s.is_empty())
        .ok_or(SyncError::NotSignedIn)?;
    let body = serde_json::json!({
        "grant_type": "refresh_token",
        "client_id": FXA_OAUTH_CLIENT_ID,
        "refresh_token": refresh_token,
    });
    let token = post_token_request(&body)?;
    let expires_in = token.expires_in.unwrap_or(3600);
    db.set_state(STATE_ACCESS_TOKEN, &token.access_token)?;
    db.set_state(
        STATE_ACCESS_TOKEN_EXPIRES_AT,
        &(now_unix() + expires_in - 60).to_string(),
    )?;
    if let Some(new_refresh) = token.refresh_token.filter(|r| !r.is_empty()) {
        db.set_state(STATE_REFRESH_TOKEN, &new_refresh)?;
    }
    Ok(token.access_token)
}

/// Fetches (or reuses) token-server Hawk credentials for the Sync storage API.
///
/// Rejects a non-HTTPS `api_endpoint` with `insecure sync endpoint` before any
/// storage request can be signed or sent.
pub fn token_server_credentials(
    db: &Database,
    force_refresh: bool,
) -> Result<SyncCredentials, SyncError> {
    if !force_refresh {
        if let Some(raw) = db.get_state(STATE_SYNC_CREDENTIALS)? {
            if let Ok(creds) = serde_json::from_str::<SyncCredentials>(&raw) {
                if creds.obtained_at + creds.duration - 60 > now_unix()
                    && Url::parse(&creds.api_endpoint)
                        .map(|u| u.scheme() == "https")
                        .unwrap_or(false)
                {
                    return Ok(creds);
                }
            }
        }
    }

    let kid = match db.get_state(STATE_SCOPED_KEY_KID)?.filter(|s| !s.is_empty()) {
        Some(kid) => kid,
        None => {
            let kb_bytes = kb(db)?;
            format!("0-{}", client_state_b64url(&kb_bytes))
        }
    };

    let mut attempt = 0;
    loop {
        let token = access_token(db, attempt > 0)?;
        let client = http_client()?;
        let resp = client
            .get(TOKEN_SERVER_URL)
            .bearer_auth(&token)
            .header("X-KeyID", &kid)
            .header("Accept", "application/json")
            .send()?;
        let status = resp.status().as_u16();
        let text = resp.text()?;
        if status == 401 && attempt == 0 {
            // Storage/token-server 401 is retried once with fresh credentials
            // obtained through the OAuth refresh token (SPEC §7.1).
            attempt += 1;
            continue;
        }
        if status >= 400 {
            let parsed: Option<serde_json::Value> = serde_json::from_str(&text).ok();
            if let Some(mapped) = map_fxa_error(status, parsed.as_ref()) {
                return Err(mapped.into());
            }
            return Err(SyncError::Auth(format!(
                "token server error: HTTP {status}"
            )));
        }
        let parsed: serde_json::Value = serde_json::from_str(&text)
            .map_err(|_| SyncError::Auth("incomplete token server response".into()))?;
        let api_endpoint = parsed
            .get("api_endpoint")
            .and_then(|v| v.as_str())
            .filter(|s| !s.is_empty())
            .ok_or_else(|| SyncError::Auth("incomplete token server response".into()))?
            .to_string();
        let endpoint_url = Url::parse(&api_endpoint)
            .map_err(|_| SyncError::Network("insecure sync endpoint".into()))?;
        if endpoint_url.scheme() != "https" {
            return Err(SyncError::Network("insecure sync endpoint".into()));
        }
        let uid = match parsed.get("uid") {
            Some(serde_json::Value::String(s)) => s.clone(),
            Some(serde_json::Value::Number(n)) => n.to_string(),
            _ => return Err(SyncError::Auth("incomplete token server response".into())),
        };
        let hawk_id = parsed
            .get("id")
            .and_then(|v| v.as_str())
            .filter(|s| !s.is_empty())
            .ok_or_else(|| SyncError::Auth("incomplete token server response".into()))?
            .to_string();
        let hawk_key = parsed
            .get("key")
            .and_then(|v| v.as_str())
            .filter(|s| !s.is_empty())
            .ok_or_else(|| SyncError::Auth("incomplete token server response".into()))?
            .to_string();
        let duration = parsed
            .get("duration")
            .and_then(|v| v.as_i64())
            .ok_or_else(|| SyncError::Auth("incomplete token server response".into()))?;
        let creds = SyncCredentials {
            uid,
            api_endpoint,
            hawk_id,
            hawk_key,
            duration,
            obtained_at: now_unix(),
        };
        db.set_state(STATE_SYNC_CREDENTIALS, &serde_json::to_string(&creds)?)?;
        return Ok(creds);
    }
}

/// Signs out locally: removes every stored FxA/Sync credential and sync error.
/// Spaces and tabs already mirrored into SQLite stay available offline.
pub fn logout(db: &Database) -> Result<(), SyncError> {
    for key in [
        STATE_ACCOUNT_EMAIL,
        STATE_SESSION_TOKEN,
        STATE_UID,
        STATE_REFRESH_TOKEN,
        STATE_ACCESS_TOKEN,
        STATE_ACCESS_TOKEN_EXPIRES_AT,
        STATE_KB_HEX,
        STATE_KSYNC_HEX,
        STATE_SCOPED_KEY_KID,
        STATE_OAUTH_PENDING,
        STATE_SYNC_CREDENTIALS,
        STATE_TABS_CLIENT_ID,
        STATE_LAST_ERROR,
    ] {
        db.delete_state(key)?;
    }
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;
    use serde_json::json;

    fn fixture(name: &str) -> serde_json::Value {
        let path = format!(
            "{}/tests/contract-fixtures/{name}",
            env!("CARGO_MANIFEST_DIR")
        );
        let text = std::fs::read_to_string(&path)
            .unwrap_or_else(|e| panic!("read fixture {path}: {e}"));
        serde_json::from_str(&text).unwrap()
    }

    #[test]
    fn fxa_error_mapping_matches_fixture() {
        let f = fixture("auth-errno-103.json");
        for case in f["cases"].as_array().unwrap() {
            let case_id = case["id"].as_str().unwrap();
            let status = case["input"]["httpStatus"].as_u64().unwrap() as u16;
            let body = &case["input"]["body"];
            let mapped = map_fxa_error(status, Some(body)).expect(">= 400 must map");
            let expect = &case["expect"];
            assert_eq!(
                mapped.kind.as_str(),
                expect["errorKind"].as_str().unwrap(),
                "kind for {case_id}"
            );
            if let Some(msg) = expect.get("message").and_then(|v| v.as_str()) {
                assert_eq!(mapped.message, msg, "message for {case_id}");
            }
            assert_eq!(
                mapped.session_invalid,
                expect
                    .get("sessionInvalid")
                    .and_then(|v| v.as_bool())
                    .unwrap_or(false),
                "sessionInvalid for {case_id}"
            );
        }
    }

    #[test]
    fn fxa_error_mapping_below_400_and_fallback_message() {
        assert!(map_fxa_error(200, Some(&json!({"errno": 103}))).is_none());
        assert!(map_fxa_error(302, None).is_none());
        let mapped = map_fxa_error(500, Some(&json!({"error": "boom"}))).unwrap();
        assert_eq!(mapped.kind, FxaErrorKind::Auth);
        assert_eq!(mapped.message, "boom");
        assert!(!mapped.session_invalid);
        let mapped = map_fxa_error(503, None).unwrap();
        assert_eq!(mapped.message, "HTTP 503");
    }

    #[test]
    fn session_invalid_only_for_session_signed_401_errno_110() {
        let body = json!({"errno": 110, "message": "Invalid authentication token"});
        // Not session-signed (OAuth / token-server request): never signs out.
        let mapped = map_fxa_error_signed(401, Some(&body), false).unwrap();
        assert!(!mapped.session_invalid);
        // Session-signed: marks session invalid.
        let mapped = map_fxa_error_signed(401, Some(&body), true).unwrap();
        assert!(mapped.session_invalid);
        assert!(matches!(
            SyncError::from(mapped),
            SyncError::SessionInvalid(_)
        ));
        // A 400 is never a dead-session proof.
        let mapped = map_fxa_error_signed(400, Some(&body), true).unwrap();
        assert!(!mapped.session_invalid);
    }

    #[test]
    fn begin_login_builds_pkce_scoped_keys_url_and_persists_pending() {
        let db = Database::open(":memory:").unwrap();
        let url = begin_login(&db).unwrap();
        let parsed = Url::parse(&url).unwrap();
        assert_eq!(parsed.scheme(), "https");
        assert_eq!(parsed.host_str(), Some("accounts.firefox.com"));
        assert_eq!(parsed.path(), "/authorization");
        let params: std::collections::HashMap<String, String> =
            parsed.query_pairs().into_owned().collect();
        assert_eq!(params["client_id"], FXA_OAUTH_CLIENT_ID);
        assert_eq!(params["response_type"], "code");
        assert_eq!(params["redirect_uri"], FXA_OAUTH_REDIRECT_URI);
        assert_eq!(params["scope"], FXA_OAUTH_SCOPE);
        assert_eq!(params["code_challenge_method"], "S256");
        assert_eq!(params["access_type"], "offline");
        assert!(!params["state"].is_empty());
        assert!(!params["code_challenge"].is_empty());
        assert!(!params["keys_jwk"].is_empty());

        // Pending state is persisted with a matching verifier/state.
        let pending: PendingOAuth = serde_json::from_str(
            &db.get_state(STATE_OAUTH_PENDING).unwrap().unwrap(),
        )
        .unwrap();
        assert_eq!(pending.state, params["state"]);
        assert_eq!(
            pkce_challenge(&pending.code_verifier),
            params["code_challenge"]
        );
        let jwk_b64 = params["keys_jwk"].trim_end_matches('=');
        let jwk: serde_json::Value = serde_json::from_slice(
            &URL_SAFE_NO_PAD.decode(jwk_b64).unwrap(),
        )
        .unwrap();
        assert_eq!(jwk["crv"], "P-256");
        assert_eq!(jwk["kty"], "EC");

        // A second call rotates the pending state.
        let url2 = begin_login(&db).unwrap();
        let pending2: PendingOAuth = serde_json::from_str(
            &db.get_state(STATE_OAUTH_PENDING).unwrap().unwrap(),
        )
        .unwrap();
        assert_ne!(pending.state, pending2.state);
        assert_ne!(url, url2);
    }

    #[test]
    fn parse_oauth_redirect_extracts_code_and_state() {
        let (code, state) = parse_oauth_redirect(
            "https://accounts.firefox.com/oauth/success/3c49430b43dfba77?code=abc123&state=xyz&service=sync",
        )
        .unwrap();
        assert_eq!(code, "abc123");
        assert_eq!(state, "xyz");

        assert!(matches!(
            parse_oauth_redirect("https://accounts.firefox.com/oauth/success/x?state=only"),
            Err(SyncError::InvalidInput(_))
        ));
        assert!(matches!(
            parse_oauth_redirect("not a url"),
            Err(SyncError::InvalidInput(_))
        ));
        assert!(matches!(
            parse_oauth_redirect("https://accounts.firefox.com/oauth/success/x?error=access_denied&error_description=User+denied"),
            Err(SyncError::Auth(_))
        ));
    }

    #[test]
    fn complete_login_rejects_unknown_state_and_missing_pending() {
        let db = Database::open(":memory:").unwrap();
        assert!(matches!(
            complete_login(&db, "https://accounts.firefox.com/oauth/success/x?code=c&state=s"),
            Err(SyncError::InvalidInput(_))
        ));
        let _ = begin_login(&db).unwrap();
        assert!(matches!(
            complete_login(&db, "https://accounts.firefox.com/oauth/success/x?code=c&state=wrong"),
            Err(SyncError::InvalidInput(_))
        ));
        assert!(db.get_state(STATE_OAUTH_PENDING).unwrap().is_some());
    }

    #[test]
    fn logout_clears_credentials_and_sync_status() {
        let db = Database::open(":memory:").unwrap();
        db.set_state(STATE_ACCOUNT_EMAIL, "tara@example.com").unwrap();
        db.set_state(STATE_REFRESH_TOKEN, "refresh").unwrap();
        db.set_state(STATE_KB_HEX, "00").unwrap();
        db.set_state(STATE_LAST_ERROR, "oops").unwrap();
        db.set_state(STATE_OAUTH_PENDING, "{}").unwrap();
        db.set_state(STATE_SYNC_CREDENTIALS, "{}").unwrap();
        assert!(db.sync_status().unwrap().is_logged_in);

        logout(&db).unwrap();
        let status = db.sync_status().unwrap();
        assert!(!status.is_logged_in);
        assert_eq!(status.account_email, None);
        assert_eq!(status.error_message, None);
        assert!(db.get_state(STATE_REFRESH_TOKEN).unwrap().is_none());
        assert!(db.get_state(STATE_KB_HEX).unwrap().is_none());
        assert!(matches!(kb(&db), Err(SyncError::NotSignedIn)));
    }

    #[test]
    fn access_token_without_session_is_not_signed_in() {
        let db = Database::open(":memory:").unwrap();
        assert!(matches!(access_token(&db, false), Err(SyncError::NotSignedIn)));
        assert!(matches!(kb(&db), Err(SyncError::NotSignedIn)));
    }
}
