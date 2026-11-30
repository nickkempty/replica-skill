//! Relay core: the photo library on disk, the HTTP endpoint the phone uploads to,
//! and the pairing link shown as a QR code.

use serde::{Deserialize, Serialize};
use std::collections::HashMap;
use std::fmt;
use std::fs;
use std::io::{self, Cursor, Read};
use std::net::Ipv4Addr;
use std::path::{Path, PathBuf};
use std::sync::Arc;
use std::thread;
use std::time::UNIX_EPOCH;

pub mod convert;

pub const DEFAULT_PORT: u16 = 47800;
pub const MAX_UPLOAD: usize = 200 * 1024 * 1024;
pub const CATEGORIES: [&str; 5] = ["งาน", "ใบเสร็จ", "ไวท์บอร์ด", "ส่วนตัว", "ภาพหน้าจอ"];
const IMAGE_EXTS: [&str; 8] = ["jpg", "jpeg", "png", "webp", "gif", "heic", "heif", "bmp"];

#[derive(Debug)]
pub enum RelayError {
    UnknownCategory(String),
    NotAnImage(String),
    OutsideLibrary,
    Io(io::Error),
}

impl fmt::Display for RelayError {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        match self {
            RelayError::UnknownCategory(c) => write!(f, "ไม่มีหมวด \"{c}\""),
            RelayError::NotAnImage(n) => write!(f, "\"{n}\" ไม่ใช่ไฟล์รูป"),
            RelayError::OutsideLibrary => write!(f, "ไฟล์นี้ไม่ได้อยู่ในคลัง Relay"),
            RelayError::Io(e) => write!(f, "{e}"),
        }
    }
}

impl std::error::Error for RelayError {}

impl From<io::Error> for RelayError {
    fn from(e: io::Error) -> Self {
        RelayError::Io(e)
    }
}

#[derive(Debug, Clone, Serialize, PartialEq)]
pub struct Photo {
    pub path: String,
    pub name: String,
    pub category: String,
    pub received_ms: u64,
    pub size: u64,
}

pub struct SaveOutcome {
    pub photo: Photo,
    /// false when the exact same file was already in the library (a retried upload).
    pub created: bool,
}

/// Photos live in `<root>/<category>/<file>`; the folders are the source of truth.
pub struct Library {
    root: PathBuf,
}

impl Library {
    pub fn open(root: impl Into<PathBuf>) -> io::Result<Self> {
        let root = root.into();
        for c in CATEGORIES {
            fs::create_dir_all(root.join(c))?;
        }
        Ok(Library { root })
    }

    pub fn root(&self) -> &Path {
        &self.root
    }

    pub fn save(&self, category: &str, name: &str, bytes: &[u8]) -> Result<SaveOutcome, RelayError> {
        let category = validate_category(category)?;
        let name = sanitize_name(name);
        if !is_image_name(&name) {
            return Err(RelayError::NotAnImage(name));
        }
        let dir = self.root.join(category);
        fs::create_dir_all(&dir)?;
        let (stem, ext) = split_ext(&name);
        let mut target = dir.join(&name);
        let mut n = 1;
        while target.exists() {
            if fs::metadata(&target)?.len() == bytes.len() as u64 && fs::read(&target)? == bytes {
                return Ok(SaveOutcome { photo: self.photo_at(&target)?, created: false });
            }
            n += 1;
            target = dir.join(format!("{stem} ({n}).{ext}"));
        }
        let tmp = dir.join(format!(".{}.part", target.file_name().unwrap().to_string_lossy()));
        fs::write(&tmp, bytes)?;
        fs::rename(&tmp, &target)?;
        Ok(SaveOutcome { photo: self.photo_at(&target)?, created: true })
    }

