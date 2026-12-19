package main

import (
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"
)

func TestActionsUnpaired(t *testing.T) {
	a := &App{dataDir: t.TempDir()}
	for _, origin := range []string{"http://127.0.0.1:18870", "https://example.com"} {
		r := httptest.NewRequest(http.MethodPost, "http://127.0.0.1:18870/api/track-actions", strings.NewReader("{}"))
		r.Header.Set("Origin", origin)
		r.Header.Set("Content-Type", "application/json")
		w := httptest.NewRecorder()
		a.trackActions(w, r)
		if w.Code != 403 {
			t.Fatal(w.Code)
		}
	}
}
