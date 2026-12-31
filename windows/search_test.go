package main

import (
	"context"
	"encoding/json"
	"fmt"
	"io"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"
)

type catalogMock func(*http.Request) (*http.Response, error)

func (fn catalogMock) RoundTrip(r *http.Request) (*http.Response, error) { return fn(r) }

func TestCatalogScopes(t *testing.T) {
	cases := []struct{ scope, host, path, body, want string }{
		{"albums", "api.deezer.com", "/search/album", `{"data":[{"id":42,"title":"Disco","artist":{"name":"Dupla"}},{"id":42,"title":"Duplicado"}]}`, `"artist":"Dupla"`},
		{"artists", "api.deezer.com", "/search/artist", `{"data":[{"id":1,"name":"Dupla"}]}`, `"title":"Dupla"`},
		{"playlists", "api.deezer.com", "/search/playlist", `{"data":[{"id":15,"title":"Lista","nb_tracks":3},{"id":12,"title":"Duplicado","nb_tracks":0}]}`, `"count":3`},
		{"lyrics", "lrclib.net", "/api/search", `[{"trackName":"Exemplo","artistName":"Dupla","syncedLyrics":"[00:01.20]abc\n[00:02.00]linha de teste"}]`, `"snippet":"linha de teste"`},
	}
	for _, c := range cases {
		t.Run(c.scope, func(t *testing.T) {
			a := &App{httpClient: &http.Client{Transport: catalogMock(func(r *http.Request) (*http.Response, error) {
				if r.URL.Host != c.host || r.URL.Path != c.path || r.URL.Query().Get("q") != "linha & teste" {
					t.Fatalf("URL %s", r.URL)
				}
				return &http.Response{StatusCode: 200, Body: io.NopCloser(strings.NewReader(c.body))}, nil
			})}}
			w := httptest.NewRecorder()
			a.catalogSearch(w, httptest.NewRequest("GET", "http://127.0.0.1:4321/api/catalog?q=linha+%26+teste&scope="+c.scope, nil))
			if w.Code != 200 || !strings.Contains(w.Body.String(), c.want) || strings.Contains(w.Body.String(), "Duplicado") {
				t.Fatal(w.Code, w.Body.String())
			}
		})
	}
}

func TestCatalogRejectsUnknownCollections(t *testing.T) {
	a := &App{}
	for _, query := range []string{"scope=artists&id=42", "scope=albums&id=-1", "scope=playlists&id=42%2Ftracks"} {
		w := httptest.NewRecorder()
		a.catalogTracks(w, httptest.NewRequest("GET", "http://127.0.0.1:4321/api/catalog/tracks?"+query, nil))
		if w.Code != 400 {
			t.Fatal(query, w.Code)
		}
	}
}
func TestSearchFiltersBrowser(t *testing.T) { runBrowserTest(t, "tests/search.cjs") }

func TestCatalogLocalGETOnly(t *testing.T) {
	a := &App{httpClient: &http.Client{Transport: catalogMock(func(r *http.Request) (*http.Response, error) {
		t.Fatalf("não deve consultar o provedor: %s", r.URL)
		return nil, nil
	})}}
	for _, path := range []string{"/api/catalog?scope=albums", "/api/catalog/tracks?scope=albums&id=42"} {
		for _, c := range []struct {
			host, method, q string
			want            int
		}{
			{"myapp.example:4321", "GET", "abc", 403},
			{"127.0.0.1.example.org:4321", "GET", "abc", 403},
			{"127.0.0.1:4321", "POST", "abc", 405},
			{"127.0.0.1:4321", "HEAD", "abc", 405},
			{"127.0.0.1:4321", "GET", strings.Repeat("á", 201), 400},
		} {
			req := httptest.NewRequest(c.method, "http://"+c.host+path+"&q="+c.q, nil)
			w := httptest.NewRecorder()
			if strings.Contains(path, "/tracks") {
				a.catalogTracks(w, req)
			} else {
				a.catalogSearch(w, req)
			}
			if w.Code != c.want {
				t.Fatalf("%s %s: %d, esperado %d", c.method, path, w.Code, c.want)
			}
		}
	}
}

func TestCatalogTracksPreview(t *testing.T) {
	for _, c := range []struct {
		name, kind string
		stop       int
		want       int
		code       int
	}{
		{"álbum", "album", 1, 100, 200},
		{"limite da prévia", "playlist", 10, catalogPreviewLimit, 200},
		{"demora na segunda página", "playlist", -1, 100, 200},
		{"falha na primeira página", "playlist", 0, 0, 502},
	} {
		t.Run(c.name, func(t *testing.T) {
			pages := 0
			a := &App{httpClient: &http.Client{Transport: catalogMock(func(r *http.Request) (*http.Response, error) {
				base := "/" + c.kind + "/42"
				if r.Method != "GET" || r.URL.Host != "api.deezer.com" || r.URL.Scheme != "https" {
					t.Fatal(r.URL)
				}
				body := `{"title":"Coleção"}`
				if r.URL.Path != base {
					if r.URL.Path != base+"/tracks" || r.URL.Query().Get("index") != fmt.Sprint(100*pages) || r.URL.Query().Get("limit") != "100" {
						t.Fatal(r.URL)
					}
					if pages == 0 && c.stop == 0 || pages == 1 && c.stop < 0 {
						return nil, context.DeadlineExceeded
					}
					var tracks []string
					for i := 0; i < 100; i++ {
						tracks = append(tracks, fmt.Sprintf(`{"title":"Faixa %d","artist":{"name":"Teste"}}`, pages*100+i))
					}
					pages++
					next := ""
					if pages != c.stop {
						next = "more"
					}
					body = fmt.Sprintf(`{"data":[%s],"next":"%s"}`, strings.Join(tracks, ","), next)
				}
				return &http.Response{StatusCode: 200, Body: io.NopCloser(strings.NewReader(body))}, nil
			})}}
			w := httptest.NewRecorder()
			a.catalogTracks(w, httptest.NewRequest("GET", "http://127.0.0.1:4321/api/catalog/tracks?scope="+c.kind+"s&id=42", nil))
			if w.Code != c.code || pages*100 != c.want {
				t.Fatal(w.Code, pages)
			}
			if w.Code != 200 {
				return
			}
			var result []Track
			if err := json.Unmarshal(w.Body.Bytes(), &result); err != nil || len(result) != c.want {
				t.Fatal(err, len(result))
			}
			if result[len(result)-1].Title != fmt.Sprint("Faixa ", c.want-1) {
				t.Fatal("ordem")
			}
			if c.kind == "album" && result[0].Album != "Coleção" {
				t.Fatal("álbum")
			}
		})
	}
}
