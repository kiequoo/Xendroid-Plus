//! Local, offline Xenia accounts. The emulated Xbox account format is defined
//! by Xenia's ProfileManager and X_XAMACCOUNTINFO. No network identity is set.

use std::fs;
use std::path::{Path, PathBuf};

use hmac::{Hmac, Mac};
use rc4::{KeyInit, Rc4, StreamCipher, consts::U16};
use serde::{Deserialize, Serialize};
use sha1::Sha1;

use super::download::Build;

const DASHBOARD_ID: &str = "FFFE07D1";
const PROFILE_TYPE: &str = "00010000";
// Xenia's offline Account file uses the fixed retail-format key (key 0x19).
const ACCOUNT_FORMAT_KEY: [u8; 16] = [
    0xE1, 0xBC, 0x15, 0x9C, 0x73, 0xB1, 0xEA, 0xE9,
    0xAB, 0x31, 0x70, 0xF3, 0xAD, 0x47, 0xEB, 0xF3,
];

#[derive(Clone, Debug, Deserialize, Serialize)]
pub struct OfflineProfile {
    pub name: String,
    pub xuid: String,
    pub content_root: PathBuf,
}

pub fn portable_root(executable: &Path) -> Option<PathBuf> {
    let folder = executable.parent()?;
    if folder.join("portable.txt").is_file() {
        std::path::absolute(folder).ok()
    } else {
        None
    }
}

pub struct StoragePaths {
    pub storage: PathBuf,
    pub content: PathBuf,
    pub cache: PathBuf,
    pub relocated: bool,
}

/// The config file a build reads and rewrites on every run.
pub fn config_file(build: Build, portable_root: Option<&Path>) -> Option<PathBuf> {
    let root = match portable_root {
        Some(root) => root.to_path_buf(),
        None => user_data_root().ok()?.join("Xenia"),
    };
    Some(root.join(match build {
        Build::Canary => "xenia-canary.config.toml",
        Build::Edge => "xenia-edge.config.toml",
    }))
}

/// Match the emulator's default roots and honor each build's existing TOML.
pub fn storage_paths(build: Build, portable_root: Option<&Path>) -> Result<StoragePaths, String> {
    let default_root = match portable_root {
        Some(root) => root.to_path_buf(),
        None => user_data_root()?.join("Xenia"),
    };
    let name = match build {
        Build::Canary => "xenia-canary.config.toml",
        Build::Edge => "xenia-edge.config.toml",
    };
    let table: toml::Table = match fs::read_to_string(default_root.join(name)) {
        Ok(text) => text.parse().map_err(|e| format!("Could not read the {name} storage settings: {e}"))?,
        Err(error) if error.kind() == std::io::ErrorKind::NotFound => toml::Table::new(),
        Err(error) => return Err(format!("Could not open {name}: {error}")),
    };
    let path = |key| {
        table.get("Storage").and_then(|value| value.get(key))
            .and_then(toml::Value::as_str).filter(|value| !value.is_empty()).map(Path::new)
    };
    let storage = if build == Build::Canary {
        path("storage_root").unwrap_or(&default_root)
    } else {
        &default_root
    };
    let storage = std::path::absolute(storage).map_err(|e| e.to_string())?;
    Ok(StoragePaths {
        content: storage.join(path("content_root").unwrap_or(Path::new("content"))),
        cache: storage.join(path("cache_root").unwrap_or(Path::new("cache_host"))),
        relocated: storage != default_root,
        storage,
    })
}

#[cfg(unix)]
fn user_data_root() -> Result<PathBuf, String> {
    std::env::var_os("XDG_DATA_HOME").filter(|v| !v.is_empty()).map(PathBuf::from)
        .or_else(|| std::env::var_os("HOME").map(|home| PathBuf::from(home).join(".local/share")))
        .ok_or_else(|| "Could not locate the Xenia data directory".into())
}

