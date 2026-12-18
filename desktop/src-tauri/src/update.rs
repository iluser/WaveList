//! Pembaruan desktop dari GitHub Releases repo iluser/WaveList.
//!
//! Rilis desktop memakai tag `desktop-vX.Y.Z` (terpisah dari rilis
//! Android `vX.Y.Z`). check_update memilih tag desktop tertinggi yang
//! lebih baru dari versi aplikasi dan asset sesuai OS (Windows:
//! installer NSIS *.exe; Linux: *.AppImage). download_update mengunduh
//! ke folder Downloads pengguna dan memverifikasi SHA-256 terhadap
//! digest API GitHub bila tersedia; pemasangan tetap dikonfirmasi
//! pengguna lewat installer sistem (open_path).

use std::fs::{self, File};
use std::io::{Read, Write};
use std::path::{Path, PathBuf};

use serde_json::{json, Value};
use sha2::{Digest, Sha256};

use crate::util::http;

const RELEASES_URL: &str =
    "https://api.github.com/repos/iluser/WaveList/releases?per_page=20";

pub fn app_version() -> &'static str {
    env!("CARGO_PKG_VERSION")
}

/// "desktop-v0.2.1" -> [0,2,1]; tag lain (rilis Android) -> None.
fn parse_desktop_tag(tag: &str) -> Option<[u64; 3]> {
    let rest = tag.trim().strip_prefix("desktop-v")?;
    let mut parts = rest.split('.');
    let mut out = [0u64; 3];
    for slot in out.iter_mut() {
        let p = parts.next()?;
        // Toleransi akhiran seperti "1-beta": ambil digit awalnya.
        let digits: String = p.chars().take_while(|c| c.is_ascii_digit()).collect();
        if digits.is_empty() {
            return None;
        }
        *slot = digits.parse().ok()?;
    }
    Some(out)
}

fn parse_version(v: &str) -> [u64; 3] {
    parse_desktop_tag(&format!("desktop-v{v}")).unwrap_or([0, 0, 0])
}

fn asset_suffix() -> &'static str {
    if cfg!(target_os = "windows") {
        ".exe"
    } else {
        ".appimage"
    }
}

fn fetch_releases() -> Result<Vec<Value>, String> {
    let resp = http()
        .get(RELEASES_URL)
        .header("User-Agent", format!("WaveList-Desktop/{}", app_version()))
        .header("Accept", "application/vnd.github+json")
        .send()
        .map_err(|e| format!("cek pembaruan: {e}"))?;
    let status = resp.status();
    if !status.is_success() {
        return Err(format!("GitHub balas HTTP {status} saat cek pembaruan"));
    }
    let value: Value = resp.json().map_err(|e| format!("respons GitHub: {e}"))?;
    Ok(value.as_array().cloned().unwrap_or_default())
}

/// Info pembaruan bila ada rilis desktop lebih baru dengan asset untuk
/// OS ini; None bila sudah terbaru / belum ada rilis desktop.
pub fn check_update() -> Result<Option<Value>, String> {
    let current = parse_version(app_version());
    let suffix = asset_suffix();
    let mut best: Option<([u64; 3], Value)> = None;
    for release in fetch_releases()? {
        if release.get("draft").and_then(|v| v.as_bool()) == Some(true) {
            continue;
        }
        let Some(tag) = release.get("tag_name").and_then(|v| v.as_str()) else {
            continue;
        };
        let Some(version) = parse_desktop_tag(tag) else { continue };
        if version <= current {
            continue;
        }
        let assets = release
            .get("assets")
            .and_then(|v| v.as_array())
            .cloned()
            .unwrap_or_default();
        let Some(asset) = assets.iter().find(|a| {
            a.get("name")
                .and_then(|n| n.as_str())
                .map(|n| n.to_ascii_lowercase().ends_with(suffix))
                .unwrap_or(false)
        }) else {
            continue;
        };
        let info = json!({
            "available": true,
            "currentVersion": app_version(),
            "version": format!("{}.{}.{}", version[0], version[1], version[2]),
            "tag": tag,
            "notes": release.get("body").and_then(|v| v.as_str()).unwrap_or(""),
            "assetName": asset.get("name").and_then(|v| v.as_str()).unwrap_or(""),
            "assetUrl": asset.get("browser_download_url").and_then(|v| v.as_str()).unwrap_or(""),
            "size": asset.get("size").and_then(|v| v.as_u64()).unwrap_or(0),
            "digest": asset.get("digest").cloned().unwrap_or(Value::Null),
        });
        if best.as_ref().map(|(v, _)| version > *v).unwrap_or(true) {
            best = Some((version, info));
        }
    }
    Ok(best.map(|(_, info)| info))
}

/// Digest+ukuran asset dari API GitHub (dicocokkan per URL unduhan),
/// untuk verifikasi sesudah unduh. None bila tidak ketemu / API gagal
/// — unduhan tetap jalan, hanya tanpa verifikasi digest.
fn lookup_asset(asset_url: &str) -> Option<(Option<String>, Option<u64>)> {
    for release in fetch_releases().ok()? {
        let assets = release.get("assets")?.as_array()?;
        for asset in assets {
            if asset.get("browser_download_url").and_then(|v| v.as_str()) == Some(asset_url) {
                let digest = asset
                    .get("digest")
                    .and_then(|v| v.as_str())
                    .map(|s| s.to_string());
                let size = asset.get("size").and_then(|v| v.as_u64());
                return Some((digest, size));
            }
        }
    }
    None
}

