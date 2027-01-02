# Arquitetura Funcional Viva — Lume Music Player (Referência para IAs)

> **Objetivo deste documento:** Descrever com precisão técnica (arquivos, classes, funções, endpoints, fluxos de dados e invariantes) **como cada função do Lume Music está construída e por que funciona hoje** em todas as plataformas: **iPhone/iPad (iOS)**, **Android (Celular)**, **Android TV / Fire Stick**, **Windows (7/8/10/11 · 32 e 64 bits)**, **Site (Cloudflare Pages)** e **Painel / Pix / Stripe**.
>
> **Regra para IAs:** Antes de adicionar um recurso ou corrigir um bug, localize o subsistema abaixo, leia seus **Invariantes Críticos** e preserve tudo o que já funciona. Depois de alterar qualquer comportamento, atualize a seção correspondente aqui e registre uma entrada em [`diario-ia/DIARIO-DE-BORDO.md`](./DIARIO-DE-BORDO.md).

**Referência de distribuição** — `8.1.1` (build `84`), `release/8.1.1` e `v8.1.1`. O painel Lume Music v47 inclui a migração aditiva `0014` para os divulgadores. A disponibilidade de um instalador no site e a oferta automática pelo painel são verificadas separadamente.

---

## 0. Visão Geral Multiplataforma & Mapa de Diretórios

| Plataforma | Stack | Raiz do Código | Arquivo de Versão/Build |
| :--- | :--- | :--- | :--- |
| **iOS (iPhone/iPad)** | Swift 5 / SwiftUI / AVFoundation / MediaPlayer / WidgetKit | `App/`, `Shared/`, `LumeWidget/` | `project.yml` (`MARKETING_VERSION`, `CURRENT_PROJECT_VERSION`) + `Info.plist` + `LumeWidget/Info.plist` |
| **Android (Celular)** | Kotlin / Jetpack Compose / Media3 ExoPlayer / OkHttp | `android/app/src/main/java/com/adriano/lumemusic/` | `android/app/build.gradle.kts` (`versionCode`, `versionName`) |
| **Android TV / Fire Stick** | Mesmo código Android compilado com `-PlumeTV=true` (`BuildConfig.TV_EDITION = true`, `manifestPlaceholders["lumeEdition"] = "tv"`) | `android/.../ui/screens/Tv*.kt`, `update/TvReleases.kt` | `android/app/build.gradle.kts` |
| **Windows (7–11 · 32/64b)** | Go (`go 1.25` moderno + `go 1.20.14` Legacy Win7/8) + `jchv/go-webview2` (loader embutido) + UI web embutida (`//go:embed web/*`) + NSIS | `windows/*.go`, `windows/web/*`, `windows/installer.nsi` | `windows/main.go` (`appVersion`, `appBuild`), `windows/winres/winres.json`, `windows/installer.nsi` |
| **Site Público** | HTML/CSS/JS vanilla sem frameworks + Cloudflare Pages `_worker.js` + i18n em 24 idiomas | `docs/` (na branch `main`) | `docs/version.json`, `docs/index.html`, `docs/guia.html`, `docs/site.js`, `docs/downloads/SHA256.txt` |
| **Painel / Licenças / Pix** | Cloudflare Worker + D1 SQLite (ChatGPT Sites: `https://lume-music-painel.adriano-s-almeida.chatgpt.site`) | Config apontada em `config/painel.json` | Painel v43 (contrato v2 / v2.1 / v2.2 + `statusVersion=2`, sincronia e convites) |

### Recursos compartilhados entre plataformas
- **`windows/style/genres.json`**: tabela única de gêneros, artistas de referência, marcadores e **sub-ritmos** (`substyles`). É empacotada no iOS (`project.yml`), no Android (`android/app/build.gradle.kts` `assets.srcDir("../../windows/style")`) e no Windows (`//go:embed`).
- **`windows/web/studio.html` e `windows/web/palcos/`**: motor visual dos 10 Palcos (`betta`, `agua`, `iris`, `carpas`, `prisma`, `espiral`, `vinil`, `cassete`, `album`, `capa`) reutilizado no Windows e nos WebViews/Studio de iOS (`App/Studio.swift`) e Android (`ui/screens/Studio.kt`).
- **`i18n/*.json` + `i18n/languages.json`**: traduções do app em 24 idiomas, empacotadas no bundle iOS e em `assets/i18n/` no Android.

---

## 1. Motor de Áudio, Crossfade Dual-Deck e DSP Real

### Como funciona hoje
- **iOS (`App/AudioPlayer.swift`, `App/AudioLoudness.swift`, `App/AudioSpectrum.swift`, `App/AudioRouteEQ.swift`)**:
  - Reprodução via `AVPlayer` nativo com **dois decks** (`player` + `fadingOutPlayer`) para **Lume Seamless Mix** (crossfade equal-power real sem corte). Pré-aquece o `AVURLAsset` da próxima faixa ~10 s antes da janela de crossfade.
  - **DSP real no áudio (`MTAudioProcessingTap` em `AudioSpectrum.swift` / `AudioLoudness.swift`)**:
    - Equalizador de 5 bandas reais por rota de áudio (`AudioRouteEQ.swift`).
    - Normalização de volume com alvo ≈ `-11 LUFS` (`AudioLoudness.swift`, +3 dB acima da referência do YouTube, equivalente ao "Alto" do Spotify).
    - Limitador de pico suave em `-1 dBFS` (attack `~1 ms`, release `100 ms`).
    - Pular silêncio (`SilenceRules`) no começo e fim da faixa sem cortar silêncios musicais no meio.
    - Remoção vocal (Modo Karaokê) e extração de espectro FFT em tempo real para alimentar os Palcos.
  - **Proteção 7.0.7 contra MP4 fragmentado com duração dobrada**: `AudioPlayer.swift` guarda a duração real reportada pelo YouTube e avança corretamente quando o `AVPlayer` reporta o dobro do tempo em streams MP4 fragmentados.
  - **Integração com sistema**: `MPNowPlayingInfoCenter` + `MPRemoteCommandCenter` + `LockScreenArtwork.swift` + tratamento de interrupções (`handleAudioInterruption`) e remoção de fone (`handleRouteOldDeviceUnavailable`).
- **Android / TV (`android/.../audio/AudioPlayer.kt`, `LumeAudioProcessor.kt`, `AudioDsp.kt`, `PeakLimiter.kt`, `SilenceRules.kt`, `AudioRouteEQ.kt`, `PlaybackService.kt`, `PlayerHolder.kt`)**:
  - Controlador próprio de fila no `AudioPlayer` + **Media3 ExoPlayer** rodando dentro de `PlaybackService` (`MediaSessionService` com suporte a tela de bloqueio e Android Auto via `LibraryBrowseTree.kt`).
  - **Crossfade dual-deck real**: pré-aquece a próxima faixa em um segundo deck ExoPlayer ~12 s antes do fim; crossfade inteligente (`crossfadeSeconds < 0`) monitora `quietRunSec`/`silentRunSec` do `LumeAudioProcessor`.
  - **DSP PCM real (`LumeAudioProcessor.kt`)**: implementa `BaseAudioProcessor` do Media3 processando PCM em tempo real com EQ 5 bandas (`setEQGains`), normalização de ganho (`setNormalizationGainDb`), limitador de pico (`PeakLimiter.kt`), detecção de silêncio (`@Volatile` medido no processador e decidido em `silenceTick()` a cada 100 ms), modo Karaokê (`setKaraoke`) e análise FFT condicional (`setAnalysisActive`, desligada quando não há visualizador visível para economizar CPU/bateria).
