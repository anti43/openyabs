//! QR onboarding payload decoder (`YABSPRUEF1:<base64url>`), expiry check,
//! and CSPRNG 256-bit `device_token` generator for atomic device activation.

use base64::{engine::general_purpose::URL_SAFE_NO_PAD, Engine};
use chrono::{DateTime, Utc};
use rand::RngCore;
use serde::{Deserialize, Serialize};
use thiserror::Error;

use crate::crypto::sha256_hex;

pub const QR_PREFIX: &str = "YABSPRUEF1:";

#[derive(Debug, Error)]
pub enum QrError {
    #[error("Ungültiges QR-Format (erwartet Präfix YABSPRUEF1:)")]
    InvalidPrefix,
    #[error("QR-Base64-Dekodierung fehlgeschlagen: {0}")]
    Base64(String),
    #[error("QR-JSON ungültig: {0}")]
    Json(String),
    #[error("Nicht unterstützte QR-Version: {0}")]
    UnsupportedVersion(u8),
    #[error("QR-Setup-Token ist abgelaufen (Ablauf: {0})")]
    Expired(String),
    #[error("Ungültiger Bridge-Typ: {0}")]
    InvalidBridgeType(String),
    #[error("CA-Zertifikat / Pin fehlt im QR-Code (TLS verify-full Pflicht)")]
    MissingCaPin,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
pub struct QrSetupPayload {
    pub v: u8,
    pub bt: String, // "postgres" | "mysql"
    pub h: String,
    pub p: u16,
    pub db: String,
    pub m: String, // "mode1" | "mode2"
    pub u: String,
    pub pw: String,
    pub did: String,
    pub st: String,
    pub exp: String,
    pub ca: String,
}

impl QrSetupPayload {
    pub fn decode(raw: &str, now: DateTime<Utc>) -> Result<Self, QrError> {
        let trimmed = raw.trim();
        let encoded = trimmed
            .strip_prefix(QR_PREFIX)
            .ok_or(QrError::InvalidPrefix)?;
        let bytes = URL_SAFE_NO_PAD
            .decode(encoded)
            .map_err(|e| QrError::Base64(e.to_string()))?;
        let payload: Self =
            serde_json::from_slice(&bytes).map_err(|e| QrError::Json(e.to_string()))?;
        if payload.v != 1 {
            return Err(QrError::UnsupportedVersion(payload.v));
        }
        if payload.bt != "postgres" && payload.bt != "mysql" {
            return Err(QrError::InvalidBridgeType(payload.bt.clone()));
        }
        if payload.ca.trim().is_empty() {
            return Err(QrError::MissingCaPin);
        }
        let expires = DateTime::parse_from_rfc3339(&payload.exp)
            .map_err(|e| QrError::Json(format!("Ungültiges Ablaufdatum: {e}")))?
            .with_timezone(&Utc);
        if now >= expires {
            return Err(QrError::Expired(payload.exp.clone()));
        }
        Ok(payload)
    }
}

/// Generates a fresh 256-bit CSPRNG token (base64url) and its lowercase hex SHA-256 hash.
pub fn generate_device_token() -> (String, String) {
    let mut bytes = [0u8; 32];
    rand::thread_rng().fill_bytes(&mut bytes);
    let token = URL_SAFE_NO_PAD.encode(bytes);
    let hash = sha256_hex(token.as_bytes());
    (token, hash)
}

#[cfg(test)]
mod tests {
    use super::*;
    use chrono::Duration;

    fn sample_qr(exp: DateTime<Utc>) -> String {
        let p = QrSetupPayload {
            v: 1,
            bt: "postgres".into(),
            h: "bridge.internal".into(),
            p: 5432,
            db: "pruef_bridge".into(),
            m: "mode2".into(),
            u: "pruef_bridge_tablet".into(),
            pw: "transport-secret".into(),
            did: "0193f1a0-0000-7000-8000-000000000001".into(),
            st: "setup-token-32bytes".into(),
            exp: exp.to_rfc3339(),
            ca: "sha256:abcdef0123456789".into(),
        };
        let json = serde_json::to_vec(&p).unwrap();
        format!("{}{}", QR_PREFIX, URL_SAFE_NO_PAD.encode(json))
    }

    #[test]
    fn decodes_valid_qr_and_rejects_expired() {
        let now = Utc::now();
        let valid_qr = sample_qr(now + Duration::minutes(15));
        let parsed = QrSetupPayload::decode(&valid_qr, now).unwrap();
        assert_eq!(parsed.bt, "postgres");
        assert_eq!(parsed.h, "bridge.internal");

        let expired_qr = sample_qr(now - Duration::minutes(1));
        assert!(matches!(
            QrSetupPayload::decode(&expired_qr, now),
            Err(QrError::Expired(_))
        ));
    }

    #[test]
    fn generates_unique_256bit_device_tokens() {
        let (t1, h1) = generate_device_token();
        let (t2, h2) = generate_device_token();
        assert_ne!(t1, t2);
        assert_ne!(h1, h2);
        assert_eq!(h1.len(), 64);
        assert_eq!(sha256_hex(t1.as_bytes()), h1);
    }
}
