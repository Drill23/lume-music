package main

import (
	"encoding/json"
	"fmt"
	"net/http/httptest"
	"os"
	"strings"
	"testing"
)

func TestMigrationAndLaterWindowsImport(t *testing.T) {
	dir := t.TempDir()
	a := &App{dataDir: dir}
	a.state = AccountState{Paired: true, Access: AccessTransfer{IsLifetime: true}, Playlists: []UserPlaylist{{ID: "keep", Name: "Antes"}}}
	a.saveStateLocked()
	a.loadState()
	if a.state.Paired || len(a.state.Playlists) != 1 {
		t.Fatal("legacy session must require QR, retaining library")
	}
	secret := strings.Repeat("s", 64)
	if err := os.WriteFile(a.linkPath(), []byte(secret), 0600); err != nil {
		t.Fatal(err)
	}
	a.state.Paired = true
	a.state.LinkVersion = 2
	a.saveStateLocked()
	a.loadState()
	if !a.state.Paired {
		t.Fatal("repeated QR after restart")
	}
	send := func(body, rev string) (string, LumeLinkPayload) {
		wire, _ := linkSeal(secret, "sync", []byte(body))
		run := func() *httptest.ResponseRecorder {
			r := httptest.NewRequest("POST", "/lume-link/sync", strings.NewReader(wire))
			r.Header.Set("X-Lume-Secure", "1")
			r.Header.Set("X-Lume-Revision", rev)
			w := httptest.NewRecorder()
			a.syncLink(w, r)
			return w
		}
		w := run()
		if w.Code != 200 {
			t.Fatal(w.Code)
		}
		if run().Code != 403 {
			t.Fatal("replay")
		}
		plain, err := linkOpen(secret, "reply:"+wire[:16], w.Body.String())
		if err != nil {
			t.Fatal(err)
		}
		var result struct {
			SyncBack LumeLinkPayload `json:"syncBack"`
		}
		if err = json.Unmarshal(plain, &result); err != nil {
			t.Fatal(err)
		}
		return w.Header().Get("X-Lume-Revision"), result.SyncBack
	}
	first, p := send(`{"playlists":[{"id":"phone","name":"Celular","updatedAt":11}],"playCounts":{"x":4},"downloadedTracks":[{"id":"down","title":"Offline"}]}`, "")
	if len(p.Playlists) != 3 || p.PlayCounts["x"] != 4 || len(a.state.DownloadedIDs) != 0 {
		t.Fatal("merge or phantom audio")
	}
	_, same := send("{}", first)
	if len(same.Playlists) != 0 {
		t.Fatal("redundant snapshot")
	}
	imported := UserPlaylist{ID: "pc", Name: "No PC", UpdatedAt: 12}
	for i := 0; i < 5290; i++ {
		id := fmt.Sprint("sp_", i)
		a.state.TracksByID[id] = Track{ID: id, Title: "Canção", Artist: "Artista"}
		imported.TrackIDs = append(imported.TrackIDs, id)
	}
	a.state.Playlists = append(a.state.Playlists, imported)
	_, next := send("{}", first)
	if len(next.PlaylistTracks) != 5291 || len(next.Playlists) != 4 {
		t.Fatal("import lost", len(next.PlaylistTracks))
	}
	a.state.mergeLink(LumeLinkPayload{PlayCounts: map[string]int{"x": 4}, DeletedPlaylists: []LinkDeletion{{ID: "phone", At: 2000000000000}}})
	if len(a.state.Playlists) != 3 || a.state.PlayCounts["x"] != 4 {
		t.Fatal("deletion or duplicated history")
	}
}

func TestProfileSeparation(t *testing.T) {
	a := &App{dataDir: t.TempDir(), state: defaultAccountState()}
	first := AccessTransfer{LifetimeCode: "FIRST1"}
	a.state.Access = first
	a.state.Paired = true
	a.state.Playlists = []UserPlaylist{{ID: "one"}}
	if err := a.disconnectLocked(); err != nil {
		t.Fatal(err)
	}
	if err := a.restoreProfileLocked(AccessTransfer{LifetimeCode: "SECOND"}); err != nil || len(a.state.Playlists) != 0 {
		t.Fatal("other account")
	}
	if err := a.restoreProfileLocked(first); err != nil || len(a.state.Playlists) != 1 {
		t.Fatal("original account")
	}
}