    /// Every photo in the library, newest first.
    pub fn list(&self) -> Vec<Photo> {
        let mut out = Vec::new();
        for c in CATEGORIES {
            let Ok(entries) = fs::read_dir(self.root.join(c)) else { continue };
            for e in entries.flatten() {
                let name = e.file_name().to_string_lossy().to_string();
                if name.starts_with('.') || !is_image_name(&name) {
                    continue;
                }
                if let Ok(p) = self.photo_at(&e.path()) {
                    out.push(p);
                }
            }
        }
        out.sort_by(|a, b| b.received_ms.cmp(&a.received_ms).then(a.name.cmp(&b.name)));
        out
    }

    pub fn move_to(&self, path: &Path, category: &str) -> Result<Photo, RelayError> {
        let category = validate_category(category)?;
        self.ensure_inside(path)?;
        let name = path.file_name().ok_or(RelayError::OutsideLibrary)?.to_string_lossy().to_string();
        let dir = self.root.join(category);
        if path.parent() == Some(dir.as_path()) {
            return self.photo_at(path);
        }
        let (stem, ext) = split_ext(&name);
        let mut target = dir.join(&name);
        let mut n = 1;
        while target.exists() {
            n += 1;
            target = dir.join(format!("{stem} ({n}).{ext}"));
        }
        fs::rename(path, &target)?;
        self.photo_at(&target)
    }

    /// Rejects paths that resolve outside the library (the UI only ever sends library paths).
    pub fn ensure_inside(&self, path: &Path) -> Result<(), RelayError> {
        let root = fs::canonicalize(&self.root)?;
        let p = fs::canonicalize(path).map_err(|_| RelayError::OutsideLibrary)?;
        if p.starts_with(&root) && p != root {
            Ok(())
        } else {
            Err(RelayError::OutsideLibrary)
        }
    }

    fn photo_at(&self, path: &Path) -> Result<Photo, RelayError> {
        let meta = fs::metadata(path)?;
        let received_ms = meta
            .modified()
            .ok()
            .and_then(|t| t.duration_since(UNIX_EPOCH).ok())
            .map(|d| d.as_millis() as u64)
            .unwrap_or(0);
        let category = path
            .parent()
            .and_then(|p| p.file_name())
            .map(|s| s.to_string_lossy().to_string())
            .unwrap_or_default();
        Ok(Photo {
            path: path.to_string_lossy().to_string(),
            name: path.file_name().map(|s| s.to_string_lossy().to_string()).unwrap_or_default(),
            category,
            received_ms,
            size: meta.len(),
        })
    }
}

fn validate_category(c: &str) -> Result<&'static str, RelayError> {
    CATEGORIES
        .iter()
        .find(|k| **k == c)
        .copied()
        .ok_or_else(|| RelayError::UnknownCategory(c.to_string()))
}

fn split_ext(name: &str) -> (String, String) {
    match name.rsplit_once('.') {
        Some((s, e)) if !s.is_empty() => (s.to_string(), e.to_string()),
        _ => (name.to_string(), String::new()),
    }
}

pub fn is_image_name(name: &str) -> bool {
    let ext = split_ext(name).1.to_ascii_lowercase();
    IMAGE_EXTS.contains(&ext.as_str())
}

/// Makes a phone-supplied file name safe to use as a Windows file name.
pub fn sanitize_name(raw: &str) -> String {
    let base = raw.rsplit(['/', '\\']).next().unwrap_or("");
    let cleaned: String = base
        .chars()
        .map(|c| if c.is_control() || "<>:\"/\\|?*".contains(c) { '_' } else { c })
        .take(120)
        .collect();
    let cleaned = cleaned.trim().trim_matches('.').trim().to_string();
    if cleaned.is_empty() {
        return "photo.jpg".into();
    }
    let (stem, _) = split_ext(&cleaned);
    const RESERVED: [&str; 22] = [
        "CON", "PRN", "AUX", "NUL", "COM1", "COM2", "COM3", "COM4", "COM5", "COM6", "COM7", "COM8",
        "COM9", "LPT1", "LPT2", "LPT3", "LPT4", "LPT5", "LPT6", "LPT7", "LPT8", "LPT9",
    ];
    if RESERVED.contains(&stem.to_ascii_uppercase().as_str()) {
        format!("_{cleaned}")
    } else {
        cleaned
    }
}

