//! Linux virtual camera via v4l2loopback (/dev/videoN).

use super::{VcamStatus, VirtualCamera, CAMERA_NAME};
use crate::frame::Frame;
use anyhow::{anyhow, bail, Context, Result};
use std::fs::{self, File, OpenOptions};
use std::io::Write;
use std::os::unix::io::AsRawFd;
use std::path::PathBuf;
use std::process::Command;

const V4L2_BUF_TYPE_VIDEO_OUTPUT: u32 = 2;
const V4L2_PIX_FMT_YUV420: u32 = u32::from_le_bytes(*b"YU12");
const V4L2_FIELD_NONE: u32 = 1;
const V4L2_COLORSPACE_SMPTE170M: u32 = 1;
const VIDIOC_S_FMT: libc::c_ulong = 0xC0D0_5605;
const VIDIOC_S_PARM: libc::c_ulong = 0xC0CC_5616;

/// Find v4l2loopback devices: (path, name). Ours first.
fn loopback_devices() -> Vec<(PathBuf, String)> {
    let mut out = Vec::new();
    let Ok(rd) = fs::read_dir("/sys/devices/virtual/video4linux") else { return out };
    for e in rd.flatten() {
        let fname = e.file_name().to_string_lossy().to_string();
        if !fname.starts_with("video") {
            continue;
        }
        let name = fs::read_to_string(e.path().join("name")).unwrap_or_default().trim().to_string();
        out.push((PathBuf::from(format!("/dev/{fname}")), name));
    }
    out.sort_by_key(|(p, n)| (!n.contains("LinkLens"), p.clone()));
    out
}

fn module_available() -> bool {
    if fs::metadata("/sys/module/v4l2loopback").is_ok() {
        return true;
    }
    Command::new("modinfo")
        .arg("v4l2loopback")
        .output()
        .map(|o| o.status.success())
        .unwrap_or(false)
}

pub fn status() -> VcamStatus {
    let devs = loopback_devices();
    if let Some((p, n)) = devs.iter().find(|(_, n)| n.contains("LinkLens")) {
        return VcamStatus { ready: true, detail: format!("{n} ({})", p.display()), fix: "none".into() };
    }
    if let Some((p, n)) = devs.first() {
        return VcamStatus {
            ready: true,
            detail: format!("{n} ({}) - shared v4l2loopback device", p.display()),
            fix: "linux_setup".into(),
        };
    }
    if module_available() {
        VcamStatus {
            ready: false,
            detail: "v4l2loopback is installed but not loaded".into(),
            fix: "linux_setup".into(),
        }
    } else {
        VcamStatus {
            ready: false,
            detail: "v4l2loopback is not installed. Install the package v4l2loopback-dkms (Ubuntu/Debian/Arch) or akmod-v4l2loopback (Fedora), then press Set up.".into(),
            fix: "linux_install".into(),
        }
    }
}

/// Load v4l2loopback with a LinkLens device (asks for the admin password via pkexec)
/// and make it persistent across reboots.
pub fn setup() -> Result<String> {
    if !module_available() {
        bail!("v4l2loopback is not installed. Install v4l2loopback-dkms with your package manager first.");
    }
    let opts = format!(
        "devices=1 video_nr=10 card_label=\"{CAMERA_NAME}\" exclusive_caps=1 max_buffers=2"
    );
    let loaded = fs::metadata("/sys/module/v4l2loopback").is_ok();
    let script = if loaded {
        // Module already loaded (maybe by OBS). Try to add a device on the fly.
        format!(
            "v4l2loopback-ctl add -n '{CAMERA_NAME}' -x 1 /dev/video10 2>/dev/null || v4l2loopback-ctl add -n '{CAMERA_NAME}' -x 1 2>/dev/null || true"
        )
    } else {
        format!(
            "modprobe v4l2loopback {opts} && echo v4l2loopback > /etc/modules-load.d/linklens.conf && echo 'options v4l2loopback {opts}' > /etc/modprobe.d/linklens.conf"
        )
    };
    let st = Command::new("pkexec")
        .args(["sh", "-c", &script])
        .status()
        .context("Could not run pkexec. Run this in a terminal instead: sudo modprobe v4l2loopback exclusive_caps=1 card_label=\"LinkLens Virtual Camera\"")?;
    if !st.success() {
        bail!("Setup was cancelled or failed (exit code {:?})", st.code());
    }
    std::thread::sleep(std::time::Duration::from_millis(500));
    let s = status();
    if s.ready {
        Ok(s.detail)
    } else {
        Err(anyhow!(s.detail))
    }
}

