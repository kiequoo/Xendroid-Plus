//! Xbox 360 Title ID handling.
//!
//! XEX2 header layout verified against Xenia's
//! `src/xenia/kernel/util/xex2_info.h` + `src/xenia/cpu/xex_module.cc`
//! (`XexModule::GetOptHeader`), and against live library data (2026-12-09:
//! Alan Wake's `default.xex` — exec-info value 0x1CF4 points at a clean
//! execution-info struct at *image_base* + 0x1CF4; the parsed Title ID
//! 4D530805 matches x360db's "Alan Wake" entry):
//!
//! - magic `'XEX2'` (big-endian) at 0x0
//! - `header_size`  u32be @ 0x8
//! - `header_count` u32be @ 0x14
//! - optional headers start at 0x18, each 8 bytes: `{ key u32be, value/offset u32be }`
//! - `XEX_HEADER_EXECUTION_INFO = 0x00040006`; since `key & 0xFF == 0x06`
//!   (neither 0x00 nor 0x01), the payload lives at **image base + offset**
//!   (`GetOptHeader`: `header + opt_header.offset`, where `header` is the
//!   start of the XEX image — *not* the 0x18 header table)
//! - execution info payload (`xex2_opt_execution_info`, size 0x18):
//!   `title_id` is a big-endian u32 at payload + 0xC
//!
//! All multi-byte fields in XEX headers are big-endian (`xe::be<uint32_t>`).

/// Optional-header key carrying the execution info payload.
pub const XEX_HEADER_EXECUTION_INFO: u32 = 0x0004_0006;

/// XEX2 magic ("XEX2" as big-endian u32).
pub const XEX2_MAGIC: u32 = 0x5845_5832;

/// Offset of `title_id` inside the execution-info payload.
const EXEC_INFO_TITLE_ID_OFFSET: usize = 0xC;

/// Parse the Title ID from a `default.xex`-style XEX2 image (prefix of the file).
///
/// Only the header region is required — callers should provide at least the
/// first few KiB. Returns `None` for non-XEX2 input or missing headers.
pub fn title_id_from_xex(bytes: &[u8]) -> Option<u32> {
    if bytes.len() < 0x18 {
        return None;
    }
    let magic = u32::from_be_bytes(bytes[0..4].try_into().ok()?);
    if magic != XEX2_MAGIC {
        return None;
    }
    let header_count =
        u32::from_be_bytes(bytes[0x14..0x18].try_into().ok()?) as usize;
    // Sanity cap: header_count * 8 bytes must fit in what we were given.
    let headers_end = 0x18usize.checked_add(header_count.checked_mul(8)?)?;
    if headers_end > bytes.len() {
        return None;
    }

    for i in 0..header_count {
        let base = 0x18 + i * 8;
        let key = u32::from_be_bytes(bytes[base..base + 4].try_into().ok()?);
        let value = u32::from_be_bytes(bytes[base + 4..base + 8].try_into().ok()?);
        if key != XEX_HEADER_EXECUTION_INFO {
            continue;
        }
        // key & 0xFF == 0x06 → payload at image base + value (offset);
        // verified against Xenia's GetOptHeader and a live default.xex.
        let payload = value as usize;
        let title_off = payload
            .checked_add(EXEC_INFO_TITLE_ID_OFFSET)?;
        if title_off + 4 > bytes.len() {
            return None;
        }
        let title_id = u32::from_be_bytes(bytes[title_off..title_off + 4].try_into().ok()?);
        if title_id != 0 {
            return Some(title_id);
        }
        return None;
    }
    None
}

/// The media ID (u32 at execution-info payload + 0x0) of a XEX2 image.
pub fn media_id_from_xex(bytes: &[u8]) -> Option<u32> {
    // Same header walk as the Title ID; the payload starts 0xC before it.
    title_id_from_xex(bytes)?;
    let header_count = u32::from_be_bytes(bytes[0x14..0x18].try_into().ok()?) as usize;
    (0..header_count).find_map(|i| {
        let base = 0x18 + i * 8;
        let key = u32::from_be_bytes(bytes.get(base..base + 4)?.try_into().ok()?);
        let at = u32::from_be_bytes(bytes.get(base + 4..base + 8)?.try_into().ok()?) as usize;
        (key == XEX_HEADER_EXECUTION_INFO)
            .then(|| bytes.get(at..at + 4).map(|b| u32::from_be_bytes(b.try_into().unwrap())))
            .flatten()
    })
}

