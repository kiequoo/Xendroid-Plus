//! Xbox controller support.
//!
//! - `input` — platform-independent raw-sample → event state machine
//!   (dead zones, directional auto-repeat, exit-combo detection,
//!   connect/disconnect). Unit-tested.
//! - `xinput` — native Windows XInput polling backend (cfg(windows)).
//! - `linux` — Linux evdev backend.
//! - `stub` — no-op backend on other platforms.

pub mod input;

#[cfg(windows)]
pub mod xinput;

#[cfg(target_os = "linux")]
mod linux;

#[cfg(not(any(windows, target_os = "linux")))]
pub mod stub;

use std::sync::atomic::AtomicU16;
use std::sync::mpsc::Sender;
use std::sync::Arc;

/// Start the platform controller backend. Events are delivered on `tx`.
///
/// `combo` is a shared button mask (see [`input::combo_mask`]); the backend
/// applies it to its processor on every poll so the configured exit combo can
/// be changed at runtime without restarting the thread. Returns a shutdown
/// flag setter (call it to stop the polling thread).
#[cfg(windows)]
pub fn start(tx: Sender<ControllerEvent>, combo: Arc<AtomicU16>) -> Shutdown {
    xinput::start(tx, combo)
}

#[cfg(target_os = "linux")]
pub fn start(tx: Sender<ControllerEvent>, combo: Arc<AtomicU16>) -> Shutdown {
    linux::start(tx, combo)
}

/// Mouse and keyboard are available on platforms without a controller backend.
#[cfg(not(any(windows, target_os = "linux")))]
pub fn start(_tx: Sender<ControllerEvent>, _combo: Arc<AtomicU16>) -> Shutdown {
    stub::start()
}

pub use input::{combo_mask, ControllerEvent};

/// Handle that stops the controller polling thread when dropped or called.
pub struct Shutdown(Arc<std::sync::atomic::AtomicBool>);

impl Shutdown {
    pub fn stop(&self) {
        self.0
            .store(true, std::sync::atomic::Ordering::Relaxed);
    }
}

impl Drop for Shutdown {
    fn drop(&mut self) {
        self.stop();
    }
}
