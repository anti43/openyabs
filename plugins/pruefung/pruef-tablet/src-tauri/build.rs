fn main() {
    // Only the Tauri app shell needs the generated context (config, icons, permissions) and,
    // for Android, the Gradle files of the native plugins. The feature is checked at run time
    // of the build script, so this also works for builds driven by the Tauri CLI.
    if std::env::var_os("CARGO_FEATURE_APP").is_some() {
        tauri_build::build();
    }
}