- **Windows (`windows/main.go`, `windows/buffer.go`, `windows/web/app.js`, `windows/web/master.js`)**:
  - Servidor HTTP local em Go (`127.0.0.1` porta dinâmica) faz proxy com buffer/range-requests (`/api/stream`, `buffer.go`) e cache de streams/downloads.
  - No frontend WebView2 (`app.js` + `master.js`), reprodução com **Web Audio API**: EQ real de 5 bandas (`BiquadFilterNode`), normalização/compressor, crossfade real entre dois `<audio>` decks e `AnalyserNode` alimentando os Palcos em 60 fps.

### Invariantes críticos (NÃO QUEBRAR)
- A fila de reprodução pertence ao `AudioPlayer` (não ao ExoPlayer/AVPlayer diretamente); o botão **Voltar** reinicia a faixa após 3,5 s e, antes disso, consulta `playHistory` (pilha de até 100 faixas realmente tocadas).
- Em `AudioPlayer.kt` / `AudioPlayer.swift`, nunca desative o `PeakLimiter` quando houver ganho positivo de EQ ou normalização (evita clipping digital).
- Na TV (`BuildConfig.TV_EDITION`), mantenha `setAnalysisActive(false)` quando nenhum visualizador FFT estiver na tela para preservar memória/FPS em Fire Stick 32-bit.
- Testes automatizados: `AudioSectionCTest.kt`, `QueueLogicTest.kt`, `windows/tests/playback.cjs`, `windows/tests/transport-touch.cjs`, `windows/update_playback_test.go`.

---

## 2. Resolução de Streams & Auto-Cura (InnerTube)

### Como funciona hoje
- **iOS (`App/MusicEngine.swift`)**, **Android (`android/.../engine/MusicEngine.kt`, `InnerTube.kt`, `PlaybackCache.kt`)**, **Windows (`windows/main.go`)**:
  - Metadados de busca/catálogo vêm do YouTube Music InnerTube (`WEB_REMIX`), Deezer API pública e iTunes Search API.
  - Quando uma faixa importada (Spotify, Deezer, Apple Music, CSV, texto) ainda não tem `videoId` de 11 caracteres, `resolveVideoId` busca na InnerTube e aplica **`matchingVideoId`** (pontuação por título normalizado sem versão, artista compatível e duração ±4 s; **preserva números no título**, ex.: *"Resenha 011"* vs *"Resenha 062"*).
  - Para tocar áudio, `resolveStream(videoId)` tenta perfis InnerTube em ordem de prioridade, carregados dinamicamente de `docs/stream-config.json` (com cache e fallback embutido):
    - URLs de auto-cura: `https://raw.githubusercontent.com/Drill23/lume-music/main/docs/stream-config.json`, `https://lume-music-enq.pages.dev/stream-config.json`, `https://drill23.github.io/lume-music/stream-config.json`.
    - Workflow `.github/workflows/stream-health-bot.yml` valida periodicamente os perfis de stream e atualiza `docs/stream-config.json` via `scripts/update-stream-config.py`.

### Invariantes críticos (NÃO QUEBRAR)
- **NUNCA** coloque `IOS_PRODUCER` como perfil remoto global em `docs/stream-config.json` sem testar duração no iPhone (histórico `e106f62`: iPhone tocava duração em dobro com `IOS_PRODUCER`).
- Sempre preserve a validação estrita de `matchingVideoId` (números no título são significativos!) e o fallback de busca livre apenas para faixas sem artista ou vindas de `"Lista"` / `"Arquivo"`.
- Testes automatizados: `StreamSelfHealingTest.kt`, `EngineParsersTest.kt`, `scripts/ci/CoverPlaybackTests.swift`.

---

## 3. Rádio Inteligente, Fila "A seguir", Lume DNA (Radar) e Sub-Ritmos

### Ações de faixa na versão 8.0.12

- `App/TrackSwipe.swift` usa reconhecimento horizontal no iOS. `ui/TrackSwipe.kt` usa Compose no Android, OK longo ou Menu no controle e seletor de playlists com foco. Nos carrosséis, o texto responde ao gesto e a capa continua permitindo rolagem. Windows usa Pointer Events em `web/app.js`. A fila do Studio envia `queueNext` e `queueList` junto com os índices e a revisão aos três clientes. O controle de arrastar para reordenar continua disponível. A remoção agora tem controle próprio.
- `playNextInQueue` move uma faixa sem repetir o mesmo ID, mantém a faixa atual e a ordem relativa das demais, inclusive no aleatório. A esquerda só abre o seletor. Cancelar não grava nada. Não aplicar a rádios ao vivo.


### Como funciona hoje
- **Arquivos-chave**:
  - iOS: `App/SmartRadio.swift`, `App/MusicStyle.swift`, `App/LumeDNAEngine.swift`, `App/MomentMixes.swift`, `App/DiscoveryService.swift`
  - Android/TV: `android/.../engine/SmartRadio.kt`, `data/MusicStyle.kt`, `data/LumeDNAEngine.kt`, `engine/DiscoveryService.kt`, `ui/screens/MomentMixes.kt`
  - Windows: `windows/style.go`, `windows/main.go` (`/api/radio`, `/api/continuation`, `/api/dna`), `windows/explore.go`
  - Fonte única de estilos: `windows/style/genres.json`
- **Mecânica principal**:
  - Tocar uma faixa individual chama `playSingle` / `playOne`, limpa `radioGenre = null` e alimenta a fila "A seguir" por co-escuta da faixa (`RDAMVM<videoId>` no YouTube Music) + artistas relacionados (Deezer), tudo filtrado por **`MusicStyle.followCoherent(anchor, candidates)`** (ou `followCoherent(seed, pool)` no Windows).
  - Tocar "Tocar tudo" / "Tocar inéditas" dentro de uma parada/gênero seta `radioGenre != null` e usa `stationBatch`.
  - `funk_br` separa 4 sub-ritmos incompatíveis na fila (`funk_automotivo`, `funk_pop`, `funk_consciente`, `trap_br`).
  - `soundtrack` inclui marcadores de anime/OST (`naruto`, `one piece`, `opening`, `ending`, `ost`, etc.) para nunca vazar em Pop.

### Invariantes críticos (NÃO QUEBRAR)
- **Consulte `REGRAS-RECOMENDACAO.md` na íntegra** — todas as 6 regras são obrigatórias.
- Testes automatizados: `QueueCoherenceRegressionTest.kt`, `SmartRadioTest.kt`, `ContinuousRadioTest.kt`, `RadarPlaybackTest.kt`, `LiveRadarTest.kt`, `Audit806IndependentTest.kt`, `Tests/LumeMusicTests.swift`, `windows/style_test.go`, `windows/radar_playback_test.go`.

---

## 4. Importação de Músicas e Playlists (Sem Limite de 100 Faixas)

### Compartilhar uma cópia por link em 8.1.0

