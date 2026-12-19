package main

import (
	"bytes"
	"encoding/json"
	"image/png"
	"net/http"
	"net/http/httptest"
	"net/url"
	"strings"
	"testing"
)

func TestCompactPairQR(t *testing.T) {
	key := strings.Repeat("a", 64)
	if pairURL(nil, 49821, "token", key) != "" || pairURL([]string{"192.168.1.30"}, 0, "token", key) != "" {
		t.Fatal("unreachable QR")
	}
	for _, ips := range [][]string{{"192.168.1.30"}, {"192.168.1.30", "10.1.1.2", "172.16.5.3"}} {
		qr := pairURL(ips, 49821, "ABCDEF123456", key)
		u, err := url.Parse(qr)
		if err != nil || u.Host != "pair" || u.Scheme != "lumelink" {
			t.Fatal("bad scheme")
		}
		q := u.Query()
		if q.Get("host") != ips[0] || q.Get("hosts") != strings.Join(ips[1:], ",") || q.Get("key") != key || q.Get("token") != "ABCDEF123456" || q.Get("port") != "49821" {
			t.Fatal("pair fields changed")
		}
		b, err := pairPNG(qr)
		if err != nil {
			t.Fatal(err)
		}
		im, err := png.Decode(bytes.NewReader(b))
		if err != nil {
			t.Fatal(err)
		}
		w := im.Bounds().Dx()
		if w%12 != 0 || w != im.Bounds().Dy() {
			t.Fatal("uneven QR grid")
		}
		for y := 0; y < w; y++ {
			for x := 0; x < w; x++ {
				if im.At(x, y) != im.At(x-x%12, y-y%12) {
					t.Fatal("split module")
				}
			}
		}
	}
}

func TestPairRetryAfterLostReply(t *testing.T) {
	a := &App{dataDir: t.TempDir(), state: defaultAccountState(), qrKey: strings.Repeat("b", 64), pairToken: "ABCDEF123456"}
	a.state.Playlists = []UserPlaylist{{ID: "keep", Name: "Antes"}}
	mux := a.linkMux()
	send := func(body string, secure bool, want int) {
		req := httptest.NewRequest(http.MethodPost, "/lume-link/pair?token="+a.pairToken, strings.NewReader(body))
		req.Header.Set("X-Lume-Token", a.pairToken)
		if secure {
			req.Header.Set("X-Lume-Secure", "1")
		}
		rec := httptest.NewRecorder()
		mux.ServeHTTP(rec, req)
		if rec.Code != want {
			t.Fatalf("status %d, expected %d", rec.Code, want)
		}
		if want == 200 {
			ack, err := linkOpen(a.qrKey, "reply:"+body[:16], rec.Body.String())
			var response struct {
				OK bool `json:"ok"`
			}
			if err != nil || json.Unmarshal(ack, &response) != nil || !response.OK {
				t.Fatal("missing protected acknowledgment")
			}
		}
	}
	raw := []byte(`{"version":2,"access":{"hasAccess":true,"deviceId":"test"},"userName":"teste"}`)
	send(string(raw), false, 426)
	first, err := linkSeal(a.qrKey, "pair", raw)
	if err != nil {
		t.Fatal(err)
	}
	send(first, true, 200)
	send(first, true, 403)
	retry, err := linkSeal(a.qrKey, "pair", raw)
	if err != nil {
		t.Fatal(err)
	}
	send(retry, true, 200)
	if !a.state.Paired || a.pairRevision != 2 || a.state.LinkVersion != 2 || len(a.state.Playlists) != 1 || a.state.Playlists[0].ID != "keep" {
		t.Fatal("pair or previous library lost")
	}
}
