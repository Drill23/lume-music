package main

import (
	"bytes"
	"context"
	"crypto/sha256"
	"encoding/csv"
	"encoding/hex"
	"encoding/json"
	"errors"
	"fmt"
	"html"
	"io"
	"net/http"
	"net/url"
	"path/filepath"
	"regexp"
	"strconv"
	"strings"
	"time"
)

const (
	spotifyEmbedUA         = "Mozilla/5.0 (iPhone; CPU iPhone OS 18_0 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/18.0 Mobile/15E148 Safari/604.1"
	importDesktopUA        = "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/18.0 Safari/605.1.15"
	spotifyPlaylistHash    = "b39f62e9b566aa849b1780927de1450f47e02c54abf1e66e513f96e849591e41"
	spotifyAlbumHash       = "46ae954ef2d2fe7732b4b2b4022157b2e18b7ea84f70591ceb164e4de1b5d5d3"
)

type ImportResult struct {
	PlaylistName string  `json:"playlistName"`
	SourceBadge  string  `json:"sourceBadge"`
	ArtworkURL   string  `json:"artworkURL"`
	Tracks       []Track `json:"tracks"`
}

var (
	reImportLink        = regexp.MustCompile(`(?i)https?://[^\s<>"']+`)
	reNextDataTag       = regexp.MustCompile(`(?i)<script\b[^>]*\bid\s*=\s*["']__NEXT_DATA__["'][^>]*>`)
	reSerializedDataTag = regexp.MustCompile(`(?i)<script\b[^>]*\bid\s*=\s*["']serialized-server-data["'][^>]*>`)
	reLdJSON            = regexp.MustCompile(`(?is)<script[^>]+type=["']application/ld\+json["'][^>]*>(.*?)</script>`)
	reOgTitle           = regexp.MustCompile(`(?i)<meta[^>]+property=["']og:title["'][^>]+content=["']([^"']+)["']`)
	reOgImage           = regexp.MustCompile(`(?i)<meta[^>]+property=["']og:image["'][^>]+content=["']([^"']+)["']`)
	reLeadingIndex      = regexp.MustCompile(`^(?:\d{1,4}[.)\-:\s]+|[•\-*\x{2022}]+\s+)`)
	reSpotifyTrackURI   = regexp.MustCompile(`^spotify:track:([A-Za-z0-9]{22})$`)
)

var importShortHosts = []string{
	"spotify.link", "spotify.app.link",
	"link.deezer.com", "deezer.page.link", "dzr.page.link",
	"amzn.to", "amzn.eu", "amzn.asia", "a.co",
	"tidal.link", "apple.co", "youtu.be",
}

func stableImportTrackID(title, artist string) string {
	h := sha256.Sum256([]byte(strings.ToLower(strings.TrimSpace(title)) + "|" + strings.ToLower(strings.TrimSpace(artist))))
	return "imp_" + hex.EncodeToString(h[:8])
}

func extractImportLinks(text string) []string {
	seen := map[string]bool{}
	var out []string
	for _, m := range reImportLink.FindAllString(text, -1) {
		clean := strings.TrimRight(m, ".,;)]\"'")
		if clean != "" && !seen[clean] {
			seen[clean] = true
			out = append(out, clean)
		}
	}
	for _, raw := range strings.Split(text, "\n") {
		t := strings.TrimSpace(raw)
		if strings.HasPrefix(strings.ToLower(t), "spotify:") {
			parts := strings.Split(t, ":")
			if len(parts) >= 3 {
				u := "https://open.spotify.com/" + parts[len(parts)-2] + "/" + parts[len(parts)-1]
				if !seen[u] {
					seen[u] = true
					out = append(out, u)
				}
			}
		}
	}
	return out
}

func stripExcelSep(text string) (string, rune) {
	s := strings.ReplaceAll(strings.ReplaceAll(text, "\r\n", "\n"), "\r", "\n")
	s = strings.TrimPrefix(s, "\uFEFF")
	if idx := strings.IndexByte(s, '\n'); idx > 0 {
		first := strings.TrimSpace(s[:idx])
		if strings.HasPrefix(strings.ToLower(first), "sep=") && len(first) == 5 {
			return s[idx+1:], rune(first[4])
		}
	}
	return s, 0
}

func looksLikeCSV(text string) bool {
	body, explicit := stripExcelSep(text)
	if explicit != 0 {
		return true
	}
	first := body
	if nl := strings.IndexByte(body, '\n'); nl >= 0 {
		first = body[:nl]
	}
	low := strings.ToLower(first)
	if !strings.ContainsAny(low, ",;\t") {
		return false
	}
	for _, k := range []string{"title", "título", "titulo", "track", "artist", "nome", "artista", "música", "musica", "faixa", "song"} {
		if strings.Contains(low, k) {
			return true
		}
	}
	return false
}

func importFromCSV(text, name string) ImportResult {
	body, explicit := stripExcelSep(text)
	first := body
	if nl := strings.IndexByte(body, '\n'); nl >= 0 {
		first = body[:nl]
	}
	delim := explicit
	if delim == 0 {
		cTab := strings.Count(first, "\t")
		cSemi := strings.Count(first, ";")
		cComma := strings.Count(first, ",")
		if cTab >= cSemi && cTab > cComma {
			delim = '\t'
		} else if cSemi > cComma {
			delim = ';'
		} else {
			delim = ','
		}
	}
	r := csv.NewReader(strings.NewReader(body))
	r.Comma = delim
	r.FieldsPerRecord = -1
	r.LazyQuotes = true
	rows, err := r.ReadAll()
	if err != nil || len(rows) < 2 {
		return ImportResult{PlaylistName: name, SourceBadge: "Arquivo"}
	}
	header := make([]string, len(rows[0]))
	for i, c := range rows[0] {
		header[i] = strings.ToLower(strings.TrimSpace(c))
	}
	findCol := func(keys, exclude []string) int {
		for i, h := range header {
			for _, k := range keys {
				if h == k {
					return i
				}
			}
		}
		for i, h := range header {
			bad := false
			for _, ex := range exclude {
				if strings.Contains(h, ex) {
					bad = true
					break
				}
			}
			if bad {
				continue
			}
			for _, k := range keys {
				if strings.Contains(h, k) {
					return i
				}
			}
		}
		return -1
	}
	titleCol := findCol(
		[]string{"song title", "track title", "track name", "title", "título", "titulo", "song", "track", "faixa", "música", "musica", "nome da faixa", "name", "nome"},
		[]string{"artist", "album", "uri", "id", "playlist", "number", "count", "type", "date", "asin", "isrc", "duration", "image", "url", "href", "link"},
	)
	artistCol := findCol(
		[]string{"artist name(s)", "artist name", "artists", "artist", "artista", "artistas", "cantor", "intérprete", "interprete"},
		[]string{"uri", "id", "asin", "image", "url", "href", "link", "date", "count"},
	)
	albumCol := findCol([]string{"album name", "album", "álbum"}, []string{"artist", "uri", "id", "image", "url", "date"})
	durCol := findCol([]string{"duration (ms)", "track duration (ms)", "duration", "duração", "duracao", "length"}, []string{"uri", "id"})
	if titleCol < 0 {
		titleCol = 0
	}

	var tracks []Track
	for _, row := range rows[1:] {
		if titleCol >= len(row) {
			continue
		}
		title := strings.TrimSpace(row[titleCol])
		if title == "" {
			continue
		}
		artist := ""
		if artistCol >= 0 && artistCol < len(row) {
			artist = strings.TrimSpace(strings.ReplaceAll(row[artistCol], ";", ", "))
		}
		album := ""
		if albumCol >= 0 && albumCol < len(row) {
			album = strings.TrimSpace(row[albumCol])
		}
		dur := 0.0
		if durCol >= 0 && durCol < len(row) {
			rawDur := strings.TrimSpace(row[durCol])
			if v, err := strconv.ParseFloat(rawDur, 64); err == nil {
				if v > 10000 {
					dur = v / 1000.0
				} else {
					dur = v
				}
			} else if c := parseClockSec(rawDur); c > 0 {
				dur = c
			}
		}
		tracks = append(tracks, Track{
			ID:            stableImportTrackID(title, artist),
			Title:         title,
			Artist:        artist,
			Album:         album,
			Duration:      dur,
			SourceService: "Arquivo",
		})
	}
	if name == "" {
		name = "Playlist Importada"
	}
	return ImportResult{PlaylistName: name, SourceBadge: "Arquivo", Tracks: tracks}
}

