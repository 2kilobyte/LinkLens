//! TCP server and phone session handling.

use crate::audio::{self, MicSink, SpeakerSource};
use crate::config::{Settings, TrustedDevice};
use crate::protocol::{self, ptype, Hello, Packet, StreamConfig};
use crate::video::{VideoMsg, VideoShared};
use crossbeam_channel::{Sender, TrySendError};
use parking_lot::Mutex;
use serde::Serialize;
use std::io::{BufReader, BufWriter};
use std::net::{SocketAddr, TcpListener, TcpStream};
use std::sync::atomic::{AtomicBool, AtomicU64, Ordering};
use std::sync::Arc;
use std::time::{Duration, Instant};

#[derive(Debug, Clone, Serialize, Default)]
pub struct SessionInfo {
    pub device_id: String,
    pub device_name: String,
    pub model: String,
    pub app_version: String,
    pub address: String,
    pub since_ms: u64,
    pub config: Option<StreamConfig>,
    pub mic_device: Option<String>,
    pub mic_error: Option<String>,
    pub speaker_device: Option<String>,
    pub speaker_error: Option<String>,
    pub phone_status: Option<serde_json::Value>,
}

/// Events the server reports to the UI layer.
pub enum Event {
    Session(Option<SessionInfo>),
    PhoneStatus(serde_json::Value),
    Toast(String),
    SettingsChanged,
    /// File / text sharing updates (see transfer.rs)
    Transfer(serde_json::Value),
}

pub struct Core {
    pub settings: Mutex<Settings>,
    pub pin: Mutex<String>,
    pub desktop_id: String,
    pub port: Mutex<u16>,
    pub session: Mutex<Option<SessionInfo>>,
    pub to_phone: Mutex<Option<Sender<Packet>>>,
    pub video_tx: Sender<VideoMsg>,
    pub video: Arc<VideoShared>,
    pub screen_tx: Sender<VideoMsg>,
    pub screen: Arc<VideoShared>,
    /// Port of the local OBS page with only the phone screen
    pub obs_port: Option<u16>,
    pub screen_on_vcam: Arc<AtomicBool>,
    pub kick: AtomicBool,
    pub latency_us: AtomicU64,
    pub audio_bytes: AtomicU64,
    pub events: Box<dyn Fn(Event) + Send + Sync>,
    /// A media session is being set up or running (only one phone at a time).
    pub media_busy: AtomicBool,
    pub transfer: crate::transfer::Hub,
}

pub fn new_pin() -> String {
    format!("{:06}", rand::random::<u32>() % 1_000_000)
}

impl Core {
    pub fn emit(&self, e: Event) {
        (self.events)(e)
    }

    pub fn send_to_phone(&self, p: Packet) -> bool {
        if let Some(tx) = self.to_phone.lock().as_ref() {
            return tx.try_send(p).is_ok();
        }
        false
    }

    fn update_session<F: FnOnce(&mut SessionInfo)>(&self, f: F) {
        let snapshot = {
            let mut s = self.session.lock();
            if let Some(info) = s.as_mut() {
                f(info);
            }
            s.clone()
        };
        self.emit(Event::Session(snapshot));
    }
}

/// Bind the listener (preferred port, then a few fallbacks).
pub fn bind(preferred: u16) -> std::io::Result<TcpListener> {
    let mut last = None;
    for p in [preferred, preferred + 1, preferred + 2, preferred + 3, 0] {
        match TcpListener::bind(SocketAddr::from(([0, 0, 0, 0], p))) {
            Ok(l) => return Ok(l),
            Err(e) => last = Some(e),
        }
    }
    Err(last.unwrap())
}

