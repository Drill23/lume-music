//go:build windows

package main

import (
	"errors"
	"fmt"
	"golang.org/x/sys/windows/registry"
	"os"
	"os/exec"
	"path/filepath"
	"runtime"
	"strings"
	"sync"
	"sync/atomic"
	"syscall"
	"unsafe"

	"github.com/jchv/go-webview2/pkg/edge"
	"github.com/jchv/go-webview2/webviewloader"
)

var (
	kernel32                      = syscall.NewLazyDLL("kernel32.dll")
	user32                        = syscall.NewLazyDLL("user32.dll")
	dwmapi                        = syscall.NewLazyDLL("dwmapi.dll")
	gdi32                         = syscall.NewLazyDLL("gdi32.dll")
	procCreateMutexW              = kernel32.NewProc("CreateMutexW")
	procGetModuleHandleW          = kernel32.NewProc("GetModuleHandleW")
	procGetCurrentThreadId        = kernel32.NewProc("GetCurrentThreadId")
	procDwmSetWindowAttribute     = dwmapi.NewProc("DwmSetWindowAttribute")
	procCreateSolidBrush          = gdi32.NewProc("CreateSolidBrush")
	procDeleteObject              = gdi32.NewProc("DeleteObject")
	procRegisterClassExW          = user32.NewProc("RegisterClassExW")
	procCreateWindowExW           = user32.NewProc("CreateWindowExW")
	procDestroyWindow             = user32.NewProc("DestroyWindow")
	procDefWindowProcW            = user32.NewProc("DefWindowProcW")
	procGetMessageW               = user32.NewProc("GetMessageW")
	procTranslateMessage          = user32.NewProc("TranslateMessage")
	procDispatchMessageW          = user32.NewProc("DispatchMessageW")
	procPostQuitMessage           = user32.NewProc("PostQuitMessage")
	procPostMessageW              = user32.NewProc("PostMessageW")
	procShowWindow                = user32.NewProc("ShowWindow")
	procUpdateWindow              = user32.NewProc("UpdateWindow")
	procGetClientRect             = user32.NewProc("GetClientRect")
	procGetSystemMetrics          = user32.NewProc("GetSystemMetrics")
	procLoadImageW                = user32.NewProc("LoadImageW")
	procLoadCursorW               = user32.NewProc("LoadCursorW")
	procSendMessageW              = user32.NewProc("SendMessageW")
	procSetProcessDPIAware        = user32.NewProc("SetProcessDPIAware")
	procSetProcessDpiAwarenessCtx = user32.NewProc("SetProcessDpiAwarenessContext")
	procFindWindowW               = user32.NewProc("FindWindowW")
	procSetForegroundWindow       = user32.NewProc("SetForegroundWindow")
)

const (
	wmDestroy     = 0x0002
	wmMove        = 0x0003
	wmSize        = 0x0005
	wmActivate    = 0x0006
	wmClose       = 0x0010
	wmShowWindow  = 0x0018
	wmSetIcon     = 0x0080
	wmMoving      = 0x0216
	waInactive    = 0
	csDblClks     = 0x0008
	wsOverlapped  = 0x00CF0000
	wsClipChild   = 0x02000000
	swShow        = 5
	swRestore     = 9
	smCXScreen    = 0
	smCYScreen    = 1
	imageIcon     = 1
	lrLoadFile    = 0x0010
	lrDefaultSize = 0x0040
	idcArrow      = 32512
	bgColorRef    = 0x00130B0B // #0B0B13 em COLORREF (0x00BBGGRR)
)

type winRect struct{ Left, Top, Right, Bottom int32 }
type winPoint struct{ X, Y int32 }
type winMsg struct {
	Hwnd    uintptr
	Message uint32
	WParam  uintptr
	LParam  uintptr
	Time    uint32
	Pt      winPoint
}
type winWndClassExW struct {
	CbSize        uint32
	Style         uint32
	LpfnWndProc   uintptr
	CbClsExtra    int32
	CbWndExtra    int32
	HInstance     uintptr
	HIcon         uintptr
	HCursor       uintptr
	HbrBackground uintptr
	LpszMenuName  *uint16
	LpszClassName *uint16
	HIconSm       uintptr
}