func parseClockSec(s string) float64 {
	parts := strings.Split(strings.TrimSpace(s), ":")
	if len(parts) == 2 {
		m, e1 := strconv.Atoi(strings.TrimSpace(parts[0]))
		sec, e2 := strconv.Atoi(strings.TrimSpace(parts[1]))
		if e1 == nil && e2 == nil {
			return float64(m*60 + sec)
		}
	} else if len(parts) == 3 {
		h, e0 := strconv.Atoi(strings.TrimSpace(parts[0]))
		m, e1 := strconv.Atoi(strings.TrimSpace(parts[1]))
		sec, e2 := strconv.Atoi(strings.TrimSpace(parts[2]))
		if e0 == nil && e1 == nil && e2 == nil {
			return float64(h*3600 + m*60 + sec)
		}
	}
	return 0
}

func importFromText(text, name string) ImportResult {
	if looksLikeCSV(text) {
		res := importFromCSV(text, name)
		if len(res.Tracks) > 0 {
			return res
		}
	}
	var tracks []Track
	for _, raw := range strings.Split(strings.ReplaceAll(text, "\r\n", "\n"), "\n") {
		line := strings.TrimSpace(raw)
		if line == "" || strings.HasPrefix(line, "#EXTM3U") {
			continue
		}
		clean := line
		if strings.HasPrefix(clean, "#EXTINF:") {
			idx := strings.IndexByte(clean, ',')
			if idx < 0 {
				continue
			}
			clean = strings.TrimSpace(clean[idx+1:])
		} else if strings.HasPrefix(clean, "#") || strings.HasPrefix(strings.ToLower(clean), "http") {
			continue
		}
		clean = strings.TrimSpace(reLeadingIndex.ReplaceAllString(clean, ""))
		if clean == "" {
			continue
		}
		if strings.Contains(clean, "\t") {
			parts := strings.Split(clean, "\t")
			if len(parts) >= 2 && strings.TrimSpace(parts[0]) != "" {
				t := strings.TrimSpace(parts[0])
				ar := strings.TrimSpace(parts[1])
				al := ""
				if len(parts) > 2 {
					al = strings.TrimSpace(parts[2])
				}
				tracks = append(tracks, Track{ID: stableImportTrackID(t, ar), Title: t, Artist: ar, Album: al, SourceService: "Lista"})
				continue
			}
		}
		low := strings.ToLower(clean)
		if i := strings.Index(low, " by "); i > 0 {
			t := strings.TrimSpace(clean[:i])
			ar := strings.TrimSpace(clean[i+4:])
			if t != "" && ar != "" {
				tracks = append(tracks, Track{ID: stableImportTrackID(t, ar), Title: t, Artist: ar, SourceService: "Lista"})
				continue
			}
		}
		if i := strings.Index(low, " por "); i > 0 {
			t := strings.TrimSpace(clean[:i])
			ar := strings.TrimSpace(clean[i+5:])
			if t != "" && ar != "" {
				tracks = append(tracks, Track{ID: stableImportTrackID(t, ar), Title: t, Artist: ar, SourceService: "Lista"})
				continue
			}
		}
		matched := false
		for _, sep := range []string{" - ", " – ", " — "} {
			if i := strings.Index(clean, sep); i > 0 {
				ar := strings.TrimSpace(clean[:i])
				t := strings.TrimSpace(clean[i+len(sep):])
				if t != "" {
					tracks = append(tracks, Track{ID: stableImportTrackID(t, ar), Title: t, Artist: ar, SourceService: "Lista"})
					matched = true
					break
				}
			}
		}
		if !matched {
			tracks = append(tracks, Track{ID: stableImportTrackID(clean, ""), Title: clean, SourceService: "Lista"})
		}
	}
	if name == "" {
		name = "Playlist Importada"
	}
	return ImportResult{PlaylistName: name, SourceBadge: "Importada", Tracks: tracks}
}

func importFromFileContent(text, filename string) (ImportResult, error) {
	if strings.TrimSpace(text) == "" {
		return ImportResult{}, errors.New("Não consegui ler esse arquivo. Use CSV, M3U ou TXT.")
	}
	base := strings.TrimSuffix(filepath.Base(filename), filepath.Ext(filename))
	if strings.TrimSpace(base) == "" {
		base = "Playlist Importada"
	}
	ext := strings.ToLower(strings.TrimPrefix(filepath.Ext(filename), "."))
	var res ImportResult
	if ext == "csv" || ext == "tsv" || (ext != "m3u" && ext != "m3u8" && looksLikeCSV(text)) {
		res = importFromCSV(text, base)
	} else {
		res = importFromText(text, base)
	}
	if len(res.Tracks) == 0 {
		return ImportResult{}, errors.New("Não encontrei músicas nesse arquivo. Ele precisa ter uma música por linha (Artista - Música) ou um CSV com colunas de título e artista.")
	}
	res.SourceBadge = "Arquivo"
	return res, nil
}

// ---------- Spotify Embed + Pathfinder Paginado (sem limite de 100 faixas) ----------

type spotifyPathfinderResult struct {
	Tracks     []Track
	RawCount   int
	TotalCount int
	Name       string
	Cover      string
}

