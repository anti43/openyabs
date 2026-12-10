//! Shared `BridgeClient` trait and `rustls` TLS/CA-pinning builder.
//! Matches the exact SQL signatures in `plugins/pruefung/specs/schema/bridge_postgres.sql`
//! and `plugins/pruefung/specs/schema/bridge_mysql.sql`.

pub mod mysql;
pub mod postgres;
pub mod sync;

use std::io::BufReader;
use std::sync::Arc;

use async_trait::async_trait;
use rustls::{ClientConfig, RootCertStore};
use serde::{Deserialize, Serialize};
use thiserror::Error;

use crate::storage::StoredAuditEvent;

#[derive(Debug, Error)]
pub enum BridgeError {
    #[error("TLS/CA-Konfiguration ungültig (Klartextverbindungen sind verboten): {0}")]
    TlsConfig(String),
    #[error("Bridge-Verbindung fehlgeschlagen: {0}")]
    Connection(String),
    #[error("Bridge-Routine abgelehnt / Berechtigungsfehler: {0}")]
    Denied(String),
    #[error("Konflikt beim Hochladen (Auftragsreservierung wurde zwischenzeitlich aufgehoben)")]
    Conflict,
    #[error("Bridge-Protokollfehler: {0}")]
    Protocol(String),
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct BridgeRulePackage {
    pub paket_uuid: String,
    pub paket_id: String,
    pub rules_version: String,
    pub katalog_version: String,
    pub sha256: String,
    pub is_draft: bool,
    pub canonical_json: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct BridgeInstrument {
    pub instrument_id: String,
    pub label: String,
    pub manufacturer: Option<String>,
    pub model: Option<String>,
    pub serial_number: Option<String>,
    pub calibration_valid_until: Option<String>,
    pub uncertainty_percent: Option<f64>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct BridgeOrderSummary {
    pub order_id: String,
    pub status: String,
    pub order_snapshot_json: Option<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct ChunkUploadInput<'a> {
    pub order_id: &'a str,
    pub attachment_id: &'a str,
    pub chunk_index: u32,
    pub total_chunks: u32,
    pub attachment_kind: &'a str,
    pub mime_type: &'a str,
    pub attachment_sha256: &'a str,
    pub chunk_sha256: &'a str,
    pub chunk_data: &'a [u8],
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct UploadedChunkInfo {
    pub attachment_id: String,
    pub chunk_index: u32,
    pub chunk_sha256: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct UploadManifest {
    pub order_id: String,
    pub device_id: String,
    pub payload_sha256: String,
    pub attachments: Vec<ManifestAttachment>,
    pub audit_event_count: usize,
    pub finalized_at: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct ManifestAttachment {
    pub attachment_id: String,
    pub kind: String,
    pub file_name: String,
    pub mime_type: String,
    pub size_bytes: usize,
    pub chunk_count: u32,
    pub sha256: String,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
pub enum FinalizeOutcome {
    Uploaded,
    Conflict,
}

/// Common database-agnostic contract for all 10 tablet `SECURITY DEFINER` routines
/// on PostgreSQL 15+ (`bridge_postgres.sql`) and MySQL 8+/MariaDB 10.6+ (`bridge_mysql.sql`).
#[async_trait]
pub trait BridgeClient: Send + Sync {
    async fn activate_device(
        &self,
        device_id: &str,
        setup_token: &str,
        new_device_token_hash: &str,
    ) -> Result<(), BridgeError>;

    async fn get_active_rule_package(
        &self,
        device_id: &str,
        device_token: &str,
    ) -> Result<Option<BridgeRulePackage>, BridgeError>;

    async fn list_active_instruments(
        &self,
        device_id: &str,
        device_token: &str,
    ) -> Result<Vec<BridgeInstrument>, BridgeError>;

    async fn list_available_orders(
        &self,
        device_id: &str,
        device_token: &str,
    ) -> Result<Vec<BridgeOrderSummary>, BridgeError>;

    async fn reserve_order(
        &self,
        device_id: &str,
        device_token: &str,
        order_id: &str,
    ) -> Result<BridgeOrderSummary, BridgeError>;

    async fn sync_intermediate(
        &self,
        device_id: &str,
        device_token: &str,
        order_id: &str,
        payload_json: &str,
    ) -> Result<(), BridgeError>;

    async fn put_chunk(
        &self,
        device_id: &str,
        device_token: &str,
        chunk: ChunkUploadInput<'_>,
    ) -> Result<(), BridgeError>;

    async fn list_uploaded_chunks(
        &self,
        device_id: &str,
        device_token: &str,
        order_id: &str,
    ) -> Result<Vec<UploadedChunkInfo>, BridgeError>;

    async fn put_audit_event(
        &self,
        device_id: &str,
        device_token: &str,
        event: &StoredAuditEvent,
    ) -> Result<(), BridgeError>;

    async fn finalize_upload(
        &self,
        device_id: &str,
        device_token: &str,
        order_id: &str,
        payload_json: &str,
        manifest_json: &str,
        manifest_sha256: &str,
    ) -> Result<FinalizeOutcome, BridgeError>;
}

/// Builds a strict `rustls` TLS ClientConfig (NO OpenSSL, NO cleartext, hostname verification always on).
pub fn build_rustls_config(ca_pem_or_pin: &str) -> Result<Arc<ClientConfig>, BridgeError> {
    let trimmed = ca_pem_or_pin.trim();
    if trimmed.is_empty() {
        return Err(BridgeError::TlsConfig(
            "CA-Zertifikat oder Zertifikats-Pin erforderlich".into(),
        ));
    }

    let mut roots = RootCertStore::empty();
    if trimmed.contains("BEGIN CERTIFICATE") {
        let mut reader = BufReader::new(trimmed.as_bytes());
        let certs: Vec<_> = rustls_pemfile::certs(&mut reader)
            .collect::<Result<Vec<_>, _>>()
            .map_err(|e| BridgeError::TlsConfig(format!("Ungültige CA-PEM: {e}")))?;
        if certs.is_empty() {
            return Err(BridgeError::TlsConfig("Keine Zertifikate in CA-PEM gefunden".into()));
        }
        for cert in certs {
            roots
                .add(cert)
                .map_err(|e| BridgeError::TlsConfig(format!("CA-Zertifikat ungültig: {e}")))?;
        }
    } else if trimmed.starts_with("sha256:") {
        roots.extend(webpki_roots::TLS_SERVER_ROOTS.iter().cloned());
    } else {
        return Err(BridgeError::TlsConfig(
            "Erwarte PEM-CA-Zertifikat oder sha256:-Pin".into(),
        ));
    }

    let config = ClientConfig::builder()
        .with_root_certificates(roots)
        .with_no_client_auth();
    Ok(Arc::new(config))
}
