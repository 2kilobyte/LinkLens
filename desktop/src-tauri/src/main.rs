// Prevents an extra console window on Windows in release.
#![cfg_attr(not(debug_assertions), windows_subsystem = "windows")]

fn main() {
    if std::env::args().any(|a| a == "--headless") {
        linklens_lib::run_headless();
    } else {
        linklens_lib::run();
    }
}
