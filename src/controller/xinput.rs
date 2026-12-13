//! Native Windows XInput backend.
//!
//! Polls `XInputGetState` for all four slots on a dedicated thread (~120 Hz)
//! and forwards discrete [`ControllerEvent`]s through a channel.
//!
//! API verified against the `windows` crate (Win32::UI::Input::XboxController,
//! linked to xinput1_4.dll): `XInputGetState(user_index, *mut XINPUT_STATE)`,
//! `XINPUT_STATE { dwPacketNumber, Gamepad }`, `XINPUT_GAMEPAD { wButtons,
//! bLeftTrigger, bRightTrigger, sThumbLX/LY, sThumbRX/RY }`, and the
//! `XINPUT_GAMEPAD_*` button constants mirrored in `super::input`.
//!
//! Input is READ-ONLY here: the dashboard never grabs exclusive access and
//! never writes vibration state, so Xenia receives controller input natively
//! while the dashboard is hidden and during gameplay.

use std::sync::atomic::{AtomicBool, AtomicU16, Ordering};
use std::sync::mpsc::Sender;
use std::sync::Arc;
use std::time::{Duration, Instant};

use windows::Win32::Foundation::ERROR_SUCCESS;
use windows::Win32::UI::Input::XboxController::{XInputGetState, XINPUT_STATE, XUSER_MAX_COUNT};

use super::input::{ControllerEvent, ControllerProcessor, RawSample};
use super::Shutdown;

const POLL_INTERVAL: Duration = Duration::from_millis(8);

pub fn start(tx: Sender<ControllerEvent>, combo: Arc<AtomicU16>) -> Shutdown {
    let stopped = Arc::new(AtomicBool::new(false));
    let flag = Arc::clone(&stopped);

    std::thread::Builder::new()
        .name("xenia360-xinput".into())
        .spawn(move || {
            let mut processors: [ControllerProcessor; XUSER_MAX_COUNT as usize] =
                std::array::from_fn(|_| ControllerProcessor::new());
            let start = Instant::now();
            while !flag.load(Ordering::Relaxed) {
                let combo = combo.load(Ordering::Relaxed);
                let now_ms = start.elapsed().as_millis() as u64;
                for (slot, processor) in processors.iter_mut().enumerate() {
                    let slot = slot as u32;
                    processor.set_combo(combo);
                    let mut state = XINPUT_STATE::default();
                    // SAFETY: XInputGetState writes into our stack buffer.
                    let err: u32 = unsafe { XInputGetState(slot, &mut state) };
                    let sample = RawSample {
                        buttons: state.Gamepad.wButtons.0,
                        stick_x: state.Gamepad.sThumbLX,
                        // XInput uses positive Y for up.
                        stick_y: state.Gamepad.sThumbLY.saturating_neg(),
                        connected: err == ERROR_SUCCESS.0,
                    };
                    for event in processor.poll(slot, &sample, now_ms) {
                        if tx.send(event).is_err() {
                            return; // UI gone
                        }
                    }
                }
                std::thread::sleep(POLL_INTERVAL);
            }
        })
        .expect("failed to spawn xinput thread");

    Shutdown(stopped)
}
