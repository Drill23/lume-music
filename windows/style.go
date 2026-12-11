package main

import (
	_ "embed"
	"encoding/json"
	"sort"
	"strings"
)

//go:embed style/genres.json
var genreData []byte
var vocabulary map[string]map[string][]string

func init() {
	if err := json.Unmarshal(genreData, &vocabulary); err != nil {
		panic(err)
	}
}
func styleKey(s string) string {
	s = stripAccents(strings.ReplaceAll(s, "&", " e "))
	return strings.TrimSpace(reSpaces.ReplaceAllString(reNonAln.ReplaceAllString(s, " "), " "))
}
func signals(group, raw string) map[string]bool {
	text := " " + styleKey(raw) + " "
	found := map[string]bool{}
	for id, words := range vocabulary[group] {
		for _, word := range words {
			if strings.Contains(text, " "+word+" ") {
				found[id] = true
				break
			}
		}
	}
	return found
}
func musicGenre(t Track) string {
	tags := signals("markers", t.Title+" "+t.Album)
	if tags["kpop"] {
		delete(tags, "pop")
	}
	if tags["sertanejo_modao"] {
		delete(tags, "sertanejo_univ")
	}
	for k := range signals("artists", t.Artist) {
		tags[k] = true
	}
	if len(tags) > 1 {
		return "conflict"
	}
	for k := range tags {
		return k
	}
	return ""
}
func matchesGenre(t Track, target string) bool {
	g := musicGenre(t)
	switch target {
	case "electronic":
		target = "eletronica"
	case "latin":
		target = "latina"
	case "sertanejo":
		return strings.HasPrefix(g, "sertanejo_")
	}
	return g != "" && g != "conflict" && g == target
}
func energy(t Track) int {
	keys := signals("energy", t.Title+" "+t.Album)
	if keys["soft"] {
		return -1
	}
	if keys["up"] {
		return 1
	}
	return 0
}
func distance(a, b int) int {
	if a > b {
		return a - b
	}
	return b - a
}
func continuation(seed Track, pool []Track) []Track {
	style, mood, artist := musicGenre(seed), energy(seed), styleKey(mainArtist(seed.Artist))
	out := []Track{}
	for _, t := range pool {
		if style == "conflict" || musicGenre(t) != style || energy(t)*mood < 0 {
			continue
		}
		if style == "" && (artist == "" || styleKey(mainArtist(t.Artist)) != artist) {
			continue
		}
		out = append(out, t)
	}
	sort.SliceStable(out, func(i, j int) bool { return distance(energy(out[i]), mood) < distance(energy(out[j]), mood) })
	return out
}
