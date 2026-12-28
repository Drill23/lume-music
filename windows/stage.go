package main

import (
	"bytes"
	"crypto/sha256"
	"encoding/json"
	"fmt"
	"io"
	"net/http"
	"os"
	"time"
)

type PlayerStage struct {
	Mode int   `json:"mode"`
	At   int64 `json:"at"`
}

func bestStage(old, next *PlayerStage) *PlayerStage {
	if next == nil || next.At < 1 || next.At > time.Now().UnixMilli()+300000 {
		return old
	}
	switch next.Mode {
	case 0, 1, 3, 13, 15, 16, 17, 18, 19, 20:
		if old == nil || next.At > old.At || (next.At == old.At && next.Mode > old.Mode) {
			return next
		}
	}
	return old
}

func (a *App) emitStage(stage *PlayerStage) {
	data, _ := json.Marshal(stage)
	a.broadcastSSE("stage", string(data))
}

// Send only this choice and a scoped credential. Never send a phone bearer or LAN key.
func (a *App) syncStage() {
	a.mu.RLock()
	key, err := os.ReadFile(a.linkPath())
	enabled := a.state.Paired && a.state.LinkVersion == 2 && a.state.Access.IsLifetime
	local := a.state.Stage
	a.mu.RUnlock()
	if !enabled || err != nil || len(key) < 32 {
		return
	}
	body, _ := json.Marshal(map[string]any{"stage": local})
	req, err := http.NewRequest("POST", panelAPIBase+"/api/library/stage", bytes.NewReader(body))
	if err != nil {
		return
	}
	req.Header.Set("Content-Type", "application/json")
	req.Header.Set("Authorization", fmt.Sprintf("Bearer stage.%x", sha256.Sum256(append([]byte("stage:v1:"), key...))))
	client := http.Client{Transport: a.cloudTransport, Timeout: 7 * time.Second, CheckRedirect: func(*http.Request, []*http.Request) error { return http.ErrUseLastResponse }}
	resp, err := client.Do(req)
	if err != nil {
		return
	}
	defer resp.Body.Close()
	var reply struct {
		Stage *PlayerStage `json:"stage"`
	}
	if resp.StatusCode != 200 || json.NewDecoder(io.LimitReader(resp.Body, 2048)).Decode(&reply) != nil {
		return
	}
	a.mu.Lock()
	current, _ := os.ReadFile(a.linkPath())
	next := bestStage(a.state.Stage, reply.Stage)
	if !a.state.Paired || !bytes.Equal(current, key) || a.state.Stage == next {
		a.mu.Unlock()
		return
	}
	a.state.Stage = next
	a.saveStateLocked()
	a.mu.Unlock()
	a.emitStage(next)
}
