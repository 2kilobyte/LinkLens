//! Video pipeline: H.264 decode -> transform -> virtual camera + UI preview.

use crate::frame::Frame;
use crate::vcam::{self, VirtualCamera};
use base64::Engine;
use crossbeam_channel::{Receiver, Sender};
use openh264::decoder::Decoder;
use openh264::formats::YUVSource;
use parking_lot::Mutex;
use std::sync::atomic::{AtomicBool, AtomicU32, AtomicU64, Ordering};
use std::sync::Arc;
use std::time::{Duration, Instant};

pub enum VideoMsg {
    Config(Vec<u8>),
    Frame { data: Vec<u8>, key: bool },
    /// Phone stopped sending video
    Idle,
    /// Settings changed (transform, vcam on/off)
    Reconfigure,
    Shutdown,
}

#[derive(Default)]
pub struct VideoStats {
    pub frames: AtomicU64,
    pub bytes: AtomicU64,
    pub width: AtomicU32,
    pub height: AtomicU32,
    pub decode_us: AtomicU64,
    pub dropped: AtomicU64,
}

#[derive(Clone, Copy)]
pub struct Transform {
    pub rotation: u32,
    pub mirror: bool,
    pub flip: bool,
}

pub struct VideoShared {
    pub stats: VideoStats,
    pub transform: Mutex<Transform>,
    pub vcam_enabled: AtomicBool,
    pub preview_enabled: AtomicBool,
    /// Set by the decoder when it needs a key frame; the session forwards the request.
    pub want_keyframe: AtomicBool,
    pub vcam_device: Mutex<Option<String>>,
    pub vcam_error: Mutex<Option<String>>,
    pub vcam_size: Mutex<(u32, u32)>,
    /// Rotation hint from the phone (applied when auto-rotate is on)
    pub phone_rotation: AtomicU32,
    pub auto_rotate: AtomicBool,
    /// The phone is sending its screen (not a camera)
    pub screen: AtomicBool,
}

pub type PreviewFn = Box<dyn Fn(String) + Send>;
pub type SizeFn = Box<dyn Fn(u32, u32) + Send>;

/// Newest decoded picture waiting for the output thread. `screen` is the phone screen offered
/// to the virtual camera while the phone camera is off.
#[derive(Default)]
pub struct Slot {
    cam: Option<Frame>,
    screen: Option<(Frame, Instant)>,
}
pub type SlotPair = (Mutex<Slot>, parking_lot::Condvar);

/// Where a pipeline's pictures go.
pub enum Role {
    /// Phone camera: virtual camera + preview
    Camera,
    /// Phone screen (second stream): preview, OBS page, and the virtual camera while the camera is off
    Screen { cam_slot: Arc<SlotPair>, mjpeg: Arc<crate::obs::Hub>, settings_vcam: Arc<AtomicBool> },
}

/// Starts a pipeline. Returns its slot (the camera's is handed to the screen pipeline).
/// The "Phone screen" window is open.
pub static SCREEN_WINDOW: AtomicBool = AtomicBool::new(false);

pub fn spawn(shared: Arc<VideoShared>, rx: Receiver<VideoMsg>, on_preview: PreviewFn, on_size: SizeFn, role: Role) -> Arc<SlotPair> {
    let slot: Arc<SlotPair> = Arc::new((Mutex::new(Slot::default()), parking_lot::Condvar::new()));
    let s2 = slot.clone();
    std::thread::Builder::new()
        .name("video".into())
        .spawn(move || run(shared, rx, on_preview, on_size, role, s2))
        .expect("spawn video thread");
    slot
}

pub fn channel() -> (Sender<VideoMsg>, Receiver<VideoMsg>) {
    crossbeam_channel::bounded(12)
}

struct Pipeline {
    shared: Arc<VideoShared>,
    cam: Option<Box<dyn VirtualCamera>>,
    last_open_attempt: Option<Instant>,
    on_size: SizeFn,
}

