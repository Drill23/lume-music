package main

import (
	"encoding/json"
	"io"
	"net/http"
	"net/http/httptest"
	"os"
	"path/filepath"
	"strings"
	"testing"
	"time"
)

func TestCloudProtocolDelivery(t *testing.T) {
	dir := t.TempDir()
	k := strings.Repeat("a", 43)
	for _, v := range []string{"lumemusic://other/" + k, "lumemusic://playlist/" + k + "?email=x", "https://other/" + k} {
		queueSharedPlaylist(dir, v)
		if popSharedPlaylist(dir) != "" {
			t.Fatal("invalid URI accepted")
		}
	}
	queueSharedPlaylist(dir, "lumemusic://playlist/"+k)
	if popSharedPlaylist(dir) != k || popSharedPlaylist(dir) != "" {
		t.Fatal("one-shot launch failed")
	}
}
func TestCloudBridgeProfile(t *testing.T) {
	a := &App{dataDir: t.TempDir(), state: defaultAccountState()}
	a.state.Access = AccessTransfer{DeviceID: "profile", IsLifetime: true}
	a.state.Paired = true
	a.state.LinkVersion = 2
	os.WriteFile(filepath.Join(a.dataDir, "link.key"), []byte(strings.Repeat("x", 32)), 0600)
	for _, c := range []struct{ host, origin, profile, path string }{
		{"127.0.0.1:18870", "http://evil", "profile", "sync"},
		{"evil", "http://evil", "profile", "sync"},
		{"127.0.0.1:18870", "http://127.0.0.1:18870", "other", "sync"},
		{"127.0.0.1:18870", "http://127.0.0.1:18870", "profile", "admin"}} {
		req := httptest.NewRequest("POST", "http://"+c.host+"/api/cloud/"+c.path, strings.NewReader(`{"profile":"`+c.profile+`","payload":{}}`))
		req.Header.Set("Origin", c.origin)
		req.Header.Set("Content-Type", "application/json")
		w := httptest.NewRecorder()
		a.cloudBridge(w, req)
		if w.Code < 400 || w.Code > 499 {
			t.Errorf("unsafe request %v: %d", c, w.Code)
		}
	}
}
func TestCloudMarksFilterDelayedLAN(t *testing.T) {
	s := defaultAccountState()
	s.Marks = []CloudMark{{Kind: "favorite", ID: "a", Removed: true, At: 5}, {Kind: "track", List: "p", ID: "a", Removed: true, At: 4}}
	s.mergeLink(LumeLinkPayload{Favorites: []Track{{ID: "a"}}, Playlists: []UserPlaylist{{ID: "p", TrackIDs: []string{"a"}}}})
	if len(s.FavoriteIDs) != 0 || len(s.Playlists) != 1 || len(s.Playlists[0].TrackIDs) != 0 {
		t.Fatal("stale LAN revived deleted song")
	}
}

func TestLANDoesNotUndoHistoryClear(t *testing.T) {
	s := AccountState{RecentIDs: []string{"before"}, PlayCounts: map[string]int{"before": 3}, ListenedAt: 70}
	s.mergeLink(LumeLinkPayload{HistoryClearedAt: 100})
	s.mergeLink(LumeLinkPayload{RecentTracks: []Track{{ID: "before"}}, PlayCounts: map[string]int{"before": 3}, ListenedAt: 130})
	if len(s.RecentIDs) > 0 || len(s.PlayCounts) > 0 || s.linkSnapshot().HistoryClearedAt != 100 {
		t.Fatal("old history resurrected")
	}
	s.mergeLink(LumeLinkPayload{HistoryClearedAt: 100, RecentTracks: []Track{{ID: "after"}}, PlayCounts: map[string]int{"after": 1}, ListenedAt: 200})
	if len(s.RecentIDs) != 1 || s.PlayCounts["after"] != 1 {
		t.Fatal("new history missing")
	}
}

func TestLinkForwardsOnlyLatestPosition(t *testing.T) {
	s := defaultAccountState()
	s.Playback = PlaybackTransfer{CurrentTrack: &Track{ID: "previous"}, CurrentTime: 50}
	s.LinkResume = &PlaybackTransfer{CurrentTrack: &Track{ID: "newer"}, CurrentTime: 27, IsPlaying: true}
	s.ListenedAt = 130
	next := s.linkSnapshot().Playback
	if next.CurrentTrack == nil || next.CurrentTrack.ID != "newer" || next.CurrentTime != 27 || next.IsPlaying {
		t.Fatal("paused local track got the remote progress clock")
	}
	s.Playback.IsPlaying = true
	if s.linkSnapshot().Playback.CurrentTrack.ID != "previous" {
		t.Fatal("changed the playing track")
	}
	s.Playback.IsPlaying = false
	s.HistoryClearedAt = 150
	if s.linkSnapshot().Playback.CurrentTrack != nil || s.Playback.CurrentTrack == nil {
		t.Fatal("sent playback after reset or lost the local queue")
	}
}

