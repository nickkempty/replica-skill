#![cfg_attr(not(debug_assertions), windows_subsystem = "windows")]

use relay_core::{Config, Library, Photo, CATEGORIES};
use serde::Serialize;
use std::path::Path;
use std::sync::Arc;
use tauri::menu::{Menu, MenuItem};
use tauri::tray::{MouseButton, MouseButtonState, TrayIconBuilder, TrayIconEvent};
use tauri::{AppHandle, Emitter, Manager, State, WindowEvent};
use tauri_plugin_notification::NotificationExt;

struct AppState {
    lib: Arc<Library>,
    cfg: Config,
    server_error: Option<String>,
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
    state.lib.ensure_inside(Path::new(&path)).map_err(|e| e.to_string())?;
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
            state.lib.ensure_inside(Path::new(p)).map_err(|e| e.to_string())?;
            p.clone()
        }
        None => state.lib.root().to_string_lossy().to_string(),
    };
    #[cfg(target_os = "windows")]
    {
        let mut cmd = std::process::Command::new("explorer");
        if path.is_some() {
            cmd.arg(format!("/select,{target}"));
        } else {
            cmd.arg(&target);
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
        .plugin(tauri_plugin_autostart::init(
            tauri_plugin_autostart::MacosLauncher::LaunchAgent,
            Some(vec!["--hidden"]),
        ))
        .setup(|app| {
            let root = app.path().picture_dir()?.join("Relay");
            let lib = Arc::new(Library::open(root)?);
            let cfg = Config::load_or_create(&app.path().app_config_dir()?.join("config.json"))?;

            let handle = app.handle().clone();
            let server_error = match relay_core::bind(cfg.port) {
                Ok(server) => {
                    relay_core::serve(server, lib.clone(), cfg.token.clone(), relay_core::pc_name(), move |photo| {
                        let _ = handle.emit("photo-received", &photo);
                        let _ = handle
                            .notification()
                            .builder()
                            .title("ได้รับรูปใหม่จากโทรศัพท์")
                            .body(format!("{} · หมวด {}", photo.name, photo.category))
                            .show();
                    });
                    None
                }
                Err(e) => Some(format!("เปิดพอร์ต {} ไม่ได้: {e}", cfg.port)),
            };
            app.manage(AppState { lib, cfg, server_error });

            {
                use tauri_plugin_autostart::ManagerExt;
                let auto = app.autolaunch();
                if !auto.is_enabled().unwrap_or(true) {
                    let _ = auto.enable();
                }
            }

            let open = MenuItem::with_id(app, "open", "เปิด Relay", true, None::<&str>)?;
            let quit = MenuItem::with_id(app, "quit", "ปิด Relay (หยุดรับรูป)", true, None::<&str>)?;
            let menu = Menu::with_items(app, &[&open, &quit])?;
            TrayIconBuilder::with_id("relay")
                .icon(app.default_window_icon().cloned().expect("bundle icon"))
                .tooltip("Relay · พร้อมรับรูป")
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
            reveal
        ])
        .run(tauri::generate_context!())
        .expect("error while running Relay");
}
