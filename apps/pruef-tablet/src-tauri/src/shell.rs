//! Tauri 2 app shell: window, app-data directory and the IPC commands the WebView may call.
//! Every command only forwards to [`TabletService`]; no secret (database password, device
//! token, vault key) is ever returned to the WebView.

use base64::Engine;
use serde::Serialize;
use tauri::{Manager, State, Wry};

use crate::native::{self, Native};
use crate::service::{
    default_client_factory, AttachmentInfo, BiometricState, BridgeOrderEntry, ReferenceData,
    ServiceError, TabletService, TabletStatus, UploadSummary,
};
use crate::storage::LocalOrderEntry;

type Svc<'a> = State<'a, TabletService>;
type Nat<'a> = State<'a, Native<Wry>>;

const B64: base64::engine::GeneralPurpose = base64::engine::general_purpose::STANDARD;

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

#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
struct BiometricStatus {
    /// the device has fingerprint / face unlock (Android only)
    available: bool,
    #[serde(flatten)]
    state: BiometricState,
}

#[tauri::command]
async fn biometric_status(svc: Svc<'_>, nat: Nat<'_>) -> Result<BiometricStatus, ServiceError> {
    Ok(BiometricStatus { available: nat.biometric_available().await, state: svc.biometric_state().await? })
}

/// Sets up fingerprint unlock: the vault key goes to the Android Keystore only (never to the WebView).
#[tauri::command]
async fn enable_biometric(svc: Svc<'_>, nat: Nat<'_>) -> Result<BiometricState, String> {
    let key = svc.key_for_biometric_wrap().await.map_err(|e| e.to_string())?;
    let key_b64 = zeroize::Zeroizing::new(B64.encode(&*key));
    let wrapped = nat.wrap_key(&key_b64).await?;
    svc.store_biometric_wrapped_key(&wrapped).await.map_err(|e| e.to_string())
}

#[tauri::command]
async fn disable_biometric(svc: Svc<'_>) -> Result<BiometricState, ServiceError> {
    svc.disable_biometric().await
}

#[tauri::command]
async fn unlock_biometric(svc: Svc<'_>, nat: Nat<'_>) -> Result<TabletStatus, String> {
    let wrapped = svc.wrapped_key_for_biometric_unlock().await.map_err(|e| e.to_string())?;
    let key_b64 = nat.unwrap_key(&wrapped).await?;
    let key = zeroize::Zeroizing::new(B64.decode(key_b64.as_bytes()).map_err(|e| e.to_string())?);
    svc.unlock_with_biometric_key(&key).await.map_err(|e| e.to_string())
}

async fn store_image(svc: &TabletService, order_id: &str, kind: &str, img: native::CapturedImage) -> Result<AttachmentInfo, String> {
    let bytes = B64.decode(img.data_b64.as_bytes()).map_err(|e| e.to_string())?;
    svc.add_attachment(order_id, kind, &img.file_name, &img.mime_type, &bytes)
        .await
        .map_err(|e| e.to_string())
}

/// Takes a photo with the camera and stores it encrypted (Android).
#[tauri::command]
async fn capture_photo(svc: Svc<'_>, nat: Nat<'_>, order_id: String) -> Result<AttachmentInfo, String> {
    let img = nat.capture_photo().await?;
    store_image(&svc, &order_id, "photo", img).await
}

/// Imports an image from the gallery, e.g. of a thermal camera, and stores it encrypted (Android).
#[tauri::command]
async fn import_image(svc: Svc<'_>, nat: Nat<'_>, order_id: String, thermography: bool) -> Result<AttachmentInfo, String> {
    let img = nat.pick_image(thermography).await?;
    store_image(&svc, &order_id, if thermography { "thermography" } else { "photo" }, img).await
}

/// Stores an image file chosen in the app (desktop) or a signature image, encrypted.
#[tauri::command]
async fn add_attachment(
    svc: Svc<'_>,
    order_id: String,
    kind: String,
    file_name: String,
    mime_type: String,
    data_b64: String,
) -> Result<AttachmentInfo, String> {
    let bytes = B64.decode(data_b64.as_bytes()).map_err(|e| e.to_string())?;
    svc.add_attachment(&order_id, &kind, &file_name, &mime_type, &bytes)
        .await
        .map_err(|e| e.to_string())
}

#[tauri::command]
async fn attachment_data_url(svc: Svc<'_>, order_id: String, attachment_id: String) -> Result<String, ServiceError> {
    svc.attachment_data_url(&order_id, &attachment_id).await
}

#[cfg_attr(mobile, tauri::mobile_entry_point)]
pub fn run() {
    tauri::Builder::default()
        .plugin(native::init())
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
            biometric_status,
            enable_biometric,
            disable_biometric,
            unlock_biometric,
            capture_photo,
            import_image,
            add_attachment,
            attachment_data_url,
        ])
        .run(tauri::generate_context!())
        .expect("Prüf-Tablet konnte nicht gestartet werden");
}
