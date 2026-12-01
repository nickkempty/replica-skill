//! File conversion: which formats a file can become (the wheel's slices) and doing it.
//! Images convert in-process with the `image` crate; video and audio go through ffmpeg.

use serde::Serialize;
use std::io::{BufRead, BufReader};
use std::path::{Path, PathBuf};
use std::process::{Command, Stdio};

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize)]
#[serde(rename_all = "lowercase")]
pub enum Kind {
    Image,
    Video,
    Audio,
    Pdf,
    Unknown,
}

/// The external engines conversion can use. `pdfium` is the path to the pdfium library file.
#[derive(Debug, Clone)]
pub struct Tools {
    pub ffmpeg: PathBuf,
    pub pdfium: Option<PathBuf>,
}

#[derive(Debug, Clone, Serialize, PartialEq)]
pub struct Target {
    /// Stable id sent back by the UI, e.g. "mp4_720".
    pub id: &'static str,
    /// Big label on the slice, e.g. "MP4".
    pub label: &'static str,
    /// Small second line, e.g. "720p".
    pub sub: &'static str,
    pub ext: &'static str,
}

const fn t(id: &'static str, label: &'static str, sub: &'static str, ext: &'static str) -> Target {
    Target { id, label, sub, ext }
}

// Clockwise from the top, as on the wheel.
const IMAGE_TARGETS: [Target; 8] = [
    t("png", "PNG", "", "png"),
    t("jpg", "JPG", "", "jpg"),
    t("webp", "WEBP", "", "webp"),
    t("pdf", "PDF", "", "pdf"),
    t("tiff", "TIFF", "", "tiff"),
    t("bmp", "BMP", "", "bmp"),
    t("ico", "ICO", "", "ico"),
    t("jpg70", "JPG", "70%", "jpg"),
];

const VIDEO_TARGETS: [Target; 8] = [
    t("mp4", "MP4", "", "mp4"),
    t("mp4_720", "MP4", "720p", "mp4"),
    t("webm", "WEBM", "", "webm"),
    t("mov", "MOV", "", "mov"),
    t("gif", "GIF", "", "gif"),
    t("mp3", "MP3", "", "mp3"),
    t("mkv", "MKV", "", "mkv"),
    t("avi", "AVI", "", "avi"),
];

const PDF_TARGETS: [Target; 6] = [
    t("jpg", "JPG", "", "jpg"),
    t("png", "PNG", "", "png"),
    t("webp", "WEBP", "", "webp"),
    t("tiff", "TIFF", "", "tiff"),
    t("bmp", "BMP", "", "bmp"),
    t("jpg70", "JPG", "70%", "jpg"),
];

const AUDIO_TARGETS: [Target; 6] = [
    t("mp3", "MP3", "", "mp3"),
    t("m4a", "M4A", "", "m4a"),
    t("wav", "WAV", "", "wav"),
    t("ogg", "OGG", "", "ogg"),
    t("flac", "FLAC", "", "flac"),
    t("opus", "OPUS", "", "opus"),
];

fn ext_of(path: &Path) -> String {
    path.extension().map(|e| e.to_string_lossy().to_ascii_lowercase()).unwrap_or_default()
}

pub fn kind_of(path: &Path) -> Kind {
    match ext_of(path).as_str() {
        "jpg" | "jpeg" | "png" | "webp" | "gif" | "bmp" | "ico" | "tif" | "tiff" | "heic" | "heif" | "avif" => {
            Kind::Image
        }
        "mp4" | "mov" | "m4v" | "mkv" | "webm" | "avi" | "wmv" | "flv" | "3gp" | "3g2" | "mts" | "m2ts" | "ts" | "mpg"
        | "mpeg" | "ogv" | "f4v" | "asf" => Kind::Video,
        "mp3" | "m4a" | "m4b" | "aac" | "wav" | "ogg" | "oga" | "opus" | "flac" | "wma" | "amr" | "aif" | "aiff"
        | "caf" | "mka" | "ac3" => Kind::Audio,
        "pdf" => Kind::Pdf,
        _ => Kind::Unknown,
    }
}

