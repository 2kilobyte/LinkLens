//! Windows audio via WASAPI (cpal).
//! - Virtual mic: phone audio is played into "CABLE Input" (VB-Audio Virtual Cable, free),
//!   which apps then see as the recording device "CABLE Output".
//! - Speaker: WASAPI loopback capture of the default output device.

use super::{
    f32_to_s16le, s16le_to_f32, AudioStatus, MicSink, Resampler, SpeakerCallback, SpeakerSource,
    SPEAKER_CHUNK_BYTES, SPEAKER_RATE,
};
use anyhow::{anyhow, bail, Result};
use cpal::traits::{DeviceTrait, HostTrait, StreamTrait};
use cpal::{SampleFormat, StreamConfig};
use parking_lot::Mutex;
use std::collections::VecDeque;
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::Arc;

fn find_cable() -> Option<cpal::Device> {
    let host = cpal::default_host();
    host.output_devices().ok()?.find(|d| {
        d.name().map(|n| {
            let n = n.to_lowercase();
            n.contains("cable input") || n.contains("vb-audio virtual cable") || n.contains("linklens")
        }).unwrap_or(false)
    })
}

pub fn cleanup() {}

pub fn status() -> AudioStatus {
    let cable = find_cable();
    let spk = cpal::default_host().default_output_device();
    AudioStatus {
        mic_ready: cable.is_some(),
        mic_detail: match &cable {
            Some(d) => format!(
                "Playing into \"{}\". In apps choose the microphone \"CABLE Output\".",
                d.name().unwrap_or_default()
            ),
            None => "Install the free VB-CABLE driver to get a virtual microphone.".into(),
        },
        mic_fix: if cable.is_some() { "none".into() } else { "win_vbcable".into() },
        speaker_ready: spk.is_some(),
        speaker_detail: spk
            .and_then(|d| d.name().ok())
            .map(|n| format!("Capturing \"{n}\""))
            .unwrap_or_else(|| "No output device".into()),
    }
}

/// Runs a cpal stream on its own thread (cpal streams are not Send) until `stop` is set.
fn run_stream<F>(build: F) -> Result<Arc<AtomicBool>>
where
    F: FnOnce() -> Result<cpal::Stream> + Send + 'static,
{
    let stop = Arc::new(AtomicBool::new(false));
    let stop2 = stop.clone();
    let (tx, rx) = std::sync::mpsc::channel::<Result<()>>();
    std::thread::Builder::new().name("audio-stream".into()).spawn(move || {
        match build() {
            Ok(stream) => {
                if let Err(e) = stream.play() {
                    let _ = tx.send(Err(anyhow!("{e}")));
                    return;
                }
                let _ = tx.send(Ok(()));
                while !stop2.load(Ordering::Relaxed) {
                    std::thread::sleep(std::time::Duration::from_millis(50));
                }
                drop(stream);
            }
            Err(e) => {
                let _ = tx.send(Err(e));
            }
        }
    })?;
    rx.recv().map_err(|_| anyhow!("audio thread died"))??;
    Ok(stop)
}

pub struct CableMic {
    buf: Arc<Mutex<VecDeque<f32>>>,
    resampler: Resampler,
    out_ch: usize,
    out_rate: u32,
    stop: Arc<AtomicBool>,
    name: String,
    tmp: Vec<f32>,
}

