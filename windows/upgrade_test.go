package main

import (
	"os"
	"path/filepath"
	"testing"
)

func TestRendererUpgrade(t *testing.T) {
	root := t.TempDir()
	write := func(n string) {
		p := filepath.Join(root, n)
		if err := os.MkdirAll(filepath.Dir(p), 0700); err != nil {
			t.Fatal(err)
		}
		if err := os.WriteFile(p, []byte("preservar"), 0600); err != nil {
			t.Fatal(err)
		}
	}
	caches := []string{"webview2/EBWebView/Default/Cache/Cache_Data/old", "webview2/Default/Code Cache/js/old", "browser-profile/Default/GPUCache/old"}
	keep := []string{"account.json", "downloads/song.mp3", "browser-profile/Default/Local Storage/leveldb/prefs", "webview2/EBWebView/Default/IndexedDB/meta", "webview2/EBWebView/Default/Cookies", "covers/photo.jpg"}
	for _, n := range append(keep, caches...) {
		write(n)
	}
	for _, build := range []int{59, 60} {
		if err := refreshRenderer(root, build); err != nil {
			t.Fatal(err)
		}
		for _, n := range caches {
			if _, err := os.Stat(filepath.Join(root, n)); !os.IsNotExist(err) {
				t.Fatal(n)
			}
			write(n)
		}
		if err := refreshRenderer(root, build); err != nil {
			t.Fatal(err)
		}
		for _, n := range append(keep, caches...) {
			if b, err := os.ReadFile(filepath.Join(root, n)); err != nil || string(b) != "preservar" {
				t.Fatal(n)
			}
		}
	}
}
func TestRendererSkipsLinkedProfiles(t *testing.T) {
	root, external := t.TempDir(), t.TempDir()
	dir := filepath.Join(external, "Default", "Cache")
	if err := os.MkdirAll(dir, 0700); err != nil {
		t.Fatal(err)
	}
	if os.Symlink(external, filepath.Join(root, "browser-profile")) != nil {
		t.Skip("links unavailable")
	}
	if err := refreshRenderer(root, 60); err != nil {
		t.Fatal(err)
	}
	if _, err := os.Stat(dir); err != nil {
		t.Fatal(err)
	}
}
