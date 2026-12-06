#![cfg_attr(not(debug_assertions), windows_subsystem = "windows")]

use relay_core::convert::{self, Kind, Target};
use relay_core::{Config, Library, Photo, CATEGORIES};
use serde::Serialize;
use std::collections::HashSet;
use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicU64, Ordering};
use std::sync::{Arc, Mutex};
use tauri::menu::{Menu, MenuItem};
use tauri::tray::{MouseButton, MouseButtonState, TrayIconBuilder, TrayIconEvent};
use tauri::{AppHandle, Emitter, Manager, State, WindowEvent};
use tauri_plugin_notification::NotificationExt;

struct AppState {
    lib: Arc<Library>,
    cfg: Config,
    server_error: Option<String>,
    /// Files Relay produced by converting; the UI may reveal or copy these.
    converted: Arc<Mutex<HashSet<PathBuf>>>,
    tools: Arc<convert::Tools>,
    next_job: AtomicU64,
}

impl AppState {
    fn allowed(&self, path: &str) -> Result<(), String> {
        let p = PathBuf::from(path);
        if self.converted.lock().unwrap().contains(&p) {
            return Ok(());
        }
        self.lib.ensure_inside(&p).map_err(|e| e.to_string())
    }
}

#[derive(Serialize)]
struct Wheel {
    kind: Kind,
    /// Files in the drop that share the first file's kind (they all get converted).
    count: usize,
    /// Upper-case source format for the wheel's centre, e.g. "HEIC".
    source: String,
    targets: Vec<Target>,
}

#[derive(Serialize, Clone)]
struct ConvertEvent {
    job: u64,
    name: String,
    progress: f32,
    done: bool,
    /// First output (what "show in Explorer" opens).
    output: Option<String>,
    output_name: Option<String>,
    /// All outputs; a PDF gives one image per page.
    outputs: Vec<String>,
    error: Option<String>,
    in_library: bool,
}

/// pdfium ships next to Relay.exe as a resource; RELAY_PDFIUM overrides it (development).
fn pdfium_path(app: &AppHandle) -> Option<PathBuf> {
    let name = if cfg!(windows) { "pdfium.dll" } else { "libpdfium.so" };
    std::env::var_os("RELAY_PDFIUM")
        .map(PathBuf::from)
        .into_iter()
        .chain(app.path().resource_dir().ok().map(|d| d.join(name)))
        .chain(std::env::current_exe().ok().and_then(|p| p.parent().map(|d| d.join(name))))
        .find(|p| p.exists())
}

/// ffmpeg ships next to Relay.exe; fall back to one on PATH (development).
fn ffmpeg_path() -> PathBuf {
    let exe = if cfg!(windows) { "ffmpeg.exe" } else { "ffmpeg" };
    std::env::current_exe()
        .ok()
        .and_then(|p| p.parent().map(|d| d.join(exe)))
        .filter(|p| p.exists())
        .unwrap_or_else(|| PathBuf::from(exe))
}

fn same_kind(paths: &[String]) -> (Kind, Vec<PathBuf>) {
    let first = paths.iter().map(PathBuf::from).find(|p| convert::kind_of(p) != Kind::Unknown);
    let Some(first) = first else { return (Kind::Unknown, vec![]) };
    let kind = convert::kind_of(&first);
    let all = paths.iter().map(PathBuf::from).filter(|p| convert::kind_of(p) == kind && p.is_file()).collect();
    (kind, all)
}

#[tauri::command]
fn conversion_targets(paths: Vec<String>) -> Wheel {
    let (kind, files) = same_kind(&paths);
    let source = files
        .first()
        .and_then(|p| p.extension())
        .map(|e| e.to_string_lossy().to_uppercase())
        .unwrap_or_default();
    Wheel { kind, count: files.len(), source, targets: files.first().map(|p| convert::targets_for(p)).unwrap_or_default() }
}

