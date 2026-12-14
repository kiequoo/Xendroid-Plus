//! Dashboard interface sounds.
//!
//! Every sound is synthesised here (bells, pads and filtered noise; no
//! sampled or third-party audio) at the output device's own rate, so nothing
//! is resampled. A dedicated thread owns the cpal output stream: it opens on
//! the first sound, closes while a game runs (Xenia gets the device to
//! itself) and after a few idle minutes, and reopens on the next sound.
//! Playback never blocks the UI thread: `play` only sends a message.

use std::cell::Cell;
use std::f32::consts::TAU;
use std::sync::atomic::{AtomicBool, AtomicU64, AtomicUsize, Ordering};
use std::sync::mpsc::{self, Receiver, RecvTimeoutError, Sender};
use std::sync::{Arc, OnceLock};
use std::time::{Duration, Instant};

/// One interface sound.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Sfx {
    /// Focus moved one step.
    Move,
    /// A tab changed inside a page.
    Tab,
    /// A (confirm / open).
    Select,
    /// B (close / leave).
    Back,
    /// LB/RB moved to another dashboard section.
    Blade,
    /// The Guide opened.
    Guide,
    /// An on-screen keyboard key.
    Key,
    /// A notification toast appeared on its own.
    Notify,
    /// Something could not be done.
    Error,
    /// A game is starting.
    Launch,
    /// The startup animation.
    Boot,
}

const ALL: [Sfx; 11] = [
    Sfx::Move,
    Sfx::Tab,
    Sfx::Select,
    Sfx::Back,
    Sfx::Blade,
    Sfx::Guide,
    Sfx::Key,
    Sfx::Notify,
    Sfx::Error,
    Sfx::Launch,
    Sfx::Boot,
];

/// Volume steps for the Settings row, in cycle order.
pub const LEVELS: [&str; 4] = ["Off", "Low", "Medium", "High"];
const GAINS: [f32; 4] = [0.0, 0.35, 0.65, 1.0];
/// The level a new install starts at (Medium).
pub const DEFAULT_LEVEL: u8 = 2;

/// Linear gain for a Settings level (out-of-range levels clamp to High).
pub fn gain(level: u8) -> f32 {
    GAINS[(level as usize).min(GAINS.len() - 1)]
}

/// Display name for a Settings level.
pub fn level_name(level: u8) -> &'static str {
    LEVELS[(level as usize).min(LEVELS.len() - 1)]
}

enum Cmd {
    Play(Sfx),
    Gain(f32),
    Suspend,
}

static COMMANDS: OnceLock<Sender<Cmd>> = OnceLock::new();
/// Milliseconds since `EPOCH` of the last `play` call (0 = never).
static LAST_PLAY: AtomicU64 = AtomicU64::new(0);
static EPOCH: OnceLock<Instant> = OnceLock::new();

thread_local! {
    static PLAYED: Cell<bool> = const { Cell::new(false) };
}

/// Start the sound thread at a Settings level. `XENIA360_NO_SOUND=1`
/// keeps the dashboard silent (used for automated test sessions).
pub fn init(level: u8) {
    EPOCH.get_or_init(Instant::now);
    if std::env::var_os("XENIA360_NO_SOUND").is_some_and(|v| v == "1") {
        return;
    }
    let (tx, rx) = mpsc::channel();
    let start_gain = gain(level);
    if std::thread::Builder::new()
        .name("xenia360-sound".into())
        .spawn(move || run(rx, start_gain))
        .is_ok()
    {
        let _ = COMMANDS.set(tx);
    }
}

/// Queue a sound. Never blocks.
pub fn play(sfx: Sfx) {
    PLAYED.with(|p| p.set(true));
    // XENIA360_SOUND_LOG=1 prints each sound (for checking which input
    // plays what, also while XENIA360_NO_SOUND keeps the session silent).
    static LOG: OnceLock<bool> = OnceLock::new();
    if *LOG.get_or_init(|| std::env::var_os("XENIA360_SOUND_LOG").is_some_and(|v| v == "1")) {
        eprintln!("xenia360: sound {sfx:?}");
    }
    let now = EPOCH.get_or_init(Instant::now).elapsed().as_millis() as u64;
    LAST_PLAY.store(now.max(1), Ordering::Relaxed);
    if let Some(tx) = COMMANDS.get() {
        let _ = tx.send(Cmd::Play(sfx));
    }
}

