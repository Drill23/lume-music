package main

import (
	"fmt"
	"io"
	"net/http"
	"net/http/httptest"
	"os"
	"strings"
	"testing"
	"time"
)

type chartTransport func(*http.Request) (*http.Response, error)

func (f chartTransport) RoundTrip(r *http.Request) (*http.Response, error) { return f(r) }
func TestExploreCountryAndGenres(t *testing.T) {
	if len(genreFeeds) != 20 {
		t.Fatal("genre count")
	}
	r := httptest.NewRequest("GET", "/?lang=zh-Hant&country=TW", nil)
	if cc, lang := requestLocale(r); cc != "tw" || lang != "zh" {
		t.Fatal(cc, lang)
	}
	a := &App{httpClient: &http.Client{Transport: chartTransport(func(r *http.Request) (*http.Response, error) {
		raw := ""
		switch r.URL.Host {
		case "api.deezer.com":
			raw = `{"data":[{"title":"Worldwide","artist":{"name":"Global artist"}}]}`
		case "rss.marketingtools.apple.com":
			raw = `{"feed":{"country":"jp","results":[{"name":"JP","artistName":"Local artist"}]}}`
		default:
			var entries []string
			for i := 0; i < 80; i++ {
				entries = append(entries, fmt.Sprintf(`{"im:name":{"label":"Song %d"},"im:artist":{"label":"Unknown %d"}}`, i, i))
			}
			raw = fmt.Sprintf(`{"feed":{"id":{"label":"%s"},"entry":[%s]}}`, r.URL, strings.Join(entries, ","))
		}
		return &http.Response{StatusCode: 200, Body: io.NopCloser(strings.NewReader(raw))}, nil
	})}}
	if x := a.countryChart("world"); len(x) != 1 || x[0].Title != "Worldwide" {
		t.Fatal(x)
	}
	if x := a.countryChart("jp"); len(x) != 1 || x[0].Title != "JP" {
		t.Fatal(x)
	}
	if len(a.genreTracks("missing", "all", "br")) != 0 {
		t.Fatal("unknown genre must not return national chart")
	}
	for id := range genreFeeds {
		if n := len(a.genreTracks(id, "all", "br")); n != 80 {
			t.Fatalf("%s: %d", id, n)
		}
	}
}
func TestExploreLive(t *testing.T) {
	if os.Getenv("LUME_LIVE_TEST") != "1" {
		t.Skip()
	}
	a := &App{httpClient: newHTTPClient(12 * time.Second)}
	for _, id := range []string{"funk_br", "rnb", "pagode", "forro"} {
		x := a.genreTracks(id, "all", "br")
		t.Logf("Explore %s %d", id, len(x))
		if len(x) <= 30 {
			t.Error(id)
		}
	}
	for _, cc := range []string{"br", "world", "jp", "pt"} {
		x := a.countryChart(cc)
		t.Logf("Chart %s %d", cc, len(x))
		if len(x) == 0 {
			t.Error(cc)
		}
	}
}

func TestInternationalTitles(t *testing.T) {
	ids := map[string]bool{}
	for _, title := range []string{"日本", "音楽", "موسيقى", "دنيا", "तुम", "तम", "별빛", "노래", "песня", "песни", "ที่", "ที"} {
		id := stableTrackID(title, "歌手")
		if ids[id] {
			t.Fatal("duplicate: " + title)
		}
		ids[id] = true
	}
	if stableTrackID("Forró", "Zé") != stableTrackID("Forro", "Ze") {
		t.Fatal("latin regression")
	}
}
