//! Organising PDFs: merge files, delete, rotate, reorder and extract pages.
//!
//! The UI edits a plain list of [`PageRef`]s (which source file, which page, how much to
//! rotate) and [`build`] writes that list out as a brand-new PDF. Sources are never modified.

use crate::convert::{ConvertError, Tools};
use pdfium_render::prelude::*;
use serde::{Deserialize, Serialize};
use std::path::{Path, PathBuf};
use std::sync::OnceLock;

fn err(msg: impl Into<String>) -> ConvertError {
    ConvertError(msg.into())
}

static PDFIUM: OnceLock<Result<Pdfium, String>> = OnceLock::new();

/// One pdfium for the whole process (binding the library twice is not allowed).
pub fn pdfium(tools: &Tools) -> Result<&'static Pdfium, ConvertError> {
    let lib = tools.pdfium.clone();
    PDFIUM
        .get_or_init(|| {
            let lib = lib.ok_or_else(|| "ไม่พบตัวอ่าน PDF ลองติดตั้ง YeetFlip ใหม่".to_string())?;
            Pdfium::bind_to_library(&lib).map(Pdfium::new).map_err(|_| "ไม่พบตัวอ่าน PDF ลองติดตั้ง YeetFlip ใหม่".to_string())
        })
        .as_ref()
        .map_err(|e| err(e.clone()))
}

fn open<'a>(p: &'a Pdfium, path: &Path) -> Result<PdfDocument<'a>, ConvertError> {
    p.load_pdf_from_file(path, None)
        .map_err(|_| err(format!("เปิด {} ไม่ได้ (อาจมีรหัสผ่านหรือไฟล์เสีย)", path.file_name().map(|n| n.to_string_lossy()).unwrap_or_default())))
}

fn degrees(r: PdfPageRenderRotation) -> i32 {
    match r {
        PdfPageRenderRotation::None => 0,
        PdfPageRenderRotation::Degrees90 => 90,
        PdfPageRenderRotation::Degrees180 => 180,
        PdfPageRenderRotation::Degrees270 => 270,
    }
}

fn rotation(deg: i32) -> PdfPageRenderRotation {
    match deg.rem_euclid(360) {
        90 => PdfPageRenderRotation::Degrees90,
        180 => PdfPageRenderRotation::Degrees180,
        270 => PdfPageRenderRotation::Degrees270,
        _ => PdfPageRenderRotation::None,
    }
}

/// A page in the organiser: page `page` of source file `file`, turned `rotate` degrees
/// clockwise on top of the rotation it already has.
#[derive(Debug, Clone, Serialize, Deserialize, PartialEq)]
pub struct PageRef {
    pub file: usize,
    pub page: u16,
    #[serde(default)]
    pub rotate: i32,
}

#[derive(Debug, Clone, Serialize, PartialEq)]
pub struct PageInfo {
    pub index: u16,
    /// Size in points as displayed (after the page's own rotation).
    pub width: f32,
    pub height: f32,
    pub rotation: i32,
}

pub fn page_info(tools: &Tools, path: &Path) -> Result<Vec<PageInfo>, ConvertError> {
    let p = pdfium(tools)?;
    let doc = open(p, path)?;
    let out = doc
        .pages()
        .iter()
        .enumerate()
        .map(|(i, page)| PageInfo {
            index: i as u16,
            width: page.width().value,
            height: page.height().value,
            rotation: page.rotation().map(degrees).unwrap_or(0),
        })
        .collect();
    Ok(out)
}

/// A PNG of one page, `width` pixels wide (the page's own rotation is applied).
pub fn thumbnail_png(tools: &Tools, path: &Path, page: u16, width: i32) -> Result<Vec<u8>, ConvertError> {
    let p = pdfium(tools)?;
    let doc = open(p, path)?;
    let pg = doc.pages().get(page).map_err(|_| err(format!("ไม่มีหน้า {}", page + 1)))?;
    let cfg = PdfRenderConfig::new().set_target_width(width.clamp(16, 2000)).set_maximum_height(2800);
    let img = pg.render_with_config(&cfg).map_err(|_| err("แสดงหน้านี้ไม่ได้"))?.as_image();
    let mut png = Vec::new();
    img.write_to(&mut std::io::Cursor::new(&mut png), image::ImageFormat::Png).map_err(|e| err(e.to_string()))?;
    Ok(png)
}

