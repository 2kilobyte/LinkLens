fn main() {
    println!("cargo:rerun-if-env-changed=LINKLENS_SITE_URL");
    tauri_build::build()
}
