// Desktop entry point of the Tauri app shell (Android uses `shell::run` as mobile entry point).
#![cfg_attr(not(debug_assertions), windows_subsystem = "windows")]

fn main() {
    pruef_tablet_core::shell::run();
}
