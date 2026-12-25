//! PICL / FxA / oldsync cryptography (SPEC §4).
//!
//! * HKDF-SHA256 (RFC 5869) with empty salt treated as 32 zero bytes.
//! * Sync key bundle from `kB` (`identity.mozilla.com/picl/v1/oldsync`).
//! * Token material (`identity.mozilla.com/picl/v1/<type>`) → Hawk id/auth key
//!   and unbundling key.
//! * PICL unbundle (HMAC-SHA256 + XOR).
//! * BSO envelope `{ciphertext, IV, hmac}` with AES-256-CBC/PKCS#7 and
//!   HMAC-SHA256 over the base64 ciphertext string.
//! * FxA OAuth `keys_jwe` decryption: JWE ECDH-ES direct key agreement with
//!   A256GCM (RFC 7518 §4.6/§4.7).

use aes::Aes256;
use aes_gcm::aead::{Aead, KeyInit, Payload};
use aes_gcm::{Aes256Gcm, Nonce as GcmNonce};
use base64::engine::general_purpose::{STANDARD, URL_SAFE_NO_PAD};
use base64::Engine;
use cbc::cipher::block_padding::Pkcs7;
use cbc::cipher::{BlockDecryptMut, BlockEncryptMut, KeyIvInit};
use hmac::{Hmac, Mac};
use p256::elliptic_curve::sec1::ToEncodedPoint;
use p256::{PublicKey, SecretKey};
use rand::rngs::OsRng;
use rand::RngCore;
use sha2::{Digest, Sha256};
use subtle::ConstantTimeEq;

use super::SyncError;

type HmacSha256 = Hmac<Sha256>;
type Aes256CbcEnc = cbc::Encryptor<Aes256>;
type Aes256CbcDec = cbc::Decryptor<Aes256>;

/// PICL namespace prefix for HKDF `info` strings.
pub const PASSWORD_NAMESPACE: &str = "identity.mozilla.com/picl/v1/";

fn crypto_err(msg: &str) -> SyncError {
    SyncError::Crypto(msg.to_string())
}

pub fn hmac_sha256(key: &[u8], data: &[u8]) -> [u8; 32] {
    let mut mac = <HmacSha256 as Mac>::new_from_slice(key).expect("HMAC accepts any key length");
    mac.update(data);
    let out = mac.finalize().into_bytes();
    let mut buf = [0u8; 32];
    buf.copy_from_slice(&out);
    buf
}

pub fn sha256(data: &[u8]) -> [u8; 32] {
    let digest = Sha256::digest(data);
    let mut buf = [0u8; 32];
    buf.copy_from_slice(&digest);
    buf
}

/// HKDF-SHA256 per RFC 5869. An empty salt is treated as `HashLen` (32) zero
/// bytes, matching RFC 5869 §2.2 and the contract's golden vectors.
pub fn hkdf_sha256(
    ikm: &[u8],
    salt: &[u8],
    info: &[u8],
    length: usize,
) -> Result<Vec<u8>, SyncError> {
    const HASH_LEN: usize = 32;
    if length > 255 * HASH_LEN {
        return Err(SyncError::Crypto(format!(
            "hkdf output too long: {length}"
        )));
    }
    let zeros = [0u8; HASH_LEN];
    let effective_salt = if salt.is_empty() { &zeros[..] } else { salt };
    let prk = hmac_sha256(effective_salt, ikm);
    let mut okm = Vec::with_capacity(length);
    let mut t: Vec<u8> = Vec::new();
    let mut counter: u8 = 1;
    while okm.len() < length {
        let mut msg = Vec::with_capacity(t.len() + info.len() + 1);
        msg.extend_from_slice(&t);
        msg.extend_from_slice(info);
        msg.push(counter);
        t = hmac_sha256(&prk, &msg).to_vec();
        let take = std::cmp::min(t.len(), length - okm.len());
        okm.extend_from_slice(&t[..take]);
        counter = counter.wrapping_add(1);
    }
    Ok(okm)
}

/// HKDF with the PICL namespace prefix: `info = identity.mozilla.com/picl/v1/<name>`.
pub fn namespaced_hkdf(secret: &[u8], name: &str, length: usize) -> Result<Vec<u8>, SyncError> {
    let info = format!("{PASSWORD_NAMESPACE}{name}");
    hkdf_sha256(secret, &[], info.as_bytes(), length)
}

/// The 64-byte oldsync key material split into AES and HMAC keys.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct KeyBundle {
    pub enc_key: [u8; 32],
    pub mac_key: [u8; 32],
}

