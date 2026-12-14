package main

import (
	"context"
	"encoding/json"
	"io"
	"net/http"
	"net/http/httptest"
	"net/url"
	"os"
	"testing"
	"time"
)

func TestStopSlowSource(t *testing.T) {
	a := &App{clients: []StreamClient{{ID: "slow"}}, httpClient: &http.Client{Transport: chartTransport(func(r *http.Request) (*http.Response, error) {
		<-r.Context().Done()
		return nil, r.Context().Err()
	})}}
	ctx, cancel := context.WithTimeout(context.Background(), 100*time.Millisecond)
	defer cancel()
	now := time.Now()
	if _, err := a.resolveFormatContext(ctx, "01234567890", false, false); err == nil || time.Since(now) > time.Second {
		t.Fatal(err)
	}
}
func TestFirstBlockDoesNotWaitFor64KB(t *testing.T) {
	incoming, out := io.Pipe()
	release := make(chan struct{})
	defer close(release)
	server := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		var b songBuffer
		b.stream(w, r, &http.Response{StatusCode: 200, ContentLength: 65536, Body: incoming}, "sample")
	}))
	defer server.Close()
	go func() {
		defer out.Close()
		out.Write(make([]byte, 4096))
		select {
		case <-release:
		case <-time.After(3 * time.Second):
		}
	}()
	c := &http.Client{Timeout: time.Second}
	res, err := c.Get(server.URL)
	if err != nil {
		t.Fatal(err)
	}
	defer res.Body.Close()
	if _, err = io.ReadFull(res.Body, make([]byte, 4096)); err != nil {
		t.Fatal(err)
	}
	out.Close()
}
func TestLiveRadarAndResume(t *testing.T) {
	if os.Getenv("LUME_LIVE_TEST") != "1" {
		t.Skip()
	}
	t.Setenv("LOCALAPPDATA", t.TempDir())
	a := newApp()
	m := http.NewServeMux()
	a.registerAppRoutes(m)
	skip := ""
	prior := map[string]bool{}
	for _, seed := range []string{"0", "1", "2"} {
		now := time.Now()
		w := httptest.NewRecorder()
		m.ServeHTTP(w, httptest.NewRequest("GET", "/api/dna?country=br&lang=pt&filter=all&seed="+seed+skip, nil))
		var items []struct{ Track Track }
		if json.Unmarshal(w.Body.Bytes(), &items) != nil || len(items) == 0 {
			t.Fatal(seed, w.Code, len(items))
		}
		skip = ""
		next := map[string]bool{}
		for _, it := range items {
			if prior[it.Track.ID] {
				t.Fatal("repeat", it.Track.ID)
			}
			next[it.Track.ID] = true
			skip += "&skip=" + url.QueryEscape(it.Track.ID)
		}
		prior = next
		t.Log("Radar", seed, len(items), time.Since(now))
	}
	now := time.Now()
	hits := a.searchYTMusic("Tiro Certo (Ao Vivo) Zé Felipe", 5)
	if len(hits) == 0 {
		t.Fatal("no song")
	}
	t.Log(hits[0].Title, hits[0].Artist, hits[0].VideoID)
	stream := "/api/stream?title=" + url.QueryEscape("Tiro Certo (Ao Vivo)") + "&artist=" + url.QueryEscape("Zé Felipe")
	for _, rng := range []string{"bytes=0-", "bytes=224000-", "bytes=1100000-"} {
		w := httptest.NewRecorder()
		req := httptest.NewRequest("GET", stream, nil)
		req.Header.Set("Range", rng)
		m.ServeHTTP(w, req)
		t.Log(rng, w.Code, w.Body.Len(), w.Header().Get("Content-Type"), time.Since(now))
		if w.Code != 206 || w.Body.Len() < 100000 {
			t.Fatal("media range")
		}
		now = time.Now()
	}
}

func TestLiveGenreRadar(t *testing.T) {
	if os.Getenv("LUME_LIVE_TEST") != "1" {
		t.Skip()
	}
	t.Setenv("LOCALAPPDATA", t.TempDir())
	a := newApp()
	m := http.NewServeMux()
	a.registerAppRoutes(m)
	for _, filter := range []string{"funk_br", "sertanejo_univ"} {
		args := url.Values{"filter": {filter}, "country": {"br"}, "lang": {"pt"}}
		seen := map[string]bool{}
		for _, seed := range []string{"0", "1", "2"} {
			now := time.Now()
			args.Set("seed", seed)
			w := httptest.NewRecorder()
			m.ServeHTTP(w, httptest.NewRequest("GET", "/api/dna?"+args.Encode(), nil))
			var items []struct{ Track Track }
			if err := json.Unmarshal(w.Body.Bytes(), &items); err != nil {
				t.Fatal(err)
			}
			artists := map[string]bool{}
			for _, item := range items {
				tr := item.Track
				if seen[tr.ID] || !(matchesGenre(tr, filter) || (filter == "funk_br" && musicGenre(tr) == "" && tr.SourceService == "Top BR")) {
					t.Fatal("song", tr.Title, tr.Artist)
				}
				seen[tr.ID] = true
				args.Add("skip", tr.ID)
				artists[mainArtist(tr.Artist)] = true
			}
			t.Log(filter, seed, len(items), len(artists), time.Since(now))
			if len(items) < 12 {
				t.Fail()
			}
		}
	}
}
