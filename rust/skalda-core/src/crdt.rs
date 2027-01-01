//! CRDT sync engine compatible with Windows R3 (`yrs` 0.24) + Noise protocol metadata (`snow` 0.10).

use base64::{engine::general_purpose::STANDARD as B64, Engine as _};
use serde::{Deserialize, Serialize};
use yrs::{updates::decoder::Decode, Doc, GetString, ReadTxn, StateVector, Text, Transact, Update};

pub const NOISE_PROTOCOL_NAME: &str = "Noise_XX_25519_ChaChaPoly_BLAKE2s";
const MAX_UPDATE_BYTES: usize = 8 * 1024 * 1024;

#[derive(Clone, Debug, Serialize, Deserialize)]
pub struct CrdtMergeResult {
    pub ok: bool,
    pub text: String,
    pub update_base64: String,
    pub error: Option<String>,
}

/// Encodes plain UTF-8 text into a fresh Yrs v1 update (base64).
pub fn encode_text_update(text: &str) -> String {
    let doc = Doc::new();
    let body = doc.get_or_insert_text("text");
    {
        let mut tx = doc.transact_mut();
        body.insert(&mut tx, 0, text);
    }
    let bytes = doc.transact().encode_state_as_update_v1(&StateVector::default());
    B64.encode(bytes)
}

/// Merges two Yrs v1 state updates (base64) deterministically — byte-compatible with Windows R3 `sharing.rs`.
pub fn merge_updates(base_b64: &str, remote_b64: &str) -> CrdtMergeResult {
    let doc = Doc::new();
    let body = doc.get_or_insert_text("text");

    for (label, encoded) in [("base", base_b64), ("remote", remote_b64)] {
        if encoded.trim().is_empty() {
            continue;
        }
        let bytes = match B64.decode(encoded.trim()) {
            Ok(b) if b.len() <= MAX_UPDATE_BYTES => b,
            Ok(_) => {
                return CrdtMergeResult {
                    ok: false,
                    text: String::new(),
                    update_base64: String::new(),
                    error: Some(format!("{label} CRDT update exceeds 8 MiB limit")),
                };
            }
            Err(e) => {
                return CrdtMergeResult {
                    ok: false,
                    text: String::new(),
                    update_base64: String::new(),
                    error: Some(format!("invalid {label} base64: {e}")),
                };
            }
        };
        let update = match Update::decode_v1(&bytes) {
            Ok(u) => u,
            Err(e) => {
                return CrdtMergeResult {
                    ok: false,
                    text: String::new(),
                    update_base64: String::new(),
                    error: Some(format!("invalid {label} yrs update: {e}")),
                };
            }
        };
        let mut tx = doc.transact_mut();
        if let Err(e) = tx.apply_update(update) {
            return CrdtMergeResult {
                ok: false,
                text: String::new(),
                update_base64: String::new(),
                error: Some(format!("yrs apply_update failed for {label}: {e}")),
            };
        }
    }

    let txn = doc.transact();
    let merged_text = body.get_string(&txn);
    let merged_bytes = txn.encode_state_as_update_v1(&StateVector::default());
    CrdtMergeResult {
        ok: true,
        text: merged_text,
        update_base64: B64.encode(merged_bytes),
        error: None,
    }
}

/// Validates that `snow` Noise_XX_25519_ChaChaPoly_BLAKE2s is available on this platform.
pub fn noise_ready() -> bool {
    NOISE_PROTOCOL_NAME
        .parse::<snow::params::NoiseParams>()
        .map(|params| snow::Builder::new(params).generate_keypair().is_ok())
        .unwrap_or(false)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn merges_yrs_updates_and_noise_params_parse() {
        let a = encode_text_update("Hello ");
        let b = encode_text_update("Skalda!");
        let merged = merge_updates(&a, &b);
        assert!(merged.ok);
        assert!(merged.text.contains("Hello ") && merged.text.contains("Skalda!"));
        assert!(noise_ready());
    }
}
