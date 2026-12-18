//! Local web page with only the phone screen, for OBS (Browser Source) and the screen window.
//!
//! http://127.0.0.1:<port>/screen      page that fills the source with the phone screen
//! http://127.0.0.1:<port>/screen.mjpg MJPEG stream of the phone screen
//!
//! Listens on 127.0.0.1 only, so nothing is reachable from the network.

use parking_lot::{Condvar, Mutex};
use std::io::{BufRead, BufReader, Write};
use std::net::{TcpListener, TcpStream};
use std::sync::atomic::{AtomicU64, AtomicUsize, Ordering};
use std::sync::Arc;
use std::time::Duration;

pub const FIRST_PORT: u16 = 47330;

#[derive(Default)]
pub struct Hub {
    latest: Mutex<Option<Arc<Vec<u8>>>>,
    seq: AtomicU64,
    clients: AtomicUsize,
    cv: Condvar,
}

impl Hub {
    pub fn has_clients(&self) -> bool {
        self.clients.load(Ordering::Relaxed) > 0
    }

    pub fn publish(&self, jpg: Vec<u8>) {
        *self.latest.lock() = Some(Arc::new(jpg));
        self.seq.fetch_add(1, Ordering::Relaxed);
        self.cv.notify_all();
    }

    /// The phone stopped sharing its screen.
    pub fn clear(&self) {
        *self.latest.lock() = None;
        self.seq.fetch_add(1, Ordering::Relaxed);
        self.cv.notify_all();
    }

    fn wait_next(&self, after: u64) -> (u64, Option<Arc<Vec<u8>>>) {
        let mut g = self.latest.lock();
        if self.seq.load(Ordering::Relaxed) == after {
            self.cv.wait_for(&mut g, Duration::from_secs(2));
        }
        (self.seq.load(Ordering::Relaxed), g.clone())
    }
}

/// Starts the server on the first free port from [FIRST_PORT]. Returns the port.
pub fn serve(hub: Arc<Hub>) -> Option<u16> {
    let (listener, port) = (FIRST_PORT..FIRST_PORT + 10).find_map(|p| TcpListener::bind(("127.0.0.1", p)).ok().map(|l| (l, p)))?;
    std::thread::Builder::new()
        .name("obs-http".into())
        .spawn(move || {
            for s in listener.incoming().flatten() {
                let hub = hub.clone();
                let _ = std::thread::Builder::new().name("obs-client".into()).spawn(move || {
                    let _ = handle(s, &hub);
                });
            }
        })
        .ok()?;
    Some(port)
}

const PAGE: &str = r#"<!doctype html><html><head><meta charset="utf-8"><title>LinkLens - Phone screen</title>
<style>html,body{margin:0;height:100%;background:transparent;overflow:hidden}
img{width:100vw;height:100vh;object-fit:contain;display:block}</style></head>
<body><img src="/screen.mjpg" alt=""></body></html>"#;

fn handle(mut s: TcpStream, hub: &Hub) -> std::io::Result<()> {
    s.set_read_timeout(Some(Duration::from_secs(5)))?;
    let mut line = String::new();
    let mut r = BufReader::new(s.try_clone()?);
    r.read_line(&mut line)?;
    // Skip the headers
    loop {
        let mut h = String::new();
        if r.read_line(&mut h)? == 0 || h == "\r\n" || h == "\n" {
            break;
        }
    }
    let path = line.split_whitespace().nth(1).unwrap_or("/");
    let path = path.split('?').next().unwrap_or("/");
    match path {
        "/" | "/screen" => {
            write!(s, "HTTP/1.1 200 OK\r\nContent-Type: text/html; charset=utf-8\r\nCache-Control: no-store\r\nContent-Length: {}\r\nConnection: close\r\n\r\n{}", PAGE.len(), PAGE)?;
        }
        "/screen.mjpg" => {
            s.set_write_timeout(Some(Duration::from_secs(5)))?;
            let _ = s.set_nodelay(true);
            write!(s, "HTTP/1.1 200 OK\r\nContent-Type: multipart/x-mixed-replace; boundary=llframe\r\nCache-Control: no-store\r\nConnection: close\r\n\r\n")?;
            hub.clients.fetch_add(1, Ordering::Relaxed);
            let res = stream(&mut s, hub);
            hub.clients.fetch_sub(1, Ordering::Relaxed);
            res?;
        }
        _ => {
            write!(s, "HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n")?;
        }
    }
    Ok(())
}

fn stream(s: &mut TcpStream, hub: &Hub) -> std::io::Result<()> {
    let mut seen = u64::MAX;
    loop {
        let (seq, jpg) = hub.wait_next(seen);
        if seq == seen {
            continue; // timeout, nothing new
        }
        seen = seq;
        let Some(jpg) = jpg else { continue };
        write!(s, "--llframe\r\nContent-Type: image/jpeg\r\nContent-Length: {}\r\n\r\n", jpg.len())?;
        s.write_all(&jpg)?;
        s.write_all(b"\r\n")?;
        s.flush()?;
    }
}
