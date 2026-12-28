package main

import (
	"crypto/aes"
	"crypto/cipher"
	"crypto/rand"
	"crypto/sha256"
	"encoding/base64"
	"encoding/json"
	"errors"
	"io"
	"net/http"
	"os"
	"path/filepath"
	"sort"
	"time"
)

type LinkDeletion struct {
	ID string `json:"id"`
	At int64  `json:"at"`
}

func linkCipher(secret string) cipher.AEAD {
	key := sha256.Sum256([]byte(secret))
	block, _ := aes.NewCipher(key[:])
	g, _ := cipher.NewGCM(block)
	return g
}
func linkSeal(secret, purpose string, plain []byte) (string, error) {
	g := linkCipher(secret)
	nonce := make([]byte, g.NonceSize())
	if _, err := rand.Read(nonce); err != nil {
		return "", err
	}
	return base64.StdEncoding.EncodeToString(g.Seal(nonce, nonce, plain, []byte(purpose))), nil
}
func linkOpen(secret, purpose, wire string) ([]byte, error) {
	b, err := base64.StdEncoding.DecodeString(wire)
	if err != nil || len(b) < 28 || len(secret) < 32 {
		return nil, errors.New("invalid link envelope")
	}
	return linkCipher(secret).Open(nil, b[:12], b[12:], []byte(purpose))
}
func (a *App) linkPath() string { return filepath.Join(a.dataDir, "link.key") }
func (a *App) acceptNonce(n string) bool {
	a.mu.Lock()
	defer a.mu.Unlock()
	if a.linkNonces == nil {
		a.linkNonces = map[string]bool{}
	}
	if a.linkNonces[n] {
		return false
	}
	if len(a.linkNonces) >= 1024 {
		a.linkNonces = map[string]bool{}
	}
	a.linkNonces[n] = true
	return true
}
func linkReply(w http.ResponseWriter, key, wire string, back any) {
	plain, _ := json.Marshal(map[string]any{"ok": true, "syncBack": back})
	out, err := linkSeal(key, "reply:"+wire[:16], plain)
	if err != nil {
		http.Error(w, "link", 500)
		return
	}
	w.Header().Set("Cache-Control", "no-store")
	_, _ = io.WriteString(w, out)
}
func (s AccountState) linkSnapshot() LumeLinkPayload {
	tracks := func(ids []string) []Track {
		list := make([]Track, 0, len(ids))
		for _, id := range ids {
			if t, ok := s.TracksByID[id]; ok {
				list = append(list, t)
			}
		}
		return list
	}
	ids := []string{}
	for _, p := range s.Playlists {
		ids = append(ids, p.TrackIDs...)
	}
	counts := []string{}
	for id := range s.PlayCounts {
		counts = append(counts, id)
	}
	sort.Strings(counts)
	pb := s.Playback
	// A paused local queue may predate a progress report from another device.
	if s.HistoryClearedAt > 0 && s.ListenedAt <= s.HistoryClearedAt {
		pb = PlaybackTransfer{}
	} else if !pb.IsPlaying && s.LinkResume != nil && s.LinkResume.CurrentTrack != nil {
		pb = PlaybackTransfer{CurrentTrack: s.LinkResume.CurrentTrack, CurrentTime: s.LinkResume.CurrentTime}
	}
	pb.Queue = []Track{}
	return LumeLinkPayload{HistoryClearedAt: s.HistoryClearedAt, Marks: s.Marks, Stage: s.Stage, Favorites: tracks(s.FavoriteIDs), RecentTracks: tracks(s.RecentIDs), PlaylistTracks: tracks(mergeIDs(ids, counts)),
		Playlists: s.Playlists, DeletedPlaylists: s.DeletedPlaylists, DownloadedTracks: tracks(s.DownloadedIDs),
		PlayCounts: s.PlayCounts, FollowedArtists: s.FollowedArtists, SavedAlbums: s.SavedAlbums,
		TotalListeningSeconds: s.TotalListeningSeconds, ListenedAt: s.ListenedAt, Playback: pb}
}