/// Converts every file of the same kind, one after another, reporting through `convert` events.
#[tauri::command]
fn convert_files(app: AppHandle, state: State<AppState>, paths: Vec<String>, target: String) -> Result<usize, String> {
    let (_, files) = same_kind(&paths);
    if files.is_empty() {
        return Err("ไฟล์ชนิดนี้ยังแปลงไม่ได้".into());
    }
    let jobs: Vec<(u64, PathBuf, Target)> = files
        .into_iter()
        .filter_map(|p| convert::find_target(&p, &target).map(|t| (state.next_job.fetch_add(1, Ordering::Relaxed), p, t)))
        .collect();
    if jobs.is_empty() {
        return Err("ไฟล์นี้เป็นรูปแบบนั้นอยู่แล้ว".into());
    }
    let count = jobs.len();
    let converted = state.converted.clone();
    let lib = state.lib.clone();
    let tools = state.tools.clone();
    std::thread::spawn(move || {
        for (job, src, t) in jobs {
            let name = src.file_name().map(|n| n.to_string_lossy().to_string()).unwrap_or_default();
            let planned = convert::output_path(&src, &t).file_name().map(|n| n.to_string_lossy().to_string());
            let in_library = lib.ensure_inside(&src).is_ok();
            let ev = |progress: f32, done: bool, outs: &[PathBuf], error: Option<String>| ConvertEvent {
                job,
                name: name.clone(),
                progress,
                done,
                output: outs.first().map(|o| o.to_string_lossy().to_string()),
                output_name: outs.first().and_then(|o| o.file_name()).map(|n| n.to_string_lossy().to_string()).or(planned.clone()),
                outputs: outs.iter().map(|o| o.to_string_lossy().to_string()).collect(),
                in_library,
                error,
            };
            let _ = app.emit("convert", ev(0.0, false, &[], None));
            let mut last = 0.0f32;
            let result = convert::convert_all(&src, &t, &tools, &mut |p| {
                if p - last >= 0.02 || p >= 1.0 {
                    last = p;
                    let _ = app.emit("convert", ev(p, false, &[], None));
                }
            });
            match result {
                Ok(outs) => {
                    converted.lock().unwrap().extend(outs.iter().cloned());
                    let _ = app.emit("convert", ev(1.0, true, &outs, None));
                }
                Err(e) => {
                    let _ = app.emit("convert", ev(0.0, true, &[], Some(e.to_string())));
                }
            }
        }
    });
    Ok(count)
}

#[derive(Serialize)]
struct Pairing {
    uri: String,
    svg: String,
    hosts: Vec<String>,
    port: u16,
    pc_name: String,
    has_tailscale: bool,
    server_error: Option<String>,
}

#[tauri::command]
fn categories() -> Vec<&'static str> {
    CATEGORIES.to_vec()
}

#[tauri::command]
fn list_photos(state: State<AppState>) -> Vec<Photo> {
    state.lib.list()
}

#[tauri::command]
fn library_root(state: State<AppState>) -> String {
    state.lib.root().to_string_lossy().to_string()
}

#[tauri::command]
fn pairing(state: State<AppState>) -> Pairing {
    let hosts = relay_core::candidate_hosts();
    let pc_name = relay_core::pc_name();
    let uri = relay_core::pairing_uri(&hosts, state.cfg.port, &state.cfg.token, &pc_name);
    Pairing {
        svg: relay_core::qr_svg(&uri),
        has_tailscale: hosts.iter().any(|h| h.parse().map(relay_core::is_tailscale).unwrap_or(false)),
        uri,
        hosts,
        port: state.cfg.port,
        pc_name,
        server_error: state.server_error.clone(),
    }
}

#[tauri::command]
fn move_photo(state: State<AppState>, path: String, category: String) -> Result<Photo, String> {
    state.lib.move_to(Path::new(&path), &category).map_err(|e| e.to_string())
}

#[tauri::command]
fn copy_image(state: State<AppState>, path: String) -> Result<(), String> {
    state.allowed(&path)?;
    let img = image::open(&path)
        .map_err(|_| "รูปแบบไฟล์นี้คัดลอกเป็นรูปไม่ได้ ลองเปิดใน Explorer แทน".to_string())?
        .to_rgba8();
    let (width, height) = img.dimensions();
    let mut cb = arboard::Clipboard::new().map_err(|e| e.to_string())?;
    cb.set_image(arboard::ImageData {
        width: width as usize,
        height: height as usize,
        bytes: img.into_raw().into(),
    })
    .map_err(|e| e.to_string())
}