/// Clear the "a sound was played" mark for this thread.
pub fn clear_played() {
    PLAYED.with(|p| p.set(false));
}

/// Whether `play` ran on this thread since the last `clear_played`.
pub fn played() -> bool {
    PLAYED.with(|p| p.get())
}

/// Whether any sound was queued within `window`.
pub fn played_within(window: Duration) -> bool {
    let last = LAST_PLAY.load(Ordering::Relaxed);
    if last == 0 {
        return false;
    }
    let now = EPOCH.get_or_init(Instant::now).elapsed().as_millis() as u64;
    now.saturating_sub(last) <= window.as_millis() as u64
}

/// Change the volume (a Settings level). Off releases the audio device.
pub fn set_level(level: u8) {
    if let Some(tx) = COMMANDS.get() {
        let _ = tx.send(Cmd::Gain(gain(level)));
    }
}

/// A game is starting: release the audio device once the current sounds
/// (the launch sound) finish. The next `play` reopens it.
pub fn suspend() {
    if let Some(tx) = COMMANDS.get() {
        let _ = tx.send(Cmd::Suspend);
    }
}

// ---------------------------------------------------------------------------
// Output thread
// ---------------------------------------------------------------------------

/// Close the device after this long without a sound.
const IDLE_CLOSE: Duration = Duration::from_secs(180);
/// Sounds mixed at once; the oldest is dropped beyond this.
const MAX_VOICES: usize = 8;

struct Voice {
    samples: Arc<[f32]>,
    pos: usize,
    gain: f32,
}

struct Output {
    _stream: cpal::Stream,
    voices: Sender<Voice>,
    /// Voices still sounding (updated by the audio callback).
    active: Arc<AtomicUsize>,
    /// Set by the error callback; the stream is rebuilt on the next sound.
    failed: Arc<AtomicBool>,
    rate: u32,
}

fn run(rx: Receiver<Cmd>, mut gain: f32) {
    let mut output: Option<Output> = None;
    let mut bank: Vec<Arc<[f32]>> = Vec::new();
    let mut bank_rate = 0;
    let mut suspended = false;
    let mut last = Instant::now();
    let mut reported = false;
    loop {
        match rx.recv_timeout(Duration::from_millis(400)) {
            Ok(Cmd::Play(sfx)) => {
                if gain <= 0.0 {
                    continue;
                }
                suspended = false;
                if output.as_ref().is_some_and(|o| o.failed.load(Ordering::Relaxed)) {
                    output = None;
                }
                if output.is_none() {
                    match open() {
                        Ok(o) => {
                            reported = false;
                            output = Some(o);
                        }
                        Err(e) => {
                            // Once per failure streak, not per keypress.
                            if !reported {
                                eprintln!("xenia360: interface sounds unavailable: {e}");
                                reported = true;
                            }
                            continue;
                        }
                    }
                }
                let Some(o) = &output else { continue };
                if bank_rate != o.rate {
                    bank = ALL.iter().map(|&s| Arc::from(synth(s, o.rate))).collect();
                    bank_rate = o.rate;
                }
                let samples = Arc::clone(&bank[sfx as usize]);
                let _ = o.voices.send(Voice { samples, pos: 0, gain });
                last = Instant::now();
            }
            Ok(Cmd::Gain(g)) => {
                gain = g;
                if gain <= 0.0 {
                    output = None;
                }
            }
            Ok(Cmd::Suspend) => suspended = true,
            Err(RecvTimeoutError::Timeout) => {}
            Err(RecvTimeoutError::Disconnected) => return,
        }
        let idle = output.as_ref().is_some_and(|o| o.active.load(Ordering::Relaxed) == 0);
        // A just-sent voice may not have reached the callback yet: give it
        // a moment before treating "no active voices" as finished.
        if idle && (last.elapsed() > IDLE_CLOSE || (suspended && last.elapsed() > Duration::from_millis(300))) {
            output = None;
        }
    }
}

