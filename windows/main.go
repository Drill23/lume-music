package main

import (
	"bytes"
	"crypto/rand"
	"crypto/tls"
	"crypto/x509"
	"embed"
	"encoding/hex"
	"encoding/json"
	"encoding/xml"
	"flag"
	"fmt"
	"io"
	"io/fs"
	"log"
	"math"
	"net"
	"net/http"
	"net/url"
	"os"
	"os/signal"
	"path/filepath"
	"regexp"
	"sort"
	"strconv"
	"strings"
	"sync"
	"sync/atomic"
	"syscall"
	"time"
	"unicode"

	qrcode "github.com/skip2/go-qrcode"
)

//go:embed web/*
var webFS embed.FS

//go:embed assets/cacert.pem
var embeddedCACerts []byte

const (
	appVersion            = "7.1.0"
	appBuild              = 56
	panelAPIBase          = "https://lume-music-painel.adriano-s-almeida.chatgpt.site"
	streamConfigBuiltDate = "2026-12-09T00:00:00Z"
)

var (
	tlsOnce sync.Once
	tlsCfg  *tls.Config
)

// lumeTLSConfig combina certificados do Windows com Mozilla Root CAs embutidos (funciona até no Windows 7 sem SP1!).
func lumeTLSConfig() *tls.Config {
	tlsOnce.Do(func() {
		pool, err := x509.SystemCertPool()
		if err != nil || pool == nil {
			pool = x509.NewCertPool()
		}
		if len(embeddedCACerts) > 0 {
			pool.AppendCertsFromPEM(embeddedCACerts)
		}
		tlsCfg = &tls.Config{
			RootCAs:    pool,
			MinVersion: tls.VersionTLS12,
		}
	})
	return tlsCfg
}

func newHTTPClient(timeout time.Duration) *http.Client {
	tr := &http.Transport{
		TLSClientConfig:     lumeTLSConfig(),
		MaxIdleConns:        32,
		IdleConnTimeout:     60 * time.Second,
		TLSHandshakeTimeout: 12 * time.Second,
	}
	return &http.Client{Timeout: timeout, Transport: tr}
}

func runFetchDep(rawURL, destPath string) error {
	c := newHTTPClient(120 * time.Second)
	resp, err := c.Get(rawURL)
	if err != nil {
		return err
	}
	defer resp.Body.Close()
	if resp.StatusCode < 200 || resp.StatusCode >= 300 {
		return fmt.Errorf("HTTP %d", resp.StatusCode)
	}
	tmp := destPath + ".part"
	f, err := os.Create(tmp)
	if err != nil {
		return err
	}
	_, err = io.Copy(f, resp.Body)
	f.Close()
	if err != nil {
		_ = os.Remove(tmp)
		return err
	}
	return os.Rename(tmp, destPath)
}

// ---------- Models (100% compatível com Lume Music iOS & Android 6.5) ----------

type Track struct {
	ID            string  `json:"id"`
	Title         string  `json:"title"`
	Artist        string  `json:"artist"`
	Album         string  `json:"album"`
	Duration      float64 `json:"duration"`
	ArtworkURL    string  `json:"artworkURL"`
	VideoID       string  `json:"videoId,omitempty"`
	SourceService string  `json:"sourceService"`
	IsExplicit    bool    `json:"isExplicit,omitempty"`
}

type UserPlaylist struct {
	ID          string   `json:"id"`
	Name        string   `json:"name"`
	Subtitle    string   `json:"subtitle,omitempty"`
	ArtworkURL  string   `json:"artworkURL,omitempty"`
	TrackIDs    []string `json:"trackIds"`
	SourceBadge string   `json:"sourceBadge,omitempty"`
	CreatedAt   float64  `json:"createdAt,omitempty"`
	UpdatedAt   float64  `json:"updatedAt,omitempty"`
}

type AlbumShowcase struct {
	ID          string  `json:"id"`
	Title       string  `json:"title"`
	Artist      string  `json:"artist"`
	ArtworkURL  string  `json:"artworkURL"`
	Year        string  `json:"year,omitempty"`
	Genre       string  `json:"genre,omitempty"`
	ReleaseDate string  `json:"releaseDate,omitempty"`
	Tracks      []Track `json:"tracks,omitempty"`
}

type AccessTransfer struct {
	LifetimeCode  string `json:"lifetimeCode,omitempty"`
	LifetimeOrder string `json:"lifetimeOrder,omitempty"`
	Token         string `json:"token,omitempty"`
	Plan          string `json:"plan,omitempty"`
	IsLifetime    bool   `json:"isLifetime"`
	HasAccess     bool   `json:"hasAccess,omitempty"`
	DeviceID      string `json:"deviceId,omitempty"`
}

type PrefsTransfer struct {
	CrossfadeSeconds float64   `json:"crossfadeSeconds"`
	SoundProfile     string    `json:"soundProfile"`
	CustomEQGains    []float64 `json:"customEQGains"`
	TurntableFinish  string    `json:"turntableFinish"`
	VinylEdition     string    `json:"vinylEdition"`
	Turntable3D      bool      `json:"turntable3D"`
	CassetteStyle    string    `json:"cassetteStyle"`
	VisualizerStyle  string    `json:"visualizerStyle"`
	EconomyMode      bool      `json:"economyMode"`
	Language         string    `json:"language"`
	Region           string    `json:"region"`
	Theme            string    `json:"theme,omitempty"`
}

type PlaybackTransfer struct {
	CurrentTrack   *Track  `json:"currentTrack,omitempty"`
	Queue          []Track `json:"queue"`
	CurrentIndex   int     `json:"currentIndex"`
	CurrentTime    float64 `json:"currentTime"`
	IsPlaying      bool    `json:"isPlaying"`
	ShuffleEnabled bool    `json:"shuffleEnabled"`
	RepeatMode     string  `json:"repeatMode"`
	ContextTitle   string  `json:"contextTitle"`
}

type LumeLinkPayload struct {
	Version               int              `json:"version"`
	SentAt                float64          `json:"sentAt"`
	SourceDevice          string           `json:"sourceDevice"`
	UserName              string           `json:"userName"`
	Access                AccessTransfer   `json:"access"`
	Favorites             []Track          `json:"favorites"`
	RecentTracks          []Track          `json:"recentTracks"`
	PlaylistTracks        []Track          `json:"playlistTracks,omitempty"`
	Playlists             []UserPlaylist   `json:"playlists"`
	FollowedArtists       []string         `json:"followedArtists"`
	SavedAlbums           []AlbumShowcase  `json:"savedAlbums"`
	PlayCounts            map[string]int   `json:"playCounts"`
	PlayedFingerprints    []string         `json:"playedFingerprints"`
	OnboardingGenres      []string         `json:"onboardingGenres"`
	TotalListeningSeconds float64          `json:"totalListeningSeconds"`
	Preferences           PrefsTransfer    `json:"preferences"`
	Playback              PlaybackTransfer `json:"playback"`
}

type AccountState struct {
	Paired                bool             `json:"paired"`
	SourceDevice          string           `json:"sourceDevice"`
	UserName              string           `json:"userName"`
	Access                AccessTransfer   `json:"access"`
	TracksByID            map[string]Track `json:"tracksById"`
	FavoriteIDs           []string         `json:"favoriteIds"`
	RecentIDs             []string         `json:"recentIds"`
	Playlists             []UserPlaylist   `json:"playlists"`
	FollowedArtists       []string         `json:"followedArtists"`
	SavedAlbums           []AlbumShowcase  `json:"savedAlbums"`
	DownloadedIDs         []string         `json:"downloadedIds"`
	PlayCounts            map[string]int   `json:"playCounts"`
	PlayedFingerprints    []string         `json:"playedFingerprints"`
	OnboardingGenres      []string         `json:"onboardingGenres"`
	TotalListeningSeconds float64          `json:"totalListeningSeconds"`
	Preferences           PrefsTransfer    `json:"preferences"`
	Playback              PlaybackTransfer `json:"playback"`
}

// ---------- Stream Client Config (auto-cura idêntica ao iOS/Android) ----------

type StreamClient struct {
	ID                string `json:"id"`
	ClientName        string `json:"clientName"`
	ClientVersion     string `json:"clientVersion"`
	DeviceMake        string `json:"deviceMake,omitempty"`
	DeviceModel       string `json:"deviceModel,omitempty"`
	OSName            string `json:"osName,omitempty"`
	OSVersion         string `json:"osVersion,omitempty"`
	AndroidSdkVersion int    `json:"androidSdkVersion,omitempty"`
	UserAgent         string `json:"userAgent"`
}

type StreamConfig struct {
	UpdatedAt string         `json:"updatedAt,omitempty"`
	Clients   []StreamClient `json:"clients"`
}

type ResolvedStream struct {
	URL       string            `json:"url"`
	Headers   map[string]string `json:"headers"`
	Bitrate   int               `json:"bitrate"`
	MimeType  string            `json:"mimeType"`
	AudioOnly bool              `json:"audioOnly"`
	ClientID  string            `json:"-"`
	Itag      int               `json:"itag,omitempty"`
	ExpiresAt time.Time         `json:"-"`
}

var defaultClients = []StreamClient{
	{
		ID: "ios_producer", ClientName: "IOS_PRODUCER", ClientVersion: "0.147.945",
		DeviceMake: "Apple", DeviceModel: "iPhone16,2", OSName: "iPhone", OSVersion: "18.3.2.22D82",
		UserAgent: "com.google.ios.youtubeproducer/0.147.945 (iPhone16,2; U; CPU iOS 18_3_2 like Mac OS X;)",
	},
	{
		ID: "android_20_05", ClientName: "ANDROID", ClientVersion: "20.05.46",
		OSName: "Android", OSVersion: "14", AndroidSdkVersion: 34,
		UserAgent: "com.google.android.youtube/20.05.46 (Linux; U; Android 14; en_US) gzip",
	},
	{
		ID: "android_20_03", ClientName: "ANDROID", ClientVersion: "20.03.35",
		OSName: "Android", OSVersion: "14", AndroidSdkVersion: 34,
		UserAgent: "com.google.android.youtube/20.03.35 (Linux; U; Android 14; en_US) gzip",
	},
	{
		ID: "android_v2", ClientName: "ANDROID", ClientVersion: "20.10.38",
		OSName: "Android", OSVersion: "14", AndroidSdkVersion: 34,
		UserAgent: "com.google.android.youtube/20.10.38 (Linux; U; Android 14; en_US) gzip",
	},
	{
		ID: "android_20_08", ClientName: "ANDROID", ClientVersion: "20.08.41",
		OSName: "Android", OSVersion: "13", AndroidSdkVersion: 33,
		UserAgent: "com.google.android.youtube/20.08.41 (Linux; U; Android 13; en_US) gzip",
	},
	{
		ID: "android", ClientName: "ANDROID", ClientVersion: "21.26.364",
		OSName: "Android", OSVersion: "11", AndroidSdkVersion: 30,
		UserAgent: "com.google.android.youtube/21.26.364 (Linux; U; Android 11) gzip",
	},
	{
		ID: "ios", ClientName: "IOS", ClientVersion: "21.02.3",
		DeviceMake: "Apple", DeviceModel: "iPhone16,2", OSName: "iPhone", OSVersion: "18.3.2.22D82",
		UserAgent: "com.google.ios.youtube/21.02.3 (iPhone16,2; U; CPU iOS 18_3_2 like Mac OS X;)",
	},
}

// ---------- App State & Global Services ----------

type App struct {
	mu                     sync.RWMutex
	dataDir                string
	offlineDir             string
	state                  AccountState
	clients                []StreamClient
	preferredClient        string
	demotedUntil           map[string]time.Time
	lastForceConfigRefresh time.Time
	streamCache            map[string]ResolvedStream
	videoIDCache           map[string]string
	pairToken              string
	pairHost               string
	pairPort               int
	deviceName             string
	sseClients             map[chan string]struct{}
	httpClient             *http.Client
	probeClient            *http.Client
	streamClient           *http.Client
	lastHit                atomic.Int64
}

func newApp() *App {
	dir := appDataDir()
	offDir := filepath.Join(dir, "offline")
	_ = os.MkdirAll(offDir, 0o755)
	host, _ := os.Hostname()
	if strings.TrimSpace(host) == "" {
		host = "Lume Music Windows"
	} else {
		host = "Windows · " + host
	}
	tokBytes := make([]byte, 6)
	_, _ = rand.Read(tokBytes)

	a := &App{
		dataDir:      dir,
		offlineDir:   offDir,
		clients:      append([]StreamClient(nil), defaultClients...),
		demotedUntil: make(map[string]time.Time),
		streamCache:  make(map[string]ResolvedStream),
		videoIDCache: make(map[string]string),
		pairToken:    strings.ToUpper(hex.EncodeToString(tokBytes)),
		pairHost:     detectLANIP(),
		deviceName:   host,
		sseClients:   make(map[chan string]struct{}),
		httpClient:   newHTTPClient(18 * time.Second),
		probeClient:  newHTTPClient(6 * time.Second),
		streamClient: newHTTPClient(0),
	}
	a.state = defaultAccountState()
	a.loadState()
	go a.refreshRemoteStreamConfig(false)
	return a
}