#[tauri::command]
fn reveal(state: State<AppState>, path: Option<String>) -> Result<(), String> {
    let target = match &path {
        Some(p) => {
            state.allowed(p)?;
            p.clone()
        }
        None => state.lib.root().to_string_lossy().to_string(),
    };
    #[cfg(target_os = "windows")]
    {
        // Explorer parses its own command line: "/select," must be followed by the quoted
        // path in the same argument. Rust's normal quoting would wrap the whole thing and
        // Explorer would silently open Documents instead (any name with a space).
        use std::os::windows::process::CommandExt;
        let win = target.replace('/', "\\");
        let mut cmd = std::process::Command::new("explorer.exe");
        if path.is_some() {
            cmd.raw_arg(format!("/select,\"{win}\""));
        } else {
            cmd.raw_arg(format!("\"{win}\""));
        }
        cmd.spawn().map_err(|e| e.to_string())?;
    }
    #[cfg(not(target_os = "windows"))]
    {
        let dir = if path.is_some() {
            Path::new(&target).parent().map(|p| p.to_path_buf()).unwrap_or_default()
        } else {
            target.into()
        };
        std::process::Command::new("xdg-open").arg(dir).spawn().map_err(|e| e.to_string())?;
    }
    Ok(())
}

// ---------- reaching this PC from anywhere (Tailscale) ----------

#[derive(Serialize)]
struct NetStatus {
    /// This PC's Tailscale address, when Tailscale is signed in and connected.
    tailscale_ip: Option<String>,
    /// Tailscale is installed, even if not signed in.
    tailscale_installed: bool,
    /// Our inbound firewall rule exists (covers Tailscale, which Windows may treat as Public).
    firewall_rule: bool,
    port: u16,
}

#[allow(dead_code)]
const FW_RULE: &str = "YeetFlip";

#[cfg(target_os = "windows")]
fn hidden(cmd: &mut std::process::Command) -> &mut std::process::Command {
    use std::os::windows::process::CommandExt;
    cmd.creation_flags(0x0800_0000)
}

fn firewall_rule_exists() -> bool {
    #[cfg(target_os = "windows")]
    {
        let mut cmd = std::process::Command::new("netsh");
        cmd.args(["advfirewall", "firewall", "show", "rule", &format!("name={FW_RULE}")]);
        return hidden(&mut cmd).output().map(|o| o.status.success()).unwrap_or(false);
    }
    #[allow(unreachable_code)]
    false
}

fn tailscale_installed() -> bool {
    let roots = ["ProgramFiles", "ProgramW6432", "ProgramFiles(x86)"];
    roots.iter().filter_map(|k| std::env::var_os(k)).any(|r| {
        let d = PathBuf::from(r).join("Tailscale");
        d.join("tailscale.exe").exists() || d.join("tailscale-ipn.exe").exists()
    })
}

#[tauri::command]
fn network_status(state: State<AppState>) -> NetStatus {
    let ip = relay_core::candidate_hosts().into_iter().find(|h| h.parse().map(relay_core::is_tailscale).unwrap_or(false));
    NetStatus {
        tailscale_installed: ip.is_some() || tailscale_installed(),
        tailscale_ip: ip,
        firewall_rule: firewall_rule_exists(),
        port: state.cfg.port,
    }
}

/// Adds an inbound rule for YeetFlip's port on every network type. Windows asks for
/// administrator permission (UAC); returns whether the rule exists afterwards.
#[tauri::command]
async fn allow_firewall(state: State<'_, AppState>) -> Result<bool, String> {
    let port = state.cfg.port;
    tauri::async_runtime::spawn_blocking(move || {
        #[cfg(target_os = "windows")]
        {
            let args = format!(
                "'advfirewall','firewall','add','rule','name={FW_RULE}','dir=in','action=allow','protocol=TCP','localport={port}','profile=any','enable=yes'"
            );
            let ps = format!("Start-Process -FilePath netsh -ArgumentList @({args}) -Verb RunAs -Wait -WindowStyle Hidden");
            let mut cmd = std::process::Command::new("powershell");
            cmd.args(["-NoProfile", "-NonInteractive", "-Command", &ps]);
            let out = hidden(&mut cmd).output().map_err(|e| e.to_string())?;
            if !out.status.success() && !firewall_rule_exists() {
                return Err("ยังไม่ได้อนุญาต (อาจกด “ไม่” ที่หน้าต่างขอสิทธิ์ผู้ดูแล)".to_string());
            }
        }
        let _ = port;
        Ok(firewall_rule_exists())
    })
    .await
    .map_err(|e| e.to_string())?
}