/// The slices for this file. A slice that would produce the identical format is left out.
pub fn targets_for(path: &Path) -> Vec<Target> {
    let src = ext_of(path);
    let same = |t: &Target| t.sub.is_empty() && (t.ext == src || (t.ext == "jpg" && src == "jpeg") || (t.ext == "tiff" && src == "tif"));
    let list: &[Target] = match kind_of(path) {
        Kind::Image => &IMAGE_TARGETS,
        Kind::Video => &VIDEO_TARGETS,
        Kind::Audio => &AUDIO_TARGETS,
        Kind::Pdf => &PDF_TARGETS,
        Kind::Unknown => &[],
    };
    list.iter().filter(|t| !same(t)).cloned().collect()
}

pub fn find_target(path: &Path, id: &str) -> Option<Target> {
    targets_for(path).into_iter().find(|t| t.id == id)
}

/// `clip.mov` + MP3 → `clip.mp3`; `clip.mp4` + MP4 720p → `clip 720p.mp4`; never overwrites.
pub fn output_path(src: &Path, target: &Target) -> PathBuf {
    let dir = src.parent().map(Path::to_path_buf).unwrap_or_default();
    let stem = src.file_stem().map(|s| s.to_string_lossy().to_string()).unwrap_or_else(|| "file".into());
    let base = if target.sub.is_empty() {
        stem
    } else {
        let tag: String = target.sub.chars().filter(|c| c.is_alphanumeric()).collect();
        format!("{stem} {tag}")
    };
    let mut out = dir.join(format!("{base}.{}", target.ext));
    let mut n = 1;
    while out.exists() {
        n += 1;
        out = dir.join(format!("{base} ({n}).{}", target.ext));
    }
    out
}

#[derive(Debug)]
pub struct ConvertError(pub String);

impl std::fmt::Display for ConvertError {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        f.write_str(&self.0)
    }
}
impl std::error::Error for ConvertError {}

fn err(msg: impl Into<String>) -> ConvertError {
    ConvertError(msg.into())
}

/// Converts `src` to `target`, writing to `out`. `ffmpeg` is used for video/audio and for
/// images the image crate cannot read (e.g. HEIC). `progress` receives 0.0..=1.0.
pub fn convert(src: &Path, target: &Target, out: &Path, ffmpeg: &Path, progress: &mut dyn FnMut(f32)) -> Result<(), ConvertError> {
    let result = match kind_of(src) {
        Kind::Image => convert_image(src, target, out, ffmpeg),
        Kind::Video | Kind::Audio => run_ffmpeg(ffmpeg, &ffmpeg_args(src, target, out), progress),
        Kind::Pdf => Err(err("ใช้ convert_all สำหรับ PDF")),
        Kind::Unknown => Err(err("ไฟล์ชนิดนี้ยังแปลงไม่ได้")),
    };
    if result.is_err() {
        let _ = std::fs::remove_file(out);
    } else {
        progress(1.0);
    }
    result
}

fn convert_image(src: &Path, target: &Target, out: &Path, ffmpeg: &Path) -> Result<(), ConvertError> {

    let img = match image::open(src) {
        Ok(i) => i,
        Err(_) => {
            // HEIC/AVIF and friends: let ffmpeg decode to PNG first.
            let tmp = out.with_extension("relay-tmp.png");
            let args: Vec<String> = vec![
                "-y".into(), "-hide_banner".into(), "-i".into(), src.to_string_lossy().into(),
                "-frames:v".into(), "1".into(), tmp.to_string_lossy().into(),
            ];
            run_ffmpeg(ffmpeg, &args, &mut |_| {}).map_err(|_| err("เปิดรูปนี้ไม่ได้"))?;
            let i = image::open(&tmp).map_err(|_| err("เปิดรูปนี้ไม่ได้"));
            let _ = std::fs::remove_file(&tmp);
            i?
        }
    };

    encode(img, target, out)
}

