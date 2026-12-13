//! Gamer pictures.
//!
//! Xenia Canary keeps a profile's picture as two PNG files at the root of
//! the profile package, which on disk is the profile folder
//! `<content>/<XUID>/FFFE07D1/00010000/<XUID>/`: `tile_64.png` (64x64) and
//! `tile_32.png` (32x32). It reads them when the profile signs in (source:
//! `kTileFileNames`, `kProfileIconSize` and `UserProfile::LoadProfileIcon`
//! in src/xenia/kernel/xam/user_profile.{h,cc}). Writing those two files is
//! therefore all it takes for Xenia and its games to show a picture chosen
//! here.
//!
//! The dashboard draws the avatar far larger than 64 px, so it also keeps a
//! 256x256 copy of the picture it wrote, used while the profile's tile is
//! still the one written here (checked by SHA-1).

use std::fs;
use std::io::Cursor;
use std::path::{Path, PathBuf};

use image::imageops::FilterType;
use image::{DynamicImage, ImageFormat, RgbaImage};
use sha1::{Digest, Sha1};

/// Xenia's large and small tile file names.
pub const TILE: &str = "tile_64.png";
pub const TILE_SMALL: &str = "tile_32.png";
/// Size of the dashboard's own copy.
pub const DISPLAY: u32 = 256;
/// Largest picture file accepted from the user.
const MAX_SOURCE_BYTES: u64 = 40 * 1024 * 1024;

/// The bundled gallery (original artwork, see tools/gamerpics.py).
pub const GALLERY: [(&str, &[u8]); 16] = [
    ("Orb", include_bytes!("../../ui/assets/gamerpics/01.png")),
    ("Gamepad", include_bytes!("../../ui/assets/gamerpics/02.png")),
    ("Bolt", include_bytes!("../../ui/assets/gamerpics/03.png")),
    ("Star", include_bytes!("../../ui/assets/gamerpics/04.png")),
    ("Flame", include_bytes!("../../ui/assets/gamerpics/05.png")),
    ("Crown", include_bytes!("../../ui/assets/gamerpics/06.png")),
    ("Planet", include_bytes!("../../ui/assets/gamerpics/07.png")),
    ("Rocket", include_bytes!("../../ui/assets/gamerpics/08.png")),
    ("Melody", include_bytes!("../../ui/assets/gamerpics/09.png")),
    ("Headset", include_bytes!("../../ui/assets/gamerpics/10.png")),
    ("Finish Line", include_bytes!("../../ui/assets/gamerpics/11.png")),
    ("Guardian", include_bytes!("../../ui/assets/gamerpics/12.png")),
    ("Spirit", include_bytes!("../../ui/assets/gamerpics/13.png")),
    ("Paw", include_bytes!("../../ui/assets/gamerpics/14.png")),
    ("Summit", include_bytes!("../../ui/assets/gamerpics/15.png")),
    ("Unit", include_bytes!("../../ui/assets/gamerpics/16.png")),
];

/// A gallery picture, decoded.
pub fn gallery(index: usize) -> Option<RgbaImage> {
    let (_, bytes) = GALLERY.get(index)?;
    image::load_from_memory(bytes).ok().map(|img| img.to_rgba8())
}

/// A picture file chosen by the user, centre-cropped to a square.
pub fn from_file(path: &Path) -> Result<RgbaImage, String> {
    let size = fs::metadata(path).map_err(|e| e.to_string())?.len();
    if size > MAX_SOURCE_BYTES {
        return Err("That picture is too large (over 40 MB)".into());
    }
    let img = image::open(path).map_err(|_| "That file is not a picture this dashboard can read".to_string())?;
    Ok(square(&img))
}

/// Centre square of an image.
pub fn square(img: &DynamicImage) -> RgbaImage {
    let side = img.width().min(img.height()).max(1);
    let x = (img.width() - side.min(img.width())) / 2;
    let y = (img.height() - side.min(img.height())) / 2;
    img.crop_imm(x, y, side, side).to_rgba8()
}

fn png(img: &RgbaImage, side: u32) -> Result<Vec<u8>, String> {
    let scaled = if img.width() == side && img.height() == side {
        img.clone()
    } else {
        image::imageops::resize(img, side, side, FilterType::Lanczos3)
    };
    let mut out = Cursor::new(Vec::new());
    scaled.write_to(&mut out, ImageFormat::Png).map_err(|e| e.to_string())?;
    Ok(out.into_inner())
}

/// Lower-case SHA-1 of some bytes.
pub fn sha1_hex(bytes: &[u8]) -> String {
    Sha1::digest(bytes).iter().map(|b| format!("{b:02x}")).collect()
}

/// Replace `path` with `bytes` through a temporary file in the same folder.
fn write_atomic(path: &Path, bytes: &[u8]) -> Result<(), String> {
    let dir = path.parent().ok_or("no parent folder")?;
    let mut tmp = tempfile::NamedTempFile::new_in(dir).map_err(|e| e.to_string())?;
    std::io::Write::write_all(&mut tmp, bytes).map_err(|e| e.to_string())?;
    tmp.persist(path).map_err(|e| e.error.to_string())?;
    Ok(())
}

/// Where the dashboard keeps its large copy of a profile's picture.
pub fn display_copy(data_dir: &Path, xuid: &str) -> PathBuf {
    data_dir.join("gamerpics").join(format!("{xuid}.png"))
}