impl KeyBundle {
    /// Derives the sync key bundle from the 32-byte Firefox Sync master key `kB`.
    pub fn from_kb(kb: &[u8]) -> Result<Self, SyncError> {
        let material = namespaced_hkdf(kb, "oldsync", 64)?;
        let mut enc_key = [0u8; 32];
        let mut mac_key = [0u8; 32];
        enc_key.copy_from_slice(&material[..32]);
        mac_key.copy_from_slice(&material[32..64]);
        Ok(Self { enc_key, mac_key })
    }

    pub fn from_parts(enc: Vec<u8>, mac: Vec<u8>) -> Result<Self, SyncError> {
        if enc.len() != 32 || mac.len() != 32 {
            return Err(crypto_err("collection key"));
        }
        let mut enc_key = [0u8; 32];
        let mut mac_key = [0u8; 32];
        enc_key.copy_from_slice(&enc);
        mac_key.copy_from_slice(&mac);
        Ok(Self { enc_key, mac_key })
    }

    /// Decodes one `crypto/keys` bundle entry `[encB64, hmacB64]`. Anything
    /// other than two base64 strings decoding to 32 bytes each is a crypto
    /// error (SPEC §7.5 rule 6).
    pub fn from_collection_entry(entry: &serde_json::Value) -> Result<Self, SyncError> {
        let arr = entry.as_array().ok_or_else(|| crypto_err("collection key"))?;
        if arr.len() < 2 {
            return Err(crypto_err("collection key"));
        }
        let enc_b64 = arr[0]
            .as_str()
            .ok_or_else(|| crypto_err("collection key"))?;
        let mac_b64 = arr[1]
            .as_str()
            .ok_or_else(|| crypto_err("collection key"))?;
        let enc = decode_base64_any(enc_b64).map_err(|_| crypto_err("collection key"))?;
        let mac = decode_base64_any(mac_b64).map_err(|_| crypto_err("collection key"))?;
        Self::from_parts(enc, mac)
    }

    pub fn encode_collection_entry(&self) -> serde_json::Value {
        serde_json::json!([
            STANDARD.encode(self.enc_key),
            STANDARD.encode(self.mac_key),
        ])
    }
}

/// Output of [`token_material`].
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct TokenMaterial {
    /// Hawk id: lowercase hex of the first 32 HKDF bytes.
    pub id_hex: String,
    /// Hawk auth key (bytes 32..64).
    pub auth_key: [u8; 32],
    /// Token bundling key (bytes 64..96).
    pub bundle_key: [u8; 32],
}

/// Derives 96 bytes from a token and type, split into id / auth key / bundle key.
pub fn token_material(token: &[u8], token_type: &str) -> Result<TokenMaterial, SyncError> {
    let material = namespaced_hkdf(token, token_type, 96)?;
    let mut auth_key = [0u8; 32];
    let mut bundle_key = [0u8; 32];
    auth_key.copy_from_slice(&material[32..64]);
    bundle_key.copy_from_slice(&material[64..96]);
    Ok(TokenMaterial {
        id_hex: hex::encode(&material[0..32]),
        auth_key,
        bundle_key,
    })
}

/// `SHA-256(kB)[0..16]`.
pub fn client_state_bytes(kb: &[u8]) -> [u8; 16] {
    let digest = sha256(kb);
    let mut out = [0u8; 16];
    out.copy_from_slice(&digest[..16]);
    out
}

/// Unpadded base64url of [`client_state_bytes`].
pub fn client_state_b64url(kb: &[u8]) -> String {
    URL_SAFE_NO_PAD.encode(client_state_bytes(kb))
}

/// XOR two equal-length byte slices.
pub fn xor_bytes(a: &[u8], b: &[u8]) -> Result<Vec<u8>, SyncError> {
    if a.len() != b.len() {
        return Err(crypto_err("xor length mismatch"));
    }
    Ok(a.iter().zip(b.iter()).map(|(x, y)| x ^ y).collect())
}