func (s *AccountState) mergeLink(p LumeLinkPayload) {
	s.Stage = bestStage(s.Stage, p.Stage)
	if s.TracksByID == nil {
		s.TracksByID = map[string]Track{}
	}
	if s.PlayCounts == nil {
		s.PlayCounts = map[string]int{}
	}
	for _, group := range [][]Track{p.Favorites, p.RecentTracks, p.PlaylistTracks, p.DownloadedTracks} {
		for _, t := range group {
			if t.ID != "" {
				if _, ok := s.TracksByID[t.ID]; !ok {
					s.TracksByID[t.ID] = t
				}
			}
		}
	}
	tomb := map[string]int64{}
	for _, d := range append(s.DeletedPlaylists, p.DeletedPlaylists...) {
		if d.At > tomb[d.ID] {
			tomb[d.ID] = d.At
		}
	}
	s.DeletedPlaylists = nil
	for id, at := range tomb {
		if time.Now().UnixMilli()-at < 120*86400000 {
			s.DeletedPlaylists = append(s.DeletedPlaylists, LinkDeletion{id, at})
		}
	}
	index := map[string]int{}
	merged := []UserPlaylist{}
	for _, pl := range append(s.Playlists, p.Playlists...) {
		if pl.ID == "" || tomb[pl.ID] > 0 && float64(tomb[pl.ID]) >= pl.UpdatedAt && float64(tomb[pl.ID]) >= pl.CreatedAt {
			continue
		}
		if i, ok := index[pl.ID]; ok {
			old := merged[i]
			if old.Partial || pl.Partial {
				primary, secondary := pl, old
				if pl.Partial && (!old.Partial || old.UpdatedAt >= pl.UpdatedAt) {
					primary, secondary = old, pl
				}
				primary.TrackIDs = mergeIDs(primary.TrackIDs, secondary.TrackIDs)
				if primary.UpdatedAt < secondary.UpdatedAt {
					primary.UpdatedAt = secondary.UpdatedAt
				}
				merged[i] = primary
			} else if pl.UpdatedAt > old.UpdatedAt {
				for _, id := range old.TrackIDs {
					if _, known := s.TracksByID[id]; !known {
						pl.TrackIDs = mergeIDs(pl.TrackIDs, []string{id})
					}
				}
				merged[i] = pl
			}
		} else {
			index[pl.ID] = len(merged)
			merged = append(merged, pl)
		}
	}
	if len(p.DownloadedTracks) > 0 && tomb["lume_link_downloads"] == 0 {
		i, ok := index["lume_link_downloads"]
		if !ok {
			i = len(merged)
			merged = append(merged, UserPlaylist{ID: "lume_link_downloads", Name: "Baixadas · Lume Link", SourceBadge: "Lume Link", CreatedAt: float64(time.Now().UnixMilli())})
		}
		ids := mergeIDs(merged[i].TrackIDs, extractIDs(p.DownloadedTracks))
		if len(ids) > len(merged[i].TrackIDs) {
			merged[i].TrackIDs = ids
			merged[i].UpdatedAt = float64(time.Now().UnixMilli())
		}
	}
	s.Playlists = merged
	s.FavoriteIDs = mergeIDs(s.FavoriteIDs, extractIDs(p.Favorites))
	s.FollowedArtists = mergeIDs(s.FollowedArtists, p.FollowedArtists)
	albums := map[string]bool{}
	for _, a := range s.SavedAlbums {
		albums[a.ID] = true
	}
	for _, a := range p.SavedAlbums {
		if !albums[a.ID] {
			s.SavedAlbums = append(s.SavedAlbums, a)
			albums[a.ID] = true
		}
	}
	s.reconcileEdits(p.Marks)
	if p.HistoryClearedAt < s.HistoryClearedAt {
		return
	}
	if p.HistoryClearedAt > s.HistoryClearedAt {
		s.HistoryClearedAt = p.HistoryClearedAt
		s.PlayedFingerprints = nil
		s.RecentIDs = nil
		s.PlayCounts = map[string]int{}
		s.TotalListeningSeconds = 0
		s.ListenedAt = 0
		s.LinkResume = nil
	}
	ids := extractIDs(p.RecentTracks)
	if p.ListenedAt > s.ListenedAt && !s.Playback.IsPlaying {
		s.ListenedAt = p.ListenedAt
		if t := p.Playback.CurrentTrack; t != nil && t.ID != "" {
			s.TracksByID[t.ID] = *t
			ids = append([]string{t.ID}, ids...)
			s.LinkResume = &p.Playback
		}
		s.RecentIDs = mergeIDs(ids, s.RecentIDs)
	} else {
		s.RecentIDs = mergeIDs(s.RecentIDs, ids)
	}
	if len(s.RecentIDs) > 150 {
		s.RecentIDs = s.RecentIDs[:150]
	}
	for id, v := range p.PlayCounts {
		if v > s.PlayCounts[id] {
			s.PlayCounts[id] = v
		}
	}
	if p.TotalListeningSeconds > s.TotalListeningSeconds {
		s.TotalListeningSeconds = p.TotalListeningSeconds
	}
}