func parseSpotifyEmbedHTML(htmlBody, kind string) (title, cover, accessToken string, tracks []Track, err error) {
	loc := reNextDataTag.FindStringIndex(htmlBody)
	if loc == nil {
		return "", "", "", nil, errors.New("O Spotify não liberou a lista por link. Importe o arquivo CSV da playlist.")
	}
	rest := htmlBody[loc[1]:]
	end := strings.Index(strings.ToLower(rest), "</script>")
	if end < 0 {
		return "", "", "", nil, errors.New("O Spotify não liberou a lista por link. Importe o arquivo CSV da playlist.")
	}
	var root map[string]any
	if json.Unmarshal([]byte(rest[:end]), &root) != nil {
		return "", "", "", nil, errors.New("Não foi possível extrair as faixas do Spotify.")
	}
	state, _ := digMap(root, "props", "pageProps", "state")
	if state == nil {
		return "", "", "", nil, errors.New("Não foi possível extrair as faixas do Spotify.")
	}
	if sess, ok := digMap(state, "settings", "session"); ok {
		accessToken, _ = sess["accessToken"].(string)
	}
	entity, _ := digMap(state, "data", "entity")
	if entity == nil {
		return "", "", "", nil, errors.New("Não foi possível extrair as faixas do Spotify.")
	}
	if s, ok := entity["name"].(string); ok && s != "" {
		title = s
	} else if s, ok := entity["title"].(string); ok && s != "" {
		title = s
	} else {
		title = "Playlist Spotify"
	}
	if imgs := sliceOfMaps(digAny(entity, "visualIdentity", "image")); len(imgs) > 0 {
		cover, _ = imgs[0]["url"].(string)
	}
	if cover == "" {
		if srcs := sliceOfMaps(digAny(entity, "coverArt", "sources")); len(srcs) > 0 {
			cover, _ = srcs[0]["url"].(string)
		}
	}
	list := sliceOfMaps(entity["trackList"])
	if len(list) == 0 {
		for _, it := range sliceOfMaps(digAny(entity, "tracks", "items")) {
			if tr, ok := it["track"].(map[string]any); ok {
				list = append(list, tr)
			} else {
				list = append(list, it)
			}
		}
	}
	for _, item := range list {
		t, _ := item["title"].(string)
		if t == "" {
			t, _ = item["name"].(string)
		}
		t = strings.TrimSpace(t)
		if t == "" {
			continue
		}
		artist, _ := item["subtitle"].(string)
		if artist == "" {
			var names []string
			for _, a := range sliceOfMaps(item["artists"]) {
				if n, ok := a["name"].(string); ok && n != "" {
					names = append(names, n)
				}
			}
			artist = strings.Join(names, ", ")
		}
		artist = strings.ReplaceAll(artist, "\u00A0", " ")
		ms := asFloat(item["duration"])
		uri, _ := item["uri"].(string)
		tid := spotifyTrackID(uri)
		if tid == "" {
			tid = stableImportTrackID(t, artist)
		}
		alb := ""
		if kind == "album" {
			alb = title
		}
		// Nunca carimba a capa da playlist do Spotify nas faixas individuais.
		tracks = append(tracks, Track{
			ID:            tid,
			Title:         t,
			Artist:        artist,
			Album:         alb,
			Duration:      ms / 1000.0,
			ArtworkURL:    "",
			SourceService: "Spotify",
		})
	}
	if len(tracks) == 0 && kind == "track" {
		if t, ok := entity["name"].(string); ok && strings.TrimSpace(t) != "" {
			var names []string
			for _, a := range sliceOfMaps(entity["artists"]) {
				if n, ok := a["name"].(string); ok && n != "" {
					names = append(names, n)
				}
			}
			ar := strings.Join(names, ", ")
			tracks = append(tracks, Track{ID: stableImportTrackID(t, ar), Title: t, Artist: ar, SourceService: "Spotify"})
		}
	}
	return title, cover, accessToken, tracks, nil
}

func spotifyTrackID(uri string) string {
	if m := reSpotifyTrackURI.FindStringSubmatch(strings.TrimSpace(uri)); len(m) == 2 {
		return "sp_" + m[1]
	}
	return ""
}

func parseSpotifyPathfinderPlaylistJSON(raw []byte) spotifyPathfinderResult {
	var root map[string]any
	if json.Unmarshal(raw, &root) != nil {
		return spotifyPathfinderResult{}
	}
	pl, ok := digMap(root, "data", "playlistV2")
	if !ok {
		return spotifyPathfinderResult{}
	}
	content, ok := digMap(pl, "content")
	if !ok {
		return spotifyPathfinderResult{}
	}
	var out spotifyPathfinderResult
	out.Name, _ = pl["name"].(string)
	if items := sliceOfMaps(digAny(pl, "images", "items")); len(items) > 0 {
		if srcs := sliceOfMaps(items[0]["sources"]); len(srcs) > 0 {
			out.Cover, _ = srcs[0]["url"].(string)
		}
	}
	out.TotalCount = int(asFloat(content["totalCount"]))
	items := sliceOfMaps(content["items"])
	out.RawCount = len(items)
	for _, row := range items {
		item, ok := digMap(row, "itemV2", "data")
		if !ok {
			continue
		}
		t, _ := item["name"].(string)
		t = strings.TrimSpace(t)
		if t == "" {
			continue
		}
		var names []string
		for _, a := range sliceOfMaps(digAny(item, "artists", "items")) {
			if prof, ok := a["profile"].(map[string]any); ok {
				if n, ok := prof["name"].(string); ok && n != "" {
					names = append(names, n)
				}
			}
		}
		artist := strings.ReplaceAll(strings.Join(names, ", "), "\u00A0", " ")
		album := ""
		if ao, ok := item["albumOfTrack"].(map[string]any); ok {
			album, _ = ao["name"].(string)
		}
		ms := asFloat(digAny(item, "trackDuration", "totalMilliseconds"))
		explicit := false
		if cr, ok := item["contentRating"].(map[string]any); ok {
			if lbl, ok := cr["label"].(string); ok && strings.EqualFold(lbl, "EXPLICIT") {
				explicit = true
			}
		}
		uri, _ := item["uri"].(string)
		tid := spotifyTrackID(uri)
		if tid == "" {
			tid = stableImportTrackID(t, artist)
		}
		out.Tracks = append(out.Tracks, Track{
			ID:            tid,
			Title:         t,
			Artist:        artist,
			Album:         album,
			Duration:      ms / 1000.0,
			ArtworkURL:    "",
			SourceService: "Spotify",
			IsExplicit:    explicit,
		})
	}
	return out
}

