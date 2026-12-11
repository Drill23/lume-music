package main

import (
	"crypto/sha256"
	"fmt"
	"io"
	"net/http"
	"os"
	"path/filepath"
	"regexp"
	"strings"
	"sync"
	"time"
)

const releasePrefix = "https://github.com/Drill23/lume-music/releases/"
const installerName = "Lume-Music-Windows-Instalador.exe"

var stableVersion = regexp.MustCompile("^[0-9]+[.][0-9]+[.][0-9]+$")

// Pin a "latest" link to the version actually released by the panel.
func officialInstaller(version, link string) string {
	if !stableVersion.MatchString(version) {
		return ""
	}
	pinned := releasePrefix + "download/v" + version + "/" + installerName
	if link == pinned || link == releasePrefix+"latest/download/"+installerName {
		return pinned
	}
	return ""
}

type updateStage struct {
	mu               sync.Mutex
	link, file, hash string
}

func (u *updateStage) offer(link string) {
	u.mu.Lock()
	defer u.mu.Unlock()
	if link != u.link {
		if u.file != "" {
			_ = os.Remove(u.file)
			_ = os.Remove(filepath.Dir(u.file))
		}
		u.link, u.file, u.hash = link, "", ""
	}
}
func updateDigest(source io.Reader) string {
	hash := sha256.New()
	if _, err := io.Copy(hash, source); err != nil {
		return ""
	}
	return fmt.Sprintf("%x", hash.Sum(nil))
}
func verifiedFile(path, expected string) bool {
	f, err := os.Open(path)
	if err != nil {
		return false
	}
	defer f.Close()
	return len(expected) == 64 && updateDigest(f) == expected
}
func (u *updateStage) prepare(link string) (string, error) {
	u.mu.Lock()
	defer u.mu.Unlock()
	if link == "" || link != u.link {
		return "", fmt.Errorf("versão indisponível")
	}
	if u.file != "" && verifiedFile(u.file, u.hash) {
		return u.file, nil
	}
	resp, err := newHTTPClient(15 * time.Second).Get(strings.TrimSuffix(link, installerName) + "SHA256.txt")
	if err != nil {
		return "", err
	}
	defer resp.Body.Close()
	if resp.StatusCode != http.StatusOK {
		return "", fmt.Errorf("lista de verificação indisponível")
	}
	raw, err := io.ReadAll(io.LimitReader(resp.Body, 32<<10))
	if err != nil {
		return "", err
	}
	expected := ""
	for _, line := range strings.Split(string(raw), "\n") {
		fields := strings.Fields(line)
		if len(fields) == 2 && strings.TrimPrefix(fields[1], "*") == installerName {
			expected = fields[0]
		}
	}
	if len(expected) != 64 {
		return "", fmt.Errorf("arquivo sem hash")
	}
	dir, err := os.MkdirTemp("", "LumeUpdate-")
	if err != nil {
		return "", err
	}
	dest := filepath.Join(dir, installerName)
	if runFetchDep(link, dest) != nil || !verifiedFile(dest, expected) {
		_ = os.Remove(dest)
		_ = os.Remove(dest + ".part")
		_ = os.Remove(dir)
		return "", fmt.Errorf("instalador incompleto ou inválido")
	}
	u.file, u.hash = dest, expected
	return dest, nil
}
