//! Persistent settings (JSON in the user's config directory).

use serde::{Deserialize, Serialize};
use std::path::PathBuf;

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct TrustedDevice {
    pub id: String,
    pub name: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(default)]
pub struct Settings {
    pub port: u16,
    pub pc_name: String,
    /// Clockwise rotation applied to the video: 0, 90, 180, 270
    pub rotation: u32,
    pub mirror: bool,
    pub flip: bool,
    /// Follow the phone's orientation automatically
    pub auto_rotate: bool,
    /// Feed the virtual camera
    pub vcam_enabled: bool,
    /// Feed the virtual microphone
    pub mic_enabled: bool,
    /// Send PC audio to the phone when the phone asks for it
    pub speaker_enabled: bool,
    /// Linux: true = mirror current output, false = dedicated "LinkLens Phone Speaker" sink
    pub speaker_mirror: bool,
    /// Last output size of the virtual camera (so apps see the same size on next launch)
    pub vcam_width: u32,
    pub vcam_height: u32,
    pub preview_enabled: bool,
    pub remember_devices: bool,
    pub trusted: Vec<TrustedDevice>,
    pub onboarding_done: bool,
    pub language: String,
    /// Folder for files received from the phone ("" = Downloads/LinkLens)
    pub receive_dir: String,
    /// Closing the window keeps LinkLens running in the system tray
    pub close_to_tray: bool,
    /// While the phone camera is off, the virtual camera shows the phone screen
    pub screen_on_vcam: bool,
}

impl Default for Settings {
    fn default() -> Self {
        Self {
            port: crate::protocol::DEFAULT_PORT,
            pc_name: hostname::get().map(|h| h.to_string_lossy().to_string()).unwrap_or_else(|_| "My PC".into()),
            rotation: 0,
            mirror: false,
            flip: false,
            auto_rotate: true,
            vcam_enabled: true,
            mic_enabled: true,
            speaker_enabled: true,
            speaker_mirror: false,
            vcam_width: 1280,
            vcam_height: 720,
            preview_enabled: true,
            remember_devices: true,
            trusted: Vec::new(),
            onboarding_done: false,
            language: "en".into(),
            receive_dir: String::new(),
            close_to_tray: true,
            screen_on_vcam: true,
        }
    }
}

fn path() -> PathBuf {
    let mut p = dirs::config_dir().unwrap_or_else(std::env::temp_dir);
    p.push("LinkLens");
    let _ = std::fs::create_dir_all(&p);
    p.push("settings.json");
    p
}

impl Settings {
    pub fn load() -> Self {
        std::fs::read(path())
            .ok()
            .and_then(|b| serde_json::from_slice(&b).ok())
            .unwrap_or_default()
    }

    pub fn save(&self) {
        if let Ok(b) = serde_json::to_vec_pretty(self) {
            if let Err(e) = std::fs::write(path(), b) {
                log::warn!("saving settings: {e}");
            }
        }
    }

    pub fn device_id() -> String {
        let mut p = path();
        p.set_file_name("device-id");
        if let Ok(s) = std::fs::read_to_string(&p) {
            if !s.trim().is_empty() {
                return s.trim().to_string();
            }
        }
        let id: String = (0..12).map(|_| format!("{:x}", rand::random::<u8>() & 0xf)).collect();
        let _ = std::fs::write(&p, &id);
        id
    }
}