impl Pipeline {
    fn ensure_cam(&mut self, w: usize, h: usize, fps: u32) {
        if !self.shared.vcam_enabled.load(Ordering::Relaxed) {
            if self.cam.take().is_some() {
                *self.shared.vcam_device.lock() = None;
            }
            return;
        }
        if let Some(cam) = &self.cam {
            if cam.size() == (w, h) || cam.size() == ((w / 4) * 4, (h / 4) * 4) || !cam.can_resize() {
                return;
            }
            // Try to re-create with the new size; keep the old one on failure.
            let old = cam.size();
            self.cam = None;
            match vcam::open(w, h, fps) {
                Ok(c) => self.set_cam(c),
                Err(e) => {
                    log::info!("vcam resize to {w}x{h} failed ({e}); keeping {}x{}", old.0, old.1);
                    if let Ok(c) = vcam::open(old.0, old.1, fps) {
                        self.set_cam(c);
                    }
                }
            }
            return;
        }
        // Not open: retry at most every 3 s
        if self.last_open_attempt.map(|t| t.elapsed() < Duration::from_secs(3)).unwrap_or(false) {
            return;
        }
        self.last_open_attempt = Some(Instant::now());
        match vcam::open(w, h, fps) {
            Ok(c) => self.set_cam(c),
            Err(e) => {
                *self.shared.vcam_error.lock() = Some(e.to_string());
                *self.shared.vcam_device.lock() = None;
            }
        }
    }

    fn set_cam(&mut self, c: Box<dyn VirtualCamera>) {
        let (w, h) = c.size();
        *self.shared.vcam_device.lock() = Some(c.device());
        *self.shared.vcam_error.lock() = None;
        *self.shared.vcam_size.lock() = (w as u32, h as u32);
        (self.on_size)(w as u32, h as u32);
        self.cam = Some(c);
    }

    fn push(&mut self, f: &Frame) {
        if let Some(cam) = &mut self.cam {
            if let Err(e) = cam.send(f) {
                log::warn!("vcam send: {e}");
                *self.shared.vcam_error.lock() = Some(e.to_string());
                self.cam = None;
                *self.shared.vcam_device.lock() = None;
            }
        }
    }
}

/// Decoder thread: turns H.264 into frames as fast as they arrive. The newest decoded frame is
/// handed to the output thread through a one-slot mailbox, so slow output work (rotation,
/// 16:9 composition, virtual camera, preview) never delays decoding or builds up latency:
/// if output falls behind, it simply skips to the newest picture.
fn run(shared: Arc<VideoShared>, rx: Receiver<VideoMsg>, on_preview: PreviewFn, on_size: SizeFn, role: Role, slot: Arc<SlotPair>) {
    let (ctl_tx, ctl_rx) = crossbeam_channel::unbounded::<OutMsg>();
    let out = {
        let (shared, slot) = (shared.clone(), slot.clone());
        std::thread::Builder::new()
            .name("video-out".into())
            .spawn(move || match role {
                Role::Camera => output(shared, slot, ctl_rx, on_preview, on_size),
                Role::Screen { cam_slot, mjpeg, settings_vcam } => output_screen(shared, slot, ctl_rx, on_preview, cam_slot, mjpeg, settings_vcam),
            })
            .expect("spawn video output thread")
    };
    let mut decoder: Option<Decoder> = None;
    let mut config: Option<Vec<u8>> = None;
    loop {
        let msg = match rx.recv() {
            Ok(m) => m,
            Err(_) => break,
        };
        match msg {
            VideoMsg::Shutdown => break,
            VideoMsg::Reconfigure => {
                let _ = ctl_tx.send(OutMsg::Reconfigure);
            }
            VideoMsg::Idle => {
                decoder = None;
                let _ = ctl_tx.send(OutMsg::Idle);
            }
            VideoMsg::Config(csd) => {
                config = Some(csd.clone());
                decoder = Decoder::new().ok();
                if let Some(d) = decoder.as_mut() {
                    let _ = d.decode(&csd);
                }
            }
            VideoMsg::Frame { data, key } => {
                shared.stats.bytes.fetch_add(data.len() as u64, Ordering::Relaxed);
                if decoder.is_none() {
                    if !key {
                        shared.want_keyframe.store(true, Ordering::Relaxed);
                        shared.stats.dropped.fetch_add(1, Ordering::Relaxed);
                        continue;
                    }
                    decoder = Decoder::new().ok();
                    if let (Some(d), Some(c)) = (decoder.as_mut(), config.as_ref()) {
                        let _ = d.decode(c);
                    }
                }
                let Some(dec) = decoder.as_mut() else { continue };
                let t0 = Instant::now();
                let decoded = match dec.decode(&data) {
                    Ok(Some(yuv)) => {
                        let (w, h) = yuv.dimensions();
                        let (ys, us, vs) = yuv.strides();
                        Some(Frame::from_strided(w, h, yuv.y(), yuv.u(), yuv.v(), ys, us, vs))
                    }
                    Ok(None) => None,
                    Err(e) => {
                        log::debug!("decode error: {e}");
                        shared.want_keyframe.store(true, Ordering::Relaxed);
                        decoder = None;
                        None
                    }
                };
                shared.stats.decode_us.store(t0.elapsed().as_micros() as u64, Ordering::Relaxed);
                if let Some(frame) = decoded {
                    let (m, cv) = &*slot;
                    if m.lock().cam.replace(frame).is_some() {
                        shared.stats.dropped.fetch_add(1, Ordering::Relaxed);
                    }
                    cv.notify_one();
                }
            }
        }
    }
    let _ = ctl_tx.send(OutMsg::Shutdown);
    slot.1.notify_one();
    let _ = out.join();
}

