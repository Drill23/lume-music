; Lume Music 8.0.13 para Windows — Instalador Universal (Windows 7 sem SP1 até Windows 11/12 · 32 e 64 bits)
Unicode true
!include "MUI2.nsh"
!include "x64.nsh"
!include "WinVer.nsh"
!include "LogicLib.nsh"

!ifndef VERSION
  !define VERSION "8.0.13"
!endif

Name "Lume Music"
OutFile "..\outputs\8.0.13\windows\Instalar-Lume-Music-${VERSION}.exe"
InstallDir "$LOCALAPPDATA\Programs\LumeMusic"
RequestExecutionLevel user
SetCompressor /SOLID lzma
BrandingText "Lume Music · Demerzel Studio"
VIProductVersion "${VERSION}.0"
VIAddVersionKey "ProductName" "Lume Music"
VIAddVersionKey "FileDescription" "Instalador Universal do Lume Music (Windows 7, 8, 10 e 11 · 32 e 64 bits)"
VIAddVersionKey "FileVersion" "${VERSION}"
VIAddVersionKey "ProductVersion" "${VERSION}"
VIAddVersionKey "CompanyName" "Demerzel Studio"
VIAddVersionKey "LegalCopyright" "Demerzel Studio"

!define MUI_ICON "assets\lume-music.ico"
!define MUI_UNICON "assets\lume-music.ico"
!define MUI_ABORTWARNING
!define MUI_FINISHPAGE_RUN "$INSTDIR\LumeMusic.exe"
!define MUI_FINISHPAGE_RUN_TEXT "Abrir o Lume Music agora"

!insertmacro MUI_PAGE_WELCOME
!insertmacro MUI_PAGE_INSTFILES
!insertmacro MUI_PAGE_FINISH
!insertmacro MUI_UNPAGE_CONFIRM
!insertmacro MUI_UNPAGE_INSTFILES
!insertmacro MUI_LANGUAGE "PortugueseBR"

!macro ClosePlayer
  ; Request a normal exit so the app can persist the queue. Wait for the
  ; desktop mutex even when the old player is using the browser fallback.
  close_lume:
  FindWindow $0 "LumeMusicWindow"
  StrCmp $0 0 +2
  SendMessage $0 0x0010 0 0 /TIMEOUT=3000
  StrCpy $1 0
  wait_lume:
  System::Call 'kernel32::OpenMutexW(i 0x100000, i 0, w "Local\LumeMusicDesktopSingleInstance") p.r0'
  StrCmp $0 0 closed_lume
  System::Call 'kernel32::CloseHandle(p r0)'
  Sleep 250
  IntOp $1 $1 + 1
  IntCmp $1 24 still_open wait_lume still_open
  still_open:
  MessageBox MB_RETRYCANCEL|MB_ICONEXCLAMATION "Feche o Lume Music, inclusive a janela da versão portátil, e aguarde até 45 segundos. Sua biblioteca será mantida." /SD IDCANCEL IDRETRY close_lume
  Abort "O player anterior ainda está aberto."
  closed_lume:
!macroend

; Baixa dependências oficiais usando o próprio LumeMusic.exe (TLS 1.2/1.3 + CAs embutidos até no Win7 sem SP1!)
!macro DownloadDep URL DEST
  nsExec::ExecToStack `"$INSTDIR\LumeMusic.exe" -fetch-dep "${URL}" "${DEST}"`
  Pop $0
  Pop $1
  ${If} $0 != 0
    nsExec::ExecToStack `curl.exe -fsSL --retry 2 --connect-timeout 15 -o "${DEST}" "${URL}"`
    Pop $0
    Pop $1
    ${If} $0 != 0
      nsExec::ExecToStack `powershell -NoProfile -NonInteractive -ExecutionPolicy Bypass -Command "[Net.ServicePointManager]::SecurityProtocol = 3072 -bor 768 -bor 192; (New-Object System.Net.WebClient).DownloadFile('${URL}', '${DEST}')"`
      Pop $0
      Pop $1
      ${If} $0 != 0
        NSISdl::download /TIMEOUT=25000 "${URL}" "${DEST}"
        Pop $0
      ${EndIf}
    ${EndIf}
  ${EndIf}
