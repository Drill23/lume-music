//go:build !windows

package main

import (
	"os/exec"
	"runtime"
)

func ensureSingleInstance() bool { return true }

func runNativeWindow(appURL, dataDir string) (bool, error) {
	return false, nil
}

func openFallbackBrowser(appURL, profileDir string) {
	if runtime.GOOS == "darwin" {
		_ = exec.Command("open", appURL).Start()
	}
}