func appDataDir() string {
	if lad := os.Getenv("LOCALAPPDATA"); lad != "" {
		return filepath.Join(lad, "LumeMusic")
	}
	home, _ := os.UserHomeDir()
	return filepath.Join(home, ".lume-music-desktop")
}

func defaultAccountState() AccountState {
	return AccountState{
		TracksByID:         map[string]Track{},
		FavoriteIDs:        []string{},
		RecentIDs:          []string{},
		Playlists:          []UserPlaylist{},
		FollowedArtists:    []string{},
		SavedAlbums:        []AlbumShowcase{},
		DownloadedIDs:      []string{},
		PlayCounts:         map[string]int{},
		PlayedFingerprints: []string{},
		OnboardingGenres:   []string{"sertanejo", "pop", "rock", "funk_br"},
		Preferences: PrefsTransfer{
			CrossfadeSeconds: 6,
			SoundProfile:     "Natural",
			CustomEQGains:    []float64{0, 0, 0, 0, 0},
			TurntableFinish:  "Obsidiana",
			VinylEdition:     "Preto Clássico",
			Turntable3D:      true,
			CassetteStyle:    "Estúdio Fumê",
			VisualizerStyle:  "Pulso",
			Language:         "pt-BR",
			Region:           "br",
			Theme:            "dark",
		},
		Playback: PlaybackTransfer{Queue: []Track{}, RepeatMode: "off"},
	}
}

func (a *App) loadState() {
	raw, err := os.ReadFile(filepath.Join(a.dataDir, "account.json"))
	if err != nil {
		return
	}
	var st AccountState
	if err := json.Unmarshal(raw, &st); err == nil {
		if st.TracksByID == nil {
			st.TracksByID = map[string]Track{}
		}
		if st.PlayCounts == nil {
			st.PlayCounts = map[string]int{}
		}
		if len(st.Preferences.CustomEQGains) < 5 {
			st.Preferences.CustomEQGains = []float64{0, 0, 0, 0, 0}
		}
		a.state = st
	}
}

func (a *App) saveStateLocked() {
	b, err := json.MarshalIndent(a.state, "", "  ")
	if err != nil {
		return
	}
	tmp := filepath.Join(a.dataDir, "account.json.tmp")
	dst := filepath.Join(a.dataDir, "account.json")
	if os.WriteFile(tmp, b, 0o644) == nil {
		_ = os.Rename(tmp, dst)
	}
}

func (a *App) broadcastSSE(event, data string) {
	a.mu.RLock()
	defer a.mu.RUnlock()
	msg := fmt.Sprintf("event: %s\ndata: %s\n\n", event, data)
	for ch := range a.sseClients {
		select {
		case ch <- msg:
		default:
		}
	}
}

func isPrivateLANIPv4(ip string) bool {
	if strings.HasPrefix(ip, "192.168.") || strings.HasPrefix(ip, "10.") {
		return true
	}
	if strings.HasPrefix(ip, "172.") {
		parts := strings.Split(ip, ".")
		if len(parts) >= 2 {
			if n, err := strconv.Atoi(parts[1]); err == nil && n >= 16 && n <= 31 {
				return true
			}
		}
	}
	return false
}

func isVirtualAdapter(name string) bool {
	n := strings.ToLower(name)
	for _, bad := range []string{"vethernet", "wsl", "docker", "hyper-v", "vmware", "virtualbox", "vbox", "tailscale", "zerotier", "wireguard", "wg", "tun", "tap", "hamachi", "radmin", "bluetooth", "loopback"} {
		if strings.Contains(n, bad) {
			return true
		}
	}
	return false
}

func detectLANIPs() []string {
	ifaces, err := net.Interfaces()
	if err != nil {
		return []string{"127.0.0.1"}
	}
	type cand struct {
		prio int
		ip   string
	}
	var cands []cand
	seen := map[string]bool{}
	for _, ni := range ifaces {
		if ni.Flags&net.FlagUp == 0 || ni.Flags&net.FlagLoopback != 0 {
			continue
		}
		virt := isVirtualAdapter(ni.Name)
		addrs, err := ni.Addrs()
		if err != nil {
			continue
		}
		for _, addr := range addrs {
			var ip net.IP
			switch v := addr.(type) {
			case *net.IPNet:
				ip = v.IP
			case *net.IPAddr:
				ip = v.IP
			}
			if ip == nil || ip.IsLoopback() || ip.IsLinkLocalUnicast() {
				continue
			}
			v4 := ip.To4()
			if v4 == nil {
				continue
			}
			s := v4.String()
			if seen[s] {
				continue
			}
			seen[s] = true
			prio := 0
			if virt {
				prio += 10
			}
			if !isPrivateLANIPv4(s) {
				prio += 5
			}
			if strings.Contains(strings.ToLower(ni.Name), "wi-fi") || strings.Contains(strings.ToLower(ni.Name), "wifi") || strings.Contains(strings.ToLower(ni.Name), "wlan") {
				prio -= 1
			}
			cands = append(cands, cand{prio: prio, ip: s})
		}
	}
	sort.SliceStable(cands, func(i, j int) bool { return cands[i].prio < cands[j].prio })
	out := make([]string, 0, len(cands))
	for _, c := range cands {
		out = append(out, c.ip)
	}
	if len(out) == 0 {
		return []string{"127.0.0.1"}
	}
	return out
}

func detectLANIP() string {
	return detectLANIPs()[0]
}

func isKnownBrokenStreamClient(c StreamClient) bool {
	if c.ClientName == "ANDROID_MUSIC" && c.ClientVersion == "8.10.52" {
		return true
	}
	if c.ClientName == "IOS" && c.ClientVersion == "21.26.4" {
		return true
	}
	if c.ClientName == "ANDROID_VR" && (c.ClientVersion == "1.65.10" || c.ClientVersion == "1.61.48") {
		return true
	}
	return false
}

func (a *App) refreshRemoteStreamConfig(force bool) bool {
	if force {
		a.mu.Lock()
		if time.Since(a.lastForceConfigRefresh) < 2*time.Minute {
			a.mu.Unlock()
			return false
		}
		a.lastForceConfigRefresh = time.Now()
		a.mu.Unlock()
	}
	urls := []string{
		"https://raw.githubusercontent.com/Drill23/lume-music/main/docs/stream-config.json",
		"https://lume-music-enq.pages.dev/stream-config.json",
		"https://drill23.github.io/lume-music/stream-config.json",
	}
	for _, u := range urls {
		resp, err := a.httpClient.Get(u)
		if err != nil {
			continue
		}
		body, _ := io.ReadAll(io.LimitReader(resp.Body, 256*1024))
		resp.Body.Close()
		var cfg StreamConfig
		if resp.StatusCode == 200 && json.Unmarshal(body, &cfg) == nil && len(cfg.Clients) > 0 {
			seen := map[string]bool{}
			// Se o config remoto for mais novo que a data desta build, prioriza a ordem do robô;
			// caso contrário mantém nossos clientes recém-validados (ios_producer primeiro) na frente.
			var source []StreamClient
			if cfg.UpdatedAt > streamConfigBuiltDate {
				source = append(append([]StreamClient(nil), cfg.Clients...), defaultClients...)
			} else {
				source = append(append([]StreamClient(nil), defaultClients...), cfg.Clients...)
			}
			merged := make([]StreamClient, 0, len(source))
			for _, c := range source {
				if isKnownBrokenStreamClient(c) || c.ClientName == "" || c.ClientVersion == "" || c.UserAgent == "" {
					continue
				}
				k := c.ClientName + "|" + c.ClientVersion
				if !seen[k] {
					seen[k] = true
					merged = append(merged, c)
				}
			}
			if len(merged) > 0 {
				a.mu.Lock()
				a.clients = merged
				a.mu.Unlock()
				return true
			}
			return false
		}
	}
	return false
}

// ---------- Normalization & Lume DNA Engine (Modão vs Universitário + Inéditas) ----------

var (
	reParen   = regexp.MustCompile(`\s*[\(\[][^\)\]]*(ao vivo|live|official|video|clipe|audio|lyric|letra|remaster|acustico|acoustic|feat\.?|part\.?|versao|version|edit|radio)[^\)\]]*[\)\]]`)
	reDash    = regexp.MustCompile(`\s*-\s*(ao vivo|live|single|remaster.*|acustico.*)$`)
	reNonAln  = regexp.MustCompile(`[^a-z0-9\s]`)
	reSpaces  = regexp.MustCompile(`\s+`)
	reFeatSep = regexp.MustCompile(`(?i)\s+(feat\.?|ft\.?|part\.?|participacao|x)\s+`)
)

func stripAccents(s string) string {
	var b strings.Builder
	b.Grow(len(s))
	repl := map[rune]rune{
		'á': 'a', 'à': 'a', 'â': 'a', 'ã': 'a', 'ä': 'a', 'å': 'a',
		'é': 'e', 'è': 'e', 'ê': 'e', 'ë': 'e',
		'í': 'i', 'ì': 'i', 'î': 'i', 'ï': 'i',
		'ó': 'o', 'ò': 'o', 'ô': 'o', 'õ': 'o', 'ö': 'o',
		'ú': 'u', 'ù': 'u', 'û': 'u', 'ü': 'u',
		'ç': 'c', 'ñ': 'n', 'ý': 'y', 'ÿ': 'y',
	}
	for _, r := range strings.ToLower(s) {
		if m, ok := repl[r]; ok {
			b.WriteRune(m)
		} else if unicode.IsLetter(r) || unicode.IsDigit(r) || unicode.IsSpace(r) || r == '(' || r == ')' || r == '[' || r == ']' || r == '-' || r == '&' {
			b.WriteRune(r)
		} else {
			b.WriteRune(' ')
		}
	}
	return b.String()
}

func normalizeText(raw string) string {
	s := stripAccents(raw)
	s = reParen.ReplaceAllString(s, "")
	s = reDash.ReplaceAllString(s, "")
	s = reNonAln.ReplaceAllString(s, " ")
	return strings.TrimSpace(reSpaces.ReplaceAllString(s, " "))
}

func mainArtist(artist string) string {
	parts := reFeatSep.Split(artist, 2)
	s := parts[0]
	if idx := strings.Index(s, ","); idx > 0 {
		s = s[:idx]
	}
	return strings.TrimSpace(s)
}

func trackFingerprint(title, artist string) string {
	return normalizeText(title) + "|" + normalizeText(mainArtist(artist))
}

func stableTrackID(title, artist string) string {
	fp := trackFingerprint(title, artist)
	var h uint64 = 14695981039346656037
	for i := 0; i < len(fp); i++ {
		h ^= uint64(fp[i])
		h *= 1099511628211
	}
	return fmt.Sprintf("trk_%x", h)
}

var modaoArtists = []string{
	"chitaozinho", "xororo", "zeze di camargo", "bruno e marrone", "bruno & marrone",
	"milionario", "jose rico", "trio parada dura", "tiao carreiro", "pardinho",
	"leandro e leonardo", "leandro & leonardo", "leonardo", "daniel", "sergio reis",
	"almir sater", "eduardo costa", "gian e giovani", "gian & giovani",
	"mato grosso", "mathias", "joao paulo", "amado batista", "roberta miranda",
	"rionegro", "rio negro", "cezar e paulinho", "joao mineiro", "marciano",
	"gino e geno", "guilherme e santiago", "rick e renner", "chrystian", "christian",
	"teodoro e sampaio", "pena branca", "cesar menotti", "victor e leo", "paula fernandes",
	"joao carreiro", "jads e jadson", "di paullo", "tonico e tinoco",
}

var modaoKeywords = []string{
	"modao", "moda de viola", "raiz", "classico", "viola caipira", "boteco",
	"evidencias", "boate azul", "fio de cabelo", "dormi na praca", "telefone mudo",
	"majestade o sabia", "estrada da vida", "sinonimos", "chalana", "menino da porteira",
}

var universitarioArtists = []string{
	"jorge e mateus", "jorge & mateus", "henrique e juliano", "henrique & juliano",
	"gusttavo lima", "marilia mendonca", "ze neto", "maiara", "matheus e kauan",
	"ana castela", "luan santana", "hugo e guilherme", "murilo huff", "simone mendes",
	"simone e simaria", "israel e rodolffo", "gustavo mioto", "guilherme e benuto",
	"lauana prado", "clayton e romario", "ze felipe", "mari fernandez", "nattan",
	"luan pereira", "diego e victor hugo", "felipe araujo", "fernando e sorocaba",
	"marcos e belutti", "joao bosco", "munhoz e mariano", "yasmin santos",
	"matheus fernandes", "rai saia rodada", "fred e fabricio", "joao gomes", "manu bahtidao",
}

func classifySertanejo(t Track) string {
	art := normalizeText(t.Artist)
	comb := art + " " + normalizeText(t.Title) + " " + normalizeText(t.Album)
	isModaoArt := false
	for _, k := range modaoArtists {
		if strings.Contains(art, k) {
			isModaoArt = true
			break
		}
	}
	isModaoKw := false
	for _, k := range modaoKeywords {
		if strings.Contains(comb, k) {
			isModaoKw = true
			break
		}
	}
	isUnivArt := false
	for _, k := range universitarioArtists {
		if strings.Contains(art, k) {
			isUnivArt = true
			break
		}
	}
	if isModaoArt && !isUnivArt {
		return "modao"
	}
	if isUnivArt && !isModaoKw {
		return "universitario"
	}
	if isModaoKw {
		return "modao"
	}
	return "universitario"
}