- A revisão 2 usa o endereço canônico do painel ao copiar, mesmo que uma rede social adicione parâmetros à página. Em Windows, leitura de convite e caixa de entrada funcionam com acesso ativo pareado v2, inclusive no Teste. A leitura pública segue sem credencial. Sincronização, geração e cancelamento pelo PC requerem o vínculo Vitalício. No serviço, uma sessão de compra autenticada no celular assume os links do teste automático daquele aparelho, verificado em `trials` e `activations`. Os blocos continuam indexados pelo resumo do link. Revogar apaga esses blocos e expira o registro da coleção.
- O remetente escolhe Compartilhar na playlist, vê quantas músicas do catálogo podem ser incluídas e confirma Gerar link. O painel aceita `POST /api/playlists/share` com credencial da biblioteca. Define o prazo de 30 dias para a cópia, limita a 30 links por 24 horas e 100 ativos por conta. Um link vale para qualquer pessoa que o receba, inclusive por encaminhamento. A cópia guarda o nome da seleção e metadados de faixas, sem áudio, credenciais, caminhos locais ou URLs de reprodução. IDs Spotify válidos e IDs públicos de vídeo são preservados. Os demais recebem um ID estável a partir de artista, título e álbum.
- O endereço HTTPS do painel termina em `/p/#<chave>`. O fragmento fica fora da requisição inicial. A página `worker/partilha.js` lê os metadados via `POST /api/playlists/read`. O visitante escolhe Abrir no Lume Music (`lumemusic://playlist/<chave>`), copiar o endereço, baixar CSV ou consultar uma faixa em Spotify, Apple Music, YouTube Music e Deezer. Consultar uma música em outro serviço não cria uma playlist na conta externa.
- Acesse `PlaylistLinksView.swift` no iPhone, `PlaylistLinksScreen.kt` em Android e TV, `windows/web/library-ui.js` e `windows/librarycloud.go` no PC. A TV mostra o QR da playlist, separado do QR de pareamento. O instalador Windows registra o protocolo. Uma versão portátil pode colar o link em Importar. A prévia exige confirmação. Aberturas repetidas da mesma lista com nome e IDs idênticos reutilizam a cópia. Uma lista de mesmo nome com conteúdo diferente fica preservada.
- `POST /api/playlists/revoke` cancela os links daquela playlist pelo dono. As cópias já aceitas permanecem com os amigos. O servidor elimina os blocos revogados e retém os registros de controle pelo prazo da cota. O banco armazena o resumo da chave aleatória. O limite da cópia é de 4.000.000 bytes. Pode-se cancelar os links pelo menu da lista antes de apagá-la.

### Como funciona hoje (v8.0.7+)
- **Arquivos-chave**:
  - iOS: `App/ImportService.swift`, `App/ImportHub.swift`, `App/ImportView.swift`, `App/MusicEngine.swift` (`fetchYTMPlaylist`)
  - Android: `android/.../engine/ImportService.kt`, `android/.../ui/screens/ImportHub.kt`, `android/.../engine/MusicEngine.kt` (`fetchYTMPlaylist`)
  - Windows: `windows/import.go` (`POST /api/import`, `POST /api/import/file`), `windows/web/app.js` (modal "Importar playlists"), `windows/web/index.html`
- **Capacidade por fonte (todas sem teto artificial de 100 faixas)**:
  1. **Spotify (`playlist`, `album`, `track`, links curtos `spotify.link` / `spotify.app.link`, URIs `spotify:playlist:...`)**:
     - **Passo 1**: Busca `https://open.spotify.com/embed/{kind}/{id}` e lê `<script id="__NEXT_DATA__">`. Extrai metadados (`name`, capa da playlist), a lista fallback de até 100 faixas (`entity.trackList`) e o **`accessToken` anônimo** em `props.pageProps.state.settings.session.accessToken` (sem login e sem chave de API).
     - **Passo 2 (Paginação Completa — Ilimitada)**:
       - Para **playlists**: consulta `https://api-partner.spotify.com/pathfinder/v1/query?operationName=fetchPlaylist` (`sha256Hash = b39f62e9b566aa849b1780927de1450f47e02c54abf1e66e513f96e849591e41`) com `limit = 500` e `offset = 0, 500, 1000, ...` até `offset >= totalCount` (verificado em produção em playlist pública com **5.295 faixas**; trava anti-loop em 100 páginas = 50.000 faixas). Atualiza progresso em tempo real e tenta 1 retry por página em caso de oscilação de rede.
       - Para **álbuns** (>100 faixas): consulta `operationName=getAlbum` (`sha256Hash = 46ae954ef2d2fe7732b4b2b4022157b2e18b7ea84f70591ceb164e4de1b5d5d3`) com `limit = 300` e paginação por `offset`.
     - **Passo 3 (Fallback resiliente)**: Se o Pathfinder falhar na página inicial (ex.: Spotify rotacionar o hash no futuro), o importador usa automaticamente a `trackList` do embed para nunca quebrar totalmente.
     - **Metadados preservados**: `id = "sp_<22chars>"` (deduplicação determinística), `album = albumOfTrack.name`, `isExplicit = contentRating.label == "EXPLICIT"`, `artworkURL = ""` (**nunca** carimba capa da playlist nas músicas individuais).
  2. **YouTube Music / YouTube (`?list=...`)**:
     - `fetchYTMPlaylist` faz `POST https://music.youtube.com/youtubei/v1/browse?prettyPrint=false` com `browseId = VL<listId>` e **segue todos os tokens de `continuation`** (`continuationItemRenderer.continuationEndpoint.continuationCommand.token` e `nextContinuationData.continuation`, restritos aos containers da playlist `musicPlaylistShelfRenderer` / `musicPlaylistShelfContinuation` / `appendContinuationItemsAction` / `sectionListRenderer` para nunca puxar sugestões de fora da playlist!).
     - Mantém `seenContinuations` e `seenVideoIds` para deduplicação e proteção anti-loop (até 200 páginas ≈ 20.000 faixas).
  3. **Deezer (`playlist`, `album`, `track`, links curtos `link.deezer.com` / `dzr.page.link`)**:
     - API pública `https://api.deezer.com/{kind}/{id}/tracks?index={i}&limit=100` paginada até `page["next"] == nil` ou página vazia (removido o antigo teto artificial de 2.000; guarda anti-loop em 50.000 faixas).
  4. **Apple Music**:
     - Biblioteca local do iPhone (`MPMediaQuery`): **ilimitada** em 1 toque.
     - Álbuns públicos por link: `itunes.apple.com/lookup?id={id}&entity=song&limit=200` (antes sem `limit`, limitado a 50).
     - Playlists públicas por link: lê tanto `application/ld+json` quanto `<script id="serialized-server-data">` e aproveita o extrator que retornar mais faixas.
  5. **Amazon Music / Tidal / Páginas Genéricas**: extrator JSON-LD (`MusicPlaylist` / `MusicAlbum` / `@graph` / `itemListElement`) + fluxo guiado para CSV (TuneMyMusic / Exportify / Soundiiz).
  6. **Arquivos (CSV, TSV, M3U, M3U8, TXT) e Texto Livre (`Artista - Música`)**: **ilimitados**, com detecção de separador (`sep=`, `,`, `;`, `\t`), UTF-8/UTF-16/ISO-8859-1 e remoção de numeração (`1. `, `• `).
  7. **Múltiplos links de uma vez**: suportado no iOS (`importMultipleURLs`), Android (`importMultipleURLs`) e Windows (`/api/import`).

### Invariantes críticos (NÃO QUEBRAR)
- Nunca carimbar a capa da playlist do Spotify nas faixas individuais (`artworkURL` vazio na faixa -> `ArtworkResolver` resolve capa HD individual sob demanda).
- Em `fetchPlaylist` do Spotify, sempre avançar `offset += rawItems.count` (número bruto de itens devolvidos pela página, incluindo eventuais itens indisponíveis/locais ignorados), nunca `offset += validTracks.count`, para não entrar em loop nem pular músicas.
- Em `fetchYTMPlaylist`, só seguir continuations originadas do shelf da própria playlist (nunca de shelves de recomendação no rodapé).
- Em `LibraryStore.createPlaylist` (iOS/Android/Windows), o registro de faixas deve ser O(N) com uma única gravação em disco ao final (não salvar por faixa).

---

## 5. Os 10 Palcos Interativos, Visualizadores, Modo Claro/Escuro, TV e Carro

### Abertura do player na versão 8.0.14