/// Writes an already-decoded image in the target's format.
pub(crate) fn encode_as(img: image::DynamicImage, target: &Target, out: &Path) -> Result<(), ConvertError> {
    encode(img, target, out)
}

fn encode(img: image::DynamicImage, target: &Target, out: &Path) -> Result<(), ConvertError> {
    use image::imageops::FilterType;
    use image::{DynamicImage, ImageFormat};
    let save_err = |e: &dyn std::fmt::Display| err(format!("บันทึกไฟล์ไม่ได้: {e}"));
    match target.id {
        "jpg" | "jpg70" => {
            let q = if target.id == "jpg70" { 70 } else { 92 };
            let f = std::fs::File::create(out).map_err(|e| save_err(&e))?;
            let mut enc = image::codecs::jpeg::JpegEncoder::new_with_quality(std::io::BufWriter::new(f), q);
            enc.encode_image(&DynamicImage::ImageRgb8(img.to_rgb8())).map_err(|e| save_err(&e))
        }
        "pdf" => write_pdf(&img, out).map_err(|e| save_err(&e)),
        "png" => img.save_with_format(out, ImageFormat::Png).map_err(|e| save_err(&e)),
        "webp" => DynamicImage::ImageRgba8(img.to_rgba8()).save_with_format(out, ImageFormat::WebP).map_err(|e| save_err(&e)),
        "ico" => {
            let small = if img.width() > 256 || img.height() > 256 { img.resize(256, 256, FilterType::Lanczos3) } else { img };
            DynamicImage::ImageRgba8(small.to_rgba8()).save_with_format(out, ImageFormat::Ico).map_err(|e| save_err(&e))
        }
        "bmp" => DynamicImage::ImageRgb8(img.to_rgb8()).save_with_format(out, ImageFormat::Bmp).map_err(|e| save_err(&e)),
        "tiff" => img.save_with_format(out, ImageFormat::Tiff).map_err(|e| save_err(&e)),
        other => Err(err(format!("ยังไม่รองรับ {other}"))),
    }
}

/// A one-page PDF the size of the photo (96 dpi), with the photo embedded as JPEG.
fn write_pdf(img: &image::DynamicImage, out: &Path) -> std::io::Result<()> {
    let rgb = img.to_rgb8();
    let (w, h) = rgb.dimensions();
    let mut jpeg = Vec::new();
    image::codecs::jpeg::JpegEncoder::new_with_quality(&mut jpeg, 92)
        .encode_image(&rgb)
        .map_err(std::io::Error::other)?;
    let (pw, ph) = (w as f64 * 0.75, h as f64 * 0.75);
    let content = format!("q {pw:.2} 0 0 {ph:.2} 0 0 cm /Im0 Do Q");
    let mut pdf: Vec<u8> = b"%PDF-1.4\n%\xE2\xE3\xCF\xD3\n".to_vec();
    let mut offsets = Vec::new();
    let mut obj = |pdf: &mut Vec<u8>, body: &[u8]| {
        offsets.push(pdf.len());
        pdf.extend_from_slice(format!("{} 0 obj\n", offsets.len()).as_bytes());
        pdf.extend_from_slice(body);
        pdf.extend_from_slice(b"\nendobj\n");
    };
    obj(&mut pdf, b"<< /Type /Catalog /Pages 2 0 R >>");
    obj(&mut pdf, b"<< /Type /Pages /Kids [3 0 R] /Count 1 >>");
    obj(&mut pdf, format!("<< /Type /Page /Parent 2 0 R /MediaBox [0 0 {pw:.2} {ph:.2}] /Resources << /XObject << /Im0 4 0 R >> >> /Contents 5 0 R >>").as_bytes());
    let mut im = format!("<< /Type /XObject /Subtype /Image /Width {w} /Height {h} /ColorSpace /DeviceRGB /BitsPerComponent 8 /Filter /DCTDecode /Length {} >>\nstream\n", jpeg.len()).into_bytes();
    im.extend_from_slice(&jpeg);
    im.extend_from_slice(b"\nendstream");
    obj(&mut pdf, &im);
    obj(&mut pdf, format!("<< /Length {} >>\nstream\n{content}\nendstream", content.len()).as_bytes());
    let xref = pdf.len();
    pdf.extend_from_slice(format!("xref\n0 {}\n0000000000 65535 f \n", offsets.len() + 1).as_bytes());
    for o in &offsets {
        pdf.extend_from_slice(format!("{o:010} 00000 n \n").as_bytes());
    }
    pdf.extend_from_slice(format!("trailer\n<< /Size {} /Root 1 0 R >>\nstartxref\n{xref}\n%%EOF\n", offsets.len() + 1).as_bytes());
    std::fs::write(out, pdf)
}

