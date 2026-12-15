package main

import (
	"bytes"
	"io"
	"net/http"
	"net/http/httptest"
	"testing"
)

func TestMusicStyle(t *testing.T) {
	seed := Track{Artist: "Jorge & Mateus", Title: "Acústico"}
	if musicGenre(seed) != "sertanejo_univ" {
		t.Fatal(musicGenre(seed))
	}
	pool := []Track{{Artist: "Tião Carreiro & Pardinho"}, {Artist: "Nattan"}, {Artist: "Mari Fernandez"}, {Artist: "Thiaguinho"}, {Artist: "MC Kevin"}, {Artist: "Aline Barros"}, {Artist: "Ana Castela", Title: "Festa"}, {Artist: "João Gomes"}, {Artist: "Jorge e Mateus feat. Thiaguinho"}, {Artist: "Zé Felipe", Title: "Funk"}, {Artist: "Desconhecido"}, {Artist: "Marcos e Belutti", Title: "Voz e Violão"}}
	if got := continuation(seed, pool); len(got) != 1 || got[0].Artist != "Marcos e Belutti" {
		t.Fatal(got)
	}
	if musicGenre(pool[0]) != "sertanejo_modao" {
		t.Fatal("raiz")
	}
}

func TestQueueCoherenceFirewallAndSubstyles(t *testing.T) {
	autoSeed := Track{Artist: "dj vitinho br", Title: "Automotivo Sentabilidade Das Taradas"}
	if musicSubstyle(autoSeed) != "funk_automotivo" {
		t.Fatalf("expected funk_automotivo, got %q", musicSubstyle(autoSeed))
	}
	autoPool := []Track{
		{Artist: "Anitta", Title: "Eu vou ficar"},
		{Artist: "LUDMILLA", Title: "Favela chegou"},
		{Artist: "PEDRO SAMPAIO", Title: "SEQUÊNCIA FEITICEIRA"},
		{Artist: "MC Loma", Title: "Passinho do Japonês"},
		{Artist: "MC Hariel", Title: "Maçã Verde"},
		{Artist: "Jorge & Mateus", Title: "Pode Chorar"},
		{Artist: "DJ Kennedy OBraboo", Title: "Paredão do Alemão"},
		{Artist: "DJ Matheus da Sul", Title: "Tiger Sport"},
		{Artist: "Dj vinni zs", Title: "Automotivo Relíquias Da Putaria"},
	}
	gotAuto := followCoherent(autoSeed, autoPool)
	if len(gotAuto) != 3 {
		t.Fatalf("expected 3 automotivo tracks, got %+v", gotAuto)
	}

	taylor := Track{Artist: "Taylor Swift", Title: "Long Live"}
	popPool := []Track{
		{Artist: "Jorge & Mateus", Title: "Pode Chorar"},
		{Artist: "DJ Glenner", Title: "Tô Pra Toda Inveja"},
		{Artist: "David Guetta", Title: "Titanium"},
		{Artist: "MC IG", Title: "Contagem Regressiva"},
		{Artist: "FLOW", Title: "Naruto Shippuden Opening 6"},
		{Artist: "Avril Lavigne", Title: "Complicated"},
		{Artist: "Katy Perry", Title: "Wide Awake"},
	}
	gotPop := followCoherent(taylor, popPool)
	if len(gotPop) != 2 {
		t.Fatalf("expected 2 pop tracks, got %+v", gotPop)
	}
}
func TestPlayAfterSignalLoss(t *testing.T) {
	data := bytes.Repeat([]byte("audio"), 300000)
	var b songBuffer
	req := httptest.NewRequest("GET", "/api/stream?id=song", nil)
	rec := httptest.NewRecorder()
	resp := &http.Response{StatusCode: 200, ContentLength: int64(len(data)), Body: io.NopCloser(bytes.NewReader(data))}
	b.stream(rec, req, resp, songKey(req))
	resp.Body.Close()
	if !bytes.Equal(rec.Body.Bytes(), data) {
		t.Fatal("stream differs")
	}
	req.Header.Set("Range", "bytes=1100000-")
	rec = httptest.NewRecorder()
	if !b.serve(rec, req, songKey(req)) || rec.Code != 206 || !bytes.Equal(rec.Body.Bytes(), data[1100000:]) {
		t.Fatal("offline tail")
	}
	resp.Body = io.NopCloser(bytes.NewReader(data[:50]))
	b.stream(httptest.NewRecorder(), req, resp, "truncated")
	if b.serve(rec, req, "truncated") {
		t.Fatal("incomplete payload cached")
	}
	resp.StatusCode = 206
	resp.Header = http.Header{"Content-Range": {"bytes 0-1499999/2000000"}}
	if wholeSong(resp) {
		t.Fatal("partial range cached")
	}
}

func TestPanelRelease(t *testing.T) {
	link := releasePrefix + "download/v7.2.0/" + installerName
	if officialInstaller("7.2.0", releasePrefix+"latest/download/"+installerName) != link || officialInstaller("7.2.0", link) != link {
		t.Fatal("official link")
	}
	for _, bad := range []string{link + ".bad", link + "?x=1", "https://example.org/" + installerName} {
		if officialInstaller("7.2.0", bad) != "" {
			t.Fatal(bad)
		}
	}
	if officialInstaller("7.3.0", link) != "" {
		t.Fatal("wrong version")
	}
	if updateDigest(bytes.NewBufferString("abc")) != "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad" {
		t.Fatal("sha256")
	}
}
