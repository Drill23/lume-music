# Regras Permanentes de Recomendação e Fila ("A seguir") — Lume Music

> **OBRIGATÓRIO em todas as versões futuras (Android, Android TV / Fire Stick, iPhone / iOS e Windows).**
> Nenhuma atualização pode violar estas 6 regras. Todas estão cobertas por testes automatizados de regressão.

## 1. Nunca sequestrar uma música individual com `stationBatch(gênero amplo)`
- `SmartRadio.stationBatch(style, ...)` **SÓ** pode rodar quando `anchor.radioGenre != null` (ou seja, quando o usuário apertou **"Tocar tudo" / "Tocar inéditas"** dentro de uma parada ou estação de gênero travada).
- Quando o usuário toca em **uma música específica** (Busca, Início, Continuar ouvindo, Feito para você, Explorar, Curtidas, Recentes), `playSingle` limpa `radioGenre = null` e a fila **"A seguir"** é gerada pela **rádio coerente da faixa/artista** (`SmartRadio.nextBatch` / `/api/radio`), NUNCA por sorteio aleatório de artistas genéricos de `genres.json["artists"][style]`.
- **Por que isso existiu no passado (bug da 8.0.5/8.0.6):** `MusicStyle.station(anchor)` caía em `MusicStyle.genre(anchor)` mesmo com `radioGenre == null`, fazendo músicas como *"Automotivo Sentabilidade Das Taradas — dj vitinho br"* dispararem `stationBatch("funk_br")`, que ignorava o artista e enchia a fila com `Anitta`, `Ludmilla`, `Pedro Sampaio` e `MC Loma`.

## 2. Co-escuta por faixa (`RDAMVM<videoId>`) + Trava rígida de Gênero e Sub-ritmo (`followCoherent`)
- Para rádio de música individual, o grafo de co-escuta por faixa do YouTube Music (`RDAMVM<videoId>`) combina com artistas relacionados do Deezer, ambos filtrados por `MusicStyle.followCoherent(anchor, candidates)` (Android/iOS) e `followCoherent(seed, pool)` (Windows).
- Para sub-ritmos de nicho/pista (como `funk_automotivo`: Automotivo, Mandelão, MTG, Paredão, Bruxaria, DJs), a co-escuta por faixa (`RDAMVM`) tem prioridade absoluta porque acerta exatamente o mesmo ritmo e os mesmos DJs (como o Spotify), evitando o funk pop genérico do Deezer `/related`.

## 3. Separação obrigatória de sub-ritmos (`substyles` em `windows/style/genres.json`)
- O macro-gênero `funk_br` continua unificado para o chip **Funk & Trap BR** do Radar, mas a fila **"A seguir"** separa rigidamente 4 sub-ritmos incompatíveis:
  - `funk_automotivo`: Automotivo, Mandelão, MTG, Montagem, Paredão, Bruxaria, Ritmada, DJs de automotivo/baile.
  - `funk_pop`: Anitta, Ludmilla, Pedro Sampaio, MC Loma, Luísa Sonza, Pabllo Vittar, Lexa, Pocah, Kevinho, Dennis DJ, MC G15.
  - `funk_consciente`: MC Hariel, MC Ryan SP, MC IG, MC Kevin, MC Livinho, MC Don Juan, MC PH, MC Paiva, MC Marks, MC Daniel, MC Davi, MC Poze, MC Cabelinho.
  - `trap_br`: Matuê, Teto, WIU, Veigh, KayBlack, Orochi, Tz da Coronel, Chefin, Borges, Oruam, Kyan, Yunk Vino, Sidoka, Major RD, Xamã, Hungria.
- Uma música de `funk_automotivo` **NUNCA** pode receber `funk_pop`, `funk_consciente` ou `trap_br` na fila "A seguir".

## 4. Firewall rígido contra vazamento entre gêneros e Anime/OST
- `followCoherent` rejeita qualquer candidato cujo gênero identificado seja diferente do gênero da música-semente (ex.: Pop **NUNCA** recebe `sertanejo_univ`, `sertanejo_modao`, `funk_br`, `eletronica`, `pagode`, `forro`, `gospel` ou `soundtrack`).
- `genres.json["markers"]["soundtrack"]` inclui marcadores de anime/trilha (`anime`, `naruto`, `shippuden`, `opening`, `ending`, `ost`, `one piece`, `dragon ball`, `bleach`, `jujutsu`, `demon slayer`, `attack on titan`) para que trilhas de anime **NUNCA** fiquem sem gênero e nunca vazem em Pop ou outros estilos.

## 5. Listas misturadas e telas de descoberta na TV, celular e Windows
- Tocar em **uma música individual** em:
  - **Busca** (`TvSearchPage`, `SearchScreen`, `SearchView`, Windows `#topRes`)
  - **Feito para você** (`TvForYouPage`, `ExploreScreens`, `ExploreView`)
  - **Início / Continuar ouvindo / Top / Curtidas / Recentes** (`TvHomePage`, `TvLibraryPage`, Windows `#quick`)
  - **Explorar -> Gênero** (`TvGenrePage` linha individual)
  deve sempre chamar `playSingle` / `playOne` (fila coerente com AQUELA música).
- Em `TvGenrePage` (Android TV / Fire Stick), a lista exibida deve passar por `MusicStyle.chartTrack(it, g.id, sub)` — nunca `visibleInChart` sem filtro de gênero.
- Álbuns, Playlists e páginas de Artista preservam a reprodução sequencial da lista (`continuesList = true`), e os botões **"Tocar tudo" / "Tocar inéditas"** tocam a lista verificada.

## 6. Testes obrigatórios antes de qualquer release
Antes de publicar qualquer build nova, verificar obrigatoriamente:
1. **Automotivo Sentabilidade Das Taradas (`dj vitinho br`)**: fila "A seguir" deve trazer faixas de Funk Automotivo/Mandelão/DJs e **0** faixas de `Anitta`, `Ludmilla`, `Pedro Sampaio`, `MC Loma`, `MC G15`, `Jorge & Mateus` ou `Pop`.
2. **Lady Gaga — Alejandro (`Pop`)**: fila "A seguir" deve trazer Pop coerente e **0** faixas de `Jorge & Mateus`, `DJ Glenner`, `MC IG`, `David Guetta` ou `Naruto`.
3. **Taylor Swift — Long Live (`Pop`)**: fila "A seguir" deve trazer Pop coerente e **0** faixas de `DJ Glenner`, `David Guetta`, `MC IG`, `Jorge & Mateus` ou `Naruto`.