/// PICL HKDF-unbundle: derive `hmacKey | xorKey`, verify the trailing
/// HMAC-SHA256 tag, then XOR-decrypt the ciphertext.
pub fn unbundle(
    bundle_key: &[u8],
    namespace_name: &str,
    payload: &[u8],
) -> Result<Vec<u8>, SyncError> {
    if payload.len() < 32 {
        return Err(crypto_err("bundle too short"));
    }
    let split = payload.len() - 32;
    let (ciphertext, expected_tag) = payload.split_at(split);
    let material = namespaced_hkdf(bundle_key, namespace_name, 32 + ciphertext.len())?;
    let (hmac_key, xor_key) = material.split_at(32);
    let actual = hmac_sha256(hmac_key, ciphertext);
    if !bool::from(actual.ct_eq(expected_tag)) {
        return Err(crypto_err("bundle hmac mismatch"));
    }
    xor_bytes(ciphertext, xor_key)
}

/// Parses a trimmed hex string; invalid input yields `invalid hex`.
pub fn unhex(input: &str) -> Result<Vec<u8>, SyncError> {
    let raw = input.trim();
    if raw.len() % 2 != 0 {
        return Err(crypto_err("invalid hex"));
    }
    hex::decode(raw).map_err(|_| crypto_err("invalid hex"))
}

// ------------------------------------------------------------------ BSO envelope

fn aes_cbc_encrypt(plaintext: &[u8], key: &[u8; 32], iv: &[u8; 16]) -> Result<Vec<u8>, SyncError> {
    let encryptor = Aes256CbcEnc::new_from_slices(key, iv)
        .map_err(|_| crypto_err("bso cipher"))?;
    Ok(encryptor.encrypt_padded_vec_mut::<Pkcs7>(plaintext))
}

fn aes_cbc_decrypt(ciphertext: &[u8], key: &[u8; 32], iv: &[u8; 16]) -> Result<Vec<u8>, SyncError> {
    let decryptor = Aes256CbcDec::new_from_slices(key, iv)
        .map_err(|_| crypto_err("bso cipher"))?;
    decryptor
        .decrypt_padded_vec_mut::<Pkcs7>(ciphertext)
        .map_err(|_| crypto_err("bso cipher"))
}

/// Encrypts `plaintext` with a caller-supplied IV and returns the §4 envelope
/// JSON string (for the wire this is stored as the BSO `payload`).
pub fn encrypt_bso_with_iv(
    plaintext: &[u8],
    key: &KeyBundle,
    iv: [u8; 16],
) -> Result<String, SyncError> {
    let ciphertext = aes_cbc_encrypt(plaintext, &key.enc_key, &iv)?;
    let ciphertext_b64 = STANDARD.encode(&ciphertext);
    let mac = hmac_sha256(&key.mac_key, ciphertext_b64.as_bytes());
    Ok(serde_json::json!({
        "ciphertext": ciphertext_b64,
        "IV": STANDARD.encode(iv),
        "hmac": hex::encode(mac),
    })
    .to_string())
}

/// Encrypts `plaintext` with a fresh random 16-byte IV.
pub fn encrypt_bso(plaintext: &[u8], key: &KeyBundle) -> Result<String, SyncError> {
    let mut iv = [0u8; 16];
    OsRng.fill_bytes(&mut iv);
    encrypt_bso_with_iv(plaintext, key, iv)
}

/// Decrypts a §4 BSO envelope. The HMAC is verified before any decryption;
/// invalid JSON/geometry maps to the shared contract error strings.
pub fn decrypt_bso(envelope_json: &str, key: &KeyBundle) -> Result<Vec<u8>, SyncError> {
    let env: serde_json::Value = serde_json::from_str(envelope_json)
        .map_err(|_| crypto_err("bso base64"))?;
    let ciphertext_b64 = env.get("ciphertext").and_then(|v| v.as_str())
        .ok_or_else(|| crypto_err("bso base64"))?;
    let iv_b64 = env.get("IV").and_then(|v| v.as_str())
        .ok_or_else(|| crypto_err("bso base64"))?;
    let hmac_hex = env.get("hmac").and_then(|v| v.as_str())
        .ok_or_else(|| crypto_err("bso hmac mismatch"))?;

    let expected_hmac = hex::decode(hmac_hex.to_ascii_lowercase())
        .map_err(|_| crypto_err("bso hmac mismatch"))?;
    let actual_hmac = hmac_sha256(&key.mac_key, ciphertext_b64.as_bytes());
    if expected_hmac.len() != 32 || !bool::from(actual_hmac.ct_eq(&expected_hmac[..])) {
        return Err(crypto_err("bso hmac mismatch"));
    }

    let ciphertext = STANDARD
        .decode(ciphertext_b64)
        .map_err(|_| crypto_err("bso base64"))?;
    let iv = STANDARD
        .decode(iv_b64)
        .map_err(|_| crypto_err("bso base64"))?;
    if iv.len() != 16 {
        return Err(crypto_err("bso iv length"));
    }
    if ciphertext.is_empty() || ciphertext.len() % 16 != 0 {
        return Err(crypto_err("bso ciphertext length"));
    }
    let mut iv_arr = [0u8; 16];
    iv_arr.copy_from_slice(&iv);
    aes_cbc_decrypt(&ciphertext, &key.enc_key, &iv_arr)
}

