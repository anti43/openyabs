//! Tablet service: everything the app UI needs from the Rust core, as plain async methods
//! without Tauri types (the Tauri shell in `shell.rs` only forwards to these).
//!
//! SECURITY: the vault key exists only in memory while unlocked; database passwords and the
//! device token never leave this module. On disk there are only the Argon2id header (salt,
//! parameters, encrypted verifier), the lockout counter and the encrypted store.

use std::fs;
use std::path::{Path, PathBuf};
use std::sync::Arc;

use chrono::{DateTime, Duration, Utc};
use serde::{Deserialize, Serialize};
use thiserror::Error;
use tokio::sync::Mutex;

use crate::bridge::mysql::MysqlBridgeClient;
use crate::bridge::postgres::PostgresBridgeClient;
use crate::bridge::sync::{
    activate_tablet_from_qr, reserve_order_for_capture, sync_order_intermediate,
    upload_and_finalize_order, SyncError, DEFAULT_CHUNK_SIZE,
};
use crate::bridge::{BridgeClient, BridgeError, BridgeInstrument, FinalizeOutcome};
use crate::crypto::{
    create_kdf_header, verify_and_unlock, verify_key, CryptoError, KdfHeader, LockoutState, VaultKey,
};
use crate::qr::{QrError, QrSetupPayload};
use crate::storage::{EncryptedLocalStore, LocalOrderEntry, StorageError, StoredBridgeCredentials};

const KDF_HEADER_FILE: &str = "kdf_header.json";
const LOCKOUT_FILE: &str = "lockout.json";
/// Biometric unlock only within this time after the last master password entry, and never
/// after an app restart (the time is kept in memory only).
const MASTER_REAUTH_HOURS: i64 = 8;
/// Largest photo / thermal image the tablet accepts.
const MAX_ATTACHMENT_BYTES: usize = 25 * 1024 * 1024;
const ATTACHMENT_KINDS: [&str; 3] = ["photo", "thermography", "signature"];

