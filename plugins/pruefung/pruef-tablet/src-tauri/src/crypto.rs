//! Cryptographic primitives for the Tablet-App:
//! - Argon2id master key derivation (m=65536 KiB, t=3, p=1)
//! - AES-256-GCM authenticated encryption for SQLite payloads, credentials, and photo vault
//! - Exponential lockout backoff on wrong master password attempts
//! - Biometric / site-timeout session management (8h master re-auth, configurable 15/30/60 min site timeout)

use aes_gcm::{
    aead::{Aead, KeyInit},
    Aes256Gcm, Nonce,
};
use argon2::{Algorithm, Argon2, Params, Version};
use chrono::{DateTime, Duration, Utc};
use rand::RngCore;
use serde::{Deserialize, Serialize};
use sha2::{Digest, Sha256};
use thiserror::Error;
use zeroize::{Zeroize, ZeroizeOnDrop};

#[derive(Debug, Error)]
pub enum CryptoError {
    #[error("Passwort gesperrt – bitte noch {0} Sekunden warten")]
    LockedOut(i64),
    #[error("Ungültiges Masterpasswort oder beschädigter Chiffretext")]
    InvalidSecret,
    #[error("KDF-Fehler: {0}")]
    Kdf(String),
    #[error("Verschlüsselungsfehler: {0}")]
    Cipher(String),
    #[error("Masterpasswort zu kurz (mindestens 10 Zeichen erforderlich)")]
    WeakPassword,
}

#[derive(Clone, Zeroize, ZeroizeOnDrop)]
pub struct VaultKey([u8; 32]);

impl VaultKey {
    pub fn from_bytes(bytes: [u8; 32]) -> Self {
        Self(bytes)
    }

    pub fn as_bytes(&self) -> &[u8; 32] {
        &self.0
    }
}

/// Encrypted envelope stored on disk or in SQLite (nonce || ciphertext+tag).
#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct EncryptedBlob {
    pub version: u8,
    pub nonce_b64: String,
    pub ciphertext_b64: String,
}

/// Argon2id parameters persisted alongside the password verification tag.
#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct KdfHeader {
    pub salt_b64: String,
    pub memory_kib: u32,
    pub iterations: u32,
    pub parallelism: u32,
    /// Encrypted known sentinel used to verify master password without storing the key.
    pub verifier: EncryptedBlob,
    /// Optional Android Keystore wrapped vault key (for BiometricPrompt quick-unlock).
    pub keystore_wrapped_key_b64: Option<String>,
}

const VERIFIER_SENTINEL: &[u8] = b"OPENYABS_PRUEF_VAULT_V1_OK";

/// Derives a 256-bit key using Argon2id.
pub fn derive_key_argon2id(
    password: &str,
    salt: &[u8],
    memory_kib: u32,
    iterations: u32,
    parallelism: u32,
) -> Result<VaultKey, CryptoError> {
    let params = Params::new(memory_kib, iterations, parallelism, Some(32))
        .map_err(|e| CryptoError::Kdf(e.to_string()))?;
    let argon2 = Argon2::new(Algorithm::Argon2id, Version::V0x13, params);
    let mut key = [0u8; 32];
    argon2
        .hash_password_into(password.as_bytes(), salt, &mut key)
        .map_err(|e| CryptoError::Kdf(e.to_string()))?;
    Ok(VaultKey(key))
}

pub fn create_kdf_header(password: &str) -> Result<(KdfHeader, VaultKey), CryptoError> {
    create_kdf_header_with_params(password, 65_536, 3, 1)
}

pub fn create_kdf_header_with_params(
    password: &str,
    memory_kib: u32,
    iterations: u32,
    parallelism: u32,
) -> Result<(KdfHeader, VaultKey), CryptoError> {
    if password.chars().count() < 10 {
        return Err(CryptoError::WeakPassword);
    }
    let mut salt = [0u8; 16];
    rand::thread_rng().fill_bytes(&mut salt);
    let key = derive_key_argon2id(password, &salt, memory_kib, iterations, parallelism)?;
    let verifier = encrypt_bytes(&key, VERIFIER_SENTINEL, b"vault-verifier")?;
    let header = KdfHeader {
        salt_b64: base64::Engine::encode(&base64::engine::general_purpose::STANDARD, salt),
        memory_kib,
        iterations,
        parallelism,
        verifier,
        keystore_wrapped_key_b64: None,
    };
    Ok((header, key))
}

