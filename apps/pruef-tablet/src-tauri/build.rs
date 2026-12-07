fn main() {
    // only the Tauri app shell needs the generated context (config, icons, permissions)
    #[cfg(feature = "app")]
    tauri_build::build();
}