fn open() -> Result<Output, String> {
    use cpal::traits::{DeviceTrait, HostTrait};
    let host = cpal::default_host();
    let device = host.default_output_device().ok_or("no audio output device")?;
    let supported = device.default_output_config().map_err(|e| e.to_string())?;
    let format = supported.sample_format();
    let mut config = supported.config();
    // About 10 ms periods so a tick follows the button press closely (the
    // driver default can be far larger, e.g. through PipeWire's ALSA plugin).
    if let cpal::SupportedBufferSize::Range { min, max } = *supported.buffer_size() {
        config.buffer_size = cpal::BufferSize::Fixed((config.sample_rate / 100).clamp(min, max));
    }
    let attempt = |config: cpal::StreamConfig| -> Result<Output, String> {
        match format {
            cpal::SampleFormat::F32 => build::<f32>(&device, config),
            cpal::SampleFormat::F64 => build::<f64>(&device, config),
            cpal::SampleFormat::I16 => build::<i16>(&device, config),
            cpal::SampleFormat::I32 => build::<i32>(&device, config),
            cpal::SampleFormat::U16 => build::<u16>(&device, config),
            cpal::SampleFormat::U8 => build::<u8>(&device, config),
            cpal::SampleFormat::I8 => build::<i8>(&device, config),
            other => Err(format!("unsupported sample format {other}")),
        }
    };
    match attempt(config.clone()) {
        Ok(o) => Ok(o),
        Err(_) if config.buffer_size != cpal::BufferSize::Default => {
            attempt(cpal::StreamConfig { buffer_size: cpal::BufferSize::Default, ..config })
        }
        Err(e) => Err(e),
    }
}

fn build<T>(device: &cpal::Device, config: cpal::StreamConfig) -> Result<Output, String>
where
    T: cpal::SizedSample + cpal::FromSample<f32>,
{
    use cpal::traits::{DeviceTrait, StreamTrait};
    let channels = (config.channels as usize).max(1);
    let rate = config.sample_rate;
    let (tx, rx) = mpsc::channel::<Voice>();
    let active = Arc::new(AtomicUsize::new(0));
    let failed = Arc::new(AtomicBool::new(false));
    let mut voices: Vec<Voice> = Vec::with_capacity(MAX_VOICES);
    let callback_active = Arc::clone(&active);
    let callback_failed = Arc::clone(&failed);
    let stream = device
        .build_output_stream(
            config,
            move |data: &mut [T], _: &cpal::OutputCallbackInfo| {
                while let Ok(voice) = rx.try_recv() {
                    if voices.len() == MAX_VOICES {
                        voices.remove(0);
                    }
                    voices.push(voice);
                }
                for frame in data.chunks_mut(channels) {
                    let mut sum = 0.0;
                    for v in voices.iter_mut() {
                        if let Some(s) = v.samples.get(v.pos) {
                            sum += s * v.gain;
                            v.pos += 1;
                        }
                    }
                    let value = T::from_sample(soft_clip(sum));
                    for out in frame.iter_mut() {
                        *out = value;
                    }
                }
                voices.retain(|v| v.pos < v.samples.len());
                callback_active.store(voices.len(), Ordering::Relaxed);
            },
            move |err: cpal::Error| {
                eprintln!("xenia360: sound output error: {err}");
                callback_failed.store(true, Ordering::Relaxed);
            },
            None,
        )
        .map_err(|e| e.to_string())?;
    stream.play().map_err(|e| e.to_string())?;
    Ok(Output { _stream: stream, voices: tx, active, failed, rate })
}

/// Gentle limiter so stacked sounds never hard-clip.
fn soft_clip(x: f32) -> f32 {
    if x.abs() <= 0.8 {
        x
    } else {
        x.signum() * (0.8 + 0.2 * ((x.abs() - 0.8) / 0.2).tanh())
    }
}

// ---------------------------------------------------------------------------
// Synthesis
// ---------------------------------------------------------------------------

struct Synth {
    sr: f32,
    out: Vec<f32>,
    seed: u32,
}

impl Synth {
    fn new(rate: u32, seconds: f32) -> Self {
        let sr = rate as f32;
        Synth { sr, out: vec![0.0; (sr * seconds) as usize], seed: 0x2468_ace1 }
    }

    fn noise(&mut self) -> f32 {
        // xorshift32: deterministic, so every run sounds identical.
        let mut x = self.seed;
        x ^= x << 13;
        x ^= x >> 17;
        x ^= x << 5;
        self.seed = x;
        (x as f32 / u32::MAX as f32) * 2.0 - 1.0
    }

