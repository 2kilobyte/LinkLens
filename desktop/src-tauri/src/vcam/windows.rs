//! Windows virtual camera via a DirectShow source filter (softcam, MIT licensed),
//! rebuilt as "LinkLens Virtual Camera" in CI. Visible to OBS, Zoom, Chrome, Discord etc.

use super::{VcamStatus, VirtualCamera, WIN_CLSID};
use crate::frame::Frame;
use anyhow::{anyhow, bail, Context, Result};
use libloading::{Library, Symbol};
use std::ffi::c_void;
use std::os::windows::process::CommandExt;
use std::path::PathBuf;
use std::process::Command;

const CREATE_NO_WINDOW: u32 = 0x0800_0000;

type ScCreate = unsafe extern "C" fn(i32, i32, f32) -> *mut c_void;
type ScDelete = unsafe extern "C" fn(*mut c_void);
type ScSend = unsafe extern "C" fn(*mut c_void, *const c_void);
type ScIsConnected = unsafe extern "C" fn(*mut c_void) -> bool;

fn dll_path() -> Option<PathBuf> {
    let exe = std::env::current_exe().ok()?;
    let dir = exe.parent()?;
    let cands = [
        dir.join("softcam").join("softcam.dll"),
        dir.join("resources").join("softcam").join("softcam.dll"),
        dir.join("softcam.dll"),
    ];
    cands.into_iter().find(|p| p.exists())
}

fn is_registered() -> bool {
    use winreg::enums::*;
    use winreg::RegKey;
    let hkcr = RegKey::predef(HKEY_CLASSES_ROOT);
    hkcr.open_subkey(format!("CLSID\\{WIN_CLSID}\\InprocServer32")).is_ok()
}

pub fn status() -> VcamStatus {
    match (dll_path(), is_registered()) {
        (None, _) => VcamStatus {
            ready: false,
            detail: "Virtual camera files are missing. Please reinstall LinkLens.".into(),
            fix: "none".into(),
        },
        (Some(_), false) => VcamStatus {
            ready: false,
            detail: "LinkLens Virtual Camera is not registered yet.".into(),
            fix: "win_register".into(),
        },
        (Some(_), true) => VcamStatus {
            ready: true,
            detail: "LinkLens Virtual Camera (DirectShow)".into(),
            fix: "none".into(),
        },
    }
}

/// Register the DirectShow filter (UAC prompt).
pub fn setup() -> Result<String> {
    let dll = dll_path().ok_or_else(|| anyhow!("softcam.dll not found"))?;
    let mut cmds = vec![format!(
        "Start-Process -FilePath regsvr32.exe -ArgumentList '/s','\"{}\"' -Verb RunAs -Wait",
        dll.display()
    )];
    // 32-bit filter for older 32-bit apps, if shipped.
    if let Some(dir) = dll.parent() {
        let dll32 = dir.join("x86").join("softcam.dll");
        if dll32.exists() {
            let sys = std::env::var("WINDIR").unwrap_or_else(|_| "C:\\Windows".into());
            cmds.push(format!(
                "Start-Process -FilePath '{sys}\\SysWOW64\\regsvr32.exe' -ArgumentList '/s','\"{}\"' -Verb RunAs -Wait",
                dll32.display()
            ));
        }
    }
    let st = Command::new("powershell")
        .args(["-NoProfile", "-WindowStyle", "Hidden", "-Command", &cmds.join("; ")])
        .creation_flags(CREATE_NO_WINDOW)
        .status()
        .context("failed to start powershell")?;
    if !st.success() || !is_registered() {
        bail!("Registration was cancelled or failed.");
    }
    Ok("LinkLens Virtual Camera registered".into())
}

pub struct Softcam {
    _lib: Library,
    cam: *mut c_void,
    delete: ScDelete,
    send: ScSend,
    is_connected: ScIsConnected,
    w: usize,
    h: usize,
    bgr: Vec<u8>,
}

// The softcam handle is only used from the video thread.
unsafe impl Send for Softcam {}

pub fn open(w: usize, h: usize, _fps: u32) -> Result<Box<dyn VirtualCamera>> {
    let path = dll_path().ok_or_else(|| anyhow!("softcam.dll not found"))?;
    // softcam requires multiples of 4
    let w = (w / 4) * 4;
    let h = (h / 4) * 4;
    unsafe {
        let lib = Library::new(&path).with_context(|| format!("loading {}", path.display()))?;
        let create: Symbol<ScCreate> = lib.get(b"scCreateCamera\0")?;
        let delete: Symbol<ScDelete> = lib.get(b"scDeleteCamera\0")?;
        let send: Symbol<ScSend> = lib.get(b"scSendFrame\0")?;
        let is_conn: Symbol<ScIsConnected> = lib.get(b"scIsConnected\0")?;
        let (delete, send, is_connected) = (*delete, *send, *is_conn);
        // framerate 0 = deliver frames as they arrive (real-time source)
        let cam = create(w as i32, h as i32, 0.0);
        if cam.is_null() {
            bail!("Could not create the virtual camera (is another LinkLens window running?)");
        }
        Ok(Box::new(Softcam { _lib: lib, cam, delete, send, is_connected, w, h, bgr: Vec::new() }))
    }
}

impl VirtualCamera for Softcam {
    fn size(&self) -> (usize, usize) {
        (self.w, self.h)
    }

    fn send(&mut self, frame: &Frame) -> Result<()> {
        if frame.w != self.w || frame.h != self.h {
            frame.fit_into(self.w, self.h).to_bgr24(&mut self.bgr);
        } else {
            frame.to_bgr24(&mut self.bgr);
        }
        unsafe { (self.send)(self.cam, self.bgr.as_ptr() as *const c_void) };
        Ok(())
    }

    fn can_resize(&self) -> bool {
        unsafe { !(self.is_connected)(self.cam) }
    }

    fn device(&self) -> String {
        super::CAMERA_NAME.into()
    }
}

impl Drop for Softcam {
    fn drop(&mut self) {
        unsafe { (self.delete)(self.cam) };
    }
}