pub fn serve(core: Arc<Core>, listener: TcpListener) {
    std::thread::Builder::new()
        .name("server".into())
        .spawn(move || {
            for conn in listener.incoming() {
                let Ok(stream) = conn else { continue };
                let core = core.clone();
                std::thread::Builder::new()
                    .name("session".into())
                    .spawn(move || {
                        let peer = stream.peer_addr().map(|a| a.to_string()).unwrap_or_default();
                        if let Err(e) = accept(core, stream) {
                            log::info!("connection {peer} ended: {e}");
                        }
                    })
                    .ok();
            }
        })
        .expect("spawn server");
}

/// Read HELLO, then run either the media session or a transfer link.
fn accept(core: Arc<Core>, stream: TcpStream) -> anyhow::Result<()> {
    let peer = stream.peer_addr()?;
    stream.set_nodelay(true)?;
    {
        let s2 = socket2::SockRef::from(&stream);
        let _ = s2.set_recv_buffer_size(4 * 1024 * 1024);
        let _ = s2.set_send_buffer_size(1024 * 1024);
        let _ = s2.set_keepalive(true);
    }
    stream.set_read_timeout(Some(Duration::from_secs(10)))?;
    let mut reader = BufReader::with_capacity(256 * 1024, stream.try_clone()?);
    let mut raw_writer = BufWriter::with_capacity(256 * 1024, stream.try_clone()?);

    let hello_pkt = protocol::read_packet(&mut reader)?;
    if hello_pkt.ptype != ptype::HELLO {
        anyhow::bail!("expected HELLO");
    }
    let hello: Hello = serde_json::from_slice(&hello_pkt.payload)?;

    if hello.purpose == "transfer" {
        authenticate(&core, &peer, &hello, &mut raw_writer)?;
        protocol::write_packet(
            &mut raw_writer,
            &Packet::json(
                ptype::WELCOME,
                &serde_json::json!({
                    "ok": true,
                    "pc_name": core.settings.lock().pc_name.clone(),
                    "pc_id": core.desktop_id,
                    "os": std::env::consts::OS,
                    "proto": protocol::PROTO_VERSION,
                }),
            ),
        )?;
        return crate::transfer::run_link(core, stream, reader, raw_writer);
    }

    if core.media_busy.swap(true, Ordering::SeqCst) {
        // Only one phone at a time
        protocol::write_packet(
            &mut raw_writer,
            &Packet::json(ptype::WELCOME, &serde_json::json!({"ok": false, "reason": "busy"})),
        )?;
        return Ok(());
    }
    let r = handle(core.clone(), stream, reader, raw_writer, hello, peer);
    end_session(&core);
    core.media_busy.store(false, Ordering::SeqCst);
    r
}

/// Trusted device, correct PIN or USB (loopback). Writes the failure WELCOME itself.
fn authenticate(core: &Core, peer: &SocketAddr, hello: &Hello, w: &mut BufWriter<TcpStream>) -> anyhow::Result<()> {
    let (trusted, remember, pc_name) = {
        let s = core.settings.lock();
        (s.trusted.iter().any(|t| t.id == hello.device_id && !t.id.is_empty()), s.remember_devices, s.pc_name.clone())
    };
    let pin_ok = !hello.pin.is_empty() && hello.pin == *core.pin.lock();
    let is_loopback = peer.ip().is_loopback(); // USB (adb reverse)
    if !(trusted || pin_ok || is_loopback) {
        let reason = if hello.pin.is_empty() { "pin_required" } else { "wrong_pin" };
        protocol::write_packet(
            w,
            &Packet::json(ptype::WELCOME, &serde_json::json!({"ok": false, "reason": reason, "pc_name": pc_name})),
        )?;
        if !hello.pin.is_empty() {
            core.emit(Event::Toast(format!("{} entered a wrong PIN", hello.device_name)));
        }
        anyhow::bail!("auth failed: {reason}");
    }
    if pin_ok && remember && !trusted && !hello.device_id.is_empty() {
        let mut s = core.settings.lock();
        s.trusted.retain(|t| t.id != hello.device_id);
        s.trusted.push(TrustedDevice { id: hello.device_id.clone(), name: hello.device_name.clone() });
        s.save();
        drop(s);
        core.emit(Event::SettingsChanged);
    }
    Ok(())
}

