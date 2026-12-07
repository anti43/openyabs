//! Tauri 2 app shell: window, app-data directory and the IPC commands the WebView may call.
//! Every command only forwards to [`TabletService`]; no secret (database password, device
//! token, vault key) is ever returned to the WebView.

use tauri::{Manager, State};

use crate::service::{
    default_client_factory, BridgeOrderEntry, ReferenceData, ServiceError, TabletService,
    TabletStatus, UploadSummary,
};
use crate::storage::LocalOrderEntry;

type Svc<'a> = State<'a, TabletService>;

#[tauri::command]
async fn tablet_status(svc: Svc<'_>) -> Result<TabletStatus, ServiceError> {
    svc.status().await
}

#[tauri::command]
async fn setup_tablet(svc: Svc<'_>, qr_raw: String, master_password: String) -> Result<TabletStatus, ServiceError> {
    svc.setup(&qr_raw, &master_password).await
}

#[tauri::command]
async fn unlock_tablet(svc: Svc<'_>, master_password: String) -> Result<TabletStatus, ServiceError> {
    svc.unlock(&master_password).await
}

#[tauri::command]
async fn lock_tablet(svc: Svc<'_>) -> Result<(), ServiceError> {
    svc.lock().await;
    Ok(())
}

#[tauri::command]
async fn list_bridge_orders(svc: Svc<'_>) -> Result<Vec<BridgeOrderEntry>, ServiceError> {
    svc.list_bridge_orders().await
}

#[tauri::command]
async fn reserve_bridge_order(svc: Svc<'_>, order_id: String) -> Result<String, ServiceError> {
    svc.reserve_order(&order_id).await
}

#[tauri::command]
async fn download_reference_data(svc: Svc<'_>) -> Result<ReferenceData, ServiceError> {
    svc.download_reference_data().await
}

#[tauri::command]
async fn load_rule_package(svc: Svc<'_>, paket_uuid: String) -> Result<Option<String>, ServiceError> {
    svc.load_rule_package(&paket_uuid).await
}

#[tauri::command]
async fn list_local_orders(svc: Svc<'_>) -> Result<Vec<LocalOrderEntry>, ServiceError> {
    svc.list_local_orders().await
}

#[tauri::command]
async fn load_order(svc: Svc<'_>, order_id: String) -> Result<Option<String>, ServiceError> {
    svc.load_order(&order_id).await
}

#[tauri::command]
async fn save_order(svc: Svc<'_>, order_id: String, order_json: String) -> Result<(), ServiceError> {
    svc.save_order(&order_id, &order_json).await
}

#[tauri::command]
async fn sync_order(svc: Svc<'_>, order_id: String) -> Result<usize, ServiceError> {
    svc.sync_intermediate(&order_id).await
}

#[tauri::command]
async fn upload_order(svc: Svc<'_>, order_id: String) -> Result<UploadSummary, ServiceError> {
    svc.upload_order(&order_id).await
}

#[cfg_attr(mobile, tauri::mobile_entry_point)]
pub fn run() {
    tauri::Builder::default()
        .setup(|app| {
            let dir = app.path().app_data_dir()?;
            let svc = TabletService::open(&dir, default_client_factory())
                .map_err(|e| Box::new(e) as Box<dyn std::error::Error>)?;
            app.manage(svc);
            Ok(())
        })
        .invoke_handler(tauri::generate_handler![
            tablet_status,
            setup_tablet,
            unlock_tablet,
            lock_tablet,
            list_bridge_orders,
            reserve_bridge_order,
            download_reference_data,
            load_rule_package,
            list_local_orders,
            load_order,
            save_order,
            sync_order,
            upload_order,
        ])
        .run(tauri::generate_context!())
        .expect("Prüf-Tablet konnte nicht gestartet werden");
}