/// True if `name` looks like a bare Xbox 360 Title ID (8 hex digits).
pub fn is_title_id_name(name: &str) -> bool {
    name.len() == 8 && name.chars().all(|c| c.is_ascii_hexdigit())
}

/// Normalize a Title ID to the conventional 8-digit uppercase hex form.
pub fn format_title_id(id: u32) -> String {
    format!("{:08X}", id)
}

#[cfg(test)]
pub(crate) mod tests {
    use super::*;

    /// Build a minimal synthetic XEX2 image containing an execution-info header.
    pub(crate) fn synthetic_xex(title_id: u32) -> Vec<u8> {
        // Layout: [xex2_header (0x18)] [1 optional header (8)] [payload @ 0x20].
        // The exec-info value is an offset from the *image base* (Xenia
        // `GetOptHeader`: `header + offset`; verified live against a real
        // default.xex), so the payload's absolute offset goes in verbatim.
        let payload_offset = 0x20u32;
        let mut buf = vec![0u8; 0x20 + 0x18];
        buf[0..4].copy_from_slice(b"XEX2");
        buf[0x8..0xC].copy_from_slice(&0x28u32.to_be_bytes()); // header_size
        buf[0x14..0x18].copy_from_slice(&1u32.to_be_bytes()); // header_count
        // optional header @ 0x18
        buf[0x18..0x1C].copy_from_slice(&XEX_HEADER_EXECUTION_INFO.to_be_bytes());
        buf[0x1C..0x20].copy_from_slice(&payload_offset.to_be_bytes());
        // payload @ 0x20: media_id, version, base_version, title_id
        buf[0x20..0x24].copy_from_slice(&0x12345678u32.to_be_bytes());
        buf[0x2C..0x30].copy_from_slice(&title_id.to_be_bytes());
        buf.truncate(0x30);
        buf
    }

    #[test]
    fn parses_media_id() {
        let mut img = synthetic_xex(0x4D53082D);
        img[0x20..0x24].copy_from_slice(&0x33FC_E762u32.to_be_bytes());
        assert_eq!(media_id_from_xex(&img), Some(0x33FC_E762));
        assert_eq!(media_id_from_xex(&img[..10]), None);
    }

    #[test]
    fn parses_title_id() {
        let img = synthetic_xex(0x415308A2);
        assert_eq!(title_id_from_xex(&img), Some(0x415308A2));
    }

    #[test]
    fn parses_title_id_with_payload_far_into_image() {
        // Real images place the exec-info payload far from the header table
        // (verified live 2026-12-09: Alan Wake's default.xex — val 0x1CF4,
        // Title ID 4D530805, confirmed against x360db). The offset is
        // relative to the *image base*, per Xenia's GetOptHeader.
        let payload_off = 0x100u32;
        let mut buf = vec![0u8; 0x100 + 0x18];
        buf[0..4].copy_from_slice(b"XEX2");
        buf[0x14..0x18].copy_from_slice(&1u32.to_be_bytes());
        buf[0x18..0x1C].copy_from_slice(&XEX_HEADER_EXECUTION_INFO.to_be_bytes());
        buf[0x1C..0x20].copy_from_slice(&payload_off.to_be_bytes());
        buf[0x10C..0x110].copy_from_slice(&0x4D530805u32.to_be_bytes());
        assert_eq!(title_id_from_xex(&buf), Some(0x4D530805));
    }

    #[test]
    fn rejects_wrong_magic() {
        let mut img = synthetic_xex(0x415308A2);
        img[0..4].copy_from_slice(b"XEX1");
        assert_eq!(title_id_from_xex(&img), None);
    }

    #[test]
    fn rejects_truncated() {
        let img = synthetic_xex(0x415308A2);
        assert_eq!(title_id_from_xex(&img[..10]), None);
    }

    #[test]
    fn rejects_missing_execution_info() {
        let mut img = synthetic_xex(0x415308A2);
        // overwrite the key with something else
        img[0x18..0x1C].copy_from_slice(&0xdeadbeefu32.to_be_bytes());
        assert_eq!(title_id_from_xex(&img), None);
    }

    #[test]
    fn title_id_name_detection() {
        assert!(is_title_id_name("415308A2"));
        assert!(is_title_id_name("415308a2"));
        assert!(!is_title_id_name("415308A"));
        assert!(!is_title_id_name("415308A2X"));
        assert!(!is_title_id_name("default"));
    }

    #[test]
    fn formats_title_id() {
        assert_eq!(format_title_id(0x415308A2), "415308A2");
        assert_eq!(format_title_id(0x1234), "00001234");
    }
}