// ---------- Music Search & Anti-403 Stream Resolver ----------

func (a *App) searchITunes(query string, limit int) []Track {
	u := fmt.Sprintf("https://itunes.apple.com/search?term=%s&entity=song&limit=%d&country=BR", url.QueryEscape(query), limit)
	resp, err := a.httpClient.Get(u)
	if err != nil {
		return nil
	}
	defer resp.Body.Close()
	var parsed struct {
		Results []struct {
			TrackName       string `json:"trackName"`
			ArtistName      string `json:"artistName"`
			CollectionName  string `json:"collectionName"`
			ArtworkURL100   string `json:"artworkUrl100"`
			TrackTimeMillis int64  `json:"trackTimeMillis"`
			PrimaryGenre    string `json:"primaryGenreName"`
			TrackExplicit   string `json:"trackExplicitness"`
		} `json:"results"`
	}
	if err := json.NewDecoder(resp.Body).Decode(&parsed); err != nil {
		return nil
	}
	out := make([]Track, 0, len(parsed.Results))
	seen := map[string]bool{}
	for _, r := range parsed.Results {
		if r.TrackName == "" || r.ArtistName == "" {
			continue
		}
		fp := trackFingerprint(r.TrackName, r.ArtistName)
		if seen[fp] {
			continue
		}
		seen[fp] = true
		art := strings.Replace(r.ArtworkURL100, "100x100bb", "600x600bb", 1)
		out = append(out, Track{
			ID:            stableTrackID(r.TrackName, r.ArtistName),
			Title:         r.TrackName,
			Artist:        r.ArtistName,
			Album:         r.CollectionName,
			Duration:      float64(r.TrackTimeMillis) / 1000.0,
			ArtworkURL:    art,
			SourceService: r.PrimaryGenre,
			IsExplicit:    r.TrackExplicit == "explicit",
		})
	}
	return out
}

func (a *App) searchYTMusic(query string, limit int) []Track {
	payload := map[string]any{
		"query":  query,
		"params": "EgWKAQIIAWoMEAMQBBAJEAoQBRAV",
		"context": map[string]any{
			"client": map[string]any{
				"clientName":    "WEB_REMIX",
				"clientVersion": "1.20250401.01.00",
				"hl":            "pt",
				"gl":            "BR",
			},
		},
	}
	b, _ := json.Marshal(payload)
	req, _ := http.NewRequest("POST", "https://music.youtube.com/youtubei/v1/search?prettyPrint=false", bytes.NewReader(b))
	req.Header.Set("Content-Type", "application/json")
	req.Header.Set("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36")
	req.Header.Set("Origin", "https://music.youtube.com")
	resp, err := a.httpClient.Do(req)
	if err != nil {
		return nil
	}
	defer resp.Body.Close()
	body, _ := io.ReadAll(io.LimitReader(resp.Body, 2*1024*1024))
	var root any
	if json.Unmarshal(body, &root) != nil {
		return nil
	}
	var out []Track
	seen := map[string]bool{}
	var walk func(any)
	walk = func(node any) {
		if len(out) >= limit {
			return
		}
		switch v := node.(type) {
		case map[string]any:
			if mrl, ok := v["musicResponsiveListItemRenderer"].(map[string]any); ok {
				if tr := parseYTMItem(mrl); tr != nil && !seen[tr.VideoID] {
					seen[tr.VideoID] = true
					out = append(out, *tr)
				}
			}
			for _, child := range v {
				walk(child)
			}
		case []any:
			for _, child := range v {
				walk(child)
			}
		}
	}
	walk(root)
	return out
}

func parseYTMItem(m map[string]any) *Track {
	vid := ""
	if ov, ok := m["overlay"].(map[string]any); ok {
		if btn, ok := ov["musicItemThumbnailOverlayRenderer"].(map[string]any); ok {
			if c, ok := btn["content"].(map[string]any); ok {
				if pb, ok := c["musicPlayButtonRenderer"].(map[string]any); ok {
					if ep, ok := pb["playNavigationEndpoint"].(map[string]any); ok {
						if we, ok := ep["watchEndpoint"].(map[string]any); ok {
							if s, ok := we["videoId"].(string); ok {
								vid = s
							}
						}
					}
				}
			}
		}
	}
	if vid == "" {
		if pd, ok := m["playlistItemData"].(map[string]any); ok {
			if s, ok := pd["videoId"].(string); ok {
				vid = s
			}
		}
	}
	if vid == "" {
		return nil
	}

	cols, _ := m["flexColumns"].([]any)
	extractRuns := func(idx int) []string {
		if idx >= len(cols) {
			return nil
		}
		c, _ := cols[idx].(map[string]any)
		fr, _ := c["musicResponsiveListItemFlexColumnRenderer"].(map[string]any)
		tx, _ := fr["text"].(map[string]any)
		runs, _ := tx["runs"].([]any)
		var res []string
		for _, r := range runs {
			if rm, ok := r.(map[string]any); ok {
				if s, ok := rm["text"].(string); ok {
					res = append(res, s)
				}
			}
		}
		return res
	}
	titleRuns := extractRuns(0)
	if len(titleRuns) == 0 {
		return nil
	}
	title := strings.TrimSpace(strings.Join(titleRuns, ""))
	subRuns := extractRuns(1)
	artist := "Artista"
	album := ""
	dur := 0.0
	// Os "runs" vêm picados ("Henrique", " & ", "Juliano", " • ", "Álbum"): junta tudo e separa pelos pontos
	cleaned := []string{}
	for _, r := range strings.Split(strings.ReplaceAll(strings.Join(subRuns, ""), "·", "•"), "•") {
		t := strings.TrimSpace(r)
		if t == "" || strings.EqualFold(t, "Música") || strings.EqualFold(t, "Song") || strings.EqualFold(t, "Vídeo") || strings.EqualFold(t, "Video") || strings.EqualFold(t, "Single") || strings.EqualFold(t, "EP") {
			continue
		}
		if strings.Contains(t, "reproduções") || strings.Contains(t, "plays") || strings.Contains(t, "visualizações") || strings.Contains(t, "views") {
			continue
		}
		if d := parseDurationText(t); d > 0 {
			dur = d
			continue
		}
		cleaned = append(cleaned, t)
	}
	if len(cleaned) > 0 {
		artist = cleaned[0]
	}
	if len(cleaned) > 1 {
		album = cleaned[1]
	}

	art := fmt.Sprintf("https://i.ytimg.com/vi/%s/hqdefault.jpg", vid)
	if th, ok := m["thumbnail"].(map[string]any); ok {
		if mt, ok := th["musicThumbnailRenderer"].(map[string]any); ok {
			if tb, ok := mt["thumbnail"].(map[string]any); ok {
				if ts, ok := tb["thumbnails"].([]any); ok && len(ts) > 0 {
					if last, ok := ts[len(ts)-1].(map[string]any); ok {
						if u, ok := last["url"].(string); ok && u != "" {
							art = strings.Replace(u, "w60-h60", "w544-h544", 1)
							art = strings.Replace(art, "w120-h120", "w544-h544", 1)
						}
					}
				}
			}
		}
	}

	return &Track{
		ID:            stableTrackID(title, artist),
		Title:         title,
		Artist:        artist,
		Album:         album,
		Duration:      dur,
		ArtworkURL:    art,
		VideoID:       vid,
		SourceService: "YouTube Music",
	}
}

func parseDurationText(s string) float64 {
	parts := strings.Split(strings.TrimSpace(s), ":")
	if len(parts) < 2 || len(parts) > 3 {
		return 0
	}
	total := 0
	for _, p := range parts {
		n, err := strconv.Atoi(p)
		if err != nil || n < 0 {
			return 0
		}
		total = total*60 + n
	}
	return float64(total)
}

func (a *App) resolveVideoID(title, artist string) string {
	key := trackFingerprint(title, artist)
	a.mu.RLock()
	if hit, ok := a.videoIDCache[key]; ok {
		a.mu.RUnlock()
		return hit
	}
	a.mu.RUnlock()

	q := strings.TrimSpace(title + " " + mainArtist(artist))
	if res := a.searchYTMusic(q, 5); len(res) > 0 && res[0].VideoID != "" {
		a.mu.Lock()
		a.videoIDCache[key] = res[0].VideoID
		a.mu.Unlock()
		return res[0].VideoID
	}
	return ""
}

func (a *App) orderedClients() []StreamClient {
	a.mu.RLock()
	base := append([]StreamClient(nil), a.clients...)
	winner := a.preferredClient
	now := time.Now()
	active := make([]StreamClient, 0, len(base))
	demoted := make([]StreamClient, 0)
	for _, c := range base {
		if until, ok := a.demotedUntil[c.ID]; ok && until.After(now) {
			demoted = append(demoted, c)
		} else {
			active = append(active, c)
		}
	}
	a.mu.RUnlock()

	list := append(active, demoted...)
	if winner != "" {
		for i, c := range list {
			if c.ID == winner {
				if i > 0 {
					list = append([]StreamClient{c}, append(list[:i], list[i+1:]...)...)
				}
				break
			}
		}
	}
	return list
}

func (a *App) recordWinnerClient(id string) {
	a.mu.Lock()
	delete(a.demotedUntil, id)
	a.preferredClient = id
	a.mu.Unlock()
}

func (a *App) reportStreamFailed(videoID, clientID string) {
	a.mu.Lock()
	if prev, ok := a.streamCache[videoID]; ok {
		if clientID == "" {
			clientID = prev.ClientID
		}
		delete(a.streamCache, videoID)
	}
	if clientID != "" {
		a.demotedUntil[clientID] = time.Now().Add(2 * time.Minute)
		if a.preferredClient == clientID {
			a.preferredClient = ""
		}
	}
	a.mu.Unlock()
}

// probeStreamURL valida que o stream abre com Range: bytes=0- (sem 403 imediato)
// e, para formatos adaptativos, também além de 1 MB (evita bloqueio 403 sem PO token).
func (a *App) probeStreamURL(rawURL, userAgent string, isProgressive bool) bool {
	req0, err := http.NewRequest("GET", rawURL, nil)
	if err != nil {
		return false
	}
	req0.Header.Set("User-Agent", userAgent)
	req0.Header.Set("Range", "bytes=0-")
	resp0, err := a.probeClient.Do(req0)
	if err != nil {
		return false
	}
	st0 := resp0.StatusCode
	if st0 == 200 || st0 == 206 {
		var buf [1]byte
		if _, err := io.ReadFull(resp0.Body, buf[:]); err != nil || !mediaResponse(resp0) {
			st0 = 502
		}
	}
	resp0.Body.Close()
	if st0 != 200 && st0 != 206 {
		return false
	}
	if isProgressive {
		return true
	}

	// Para formatos adaptativos (itag 140/251), valida também além de 1 MB (416 = faixa curta < 1 MB).
	req1, err := http.NewRequest("GET", rawURL, nil)
	if err != nil {
		return false
	}
	req1.Header.Set("User-Agent", userAgent)
	req1.Header.Set("Range", "bytes=1100000-1101023")
	resp1, err := a.probeClient.Do(req1)
	if err != nil {
		return false
	}
	st1 := resp1.StatusCode
	resp1.Body.Close()
	return st1 == 200 || st1 == 206 || st1 == 416
}