// -------------------------------------------------------- FxA OAuth scoped-key JWE

/// Ephemeral P-256 key pair used by the FxA OAuth flow (`keys_jwk` /
/// `keys_jwe`) to receive the account's scoped keys, including the Sync
/// master key `kSync`.
pub struct ScopedKeysFlow {
    secret: SecretKey,
}

impl ScopedKeysFlow {
    pub fn generate() -> Result<Self, SyncError> {
        let secret = SecretKey::random(&mut OsRng);
        Ok(Self { secret })
    }

    /// Restores a flow from a raw 32-byte private scalar (persisted between
    /// building the login URL and handling the redirect).
    pub fn from_secret_bytes(bytes: &[u8]) -> Result<Self, SyncError> {
        let field = p256::FieldBytes::from_slice(
            &bytes
                .get(..32)
                .ok_or_else(|| crypto_err("invalid scoped keys key"))?,
        );
        let secret = SecretKey::from_bytes(field)
            .map_err(|_| crypto_err("invalid scoped keys key"))?;
        Ok(Self { secret })
    }

    pub fn secret_bytes(&self) -> Vec<u8> {
        self.secret.to_bytes().to_vec()
    }

    /// Public key as the JWK JSON string embedded in the `keys_jwk` parameter.
    pub fn public_jwk_json(&self) -> String {
        let point = self.secret.public_key().to_encoded_point(false);
        let x = URL_SAFE_NO_PAD.encode(point.x().expect("uncompressed point has x"));
        let y = URL_SAFE_NO_PAD.encode(point.y().expect("uncompressed point has y"));
        serde_json::json!({
            "crv": "P-256",
            "kty": "EC",
            "x": x,
            "y": y,
        })
        .to_string()
    }

    /// Unpadded base64url of [`Self::public_jwk_json`] for the `keys_jwk` query parameter.
    pub fn public_jwk_b64url(&self) -> String {
        URL_SAFE_NO_PAD.encode(self.public_jwk_json())
    }