- Em Android TV, Fire Stick e TV Box, `TvPlayerRoute.kt` decide o destino antes da primeira composição de `TvNowPlayingScreen`. Sem preferência ou no modo 13, abre `TvAlbumPlayer`. Os modos 0, 1 e 3 abrem diretamente os respectivos componentes de `PlayerStages`, com letra, fila e controle remoto. Não inserir tela de capa antes do vinil ou da fita. A seleção de Palcos continua disponível e os modos 15 a 20 usam Studio.
- O sinal `ready` do documento permite o envio inicial, mas não comprova o desenho. `window.lume` só confirma com `true` após receber a faixa, aplicar o modo e desenhar numa área com tamanho positivo. Enquanto a área ainda for nula, retorna `false` e permite nova medição, preservando o pedido de abrir Palcos. Evitar depender de `replaceChildren` para iniciar ou limpar uma lista em WebViews antigas.
- `Studio.kt` espera o retorno positivo e `postVisualStateCallback`. `Studio.swift` só retira o indicador após a confirmação. Em `windows/web/master.js` a janela atual continua visível até a confirmação da nova. Em falha de inicialização ou espera excessiva, os hosts voltam ao player local, preservando reprodução e preferência.
- Testar `TvPlayerRouteTest`, `StudioLaunchTests` e `windows/tests/studio-startup.cjs` junto com as verificações de animação abaixo.


### Estilo padrão da conta na versão 8.0.10 (78)

Ajustes oferece os dez modos de Studio. O campo opcional stage contém mode e at em milissegundos Unix. Capa usa 0, Vinil 1, Cassete 3, Álbum 13 e os visuais 15 a 20. A TV mantém TvAlbumPlayer para Álbum ou quando ainda não há escolha. O player usa a escolha ao abrir, ao trocar de faixa e ao receber uma revisão nova. Uma prévia em Palcos não regrava o padrão. O arquivo de áudio, a arte individual e os metadados não mudam.

### Como funciona hoje
- **10 Palcos**: `Betta`, `Água-viva`, `Íris`, `CD Carpas`, `CD Prisma`, `Espiral`, `Vinil`, `Cassete`, `Álbum`, `Capa`.
- **iOS**: `App/NowPlayingView.swift`, `App/Studio.swift` (`StudioWebView` carrega `windows/web/studio.html` + `palcos/`), `App/TurntableView.swift`, `App/CassetteView.swift`, `App/VisualizerViews.swift`, `App/CoverFlowView.swift`, `App/CarModeView.swift`, `App/Theme.swift`, `App/PerfGovernor.swift` (modo Eco / 120Hz ProMotion).
- **Android / TV**: `ui/screens/NowPlayingScreen.kt`, `PlayerStages.kt`, `Studio.kt`, `ui/stage/TurntableStage.kt`, `CassetteStage.kt`, `WavesStage.kt`, `CoverFlowScreen.kt`, `CarModeScreen.kt`, `TvModeScreen.kt`, `TvAlbumPlayer.kt`, `TvBrowseScreens.kt`, `TvFocusScroll.kt`, `ui/theme/Theme.kt`.
- **Windows**: `windows/web/studio.html`, `windows/web/palcos/*`, `windows/web/app.js`, `windows/web/styles.css` (suporte a Modo Claro/Escuro e troca de Palcos em 1 clique).

### Invariantes críticos (NÃO QUEBRAR)
- **Animação mecânica de Vinil, Cassete e Álbum na TV (v8.0.8 / build 76)**:
  - Em `windows/web/studio.html`, `mechanicalStage(pref.mode)` (`mode === 1` Vinil e `mode === 3` Cassete) e `#pressing i` (`mode === 13` Álbum) **DEVEM continuar girando enquanto `song.playing === true`**, mesmo quando a TV (Android TV / Fire Stick / TV Box) tiver `ANIMATOR_DURATION_SCALE = 0x` (`ValueAnimator.areAnimatorsEnabled() == false`) ou `prefers-reduced-motion: reduce`.
  - Os 6 palcos visuais WebGL/Canvas (`15..20`) continuam pausando sob `reduced: true` (contrato de `windows/tests/palcos.cjs`), e `body.calm` continua desativando transições decorativas.
  - O loop em `windows/web/studio.html` mantém watchdog de recuperação caso a WebView da TV derrube `requestAnimationFrame` (`rafStalled` + `fallbackTimer`), proteção contra `ts` regressivo (`dt >= 0`) e parada limpa (`stopLoop()`) quando pausado/oculto.
  - `Studio.kt` deve manter `web.onResume()`, `web.resumeTimers()` e `window.lumeWake&&lumeWake()` no evento `Lifecycle.Event.ON_RESUME`.
- Na TV (`TvAlbumPlayer.kt`, `TvModeScreen.kt`), o foco D-Pad nunca pode ficar preso nem perder o item selecionado (`TvFocusScrollTest.kt`).
- No `Studio.swift` / `Studio.kt`, safe-area insets devem ser injetados via `pushInsets` para não cobrir controles.
- Testes automatizados: `StudioVinylRegressionTest.kt`, `android/tests/studio-vinyl-spin.test.mjs`, `TvFocusScrollTest.kt`, `windows/tests/palcos.cjs`, `windows/tests/contrast.cjs`, `windows/tests/glass.cjs`, `windows/tests/accessibility.cjs`.

---

## 6. Letras Sincronizadas e Tradução

### Como funciona hoje
- **iOS (`App/LyricsService.swift`)**, **Android (`android/.../engine/LyricsService.kt`)**, **Windows (`windows/main.go` `/api/lyrics`, `windows/web/app.js`)**:
  - Consulta `lrclib.net/api/get` e fallback `lrclib.net/api/search`, com cache em disco.
  - Destaca o verso ativo em tempo real e permite **tocar em qualquer verso** para saltar para aquele segundo da música.
  - Suporta tradução automática das letras e notas de atualização para o idioma ativo no app (`translateToUserLanguage` / `translatePlainText`).
- Testes automatizados: `windows/tests/lyrics.cjs`.

---

## 7. Downloads Offline, Reserva Offline e Áudio Local

### Como funciona hoje
- **iOS (`App/DownloadManager.swift`, `App/OfflineReserve.swift`, `App/DeviceAudio.swift`)**, **Android (`data/DownloadManager.kt`, `data/OfflineReserve.kt`, `data/ReserveCover.kt`, `data/ReservePolicy.kt`, `data/AudioRemux.kt`, `platform/DownloadService.kt`, `engine/ImportService.kt` MediaStore)**, **Windows (`windows/main.go` `/api/download`)**:
  - Downloads manuais salvam áudio local + capa em disco e são reproduzidos sem internet.
  - **Reserva Offline** (`OfflineReserve`): mantém uma reserva automática de faixas e **capas salvas em disco** (`ReserveCover`) para lista, fila e player funcionarem offline (corrigido na 8.0.4 build 67).
  - No Android, `AudioRemux.kt` remuxa streams quando necessário para garantir seek/duração corretos offline.
- Testes automatizados: `ReserveTest.kt`, `scripts/ci/ReserveDeviceTest.kt`.

---

## 8. Persistência da Biblioteca, Backup em Nuvem e Lume Link (Celular ↔ TV / Windows)

### Sincronização automática da conta em 8.1.0

