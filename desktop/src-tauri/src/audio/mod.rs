//! Virtual microphone (phone mic -> PC) and speaker (PC audio -> phone).

#[cfg(target_os = "linux")]
mod linux;
#[cfg(windows)]
mod windows;

pub const SPEAKER_RATE: u32 = 48000;
/// 10 ms of 48 kHz stereo s16le
pub const SPEAKER_CHUNK_BYTES: usize = 480 * 2 * 2;

#[derive(Debug, Clone, serde::Serialize, Default)]
pub struct AudioStatus {
    pub mic_ready: bool,
    pub mic_detail: String,
    /// "none" | "win_vbcable" | "linux_pulse"
    pub mic_fix: String,
    pub speaker_ready: bool,
    pub speaker_detail: String,
}

/// Receives phone microphone PCM (s16le) and plays it into the virtual mic.
pub trait MicSink: Send {
    fn write(&mut self, pcm: &[u8]);
    fn device(&self) -> String;
}

/// Captures PC audio and calls back with 10 ms s16le stereo chunks. Stops on drop.
pub trait SpeakerSource: Send {
    fn device(&self) -> String;
}

pub type SpeakerCallback = Box<dyn FnMut(Vec<u8>) + Send>;

#[cfg(target_os = "linux")]
pub use linux::{cleanup, open_mic, open_speaker, status};
#[cfg(windows)]
pub use windows::{cleanup, open_mic, open_speaker, status};

#[cfg(not(any(target_os = "linux", windows)))]
mod unsupported {
    use super::*;
    pub fn status() -> AudioStatus {
        AudioStatus::default()
    }
    pub fn open_mic(_rate: u32, _ch: u16) -> anyhow::Result<Box<dyn MicSink>> {
        anyhow::bail!("unsupported")
    }
    pub fn open_speaker(_mirror: bool, _cb: SpeakerCallback) -> anyhow::Result<Box<dyn SpeakerSource>> {
        anyhow::bail!("unsupported")
    }
    pub fn cleanup() {}
}
#[cfg(not(any(target_os = "linux", windows)))]
pub use unsupported::*;

/// Linear resampler + channel mixer for interleaved i16 audio.
#[allow(dead_code)]
pub struct Resampler {
    in_rate: u32,
    out_rate: u32,
    in_ch: usize,
    out_ch: usize,
    pos: f64,
    last: Vec<f32>,
}

#[allow(dead_code)]
impl Resampler {
    pub fn new(in_rate: u32, in_ch: u16, out_rate: u32, out_ch: u16) -> Self {
        Self {
            in_rate,
            out_rate,
            in_ch: in_ch.max(1) as usize,
            out_ch: out_ch.max(1) as usize,
            pos: 0.0,
            last: vec![0.0; out_ch.max(1) as usize],
        }
    }

    /// Input: interleaved f32 frames with `in_ch` channels. Output appended to `out`.
    pub fn process(&mut self, input: &[f32], out: &mut Vec<f32>) {
        let frames = input.len() / self.in_ch;
        if frames == 0 {
            return;
        }
        // channel map each input frame to out_ch
        let map = |i: usize, c: usize| -> f32 {
            if i == usize::MAX {
                return 0.0;
            }
            let base = i * self.in_ch;
            if self.in_ch == self.out_ch {
                input[base + c]
            } else if self.in_ch == 1 {
                input[base]
            } else if self.out_ch == 1 {
                (0..self.in_ch).map(|k| input[base + k]).sum::<f32>() / self.in_ch as f32
            } else {
                input[base + c.min(self.in_ch - 1)]
            }
        };
        if self.in_rate == self.out_rate {
            for i in 0..frames {
                for c in 0..self.out_ch {
                    out.push(map(i, c));
                }
            }
            return;
        }
        let step = self.in_rate as f64 / self.out_rate as f64;
        // pos is relative to the previous chunk's last frame (index -1 == self.last)
        while self.pos < frames as f64 - 1.0 + 1.0 {
            let idx = self.pos.floor();
            let frac = (self.pos - idx) as f32;
            let i0 = idx as isize - 1;
            let i1 = idx as isize;
            if i1 as usize >= frames {
                break;
            }
            for c in 0..self.out_ch {
                let a = if i0 < 0 { self.last[c] } else { map(i0 as usize, c) };
                let b = map(i1 as usize, c);
                out.push(a + (b - a) * frac);
            }
            self.pos += step;
        }
        self.pos -= frames as f64;
        for c in 0..self.out_ch {
            self.last[c] = map(frames - 1, c);
        }
    }
}

#[allow(dead_code)]
pub fn s16le_to_f32(b: &[u8]) -> Vec<f32> {
    b.chunks_exact(2).map(|s| i16::from_le_bytes([s[0], s[1]]) as f32 / 32768.0).collect()
}

#[allow(dead_code)]
pub fn f32_to_s16le(s: &[f32], out: &mut Vec<u8>) {
    for v in s {
        let i = (v.clamp(-1.0, 1.0) * 32767.0) as i16;
        out.extend_from_slice(&i.to_le_bytes());
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn resample_lengths() {
        let mut r = Resampler::new(48000, 1, 44100, 2);
        let input = vec![0.5f32; 480];
        let mut out = Vec::new();
        for _ in 0..100 {
            r.process(&input, &mut out);
        }
        let frames = out.len() / 2;
        // 1 second of audio -> ~44100 frames
        assert!((frames as i64 - 44100).abs() < 10, "{frames}");
    }
}