func (a *App) tryClientStream(videoID string, c StreamClient) *ResolvedStream {
	clientMap := map[string]any{
		"clientName":    c.ClientName,
		"clientVersion": c.ClientVersion,
		"hl":            "pt",
		"gl":            "BR",
	}
	if c.DeviceMake != "" {
		clientMap["deviceMake"] = c.DeviceMake
	}
	if c.DeviceModel != "" {
		clientMap["deviceModel"] = c.DeviceModel
	}
	if c.OSName != "" {
		clientMap["osName"] = c.OSName
	}
	if c.OSVersion != "" {
		clientMap["osVersion"] = c.OSVersion
	}
	if c.AndroidSdkVersion > 0 {
		clientMap["androidSdkVersion"] = c.AndroidSdkVersion
	}

	bodyMap := map[string]any{
		"videoId":        videoID,
		"contentCheckOk": true,
		"racyCheckOk":    true,
		"context":        map[string]any{"client": clientMap},
	}
	raw, _ := json.Marshal(bodyMap)
	req, _ := http.NewRequest("POST", "https://youtubei.googleapis.com/youtubei/v1/player?prettyPrint=false", bytes.NewReader(raw))
	req.Header.Set("Content-Type", "application/json")
	req.Header.Set("User-Agent", c.UserAgent)
	resp, err := a.httpClient.Do(req)
	if err != nil {
		return nil
	}
	respBytes, _ := io.ReadAll(io.LimitReader(resp.Body, 2*1024*1024))
	resp.Body.Close()
	if resp.StatusCode != 200 {
		return nil
	}

	var doc struct {
		StreamingData struct {
			AdaptiveFormats []struct {
				Itag     int    `json:"itag"`
				URL      string `json:"url"`
				MimeType string `json:"mimeType"`
				Bitrate  int    `json:"bitrate"`
			} `json:"adaptiveFormats"`
			Formats []struct {
				Itag     int    `json:"itag"`
				URL      string `json:"url"`
				MimeType string `json:"mimeType"`
				Bitrate  int    `json:"bitrate"`
			} `json:"formats"`
		} `json:"streamingData"`
	}
	if json.Unmarshal(respBytes, &doc) != nil {
		return nil
	}

	var bestM4A, bestWebM, bestProg *ResolvedStream
	for _, f := range doc.StreamingData.AdaptiveFormats {
		if f.URL == "" || !strings.HasPrefix(f.MimeType, "audio/") {
			continue
		}
		mimeBase := strings.Split(f.MimeType, ";")[0]
		if strings.Contains(mimeBase, "mp4") {
			if bestM4A == nil || (f.Itag == 140 && bestM4A.Itag != 140) || (bestM4A.Itag != 140 && f.Bitrate > bestM4A.Bitrate) {
				bestM4A = &ResolvedStream{
					URL:       f.URL,
					Headers:   map[string]string{"User-Agent": c.UserAgent},
					Bitrate:   f.Bitrate,
					MimeType:  mimeBase,
					AudioOnly: true,
					ClientID:  c.ID,
					Itag:      f.Itag,
					ExpiresAt: time.Now().Add(40 * time.Minute),
				}
			}
		} else if strings.Contains(mimeBase, "webm") {
			if bestWebM == nil || (f.Itag == 251 && bestWebM.Itag != 251) || (bestWebM.Itag != 251 && f.Bitrate > bestWebM.Bitrate) {
				bestWebM = &ResolvedStream{
					URL:       f.URL,
					Headers:   map[string]string{"User-Agent": c.UserAgent},
					Bitrate:   f.Bitrate,
					MimeType:  mimeBase,
					AudioOnly: true,
					ClientID:  c.ID,
					Itag:      f.Itag,
					ExpiresAt: time.Now().Add(40 * time.Minute),
				}
			}
		}
	}

	for _, f := range doc.StreamingData.Formats {
		if f.URL == "" {
			continue
		}
		mimeBase := strings.Split(f.MimeType, ";")[0]
		if mimeBase == "" {
			mimeBase = "video/mp4"
		}
		if bestProg == nil || (f.Itag == 18 && bestProg.Itag != 18) || (bestProg.Itag != 18 && strings.Contains(mimeBase, "mp4") && !strings.Contains(bestProg.MimeType, "mp4")) {
			bestProg = &ResolvedStream{
				URL:       f.URL,
				Headers:   map[string]string{"User-Agent": c.UserAgent},
				Bitrate:   f.Bitrate,
				MimeType:  mimeBase,
				AudioOnly: false,
				ClientID:  c.ID,
				Itag:      f.Itag,
				ExpiresAt: time.Now().Add(40 * time.Minute),
			}
		}
	}

	// Ordem dos candidatos: no IOS_PRODUCER o itag 140 (áudio puro AAC) funciona 100% sem PO token;
	// nos clientes ANDROID/IOS prioriza progressivo itag 18 (imune a 403) e depois tenta 140 e WebM 251.
	var candidates []*ResolvedStream
	if c.ClientName == "IOS_PRODUCER" {
		candidates = []*ResolvedStream{bestM4A, bestProg, bestWebM}
	} else {
		candidates = []*ResolvedStream{bestProg, bestM4A, bestWebM}
	}

	for _, cand := range candidates {
		if cand == nil {
			continue
		}
		isProg := !cand.AudioOnly
		if a.probeStreamURL(cand.URL, c.UserAgent, isProg) {
			return cand
		}
	}
	return nil
}

func (a *App) resolveStream(videoID string, forceFresh bool) (*ResolvedStream, error) {
	if !forceFresh {
		a.mu.RLock()
		if hit, ok := a.streamCache[videoID]; ok && time.Now().Before(hit.ExpiresAt) {
			a.mu.RUnlock()
			return &hit, nil
		}
		a.mu.RUnlock()
	}

	tried := map[string]bool{}
	for _, c := range a.orderedClients() {
		tried[c.ClientName+"|"+c.ClientVersion] = true
		if rs := a.tryClientStream(videoID, c); rs != nil {
			a.recordWinnerClient(c.ID)
			a.mu.Lock()
			a.streamCache[videoID] = *rs
			a.mu.Unlock()
			return rs, nil
		}
	}

	// Auto-cura imediata: se todos falharam, baixa o stream-config.json mais novo e tenta clientes novos.
	if a.refreshRemoteStreamConfig(true) {
		for _, c := range a.orderedClients() {
			if tried[c.ClientName+"|"+c.ClientVersion] {
				continue
			}
			if rs := a.tryClientStream(videoID, c); rs != nil {
				a.recordWinnerClient(c.ID)
				a.mu.Lock()
				a.streamCache[videoID] = *rs
				a.mu.Unlock()
				return rs, nil
			}
		}
	}

	return nil, fmt.Errorf("não foi possível resolver o stream de áudio")
}

// ---------- Apple Charts, Deezer, Lyrics, Radios & Podcasts ----------

func (a *App) fetchAppleChart(country string, genreID int, limit int) []Track {
	if country == "world" {
		country = "us"
	}
	u := fmt.Sprintf("https://itunes.apple.com/%s/rss/topsongs/limit=%d/json", country, limit)
	if genreID > 0 {
		u = fmt.Sprintf("https://itunes.apple.com/%s/rss/topsongs/limit=%d/genre=%d/json", country, limit, genreID)
	}
	resp, err := a.httpClient.Get(u)
	if err != nil {
		return nil
	}
	defer resp.Body.Close()
	var doc map[string]any
	if json.NewDecoder(resp.Body).Decode(&doc) != nil {
		return nil
	}
	feed, _ := doc["feed"].(map[string]any)
	entries, _ := feed["entry"].([]any)
	out := make([]Track, 0, len(entries))
	for _, e := range entries {
		em, _ := e.(map[string]any)
		title := nestedLabel(em, "im:name")
		artist := nestedLabel(em, "im:artist")
		if title == "" || artist == "" {
			continue
		}
		album := ""
		if col, ok := em["im:collection"].(map[string]any); ok {
			album = nestedLabel(col, "im:name")
		}
		art := ""
		if imgs, ok := em["im:image"].([]any); ok && len(imgs) > 0 {
			if last, ok := imgs[len(imgs)-1].(map[string]any); ok {
				if l, ok := last["label"].(string); ok {
					art = regexp.MustCompile(`/\d+x\d+bb\.`).ReplaceAllString(l, "/600x600bb.")
				}
			}
		}
		out = append(out, Track{
			ID:            stableTrackID(title, artist),
			Title:         title,
			Artist:        artist,
			Album:         album,
			ArtworkURL:    art,
			SourceService: "Top " + strings.ToUpper(country),
		})
	}
	return out
}

func nestedLabel(m map[string]any, key string) string {
	if sub, ok := m[key].(map[string]any); ok {
		if s, ok := sub["label"].(string); ok {
			return s
		}
	}
	return ""
}

// ---------- HTTP Handlers ----------

func writeJSON(w http.ResponseWriter, v any) {
	w.Header().Set("Content-Type", "application/json; charset=utf-8")
	w.Header().Set("Cache-Control", "no-store")
	_ = json.NewEncoder(w).Encode(v)
}