- Na revisão 2, `LibraryProfiles.kt` e `LibraryStore.kt` separam arquivos e guardam o perfil do celular e da TV por identificador derivado. A primeira conta conserva `library_v1.json`. O mesmo celular pode promover o teste na TV pelo QR de vínculo. A TV associa o código ao arquivo existente, inclusive em perfis secundários. O iPhone associa contas aos arquivos em `LibraryProfiles` e `library_profiles.json`. Os clientes arquivam biblioteca, marcas, histórico e dados de descoberta antes da troca, interrompem a reprodução do perfil anterior e validam a sessão ao receber respostas. O PC recusa outro titular com 409 até Desconectar. A promoção do mesmo dispositivo preserva as playlists.
- Os horários de edição consideram o maior valor relevante já observado e avançam ao menos um milissegundo dentro da tolerância de relógio. Adições por `/api/library/actions` levam marca positiva e data da faixa. Um documento parcial não substitui o título nem a ordem da versão completa. Sem metadados, o aparelho guarda o ID local, envia as demais faixas e ainda consegue receber correções. Um item sem metadados recuperáveis não entra no link.
- A migração aditiva `0012_library_limits_revocations.sql` cria `library_write_limits` e `library_retired_peers`. A escrita por titular admite 120 unidades por minuto, com custo de uma unidade por milhão de bytes ou fração, inclusive atualizações de posição. Leituras sem escrita continuam livres dessa cota. Revisão atual e documento inalterado retornam `unchanged` sem retransmitir faixas. Uma revisão antiga recebe o documento reconciliado.
- `0013_library_profile_bindings.sql` adiciona o vínculo de titularidade e o índice por aparelho. Em `worker/biblioteca.js`, `libDeviceScope` resolve backup v1, palco e ações de cada código sem compra. Quando um único perfil usou o espaço antigo, ele o mantém. Se a autoria dos dados antigos for ambígua, o sistema guarda a cópia sem atribuí-la automaticamente. Os novos dados ficam separados por perfil. `libTrialSource` limita a migração de links e backup de cada teste automático ao primeiro pedido pago elegível no mesmo aparelho. Outra compra fica isolada.
- Em Ajustes no celular, a ação confirmada de desconexão envia `POST /api/library/disconnect` com `peers` vazio e resumos das três permissões. A operação no servidor invalida os receptores dessa sessão de uma só vez e impede recadastro atrasado. A lista local é retirada depois da confirmação. Na falha de rede, permanece disponível para nova tentativa. Uma nova leitura do QR cria um vínculo novo. A ação interrompe a sincronização com o celular e a conta. Ela não apaga cópias locais em aparelhos remotos nem cancela o acesso Vitalício. Desconectar na própria TV ou PC remove a sessão local.
- O aplicativo consulta `POST /api/library/sync` ao abrir ou voltar para o primeiro plano, após edições agrupadas por cerca de 0,6 s e em ciclos de aproximadamente 20 s com o app aberto. Ao sair, tenta enviar uma mudança pendente. Encerramento forçado ou queda de rede pode exigir a reabertura do aparelho de origem para reenviar os dados locais. Uma cópia persistida da biblioteca permite retomar a troca após reiniciar.
- `CloudLibrary.swift`, `CloudDocument.swift`, `CloudLibrary.kt`, `CloudDocument.kt`, `windows/web/library-cloud.js`, `windows/web/library-ui.js` e a ponte de loopback `windows/librarycloud.go` usam a revisão recebida e detectam edições concorrentes. O celular autentica a sessão e cadastra os resumos de credenciais derivadas dos vínculos v2 existentes. Abra o celular atualizado uma vez com internet. Windows e TV já vinculados ao Vitalício usam esse vínculo fora da rede local, inclusive com o celular fechado, e o painel verifica a ativação. Um aparelho novo continua precisando da primeira autorização. Revogar o vínculo e mudar de conta não são edições normais de playlist.
- A conta de uma compra é definida pelo pedido validado no painel. Código compartilhado ou acesso manual sem pedido são isolados por dispositivo e código, com os seus próprios receptores autorizados. Digitar um e-mail ou repetir um código coletivo não dá acesso à biblioteca de outra pessoa. O backup v1 do período de teste e a restauração na compra continuam ativos separadamente.
- O painel v43, em `worker/sincronia.js` e `worker/biblioteca.js`, usa a migração aditiva `0011_library_sync_shares.sql` com `library_heads`, `library_parts`, `library_peers` e `playlist_shares`. Grava em lote com comparação da revisão e do identificador da gravação. Uma disputa repete a leitura. A biblioteca privada aceita 8.000.000 bytes, até 5.000 listas, 50.000 faixas no catálogo projetado e 50.000 marcas. Blocos respeitam o limite de linha do D1. Em erro ou excesso ficam os dados locais. Não reduza a lista silenciosamente.
- A ordem inicial das playlists é a da criação mais recente, com desempate pelo ID. A ordem interna das faixas continua definida pela pessoa. Curtidas, artistas e álbuns com marca de inclusão mais recente aparecem primeiro. Os itens antigos sem marca mantêm a ordem da primeira importação. Os clientes aplicam essa ordem aos itens compartilhados e conservam a posição dos itens só locais. A escolha visual de filtros e classificação continua por aparelho.
- Cada playlist tem ID, ordem e instante de modificação. A exclusão com data igual ou posterior vence. Alterações de nome, inclusão e remoção por faixa, favoritos, artistas e álbuns têm marcas independentes. A limpeza do histórico tem seu próprio instante. O cliente concilia também os dados do Lume Link antigo. O histórico recente usa a escuta mais nova, e as contagens e o tempo acumulado adotam o maior valor, sem somar reproduções simultâneas em aparelhos diferentes. A posição de uma faixa pode avançar pelo campo `tick` sem reenviar o catálogo. Receber posição não inicia áudio. Uma posição nova recebida pela conta usa a faixa correspondente ao reenviar pela rede local. No Windows, o botão Continuar da página inicial usa essa faixa e essa posição quando o player está parado. Após limpar o histórico, uma posição antiga deixa de ser enviada.
- Nome de exibição, transição entre faixas e equalização têm relógios separados. A escolha do palco e as ações de faixa conservam seus serviços específicos. Downloads, caminhos, arquivos do aparelho, permissões, áudio, rádio ao vivo e URLs de podcasts ficam fora da nova biblioteca. Ao mesclar a lista, o aparelho conserva as faixas privadas já presentes. A fila ativa não é substituída. O vínculo em rede local continua disponível.

### Leitura e confirmação do QR na versão 8.0.13

- `windows/main.go` gera o PNG com 12 pixels por módulo, incluindo a margem. Mantenha esse fator em `fitPairQR` de `windows/web/app.js`. O Windows omite nome e plataforma opcionais. TV conserva `platform=tv`. Os dois mantêm token, chave integral e IPs alternativos. O código só aparece com endereço de rede privada IPv4 e porta ativa.
- `TvModeScreen.kt` centraliza a matriz com margem mínima de quatro módulos. `ScreenQr.java` usa a luminância da câmera, tenta a leitura normal, reforça traços finos e tenta leitura direta e invertida. O iPhone só encerra a captura ao reconhecer um destino protegido.
- Câmera e colagem aceitam o link completo com chave em `LumeLinkService.swift` e `LumeLink.kt`. Nunca publicar fotos, links, tokens ou chaves reais. Cada tentativa de pareamento cria um envelope novo para a mesma operação. O Windows usa `pairRevision` em memória para recuperar uma conclusão perdida pelo fluxo de eventos. Uma conta já existente não encerra por si só a tela de pareamento aberta em Ajustes.


### Sincronização de ações de faixa

- `LumeLinkService.swift`, `LumeLink.kt`, `windows/actions.go` e `windows/web/app.js` usam POST `/api/library/actions`. A sessão do celular registra os resumos das credenciais de ações dos receptores vinculados. É necessário abrir o celular atualizado com internet. A credencial de ações é independente da de palco. O painel verifica conta e revogação. A migração aditiva `0010_track_actions` criou `action_peers` e `track_actions`.
- O cliente envia um evento com UUID, origem, instante, faixa e, para adição, ID e nome da playlist escolhida. O receptor avança o cursor por conta, ignora a própria origem e não retransmite eventos recebidos. Com internet, o envio ocorre ao editar, e há consultas a cada dez segundos com o app ativo. A fila guarda pedidos por 30 minutos no serviço. Adições ficam disponíveis por 30 dias. O reenvio usa o mesmo ID. A fila recebida não inicia áudio sozinha. Arquivos privados do aparelho não viajam pelo serviço.
- Uma adição parcial não deve substituir um catálogo completo. Uma playlist desconhecida começa com revisão baixa até receber o conteúdo integral pelo Lume Link. Respeitar exclusões e edições mais recentes. A transferência completa de biblioteca e o backup existentes continuam separados.