// ---------- config & pairing ----------

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq)]
pub struct Config {
    pub port: u16,
    pub token: String,
}

impl Config {
    pub fn load_or_create(path: &Path) -> io::Result<Config> {
        if let Ok(s) = fs::read_to_string(path) {
            if let Ok(c) = serde_json::from_str::<Config>(&s) {
                if c.token.len() >= 32 {
                    return Ok(c);
                }
            }
        }
        let c = Config { port: DEFAULT_PORT, token: new_token() };
        if let Some(dir) = path.parent() {
            fs::create_dir_all(dir)?;
        }
        fs::write(path, serde_json::to_string_pretty(&c).expect("config serializes"))?;
        Ok(c)
    }
}

pub fn new_token() -> String {
    let mut b = [0u8; 24];
    getrandom::getrandom(&mut b).expect("OS random source");
    b.iter().map(|x| format!("{x:02x}")).collect()
}

pub fn pc_name() -> String {
    std::env::var("COMPUTERNAME")
        .or_else(|_| std::env::var("HOSTNAME"))
        .unwrap_or_else(|_| "PC".into())
}

/// Tailscale hands out addresses from 100.64.0.0/10.
pub fn is_tailscale(ip: Ipv4Addr) -> bool {
    let o = ip.octets();
    o[0] == 100 && (o[1] & 0xC0) == 64
}

/// IPv4 addresses the phone can try, Tailscale first (works from anywhere), then LAN.
pub fn candidate_hosts() -> Vec<String> {
    let mut ips: Vec<Ipv4Addr> = if_addrs::get_if_addrs()
        .unwrap_or_default()
        .into_iter()
        .filter_map(|i| match i.ip() {
            std::net::IpAddr::V4(v4) if !v4.is_loopback() && !v4.is_link_local() => Some(v4),
            _ => None,
        })
        .collect();
    ips.sort_by_key(|ip| (!is_tailscale(*ip), *ip));
    ips.dedup();
    ips.into_iter().map(|ip| ip.to_string()).collect()
}

fn pct(s: &str) -> String {
    s.bytes()
        .map(|b| match b {
            b'A'..=b'Z' | b'a'..=b'z' | b'0'..=b'9' | b'-' | b'.' | b'_' | b'~' => (b as char).to_string(),
            _ => format!("%{b:02X}"),
        })
        .collect()
}

pub fn pairing_uri(hosts: &[String], port: u16, token: &str, name: &str) -> String {
    format!(
        "relay://pair?h={}&p={port}&t={}&n={}",
        pct(&hosts.join(",")),
        pct(token),
        pct(name)
    )
}

pub fn qr_svg(data: &str) -> String {
    use qrcode::render::svg;
    qrcode::QrCode::new(data.as_bytes())
        .map(|code| {
            code.render::<svg::Color>()
                .min_dimensions(240, 240)
                .quiet_zone(true)
                .dark_color(svg::Color("#1d1d1f"))
                .light_color(svg::Color("#ffffff"))
                .build()
        })
        .unwrap_or_default()
}

// ---------- HTTP server ----------

pub fn bind(port: u16) -> io::Result<tiny_http::Server> {
    tiny_http::Server::http(("0.0.0.0", port)).map_err(|e| io::Error::new(io::ErrorKind::AddrInUse, e.to_string()))
}

/// Serves `GET /api/ping` and `POST /api/upload?category=..&name=..` on its own thread.
/// `on_photo` runs for every newly stored photo (not for duplicate retries).
pub fn serve<F>(server: tiny_http::Server, lib: Arc<Library>, token: String, pc: String, on_photo: F) -> thread::JoinHandle<()>
where
    F: Fn(Photo) + Send + 'static,
{
    thread::spawn(move || {
        for mut req in server.incoming_requests() {
            let resp = handle(&mut req, &lib, &token, &pc, &on_photo);
            let _ = req.respond(resp);
        }
    })
}