fn end_session(core: &Core) {
    *core.to_phone.lock() = None;
    core.transfer.drop_link();
    let had = core.session.lock().take().is_some();
    let _ = core.video_tx.try_send(VideoMsg::Idle);
    let _ = core.screen_tx.try_send(VideoMsg::Idle);
    if had {
        core.emit(Event::Session(None));
    }
}

struct Media {
    mic: Option<Box<dyn MicSink>>,
    speaker: Option<Box<dyn SpeakerSource>>,
}

fn handle(
    core: Arc<Core>,
    stream: TcpStream,
    mut reader: BufReader<TcpStream>,
    mut raw_writer: BufWriter<TcpStream>,
    hello: Hello,
    peer: SocketAddr,
) -> anyhow::Result<()> {
    authenticate(&core, &peer, &hello, &mut raw_writer)?;
    let pc_name = core.settings.lock().pc_name.clone();
    let speaker_ok = core.settings.lock().speaker_enabled && audio::status().speaker_ready;
    protocol::write_packet(
        &mut raw_writer,
        &Packet::json(
            ptype::WELCOME,
            &serde_json::json!({
                "ok": true,
                "pc_name": pc_name,
                "pc_id": core.desktop_id,
                "os": std::env::consts::OS,
                "speaker": speaker_ok,
                "transfer": true,
                "screen_stream": true,
                "proto": protocol::PROTO_VERSION,
            }),
        ),
    )?;

    // --- Writer thread
    let (tx, rx) = crossbeam_channel::bounded::<Packet>(512);
    *core.to_phone.lock() = Some(tx.clone());
    let writer_alive = Arc::new(AtomicBool::new(true));
    {
        let alive = writer_alive.clone();
        std::thread::Builder::new().name("session-writer".into()).spawn(move || {
            let mut w = raw_writer;
            while let Ok(p) = rx.recv() {
                if protocol::write_packet(&mut w, &p).is_err() {
                    break;
                }
            }
            alive.store(false, Ordering::Relaxed);
            let _ = w.get_ref().shutdown(std::net::Shutdown::Both);
        })?;
    }

    let since_ms = protocol::now_us() / 1000;
    *core.session.lock() = Some(SessionInfo {
        device_id: hello.device_id.clone(),
        device_name: if hello.device_name.is_empty() { "Phone".into() } else { hello.device_name.clone() },
        model: hello.model.clone(),
        app_version: hello.app_version.clone(),
        address: peer.ip().to_string(),
        since_ms,
        ..Default::default()
    });
    core.emit(Event::Session(core.session.lock().clone()));
    core.kick.store(false, Ordering::Relaxed);

    let mut media = Media { mic: None, speaker: None };
    let mut waiting_key = false;
    let mut screen_waiting_key = false;
    stream.set_read_timeout(None)?;

    // --- Timer thread: pings, key frame requests, kick and dead-peer watchdog.
    let last_rx = Arc::new(AtomicU64::new(protocol::now_us()));
    let done = Arc::new(AtomicBool::new(false));
    {
        let (core, tx, last_rx, done, sock) = (core.clone(), tx.clone(), last_rx.clone(), done.clone(), stream.try_clone()?);
        let alive = writer_alive.clone();
        std::thread::Builder::new().name("session-timer".into()).spawn(move || {
            let mut last_kf_req = Instant::now() - Duration::from_secs(5);
            let mut last_skf_req = Instant::now() - Duration::from_secs(5);
            let mut last_ping = Instant::now();
            while !done.load(Ordering::Relaxed) {
                std::thread::sleep(Duration::from_millis(100));
                let idle_us = protocol::now_us().saturating_sub(last_rx.load(Ordering::Relaxed));
                if core.kick.swap(false, Ordering::Relaxed) {
                    let _ = tx.try_send(Packet::new(ptype::BYE, b"closed on PC".to_vec()));
                    std::thread::sleep(Duration::from_millis(150));
                    let _ = sock.shutdown(std::net::Shutdown::Both);
                    break;
                }
                if !alive.load(Ordering::Relaxed) || idle_us > 8_000_000 {
                    let _ = sock.shutdown(std::net::Shutdown::Both);
                    break;
                }
                if core.video.want_keyframe.swap(false, Ordering::Relaxed) && last_kf_req.elapsed() > Duration::from_millis(500) {
                    last_kf_req = Instant::now();
                    let _ = tx.try_send(Packet::json(ptype::CONTROL, &serde_json::json!({"cmd": "request_keyframe"})));
                }
                if core.screen.want_keyframe.swap(false, Ordering::Relaxed) && last_skf_req.elapsed() > Duration::from_millis(500) {
                    last_skf_req = Instant::now();
                    let _ = tx.try_send(Packet::json(ptype::CONTROL, &serde_json::json!({"cmd": "request_keyframe", "value": "screen"})));
                }
                if last_ping.elapsed() > Duration::from_secs(2) {
                    last_ping = Instant::now();
                    let _ = tx.try_send(Packet::new(ptype::PING, protocol::now_us().to_be_bytes().to_vec()));
                }
            }
        })?;
    }

    let result = loop {
        let pkt = match protocol::read_packet(&mut reader) {
            Ok(p) => p,
            Err(e) => break Err(anyhow::Error::from(e)),
        };
        last_rx.store(protocol::now_us(), Ordering::Relaxed);
        match pkt.ptype {
            ptype::CONFIG => {
                let cfg: StreamConfig = serde_json::from_slice(&pkt.payload).unwrap_or_default();
                core.video.phone_rotation.store(cfg.video.rotation % 360, Ordering::Relaxed);
                core.video.screen.store(cfg.video.facing == "screen", Ordering::Relaxed);
                apply_config(&core, &cfg, &mut media, &tx);
                if !cfg.video.enabled {
                    let _ = core.video_tx.try_send(VideoMsg::Idle);
                }
                if !cfg.screen.enabled {
                    let _ = core.screen_tx.try_send(VideoMsg::Idle);
                }
            }
            ptype::SCREEN_CONFIG => {
                screen_waiting_key = false;
                let _ = core.screen_tx.send_timeout(VideoMsg::Config(pkt.payload), Duration::from_millis(200));
            }
            ptype::SCREEN_FRAME => {
                let key = pkt.flags & protocol::FLAG_KEYFRAME != 0;
                if (screen_waiting_key || core.screen_tx.len() >= 4) && !key {
                    core.screen.stats.dropped.fetch_add(1, Ordering::Relaxed);
                    if !screen_waiting_key {
                        screen_waiting_key = true;
                        core.screen.want_keyframe.store(true, Ordering::Relaxed);
                    }
                    continue;
                }
                match core.screen_tx.try_send(VideoMsg::Frame { data: pkt.payload, key }) {
                    Ok(()) => screen_waiting_key = false,
                    Err(TrySendError::Full(_)) => {
                        core.screen.stats.dropped.fetch_add(1, Ordering::Relaxed);
                        screen_waiting_key = true;
                        core.screen.want_keyframe.store(true, Ordering::Relaxed);
                    }
                    Err(TrySendError::Disconnected(_)) => break Err(anyhow::anyhow!("screen thread gone")),
                }
            }
            ptype::VIDEO_CONFIG => {
                waiting_key = false;
                let _ = core.video_tx.send_timeout(VideoMsg::Config(pkt.payload), Duration::from_millis(200));
            }
            ptype::VIDEO_FRAME => {
                let key = pkt.flags & protocol::FLAG_KEYFRAME != 0;
                if waiting_key && !key {
                    core.video.stats.dropped.fetch_add(1, Ordering::Relaxed);
                    continue;
                }
                // More than a few frames waiting for the decoder means we are falling behind:
                // skip to the next key frame instead of letting delay build up.
                if !key && core.video_tx.len() >= 4 {
                    core.video.stats.dropped.fetch_add(1, Ordering::Relaxed);
                    waiting_key = true;
                    core.video.want_keyframe.store(true, Ordering::Relaxed);
                    continue;
                }
                match core.video_tx.try_send(VideoMsg::Frame { data: pkt.payload, key }) {
                    Ok(()) => waiting_key = false,
                    Err(TrySendError::Full(_)) => {
                        // Decoder can't keep up: drop until next key frame
                        core.video.stats.dropped.fetch_add(1, Ordering::Relaxed);
                        waiting_key = true;
                        core.video.want_keyframe.store(true, Ordering::Relaxed);
                    }
                    Err(TrySendError::Disconnected(_)) => break Err(anyhow::anyhow!("video thread gone")),
                }
            }
            ptype::MIC_AUDIO => {
                core.audio_bytes.fetch_add(pkt.payload.len() as u64, Ordering::Relaxed);
                if let Some(m) = media.mic.as_mut() {
                    m.write(&pkt.payload);
                }
            }
            ptype::STATUS => {
                if let Ok(v) = serde_json::from_slice::<serde_json::Value>(&pkt.payload) {
                    if let Some(s) = core.session.lock().as_mut() {
                        s.phone_status = Some(v.clone());
                    }
                    core.emit(Event::PhoneStatus(v));
                }
            }
            ptype::PING => {
                let _ = tx.try_send(Packet::new(ptype::PONG, pkt.payload));
            }
            ptype::PONG => {
                if pkt.payload.len() == 8 {
                    let sent = u64::from_be_bytes(pkt.payload[..8].try_into().unwrap());
                    core.latency_us.store(protocol::now_us().saturating_sub(sent), Ordering::Relaxed);
                }
            }
            ptype::BYE => break Ok(()),
            _ => {}
        }
    };
    done.store(true, Ordering::Relaxed);
    drop(media);
    drop(tx);
    let _ = stream.shutdown(std::net::Shutdown::Both);
    result
}