/// Converts to one or more files (a PDF gives one image per page) and returns them.
pub fn convert_all(src: &Path, target: &Target, tools: &Tools, progress: &mut dyn FnMut(f32)) -> Result<Vec<PathBuf>, ConvertError> {
    if kind_of(src) == Kind::Pdf {
        let outs = render_pdf(src, target, tools, progress)?;
        progress(1.0);
        return Ok(outs);
    }
    let out = output_path(src, target);
    convert(src, target, &out, &tools.ffmpeg, progress)?;
    Ok(vec![out])
}

fn render_pdf(src: &Path, target: &Target, tools: &Tools, progress: &mut dyn FnMut(f32)) -> Result<Vec<PathBuf>, ConvertError> {
    let count = crate::pdf::page_info(tools, src)?.len();
    if count == 0 {
        return Err(err("PDF นี้ไม่มีหน้า"));
    }
    let pages: Vec<crate::pdf::PageRef> = (0..count as u16).map(|page| crate::pdf::PageRef { file: 0, page, rotate: 0 }).collect();
    if count == 1 {
        // one page: a single image right next to the PDF
        let dir = tempdir_in(src)?;
        let opts = crate::pdf::ExportOpts { format: target.id.into(), dpi: 200, prefix: "page".into(), start: 1, pad: false, folder: Some(dir.to_string_lossy().into()) };
        let res = crate::pdf::export_images(tools, &[src.to_path_buf()], &pages, &opts, &mut |_, _| {});
        let moved = res.and_then(|r| {
            let out = output_path(src, target);
            std::fs::rename(&r.files[0], &out).map_err(|e| err(e.to_string()))?;
            Ok(vec![out])
        });
        let _ = std::fs::remove_dir_all(&dir);
        return moved;
    }
    // many pages: name_001.jpg … in their own "<name> (รูป)" folder
    let opts = crate::pdf::ExportOpts {
        format: target.id.into(),
        dpi: 200,
        prefix: crate::pdf::default_prefix(src),
        start: 1,
        pad: true,
        folder: None,
    };
    let res = crate::pdf::export_images(tools, &[src.to_path_buf()], &pages, &opts, &mut |d, t| progress((d as f32 / t as f32).min(0.99)))?;
    Ok(res.files.into_iter().map(PathBuf::from).collect())
}

fn tempdir_in(src: &Path) -> Result<PathBuf, ConvertError> {
    let dir = src.parent().map(Path::to_path_buf).unwrap_or_default().join(format!(".yeetflip-{}", std::process::id()));
    std::fs::create_dir_all(&dir).map_err(|e| err(e.to_string()))?;
    Ok(dir)
}

