//! LinkLens wire protocol. See docs/PROTOCOL.md.

use std::io::{self, Read, Write};

pub const PROTO_VERSION: u32 = 1;
pub const DEFAULT_PORT: u16 = 47321;
pub const SERVICE_TYPE: &str = "_linklens._tcp.local.";
pub const HEADER_LEN: usize = 14;
pub const MAX_PAYLOAD: usize = 16 * 1024 * 1024;

pub mod ptype {
    pub const HELLO: u8 = 0x01;
    pub const WELCOME: u8 = 0x02;
    pub const CONFIG: u8 = 0x03;
    pub const VIDEO_CONFIG: u8 = 0x10;
    pub const VIDEO_FRAME: u8 = 0x11;
    /// Phone screen as its own stream (sent next to the camera's VIDEO_*)
    pub const SCREEN_CONFIG: u8 = 0x12;
    pub const SCREEN_FRAME: u8 = 0x13;
    pub const MIC_AUDIO: u8 = 0x20;
    pub const SPEAKER_AUDIO: u8 = 0x21;
    pub const CONTROL: u8 = 0x30;
    pub const STATUS: u8 = 0x31;
    pub const PING: u8 = 0x40;
    pub const PONG: u8 = 0x41;
    // Transfer connection (HELLO purpose "transfer")
    pub const CLIP_TEXT: u8 = 0x50;
    pub const FILE_BEGIN: u8 = 0x51;
    pub const FILE_CHUNK: u8 = 0x52;
    pub const FILE_END: u8 = 0x53;
    pub const FILE_CANCEL: u8 = 0x55;
    pub const BYE: u8 = 0x7F;
}

pub const FLAG_KEYFRAME: u8 = 0x01;

#[derive(Debug, Clone)]
pub struct Packet {
    pub ptype: u8,
    pub flags: u8,
    pub pts: u64,
    pub payload: Vec<u8>,
}

impl Packet {
    pub fn new(ptype: u8, payload: Vec<u8>) -> Self {
        Self { ptype, flags: 0, pts: now_us(), payload }
    }

    pub fn json<T: serde::Serialize>(ptype: u8, value: &T) -> Self {
        Self::new(ptype, serde_json::to_vec(value).unwrap_or_default())
    }
}

pub fn now_us() -> u64 {
    use std::time::{SystemTime, UNIX_EPOCH};
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.as_micros() as u64)
        .unwrap_or(0)
}

pub fn read_packet<R: Read>(r: &mut R) -> io::Result<Packet> {
    let mut hdr = [0u8; HEADER_LEN];
    r.read_exact(&mut hdr)?;
    let ptype = hdr[0];
    let flags = hdr[1];
    let len = u32::from_be_bytes([hdr[2], hdr[3], hdr[4], hdr[5]]) as usize;
    let pts = u64::from_be_bytes([hdr[6], hdr[7], hdr[8], hdr[9], hdr[10], hdr[11], hdr[12], hdr[13]]);
    if len > MAX_PAYLOAD {
        return Err(io::Error::new(io::ErrorKind::InvalidData, "packet too large"));
    }
    let mut payload = vec![0u8; len];
    r.read_exact(&mut payload)?;
    Ok(Packet { ptype, flags, pts, payload })
}

pub fn write_packet<W: Write>(w: &mut W, p: &Packet) -> io::Result<()> {
    let mut hdr = [0u8; HEADER_LEN];
    hdr[0] = p.ptype;
    hdr[1] = p.flags;
    hdr[2..6].copy_from_slice(&(p.payload.len() as u32).to_be_bytes());
    hdr[6..14].copy_from_slice(&p.pts.to_be_bytes());
    w.write_all(&hdr)?;
    w.write_all(&p.payload)?;
    w.flush()
}

#[derive(Debug, Clone, serde::Deserialize, serde::Serialize, Default)]
pub struct Hello {
    #[serde(default)]
    pub proto: u32,
    #[serde(default)]
    pub device_id: String,
    #[serde(default)]
    pub device_name: String,
    #[serde(default)]
    pub model: String,
    #[serde(default)]
    pub app_version: String,
    #[serde(default)]
    pub pin: String,
    /// "" (media session) or "transfer" (file / text sharing connection)
    #[serde(default)]
    pub purpose: String,
}

#[derive(Debug, Clone, serde::Deserialize, serde::Serialize, Default)]
pub struct VideoCfg {
    #[serde(default)]
    pub enabled: bool,
    #[serde(default)]
    pub width: u32,
    #[serde(default)]
    pub height: u32,
    #[serde(default)]
    pub fps: u32,
    #[serde(default)]
    pub codec: String,
    #[serde(default)]
    pub facing: String,
    /// Clockwise rotation the phone suggests so the picture is upright.
    #[serde(default)]
    pub rotation: u32,
}

#[derive(Debug, Clone, serde::Deserialize, serde::Serialize)]
pub struct AudioCfg {
    #[serde(default)]
    pub enabled: bool,
    #[serde(default = "default_rate")]
    pub rate: u32,
    #[serde(default = "default_one")]
    pub channels: u16,
}

impl Default for AudioCfg {
    fn default() -> Self {
        Self { enabled: false, rate: 48000, channels: 1 }
    }
}

fn default_rate() -> u32 {
    48000
}
fn default_one() -> u16 {
    1
}

#[derive(Debug, Clone, serde::Deserialize, serde::Serialize, Default)]
pub struct StreamConfig {
    #[serde(default)]
    pub video: VideoCfg,
    /// Separate phone-screen stream (SCREEN_* packets)
    #[serde(default)]
    pub screen: VideoCfg,
    #[serde(default)]
    pub mic: AudioCfg,
    #[serde(default)]
    pub speaker: AudioCfg,
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn roundtrip() {
        let p = Packet { ptype: ptype::VIDEO_FRAME, flags: FLAG_KEYFRAME, pts: 42, payload: vec![1, 2, 3] };
        let mut buf = Vec::new();
        write_packet(&mut buf, &p).unwrap();
        assert_eq!(buf.len(), HEADER_LEN + 3);
        let q = read_packet(&mut &buf[..]).unwrap();
        assert_eq!(q.ptype, p.ptype);
        assert_eq!(q.flags, p.flags);
        assert_eq!(q.pts, 42);
        assert_eq!(q.payload, vec![1, 2, 3]);
    }
}
