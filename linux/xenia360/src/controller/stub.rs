//! No-op controller backend on platforms that use mouse and keyboard.

use std::sync::atomic::AtomicBool;
use std::sync::Arc;

use super::Shutdown;

pub fn start() -> Shutdown {
    Shutdown(Arc::new(AtomicBool::new(true)))
}
