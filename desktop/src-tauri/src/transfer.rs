//! File, folder and text/link sharing between the phone and the PC.
//!
//! Runs on its own TCP connection (HELLO with `"purpose":"transfer"`) so large files never
//! slow down the video stream. Both sides can send at the same time: one writer thread per
//! link, the reader thread handles incoming packets and a sender thread works through the
//! outgoing queue one batch at a time.

use crate::protocol::{self, ptype, Packet};
use crate::server::{Core, Event};
use crossbeam_channel::{Receiver, Sender};
use parking_lot::Mutex;
use serde::Serialize;
use serde_json::json;
use std::collections::{HashMap, VecDeque};
use std::fs::File;
use std::io::{BufReader, BufWriter, Read, Write};
use std::net::TcpStream;
use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicBool, AtomicU64, Ordering};
use std::sync::Arc;
use std::time::{Duration, Instant};

pub const CHUNK: usize = 1024 * 1024;
const HISTORY: usize = 60;

#[derive(Debug, Clone, Serialize)]
pub struct Item {
    /// Unique id of the batch ("out-3" or "in-<phone batch id>")
    pub id: String,
    /// "in" (phone → PC) or "out" (PC → phone)
    pub dir: String,
    /// What the user sees: file name, folder name or "N files"
    pub name: String,
    pub files: u64,
    pub files_done: u64,
    pub bytes: u64,
    pub bytes_done: u64,
    /// queued | active | done | failed | cancelled
    pub state: String,
    /// Received: where it was saved (file or top folder)
    pub path: Option<String>,
    pub error: Option<String>,
    pub at_ms: u64,
}

#[derive(Debug, Clone, Serialize)]
pub struct Message {
    pub dir: String,
    pub text: String,
    pub at_ms: u64,
}

struct OutFile {
    src: PathBuf,
    rel: String,
    size: u64,
}

struct OutBatch {
    id: String,
    files: Vec<OutFile>,
    cancel: Arc<AtomicBool>,
}

struct Link {
    tx: Sender<Packet>,
    sock: TcpStream,
    alive: Arc<AtomicBool>,
}

#[derive(Default)]
pub struct Hub {
    link: Mutex<Option<Link>>,
    link_gen: AtomicU64,
    items: Mutex<VecDeque<Item>>,
    messages: Mutex<VecDeque<Message>>,
    queue: Mutex<VecDeque<OutBatch>>,
    cancels: Mutex<HashMap<String, Arc<AtomicBool>>>,
    next_id: AtomicU64,
    wake: Mutex<Option<Sender<()>>>,
}

fn now_ms() -> u64 {
    protocol::now_us() / 1000
}

impl Hub {
    pub fn connected(&self) -> bool {
        self.link.lock().as_ref().map(|l| l.alive.load(Ordering::Relaxed)).unwrap_or(false)
    }

    pub fn snapshot(&self) -> serde_json::Value {
        json!({
            "connected": self.connected(),
            "items": self.items.lock().iter().cloned().collect::<Vec<_>>(),
            "messages": self.messages.lock().iter().cloned().collect::<Vec<_>>(),
        })
    }

    fn upsert(&self, core: &Core, item: Item) {
        {
            let mut items = self.items.lock();
            if let Some(i) = items.iter_mut().find(|i| i.id == item.id) {
                *i = item.clone();
            } else {
                items.push_front(item.clone());
                while items.len() > HISTORY {
                    items.pop_back();
                }
            }
        }
        core.emit(Event::Transfer(json!({"kind": "item", "item": item})));
    }

    fn update<F: FnOnce(&mut Item)>(&self, core: &Core, id: &str, f: F) {
        let snap = {
            let mut items = self.items.lock();
            let Some(i) = items.iter_mut().find(|i| i.id == id) else { return };
            f(i);
            i.clone()
        };
        core.emit(Event::Transfer(json!({"kind": "item", "item": snap})));
    }