func (a *App) syncLink(w http.ResponseWriter, r *http.Request) {
	if r.Method != "POST" || r.Header.Get("X-Lume-Secure") != "1" {
		http.Error(w, "link", 403)
		return
	}
	b, err := os.ReadFile(a.linkPath())
	if err != nil {
		http.Error(w, "pair", 403)
		return
	}
	key := string(b)
	buf, err := io.ReadAll(http.MaxBytesReader(w, r.Body, 48<<20))
	if err != nil {
		http.Error(w, "size", 413)
		return
	}
	wire := string(buf)
	plain, err := linkOpen(key, "sync", wire)
	var p LumeLinkPayload
	if err != nil || !a.acceptNonce(wire[:16]) || json.Unmarshal(plain, &p) != nil {
		http.Error(w, "link", 403)
		return
	}
	a.mu.Lock()
	cur, _ := os.ReadFile(a.linkPath())
	if !a.state.Paired || !a.state.Access.IsLifetime || string(cur) != key {
		a.mu.Unlock()
		http.Error(w, "pair", 403)
		return
	}
	oldStage := a.state.Stage
	var event []byte
	if string(plain) != "{}" {
		previousClear := a.state.HistoryClearedAt
		a.state.mergeLink(p)
		a.saveStateLocked()
		if p.HistoryClearedAt > previousClear || len(p.Playlists)+len(p.Favorites)+len(p.RecentTracks)+len(p.DeletedPlaylists)+len(p.DownloadedTracks)+len(p.FollowedArtists)+len(p.SavedAlbums) > 0 {
			event, _ = json.Marshal(a.state.linkSnapshot())
		} else if p.Playback.CurrentTrack != nil && p.HistoryClearedAt >= a.state.HistoryClearedAt {
			event, _ = json.Marshal(map[string]any{"recentTracks": []Track{*p.Playback.CurrentTrack}, "listenedAt": p.ListenedAt, "linkResume": p.Playback, "progressOnly": true, "historyClearedAt": p.HistoryClearedAt})
		}
	}
	snapshot := a.state.linkSnapshot()
	clock, playback, seconds := snapshot.ListenedAt, snapshot.Playback, snapshot.TotalListeningSeconds
	snapshot.ListenedAt = 0
	snapshot.Playback = PlaybackTransfer{}
	snapshot.TotalListeningSeconds = 0
	raw, _ := json.Marshal(snapshot)
	hash := sha256.Sum256(raw)
	rev := base64.RawURLEncoding.EncodeToString(hash[:12])
	w.Header().Set("X-Lume-Revision", rev)
	if r.Header.Get("X-Lume-Revision") == rev {
		snapshot = LumeLinkPayload{HistoryClearedAt: a.state.HistoryClearedAt}
	}
	snapshot.ListenedAt = clock
	snapshot.Playback = playback
	snapshot.TotalListeningSeconds = seconds
	back, _ := json.Marshal(snapshot)
	a.mu.Unlock()
	if snapshotStage := bestStage(oldStage, p.Stage); snapshotStage != oldStage {
		a.emitStage(snapshotStage)
	}
	if len(event) > 0 {
		a.broadcastSSE("library", string(event))
	}
	linkReply(w, key, wire, json.RawMessage(back))
}

// Disconnect preserves the account locally, without exposing its library on
// subsequent pairings with a different phone.
func (a *App) profilePath(access AccessTransfer) string {
	id := access.LifetimeCode
	if id == "" {
		id = access.DeviceID
	}
	if id == "" {
		return ""
	}
	sum := sha256.Sum256([]byte("LumeLink:" + id))
	return filepath.Join(a.dataDir, "library-"+base64.RawURLEncoding.EncodeToString(sum[:])+".json")
}

func (a *App) disconnectLocked() error {
	st := a.state
	if path := a.profilePath(st.Access); path != "" {
		st.Access = AccessTransfer{}
		st.Paired = false
		st.LinkVersion = 0
		b, err := json.Marshal(st)
		if err != nil {
			return err
		}
		if err = os.WriteFile(path+".tmp", b, 0600); err != nil {
			return err
		}
		if err = os.Rename(path+".tmp", path); err != nil {
			return err
		}
	}
	a.state = defaultAccountState()
	_ = os.Remove(a.linkPath())
	a.saveStateLocked()
	return nil
}

func (a *App) restoreProfileLocked(access AccessTransfer) error {
	path := a.profilePath(access)
	// A first migration must keep the in-place library, even if it predates profile files.
	if path == "" || a.state.Paired || a.state.Access.DeviceID != "" || a.state.Access.LifetimeCode != "" || len(a.state.TracksByID) > 0 || len(a.state.Playlists) > 0 {
		return nil
	}
	b, err := os.ReadFile(path)
	if os.IsNotExist(err) {
		return nil
	}
	if err != nil {
		return err
	}
	var st AccountState
	if err = json.Unmarshal(b, &st); err != nil {
		return err
	}
	a.state = st
	return nil
}