/// Make `picture` the profile's gamer picture: writes Xenia's two tiles
/// into `profile_dir` and the dashboard's large copy under `data_dir`.
///
/// A picture the profile already had that was not written by this
/// dashboard (its SHA-1 differs from `ours`) is first copied to
/// `data_dir/gamerpics/backup/<XUID>/`, once, so it is never lost.
/// Returns the SHA-1 of the new `tile_64.png`.
pub fn set(profile_dir: &Path, xuid: &str, picture: &RgbaImage, data_dir: &Path, ours: Option<&str>) -> Result<String, String> {
    if !profile_dir.is_dir() {
        return Err("The profile folder is missing".into());
    }
    let tile = profile_dir.join(TILE);
    if let Ok(existing) = fs::read(&tile)
        && ours != Some(sha1_hex(&existing).as_str())
    {
        let backup = data_dir.join("gamerpics").join("backup").join(xuid);
        if !backup.join(TILE).exists() {
            fs::create_dir_all(&backup).map_err(|e| e.to_string())?;
            for name in [TILE, TILE_SMALL] {
                let from = profile_dir.join(name);
                if from.is_file() {
                    fs::copy(&from, backup.join(name)).map_err(|e| format!("could not back up {name}: {e}"))?;
                }
            }
        }
    }
    let large = png(picture, 64)?;
    let small = png(picture, 32)?;
    let display = png(picture, DISPLAY)?;
    let copy = display_copy(data_dir, xuid);
    fs::create_dir_all(copy.parent().unwrap_or(data_dir)).map_err(|e| e.to_string())?;
    write_atomic(&copy, &display)?;
    write_atomic(&profile_dir.join(TILE_SMALL), &small)?;
    write_atomic(&tile, &large)?;
    Ok(sha1_hex(&large))
}

/// The profile's current picture for display, and whether it is the one
/// this dashboard wrote (`ours` = the SHA-1 recorded when it did). Uses the
/// large copy when the tile is still ours; otherwise the tile Xenia reads.
pub fn load(profile_dir: &Path, xuid: &str, data_dir: &Path, ours: Option<&str>) -> Option<(RgbaImage, bool)> {
    let tile = fs::read(profile_dir.join(TILE)).ok()?;
    let mine = ours == Some(sha1_hex(&tile).as_str());
    if mine
        && let Ok(bytes) = fs::read(display_copy(data_dir, xuid))
        && let Ok(img) = image::load_from_memory(&bytes)
    {
        return Some((img.to_rgba8(), true));
    }
    image::load_from_memory(&tile).ok().map(|img| (square(&img), mine))
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn gallery_pictures_decode_square() {
        for i in 0..GALLERY.len() {
            let img = gallery(i).expect("decodes");
            assert_eq!((img.width(), img.height()), (DISPLAY, DISPLAY), "{}", GALLERY[i].0);
        }
        assert!(gallery(GALLERY.len()).is_none());
    }

    #[test]
    fn square_crops_the_centre() {
        let mut img = RgbaImage::new(30, 10);
        img.put_pixel(15, 5, image::Rgba([255, 0, 0, 255]));
        let sq = square(&DynamicImage::ImageRgba8(img));
        assert_eq!((sq.width(), sq.height()), (10, 10));
        assert_eq!(sq.get_pixel(5, 5).0, [255, 0, 0, 255]);
    }

    #[test]
    fn set_writes_xenias_tiles_and_backs_up_a_foreign_picture_once() {
        let tmp = tempfile::tempdir().unwrap();
        let profile = tmp.path().join("profile");
        let data = tmp.path().join("data");
        fs::create_dir_all(&profile).unwrap();
        fs::write(profile.join(TILE), b"someone else's picture").unwrap();

        let first = set(&profile, "E000000000000001", &gallery(0).unwrap(), &data, None).unwrap();
        let tile = fs::read(profile.join(TILE)).unwrap();
        assert_eq!(sha1_hex(&tile), first);
        let decoded = image::load_from_memory(&tile).unwrap();
        assert_eq!((decoded.width(), decoded.height()), (64, 64));
        let small = image::load_from_memory(&fs::read(profile.join(TILE_SMALL)).unwrap()).unwrap();
        assert_eq!((small.width(), small.height()), (32, 32));
        let backup = data.join("gamerpics/backup/E000000000000001");
        assert_eq!(fs::read(backup.join(TILE)).unwrap(), b"someone else's picture");

        // Replacing our own picture leaves the backup alone.
        let second = set(&profile, "E000000000000001", &gallery(1).unwrap(), &data, Some(&first)).unwrap();
        assert_ne!(first, second);
        assert_eq!(fs::read(backup.join(TILE)).unwrap(), b"someone else's picture");

        // Ours → the large copy; after an outside change → the tile itself.
        let (img, mine) = load(&profile, "E000000000000001", &data, Some(&second)).unwrap();
        assert!(mine);
        assert_eq!(img.width(), DISPLAY);
        let (img, mine) = load(&profile, "E000000000000001", &data, Some(&first)).unwrap();
        assert!(!mine);
        assert_eq!(img.width(), 64);
    }

    #[test]
    fn no_tile_means_no_picture() {
        let tmp = tempfile::tempdir().unwrap();
        assert!(load(tmp.path(), "E000000000000001", tmp.path(), None).is_none());
    }
}
