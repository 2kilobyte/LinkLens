mod audio;
mod config;
pub mod frame;
mod obs;
mod net;
mod protocol;
mod server;
mod transfer;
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
    /// Local page with only the phone screen (OBS Browser Source)
    obs_screen_url: Option<String>,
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
        obs_screen_url: core.obs_port.map(|p| format!("http://127.0.0.1:{p}/screen")),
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
    core.screen.preview_enabled.store(s.preview_enabled, Ordering::Relaxed);
    core.screen_on_vcam.store(s.screen_on_vcam, Ordering::Relaxed);
    if prev != s.vcam_enabled {
        let _ = core.video_tx.try_send(VideoMsg::Reconfigure);
    }
}

/// A window with only the phone screen (can be captured in OBS with Window Capture).
#[tauri::command]
async fn open_screen_window(app: tauri::AppHandle) -> Result<(), String> {
    // async: on Windows, creating a window from a sync command blocks WebView2 (blank window).
    if let Some(w) = app.get_webview_window("screen") {
        let _ = w.unminimize();
        let _ = w.show();
        let _ = w.set_focus();
        video::SCREEN_WINDOW.store(true, Ordering::Relaxed);
        return Ok(());
    }
    // The window is a page of the app itself and gets frames as events: no network involved.
    tauri::WebviewWindowBuilder::new(&app, "screen", tauri::WebviewUrl::App("screen.html".into()))
        .title("LinkLens - Phone screen")
        .inner_size(480.0, 860.0)
        .min_inner_size(200.0, 200.0)
        .build()
        .map_err(|e| e.to_string())?;
    video::SCREEN_WINDOW.store(true, Ordering::Relaxed);
    Ok(())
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
        "screen_frames": c.screen.stats.frames.load(Ordering::Relaxed),
        "screen_bytes": c.screen.stats.bytes.load(Ordering::Relaxed),
        "screen_width": c.screen.stats.width.load(Ordering::Relaxed),
        "screen_height": c.screen.stats.height.load(Ordering::Relaxed),
    })
}

// ---------------------------------------------------------------- Sharing

#[tauri::command]
fn transfer_state(state: tauri::State<AppState>) -> serde_json::Value {
    let core = &state.core;
    let mut v = core.transfer.snapshot();
    v["receive_dir"] = serde_json::Value::String(transfer::receive_dir(core).to_string_lossy().to_string());
    v
}

#[tauri::command]
fn send_text(state: tauri::State<AppState>, text: String) -> Result<(), String> {
    state.core.transfer.send_text(&state.core, &text)
}

#[tauri::command]
fn send_paths(state: tauri::State<AppState>, paths: Vec<String>) -> Result<String, String> {
    state.core.transfer.send_paths(&state.core, paths.into_iter().map(std::path::PathBuf::from).collect())
}

/// Opens a file or folder picker, then sends what was picked. `kind`: "files" or "folder".
#[tauri::command]
async fn pick_and_send(app: tauri::AppHandle, state: tauri::State<'_, AppState>, kind: String) -> Result<Option<String>, String> {
    use tauri_plugin_dialog::DialogExt;
    let picked: Vec<std::path::PathBuf> = tauri::async_runtime::spawn_blocking(move || {
        let d = app.dialog().file();
        let list = if kind == "folder" {
            d.blocking_pick_folder().map(|p| vec![p]).unwrap_or_default()
        } else {
            d.blocking_pick_files().unwrap_or_default()
        };
        list.into_iter().filter_map(|p| p.into_path().ok()).collect()
    })
    .await
    .map_err(|e| e.to_string())?;
    if picked.is_empty() {
        return Ok(None);
    }
    state.core.transfer.send_paths(&state.core, picked).map(Some)
}

#[tauri::command]
fn cancel_transfer(state: tauri::State<AppState>, id: String) {
    state.core.transfer.cancel(&state.core, &id);
}

#[tauri::command]
fn clear_transfers(state: tauri::State<AppState>) {
    state.core.transfer.clear_history();
}

/// Show a received file in the file manager, or open the receive folder.
#[tauri::command]
fn open_received(state: tauri::State<AppState>, path: Option<String>) -> Result<(), String> {
    match path {
        Some(p) if std::path::Path::new(&p).exists() => {
            tauri_plugin_opener::reveal_item_in_dir(&p).map_err(|e| e.to_string())
        }
        _ => {
            let dir = transfer::receive_dir(&state.core);
            std::fs::create_dir_all(&dir).map_err(|e| e.to_string())?;
            tauri_plugin_opener::open_path(dir, None::<&str>).map_err(|e| e.to_string())
        }
    }
}

