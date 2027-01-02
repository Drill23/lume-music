# Lume Music

**Site:** https://lume-music-enq.pages.dev/ (espelho: https://drill23.github.io/lume-music/)

**Downloads (v8.1.2 · Build 85)** · [iPhone 8.1.2 (IPA)](https://github.com/Drill23/lume-music/releases/download/v8.1.2/Lume-Music-iPhone-8.1.2.ipa) · [Android 8.1.2 (APK)](https://github.com/Drill23/lume-music/releases/download/v8.1.2/Lume-Music-Android.apk) · [Android TV / Fire Stick 8.1.2 (APK)](https://github.com/Drill23/lume-music/releases/download/v8.1.2/Lume-Music-FireStick.apk) · [Windows 8.1.2 (Instalador EXE)](https://github.com/Drill23/lume-music/releases/download/v8.1.2/Lume-Music-Windows-Instalador.exe)

Player de música nativo para **iPhone** (SwiftUI, estética Prisma Liquid Glass), **Android e Fire Stick / Android TV** (Kotlin + Jetpack Compose + Media3, pasta `android/`) e **Windows** (Go + WebView2, pasta `windows/`), com 10 Palcos interativos, DSP real, importação ilimitada de playlists e sincronia bidirecional Lume Link.

---

## 🧭 Diário de Bordo & Registro Vivo de Arquitetura (para IAs e Manutenção)

> **Para qualquer Inteligência Artificial ou desenvolvedor trabalhando neste repositório:** leia estes arquivos **antes** de modificar qualquer função e atualize-os **depois** de toda mudança para nunca quebrar recursos que já funcionam e garantir rollback imediato.

- **[`AGENTS.md`](./AGENTS.md)** (e [`CLAUDE.md`](./CLAUDE.md)) — Protocolo obrigatório de boot, topologia de branches (`main` vs `release/X.Y.Z`), regras invioláveis e checklist pós-alteração.
- **[`diario-ia/ARQUITETURA-FUNCIONAL.md`](./diario-ia/ARQUITETURA-FUNCIONAL.md)** — Mapa técnico vivo de **todas as funções em produção** (áudio/DSP/crossfade, resolução de streams, rádio/Radar, importação ilimitada, 10 Palcos, letras, offline, backup/Lume Link, Pix/Stripe, i18n, build & assinatura) com arquivos exatos, símbolos e invariantes.
- **[`diario-ia/DIARIO-DE-BORDO.md`](./diario-ia/DIARIO-DE-BORDO.md)** — Diário cronológico de todas as alterações feitas no app e no site, com **como funcionava ANTES**, **como funciona AGORA**, testes executados e **receita exata de rollback**.
- **[`REGRAS-RECOMENDACAO.md`](./REGRAS-RECOMENDACAO.md)** — As 6 regras permanentes de fila "A seguir", separação de sub-ritmos e firewall de gênero/anime.

---

## Novidades da versão 8.1.2 (Build 85)

- O link de divulgação abre a página do produto. Para manter a indicação, use o mesmo navegador na visita e na compra.
- No Android e no iPhone, o primeiro Pix abre uma página de confirmação. Aguarde a mensagem e volte ao aplicativo. Se estiver no LiveContainer, retorne pelo seletor de apps.
- Na TV, no Fire Stick e no Windows, use seu código de ativação como de costume.

Instale por cima da versão anterior para preservar a biblioteca. No celular Android, use o APK Android. Para Android TV ou Fire Stick, use o APK FireStick.

## Novidades da versão 8.1.1 (Build 84)

- **Busca na TV e no Fire Stick.** Digite o nome do artista, desça até os filtros, escolha **Álbuns** e aperte **OK**. Ao voltar de uma coleção, você encontra a mesma busca.
- **Windows.** Use o mouse ou as setas para escolher **Tudo**, **Músicas**, **Artistas**, **Álbuns**, **Playlists** ou **Letras**. Ctrl + direita e Ctrl + esquerda continuam passando para a próxima faixa e voltando à anterior.
- **Celular.** Os filtros do Android e da TV usam as mesmas consultas. O iPhone mantém os filtros que já oferecia. Instale por cima da versão anterior para preservar sua biblioteca.

## Novidades da versão 8.1.0 (Build 83)

- **Playlists por link.** Abra a playlist e escolha **Compartilhar**. Quem receber o link pode ver as faixas e importar uma cópia no Lume Music. O link vale por até 30 dias e pode ser cancelado. A página também oferece CSV e busca por faixa no Spotify, Apple Music, YouTube Music e Deezer.
- **Sincronização automática.** Com o Vitalício, edite sua playlist no celular, no PC ou na TV. As mudanças aparecem nos demais aparelhos vinculados quando estão online. A biblioteca inclui favoritos, histórico e posição de reprodução. Os arquivos de áudio locais ficam no aparelho de origem.
- **Teclado no Android.** Corrigimos o fechamento do teclado ao digitar o e-mail para pagar por Pix. Também ajustamos os campos de código e recuperação de compra.
- **Como atualizar.** Instale por cima, sem desinstalar. Atualize o celular primeiro e abra o aplicativo com internet. Depois atualize o PC e a TV. Vínculos Vitalício v2 continuam válidos. Leia o QR Code de vínculo apenas quando solicitado.

## Novidades da versão 8.0.14 (Build 82)

- Na TV Box, Android TV e Fire Stick, **Vinil**, **Cassete** e **Capa** abrem diretamente no player nativo. O botão **Palcos** continua disponível para experimentar os outros visuais.
- O player aguarda a primeira imagem do modo escolhido antes de exibir a tela. Corrigimos uma incompatibilidade com versões antigas do WebView que podia deixar a tela azul na abertura.
- Android, iPhone e Windows também recebem proteção contra abertura incompleta do player. A atualização mantém a preferência de capa da conta e não exige desinstalação.

## Novidades da versão 8.0.13 (Build 81)

- Corrigimos a leitura do QR do Lume Link em telas de computador e TV. No Windows, use **Ampliar QR** se a câmera tiver dificuldade.
- O Android ganhou uma segunda tentativa de leitura para telas brilhantes. No iPhone, um QR inválido já não interrompe a leitura do próximo código.
- A conexão protegida pode ser repetida se a resposta se perder. Também é possível usar **Copiar link** no Windows e **Colar link** no Lume Music do celular. O link é privado e deve ser usado somente nos seus aparelhos.
- Atualize o celular e o computador ou a TV sem desinstalar. Na mesma rede local, abra **Configurações → Conectar TV ou Windows** no celular e leia o código atual.

## Novidades da versão 8.0.12 (Build 80)

**Escolha a próxima música ou salve em uma playlist** sem sair da lista.

- No iPhone e no Android, deslize a música para a direita para tocar a seguir. Deslize para a esquerda e escolha uma das suas playlists. Nos carrosséis, use o título da faixa.
- No Windows, arraste a faixa com o mouse ou use o menu. O seletor mostra todas as playlists.
- No Android TV e Fire Stick, segure OK e solte sobre uma música, ou pressione Menu. Escolha a ação com o controle.
- A fila mantém a música atual, mesmo no aleatório. A programação das rádios ao vivo fica de fora.

Atualize os aparelhos vinculados, inclusive o celular, e abra o Lume Music com internet para sincronizar as ações. A sincronização envia a escolha da próxima faixa e a adição à playlist. Arquivos privados do aparelho continuam locais. A próxima faixa expira na sincronização após 30 minutos para evitar tocar pedidos antigos.

Instale sobre a versão atual, sem desinstalar.

## Novidades da versão 8.0.11 (Build 79)

**11 rádios do Rio Grande do Norte** no iPhone, Android, Android TV, Fire Stick e Windows.

Em **Rádios ao vivo → Brasil → Rio Grande do Norte (RN)**, encontre as emissoras por cidade.

- **Natal** — 98 FM (98,9), 96 FM (96,7), 97 FM (97,9), 95 Mais FM (95,9), Mix FM (103,9) e 104 FM (104,7).
- **Parnamirim** — Parnamirim FM (87,7).
- **Goianinha** — Goianinha FM (87,9).
- **São José de Mipibu** — Olho D’Água FM (87,9).
- **Canguaretama** — Manguezal FM (104,9).
- **Pipa, Tibau do Sul** — Pipa Way (online).

A lista regional está incluída no aplicativo. É preciso internet para ouvir. Atualize por cima da versão atual para manter a biblioteca, os favoritos e os ajustes.

## Novidades da versão 8.0.10 (Build 78)

Escolha o estilo em **Ajustes → Estilo do player** no celular, **Estilo padrão do palco** na TV ou **Palco** no Windows. Os dez estilos valem para músicas, inclusive as importadas, estações de rádio e podcasts. Depois que você fixa o padrão nos ajustes, experimentar outro palco durante a reprodução só muda a faixa atual.

Atualize os aparelhos por cima e abra o app no celular com internet. A conta vinculada pelo Lume Link recebe o estilo mesmo quando os outros aparelhos estão em redes diferentes. Em aparelhos sem vínculo, use o QR. Sem internet, o player mantém a última escolha salva. Ao reconectar, vale a escolha mais recente.

## Novidades da versão 8.0.9 (Build 77)

**Atualize primeiro o Lume Music no celular, sem desinstalar.** Depois atualize o Windows, a Android TV ou o Fire Stick. Em cada um desses aparelhos, será necessário ler o novo QR uma vez, mesmo que já estivesse conectado.

1. Conecte o celular e o outro aparelho à mesma rede.
2. No Lume Music do celular, abra **Ajustes → Conectar TV ou Windows** e use a câmera do app para ler o QR.
3. Mantenha os dois apps abertos para sincronizar a biblioteca da conta vitalícia. As alterações podem levar alguns segundos para aparecer.

- Playlists importadas no computador passam a aparecer no celular. O Lume Link também compartilha curtidas, artistas seguidos, álbuns, histórico e posição de reprodução.
- A playlist **Baixadas · Lume Link** reúne as músicas compartilhadas. A TV e o computador tentam baixar as faixas do catálogo quando estão ociosos e têm espaço livre. Arquivos pessoais ficam no aparelho de origem.
- Ajustamos a abertura de músicas em TVs com conexão lenta e a aparência dos botões Capa e Play/Pause no Android.

Se o endereço de rede do computador ou da TV mudar, leia o QR novamente.

[Baixar o Lume Music](https://lume-music-enq.pages.dev/#baixar) · [Guia de instalação](https://lume-music-enq.pages.dev/guia.html)

## Novidades da versão 8.0.8 (Build 76)

- **Animação do Disco de Vinil, Cassete e Álbum blindada na TV (Android TV / Fire Stick):** corrigido o travamento do disco de vinil em TVs com animações do sistema reduzidas (`ANIMATOR_DURATION_SCALE = 0x` / `prefers-reduced-motion`) ou após protetor de tela/standby, com recuperação automática caso a WebView da TV interrompa `requestAnimationFrame` e retomada limpa em `ON_RESUME` (funcionando em músicas e rádios ao vivo).

## Novidades da versão 8.0.7 (Build 75)

- **Importação de playlists SEM LIMITE de músicas (iPhone, Android, Fire Stick e Windows):** superado o antigo limite de 100 faixas do Spotify (via paginação Pathfinder de 500 faixas/página com fallback automático para embed, testado ao vivo com +5.290 músicas), do YouTube Music (paginação completa via `continuation`), do Deezer (removido o teto de 2.000 faixas) e do Apple Music (`limit=200` em álbuns + extrator SSR).
- **Novo importador nativo no Windows:** importe links do Spotify, YouTube Music, Deezer, Apple Music, Amazon Music, Tidal, vários links de uma vez ou arquivos CSV/M3U/TXT direto no PC (com sincronização bidirecional para o celular via Lume Link).
- **Multi-link no iPhone:** suporte a colar vários links de playlist de uma só vez no iOS, em paridade com o Android.
- **Diário de Bordo & Registro Vivo para IAs no GitHub:** documentação técnica estruturada (`AGENTS.md`, `diario-ia/ARQUITETURA-FUNCIONAL.md`, `diario-ia/DIARIO-DE-BORDO.md`) preservando o histórico completo e receitas de rollback.

## Novidades da versão 6.3.1

- **Pix no Brasil blindado em Real (R$):** aparelhos em fuso horário do Brasil agora mantêm Pix em Real como padrão mesmo sob VPN, iCloud Private Relay, Starlink ou IP geolocalizado fora do país, e o cache de preço em USD nunca vaza para a tela do Pix.
- **Sincronia entre aba selecionada e pedido pendente (iOS e Android):** o seletor `Pix (Brasil) | Cartão` sempre permanece disponível e em sincronia com o pedido e o valor exibido.

## Novidades da versão 6.3.0

- **Pagamento internacional no app (Cartão, Apple Pay e Google Pay):** detecção automática de país (Pix no Brasil, pagamento internacional em USD fora do Brasil) com seletor em 1 toque na tela de compra e liberação automática imediata ao retornar ao app.
- **Gerar novo código Pix:** opção direta na tela do Pix para renovar facilmente códigos expirados em cache.
- **PIN de recuperação corrigido no Android:** foco dedicado em `RecoveryInputDialog` e `CodeBoxes` com `decorationBox` nativo.

## Novidades da versão 6.2.1

- **Mixes de Momento blindados (Treino, Foco, Manhã Leve e Madrugada):** corrigido o vazamento de favoritos pessoais de outros gêneros (como sertanejo no meio do treino) e filtrados compilados longos de 45–50 minutos — agora cada mix monta até 32 faixas reais, coesas e dentro do clima escolhido.
- **Tradução automática dos comunicados:** notas de atualização e avisos vindos do painel são traduzidos automaticamente para o idioma ativo no app (todos os 24 idiomas).
- **Oferta de Testador Beta no app:** suporte ao aviso em massa e ao pop-up de decisão no término do período de teste para testadores beta.

## Novidades da versão 6.2.0

- **Tradução 100% completa em todos os 24 idiomas (iPhone, Android e Widget):** todas as telas, menus, Modo Carro, Rádios, Podcasts, QR/Jam, Stories e Termos de Uso totalmente traduzidos sem resquícios em português.
- **Rádios Ao Vivo turbinadas (100.000+ emissoras):** busca global em 200+ países (*Todos os países* + seletor completo), gêneros dinâmicos por país (Pop, Rock, Sertanejo, Pagode, Gospel, MPB, Forró, Samba, Flashback e estilos locais de cada país), suporte a transmissões HTTP e HTTPS, segundo diretório público e leitura ao vivo de **ID3 / ICY tag** mostrando o nome da música ou programa tocando naquele momento (com letreiro suave no Player, MiniPlayer, Modo Carro e Tela de Bloqueio).

## Novidades da versão 6.1.4

- **Pagamentos Pix do Vitalício blindados (iPhone, Android e Site):** fim definitivo de pedidos duplicados simultâneos no Android, recuperação automática de compra já paga ao voltar do app do banco (inclusive no portão após o teste vencer) e geração do código Pix sob demanda ao tocar em pagar.

## Novidades da versão 6.1.3

- **Blindagem do Teste Grátis:** proteção contra retrocesso de relógio, confirmação online a cada 48h durante o teste (Vitalício permanece 100% ilimitado offline) e hash de hardware reforçado no iPhone.

## Novidades da versão 6.1.2

- **Correção crítica de reprodução (anti-403):** validação real de stream antes de promover um cliente, rebaixamento automático em caso de erro de reprodução, envio do `User-Agent` exato no ExoPlayer e sonda do robô atualizada para faixas oficiais do YouTube Music.

## Novidades da versão 6.1.1

- **Auto-Cura de Áudio + Robô Automático:** cascata inteligente com múltiplos perfis validados, memória do cliente mais rápido e sincronização automática em segundo plano com `docs/stream-config.json` (atualizado automaticamente a cada 6 horas via GitHub Actions).

## Novidades da versão 6.1.0

- **Podcasts Mundiais por Idioma + RSS Aberto:** novo cartão ao lado de Rádios Ao Vivo no Início com acesso a milhões de podcasts públicos filtráveis por idioma (Português BR/PT, Inglês, Espanhol, Francês, Italiano, Alemão, Japonês, Coreano), categorias, busca global, seguir programas, importação por link RSS, retomada automática de onde parou, botões `-15s / +30s`, velocidade até `2x` e download offline dos episódios.

## Novidades da versão 6.0.3

- **Recomendações dentro da Playlist (estilo Spotify):** no final de cada playlist, o app sugere automaticamente faixas dos mesmos artistas e de artistas semelhantes com base no que está na playlist (ou no título, se estiver vazia), com pré-escuta ao tocar, botão **Adicionar** em 1 toque que já repõe com uma nova sugestão e botão **Atualizar**.

## Novidades da versão 6.0.2

- **Leitor de QR Code embutido (Biblioteca e Fila):** leia o QR da fila do amigo direto pela câmera dentro do Lume Music (funciona no Android e no iPhone, inclusive dentro do LiveContainer) ou cole o link, escolhendo em 1 toque entre **Tocar fila agora**, **Salvar como playlist** ou **Adicionar à minha fila**.
- **Cartão Stories 9:16 corrigido:** ajuste de escala no iPhone (sem sobrepor os botões), remoção de CSS/código vazado das letras do Letras.mus.br (inclusive em letras já em cache) e novo botão **"Outro verso"** para escolher exatamente qual frase vai para o Story.
- **Rádios Ao Vivo Mundiais (Radio Browser):** mais de 55.000 emissoras FM e digitais em 220+ países integradas no Início e no Modo Carro.

- **Modo Carro completo:** painel automotivo adaptativo em retrato e paisagem, tela sempre acesa, relógio digital, indicador de saída Bluetooth/Carro, modo noturno de baixo brilho, botões extragrandes, letra ao vivo, gestos cegos na tela inteira (deslizar ←/→, toque duplo, deslizar ↑) e gaveta rápida de Fila, Mixes, Curtidas e Recentes.
- **Modo Karaokê em tempo real (DSP):** atenuador vocal Mid-Side com preservação dos sub-graves (<180 Hz) em 1 toque no palco de Letras e no Modo Carro.
- **Sincronização fina de letras:** ajuste `-0.5s / +0.5s` (e reset) salvo individualmente por música.
- **Auto-EQ por dispositivo de áudio:** lembra e aplica automaticamente o perfil de som escolhido para cada fone Bluetooth, carro, caixa ou alto-falante.
- **Mixes do momento:** carrossel inteligente no Início com *Manhã Leve*, *Foco*, *Treino* e *Madrugada*, destacando o clima do horário atual.
- **Cartão Stories 9:16:** compartilhe a música tocando com Capa, Vinil ou Fita K7 + verso da letra em 1080×1920.
- **Fila colaborativa via QR Code & Link (`lumemusic://queue`):** gere um QR Code da fila atual e abra instantaneamente em qualquer iPhone ou Android com Lume Music.
- **Crossfade Inteligente:** detecta o silêncio final da faixa e antecipa a transição suave sem vazios.
- **Vinil HD redesenhado na tela de bloqueio do Android:** capa do álbum + disco de vinil saindo pela direita, centralizado na zona segura sem cortes.

## Novidades da versão 5.5.0

- **Tela de bloqueio em alta definição:** capas nítidas (HD), Vinil com braço metálico realista e Fita K7 de estúdio — troque com 1 toque pelo player ou Ajustes.
- **Widgets (Capa, Vinil e Fita K7):** agora também na tela de bloqueio com botões interativos de resposta instantânea.
- **Rolagem ao topo 100% fluida:** UIScrollView nativo 120Hz no iOS e salto suave no escopo de UI no Android em todas as abas.
- **Busca corrigida:** sugestões ficam estáveis e clicáveis enquanto você digita.
- **Rádio automática mais coerente:** sem deriva de gênero pelo histórico, com top faixas do artista atual e filtros ampliados.

## Novidades da versão 5.4.2

- **Casinha, Explorar e Biblioteca:** um toque sobe a tela, agora liso (Android e iPhone). Na casinha, dois toques voltam ao Início.

## Novidades da versão 5.3.x

- **24 idiomas com suporte a RTL:** escolha o idioma do app em *Ajustes › Idioma*, com suporte completo a idiomas da direita para a esquerda (árabe, hebraico, persa e urdu).
- **Sugestões no Tocando agora:** mais faixas do mesmo artista e músicas parecidas diretamente no player.
- **Teste grátis automático + PIN e pergunta secreta:** dias grátis liberados na primeira abertura sem digitar código; no Vitalício, fluxo de PIN explicado e recuperação por pergunta secreta (*Esqueci meu PIN*).
- **Termos de Uso integrados:** consulta direta em *Ajustes* e no site oficial.
- **Estabilidade e áudio (5.3.1):** correções de fechamento no Android (tela de gêneros e busca), garantia contra reprodução simultânea de duas faixas, refinamentos de RTL, traduções e estabilidade geral.

## Novidades da versão 5.0.0

- **iPhone e Android** com a mesma aparência e as mesmas funções (Android em Kotlin + Jetpack Compose + Media3, pasta `android/`).
- **Ícone novo** claro e translúcido: disco de vidro com anel prisma.
- **Apresentação interativa** na primeira abertura: gêneros com som, artistas, importação de playlists de outros apps por link ou arquivo e carregamento animado "Carregando suas músicas".
- **Palcos redesenhados:** toca-discos realista (prato estroboscópico, braço que desce no play, 33⅓/45, pitch), fita K7 com etiqueta escrita à mão e carretéis que acompanham a música, ondas de vidro que reagem às batidas.
- **Cover Flow** clássico em paisagem (acelerômetro), com capas em 3D, reflexo e capa que vira mostrando as faixas.
- **Tela inicial limpa** com Top 10 de 20 países + Global e fontes de paradas auditadas.
- **Tela de bloqueio** com arte de vinil ou fita, **player só de música** (sem vídeo) e otimizações contra aquecimento.

## Destaques das versões 4.x

- **Palcos & Visualizadores:** Toca-discos fotorrealista (4 acabamentos de chassi e 4 edições de disco), Deck K7 3D livre em primeiro plano (4 estilos de fita, VU meters balísticos e flip Lado A / Lado B), 6 visualizadores em tempo real (*Ondas 3D*, *Espectro*, *Orbe*, *Anel Solar*, *Osciloscópio* e *Nebulosa*) e seletor retrátil *StageStyleOrb*.
- **Início Personalizado & Descoberta:** *Retomar rápido*, *Feito para você* (No Repeat, Mixes Diários, Radar de Curtidas, Radar Brasil, Onda Global), *Lume Flow*, paradas de 20 países + Global, 20 gêneros musicais, busca inteligente e **Busca por Trecho de Letra**.
- **Áudio & Offline:** Equalizador real de 5 bandas (`60 Hz`, `230 Hz`, `910 Hz`, `3,6 kHz`, `14 kHz`), normalização de volume com limitador, crossfade suave, letras sincronizadas com tradução, Central de Downloads Offline, Widget, Android Auto e **Lume Replay**.

## Requisitos e Build

- **iOS:** iOS 18.0+ · Xcode 16+ · [XcodeGen](https://github.com/yonaskolb/XcodeGen)
- **Android:** Android 8.0+ (API 26+) · JDK do Android Studio (a chave de assinatura fica fora do repositório)

```bash
# iOS
xcodegen generate
xcodebuild -project LumeMusic.xcodeproj -scheme LumeMusic -configuration Release -sdk iphoneos CODE_SIGNING_ALLOWED=NO build

# Android
cd android && ./gradlew assembleRelease
```

---
**Aviso legal:** o Lume Music é um projeto independente, sem afiliação, patrocínio ou aprovação de nenhuma plataforma ou empresa. Todas as marcas pertencem aos seus donos. O app não hospeda músicas; o uso é pessoal. Veja os [Termos de Uso](https://lume-music-enq.pages.dev/termos.html).

Desenvolvido por A.A · Demerzel Studio