#[derive(Debug, Error)]
pub enum ServiceError {
    #[error("Tablet ist bereits eingerichtet")]
    AlreadyConfigured,
    #[error("Tablet ist noch nicht eingerichtet")]
    NotConfigured,
    #[error("App ist gesperrt – bitte entsperren")]
    Locked,
    #[error("{0}")]
    Crypto(#[from] CryptoError),
    #[error("QR-Fehler: {0}")]
    Qr(#[from] QrError),
    #[error("{0}")]
    Sync(#[from] SyncError),
    #[error("{0}")]
    Bridge(#[from] BridgeError),
    #[error("Speicherfehler: {0}")]
    Storage(#[from] StorageError),
    #[error("Dateifehler: {0}")]
    Io(#[from] std::io::Error),
    #[error("Datenfehler: {0}")]
    Json(#[from] serde_json::Error),
    #[error("Entsperren per Fingerabdruck ist nicht eingerichtet")]
    BiometricNotEnabled,
    #[error("Bitte mit dem Masterpasswort entsperren (nach App-Neustart oder mehr als {MASTER_REAUTH_HOURS} Stunden)")]
    MasterPasswordRequired,
    #[error("Anhang abgelehnt: {0}")]
    InvalidAttachment(String),
    #[error("Auftrag ist bereits hochgeladen und schreibgeschützt")]
    OrderReadOnly,
    #[error("Auftrag nicht auf dem Tablet: {0}")]
    UnknownOrder(String),
}

/// Errors cross the IPC boundary as their (German) message only.
impl Serialize for ServiceError {
    fn serialize<S: serde::Serializer>(&self, s: S) -> Result<S::Ok, S::Error> {
        s.serialize_str(&self.to_string())
    }
}

/// Creates the bridge client for the stored credentials.
pub type ClientFactory =
    Arc<dyn Fn(&StoredBridgeCredentials) -> Result<Box<dyn BridgeClient>, BridgeError> + Send + Sync>;

/// PostgreSQL or MySQL/MariaDB client, as configured by the QR code.
pub fn default_client_factory() -> ClientFactory {
    Arc::new(|c: &StoredBridgeCredentials| -> Result<Box<dyn BridgeClient>, BridgeError> {
        match c.bridge_type.as_str() {
            "postgres" => Ok(Box::new(PostgresBridgeClient::new(c.clone())?)),
            "mysql" => Ok(Box::new(MysqlBridgeClient::new(c.clone())?)),
            other => Err(BridgeError::Protocol(format!("Unbekannter Bridge-Typ '{other}'"))),
        }
    })
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct TabletStatus {
    pub configured: bool,
    pub unlocked: bool,
    pub unuploaded_order_count: usize,
    pub device_id: Option<String>,
    pub bridge_host: Option<String>,
}

/// An order offered on the bridge, with what the order list shows.
#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct BridgeOrderEntry {
    pub order_id: String,
    pub status: String,
    pub protokoll_typ: Option<String>,
    pub titel: Option<String>,
    pub objekt_bezeichnung: Option<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ReferenceData {
    pub rule_package_json: Option<String>,
    pub rule_package_is_draft: bool,
    pub instruments: Vec<BridgeInstrument>,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct UploadSummary {
    pub order_id: String,
    pub total_chunks: u32,
    pub resumed_skipped_chunks: u32,
    pub synced_audit_events: usize,
    /// "hochgeladen" or "konflikt" (reservation was released in yabs meanwhile)
    pub outcome: String,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct BiometricState {
    /// a wrapped vault key exists (set up once after a master password unlock)
    pub enabled: bool,
    /// biometric unlock is possible right now (master password entered within the last hours
    /// in this app session)
    pub allowed_now: bool,
}

/// A photo, thermal image or signature stored encrypted in the tablet's vault.
#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct AttachmentInfo {
    pub attachment_id: String,
    pub order_id: String,
    pub kind: String,
    pub file_name: String,
    pub mime_type: String,
    pub size_bytes: usize,
    pub sha256: String,
    pub created_at: String,
}

struct Inner {
    store: EncryptedLocalStore,
    key: Option<VaultKey>,
    lockout: LockoutState,
    /// in memory only: an app restart always requires the master password again
    last_master_unlock: Option<DateTime<Utc>>,
}

pub struct TabletService {
    base_dir: PathBuf,
    factory: ClientFactory,
    inner: Mutex<Inner>,
}

impl TabletService {
    pub fn open(base_dir: &Path, factory: ClientFactory) -> Result<Self, ServiceError> {
        let store = EncryptedLocalStore::open(base_dir)?;
        let lockout = match fs::read_to_string(base_dir.join(LOCKOUT_FILE)) {
            Ok(s) => serde_json::from_str(&s).unwrap_or_default(),
            Err(_) => LockoutState::default(),
        };
        Ok(Self {
            base_dir: base_dir.to_path_buf(),
            factory,
            inner: Mutex::new(Inner { store, key: None, lockout, last_master_unlock: None }),
        })
    }

    fn header_path(&self) -> PathBuf {
        self.base_dir.join(KDF_HEADER_FILE)
    }

    fn load_header(&self) -> Result<Option<KdfHeader>, ServiceError> {
        match fs::read_to_string(self.header_path()) {
            Ok(s) => Ok(Some(serde_json::from_str(&s)?)),
            Err(e) if e.kind() == std::io::ErrorKind::NotFound => Ok(None),
            Err(e) => Err(e.into()),
        }
    }

    fn save_lockout(&self, lockout: &LockoutState) -> Result<(), ServiceError> {
        fs::write(self.base_dir.join(LOCKOUT_FILE), serde_json::to_string(lockout)?)?;
        Ok(())
    }

    pub async fn status(&self) -> Result<TabletStatus, ServiceError> {
        let inner = self.inner.lock().await;
        let configured = self.load_header()?.is_some();
        let unuploaded = inner.store.count_unuploaded_orders()?;
        let creds = match &inner.key {
            Some(k) => inner.store.load_bridge_credentials(k)?,
            None => None,
        };
        Ok(TabletStatus {
            configured,
            unlocked: inner.key.is_some(),
            unuploaded_order_count: unuploaded,
            device_id: creds.as_ref().map(|c| c.device_id.clone()),
            bridge_host: creds.as_ref().map(|c| c.host.clone()),
        })
    }

    /// One-time setup from the QR code: sets the master password, activates the device on
    /// the bridge (the QR setup token is consumed) and stores the credentials encrypted.
    pub async fn setup(&self, qr_raw: &str, master_password: &str) -> Result<TabletStatus, ServiceError> {
        if self.load_header()?.is_some() {
            return Err(ServiceError::AlreadyConfigured);
        }
        // check password and QR before the one-time token is used up
        let (header, key) = create_kdf_header(master_password)?;
        let payload = QrSetupPayload::decode(qr_raw, Utc::now())?;
        let client = (self.factory)(&StoredBridgeCredentials {
            bridge_type: payload.bt.clone(),
            host: payload.h.clone(),
            port: payload.p,
            database: payload.db.clone(),
            auth_mode: payload.m.clone(),
            db_user: payload.u.clone(),
            db_password: payload.pw.clone(),
            device_id: payload.did.clone(),
            device_token: String::new(),
            ca_pem_or_pin: payload.ca.clone(),
        })?;
        {
            let mut inner = self.inner.lock().await;
            activate_tablet_from_qr(qr_raw, &*client, &inner.store, &key).await?;
            fs::write(self.header_path(), serde_json::to_string(&header)?)?;
            inner.key = Some(key);
            inner.last_master_unlock = Some(Utc::now());
            inner.lockout.record_success();
            self.save_lockout(&inner.lockout)?;
        }
        self.status().await
    }

    /// Unlocks with the master password; failed attempts lead to growing waiting times
    /// that survive an app restart.
    pub async fn unlock(&self, master_password: &str) -> Result<TabletStatus, ServiceError> {
        let header = self.load_header()?.ok_or(ServiceError::NotConfigured)?;
        {
            let mut inner = self.inner.lock().await;
            let now = Utc::now();
            inner.lockout.check(now)?;
            match verify_and_unlock(&header, master_password) {
                Ok(key) => {
                    inner.key = Some(key);
                    inner.last_master_unlock = Some(Utc::now());
                    inner.lockout.record_success();
                    self.save_lockout(&inner.lockout)?;
                }
                Err(e) => {
                    inner.lockout.record_failure(now);
                    self.save_lockout(&inner.lockout)?;
                    return Err(e.into());
                }
            }
        }
        self.status().await
    }

    pub async fn lock(&self) {
        self.inner.lock().await.key = None;
    }

    fn save_header(&self, header: &KdfHeader) -> Result<(), ServiceError> {
        fs::write(self.header_path(), serde_json::to_string(header)?)?;
        Ok(())
    }

    fn master_recent(inner: &Inner, now: DateTime<Utc>) -> bool {
        inner
            .last_master_unlock
            .map(|t| now - t < Duration::hours(MASTER_REAUTH_HOURS))
            .unwrap_or(false)
    }

    pub async fn biometric_state(&self) -> Result<BiometricState, ServiceError> {
        let enabled = self
            .load_header()?
            .map(|h| h.keystore_wrapped_key_b64.is_some())
            .unwrap_or(false);
        let inner = self.inner.lock().await;
        Ok(BiometricState { enabled, allowed_now: enabled && Self::master_recent(&inner, Utc::now()) })
    }

    /// Vault key bytes to wrap with the Android Keystore (only while unlocked). They go to the
    /// native plugin only, never to the WebView.
    pub async fn key_for_biometric_wrap(&self) -> Result<zeroize::Zeroizing<Vec<u8>>, ServiceError> {
        let inner = self.inner.lock().await;
        let key = Self::key(&inner)?;
        Ok(zeroize::Zeroizing::new(key.as_bytes().to_vec()))
    }

    /// Stores the Keystore-wrapped vault key (base64 of IV || ciphertext) in the KDF header.
    pub async fn store_biometric_wrapped_key(&self, wrapped_b64: &str) -> Result<BiometricState, ServiceError> {
        {
            let inner = self.inner.lock().await;
            Self::key(&inner)?;
        }
        let mut header = self.load_header()?.ok_or(ServiceError::NotConfigured)?;
        header.keystore_wrapped_key_b64 = Some(wrapped_b64.to_string());
        self.save_header(&header)?;
        self.biometric_state().await
    }

    pub async fn disable_biometric(&self) -> Result<BiometricState, ServiceError> {
        if let Some(mut header) = self.load_header()? {
            header.keystore_wrapped_key_b64 = None;
            self.save_header(&header)?;
        }
        self.biometric_state().await
    }

    /// The wrapped key for a biometric unlock, if the session policy allows it now.
    pub async fn wrapped_key_for_biometric_unlock(&self) -> Result<String, ServiceError> {
        let header = self.load_header()?.ok_or(ServiceError::NotConfigured)?;
        let wrapped = header
            .keystore_wrapped_key_b64
            .ok_or(ServiceError::BiometricNotEnabled)?;
        let inner = self.inner.lock().await;
        inner.lockout.check(Utc::now())?;
        if !Self::master_recent(&inner, Utc::now()) {
            return Err(ServiceError::MasterPasswordRequired);
        }
        Ok(wrapped)
    }

    /// Unlocks with the vault key the native plugin unwrapped after BiometricPrompt.
    pub async fn unlock_with_biometric_key(&self, key_bytes: &[u8]) -> Result<TabletStatus, ServiceError> {
        let header = self.load_header()?.ok_or(ServiceError::NotConfigured)?;
        {
            let mut inner = self.inner.lock().await;
            let now = Utc::now();
            inner.lockout.check(now)?;
            if !Self::master_recent(&inner, now) {
                return Err(ServiceError::MasterPasswordRequired);
            }
            let bytes: [u8; 32] = key_bytes
                .try_into()
                .map_err(|_| ServiceError::Crypto(CryptoError::InvalidSecret))?;
            let key = VaultKey::from_bytes(bytes);
            if let Err(e) = verify_key(&header, &key) {
                inner.lockout.record_failure(now);
                self.save_lockout(&inner.lockout)?;
                return Err(e.into());
            }
            inner.key = Some(key);
            inner.lockout.record_success();
            self.save_lockout(&inner.lockout)?;
        }
        self.status().await
    }

    fn key(inner: &Inner) -> Result<VaultKey, ServiceError> {
        inner.key.clone().ok_or(ServiceError::Locked)
    }

    fn client(&self, inner: &Inner, key: &VaultKey) -> Result<(Box<dyn BridgeClient>, StoredBridgeCredentials), ServiceError> {
        let creds = inner
            .store
            .load_bridge_credentials(key)?
            .ok_or(ServiceError::NotConfigured)?;
        Ok(((self.factory)(&creds)?, creds))
    }

    /// Orders offered to this tablet on the bridge.
    pub async fn list_bridge_orders(&self) -> Result<Vec<BridgeOrderEntry>, ServiceError> {
        let inner = self.inner.lock().await;
        let key = Self::key(&inner)?;
        let (client, creds) = self.client(&inner, &key)?;
        let orders = client
            .list_available_orders(&creds.device_id, &creds.device_token)
            .await?;
        Ok(orders
            .into_iter()
            .map(|o| {
                let snap: Option<serde_json::Value> = o
                    .order_snapshot_json
                    .as_deref()
                    .and_then(|s| serde_json::from_str(s).ok());
                let text = |path: &[&str]| -> Option<String> {
                    let mut v = snap.as_ref()?;
                    for p in path {
                        v = v.get(*p)?;
                    }
                    v.as_str().map(str::to_string)
                };
                BridgeOrderEntry {
                    protokoll_typ: text(&["protokollTyp"]),
                    titel: text(&["titel"]),
                    objekt_bezeichnung: text(&["objekt", "bezeichnung"]),
                    order_id: o.order_id,
                    status: o.status,
                }
            })
            .collect())
    }

    /// Reserves an order and returns its snapshot (stored encrypted as the working copy).
    pub async fn reserve_order(&self, order_id: &str) -> Result<String, ServiceError> {
        let inner = self.inner.lock().await;
        let key = Self::key(&inner)?;
        let (client, _) = self.client(&inner, &key)?;
        Ok(reserve_order_for_capture(&*client, &inner.store, &key, order_id).await?)
    }

    /// Latest rule package and active measuring instruments from the bridge; the rule package
    /// is stored encrypted for offline work.
    pub async fn download_reference_data(&self) -> Result<ReferenceData, ServiceError> {
        let inner = self.inner.lock().await;
        let key = Self::key(&inner)?;
        let (client, creds) = self.client(&inner, &key)?;
        let rp = client
            .get_active_rule_package(&creds.device_id, &creds.device_token)
            .await?;
        if let Some(rp) = &rp {
            inner
                .store
                .save_rule_package(&key, &rp.paket_uuid, &rp.sha256, &rp.canonical_json)?;
        }
        let instruments = client
            .list_active_instruments(&creds.device_id, &creds.device_token)
            .await?;
        Ok(ReferenceData {
            rule_package_is_draft: rp.as_ref().map(|r| r.is_draft).unwrap_or(false),
            rule_package_json: rp.map(|r| r.canonical_json),
            instruments,
        })
    }

    /// Rule package stored on the tablet (for offline work), by its UUID.
    pub async fn load_rule_package(&self, paket_uuid: &str) -> Result<Option<String>, ServiceError> {
        let inner = self.inner.lock().await;
        let key = Self::key(&inner)?;
        Ok(inner.store.load_rule_package(&key, paket_uuid)?.map(|(_, json)| json))
    }

    pub async fn list_local_orders(&self) -> Result<Vec<LocalOrderEntry>, ServiceError> {
        let inner = self.inner.lock().await;
        Self::key(&inner)?;
        Ok(inner.store.list_orders()?)
    }

    pub async fn load_order(&self, order_id: &str) -> Result<Option<String>, ServiceError> {
        let inner = self.inner.lock().await;
        let key = Self::key(&inner)?;
        Ok(inner.store.load_order_json(&key, order_id)?)
    }

    /// Saves the working copy (upload payload incl. app state) encrypted; it stays marked as
    /// changed until it is uploaded. An uploaded order is read-only.
    pub async fn save_order(&self, order_id: &str, order_json: &str) -> Result<(), ServiceError> {
        serde_json::from_str::<serde_json::Value>(order_json)?;
        let inner = self.inner.lock().await;
        let key = Self::key(&inner)?;
        let current = inner
            .store
            .list_orders()?
            .into_iter()
            .find(|o| o.order_id == order_id);
        if let Some(o) = &current {
            if o.uploaded_at.is_some() {
                return Err(ServiceError::Sync(SyncError::InvalidSnapshot(
                    "Auftrag ist bereits hochgeladen und schreibgeschützt".into(),
                )));
            }
        }
        let status = current.map(|o| o.status).unwrap_or_else(|| "reserviert".into());
        inner
            .store
            .save_order_json(&key, order_id, &status, true, None, order_json)?;
        Ok(())
    }

    /// Intermediate backup to the bridge (order stays reserved and editable).
    pub async fn sync_intermediate(&self, order_id: &str) -> Result<usize, ServiceError> {
        let inner = self.inner.lock().await;
        let key = Self::key(&inner)?;
        let (client, _) = self.client(&inner, &key)?;
        Ok(sync_order_intermediate(&*client, &inner.store, &key, order_id).await?)
    }

    fn require_editable_order(inner: &Inner, order_id: &str) -> Result<(), ServiceError> {
        let entry = inner
            .store
            .list_orders()?
            .into_iter()
            .find(|o| o.order_id == order_id)
            .ok_or_else(|| ServiceError::UnknownOrder(order_id.to_string()))?;
        if entry.uploaded_at.is_some() {
            return Err(ServiceError::OrderReadOnly);
        }
        Ok(())
    }

    /// Stores a photo, thermal image or signature encrypted in the vault. It is uploaded with
    /// the order (chunked, with SHA-256 in the manifest). Thermal images are stored byte for
    /// byte, so their radiometric data stays intact.
    pub async fn add_attachment(
        &self,
        order_id: &str,
        kind: &str,
        file_name: &str,
        mime_type: &str,
        bytes: &[u8],
    ) -> Result<AttachmentInfo, ServiceError> {
        if !ATTACHMENT_KINDS.contains(&kind) {
            return Err(ServiceError::InvalidAttachment(format!("unbekannte Art '{kind}'")));
        }
        if !mime_type.starts_with("image/") {
            return Err(ServiceError::InvalidAttachment(format!("nur Bilder erlaubt, nicht '{mime_type}'")));
        }
        if bytes.is_empty() || bytes.len() > MAX_ATTACHMENT_BYTES {
            return Err(ServiceError::InvalidAttachment(format!(
                "Größe {} Bytes (erlaubt: 1 bis {MAX_ATTACHMENT_BYTES})",
                bytes.len()
            )));
        }
        let inner = self.inner.lock().await;
        let key = Self::key(&inner)?;
        Self::require_editable_order(&inner, order_id)?;
        let mut id = [0u8; 16];
        rand::RngCore::fill_bytes(&mut rand::thread_rng(), &mut id);
        let attachment_id = format!("att-{}", hex::encode(id));
        let safe_name: String = file_name
            .chars()
            .map(|c| if c.is_ascii_alphanumeric() || ".-_".contains(c) { c } else { '_' })
            .take(120)
            .collect();
        let rec = inner.store.store_encrypted_attachment(
            &key,
            &attachment_id,
            order_id,
            kind,
            if safe_name.is_empty() { "bild" } else { &safe_name },
            mime_type,
            bytes,
        )?;
        Ok(AttachmentInfo {
            attachment_id: rec.attachment_id,
            order_id: rec.order_id,
            kind: rec.kind,
            file_name: rec.file_name,
            mime_type: rec.mime_type,
            size_bytes: rec.size_bytes,
            sha256: rec.sha256,
            created_at: rec.created_at,
        })
    }

    /// Decrypted attachment as data URL, for showing it in the app.
    pub async fn attachment_data_url(&self, order_id: &str, attachment_id: &str) -> Result<String, ServiceError> {
        let inner = self.inner.lock().await;
        let key = Self::key(&inner)?;
        let rec = inner
            .store
            .list_attachments_for_order(order_id)?
            .into_iter()
            .find(|a| a.attachment_id == attachment_id)
            .ok_or_else(|| ServiceError::InvalidAttachment(format!("{attachment_id} nicht gefunden")))?;
        let bytes = inner.store.load_encrypted_attachment(&key, order_id, attachment_id)?;
        use base64::Engine;
        Ok(format!(
            "data:{};base64,{}",
            rec.mime_type,
            base64::engine::general_purpose::STANDARD.encode(bytes)
        ))
    }

    /// Final, resumable chunked upload with manifest.
    pub async fn upload_order(&self, order_id: &str) -> Result<UploadSummary, ServiceError> {
        let inner = self.inner.lock().await;
        let key = Self::key(&inner)?;
        let (client, _) = self.client(&inner, &key)?;
        let r = upload_and_finalize_order(&*client, &inner.store, &key, order_id, DEFAULT_CHUNK_SIZE).await?;
        Ok(UploadSummary {
            order_id: r.order_id,
            total_chunks: r.total_chunks,
            resumed_skipped_chunks: r.resumed_skipped_chunks,
            synced_audit_events: r.synced_audit_events,
            outcome: match r.outcome {
                FinalizeOutcome::Uploaded => "hochgeladen".into(),
                FinalizeOutcome::Conflict => "konflikt".into(),
            },
        })
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::bridge::sync::tests::MockBridge;
    use crate::bridge::BridgeOrderSummary;
    use crate::qr::QR_PREFIX;
    use base64::{engine::general_purpose::URL_SAFE_NO_PAD, Engine};
    use chrono::Duration;
    use tempfile::tempdir;

    /// Factory handing out the same mock for every connection.
    fn mock_factory(mock: Arc<MockBridge>) -> ClientFactory {
        struct Shared(Arc<MockBridge>);
        #[async_trait::async_trait]
        impl BridgeClient for Shared {
            async fn activate_device(&self, a: &str, b: &str, c: &str) -> Result<(), BridgeError> {
                self.0.activate_device(a, b, c).await
            }
            async fn get_active_rule_package(&self, a: &str, b: &str) -> Result<Option<crate::bridge::BridgeRulePackage>, BridgeError> {
                self.0.get_active_rule_package(a, b).await
            }
            async fn list_active_instruments(&self, a: &str, b: &str) -> Result<Vec<BridgeInstrument>, BridgeError> {
                self.0.list_active_instruments(a, b).await
            }
            async fn list_available_orders(&self, a: &str, b: &str) -> Result<Vec<BridgeOrderSummary>, BridgeError> {
                self.0.list_available_orders(a, b).await
            }
            async fn reserve_order(&self, a: &str, b: &str, c: &str) -> Result<BridgeOrderSummary, BridgeError> {
                self.0.reserve_order(a, b, c).await
            }
            async fn sync_intermediate(&self, a: &str, b: &str, c: &str, d: &str) -> Result<(), BridgeError> {
                self.0.sync_intermediate(a, b, c, d).await
            }
            async fn put_chunk(&self, a: &str, b: &str, c: crate::bridge::ChunkUploadInput<'_>) -> Result<(), BridgeError> {
                self.0.put_chunk(a, b, c).await
            }
            async fn list_uploaded_chunks(&self, a: &str, b: &str, c: &str) -> Result<Vec<crate::bridge::UploadedChunkInfo>, BridgeError> {
                self.0.list_uploaded_chunks(a, b, c).await
            }
            async fn put_audit_event(&self, a: &str, b: &str, c: &crate::storage::StoredAuditEvent) -> Result<(), BridgeError> {
                self.0.put_audit_event(a, b, c).await
            }
            async fn finalize_upload(&self, a: &str, b: &str, c: &str, d: &str, e: &str, f: &str) -> Result<FinalizeOutcome, BridgeError> {
                self.0.finalize_upload(a, b, c, d, e, f).await
            }
        }
        Arc::new(move |_c: &StoredBridgeCredentials| -> Result<Box<dyn BridgeClient>, BridgeError> {
            Ok(Box::new(Shared(mock.clone())))
        })
    }

    fn qr(device: &str, token: &str) -> String {
        let payload = QrSetupPayload {
            v: 1,
            bt: "postgres".into(),
            h: "bridge.internal".into(),
            p: 5432,
            db: "pruef_bridge".into(),
            m: "mode2".into(),
            u: "pruef_bridge_tablet".into(),
            pw: "pw".into(),
            did: device.into(),
            st: token.into(),
            exp: (Utc::now() + Duration::minutes(15)).to_rfc3339(),
            ca: "sha256:cafebabe".into(),
        };
        format!("{}{}", QR_PREFIX, URL_SAFE_NO_PAD.encode(serde_json::to_vec(&payload).unwrap()))
    }

    #[tokio::test]
    async fn setup_unlock_reserve_save_and_upload_through_the_service() {
        let dir = tempdir().unwrap();
        let mock = Arc::new(MockBridge::new("dev-1", "setup-1"));
        let example = include_str!("../../../../specs/pruef-system/bridge_order_snapshot_example.json");
        let order_id = "01936f2a-7b00-7000-8000-000000000001";
        {
            let mut s = mock.state.lock().unwrap();
            s.order_snapshot = Some(example.to_string());
            s.available_orders = vec![BridgeOrderSummary {
                order_id: order_id.into(),
                status: "bereitgestellt".into(),
                order_snapshot_json: Some(example.to_string()),
            }];
        }

        let svc = TabletService::open(dir.path(), mock_factory(mock.clone())).unwrap();
        assert!(!svc.status().await.unwrap().configured);
        assert!(matches!(svc.list_bridge_orders().await, Err(ServiceError::Locked)));

        // too short master password: nothing set up, the one-time token is still valid
        assert!(svc.setup(&qr("dev-1", "setup-1"), "kurz").await.is_err());
        let st = svc.setup(&qr("dev-1", "setup-1"), "Baustelle#2026!").await.unwrap();
        assert!(st.configured && st.unlocked);
        assert_eq!(st.device_id.as_deref(), Some("dev-1"));
        assert!(matches!(
            svc.setup(&qr("dev-1", "setup-1"), "Baustelle#2026!").await,
            Err(ServiceError::AlreadyConfigured)
        ));

        let offered = svc.list_bridge_orders().await.unwrap();
        assert_eq!(offered.len(), 1);
        assert_eq!(offered[0].protokoll_typ.as_deref(), Some("kaufberatung"));
        assert_eq!(offered[0].titel.as_deref(), Some("Technische Kaufberatung"));
        assert_eq!(offered[0].objekt_bezeichnung.as_deref(), Some("Einfamilienhaus (Kaufobjekt)"));

        let snap = svc.reserve_order(order_id).await.unwrap();
        assert_eq!(snap, example);
        svc.save_order(order_id, r#"{"knoten":[],"appState":{"orderId":"x"}}"#).await.unwrap();
        assert!(svc.save_order(order_id, "kein json").await.is_err());

        // lock, wrong password (counted), right password; data survives a restart
        svc.lock().await;
        assert!(matches!(svc.load_order(order_id).await, Err(ServiceError::Locked)));
        assert!(svc.unlock("falsch-falsch").await.is_err());
        drop(svc);
        let svc = TabletService::open(dir.path(), mock_factory(mock.clone())).unwrap();
        assert!(svc.status().await.unwrap().configured);
        svc.unlock("Baustelle#2026!").await.unwrap();
        let local = svc.list_local_orders().await.unwrap();
        assert_eq!(local.len(), 1);
        assert!(local[0].has_local_changes);
        assert!(svc.load_order(order_id).await.unwrap().unwrap().contains("appState"));

        assert_eq!(svc.sync_intermediate(order_id).await.unwrap(), 0);
        let up = svc.upload_order(order_id).await.unwrap();
        assert_eq!(up.outcome, "hochgeladen");
        assert_eq!(svc.status().await.unwrap().unuploaded_order_count, 0);
        // uploaded orders are read-only on the tablet
        assert!(svc.save_order(order_id, "{}").await.is_err());
    }

    #[tokio::test]
    async fn biometric_unlock_only_with_the_right_key_and_after_a_recent_master_unlock() {
        let dir = tempdir().unwrap();
        let mock = Arc::new(MockBridge::new("dev-3", "setup-3"));
        let svc = TabletService::open(dir.path(), mock_factory(mock.clone())).unwrap();
        svc.setup(&qr("dev-3", "setup-3"), "Baustelle#2026!").await.unwrap();
        assert!(!svc.biometric_state().await.unwrap().enabled);
        assert!(matches!(
            svc.wrapped_key_for_biometric_unlock().await,
            Err(ServiceError::BiometricNotEnabled)
        ));

        // the native plugin would wrap these bytes with the Android Keystore
        let key = svc.key_for_biometric_wrap().await.unwrap().to_vec();
        assert_eq!(key.len(), 32);
        let st = svc.store_biometric_wrapped_key("d3JhcHBlZA==").await.unwrap();
        assert!(st.enabled && st.allowed_now);

        svc.lock().await;
        assert!(matches!(svc.key_for_biometric_wrap().await, Err(ServiceError::Locked)));
        assert_eq!(svc.wrapped_key_for_biometric_unlock().await.unwrap(), "d3JhcHBlZA==");
        assert!(svc.unlock_with_biometric_key(&[7u8; 32]).await.is_err());
        assert!(svc.unlock_with_biometric_key(&[1u8; 5]).await.is_err());
        assert!(svc.unlock_with_biometric_key(&key).await.unwrap().unlocked);

        // after an app restart the master password is required first
        drop(svc);
        let svc = TabletService::open(dir.path(), mock_factory(mock)).unwrap();
        let st = svc.biometric_state().await.unwrap();
        assert!(st.enabled && !st.allowed_now);
        assert!(matches!(
            svc.wrapped_key_for_biometric_unlock().await,
            Err(ServiceError::MasterPasswordRequired)
        ));
        assert!(matches!(
            svc.unlock_with_biometric_key(&key).await,
            Err(ServiceError::MasterPasswordRequired)
        ));
        svc.unlock("Baustelle#2026!").await.unwrap();
        assert!(svc.biometric_state().await.unwrap().allowed_now);
        assert!(!svc.disable_biometric().await.unwrap().enabled);
    }

    #[tokio::test]
    async fn photos_are_stored_encrypted_and_uploaded_with_the_order() {
        let dir = tempdir().unwrap();
        let mock = Arc::new(MockBridge::new("dev-4", "setup-4"));
        let example = include_str!("../../../../specs/pruef-system/bridge_order_snapshot_example.json");
        let order_id = "01936f2a-7b00-7000-8000-000000000001";
        mock.state.lock().unwrap().order_snapshot = Some(example.to_string());
        let svc = TabletService::open(dir.path(), mock_factory(mock.clone())).unwrap();
        svc.setup(&qr("dev-4", "setup-4"), "Baustelle#2026!").await.unwrap();

        let jpeg = vec![0xFFu8, 0xD8, 0xFF, 0xE0, 1, 2, 3, 4, 0xFF, 0xD9];
        // unknown order, wrong type or kind: refused
        assert!(matches!(
            svc.add_attachment(order_id, "photo", "a.jpg", "image/jpeg", &jpeg).await,
            Err(ServiceError::UnknownOrder(_))
        ));
        svc.reserve_order(order_id).await.unwrap();
        assert!(svc.add_attachment(order_id, "photo", "a.pdf", "application/pdf", &jpeg).await.is_err());
        assert!(svc.add_attachment(order_id, "video", "a.jpg", "image/jpeg", &jpeg).await.is_err());
        assert!(svc.add_attachment(order_id, "photo", "a.jpg", "image/jpeg", &[]).await.is_err());

        let att = svc
            .add_attachment(order_id, "thermography", "IR 0001.jpg", "image/jpeg", &jpeg)
            .await
            .unwrap();
        assert_eq!(att.kind, "thermography");
        assert_eq!(att.file_name, "IR_0001.jpg");
        assert_eq!(att.sha256, crate::crypto::sha256_hex(&jpeg));
        // not readable in plain text on disk
        let on_disk = std::fs::read_dir(dir.path().join("vault"))
            .unwrap()
            .map(|e| std::fs::read(e.unwrap().path()).unwrap())
            .collect::<Vec<_>>();
        assert!(on_disk.iter().all(|b| !b.windows(jpeg.len()).any(|w| w == jpeg.as_slice())));
        let url = svc.attachment_data_url(order_id, &att.attachment_id).await.unwrap();
        assert!(url.starts_with("data:image/jpeg;base64,"));

        svc.save_order(order_id, r#"{"knoten":[]}"#).await.unwrap();
        svc.upload_order(order_id).await.unwrap();
        assert!(matches!(
            svc.add_attachment(order_id, "photo", "b.jpg", "image/jpeg", &jpeg).await,
            Err(ServiceError::OrderReadOnly)
        ));
    }

    #[tokio::test]
    async fn repeated_wrong_passwords_lock_out_even_after_restart() {
        let dir = tempdir().unwrap();
        let mock = Arc::new(MockBridge::new("dev-2", "setup-2"));
        let svc = TabletService::open(dir.path(), mock_factory(mock.clone())).unwrap();
        svc.setup(&qr("dev-2", "setup-2"), "Baustelle#2026!").await.unwrap();
        svc.lock().await;
        for _ in 0..4 {
            assert!(svc.unlock("falsch-falsch").await.is_err());
        }
        drop(svc);
        let svc = TabletService::open(dir.path(), mock_factory(mock)).unwrap();
        // even the right password waits while locked out
        assert!(matches!(
            svc.unlock("Baustelle#2026!").await,
            Err(ServiceError::Crypto(CryptoError::LockedOut(_)))
        ));
    }
}
