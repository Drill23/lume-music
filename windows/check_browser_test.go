package main

import (
	"net/http"
	"net/http/httptest"
	"os"
	"os/exec"
	"testing"
)

func TestBrowser(t *testing.T) {
	if os.Getenv("LUME_BROWSER_TEST") != "1" {
		t.Skip("Requires Chrome and Playwright")
	}
	t.Setenv("LOCALAPPDATA", t.TempDir())
	a := newApp()
	mux := http.NewServeMux()
	a.registerAppRoutes(mux)
	s := httptest.NewServer(mux)
	defer s.Close()
	cmd := exec.Command("node", "tests/playback.cjs")
	cmd.Dir = "."
	cmd.Env = append(os.Environ(), "LOCAL_URL="+s.URL)
	out, e := cmd.CombinedOutput()
	t.Log(string(out))
	if e != nil {
		t.Error(e)
	}
}