    /// A glassy bell: inharmonic partials, the upper ones dying faster.
    fn bell(&mut self, start: f32, freq: f32, amp: f32, decay: f32) {
        const PARTIALS: [(f32, f32); 5] = [(1.0, 1.0), (2.0, 0.32), (2.76, 0.14), (4.07, 0.07), (5.4, 0.03)];
        let begin = (start * self.sr) as usize;
        let len = ((decay * 7.0 + 0.01) * self.sr) as usize;
        for i in 0..len {
            let Some(slot) = self.out.get_mut(begin + i) else { break };
            let t = i as f32 / self.sr;
            let attack = (t / 0.0015).min(1.0);
            let mut s = 0.0;
            for (k, &(ratio, weight)) in PARTIALS.iter().enumerate() {
                let f = freq * ratio;
                if f >= self.sr * 0.45 {
                    continue;
                }
                let env = (-t / (decay / (1.0 + k as f32 * 0.8))).exp();
                s += (TAU * f * t).sin() * weight * env;
            }
            *slot += s * amp * attack;
        }
    }

    /// A sine with a pitch glide and smooth attack/release.
    fn tone(&mut self, start: f32, dur: f32, f0: f32, f1: f32, amp: f32, attack: f32, release: f32) {
        let begin = (start * self.sr) as usize;
        let len = (dur * self.sr) as usize;
        let mut phase = 0.0f32;
        for i in 0..len {
            let Some(slot) = self.out.get_mut(begin + i) else { break };
            let t = i as f32 / self.sr;
            let f = f0 + (f1 - f0) * (t / dur);
            phase = (phase + f / self.sr).fract();
            let env = (t / attack.max(1e-4)).min(1.0) * ((dur - t) / release.max(1e-4)).clamp(0.0, 1.0);
            let s = (TAU * phase).sin() + 0.25 * (TAU * 2.0 * phase).sin();
            *slot += s * amp * env;
        }
    }

    /// A soft chorused pad: two slightly detuned voices per note.
    fn pad(&mut self, start: f32, dur: f32, notes: &[f32], amp: f32, attack: f32, release: f32) {
        for &f in notes {
            self.tone(start, dur, f * 0.9965, f * 0.9965, amp * 0.5, attack, release);
            self.tone(start, dur, f * 1.0035, f * 1.0035, amp * 0.5, attack, release);
        }
    }

    /// Band-passed noise whose centre sweeps from `f0` to `f1`, swelling in
    /// and out (a "whoosh").
    fn whoosh(&mut self, start: f32, dur: f32, f0: f32, f1: f32, amp: f32) {
        let begin = (start * self.sr) as usize;
        let len = (dur * self.sr) as usize;
        let (mut low, mut band) = (0.0f32, 0.0f32);
        let damping = 0.9;
        for i in 0..len {
            let t = i as f32 / dur / self.sr;
            let centre = f0 * (f1 / f0).powf(t);
            let f = 2.0 * (std::f32::consts::PI * centre / self.sr).sin().min(0.99);
            let input = self.noise();
            // Chamberlin state-variable filter.
            low += f * band;
            let high = input - low - damping * band;
            band += f * high;
            let env = (std::f32::consts::PI * t).sin().powf(1.5);
            let Some(slot) = self.out.get_mut(begin + i) else { break };
            *slot += band * amp * env;
        }
    }

    /// A short, airy room: four damped feedback combs mixed under the dry
    /// signal (the buffer already holds the tail's length).
    fn space(&mut self, mix: f32) {
        let dry = self.out.clone();
        let mut wet = vec![0.0f32; dry.len()];
        for (ms, feedback) in [(29.7f32, 0.72f32), (37.1, 0.70), (41.1, 0.68), (43.7, 0.66)] {
            let delay = ((ms / 1000.0) * self.sr) as usize;
            let mut line = vec![0.0f32; delay.max(1)];
            let mut idx = 0;
            let mut damp = 0.0f32;
            for (i, &x) in dry.iter().enumerate() {
                let y = line[idx];
                damp = damp * 0.4 + y * 0.6;
                line[idx] = x + damp * feedback;
                idx = (idx + 1) % line.len();
                wet[i] += y * 0.25;
            }
        }
        for (o, w) in self.out.iter_mut().zip(wet) {
            *o += w * mix;
        }
    }

    /// Fade the very end, then scale to the given peak.
    fn finish(mut self, peak: f32) -> Vec<f32> {
        let fade = ((0.006 * self.sr) as usize).min(self.out.len());
        let n = self.out.len();
        for i in 0..fade {
            self.out[n - 1 - i] *= i as f32 / fade as f32;
        }
        let max = self.out.iter().fold(0.0f32, |m, s| m.max(s.abs()));
        if max > 0.0 {
            let scale = peak / max;
            self.out.iter_mut().for_each(|s| *s *= scale);
        }
        self.out
    }
}