/// Checks that `key` is the vault key of `header` (e.g. a key unwrapped via Android
/// Keystore + BiometricPrompt), using the encrypted verifier.
pub fn verify_key(header: &KdfHeader, key: &VaultKey) -> Result<(), CryptoError> {
    let plain = decrypt_bytes(key, &header.verifier, b"vault-verifier")?;
    if plain.as_slice() != VERIFIER_SENTINEL {
        return Err(CryptoError::InvalidSecret);
    }
    Ok(())
}

pub fn verify_and_unlock(header: &KdfHeader, password: &str) -> Result<VaultKey, CryptoError> {
    let salt = base64::Engine::decode(&base64::engine::general_purpose::STANDARD, &header.salt_b64)
        .map_err(|_| CryptoError::InvalidSecret)?;
    let key = derive_key_argon2id(
        password,
        &salt,
        header.memory_kib,
        header.iterations,
        header.parallelism,
    )?;
    let plain = decrypt_bytes(&key, &header.verifier, b"vault-verifier")?;
    if plain.as_slice() != VERIFIER_SENTINEL {
        return Err(CryptoError::InvalidSecret);
    }
    Ok(key)
}

pub fn encrypt_bytes(
    key: &VaultKey,
    plaintext: &[u8],
    aad: &[u8],
) -> Result<EncryptedBlob, CryptoError> {
    let cipher = Aes256Gcm::new_from_slice(key.as_bytes())
        .map_err(|e| CryptoError::Cipher(e.to_string()))?;
    let mut nonce_bytes = [0u8; 12];
    rand::thread_rng().fill_bytes(&mut nonce_bytes);
    let nonce = Nonce::from_slice(&nonce_bytes);
    let payload = aes_gcm::aead::Payload {
        msg: plaintext,
        aad,
    };
    let ciphertext = cipher
        .encrypt(nonce, payload)
        .map_err(|e| CryptoError::Cipher(e.to_string()))?;
    Ok(EncryptedBlob {
        version: 1,
        nonce_b64: base64::Engine::encode(&base64::engine::general_purpose::STANDARD, nonce_bytes),
        ciphertext_b64: base64::Engine::encode(
            &base64::engine::general_purpose::STANDARD,
            ciphertext,
        ),
    })
}

pub fn decrypt_bytes(
    key: &VaultKey,
    blob: &EncryptedBlob,
    aad: &[u8],
) -> Result<Vec<u8>, CryptoError> {
    let cipher = Aes256Gcm::new_from_slice(key.as_bytes())
        .map_err(|e| CryptoError::Cipher(e.to_string()))?;
    let nonce_bytes =
        base64::Engine::decode(&base64::engine::general_purpose::STANDARD, &blob.nonce_b64)
            .map_err(|_| CryptoError::InvalidSecret)?;
    if nonce_bytes.len() != 12 {
        return Err(CryptoError::InvalidSecret);
    }
    let ciphertext = base64::Engine::decode(
        &base64::engine::general_purpose::STANDARD,
        &blob.ciphertext_b64,
    )
    .map_err(|_| CryptoError::InvalidSecret)?;
    let payload = aes_gcm::aead::Payload {
        msg: &ciphertext,
        aad,
    };
    cipher
        .decrypt(Nonce::from_slice(&nonce_bytes), payload)
        .map_err(|_| CryptoError::InvalidSecret)
}

pub fn sha256_hex(data: &[u8]) -> String {
    let mut hasher = Sha256::new();
    hasher.update(data);
    hex::encode(hasher.finalize())
}

/// Exponential lockout tracker for failed master password attempts (Spec §4.2).
/// Attempts 1..=3: no delay; 4: 15s; 5: 60s; 6: 300s; 7+: 900s.
#[derive(Debug, Clone, Default, Serialize, Deserialize)]
pub struct LockoutState {
    pub failed_attempts: u32,
    pub locked_until: Option<DateTime<Utc>>,
}

impl LockoutState {
    pub fn check(&self, now: DateTime<Utc>) -> Result<(), CryptoError> {
        if let Some(until) = self.locked_until {
            if now < until {
                let remaining = (until - now).num_seconds().max(1);
                return Err(CryptoError::LockedOut(remaining));
            }
        }
        Ok(())
    }

    pub fn record_failure(&mut self, now: DateTime<Utc>) {
        self.failed_attempts = self.failed_attempts.saturating_add(1);
        let delay_secs = match self.failed_attempts {
            0..=3 => 0,
            4 => 15,
            5 => 60,
            6 => 300,
            _ => 900,
        };
        if delay_secs > 0 {
            self.locked_until = Some(now + Duration::seconds(delay_secs));
        }
    }

