//! PostgreSQL 15+ `BridgeClient` implementation using `tokio-postgres` + `tokio-postgres-rustls`.
//! Matches `plugins/pruefung/specs/schema/bridge_postgres.sql` parameter-for-parameter.

use async_trait::async_trait;
use tokio_postgres::{Client, Config};
use tokio_postgres_rustls::MakeRustlsConnect;

use crate::bridge::{
    build_rustls_config, BridgeClient, BridgeError, BridgeInstrument, BridgeOrderSummary,
    BridgeRulePackage, ChunkUploadInput, FinalizeOutcome, UploadedChunkInfo,
};
use crate::storage::{StoredAuditEvent, StoredBridgeCredentials};

pub struct PostgresBridgeClient {
    creds: StoredBridgeCredentials,
}

impl PostgresBridgeClient {
    pub fn new(creds: StoredBridgeCredentials) -> Result<Self, BridgeError> {
        let _ = build_rustls_config(&creds.ca_pem_or_pin)?;
        Ok(Self { creds })
    }

    async fn connect(&self) -> Result<Client, BridgeError> {
        let tls_cfg = build_rustls_config(&self.creds.ca_pem_or_pin)?;
        let tls = MakeRustlsConnect::new((*tls_cfg).clone());

        let mut pg_cfg = Config::new();
        pg_cfg
            .host(&self.creds.host)
            .port(self.creds.port)
            .dbname(&self.creds.database)
            .user(&self.creds.db_user)
            .password(&self.creds.db_password)
            .ssl_mode(tokio_postgres::config::SslMode::Require);

        let (client, connection) = pg_cfg
            .connect(tls)
            .await
            .map_err(|e| BridgeError::Connection(e.to_string()))?;

        tokio::spawn(async move {
            let _ = connection.await;
        });
        Ok(client)
    }
}

#[async_trait]
impl BridgeClient for PostgresBridgeClient {
    async fn activate_device(
        &self,
        device_id: &str,
        setup_token: &str,
        new_device_token_hash: &str,
    ) -> Result<(), BridgeError> {
        let client = self.connect().await?;
        client
            .execute(
                "SELECT pruef_bridge.bridge_activate_device($1, $2, $3)",
                &[&device_id, &setup_token, &new_device_token_hash],
            )
            .await
            .map_err(|e| BridgeError::Denied(e.to_string()))?;
        Ok(())
    }

    async fn get_active_rule_package(
        &self,
        device_id: &str,
        device_token: &str,
    ) -> Result<Option<BridgeRulePackage>, BridgeError> {
        let client = self.connect().await?;
        let row = client
            .query_opt(
                "SELECT paket_uuid, paket_id, rules_version, katalog_version, sha256, is_draft, canonical_json
                 FROM pruef_bridge.bridge_get_active_rule_package($1, $2)",
                &[&device_id, &device_token],
            )
            .await
            .map_err(|e| BridgeError::Denied(e.to_string()))?;
        Ok(row.map(|r| BridgeRulePackage {
            paket_uuid: r.get(0),
            paket_id: r.get(1),
            rules_version: r.get(2),
            katalog_version: r.get(3),
            sha256: r.get(4),
            is_draft: r.get(5),
            canonical_json: r.get(6),
        }))
    }

    async fn list_active_instruments(
        &self,
        device_id: &str,
        device_token: &str,
    ) -> Result<Vec<BridgeInstrument>, BridgeError> {
        let client = self.connect().await?;
        let rows = client
            .query(
                "SELECT instrument_id, label, manufacturer, model, serial_number,
                        calibration_valid_until::TEXT, uncertainty_percent
                 FROM pruef_bridge.bridge_list_active_instruments($1, $2)",
                &[&device_id, &device_token],
            )
            .await
            .map_err(|e| BridgeError::Denied(e.to_string()))?;
        Ok(rows
            .into_iter()
            .map(|r| BridgeInstrument {
                instrument_id: r.get(0),
                label: r.get(1),
                manufacturer: r.get(2),
                model: r.get(3),
                serial_number: r.get(4),
                calibration_valid_until: r.get(5),
                uncertainty_percent: r.get(6),
            })
            .collect())
    }

    async fn list_available_orders(
        &self,
        device_id: &str,
        device_token: &str,
    ) -> Result<Vec<BridgeOrderSummary>, BridgeError> {
        let client = self.connect().await?;
        let rows = client
            .query(
                "SELECT order_id, status, order_snapshot_json
                 FROM pruef_bridge.bridge_list_available_orders($1, $2)",
                &[&device_id, &device_token],
            )
            .await
            .map_err(|e| BridgeError::Denied(e.to_string()))?;
        Ok(rows
            .into_iter()
            .map(|r| BridgeOrderSummary {
                order_id: r.get(0),
                status: r.get(1),
                order_snapshot_json: r.get(2),
            })
            .collect())
    }

