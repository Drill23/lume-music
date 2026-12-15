package main

import (
	"context"
	"encoding/json"
	"net/http"
	"regexp"
	"strings"
	"sync"
	"time"
)

// Each category uses its own charts. A general chart is never a genre fallback.
var genreFeeds = map[string][]int{
	"sertanejo": {1228}, "funk_br": {1229, 18}, "pagode": {1226, 1227},
	"mpb": {1225, 1221}, "forro": {1223}, "gospel": {22}, "pop": {14},
	"rock": {21}, "hiphop": {18}, "rnb": {15}, "electronic": {17, 7},
	"country": {6}, "latin": {12}, "jazz": {11}, "kpop": {51},
	"metal": {1153}, "indie": {20}, "classica": {5}, "reggae": {24}, "soundtrack": {16},
}
var storeCode = regexp.MustCompile("^[a-z]{2}$")

func (a *App) genreTracks(gid, sub, country string) []Track {
	ids := genreFeeds[gid]
	if len(ids) == 0 {
		return []Track{}
	}
	local := ids[0] >= 1200 || gid == "gospel"
	if !storeCode.MatchString(country) {
		country = "us"
	}
	if local {
		country = "br"
	}
	if gid == "kpop" {
		country = "us"
	}
	target := ""
	if gid == "sertanejo" {
		target = map[string]string{"modao": "sertanejo_modao", "universitario": "sertanejo_univ"}[sub]
	}
	seen := map[string]bool{}
	tracks := []Track{}
	add := func(t Track, fromChart bool) {
		if t.Title == "" || t.Artist == "" {
			return
		}
		if target != "" {
			if target == "sertanejo_univ" && fromChart {
				g := musicGenre(t)
				if g != "" && g != "sertanejo_univ" {
					return
				}
			} else if !matchesGenre(t, target) {
				return
			}
		}
		if !seen[t.ID] {
			tracks = append(tracks, t)
			seen[t.ID] = true
		}
	}
	load := func(store string) {
		var wg sync.WaitGroup
		lists := make([][]Track, len(ids))
		for i, id := range ids {
			wg.Add(1)
			go func(i, id int) {
				defer wg.Done()
				for _, t := range a.fetchAppleChart(store, id, 200) {
					if gid == "funk_br" && id == 18 && !matchesGenre(t, gid) {
						continue
					}
					lists[i] = append(lists[i], t)
				}
			}(i, id)
		}
		wg.Wait()
		for row := 0; row < 200 && len(tracks) < 200; row++ {
			anyLeft := false
			for _, list := range lists {
				if row < len(list) && len(tracks) < 200 {
					add(list[row], true)
					anyLeft = true
				}
			}
			if !anyLeft {
				break
			}
		}
	}
	load(country)
	if !local && country != "us" && len(tracks) < 40 {
		load("us")
	}
	if len(tracks) < 12 {
		queries := map[string]string{"sertanejo_modao": "modao sertanejo raiz classicos", "sertanejo_univ": "sertanejo universitario sucessos", "funk_br": "funk brasil baile", "electronic": "electronic dance hits", "rnb": "R&B soul hits", "classica": "classical symphony", "latin": "reggaeton latino"}
		style := target
		if style == "" {
			style = gid
		}
		query := queries[style]
		if query == "" {
			query = style + " sucessos"
		}
		for _, t := range a.searchYTMusic(query, 80) {
			if matchesGenre(t, style) && !seen[stableTrackID(t.Title, t.Artist)] {
				add(t, false)
				seen[stableTrackID(t.Title, t.Artist)] = true
			}
		}
	}
	return tracks
}

func requestLocale(r *http.Request) (country, lang string) {
	country = strings.ToLower(r.URL.Query().Get("country"))
	lang = strings.ToLower(strings.Split(r.URL.Query().Get("lang"), "-")[0])
	if !storeCode.MatchString(country) {
		country = "us"
	}
	if !storeCode.MatchString(lang) {
		lang = "en"
	}
	return
}

// Global is a worldwide chart. Never relabel a single country's chart as global.
func (a *App) countryChart(country string) []Track {
	return a.countryChartContext(context.Background(), country)
}
func (a *App) countryChartContext(parent context.Context, country string) []Track {
	global := country == "world"
	if !global && !storeCode.MatchString(country) {
		return []Track{}
	}
	u := "https://rss.marketingtools.apple.com/api/v2/" + country + "/music/most-played/50/songs.json"
	if global {
		u = "https://api.deezer.com/playlist/3155776842/tracks?limit=50"
	}
	ctx, cancel := context.WithTimeout(parent, 6*time.Second)
	defer cancel()
	req, err := http.NewRequestWithContext(ctx, "GET", u, nil)
	if err != nil {
		return nil
	}
	res, err := a.httpClient.Do(req)
	out := []Track{}
	if err == nil {
		defer res.Body.Close()
		var payload struct {
			Feed struct {
				Country string
				Results []struct{ Name, ArtistName, ArtworkUrl100 string }
			}
			Data []struct {
				Title    string
				Duration float64
				Artist   struct{ Name string }
				Album    struct {
					Title string
					Cover string `json:"cover_big"`
				}
			}
		}
		if res.StatusCode == 200 && json.NewDecoder(res.Body).Decode(&payload) == nil {
			seen := map[string]bool{}
			add := func(t Track) {
				t.ID = stableTrackID(t.Title, t.Artist)
				if t.Title == "" || t.Artist == "" || seen[t.ID] {
					return
				}
				seen[t.ID] = true
				out = append(out, t)
			}
			if global {
				for _, x := range payload.Data {
					add(Track{Title: x.Title, Artist: x.Artist.Name, Album: x.Album.Title, Duration: x.Duration, ArtworkURL: x.Album.Cover, SourceService: "Deezer Top Worldwide"})
				}
			} else if strings.EqualFold(payload.Feed.Country, country) {
				for _, x := range payload.Feed.Results {
					add(Track{Title: x.Name, Artist: x.ArtistName, ArtworkURL: strings.Replace(x.ArtworkUrl100, "100x100", "600x600", 1), SourceService: "Apple " + strings.ToUpper(country)})
				}
			}
		}
	}
	if len(out) == 0 && !global && ctx.Err() == nil {
		return a.fetchAppleChart(country, 0, 50)
	}
	return out
}
