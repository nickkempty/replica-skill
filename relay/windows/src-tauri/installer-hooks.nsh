;; YeetFlip installer hooks (Tauri NSIS).

!macro NSIS_HOOK_POSTINSTALL
  ; Windows keeps showing a pinned or cached icon after an app changes its icon.
  ; Tell the shell that icons changed and rebuild its icon cache.
  System::Call 'shell32::SHChangeNotify(i 0x08000000, i 0, p 0, p 0)'
  nsExec::Exec '"$SYSDIR\ie4uinit.exe" -show'
!macroend
