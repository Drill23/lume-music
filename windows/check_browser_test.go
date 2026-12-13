package main

import (
	"net/http"
	"net/http/httptest"
	"os"
	"os/exec"
	"testing"
)

func TestBrowser(t *testing.T)        { runBrowserTest(t, "tests/playback.cjs") }
func TestExploreBrowser(t *testing.T) { runBrowserTest(t, "tests/explore.cjs") }
func TestGlassLayout(t *testing.T)    { runBrowserTest(t, "tests/glass.cjs") }
func TestGlassContrast(t *testing.T)  { runBrowserTest(t, "tests/contrast.cjs") }
func TestPalcos(t *testing.T)         { runBrowserTest(t, "tests/palcos.cjs") }
func TestLyrics(t *testing.T)         { runBrowserTest(t, "tests/lyrics.cjs") }
func TestGestures(t *testing.T)       { runBrowserTest(t, "tests/gestures.cjs") }
func runBrowserTest(t *testing.T, test string) {
	if os.Getenv("LUME_BROWSER_TEST") != "1" {
		t.Skip("Requires Chrome and Playwright")
	}
	t.Setenv("LOCALAPPDATA", t.TempDir())
	a := newApp()
	mux := http.NewServeMux()
	a.registerAppRoutes(mux)
	s := httptest.NewServer(mux)
	defer s.Close()
	cmd := exec.Command("node", test)
	cmd.Dir = "."
	cmd.Env = append(os.Environ(), "LOCAL_URL="+s.URL)
	out, e := cmd.CombinedOutput()
	t.Log(string(out))
	if e != nil {
		t.Error(e)
	}
}

func TestGlassAccessibility(t *testing.T) { runBrowserTest(t, "tests/accessibility.cjs") }
