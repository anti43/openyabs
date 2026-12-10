//! MySQL 8.0+ / MariaDB 10.6+ `BridgeClient` implementation using `mysql_async` with `rustls`.
//! Matches `plugins/pruefung/specs/schema/bridge_mysql.sql` parameter-for-parameter (Stored Procedures only).

use async_trait::async_trait;
use mysql_async::{prelude::Queryable, Conn, OptsBuilder, Pool, SslOpts};

use crate::bridge::{
    build_rustls_config, BridgeClient, BridgeError, BridgeInstrument, BridgeOrderSummary,
    BridgeRulePackage, ChunkUploadInput, FinalizeOutcome, UploadedChunkInfo,
};
use crate::storage::{StoredAuditEvent, StoredBridgeCredentials};

pub struct MysqlBridgeClient {
    creds: StoredBridgeCredentials,
}

impl MysqlBridgeClient {
    pub fn new(creds: StoredBridgeCredentials) -> Result<Self, BridgeError> {
        let _ = build_rustls_config(&creds.ca_pem_or_pin)?;
        Ok(Self { creds })
    }

    async fn connect(&self) -> Result<(Pool, Conn), BridgeError> {
        let mut ssl_opts = SslOpts::default()
            .with_danger_accept_invalid_certs(false)
            .with_danger_skip_domain_validation(false);

        if self.creds.ca_pem_or_pin.contains("BEGIN CERTIFICATE") {
            ssl_opts = ssl_opts.with_root_certs(vec![self
                .creds
                .ca_pem_or_pin
                .as_bytes()
                .to_vec()
                .into()]);
        }

        let opts = OptsBuilder::default()
            .ip_or_hostname(&self.creds.host)
            .tcp_port(self.creds.port)
            .db_name(Some(&self.creds.database))
            .user(Some(&self.creds.db_user))
            .pass(Some(&self.creds.db_password))
            .ssl_opts(ssl_opts);

        let pool = Pool::new(opts);
        let conn = pool
            .get_conn()
            .await
            .map_err(|e| BridgeError::Connection(e.to_string()))?;
        Ok((pool, conn))
    }
}

#[async_trait]
impl BridgeClient for MysqlBridgeClient {
    async fn activate_device(
        &self,
        device_id: &str,
        setup_token: &str,
        new_device_token_hash: &str,
    ) -> Result<(), BridgeError> {
        let (pool, mut conn) = self.connect().await?;
        let res = conn
            .exec_drop(
                "CALL bridge_activate_device(?, ?, ?)",
                (device_id, setup_token, new_device_token_hash),
            )
            .await
            .map_err(|e| BridgeError::Denied(e.to_string()));
        drop(conn);
        let _ = pool.disconnect().await;
        res
    }

    async fn get_active_rule_package(
        &self,
        device_id: &str,
        device_token: &str,
    ) -> Result<Option<BridgeRulePackage>, BridgeError> {
        let (pool, mut conn) = self.connect().await?;
        let rows: Vec<(String, String, String, String, String, u8, String, String)> = conn
            .exec(
                "CALL bridge_get_active_rule_package(?, ?)",
                (device_id, device_token),
            )
            .await
            .map_err(|e| BridgeError::Denied(e.to_string()))?;
        drop(conn);
        let _ = pool.disconnect().await;
        Ok(rows.into_iter().next().map(|r| BridgeRulePackage {
            paket_uuid: r.0,
            paket_id: r.1,
            rules_version: r.2,
            katalog_version: r.3,
            sha256: r.4,
            is_draft: r.5 != 0,
            canonical_json: r.6,
        }))
    }

    async fn list_active_instruments(
        &self,
        device_id: &str,
        device_token: &str,
    ) -> Result<Vec<BridgeInstrument>, BridgeError> {
        let (pool, mut conn) = self.connect().await?;
        let rows: Vec<(String, String, Option<String>, Option<String>, Option<String>, Option<String>, Option<f64>)> = conn
            .exec(
                "CALL bridge_list_active_instruments(?, ?)",
                (device_id, device_token),
            )
            .await
            .map_err(|e| BridgeError::Denied(e.to_string()))?;
        drop(conn);
        let _ = pool.disconnect().await;
        Ok(rows
            .into_iter()
            .map(|r| BridgeInstrument {
                instrument_id: r.0,
                label: r.1,
                manufacturer: r.2,
                model: r.3,
                serial_number: r.4,
                calibration_valid_until: r.5,
                uncertainty_percent: r.6,
            })
            .collect())
    }

    async fn list_available_orders(
        &self,
        device_id: &str,
        device_token: &str,
    ) -> Result<Vec<BridgeOrderSummary>, BridgeError> {
        let (pool, mut conn) = self.connect().await?;
        let rows: Vec<(String, String, Option<String>, Option<String>, Option<String>)> = conn
            .exec(
                "CALL bridge_list_available_orders(?, ?)",
                (device_id, device_token),
            )
            .await
            .map_err(|e| BridgeError::Denied(e.to_string()))?;
        drop(conn);
        let _ = pool.disconnect().await;
        Ok(rows
            .into_iter()
            .map(|r| BridgeOrderSummary {
                order_id: r.0,
                status: r.1,
                order_snapshot_json: r.2,
            })
            .collect())
    }