enum OutMsg {
    Reconfigure,
    Idle,
    Shutdown,
}

fn output(
    shared: Arc<VideoShared>,
    slot: Arc<SlotPair>,
    ctl: Receiver<OutMsg>,
    on_preview: PreviewFn,
    on_size: SizeFn,
) {
    let (sw, sh) = *shared.vcam_size.lock();
    let mut standby = Frame::standby(sw as usize, sh as usize);
    let mut p = Pipeline { shared: shared.clone(), cam: None, last_open_attempt: None, on_size };
    let mut last_frame = Instant::now() - Duration::from_secs(10);
    let mut last_preview = Instant::now() - Duration::from_secs(10);
    let mut last_standby = Instant::now() - Duration::from_secs(10);
    let mut live = false;
    let mut screen_live = Instant::now() - Duration::from_secs(10);
    loop {
        while let Ok(m) = ctl.try_recv() {
            match m {
                OutMsg::Shutdown => return,
                OutMsg::Idle => live = false,
                OutMsg::Reconfigure => {
                    let (w, h) = p.cam.as_ref().map(|c| c.size()).unwrap_or((sw as usize, sh as usize));
                    p.last_open_attempt = None;
                    p.ensure_cam(w, h, 30);
                }
            }
        }
        let (next, shown_screen) = {
            let (m, cv) = &*slot;
            let mut g = m.lock();
            if g.cam.is_none() && g.screen.is_none() {
                cv.wait_for(&mut g, Duration::from_millis(100));
            }
            let cam = g.cam.take();
            // The phone screen stands in only while no camera picture has come for a moment.
            let camera_idle = !live || last_frame.elapsed() > Duration::from_millis(700);
            let scr = match g.screen.take() {
                Some((f, t)) if cam.is_none() && camera_idle && t.elapsed() < Duration::from_secs(1) => Some(f),
                _ => None,
            };
            (cam, scr)
        };
        if let Some(f) = shown_screen {
            screen_live = Instant::now();
            p.ensure_cam(f.w, f.h, 30);
            p.push(&f);
            if shared.preview_enabled.load(Ordering::Relaxed) && last_preview.elapsed() >= Duration::from_millis(66) {
                last_preview = Instant::now();
                if let Some(jpg) = f.preview_jpeg(640, 72) {
                    on_preview(format!("data:image/jpeg;base64,{}", base64::engine::general_purpose::STANDARD.encode(jpg)));
                }
            }
        }
        if let Some(frame) = next {
            let t = *shared.transform.lock();
            let auto = if shared.auto_rotate.load(Ordering::Relaxed) { shared.phone_rotation.load(Ordering::Relaxed) } else { 0 };
            let frame = frame.transform((t.rotation + auto) % 360, t.mirror, t.flip);
            // Always a 16:9 picture without black bars: a camera is cropped to fill,
            // a phone screen is shown whole over a blurred copy of itself.
            let screen = shared.screen.load(Ordering::Relaxed);
            let (tw, th) = crate::frame::wide_size(frame.w, frame.h);
            let frame = if (frame.w, frame.h) == (tw, th) {
                frame
            } else if screen {
                frame.fit_blur_into(tw, th)
            } else {
                frame.fill_into(tw, th)
            };
            shared.stats.frames.fetch_add(1, Ordering::Relaxed);
            shared.stats.width.store(frame.w as u32, Ordering::Relaxed);
            shared.stats.height.store(frame.h as u32, Ordering::Relaxed);
            live = true;
            last_frame = Instant::now();
            p.ensure_cam(frame.w, frame.h, 60);
            p.push(&frame);
            if shared.preview_enabled.load(Ordering::Relaxed) && last_preview.elapsed() >= Duration::from_millis(66) {
                last_preview = Instant::now();
                if let Some(jpg) = frame.preview_jpeg(if screen { 1280 } else { 640 }, 72) {
                    let b64 = base64::engine::general_purpose::STANDARD.encode(jpg);
                    on_preview(format!("data:image/jpeg;base64,{b64}"));
                }
            }
        }
        // Keep the virtual camera alive with a standby picture when no video is flowing,
        // so OBS/Zoom keep the device selected.
        if (!live || last_frame.elapsed() > Duration::from_millis(1500)) && screen_live.elapsed() > Duration::from_millis(1500) {
            if last_standby.elapsed() >= Duration::from_millis(100) {
                last_standby = Instant::now();
                let (w, h) = p.cam.as_ref().map(|c| c.size()).unwrap_or((sw as usize, sh as usize));
                p.ensure_cam(w, h, 30);
                if let Some(cam) = &p.cam {
                    let size = cam.size();
                    if (standby.w, standby.h) != size {
                        standby = Frame::standby(size.0, size.1);
                    }
                }
                let s = standby.clone();
                p.push(&s);
            }
        }
    }
}

