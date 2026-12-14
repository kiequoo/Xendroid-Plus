fn main() {
    // Explicit rerun triggers: without them cargo's implicit re-run policy
    // missed Slint/asset edits and served stale generated bindings.
    println!("cargo:rerun-if-changed=ui/app.slint");
    println!("cargo:rerun-if-changed=ui/theme.slint");
    println!("cargo:rerun-if-changed=ui/console.slint");
    println!("cargo:rerun-if-changed=ui/fonts");
    println!("cargo:rerun-if-changed=ui/assets");
    // TheGamesDB key embedded by release builds (src/library/metadata.rs).
    println!("cargo:rerun-if-env-changed=XENIA360_TGDB_KEY");
    slint_build::compile("ui/app.slint").unwrap();
    windows_resources();
}

/// Icon + version info for xenia360.exe. Only the windows-gnu target (the
/// MinGW cross build) is handled: it compiles packaging/windows/xenia360.rc
/// with windres. Without windres the exe still builds, just without an icon.
fn windows_resources() {
    println!("cargo:rerun-if-changed=packaging/windows");
    println!("cargo:rerun-if-env-changed=WINDRES");
    let os = std::env::var("CARGO_CFG_TARGET_OS").unwrap_or_default();
    let env = std::env::var("CARGO_CFG_TARGET_ENV").unwrap_or_default();
    if os != "windows" || env != "gnu" {
        return;
    }
    let windres = std::env::var("WINDRES").ok().or_else(|| {
        // Next to the MinGW gcc that package-windows.sh exports.
        let cc = std::env::var("CC_x86_64_pc_windows_gnu").ok()?;
        let dir = std::path::Path::new(&cc).parent()?;
        Some(dir.join("x86_64-w64-mingw32-windres").to_string_lossy().into_owned())
    });
    let windres = windres.unwrap_or_else(|| "x86_64-w64-mingw32-windres".into());
    let version = std::env::var("CARGO_PKG_VERSION").unwrap_or_default();
    let mut parts: Vec<&str> = version.split(['.', '-']).take(3).collect();
    parts.resize(3, "0");
    let commas = format!("{},{},{},0", parts[0], parts[1], parts[2]);
    // Fill the version and the icon's absolute path into a copy of the .rc,
    // so nothing has to be quoted through windres's preprocessor command.
    let out_dir = std::path::PathBuf::from(std::env::var("OUT_DIR").unwrap());
    let manifest = std::path::PathBuf::from(std::env::var("CARGO_MANIFEST_DIR").unwrap());
    let icon = manifest.join("packaging/windows/xenia360.ico");
    let rc = std::fs::read_to_string(manifest.join("packaging/windows/xenia360.rc"))
        .unwrap()
        .replace("XENIA360_VERSION_COMMAS", &commas)
        .replace("XENIA360_VERSION_STR", &format!("\"{version}\""))
        .replace("\"xenia360.ico\"", &format!("\"{}\"", icon.display()));
    let rc_path = out_dir.join("xenia360.rc");
    std::fs::write(&rc_path, rc).unwrap();
    let out = out_dir.join("xenia360-res.o");
    let status = std::process::Command::new(&windres)
        .args(["-O", "coff", "-i"])
        .arg(&rc_path)
        .arg("-o")
        .arg(&out)
        .status();
    match status {
        Ok(s) if s.success() => println!("cargo:rustc-link-arg-bins={}", out.display()),
        _ => println!("cargo:warning=windres ({windres}) unavailable: xenia360.exe gets no icon"),
    }
}