func (a *App) registerAppRoutes(mux *http.ServeMux) {
	sub, _ := fs.Sub(webFS, "web")
	fileSrv := http.FileServer(http.FS(sub))
	mux.Handle("/", fileSrv)

	mux.HandleFunc("/api/heartbeat", func(w http.ResponseWriter, r *http.Request) {
		a.lastHit.Store(time.Now().UnixMilli())
		w.WriteHeader(204)
	})

	buildQRURL := func(host string, extraHosts []string, port int, tok, dev string) string {
		escName := strings.ReplaceAll(url.QueryEscape(dev), "+", "%20")
		qr := fmt.Sprintf("lumelink://pair?host=%s&port=%d&token=%s&name=%s&platform=windows",
			host, port, tok, escName)
		if len(extraHosts) > 0 {
			if len(extraHosts) > 3 {
				extraHosts = extraHosts[:3]
			}
			qr += "&hosts=" + strings.Join(extraHosts, ",")
		}
		return qr
	}

	mux.HandleFunc("/api/pair-info", func(w http.ResponseWriter, r *http.Request) {
		ips := detectLANIPs()
		freshIP := ips[0]
		var extras []string
		if len(ips) > 1 {
			extras = ips[1:]
		}
		a.mu.Lock()
		if freshIP != "" && freshIP != "127.0.0.1" {
			a.pairHost = freshIP
		}
		host, port, tok, dev := a.pairHost, a.pairPort, a.pairToken, a.deviceName
		paired, uname := a.state.Paired, a.state.UserName
		a.mu.Unlock()
		qr := buildQRURL(host, extras, port, tok, dev)
		writeJSON(w, map[string]any{
			"qrUrl":      qr,
			"host":       host,
			"port":       port,
			"token":      tok,
			"deviceName": dev,
			"paired":     paired,
			"userName":   uname,
		})
	})

	mux.HandleFunc("/api/pair-qr.png", func(w http.ResponseWriter, r *http.Request) {
		ips := detectLANIPs()
		freshIP := ips[0]
		var extras []string
		if len(ips) > 1 {
			extras = ips[1:]
		}
		a.mu.Lock()
		if freshIP != "" && freshIP != "127.0.0.1" {
			a.pairHost = freshIP
		}
		qr := buildQRURL(a.pairHost, extras, a.pairPort, a.pairToken, a.deviceName)
		a.mu.Unlock()
		pngBytes, err := qrcode.Encode(qr, qrcode.Medium, 280)
		if err != nil {
			http.Error(w, err.Error(), 500)
			return
		}
		w.Header().Set("Content-Type", "image/png")
		w.Header().Set("Cache-Control", "no-store")
		_, _ = w.Write(pngBytes)
	})

	mux.HandleFunc("/api/events", func(w http.ResponseWriter, r *http.Request) {
		w.Header().Set("Content-Type", "text/event-stream")
		w.Header().Set("Cache-Control", "no-cache")
		w.Header().Set("Connection", "keep-alive")
		flusher, ok := w.(http.Flusher)
		if !ok {
			http.Error(w, "SSE unsupported", 500)
			return
		}
		ch := make(chan string, 16)
		a.mu.Lock()
		a.sseClients[ch] = struct{}{}
		a.mu.Unlock()
		defer func() {
			a.mu.Lock()
			delete(a.sseClients, ch)
			a.mu.Unlock()
		}()
		fmt.Fprintf(w, "event: ready\ndata: {\"ok\":true}\n\n")
		flusher.Flush()
		for {
			select {
			case <-r.Context().Done():
				return
			case msg := <-ch:
				fmt.Fprint(w, msg)
				flusher.Flush()
			}
		}
	})

	mux.HandleFunc("/api/state", func(w http.ResponseWriter, r *http.Request) {
		if r.Method == http.MethodGet {
			a.mu.RLock()
			st := a.state
			a.mu.RUnlock()
			writeJSON(w, st)
			return
		}
		if r.Method == http.MethodPost {
			var incoming AccountState
			if err := json.NewDecoder(io.LimitReader(r.Body, 8*1024*1024)).Decode(&incoming); err != nil {
				http.Error(w, err.Error(), 400)
				return
			}
			a.mu.Lock()
			a.state = incoming
			a.saveStateLocked()
			a.mu.Unlock()
			writeJSON(w, map[string]any{"ok": true})
			return
		}
		http.Error(w, "Method not allowed", 405)
	})

	mux.HandleFunc("/api/search", func(w http.ResponseWriter, r *http.Request) {
		q := strings.TrimSpace(r.URL.Query().Get("q"))
		if q == "" {
			writeJSON(w, []Track{})
			return
		}
		ytm := a.searchYTMusic(q, 24)
		if len(ytm) < 8 {
			it := a.searchITunes(q, 20)
			seen := map[string]bool{}
			for _, t := range ytm {
				seen[trackFingerprint(t.Title, t.Artist)] = true
			}
			for _, t := range it {
				if !seen[trackFingerprint(t.Title, t.Artist)] {
					ytm = append(ytm, t)
				}
			}
		}
		writeJSON(w, ytm)
	})

	mux.HandleFunc("/api/charts", func(w http.ResponseWriter, r *http.Request) {
		country := r.URL.Query().Get("country")
		if country == "" {
			country = "br"
		}
		tracks := a.fetchAppleChart(country, 0, 50)
		writeJSON(w, map[string]any{"country": country, "tracks": tracks})
	})

	mux.HandleFunc("/api/genre", func(w http.ResponseWriter, r *http.Request) {
		gid := r.URL.Query().Get("id")
		sub := r.URL.Query().Get("sub")
		if sub == "" {
			sub = "all"
		}
		genreIDs := map[string]int{
			"sertanejo": 1228, "funk_br": 1229, "pagode": 1226, "mpb": 1225,
			"forro": 1223, "pop": 14, "rock": 21, "hiphop": 18, "rnb": 15,
			"electronic": 7, "country": 6, "latin": 12, "jazz": 11, "gospel": 22,
		}
		tracks := a.fetchAppleChart("br", genreIDs[gid], 40)
		if gid == "sertanejo" && sub != "all" {
			filtered := []Track{}
			for _, t := range tracks {
				if classifySertanejo(t) == sub {
					filtered = append(filtered, t)
				}
			}
			if len(filtered) < 12 {
				q := "modao sertanejo raiz classicos"
				if sub == "universitario" {
					q = "sertanejo universitario sucessos 2025 2026"
				}
				extra := a.searchYTMusic(q, 25)
				seen := map[string]bool{}
				for _, t := range filtered {
					seen[trackFingerprint(t.Title, t.Artist)] = true
				}
				for _, t := range extra {
					if classifySertanejo(t) == sub && !seen[trackFingerprint(t.Title, t.Artist)] {
						seen[trackFingerprint(t.Title, t.Artist)] = true
						filtered = append(filtered, t)
					}
				}
			}
			tracks = filtered
		}
		writeJSON(w, map[string]any{"id": gid, "sub": sub, "tracks": tracks})
	})

	// Lume DNA — Descoberta Inédita Personalizada (zero músicas já reproduzidas na conta!)
	mux.HandleFunc("/api/dna", func(w http.ResponseWriter, r *http.Request) {
		filter := r.URL.Query().Get("filter")
		if filter == "" {
			filter = "all"
		}
		seed, _ := strconv.Atoi(r.URL.Query().Get("seed"))

		a.mu.RLock()
		playedSet := map[string]bool{}
		for _, fp := range a.state.PlayedFingerprints {
			playedSet[fp] = true
		}
		for id, cnt := range a.state.PlayCounts {
			if cnt > 0 {
				if tr, ok := a.state.TracksByID[id]; ok {
					playedSet[trackFingerprint(tr.Title, tr.Artist)] = true
				}
			}
		}
		for _, id := range a.state.RecentIDs {
			if tr, ok := a.state.TracksByID[id]; ok {
				playedSet[trackFingerprint(tr.Title, tr.Artist)] = true
			}
		}
		favArts := map[string]bool{}
		for _, id := range a.state.FavoriteIDs {
			if tr, ok := a.state.TracksByID[id]; ok {
				favArts[normalizeText(mainArtist(tr.Artist))] = true
			}
		}
		a.mu.RUnlock()

		// Calcula afinidade dinâmica pelos artistas mais ouvidos/curtidos na conta (funciona para QUALQUER estilo!)
		a.mu.RLock()
		artistWeights := map[string]struct {
			display string
			score   float64
		}{}
		addArtW := func(raw string, w float64) {
			disp := strings.TrimSpace(mainArtist(raw))
			k := normalizeText(disp)
			if len(k) < 2 {
				return
			}
			cur := artistWeights[k]
			if cur.display == "" {
				cur.display = disp
			}
			cur.score += w
			artistWeights[k] = cur
		}
		for id, cnt := range a.state.PlayCounts {
			if cnt > 0 {
				if tr, ok := a.state.TracksByID[id]; ok {
					w := float64(cnt)
					if w > 20 {
						w = 20
					}
					addArtW(tr.Artist, w*1.5)
				}
			}
		}
		for _, id := range a.state.FavoriteIDs {
			if tr, ok := a.state.TracksByID[id]; ok {
				addArtW(tr.Artist, 4.0)
			}
		}
		for _, id := range a.state.RecentIDs {
			if tr, ok := a.state.TracksByID[id]; ok {
				addArtW(tr.Artist, 2.0)
			}
		}
		for _, fa := range a.state.FollowedArtists {
			addArtW(fa, 5.0)
		}
		a.mu.RUnlock()

		type artRank struct {
			display string
			score   float64
		}
		rankedArts := make([]artRank, 0, len(artistWeights))
		for _, v := range artistWeights {
			rankedArts = append(rankedArts, artRank{display: v.display, score: v.score})
		}
		sort.Slice(rankedArts, func(i, j int) bool { return rankedArts[i].score > rankedArts[j].score })

		querySets := map[string][]string{
			"sertanejo_modao": {"chitaozinho xororo zeze di camargo bruno marrone modao", "milionario jose rico trio parada dura tiao carreiro", "leandro leonardo matogrosso mathias gian giovani modao", "rionegro solimoes cesar menotti eduardo costa modao"},
			"sertanejo_univ":  {"jorge mateus henrique juliano gusttavo lima sertanejo", "marilia mendonca ze neto cristiano maiara maraisa sertanejo", "ana castela hugo guilherme murilo huff lauana prado sertanejo", "matheus kauan gustavo mioto guilherme benuto sertanejo"},
			"reggae":          {"natiruts maneva planta e raiz reggae brasil", "armandinho ponto de equilibrio chimarruts reggae", "bob marley peter tosh steel pulse reggae roots", "cidade negra edson gomes tribo de jah maskavo reggae", "soja sticky fingers damian marley reggae"},
			"funk_br":         {"mc hariel mc ryan sp mc ig funk", "mc poze do rodo mc cabelinho mc paiva funk", "mc livinho mc kevin mc pedrinho funk", "mc davi mc don juan mc daniel funk brasil"},
			"pagode":          {"grupo menos e mais ferrugem sorriso maroto pagode", "pericles thiaguinho turma do pagode samba", "exaltasamba revelacao pixote pagode raiz", "dilsinho belo jeito moleque pagode"},
			"mpb":             {"djavan caetano veloso chico buarque mpb", "elis regina marisa monte milton nascimento mpb", "seu jorge tim maia gilberto gil mpb", "tom jobim vinicius de moraes bossa nova"},
			"forro":           {"joao gomes nattan mari fernandez piseiro forro", "wesley safadao xand aviao tarcisio do acordeon forro", "calcinha preta limao com mel forro das antigas", "falamansa luiz gonzaga dominguinhos forro pe de serra"},
			"gospel":          {"gabriela rocha aline barros fernandinho louvor gospel", "morada isaias saad casa worship gospel brasil", "thalles roberto anderson freire midian lima louvor"},
			"rock":            {"queen pink floyd led zeppelin classic rock", "nirvana foo fighters red hot chili peppers rock", "legiao urbana charlie brown jr capital inicial rock nacional", "engenheiros do hawaii paralamas titas cpm 22 rock brasil"},
			"pop":             {"dua lipa billie eilish olivia rodrigo pop", "taylor swift sabrina carpenter ariana grande pop", "ed sheeran harry styles shawn mendes pop"},
			"hiphop":          {"kendrick lamar drake j cole hip hop rap", "eminem 50 cent tupac snoop dogg rap", "racionais mcs emicida djonga bk rap nacional"},
			"eletronica":      {"alok vintage culture mochakk house electronic", "calvin harris david guetta martin garrix edm", "tiesto avicii kygo melodic house electronic"},
			"electronic":      {"alok vintage culture mochakk house electronic", "calvin harris david guetta martin garrix edm", "tiesto avicii kygo melodic house electronic"},
			"rnb":             {"sza frank ocean daniel caesar r&b soul", "the weeknd usher alicia keys r&b", "summer walker giveon brent faiyaz r&b", "bryson tiller khalid h.e.r. neo soul r&b"},
			"latina":          {"bad bunny karol g feid reggaeton", "j balvin maluma rauw alejandro reggaeton", "daddy yankee ozuna nicky jam reggaeton"},
			"kpop":            {"bts blackpink stray kids kpop", "newjeans seventeen aespa twice kpop", "ive le sserafim txt enhypen kpop"},
			"metal":           {"metallica iron maiden megadeth heavy metal", "slipknot system of a down korn metal", "sepultura angra avenged sevenfold metal"},
			"indie":           {"arctic monkeys tame impala the neighbourhood indie", "lana del rey cigarettes after sex mac demarco indie", "clairo mitski phoebe bridgers indie pop"},
			"jazz":            {"miles davis john coltrane chet baker jazz", "ella fitzgerald louis armstrong billie holiday jazz", "frank sinatra nina simone norah jones jazz"},
			"classica":        {"beethoven mozart chopin classical piano", "vivaldi bach tchaikovsky classical orchestra", "ludovico einaudi max richter piano"},
			"country":         {"morgan wallen luke combs chris stapleton country", "zach bryan tyler childers jelly roll country", "shania twain alan jackson george strait country", "johnny cash dolly parton willie nelson country"},
			"soundtrack":      {"hans zimmer john williams movie soundtrack", "joe hisaishi ramin djawadi epic score", "hiroyuki sawano yoko shimomura anime game ost"},
		}

		// Lume GenreLock (Windows): detecta gênero conhecido para impedir vazamentos entre estilos!
		genreHints := []struct {
			id  string
			kws []string
		}{
			{"reggae", []string{"bob marley", "natiruts", "maneva", "planta e raiz", "armandinho", "ponto de equilibrio", "cidade negra", "chimarruts", "edson gomes", "tribo de jah", "maskavo", "soja", "sublime", "ub40", "damian marley", "stephen marley", "peter tosh", "steel pulse", "sticky fingers", "reggae"}},
			{"funk_br", []string{"mc ", "anitta", "ludmilla", "hariel", "ryan sp", "livinho", "pedrinho", "poze", "cabelinho", "baile funk", "mandela"}},
			{"pagode", []string{"menos e mais", "ferrugem", "pericles", "sorriso maroto", "turma do pagode", "exaltasamba", "belo", "thiaguinho", "dilsinho", "zeca pagodinho", "revelacao", "pixote", "pagode", "samba"}},
			{"forro", []string{"joao gomes", "nattan", "mari fernandez", "wesley safadao", "xand aviao", "falamansa", "calcinha preta", "luiz gonzaga", "dominguinhos", "baroes da pisadinha", "forro", "piseiro"}},
			{"gospel", []string{"gabriela rocha", "aline barros", "fernandinho", "morada", "isaias saad", "casa worship", "thalles roberto", "anderson freire", "gospel", "louvor", "worship"}},
			{"mpb", []string{"djavan", "caetano veloso", "chico buarque", "gilberto gil", "elis regina", "marisa monte", "seu jorge", "tim maia", "milton nascimento", "tom jobim", "anavitoria", "mpb", "bossa nova"}},
			{"rock", []string{"queen", "pink floyd", "led zeppelin", "nirvana", "foo fighters", "red hot chili", "linkin park", "legiao urbana", "charlie brown", "capital inicial", "engenheiros do hawaii", "paralamas", "titas", "cpm 22", "rock"}},
			{"metal", []string{"metallica", "iron maiden", "slipknot", "system of a down", "megadeth", "black sabbath", "sepultura", "angra", "korn", "deftones", "heavy metal", "thrash metal"}},
			{"hiphop", []string{"eminem", "drake", "kendrick lamar", "travis scott", "tupac", "2pac", "50 cent", "snoop dogg", "racionais", "emicida", "djonga", "criolo", "sabotage", "filipe ret", "l7nnon", "hip hop", "rap"}},
			{"eletronica", []string{"alok", "vintage culture", "calvin harris", "david guetta", "martin garrix", "tiesto", "avicii", "skrillex", "daft punk", "kygo", "mochakk", "fred again", "edm", "deep house", "tech house", "techno", "trance", "phonk", "remix"}},
			{"rnb", []string{"the weeknd", "sza", "frank ocean", "alicia keys", "usher", "chris brown", "beyonce", "daniel caesar", "h.e.r.", "summer walker", "giveon", "brent faiyaz", "bryson tiller", "khalid", "jhene aiko", "victoria monet", "miguel", "erykah badu", "mary j blige", "kehlani", "partynextdoor", "r&b", "rnb", "neo soul"}},
			{"disco_funk", []string{"kool & the gang", "kool and the gang", "earth wind", "bee gees", "donna summer", "gloria gaynor", "rick james", "commodores", "disco"}},
			{"pop", []string{"taylor swift", "dua lipa", "billie eilish", "ariana grande", "justin bieber", "ed sheeran", "harry styles", "olivia rodrigo", "sabrina carpenter", "lady gaga", "katy perry"}},
			{"latina", []string{"bad bunny", "karol g", "j balvin", "maluma", "feid", "daddy yankee", "ozuna", "rauw alejandro", "shakira", "peso pluma", "reggaeton", "bachata"}},
			{"kpop", []string{"bts", "blackpink", "stray kids", "twice", "newjeans", "seventeen", "aespa", "exo", "jung kook", "k-pop", "kpop"}},
			{"indie", []string{"arctic monkeys", "tame impala", "lana del rey", "the neighbourhood", "cigarettes after sex", "mac demarco", "clairo", "mitski", "phoebe bridgers"}},
			{"jazz", []string{"miles davis", "john coltrane", "frank sinatra", "ella fitzgerald", "louis armstrong", "chet baker", "nina simone", "norah jones", "jazz"}},
			{"classica", []string{"beethoven", "mozart", "chopin", "bach", "vivaldi", "tchaikovsky", "debussy", "ludovico einaudi", "max richter", "symphony", "sinfonia", "concerto"}},
			{"country", []string{"morgan wallen", "luke combs", "chris stapleton", "zach bryan", "shania twain", "johnny cash", "dolly parton", "carrie underwood", "alan jackson", "george strait", "country", "nashville", "cowboy"}},
			{"soundtrack", []string{"hans zimmer", "john williams", "joe hisaishi", "ramin djawadi", "hiroyuki sawano", "soundtrack", "ost"}},
		}
		detectGenre := func(tr Track) string {
			art := normalizeText(tr.Artist)
			comb := normalizeText(tr.Artist + " " + tr.Title + " " + tr.Album)
			if strings.Contains(comb, "sertanejo") || strings.Contains(comb, "modao") || strings.Contains(comb, "moda de viola") {
				return "sertanejo"
			}
			for _, m := range []string{"chitaozinho", "xororo", "zeze di camargo", "bruno marrone", "milionario", "jose rico", "trio parada dura", "tiao carreiro", "leandro leonardo", "eduardo costa", "jorge mateus", "henrique juliano", "gusttavo lima", "marilia mendonca", "ze neto", "maiara maraisa", "matheus kauan", "ana castela", "hugo guilherme", "murilo huff", "lauana prado", "gustavo mioto", "luan santana"} {
				if strings.Contains(art, m) {
					return "sertanejo"
				}
			}
			for _, h := range genreHints {
				for _, kw := range h.kws {
					if strings.HasSuffix(kw, " ") {
						if strings.HasPrefix(art, kw) || strings.Contains(art, " "+kw) {
							return h.id
						}
					} else if strings.Contains(art, kw) || strings.Contains(comb, kw) {
						return h.id
					}
				}
			}
			return ""
		}

		badgeLabels := map[string]string{
			"sertanejo_modao": "Modão & Raiz",
			"sertanejo_univ":  "Sertanejo Universitário",
			"reggae":          "Reggae",
			"funk_br":         "Funk & Trap BR",
			"pagode":          "Pagode & Samba",
			"mpb":             "MPB & Bossa",
			"forro":           "Forró & Piseiro",
			"gospel":          "Gospel & Louvor",
			"rock":            "Rock",
			"pop":             "Pop",
			"hiphop":          "Hip-Hop & Rap",
			"eletronica":      "Eletrônica & Dance",
			"electronic":      "Eletrônica & Dance",
			"rnb":             "R&B & Soul",
			"latina":          "Latina & Reggaeton",
			"kpop":            "K-Pop",
			"metal":           "Metal",
			"indie":           "Indie & Alternativo",
			"jazz":            "Jazz & Blues",
			"classica":        "Clássica",
			"country":         "Country",
			"soundtrack":      "Trilhas & Games",
		}

		var queries []string
		customStyle := strings.TrimSpace(r.URL.Query().Get("style"))
		if customStyle != "" {
			queries = []string{
				customStyle + " melhores musicas descobertas",
				customStyle + " novidades 2025 2026",
				customStyle + " classicos lado b",
			}
		} else if qs, ok := querySets[filter]; ok {
			start := seed % len(qs)
			for i := 0; i < len(qs) && i < 3; i++ {
				queries = append(queries, qs[(start+i)%len(qs)])
			}
		} else if filter != "all" {
			queries = []string{filter + " melhores musicas descobertas", filter + " novidades"}
		} else {
			// "all" -> mistura dinâmica pelos artistas mais ouvidos da conta (funciona para QUALQUER estilo!) + gêneros variados
			for i := 0; i < len(rankedArts) && len(queries) < 2; i++ {
				art := rankedArts[(seed+i)%len(rankedArts)].display
				if (seed+i)%2 == 0 {
					queries = append(queries, "musicas parecidas com "+art)
				} else {
					queries = append(queries, art+" melhores musicas lado b")
				}
			}
			allKeys := []string{"reggae", "sertanejo_modao", "sertanejo_univ", "funk_br", "pop", "rock", "pagode", "mpb", "forro", "gospel", "rnb", "eletronica"}
			for i := 0; len(queries) < 4; i++ {
				k := allKeys[(seed+i)%len(allKeys)]
				qs := querySets[k]
				queries = append(queries, qs[seed%len(qs)])
			}
		}

		type dnaItem struct {
			Track  Track  `json:"track"`
			Badge  string `json:"badge"`
			Reason string `json:"reason"`
		}
		pool := []Track{}
		for i, q := range queries {
			if i >= 4 {
				break
			}
			pool = append(pool, a.searchYTMusic(q, 18)...)
		}

		seen := map[string]bool{}
		artCount := map[string]int{}
		type scored struct {
			item  dnaItem
			score float64
		}
		var ranked []scored
		for idx, tr := range pool {
			if tr.Duration > 720 {
				continue
			}
			fp := trackFingerprint(tr.Title, tr.Artist)
			if playedSet[fp] || seen[fp] {
				continue
			}
			seen[fp] = true

			badge := "Mix Lume DNA"
			exactGenre := false
			if customStyle != "" {
				badge = customStyle
			} else if filter == "sertanejo_modao" {
				if det := detectGenre(tr); det != "" && det != "sertanejo" {
					continue
				}
				if classifySertanejo(tr) != "modao" {
					continue
				}
				badge = "Modão & Raiz"
				exactGenre = true
			} else if filter == "sertanejo_univ" {
				if det := detectGenre(tr); det != "" && det != "sertanejo" {
					continue
				}
				if classifySertanejo(tr) != "universitario" {
					continue
				}
				badge = "Sertanejo Universitário"
				exactGenre = true
			} else if filter != "all" {
				normF := filter
				if normF == "electronic" {
					normF = "eletronica"
				} else if normF == "latin" {
					normF = "latina"
				}
				det := detectGenre(tr)
				// TRAVA RIGOROSA DE ESTILO (Lume GenreLock): bloqueia vazamento de outros gêneros!
				if det != "" && det != normF {
					continue
				}
				if det == normF {
					exactGenre = true
				}
				if lbl, ok := badgeLabels[filter]; ok {
					badge = lbl
				} else {
					badge = filter
				}
			} else if classifySertanejo(tr) == "modao" {
				badge = "Modão & Raiz"
			}

			ma := normalizeText(mainArtist(tr.Artist))
			if artCount[ma] >= 2 {
				continue
			}
			artCount[ma]++

			sc := 1.0 + math.Mod(float64(len(fp)*17+seed*31+idx*7), 100.0)/100.0
			if exactGenre {
				sc += 4.0
			}
			reason := fmt.Sprintf("Inédita · Trava %s", badge)
			if filter == "all" && customStyle == "" {
				reason = fmt.Sprintf("Inédita · Mix %s", badge)
			}
			if favArts[ma] {
				sc += 3.5
				reason = fmt.Sprintf("Inédita de %s · %s", mainArtist(tr.Artist), badge)
			}
			ranked = append(ranked, scored{item: dnaItem{Track: tr, Badge: badge, Reason: reason}, score: sc})
		}
		sort.Slice(ranked, func(i, j int) bool { return ranked[i].score > ranked[j].score })
		out := make([]dnaItem, 0, 24)
		for i := 0; i < len(ranked) && i < 24; i++ {
			out = append(out, ranked[i].item)
		}
		writeJSON(w, out)
	})

	// Proxy de Áudio com suporte completo a Range + auto-cura em 403 + fallback offline local!
	mux.HandleFunc("/api/stream", func(w http.ResponseWriter, r *http.Request) {
		trackID := r.URL.Query().Get("id")
		vid := r.URL.Query().Get("videoId")
		title := r.URL.Query().Get("title")
		artist := r.URL.Query().Get("artist")
		forceRetry := r.URL.Query().Get("retry") == "1"

		// 1) Se estiver baixada offline no PC, serve direto do disco (0ms!)
		if trackID != "" && !forceRetry {
			localPath := a.offlineFile(trackID)
			if st, err := os.Stat(localPath); err == nil && st.Size() > 4096 {
				http.ServeFile(w, r, localPath)
				return
			}
		}

		// 2) Rádio ao vivo ou Podcast direto (URL HTTP/HTTPS)
		if strings.HasPrefix(vid, "radio:") || strings.HasPrefix(vid, "podcast:") {
			direct := strings.TrimPrefix(strings.TrimPrefix(vid, "radio:"), "podcast:")
			a.proxyMediaURL(w, r, direct, map[string]string{"User-Agent": "LumeMusic/" + appVersion + " (Windows)"})
			return
		}

		// 3) Resolve videoId se não veio preenchido
		if len(vid) != 11 && title != "" {
			vid = a.resolveVideoID(title, artist)
		}
		if vid == "" {
			http.Error(w, "videoId não encontrado", 404)
			return
		}
		if forceRetry {
			a.reportStreamFailed(vid, "")
		}
		rs, err := a.resolveStream(vid, forceRetry)
		if err != nil {
			http.Error(w, err.Error(), 502)
			return
		}
		a.proxyResolvedStream(w, r, vid, rs)
	})

	// Verificação de atualização: consulta SOMENTE o painel (nunca GitHub/version.json direto).
	mux.HandleFunc("/api/app/update", func(w http.ResponseWriter, r *http.Request) {
		if r.Method != http.MethodGet {
			http.Error(w, "GET required", 405)
			return
		}
		u := fmt.Sprintf("%s/api/app/update?platform=windows&build=%d&app=%s",
			panelAPIBase, appBuild, url.QueryEscape(appVersion))
		req, err := http.NewRequestWithContext(r.Context(), "GET", u, nil)
		if err != nil {
			writeJSON(w, map[string]any{"ok": false, "available": false, "offline": true, "currentVersion": appVersion, "currentBuild": appBuild})
			return
		}
		req.Header.Set("User-Agent", "LumeMusic/"+appVersion+" (Windows)")
		client := newHTTPClient(10 * time.Second)
		resp, err := client.Do(req)
		if err != nil {
			writeJSON(w, map[string]any{"ok": false, "available": false, "offline": true, "currentVersion": appVersion, "currentBuild": appBuild})
			return
		}
		body, _ := io.ReadAll(io.LimitReader(resp.Body, 128*1024))
		resp.Body.Close()
		if resp.StatusCode != 200 {
			// Se o painel ainda não tiver a plataforma windows cadastrada (400), responde sem incomodar o usuário.
			writeJSON(w, map[string]any{"ok": true, "available": false, "currentVersion": appVersion, "currentBuild": appBuild})
			return
		}
		var doc struct {
			OK          bool   `json:"ok"`
			Available   bool   `json:"available"`
			Build       int    `json:"build"`
			VersionName string `json:"versionName"`
			URL         string `json:"url"`
			Notes       string `json:"notes"`
			Mandatory   bool   `json:"mandatory"`
			PublishedAt int64  `json:"publishedAt"`
		}
		if json.Unmarshal(body, &doc) != nil || !doc.OK {
			writeJSON(w, map[string]any{"ok": false, "available": false, "offline": true, "currentVersion": appVersion, "currentBuild": appBuild})
			return
		}
		isNewer := doc.Available && strings.HasPrefix(doc.URL, "https://") &&
			((doc.Build > 0 && doc.Build > appBuild) || compareSemver(doc.VersionName, appVersion) > 0)
		if !isNewer {
			writeJSON(w, map[string]any{"ok": true, "available": false, "currentVersion": appVersion, "currentBuild": appBuild})
			return
		}
		verName := strings.TrimSpace(doc.VersionName)
		if verName == "" {
			verName = strconv.Itoa(doc.Build)
		}
		writeJSON(w, map[string]any{
			"ok":             true,
			"available":      true,
			"currentVersion": appVersion,
			"currentBuild":   appBuild,
			"build":          doc.Build,
			"versionName":    verName,
			"url":            doc.URL,
			"notes":          strings.TrimSpace(doc.Notes),
			"mandatory":      doc.Mandatory,
			"publishedAt":    doc.PublishedAt,
		})
	})

	// Baixa e executa o instalador oficial (ou abre o link HTTPS no navegador como plano B).
	mux.HandleFunc("/api/app/update/install", func(w http.ResponseWriter, r *http.Request) {
		if r.Method != http.MethodPost {
			http.Error(w, "POST required", 405)
			return
		}
		var body struct {
			URL         string `json:"url"`
			OpenBrowser bool   `json:"openBrowser"`
		}
		if err := json.NewDecoder(io.LimitReader(r.Body, 8192)).Decode(&body); err != nil {
			http.Error(w, "Payload inválido", 400)
			return
		}
		rawURL := strings.TrimSpace(body.URL)
		parsed, err := url.Parse(rawURL)
		if err != nil || parsed.Scheme != "https" || parsed.Host == "" {
			http.Error(w, "URL de atualização inválida", 400)
			return
		}
		if body.OpenBrowser || !strings.HasSuffix(strings.ToLower(parsed.Path), ".exe") {
			if err := openExternalURL(rawURL); err != nil {
				http.Error(w, err.Error(), 500)
				return
			}
			writeJSON(w, map[string]any{"ok": true, "openedBrowser": true})
			return
		}
		dest := filepath.Join(os.TempDir(), "Lume-Music-Atualizacao.exe")
		if err := runFetchDep(rawURL, dest); err != nil {
			http.Error(w, "Falha ao baixar atualização: "+err.Error(), 502)
			return
		}
		if err := launchInstallerFile(dest); err != nil {
			_ = openExternalURL(rawURL)
			writeJSON(w, map[string]any{"ok": true, "openedBrowser": true})
			return
		}
		writeJSON(w, map[string]any{"ok": true, "launched": true})
	})

	// Download offline para disco no Windows (%LOCALAPPDATA%\LumeMusic\offline\)
	mux.HandleFunc("/api/download", func(w http.ResponseWriter, r *http.Request) {
		if r.Method != http.MethodPost {
			http.Error(w, "POST required", 405)
			return
		}
		var tr Track
		if err := json.NewDecoder(r.Body).Decode(&tr); err != nil {
			http.Error(w, err.Error(), 400)
			return
		}
		vid := tr.VideoID
		if vid == "" {
			vid = a.resolveVideoID(tr.Title, tr.Artist)
		}
		if vid == "" {
			http.Error(w, "Áudio não encontrado", 404)
			return
		}
		rs, err := a.resolveStream(vid, false)
		if err != nil {
			http.Error(w, err.Error(), 502)
			return
		}
		var resp *http.Response
		for attempt := 0; attempt < 2; attempt++ {
			req, _ := http.NewRequest("GET", rs.URL, nil)
			for k, v := range rs.Headers {
				req.Header.Set(k, v)
			}
			req.Header.Set("Range", "bytes=0-")
			resp, err = newHTTPClient(120 * time.Second).Do(req)
			if err == nil && (resp.StatusCode == 200 || resp.StatusCode == 206) {
				break
			}
			if resp != nil {
				resp.Body.Close()
			}
			a.reportStreamFailed(vid, rs.ClientID)
			rs, err = a.resolveStream(vid, true)
			if err != nil {
				http.Error(w, err.Error(), 502)
				return
			}
		}
		if err != nil || resp == nil || (resp.StatusCode != 200 && resp.StatusCode != 206) {
			http.Error(w, "Não foi possível baixar este áudio agora", 502)
			return
		}
		defer resp.Body.Close()
		dst := a.offlineFile(tr.ID)
		f, err := os.Create(dst)
		if err != nil {
			http.Error(w, err.Error(), 500)
			return
		}
		written, err := io.Copy(f, resp.Body)
		f.Close()
		if err != nil || written < 4096 {
			_ = os.Remove(dst)
			http.Error(w, "Download incompleto", 502)
			return
		}
		a.mu.Lock()
		tr.VideoID = vid
		a.state.TracksByID[tr.ID] = tr
		exists := false
		for _, id := range a.state.DownloadedIDs {
			if id == tr.ID {
				exists = true
				break
			}
		}
		if !exists {
			a.state.DownloadedIDs = append([]string{tr.ID}, a.state.DownloadedIDs...)
		}
		a.saveStateLocked()
		a.mu.Unlock()
		writeJSON(w, map[string]any{"ok": true, "id": tr.ID})
	})

	// Letras sincronizadas (LRCLIB) + tradução opcional
	mux.HandleFunc("/api/lyrics", func(w http.ResponseWriter, r *http.Request) {
		title := r.URL.Query().Get("title")
		artist := mainArtist(r.URL.Query().Get("artist"))
		u := fmt.Sprintf("https://lrclib.net/api/get?track_name=%s&artist_name=%s", url.QueryEscape(title), url.QueryEscape(artist))
		resp, err := a.httpClient.Get(u)
		if err != nil || resp.StatusCode != 200 {
			if resp != nil {
				resp.Body.Close()
			}
			// fallback search
			su := fmt.Sprintf("https://lrclib.net/api/search?q=%s", url.QueryEscape(title+" "+artist))
			sr, err2 := a.httpClient.Get(su)
			if err2 != nil {
				writeJSON(w, map[string]any{"found": false})
				return
			}
			defer sr.Body.Close()
			var arr []map[string]any
			if json.NewDecoder(sr.Body).Decode(&arr) == nil && len(arr) > 0 {
				arr[0]["found"] = true
				writeJSON(w, arr[0])
				return
			}
			writeJSON(w, map[string]any{"found": false})
			return
		}
		defer resp.Body.Close()
		var doc map[string]any
		_ = json.NewDecoder(resp.Body).Decode(&doc)
		doc["found"] = true
		writeJSON(w, doc)
	})

	// Rádios Ao Vivo (Radio Browser API)
	mux.HandleFunc("/api/radios", func(w http.ResponseWriter, r *http.Request) {
		country := r.URL.Query().Get("country")
		if country == "" {
			country = "BR"
		}
		tag := r.URL.Query().Get("tag")
		u := fmt.Sprintf("https://de1.api.radio-browser.info/json/stations/search?countrycode=%s&hidebroken=true&order=clickcount&reverse=true&limit=36", url.QueryEscape(country))
		if tag != "" {
			u += "&tag=" + url.QueryEscape(tag)
		}
		req, _ := http.NewRequest("GET", u, nil)
		req.Header.Set("User-Agent", "LumeMusic/"+appVersion+" (Windows)")
		resp, err := a.httpClient.Do(req)
		if err != nil {
			writeJSON(w, []any{})
			return
		}
		defer resp.Body.Close()
		var stations []map[string]any
		_ = json.NewDecoder(resp.Body).Decode(&stations)
		writeJSON(w, stations)
	})

	// Podcasts (Apple Podcasts Search + RSS Episodes)
	mux.HandleFunc("/api/podcasts", func(w http.ResponseWriter, r *http.Request) {
		q := r.URL.Query().Get("q")
		if q == "" {
			q = "brasil"
		}
		feedURL := r.URL.Query().Get("feed")
		if feedURL != "" {
			writeJSON(w, a.fetchPodcastEpisodes(feedURL))
			return
		}
		u := fmt.Sprintf("https://itunes.apple.com/search?term=%s&media=podcast&entity=podcast&limit=20&country=BR", url.QueryEscape(q))
		resp, err := a.httpClient.Get(u)
		if err != nil {
			writeJSON(w, []any{})
			return
		}
		defer resp.Body.Close()
		var parsed struct {
			Results []map[string]any `json:"results"`
		}
		_ = json.NewDecoder(resp.Body).Decode(&parsed)
		writeJSON(w, parsed.Results)
	})
}