pub fn ffmpeg_args(src: &Path, target: &Target, out: &Path) -> Vec<String> {
    let h264 = ["-c:v", "libx264", "-preset", "veryfast", "-crf", "23", "-pix_fmt", "yuv420p", "-c:a", "aac", "-b:a", "160k"];
    let mut a: Vec<&str> = vec!["-y", "-hide_banner", "-nostdin"];
    let src_s = src.to_string_lossy().to_string();
    let out_s = out.to_string_lossy().to_string();
    let mut v: Vec<String> = Vec::new();
    a.extend(["-i"]);
    v.extend(a.iter().map(|s| s.to_string()));
    v.push(src_s);
    let rest: Vec<&str> = match target.id {
        "mp4" => [&h264[..], &["-movflags", "+faststart"]].concat(),
        "mp4_720" => [&h264[..], &["-vf", "scale=-2:'min(720,ih)'", "-movflags", "+faststart"]].concat(),
        "mov" => h264.to_vec(),
        "webm" => vec!["-c:v", "libvpx-vp9", "-crf", "33", "-b:v", "0", "-row-mt", "1", "-deadline", "good", "-cpu-used", "4", "-c:a", "libopus", "-b:a", "128k"],
        "mkv" => vec!["-map", "0", "-c", "copy"],
        "avi" => vec!["-c:v", "mpeg4", "-q:v", "3", "-c:a", "libmp3lame", "-q:a", "3"],
        "gif" => vec!["-vf", "fps=12,scale=480:-1:flags=lanczos,split[a][b];[a]palettegen[p];[b][p]paletteuse", "-loop", "0"],
        "mp3" => vec!["-vn", "-c:a", "libmp3lame", "-q:a", "2"],
        "m4a" => vec!["-vn", "-c:a", "aac", "-b:a", "192k"],
        "wav" => vec!["-vn", "-c:a", "pcm_s16le"],
        "ogg" => vec!["-vn", "-c:a", "libvorbis", "-q:a", "5"],
        "flac" => vec!["-vn", "-c:a", "flac"],
        "opus" => vec!["-vn", "-c:a", "libopus", "-b:a", "128k"],
        _ => vec![],
    };
    v.extend(rest.iter().map(|s| s.to_string()));
    v.push(out_s);
    v
}

fn parse_clock(s: &str) -> Option<f64> {
    let mut parts = s.trim().split(':');
    let h: f64 = parts.next()?.parse().ok()?;
    let m: f64 = parts.next()?.parse().ok()?;
    let sec: f64 = parts.next()?.parse().ok()?;
    Some(h * 3600.0 + m * 60.0 + sec)
}