#[tauri::command]
async fn choose_receive_dir(app: tauri::AppHandle, state: tauri::State<'_, AppState>) -> Result<String, String> {
    use tauri_plugin_dialog::DialogExt;
    let picked = tauri::async_runtime::spawn_blocking(move || app.dialog().file().blocking_pick_folder())
        .await
        .map_err(|e| e.to_string())?;
    if let Some(p) = picked.and_then(|p| p.into_path().ok()) {
        let mut s = state.core.settings.lock();
        s.receive_dir = p.to_string_lossy().to_string();
        s.save();
    }
    Ok(transfer::receive_dir(&state.core).to_string_lossy().to_string())
}

/// Open a link the phone shared (http/https only).
#[tauri::command]
fn open_link(url: String) -> Result<(), String> {
    let u = url.trim();
    let lower = u.to_ascii_lowercase();
    if !(lower.starts_with("http://") || lower.starts_with("https://")) {
        return Err("not a web link".into());
    }
    tauri_plugin_opener::open_url(u, None::<&str>).map_err(|e| e.to_string())
}

/// Start the server, video pipeline and mDNS. Shared by the GUI and `--headless`.
pub fn start_core(
    events: Box<dyn Fn(Event) + Send + Sync>,
    on_preview: video::PreviewFn,
    on_screen_preview: video::PreviewFn,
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
        screen: AtomicBool::new(false),
    });
    let (video_tx, video_rx) = video::channel();
    let screen = Arc::new(VideoShared {
        stats: VideoStats::default(),
        transform: Mutex::new(Transform { rotation: 0, mirror: false, flip: false }),
        vcam_enabled: AtomicBool::new(false),
        preview_enabled: AtomicBool::new(settings.preview_enabled),
        want_keyframe: AtomicBool::new(false),
        vcam_device: Mutex::new(None),
        vcam_error: Mutex::new(None),
        vcam_size: Mutex::new((1280, 720)),
        phone_rotation: Default::default(),
        auto_rotate: AtomicBool::new(false),
        screen: AtomicBool::new(true),
    });
    let (screen_tx, screen_rx) = video::channel();
    let screen_on_vcam = Arc::new(AtomicBool::new(settings.screen_on_vcam));
    let mjpeg = Arc::new(obs::Hub::default());
    let obs_port = obs::serve(mjpeg.clone());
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
        screen_tx,
        screen: screen.clone(),
        obs_port,
        screen_on_vcam: screen_on_vcam.clone(),
        kick: AtomicBool::new(false),
        latency_us: Default::default(),
        audio_bytes: Default::default(),
        events,
        media_busy: AtomicBool::new(false),
        transfer: Default::default(),
    });
    let core_for_size = core.clone();
    let cam_slot = video::spawn(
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
        video::Role::Camera,
    );
    video::spawn(
        screen,
        screen_rx,
        on_screen_preview,
        Box::new(|_, _| {}),
        video::Role::Screen { cam_slot, mjpeg, settings_vcam: screen_on_vcam },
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
            Event::Transfer(v) => println!("TRANSFER {v}"),
        }),
        Box::new(move |_| {
            f2.fetch_add(1, Ordering::Relaxed);
        }),
        Box::new(|_| {}),
        Box::new(|w, h| println!("VCAM {w}x{h}")),
    )
    .expect("start");
    let ips = net::local_ips();
    println!("PORT {}", core.port.lock());
    println!("PIN {}", core.pin.lock());
    println!("QR {}", net::qr_payload(&ips, *core.port.lock(), &core.pin.lock(), &core.settings.lock().pc_name));
    // stdin: "text <message>" or "send <path>" to share with the phone
    {
        let core = core.clone();
        std::thread::spawn(move || {
            let mut line = String::new();
            while std::io::stdin().read_line(&mut line).map(|n| n > 0).unwrap_or(false) {
                let l = line.trim().to_string();
                line.clear();
                let r = if let Some(t) = l.strip_prefix("text ") {
                    core.transfer.send_text(&core, t).map(|_| String::new())
                } else if let Some(p) = l.strip_prefix("send ") {
                    core.transfer.send_paths(&core, vec![std::path::PathBuf::from(p)])
                } else {
                    continue;
                };
                println!("CMD {l} -> {r:?}");
            }
        });
    }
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
static TRAY_OK: AtomicBool = AtomicBool::new(false);

