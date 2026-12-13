package main

import (
	"errors"
	"fmt"
	"os"
	"path/filepath"
)

// Only disposable renderer data under our two private profiles. Never traverse
// a link or a junction into another browser or touch Local Storage or IndexedDB.
func refreshRenderer(root string, build int) error {
	parent, err := filepath.EvalSymlinks(filepath.Dir(root))
	if err != nil {
		return err
	}
	root = filepath.Join(parent, filepath.Base(root))
	info, err := os.Lstat(root)
	if err != nil {
		return err
	}
	if !info.IsDir() || info.Mode()&os.ModeSymlink != 0 {
		return nil
	}
	stamp := filepath.Join(root, "renderer-build")
	want := fmt.Sprint(build)
	if b, e := os.ReadFile(stamp); e == nil && string(b) == want {
		return nil
	}
	for _, profile := range []string{"webview2/EBWebView", "webview2", "browser-profile"} {
		for _, cache := range []string{"Default/Cache", "Default/Code Cache", "Default/GPUCache", "ShaderCache", "GrShaderCache"} {
			target := filepath.Join(root, profile, cache)
			if err := clearRendererDir(root, target); err != nil {
				return err
			}
		}
	}
	tmp, err := os.CreateTemp(root, "renderer-build-")
	if err != nil {
		return err
	}
	defer os.Remove(tmp.Name())
	_, err = tmp.WriteString(want)
	if e := tmp.Close(); err != nil {
		return err
	} else if e != nil {
		return e
	}
	return os.Rename(tmp.Name(), stamp)
}

func clearRendererDir(root, target string) error {
	for p := target; p != root; p = filepath.Dir(p) {
		entry, err := os.Lstat(p)
		if errors.Is(err, os.ErrNotExist) {
			return nil
		}
		if err != nil {
			return err
		}
		if !entry.IsDir() || entry.Mode()&os.ModeSymlink != 0 || filepath.Dir(p) == p {
			return nil
		}
	}
	actual, err := filepath.EvalSymlinks(target)
	if err != nil {
		return err
	}
	if actual != target {
		return nil
	}
	return os.RemoveAll(target)
}