type nativeWindow struct {
	hwnd     uintptr
	bgBrush  uintptr
	chromium *edge.Chromium
	closed   atomic.Bool
}

var (
	winMu     sync.RWMutex
	winByHwnd = map[uintptr]*nativeWindow{}
	wndProcCB = syscall.NewCallback(lumeMusicWndProc)
	classOnce sync.Once
	dpiOnce   sync.Once
	mutexKeep uintptr
)

func ensureSingleInstance() bool {
	name, _ := syscall.UTF16PtrFromString("Local\\LumeMusicDesktopSingleInstance")
	h, _, err := procCreateMutexW.Call(0, 0, uintptr(unsafe.Pointer(name)))
	if h != 0 {
		mutexKeep = h
	}
	// ERROR_ALREADY_EXISTS = 183
	if errno, ok := err.(syscall.Errno); ok && errno == 183 {
		// Traz a janela já aberta do Lume Music para frente!
		cls, _ := syscall.UTF16PtrFromString("LumeMusicWindow")
		if existing, _, _ := procFindWindowW.Call(uintptr(unsafe.Pointer(cls)), 0); existing != 0 {
			_, _, _ = procShowWindow.Call(existing, swRestore)
			_, _, _ = procSetForegroundWindow.Call(existing)
		}
		return false
	}
	return true
}

func ensureDPIAwareness() {
	dpiOnce.Do(func() {
		if procSetProcessDpiAwarenessCtx.Find() == nil {
			if r, _, _ := procSetProcessDpiAwarenessCtx.Call(^uintptr(3)); r != 0 {
				return
			}
		}
		if procSetProcessDPIAware.Find() == nil {
			_, _, _ = procSetProcessDPIAware.Call()
		}
	})
}

func lumeMusicWndProc(hwnd, msg, wp, lp uintptr) uintptr {
	winMu.RLock()
	w := winByHwnd[hwnd]
	winMu.RUnlock()
	if w == nil {
		r, _, _ := procDefWindowProcW.Call(hwnd, msg, wp, lp)
		return r
	}
	switch uint32(msg) {
	case wmMove, wmMoving:
		if w.chromium != nil {
			_ = w.chromium.NotifyParentWindowPositionChanged()
		}
		return 0
	case wmSize:
		if w.chromium != nil {
			w.chromium.Resize()
		}
		return 0
	case wmShowWindow:
		if wp != 0 && w.chromium != nil {
			_ = w.chromium.Show()
			w.chromium.Resize()
		}
		return 0
	case wmActivate:
		if wp != waInactive && w.chromium != nil {
			w.chromium.Focus()
		}
		return 0
	case wmClose:
		_, _, _ = procDestroyWindow.Call(hwnd)
		return 0
	case wmDestroy:
		w.closed.Store(true)
		winMu.Lock()
		delete(winByHwnd, hwnd)
		winMu.Unlock()
		if w.bgBrush != 0 {
			_, _, _ = procDeleteObject.Call(w.bgBrush)
			w.bgBrush = 0
		}
		_, _, _ = procPostQuitMessage.Call(0)
		return 0
	}
	r, _, _ := procDefWindowProcW.Call(hwnd, msg, wp, lp)
	return r
}

func findAppIconPath() string {
	exe, err := os.Executable()
	if err == nil {
		dir := filepath.Dir(exe)
		for _, rel := range []string{"lume-music.ico", filepath.Join("assets", "lume-music.ico"), filepath.Join("bin", "lume-music.ico")} {
			p := filepath.Join(dir, rel)
			if _, st := os.Stat(p); st == nil {
				return p
			}
		}
	}
	return ""
}