fn show_main(app: &tauri::AppHandle) {
    if let Some(w) = app.get_webview_window("main") {
        let _ = w.unminimize();
        let _ = w.show();
        let _ = w.set_focus();
    }
}

/// Tray icon: click (or "Open LinkLens") shows the window, "Quit" exits for real.
fn setup_tray(app: &tauri::App, bn: bool) -> tauri::Result<()> {
    use tauri::menu::{Menu, MenuItem, PredefinedMenuItem};
    use tauri::tray::{MouseButton, MouseButtonState, TrayIconBuilder, TrayIconEvent};
    let open = MenuItem::with_id(app, "open", if bn { "LinkLens খুলুন" } else { "Open LinkLens" }, true, None::<&str>)?;
    let quit = MenuItem::with_id(app, "quit", if bn { "বন্ধ করুন (Quit)" } else { "Quit LinkLens" }, true, None::<&str>)?;
    let sep = PredefinedMenuItem::separator(app)?;
    let menu = Menu::with_items(app, &[&open, &sep, &quit])?;
    let mut b = TrayIconBuilder::with_id("main")
        .tooltip("LinkLens")
        .menu(&menu)
        .show_menu_on_left_click(false)
        .on_menu_event(|app, ev| match ev.id().as_ref() {
            "open" => show_main(app),
            "quit" => app.exit(0),
            _ => {}
        })
        .on_tray_icon_event(|tray, ev| {
            if let TrayIconEvent::Click { button: MouseButton::Left, button_state: MouseButtonState::Up, .. } = ev {
                show_main(tray.app_handle());
            }
        });
    if let Some(icon) = app.default_window_icon() {
        b = b.icon(icon.clone());
    }
    b.build(app)?;
    Ok(())
}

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
        .plugin(tauri_plugin_dialog::init())
        .setup(|app| {
            let handle = app.handle().clone();
            let h2 = handle.clone();
            let events = Box::new(move |e: Event| {
                let _ = match e {
                    Event::Session(s) => h2.emit("session", s),
                    Event::PhoneStatus(v) => h2.emit("phone_status", v),
                    Event::Toast(t) => h2.emit("toast", t),
                    Event::SettingsChanged => h2.emit("settings_changed", ()),
                    Event::Transfer(v) => h2.emit("transfer", v),
                };
            });
            let h3 = handle.clone();
            let h4 = handle.clone();
            let h5 = handle.clone();
            let (core, adv) = start_core(
                events,
                Box::new(move |jpg| {
                    let _ = h3.emit("preview", jpg);
                }),
                Box::new(move |jpg| {
                    let _ = h5.emit("screen_preview", jpg);
                }),
                Box::new(move |w: u32, h: u32| {
                    let _ = h4.emit("vcam_changed", (w, h));
                }),
            )?;
            let bn = core.settings.lock().language == "bn";
            app.manage(AppState { core, _adv: Mutex::new(adv) });
            // Without a tray (e.g. a Linux desktop with no tray support) closing quits as before.
            match setup_tray(app, bn) {
                Ok(()) => TRAY_OK.store(true, Ordering::Relaxed),
                Err(e) => log::warn!("no system tray: {e}"),
            }
            Ok(())
        })
        .on_window_event(|window, event| {
            if window.label() == "screen" {
                if let tauri::WindowEvent::Destroyed = event {
                    video::SCREEN_WINDOW.store(false, Ordering::Relaxed);
                }
                return;
            }
            // Closing the main window keeps LinkLens running in the tray (Quit is in the tray menu).
            if let tauri::WindowEvent::CloseRequested { api, .. } = event {
                let keep = TRAY_OK.load(Ordering::Relaxed) && window.app_handle().try_state::<AppState>().map(|s| s.core.settings.lock().close_to_tray).unwrap_or(false);
                if keep {
                    api.prevent_close();
                    let _ = window.hide();
                }
            }
        })
        .invoke_handler(tauri::generate_handler![
            get_state,
            regenerate_pin,
            update_settings,
            forget_device,
            send_control,
            disconnect,
            setup_vcam,
            get_stats,
            transfer_state,
            send_text,
            send_paths,
            pick_and_send,
            cancel_transfer,
            clear_transfers,
            open_received,
            choose_receive_dir,
            open_link,
            open_screen_window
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
