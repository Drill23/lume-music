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
	artists := signals("artists", t.Artist)
	if artists["hiphop"] && artists["funk_br"] {
		artText := " " + styleKey(t.Artist) + " "
		nonMcFunk := false
		for _, w := range vocabulary["artists"]["funk_br"] {
			if w != "mc" && strings.Contains(artText, " "+w+" ") {
				nonMcFunk = true
				break
			}
		}
		if !nonMcFunk {
			delete(artists, "funk_br")
		}
	}
	tags := signals("markers", t.Title+" "+t.Album)
	if tags["kpop"] {
		delete(tags, "pop")
	}
	if tags["sertanejo_modao"] {
		delete(tags, "sertanejo_univ")
	}
	if artists["funk_br"] && !artists["hiphop"] {
		delete(tags, "hiphop")
	}
	for k := range artists {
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
var automotivoMarkers = []string{
	"automotivo", "mandelao", "mandela", "mtg", "montagem", "bruxaria", "paredao",
	"ritmada", "mega funk", "mega montagem", "pancadao", "putaria", "vuk", "fluxo",
}

func musicSubstyle(t Track) string {
	meta := " " + styleKey(t.Title+" "+t.Album) + " "
	full := t.Artist + " " + t.Title + " " + t.Album
	hits := signals("substyles", full)
	if hits["funk_automotivo"] {
		for _, m := range automotivoMarkers {
			if strings.Contains(meta, " "+m+" ") {
				return "funk_automotivo"
			}
		}
	}
	if len(hits) == 1 {
		for k := range hits {
			return k
		}
	}
	if hits["funk_automotivo"] && !hits["funk_pop"] {
		return "funk_automotivo"
	}
	if hits["funk_pop"] && !hits["funk_automotivo"] {
		return "funk_pop"
	}
	art := " " + styleKey(t.Artist) + " "
	if musicGenre(t) == "funk_br" && strings.Contains(art, " dj ") && !hits["funk_pop"] {
		return "funk_automotivo"
	}
	return ""
}

func continuation(seed Track, pool []Track) []Track {
	style, seedSub, mood, artist := musicGenre(seed), musicSubstyle(seed), energy(seed), styleKey(mainArtist(seed.Artist))
	out := []Track{}
	for _, t := range pool {
		otherSub := musicSubstyle(t)
		if style == "conflict" || musicGenre(t) != style || energy(t)*mood < 0 {
			continue
		}
		if seedSub != "" && otherSub != "" && otherSub != seedSub {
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

func followCoherent(seed Track, pool []Track) []Track {
	style := musicGenre(seed)
	if style == "conflict" {
		style = ""
	}
	seedSub, mood := musicSubstyle(seed), energy(seed)
	type entry struct {
		track Track
		rank  int
		diff  int
		order int
	}
	list := make([]entry, 0, len(pool))
	for i, t := range pool {
		other := musicGenre(t)
		if other == "conflict" {
			continue
		}
		if style != "" && other != "" && other != style {
			continue
		}
		otherSub := musicSubstyle(t)
		if seedSub != "" && otherSub != "" && otherSub != seedSub {
			continue
		}
		level := energy(t)
		if mood*level < 0 {
			continue
		}
		rank := 2
		if seedSub != "" && otherSub == seedSub {
			rank = 0
		} else if style != "" && other == style {
			rank = 1
		}
		list = append(list, entry{track: t, rank: rank, diff: distance(level, mood), order: i})
	}
	sort.SliceStable(list, func(i, j int) bool {
		if list[i].rank != list[j].rank {
			return list[i].rank < list[j].rank
		}
		if list[i].diff != list[j].diff {
			return list[i].diff < list[j].diff
		}
		return list[i].order < list[j].order
	})
	out := make([]Track, len(list))
	for i, e := range list {
		out[i] = e.track
	}
	return out
}