fn apply_config(core: &Arc<Core>, cfg: &StreamConfig, media: &mut Media, tx: &Sender<Packet>) {
    let (mic_on, spk_on, spk_mirror) = {
        let s = core.settings.lock();
        (s.mic_enabled, s.speaker_enabled, s.speaker_mirror)
    };
    // Microphone
    let want_mic = cfg.mic.enabled && mic_on;
    let mut mic_err = None;
    if want_mic && media.mic.is_none() {
        match audio::open_mic(cfg.mic.rate, cfg.mic.channels) {
            Ok(m) => media.mic = Some(m),
            Err(e) => mic_err = Some(e.to_string()),
        }
    } else if !want_mic {
        media.mic = None;
    }
    // Speaker
    let want_spk = cfg.speaker.enabled && spk_on;
    let mut spk_err = None;
    if want_spk && media.speaker.is_none() {
        let tx2 = tx.clone();
        let cb = Box::new(move |chunk: Vec<u8>| {
            let _ = tx2.try_send(Packet::new(ptype::SPEAKER_AUDIO, chunk));
        });
        match audio::open_speaker(spk_mirror, cb) {
            Ok(s) => media.speaker = Some(s),
            Err(e) => spk_err = Some(e.to_string()),
        }
    } else if !want_spk {
        media.speaker = None;
    }
    let mic_dev = media.mic.as_ref().map(|m| m.device());
    let spk_dev = media.speaker.as_ref().map(|s| s.device());
    let cfg = cfg.clone();
    core.update_session(move |s| {
        s.config = Some(cfg);
        s.mic_device = mic_dev;
        s.mic_error = mic_err;
        s.speaker_device = spk_dev;
        s.speaker_error = spk_err;
    });
}
