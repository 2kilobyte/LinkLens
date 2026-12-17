mod audio;
mod config;
mod frame;
mod net;
mod protocol;
mod server;
mod vcam;
mod video;

use config::Settings;
use parking_lot::Mutex;
use serde::Serialize;
use server::{Core, Event};
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::Arc;
use tauri::{Emitter, Manager};
use video::{Transform, VideoMsg, VideoShared, VideoStats};

struct AppState {
    core: Arc<Core>,
    _adv: Mutex<Option<net::Advertiser>>,
}

#[derive(Serialize)]
struct StateDto {
    version: String,
    site_url: String,
    os: String,
    pc_name: String,
    port: u16,
    pin: String,
    ips: Vec<String>,
    qr_svg: String,
    qr_payload: String,
    session: Option<server::SessionInfo>,
    settings: Settings,
    vcam: vcam::VcamStatus,
    vcam_device: Option<String>,
    vcam_error: Option<String>,
    audio: audio::AudioStatus,
}

fn build_state(core: &Core) -> StateDto {
    let settings = core.settings.lock().clone();
    let port = *core.port.lock();
    let pin = core.pin.lock().clone();
    let ips = net::local_ips();
    let payload = net::qr_payload(&ips, port, &pin, &settings.pc_name);
    StateDto {
        version: env!("CARGO_PKG_VERSION").into(),
        site_url: option_env!("LINKLENS_SITE_URL").unwrap_or("https://linklens.timelinesoft.com/").into(),
        os: std::env::consts::OS.into(),
        pc_name: settings.pc_name.clone(),
        port,
        pin,
        ips: ips.iter().map(|i| i.to_string()).collect(),
        qr_svg: net::qr_svg(&payload),
        qr_payload: payload,
        session: core.session.lock().clone(),
        settings,
        vcam: vcam::status(),
        vcam_device: core.video.vcam_device.lock().clone(),
        vcam_error: core.video.vcam_error.lock().clone(),
        audio: audio::status(),
    }
}

#[tauri::command]
fn get_state(state: tauri::State<AppState>) -> StateDto {
    build_state(&state.core)
}

#[tauri::command]
fn regenerate_pin(state: tauri::State<AppState>) -> StateDto {
    *state.core.pin.lock() = server::new_pin();
    build_state(&state.core)
}

#[tauri::command]
fn update_settings(state: tauri::State<AppState>, patch: serde_json::Value) -> Result<StateDto, String> {
    let core = &state.core;
    let new = {
        let cur = core.settings.lock().clone();
        let mut v = serde_json::to_value(&cur).map_err(|e| e.to_string())?;
        if let (Some(obj), Some(p)) = (v.as_object_mut(), patch.as_object()) {
            for (k, val) in p {
                obj.insert(k.clone(), val.clone());
            }
        }
        let new: Settings = serde_json::from_value(v).map_err(|e| e.to_string())?;
        new
    };
    apply_settings(core, &new);
    let name_changed = core.settings.lock().pc_name != new.pc_name;
    *core.settings.lock() = new.clone();
    if name_changed {
        let mut adv = state._adv.lock();
        *adv = None;
        *adv = net::Advertiser::start(&new.pc_name, &core.desktop_id, *core.port.lock()).ok();
    }
    new.save();
    Ok(build_state(core))
}

fn apply_settings(core: &Core, s: &Settings) {
    *core.video.transform.lock() = Transform { rotation: s.rotation, mirror: s.mirror, flip: s.flip };
    let prev = core.video.vcam_enabled.swap(s.vcam_enabled, Ordering::Relaxed);
    core.video.preview_enabled.store(s.preview_enabled, Ordering::Relaxed);
    core.video.auto_rotate.store(s.auto_rotate, Ordering::Relaxed);
    if prev != s.vcam_enabled {
        let _ = core.video_tx.try_send(VideoMsg::Reconfigure);
    }
}

#[tauri::command]
fn forget_device(state: tauri::State<AppState>, id: String) -> StateDto {
    {
        let mut s = state.core.settings.lock();
        s.trusted.retain(|t| t.id != id);
        s.save();
    }
    build_state(&state.core)
}

