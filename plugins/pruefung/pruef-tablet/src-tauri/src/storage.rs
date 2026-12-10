//! Encrypted local SQLite storage + AES-256-GCM file vault for photos/thermography/signatures.
//! Every sensitive JSON payload, bridge credential, and attachment file is encrypted with the
//! Argon2id-derived VaultKey before hitting disk.

use std::fs;
use std::path::{Path, PathBuf};
use std::sync::{Mutex, MutexGuard};

use chrono::Utc;
use rusqlite::{params, Connection, OptionalExtension};
use serde::{Deserialize, Serialize};
use thiserror::Error;

use crate::crypto::{decrypt_bytes, encrypt_bytes, sha256_hex, CryptoError, EncryptedBlob, VaultKey};

#[derive(Debug, Error)]
pub enum StorageError {
    #[error("SQLite-Fehler: {0}")]
    Sql(#[from] rusqlite::Error),
    #[error("Krypto-Fehler: {0}")]
    Crypto(#[from] CryptoError),
    #[error("IO-Fehler: {0}")]
    Io(#[from] std::io::Error),
    #[error("JSON-Fehler: {0}")]
    Json(#[from] serde_json::Error),
    #[error("Eintrag nicht gefunden: {0}")]
    NotFound(String),
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct StoredBridgeCredentials {
    pub bridge_type: String, // "postgres" | "mysql"
    pub host: String,
    pub port: u16,
    pub database: String,
    pub auth_mode: String, // "mode1" | "mode2"
    pub db_user: String,
    pub db_password: String,
    pub device_id: String,
    pub device_token: String,
    pub ca_pem_or_pin: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct StoredAttachmentRecord {
    pub attachment_id: String,
    pub order_id: String,
    pub kind: String,
    pub file_name: String,
    pub mime_type: String,
    pub size_bytes: usize,
    pub sha256: String,
    pub created_at: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct StoredAuditEvent {
    pub audit_id: String,
    pub order_id: String,
    pub occurred_at: String,
    pub actor: String,
    pub entity_type: String,
    pub entity_id: String,
    pub action: String,
    pub field_name: Option<String>,
    pub old_value: Option<String>,
    pub new_value: Option<String>,
    pub reason: Option<String>,
    pub synced: bool,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct LocalOrderEntry {
    pub order_id: String,
    pub status: String,
    pub has_local_changes: bool,
    pub uploaded_at: Option<String>,
    pub updated_at: String,
}

pub struct EncryptedLocalStore {
    /// Behind a mutex so the store is `Sync` and can be used across `.await` in Tauri commands.
    conn: Mutex<Connection>,
    vault_dir: PathBuf,
}

impl EncryptedLocalStore {
    fn db(&self) -> MutexGuard<'_, Connection> {
        self.conn.lock().unwrap_or_else(|poisoned| poisoned.into_inner())
    }

    pub fn open(base_dir: &Path) -> Result<Self, StorageError> {
        fs::create_dir_all(base_dir)?;
        let vault_dir = base_dir.join("vault");
        fs::create_dir_all(&vault_dir)?;
        let db_path = base_dir.join("pruef_tablet.sqlite3");
        let conn = Connection::open(db_path)?;
        conn.execute_batch(
            "PRAGMA journal_mode=WAL;
             PRAGMA foreign_keys=ON;
             CREATE TABLE IF NOT EXISTS kv_secrets (
                 key TEXT PRIMARY KEY,
                 enc_json TEXT NOT NULL,
                 updated_at TEXT NOT NULL
             );
             CREATE TABLE IF NOT EXISTS rule_packages (
                 paket_uuid TEXT PRIMARY KEY,
                 sha256 TEXT NOT NULL,
                 enc_json TEXT NOT NULL,
                 updated_at TEXT NOT NULL
             );
             CREATE TABLE IF NOT EXISTS orders (
                 order_id TEXT PRIMARY KEY,
                 status TEXT NOT NULL,
                 uploaded_at TEXT,
                 has_local_changes INTEGER NOT NULL DEFAULT 1,
                 enc_json TEXT NOT NULL,
                 updated_at TEXT NOT NULL
             );
             CREATE TABLE IF NOT EXISTS attachments (
                 attachment_id TEXT PRIMARY KEY,
                 order_id TEXT NOT NULL,
                 kind TEXT NOT NULL,
                 file_name TEXT NOT NULL,
                 mime_type TEXT NOT NULL,
                 size_bytes INTEGER NOT NULL,
                 sha256 TEXT NOT NULL,
                 created_at TEXT NOT NULL
             );
             CREATE TABLE IF NOT EXISTS local_audit_log (
                 audit_id TEXT PRIMARY KEY,
                 order_id TEXT NOT NULL,
                 synced INTEGER NOT NULL DEFAULT 0,
                 enc_json TEXT NOT NULL,
                 occurred_at TEXT NOT NULL
             );",
        )?;
        Ok(Self { conn: Mutex::new(conn), vault_dir })
    }

    pub fn save_bridge_credentials(
        &self,
        key: &VaultKey,
        creds: &StoredBridgeCredentials,
    ) -> Result<(), StorageError> {
        let plain = serde_json::to_vec(creds)?;
        let blob = encrypt_bytes(key, &plain, b"kv:bridge_credentials")?;
        let enc_json = serde_json::to_string(&blob)?;
        self.db().execute(
            "INSERT INTO kv_secrets (key, enc_json, updated_at) VALUES ('bridge_credentials', ?1, ?2)
             ON CONFLICT(key) DO UPDATE SET enc_json=excluded.enc_json, updated_at=excluded.updated_at",
            params![enc_json, Utc::now().to_rfc3339()],
        )?;
        Ok(())
    }

    pub fn load_bridge_credentials(
        &self,
        key: &VaultKey,
    ) -> Result<Option<StoredBridgeCredentials>, StorageError> {
        let row: Option<String> = self
            .db()
            .query_row(
                "SELECT enc_json FROM kv_secrets WHERE key = 'bridge_credentials'",
                [],
                |r| r.get(0),
            )
            .optional()?;
        let Some(enc_json) = row else {
            return Ok(None);
        };
        let blob: EncryptedBlob = serde_json::from_str(&enc_json)?;
        let plain = decrypt_bytes(key, &blob, b"kv:bridge_credentials")?;
        Ok(Some(serde_json::from_slice(&plain)?))
    }

    pub fn save_rule_package(
        &self,
        key: &VaultKey,
        paket_uuid: &str,
        sha256: &str,
        canonical_json: &str,
    ) -> Result<(), StorageError> {
        let aad = format!("rule_pkg:{paket_uuid}");
        let blob = encrypt_bytes(key, canonical_json.as_bytes(), aad.as_bytes())?;
        let enc_json = serde_json::to_string(&blob)?;
        self.db().execute(
            "INSERT INTO rule_packages (paket_uuid, sha256, enc_json, updated_at)
             VALUES (?1, ?2, ?3, ?4)
             ON CONFLICT(paket_uuid) DO UPDATE SET sha256=excluded.sha256, enc_json=excluded.enc_json, updated_at=excluded.updated_at",
            params![paket_uuid, sha256, enc_json, Utc::now().to_rfc3339()],
        )?;
        Ok(())
    }

    pub fn load_rule_package(
        &self,
        key: &VaultKey,
        paket_uuid: &str,
    ) -> Result<Option<(String, String)>, StorageError> {
        let row: Option<(String, String)> = self
            .db()
            .query_row(
                "SELECT sha256, enc_json FROM rule_packages WHERE paket_uuid = ?1",
                params![paket_uuid],
                |r| Ok((r.get(0)?, r.get(1)?)),
            )
            .optional()?;
        let Some((sha, enc_json)) = row else {
            return Ok(None);
        };
        let blob: EncryptedBlob = serde_json::from_str(&enc_json)?;
        let aad = format!("rule_pkg:{paket_uuid}");
        let plain = decrypt_bytes(key, &blob, aad.as_bytes())?;
        Ok(Some((sha, String::from_utf8_lossy(&plain).to_string())))
    }

    pub fn save_order_json(
        &self,
        key: &VaultKey,
        order_id: &str,
        status: &str,
        has_local_changes: bool,
        uploaded_at: Option<&str>,
        order_json: &str,
    ) -> Result<(), StorageError> {
        let aad = format!("order:{order_id}");
        let blob = encrypt_bytes(key, order_json.as_bytes(), aad.as_bytes())?;
        let enc_json = serde_json::to_string(&blob)?;
        self.db().execute(
            "INSERT INTO orders (order_id, status, uploaded_at, has_local_changes, enc_json, updated_at)
             VALUES (?1, ?2, ?3, ?4, ?5, ?6)
             ON CONFLICT(order_id) DO UPDATE SET
               status=excluded.status,
               uploaded_at=excluded.uploaded_at,
               has_local_changes=excluded.has_local_changes,
               enc_json=excluded.enc_json,
               updated_at=excluded.updated_at",
            params![
                order_id,
                status,
                uploaded_at,
                if has_local_changes { 1 } else { 0 },
                enc_json,
                Utc::now().to_rfc3339()
            ],
        )?;
        Ok(())
    }

    pub fn load_order_json(
        &self,
        key: &VaultKey,
        order_id: &str,
    ) -> Result<Option<String>, StorageError> {
        let row: Option<String> = self
            .db()
            .query_row(
                "SELECT enc_json FROM orders WHERE order_id = ?1",
                params![order_id],
                |r| r.get(0),
            )
            .optional()?;
        let Some(enc_json) = row else {
            return Ok(None);
        };
        let blob: EncryptedBlob = serde_json::from_str(&enc_json)?;
        let aad = format!("order:{order_id}");
        let plain = decrypt_bytes(key, &blob, aad.as_bytes())?;
        Ok(Some(String::from_utf8_lossy(&plain).to_string()))
    }

    /// Local orders (unencrypted status columns only; the order content stays encrypted),
    /// most recently changed first.
    pub fn list_orders(&self) -> Result<Vec<LocalOrderEntry>, StorageError> {
        let db = self.db();
        let mut stmt = db.prepare(
            "SELECT order_id, status, has_local_changes, uploaded_at, updated_at FROM orders ORDER BY updated_at DESC",
        )?;
        let rows = stmt.query_map([], |r| {
            Ok(LocalOrderEntry {
                order_id: r.get(0)?,
                status: r.get(1)?,
                has_local_changes: r.get::<_, i64>(2)? != 0,
                uploaded_at: r.get(3)?,
                updated_at: r.get(4)?,
            })
        })?;
        let mut out = Vec::new();
        for row in rows {
            out.push(row?);
        }
        Ok(out)
    }

    /// Count of local orders that have not yet been finalized/uploaded to the bridge (Spec §4.2 warning badge).
    pub fn count_unuploaded_orders(&self) -> Result<usize, StorageError> {
        let count: i64 = self.db().query_row(
            "SELECT COUNT(*) FROM orders WHERE uploaded_at IS NULL OR has_local_changes = 1",
            [],
            |r| r.get(0),
        )?;
        Ok(count as usize)
    }

    /// Stores a photo/thermography/signature file encrypted with AES-256-GCM in the local vault.
    pub fn store_encrypted_attachment(
        &self,
        key: &VaultKey,
        attachment_id: &str,
        order_id: &str,
        kind: &str,
        file_name: &str,
        mime_type: &str,
        plaintext_bytes: &[u8],
    ) -> Result<StoredAttachmentRecord, StorageError> {
        let sha = sha256_hex(plaintext_bytes);
        let aad = format!("att:{order_id}:{attachment_id}");
        let blob = encrypt_bytes(key, plaintext_bytes, aad.as_bytes())?;
        let enc_bytes = serde_json::to_vec(&blob)?;
        let file_path = self.attachment_path(attachment_id);
        fs::write(&file_path, enc_bytes)?;
        let created_at = Utc::now().to_rfc3339();
        self.db().execute(
            "INSERT INTO attachments (attachment_id, order_id, kind, file_name, mime_type, size_bytes, sha256, created_at)
             VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8)
             ON CONFLICT(attachment_id) DO UPDATE SET sha256=excluded.sha256, size_bytes=excluded.size_bytes",
            params![
                attachment_id,
                order_id,
                kind,
                file_name,
                mime_type,
                plaintext_bytes.len() as i64,
                sha,
                created_at
            ],
        )?;
        Ok(StoredAttachmentRecord {
            attachment_id: attachment_id.to_string(),
            order_id: order_id.to_string(),
            kind: kind.to_string(),
            file_name: file_name.to_string(),
            mime_type: mime_type.to_string(),
            size_bytes: plaintext_bytes.len(),
            sha256: sha,
            created_at,
        })
    }

    pub fn load_encrypted_attachment(
        &self,
        key: &VaultKey,
        order_id: &str,
        attachment_id: &str,
    ) -> Result<Vec<u8>, StorageError> {
        let path = self.attachment_path(attachment_id);
        if !path.exists() {
            return Err(StorageError::NotFound(attachment_id.to_string()));
        }
        let raw = fs::read(path)?;
        let blob: EncryptedBlob = serde_json::from_slice(&raw)?;
        let aad = format!("att:{order_id}:{attachment_id}");
        Ok(decrypt_bytes(key, &blob, aad.as_bytes())?)
    }

    pub fn list_attachments_for_order(
        &self,
        order_id: &str,
    ) -> Result<Vec<StoredAttachmentRecord>, StorageError> {
        let db = self.db();
        let mut stmt = db.prepare(
            "SELECT attachment_id, order_id, kind, file_name, mime_type, size_bytes, sha256, created_at
             FROM attachments WHERE order_id = ?1 ORDER BY created_at ASC",
        )?;
        let rows = stmt.query_map(params![order_id], |r| {
            Ok(StoredAttachmentRecord {
                attachment_id: r.get(0)?,
                order_id: r.get(1)?,
                kind: r.get(2)?,
                file_name: r.get(3)?,
                mime_type: r.get(4)?,
                size_bytes: r.get::<_, i64>(5)? as usize,
                sha256: r.get(6)?,
                created_at: r.get(7)?,
            })
        })?;
        let mut out = Vec::new();
        for row in rows {
            out.push(row?);
        }
        Ok(out)
    }

    pub fn append_audit_event(
        &self,
        key: &VaultKey,
        event: &StoredAuditEvent,
    ) -> Result<(), StorageError> {
        let aad = format!("audit:{}", event.audit_id);
        let blob = encrypt_bytes(key, &serde_json::to_vec(event)?, aad.as_bytes())?;
        let enc_json = serde_json::to_string(&blob)?;
        self.db().execute(
            "INSERT OR IGNORE INTO local_audit_log (audit_id, order_id, synced, enc_json, occurred_at)
             VALUES (?1, ?2, ?3, ?4, ?5)",
            params![
                event.audit_id,
                event.order_id,
                if event.synced { 1 } else { 0 },
                enc_json,
                event.occurred_at
            ],
        )?;
        Ok(())
    }

    pub fn list_unsynced_audit_events(
        &self,
        key: &VaultKey,
        order_id: &str,
    ) -> Result<Vec<StoredAuditEvent>, StorageError> {
        let db = self.db();
        let mut stmt = db.prepare(
            "SELECT audit_id, enc_json FROM local_audit_log
             WHERE order_id = ?1 AND synced = 0 ORDER BY occurred_at ASC",
        )?;
        let rows = stmt.query_map(params![order_id], |r| {
            Ok((r.get::<_, String>(0)?, r.get::<_, String>(1)?))
        })?;
        let mut out = Vec::new();
        for item in rows {
            let (audit_id, enc_json) = item?;
            let blob: EncryptedBlob = serde_json::from_str(&enc_json)?;
            let aad = format!("audit:{audit_id}");
            let plain = decrypt_bytes(key, &blob, aad.as_bytes())?;
            out.push(serde_json::from_slice(&plain)?);
        }
        Ok(out)
    }

    pub fn mark_audit_event_synced(&self, audit_id: &str) -> Result<(), StorageError> {
        self.db().execute(
            "UPDATE local_audit_log SET synced = 1 WHERE audit_id = ?1",
            params![audit_id],
        )?;
        Ok(())
    }

    /// Removes local copies of orders that were already uploaded before `cutoff_rfc3339` (Spec Threat Model #1).
    pub fn purge_uploaded_orders_before(&self, cutoff_rfc3339: &str) -> Result<usize, StorageError> {
        let db = self.db();
        let mut stmt = db.prepare(
            "SELECT order_id FROM orders WHERE uploaded_at IS NOT NULL AND has_local_changes = 0 AND uploaded_at < ?1",
        )?;
        let order_ids: Vec<String> = stmt
            .query_map(params![cutoff_rfc3339], |r| r.get(0))?
            .collect::<Result<Vec<_>, _>>()?;
        drop(stmt);
        drop(db);

        for oid in &order_ids {
            for att in self.list_attachments_for_order(oid)? {
                let p = self.attachment_path(&att.attachment_id);
                let _ = fs::remove_file(p);
            }
            self.db().execute("DELETE FROM attachments WHERE order_id = ?1", params![oid])?;
            self.db().execute("DELETE FROM local_audit_log WHERE order_id = ?1", params![oid])?;
            self.db().execute("DELETE FROM orders WHERE order_id = ?1", params![oid])?;
        }
        Ok(order_ids.len())
    }

    fn attachment_path(&self, attachment_id: &str) -> PathBuf {
        let safe: String = attachment_id
            .chars()
            .map(|c| if c.is_ascii_alphanumeric() || c == '-' || c == '_' { c } else { '_' })
            .collect();
        self.vault_dir.join(format!("{safe}.enc"))
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::crypto::create_kdf_header_with_params;
    use tempfile::tempdir;

    #[test]
    fn encrypted_sqlite_and_photo_vault_hide_plaintext_on_disk() {
        let dir = tempdir().unwrap();
        let store = EncryptedLocalStore::open(dir.path()).unwrap();
        let (_, key) = create_kdf_header_with_params("Baustelle#2026!", 1024, 1, 1).unwrap();

        let creds = StoredBridgeCredentials {
            bridge_type: "postgres".into(),
            host: "bridge.internal".into(),
            port: 5432,
            database: "pruef_bridge".into(),
            auth_mode: "mode2".into(),
            db_user: "pruef_bridge_tablet".into(),
            db_password: "SUPER_SECRET_PASSWORD_99".into(),
            device_id: "dev-1".into(),
            device_token: "TOP_SECRET_DEVICE_TOKEN".into(),
            ca_pem_or_pin: "sha256:1234".into(),
        };
        store.save_bridge_credentials(&key, &creds).unwrap();
        let loaded = store.load_bridge_credentials(&key).unwrap().unwrap();
        assert_eq!(loaded.device_token, "TOP_SECRET_DEVICE_TOKEN");

        // Ensure plaintext password/token NEVER appears in SQLite file on disk
        let db_bytes = fs::read(dir.path().join("pruef_tablet.sqlite3")).unwrap();
        let db_str = String::from_utf8_lossy(&db_bytes);
        assert!(!db_str.contains("SUPER_SECRET_PASSWORD_99"));
        assert!(!db_str.contains("TOP_SECRET_DEVICE_TOKEN"));

        // Store encrypted photo and verify disk file doesn't contain plaintext bytes
        let photo_plain = b"FAKE_JPEG_WITH_CUSTOMER_NAME_MUSTERMANN_12345";
        let rec = store
            .store_encrypted_attachment(&key, "att-1", "ord-1", "photo", "uv.jpg", "image/jpeg", photo_plain)
            .unwrap();
        assert_eq!(rec.sha256, sha256_hex(photo_plain));
        let disk_photo = fs::read(dir.path().join("vault/att-1.enc")).unwrap();
        assert!(!String::from_utf8_lossy(&disk_photo).contains("MUSTERMANN"));
        assert_eq!(
            store.load_encrypted_attachment(&key, "ord-1", "att-1").unwrap(),
            photo_plain
        );

        // Order unuploaded count & cleanup
        store
            .save_order_json(&key, "ord-1", "reserviert", true, None, r#"{"objekt":"Kunde A"}"#)
            .unwrap();
        assert_eq!(store.count_unuploaded_orders().unwrap(), 1);
        store
            .save_order_json(
                &key,
                "ord-1",
                "hochgeladen",
                false,
                Some("2025-01-01T00:00:00Z"),
                r#"{"objekt":"Kunde A"}"#,
            )
            .unwrap();
        assert_eq!(store.count_unuploaded_orders().unwrap(), 0);
        assert_eq!(
            store.purge_uploaded_orders_before("2026-01-01T00:00:00Z").unwrap(),
            1
        );
        assert!(store.load_order_json(&key, "ord-1").unwrap().is_none());
    }
}
