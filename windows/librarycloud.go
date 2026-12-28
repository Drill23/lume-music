package main

import (
	"bytes"
	"crypto/sha256"
	"encoding/json"
	"fmt"
	"io"
	"net"
	"net/http"
	"os"
	"path/filepath"
	"regexp"
	"strings"
	"time"
)

type CloudMark struct {
	Kind    string `json:"kind"`
	ID      string `json:"id"`
	List    string `json:"list,omitempty"`
	Removed bool   `json:"removed"`
	At      int64  `json:"at"`
	Name    string `json:"name,omitempty"`
}

// A delayed LAN backup from an older phone must not restore removed favorites.
func (s *AccountState) reconcileEdits(edits []CloudMark) {
	type item struct{ kind, list, id string }
	latest := map[item]CloudMark{}
	order := []item{}
	for _, m := range append(s.Marks, edits...) {
		k := item{m.Kind, m.List, m.ID}
		if m.Kind == "artist" {
			k.id = strings.ToLower(m.ID)
		}
		if prev, ok := latest[k]; !ok || prev.At < m.At || prev.At == m.At && (m.Removed || m.Kind == "rename") {
			if !ok {
				order = append(order, k)
			}
			latest[k] = m
		}
	}
	tracks := make(map[string][]CloudMark)
	s.Marks = nil
	for _, k := range order {
		m := latest[k]
		s.Marks = append(s.Marks, m)
		if m.Kind == "track" {
			tracks[m.List] = append(tracks[m.List], m)
		}
	}
	filter := func(kind, list string, ids []string) []string {
		out := make([]string, 0, len(ids))
		for _, id := range ids {
			k := item{kind, list, id}
			if kind == "artist" {
				k.id = strings.ToLower(id)
			}
			if !latest[k].Removed {
				out = append(out, id)
			}
		}
		return out
	}
	s.FavoriteIDs = filter("favorite", "", s.FavoriteIDs)
	s.FollowedArtists = filter("artist", "", s.FollowedArtists)
	albums := make([]AlbumShowcase, 0, len(s.SavedAlbums))
	for _, a := range s.SavedAlbums {
		if !latest[item{"album", "", a.ID}].Removed {
			albums = append(albums, a)
		}
	}
	s.SavedAlbums = albums
	for i, p := range s.Playlists {
		if name := latest[item{"rename", "", p.ID}].Name; name != "" {
			s.Playlists[i].Name = name
		}
		if len(tracks[p.ID]) == 0 {
			continue
		}
		ids := filter("track", p.ID, p.TrackIDs)
		additions := []string{}
		for _, m := range tracks[p.ID] {
			if _, ok := s.TracksByID[m.ID]; ok && !m.Removed {
				additions = append(additions, m.ID)
			}
		}
		s.Playlists[i].TrackIDs = mergeIDs(ids, additions)
	}
}

var sharedLaunch = regexp.MustCompile(`^lumemusic://playlist/([a-zA-Z0-9_-]{43})$`)

// The installer already registers lumemusic:. Deliver a single short-lived
// invitation to an existing process or the next startup, never arbitrary URLs.
func queueSharedPlaylist(dir, uri string) {
	m := sharedLaunch.FindStringSubmatch(uri)
	if m == nil || os.MkdirAll(dir, 0700) != nil {
		return
	}
	f, e := os.CreateTemp(dir, "incoming-*")
	if e != nil {
		return
	}
	defer os.Remove(f.Name())
	_, e = f.WriteString(m[1])
	if f.Close() == nil && e == nil {
		os.Rename(f.Name(), filepath.Join(dir, "playlist-inbox"))
	}
}
func popSharedPlaylist(dir string) string {
	name := filepath.Join(dir, "playlist-inbox")
	stat, e := os.Lstat(name)
	if e != nil || !stat.Mode().IsRegular() {
		return ""
	}
	if stat.Size() != 43 || time.Since(stat.ModTime()) > 15*time.Minute {
		os.Remove(name)
		return ""
	}
	data, e := os.ReadFile(name)
	if e != nil || os.Remove(name) != nil || !sharedLaunch.MatchString("lumemusic://playlist/"+string(data)) {
		return ""
	}
	return string(data)
}

