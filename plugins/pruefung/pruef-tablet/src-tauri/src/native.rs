//! Native Android functions (Kotlin `PruefNativePlugin` in gen/android): biometric unlock via
//! Android Keystore + BiometricPrompt, camera capture and image import. Called only from the
//! Rust shell; on other platforms every call answers "not available", and the app falls back
//! to the master password and to choosing image files.

use std::marker::PhantomData;

use serde::{Deserialize, Serialize};
use tauri::plugin::{Builder, TauriPlugin};
use tauri::{Manager, Runtime};

#[cfg(target_os = "android")]
use tauri::plugin::PluginHandle;

/// Image returned by the camera or the gallery import.
#[derive(Debug, Clone, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct CapturedImage {
    pub file_name: String,
    pub mime_type: String,
    pub data_b64: String,
    pub thermography: bool,
}

#[derive(Deserialize)]
struct Available {
    available: bool,
}

#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
struct Wrapped {
    wrapped_b64: String,
}

#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
struct Unwrapped {
    key_b64: String,
}

#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
struct KeyArgs<'a> {
    key_b64: &'a str,
}

#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
struct WrappedArgs<'a> {
    wrapped_b64: &'a str,
}

#[derive(Serialize)]
struct PickArgs {
    thermography: bool,
}

const NOT_AVAILABLE: &str = "Nur in der Android-App verfügbar";

pub struct Native<R: Runtime> {
    #[cfg(target_os = "android")]
    handle: PluginHandle<R>,
    _runtime: PhantomData<fn() -> R>,
}

impl<R: Runtime> Native<R> {
    #[cfg(target_os = "android")]
    async fn call<T: serde::de::DeserializeOwned>(&self, cmd: &str, payload: impl Serialize) -> Result<T, String> {
        self.handle
            .run_mobile_plugin_async(cmd, payload)
            .await
            .map_err(|e| e.to_string())
    }

    #[cfg(not(target_os = "android"))]
    async fn call<T: serde::de::DeserializeOwned>(&self, _cmd: &str, _payload: impl Serialize) -> Result<T, String> {
        Err(NOT_AVAILABLE.to_string())
    }

    pub async fn biometric_available(&self) -> bool {
        self.call::<Available>("biometricAvailable", ())
            .await
            .map(|a| a.available)
            .unwrap_or(false)
    }

    /// Wraps the vault key with the Keystore (the user confirms with BiometricPrompt).
    pub async fn wrap_key(&self, key_b64: &str) -> Result<String, String> {
        Ok(self.call::<Wrapped>("wrapKey", KeyArgs { key_b64 }).await?.wrapped_b64)
    }

    /// Unwraps the vault key after BiometricPrompt.
    pub async fn unwrap_key(&self, wrapped_b64: &str) -> Result<zeroize::Zeroizing<String>, String> {
        Ok(zeroize::Zeroizing::new(
            self.call::<Unwrapped>("unwrapKey", WrappedArgs { wrapped_b64 }).await?.key_b64,
        ))
    }

    pub async fn capture_photo(&self) -> Result<CapturedImage, String> {
        self.call("capturePhoto", ()).await
    }

    pub async fn pick_image(&self, thermography: bool) -> Result<CapturedImage, String> {
        self.call("pickImage", PickArgs { thermography }).await
    }
}

pub fn init<R: Runtime>() -> TauriPlugin<R> {
    Builder::new("pruefnative")
        .setup(|app, api| {
            #[cfg(target_os = "android")]
            {
                let handle = api.register_android_plugin("org.openyabs.prueftablet", "PruefNativePlugin")?;
                app.manage(Native::<R> { handle, _runtime: PhantomData });
            }
            #[cfg(not(target_os = "android"))]
            {
                let _ = api;
                app.manage(Native::<R> { _runtime: PhantomData });
            }
            Ok(())
        })
        .build()
}
