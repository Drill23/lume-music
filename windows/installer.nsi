; Lume Music 7.1.0 para Windows — Instalador Universal (Windows 7 sem SP1 até Windows 11/12 · 32 e 64 bits)
Unicode true
!include "MUI2.nsh"
!include "x64.nsh"
!include "WinVer.nsh"
!include "LogicLib.nsh"

!ifndef VERSION
  !define VERSION "7.1.0"
!endif

Name "Lume Music"
OutFile "..\outputs\7.1.0\windows\Instalar-Lume-Music-${VERSION}.exe"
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

!macro KillOwnProcesses
  nsExec::Exec `taskkill /F /T /IM LumeMusic.exe`
!macroend

!macro CleanOldBinary DIRPATH FILE
  IfFileExists "${DIRPATH}\${FILE}" 0 +5
    Delete "${DIRPATH}\${FILE}"
    IfFileExists "${DIRPATH}\${FILE}" 0 +3
      Rename "${DIRPATH}\${FILE}" "${DIRPATH}\${FILE}.old"
      Delete /REBOOTOK "${DIRPATH}\${FILE}.old"
!macroend

; Remove Mark-of-the-Web (Zone.Identifier) para evitar falsos bloqueios de SmartScreen/Defender após instalação
!macro UnblockFile FILEPATH
  System::Call 'Kernel32::DeleteFileW(w "${FILEPATH}:Zone.Identifier")'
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

Function VerifyInstalledFiles
  IfFileExists "$INSTDIR\LumeMusic.exe" verify_ok 0
  IfSilent verify_ok
  MessageBox MB_OK|MB_ICONEXCLAMATION "Atenção: o antivírus ou Windows Defender bloqueou a gravação do LumeMusic.exe.$\r$\n$\r$\nComo resolver em 3 passos:$\r$\n1. Abra Segurança do Windows → Proteção contra vírus e ameaças → Histórico de proteção.$\r$\n2. Selecione o item do Lume Music e clique em Permitir / Restaurar.$\r$\n3. Execute este instalador novamente."
verify_ok:
FunctionEnd

Section "Lume Music" SecMain
  !insertmacro KillOwnProcesses
  Sleep 600
  !insertmacro CleanOldBinary "$INSTDIR" "LumeMusic.exe"
  !insertmacro CleanOldBinary "$INSTDIR" "WebView2Loader.dll"

  SetOutPath "$INSTDIR"
  ${If} ${RunningX64}
    DetailPrint "Instalando Lume Music 64 bits..."
    ${If} ${AtLeastWin10}
      File "/oname=LumeMusic.exe" "..\outputs\7.1.0\windows\LumeMusic-x64.exe"
    ${Else}
      File "/oname=LumeMusic.exe" "..\outputs\7.1.0\windows\LumeMusic-legacy-x64.exe"
    ${EndIf}
    File "/oname=WebView2Loader.dll" "bin-x64\WebView2Loader.dll"
  ${Else}
    DetailPrint "Instalando Lume Music 32 bits (Windows 7/8/10 x86)..."
    ${If} ${AtLeastWin10}
      File "/oname=LumeMusic.exe" "..\outputs\7.1.0\windows\LumeMusic-x86.exe"
    ${Else}
      File "/oname=LumeMusic.exe" "..\outputs\7.1.0\windows\LumeMusic-legacy-x86.exe"
    ${EndIf}
    File "/oname=WebView2Loader.dll" "bin-x86\WebView2Loader.dll"
  ${EndIf}
  File "assets\lume-music.ico"

  !insertmacro UnblockFile "$INSTDIR\LumeMusic.exe"
  !insertmacro UnblockFile "$INSTDIR\WebView2Loader.dll"

  Sleep 300
  Call VerifyInstalledFiles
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
  !insertmacro KillOwnProcesses
  Sleep 600
  Delete "$DESKTOP\Lume Music.lnk"
  RMDir /r "$SMPROGRAMS\Lume Music"
  RMDir /r "$INSTDIR"
  DeleteRegKey HKCU "Software\Microsoft\Windows\CurrentVersion\Uninstall\LumeMusic"
  DeleteRegKey HKCU "Software\Classes\lumemusic"
SectionEnd