    /// Decrypts a compact JWE (`keys_jwe`) using ECDH-ES direct key agreement
    /// with A256GCM and returns the plaintext UTF-8 string.
    pub fn decrypt_jwe(&self, jwe: &str) -> Result<String, SyncError> {
        let parts: Vec<&str> = jwe.split('.').collect();
        if parts.len() != 5 {
            return Err(crypto_err("jwe malformed"));
        }
        let (protected_b64, encrypted_key_b64, iv_b64, ciphertext_b64, tag_b64) =
            (parts[0], parts[1], parts[2], parts[3], parts[4]);
        // `alg="ECDH-ES"` in direct key agreement mode mandates an empty encrypted key.
        if !encrypted_key_b64.is_empty() {
            return Err(crypto_err("jwe malformed"));
        }

        let header_bytes = URL_SAFE_NO_PAD
            .decode(protected_b64)
            .map_err(|_| crypto_err("jwe malformed"))?;
        let header: serde_json::Value =
            serde_json::from_slice(&header_bytes).map_err(|_| crypto_err("jwe malformed"))?;
        if header.get("alg").and_then(|v| v.as_str()) != Some("ECDH-ES")
            || header.get("enc").and_then(|v| v.as_str()) != Some("A256GCM")
        {
            return Err(crypto_err("jwe unsupported"));
        }
        let epk = header
            .get("epk")
            .ok_or_else(|| crypto_err("jwe malformed"))?;
        if epk.get("kty").and_then(|v| v.as_str()) != Some("EC")
            || epk.get("crv").and_then(|v| v.as_str()) != Some("P-256")
        {
            return Err(crypto_err("jwe unsupported"));
        }
        let x = URL_SAFE_NO_PAD
            .decode(
                epk.get("x")
                    .and_then(|v| v.as_str())
                    .ok_or_else(|| crypto_err("jwe malformed"))?,
            )
            .map_err(|_| crypto_err("jwe malformed"))?;
        let y = URL_SAFE_NO_PAD
            .decode(
                epk.get("y")
                    .and_then(|v| v.as_str())
                    .ok_or_else(|| crypto_err("jwe malformed"))?,
            )
            .map_err(|_| crypto_err("jwe malformed"))?;
        if x.len() != 32 || y.len() != 32 {
            return Err(crypto_err("jwe malformed"));
        }
        let mut sec1 = Vec::with_capacity(65);
        sec1.push(0x04);
        sec1.extend_from_slice(&x);
        sec1.extend_from_slice(&y);
        let peer = PublicKey::from_sec1_bytes(&sec1).map_err(|_| crypto_err("jwe malformed"))?;

        let shared = p256::ecdh::diffie_hellman(self.secret.to_nonzero_scalar(), peer.as_affine());
        let z = shared.raw_secret_bytes();

        // Concat KDF (NIST SP 800-56A) as profiled by RFC 7518 §4.6.2, one
        // SHA-256 iteration for the 256-bit A256GCM key.
        let apu = header.get("apu").and_then(|v| v.as_str()).unwrap_or("");
        let apv = header.get("apv").and_then(|v| v.as_str()).unwrap_or("");
        let alg_id = "A256GCM";
        let mut kdf = Vec::new();
        kdf.extend_from_slice(&1u32.to_be_bytes());
        kdf.extend_from_slice(z);
        kdf.extend_from_slice(&(alg_id.len() as u32).to_be_bytes());
        kdf.extend_from_slice(alg_id.as_bytes());
        kdf.extend_from_slice(&(apu.len() as u32).to_be_bytes());
        kdf.extend_from_slice(apu.as_bytes());
        kdf.extend_from_slice(&(apv.len() as u32).to_be_bytes());
        kdf.extend_from_slice(apv.as_bytes());
        kdf.extend_from_slice(&256u32.to_be_bytes());
        let cek = sha256(&kdf);

        let iv = URL_SAFE_NO_PAD
            .decode(iv_b64)
            .map_err(|_| crypto_err("jwe malformed"))?;
        if iv.len() != 12 {
            return Err(crypto_err("jwe malformed"));
        }
        let mut ciphertext = URL_SAFE_NO_PAD
            .decode(ciphertext_b64)
            .map_err(|_| crypto_err("jwe malformed"))?;
        let tag = URL_SAFE_NO_PAD
            .decode(tag_b64)
            .map_err(|_| crypto_err("jwe malformed"))?;
        if tag.len() != 16 {
            return Err(crypto_err("jwe malformed"));
        }
        ciphertext.extend_from_slice(&tag);

        let cipher = Aes256Gcm::new_from_slice(&cek).map_err(|_| crypto_err("jwe malformed"))?;
        let plaintext = cipher
            .decrypt(
                GcmNonce::from_slice(&iv),
                Payload {
                    msg: &ciphertext,
                    aad: protected_b64.as_bytes(),
                },
            )
            .map_err(|_| crypto_err("jwe decrypt failed"))?;
        String::from_utf8(plaintext).map_err(|_| crypto_err("jwe malformed"))
    }
}

/// A scoped key decrypted from `keys_jwe` (e.g. the oldsync `kSync` master key).
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct ScopedKey {
    pub kty: String,
    pub scope: String,
    pub kid: Option<String>,
    /// Raw key bytes (`k`, base64url decoded) — 32 bytes of `kB` for oldsync.
    pub key_bytes: Vec<u8>,
}

/// Decrypts `keys_jwe` and extracts the scoped key for `scope` (the oldsync
/// scope holds the 32-byte `kSync` master key `kB`).
pub fn decrypt_scoped_key(
    flow: &ScopedKeysFlow,
    keys_jwe: &str,
    scope: &str,
) -> Result<ScopedKey, SyncError> {
    let plaintext = flow.decrypt_jwe(keys_jwe)?;
    let map: serde_json::Value =
        serde_json::from_str(&plaintext).map_err(|_| crypto_err("scoped keys malformed"))?;
    let entry = map
        .get(scope)
        .ok_or_else(|| SyncError::Auth("sync scoped key missing".into()))?;
    let kty = entry
        .get("kty")
        .and_then(|v| v.as_str())
        .unwrap_or("oct")
        .to_string();
    let k = entry
        .get("k")
        .and_then(|v| v.as_str())
        .ok_or_else(|| crypto_err("scoped key malformed"))?;
    let key_bytes = URL_SAFE_NO_PAD
        .decode(k)
        .map_err(|_| crypto_err("scoped key malformed"))?;
    let kid = entry
        .get("kid")
        .and_then(|v| v.as_str())
        .map(ToString::to_string);
    let key_scope = entry
        .get("scope")
        .and_then(|v| v.as_str())
        .unwrap_or(scope)
        .to_string();
    Ok(ScopedKey {
        kty,
        scope: key_scope,
        kid,
        key_bytes,
    })
}