    fn push_message(&self, core: &Core, dir: &str, text: String) {
        let m = Message { dir: dir.into(), text, at_ms: now_ms() };
        {
            let mut ms = self.messages.lock();
            ms.push_front(m.clone());
            while ms.len() > HISTORY {
                ms.pop_back();
            }
        }
        core.emit(Event::Transfer(json!({"kind": "message", "message": m})));
    }

    pub fn clear_history(&self) {
        self.items.lock().retain(|i| i.state == "active" || i.state == "queued");
        self.messages.lock().clear();
    }

    /// Close the current link (phone disconnected or session ended).
    pub fn drop_link(&self) {
        if let Some(l) = self.link.lock().take() {
            let _ = l.sock.shutdown(std::net::Shutdown::Both);
        }
    }

    pub fn send_text(&self, core: &Core, text: &str) -> Result<(), String> {
        let text = text.trim();
        if text.is_empty() {
            return Err("empty".into());
        }
        let tx = self.link.lock().as_ref().map(|l| l.tx.clone()).ok_or("not_connected")?;
        tx.send_timeout(Packet::json(ptype::CLIP_TEXT, &json!({"text": text})), Duration::from_secs(5))
            .map_err(|_| "send_failed".to_string())?;
        self.push_message(core, "out", text.to_string());
        Ok(())
    }

    /// Queue files and/or folders for sending to the phone.
    pub fn send_paths(&self, core: &Core, paths: Vec<PathBuf>) -> Result<String, String> {
        if !self.connected() {
            return Err("not_connected".into());
        }
        let mut files = Vec::new();
        for p in &paths {
            let Some(base) = p.file_name().map(|n| n.to_string_lossy().to_string()) else { continue };
            if p.is_dir() {
                collect_dir(p, &base, &mut files);
            } else if let Ok(md) = std::fs::metadata(p) {
                files.push(OutFile { src: p.clone(), rel: base, size: md.len() });
            }
        }
        if files.is_empty() {
            return Err("nothing_to_send".into());
        }
        let id = format!("out-{}-{}", now_ms(), self.next_id.fetch_add(1, Ordering::Relaxed));
        let name = batch_name(&paths, files.len());
        let bytes = files.iter().map(|f| f.size).sum();
        let cancel = Arc::new(AtomicBool::new(false));
        self.cancels.lock().insert(id.clone(), cancel.clone());
        self.upsert(
            core,
            Item {
                id: id.clone(),
                dir: "out".into(),
                name,
                files: files.len() as u64,
                files_done: 0,
                bytes,
                bytes_done: 0,
                state: "queued".into(),
                path: None,
                error: None,
                at_ms: now_ms(),
            },
        );
        self.queue.lock().push_back(OutBatch { id: id.clone(), files, cancel });
        if let Some(w) = self.wake.lock().as_ref() {
            let _ = w.try_send(());
        }
        Ok(id)
    }

    /// Cancel an outgoing or incoming batch.
    pub fn cancel(&self, core: &Core, id: &str) {
        if let Some(c) = self.cancels.lock().get(id) {
            c.store(true, Ordering::Relaxed);
        }
        if let Some(batch) = id.strip_prefix("in-") {
            if let Some(l) = self.link.lock().as_ref() {
                let _ = l.tx.try_send(Packet::json(ptype::FILE_CANCEL, &json!({"batch": batch})));
            }
        }
        // Queued batches never started: drop them right away.
        let was_queued = {
            let mut q = self.queue.lock();
            let before = q.len();
            q.retain(|b| b.id != id);
            before != q.len()
        };
        if was_queued || id.starts_with("in-") {
            self.update(core, id, |i| {
                if i.state == "queued" || i.state == "active" {
                    i.state = "cancelled".into();
                }
            });
        }
    }
}