/// Writes `pages` (in order) as a new PDF at `out`.
pub fn build(tools: &Tools, sources: &[PathBuf], pages: &[PageRef], out: &Path) -> Result<(), ConvertError> {
    if pages.is_empty() {
        return Err(err("ไม่มีหน้าให้บันทึก"));
    }
    let p = pdfium(tools)?;
    let docs: Vec<PdfDocument> = sources.iter().map(|s| open(p, s)).collect::<Result<_, _>>()?;
    let mut new = p.create_new_pdf().map_err(|e| err(format!("สร้าง PDF ไม่ได้: {e:?}")))?;
    for (dest, r) in pages.iter().enumerate() {
        let src = docs.get(r.file).ok_or_else(|| err("ไฟล์ต้นทางหายไป"))?;
        let count = src.pages().len();
        if r.page >= count {
            return Err(err(format!("ไฟล์ {} ไม่มีหน้า {}", r.file + 1, r.page + 1)));
        }
        let dest = dest as u16;
        new.pages_mut()
            .copy_page_from_document(src, r.page, dest)
            .map_err(|e| err(format!("คัดลอกหน้าไม่ได้: {e:?}")))?;
        if r.rotate.rem_euclid(360) != 0 {
            let mut page = new.pages().get(dest).map_err(|e| err(format!("{e:?}")))?;
            let now = page.rotation().map(degrees).unwrap_or(0);
            page.set_rotation(rotation(now + r.rotate));
        }
    }
    new.save_to_file(out).map_err(|e| err(format!("บันทึก PDF ไม่ได้: {e:?}")))
}

/// Options for turning pages into numbered images.
#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct ExportOpts {
    /// A target id from the conversion wheel: jpg, jpg70, png, webp, tiff, bmp.
    pub format: String,
    /// Render resolution; 150 is plenty for screens, 300 for printing.
    pub dpi: u32,
    /// Text before the number, e.g. "ใบงาน_" gives ใบงาน_001.jpg.
    pub prefix: String,
    /// Number of the first image.
    pub start: u32,
    /// Pad numbers with zeros (001, 002 … 100) so they sort in order everywhere.
    pub pad: bool,
    /// Folder to write into; None makes "<first PDF> (รูป)" next to the first PDF.
    pub folder: Option<String>,
}

#[derive(Debug, Clone, Serialize)]
pub struct ExportResult {
    pub folder: String,
    pub files: Vec<String>,
}

/// The default prefix for a PDF: its name and an underscore.
pub fn default_prefix(pdf: &Path) -> String {
    format!("{}_", pdf.file_stem().map(|s| s.to_string_lossy().to_string()).unwrap_or_else(|| "page".into()))
}

/// File names for `count` images: prefix + number (zero-padded to the widest number).
pub fn image_names(opts: &ExportOpts, count: usize, ext: &str) -> Vec<String> {
    let last = opts.start as usize + count.saturating_sub(1);
    let width = if opts.pad { last.to_string().len() } else { 0 };
    let prefix: String = opts.prefix.chars().filter(|c| !c.is_control() && !"<>:\"/\\|?*".contains(*c)).collect();
    (0..count)
        .map(|i| format!("{prefix}{:0width$}.{ext}", opts.start as usize + i, width = width))
        .collect()
}

fn unique_dir(base: PathBuf) -> PathBuf {
    if !base.exists() {
        return base;
    }
    let name = base.file_name().map(|n| n.to_string_lossy().to_string()).unwrap_or_default();
    let parent = base.parent().map(Path::to_path_buf).unwrap_or_default();
    (2..).map(|n| parent.join(format!("{name} {n}"))).find(|p| !p.exists()).unwrap()
}