    pub fn record_success(&mut self) {
        self.failed_attempts = 0;
        self.locked_until = None;
    }
}

/// Site-usability unlock policy (Spec §4.2):
/// - Full master password required after restart or >= 8h inactivity
/// - BiometricPrompt quick-unlock allowed during active inspection within site timeout (15/30/60 min)
#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct SessionPolicy {
    pub site_timeout_minutes: i64,
    pub master_reauth_hours: i64,
    pub last_master_unlock: Option<DateTime<Utc>>,
    pub last_activity: Option<DateTime<Utc>>,
    pub biometric_enabled: bool,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
pub enum UnlockRequirement {
    Unlocked,
    BiometricAllowed,
    MasterPasswordRequired,
}

impl Default for SessionPolicy {
    fn default() -> Self {
        Self {
            site_timeout_minutes: 30,
            master_reauth_hours: 8,
            last_master_unlock: None,
            last_activity: None,
            biometric_enabled: true,
        }
    }
}

impl SessionPolicy {
    pub fn evaluate(&self, now: DateTime<Utc>) -> UnlockRequirement {
        let Some(master_at) = self.last_master_unlock else {
            return UnlockRequirement::MasterPasswordRequired;
        };
        if now - master_at >= Duration::hours(self.master_reauth_hours) {
            return UnlockRequirement::MasterPasswordRequired;
        }
        let Some(act) = self.last_activity else {
            return UnlockRequirement::MasterPasswordRequired;
        };
        if now - act < Duration::minutes(self.site_timeout_minutes) {
            return UnlockRequirement::Unlocked;
        }
        if self.biometric_enabled {
            UnlockRequirement::BiometricAllowed
        } else {
            UnlockRequirement::MasterPasswordRequired
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn argon2id_and_aes_gcm_roundtrip_and_tamper_detection() {
        let (header, key) = create_kdf_header_with_params("Baustelle#2026!", 1024, 1, 1).unwrap();
        let unlocked = verify_and_unlock(&header, "Baustelle#2026!").unwrap();
        assert_eq!(key.as_bytes(), unlocked.as_bytes());
        assert!(verify_and_unlock(&header, "FalschesPasswort1").is_err());

        let enc = encrypt_bytes(&unlocked, b"sensitive-inspection-data", b"order:123").unwrap();
        let dec = decrypt_bytes(&unlocked, &enc, b"order:123").unwrap();
        assert_eq!(dec, b"sensitive-inspection-data");
        // Wrong AAD must fail authentication
        assert!(decrypt_bytes(&unlocked, &enc, b"order:999").is_err());
    }

    #[test]
    fn rejects_weak_master_password() {
        assert!(matches!(
            create_kdf_header_with_params("short", 1024, 1, 1),
            Err(CryptoError::WeakPassword)
        ));
    }

    #[test]
    fn exponential_lockout_backoff() {
        let mut state = LockoutState::default();
        let t0 = Utc::now();
        for _ in 0..3 {
            state.record_failure(t0);
            assert!(state.check(t0).is_ok());
        }
        // 4th failure triggers 15s lockout
        state.record_failure(t0);
        assert!(matches!(state.check(t0), Err(CryptoError::LockedOut(15))));
        assert!(state.check(t0 + Duration::seconds(16)).is_ok());

        // 5th failure triggers 60s lockout
        state.record_failure(t0 + Duration::seconds(16));
        assert!(matches!(
            state.check(t0 + Duration::seconds(16)),
            Err(CryptoError::LockedOut(60))
        ));

        state.record_success();
        assert_eq!(state.failed_attempts, 0);
        assert!(state.check(t0).is_ok());
    }

    #[test]
    fn biometric_site_timeout_and_8h_master_reauth() {
        let t0 = Utc::now();
        let policy = SessionPolicy {
            site_timeout_minutes: 30,
            master_reauth_hours: 8,
            last_master_unlock: Some(t0),
            last_activity: Some(t0),
            biometric_enabled: true,
        };
        assert_eq!(policy.evaluate(t0 + Duration::minutes(10)), UnlockRequirement::Unlocked);
        assert_eq!(
            policy.evaluate(t0 + Duration::minutes(35)),
            UnlockRequirement::BiometricAllowed
        );
        assert_eq!(
            policy.evaluate(t0 + Duration::hours(8)),
            UnlockRequirement::MasterPasswordRequired
        );
    }
}