pub fn open_mic(rate: u32, channels: u16) -> Result<Box<dyn MicSink>> {
    let dev = find_cable().ok_or_else(|| anyhow!("VB-CABLE is not installed"))?;
    let name = dev.name().unwrap_or_default();
    let sup = dev.default_output_config()?;
    let fmt = sup.sample_format();
    let cfg: StreamConfig = sup.into();
    let out_ch = cfg.channels as usize;
    let out_rate = cfg.sample_rate.0;
    let buf: Arc<Mutex<VecDeque<f32>>> = Arc::new(Mutex::new(VecDeque::with_capacity(out_rate as usize)));
    let b2 = buf.clone();
    let stop = run_stream(move || {
        let err = |e| log::warn!("mic stream: {e}");
        let s = match fmt {
            SampleFormat::F32 => dev.build_output_stream(
                &cfg,
                move |data: &mut [f32], _| {
                    let mut q = b2.lock();
                    for s in data.iter_mut() {
                        *s = q.pop_front().unwrap_or(0.0);
                    }
                },
                err,
                None,
            )?,
            SampleFormat::I16 => dev.build_output_stream(
                &cfg,
                move |data: &mut [i16], _| {
                    let mut q = b2.lock();
                    for s in data.iter_mut() {
                        *s = (q.pop_front().unwrap_or(0.0) * 32767.0) as i16;
                    }
                },
                err,
                None,
            )?,
            other => bail!("unsupported sample format {other:?}"),
        };
        Ok(s)
    })?;
    Ok(Box::new(CableMic {
        buf,
        resampler: Resampler::new(rate, channels, out_rate, out_ch as u16),
        out_ch,
        out_rate,
        stop,
        name,
        tmp: Vec::new(),
    }))
}

impl MicSink for CableMic {
    fn write(&mut self, pcm: &[u8]) {
        let input = s16le_to_f32(pcm);
        self.tmp.clear();
        self.resampler.process(&input, &mut self.tmp);
        let mut q = self.buf.lock();
        q.extend(self.tmp.iter().copied());
        // keep latency bounded (~80 ms)
        let max = (self.out_rate as usize / 1000) * 80 * self.out_ch;
        while q.len() > max {
            q.pop_front();
        }
    }
    fn device(&self) -> String {
        self.name.clone()
    }
}

impl Drop for CableMic {
    fn drop(&mut self) {
        self.stop.store(true, Ordering::Relaxed);
    }
}

pub struct LoopbackSpeaker {
    stop: Arc<AtomicBool>,
    name: String,
}

pub fn open_speaker(_mirror: bool, cb: SpeakerCallback) -> Result<Box<dyn SpeakerSource>> {
    // WASAPI loopback always mirrors the current output device.
    let dev = cpal::default_host().default_output_device().ok_or_else(|| anyhow!("no output device"))?;
    let name = dev.name().unwrap_or_default();
    let sup = dev.default_output_config()?;
    let fmt = sup.sample_format();
    let cfg: StreamConfig = sup.into();
    let in_ch = cfg.channels;
    let in_rate = cfg.sample_rate.0;
    let state = Arc::new(Mutex::new((Resampler::new(in_rate, in_ch, SPEAKER_RATE, 2), Vec::<u8>::new(), cb)));
    let stop = run_stream(move || {
        let err = |e| log::warn!("loopback stream: {e}");
        let push = move |samples: &[f32]| {
            let mut st = state.lock();
            let (rs, pending, cb) = &mut *st;
            let mut out = Vec::with_capacity(samples.len());
            rs.process(samples, &mut out);
            f32_to_s16le(&out, pending);
            while pending.len() >= SPEAKER_CHUNK_BYTES {
                let chunk: Vec<u8> = pending.drain(..SPEAKER_CHUNK_BYTES).collect();
                cb(chunk);
            }
        };
        let s = match fmt {
            SampleFormat::F32 => dev.build_input_stream(&cfg, move |d: &[f32], _| push(d), err, None)?,
            SampleFormat::I16 => dev.build_input_stream(
                &cfg,
                move |d: &[i16], _| {
                    let f: Vec<f32> = d.iter().map(|v| *v as f32 / 32768.0).collect();
                    push(&f)
                },
                err,
                None,
            )?,
            other => bail!("unsupported sample format {other:?}"),
        };
        Ok(s)
    })?;
    Ok(Box::new(LoopbackSpeaker { stop, name }))
}

impl SpeakerSource for LoopbackSpeaker {
    fn device(&self) -> String {
        format!("{} (loopback)", self.name)
    }
}

impl Drop for LoopbackSpeaker {
    fn drop(&mut self) {
        self.stop.store(true, Ordering::Relaxed);
    }
}