### Sincronização de palco na versão 8.0.10 (78)

Lume Link v2 inclui stage nos dois sentidos e nas revisões. A rota POST /api/library/stage também aceita a sessão do celular e credenciais exclusivas de palco dos receptores. O celular cadastra os resumos das credenciais derivadas dos vínculos. O servidor verifica a ativação e a revogação. A migração 0009 criou player_stages e stage_peers. O modelo segue o dono do backup. Mudanças disparam envio e há consulta a cada 45 s com o app ativo. Ganha o maior par (at, mode). Versões antigas podem omitir o campo. O aparelho conserva a preferência local quando a rede falha. Só o estilo usa esse caminho entre redes.

### Lume Link v2 na versão 8.0.9 (77)
O backup 5.2 permanece separado. A troca automática da conta vitalícia ocorre na LAN com os apps abertos. Em cada receptor antigo, a ausência da versão de vínculo 2 força a tela do QR. O celular atualizado lê a chave no QR. Os envelopes AES-GCM de pareamento e sincronização usam chaves distintas, e a resposta está ligada ao nonce da requisição. Em reconexões normais, a câmera não é solicitada outra vez. Se o endereço do receptor mudar, refazer a leitura. O celular guarda os destinos por conta e consulta /lume-link/sync aproximadamente a cada 15 segundos. O cabeçalho X-Lume-Revision evita reenviar listas sem alterações.
As playlists usam a edição mais recente por ID e lápides de exclusão. Curtidas, artistas e álbuns são unidos. As reproduções usam o maior contador por faixa para evitar duplicação em reenvios. Os recentes e a posição são aplicados sem interromper a reprodução local. A playlist Baixadas · Lume Link reúne referências compartilhadas. TV e PC tentam obter o áudio do catálogo em sequência enquanto estiverem ociosos, com espaço livre. Cada instalação só marca o arquivo como baixado após o download local. Na versão 8.0.9 esse canal só opera na mesma rede. Não transporta MP3 privados nem guarda áudio na nuvem. A partir da candidata 8.1.0, a rota de biblioteca permite sincronizar metadados entre redes diferentes.

### Como funciona hoje
- **Biblioteca local**: `App/LibraryStore.swift`, `android/.../data/LibraryStore.kt`, `windows/main.go` (`AccountState` + `/api/state`).
- **Backup na nuvem (`LibraryBackupService.swift` / `LibraryBackup.kt`)**:
  - Formato versionado `LibraryV1` (`v = 1`) com `playlists`, `liked`, `followed`, `deletedPlaylists` (tombstones com timestamp `at`).
  - **Regra de mesclagem (`LibraryMerge.merge`)**: união por `id`; em colisão vence o maior `updated` (empate favorece local); tombstone com `at > updated` remove a playlist e impede que volte de outro aparelho.
  - Se o JSON exceder `MAX_BYTES`, reduz automaticamente removendo `artworkUrl`/`album` redundantes (`withArtwork = false`).
- **Lume Link (`App/LumeLinkService.swift`, `android/.../link/LumeLink.kt`, `windows/main.go` `/lume-link/ping` & `/lume-link/pair`)**:
  - TV e Windows exibem `lumelink://pair` para conexão local por POST a `http://<ip>:<porta>/lume-link/pair`.
  - No vínculo v2, o celular envia o acesso e a biblioteca em um envelope cifrado. Windows e TV respondem com `syncBack`. A chave de sincronização é separada do token da sessão do celular.
- Testes automatizados: `LibraryMergeTest.kt`, `AccessSelfTest.swift`.

---

## 9. Controle de Acesso, Teste Grátis, Pix (Mercado Pago), Stripe, PIN e Transferência

### Indicação pelo site e pelo app · painel v49 e app 8.1.2

- O link principal abre a apresentação do produto. O site também reconhece os links antigos que terminam em #vitalicio. A origem é uma referência pública de 24 caracteres hexadecimais em armazenamento local. Quando duas abas disputam a origem, o clique no instalador recupera a referência da aba usada. O QR opcional em Baixar leva ao mesmo site com a referência, sem e-mail ou credenciais.
- Na compra web, docs/acesso.js transmite essa origem somente na criação de pedido. Um Pix já criado continua com a origem original. Em Android móvel e iOS, PurchaseService abre /continuar no navegador padrão antes de pedir um Pix novo. A URL leva no fragmento o SHA-256 de "lume.music.pix.v1:" + segredo aleatório de 32 bytes em hexadecimal + ":" + device. A página não recebe o segredo nem o identificador do aparelho. A página confirma em /api/purchase/origin a indicação ou a visita direta. O app aguarda a saída e a volta para primeiro plano ou um retorno com o desafio correto e também exige confirmação de /api/purchase/origin/status. Checa a atividade e o prazo de dois minutos de novo após a rede. Se o recibo não chegar, a tentativa expira antes de criar um Pix. No iOS, a página orienta a volta manual inclusive no LiveContainer. O botão de retorno pelo esquema do app é opcional.
- O painel usa a tabela adicional referral_handoffs da migração 0015. Confere a origem, o desafio, o prazo de dez minutos e, para comissões, o divulgador ativo. O lote de criação reserva o recibo para um pedido beta ou consome o recibo de preço normal. A confirmação final do preço beta consome a reserva. Na recusa concorrente, a substituição só pode transferir esse vínculo de um pedido cancelado, sem pagamento, de preço menor, do mesmo aparelho. Um recibo consumido só admite essa transferência na mesma tentativa interna para o pedido exato. A comissão é calculada após Pix aprovado. A indicação pública não vence pelo relógio. Trocar de navegador ou aparelho e apagar o armazenamento podem impedir a associação.
- TV, Fire Stick e Windows do Music continuam usando o fluxo de ativação já existente. A compra é pelo celular ou site. Não há sessão de compra nativa nova nesses aparelhos. Stripe em USD, liberações manuais e resgates de código permanecem fora da comissão de Pix. Etiquetas de origem são locais, sem sincronização de dados comerciais pela biblioteca.

### Divulgadores — produção de referência anterior à proposta, painel v47 e checkout de 31/12/2026

- `docs/acesso.js` só transmite `ref` para um novo Pix web quando existe um único identificador válido na URL atual. Sem cookies de atribuição. A visita pelo link seguida de compra independente no aplicativo continua direta.
- `worker/compras.js` resolve o identificador ativo no próprio INSERT. Pedidos já existentes conservam o preço e a atribuição original. Referência ausente, inválida, desconhecida ou pausada gera venda direta. A pausa vale para novas compras.
- `worker/partners.js` implementa `/api/admin/partners` sob a autenticação do painel. POST cadastra nome único preservando a grafia e normalizando espaços, caixa e diacríticos para comparação. Permite pausar ou reativar. GET consulta o mês de `paid_at` em Brasília (UTC−03), com detalhamento por referência em páginas de 50. A aba em `worker/index.js` atualiza os totais a cada 30 segundos enquanto visível.
- A consulta conta cada pedido Pix pago com ID do Mercado Pago e estado `approved/accredited` uma vez. O valor recebido, quando conhecido, precisa cobrir o total original. A aprovação manual de um Pix insuficiente recebe `pix_manual`. Se há código associado, precisa estar presente e ativo. Revogar retira a venda do mês original, reativar restaura a venda elegível e apagar um código revogado não restaura a comissão. Cada comissão usa 30% do valor bruto do pedido, arredondado ao centavo. O saldo do dono é anterior às taxas. O relatório inclui Pix automáticos diretos, exclui Stripe e liberações manuais e reflete estornos identificados no mês original. Repasse e controle de quitação ficam com o administrador.
- `0014_referral_partners.sql` adiciona `referral_partners`, `purchases.partner_ref` anulável e índices. Backup restaurado e validado antes da migração. A versão 46 aplicou a 0014 com a interface anterior. A versão 47 publicou a aba Divulgadores após conferir as estruturas. O Worker definitivo não contém a função temporária de cópia. Preserve a origem nas vendas antigas e o histórico em qualquer reversão.