// A public invitation never needs the private receiver key. Recheck the
// pairing generation after the request, including on trial accounts.
func (a *App) cloudProfile(profile string, public bool) ([]byte, uint64, bool) {
	a.mu.RLock()
	defer a.mu.RUnlock()
	access := a.state.Access
	if profile == "" || !a.state.Paired || a.state.LinkVersion != 2 || access.DeviceID != profile || !(access.IsLifetime || access.HasAccess || access.Token != "") {
		return nil, 0, false
	}
	if public {
		return nil, a.pairRevision, true
	}
	if !access.IsLifetime {
		return nil, 0, false
	}
	key, e := os.ReadFile(a.linkPath())
	return key, a.pairRevision, e == nil && len(key) >= 32
}

// WebView cannot choose the upstream host, set a bearer or read the receiver key.
func (a *App) cloudBridge(w http.ResponseWriter, r *http.Request) {
	host, _, e := net.SplitHostPort(r.Host)
	if e != nil || host != "127.0.0.1" || r.Method != "POST" || r.Header.Get("Origin") != "http://"+r.Host || r.Header.Get("Content-Type") != "application/json" {
		http.Error(w, "origin", 403)
		return
	}
	w.Header().Set("Cache-Control", "no-store")
	var in struct {
		Profile string          `json:"profile"`
		Payload json.RawMessage `json:"payload"`
	}
	if json.NewDecoder(http.MaxBytesReader(w, r.Body, 8200000)).Decode(&in) != nil || len(in.Payload) == 0 || in.Payload[0] != '{' {
		http.Error(w, "body", 400)
		return
	}
	public := r.URL.Path == "/api/cloud/inbox" || r.URL.Path == "/api/cloud/read"
	key, generation, active := a.cloudProfile(in.Profile, public)
	if !active {
		http.Error(w, "pair", 403)
		return
	}
	var path string
	switch r.URL.Path {
	case "/api/cloud/inbox":
		writeJSON(w, map[string]any{"ok": true, "key": popSharedPlaylist(a.dataDir)})
		return
	case "/api/cloud/share":
		path = "/api/playlists/share"
	case "/api/cloud/read":
		path = "/api/playlists/read"
	case "/api/cloud/revoke":
		path = "/api/playlists/revoke"
	case "/api/cloud/sync":
		path = "/api/library/sync"
	default:
		http.NotFound(w, r)
		return
	}
	req, e := http.NewRequestWithContext(r.Context(), "POST", panelAPIBase+path, bytes.NewReader(in.Payload))
	if e != nil {
		http.Error(w, "request", 502)
		return
	}
	req.Header.Set("Content-Type", "application/json")
	if path != "/api/playlists/read" {
		req.Header.Set("Authorization", fmt.Sprintf("Bearer library.%x", sha256.Sum256(append([]byte("library:v1:"), key...))))
	}
	client := http.Client{Transport: a.cloudTransport, Timeout: 22 * time.Second, CheckRedirect: func(*http.Request, []*http.Request) error { return http.ErrUseLastResponse }}
	res, e := client.Do(req)
	if e != nil {
		http.Error(w, "offline", 502)
		return
	}
	defer res.Body.Close()
	current, now, ok := a.cloudProfile(in.Profile, public)
	if !ok || now != generation || !bytes.Equal(key, current) {
		http.Error(w, "pair", 409)
		return
	}
	w.Header().Set("Content-Type", "application/json")
	w.Header().Set("X-Content-Type-Options", "nosniff")
	w.WriteHeader(res.StatusCode)
	io.Copy(w, io.LimitReader(res.Body, 8200000))
}
