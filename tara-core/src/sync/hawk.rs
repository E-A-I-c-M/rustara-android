//! Hawk request signing (SPEC §5) and BSO id URL encoding (§6).

use base64::engine::general_purpose::STANDARD;
use base64::Engine;
use rand::RngCore;
use sha2::{Digest, Sha256};

use super::crypto::hmac_sha256;

/// Percent-encodes a BSO id over its UTF-8 bytes using exactly the RFC 3986
/// unreserved set (`A-Z a-z 0-9 - . _ ~`) with uppercase `%XX` hex digits.
pub fn percent_encode_bso_id(id: &str) -> String {
    let mut out = String::with_capacity(id.len());
    for byte in id.as_bytes() {
        let c = *byte as char;
        if c.is_ascii_alphanumeric() || matches!(c, '-' | '.' | '_' | '~') {
            out.push(c);
        } else {
            out.push_str(&format!("%{:02X}", byte));
        }
    }
    out
}

/// 8 random bytes, standard base64, with `+`, `/` and `=` removed.
pub fn new_nonce() -> String {
    let mut raw = [0u8; 8];
    rand::rngs::OsRng.fill_bytes(&mut raw);
    STANDARD
        .encode(raw)
        .chars()
        .filter(|c| *c != '+' && *c != '/' && *c != '=')
        .collect()
}

/// The ten-line normalized Hawk preimage. `resource` must be the verbatim
/// request-line path and query (percent-encoding preserved).
pub fn format_normalized(
    method: &str,
    host: &str,
    port: u16,
    resource: &str,
    timestamp: &str,
    nonce: &str,
    payload_hash: Option<&str>,
) -> String {
    format!(
        "hawk.1.header\n{timestamp}\n{nonce}\n{}\n{resource}\n{}\n{port}\n{}\n\n",
        method.to_ascii_uppercase(),
        host.to_ascii_lowercase(),
        payload_hash.unwrap_or(""),
    )
}

/// `base64(HMAC-SHA256(key, UTF-8(normalized)))`.
pub fn compute_mac(key: &[u8], normalized: &str) -> String {
    STANDARD.encode(hmac_sha256(key, normalized.as_bytes()))
}

/// `base64(SHA-256("hawk.1.payload\n" + normalizedContentType + "\n" + body + "\n"))`.
pub fn payload_hash_with_type(body: &[u8], content_type: &str) -> String {
    let normalized_type = content_type
        .split(';')
        .next()
        .unwrap_or("")
        .trim();
    let mut hasher = Sha256::new();
    hasher.update(b"hawk.1.payload\n");
    hasher.update(normalized_type.as_bytes());
    hasher.update(b"\n");
    hasher.update(body);
    hasher.update(b"\n");
    STANDARD.encode(hasher.finalize())
}

/// Payload hash for a JSON body (`application/json`).
pub fn payload_hash(body: &[u8]) -> String {
    payload_hash_with_type(body, "application/json")
}

/// Builds the `Authorization: Hawk ...` header value with a fixed timestamp
/// and nonce (used by tests and deterministic vectors).
#[allow(clippy::too_many_arguments)]
pub fn authorization_with(
    method: &str,
    host: &str,
    port: u16,
    resource: &str,
    id: &str,
    key: &[u8],
    payload_hash: Option<&str>,
    timestamp: &str,
    nonce: &str,
) -> String {
    let normalized = format_normalized(method, host, port, resource, timestamp, nonce, payload_hash);
    let mac = compute_mac(key, &normalized);
    match payload_hash {
        Some(hash) => format!(
            "Hawk id=\"{id}\", ts=\"{timestamp}\", nonce=\"{nonce}\", mac=\"{mac}\", hash=\"{hash}\""
        ),
        None => format!(
            "Hawk id=\"{id}\", ts=\"{timestamp}\", nonce=\"{nonce}\", mac=\"{mac}\""
        ),
    }
}

/// Builds the `Authorization: Hawk ...` header value using the current clock
/// and a fresh random nonce.
pub fn authorization(
    method: &str,
    host: &str,
    port: u16,
    resource: &str,
    id: &str,
    key: &[u8],
    payload_hash: Option<&str>,
) -> String {
    let timestamp = super::now_unix().to_string();
    let nonce = new_nonce();
    authorization_with(
        method,
        host,
        port,
        resource,
        id,
        key,
        payload_hash,
        &timestamp,
        &nonce,
    )
}