/// Unduh installer ke `downloads_dir`, verifikasi ukuran + SHA-256
/// bila digest GitHub tersedia. Mengembalikan path file final.
pub fn download_update(
    downloads_dir: &Path,
    asset_url: &str,
    asset_name: &str,
) -> Result<String, String> {
    // Hanya unduh dari GitHub resmi; URL dari check_update selalu
    // github.com/.../releases/download/... yang redirect ke CDN
    // githubusercontent.com (diikuti reqwest).
    let host_ok = asset_url.starts_with("https://github.com/iluser/WaveList/")
        || asset_url.starts_with("https://objects.githubusercontent.com/");
    if !host_ok {
        return Err("URL pembaruan bukan dari repo resmi WaveList".to_string());
    }
    let file_name = Path::new(asset_name)
        .file_name()
        .map(|n| n.to_string_lossy().into_owned())
        .filter(|n| !n.is_empty())
        .ok_or_else(|| "nama asset tidak valid".to_string())?;
    fs::create_dir_all(downloads_dir)
        .map_err(|e| format!("buat folder Downloads: {e}"))?;
    let dest: PathBuf = downloads_dir.join(&file_name);
    let part: PathBuf = downloads_dir.join(format!("{file_name}.part"));

    let (digest, expected_size) = lookup_asset(asset_url).unwrap_or((None, None));

    let mut resp = http()
        .get(asset_url)
        .header("User-Agent", format!("WaveList-Desktop/{}", app_version()))
        .send()
        .map_err(|e| format!("unduh pembaruan: {e}"))?;
    let status = resp.status();
    if !status.is_success() {
        return Err(format!("unduh pembaruan: HTTP {status}"));
    }
    let mut file = File::create(&part).map_err(|e| format!("tulis installer: {e}"))?;
    let mut hasher = Sha256::new();
    let mut written: u64 = 0;
    let mut buf = [0u8; 128 * 1024];
    loop {
        let n = resp.read(&mut buf).map_err(|e| format!("unduh pembaruan: {e}"))?;
        if n == 0 {
            break;
        }
        file.write_all(&buf[..n]).map_err(|e| format!("tulis installer: {e}"))?;
        hasher.update(&buf[..n]);
        written += n as u64;
    }
    file.sync_all().ok();
    drop(file);

    if let Some(size) = expected_size {
        if written != size {
            let _ = fs::remove_file(&part);
            return Err(format!(
                "ukuran installer tidak cocok ({written} dari {size} byte) — unduhan dibuang"
            ));
        }
    }
    if let Some(digest) = digest {
        if let Some(want) = digest.strip_prefix("sha256:") {
            let got: String = hasher
                .finalize()
                .iter()
                .map(|b| format!("{b:02x}"))
                .collect();
            if !got.eq_ignore_ascii_case(want.trim()) {
                let _ = fs::remove_file(&part);
                return Err(
                    "SHA-256 installer tidak cocok dengan digest GitHub — unduhan dibuang"
                        .to_string(),
                );
            }
        }
    }
    fs::rename(&part, &dest).map_err(|e| format!("finalisasi installer: {e}"))?;
    // AppImage harus executable sebelum dibuka.
    #[cfg(unix)]
    {
        use std::os::unix::fs::PermissionsExt;
        if file_name.to_ascii_lowercase().ends_with(".appimage") {
            let _ = fs::set_permissions(&dest, fs::Permissions::from_mode(0o755));
        }
    }
    Ok(dest.to_string_lossy().into_owned())
}

/// Buka file dengan aplikasi bawaan OS (installer NSIS / AppImage /
/// file manager). Tidak menunggu prosesnya selesai.
pub fn open_path(path: &str) -> Result<(), String> {
    #[cfg(target_os = "windows")]
    let mut cmd = {
        let mut c = std::process::Command::new("cmd");
        c.args(["/C", "start", "", path]);
        c
    };
    #[cfg(target_os = "macos")]
    let mut cmd = {
        let mut c = std::process::Command::new("open");
        c.arg(path);
        c
    };
    #[cfg(not(any(target_os = "windows", target_os = "macos")))]
    let mut cmd = {
        let mut c = std::process::Command::new("xdg-open");
        c.arg(path);
        c
    };
    cmd.spawn()
        .map(|_| ())
        .map_err(|e| format!("buka {path}: {e}"))
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn desktop_tag_parsing() {
        assert_eq!(parse_desktop_tag("desktop-v0.2.1"), Some([0, 2, 1]));
        assert_eq!(parse_desktop_tag("desktop-v1.0.0"), Some([1, 0, 0]));
        assert_eq!(parse_desktop_tag("v0.7.2"), None);
        assert_eq!(parse_desktop_tag("desktop-v0.2"), None);
        assert!(parse_desktop_tag("desktop-v0.2.0") > parse_desktop_tag("desktop-v0.1.9"));
    }
}