func parseSpotifyPathfinderAlbumJSON(raw []byte, albumTitle string) spotifyPathfinderResult {
	var root map[string]any
	if json.Unmarshal(raw, &root) != nil {
		return spotifyPathfinderResult{}
	}
	au, ok := digMap(root, "data", "albumUnion")
	if !ok {
		return spotifyPathfinderResult{}
	}
	block, ok := digMap(au, "tracksV2")
	if !ok {
		block, ok = digMap(au, "tracks")
	}
	if !ok {
		return spotifyPathfinderResult{}
	}
	var out spotifyPathfinderResult
	out.TotalCount = int(asFloat(block["totalCount"]))
	items := sliceOfMaps(block["items"])
	out.RawCount = len(items)
	for _, row := range items {
		item, ok := row["track"].(map[string]any)
		if !ok {
			item = row
		}
		t, _ := item["name"].(string)
		t = strings.TrimSpace(t)
		if t == "" {
			continue
		}
		var names []string
		for _, a := range sliceOfMaps(digAny(item, "artists", "items")) {
			if prof, ok := a["profile"].(map[string]any); ok {
				if n, ok := prof["name"].(string); ok && n != "" {
					names = append(names, n)
				}
			}
		}
		artist := strings.ReplaceAll(strings.Join(names, ", "), "\u00A0", " ")
		ms := asFloat(digAny(item, "duration", "totalMilliseconds"))
		explicit := false
		if cr, ok := item["contentRating"].(map[string]any); ok {
			if lbl, ok := cr["label"].(string); ok && strings.EqualFold(lbl, "EXPLICIT") {
				explicit = true
			}
		}
		uri, _ := item["uri"].(string)
		tid := spotifyTrackID(uri)
		if tid == "" {
			tid = stableImportTrackID(t, artist)
		}
		out.Tracks = append(out.Tracks, Track{
			ID:            tid,
			Title:         t,
			Artist:        artist,
			Album:         albumTitle,
			Duration:      ms / 1000.0,
			ArtworkURL:    "",
			SourceService: "Spotify",
			IsExplicit:    explicit,
		})
	}
	return out
}

func (a *App) fetchSpotifyPathfinder(ctx context.Context, client *http.Client, opName string, variables map[string]any, sha256Hash, token string) []byte {
	vBytes, err := json.Marshal(variables)
	if err != nil {
		return nil
	}
	extBytes, _ := json.Marshal(map[string]any{
		"persistedQuery": map[string]any{"version": 1, "sha256Hash": sha256Hash},
	})
	q := url.Values{}
	q.Set("operationName", opName)
	q.Set("variables", string(vBytes))
	q.Set("extensions", string(extBytes))
	endpoint := "https://api-partner.spotify.com/pathfinder/v1/query?" + q.Encode()

	for attempt := 0; attempt < 2; attempt++ {
		req, err := http.NewRequestWithContext(ctx, http.MethodGet, endpoint, nil)
		if err != nil {
			return nil
		}
		req.Header.Set("Authorization", "Bearer "+token)
		req.Header.Set("Accept", "application/json")
		req.Header.Set("User-Agent", importDesktopUA)
		resp, err := client.Do(req)
		if err == nil && resp != nil {
			body, _ := io.ReadAll(io.LimitReader(resp.Body, 16*1024*1024))
			resp.Body.Close()
			if resp.StatusCode == 200 && !bytes.Contains(body, []byte(`"errors":[`)) {
				return body
			}
		}
		if attempt == 0 {
			select {
			case <-ctx.Done():
				return nil
			case <-time.After(350 * time.Millisecond):
			}
		}
	}
	return nil
}

func (a *App) importSpotifyURL(ctx context.Context, u *url.URL) (ImportResult, error) {
	var comps []string
	for _, p := range strings.Split(u.Path, "/") {
		if p != "" {
			comps = append(comps, p)
		}
	}
	if len(comps) < 2 {
		return ImportResult{}, errors.New("Use o link de uma playlist ou álbum público do Spotify.")
	}
	kind, id := "playlist", comps[len(comps)-1]
	for i, c := range comps {
		if (c == "playlist" || c == "album" || c == "track") && i+1 < len(comps) {
			kind = c
			id = comps[i+1]
			break
		}
	}
	client := newHTTPClient(20 * time.Second)
	req, err := http.NewRequestWithContext(ctx, http.MethodGet, fmt.Sprintf("https://open.spotify.com/embed/%s/%s", kind, id), nil)
	if err != nil {
		return ImportResult{}, err
	}
	req.Header.Set("User-Agent", spotifyEmbedUA)
	resp, err := client.Do(req)
	if err != nil {
		return ImportResult{}, errors.New("Não foi possível abrir esse link do Spotify.")
	}
	raw, _ := io.ReadAll(io.LimitReader(resp.Body, 8*1024*1024))
	resp.Body.Close()

	title, cover, token, embedTracks, err := parseSpotifyEmbedHTML(string(raw), kind)
	if err != nil {
		return ImportResult{}, err
	}
	tracks := embedTracks

	// Paginação completa via Pathfinder (500 faixas por página) para superar o teto de 100 do embed.
	if token != "" && (kind == "playlist" || kind == "album") && (len(embedTracks) >= 100 || len(embedTracks) == 0) {
		if kind == "playlist" {
			var full []Track
			offset, total, pages := 0, 0, 0
			for pages < 100 && ctx.Err() == nil {
				body := a.fetchSpotifyPathfinder(ctx, client, "fetchPlaylist", map[string]any{
					"uri":                       "spotify:playlist:" + id,
					"offset":                    offset,
					"limit":                     500,
					"enableWatchFeedEntrypoint": false,
				}, spotifyPlaylistHash, token)
				if body == nil {
					break
				}
				page := parseSpotifyPathfinderPlaylistJSON(body)
				if pages == 0 {
					if page.Name != "" {
						title = page.Name
					}
					if cover == "" && page.Cover != "" {
						cover = page.Cover
					}
				}
				if page.TotalCount > total {
					total = page.TotalCount
				}
				if page.RawCount == 0 {
					break
				}
				full = append(full, page.Tracks...)
				offset += page.RawCount
				pages++
				if total > 0 && offset >= total {
					break
				}
			}
			if len(full) >= len(embedTracks) && len(full) > 0 {
				tracks = full
			}
		} else if kind == "album" {
			var full []Track
			offset, total, pages := 0, 0, 0
			for pages < 50 && ctx.Err() == nil {
				body := a.fetchSpotifyPathfinder(ctx, client, "getAlbum", map[string]any{
					"uri":    "spotify:album:" + id,
					"locale": "",
					"offset": offset,
					"limit":  300,
				}, spotifyAlbumHash, token)
				if body == nil {
					break
				}
				page := parseSpotifyPathfinderAlbumJSON(body, title)
				if page.TotalCount > total {
					total = page.TotalCount
				}
				if page.RawCount == 0 {
					break
				}
				full = append(full, page.Tracks...)
				offset += page.RawCount
				pages++
				if total > 0 && offset >= total {
					break
				}
			}
			if len(full) >= len(embedTracks) && len(full) > 0 {
				tracks = full
			}
		}
	}

	if len(tracks) == 0 {
		return ImportResult{}, errors.New("O Spotify não enviou faixas. Importe a lista completa por arquivo CSV.")
	}
	return ImportResult{PlaylistName: title, SourceBadge: "Spotify", ArtworkURL: cover, Tracks: tracks}, nil
}

// ---------- Deezer (API pública paginada sem limite artificial) ----------