pub struct V4l2Camera {
    file: File,
    path: PathBuf,
    w: usize,
    h: usize,
}

#[repr(C)]
#[derive(Clone, Copy)]
struct V4l2Format {
    typ: u32,
    _pad: u32,
    // v4l2_pix_format
    width: u32,
    height: u32,
    pixelformat: u32,
    field: u32,
    bytesperline: u32,
    sizeimage: u32,
    colorspace: u32,
    priv_: u32,
    flags: u32,
    ycbcr_enc: u32,
    quantization: u32,
    xfer_func: u32,
    _rest: [u8; 200 - 48],
}

#[repr(C)]
struct V4l2StreamParm {
    typ: u32,
    capability: u32,
    outputmode: u32,
    numerator: u32,
    denominator: u32,
    extendedmode: u32,
    writebuffers: u32,
    _rest: [u8; 200 - 24],
}

fn set_format(file: &File, w: usize, h: usize, fps: u32) -> Result<()> {
    let mut f = V4l2Format {
        typ: V4L2_BUF_TYPE_VIDEO_OUTPUT,
        _pad: 0,
        width: w as u32,
        height: h as u32,
        pixelformat: V4L2_PIX_FMT_YUV420,
        field: V4L2_FIELD_NONE,
        bytesperline: w as u32,
        sizeimage: (w * h * 3 / 2) as u32,
        colorspace: V4L2_COLORSPACE_SMPTE170M,
        priv_: 0,
        flags: 0,
        ycbcr_enc: 0,
        quantization: 0,
        xfer_func: 0,
        _rest: [0; 152],
    };
    debug_assert_eq!(std::mem::size_of::<V4l2Format>(), 208);
    let r = unsafe { libc::ioctl(file.as_raw_fd(), VIDIOC_S_FMT as _, &mut f as *mut V4l2Format) };
    if r < 0 {
        return Err(std::io::Error::last_os_error()).context("VIDIOC_S_FMT failed");
    }
    if f.width as usize != w || f.height as usize != h {
        bail!("device kept {}x{}", f.width, f.height);
    }
    let mut p = V4l2StreamParm {
        typ: V4L2_BUF_TYPE_VIDEO_OUTPUT,
        capability: 0,
        outputmode: 0,
        numerator: 1,
        denominator: fps.max(1),
        extendedmode: 0,
        writebuffers: 0,
        _rest: [0; 176],
    };
    debug_assert_eq!(std::mem::size_of::<V4l2StreamParm>(), 204);
    // Frame rate is advisory; ignore errors.
    unsafe { libc::ioctl(file.as_raw_fd(), VIDIOC_S_PARM as _, &mut p as *mut V4l2StreamParm) };
    Ok(())
}

pub fn open(w: usize, h: usize, fps: u32) -> Result<Box<dyn VirtualCamera>> {
    let devs = loopback_devices();
    if devs.is_empty() {
        bail!("No v4l2loopback device found. Open Setup and press \"Set up virtual camera\".");
    }
    let mut last_err = anyhow!("no device");
    for (path, _name) in devs {
        match OpenOptions::new().read(true).write(true).open(&path) {
            Ok(file) => match set_format(&file, w, h, fps) {
                Ok(()) => {
                    log::info!("v4l2loopback: {} {}x{}@{}", path.display(), w, h, fps);
                    return Ok(Box::new(V4l2Camera { file, path, w, h }));
                }
                Err(e) => last_err = e,
            },
            Err(e) => last_err = anyhow!("{}: {e}", path.display()),
        }
    }
    Err(last_err)
}

impl VirtualCamera for V4l2Camera {
    fn size(&self) -> (usize, usize) {
        (self.w, self.h)
    }

    fn send(&mut self, frame: &Frame) -> Result<()> {
        if frame.w != self.w || frame.h != self.h {
            let f = frame.fit_into(self.w, self.h);
            self.file.write_all(&f.data)?;
        } else {
            self.file.write_all(&frame.data)?;
        }
        Ok(())
    }

    fn can_resize(&self) -> bool {
        // v4l2loopback refuses format changes while a reader is attached; try anyway.
        true
    }

    fn device(&self) -> String {
        self.path.display().to_string()
    }
}
