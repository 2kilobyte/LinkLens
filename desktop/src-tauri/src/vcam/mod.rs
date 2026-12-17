//! Virtual camera outputs.

use crate::frame::Frame;

#[cfg(target_os = "linux")]
mod linux;
#[cfg(windows)]
mod windows;

pub const CAMERA_NAME: &str = "LinkLens Virtual Camera";

/// Our DirectShow filter CLSID (patched into softcam at build time).
#[allow(dead_code)]
pub const WIN_CLSID: &str = "{D137D4F2-CF32-4CAA-AD38-96DCB074DC93}";

pub trait VirtualCamera: Send {
    /// Output size the consumer sees.
    fn size(&self) -> (usize, usize);
    /// Push one frame. The frame is scaled to `size()` if needed by the caller.
    fn send(&mut self, frame: &Frame) -> anyhow::Result<()>;
    /// Can the output be re-created with a new size right now (no consumer attached)?
    fn can_resize(&self) -> bool {
        false
    }
    fn device(&self) -> String;
}

#[derive(Debug, Clone, serde::Serialize, Default)]
pub struct VcamStatus {
    /// Driver/backend is installed and usable.
    pub ready: bool,
    /// Human readable device name or problem.
    pub detail: String,
    /// What the user can do about it: "none", "linux_setup", "win_register"
    pub fix: String,
}

#[cfg(target_os = "linux")]
pub use linux::{open, setup, status};
#[cfg(windows)]
pub use windows::{open, setup, status};

#[cfg(not(any(target_os = "linux", windows)))]
pub fn status() -> VcamStatus {
    VcamStatus { ready: false, detail: "Unsupported OS".into(), fix: "none".into() }
}
#[cfg(not(any(target_os = "linux", windows)))]
pub fn open(_w: usize, _h: usize, _fps: u32) -> anyhow::Result<Box<dyn VirtualCamera>> {
    anyhow::bail!("Virtual camera is not supported on this OS")
}
#[cfg(not(any(target_os = "linux", windows)))]
pub fn setup() -> anyhow::Result<String> {
    anyhow::bail!("Not supported")
}
