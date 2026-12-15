package main

import (
	"bytes"
	"fmt"
	"io"
	"net/http"
	"sync"
	"time"
)

// One transient in-memory entry per playback deck. Never writes to the offline library.
type bufferedSong struct {
	key, mime string
	data      []byte
	until     time.Time
}
type songBuffer struct {
	mu     sync.Mutex
	slots  [2]bufferedSong
	timers [2]*time.Timer
	next   int
}

func (b *songBuffer) put(song bufferedSong) {
	b.mu.Lock()
	defer b.mu.Unlock()
	i := b.next
	b.next = 1 - i
	if b.timers[i] != nil {
		b.timers[i].Stop()
	}
	b.slots[i] = song
	until := song.until
	b.timers[i] = time.AfterFunc(time.Until(until), func() {
		b.mu.Lock()
		defer b.mu.Unlock()
		if !b.slots[i].until.IsZero() && !b.slots[i].until.After(time.Now()) {
			b.slots[i] = bufferedSong{}
			b.timers[i] = nil
		}
	})
}
func (b *songBuffer) serve(w http.ResponseWriter, r *http.Request, key string) bool {
	b.mu.Lock()
	slots := b.slots
	b.mu.Unlock()
	for _, s := range slots {
		if key != "" && key == s.key && time.Now().Before(s.until) {
			w.Header().Set("Cache-Control", "no-store")
			w.Header().Set("Content-Type", s.mime)
			http.ServeContent(w, r, "song", time.Time{}, bytes.NewReader(s.data))
			return true
		}
	}
	return false
}
func wholeSong(resp *http.Response) bool {
	n := resp.ContentLength
	if n <= 0 || n > 24<<20 {
		return false
	}
	return resp.StatusCode == 200 || (resp.StatusCode == 206 && resp.Header.Get("Content-Range") == fmt.Sprintf("bytes 0-%d/%d", n-1, n))
}

// Separate reading from delivery to WebView2 so playback starts on the first chunk.
func (b *songBuffer) stream(w http.ResponseWriter, r *http.Request, resp *http.Response, key string) {
	b.streamWithCancel(w, r, resp, key, nil)
}

func (b *songBuffer) streamWithCancel(w http.ResponseWriter, r *http.Request, resp *http.Response, key string, cancelUpstream func()) {
	if !wholeSong(resp) || key == "" {
		_, _ = io.Copy(w, resp.Body)
		return
	}
	data := make([]byte, int(resp.ContentLength))
	mime := w.Header().Get("Content-Type")
	ready := make(chan int, 2+len(data)/(64<<10))
	done := make(chan struct{})
	readerDone := make(chan struct{})
	go func() {
		defer close(readerDone)
		defer close(ready)
		for pos := 0; pos < len(data); {
			end := pos + (64 << 10)
			if pos == 0 {
				end = 4096
			}
			if end > len(data) {
				end = len(data)
			}
			n, err := io.ReadFull(resp.Body, data[pos:end])
			pos += n
			if pos == len(data) && err == nil {
				b.put(bufferedSong{key, mime, data, time.Now().Add(30 * time.Minute)})
			}
			select {
			case ready <- pos:
			case <-done:
				return
			case <-r.Context().Done():
				return
			}
			if err != nil {
				return
			}
		}
	}()
	defer func() {
		close(done)
		if cancelUpstream != nil {
			cancelUpstream()
			<-readerDone
		}
	}()
	sent := 0
	for end := range ready {
		if _, err := w.Write(data[sent:end]); err != nil {
			return
		}
		if sent == 0 {
			if f, ok := w.(http.Flusher); ok {
				f.Flush()
			}
		}
		sent = end
	}
}
func songKey(r *http.Request) string {
	q := r.URL.Query()
	suffix := ""
	if q.Get("fmt") == "webm" {
		suffix = "|webm"
	}
	if vid := q.Get("videoId"); len(vid) == 11 {
		return "video:" + vid + suffix
	}
	if id := q.Get("id"); id != "" {
		return "track:" + id + "|" + q.Get("artist") + "|" + q.Get("title") + suffix
	}
	return ""
}
