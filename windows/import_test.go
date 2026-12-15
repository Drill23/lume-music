package main

import (
	"bytes"
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"
)

func TestSpotifyPathfinderPlaylistAndEmbedToken(t *testing.T) {
	html := `<html><script id="__NEXT_DATA__" type="application/json">{"props":{"pageProps":{"state":{"settings":{"session":{"accessToken":"BQWinToken123"}},"data":{"entity":{"name":"Mega","trackList":[{"title":"One","subtitle":"Artist","duration":180000,"uri":"spotify:track:7dS5EaCoMnN7DzlpT6aRn2"}]}}}}}}</script></html>`
	title, _, token, tracks, err := parseSpotifyEmbedHTML(html, "playlist")
	if err != nil {
		t.Fatalf("parseSpotifyEmbedHTML failed: %v", err)
	}
	if title != "Mega" || token != "BQWinToken123" || len(tracks) != 1 || tracks[0].ID != "sp_7dS5EaCoMnN7DzlpT6aRn2" || tracks[0].ArtworkURL != "" {
		t.Fatalf("unexpected embed parse: title=%q token=%q tracks=%+v", title, token, tracks)
	}

	pageJSON := []byte(`{"data":{"playlistV2":{"name":"Mega 5000","images":{"items":[{"sources":[{"url":"https://mosaic.scdn.co/640/x"}]}]},"content":{"totalCount":5295,"items":[{"itemV2":{"data":{"uri":"spotify:track:7dS5EaCoMnN7DzlpT6aRn2","name":"Take Me To Church","trackDuration":{"totalMilliseconds":241688},"contentRating":{"label":"EXPLICIT"},"albumOfTrack":{"name":"Hozier (Deluxe)"},"artists":{"items":[{"profile":{"name":"Hozier"}}]}}}},{"itemV2":{"data":{"name":""}}}]}}}}`)
	page := parseSpotifyPathfinderPlaylistJSON(pageJSON)
	if page.TotalCount != 5295 || page.RawCount != 2 || len(page.Tracks) != 1 {
		t.Fatalf("unexpected pathfinder parse: %+v", page)
	}
	tr := page.Tracks[0]
	if tr.ID != "sp_7dS5EaCoMnN7DzlpT6aRn2" || tr.Album != "Hozier (Deluxe)" || tr.ArtworkURL != "" || !tr.IsExplicit {
		t.Fatalf("unexpected track invariants: %+v", tr)
	}
}

func TestYTMContinuationScopedToPlaylist(t *testing.T) {
	var okDoc any
	_ = json.Unmarshal([]byte(`{"contents":{"twoColumnBrowseResultsRenderer":{"secondaryContents":{"sectionListRenderer":{"contents":[{"musicPlaylistShelfRenderer":{"contents":[{"continuationItemRenderer":{"continuationEndpoint":{"continuationCommand":{"token":"CONT_NEXT_PAGE"}}}}]}}]}}}}}`), &okDoc)
	if got := extractYTMPlaylistContinuation(okDoc); got != "CONT_NEXT_PAGE" {
		t.Fatalf("expected CONT_NEXT_PAGE, got %q", got)
	}

	var unrelated any
	_ = json.Unmarshal([]byte(`{"musicCarouselShelfRenderer":{"contents":[{"continuationItemRenderer":{"continuationEndpoint":{"continuationCommand":{"token":"IGNORE_ME"}}}}]}}`), &unrelated)
	if got := extractYTMPlaylistContinuation(unrelated); got != "" {
		t.Fatalf("expected empty token for unrelated shelf, got %q", got)
	}
}

func TestImportUnlimitedCSVAndEndpoint(t *testing.T) {
	var b strings.Builder
	b.WriteString("Track Name,Artist Name(s),Album Name,Duration (ms)\n")
	for i := 1; i <= 1250; i++ {
		b.WriteString("Song " + string(rune('A'+(i%26))) + ",Artist,Album,180000\n")
	}
	res, err := importFromFileContent(b.String(), "minha_mega_lista.csv")
	if err != nil {
		t.Fatalf("importFromFileContent failed: %v", err)
	}
	if len(res.Tracks) != 1250 {
		t.Fatalf("expected 1250 tracks without any 100 cap, got %d", len(res.Tracks))
	}

	app := &App{}
	payload, _ := json.Marshal(map[string]any{"input": b.String(), "filename": "mega.csv"})
	req := httptest.NewRequest(http.MethodPost, "/api/import", bytes.NewReader(payload))
	rec := httptest.NewRecorder()
	app.handleImport(rec, req)
	if rec.Code != 200 {
		t.Fatalf("expected 200, got %d", rec.Code)
	}
	var out struct {
		OK      bool           `json:"ok"`
		Results []ImportResult `json:"results"`
	}
	if err := json.Unmarshal(rec.Body.Bytes(), &out); err != nil || !out.OK || len(out.Results) != 1 || len(out.Results[0].Tracks) != 1250 {
		t.Fatalf("unexpected /api/import output: %s", rec.Body.String())
	}
}
