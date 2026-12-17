//! Linux audio via PulseAudio / PipeWire (pipewire-pulse) using `pactl` and `parec`.
//! - Virtual mic: module-pipe-source "LinkLens Virtual Mic" fed through a FIFO.
//! - Speaker: module-null-sink "LinkLens Phone Speaker" whose monitor is captured.

use super::{AudioStatus, MicSink, SpeakerCallback, SpeakerSource, SPEAKER_CHUNK_BYTES};
use anyhow::{bail, Context, Result};
use std::fs::OpenOptions;
use std::io::{Read, Write};
use std::os::unix::fs::OpenOptionsExt;
use std::path::PathBuf;
use std::process::{Child, Command, Stdio};
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::Arc;

const MIC_SOURCE: &str = "linklens_mic";
const SPK_SINK: &str = "linklens_speaker";

fn pactl(args: &[&str]) -> Result<String> {
    let out = Command::new("pactl").args(args).output().context("pactl not found (install pulseaudio-utils or pipewire-pulse)")?;
    if !out.status.success() {
        bail!("pactl {}: {}", args.join(" "), String::from_utf8_lossy(&out.stderr).trim());
    }
    Ok(String::from_utf8_lossy(&out.stdout).trim().to_string())
}

fn have_pactl() -> bool {
    Command::new("pactl").arg("info").stdout(Stdio::null()).stderr(Stdio::null()).status().map(|s| s.success()).unwrap_or(false)
}

fn runtime_dir() -> PathBuf {
    std::env::var_os("XDG_RUNTIME_DIR").map(PathBuf::from).unwrap_or_else(std::env::temp_dir)
}

/// Unload any LinkLens modules left from a previous crash.
pub fn cleanup() {
    if let Ok(list) = pactl(&["list", "short", "modules"]) {
        for line in list.lines() {
            if line.contains(MIC_SOURCE) || line.contains(SPK_SINK) {
                if let Some(idx) = line.split_whitespace().next() {
                    let _ = pactl(&["unload-module", idx]);
                }
            }
        }
    }
}

pub fn status() -> AudioStatus {
    if have_pactl() {
        AudioStatus {
            mic_ready: true,
            mic_detail: "LinkLens Virtual Mic (PipeWire/PulseAudio)".into(),
            mic_fix: "none".into(),
            speaker_ready: true,
            speaker_detail: "LinkLens Phone Speaker (PipeWire/PulseAudio)".into(),
        }
    } else {
        AudioStatus {
            mic_ready: false,
            mic_detail: "PulseAudio/PipeWire tools not found. Install pipewire-pulse or pulseaudio-utils.".into(),
            mic_fix: "linux_pulse".into(),
            speaker_ready: false,
            speaker_detail: "PulseAudio/PipeWire tools not found.".into(),
        }
    }
}

pub struct PipeMic {
    module: String,
    fifo: std::fs::File,
    dropped: u64,
}

pub fn open_mic(rate: u32, channels: u16) -> Result<Box<dyn MicSink>> {
    let path = runtime_dir().join("linklens-mic.fifo");
    let _ = std::fs::remove_file(&path);
    let module = pactl(&[
        "load-module",
        "module-pipe-source",
        &format!("source_name={MIC_SOURCE}"),
        &format!("file={}", path.display()),
        "format=s16le",
        &format!("rate={rate}"),
        &format!("channels={channels}"),
        "source_properties=device.description=\"LinkLens Virtual Mic\" device.icon_name=audio-input-microphone",
    ])?;
    // Give the server a moment to create the FIFO.
    for _ in 0..50 {
        if path.exists() {
            break;
        }
        std::thread::sleep(std::time::Duration::from_millis(20));
    }
    let fifo = OpenOptions::new()
        .write(true)
        .custom_flags(libc::O_NONBLOCK)
        .open(&path)
        .with_context(|| format!("opening {}", path.display()));
    let fifo = match fifo {
        Ok(f) => f,
        Err(e) => {
            let _ = pactl(&["unload-module", &module]);
            return Err(e);
        }
    };
    log::info!("virtual mic ready (module {module})");
    Ok(Box::new(PipeMic { module, fifo, dropped: 0 }))
}

impl MicSink for PipeMic {
    fn write(&mut self, pcm: &[u8]) {
        if let Err(e) = self.fifo.write_all(pcm) {
            if e.kind() == std::io::ErrorKind::WouldBlock {
                self.dropped += 1;
            } else {
                log::warn!("mic fifo: {e}");
            }
        }
    }
    fn device(&self) -> String {
        "LinkLens Virtual Mic".into()
    }
}

impl Drop for PipeMic {
    fn drop(&mut self) {
        let _ = pactl(&["unload-module", &self.module]);
    }
}

pub struct PulseSpeaker {
    module: Option<String>,
    prev_default: Option<String>,
    child: Child,
    stop: Arc<AtomicBool>,
    label: String,
}

/// `mirror = true` captures what the PC is already playing (default sink monitor), so the
/// sound plays on both. `mirror = false` creates a "LinkLens Phone Speaker" output and makes
/// it the default, so the sound plays only on the phone.
pub fn open_speaker(mirror: bool, mut cb: SpeakerCallback) -> Result<Box<dyn SpeakerSource>> {
    let (module, prev_default, device, label) = if mirror {
        (None, None, "@DEFAULT_MONITOR@".to_string(), "PC audio (mirrored)".to_string())
    } else {
        let prev = pactl(&["get-default-sink"]).ok();
        let m = pactl(&[
            "load-module",
            "module-null-sink",
            &format!("sink_name={SPK_SINK}"),
            "rate=48000",
            "channels=2",
            "sink_properties=device.description=\"LinkLens Phone Speaker\" device.icon_name=phone",
        ])?;
        let _ = pactl(&["set-default-sink", SPK_SINK]);
        (Some(m), prev, format!("{SPK_SINK}.monitor"), "LinkLens Phone Speaker".to_string())
    };
    let child = Command::new("parec")
        .args([
            "-d",
            &device,
            "--raw",
            "--format=s16le",
            "--rate=48000",
            "--channels=2",
            "--latency-msec=20",
            "--client-name=LinkLens",
            "--stream-name=Phone speaker",
        ])
        .stdout(Stdio::piped())
        .stderr(Stdio::null())
        .spawn();
    let mut child = match child {
        Ok(c) => c,
        Err(e) => {
            if let Some(m) = &module {
                let _ = pactl(&["unload-module", m]);
            }
            bail!("parec not found: {e}");
        }
    };
    let mut stdout = child.stdout.take().unwrap();
    let stop = Arc::new(AtomicBool::new(false));
    let stop2 = stop.clone();
    std::thread::Builder::new().name("speaker-capture".into()).spawn(move || {
        let mut buf = vec![0u8; SPEAKER_CHUNK_BYTES];
        while !stop2.load(Ordering::Relaxed) {
            if stdout.read_exact(&mut buf).is_err() {
                break;
            }
            cb(buf.clone());
        }
    })?;
    Ok(Box::new(PulseSpeaker { module, prev_default, child, stop, label }))
}

impl SpeakerSource for PulseSpeaker {
    fn device(&self) -> String {
        self.label.clone()
    }
}

impl Drop for PulseSpeaker {
    fn drop(&mut self) {
        self.stop.store(true, Ordering::Relaxed);
        let _ = self.child.kill();
        let _ = self.child.wait();
        if let Some(prev) = &self.prev_default {
            if prev != SPK_SINK {
                let _ = pactl(&["set-default-sink", prev]);
            }
        }
        if let Some(m) = &self.module {
            let _ = pactl(&["unload-module", m]);
        }
    }
}