/// Opens a Tailscale help or download page in the default browser.
#[tauri::command]
fn open_url(url: String) -> Result<(), String> {
    let ok = ["https://tailscale.com/", "https://login.tailscale.com/"].iter().any(|p| url.starts_with(p));
    if !ok || url.contains('"') {
        return Err("ลิงก์นี้เปิดไม่ได้".into());
    }
    #[cfg(target_os = "windows")]
    {
        use std::os::windows::process::CommandExt;
        std::process::Command::new("explorer.exe").raw_arg(format!("\"{url}\"")).spawn().map_err(|e| e.to_string())?;
    }
    #[cfg(not(target_os = "windows"))]
    std::process::Command::new("xdg-open").arg(&url).spawn().map_err(|e| e.to_string())?;
    Ok(())
}

/// Opens a file in its default program (Photos, Media Player, a PDF reader…).
#[tauri::command]
fn open_file(state: State<AppState>, path: String) -> Result<(), String> {
    state.allowed(&path)?;
    #[cfg(target_os = "windows")]
    {
        use std::os::windows::process::CommandExt;
        let win = path.replace('/', "\\");
        std::process::Command::new("explorer.exe").raw_arg(format!("\"{win}\"")).spawn().map_err(|e| e.to_string())?;
    }
    #[cfg(not(target_os = "windows"))]
    std::process::Command::new("xdg-open").arg(&path).spawn().map_err(|e| e.to_string())?;
    Ok(())
}

// ---------- PDF organiser ----------

#[derive(Serialize)]
struct PdfSource {
    path: String,
    name: String,
    pages: Vec<relay_core::pdf::PageInfo>,
}

/// Page sizes and rotation for each PDF the user opens in the organiser.
#[tauri::command]
async fn pdf_open(state: State<'_, AppState>, paths: Vec<String>) -> Result<Vec<PdfSource>, String> {
    let tools = state.tools.clone();
    tauri::async_runtime::spawn_blocking(move || {
        paths
            .into_iter()
            .filter(|p| convert::kind_of(Path::new(p)) == Kind::Pdf)
            .map(|p| {
                let pages = relay_core::pdf::page_info(&tools, Path::new(&p)).map_err(|e| e.to_string())?;
                let name = Path::new(&p).file_name().map(|n| n.to_string_lossy().to_string()).unwrap_or_default();
                Ok(PdfSource { path: p, name, pages })
            })
            .collect::<Result<Vec<_>, String>>()
    })
    .await
    .map_err(|e| e.to_string())?
}

/// A page thumbnail as raw PNG bytes (the UI turns it into a blob URL).
#[tauri::command]
async fn pdf_thumb(state: State<'_, AppState>, path: String, page: u16, width: i32) -> Result<tauri::ipc::Response, String> {
    let tools = state.tools.clone();
    let png = tauri::async_runtime::spawn_blocking(move || relay_core::pdf::thumbnail_png(&tools, Path::new(&path), page, width))
        .await
        .map_err(|e| e.to_string())?
        .map_err(|e| e.to_string())?;
    Ok(tauri::ipc::Response::new(png))
}

#[derive(Serialize)]
struct Saved {
    path: String,
    name: String,
    in_library: bool,
}