    async fn reserve_order(
        &self,
        device_id: &str,
        device_token: &str,
        order_id: &str,
    ) -> Result<BridgeOrderSummary, BridgeError> {
        let (pool, mut conn) = self.connect().await?;
        let rows: Vec<(String, String, Option<String>)> = conn
            .exec(
                "CALL bridge_reserve_order(?, ?, ?)",
                (device_id, device_token, order_id),
            )
            .await
            .map_err(|e| BridgeError::Denied(e.to_string()))?;
        drop(conn);
        let _ = pool.disconnect().await;
        let row = rows
            .into_iter()
            .next()
            .ok_or_else(|| BridgeError::Protocol("Leere Antwort von bridge_reserve_order".into()))?;
        Ok(BridgeOrderSummary {
            order_id: row.0,
            status: row.1,
            order_snapshot_json: row.2,
        })
    }

    async fn sync_intermediate(
        &self,
        device_id: &str,
        device_token: &str,
        order_id: &str,
        payload_json: &str,
    ) -> Result<(), BridgeError> {
        let (pool, mut conn) = self.connect().await?;
        let res = conn
            .exec_drop(
                "CALL bridge_sync_intermediate(?, ?, ?, ?)",
                (device_id, device_token, order_id, payload_json),
            )
            .await
            .map_err(|e| BridgeError::Denied(e.to_string()));
        drop(conn);
        let _ = pool.disconnect().await;
        res
    }

    async fn put_chunk(
        &self,
        device_id: &str,
        device_token: &str,
        chunk: ChunkUploadInput<'_>,
    ) -> Result<(), BridgeError> {
        let (pool, mut conn) = self.connect().await?;
        let res = conn
            .exec_drop(
                "CALL bridge_put_chunk(?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                (
                    device_id,
                    device_token,
                    chunk.order_id,
                    chunk.attachment_id,
                    chunk.chunk_index,
                    chunk.total_chunks,
                    chunk.attachment_kind,
                    chunk.mime_type,
                    chunk.attachment_sha256,
                    chunk.chunk_sha256,
                    chunk.chunk_data,
                ),
            )
            .await
            .map_err(|e| BridgeError::Denied(e.to_string()));
        drop(conn);
        let _ = pool.disconnect().await;
        res
    }

    async fn list_uploaded_chunks(
        &self,
        device_id: &str,
        device_token: &str,
        order_id: &str,
    ) -> Result<Vec<UploadedChunkInfo>, BridgeError> {
        let (pool, mut conn) = self.connect().await?;
        let rows: Vec<(String, u32, String)> = conn
            .exec(
                "CALL bridge_list_uploaded_chunks(?, ?, ?)",
                (device_id, device_token, order_id),
            )
            .await
            .map_err(|e| BridgeError::Denied(e.to_string()))?;
        drop(conn);
        let _ = pool.disconnect().await;
        Ok(rows
            .into_iter()
            .map(|r| UploadedChunkInfo {
                attachment_id: r.0,
                chunk_index: r.1,
                chunk_sha256: r.2,
            })
            .collect())
    }

    async fn put_audit_event(
        &self,
        device_id: &str,
        device_token: &str,
        event: &StoredAuditEvent,
    ) -> Result<(), BridgeError> {
        let (pool, mut conn) = self.connect().await?;
        let field_name = event.field_name.as_deref().unwrap_or(&event.action);
        // Convert RFC3339 timestamp to MySQL DATETIME(3) string 'YYYY-MM-DD HH:MM:SS.mmm'
        let mysql_ts = event
            .occurred_at
            .replace('T', " ")
            .trim_end_matches('Z')
            .chars()
            .take(23)
            .collect::<String>();
        let res = conn
            .exec_drop(
                "CALL bridge_put_audit_event(?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                (
                    device_id,
                    device_token,
                    &event.audit_id,
                    &event.order_id,
                    mysql_ts,
                    &event.entity_type,
                    &event.entity_id,
                    field_name,
                    &event.old_value,
                    &event.new_value,
                    &event.reason,
                ),
            )
            .await
            .map_err(|e| BridgeError::Denied(e.to_string()));
        drop(conn);
        let _ = pool.disconnect().await;
        res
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
        let (pool, mut conn) = self.connect().await?;
        let rows: Vec<(String,)> = conn
            .exec(
                "CALL bridge_finalize_upload(?, ?, ?, ?, ?, ?)",
                (
                    device_id,
                    device_token,
                    order_id,
                    payload_json,
                    manifest_json,
                    manifest_sha256,
                ),
            )
            .await
            .map_err(|e| BridgeError::Denied(e.to_string()))?;
        drop(conn);
        let _ = pool.disconnect().await;
        let status = rows.first().map(|r| r.0.as_str()).unwrap_or("");
        match status {
            "hochgeladen" => Ok(FinalizeOutcome::Uploaded),
            "konflikt" => Ok(FinalizeOutcome::Conflict),
            other => Err(BridgeError::Protocol(format!(
                "Unerwarteter Finalisierungsstatus: {other}"
            ))),
        }
    }
}
