package main

import (
	"fmt"
	"net/http"
	"net/http/httptest"
	"regexp"
	"strings"
	"testing"
)

func TestManualReleaseSources(t *testing.T) {
	v := "9.1.0"
	link := releasePrefix + "download/v" + v + "/" + installerName
	site := []byte(fmt.Sprintf(`{"windows":{"build":200,"versionName":"%s","url":"%s"}}`, v, link))
	repo := fmt.Sprintf(`{"tag_name":"v%s","draft":false,"prerelease":false,"assets":[{"name":"%s","browser_download_url":"%s"}]}`, v, installerName, link)
	one := decodeOffer(siteManifest, site)
	two := decodeOffer(latestStable, []byte(repo))
	if !one.Available || !two.Available || one.URL != link || two.URL != link || selectOffer([]desktopOffer{two, one}).Build != 200 {
		t.Fatal(one, two)
	}
	for _, s := range []string{strings.ReplaceAll(repo, "false", "true"), strings.ReplaceAll(repo, "github.com", "untrusted.example"), strings.ReplaceAll(repo, v, "1.0.0")} {
		if decodeOffer(latestStable, []byte(s)).Available {
			t.Fatal("offer should not be available")
		}
	}
	if decodeOffer("panel", []byte(`{"ok":true,"available":false}`)).Available {
		t.Fatal("panel disabled")
	}
}
func TestOldMediaRecovery(t *testing.T) {
	list := []Track{{Title: "Swim", Artist: "Wrong", VideoID: "badbadbad00"}, {Title: "Swim (live)", Artist: "Chase Atlantic", VideoID: "badbadbad01"}, {Title: "Swim", Artist: "Chase Atlantic", VideoID: "goodgood123"}}
	if matchingID(list, "Swim", "Chase Atlantic", "oldoldold01") != "goodgood123" || matchingID(list, "Swim", "Chase Atlantic", "goodgood123") != "" {
		t.Fatal("mismatched replacement")
	}
}
func TestNoStaleUI(t *testing.T) {
	a := &App{}
	m := http.NewServeMux()
	a.registerAppRoutes(m)
	for _, f := range []string{"/", "/app.js", "/styles.css", "/master.js", "/studio.html"} {
		w := httptest.NewRecorder()
		m.ServeHTTP(w, httptest.NewRequest("GET", f, nil))
		if w.Code != 200 || !strings.Contains(w.Header().Get("Cache-Control"), "no-store") {
			t.Fatal(f, w.Code)
		}
		if f == "/" && !strings.Contains(w.Body.String(), fmt.Sprintf("/app.js?build=%d", appBuild)) {
			t.Fatal("stale script")
		}
		if f == "/app.js" && (!strings.Contains(w.Body.String(), fmt.Sprintf("const APP_VERSION = '%s';", appVersion)) || !strings.Contains(w.Body.String(), fmt.Sprintf("const APP_BUILD = %d;", appBuild))) {
			t.Fatal("Windows settings version does not match the executable", appVersion, appBuild)
		}
		if f == "/" || f == "/master.js" {
			tags := regexp.MustCompile(`[?]build=([0-9]+)`).FindAllStringSubmatch(w.Body.String(), -1)
			if len(tags) == 0 {
				t.Fatal("missing asset revision", f)
			}
			for _, tag := range tags {
				if tag[1] != fmt.Sprint(appBuild) {
					t.Fatal("stale asset", f, tag[0])
				}
			}
		}
		if f == "/app.js" && (strings.Contains(w.Body.String(), "Pulando…") || strings.Contains(w.Body.String(), "Clique em tocar para começar")) {
			t.Fatal("old player loop")
		}
	}
}