/// Writes the organised page list as a new PDF next to the first source.
#[tauri::command]
async fn pdf_save(state: State<'_, AppState>, sources: Vec<String>, pages: Vec<relay_core::pdf::PageRef>) -> Result<Saved, String> {
    let tools = state.tools.clone();
    let lib = state.lib.clone();
    let converted = state.converted.clone();
    tauri::async_runtime::spawn_blocking(move || {
        let srcs: Vec<PathBuf> = sources.iter().map(PathBuf::from).collect();
        if srcs.is_empty() {
            return Err("ยังไม่มีไฟล์ PDF".to_string());
        }
        let out = relay_core::pdf::output_path(&srcs);
        relay_core::pdf::build(&tools, &srcs, &pages, &out).map_err(|e| e.to_string())?;
        converted.lock().unwrap().insert(out.clone());
        Ok(Saved {
            in_library: lib.ensure_inside(&out).is_ok(),
            name: out.file_name().map(|n| n.to_string_lossy().to_string()).unwrap_or_default(),
            path: out.to_string_lossy().to_string(),
        })
    })
    .await
    .map_err(|e| e.to_string())?
}

/// Splits pages into numbered images, reporting `pdf-export` progress { done, total }.
#[tauri::command]
async fn pdf_export_images(
    app: AppHandle,
    state: State<'_, AppState>,
    sources: Vec<String>,
    pages: Vec<relay_core::pdf::PageRef>,
    opts: relay_core::pdf::ExportOpts,
) -> Result<relay_core::pdf::ExportResult, String> {
    let tools = state.tools.clone();
    let converted = state.converted.clone();
    tauri::async_runtime::spawn_blocking(move || {
        let srcs: Vec<PathBuf> = sources.iter().map(PathBuf::from).collect();
        if srcs.is_empty() {
            return Err("ยังไม่มีไฟล์ PDF".to_string());
        }
        let res = relay_core::pdf::export_images(&tools, &srcs, &pages, &opts, &mut |done, total| {
            let _ = app.emit("pdf-export", (done, total));
        })
        .map_err(|e| e.to_string())?;
        let mut set = converted.lock().unwrap();
        set.extend(res.files.iter().map(PathBuf::from));
        set.insert(PathBuf::from(&res.folder));
        Ok(res)
    })
    .await
    .map_err(|e| e.to_string())?
}

/// Windows folder picker (where to put exported images).
#[tauri::command]
async fn pick_folder(app: AppHandle) -> Option<String> {
    use tauri_plugin_dialog::DialogExt;
    app.dialog()
        .file()
        .set_title("เลือกโฟลเดอร์สำหรับเก็บรูป")
        .blocking_pick_folder()
        .and_then(|f| f.into_path().ok())
        .map(|p| p.to_string_lossy().to_string())
}

/// Windows file picker for PDFs.
#[tauri::command]
async fn pick_pdfs(app: AppHandle) -> Vec<String> {
    use tauri_plugin_dialog::DialogExt;
    app.dialog()
        .file()
        .add_filter("PDF", &["pdf"])
        .set_title("เลือกไฟล์ PDF")
        .blocking_pick_files()
        .unwrap_or_default()
        .into_iter()
        .filter_map(|f| f.into_path().ok())
        .map(|p| p.to_string_lossy().to_string())
        .collect()
}

#[derive(Serialize)]
struct UpdateInfo {
    version: String,
    current: String,
    notes: Option<String>,
}

#[tauri::command]
fn app_version(app: AppHandle) -> String {
    app.package_info().version.to_string()
}

/// Asks GitHub Releases whether a newer, correctly signed Relay exists.
#[tauri::command]
async fn check_update(app: AppHandle) -> Result<Option<UpdateInfo>, String> {
    use tauri_plugin_updater::UpdaterExt;
    let update = app.updater().map_err(|e| e.to_string())?.check().await.map_err(|e| e.to_string())?;
    Ok(update.map(|u| UpdateInfo { version: u.version.clone(), current: u.current_version.clone(), notes: u.body.clone() }))
}

/// Downloads and installs the update (reporting `update-progress`), then restarts Relay.
#[tauri::command]
async fn install_update(app: AppHandle) -> Result<(), String> {
    use tauri_plugin_updater::UpdaterExt;
    let Some(update) = app.updater().map_err(|e| e.to_string())?.check().await.map_err(|e| e.to_string())? else {
        return Ok(());
    };
    let handle = app.clone();
    let mut received: u64 = 0;
    update
        .download_and_install(
            move |chunk, total| {
                received += chunk as u64;
                let _ = handle.emit("update-progress", (received, total));
            },
            || {},
        )
        .await
        .map_err(|e| format!("อัปเดตไม่สำเร็จ: {e}"))?;
    app.restart();
}