func (a *App) importDeezerURL(ctx context.Context, u *url.URL) (ImportResult, error) {
	return readDeezerURL(ctx, u, newHTTPClient(15*time.Second), 50000)
}

func readDeezerURL(ctx context.Context, u *url.URL, client *http.Client, maxEntries int) (ImportResult, error) {
	var comps []string
	for _, p := range strings.Split(u.Path, "/") {
		if p != "" {
			comps = append(comps, p)
		}
	}
	kind, id := "", ""
	for i, c := range comps {
		if (c == "playlist" || c == "album" || c == "track") && i+1 < len(comps) {
			kind = c
			id = digitsOnly(comps[i+1])
			break
		}
	}
	if kind == "" || id == "" {
		return ImportResult{}, errors.New("Use o link de uma playlist, álbum ou faixa pública do Deezer.")
	}

	getJSON := func(path string) map[string]any {
		req, err := http.NewRequestWithContext(ctx, http.MethodGet, "https://api.deezer.com/"+path, nil)
		if err != nil {
			return nil
		}
		req.Header.Set("User-Agent", importDesktopUA)
		resp, err := client.Do(req)
		if err != nil {
			return nil
		}
		defer resp.Body.Close()
		if resp.StatusCode != http.StatusOK {
			return nil
		}
		raw, err := io.ReadAll(io.LimitReader(resp.Body, 8*1024*1024))
		if err != nil {
			return nil
		}
		var obj map[string]any
		if json.Unmarshal(raw, &obj) != nil {
			return nil
		}
		return obj
	}
	mapTrack := func(d map[string]any, fallbackArt string) (Track, bool) {
		title, _ := d["title"].(string)
		title = strings.TrimSpace(title)
		if title == "" {
			return Track{}, false
		}
		artist := ""
		if ao, ok := d["artist"].(map[string]any); ok {
			artist, _ = ao["name"].(string)
		}
		albTitle, art := "", fallbackArt
		if al, ok := d["album"].(map[string]any); ok {
			albTitle, _ = al["title"].(string)
			if s, _ := al["cover_xl"].(string); s != "" {
				art = s
			} else if s, _ := al["cover_big"].(string); s != "" {
				art = s
			}
		}
		if strings.Contains(art, "/cover//") {
			art = fallbackArt
		}
		explicit, _ := d["explicit_lyrics"].(bool)
		return Track{
			ID:            stableImportTrackID(title, artist),
			Title:         title,
			Artist:        artist,
			Album:         albTitle,
			Duration:      asFloat(d["duration"]),
			ArtworkURL:    art,
			SourceService: "Deezer",
			IsExplicit:    explicit,
		}, true
	}

	if kind == "track" {
		d := getJSON("track/" + id)
		if d == nil || d["error"] != nil {
			return ImportResult{}, errors.New("Não consegui abrir essa faixa do Deezer.")
		}
		if t, ok := mapTrack(d, ""); ok {
			return ImportResult{PlaylistName: t.Title, SourceBadge: "Deezer", ArtworkURL: t.ArtworkURL, Tracks: []Track{t}}, nil
		}
		return ImportResult{}, errors.New("Não consegui abrir essa faixa do Deezer.")
	}

	meta := getJSON(kind + "/" + id)
	if meta == nil || meta["error"] != nil {
		return ImportResult{}, errors.New("Playlist privada ou indisponível no Deezer. Deixe-a pública para importar.")
	}
	title, _ := meta["title"].(string)
	if title == "" {
		if kind == "album" {
			title = "Álbum Deezer"
		} else {
			title = "Playlist Deezer"
		}
	}
	cover := firstNonEmptyString(meta, "cover_xl", "picture_xl", "cover_big", "picture_big")
	isAlbum := kind == "album"

	var tracks []Track
	index := 0
	for index < maxEntries && ctx.Err() == nil {
		page := getJSON(fmt.Sprintf("%s/%s/tracks?index=%d&limit=100", kind, id, index))
		if page == nil {
			break
		}
		data := sliceOfMaps(page["data"])
		if len(data) > maxEntries-index {
			data = data[:maxEntries-index]
		}
		if len(data) == 0 {
			break
		}
		fb := ""
		if isAlbum {
			fb = cover
		}
		for _, d := range data {
			if t, ok := mapTrack(d, fb); ok {
				tracks = append(tracks, t)
			}
		}
		index += len(data)
		if next, _ := page["next"].(string); next == "" {
			break
		}
	}
	if len(tracks) == 0 {
		return ImportResult{}, errors.New("Nenhuma faixa encontrada nessa lista do Deezer.")
	}
	return ImportResult{PlaylistName: title, SourceBadge: "Deezer", ArtworkURL: cover, Tracks: tracks}, nil
}

// ---------- YouTube Music / YouTube (paginação completa via continuation) ----------

func extractYTMPlaylistContinuation(root any) string {
	allowed := map[string]bool{
		"musicPlaylistShelfRenderer": true, "musicPlaylistShelfContinuation": true,
		"appendContinuationItemsAction": true, "continuationItems": true, "continuationContents": true,
		"onResponseReceivedActions": true, "twoColumnBrowseResultsRenderer": true,
		"singleColumnBrowseResultsRenderer": true, "secondaryContents": true,
		"tabs": true, "tabRenderer": true, "content": true, "sectionListRenderer": true,
		"contents": true, "continuations": true,
	}
	var walk func(any) string
	walk = func(n any) string {
		switch v := n.(type) {
		case map[string]any:
			if tok, ok := digAny(v, "continuationItemRenderer", "continuationEndpoint", "continuationCommand", "token").(string); ok && tok != "" {
				return tok
			}
			if tok, ok := digAny(v, "nextContinuationData", "continuation").(string); ok && tok != "" {
				return tok
			}
			for k, child := range v {
				if allowed[k] {
					if found := walk(child); found != "" {
						return found
					}
				}
			}
		case []any:
			for _, x := range v {
				if found := walk(x); found != "" {
					return found
				}
			}
		}
		return ""
	}
	return walk(root)
}

func extractYTMHeaderTitle(root any) string {
	var walk func(any) string
	walk = func(n any) string {
		switch v := n.(type) {
		case map[string]any:
			for _, k := range []string{"musicEditablePlaylistDetailHeaderRenderer", "musicDetailHeaderRenderer", "musicResponsiveHeaderRenderer"} {
				if hdr, ok := v[k].(map[string]any); ok {
					if t := runsText(hdr["title"]); t != "" {
						return t
					}
					if inner, ok := hdr["header"].(map[string]any); ok {
						for _, iv := range inner {
							if m, ok := iv.(map[string]any); ok {
								if t := runsText(m["title"]); t != "" {
									return t
								}
							}
						}
					}
				}
			}
			for _, child := range v {
				if found := walk(child); found != "" {
					return found
				}
			}
		case []any:
			for _, x := range v {
				if found := walk(x); found != "" {
					return found
				}
			}
		}
		return ""
	}
	return walk(root)
}

