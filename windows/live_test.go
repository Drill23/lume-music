package main

import (
	"fmt"
	"io"
	"net/http"
	"net/http/httptest"
	"os"
	"testing"
	"time"
)

func TestOnlineSample(t *testing.T) {
	if os.Getenv("LUME_LIVE_TEST") != "1" {
		t.Skip()
	}
	t.Setenv("LOCALAPPDATA", t.TempDir())
	a := newApp()
	for _, q := range [][2]string{{"Swim", "Chase Atlantic"}, {"Into It", "Chase Atlantic"}, {"Friends", "Chase Atlantic"}, {"Andei Só", "Natiruts"}} {
		start := time.Now()
		vid := a.resolveVideoID(q[0], q[1])
		if vid == "" {
			t.Errorf("%s: sem ID", q[0])
			continue
		}
		rs, err := a.resolveStream(vid, false)
		if err != nil {
			t.Errorf("%s %s %v %s", q[0], vid, err, time.Since(start))
			continue
		}
		srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) { a.proxyResolvedStream(w, r, vid, rs) }))
		req, _ := http.NewRequest("GET", srv.URL, nil)
		req.Header.Set("Range", "bytes=0-")
		resp, err := a.httpClient.Do(req)
		if err != nil {
			t.Error(err)
		} else {
			n, err := io.CopyN(io.Discard, resp.Body, 1200000)
			resp.Body.Close()
			t.Log(q[0], vid, resp.StatusCode, rs.ClientID, rs.MimeType, n, err, time.Since(start))
			if n < 1200000 {
				t.Fail()
			}
		}
		srv.Close()
	}
}
func TestMediaProbe(t *testing.T) {
	a := &App{probeClient: http.DefaultClient}
	for _, test := range []struct {
		typ, body string
		ok        bool
	}{{"text/html", "<html>", false}, {"audio/mp4", "", false}, {"audio/mp4", "audio", true}, {"application/json", "{}", false}} {
		srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
			w.Header().Set("Content-Type", test.typ)
			fmt.Fprint(w, test.body)
		}))
		if a.probeStreamURL(srv.URL, "test", true) != test.ok {
			t.Error(test.typ, test.body)
		}
		srv.Close()
	}
}