type PodcastEpisodeTrack struct {
	Track
	PubTimestamp  int64 `json:"pubTimestamp,omitempty"`
	EpisodeNumber int   `json:"episodeNumber,omitempty"`
	SeasonNumber  int   `json:"seasonNumber,omitempty"`
	FeedIndex     int   `json:"feedIndex"`
	SerialFeed    bool  `json:"serialFeed,omitempty"`
}

func parseRSSPubDate(raw string) (int64, string) {
	s := strings.TrimSpace(raw)
	if s == "" {
		return 0, ""
	}
	layouts := []string{
		time.RFC1123Z,
		time.RFC1123,
		"Mon, 2 Jan 2006 15:04:05 -0700",
		"Mon, 2 Jan 2006 15:04:05 MST",
		"2 Jan 2006 15:04:05 -0700",
		"2 Jan 2006 15:04:05 MST",
		time.RFC3339,
	}
	for _, layout := range layouts {
		if t, err := time.Parse(layout, s); err == nil {
			return t.Unix(), t.Format("02/01/2006")
		}
	}
	return 0, ""
}

func parseRSSDuration(raw string) float64 {
	s := strings.TrimSpace(raw)
	if s == "" {
		return 0
	}
	if v, err := strconv.ParseFloat(s, 64); err == nil && v > 0 {
		return v
	}
	parts := strings.Split(s, ":")
	if len(parts) == 3 {
		h, _ := strconv.ParseFloat(strings.TrimSpace(parts[0]), 64)
		m, _ := strconv.ParseFloat(strings.TrimSpace(parts[1]), 64)
		sec, _ := strconv.ParseFloat(strings.TrimSpace(parts[2]), 64)
		return h*3600 + m*60 + sec
	}
	if len(parts) == 2 {
		m, _ := strconv.ParseFloat(strings.TrimSpace(parts[0]), 64)
		sec, _ := strconv.ParseFloat(strings.TrimSpace(parts[1]), 64)
		return m*60 + sec
	}
	return 0
}