func extractYTMResponsiveTracks(root any) []Track {
	var out []Track
	seen := map[string]bool{}
	var walk func(any)
	walk = func(n any) {
		switch v := n.(type) {
		case map[string]any:
			if r, ok := v["musicResponsiveListItemRenderer"].(map[string]any); ok {
				vid, _ := digAny(r, "playlistItemData", "videoId").(string)
				if len(vid) != 11 {
					vid = findFirstStringKey(r, "videoId")
				}
				if len(vid) == 11 && !seen[vid] {
					cols := sliceOfMaps(r["flexColumns"])
					title := ""
					if len(cols) > 0 {
						title = ytmColText(cols[0])
					}
					if title != "" {
						artist, album, dur := "", "", 0.0
						if len(cols) > 1 {
							sub := ytmColText(cols[1])
							sep := "•"
							if !strings.Contains(sub, "•") && strings.Contains(sub, "·") {
								sep = "·"
							}
							for _, part := range strings.Split(sub, sep) {
								p := strings.TrimSpace(part)
								low := strings.ToLower(p)
								if p == "" || low == "música" || low == "song" || low == "vídeo" || low == "video" {
									continue
								}
								if strings.Contains(low, "reproduç") || strings.Contains(low, "plays") || strings.Contains(low, "visualizaç") {
									continue
								}
								if d := parseClockSec(p); d > 0 {
									dur = d
								} else if artist == "" {
									artist = p
								} else if album == "" {
									album = p
								}
							}
						}
						if dur == 0 {
							for _, fc := range sliceOfMaps(r["fixedColumns"]) {
								if d := parseClockSec(ytmColText(fc)); d > 0 {
									dur = d
									break
								}
							}
						}
						thumb := ytmBestThumb(r)
						if thumb == "" {
							thumb = "https://i.ytimg.com/vi/" + vid + "/maxresdefault.jpg"
						}
						if artist == "" {
							artist = "Artista"
						}
						seen[vid] = true
						out = append(out, Track{
							ID:            vid,
							VideoID:       vid,
							Title:         title,
							Artist:        artist,
							Album:         album,
							Duration:      dur,
							ArtworkURL:    thumb,
							SourceService: "YouTube Music",
						})
					}
				}
				return
			}
			for _, child := range v {
				walk(child)
			}
		case []any:
			for _, x := range v {
				walk(x)
			}
		}
	}
	walk(root)
	return out
}

func (a *App) importYouTubeURL(ctx context.Context, u *url.URL) (ImportResult, error) {
	listID := strings.TrimSpace(u.Query().Get("list"))
	if listID == "" {
		return ImportResult{}, errors.New("Cole um link de playlist do YouTube Music contendo '?list=...'.")
	}
	browseID := listID
	if !strings.HasPrefix(browseID, "VL") {
		browseID = "VL" + browseID
	}
	client := newHTTPClient(18 * time.Second)
	ytCtx := map[string]any{
		"client": map[string]any{
			"clientName":    "WEB_REMIX",
			"clientVersion": "1.20250401.01.00",
			"hl":            "pt",
			"gl":            "BR",
		},
	}
	postBrowse := func(payload map[string]any) any {
		b, _ := json.Marshal(payload)
		req, err := http.NewRequestWithContext(ctx, http.MethodPost, "https://music.youtube.com/youtubei/v1/browse?prettyPrint=false", bytes.NewReader(b))
		if err != nil {
			return nil
		}
		req.Header.Set("Content-Type", "application/json")
		req.Header.Set("Origin", "https://music.youtube.com")
		req.Header.Set("User-Agent", importDesktopUA)
		resp, err := client.Do(req)
		if err != nil {
			return nil
		}
		raw, _ := io.ReadAll(io.LimitReader(resp.Body, 12*1024*1024))
		resp.Body.Close()
		var parsed any
		if json.Unmarshal(raw, &parsed) != nil {
			return nil
		}
		return parsed
	}

	first := postBrowse(map[string]any{"browseId": browseID, "context": ytCtx})
	if first == nil {
		return ImportResult{}, errors.New("Playlist do YouTube Music vazia ou privada. Deixe-a pública ou não listada.")
	}
	title := extractYTMHeaderTitle(first)
	if title == "" {
		title = "Playlist YouTube Music"
	}
	var tracks []Track
	seenVid := map[string]bool{}
	appendUnique := func(list []Track) int {
		added := 0
		for _, t := range list {
			k := t.VideoID
			if k == "" {
				k = t.ID
			}
			if !seenVid[k] {
				seenVid[k] = true
				tracks = append(tracks, t)
				added++
			}
		}
		return added
	}
	appendUnique(extractYTMResponsiveTracks(first))

	nextTok := extractYTMPlaylistContinuation(first)
	seenTok := map[string]bool{}
	pages := 1
	for nextTok != "" && !seenTok[nextTok] && pages < 200 && ctx.Err() == nil {
		seenTok[nextTok] = true
		cont := postBrowse(map[string]any{"continuation": nextTok, "context": ytCtx})
		if cont == nil {
			select {
			case <-ctx.Done():
				break
			case <-time.After(350 * time.Millisecond):
			}
			cont = postBrowse(map[string]any{"continuation": nextTok, "context": ytCtx})
		}
		if cont == nil {
			break
		}
		added := appendUnique(extractYTMResponsiveTracks(cont))
		nextTok = extractYTMPlaylistContinuation(cont)
		pages++
		if added == 0 && nextTok == "" {
			break
		}
	}
	if len(tracks) == 0 {
		return ImportResult{}, errors.New("Playlist do YouTube Music vazia ou privada. Deixe-a pública ou não listada.")
	}
	art := tracks[0].ArtworkURL
	return ImportResult{PlaylistName: title, SourceBadge: "YouTube Music", ArtworkURL: art, Tracks: tracks}, nil
}

// ---------- Apple Music & Páginas Genéricas (JSON-LD + Apple SSR) ----------