### E-mail do Pix no Android em 8.1.0

Na revisão 2, `CloseRow` fica em um cabeçalho fixo de `InputDialog`, antes do conteúdo rolável. `RevealCodeDialog`, `CodeEntryDialog`, `RestoreDialog` e `EmailRecoveryDialog` usam a mesma janela isolada. Na tela de playlist, `LibraryScreens.kt` separa os botões de compartilhar e excluir por 8 dp.

`UpgradeSheet.kt` abre a compra em `InputDialog(sheet = true)`, isolando o campo de e-mail do gesto que dispensa o teclado na tela principal. O ajuste da altura com o teclado permanece rolável. Em alturas abaixo de 790 dp, título e ícone dividem a linha com o botão de fechar, deixando mais espaço para o campo e a ação. A altura do teclado não muda esse cabeçalho em meio à digitação. O mesmo `BasicTextField` inclui o ícone e todo o fundo do campo. Preserva texto em composição e cursor, e `UpgradeModel.loadOrder` limpa os espaços das bordas e normaliza caixa ao enviar. O teclado pode ser fechado pelo usuário. Ao receber o pedido, `PixSection` usa `BringIntoViewRequester` uma vez para revelar o QR e o botão de cópia, depois que o teclado se recolhe. Não ligar o reposicionamento automático ao fechamento nem registrar dados de compradores. Os testes sem internet de `android/tests/pix` ficam fora de `app/src`.