/// Runs ffmpeg, reporting progress from its `Duration:` and `time=` output.
pub fn run_ffmpeg(ffmpeg: &Path, args: &[String], progress: &mut dyn FnMut(f32)) -> Result<(), ConvertError> {
    let mut cmd = Command::new(ffmpeg);
    cmd.args(args).stdin(Stdio::null()).stdout(Stdio::null()).stderr(Stdio::piped());
    #[cfg(windows)]
    {
        use std::os::windows::process::CommandExt;
        cmd.creation_flags(0x0800_0000); // CREATE_NO_WINDOW: no console flash
    }
    let mut child = cmd.spawn().map_err(|_| err("ไม่พบตัวแปลงวิดีโอ (ffmpeg) ลองติดตั้ง YeetFlip ใหม่"))?;
    let stderr = child.stderr.take().expect("piped stderr");
    let mut duration: Option<f64> = None;
    let mut tail: Vec<String> = Vec::new();
    // ffmpeg ends progress lines with \r, so split on both.
    let mut reader = BufReader::new(stderr);
    let mut buf = Vec::new();
    loop {
        buf.clear();
        let n = reader.read_until(b'\r', &mut buf).unwrap_or(0);
        if n == 0 {
            break;
        }
        for line in String::from_utf8_lossy(&buf).split('\n') {
            let line = line.trim();
            if line.is_empty() {
                continue;
            }
            if duration.is_none() {
                if let Some(rest) = line.strip_prefix("Duration:") {
                    duration = rest.split(',').next().and_then(parse_clock).filter(|d| *d > 0.0);
                }
            }
            if let (Some(d), Some(pos)) = (duration, line.find("time=")) {
                if let Some(t) = line[pos + 5..].split_whitespace().next().and_then(parse_clock) {
                    progress((t / d).clamp(0.0, 0.99) as f32);
                }
            }
            tail.push(line.to_string());
            if tail.len() > 6 {
                tail.remove(0);
            }
        }
    }
    let status = child.wait().map_err(|e| err(e.to_string()))?;
    if status.success() {
        Ok(())
    } else {
        Err(err(format!("แปลงไม่สำเร็จ: {}", tail.last().cloned().unwrap_or_default())))
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn wheel_slices_match_the_file() {
        let v = targets_for(Path::new("trip.MOV"));
        assert_eq!(v.len(), 7, "MOV is left out for a MOV file");
        assert!(v.iter().any(|t| t.id == "mp3"));
        assert!(!v.iter().any(|t| t.id == "mov"));
        let mp4 = targets_for(Path::new("a.mp4"));
        assert!(mp4.iter().any(|t| t.id == "mp4_720"), "720p stays: it changes the file");
        assert_eq!(targets_for(Path::new("a.jpeg")).iter().filter(|t| t.id == "jpg").count(), 0);
        assert!(targets_for(Path::new("a.docx")).is_empty());
    }

    #[test]
    fn output_names_never_overwrite() {
        let dir = tempfile::tempdir().unwrap();
        let src = dir.path().join("clip.mp4");
        std::fs::write(&src, b"x").unwrap();
        let t720 = find_target(&src, "mp4_720").unwrap();
        assert_eq!(output_path(&src, &t720).file_name().unwrap(), "clip 720p.mp4");
        let mp3 = find_target(&src, "mp3").unwrap();
        std::fs::write(dir.path().join("clip.mp3"), b"x").unwrap();
        assert_eq!(output_path(&src, &mp3).file_name().unwrap(), "clip (2).mp3");
    }

    #[test]
    fn converts_images_in_process() {
        let dir = tempfile::tempdir().unwrap();
        let src = dir.path().join("big.png");
        image::RgbaImage::from_pixel(2000, 1000, image::Rgba([10, 108, 255, 255])).save(&src).unwrap();
        let ids: Vec<_> = targets_for(&src).iter().map(|t| t.id).collect();
        assert_eq!(ids, ["jpg", "webp", "pdf", "tiff", "bmp", "ico", "jpg70"], "PNG is left out for a PNG");
        assert_eq!(output_path(&src, &find_target(&src, "jpg70").unwrap()).file_name().unwrap(), "big 70.jpg");
        for id in ids {
            let t = find_target(&src, id).unwrap();
            let out = output_path(&src, &t);
            convert(&src, &t, &out, Path::new("ffmpeg"), &mut |_| {}).unwrap();
            if id == "pdf" {
                let bytes = std::fs::read(&out).unwrap();
                assert!(bytes.starts_with(b"%PDF-1.4") && bytes.ends_with(b"%%EOF\n"));
                continue;
            }
            let img = image::open(&out).unwrap_or_else(|e| panic!("{id}: {e}"));
            if id == "ico" { assert!(img.width() <= 256) } else { assert_eq!(img.width(), 2000) }
        }
    }

    /// Set RELAY_PDFIUM to the pdfium library file to run this.
    #[test]
    fn pdf_pages_become_images() {
        let Ok(lib) = std::env::var("RELAY_PDFIUM") else {
            eprintln!("RELAY_PDFIUM not set; skipping");
            return;
        };
        let tools = Tools { ffmpeg: "ffmpeg".into(), pdfium: Some(lib.into()) };
        let dir = tempfile::tempdir().unwrap();
        // Make a 2-page PDF: two single-page PDFs from images can't merge here, so
        // render a 1-page one first and check page naming with a hand-made 2-page file.
        let png = dir.path().join("scan.png");
        image::RgbaImage::from_pixel(800, 1000, image::Rgba([200, 30, 30, 255])).save(&png).unwrap();
        let one = dir.path().join("scan.pdf");
        convert(&png, &find_target(&png, "pdf").unwrap(), &one, Path::new("ffmpeg"), &mut |_| {}).unwrap();
        let outs = convert_all(&one, &find_target(&one, "png").unwrap(), &tools, &mut |_| {}).unwrap();
        assert_eq!(outs.len(), 1);
        assert_eq!(outs[0].file_name().unwrap(), "scan (2).png", "scan.png already exists");
        let img = image::open(&outs[0]).unwrap();
        assert!(img.width() >= 1600, "rendered at 200 dpi, got {}", img.width());
        let px = img.to_rgb8().get_pixel(img.width() / 2, img.height() / 2).0;
        assert!(px[0] > 150 && px[1] < 80, "page content survives: {px:?}");

        let two = dir.path().join("two.pdf");
        std::fs::write(&two, two_page_pdf()).unwrap();
        let outs = convert_all(&two, &find_target(&two, "jpg").unwrap(), &tools, &mut |_| {}).unwrap();
        let names: Vec<_> = outs.iter().map(|p| p.file_name().unwrap().to_string_lossy().to_string()).collect();
        assert_eq!(names, ["two_1.jpg", "two_2.jpg"]);
        assert!(outs[0].parent().unwrap().ends_with("two (รูป)"), "pages go in their own folder");
    }

    fn two_page_pdf() -> Vec<u8> {
        let objs = [
            "<< /Type /Catalog /Pages 2 0 R >>".to_string(),
            "<< /Type /Pages /Kids [3 0 R 4 0 R] /Count 2 >>".to_string(),
            "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 200 300] >>".to_string(),
            "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 200 300] >>".to_string(),
        ];
        let mut pdf = b"%PDF-1.4\n".to_vec();
        let mut offs = vec![];
        for (i, o) in objs.iter().enumerate() {
            offs.push(pdf.len());
            pdf.extend_from_slice(format!("{} 0 obj\n{o}\nendobj\n", i + 1).as_bytes());
        }
        let x = pdf.len();
        pdf.extend_from_slice(format!("xref\n0 {}\n0000000000 65535 f \n", objs.len() + 1).as_bytes());
        for o in offs {
            pdf.extend_from_slice(format!("{o:010} 00000 n \n").as_bytes());
        }
        pdf.extend_from_slice(format!("trailer\n<< /Size {} /Root 1 0 R >>\nstartxref\n{x}\n%%EOF\n", objs.len() + 1).as_bytes());
        pdf
    }

    #[test]
    fn converts_video_with_ffmpeg_when_available() {
        if Command::new("ffmpeg").arg("-version").output().is_err() {
            eprintln!("ffmpeg not installed; skipping");
            return;
        }
        let dir = tempfile::tempdir().unwrap();
        let src = dir.path().join("trip.mov");
        let ok = Command::new("ffmpeg")
            .args(["-y", "-f", "lavfi", "-i", "testsrc=size=640x360:rate=10:duration=2", "-f", "lavfi", "-i", "sine=duration=2",
                   "-c:v", "libx264", "-c:a", "aac", "-shortest"])
            .arg(&src)
            .output()
            .unwrap()
            .status
            .success();
        assert!(ok);
        for id in ["mp3", "mp4_720", "gif", "mkv"] {
            let t = find_target(&src, id).unwrap();
            let out = output_path(&src, &t);
            let mut last = 0.0;
            convert(&src, &t, &out, Path::new("ffmpeg"), &mut |p| last = p).unwrap_or_else(|e| panic!("{id}: {e}"));
            assert_eq!(last, 1.0);
            assert!(std::fs::metadata(&out).unwrap().len() > 0, "{id}");
        }
        let bad = find_target(&src, "mp3").unwrap();
        let missing = dir.path().join("nope.mov");
        assert!(convert(&missing, &bad, &dir.path().join("x.mp3"), Path::new("ffmpeg"), &mut |_| {}).is_err());
    }
}
