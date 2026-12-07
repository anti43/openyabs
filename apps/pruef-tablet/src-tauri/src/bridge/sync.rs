//! Idempotent intermediate sync, resumable 256 KB chunked upload, SHA-256 manifest builder,
//! and atomic QR device activation orchestrator.

use std::collections::HashSet;

use chrono::Utc;
use thiserror::Error;

use crate::bridge::{
    BridgeClient, BridgeError, ChunkUploadInput, FinalizeOutcome, ManifestAttachment,
    UploadManifest,
};
use crate::crypto::{sha256_hex, VaultKey};
use crate::qr::{generate_device_token, QrError, QrSetupPayload};
use crate::storage::{EncryptedLocalStore, StorageError, StoredBridgeCredentials};

/// Default chunk size: 256 KiB (within Spec 256–512 KB range for mobile/cellular resilience).
pub const DEFAULT_CHUNK_SIZE: usize = 256 * 1024;

#[derive(Debug, Error)]
pub enum SyncError {
    #[error("QR-Fehler: {0}")]
    Qr(#[from] QrError),
    #[error("Speicherfehler: {0}")]
    Storage(#[from] StorageError),
    #[error("Bridge-Fehler: {0}")]
    Bridge(#[from] BridgeError),
    #[error("Keine Bridge-Zugangsdaten eingerichtet")]
    NotConfigured,
    #[error("Auftrag lokal nicht gefunden: {0}")]
    OrderNotFound(String),
    #[error("Ungültiger Auftrags-Snapshot: {0}")]
    InvalidSnapshot(String),
}

/// Version of the order snapshot format the plugin puts on the bridge
/// (BridgeOrderSnapshot.java; example: specs/pruef-system/bridge_order_snapshot_example.json).
pub const ORDER_SNAPSHOT_VERSION: u64 = 1;

/// Protocol types the app can capture. Reports without measurements
/// ("bestandsaufnahme", "kaufberatung") have no measuring and testing phases.
pub const KNOWN_PROTOCOL_TYPES: [&str; 5] = [
    "hauptpruefung",
    "folgepruefung",
    "nachpruefung",
    "bestandsaufnahme",
    "kaufberatung",
];

/// Checks a reserved order's snapshot before the tablet works with it: supported version,
/// known protocol type and the expected order. A tablet must never capture an order whose
/// protocol type it does not know (e.g. take measurements in a Kaufberatung).
pub fn validate_order_snapshot(snapshot_json: &str, order_id: &str) -> Result<(), SyncError> {
    let v: serde_json::Value = serde_json::from_str(snapshot_json)
        .map_err(|e| SyncError::InvalidSnapshot(format!("kein gültiges JSON ({e})")))?;
    let version = v.get("snapshotVersion").and_then(|x| x.as_u64());
    if version != Some(ORDER_SNAPSHOT_VERSION) {
        return Err(SyncError::InvalidSnapshot(format!(
            "Version {version:?} nicht unterstützt (erwartet {ORDER_SNAPSHOT_VERSION}) – bitte App aktualisieren"
        )));
    }
    let typ = v.get("protokollTyp").and_then(|x| x.as_str()).unwrap_or("");
    if !KNOWN_PROTOCOL_TYPES.contains(&typ) {
        return Err(SyncError::InvalidSnapshot(format!("unbekannter Protokolltyp '{typ}'")));
    }
    if v.get("orderId").and_then(|x| x.as_str()) != Some(order_id) {
        return Err(SyncError::InvalidSnapshot("Snapshot gehört zu einem anderen Auftrag".into()));
    }
    Ok(())
}

/// Reserves an order on the bridge for this tablet and stores its snapshot encrypted as the
/// local working copy (status "reserviert"). Its keys (rollen, pflichtabfrage, knoten/daten)
/// are the ones the plugin reads back from the upload. Returns the snapshot for the UI, which
/// builds its order state from it (src/model/bridgeSnapshot.ts). Nothing is stored if the
/// snapshot is missing or invalid.
pub async fn reserve_order_for_capture<B: BridgeClient + ?Sized>(
    client: &B,
    store: &EncryptedLocalStore,
    key: &VaultKey,
    order_id: &str,
) -> Result<String, SyncError> {
    let creds = store
        .load_bridge_credentials(key)?
        .ok_or(SyncError::NotConfigured)?;
    let summary = client
        .reserve_order(&creds.device_id, &creds.device_token, order_id)
        .await?;
    let snapshot = summary
        .order_snapshot_json
        .filter(|s| !s.trim().is_empty())
        .ok_or_else(|| SyncError::InvalidSnapshot("Bridge lieferte keinen Snapshot".into()))?;
    validate_order_snapshot(&snapshot, order_id)?;
    store.save_order_json(key, order_id, "reserviert", false, None, &snapshot)?;
    Ok(snapshot)
}

#[derive(Debug, Clone)]
pub struct UploadProgressReport {
    pub order_id: String,
    pub total_chunks: u32,
    pub resumed_skipped_chunks: u32,
    pub newly_uploaded_chunks: u32,
    pub synced_audit_events: usize,
    pub outcome: FinalizeOutcome,
    pub manifest: UploadManifest,
}

pub async fn activate_tablet_from_qr<B: BridgeClient + ?Sized>(
    qr_raw: &str,
    client: &B,
    store: &EncryptedLocalStore,
    key: &VaultKey,
) -> Result<StoredBridgeCredentials, SyncError> {
    let payload = QrSetupPayload::decode(qr_raw, Utc::now())?;
    let (device_token, token_hash) = generate_device_token();
    client
        .activate_device(&payload.did, &payload.st, &token_hash)
        .await?;

    let creds = StoredBridgeCredentials {
        bridge_type: payload.bt,
        host: payload.h,
        port: payload.p,
        database: payload.db,
        auth_mode: payload.m,
        db_user: payload.u,
        db_password: payload.pw,
        device_id: payload.did,
        device_token,
        ca_pem_or_pin: payload.ca,
    };
    store.save_bridge_credentials(key, &creds)?;
    Ok(creds)
}

pub async fn sync_order_intermediate<B: BridgeClient + ?Sized>(
    client: &B,
    store: &EncryptedLocalStore,
    key: &VaultKey,
    order_id: &str,
) -> Result<usize, SyncError> {
    let creds = store
        .load_bridge_credentials(key)?
        .ok_or(SyncError::NotConfigured)?;
    let order_json = store
        .load_order_json(key, order_id)?
        .ok_or_else(|| SyncError::OrderNotFound(order_id.to_string()))?;

    client
        .sync_intermediate(&creds.device_id, &creds.device_token, order_id, &order_json)
        .await?;

    let events = store.list_unsynced_audit_events(key, order_id)?;
    let mut synced = 0usize;
    for ev in events {
        client
            .put_audit_event(&creds.device_id, &creds.device_token, &ev)
            .await?;
        store.mark_audit_event_synced(&ev.audit_id)?;
        synced += 1;
    }
    Ok(synced)
}

pub async fn upload_and_finalize_order<B: BridgeClient + ?Sized>(
    client: &B,
    store: &EncryptedLocalStore,
    key: &VaultKey,
    order_id: &str,
    chunk_size: usize,
) -> Result<UploadProgressReport, SyncError> {
    let effective_chunk_size = chunk_size.max(1024);
    let creds = store
        .load_bridge_credentials(key)?
        .ok_or(SyncError::NotConfigured)?;
    let order_json = store
        .load_order_json(key, order_id)?
        .ok_or_else(|| SyncError::OrderNotFound(order_id.to_string()))?;

    let existing_chunks: HashSet<(String, u32)> = client
        .list_uploaded_chunks(&creds.device_id, &creds.device_token, order_id)
        .await?
        .into_iter()
        .map(|c| (c.attachment_id, c.chunk_index))
        .collect();

    let attachments = store.list_attachments_for_order(order_id)?;
    let mut total_chunks: u32 = 0;
    let mut resumed_skipped: u32 = 0;
    let mut newly_uploaded: u32 = 0;
    let mut manifest_attachments = Vec::with_capacity(attachments.len());

    for att in attachments {
        let plain = store.load_encrypted_attachment(key, order_id, &att.attachment_id)?;
        let att_sha = sha256_hex(&plain);
        let chunk_count =
            ((plain.len() + effective_chunk_size - 1) / effective_chunk_size).max(1) as u32;
        total_chunks += chunk_count;

        for idx in 0..chunk_count {
            if existing_chunks.contains(&(att.attachment_id.clone(), idx)) {
                resumed_skipped += 1;
                continue;
            }
            let start = (idx as usize) * effective_chunk_size;
            let end = (start + effective_chunk_size).min(plain.len());
            let slice = &plain[start..end];
            let chunk_sha = sha256_hex(slice);
            client
                .put_chunk(
                    &creds.device_id,
                    &creds.device_token,
                    ChunkUploadInput {
                        order_id,
                        attachment_id: &att.attachment_id,
                        chunk_index: idx,
                        total_chunks: chunk_count,
                        attachment_kind: &att.kind,
                        mime_type: &att.mime_type,
                        attachment_sha256: &att_sha,
                        chunk_sha256: &chunk_sha,
                        chunk_data: slice,
                    },
                )
                .await?;
            newly_uploaded += 1;
        }

        manifest_attachments.push(ManifestAttachment {
            attachment_id: att.attachment_id,
            kind: att.kind,
            file_name: att.file_name,
            mime_type: att.mime_type,
            size_bytes: plain.len(),
            chunk_count,
            sha256: att_sha,
        });
    }

    let unsynced = store.list_unsynced_audit_events(key, order_id)?;
    let mut synced_audit = 0usize;
    for ev in unsynced {
        client
            .put_audit_event(&creds.device_id, &creds.device_token, &ev)
            .await?;
        store.mark_audit_event_synced(&ev.audit_id)?;
        synced_audit += 1;
    }

    let manifest = UploadManifest {
        order_id: order_id.to_string(),
        device_id: creds.device_id.clone(),
        payload_sha256: sha256_hex(order_json.as_bytes()),
        attachments: manifest_attachments,
        audit_event_count: synced_audit,
        finalized_at: Utc::now().to_rfc3339(),
    };
    let manifest_json = serde_json::to_string(&manifest).map_err(StorageError::Json)?;
    let manifest_sha = sha256_hex(manifest_json.as_bytes());

    let outcome = client
        .finalize_upload(
            &creds.device_id,
            &creds.device_token,
            order_id,
            &order_json,
            &manifest_json,
            &manifest_sha,
        )
        .await?;

    if outcome == FinalizeOutcome::Uploaded {
        let now = Utc::now().to_rfc3339();
        store.save_order_json(key, order_id, "hochgeladen", false, Some(&now), &order_json)?;
    } else {
        store.save_order_json(key, order_id, "konflikt", true, None, &order_json)?;
    }

    Ok(UploadProgressReport {
        order_id: order_id.to_string(),
        total_chunks,
        resumed_skipped_chunks: resumed_skipped,
        newly_uploaded_chunks: newly_uploaded,
        synced_audit_events: synced_audit,
        outcome,
        manifest,
    })
}

#[cfg(test)]
pub(crate) mod tests {
    use super::*;
    use crate::bridge::{
        BridgeInstrument, BridgeOrderSummary, BridgeRulePackage, UploadedChunkInfo,
    };
    use crate::crypto::create_kdf_header_with_params;
    use crate::qr::QR_PREFIX;
    use crate::storage::StoredAuditEvent;
    use async_trait::async_trait;
    use base64::{engine::general_purpose::URL_SAFE_NO_PAD, Engine};
    use chrono::Duration;
    use std::collections::HashMap;
    use std::sync::Mutex;
    use tempfile::tempdir;

    #[derive(Default)]
    pub(crate) struct MockBridgeState {
        setup_tokens: HashMap<String, String>,
        device_token_hashes: HashMap<String, String>,
        chunks: HashMap<(String, String, u32), (Vec<u8>, String)>,
        audit_ids: HashSet<String>,
        fail_after_n_chunks: Option<usize>,
        uploaded_chunks_counter: usize,
        force_conflict: bool,
        intermediate_syncs: usize,
        pub(crate) order_snapshot: Option<String>,
        pub(crate) available_orders: Vec<BridgeOrderSummary>,
    }

    pub(crate) struct MockBridge {
        pub(crate) state: Mutex<MockBridgeState>,
    }

    impl MockBridge {
        pub(crate) fn new(device_id: &str, setup_token: &str) -> Self {
            let mut s = MockBridgeState::default();
            s.setup_tokens.insert(device_id.into(), setup_token.into());
            Self { state: Mutex::new(s) }
        }
    }

    #[async_trait]
    impl BridgeClient for MockBridge {
        async fn activate_device(
            &self,
            device_id: &str,
            setup_token: &str,
            new_device_token_hash: &str,
        ) -> Result<(), BridgeError> {
            let mut s = self.state.lock().unwrap();
            let expected = s
                .setup_tokens
                .remove(device_id)
                .ok_or_else(|| BridgeError::Denied("Setup-Token bereits verbraucht".into()))?;
            if expected != setup_token {
                return Err(BridgeError::Denied("Ungültiges Setup-Token".into()));
            }
            s.device_token_hashes
                .insert(device_id.into(), new_device_token_hash.into());
            Ok(())
        }

        async fn get_active_rule_package(
            &self,
            _d: &str,
            _t: &str,
        ) -> Result<Option<BridgeRulePackage>, BridgeError> {
            Ok(None)
        }

        async fn list_active_instruments(
            &self,
            _d: &str,
            _t: &str,
        ) -> Result<Vec<BridgeInstrument>, BridgeError> {
            Ok(vec![])
        }

        async fn list_available_orders(
            &self,
            _d: &str,
            _t: &str,
        ) -> Result<Vec<BridgeOrderSummary>, BridgeError> {
            Ok(self.state.lock().unwrap().available_orders.clone())
        }

        async fn reserve_order(
            &self,
            _d: &str,
            _t: &str,
            order_id: &str,
        ) -> Result<BridgeOrderSummary, BridgeError> {
            let snapshot = self.state.lock().unwrap().order_snapshot.clone();
            Ok(BridgeOrderSummary {
                order_id: order_id.into(),
                status: "reserviert".into(),
                order_snapshot_json: snapshot.or_else(|| Some("{}".into())),
            })
        }

        async fn sync_intermediate(
            &self,
            device_id: &str,
            device_token: &str,
            _o: &str,
            _r: &str,
        ) -> Result<(), BridgeError> {
            let mut s = self.state.lock().unwrap();
            let h = s.device_token_hashes.get(device_id).cloned().unwrap_or_default();
            if h != sha256_hex(device_token.as_bytes()) {
                return Err(BridgeError::Denied("Ungültiges Device-Token".into()));
            }
            s.intermediate_syncs += 1;
            Ok(())
        }

        async fn put_chunk(
            &self,
            device_id: &str,
            device_token: &str,
            chunk: ChunkUploadInput<'_>,
        ) -> Result<(), BridgeError> {
            assert_eq!(sha256_hex(chunk.chunk_data), chunk.chunk_sha256);
            let mut s = self.state.lock().unwrap();
            let h = s.device_token_hashes.get(device_id).cloned().unwrap_or_default();
            if h != sha256_hex(device_token.as_bytes()) {
                return Err(BridgeError::Denied("Ungültiges Device-Token".into()));
            }
            if let Some(limit) = s.fail_after_n_chunks {
                if s.uploaded_chunks_counter >= limit {
                    return Err(BridgeError::Connection("Mobilfunk-Abbruch simuliert".into()));
                }
            }
            s.chunks.insert(
                (chunk.order_id.into(), chunk.attachment_id.into(), chunk.chunk_index),
                (chunk.chunk_data.to_vec(), chunk.chunk_sha256.into()),
            );
            s.uploaded_chunks_counter += 1;
            Ok(())
        }

        async fn list_uploaded_chunks(
            &self,
            _d: &str,
            _t: &str,
            order_id: &str,
        ) -> Result<Vec<UploadedChunkInfo>, BridgeError> {
            let s = self.state.lock().unwrap();
            let mut out: Vec<UploadedChunkInfo> = s
                .chunks
                .iter()
                .filter(|((o, _, _), _)| o == order_id)
                .map(|((_, a, i), (_, sha))| UploadedChunkInfo {
                    attachment_id: a.clone(),
                    chunk_index: *i,
                    chunk_sha256: sha.clone(),
                })
                .collect();
            out.sort_by_key(|c| (c.attachment_id.clone(), c.chunk_index));
            Ok(out)
        }

        async fn put_audit_event(
            &self,
            _d: &str,
            _t: &str,
            event: &StoredAuditEvent,
        ) -> Result<(), BridgeError> {
            self.state.lock().unwrap().audit_ids.insert(event.audit_id.clone());
            Ok(())
        }

        async fn finalize_upload(
            &self,
            _d: &str,
            _t: &str,
            _o: &str,
            _r: &str,
            manifest_json: &str,
            manifest_sha256: &str,
        ) -> Result<FinalizeOutcome, BridgeError> {
            assert_eq!(sha256_hex(manifest_json.as_bytes()), manifest_sha256);
            if self.state.lock().unwrap().force_conflict {
                Ok(FinalizeOutcome::Conflict)
            } else {
                Ok(FinalizeOutcome::Uploaded)
            }
        }
    }

    #[tokio::test]
    async fn atomic_qr_activation_intermediate_sync_and_resumable_chunked_upload() {
        let dir = tempdir().unwrap();
        let store = EncryptedLocalStore::open(dir.path()).unwrap();
        let (_, key) = create_kdf_header_with_params("Baustelle#2026!", 1024, 1, 1).unwrap();

        let qr_payload = QrSetupPayload {
            v: 1,
            bt: "postgres".into(),
            h: "bridge.internal".into(),
            p: 5432,
            db: "pruef_bridge".into(),
            m: "mode2".into(),
            u: "pruef_bridge_tablet".into(),
            pw: "pw".into(),
            did: "dev-tablet-1".into(),
            st: "one-time-setup-token".into(),
            exp: (Utc::now() + Duration::minutes(15)).to_rfc3339(),
            ca: "sha256:cafebabe".into(),
        };
        let qr_raw = format!(
            "{}{}",
            QR_PREFIX,
            URL_SAFE_NO_PAD.encode(serde_json::to_vec(&qr_payload).unwrap())
        );

        let bridge = MockBridge::new("dev-tablet-1", "one-time-setup-token");
        activate_tablet_from_qr(&qr_raw, &bridge, &store, &key)
            .await
            .unwrap();
        assert!(activate_tablet_from_qr(&qr_raw, &bridge, &store, &key)
            .await
            .is_err());

        store
            .save_order_json(&key, "ord-1", "reserviert", true, None, r#"{"nodes":[]}"#)
            .unwrap();
        store
            .append_audit_event(
                &key,
                &StoredAuditEvent {
                    audit_id: "aud-1".into(),
                    order_id: "ord-1".into(),
                    occurred_at: Utc::now().to_rfc3339(),
                    actor: "Max Prüfer".into(),
                    entity_type: "node".into(),
                    entity_id: "sk-1".into(),
                    action: "measure".into(),
                    field_name: Some("r_iso".into()),
                    old_value: None,
                    new_value: Some("> 500".into()),
                    reason: None,
                    synced: false,
                },
            )
            .unwrap();
        let photo_data = vec![0xABu8; 5 * 1024];
        store
            .store_encrypted_attachment(&key, "photo-1", "ord-1", "photo", "hv.jpg", "image/jpeg", &photo_data)
            .unwrap();

        let synced_audit = sync_order_intermediate(&bridge, &store, &key, "ord-1")
            .await
            .unwrap();
        assert_eq!(synced_audit, 1);

        bridge.state.lock().unwrap().fail_after_n_chunks = Some(2);
        assert!(upload_and_finalize_order(&bridge, &store, &key, "ord-1", 1024)
            .await
            .is_err());

        bridge.state.lock().unwrap().fail_after_n_chunks = None;
        let report = upload_and_finalize_order(&bridge, &store, &key, "ord-1", 1024)
            .await
            .unwrap();
        assert_eq!(report.total_chunks, 5);
        assert_eq!(report.resumed_skipped_chunks, 2);
        assert_eq!(report.newly_uploaded_chunks, 3);
        assert_eq!(report.outcome, FinalizeOutcome::Uploaded);
        assert_eq!(report.manifest.attachments[0].sha256, sha256_hex(&photo_data));
        assert_eq!(store.count_unuploaded_orders().unwrap(), 0);
    }

    #[tokio::test]
    async fn reserves_order_and_stores_the_snapshot_with_its_protocol_type() {
        let dir = tempdir().unwrap();
        let store = EncryptedLocalStore::open(dir.path()).unwrap();
        let (_, key) = create_kdf_header_with_params("Baustelle#2026!", 1024, 1, 1).unwrap();
        store
            .save_bridge_credentials(
                &key,
                &StoredBridgeCredentials {
                    bridge_type: "postgres".into(),
                    host: "bridge.internal".into(),
                    port: 5432,
                    database: "pruef_bridge".into(),
                    auth_mode: "mode2".into(),
                    db_user: "pruef_bridge_tablet".into(),
                    db_password: "pw".into(),
                    device_id: "dev-tablet-1".into(),
                    device_token: "token".into(),
                    ca_pem_or_pin: "sha256:cafebabe".into(),
                },
            )
            .unwrap();
        let bridge = MockBridge::new("dev-tablet-1", "setup");

        // contract example shared with the plugin and the app tests
        let example = include_str!("../../../../../specs/pruef-system/bridge_order_snapshot_example.json");
        let order_id = "01936f2a-7b00-7000-8000-000000000001";
        bridge.state.lock().unwrap().order_snapshot = Some(example.to_string());
        let snapshot = reserve_order_for_capture(&bridge, &store, &key, order_id)
            .await
            .unwrap();
        let v: serde_json::Value = serde_json::from_str(&snapshot).unwrap();
        assert_eq!(v["protokollTyp"], "kaufberatung");
        assert_eq!(store.load_order_json(&key, order_id).unwrap().as_deref(), Some(example));

        // unknown protocol type or other version: rejected, nothing stored
        for bad in [
            example.replace("\"kaufberatung\"", "\"sk3602\""),
            example.replace("\"snapshotVersion\": 1", "\"snapshotVersion\": 2"),
        ] {
            bridge.state.lock().unwrap().order_snapshot = Some(bad);
            let err = reserve_order_for_capture(&bridge, &store, &key, "ord-x").await;
            assert!(matches!(err, Err(SyncError::InvalidSnapshot(_))));
        }
        assert!(store.load_order_json(&key, "ord-x").unwrap().is_none());

        // the mock's default "{}" has no version
        bridge.state.lock().unwrap().order_snapshot = None;
        assert!(reserve_order_for_capture(&bridge, &store, &key, "ord-y").await.is_err());
    }
}