/// Render one sound at `rate` Hz (mono).
fn synth(sfx: Sfx, rate: u32) -> Vec<f32> {
    // Pitches (Hz).
    const C5: f32 = 523.25;
    const E5: f32 = 659.25;
    const G5: f32 = 783.99;
    const B5: f32 = 987.77;
    const C6: f32 = 1046.5;
    const D6: f32 = 1174.66;
    const E6: f32 = 1318.51;
    const G6: f32 = 1567.98;
    const A6: f32 = 1760.0;
    const B6: f32 = 1975.53;
    const C7: f32 = 2093.0;
    const E7: f32 = 2637.02;
    match sfx {
        Sfx::Move => {
            let mut s = Synth::new(rate, 0.09);
            s.bell(0.0, C7, 1.0, 0.018);
            s.bell(0.0, C6, 0.35, 0.02);
            s.finish(0.26)
        }
        Sfx::Tab => {
            let mut s = Synth::new(rate, 0.16);
            s.bell(0.0, G6, 1.0, 0.03);
            s.bell(0.028, C7, 0.6, 0.025);
            s.space(0.15);
            s.finish(0.3)
        }
        Sfx::Key => {
            let mut s = Synth::new(rate, 0.07);
            s.bell(0.0, E7, 1.0, 0.012);
            s.finish(0.2)
        }
        Sfx::Select => {
            let mut s = Synth::new(rate, 0.5);
            s.bell(0.0, E6, 1.0, 0.07);
            s.bell(0.055, B6, 0.9, 0.09);
            s.space(0.35);
            s.finish(0.48)
        }
        Sfx::Back => {
            let mut s = Synth::new(rate, 0.42);
            s.bell(0.0, G6, 0.9, 0.06);
            s.bell(0.05, C6, 1.0, 0.08);
            s.space(0.3);
            s.finish(0.4)
        }
        Sfx::Blade => {
            let mut s = Synth::new(rate, 0.6);
            s.whoosh(0.0, 0.3, 380.0, 4200.0, 1.0);
            s.tone(0.0, 0.26, 180.0, 260.0, 0.18, 0.08, 0.15);
            s.bell(0.11, E6, 0.25, 0.06);
            s.space(0.4);
            s.finish(0.42)
        }
        Sfx::Guide => {
            let mut s = Synth::new(rate, 0.9);
            s.pad(0.0, 0.45, &[G5 / 2.0, D6 / 2.0], 0.25, 0.08, 0.3);
            s.bell(0.0, G5, 0.8, 0.12);
            s.bell(0.05, D6, 0.8, 0.12);
            s.bell(0.1, G6, 0.9, 0.16);
            s.space(0.4);
            s.finish(0.46)
        }
        Sfx::Notify => {
            let mut s = Synth::new(rate, 1.3);
            s.bell(0.0, C6, 0.9, 0.18);
            s.bell(0.09, G6, 0.8, 0.2);
            s.bell(0.18, C7, 0.7, 0.26);
            s.pad(0.0, 0.7, &[C5, G5], 0.12, 0.05, 0.5);
            s.space(0.45);
            s.finish(0.46)
        }
        Sfx::Error => {
            let mut s = Synth::new(rate, 0.32);
            s.tone(0.0, 0.09, 210.0, 190.0, 1.0, 0.004, 0.05);
            s.tone(0.12, 0.11, 190.0, 170.0, 1.0, 0.004, 0.07);
            s.space(0.15);
            s.finish(0.42)
        }
        Sfx::Launch => {
            let mut s = Synth::new(rate, 1.8);
            s.pad(0.0, 1.1, &[C5 / 2.0, E5 / 2.0, G5 / 2.0, B5 / 2.0, C5], 0.22, 0.5, 0.45);
            s.whoosh(0.05, 0.95, 220.0, 7000.0, 0.8);
            s.bell(0.55, C7, 0.5, 0.2);
            s.bell(0.62, G6, 0.4, 0.22);
            s.space(0.5);
            s.finish(0.52)
        }
        Sfx::Boot => {
            let mut s = Synth::new(rate, 3.6);
            // A wide A-major swell with a high shimmer as the logo resolves.
            s.pad(0.0, 2.9, &[110.0, 164.81, 220.0, 277.18, 329.63], 0.2, 1.1, 1.2);
            s.whoosh(0.2, 1.6, 150.0, 5200.0, 0.55);
            s.bell(1.0, A6, 0.35, 0.35);
            s.bell(1.12, 2217.46, 0.3, 0.35); // C#7
            s.bell(1.24, E7, 0.3, 0.4);
            s.space(0.55);
            s.finish(0.5)
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn every_sound_is_audible_bounded_and_ends_silent() {
        for rate in [44_100, 48_000] {
            for sfx in ALL {
                let pcm = synth(sfx, rate);
                assert!(!pcm.is_empty(), "{sfx:?}");
                let peak = pcm.iter().fold(0.0f32, |m, s| m.max(s.abs()));
                assert!(peak > 0.1 && peak <= 0.55, "{sfx:?} peak {peak}");
                assert!(pcm.iter().all(|s| s.is_finite()), "{sfx:?}");
                assert!(pcm.last().unwrap().abs() < 1e-3, "{sfx:?} ends with a click");
                // Starts without a click either.
                assert!(pcm[0].abs() < 0.05, "{sfx:?} starts with {}", pcm[0]);
            }
        }
    }

    #[test]
    fn navigation_sounds_are_short() {
        // Held-direction repeat fires every ~90 ms: ticks must not smear.
        for sfx in [Sfx::Move, Sfx::Key] {
            assert!(synth(sfx, 48_000).len() <= 48_000 / 10, "{sfx:?}");
        }
    }

    #[test]
    fn levels_cycle_names_and_gains() {
        assert_eq!(level_name(0), "Off");
        assert_eq!(gain(0), 0.0);
        assert_eq!(level_name(DEFAULT_LEVEL), "Medium");
        assert_eq!(gain(9), 1.0);
    }

    #[test]
    fn limiter_is_transparent_below_its_knee_and_bounded_above() {
        assert_eq!(soft_clip(0.5), 0.5);
        assert!(soft_clip(3.0) <= 1.0 && soft_clip(-3.0) >= -1.0);
    }

    /// Writes every sound to `$XENIA360_SOUND_DUMP/<name>.wav` for listening
    /// and inspection. Needs no audio device.
    #[test]
    #[ignore]
    fn dump_wavs() {
        let Some(dir) = std::env::var_os("XENIA360_SOUND_DUMP") else { return };
        let dir = std::path::PathBuf::from(dir);
        for sfx in ALL {
            let pcm = synth(sfx, 48_000);
            let mut bytes = Vec::new();
            let data_len = (pcm.len() * 2) as u32;
            bytes.extend_from_slice(b"RIFF");
            bytes.extend_from_slice(&(36 + data_len).to_le_bytes());
            bytes.extend_from_slice(b"WAVEfmt ");
            bytes.extend_from_slice(&16u32.to_le_bytes());
            bytes.extend_from_slice(&1u16.to_le_bytes());
            bytes.extend_from_slice(&1u16.to_le_bytes());
            bytes.extend_from_slice(&48_000u32.to_le_bytes());
            bytes.extend_from_slice(&96_000u32.to_le_bytes());
            bytes.extend_from_slice(&2u16.to_le_bytes());
            bytes.extend_from_slice(&16u16.to_le_bytes());
            bytes.extend_from_slice(b"data");
            bytes.extend_from_slice(&data_len.to_le_bytes());
            for s in pcm {
                bytes.extend_from_slice(&((s * 32767.0) as i16).to_le_bytes());
            }
            std::fs::write(dir.join(format!("{sfx:?}.wav")), bytes).unwrap();
        }
    }

    /// Opens the real output device at zero gain and checks that the
    /// callback consumes a voice. Silent; needs an audio device.
    #[test]
    #[ignore]
    fn device_consumes_a_silent_voice() {
        let o = open().expect("open output");
        let samples: Arc<[f32]> = Arc::from(vec![0.0f32; o.rate as usize / 20]);
        o.voices.send(Voice { samples, pos: 0, gain: 0.0 }).unwrap();
        std::thread::sleep(Duration::from_millis(30));
        let started = o.active.load(Ordering::Relaxed);
        std::thread::sleep(Duration::from_millis(400));
        assert!(!o.failed.load(Ordering::Relaxed));
        assert_eq!(o.active.load(Ordering::Relaxed), 0, "voice never finished (started: {started})");
        eprintln!("output at {} Hz", o.rate);
    }
}
