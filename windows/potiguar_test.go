package main

import (
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"
)

func TestPotiguar(t *testing.T) {
	mux := http.NewServeMux()
	(&App{}).registerAppRoutes(mux)
	w := httptest.NewRecorder()
	mux.ServeHTTP(w, httptest.NewRequest("GET", "/api/radios?country=BR&tag=br-rn", nil))
	var stations []map[string]any
	if json.Unmarshal(w.Body.Bytes(), &stations) != nil || len(stations) != 11 {
		t.Fatal(w.Body.String())
	}
	seen := map[string]bool{}
	for _, s := range stations {
		id := s["stationuuid"].(string)
		if seen[id] || !strings.HasPrefix(id, "curated_rn_") || s["url_resolved"] == "" {
			t.Fatal(id)
		}
		seen[id] = true
	}
	old := []map[string]any{{"name": "original", "url_resolved": "https://example.org/a"}, stations[0]}
	if len(withPotiguar(old, "BR", "")) != 12 || len(withPotiguar(old, "BR", "pop")) != 2 || len(withPotiguar(old, "PT", "")) != 2 {
		t.Fatal("merge")
	}
}