#[cfg(windows)]
fn user_data_root() -> Result<PathBuf, String> {
    use std::ffi::OsString;
    use std::os::windows::ffi::OsStringExt;
    use windows::Win32::System::Com::CoTaskMemFree;
    use windows::Win32::UI::Shell::{FOLDERID_Documents, KF_FLAG_DEFAULT, SHGetKnownFolderPath};

    // SAFETY: the Shell allocates a null-terminated path which we copy before freeing.
    unsafe {
        let path = SHGetKnownFolderPath(&FOLDERID_Documents, KF_FLAG_DEFAULT, None)
            .map_err(|e| format!("Could not locate Documents: {e}"))?;
        let result = PathBuf::from(OsString::from_wide(path.as_wide()));
        CoTaskMemFree(Some(path.0.cast()));
        Ok(result)
    }
}

pub fn valid_name(name: &str) -> bool {
    (1..=15).contains(&name.len())
        && name.as_bytes()[0].is_ascii_alphabetic()
        && name.split(' ').all(|word| !word.is_empty() && word.bytes().all(|b| b.is_ascii_alphanumeric()))
}

pub fn create(name: &str, root: &Path) -> Result<OfflineProfile, String> {
    if !valid_name(name) {
        return Err("Use 1–15 letters, numbers, and single spaces, starting with a letter.".into());
    }
    fs::create_dir_all(root).map_err(|e| format!("Could not open the Xenia content directory: {e}"))?;
    // An Xenia offline XUID uses the E03 prefix and a random 31-bit suffix.
    for _ in 0..8 {
        let mut random = [0; 4];
        getrandom::fill(&mut random).map_err(|e| e.to_string())?;
        let id = 0xE030_0000_0000_0000 | u64::from(u32::from_ne_bytes(random) & i32::MAX as u32);
        let xuid = format!("{id:016X}");
        let path = root.join(&xuid);
        if path.exists() {
            continue;
        }
        let staging = tempfile::tempdir_in(root).map_err(|e| e.to_string())?;
        let title = staging.path().join(DASHBOARD_ID);
        let package = title.join(PROFILE_TYPE).join(&xuid);
        fs::create_dir_all(&package).map_err(|e| e.to_string())?;
        fs::write(package.join("Account"), account(name)?).map_err(|e| e.to_string())?;

        // Canary accepts the legacy XCONTENT_DATA_AGGREGATE directory header.
        let headers = title.join("Headers").join(PROFILE_TYPE);
        fs::create_dir_all(&headers).map_err(|e| e.to_string())?;
        let mut header = [0; 0x14C];
        header[4..8].copy_from_slice(&0x0001_0000u32.to_be_bytes());
        header[0x108..0x118].copy_from_slice(xuid.as_bytes());
        header[0x134..0x13C].copy_from_slice(&id.to_be_bytes());
        header[0x13C..0x140].copy_from_slice(&0xFFFE_07D1u32.to_be_bytes());
        fs::write(headers.join(format!("{xuid}.header")), header).map_err(|e| e.to_string())?;
        match fs::rename(staging.path(), &path) {
            Ok(()) => return Ok(OfflineProfile { name: name.into(), xuid, content_root: root.into() }),
            Err(_) if path.exists() => continue,
            Err(error) => return Err(format!("Could not finish creating the profile: {error}")),
        }
    }
    Err("Could not allocate a new Xenia profile ID".into())
}