/// Renders `pages` (in order, with their rotation) to numbered image files.
/// `progress(done, total)` is called after each page.
pub fn export_images(
    tools: &Tools,
    sources: &[PathBuf],
    pages: &[PageRef],
    opts: &ExportOpts,
    progress: &mut dyn FnMut(usize, usize),
) -> Result<ExportResult, ConvertError> {
    use crate::convert::{encode_as, find_target};
    if pages.is_empty() {
        return Err(err("ไม่มีหน้าให้แยก"));
    }
    let probe = PathBuf::from("x.pdf");
    let target = find_target(&probe, &opts.format).ok_or_else(|| err(format!("ไม่รองรับรูปแบบ {}", opts.format)))?;
    let folder = match &opts.folder {
        Some(f) if !f.trim().is_empty() => PathBuf::from(f),
        _ => {
            let first = &sources[0];
            let stem = first.file_stem().map(|s| s.to_string_lossy().to_string()).unwrap_or_else(|| "PDF".into());
            unique_dir(first.parent().map(Path::to_path_buf).unwrap_or_default().join(format!("{stem} (รูป)")))
        }
    };
    std::fs::create_dir_all(&folder).map_err(|e| err(format!("สร้างโฟลเดอร์ไม่ได้: {e}")))?;
    let names = image_names(opts, pages.len(), target.ext);

    let p = pdfium(tools)?;
    let docs: Vec<PdfDocument> = sources.iter().map(|s| open(p, s)).collect::<Result<_, _>>()?;
    let scale = opts.dpi.clamp(36, 600) as f32 / 72.0;
    let mut files = Vec::with_capacity(pages.len());
    for (i, (r, name)) in pages.iter().zip(&names).enumerate() {
        let doc = docs.get(r.file).ok_or_else(|| err("ไฟล์ต้นทางหายไป"))?;
        let page = doc.pages().get(r.page).map_err(|_| err(format!("ไม่มีหน้า {}", r.page + 1)))?;
        let w = ((page.width().value * scale) as i32).clamp(1, 8000);
        let h = ((page.height().value * scale) as i32).clamp(1, 8000);
        let cfg = PdfRenderConfig::new().set_target_width(w).set_maximum_height(h);
        let mut img = page.render_with_config(&cfg).map_err(|_| err(format!("แสดงหน้า {} ไม่ได้", i + 1)))?.as_image();
        img = match r.rotate.rem_euclid(360) {
            90 => img.rotate90(),
            180 => img.rotate180(),
            270 => img.rotate270(),
            _ => img,
        };
        let mut out = folder.join(name);
        if out.exists() {
            let (stem, ext) = name.rsplit_once('.').unwrap_or((name, ""));
            out = (2..).map(|n| folder.join(format!("{stem} ({n}).{ext}"))).find(|p| !p.exists()).unwrap();
        }
        encode_as(img, &target, &out)?;
        files.push(out.to_string_lossy().to_string());
        progress(i + 1, pages.len());
    }
    Ok(ExportResult { folder: folder.to_string_lossy().to_string(), files })
}