// runNativeWindow tenta abrir a janela nativa Win32 + WebView2 (com ícone oficial e barra escura).
// Retorna false se WebView2 não estiver disponível (ex.: Windows 7/8), permitindo fallback automático para navegador!
func runNativeWindow(appURL, dataDir string) (bool, error) {
	runtime.LockOSThread()
	defer runtime.UnlockOSThread()
	ensureDPIAwareness()

	ver, err := webviewloader.GetInstalledVersion()
	if err != nil || strings.TrimSpace(ver) == "" {
		return false, fmt.Errorf("WebView2 indisponível: %v", err)
	}

	userDataDir := filepath.Join(dataDir, "webview2")
	_ = os.MkdirAll(userDataDir, 0o755)

	hinst, _, _ := procGetModuleHandleW.Call(0)
	cursor, _, _ := procLoadCursorW.Call(0, idcArrow)
	bgBrush, _, _ := procCreateSolidBrush.Call(bgColorRef)

	var icon uintptr
	if iconPath := findAppIconPath(); iconPath != "" {
		if p16, uerr := syscall.UTF16PtrFromString(iconPath); uerr == nil {
			icon, _, _ = procLoadImageW.Call(0, uintptr(unsafe.Pointer(p16)), imageIcon, 0, 0, lrLoadFile|lrDefaultSize)
		}
	}
	// Fallback: carrega o ícone embutido no recurso PE do próprio .exe (resource ID 1)
	if icon == 0 {
		icon, _, _ = procLoadImageW.Call(hinst, 1, imageIcon, 0, 0, lrDefaultSize)
	}

	clsName, _ := syscall.UTF16PtrFromString("LumeMusicWindow")
	classOnce.Do(func() {
		wc := winWndClassExW{
			CbSize:        uint32(unsafe.Sizeof(winWndClassExW{})),
			Style:         csDblClks,
			LpfnWndProc:   wndProcCB,
			HInstance:     hinst,
			HIcon:         icon,
			HIconSm:       icon,
			HCursor:       cursor,
			HbrBackground: bgBrush,
			LpszClassName: clsName,
		}
		_, _, _ = procRegisterClassExW.Call(uintptr(unsafe.Pointer(&wc)))
	})

	screenW, _, _ := procGetSystemMetrics.Call(smCXScreen)
	screenH, _, _ := procGetSystemMetrics.Call(smCYScreen)
	winW, winH := uintptr(1340), uintptr(840)
	if screenW > 120 && winW > screenW-48 {
		winW = screenW - 48
	}
	if screenH > 120 && winH > screenH-80 {
		winH = screenH - 80
	}
	posX := uintptr(0)
	posY := uintptr(0)
	if screenW > winW {
		posX = (screenW - winW) / 2
	}
	if screenH > winH {
		posY = (screenH - winH) / 2
	}

	title16, _ := syscall.UTF16PtrFromString("Lume Music")
	hwnd, _, _ := procCreateWindowExW.Call(
		0,
		uintptr(unsafe.Pointer(clsName)),
		uintptr(unsafe.Pointer(title16)),
		wsOverlapped|wsClipChild,
		posX, posY, winW, winH,
		0, 0, hinst, 0,
	)
	if hwnd == 0 {
		if bgBrush != 0 {
			_, _, _ = procDeleteObject.Call(bgBrush)
		}
		return false, errors.New("falha ao criar janela Win32")
	}

	if icon != 0 {
		_, _, _ = procSendMessageW.Call(hwnd, wmSetIcon, 1, icon)
		_, _, _ = procSendMessageW.Call(hwnd, wmSetIcon, 0, icon)
	}

	dark := int32(1)
	_, _, _ = procDwmSetWindowAttribute.Call(hwnd, 20, uintptr(unsafe.Pointer(&dark)), unsafe.Sizeof(dark))
	_, _, _ = procDwmSetWindowAttribute.Call(hwnd, 19, uintptr(unsafe.Pointer(&dark)), unsafe.Sizeof(dark))
	caption := uint32(bgColorRef)
	_, _, _ = procDwmSetWindowAttribute.Call(hwnd, 35, uintptr(unsafe.Pointer(&caption)), unsafe.Sizeof(caption))

	nw := &nativeWindow{hwnd: hwnd, bgBrush: bgBrush}
	winMu.Lock()
	winByHwnd[hwnd] = nw
	winMu.Unlock()

	_, _, _ = procShowWindow.Call(hwnd, swShow)
	_, _, _ = procUpdateWindow.Call(hwnd)

	_ = os.Setenv("WEBVIEW2_ADDITIONAL_BROWSER_ARGUMENTS", "--autoplay-policy=no-user-gesture-required")
	cr := edge.NewChromium()
	cr.DataPath = userDataDir
	if !cr.Embed(hwnd) {
		_, _, _ = procDestroyWindow.Call(hwnd)
		return false, errors.New("WebView2 Embed falhou")
	}
	nw.chromium = cr
	cr.Resize()
	cr.Navigate(appURL)

	var m winMsg
	for {
		ret, _, _ := procGetMessageW.Call(uintptr(unsafe.Pointer(&m)), 0, 0, 0)
		if int32(ret) <= 0 {
			break
		}
		_, _, _ = procTranslateMessage.Call(uintptr(unsafe.Pointer(&m)))
		_, _, _ = procDispatchMessageW.Call(uintptr(unsafe.Pointer(&m)))
	}
	return true, nil
}

