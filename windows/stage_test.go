package main

import (
	"encoding/json"
	"testing"
)

func TestStageAcrossAccounts(t *testing.T) {
	for _, mode := range []int{0, 1, 3, 13, 15, 16, 17, 18, 19, 20} {
		s := defaultAccountState()
		s.mergeLink(LumeLinkPayload{Stage: &PlayerStage{mode, 10}})
		s.mergeLink(LumeLinkPayload{Stage: &PlayerStage{2, 11}})
		s.mergeLink(LumeLinkPayload{Stage: &PlayerStage{13, 9}})
		s.mergeLink(LumeLinkPayload{})
		raw, _ := json.Marshal(s.linkSnapshot())
		var p LumeLinkPayload
		if json.Unmarshal(raw, &p) != nil || p.Stage == nil || *p.Stage != (PlayerStage{mode, 10}) {
			t.Fatal(mode)
		}
	}
}