/// Where the organised PDF goes: next to the first source, never overwriting anything.
pub fn output_path(sources: &[PathBuf]) -> PathBuf {
    let first = &sources[0];
    let dir = first.parent().map(Path::to_path_buf).unwrap_or_default();
    let stem = first.file_stem().map(|s| s.to_string_lossy().to_string()).unwrap_or_else(|| "เอกสาร".into());
    let base = if sources.len() > 1 { format!("{stem} รวม {} ไฟล์", sources.len()) } else { format!("{stem} (จัดหน้า)") };
    let mut out = dir.join(format!("{base}.pdf"));
    let mut n = 1;
    while out.exists() {
        n += 1;
        out = dir.join(format!("{base} ({n}).pdf"));
    }
    out
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::convert::{convert, find_target};

    fn tools() -> Option<Tools> {
        std::env::var("RELAY_PDFIUM").ok().map(|l| Tools { ffmpeg: "ffmpeg".into(), pdfium: Some(l.into()) })
    }

    /// A PDF with pages of the given widths (so tests can tell pages apart).
    fn pdf_with_widths(widths: &[u32]) -> Vec<u8> {
        let kids: Vec<String> = (0..widths.len()).map(|i| format!("{} 0 R", i + 3)).collect();
        let mut objs = vec![
            "<< /Type /Catalog /Pages 2 0 R >>".to_string(),
            format!("<< /Type /Pages /Kids [{}] /Count {} >>", kids.join(" "), widths.len()),
        ];
        objs.extend(widths.iter().map(|w| format!("<< /Type /Page /Parent 2 0 R /MediaBox [0 0 {w} 400] >>")));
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
    fn merge_delete_rotate_reorder() {
        let Some(tools) = tools() else {
            eprintln!("RELAY_PDFIUM not set; skipping");
            return;
        };
        let dir = tempfile::tempdir().unwrap();
        let a = dir.path().join("a.pdf");
        let b = dir.path().join("b.pdf");
        std::fs::write(&a, pdf_with_widths(&[100, 200, 300])).unwrap();
        std::fs::write(&b, pdf_with_widths(&[500, 600])).unwrap();
        let sources = vec![a.clone(), b.clone()];

        let info = page_info(&tools, &a).unwrap();
        assert_eq!(info.iter().map(|p| p.width as u32).collect::<Vec<_>>(), [100, 200, 300]);

        // b page 2, a page 3 rotated 90°, a page 1; a page 2 and b page 1 deleted
        let plan = vec![
            PageRef { file: 1, page: 1, rotate: 0 },
            PageRef { file: 0, page: 2, rotate: 90 },
            PageRef { file: 0, page: 0, rotate: -90 },
        ];
        let out = output_path(&sources);
        assert_eq!(out.file_name().unwrap(), "a รวม 2 ไฟล์.pdf");
        build(&tools, &sources, &plan, &out).unwrap();
        let got = page_info(&tools, &out).unwrap();
        let summary: Vec<(u32, i32)> = got.iter().map(|p| (p.width.min(p.height) as u32, p.rotation)).collect();
        assert_eq!(summary, [(400, 0), (300, 90), (100, 270)], "order, rotation and size: {got:?}");

        // sources are untouched
        assert_eq!(page_info(&tools, &a).unwrap().len(), 3);
        assert_eq!(page_info(&tools, &b).unwrap().len(), 2);

        // thumbnails render as PNG
        let png = thumbnail_png(&tools, &out, 1, 120).unwrap();
        assert_eq!(&png[..4], b"\x89PNG");

        // a single-file plan gets the "(จัดหน้า)" name
        assert_eq!(output_path(&[a.clone()]).file_name().unwrap(), "a (จัดหน้า).pdf");
        assert!(build(&tools, &sources, &[], &out).is_err());
    }

    #[test]
    fn numbered_names_sort_in_order() {
        let o = |prefix: &str, start, pad| ExportOpts { format: "jpg".into(), dpi: 150, prefix: prefix.into(), start, pad, folder: None };
        let n = image_names(&o("ใบงาน_", 1, true), 100, "jpg");
        assert_eq!((n[0].as_str(), n[9].as_str(), n[99].as_str()), ("ใบงาน_001.jpg", "ใบงาน_010.jpg", "ใบงาน_100.jpg"));
        let mut sorted = n.clone();
        sorted.sort();
        assert_eq!(sorted, n, "plain text sort keeps page order");
        assert_eq!(image_names(&o("", 1, true), 9, "png"), ["1.png", "2.png", "3.png", "4.png", "5.png", "6.png", "7.png", "8.png", "9.png"]);
        assert_eq!(image_names(&o("p", 98, true), 3, "png"), ["p098.png", "p099.png", "p100.png"]);
        assert_eq!(image_names(&o("a/b:", 1, false), 2, "jpg"), ["ab1.jpg", "ab2.jpg"], "unsafe characters are dropped");
    }

    #[test]
    fn export_pages_as_numbered_images() {
        let Some(tools) = tools() else { return };
        let dir = tempfile::tempdir().unwrap();
        let a = dir.path().join("ใบงาน.pdf");
        std::fs::write(&a, pdf_with_widths(&[100, 200, 300, 400, 500, 600, 700, 800, 900, 1000, 1100, 1200])).unwrap();
        let pages: Vec<PageRef> = (0..12).map(|i| PageRef { file: 0, page: i, rotate: if i == 0 { 90 } else { 0 } }).collect();
        let opts = ExportOpts { format: "png".into(), dpi: 72, prefix: default_prefix(&a), start: 1, pad: true, folder: None };
        let mut last = (0, 0);
        let res = export_images(&tools, &[a.clone()], &pages, &opts, &mut |d, t| last = (d, t)).unwrap();
        assert_eq!(last, (12, 12));
        assert!(res.folder.ends_with("ใบงาน (รูป)"), "{}", res.folder);
        let names: Vec<_> = res.files.iter().map(|f| Path::new(f).file_name().unwrap().to_string_lossy().to_string()).collect();
        assert_eq!(names.first().unwrap(), "ใบงาน_01.png");
        assert_eq!(names.last().unwrap(), "ใบงาน_12.png");
        // page 1 was 100x400 and rotated 90°, so it is now landscape
        let first = image::open(&res.files[0]).unwrap();
        assert!(first.width() > first.height(), "{}x{}", first.width(), first.height());
        let tenth = image::open(&res.files[9]).unwrap();
        assert_eq!(tenth.width(), 1000);
        // running again makes a second folder instead of mixing files
        let again = export_images(&tools, &[a], &pages[..2], &opts, &mut |_, _| {}).unwrap();
        assert!(again.folder.ends_with("ใบงาน (รูป) 2"), "{}", again.folder);
    }

    #[test]
    fn image_pdf_round_trip_still_works() {
        let Some(tools) = tools() else { return };
        let dir = tempfile::tempdir().unwrap();
        let png = dir.path().join("x.png");
        image::RgbaImage::from_pixel(300, 200, image::Rgba([9, 9, 9, 255])).save(&png).unwrap();
        let pdf = dir.path().join("x.pdf");
        convert(&png, &find_target(&png, "pdf").unwrap(), &pdf, Path::new("ffmpeg"), &mut |_| {}).unwrap();
        assert_eq!(page_info(&tools, &pdf).unwrap().len(), 1);
    }
}