!macroend

Function CheckWebView2
  StrCpy $R3 ""
  ${If} ${RunningX64}
    SetRegView 64
    ReadRegStr $R3 HKLM "SOFTWARE\Microsoft\EdgeUpdate\Clients\{F3017226-FE2A-4295-8BDF-00C3A9A7E4C5}" "pv"
    ${If} $R3 == ""
      ReadRegStr $R3 HKCU "SOFTWARE\Microsoft\EdgeUpdate\Clients\{F3017226-FE2A-4295-8BDF-00C3A9A7E4C5}" "pv"
    ${EndIf}
  ${EndIf}
  ${If} $R3 == ""
    SetRegView 32
    ReadRegStr $R3 HKLM "SOFTWARE\Microsoft\EdgeUpdate\Clients\{F3017226-FE2A-4295-8BDF-00C3A9A7E4C5}" "pv"
    ${If} $R3 == ""
      ReadRegStr $R3 HKCU "SOFTWARE\Microsoft\EdgeUpdate\Clients\{F3017226-FE2A-4295-8BDF-00C3A9A7E4C5}" "pv"
    ${EndIf}
  ${EndIf}
  SetRegView default
FunctionEnd

Function CheckLegacyBrowser
  StrCpy $R2 "0"
  IfFileExists "$PROGRAMFILES\Microsoft\Edge\Application\msedge.exe" lb_ok
  IfFileExists "$PROGRAMFILES32\Microsoft\Edge\Application\msedge.exe" lb_ok
  IfFileExists "$PROGRAMFILES\Google\Chrome\Application\chrome.exe" lb_ok
  IfFileExists "$PROGRAMFILES32\Google\Chrome\Application\chrome.exe" lb_ok
  IfFileExists "$PROGRAMFILES\Supermium\chrome.exe" lb_ok
  IfFileExists "$LOCALAPPDATA\Supermium\Application\chrome.exe" lb_ok
  IfFileExists "$PROGRAMFILES\Mozilla Firefox\firefox.exe" lb_ok
  IfFileExists "$PROGRAMFILES32\Mozilla Firefox\firefox.exe" lb_ok
  StrCpy $R2 "1"
  lb_ok:
FunctionEnd

Function EnsureDependencies
  InitPluginsDir
  StrCpy $R1 "0"
  StrCpy $R2 "0"
  Call CheckWebView2

  ${If} ${AtLeastWin10}
    ${If} $R3 == ""
      StrCpy $R1 "1"
    ${EndIf}
  ${Else}
    ${If} $R3 == ""
      Call CheckLegacyBrowser
    ${EndIf}
  ${EndIf}

  ; Windows 10/11 (incluindo Lite): instala WebView2 Runtime para janela nativa
  ${If} $R1 == "1"
    DetailPrint "Instalando Microsoft Edge WebView2 (janela nativa do Lume Music)..."
    !insertmacro DownloadDep "https://go.microsoft.com/fwlink/p/?LinkId=2124703" "$PLUGINSDIR\WebView2Setup.exe"
    IfFileExists "$PLUGINSDIR\WebView2Setup.exe" 0 wv2_done
      ExecWait '"$PLUGINSDIR\WebView2Setup.exe" /silent /install' $0
    wv2_done:
  ${EndIf}

  ; Windows 7/8 sem navegador moderno: instala Firefox 115 ESR automaticamente
  ${If} $R2 == "1"
    DetailPrint "Instalando navegador compatível para Windows 7/8 (Firefox 115 ESR)..."
    ${If} ${RunningX64}
      !insertmacro DownloadDep "https://download.mozilla.org/?product=firefox-esr115-latest-ssl&os=win64&lang=pt-BR" "$PLUGINSDIR\firefox-esr.exe"
    ${Else}
      !insertmacro DownloadDep "https://download.mozilla.org/?product=firefox-esr115-latest-ssl&os=win&lang=pt-BR" "$PLUGINSDIR\firefox-esr.exe"
    ${EndIf}
    IfFileExists "$PLUGINSDIR\firefox-esr.exe" 0 ff_done
      ExecWait '"$PLUGINSDIR\firefox-esr.exe" /S' $0
    ff_done:
  ${EndIf}