func (a *App) importAppleMusicURL(ctx context.Context, u *url.URL) (ImportResult, error) {
	if strings.Contains(u.Path, "/album/") {
		parts := strings.Split(strings.TrimRight(u.Path, "/"), "/")
		last := parts[len(parts)-1]
		if _, err := strconv.ParseInt(last, 10, 64); err == nil {
			client := newHTTPClient(15 * time.Second)
			req, _ := http.NewRequestWithContext(ctx, http.MethodGet, fmt.Sprintf("https://itunes.apple.com/lookup?id=%s&entity=song&country=br&limit=200", last), nil)
			req.Header.Set("User-Agent", importDesktopUA)
			if resp, err := client.Do(req); err == nil {
				raw, _ := io.ReadAll(io.LimitReader(resp.Body, 4*1024*1024))
				resp.Body.Close()
				var root map[string]any
				if json.Unmarshal(raw, &root) == nil {
					items := sliceOfMaps(root["results"])
					if len(items) > 0 {
						albTitle, _ := items[0]["collectionName"].(string)
						if albTitle == "" {
							albTitle = "Álbum Apple Music"
						}
						albArt, _ := items[0]["artworkUrl100"].(string)
						albArt = strings.ReplaceAll(albArt, "100x100bb", "1400x1400bb")
						var tracks []Track
						for _, it := range items {
							if wt, _ := it["wrapperType"].(string); wt != "track" {
								continue
							}
							t, _ := it["trackName"].(string)
							if t == "" {
								continue
							}
							ar, _ := it["artistName"].(string)
							art, _ := it["artworkUrl100"].(string)
							if art == "" {
								art = albArt
							}
							art = strings.ReplaceAll(art, "100x100bb", "1400x1400bb")
							tracks = append(tracks, Track{
								ID:            stableImportTrackID(t, ar),
								Title:         t,
								Artist:        ar,
								Album:         albTitle,
								Duration:      asFloat(it["trackTimeMillis"]) / 1000.0,
								ArtworkURL:    art,
								SourceService: "Apple Music",
							})
						}
						if len(tracks) > 0 {
							return ImportResult{PlaylistName: albTitle, SourceBadge: "Apple Music", ArtworkURL: albArt, Tracks: tracks}, nil
						}
					}
				}
			}
		}
	}
	return a.importGenericMusicPage(ctx, u.String(), "Apple Music")
}

func (a *App) importGenericMusicPage(ctx context.Context, rawURL, badge string) (ImportResult, error) {
	client := newHTTPClient(15 * time.Second)
	req, err := http.NewRequestWithContext(ctx, http.MethodGet, rawURL, nil)
	if err != nil {
		return ImportResult{}, errors.New("Não foi possível abrir essa página.")
	}
	req.Header.Set("User-Agent", importDesktopUA)
	resp, err := client.Do(req)
	if err != nil {
		return ImportResult{}, errors.New("Não foi possível abrir essa página.")
	}
	raw, _ := io.ReadAll(io.LimitReader(resp.Body, 8*1024*1024))
	resp.Body.Close()
	body := string(raw)

	playlistTitle := "Playlist " + badge
	cover := ""
	if m := reOgTitle.FindStringSubmatch(body); len(m) == 2 {
		t := html.UnescapeString(m[1])
		t = strings.ReplaceAll(strings.ReplaceAll(t, " no Apple Music", ""), " on Apple Music", "")
		if strings.TrimSpace(t) != "" {
			playlistTitle = strings.TrimSpace(t)
		}
	}
	if m := reOgImage.FindStringSubmatch(body); len(m) == 2 {
		cover = html.UnescapeString(m[1])
	}

	var tracks []Track
	var extractObj func(map[string]any)
	extractObj = func(obj map[string]any) {
		for _, g := range sliceOfMaps(obj["@graph"]) {
			extractObj(g)
		}
		rawList := sliceOfMaps(obj["track"])
		if len(rawList) == 0 {
			rawList = sliceOfMaps(obj["itemListElement"])
		}
		if len(rawList) > 0 {
			if n, _ := obj["name"].(string); strings.TrimSpace(n) != "" {
				playlistTitle = strings.TrimSpace(n)
			}
		}
		for _, rawItem := range rawList {
			item := rawItem
			if sub, ok := rawItem["item"].(map[string]any); ok {
				item = sub
			}
			name, _ := item["name"].(string)
			name = strings.TrimSpace(name)
			if name == "" {
				continue
			}
			artist := ""
			switch by := item["byArtist"].(type) {
			case map[string]any:
				artist, _ = by["name"].(string)
			case []any:
				var ns []string
				for _, x := range by {
					if m, ok := x.(map[string]any); ok {
						if n, _ := m["name"].(string); n != "" {
							ns = append(ns, n)
						}
					}
				}
				artist = strings.Join(ns, ", ")
			case string:
				artist = by
			}
			tracks = append(tracks, Track{
				ID:            stableImportTrackID(name, artist),
				Title:         name,
				Artist:        artist,
				Album:         playlistTitle,
				ArtworkURL:    cover,
				SourceService: badge,
			})
		}
	}
	for _, m := range reLdJSON.FindAllStringSubmatch(body, -1) {
		if len(m) < 2 {
			continue
		}
		var parsed any
		if json.Unmarshal([]byte(m[1]), &parsed) != nil {
			continue
		}
		switch v := parsed.(type) {
		case map[string]any:
			extractObj(v)
		case []any:
			for _, x := range v {
				if o, ok := x.(map[string]any); ok {
					extractObj(o)
				}
			}
		}
	}

	if loc := reSerializedDataTag.FindStringIndex(body); loc != nil {
		rest := body[loc[1]:]
		if end := strings.Index(strings.ToLower(rest), "</script>"); end > 0 {
			var parsed any
			if json.Unmarshal([]byte(rest[:end]), &parsed) == nil {
				var ssr []Track
				seen := map[string]bool{}
				var walk func(any)
				walk = func(n any) {
					switch v := n.(type) {
					case map[string]any:
						if kind, _ := digAny(v, "contentDescriptor", "kind").(string); kind == "song" {
							if t, _ := v["title"].(string); strings.TrimSpace(t) != "" {
								var ns []string
								for _, sl := range sliceOfMaps(v["subtitleLinks"]) {
									if s, _ := sl["title"].(string); s != "" {
										ns = append(ns, s)
									}
								}
								ar := strings.Join(ns, ", ")
								if ar == "" {
									ar, _ = v["artistName"].(string)
								}
								key := strings.ToLower(t) + "|" + strings.ToLower(ar)
								if !seen[key] {
									seen[key] = true
									ssr = append(ssr, Track{
										ID:            stableImportTrackID(t, ar),
										Title:         t,
										Artist:        ar,
										Album:         playlistTitle,
										Duration:      asFloat(v["duration"]) / 1000.0,
										ArtworkURL:    cover,
										SourceService: badge,
									})
								}
							}
							return
						}
						for _, child := range v {
							walk(child)
						}
					case []any:
						for _, x := range v {
							walk(x)
						}
					}
				}
				walk(parsed)
				if len(ssr) > len(tracks) {
					tracks = ssr
				}
			}
		}
	}

	if len(tracks) == 0 {
		return ImportResult{}, fmt.Errorf("O %s não deixa o Lume ler esse link automaticamente. Exporte a playlist em CSV e importe o arquivo.", badge)
	}
	return ImportResult{PlaylistName: playlistTitle, SourceBadge: badge, ArtworkURL: cover, Tracks: tracks}, nil
}

// ---------- Orquestrador de Importação (1 link, vários links, arquivo ou texto) ----------