#[tauri::command]
fn send_control(state: tauri::State<AppState>, cmd: String, value: Option<serde_json::Value>) -> bool {
    state.core.send_to_phone(protocol::Packet::json(
        protocol::ptype::CONTROL,
        &serde_json::json!({ "cmd": cmd, "value": value }),
    ))
}

#[tauri::command]
fn disconnect(state: tauri::State<AppState>) {
    state.core.kick.store(true, Ordering::Relaxed);
}

#[tauri::command]
async fn setup_vcam(state: tauri::State<'_, AppState>) -> Result<String, String> {
    let r = tauri::async_runtime::spawn_blocking(vcam::setup).await.map_err(|e| e.to_string())?;
    let _ = state.core.video_tx.try_send(VideoMsg::Reconfigure);
    r.map_err(|e| e.to_string())
}

#[tauri::command]
fn get_stats(state: tauri::State<AppState>) -> serde_json::Value {
    let c = &state.core;
    let st = &c.video.stats;
    serde_json::json!({
        "frames": st.frames.load(Ordering::Relaxed),
        "bytes": st.bytes.load(Ordering::Relaxed),
        "width": st.width.load(Ordering::Relaxed),
        "height": st.height.load(Ordering::Relaxed),
        "decode_us": st.decode_us.load(Ordering::Relaxed),
        "dropped": st.dropped.load(Ordering::Relaxed),
        "latency_us": c.latency_us.load(Ordering::Relaxed),
        "audio_bytes": c.audio_bytes.load(Ordering::Relaxed),
        "vcam_device": c.video.vcam_device.lock().clone(),
        "vcam_error": c.video.vcam_error.lock().clone(),
        "vcam_size": *c.video.vcam_size.lock(),
    })
}

/// Start the server, video pipeline and mDNS. Shared by the GUI and `--headless`.
pub fn start_core(
    events: Box<dyn Fn(Event) + Send + Sync>,
    on_preview: video::PreviewFn,
    on_vcam: Box<dyn Fn(u32, u32) + Send + Sync>,
) -> anyhow::Result<(Arc<Core>, Option<net::Advertiser>)> {
    let settings = Settings::load();
    let desktop_id = Settings::device_id();
    let video = Arc::new(VideoShared {
        stats: VideoStats::default(),
        transform: Mutex::new(Transform { rotation: settings.rotation, mirror: settings.mirror, flip: settings.flip }),
        vcam_enabled: AtomicBool::new(settings.vcam_enabled),
        preview_enabled: AtomicBool::new(settings.preview_enabled),
        want_keyframe: AtomicBool::new(false),
        vcam_device: Mutex::new(None),
        vcam_error: Mutex::new(None),
        vcam_size: Mutex::new((settings.vcam_width.max(320), settings.vcam_height.max(240))),
        phone_rotation: Default::default(),
        auto_rotate: AtomicBool::new(settings.auto_rotate),
    });
    let (video_tx, video_rx) = video::channel();
    let listener = server::bind(settings.port)?;
    let port = listener.local_addr()?.port();
    let pc_name = settings.pc_name.clone();
    let core = Arc::new(Core {
        settings: Mutex::new(settings),
        pin: Mutex::new(server::new_pin()),
        desktop_id: desktop_id.clone(),
        port: Mutex::new(port),
        session: Mutex::new(None),
        to_phone: Mutex::new(None),
        video_tx,
        video: video.clone(),
        kick: AtomicBool::new(false),
        latency_us: Default::default(),
        audio_bytes: Default::default(),
        events,
    });
    let core_for_size = core.clone();
    video::spawn(
        video,
        video_rx,
        on_preview,
        Box::new(move |w, h| {
            {
                let mut s = core_for_size.settings.lock();
                if s.vcam_width != w || s.vcam_height != h {
                    s.vcam_width = w;
                    s.vcam_height = h;
                    s.save();
                }
            }
            on_vcam(w, h);
        }),
    );
    server::serve(core.clone(), listener);
    let adv = match net::Advertiser::start(&pc_name, &desktop_id, port) {
        Ok(a) => Some(a),
        Err(e) => {
            log::warn!("mDNS unavailable: {e}");
            None
        }
    };
    Ok((core, adv))
}