fn account(name: &str) -> Result<Vec<u8>, String> {
    // 8-byte confounder, then the 0x17C-byte X_XAMACCOUNTINFO. The offline
    // account's gamertag starts at offset 8 inside that struct (UTF-16 BE).
    let mut payload = [0u8; 8 + 0x17C];
    getrandom::fill(&mut payload[..8]).map_err(|e| e.to_string())?;
    for (slot, ch) in payload[16..48].chunks_exact_mut(2).zip(name.encode_utf16()) {
        slot.copy_from_slice(&ch.to_be_bytes());
    }

    let sign = |data: &[u8]| {
        let mut mac = <Hmac<Sha1> as Mac>::new_from_slice(&ACCOUNT_FORMAT_KEY)
            .expect("HMAC accepts a 16-byte key");
        mac.update(data);
        mac.finalize().into_bytes()
    };
    let signature = sign(&payload);
    let key = sign(&signature[..16]);
    let mut cipher = Rc4::<U16>::new_from_slice(&key[..16]).expect("the RC4 key is 16 bytes");
    cipher.apply_keystream(&mut payload);
    let mut file = signature[..16].to_vec();
    file.extend(payload);
    Ok(file)
}

/// An Account file for tests in other modules.
#[cfg(test)]
pub(crate) fn tests_account(name: &str) -> Vec<u8> {
    account(name).unwrap()
}

/// The gamertag in an `Account` file, when its signature checks out (the
/// reverse of `account`: RC4 with the key derived from the stored HMAC).
pub fn gamertag(file: &[u8]) -> Option<String> {
    if file.len() < 16 + 8 + 0x17C {
        return None;
    }
    let sign = |data: &[u8]| {
        let mut mac = <Hmac<Sha1> as Mac>::new_from_slice(&ACCOUNT_FORMAT_KEY).expect("HMAC accepts a 16-byte key");
        mac.update(data);
        mac.finalize().into_bytes()
    };
    let key = sign(&file[..16]);
    let mut payload = file[16..16 + 8 + 0x17C].to_vec();
    Rc4::<U16>::new_from_slice(&key[..16]).ok()?.apply_keystream(&mut payload);
    if sign(&payload)[..16] != file[..16] {
        return None;
    }
    let units: Vec<u16> = payload[16..48]
        .chunks_exact(2)
        .map(|pair| u16::from_be_bytes([pair[0], pair[1]]))
        .take_while(|&unit| unit != 0)
        .collect();
    let name = String::from_utf16(&units).ok()?.trim().to_string();
    (!name.is_empty()).then_some(name)
}

/// The gamertag of the profile `xuid` in a content folder.
pub fn profile_gamertag(content_root: &Path, xuid: &str) -> Option<String> {
    let account = content_root.join(xuid).join(DASHBOARD_ID).join(PROFILE_TYPE).join(xuid).join("Account");
    gamertag(&fs::read(account).ok()?)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn account_round_trips_its_gamertag() {
        let file = account("Master Chief").unwrap();
        assert_eq!(gamertag(&file).as_deref(), Some("Master Chief"));
        let mut tampered = file.clone();
        tampered[40] ^= 1;
        assert_eq!(gamertag(&tampered), None);
    }

    /// Reads the Account file in `XENIA360_ACCOUNT_PROBE` (read-only).
    #[test]
    #[ignore]
    fn probe_account() {
        let path = std::env::var("XENIA360_ACCOUNT_PROBE").unwrap();
        println!("gamertag: {:?}", gamertag(&fs::read(path).unwrap()));
    }

    #[test]
    fn relocated_portable_canary_keeps_existing_content_and_cache() {
        let portable = tempfile::tempdir().unwrap();
        let storage = tempfile::tempdir().unwrap();
        let config = format!(
            "[Storage]\nstorage_root = '{}'\ncontent_root = 'saves'\ncache_root = 'shaders'\n",
            storage.path().display(),
        );
        fs::write(portable.path().join("xenia-canary.config.toml"), &config).unwrap();
        fs::write(portable.path().join("xenia-edge.config.toml"), &config).unwrap();

        let canary = storage_paths(Build::Canary, Some(portable.path())).unwrap();
        assert!(canary.relocated);
        assert_eq!(canary.content, storage.path().join("saves"));
        assert_eq!(canary.cache, storage.path().join("shaders"));

        let edge = storage_paths(Build::Edge, Some(portable.path())).unwrap();
        assert!(!edge.relocated);
        assert_eq!(edge.content, portable.path().join("saves"));
    }
}