#[cfg(test)]
mod tests {
    use super::*;
    use serde_json::Value;

    fn fixture(name: &str) -> Value {
        let path = format!(
            "{}/tests/contract-fixtures/{name}",
            env!("CARGO_MANIFEST_DIR")
        );
        let text = std::fs::read_to_string(&path)
            .unwrap_or_else(|e| panic!("read fixture {path}: {e}"));
        serde_json::from_str(&text).unwrap()
    }

    #[test]
    fn hawk_authorization_matches_resource_fixture() {
        let f = fixture("hawk-authorization-resource.json");
        let url = url::Url::parse(f["input"]["url"].as_str().unwrap()).unwrap();
        let key = hex::decode(f["input"]["keyHex"].as_str().unwrap()).unwrap();
        let method = f["input"]["method"].as_str().unwrap();
        let resource = f["input"]["resource"].as_str().unwrap();
        let id = f["input"]["id"].as_str().unwrap();
        let ts = f["input"]["fixedTimestamp"].as_i64().unwrap().to_string();
        let nonce = f["input"]["fixedNonce"].as_str().unwrap();
        let host = url.host_str().unwrap();
        let port = url.port_or_known_default().unwrap();

        let normalized = format_normalized(method, host, port, resource, &ts, nonce, None);
        assert_eq!(normalized, f["expect"]["normalized"].as_str().unwrap());
        let mac = compute_mac(&key, &normalized);
        assert_eq!(mac, f["expect"]["macBase64"].as_str().unwrap());
        let auth = authorization_with(
            method, host, port, resource, id, &key, None, &ts, nonce,
        );
        assert_eq!(auth, f["expect"]["authorization"].as_str().unwrap());

        let lines: Vec<&str> = f["expect"]["normalizedLines"]
            .as_array()
            .unwrap()
            .iter()
            .map(|v| v.as_str().unwrap())
            .collect();
        assert_eq!(normalized, lines.join("\n"));
    }

    #[test]
    fn hawk_payload_hash_matches_fixture() {
        let f = fixture("hawk-payload-hash.json");
        let body = f["input"]["bodyUtf8"].as_str().unwrap().as_bytes();
        let content_type = f["input"]["contentType"].as_str().unwrap();
        let hash = payload_hash_with_type(body, content_type);
        assert_eq!(hash, f["expect"]["hashBase64"].as_str().unwrap());
        assert_eq!(hash, payload_hash(body));
        // Parameters after `;` are stripped and whitespace trimmed.
        assert_eq!(
            payload_hash_with_type(body, "  application/json ; charset=utf-8"),
            hash
        );
    }

    #[test]
    fn bso_ids_percent_encode_matches_fixture() {
        let f = fixture("bso-ids-percent-encoding.json");
        for case in f["cases"].as_array().unwrap() {
            let id = case["input"]["id"].as_str().unwrap();
            assert_eq!(
                percent_encode_bso_id(id),
                case["expect"]["encoded"].as_str().unwrap(),
                "case {}",
                case["id"]
            );
        }
        // Non-ASCII input is encoded over UTF-8 bytes with uppercase hex.
        assert_eq!(percent_encode_bso_id("é"), "%C3%A9");
        assert_eq!(percent_encode_bso_id("a b/c?d#e"), "a%20b%2Fc%3Fd%23e");
    }

    #[test]
    fn authorization_appends_hash_only_when_present() {
        let key = [1u8; 32];
        let with_hash = authorization_with(
            "post",
            "SYNC.Example.com",
            443,
            "/storage/spaces",
            "id",
            &key,
            Some("HASH"),
            "1700000000",
            "nonce",
        );
        assert!(with_hash.starts_with("Hawk id=\"id\", ts=\"1700000000\", nonce=\"nonce\", mac=\""));
        assert!(with_hash.ends_with("\", hash=\"HASH\""));

        let generated = authorization("GET", "sync.example.com", 443, "/storage/spaces", "id", &key, None);
        assert!(generated.starts_with("Hawk id=\"id\", ts=\""));
        assert!(!generated.contains("hash="));
    }
}
