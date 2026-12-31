package main

import (
	"context"
	"encoding/json"
	"fmt"
	"io"
	"net"
	"net/http"
	"net/url"
	"regexp"
	"strconv"
	"strings"
	"time"
	"unicode/utf8"
)

// Endpoints do servidor local da interface. Nunca misturar itens do catálogo com
// playlists ou álbuns salvos pelo usuário.
type catalogCard struct {
	ID         string `json:"id"`
	Title      string `json:"title"`
	Artist     string `json:"artist"`
	ArtworkURL string `json:"artworkURL"`
	Count      int    `json:"count,omitempty"`
}

type lyricResult struct {
	Track   Track  `json:"track"`
	Snippet string `json:"snippet"`
}

// Apenas leituras no endereço local usado pelo WebView.
func allowCatalogRequest(w http.ResponseWriter, r *http.Request) bool {
	host, port, err := net.SplitHostPort(r.Host)
	n, portErr := strconv.ParseUint(port, 10, 16)
	if err != nil || host != "127.0.0.1" || portErr != nil || n == 0 {
		http.Error(w, "host", http.StatusForbidden)
		return false
	}
	if r.Method != http.MethodGet {
		w.Header().Set("Allow", http.MethodGet)
		http.Error(w, "method", http.StatusMethodNotAllowed)
		return false
	}
	if utf8.RuneCountInString(r.URL.Query().Get("q")) > 200 {
		http.Error(w, "query", http.StatusBadRequest)
		return false
	}
	return true
}

func (a *App) catalogSearch(w http.ResponseWriter, r *http.Request) {
	if !allowCatalogRequest(w, r) {
		return
	}
	params := r.URL.Query()
	q := strings.TrimSpace(params.Get("q"))
	scope := params.Get("scope")
	if q == "" || (scope == "lyrics" && utf8.RuneCountInString(q) < 3) {
		writeJSON(w, []catalogCard{})
		return
	}
	var endpoint string
	switch scope {
	case "artists", "albums", "playlists":
		limit := 12
		if scope == "albums" {
			limit = 16
		}
		endpoint = fmt.Sprintf("https://api.deezer.com/search/%s?limit=%d&q=%s", strings.TrimSuffix(scope, "s"), limit, url.QueryEscape(q))
	case "lyrics":
		endpoint = "https://lrclib.net/api/search?q=" + url.QueryEscape(q)
	default:
		http.Error(w, "scope", http.StatusBadRequest)
		return
	}
	ctx, cancel := context.WithTimeout(r.Context(), 8*time.Second)
	defer cancel()
	req, err := http.NewRequestWithContext(ctx, http.MethodGet, endpoint, nil)
	if err != nil {
		http.Error(w, "query", 400)
		return
	}
	req.Header.Set("User-Agent", "Lume Music/"+appVersion)
	res, err := a.httpClient.Do(req)
	if err != nil {
		http.Error(w, "catalog", 502)
		return
	}
	defer res.Body.Close()
	if res.StatusCode != http.StatusOK {
		http.Error(w, "catalog", 502)
		return
	}
	decoder := json.NewDecoder(io.LimitReader(res.Body, 4<<20))
	if scope == "lyrics" {
		items, err := readLyricResults(decoder, q)
		if err != nil {
			http.Error(w, "lyrics", 502)
			return
		}
		writeJSON(w, items)
		return
	}
	var response struct {
		Data []struct {
			ID           int64
			Name, Title  string
			Artist, User struct{ Name string }
			CoverXL      string `json:"cover_xl"`
			CoverBig     string `json:"cover_big"`
			PictureXL    string `json:"picture_xl"`
			PictureBig   string `json:"picture_big"`
			Count        int    `json:"nb_tracks"`
		}
	}
	if decoder.Decode(&response) != nil || response.Data == nil {
		http.Error(w, "catalog", 502)
		return
	}
	cards := []catalogCard{}
	seen := map[int64]bool{}
	for _, item := range response.Data {
		if item.ID <= 0 || seen[item.ID] {
			continue
		}
		card := catalogCard{ID: strconv.FormatInt(item.ID, 10), Title: item.Title, Artist: item.Artist.Name, ArtworkURL: item.PictureXL}
		if card.ArtworkURL == "" {
			card.ArtworkURL = item.PictureBig
		}
		switch scope {
		case "artists":
			card.Title = item.Name
		case "albums":
			card.ArtworkURL = item.CoverXL
			if card.ArtworkURL == "" {
				card.ArtworkURL = item.CoverBig
			}
		case "playlists":
			if item.Count <= 0 {
				continue
			}
			card.Artist = item.User.Name
			card.Count = item.Count
		}
		if strings.TrimSpace(card.Title) == "" {
			continue
		}
		if !strings.HasPrefix(card.ArtworkURL, "https://") || strings.Contains(card.ArtworkURL, "/cover//") || strings.Contains(card.ArtworkURL, "/artist//") {
			card.ArtworkURL = ""
		}
		seen[item.ID] = true
		cards = append(cards, card)
	}
	writeJSON(w, cards)
}