func (a *App) fetchPodcastEpisodes(feedURL string) []PodcastEpisodeTrack {
	resp, err := a.httpClient.Get(feedURL)
	if err != nil {
		return nil
	}
	defer resp.Body.Close()
	var rss struct {
		Channel struct {
			Title string `xml:"title"`
			Type  string `xml:"http://www.itunes.com/dtds/podcast-1.0.dtd type"`
			Image struct {
				URL string `xml:"url"`
			} `xml:"image"`
			Items []struct {
				Title     string `xml:"title"`
				PubDate   string `xml:"pubDate"`
				Duration  string `xml:"http://www.itunes.com/dtds/podcast-1.0.dtd duration"`
				Episode   string `xml:"http://www.itunes.com/dtds/podcast-1.0.dtd episode"`
				Season    string `xml:"http://www.itunes.com/dtds/podcast-1.0.dtd season"`
				Enclosure struct {
					URL string `xml:"url,attr"`
				} `xml:"enclosure"`
			} `xml:"item"`
		} `xml:"channel"`
	}
	if xml.NewDecoder(io.LimitReader(resp.Body, 4*1024*1024)).Decode(&rss) != nil {
		return nil
	}
	isSerial := strings.EqualFold(strings.TrimSpace(rss.Channel.Type), "serial")
	out := []PodcastEpisodeTrack{}
	for _, it := range rss.Channel.Items {
		if len(out) >= 150 || strings.TrimSpace(it.Enclosure.URL) == "" {
			continue
		}
		ts, pubLabel := parseRSSPubDate(it.PubDate)
		epNum, _ := strconv.Atoi(strings.TrimSpace(it.Episode))
		seasonNum, _ := strconv.Atoi(strings.TrimSpace(it.Season))
		out = append(out, PodcastEpisodeTrack{
			Track: Track{
				ID:            stableTrackID(it.Title, rss.Channel.Title),
				Title:         strings.TrimSpace(it.Title),
				Artist:        strings.TrimSpace(rss.Channel.Title),
				Album:         pubLabel,
				Duration:      parseRSSDuration(it.Duration),
				ArtworkURL:    rss.Channel.Image.URL,
				VideoID:       "podcast:" + strings.TrimSpace(it.Enclosure.URL),
				SourceService: "Podcast",
			},
			PubTimestamp:  ts,
			EpisodeNumber: epNum,
			SeasonNumber:  seasonNum,
			FeedIndex:     len(out),
			SerialFeed:    isSerial,
		})
	}
	return out
}

func (a *App) offlineFile(trackID string) string {
	safe := regexp.MustCompile(`[^A-Za-z0-9_-]`).ReplaceAllString(trackID, "_")
	return filepath.Join(a.offlineDir, safe+".m4a")
}

func compareSemver(a, b string) int {
	parse := func(v string) []int {
		v = strings.TrimSpace(v)
		v = strings.TrimPrefix(strings.TrimPrefix(v, "v"), "V")
		if i := strings.IndexAny(v, "-+"); i >= 0 {
			v = v[:i]
		}
		parts := strings.Split(v, ".")
		out := make([]int, len(parts))
		for i, p := range parts {
			digits := regexp.MustCompile(`[^0-9]`).ReplaceAllString(p, "")
			out[i], _ = strconv.Atoi(digits)
		}
		return out
	}
	pa, pb := parse(a), parse(b)
	n := len(pa)
	if len(pb) > n {
		n = len(pb)
	}
	for i := 0; i < n; i++ {
		da, db := 0, 0
		if i < len(pa) {
			da = pa[i]
		}
		if i < len(pb) {
			db = pb[i]
		}
		if da != db {
			if da < db {
				return -1
			}
			return 1
		}
	}
	return 0
}

func mediaResponse(r *http.Response) bool {
	typ := strings.ToLower(r.Header.Get("Content-Type"))
	return (r.StatusCode == 200 || r.StatusCode == 206) && r.ContentLength != 0 && (typ == "" || strings.HasPrefix(typ, "audio/") || strings.HasPrefix(typ, "video/") || strings.HasPrefix(typ, "application/octet-stream") || strings.HasPrefix(typ, "application/mp4"))
}

func (a *App) proxyResolvedStream(w http.ResponseWriter, r *http.Request, videoID string, rs *ResolvedStream) {
	cur := rs
	method := http.MethodGet
	if r.Method == http.MethodHead {
		method = http.MethodHead
	}
	for attempt := 0; attempt < 2; attempt++ {
		req, err := http.NewRequestWithContext(r.Context(), method, cur.URL, nil)
		if err != nil {
			http.Error(w, err.Error(), 500)
			return
		}
		for k, v := range cur.Headers {
			req.Header.Set(k, v)
		}
		if rng := r.Header.Get("Range"); rng != "" {
			req.Header.Set("Range", rng)
		}
		resp, err := a.streamClient.Do(req)
		if err != nil {
			if r.Context().Err() != nil {
				return
			}
			if attempt < 1 && r.Context().Err() == nil {
				a.reportStreamFailed(videoID, cur.ClientID)
				if nextRS, rerr := a.resolveStream(videoID, true); rerr == nil {
					cur = nextRS
					continue
				}
			}
			http.Error(w, err.Error(), 502)
			return
		}
		if !mediaResponse(resp) && resp.StatusCode != 416 {
			resp.Body.Close()
			if attempt < 1 && r.Context().Err() == nil {
				a.reportStreamFailed(videoID, cur.ClientID)
				if nextRS, rerr := a.resolveStream(videoID, true); rerr == nil {
					cur = nextRS
					continue
				}
			}
			http.Error(w, fmt.Sprintf("stream bloqueado (%d)", resp.StatusCode), 502)
			return
		}
		defer resp.Body.Close()

		for _, h := range []string{"Content-Type", "Content-Length", "Content-Range", "Accept-Ranges"} {
			if val := resp.Header.Get(h); val != "" {
				w.Header().Set(h, val)
			}
		}
		if (w.Header().Get("Content-Type") == "" || strings.HasPrefix(w.Header().Get("Content-Type"), "application/octet-stream")) && cur.MimeType != "" {
			w.Header().Set("Content-Type", cur.MimeType)
		}
		if w.Header().Get("Accept-Ranges") == "" {
			w.Header().Set("Accept-Ranges", "bytes")
		}
		w.Header().Set("Cache-Control", "no-store")
		w.Header().Set("Access-Control-Allow-Origin", "*")
		w.WriteHeader(resp.StatusCode)
		if method != http.MethodHead {
			_, _ = io.Copy(w, resp.Body)
		}
		return
	}
}

