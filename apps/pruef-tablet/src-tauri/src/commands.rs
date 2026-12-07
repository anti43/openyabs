//! IPC command boundary between the React/TypeScript WebView and the Rust core.
//! SECURITY INVARIANT: Database passwords, `device_token`, and raw `VaultKey` bytes are
//! NEVER serialized or returned across this boundary.

use serde::{Deserialize, Serialize};

use crate::storage::StoredBridgeCredentials;

/// Sanitized connection status safe to expose to the WebView.
#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct PublicBridgeSummary {
    pub configured: bool,
    pub bridge_type: Option<String>,
    pub host: Option<String>,
    pub port: Option<u16>,
    pub database: Option<String>,
    pub auth_mode: Option<String>,
    pub device_id: Option<String>,
    pub unuploaded_order_count: usize,
}

impl PublicBridgeSummary {
    pub fn from_credentials(creds: Option<&StoredBridgeCredentials>, unuploaded: usize) -> Self {
        match creds {
            Some(c) => Self {
                configured: true,
                bridge_type: Some(c.bridge_type.clone()),
                host: Some(c.host.clone()),
                port: Some(c.port),
                database: Some(c.database.clone()),
                auth_mode: Some(c.auth_mode.clone()),
                device_id: Some(c.device_id.clone()),
                unuploaded_order_count: unuploaded,
            },
            None => Self {
                configured: false,
                bridge_type: None,
                host: None,
                port: None,
                database: None,
                auth_mode: None,
                device_id: None,
                unuploaded_order_count: unuploaded,
            },
        }
    }
}