type Resp = tiny_http::Response<Cursor<Vec<u8>>>;

fn json(code: u16, v: serde_json::Value) -> Resp {
    tiny_http::Response::from_data(v.to_string().into_bytes())
        .with_status_code(code)
        .with_header(tiny_http::Header::from_bytes("Content-Type", "application/json; charset=utf-8").unwrap())
}

fn authorized(req: &tiny_http::Request, token: &str) -> bool {
    let expected = format!("Bearer {token}");
    req.headers().iter().any(|h| {
        h.field.equiv("Authorization") && {
            let got = h.value.as_str().as_bytes();
            let want = expected.as_bytes();
            got.len() == want.len() && got.iter().zip(want).fold(0u8, |acc, (a, b)| acc | (a ^ b)) == 0
        }
    })
}

fn handle(req: &mut tiny_http::Request, lib: &Library, token: &str, pc: &str, on_photo: &dyn Fn(Photo)) -> Resp {
    use serde_json::json;
    use tiny_http::Method;
    let url = req.url().to_string();
    let (path, query) = url.split_once('?').unwrap_or((url.as_str(), ""));
    if !authorized(req, token) {
        return json(401, json!({"error": "unauthorized"}));
    }
    match (req.method().clone(), path) {
        // `hosts` lets a phone paired before Tailscale was set up learn the Tailscale address later.
        (Method::Get, "/api/ping") => json(
            200,
            json!({"app": "relay", "name": pc, "categories": CATEGORIES, "hosts": candidate_hosts()}),
        ),
        (Method::Post, "/api/upload") => {
            let q: HashMap<String, String> = form_urlencoded::parse(query.as_bytes()).into_owned().collect();
            let category = q.get("category").cloned().unwrap_or_else(|| CATEGORIES[0].to_string());
            let name = q.get("name").cloned().unwrap_or_else(|| "photo.jpg".to_string());
            if req.body_length().is_some_and(|n| n > MAX_UPLOAD) {
                return json(413, json!({"error": "file too large"}));
            }
            let mut body = Vec::new();
            if req.as_reader().take(MAX_UPLOAD as u64 + 1).read_to_end(&mut body).is_err() {
                return json(400, json!({"error": "upload interrupted"}));
            }
            if body.len() > MAX_UPLOAD {
                return json(413, json!({"error": "file too large"}));
            }
            if body.is_empty() {
                return json(400, json!({"error": "empty file"}));
            }
            match lib.save(&category, &name, &body) {
                Ok(out) => {
                    if out.created {
                        on_photo(out.photo.clone());
                    }
                    json(200, serde_json::to_value(&out.photo).unwrap())
                }
                Err(e) => json(400, json!({"error": e.to_string()})),
            }
        }
        _ => json(404, json!({"error": "not found"})),
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::sync::mpsc;

    #[test]
    fn sanitizes_names() {
        assert_eq!(sanitize_name("../../evil.jpg"), "evil.jpg");
        assert_eq!(sanitize_name("C:\\x\\a:b?.png"), "a_b_.png");
        assert_eq!(sanitize_name("con.jpg"), "_con.jpg");
        assert_eq!(sanitize_name("  ..  "), "photo.jpg");
        assert_eq!(sanitize_name("ใบเสร็จ กาแฟ.jpg"), "ใบเสร็จ กาแฟ.jpg");
    }

    #[test]
    fn save_dedupes_and_renames() {
        let dir = tempfile::tempdir().unwrap();
        let lib = Library::open(dir.path()).unwrap();
        let a = lib.save("งาน", "IMG_1.jpg", b"one").unwrap();
        assert!(a.created);
        let again = lib.save("งาน", "IMG_1.jpg", b"one").unwrap();
        assert!(!again.created, "identical retry is not stored twice");
        let b = lib.save("งาน", "IMG_1.jpg", b"two").unwrap();
        assert!(b.created);
        assert_eq!(b.photo.name, "IMG_1 (2).jpg");
        assert_eq!(lib.list().len(), 2);
        assert!(matches!(lib.save("ไม่มี", "a.jpg", b"x"), Err(RelayError::UnknownCategory(_))));
        assert!(matches!(lib.save("งาน", "a.exe", b"x"), Err(RelayError::NotAnImage(_))));
    }

    #[test]
    fn move_stays_inside_library() {
        let dir = tempfile::tempdir().unwrap();
        let lib = Library::open(dir.path().join("lib")).unwrap();
        let p = lib.save("งาน", "a.jpg", b"x").unwrap().photo;
        let moved = lib.move_to(Path::new(&p.path), "ใบเสร็จ").unwrap();
        assert_eq!(moved.category, "ใบเสร็จ");
        let outside = dir.path().join("outside.jpg");
        fs::write(&outside, b"x").unwrap();
        assert!(matches!(lib.move_to(&outside, "งาน"), Err(RelayError::OutsideLibrary)));
    }

    #[test]
    fn pairing_uri_is_parseable() {
        let uri = pairing_uri(&["100.101.1.2".into(), "192.168.1.5".into()], 47800, "abc", "WORK PC");
        assert_eq!(uri, "relay://pair?h=100.101.1.2%2C192.168.1.5&p=47800&t=abc&n=WORK%20PC");
        assert!(qr_svg(&uri).starts_with("<?xml"));
        assert!(is_tailscale("100.64.0.1".parse().unwrap()));
        assert!(!is_tailscale("100.128.0.1".parse().unwrap()));
    }

    #[test]
    fn server_accepts_authorized_uploads_only() {
        let dir = tempfile::tempdir().unwrap();
        let lib = Arc::new(Library::open(dir.path()).unwrap());
        let server = tiny_http::Server::http("127.0.0.1:0").unwrap();
        let port = server.server_addr().to_ip().unwrap().port();
        let (tx, rx) = mpsc::channel();
        serve(server, lib.clone(), "secret".into(), "TEST".into(), move |p| tx.send(p).unwrap());
        let base = format!("http://127.0.0.1:{port}");

        let denied = ureq::get(&format!("{base}/api/ping")).call();
        assert!(matches!(denied, Err(ureq::Error::Status(401, _))));

        let ping: serde_json::Value = ureq::get(&format!("{base}/api/ping"))
            .set("Authorization", "Bearer secret")
            .call()
            .unwrap()
            .into_string()
            .map(|s| serde_json::from_str(&s).unwrap())
            .unwrap();
        assert_eq!(ping["name"], "TEST");
        assert!(ping["hosts"].is_array());

        let url = format!("{base}/api/upload?category=%E0%B9%83%E0%B8%9A%E0%B9%80%E0%B8%AA%E0%B8%A3%E0%B9%87%E0%B8%88&name=r.jpg");
        let r = ureq::post(&url).set("Authorization", "Bearer secret").send_bytes(b"jpegbytes").unwrap();
        assert_eq!(r.status(), 200);
        let got = rx.recv_timeout(std::time::Duration::from_secs(2)).unwrap();
        assert_eq!(got.category, "ใบเสร็จ");
        assert_eq!(fs::read(&got.path).unwrap(), b"jpegbytes");

        // a retry of the same file succeeds without a second notification
        ureq::post(&url).set("Authorization", "Bearer secret").send_bytes(b"jpegbytes").unwrap();
        assert!(rx.recv_timeout(std::time::Duration::from_millis(300)).is_err());

        let bad = ureq::post(&format!("{base}/api/upload?category=x&name=a.jpg"))
            .set("Authorization", "Bearer secret")
            .send_bytes(b"x");
        assert!(matches!(bad, Err(ureq::Error::Status(400, _))));
    }
}