func (a *App) importSingleURL(ctx context.Context, rawURL string) (ImportResult, error) {
	trimmed := strings.TrimSpace(rawURL)
	if links := extractImportLinks(trimmed); len(links) > 0 {
		trimmed = links[0]
	}
	u, err := url.Parse(trimmed)
	if err != nil || u.Host == "" {
		return ImportResult{}, errors.New("Link inválido. Cole o link completo de uma playlist ou álbum.")
	}
	host := strings.ToLower(u.Host)
	for _, sh := range importShortHosts {
		if host == sh || strings.HasSuffix(host, "."+sh) {
			client := newHTTPClient(10 * time.Second)
			req, _ := http.NewRequestWithContext(ctx, http.MethodGet, trimmed, nil)
			req.Header.Set("User-Agent", importDesktopUA)
			if resp, err := client.Do(req); err == nil && resp != nil {
				finalURL := resp.Request.URL
				resp.Body.Close()
				if finalURL != nil && finalURL.Host != "" {
					u = finalURL
					host = strings.ToLower(finalURL.Host)
				}
			}
			break
		}
	}
	switch {
	case strings.Contains(host, "spotify.com"):
		return a.importSpotifyURL(ctx, u)
	case strings.Contains(host, "deezer.com") || strings.Contains(host, "deezer.page.link"):
		return a.importDeezerURL(ctx, u)
	case strings.Contains(host, "youtube.com") || strings.Contains(host, "youtu.be"):
		return a.importYouTubeURL(ctx, u)
	case strings.Contains(host, "music.apple.com"):
		return a.importAppleMusicURL(ctx, u)
	case strings.Contains(host, "tidal.com"):
		return a.importGenericMusicPage(ctx, u.String(), "Tidal")
	case strings.Contains(host, "amazon."):
		return a.importGenericMusicPage(ctx, u.String(), "Amazon Music")
	default:
		return a.importGenericMusicPage(ctx, u.String(), "Importada")
	}
}

func (a *App) handleImport(w http.ResponseWriter, r *http.Request) {
	if r.Method != http.MethodPost {
		http.Error(w, "POST required", http.StatusMethodNotAllowed)
		return
	}
	var req struct {
		Input    string `json:"input"`
		Filename string `json:"filename"`
		Name     string `json:"name"`
	}
	if err := json.NewDecoder(io.LimitReader(r.Body, 16*1024*1024)).Decode(&req); err != nil {
		writeJSON(w, map[string]any{"ok": false, "error": "Dados de importação inválidos."})
		return
	}
	raw := strings.TrimSpace(req.Input)
	if raw == "" {
		writeJSON(w, map[string]any{"ok": false, "error": "Cole um link, lista de músicas ou selecione um arquivo."})
		return
	}
	ctx, cancel := context.WithTimeout(r.Context(), 120*time.Second)
	defer cancel()

	if strings.TrimSpace(req.Filename) != "" {
		res, err := importFromFileContent(raw, req.Filename)
		if err != nil {
			writeJSON(w, map[string]any{"ok": false, "error": err.Error()})
			return
		}
		writeJSON(w, map[string]any{"ok": true, "results": []ImportResult{res}})
		return
	}

	if !looksLikeCSV(raw) {
		if links := extractImportLinks(raw); len(links) > 0 {
			var results []ImportResult
			var lastErr error
			for _, link := range links {
				res, err := a.importSingleURL(ctx, link)
				if err != nil {
					lastErr = err
					continue
				}
				if len(res.Tracks) > 0 {
					results = append(results, res)
				}
			}
			if len(results) == 0 {
				msg := "Não foi possível importar o link informado."
				if lastErr != nil {
					msg = lastErr.Error()
				}
				writeJSON(w, map[string]any{"ok": false, "error": msg})
				return
			}
			writeJSON(w, map[string]any{"ok": true, "results": results})
			return
		}
	}

	res := importFromText(raw, strings.TrimSpace(req.Name))
	if len(res.Tracks) == 0 {
		writeJSON(w, map[string]any{"ok": false, "error": "Não encontrei músicas nesse texto. Use links de playlist, CSV ou uma música por linha (Artista - Música)."})
		return
	}
	writeJSON(w, map[string]any{"ok": true, "results": []ImportResult{res}})
}

// ---------- Helpers JSON seguros para Go 1.20 ----------

func digAny(root map[string]any, keys ...string) any {
	var cur any = root
	for _, k := range keys {
		m, ok := cur.(map[string]any)
		if !ok {
			return nil
		}
		cur = m[k]
	}
	return cur
}

func digMap(root map[string]any, keys ...string) (map[string]any, bool) {
	m, ok := digAny(root, keys...).(map[string]any)
	return m, ok
}

func sliceOfMaps(v any) []map[string]any {
	arr, ok := v.([]any)
	if !ok {
		return nil
	}
	out := make([]map[string]any, 0, len(arr))
	for _, x := range arr {
		if m, ok := x.(map[string]any); ok {
			out = append(out, m)
		}
	}
	return out
}

func asFloat(v any) float64 {
	switch x := v.(type) {
	case float64:
		return x
	case int:
		return float64(x)
	case int64:
		return float64(x)
	case json.Number:
		f, _ := x.Float64()
		return f
	}
	return 0
}

func firstNonEmptyString(m map[string]any, keys ...string) string {
	for _, k := range keys {
		if s, _ := m[k].(string); s != "" {
			return s
		}
	}
	return ""
}

func digitsOnly(s string) string {
	var b strings.Builder
	for _, r := range s {
		if r >= '0' && r <= '9' {
			b.WriteRune(r)
		}
	}
	return b.String()
}

func runsText(v any) string {
	m, ok := v.(map[string]any)
	if !ok {
		return ""
	}
	if s, ok := m["simpleText"].(string); ok && s != "" {
		return s
	}
	var b strings.Builder
	for _, r := range sliceOfMaps(m["runs"]) {
		if t, ok := r["text"].(string); ok {
			b.WriteString(t)
		}
	}
	return b.String()
}

func ytmColText(col map[string]any) string {
	if inner, ok := col["musicResponsiveListItemFlexColumnRenderer"].(map[string]any); ok {
		return runsText(inner["text"])
	}
	if inner, ok := col["musicResponsiveListItemFixedColumnRenderer"].(map[string]any); ok {
		return runsText(inner["text"])
	}
	return ""
}

func findFirstStringKey(node any, key string) string {
	switch v := node.(type) {
	case map[string]any:
		if s, ok := v[key].(string); ok && s != "" {
			return s
		}
		for _, child := range v {
			if found := findFirstStringKey(child, key); found != "" {
				return found
			}
		}
	case []any:
		for _, x := range v {
			if found := findFirstStringKey(x, key); found != "" {
				return found
			}
		}
	}
	return ""
}

func ytmBestThumb(node any) string {
	bestURL := ""
	bestW := -1.0
	var walk func(any)
	walk = func(n any) {
		switch v := n.(type) {
		case map[string]any:
			for _, t := range sliceOfMaps(v["thumbnails"]) {
				u, _ := t["url"].(string)
				w := asFloat(t["width"])
				if u != "" && w >= bestW {
					bestW = w
					bestURL = u
				}
			}
			for _, child := range v {
				walk(child)
			}
		case []any:
			for _, x := range v {
				walk(x)
			}
		}
	}
	walk(node)
	return bestURL
}