/// Run without a window (for servers / debugging): prints PIN, QR payload and events.
pub fn run_headless() {
    env_logger::Builder::from_env(env_logger::Env::default().default_filter_or("info")).init();
    audio::cleanup();
    let frames = Arc::new(std::sync::atomic::AtomicU64::new(0));
    let f2 = frames.clone();
    let (core, _adv) = start_core(
        Box::new(|e| match e {
            Event::Session(s) => println!("SESSION {}", serde_json::to_string(&s).unwrap_or_default()),
            Event::PhoneStatus(v) => println!("STATUS {v}"),
            Event::Toast(t) => println!("TOAST {t}"),
            Event::SettingsChanged => {}
        }),
        Box::new(move |_| {
            f2.fetch_add(1, Ordering::Relaxed);
        }),
        Box::new(|w, h| println!("VCAM {w}x{h}")),
    )
    .expect("start");
    let ips = net::local_ips();
    println!("PORT {}", core.port.lock());
    println!("PIN {}", core.pin.lock());
    println!("QR {}", net::qr_payload(&ips, *core.port.lock(), &core.pin.lock(), &core.settings.lock().pc_name));
    loop {
        std::thread::sleep(std::time::Duration::from_secs(1));
        let st = &core.video.stats;
        println!(
            "STATS frames={} {}x{} dropped={} previews={} audio_bytes={} vcam={:?} err={:?}",
            st.frames.load(Ordering::Relaxed),
            st.width.load(Ordering::Relaxed),
            st.height.load(Ordering::Relaxed),
            st.dropped.load(Ordering::Relaxed),
            frames.load(Ordering::Relaxed),
            core.audio_bytes.load(Ordering::Relaxed),
            core.video.vcam_device.lock(),
            core.video.vcam_error.lock(),
        );
    }
}

#[cfg_attr(mobile, tauri::mobile_entry_point)]
pub fn run() {
    env_logger::Builder::from_env(env_logger::Env::default().default_filter_or("info")).init();
    audio::cleanup();

    tauri::Builder::default()
        .plugin(tauri_plugin_single_instance::init(|app, _args, _cwd| {
            if let Some(w) = app.get_webview_window("main") {
                let _ = w.unminimize();
                let _ = w.show();
                let _ = w.set_focus();
            }
        }))
        .plugin(tauri_plugin_opener::init())
        .setup(|app| {
            let handle = app.handle().clone();
            let h2 = handle.clone();
            let events = Box::new(move |e: Event| {
                let _ = match e {
                    Event::Session(s) => h2.emit("session", s),
                    Event::PhoneStatus(v) => h2.emit("phone_status", v),
                    Event::Toast(t) => h2.emit("toast", t),
                    Event::SettingsChanged => h2.emit("settings_changed", ()),
                };
            });
            let h3 = handle.clone();
            let h4 = handle.clone();
            let (core, adv) = start_core(
                events,
                Box::new(move |jpg| {
                    let _ = h3.emit("preview", jpg);
                }),
                Box::new(move |w: u32, h: u32| {
                    let _ = h4.emit("vcam_changed", (w, h));
                }),
            )?;
            app.manage(AppState { core, _adv: Mutex::new(adv) });
            Ok(())
        })
        .invoke_handler(tauri::generate_handler![
            get_state,
            regenerate_pin,
            update_settings,
            forget_device,
            send_control,
            disconnect,
            setup_vcam,
            get_stats
        ])
        .build(tauri::generate_context!())
        .expect("error while building LinkLens")
        .run(|app, event| {
            if let tauri::RunEvent::Exit = event {
                if let Some(st) = app.try_state::<AppState>() {
                    let _ = st.core.video_tx.try_send(VideoMsg::Shutdown);
                    st.core.kick.store(true, Ordering::Relaxed);
                }
                audio::cleanup();
            }
        });
}