func TestTrialMayReadGuestInvitationOnly(t *testing.T) {
	a := &App{dataDir: t.TempDir(), state: defaultAccountState()}
	a.state.Paired = true
	a.state.LinkVersion = 2
	a.state.Access = AccessTransfer{DeviceID: "trial", HasAccess: true}
	calls := 0
	a.cloudTransport = chartTransport(func(r *http.Request) (*http.Response, error) {
		if r.URL.Path != "/api/playlists/read" || r.Header.Get("Authorization") != "" {
			t.Fatalf("private request %s", r.URL.Path)
		}
		calls++
		return &http.Response{StatusCode: 200, Body: io.NopCloser(strings.NewReader(`{"ok":true}`))}, nil
	})
	send := func(route, profile string, want int) string {
		const base = "http://127.0.0.1:18870"
		req := httptest.NewRequest("POST", base+"/api/cloud/"+route, strings.NewReader(`{"profile":"`+profile+`","payload":{}}`))
		req.Header.Set("Origin", base)
		req.Header.Set("Content-Type", "application/json")
		w := httptest.NewRecorder()
		a.cloudBridge(w, req)
		if w.Code != want {
			t.Errorf("%s: got %d, expected %d", route, w.Code, want)
		}
		return w.Body.String()
	}
	k := strings.Repeat("f", 43)
	queueSharedPlaylist(a.dataDir, "lumemusic://playlist/"+k)
	send("inbox", "other", 403)
	if !strings.Contains(send("inbox", "trial", 200), k) {
		t.Error("invitation was lost")
	}
	send("read", "trial", 200)
	for _, path := range []string{"sync", "share", "revoke"} {
		send(path, "trial", 403)
	}
	a.state.Access.HasAccess = false
	send("inbox", "trial", 403)
	send("read", "trial", 403)
	a.state.Access.Token = "temporary"
	send("read", "trial", 200)
	a.state.LinkVersion = 1
	send("read", "trial", 403)
	a.state.LinkVersion = 2
	a.state.Paired = false
	send("read", "trial", 403)
	if calls != 2 {
		t.Fatalf("upstream requests %d", calls)
	}
}

func TestTrialCannotMergeAnotherPhoneAndCanUpgrade(t *testing.T) {
	a := &App{dataDir: t.TempDir(), state: defaultAccountState(), qrKey: strings.Repeat("b", 64), pairToken: "ABCDEF123456"}
	stage := make(chan struct{}, 4)
	a.cloudTransport = chartTransport(func(r *http.Request) (*http.Response, error) {
		stage <- struct{}{}
		return &http.Response{StatusCode: 200, Body: io.NopCloser(strings.NewReader("{}"))}, nil
	})
	mux := a.linkMux()
	send := func(id, code, playlist string, want int) {
		raw, err := json.Marshal(LumeLinkPayload{Access: AccessTransfer{HasAccess: true, DeviceID: id, IsLifetime: code != "", LifetimeCode: code}, SyncKey: strings.Repeat("s", 64), Playlists: []UserPlaylist{{ID: playlist, Name: playlist, UpdatedAt: 1}}})
		if err != nil {
			t.Fatal(err)
		}
		wire, err := linkSeal(a.qrKey, "pair", raw)
		if err != nil {
			t.Fatal(err)
		}
		req := httptest.NewRequest("POST", "/lume-link/pair?token="+a.pairToken, strings.NewReader(wire))
		req.Header.Set("X-Lume-Token", a.pairToken)
		req.Header.Set("X-Lume-Secure", "1")
		w := httptest.NewRecorder()
		mux.ServeHTTP(w, req)
		if w.Code != want {
			t.Fatalf("pair %s got %d wanted %d", id, w.Code, want)
		}
	}
	send("device-A", "", "plA", 200)
	send("device-B", "", "plB", 409)
	send("device-B", "other", "plB", 409)
	send("device-A", "CODE1", "plPaid", 200)
	select {
	case <-stage:
	case <-time.After(2 * time.Second):
		t.Fatal("promotion missing")
	}
	send("device-A", "other", "plB", 409)
	a.mu.RLock()
	defer a.mu.RUnlock()
	if len(a.state.Playlists) != 2 || a.state.Access.LifetimeCode != "CODE1" {
		t.Fatal("profile switched or lost")
	}
	for _, p := range a.state.Playlists {
		if p.ID == "plB" {
			t.Fatal("foreign playlist")
		}
	}
}
