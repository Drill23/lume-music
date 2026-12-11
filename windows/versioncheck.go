package main

import (
	"context"
	"encoding/json"
	"fmt"
	"io"
	"net/http"
	"net/url"
	"time"
)

const siteManifest = "https://lume-music-enq.pages.dev/version.json"
const latestStable = "https://api.github.com/repos/Drill23/lume-music/releases/latest"

type desktopOffer struct {
	OK          bool
	Available   bool
	Build       int
	VersionName string
	URL         string
	Notes       string
	Mandatory   bool
}

func decodeOffer(source string, data []byte) desktopOffer {
	var item desktopOffer
	switch source {
	case siteManifest:
		var manifest struct{ Windows desktopOffer }
		if json.Unmarshal(data, &manifest) != nil {
			return item
		}
		item = manifest.Windows
		item.OK = item.Build > 0
		item.Available = true
		item.Mandatory = false
	case latestStable:
		var release struct {
			Tag               string `json:"tag_name"`
			Draft, Prerelease *bool
			Assets            []struct {
				Name string
				Link string `json:"browser_download_url"`
			}
		}
		if json.Unmarshal(data, &release) != nil || release.Draft == nil || release.Prerelease == nil || *release.Draft || *release.Prerelease || len(release.Tag) < 2 || release.Tag[0] != 'v' {
			return item
		}
		for _, asset := range release.Assets {
			if asset.Name == installerName {
				item = desktopOffer{OK: true, Available: true, VersionName: release.Tag[1:], URL: asset.Link}
				break
			}
		}
	default:
		if json.Unmarshal(data, &item) != nil || !item.OK {
			return desktopOffer{}
		}
	}
	if !item.Available {
		return item
	}
	item.URL = officialInstaller(item.VersionName, item.URL)
	if item.URL == "" {
		return desktopOffer{}
	}
	cmp := compareSemver(item.VersionName, appVersion)
	item.Available = cmp >= 0 && (item.Build > appBuild || source == latestStable && cmp > 0)
	return item
}

func selectOffer(offers []desktopOffer) desktopOffer {
	var best desktopOffer
	valid, required := false, false
	for _, item := range offers {
		if !item.OK {
			continue
		}
		valid = true
		if !item.Available {
			continue
		}
		required = required || item.Mandatory
		cmp := compareSemver(item.VersionName, best.VersionName)
		if !best.Available || cmp > 0 || cmp == 0 && item.Build > best.Build {
			best = item
		}
	}
	best.OK = valid
	best.Mandatory = required
	return best
}

// Background polling always uses the panel. Explicit user requests also check stable public releases.
func (a *App) checkUpdates(w http.ResponseWriter, r *http.Request) {
	if r.Method != http.MethodGet {
		http.Error(w, "GET required", 405)
		return
	}
	sources := []string{fmt.Sprintf("%s/api/app/update?platform=windows&build=%d&app=%s", panelAPIBase, appBuild, url.QueryEscape(appVersion))}
	if r.URL.Query().Get("manual") == "1" {
		sources = append(sources, siteManifest, latestStable)
	}
	offers := make([]desktopOffer, len(sources))
	done := make(chan int, len(sources))
	ctx, cancel := context.WithTimeout(r.Context(), 8*time.Second)
	defer cancel()
	for i, src := range sources {
		go func(idx int, source string) {
			defer func() { done <- idx }()
			req, err := http.NewRequestWithContext(ctx, "GET", source, nil)
			if err != nil {
				return
			}
			req.Header.Set("User-Agent", "LumeMusic/"+appVersion+" (Windows)")
			req.Header.Set("Cache-Control", "no-cache")
			resp, err := newHTTPClient(8 * time.Second).Do(req)
			if err != nil {
				return
			}
			defer resp.Body.Close()
			if resp.StatusCode != 200 {
				return
			}
			raw, err := io.ReadAll(io.LimitReader(resp.Body, 512<<10))
			if err == nil {
				offers[idx] = decodeOffer(source, raw)
			}
		}(i, src)
	}
	for range sources {
		<-done
	}
	item := selectOffer(offers)
	if item.Available {
		a.updates.offer(item.URL)
	} else {
		item.URL = ""
	}
	writeJSON(w, map[string]any{"ok": item.OK, "offline": !item.OK, "available": item.Available, "currentVersion": appVersion, "currentBuild": appBuild,
		"build": item.Build, "versionName": item.VersionName, "url": item.URL, "notes": item.Notes, "mandatory": item.Mandatory})
}
