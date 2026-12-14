//! The chain keys: four independent 32-byte keys derived from the seed with HKDF-SHA256.

use hkdf::Hkdf;
use hmac::{Hmac, KeyInit, Mac};
use sha2::Sha256;

use crate::{SyncCode, hex};

/// The HKDF salt, and the prefix of every record's associated data.
pub(crate) const DOMAIN: &[u8] = b"notae-sync v1";

/// The keys of one chain, the same on every device that holds its [`SyncCode`].
///
/// The server learns the chain id and the auth token; neither reveals the id key or the
/// encryption key.
#[derive(Clone)]
pub struct ChainKeys {
    pub(crate) chain_id: [u8; 32],
    auth_token: [u8; 32],
    id_key: [u8; 32],
    pub(crate) encrypt_key: [u8; 32],
}

impl ChainKeys {
    /// Derives the keys: HKDF-SHA256 with the seed as input key material, `notae-sync v1` as
    /// salt and `chain-id`, `auth`, `record-id`, `encrypt` as the four `info` strings.
    pub fn derive(code: &SyncCode) -> Self {
        let seed = code.seed();
        Self {
            chain_id: expand(DOMAIN, seed, b"chain-id"),
            auth_token: expand(DOMAIN, seed, b"auth"),
            id_key: expand(DOMAIN, seed, b"record-id"),
            encrypt_key: expand(DOMAIN, seed, b"encrypt"),
        }
    }

    /// The chain's public name in URLs (64 hex).
    pub fn chain_id(&self) -> String {
        hex::encode(&self.chain_id)
    }

    /// The bearer token for `Authorization: Bearer <token>` (64 hex).
    pub fn auth_token(&self) -> String {
        hex::encode(&self.auth_token)
    }

    /// The record id of a record (64 hex): `HMAC-SHA256(id key, kind || 0x00 || natural key)`.
    /// Every device computes the same id; the server cannot tell the kind or the key from it.
    pub fn record_id(&self, kind: &str, natural_key: &str) -> String {
        // HMAC takes a key of any length, so this cannot fail; the fallback keeps the panic policy.
        let Ok(mut mac) = <Hmac<Sha256> as KeyInit>::new_from_slice(&self.id_key) else {
            return String::new();
        };
        mac.update(kind.as_bytes());
        mac.update(&[0]);
        mac.update(natural_key.as_bytes());
        hex::encode(&mac.finalize().into_bytes())
    }
}

impl std::fmt::Debug for ChainKeys {
    // Only the chain id is public.
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        f.debug_struct("ChainKeys")
            .field("chain_id", &self.chain_id())
            .finish_non_exhaustive()
    }
}

/// One 32-byte HKDF-SHA256 output.
fn expand(salt: &[u8], ikm: &[u8], info: &[u8]) -> [u8; 32] {
    let mut okm = [0u8; 32];
    // 32 bytes is far below HKDF-SHA256's limit of 255 × 32, so `expand` cannot fail.
    let _ = Hkdf::<Sha256>::new(Some(salt), ikm).expand(info, &mut okm);
    okm
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn hkdf_matches_rfc_5869_case_1() {
        let ikm = [0x0b; 22];
        let salt: Vec<u8> = (0x00..=0x0c).collect();
        let info: Vec<u8> = (0xf0..=0xf9).collect();
        // The first 32 of the RFC's 42 output bytes.
        assert_eq!(
            hex::encode(&expand(&salt, &ikm, &info)),
            "3cb25f25faacd57a90434f64d0362f2a2d2d0a90cf1a5a4c5db02d56ecc4c5bf"
        );
    }

    #[test]
    fn keys_of_the_zero_seed() {
        // Computed independently with Python's hmac and hashlib.
        let keys = ChainKeys::derive(&SyncCode::from_seed([0; 32]));
        assert_eq!(
            keys.chain_id(),
            "4ba11f706df0d491add12cc5a551bf30b8b2cca1c8d2f3eab53d6939cba71831"
        );
        assert_eq!(
            keys.auth_token(),
            "568b6685e3a8fa9154450094ec83054f36c0de4ccff2e6c2b33079f40dd1a58e"
        );
        assert_eq!(
            hex::encode(&keys.id_key),
            "c2b2c4e827bc5bab1807fec022fd8eb8d890e0a8f2f56e50306d3cb4d6851904"
        );
        assert_eq!(
            hex::encode(&keys.encrypt_key),
            "689a3876fea24c8a9b81664b803f430cd46842b66237af4934a04e318ff08d50"
        );
        assert_eq!(
            keys.record_id("favorite", "abc"),
            "60a581adbc7152fc4e3d19dcd1fb48944c43a770a19cb2ef58be77a42d04d18b"
        );
    }

    #[test]
    fn record_ids_are_stable_and_separated() {
        let keys = ChainKeys::derive(&SyncCode::from_seed([7; 32]));
        let id = keys.record_id("set", "ab");
        assert_eq!(id.len(), 64);
        assert_eq!(id, keys.record_id("set", "ab"));
        assert_ne!(id, keys.record_id("seta", "b"));
        assert_ne!(id, keys.record_id("score_note", "ab"));
        let other = ChainKeys::derive(&SyncCode::from_seed([8; 32]));
        assert_ne!(id, other.record_id("set", "ab"));
    }

    #[test]
    fn debug_hides_the_secrets() {
        let keys = ChainKeys::derive(&SyncCode::from_seed([0; 32]));
        let text = format!("{keys:?} {:?}", SyncCode::from_seed([0; 32]));
        assert!(!text.contains(&keys.auth_token()));
        assert!(text.contains(&keys.chain_id()));
    }
}