fn show_main(app: &AppHandle) {
    if let Some(w) = app.get_webview_window("main") {
        let _ = w.show();
        let _ = w.unminimize();
        let _ = w.set_focus();
    }
}

fn main() {
    tauri::Builder::default()
        .plugin(tauri_plugin_single_instance::init(|app, _args, _cwd| show_main(app)))
        .plugin(tauri_plugin_notification::init())
        .plugin(tauri_plugin_updater::Builder::new().build())
        .plugin(tauri_plugin_dialog::init())
        .plugin(tauri_plugin_autostart::init(
            tauri_plugin_autostart::MacosLauncher::LaunchAgent,
            Some(vec!["--hidden"]),
        ))
        .setup(|app| {
            let root = app.path().picture_dir()?.join("Relay");
            let lib = Arc::new(Library::open(root)?);
            let cfg = Config::load_or_create(&app.path().app_config_dir()?.join("config.json"))?;

            let handle = app.handle().clone();
            let tools = Arc::new(convert::Tools { ffmpeg: ffmpeg_path(), pdfium: pdfium_path(app.handle()) });
            let server_error = match relay_core::bind(cfg.port) {
                Ok(server) => {
                    relay_core::serve(server, lib.clone(), tools.clone(), cfg.token.clone(), relay_core::pc_name(), move |photo| {
                        let _ = handle.emit("photo-received", &photo);
                        let _ = handle
                            .notification()
                            .builder()
                            .title("ได้รับไฟล์ใหม่จากโทรศัพท์")
                            .body(format!("{} · หมวด {}", photo.name, photo.category))
                            .show();
                    });
                    None
                }
                Err(e) => Some(format!("เปิดพอร์ต {} ไม่ได้: {e}", cfg.port)),
            };
            app.manage(AppState {
                lib,
                cfg,
                server_error,
                converted: Arc::new(Mutex::new(HashSet::new())),
                tools,
                next_job: AtomicU64::new(1),
            });

            {
                use tauri_plugin_autostart::ManagerExt;
                let auto = app.autolaunch();
                if !auto.is_enabled().unwrap_or(true) {
                    let _ = auto.enable();
                }
            }

            let open = MenuItem::with_id(app, "open", "เปิด YeetFlip", true, None::<&str>)?;
            let quit = MenuItem::with_id(app, "quit", "ปิด YeetFlip (หยุดรับไฟล์)", true, None::<&str>)?;
            let menu = Menu::with_items(app, &[&open, &quit])?;
            TrayIconBuilder::with_id("relay")
                .icon(app.default_window_icon().cloned().expect("bundle icon"))
                .tooltip("YeetFlip · พร้อมรับไฟล์")
                .menu(&menu)
                .show_menu_on_left_click(false)
                .on_menu_event(|app, ev| match ev.id.as_ref() {
                    "open" => show_main(app),
                    "quit" => app.exit(0),
                    _ => {}
                })
                .on_tray_icon_event(|tray, ev| {
                    if let TrayIconEvent::Click { button: MouseButton::Left, button_state: MouseButtonState::Up, .. } = ev {
                        show_main(tray.app_handle());
                    }
                })
                .build(app)?;

            if !std::env::args().any(|a| a == "--hidden") {
                show_main(app.handle());
            }
            Ok(())
        })
        .on_window_event(|window, event| {
            // Closing the window keeps Relay running in the tray so photos still arrive.
            if let WindowEvent::CloseRequested { api, .. } = event {
                let _ = window.hide();
                api.prevent_close();
            }
        })
        .invoke_handler(tauri::generate_handler![
            categories,
            list_photos,
            library_root,
            pairing,
            move_photo,
            copy_image,
            reveal,
            open_file,
            network_status,
            allow_firewall,
            open_url,
            conversion_targets,
            convert_files,
            app_version,
            check_update,
            install_update,
            pdf_open,
            pdf_thumb,
            pdf_save,
            pdf_export_images,
            pick_folder,
            pick_pdfs
        ])
        .run(tauri::generate_context!())
        .expect("error while running YeetFlip");
}