/// Output of the phone-screen stream: preview in the app, the OBS page (MJPEG), and the
/// virtual camera while the phone camera is off (if allowed in settings).
fn output_screen(
    shared: Arc<VideoShared>,
    slot: Arc<SlotPair>,
    ctl: Receiver<OutMsg>,
    on_preview: PreviewFn,
    cam_slot: Arc<SlotPair>,
    mjpeg: Arc<crate::obs::Hub>,
    settings_vcam: Arc<AtomicBool>,
) {
    let mut last_preview = Instant::now() - Duration::from_secs(10);
    let mut last_jpeg = Instant::now() - Duration::from_secs(10);
    loop {
        while let Ok(m) = ctl.try_recv() {
            match m {
                OutMsg::Shutdown => return,
                OutMsg::Idle => mjpeg.clear(),
                OutMsg::Reconfigure => {}
            }
        }
        let next = {
            let (m, cv) = &*slot;
            let mut g = m.lock();
            if g.cam.is_none() {
                cv.wait_for(&mut g, Duration::from_millis(200));
            }
            g.cam.take()
        };
        let Some(frame) = next else { continue };
        shared.stats.frames.fetch_add(1, Ordering::Relaxed);
        shared.stats.width.store(frame.w as u32, Ordering::Relaxed);
        shared.stats.height.store(frame.h as u32, Ordering::Relaxed);
        if settings_vcam.load(Ordering::Relaxed) {
            let (tw, th) = crate::frame::wide_size(frame.w, frame.h);
            let wide = if (frame.w, frame.h) == (tw, th) { frame.clone() } else { frame.fit_blur_into(tw, th) };
            let (m, cv) = &*cam_slot;
            m.lock().screen = Some((wide, Instant::now()));
            cv.notify_one();
        }
        if mjpeg.has_clients() && last_jpeg.elapsed() >= Duration::from_millis(30) {
            last_jpeg = Instant::now();
            if let Some(jpg) = frame.preview_jpeg(1920, 85) {
                mjpeg.publish(jpg);
            }
        }
        // The separate "Phone screen" window gets a sharper, smoother picture than the in-app preview.
        let win = SCREEN_WINDOW.load(Ordering::Relaxed);
        let gap = if win { 33 } else { 66 };
        if (win || shared.preview_enabled.load(Ordering::Relaxed)) && last_preview.elapsed() >= Duration::from_millis(gap) {
            last_preview = Instant::now();
            let (long, q) = if win { (1920, 85) } else { (1280, 72) };
            if let Some(jpg) = frame.preview_jpeg(long, q) {
                on_preview(format!("data:image/jpeg;base64,{}", base64::engine::general_purpose::STANDARD.encode(jpg)));
            }
        }
    }
}
