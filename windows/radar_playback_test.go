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

type failingWriter struct {
	header http.Header
	writes int
}

func (f *failingWriter) Header() http.Header         { return f.header }
func (f *failingWriter) WriteHeader(int)             {}
func (f *failingWriter) Write(p []byte) (int, error) {
	f.writes++
	if f.writes > 1 {
		return 0, io.ErrClosedPipe
	}
	return len(p), nil
}

func TestSongBufferEarlyDisconnectNoRace(t *testing.T) {
	upstream := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		w.Header().Set("Content-Type", "audio/mp4")
		w.Header().Set("Content-Length", "524288")
		w.WriteHeader(200)
		_, _ = w.Write(make([]byte, 4096))
		if fl, ok := w.(http.Flusher); ok {
			fl.Flush()
		}
		for i := 0; i < 64; i++ {
			select {
			case <-r.Context().Done():
				return
			case <-time.After(10 * time.Millisecond):
				if _, err := w.Write(make([]byte, 8192)); err != nil {
					return
				}
			}
		}
	}))
	defer upstream.Close()

	reqCtx, cancelReq := context.WithCancel(context.Background())
	defer cancelReq()
	upReq, err := http.NewRequestWithContext(reqCtx, "GET", upstream.URL, nil)
	if err != nil {
		t.Fatal(err)
	}
	resp, err := http.DefaultClient.Do(upReq)
	if err != nil {
		t.Fatal(err)
	}
	defer resp.Body.Close()

	var b songBuffer
	fw := &failingWriter{header: http.Header{"Content-Type": {"audio/mp4"}}}
	clientReq := httptest.NewRequest("GET", "/api/stream?id=early", nil)
	b.streamWithCancel(fw, clientReq, resp, "early", cancelReq)
	// Repeated put stops previous timers cleanly without leaking.
	for i := 0; i < 10; i++ {
		b.put(bufferedSong{key: "k", mime: "audio/mp4", data: []byte{1, 2, 3}, until: time.Now().Add(time.Hour)})
	}
}

func TestGenreClassificationNoFalseConflict(t *testing.T) {
	cases := []struct {
		track Track
		want  string
	}{
		{Track{Title: "Tiro Certo (Remix)", Artist: "Zé Felipe"}, "sertanejo_univ"},
		{Track{Title: "Baile (Remix)", Artist: "MC Hariel"}, "funk_br"},
		{Track{Title: "Trap BR", Artist: "Matuê", Album: "Trap"}, "funk_br"},
		{Track{Title: "Novo Balanço", Artist: "Veigh"}, "funk_br"},
		{Track{Title: "Negro Drama", Artist: "Racionais MC's"}, "hiphop"},
		{Track{Title: "Pode Chorar", Artist: "Jorge & Mateus"}, "sertanejo_univ"},
	}
	for _, tc := range cases {
		if got := musicGenre(tc.track); got != tc.want {
			t.Fatalf("%s - %s: got %q want %q", tc.track.Artist, tc.track.Title, got, tc.want)
		}
	}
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
	mandatory := []struct{ title, artist string }{
		{"Tiro Certo (Ao Vivo)", "Zé Felipe"},
		{"Pode Chorar", "Jorge & Mateus"},
		{"Expondo Meu Sentimento", ""},
	}
	for _, song := range mandatory {
		now := time.Now()
		q := song.title
		if song.artist != "" {
			q += " " + song.artist
		}
		hits := a.searchYTMusic(q, 5)
		if len(hits) == 0 {
			t.Fatal("no song", q)
		}
		t.Log(song.title, "->", hits[0].Title, hits[0].Artist, hits[0].VideoID)
		stream := "/api/stream?title=" + url.QueryEscape(song.title) + "&artist=" + url.QueryEscape(song.artist)
		if song.artist == "" {
			stream = "/api/stream?videoId=" + url.QueryEscape(hits[0].VideoID) + "&title=" + url.QueryEscape(hits[0].Title) + "&artist=" + url.QueryEscape(hits[0].Artist)
		}
		for _, rng := range []string{"bytes=0-", "bytes=224000-", "bytes=1100000-"} {
			w := httptest.NewRecorder()
			req := httptest.NewRequest("GET", stream, nil)
			req.Header.Set("Range", rng)
			m.ServeHTTP(w, req)
			t.Log(song.title, rng, w.Code, w.Body.Len(), w.Header().Get("Content-Type"), time.Since(now))
			if w.Code != 206 || w.Body.Len() < 65536 {
				t.Fatal("media range", song.title, rng, w.Code, w.Body.Len())
			}
			now = time.Now()
		}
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