FunctionEnd

Section "Lume Music" SecMain
  SetOutPath "$INSTDIR\.lume-next"
  SetOverwrite on
  DetailPrint "Preparando a nova versão antes de substituir a anterior..."
  ${If} ${RunningX64}
    DetailPrint "Instalando Lume Music 64 bits..."
    ${If} ${AtLeastWin10}
      File "/oname=LumeMusic.exe" "..\outputs\8.0.13\windows\LumeMusic-x64.exe"
    ${Else}
      File "/oname=LumeMusic.exe" "..\outputs\8.0.13\windows\LumeMusic-legacy-x64.exe"
    ${EndIf}
    File "/oname=WebView2Loader.dll" "bin-x64\WebView2Loader.dll"
  ${Else}
    DetailPrint "Instalando Lume Music 32 bits (Windows 7/8/10 x86)..."
    ${If} ${AtLeastWin10}
      File "/oname=LumeMusic.exe" "..\outputs\8.0.13\windows\LumeMusic-x86.exe"
    ${Else}
      File "/oname=LumeMusic.exe" "..\outputs\8.0.13\windows\LumeMusic-legacy-x86.exe"
    ${EndIf}
    File "/oname=WebView2Loader.dll" "bin-x86\WebView2Loader.dll"
  ${EndIf}
  File "assets\lume-music.ico"


  SetOutPath "$INSTDIR"
  IfFileExists "$INSTDIR\.lume-next\LumeMusic.exe" 0 incomplete
  IfFileExists "$INSTDIR\.lume-next\WebView2Loader.dll" 0 incomplete
  !insertmacro ClosePlayer
  DetailPrint "Substituindo o player e mantendo a biblioteca e as preferências..."
  ; Recover interrupted replacements before preparing the next one.
  IfFileExists "$INSTDIR\LumeMusic.exe" +2 0
    Rename "$INSTDIR\LumeMusic.exe.previous" "$INSTDIR\LumeMusic.exe"
  IfFileExists "$INSTDIR\WebView2Loader.dll" +2 0
    Rename "$INSTDIR\WebView2Loader.dll.previous" "$INSTDIR\WebView2Loader.dll"
  IfFileExists "$INSTDIR\LumeMusic.exe" 0 backup_dll
    Delete "$INSTDIR\LumeMusic.exe.previous"
    ClearErrors
    Rename "$INSTDIR\LumeMusic.exe" "$INSTDIR\LumeMusic.exe.previous"
    IfErrors incomplete
  backup_dll:
  IfFileExists "$INSTDIR\WebView2Loader.dll" 0 replace_files
    Delete "$INSTDIR\WebView2Loader.dll.previous"
    ClearErrors
    Rename "$INSTDIR\WebView2Loader.dll" "$INSTDIR\WebView2Loader.dll.previous"
    IfErrors restore_exe
  replace_files:
  ClearErrors
  Rename "$INSTDIR\.lume-next\WebView2Loader.dll" "$INSTDIR\WebView2Loader.dll"
  IfErrors restore_dll
  Rename "$INSTDIR\.lume-next\LumeMusic.exe" "$INSTDIR\LumeMusic.exe"
  IfErrors remove_dll
  IfFileExists "$INSTDIR\LumeMusic.exe" installed remove_dll
  remove_dll:
    Delete "$INSTDIR\WebView2Loader.dll"
  restore_dll:
    Rename "$INSTDIR\WebView2Loader.dll.previous" "$INSTDIR\WebView2Loader.dll"
  restore_exe:
    Rename "$INSTDIR\LumeMusic.exe.previous" "$INSTDIR\LumeMusic.exe"
  incomplete:
    Abort "Não foi possível substituir o player. Feche o aplicativo e tente novamente."
  installed:
  Delete "$INSTDIR\WebView2Loader.dll.previous"
  Delete "$INSTDIR\LumeMusic.exe.previous"
  Delete "$INSTDIR\WebView2Loader.dll.old"
  Delete "$INSTDIR\LumeMusic.exe.old"
  Delete "$INSTDIR\lume-music.ico"
  Rename "$INSTDIR\.lume-next\lume-music.ico" "$INSTDIR\lume-music.ico"
  RMDir "$INSTDIR\.lume-next"
  Call EnsureDependencies

  SetOutPath "$INSTDIR"
  CreateShortcut "$DESKTOP\Lume Music.lnk" "$INSTDIR\LumeMusic.exe" "" "$INSTDIR\lume-music.ico" 0
  CreateDirectory "$SMPROGRAMS\Lume Music"
  CreateShortcut "$SMPROGRAMS\Lume Music\Lume Music.lnk" "$INSTDIR\LumeMusic.exe" "" "$INSTDIR\lume-music.ico" 0
  CreateShortcut "$SMPROGRAMS\Lume Music\Desinstalar Lume Music.lnk" "$INSTDIR\Desinstalar.exe"

  WriteUninstaller "$INSTDIR\Desinstalar.exe"
  WriteRegStr HKCU "Software\Microsoft\Windows\CurrentVersion\Uninstall\LumeMusic" "DisplayName" "Lume Music"
  WriteRegStr HKCU "Software\Microsoft\Windows\CurrentVersion\Uninstall\LumeMusic" "DisplayVersion" "${VERSION}"
  WriteRegStr HKCU "Software\Microsoft\Windows\CurrentVersion\Uninstall\LumeMusic" "InstallLocation" "$INSTDIR"
  WriteRegStr HKCU "Software\Microsoft\Windows\CurrentVersion\Uninstall\LumeMusic" "Publisher" "Demerzel Studio"
  WriteRegStr HKCU "Software\Microsoft\Windows\CurrentVersion\Uninstall\LumeMusic" "DisplayIcon" "$INSTDIR\lume-music.ico"
  WriteRegStr HKCU "Software\Microsoft\Windows\CurrentVersion\Uninstall\LumeMusic" "UninstallString" '"$INSTDIR\Desinstalar.exe"'
  WriteRegDWORD HKCU "Software\Microsoft\Windows\CurrentVersion\Uninstall\LumeMusic" "NoModify" 1
  WriteRegDWORD HKCU "Software\Microsoft\Windows\CurrentVersion\Uninstall\LumeMusic" "NoRepair" 1

  WriteRegStr HKCU "Software\Classes\lumemusic" "" "URL:Lume Music"
  WriteRegStr HKCU "Software\Classes\lumemusic" "URL Protocol" ""
  WriteRegStr HKCU "Software\Classes\lumemusic\DefaultIcon" "" "$INSTDIR\lume-music.ico"
  WriteRegStr HKCU "Software\Classes\lumemusic\shell\open\command" "" '"$INSTDIR\LumeMusic.exe" "%1"'
SectionEnd

Section "Uninstall"
  !insertmacro ClosePlayer
  Sleep 600
  Delete "$DESKTOP\Lume Music.lnk"
  RMDir /r "$SMPROGRAMS\Lume Music"
  Delete "$INSTDIR\LumeMusic.exe"
  Delete "$INSTDIR\WebView2Loader.dll"
  Delete "$INSTDIR\lume-music.ico"
  Delete "$INSTDIR\Desinstalar.exe"
  RMDir "$INSTDIR"
  DeleteRegKey HKCU "Software\Microsoft\Windows\CurrentVersion\Uninstall\LumeMusic"
  DeleteRegKey HKCU "Software\Classes\lumemusic"
SectionEnd