// A busca por letra usa os mesmos campos e o mesmo limite do celular.
var lyricTimestamp = regexp.MustCompile(`\[\d{1,2}:\d{2}(?:\.\d{1,3})?\]`)

func readLyricResults(decoder *json.Decoder, q string) ([]lyricResult, error) {
	var records []struct {
		TrackName, Name, ArtistName, AlbumName, PlainLyrics, SyncedLyrics string
		Duration                                                          float64
	}
	if err := decoder.Decode(&records); err != nil {
		return nil, err
	}
	out := []lyricResult{}
	seen := map[string]bool{}
	tokens := strings.Fields(normalizeText(q))
	for _, rec := range records {
		title, artist := strings.TrimSpace(rec.TrackName), strings.TrimSpace(rec.ArtistName)
		if title == "" {
			title = strings.TrimSpace(rec.Name)
		}
		id := stableTrackID(title, artist)
		if title == "" || artist == "" || seen[id] {
			continue
		}
		seen[id] = true
		raw := rec.PlainLyrics
		if raw == "" {
			raw = lyricTimestamp.ReplaceAllString(rec.SyncedLyrics, "")
		}
		var lines []string
		start := -1
		for _, line := range strings.Split(raw, "\n") {
			line = strings.TrimSpace(line)
			if line == "" {
				continue
			}
			if start < 0 {
				normal := normalizeText(line)
				for _, token := range tokens {
					if utf8.RuneCountInString(token) >= 2 && strings.Contains(normal, token) {
						start = len(lines)
						break
					}
				}
			}
			lines = append(lines, line)
			if start >= 0 && len(lines) == start+2 {
				break
			}
		}
		if start < 0 {
			start = 0
		}
		lines = lines[start:]
		if len(lines) > 2 {
			lines = lines[:2]
		}
		t := Track{ID: id, Title: title, Artist: artist, Album: rec.AlbumName, Duration: rec.Duration, SourceService: "Letras"}
		out = append(out, lyricResult{t, strings.Join(lines, " / ")})
		if len(out) >= 16 {
			break
		}
	}
	return out, nil
}

const catalogPreviewLimit = 500

func (a *App) catalogTracks(w http.ResponseWriter, r *http.Request) {
	if !allowCatalogRequest(w, r) {
		return
	}
	p := r.URL.Query()
	scope := p.Get("scope")
	id, err := strconv.ParseInt(p.Get("id"), 10, 64)
	if err != nil || id <= 0 || (scope != "albums" && scope != "playlists") {
		http.Error(w, "collection", 400)
		return
	}
	ctx, cancel := context.WithTimeout(r.Context(), 25*time.Second)
	defer cancel()
	// O leitor paginado já usado para importar só devolve metadados. Não grava na conta.
	u := &url.URL{Path: fmt.Sprintf("/%s/%d", strings.TrimSuffix(scope, "s"), id)}
	// Limite apenas para a prévia. Aproveitar páginas já lidas se a próxima falhar ou demorar.
	result, err := readDeezerURL(ctx, u, a.httpClient, catalogPreviewLimit)
	if err != nil {
		http.Error(w, "collection", 502)
		return
	}
	if scope == "albums" {
		for i := range result.Tracks {
			if result.Tracks[i].Album == "" {
				result.Tracks[i].Album = result.PlaylistName
			}
		}
	}
	writeJSON(w, result.Tracks)
}