/// Encodes raw bytes as unpadded base64url.
pub fn b64url_no_pad(bytes: &[u8]) -> String {
    URL_SAFE_NO_PAD.encode(bytes)
}

/// Encodes raw bytes as standard base64.
pub fn b64_standard(bytes: &[u8]) -> String {
    STANDARD.encode(bytes)
}

/// Decodes a base64url (unpadded or padded) or standard base64 string. Used
/// for tolerant decoding of server-supplied ids; envelope decoding stays strict.
pub fn decode_base64_any(input: &str) -> Result<Vec<u8>, SyncError> {
    let trimmed = input.trim();
    URL_SAFE_NO_PAD
        .decode(trimmed.trim_end_matches('='))
        .or_else(|_| STANDARD.decode(trimmed))
        .map_err(|_| crypto_err("bso base64"))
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
    fn hkdf_matches_rfc5869_case1_fixture() {
        let f = fixture("crypto-hkdf-rfc5869-case1.json");
        let ikm = hex::decode(f["input"]["ikmHex"].as_str().unwrap()).unwrap();
        let salt = hex::decode(f["input"]["saltHex"].as_str().unwrap()).unwrap();
        let info = hex::decode(f["input"]["infoHex"].as_str().unwrap()).unwrap();
        let len = f["input"]["length"].as_u64().unwrap() as usize;
        let okm = hkdf_sha256(&ikm, &salt, &info, len).unwrap();
        assert_eq!(hex::encode(okm), f["expect"]["okmHex"].as_str().unwrap());
    }

    #[test]
    fn sync_key_bundle_from_zero_kb_fixture() {
        let f = fixture("crypto-sync-key-bundle-kb-zero.json");
        let kb = hex::decode(f["input"]["kbHex"].as_str().unwrap()).unwrap();
        let bundle = KeyBundle::from_kb(&kb).unwrap();
        assert_eq!(
            hex::encode(bundle.enc_key),
            f["expect"]["encryptionKeyHex"].as_str().unwrap()
        );
        assert_eq!(
            hex::encode(bundle.mac_key),
            f["expect"]["hmacKeyHex"].as_str().unwrap()
        );
    }

    #[test]
    fn hkdf_empty_salt_is_32_zero_bytes() {
        // crypto-sync-key-bundle-kb-zero derives with empty salt; supplying
        // 32 explicit zero bytes must give the same material.
        let kb = [0u8; 32];
        let a = namespaced_hkdf(&kb, "oldsync", 64).unwrap();
        let b = hkdf_sha256(
            &kb,
            &[0u8; 32],
            b"identity.mozilla.com/picl/v1/oldsync",
            64,
        )
        .unwrap();
        assert_eq!(a, b);
    }

    #[test]
    fn token_material_matches_fixture() {
        let f = fixture("crypto-token-material-session-token.json");
        let token = hex::decode(f["input"]["tokenHex"].as_str().unwrap()).unwrap();
        let material = token_material(&token, "sessionToken").unwrap();
        assert_eq!(material.id_hex, f["expect"]["idHex"].as_str().unwrap());
        assert_eq!(
            hex::encode(material.auth_key),
            f["expect"]["authKeyHex"].as_str().unwrap()
        );
        assert_eq!(
            hex::encode(material.bundle_key),
            f["expect"]["bundleKeyHex"].as_str().unwrap()
        );
    }

    #[test]
    fn client_state_matches_fixture() {
        let f = fixture("crypto-client-state-bytes-kb-zero.json");
        let kb = hex::decode(f["input"]["kbHex"].as_str().unwrap()).unwrap();
        assert_eq!(
            hex::encode(client_state_bytes(&kb)),
            f["expect"]["stateHex"].as_str().unwrap()
        );
        assert_eq!(
            client_state_b64url(&kb),
            f["expect"]["stateBase64Url"].as_str().unwrap()
        );
    }

    #[test]
    fn unbundle_matches_account_keys_fixture() {
        let f = fixture("crypto-unbundle-account-keys.json");
        let bundle_key = hex::decode(f["input"]["bundleKeyHex"].as_str().unwrap()).unwrap();
        let namespace = f["input"]["namespace"].as_str().unwrap();
        let payload = hex::decode(f["input"]["payloadHex"].as_str().unwrap()).unwrap();
        let plain = unbundle(&bundle_key, namespace, &payload).unwrap();
        assert_eq!(
            String::from_utf8(plain).unwrap(),
            f["expect"]["plaintextUtf8"].as_str().unwrap()
        );
    }

    #[test]
    fn unbundle_rejects_short_and_tampered_payloads() {
        let f = fixture("crypto-unbundle-account-keys.json");
        let bundle_key = hex::decode(f["input"]["bundleKeyHex"].as_str().unwrap()).unwrap();
        let payload = hex::decode(f["input"]["payloadHex"].as_str().unwrap()).unwrap();

        match unbundle(&bundle_key, "account/keys", &payload[..31]) {
            Err(SyncError::Crypto(msg)) => assert_eq!(msg, "bundle too short"),
            other => panic!("expected bundle too short, got {other:?}"),
        }
        let mut tampered = payload.clone();
        let first = tampered[0];
        tampered[0] = first ^ 0xff;
        match unbundle(&bundle_key, "account/keys", &tampered) {
            Err(SyncError::Crypto(msg)) => assert_eq!(msg, "bundle hmac mismatch"),
            other => panic!("expected bundle hmac mismatch, got {other:?}"),
        }
    }

    #[test]
    fn bso_envelope_valid_fixture() {
        let f = fixture("crypto-bso-envelope-valid.json");
        let enc = hex::decode(f["input"]["encryptionKeyHex"].as_str().unwrap()).unwrap();
        let mac = hex::decode(f["input"]["hmacKeyHex"].as_str().unwrap()).unwrap();
        let bundle = KeyBundle::from_parts(enc, mac).unwrap();
        let envelope = f["input"]["envelope"].to_string();

        let plain = decrypt_bso(&envelope, &bundle).unwrap();
        assert_eq!(
            String::from_utf8(plain).unwrap(),
            f["expect"]["plaintextUtf8"].as_str().unwrap()
        );

        // Re-encrypting the plaintext with the fixture IV reproduces the exact ciphertext.
        let iv_b64 = f["input"]["envelope"]["IV"].as_str().unwrap();
        let iv_vec = STANDARD.decode(iv_b64).unwrap();
        let mut iv = [0u8; 16];
        iv.copy_from_slice(&iv_vec);
        let rebuilt: Value = serde_json::from_str(
            &encrypt_bso_with_iv(
                f["expect"]["plaintextUtf8"].as_str().unwrap().as_bytes(),
                &bundle,
                iv,
            )
            .unwrap(),
        )
        .unwrap();
        assert_eq!(
            rebuilt["ciphertext"].as_str().unwrap(),
            f["expect"]["recomputedCiphertext"].as_str().unwrap()
        );
        assert_eq!(rebuilt["hmac"], f["input"]["envelope"]["hmac"]);
    }

    #[test]
    fn bso_envelope_tampered_hmac_fixture() {
        let f = fixture("crypto-bso-envelope-tampered-hmac.json");
        let enc = hex::decode(f["input"]["encryptionKeyHex"].as_str().unwrap()).unwrap();
        let mac = hex::decode(f["input"]["hmacKeyHex"].as_str().unwrap()).unwrap();
        let bundle = KeyBundle::from_parts(enc, mac).unwrap();
        let envelope = f["input"]["envelope"].to_string();
        match decrypt_bso(&envelope, &bundle) {
            Err(SyncError::Crypto(msg)) => {
                assert_eq!(msg, f["expect"]["error"].as_str().unwrap())
            }
            other => panic!("expected hmac mismatch, got {other:?}"),
        }
    }

    #[test]
    fn bso_roundtrip_and_geometry_errors() {
        let bundle = KeyBundle::from_kb(&[7u8; 32]).unwrap();
        let envelope = encrypt_bso(br#"{"hello":"zen"}"#, &bundle).unwrap();
        let plain = decrypt_bso(&envelope, &bundle).unwrap();
        assert_eq!(plain, br#"{"hello":"zen"}"#);

        // Tampered ciphertext must fail the HMAC check before decryption.
        let mut v: Value = serde_json::from_str(&envelope).unwrap();
        v["ciphertext"] = Value::String("PEaCEZeS0kJ46CWznfkBiR==".into());
        match decrypt_bso(&v.to_string(), &bundle) {
            Err(SyncError::Crypto(msg)) => assert_eq!(msg, "bso hmac mismatch"),
            other => panic!("expected hmac mismatch, got {other:?}"),
        }

        // Valid HMAC with wrong IV length → bso iv length.
        let mut iv8 = [0u8; 8];
        iv8[0] = 1;
        let ct_b64 = "PEaCEZeS0kJ46CWznfkBiQ==";
        let mac = hex::encode(hmac_sha256(&bundle.mac_key, ct_b64.as_bytes()));
        let bad_iv = serde_json::json!({
            "ciphertext": ct_b64,
            "IV": STANDARD.encode(iv8),
            "hmac": mac,
        });
        match decrypt_bso(&bad_iv.to_string(), &bundle) {
            Err(SyncError::Crypto(msg)) => assert_eq!(msg, "bso iv length"),
            other => panic!("expected bso iv length, got {other:?}"),
        }

        // Valid HMAC and IV, ciphertext not a block multiple → bso ciphertext length.
        let bad_ct = "AAAA";
        let mac = hex::encode(hmac_sha256(&bundle.mac_key, bad_ct.as_bytes()));
        let bad_ct_env = serde_json::json!({
            "ciphertext": bad_ct,
            "IV": STANDARD.encode([0u8; 16]),
            "hmac": mac,
        });
        match decrypt_bso(&bad_ct_env.to_string(), &bundle) {
            Err(SyncError::Crypto(msg)) => assert_eq!(msg, "bso ciphertext length"),
            other => panic!("expected bso ciphertext length, got {other:?}"),
        }

        // Invalid base64 → bso base64 (after a valid HMAC over the string).
        let not_b64 = "!!!not-base64!!!";
        let mac = hex::encode(hmac_sha256(&bundle.mac_key, not_b64.as_bytes()));
        let bad_b64 = serde_json::json!({
            "ciphertext": not_b64,
            "IV": STANDARD.encode([0u8; 16]),
            "hmac": mac,
        });
        match decrypt_bso(&bad_b64.to_string(), &bundle) {
            Err(SyncError::Crypto(msg)) => assert_eq!(msg, "bso base64"),
            other => panic!("expected bso base64, got {other:?}"),
        }
    }

    #[test]
    fn scoped_keys_jwe_vector_decrypts_to_kb() {
        // Independently generated with Node's WebCrypto (P-256 ECDH +
        // AES-256-GCM + Concat KDF) — see jwe-scoped-keys.json.
        let f = fixture("jwe-scoped-keys.json");
        let d = URL_SAFE_NO_PAD
            .decode(f["recipientPrivateD"].as_str().unwrap())
            .unwrap();
        let flow = ScopedKeysFlow::from_secret_bytes(&d).unwrap();
        let jwe = f["jwe"].as_str().unwrap();
        let key = decrypt_scoped_key(&flow, jwe, "https://identity.mozilla.com/apps/oldsync")
            .unwrap();
        assert_eq!(hex::encode(&key.key_bytes), f["expectKbHex"].as_str().unwrap());
        assert_eq!(key.kid.as_deref(), Some(f["expectKid"].as_str().unwrap()));
        assert_eq!(key.kty, "oct");
    }

    #[test]
    fn jwe_tampering_and_wrong_key_are_rejected() {
        let f = fixture("jwe-scoped-keys.json");
        let d = URL_SAFE_NO_PAD
            .decode(f["recipientPrivateD"].as_str().unwrap())
            .unwrap();
        let flow = ScopedKeysFlow::from_secret_bytes(&d).unwrap();
        let jwe = f["jwe"].as_str().unwrap();

        let parts: Vec<&str> = jwe.split('.').collect();
        // Flip a character in the ciphertext segment.
        let mut ct = parts[3].to_string();
        let repl = if ct.starts_with('A') { 'B' } else { 'A' };
        ct.replace_range(0..1, &repl.to_string());
        let tampered = format!("{}.{}.{}.{}.{}", parts[0], parts[1], parts[2], ct, parts[4]);
        assert!(flow.decrypt_jwe(&tampered).is_err());

        let other = ScopedKeysFlow::from_secret_bytes(&[9u8; 32]).unwrap();
        assert!(other.decrypt_jwe(jwe).is_err());
    }

    #[test]
    fn hex_helpers_report_invalid_hex() {
        assert_eq!(unhex("zz").unwrap_err().to_string(), "crypto error: invalid hex");
        assert_eq!(unhex("abc").unwrap_err().to_string(), "crypto error: invalid hex");
        assert_eq!(unhex(" 00ff ").unwrap(), vec![0x00, 0xff]);
    }
}