### Como funciona hoje
- **Endereço do painel**: lido dinamicamente de `config/painel.json` (`https://lume-music-painel.adriano-s-almeida.chatgpt.site`, `required: true`).
- **Site (`docs/index.html`, `docs/acesso.js`)**:
  - Formulário `#vitalicio` pede e-mail válido (`#vit-email`), chama `POST /api/purchase/create` (`{ device, platform: 'web', app: 'site', method: 'pix', email }`).
  - Recebe Pix dinâmico do Mercado Pago (`automatic: true`, `copiaECola` EMV BR Code com CRC-16), gera QR SVG localmente (`qrSvg` baseado em Project Nayuki — validado via CoreImage) e consulta `GET /api/purchase/status?order=...&device=...&statusVersion=2` a cada 5 s enquanto a aba está visível.
  - **Continuidade (PR #3, 2026-12-15)**: o pedido (`lume.web.order` em `localStorage`) é **preservado** em estados incertos (`not_found`, timeout, `expired`, `canceled`, `failed`) com link direto para `/obrigado?order=LM-XXXXXX`, porque o painel v36 aceita aprovação tardia de Pix marcado como expirado.
- **Apps nativos (`App/AccessService.swift`, `App/PurchaseService.swift`, `App/UpgradeView.swift`, `android/.../access/AccessService.kt`, `PurchaseService.kt`, `ui/UpgradeModel.kt`, `ui/screens/UpgradeSheet.kt`)**:
  - Teste grátis automático na primeira abertura.
  - Compra Vitalícia: Pix (BRL, padrão no Brasil inclusive por fuso horário mesmo sob VPN/Starlink/Private Relay) e Stripe (USD fora do Brasil).
  - Trava anti-duplicidade: antes de criar novo pedido, `checkPaidOrderForDevice()` verifica `/api/purchase/status` e `POST /api/purchase/restore` por `deviceId`.
  - Recuperação e transferência: código vitalício (6 chars), PIN (6 dígitos), pergunta de recuperação (`/api/purchase/pin/question`, `/api/purchase/pin/recover`) e transferência de aparelho (`/api/purchase/transfer`, `/api/purchase/transfer-code`, limite de 3 transferências em 30 dias).
- Testes automatizados: `scripts/checkout-continuity.test.mjs`, `AccessServiceTest.kt`, `PurchaseProtectionTest.kt`, `RecoveryPinTest.kt`, `AccessSelfTest.swift`.

---

## 10. Descoberta, Paradas (18 Países), Rádio Mundial, Podcasts, ListenBrainz, Widget e i18n (24 Idiomas)

### Busca por categoria em 8.1.1

- A referência é `App/SearchView.swift`. Android celular e TV compartilham `searchScopes` e `CatalogSearch` com Tudo, Músicas, Artistas, Álbuns, Playlists e Letras. Cada fonte publica separadamente. A falha de uma fonte preserva as demais.
- `TvSearchState` preserva consulta, filtro e resultados ao abrir detalhes. Foco e seleção são distintos. O controle navega entre campo, pílulas e grade. OK ativa o filtro. A abertura de uma coleção remota não a salva na biblioteca. Ao voltar durante a carga, `CatalogResults.finished` mantém as seções concluídas, inclusive vazias, e só as pendentes voltam a ser consultadas. Mudar termo ou filtro reinicia o estado. As solicitações de foco da busca toleram a remoção do componente.
- No Windows a rota de busca mantém termo e categoria. `/api/catalog` consulta artistas, álbuns, playlists e letras e `/api/catalog/tracks` recebe tipo permitido e ID numérico. Ambas as rotas aceitam apenas GET com Host de loopback 127.0.0.1 e porta, com consulta de até 200 caracteres. A prévia usa o cliente HTTP do app e preserva páginas recebidas até o limite de 500 entradas. A importação permanece separada. Focar o termo preenchido não dispara pesquisa. Recentes mantêm o filtro. As setas sem modificadores navegam nos resultados e Espaço aciona a seleção. A navegação deixa passar Ctrl e Meta com setas. Ctrl + direita e Ctrl + esquerda mudam de faixa na grade, no álbum e na playlist. Músicas mantém o serviço anterior. A interface cancela pesquisas superadas, oferece teclado e mouse e usa traduções geradas para os 24 idiomas.
- A consulta temporária não é preferência compartilhável. Não há novo dado de conta para sincronizar. Ações existentes de biblioteca e fila seguem por seus próprios fluxos.

### Como funciona hoje
- **Explorar & Paradas**: `ChartsService`, `CatalogExplorerService`, `RegionService` (18 países, 20 gêneros), `windows/explore.go`.
- **Rádio Mundial**: `WorldRadioView.swift` / `WorldRadioScreen.kt` / `/api/radios` (diretório aberto Radio Browser com metadados ICY ao vivo `liveRadioNowPlaying`).
  - **Brasil → Rio Grande do Norte (RN)** — O filtro `br-rn` lê 11 entradas de `windows/style/radios-rn.json` sem consultar o diretório. O áudio continua dependendo da internet. Preservar os IDs `curated_rn_*` ao atualizar URLs. A lista geral do Brasil combina o diretório com o catálogo local.
  - **Integração** — `WorldRadioView.swift` usa o recurso de `project.yml`. `LumeApp.kt` carrega o mesmo JSON nos assets para `WorldRadioScreen.kt` no celular e na TV. No Windows, `web/app.js` envia o filtro a `/api/radios` e `withPotiguar` usa o JSON incorporado em `potiguar.go`. Validar o catálogo nos testes Potiguar das três bases e conferir o áudio ao trocar uma URL.
- **Podcasts**: `PodcastsView.swift` / `PodcastsScreen.kt` / `/api/podcasts` (parser RSS XML).
- **Scrobble**: `ListenBrainzService.swift` / `ListenBrainz.kt` (regra: scrobble após 50% ou 240 s ouvidos; ex.: faixa de 200 s exige ≥100 s).
- **Widget**: `LumeWidget/` (iOS App Group `group.com.adriano.lumemusic` + `WidgetBridge.swift`), `widget/LumeWidget.kt` (Android).
- **i18n (24 idiomas)**:
  - Apps: `i18n/<lang>.json` + `i18n/languages.json` + `App/Localization.swift` + `android/.../i18n/Lang.kt` + `scripts/i18n_check.py`.
  - Site: `docs/idioma.js` (`settings.raw`, índice posicional) + `docs/lang/<lang>.json` (23 arquivos; **cada JSON deve ter exatamente `settings.raw.length + 1` strings**, onde o último item é o rótulo `"Automático"`).
- Testes automatizados: `ExploreTest.kt`, `HomeEngineTest.kt`, `PodcastsTest.kt`, `ListenBrainzTest.kt`, `RegionTest.kt`, `I18nTest.kt`, `windows/explore_test.go`, `windows/tests/explore.cjs`.

---

## 11. Pipeline de Build, Assinatura, Verificação e Publicação

O grupo `.family-links` em `docs/index.html` abre os sites do Lume TV Player e do Marginália. Os ícones são internos a `docs/assets/`. O seletor de idiomas continua sendo inserido antes do botão de download. Esses atalhos externos são independentes do checkout e das URLs dos instaladores.

### Nome do IPA no download

O atualizador de iOS em `App/UpdateService.swift` exige que o último componente da URL seja `Lume-Music-iPhone.ipa`. Mantenha esse arquivo na release, no manifesto e na lista dos oito hashes. Para o download manual no GitHub, publique também uma cópia idêntica chamada `Lume-Music-iPhone-X.Y.Z.ipa` e use esse link no README. Quando a cópia está presente, `scripts/check-downloads.py` compara os bytes com o IPA verificado.

Em `docs/index.html`, o atributo `download` e o último segmento do link têm o mesmo nome com a versão. Atualize também o nome no guia e nas traduções. O `docs/site.js` conta os cliques por versão no navegador e insere o número das repetições antes de `.ipa`. Sem armazenamento local, o contador dura até a página ser recarregada. O `docs/_worker.js` confere a versão contra o manifesto local ou a estável 7.2.1, serve os bytes do arquivo original e indica o nome em `Content-Disposition`. Os links anteriores continuam válidos.

### Distribuição e ativação em 8.1.1

Os dois APKs têm o mesmo identificador, versão e certificado, com TV_EDITION ativado apenas no FireStick. No Windows, mantenha o build em main.go, web/app.js e nas revisões de recursos de web/index.html e web/master.js. O instalador e os quatro ZIPs usam os mesmos executáveis por arquitetura e compatibilidade. O iPhone preserva a busca original e acompanha a versão de distribuição, inclusive no widget.

O site (`docs/index.html`, `guia.html`, `termos.html` e `idioma.js`) apresenta compartilhamento, dados da sincronização e atualização sobre a versão anterior em 24 idiomas. O QR de vínculo continua necessário no primeiro uso ou quando o aplicativo o solicitar. Editar uma lista não exige repetir o vínculo Vitalício v2. O arquivo `docs/version.json` mantém as quatro plataformas de produção opcionais e conserva `androidTest` separado. A alternativa `estavel/7.2.1` tem manifesto próprio.

O painel consulta `app_updates` para a oferta automática. Eventos de publicação de releases podem importar imediatamente Android e iPhone. Em uma entrega com ativação posterior, isole o evento durante a publicação, restabeleça o estado anterior e confira a consulta de cada plataforma. O painel importa Android e iPhone a partir do site mediante confirmação. O Windows tem controle próprio. Consultas manuais de versão nos clientes compatíveis também podem ver os arquivos públicos.

### Versões & Arquivos que devem andar juntos em toda release (`vX.Y.Z` / build `N`)
1. **iOS**: `project.yml` (`MARKETING_VERSION` e `CURRENT_PROJECT_VERSION` em `LumeMusic` e `LumeWidget`), depois `xcodegen generate` e `scripts/build-ipa.sh` -> gera `outputs/X.Y.Z/ios/Lume-Music-X.Y.Z-Claude.ipa` (renomear/publicar como `Lume-Music-iPhone.ipa`).
2. **Android Celular**: `android/app/build.gradle.kts` (`versionCode`, `versionName`), rodar `JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home" ./gradlew assembleRelease` -> `Lume-Music-Android.apk`.
3. **Android TV / Fire Stick**: rodar `JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home" ./gradlew assembleRelease -PlumeTV=true` -> `Lume-Music-FireStick.apk`.
4. **Windows (64b/32b × Portátil/Legacy + Instalador NSIS)**:
   - Atualizar `windows/main.go` (`appVersion`, `appBuild`), `windows/winres/winres.json` (`version`, `file_version`, `product_version`, `Comments`), `windows/installer.nsi` (`VERSION` e `OutFile`).
   - Rodar `~/go/bin/go-winres make --arch amd64,386` dentro de `windows/`.
   - Compilar `Portatil` com Go moderno (`go 1.25`) e `Legacy` (Win 7/8) com **Go `1.20.14`** (`GOOS=windows CGO_ENABLED=0 GOARCH=amd64|386`).
   - **ATENÇÃO (`scripts/check-downloads.py`):** empacotar os 4 ZIPs portáteis contendo **APENAS `LumeMusic.exe`** (o `jchv/go-webview2@56598839c808` embute `WebView2Loader.dll` dentro do `.exe`, verificado por hash SHA-256 em `check-downloads.py`!).
   - Gerar instalador universal com `makensis -V2 installer.nsi` -> `Lume-Music-Windows-Instalador.exe`.
5. **Verificação obrigatória pré-publish**:
   - Gerar `SHA256.txt` dos 8 binários (`Lume-Music-Android.apk`, `Lume-Music-FireStick.apk`, `Lume-Music-iPhone.ipa`, `Lume-Music-Windows-Instalador.exe`, `Lume-Music-Windows-64bit-Portatil.zip`, `Lume-Music-Windows-32bit-Portatil.zip`, `Lume-Music-Windows-64bit-Legacy.zip`, `Lume-Music-Windows-32bit-Legacy.zip`).
   - Publicar a GitHub Release `vX.Y.Z` com os 8 binários + `SHA256.txt`.
   - Atualizar na `main`: `docs/version.json`, `docs/downloads/SHA256.txt`, `docs/index.html`, `docs/guia.html`, `docs/site.js`, `docs/idioma.js`, `docs/lang/*.json`, `README.md`, `diario-ia/*`.
   - Validar localmente com `(cd docs/downloads && sha256sum -c SHA256.txt)` e `PATH="$HOME/Library/Android/sdk/build-tools/36.0.0:$PATH" python3 scripts/check-downloads.py`.
   - Push na `main` -> dispara `.github/workflows/deploy-pages.yml` -> publica automaticamente no Cloudflare Pages (`https://lume-music-enq.pages.dev/`).
   - **Atenção ao `docs/_worker.js`**: a rota `/version.json` faz `HEAD` em tempo real nas 4 URLs da GitHub Release antes de servir o manifesto; se algum asset faltar na release, retorna `503`.
6. **Cópia local / LiveContainer no iPhone do Adriano**:
   - Cópia no Mac: `/Users/adrianoalmeida/LiveContainer/Lume-Music-X.Y.Z.ipa`.
   - Cópia direta para o iPhone pareado (via CoreDevice):
     `xcrun devicectl device copy to --device <UDID> --source <ipa> --destination Documents/Lume-Music-X.Y.Z.ipa --domain-type appDataContainer --domain-identifier com.kdt.livecontainer.73HPGSC9QX`.