// openFallbackBrowser abre no Edge / Chrome / Supermium / Firefox 115 ESR / navegador padrão (Win 7/8/Lite)
// SEM nunca encerrar o servidor Go quando o processo auxiliar do navegador faz handoff!
func openFallbackBrowser(appURL, profileDir string) {
	pf86 := os.Getenv("ProgramFiles(x86)")
	pf := os.Getenv("ProgramFiles")
	lad := os.Getenv("LocalAppData")
	appMode := []string{
		filepath.Join(pf86, "Microsoft", "Edge", "Application", "msedge.exe"),
		filepath.Join(pf, "Microsoft", "Edge", "Application", "msedge.exe"),
		filepath.Join(pf, "Google", "Chrome", "Application", "chrome.exe"),
		filepath.Join(pf86, "Google", "Chrome", "Application", "chrome.exe"),
		filepath.Join(lad, "Google", "Chrome", "Application", "chrome.exe"),
		filepath.Join(pf, "Supermium", "chrome.exe"),
		filepath.Join(lad, "Supermium", "Application", "chrome.exe"),
		filepath.Join(pf, "BraveSoftware", "Brave-Browser", "Application", "brave.exe"),
	}
	for _, bin := range appMode {
		if bin != "" {
			if _, err := os.Stat(bin); err == nil {
				cmd := exec.Command(bin,
					"--app="+appURL,
					"--window-size=1340,840",
					"--user-data-dir="+profileDir,
					"--autoplay-policy=no-user-gesture-required",
				)
				if cmd.Start() == nil {
					return
				}
			}
		}
	}
	firefoxes := []string{
		filepath.Join(pf, "Mozilla Firefox", "firefox.exe"),
		filepath.Join(pf86, "Mozilla Firefox", "firefox.exe"),
	}
	for _, bin := range firefoxes {
		if _, err := os.Stat(bin); err == nil {
			if exec.Command(bin, appURL).Start() == nil {
				return
			}
		}
	}
	_ = exec.Command("rundll32", "url.dll,FileProtocolHandler", appURL).Start()
}

func openExternalURL(rawURL string) error {
	return exec.Command("rundll32", "url.dll,FileProtocolHandler", rawURL).Start()
}

func launchInstallerFile(filePath string) error {
	return exec.Command(filePath).Start()
}

// O Windows anterior ao 10 usa o acabamento opaco quando não há preferência disponível.
func solidUI() bool {
	key, err := registry.OpenKey(registry.CURRENT_USER, "Software\\Microsoft\\Windows\\CurrentVersion\\Themes\\Personalize", registry.QUERY_VALUE)
	if err != nil {
		return true
	}
	defer key.Close()
	value, _, err := key.GetIntegerValue("EnableTransparency")
	return err != nil || value == 0
}
