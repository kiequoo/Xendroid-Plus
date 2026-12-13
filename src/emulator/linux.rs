//! Linux window-manager requests for closing Xenia and restoring the dashboard.

use std::error::Error;
use std::io::{self, Write};
use std::sync::mpsc;
use std::time::Duration;

use x11rb::connection::Connection;
use x11rb::protocol::xproto::{AtomEnum, ClientMessageEvent, ConnectionExt, EventMask, MapState};
use zbus::blocking::{Proxy, connection::Builder};

const KWIN_SERVICE: &str = "org.kde.KWin";
const REQUEST_PATH: &str = "/org/xenia360/WindowRequest";
const REQUEST_INTERFACE: &str = "org.xenia360.WindowRequest";

pub fn close_gracefully(pid: u32) -> bool {
    if is_plasma_wayland() && request_kwin_window(pid, WindowAction::Close) {
        return true;
    }
    if std::env::var_os("DISPLAY").is_some() {
        return match request_x11_close(pid) {
            Ok(sent) => sent,
            Err(error) => {
                eprintln!("xenia360: X11 window close failed: {error}");
                false
            }
        };
    }
    false
}

/// Wayland's minimize request has no client-side counterpart for restoring a window.
pub fn restore_dashboard() {
    if is_plasma_wayland() {
        request_kwin_window(std::process::id(), WindowAction::Restore);
    }
}

fn is_plasma_wayland() -> bool {
    (std::env::var_os("WAYLAND_DISPLAY").is_some()
        || std::env::var("XDG_SESSION_TYPE").is_ok_and(|session| session == "wayland"))
        && std::env::var("XDG_CURRENT_DESKTOP")
            .is_ok_and(|desktop| desktop.split(':').any(|name| name.eq_ignore_ascii_case("KDE")))
}

#[derive(Clone, Copy)]
enum WindowAction {
    Close,
    Restore,
}

struct WindowRequest(mpsc::Sender<bool>);

#[zbus::interface(name = "org.xenia360.WindowRequest")]
impl WindowRequest {
    fn report(&self, found: bool) {
        let _ = self.0.send(found);
    }
}

fn request_kwin_window(pid: u32, action: WindowAction) -> bool {
    match run_kwin_script(pid, action) {
        Ok(found) => found,
        Err(error) => {
            eprintln!("xenia360: KWin window request failed: {error}");
            false
        }
    }
}

fn run_kwin_script(pid: u32, action: WindowAction) -> Result<bool, Box<dyn Error>> {
    let (tx, rx) = mpsc::channel();
    let bus = Builder::session()?
        .method_timeout(Duration::from_secs(2))
        .serve_at(REQUEST_PATH, WindowRequest(tx))?
        .build()?;
    let destination = bus
        .unique_name()
        .ok_or_else(|| io::Error::other("session bus did not assign a name"))?
        .as_str();

    let (condition, operation) = match action {
        WindowAction::Close => (" && w.closeable", "window.closeWindow();"),
        WindowAction::Restore => ("", "window.minimized = false; workspace.activeWindow = window;"),
    };
    let mut file = tempfile::Builder::new()
        .prefix("xenia360-window-")
        .suffix(".js")
        .tempfile()?;
    write!(
        file,
        "const window = workspace.windowList().find(w => w.pid === {pid} && w.normalWindow{condition});\n\
         if (window) {{ {operation} }}\n\
         callDBus({destination:?}, {REQUEST_PATH:?}, {REQUEST_INTERFACE:?}, 'Report', !!window);\n"
    )?;
    file.flush()?;
    let path = file
        .path()
        .to_str()
        .ok_or_else(|| io::Error::other("temporary script path is not UTF-8"))?;

    let scripting = Proxy::new(&bus, KWIN_SERVICE, "/Scripting", "org.kde.kwin.Scripting")?;
    let id: i32 = scripting.call("loadScript", &(path, path))?;
    if id < 0 {
        return Err(io::Error::other("KWin rejected the window script").into());
    }
    let result = Proxy::new(
        &bus,
        KWIN_SERVICE,
        format!("/Scripting/Script{id}"),
        "org.kde.kwin.Script",
    )
    .and_then(|script| script.call::<_, _, ()>("run", &()));
    let report = result.map(|()| rx.recv_timeout(Duration::from_secs(1)));
    let _: zbus::Result<bool> = scripting.call("unloadScript", &(path,));
    Ok(report??)
}

fn request_x11_close(pid: u32) -> Result<bool, Box<dyn Error>> {
    let (connection, screen) = x11rb::connect(None)?;
    let root = connection.setup().roots[screen].root;
    let atom = |name: &[u8]| -> Result<_, Box<dyn Error>> {
        Ok(connection.intern_atom(false, name)?.reply()?.atom)
    };
    let client_list = atom(b"_NET_CLIENT_LIST")?;
    let window_pid = atom(b"_NET_WM_PID")?;
    let protocols = atom(b"WM_PROTOCOLS")?;
    let delete_window = atom(b"WM_DELETE_WINDOW")?;

    let reply = connection.get_property(false, root, client_list, AtomEnum::WINDOW, 0, 8192)?.reply()?;
    let windows = match reply.value32() {
        Some(ids) => ids.collect(),
        None => connection.query_tree(root)?.reply()?.children,
    };

    for window in windows {
        let Ok(owner) = connection.get_property(false, window, window_pid, AtomEnum::CARDINAL, 0, 1)?.reply() else {
            continue;
        };
        if owner.value32().and_then(|mut values| values.next()) != Some(pid) {
            continue;
        }
        let Ok(attributes) = connection.get_window_attributes(window)?.reply() else {
            continue;
        };
        if attributes.map_state != MapState::VIEWABLE || attributes.override_redirect {
            continue;
        }
        let Ok(supported) = connection.get_property(false, window, protocols, AtomEnum::ATOM, 0, 64)?.reply() else {
            continue;
        };
        if !supported.value32().is_some_and(|mut values| values.any(|value| value == delete_window)) {
            continue;
        }

        let event = ClientMessageEvent::new(32, window, protocols, [delete_window, x11rb::CURRENT_TIME, 0, 0, 0]);
        connection.send_event(false, window, EventMask::NO_EVENT, event)?.check()?;
        return Ok(true);
    }
    Ok(false)
}