fn collect_dir(dir: &Path, rel: &str, out: &mut Vec<OutFile>) {
    let Ok(rd) = std::fs::read_dir(dir) else { return };
    let mut entries: Vec<_> = rd.flatten().collect();
    entries.sort_by_key(|e| e.file_name());
    for e in entries {
        let name = e.file_name().to_string_lossy().to_string();
        let path = e.path();
        let Ok(ft) = e.file_type() else { continue };
        if ft.is_symlink() {
            continue; // avoid loops and surprises
        }
        let child = format!("{rel}/{name}");
        if ft.is_dir() {
            collect_dir(&path, &child, out);
        } else if ft.is_file() {
            let size = e.metadata().map(|m| m.len()).unwrap_or(0);
            out.push(OutFile { src: path, rel: child, size });
        }
    }
}

fn batch_name(paths: &[PathBuf], count: usize) -> String {
    if paths.len() == 1 {
        if let Some(n) = paths[0].file_name() {
            return n.to_string_lossy().to_string();
        }
    }
    format!("{count} files")
}

/// Where received files go.
pub fn receive_dir(core: &Core) -> PathBuf {
    let custom = core.settings.lock().receive_dir.clone();
    if !custom.trim().is_empty() {
        return PathBuf::from(custom);
    }
    dirs::download_dir()
        .or_else(|| dirs::home_dir().map(|h| h.join("Downloads")))
        .unwrap_or_else(std::env::temp_dir)
        .join("LinkLens")
}

