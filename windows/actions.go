package main

import (
	"bytes"
	"crypto/sha256"
	"encoding/json"
	"fmt"
	"io"
	"net/http"
	"os"
	"time"
)

// Same-origin bridge. Never give the WebView the link key or a receiver credential.
func (a *App) trackActions(w http.ResponseWriter, r *http.Request) {
	if r.Method != "POST" || r.Header.Get("Origin") != "http://"+r.Host || r.Header.Get("Content-Type") != "application/json" {
		http.Error(w, "origin", 403)
		return
	}
	var in struct {
		Cursor  int64           `json:"cursor"`
		Action  json.RawMessage `json:"action,omitempty"`
		Profile string          `json:"profile"`
	}
	if json.NewDecoder(http.MaxBytesReader(w, r.Body, 64000)).Decode(&in) != nil {
		http.Error(w, "body", 400)
		return
	}
	a.mu.RLock()
	key, err := os.ReadFile(a.linkPath())
	enabled := a.state.Paired && a.state.LinkVersion == 2 && a.state.Access.IsLifetime && a.state.Access.DeviceID == in.Profile
	a.mu.RUnlock()
	if !enabled || err != nil || len(key) < 32 {
		http.Error(w, "pair", 403)
		return
	}
	body, _ := json.Marshal(map[string]interface{}{"cursor": in.Cursor, "action": in.Action})
	req, err := http.NewRequestWithContext(r.Context(), "POST", panelAPIBase+"/api/library/actions", bytes.NewReader(body))
	if err != nil {
		http.Error(w, "request", 502)
		return
	}
	req.Header.Set("Content-Type", "application/json")
	req.Header.Set("Authorization", fmt.Sprintf("Bearer actions.%x", sha256.Sum256(append([]byte("actions:v1:"), key...))))
	client := http.Client{Timeout: 8 * time.Second, CheckRedirect: func(*http.Request, []*http.Request) error { return http.ErrUseLastResponse }}
	res, err := client.Do(req)
	if err != nil {
		http.Error(w, "offline", 502)
		return
	}
	defer res.Body.Close()
	a.mu.RLock()
	now, _ := os.ReadFile(a.linkPath())
	valid := a.state.Paired && bytes.Equal(now, key)
	a.mu.RUnlock()
	if !valid {
		http.Error(w, "pair", 409)
		return
	}
	w.Header().Set("Content-Type", "application/json")
	w.WriteHeader(res.StatusCode)
	io.Copy(w, io.LimitReader(res.Body, 2<<20))
}
