package main

import (
	_ "embed"
	"encoding/json"
	"strings"
)

//go:embed style/radios-rn.json
var potiguarJSON []byte

func withPotiguar(remote []map[string]any, country, tag string) []map[string]any {
	if country != "BR" || (tag != "" && tag != "br-rn") {
		return remote
	}
	var list []struct {
		ID, Name, StreamURL, Favicon, State, Tags, Codec string
		Bitrate                                          int
	}
	if json.Unmarshal(potiguarJSON, &list) != nil {
		return remote
	}
	if tag == "br-rn" {
		remote = nil
	}
	seen := map[string]bool{}
	for _, s := range remote {
		if u, ok := s["url_resolved"].(string); ok {
			seen[strings.ToLower(u)] = true
		}
	}
	for _, s := range list {
		if seen[strings.ToLower(s.StreamURL)] {
			continue
		}
		remote = append(remote, map[string]any{"stationuuid": s.ID, "name": s.Name, "url_resolved": s.StreamURL, "favicon": s.Favicon, "state": s.State, "countrycode": "BR", "tags": s.Tags, "codec": s.Codec, "bitrate": s.Bitrate})
	}
	return remote
}