/// Make one path component safe on Windows and Linux.
fn clean_component(s: &str) -> String {
    let mut out: String = s
        .chars()
        .map(|c| if c.is_control() || r#"<>:"/\|?*"#.contains(c) { '_' } else { c })
        .collect();
    while out.ends_with('.') || out.ends_with(' ') {
        out.pop();
    }
    let upper = out.to_ascii_uppercase();
    let stem = upper.split('.').next().unwrap_or("");
    const RESERVED: [&str; 22] = [
        "CON", "PRN", "AUX", "NUL", "COM1", "COM2", "COM3", "COM4", "COM5", "COM6", "COM7", "COM8", "COM9", "LPT1",
        "LPT2", "LPT3", "LPT4", "LPT5", "LPT6", "LPT7", "LPT8", "LPT9",
    ];
    if RESERVED.contains(&stem) {
        out.insert(0, '_');
    }
    if out.is_empty() {
        out.push('_');
    }
    out
}

/// Split a relative path from the phone into safe components (no "..", no absolute paths).
pub fn safe_components(rel: &str) -> Vec<String> {
    rel.split(['/', '\\'])
        .filter(|c| !c.is_empty() && *c != "." && *c != "..")
        .map(clean_component)
        .collect()
}

/// "name.ext" → "name (2).ext" until the path is free.
fn unique(path: PathBuf) -> PathBuf {
    if !path.exists() {
        return path;
    }
    let parent = path.parent().map(|p| p.to_path_buf()).unwrap_or_default();
    let name = path.file_name().map(|n| n.to_string_lossy().to_string()).unwrap_or_default();
    let (stem, ext) = match name.rfind('.') {
        Some(i) if i > 0 => (name[..i].to_string(), name[i..].to_string()),
        _ => (name.clone(), String::new()),
    };
    for n in 2..10_000 {
        let p = parent.join(format!("{stem} ({n}){ext}"));
        if !p.exists() {
            return p;
        }
    }
    parent.join(format!("{stem} ({}){ext}", now_ms()))
}

#[derive(Default)]
struct InBatch {
    /// Top-level name as sent → the (possibly renamed) name on disk
    roots: HashMap<String, String>,
    cancelled: bool,
}

struct InFile {
    id: String,
    batch: String,
    tmp: PathBuf,
    dest: PathBuf,
    out: BufWriter<File>,
    size: u64,
    written: u64,
}

/// Handle an authenticated transfer connection until it closes.
pub fn run_link(core: Arc<Core>, stream: TcpStream, mut reader: BufReader<TcpStream>, raw_writer: BufWriter<TcpStream>) -> anyhow::Result<()> {
    let hub = &core.transfer;
    hub.drop_link(); // one transfer link at a time; the newest wins
    let gen = hub.link_gen.fetch_add(1, Ordering::Relaxed) + 1;
    let (tx, rx) = crossbeam_channel::bounded::<Packet>(8);
    let alive = Arc::new(AtomicBool::new(true));
    {
        let alive = alive.clone();
        std::thread::Builder::new().name("xfer-writer".into()).spawn(move || {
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
    let (wake_tx, wake_rx) = crossbeam_channel::bounded::<()>(64);
    *hub.wake.lock() = Some(wake_tx.clone());
    *hub.link.lock() = Some(Link { tx: tx.clone(), sock: stream.try_clone()?, alive: alive.clone() });
    core.emit(Event::Transfer(json!({"kind": "link", "connected": true})));

    // Sender thread: works through queued batches.
    let sender = {
        let core = core.clone();
        let tx = tx.clone();
        let alive = alive.clone();
        std::thread::Builder::new().name("xfer-sender".into()).spawn(move || sender_loop(core, tx, wake_rx, alive))?
    };
    let _ = wake_tx.try_send(()); // start anything queued while disconnected

    // Keepalive so dead Wi-Fi links are noticed.
    {
        let tx = tx.clone();
        let alive = alive.clone();
        std::thread::Builder::new().name("xfer-ping".into()).spawn(move || {
            while alive.load(Ordering::Relaxed) {
                std::thread::sleep(Duration::from_secs(3));
                if tx.send_timeout(Packet::new(ptype::PING, protocol::now_us().to_be_bytes().to_vec()), Duration::from_secs(1)).is_err() {
                    // Queue full of chunks is fine; only a disconnected channel ends us.
                    if !alive.load(Ordering::Relaxed) {
                        break;
                    }
                }
            }
        })?;
    }

    stream.set_read_timeout(Some(Duration::from_secs(30)))?;
    let result = read_loop(&core, &mut reader, &tx);

    alive.store(false, Ordering::Relaxed);
    {
        let mut l = hub.link.lock();
        if hub.link_gen.load(Ordering::Relaxed) == gen {
            *l = None;
            *hub.wake.lock() = None;
        }
    }
    let _ = stream.shutdown(std::net::Shutdown::Both);
    drop(tx);
    let _ = wake_tx.try_send(());
    let _ = sender.join();
    // Anything still marked active failed with the link.
    let ids: Vec<String> = hub.items.lock().iter().filter(|i| i.state == "active").map(|i| i.id.clone()).collect();
    for id in ids {
        hub.update(&core, &id, |i| {
            i.state = "failed".into();
            i.error = Some("disconnected".into());
        });
    }
    if hub.link_gen.load(Ordering::Relaxed) == gen {
        core.emit(Event::Transfer(json!({"kind": "link", "connected": false})));
    }
    result
}

fn read_loop(core: &Arc<Core>, reader: &mut BufReader<TcpStream>, tx: &Sender<Packet>) -> anyhow::Result<()> {
    let hub = &core.transfer;
    let mut batches: HashMap<String, InBatch> = HashMap::new();
    let mut cur: Option<InFile> = None;
    let mut last_emit = Instant::now();

    let fail_current = |cur: &mut Option<InFile>| {
        if let Some(f) = cur.take() {
            drop(f.out);
            let _ = std::fs::remove_file(&f.tmp);
        }
    };

    let result = loop {
        let pkt = match protocol::read_packet(reader) {
            Ok(p) => p,
            Err(e) => break Err(anyhow::Error::from(e)),
        };
        match pkt.ptype {
            ptype::CLIP_TEXT => {
                let v: serde_json::Value = serde_json::from_slice(&pkt.payload).unwrap_or_default();
                if let Some(t) = v.get("text").and_then(|t| t.as_str()) {
                    hub.push_message(core, "in", t.to_string());
                }
            }
            ptype::FILE_BEGIN => {
                fail_current(&mut cur);
                let v: serde_json::Value = serde_json::from_slice(&pkt.payload).unwrap_or_default();
                let id = v["id"].as_str().unwrap_or("").to_string();
                let batch = v["batch"].as_str().unwrap_or(&id).to_string();
                let size = v["size"].as_u64().unwrap_or(0);
                let item_id = format!("in-{batch}");
                let b = batches.entry(batch.clone()).or_default();
                if b.cancelled {
                    continue;
                }
                if !hub.items.lock().iter().any(|i| i.id == item_id) {
                    let cancel = Arc::new(AtomicBool::new(false));
                    hub.cancels.lock().insert(item_id.clone(), cancel);
                    hub.upsert(
                        core,
                        Item {
                            id: item_id.clone(),
                            dir: "in".into(),
                            name: v["batch_name"].as_str().unwrap_or("").to_string(),
                            files: v["batch_files"].as_u64().unwrap_or(1),
                            files_done: 0,
                            bytes: v["batch_bytes"].as_u64().unwrap_or(size),
                            bytes_done: 0,
                            state: "active".into(),
                            path: None,
                            error: None,
                            at_ms: now_ms(),
                        },
                    );
                }
                let mut comps = safe_components(v["path"].as_str().unwrap_or(""));
                if comps.is_empty() {
                    comps.push(format!("file-{}", now_ms()));
                }
                let base = receive_dir(core);
                // The first component (file or top folder) is renamed once per batch if taken.
                let top = comps[0].clone();
                let disk_top = match b.roots.get(&top) {
                    Some(t) => t.clone(),
                    None => {
                        let free = unique(base.join(&top));
                        let t = free.file_name().map(|n| n.to_string_lossy().to_string()).unwrap_or(top.clone());
                        b.roots.insert(top.clone(), t.clone());
                        t
                    }
                };
                let mut dest = base.join(&disk_top);
                for c in &comps[1..] {
                    dest.push(c);
                }
                if comps.len() > 1 {
                    dest = unique(dest);
                }
                let top_path = base.join(&disk_top);
                let opened = (|| -> std::io::Result<(PathBuf, File)> {
                    if let Some(parent) = dest.parent() {
                        std::fs::create_dir_all(parent)?;
                    }
                    let tmp = dest.with_file_name(format!(
                        "{}.linklens-part",
                        dest.file_name().map(|n| n.to_string_lossy().to_string()).unwrap_or_default()
                    ));
                    let f = File::create(&tmp)?;
                    Ok((tmp, f))
                })();
                match opened {
                    Ok((tmp, f)) => {
                        hub.update(core, &item_id, |i| {
                            i.state = "active".into();
                            if i.name.is_empty() {
                                i.name = disk_top.clone();
                            }
                            i.path = Some(top_path.to_string_lossy().to_string());
                        });
                        cur = Some(InFile {
                            id,
                            batch,
                            tmp,
                            dest,
                            out: BufWriter::with_capacity(CHUNK, f),
                            size,
                            written: 0,
                        });
                    }
                    Err(e) => {
                        b.cancelled = true;
                        let _ = tx.send_timeout(Packet::json(ptype::FILE_CANCEL, &json!({"batch": batch, "reason": "write_failed"})), Duration::from_secs(2));
                        hub.update(core, &item_id, |i| {
                            i.state = "failed".into();
                            i.error = Some(e.to_string());
                        });
                    }
                }
            }
            ptype::FILE_CHUNK => {
                let Some(f) = cur.as_mut() else { continue };
                let item_id = format!("in-{}", f.batch);
                let cancelled = hub.cancels.lock().get(&item_id).map(|c| c.load(Ordering::Relaxed)).unwrap_or(false);
                if cancelled {
                    batches.entry(f.batch.clone()).or_default().cancelled = true;
                    fail_current(&mut cur);
                    continue;
                }
                if let Err(e) = f.out.write_all(&pkt.payload) {
                    let batch = f.batch.clone();
                    batches.entry(batch.clone()).or_default().cancelled = true;
                    fail_current(&mut cur);
                    let _ = tx.send_timeout(Packet::json(ptype::FILE_CANCEL, &json!({"batch": batch, "reason": "write_failed"})), Duration::from_secs(2));
                    hub.update(core, &item_id, |i| {
                        i.state = "failed".into();
                        i.error = Some(e.to_string());
                    });
                    continue;
                }
                f.written += pkt.payload.len() as u64;
                let n = pkt.payload.len() as u64;
                if last_emit.elapsed() > Duration::from_millis(150) {
                    last_emit = Instant::now();
                    hub.update(core, &item_id, |i| i.bytes_done += n);
                } else if let Some(i) = hub.items.lock().iter_mut().find(|i| i.id == item_id) {
                    i.bytes_done += n;
                }
            }
            ptype::FILE_END => {
                let Some(mut f) = cur.take() else { continue };
                let item_id = format!("in-{}", f.batch);
                let ok = f.out.flush().is_ok() && f.written == f.size;
                drop(f.out);
                if ok && std::fs::rename(&f.tmp, &f.dest).is_ok() {
                    let last = {
                        let mut items = hub.items.lock();
                        items
                            .iter_mut()
                            .find(|i| i.id == item_id)
                            .map(|i| {
                                i.files_done += 1;
                                i.files_done >= i.files
                            })
                            .unwrap_or(true)
                    };
                    hub.update(core, &item_id, |i| {
                        if last {
                            i.state = "done".into();
                            i.bytes_done = i.bytes;
                        }
                    });
                    if last {
                        batches.remove(&f.batch);
                        let name = hub.items.lock().iter().find(|i| i.id == item_id).map(|i| i.name.clone()).unwrap_or_default();
                        core.emit(Event::Toast(format!("Received {name}")));
                    }
                } else {
                    let _ = std::fs::remove_file(&f.tmp);
                    hub.update(core, &item_id, |i| {
                        i.state = "failed".into();
                        i.error = Some(format!("incomplete file {}", f.id));
                    });
                }
            }
            ptype::FILE_CANCEL => {
                let v: serde_json::Value = serde_json::from_slice(&pkt.payload).unwrap_or_default();
                let batch = v["batch"].as_str().unwrap_or("").to_string();
                // Phone stopped sending one of its batches…
                if cur.as_ref().map(|f| f.batch == batch).unwrap_or(false) {
                    fail_current(&mut cur);
                }
                let in_id = format!("in-{batch}");
                hub.update(core, &in_id, |i| {
                    if i.state == "active" {
                        i.state = "cancelled".into();
                    }
                });
                // …or asked us to stop one of ours.
                if let Some(c) = hub.cancels.lock().get(&batch) {
                    c.store(true, Ordering::Relaxed);
                }
            }
            ptype::PING => {
                let _ = tx.try_send(Packet::new(ptype::PONG, pkt.payload));
            }
            ptype::BYE => break Ok(()),
            _ => {}
        }
    };
    fail_current(&mut cur);
    result
}

fn sender_loop(core: Arc<Core>, tx: Sender<Packet>, wake: Receiver<()>, alive: Arc<AtomicBool>) {
    let hub = &core.transfer;
    loop {
        if !alive.load(Ordering::Relaxed) {
            return;
        }
        let next = hub.queue.lock().pop_front();
        let Some(batch) = next else {
            match wake.recv_timeout(Duration::from_secs(1)) {
                Ok(()) | Err(crossbeam_channel::RecvTimeoutError::Timeout) => continue,
                Err(_) => return,
            }
        };
        if !send_batch(&core, &tx, &batch, &alive) && !alive.load(Ordering::Relaxed) {
            // Link died mid-batch; the item is marked failed by run_link.
            return;
        }
    }
}

/// Returns false when the batch did not complete.
fn send_batch(core: &Arc<Core>, tx: &Sender<Packet>, batch: &OutBatch, alive: &AtomicBool) -> bool {
    let hub = &core.transfer;
    let total_bytes: u64 = batch.files.iter().map(|f| f.size).sum();
    let name = hub.items.lock().iter().find(|i| i.id == batch.id).map(|i| i.name.clone()).unwrap_or_default();
    hub.update(core, &batch.id, |i| i.state = "active".into());
    let send = |mut p: Packet| -> bool {
        loop {
            if !alive.load(Ordering::Relaxed) {
                return false;
            }
            match tx.send_timeout(p, Duration::from_millis(500)) {
                Ok(()) => return true,
                Err(crossbeam_channel::SendTimeoutError::Timeout(back)) => p = back,
                Err(_) => return false,
            }
        }
    };
    let mut done_bytes = 0u64;
    let mut last_emit = Instant::now();
    for (n, f) in batch.files.iter().enumerate() {
        let file_id = format!("{}-{n}", batch.id);
        let mut src = match File::open(&f.src) {
            Ok(s) => s,
            Err(e) => {
                hub.update(core, &batch.id, |i| {
                    i.state = "failed".into();
                    i.error = Some(format!("{}: {e}", f.rel));
                });
                let _ = send(Packet::json(ptype::FILE_CANCEL, &json!({"batch": batch.id})));
                return false;
            }
        };
        let begin = json!({
            "id": file_id,
            "batch": batch.id,
            "path": f.rel,
            "size": f.size,
            "batch_name": name,
            "batch_files": batch.files.len(),
            "batch_bytes": total_bytes,
        });
        if !send(Packet::json(ptype::FILE_BEGIN, &begin)) {
            return false;
        }
        let mut sent = 0u64;
        let mut buf = vec![0u8; CHUNK];
        loop {
            if batch.cancel.load(Ordering::Relaxed) {
                let _ = send(Packet::json(ptype::FILE_CANCEL, &json!({"batch": batch.id})));
                hub.update(core, &batch.id, |i| i.state = "cancelled".into());
                return false;
            }
            let want = ((f.size - sent) as usize).min(CHUNK);
            if want == 0 {
                break;
            }
            let r = match src.read(&mut buf[..want]) {
                Ok(0) => break, // file shrank while sending
                Ok(r) => r,
                Err(e) => {
                    let _ = send(Packet::json(ptype::FILE_CANCEL, &json!({"batch": batch.id})));
                    hub.update(core, &batch.id, |i| {
                        i.state = "failed".into();
                        i.error = Some(e.to_string());
                    });
                    return false;
                }
            };
            if !send(Packet::new(ptype::FILE_CHUNK, buf[..r].to_vec())) {
                return false;
            }
            sent += r as u64;
            done_bytes += r as u64;
            if last_emit.elapsed() > Duration::from_millis(150) {
                last_emit = Instant::now();
                let d = done_bytes;
                hub.update(core, &batch.id, |i| {
                    i.bytes_done = d;
                    i.files_done = n as u64;
                });
            }
        }
        if sent != f.size {
            // The file changed size on disk; tell the phone so it drops the partial file.
            let _ = send(Packet::json(ptype::FILE_CANCEL, &json!({"batch": batch.id})));
            hub.update(core, &batch.id, |i| {
                i.state = "failed".into();
                i.error = Some(format!("{} changed while sending", f.rel));
            });
            return false;
        }
        if !send(Packet::json(ptype::FILE_END, &json!({"id": file_id}))) {
            return false;
        }
    }
    hub.update(core, &batch.id, |i| {
        i.state = "done".into();
        i.bytes_done = i.bytes;
        i.files_done = i.files;
    });
    hub.cancels.lock().remove(&batch.id);
    true
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn components_are_safe() {
        assert_eq!(safe_components("../../etc/passwd"), vec!["etc", "passwd"]);
        assert_eq!(safe_components("/abs/a.txt"), vec!["abs", "a.txt"]);
        assert_eq!(safe_components("Photos\\x:y.jpg"), vec!["Photos", "x_y.jpg"]);
        assert_eq!(safe_components("con.txt"), vec!["_con.txt"]);
        assert_eq!(safe_components("a/./b. "), vec!["a", "b"]);
    }
}