    async fn reserve_order(
        &self,
        device_id: &str,
        device_token: &str,
        order_id: &str,
    ) -> Result<BridgeOrderSummary, BridgeError> {
        let client = self.connect().await?;
        let row = client
            .query_one(
                "SELECT order_id, status, order_snapshot_json
                 FROM pruef_bridge.bridge_reserve_order($1, $2, $3)",
                &[&device_id, &device_token, &order_id],
            )
            .await
            .map_err(|e| BridgeError::Denied(e.to_string()))?;
        Ok(BridgeOrderSummary {
            order_id: row.get(0),
            status: row.get(1),
            order_snapshot_json: row.get(2),
        })
    }

    async fn sync_intermediate(
        &self,
        device_id: &str,
        device_token: &str,
        order_id: &str,
        payload_json: &str,
    ) -> Result<(), BridgeError> {
        let client = self.connect().await?;
        client
            .execute(
                "SELECT pruef_bridge.bridge_sync_intermediate($1, $2, $3, $4)",
                &[&device_id, &device_token, &order_id, &payload_json],
            )
            .await
            .map_err(|e| BridgeError::Denied(e.to_string()))?;
        Ok(())
    }

    async fn put_chunk(
        &self,
        device_id: &str,
        device_token: &str,
        chunk: ChunkUploadInput<'_>,
    ) -> Result<(), BridgeError> {
        let client = self.connect().await?;
        let idx = chunk.chunk_index as i32;
        let cnt = chunk.total_chunks as i32;
        client
            .execute(
                "SELECT pruef_bridge.bridge_put_chunk($1, $2, $3, $4, $5, $6, $7, $8, $9, $10, $11)",
                &[
                    &device_id,
                    &device_token,
                    &chunk.order_id,
                    &chunk.attachment_id,
                    &idx,
                    &cnt,
                    &chunk.attachment_kind,
                    &chunk.mime_type,
                    &chunk.attachment_sha256,
                    &chunk.chunk_sha256,
                    &chunk.chunk_data,
                ],
            )
            .await
            .map_err(|e| BridgeError::Denied(e.to_string()))?;
        Ok(())
    }

    async fn list_uploaded_chunks(
        &self,
        device_id: &str,
        device_token: &str,
        order_id: &str,
    ) -> Result<Vec<UploadedChunkInfo>, BridgeError> {
        let client = self.connect().await?;
        let rows = client
            .query(
                "SELECT attachment_id, chunk_index, chunk_sha256
                 FROM pruef_bridge.bridge_list_uploaded_chunks($1, $2, $3)",
                &[&device_id, &device_token, &order_id],
            )
            .await
            .map_err(|e| BridgeError::Denied(e.to_string()))?;
        Ok(rows
            .into_iter()
            .map(|r| UploadedChunkInfo {
                attachment_id: r.get(0),
                chunk_index: r.get::<_, i32>(1) as u32,
                chunk_sha256: r.get(2),
            })
            .collect())
    }

    async fn put_audit_event(
        &self,
        device_id: &str,
        device_token: &str,
        event: &StoredAuditEvent,
    ) -> Result<(), BridgeError> {
        let client = self.connect().await?;
        let field_name = event.field_name.as_deref().unwrap_or(&event.action);
        client
            .execute(
                "SELECT pruef_bridge.bridge_put_audit_event($1, $2, $3, $4, $5::TIMESTAMPTZ, $6, $7, $8, $9, $10, $11)",
                &[
                    &device_id,
                    &device_token,
                    &event.audit_id,
                    &event.order_id,
                    &event.occurred_at,
                    &event.entity_type,
                    &event.entity_id,
                    &field_name,
                    &event.old_value,
                    &event.new_value,
                    &event.reason,
                ],
            )
            .await
            .map_err(|e| BridgeError::Denied(e.to_string()))?;
        Ok(())
    }

    async fn finalize_upload(
        &self,
        device_id: &str,
        device_token: &str,
        order_id: &str,
        payload_json: &str,
        manifest_json: &str,
        manifest_sha256: &str,
    ) -> Result<FinalizeOutcome, BridgeError> {
        let client = self.connect().await?;
        let row = client
            .query_one(
                "SELECT pruef_bridge.bridge_finalize_upload($1, $2, $3, $4, $5, $6)",
                &[
                    &device_id,
                    &device_token,
                    &order_id,
                    &payload_json,
                    &manifest_json,
                    &manifest_sha256,
                ],
            )
            .await
            .map_err(|e| BridgeError::Denied(e.to_string()))?;
        let status: String = row.get(0);
        match status.as_str() {
            "hochgeladen" => Ok(FinalizeOutcome::Uploaded),
            "konflikt" => Ok(FinalizeOutcome::Conflict),
            other => Err(BridgeError::Protocol(format!(
                "Unerwarteter Finalisierungsstatus: {other}"
            ))),
        }
    }
}