func (a *App) proxyMediaURL(w http.ResponseWriter, r *http.Request, target string, headers map[string]string) {
	method := http.MethodGet
	if r.Method == http.MethodHead {
		method = http.MethodHead
	}
	req, err := http.NewRequestWithContext(r.Context(), method, target, nil)
	if err != nil {
		http.Error(w, err.Error(), 500)
		return
	}
	for k, v := range headers {
		req.Header.Set(k, v)
	}
	if rng := r.Header.Get("Range"); rng != "" {
		req.Header.Set("Range", rng)
	}
	resp, err := a.streamClient.Do(req)
	if err != nil {
		http.Error(w, err.Error(), 502)
		return
	}
	defer resp.Body.Close()

	for _, h := range []string{"Content-Type", "Content-Length", "Content-Range", "Accept-Ranges"} {
		if val := resp.Header.Get(h); val != "" {
			w.Header().Set(h, val)
		}
	}
	w.Header().Set("Access-Control-Allow-Origin", "*")
	w.WriteHeader(resp.StatusCode)
	if method != http.MethodHead {
		_, _ = io.Copy(w, resp.Body)
	}
}

// ---------- Lume Link LAN Pairing Receiver (:49821) ----------

func (a *App) startLumeLinkReceiver() {
	ln, err := net.Listen("tcp", "0.0.0.0:49821")
	if err != nil {
		ln, err = net.Listen("tcp", "0.0.0.0:0")
		if err != nil {
			return
		}
	}
	a.mu.Lock()
	a.pairPort = ln.Addr().(*net.TCPAddr).Port
	a.mu.Unlock()

	mux := http.NewServeMux()
	mux.HandleFunc("/lume-link/ping", func(w http.ResponseWriter, r *http.Request) {
		w.Header().Set("Access-Control-Allow-Origin", "*")
		writeJSON(w, map[string]any{"ok": true, "platform": "windows", "host": a.pairHost, "port": a.pairPort})
	})
	mux.HandleFunc("/lume-link/pair", func(w http.ResponseWriter, r *http.Request) {
		w.Header().Set("Access-Control-Allow-Origin", "*")
		w.Header().Set("Access-Control-Allow-Headers", "*")
		if r.Method == http.MethodOptions {
			w.WriteHeader(204)
			return
		}
		if r.Method != http.MethodPost {
			http.Error(w, "POST required", 405)
			return
		}
		a.mu.RLock()
		expected := a.pairToken
		a.mu.RUnlock()
		rxTok := r.Header.Get("X-Lume-Token")
		if rxTok == "" {
			rxTok = r.URL.Query().Get("token")
		}
		if rxTok != expected {
			http.Error(w, "Token de pareamento inválido", 401)
			return
		}
		var p LumeLinkPayload
		if err := json.NewDecoder(io.LimitReader(r.Body, 32*1024*1024)).Decode(&p); err != nil {
			http.Error(w, "Payload inválido: "+err.Error(), 400)
			return
		}

		a.mu.Lock()
		if a.state.TracksByID == nil {
			a.state.TracksByID = map[string]Track{}
		}
		if a.state.PlayCounts == nil {
			a.state.PlayCounts = map[string]int{}
		}
		a.state.Paired = true
		if p.SourceDevice != "" {
			a.state.SourceDevice = p.SourceDevice
		}
		if p.UserName != "" {
			a.state.UserName = p.UserName
		}
		a.state.Access = p.Access
		registerTrack := func(t Track) {
			if t.ID == "" {
				return
			}
			if prev, ok := a.state.TracksByID[t.ID]; ok {
				if t.ArtworkURL == "" {
					t.ArtworkURL = prev.ArtworkURL
				}
				if t.VideoID == "" {
					t.VideoID = prev.VideoID
				}
				if t.Duration <= 0 {
					t.Duration = prev.Duration
				}
				if t.Album == "" {
					t.Album = prev.Album
				}
			}
			a.state.TracksByID[t.ID] = t
		}
		// Registra 100% das faixas de playlists, favoritos, recentes, fila e álbuns salvos.
		for _, t := range p.PlaylistTracks {
			registerTrack(t)
		}
		for _, t := range p.Favorites {
			registerTrack(t)
		}
		for _, t := range p.RecentTracks {
			registerTrack(t)
		}
		for _, t := range p.Playback.Queue {
			registerTrack(t)
		}
		for _, alb := range p.SavedAlbums {
			for _, t := range alb.Tracks {
				registerTrack(t)
			}
		}
		if p.Playback.CurrentTrack != nil {
			registerTrack(*p.Playback.CurrentTrack)
		}
		a.state.FavoriteIDs = mergeIDs(extractIDs(p.Favorites), a.state.FavoriteIDs)
		a.state.RecentIDs = mergeIDs(extractIDs(p.RecentTracks), a.state.RecentIDs)
		if len(p.Playlists) > 0 {
			existingByID := map[string]UserPlaylist{}
			for _, ex := range a.state.Playlists {
				existingByID[ex.ID] = ex
			}
			seenPl := map[string]bool{}
			mergedPlaylists := make([]UserPlaylist, 0, len(p.Playlists)+len(a.state.Playlists))
			for _, inc := range p.Playlists {
				if inc.ID == "" {
					continue
				}
				seenPl[inc.ID] = true
				if prev, ok := existingByID[inc.ID]; ok {
					inc.TrackIDs = mergeIDs(inc.TrackIDs, prev.TrackIDs)
					if inc.ArtworkURL == "" {
						inc.ArtworkURL = prev.ArtworkURL
					}
				} else {
					inc.TrackIDs = mergeIDs(inc.TrackIDs, nil)
				}
				mergedPlaylists = append(mergedPlaylists, inc)
			}
			// Preserva também playlists criadas apenas no Windows para sincronizar de volta ao celular!
			for _, ex := range a.state.Playlists {
				if ex.ID != "" && !seenPl[ex.ID] {
					mergedPlaylists = append(mergedPlaylists, ex)
				}
			}
			a.state.Playlists = mergedPlaylists
		}
		if len(p.FollowedArtists) > 0 {
			a.state.FollowedArtists = mergeIDs(p.FollowedArtists, a.state.FollowedArtists)
		}
		if len(p.SavedAlbums) > 0 {
			a.state.SavedAlbums = p.SavedAlbums
		}
		for k, v := range p.PlayCounts {
			if v > a.state.PlayCounts[k] {
				a.state.PlayCounts[k] = v
			}
		}
		a.state.PlayedFingerprints = mergeIDs(p.PlayedFingerprints, a.state.PlayedFingerprints)
		if len(p.OnboardingGenres) > 0 {
			a.state.OnboardingGenres = p.OnboardingGenres
		}
		if p.TotalListeningSeconds > a.state.TotalListeningSeconds {
			a.state.TotalListeningSeconds = p.TotalListeningSeconds
		}
		a.state.Preferences = p.Preferences
		if a.state.Preferences.Theme == "" {
			a.state.Preferences.Theme = "dark"
		}
		a.state.Playback = p.Playback
		a.saveStateLocked()

		// Monta retorno bidirecional (syncBack) com playlists/curtidas mescladas do Windows para o celular.
		syncFavs := make([]Track, 0, len(a.state.FavoriteIDs))
		coveredSync := map[string]bool{}
		for _, id := range a.state.FavoriteIDs {
			if tr, ok := a.state.TracksByID[id]; ok {
				syncFavs = append(syncFavs, tr)
				coveredSync[id] = true
			}
		}
		syncPlTracks := make([]Track, 0)
		for _, pl := range a.state.Playlists {
			for _, tid := range pl.TrackIDs {
				if !coveredSync[tid] {
					if tr, ok := a.state.TracksByID[tid]; ok {
						syncPlTracks = append(syncPlTracks, tr)
						coveredSync[tid] = true
					}
				}
			}
		}
		syncBack := map[string]any{
			"favorites":       syncFavs,
			"playlistTracks":  syncPlTracks,
			"playlists":       a.state.Playlists,
			"followedArtists": a.state.FollowedArtists,
			"savedAlbums":     a.state.SavedAlbums,
		}
		stJSON, _ := json.Marshal(a.state)
		a.mu.Unlock()

		a.broadcastSSE("paired", string(stJSON))
		writeJSON(w, map[string]any{"ok": true, "device": a.deviceName, "syncBack": syncBack})
	})

	go func() {
		_ = http.Serve(ln, mux)
	}()
}

func extractIDs(list []Track) []string {
	out := make([]string, 0, len(list))
	for _, t := range list {
		out = append(out, t.ID)
	}
	return out
}

func mergeIDs(a, b []string) []string {
	seen := map[string]bool{}
	out := make([]string, 0, len(a)+len(b))
	for _, x := range append(append([]string(nil), a...), b...) {
		if x != "" && !seen[x] {
			seen[x] = true
			out = append(out, x)
		}
	}
	return out
}

func main() {
	fetchDep := flag.Bool("fetch-dep", false, "Baixa dependência oficial (uso interno do instalador)")
	noLaunch := flag.Bool("no-launch", false, "Não abrir janela automaticamente")
	useBrowser := flag.Bool("browser", false, "Forçar modo navegador")
	flag.Parse()

	if *fetchDep {
		if flag.NArg() != 2 {
			os.Exit(2)
		}
		if err := runFetchDep(flag.Arg(0), flag.Arg(1)); err != nil {
			os.Exit(1)
		}
		return
	}

	if !*noLaunch && !ensureSingleInstance() {
		return
	}

	app := newApp()
	if lf, err := os.OpenFile(filepath.Join(app.dataDir, "lume-music.log"), os.O_CREATE|os.O_WRONLY|os.O_APPEND, 0o644); err == nil {
		log.SetOutput(lf)
	}
	app.startLumeLinkReceiver()

	// Porta preferida fixa 18870 (com fallback para porta livre)
	ln, err := net.Listen("tcp", "127.0.0.1:18870")
	if err != nil {
		ln, err = net.Listen("tcp", "127.0.0.1:0")
		if err != nil {
			log.Fatalf("listen: %v", err)
		}
	}
	port := ln.Addr().(*net.TCPAddr).Port
	mux := http.NewServeMux()
	app.registerAppRoutes(mux)

	handler := http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		app.lastHit.Store(time.Now().UnixMilli())
		mux.ServeHTTP(w, r)
	})
	srv := &http.Server{Handler: handler, ReadHeaderTimeout: 10 * time.Second}
	go func() {
		_ = srv.Serve(ln)
	}()

	appURL := fmt.Sprintf("http://127.0.0.1:%d/", port)
	log.Printf("Lume Music %s (build %d) rodando em %s (LAN QR: %s:%d)", appVersion, appBuild, appURL, app.pairHost, app.pairPort)

	if *noLaunch || os.Getenv("LUME_NO_BROWSER") == "1" {
		select {}
	}

	// 1) Tenta janela nativa Win32 + WebView2 (Windows 10/11 — ícone real, barra escura, sem bug do Edge Startup Boost!)
	if !*useBrowser {
		ran, werr := runNativeWindow(appURL, app.dataDir)
		if ran {
			return
		}
		if werr != nil {
			log.Printf("WebView2 indisponível (%v); abrindo modo navegador com keep-alive", werr)
		}
	}

	// 2) Fallback Windows 7 / Windows 8 / Win10 Lite sem WebView2: abre navegador e mantém servidor VIVO via heartbeat!
	app.lastHit.Store(time.Now().UnixMilli())
	openFallbackBrowser(appURL, filepath.Join(app.dataDir, "browser-profile"))

	sigCh := make(chan os.Signal, 1)
	signal.Notify(sigCh, os.Interrupt, syscall.SIGTERM)
	// Aguarda até 45s para o navegador abrir a primeira página; depois só fecha se ficar >25s sem heartbeat!
	startedAt := time.Now()
	tick := time.NewTicker(4 * time.Second)
	defer tick.Stop()
	for {
		select {
		case <-sigCh:
			return
		case <-tick.C:
			if time.Since(startedAt) < 45*time.Second {
				continue
			}
			last := time.UnixMilli(app.lastHit.Load())
			if time.Since(last) > 25*time.Second {
				return
			}
		}
	}
}
