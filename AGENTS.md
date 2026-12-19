# AGENTS.md — Protocolo Obrigatório de Engenharia para IAs (Lume Music)

> **ATENÇÃO — LEIA ANTES DE QUALQUER ALTERAÇÃO DE CÓDIGO.**
> Este repositório mantém um **Diário de Bordo e Registro Vivo de Arquitetura** criado especificamente para que qualquer IA (em qualquer sessão futura) saiba **exatamente** como cada função do Lume Music funciona, **por que** foi construída assim, **quais invariantes nunca podem ser quebrados** e **como reverter** rapidamente caso algo quebre.

---

## 1. Leitura Obrigatória de Boot (antes de editar qualquer arquivo)

1. **`diario-ia/ARQUITETURA-FUNCIONAL.md`** — Mapa completo de todos os subsistemas funcionando hoje em **iPhone (iOS)**, **Android**, **Android TV / Fire Stick**, **Windows**, **Site (Cloudflare Pages)** e **Painel / Pix / Stripe**.
2. **`diario-ia/DIARIO-DE-BORDO.md`** — Histórico cronológico de alterações com estado **ANTES vs DEPOIS**, causa raiz, arquivos/símbolos tocados, testes executados e **receita exata de rollback**.
3. **`REGRAS-RECOMENDACAO.md`** — As 6 regras permanentes e invioláveis de fila "A seguir", Radar, sub-ritmos (`funk_automotivo`, `funk_pop`, `funk_consciente`, `trap_br`) e firewall de gênero/anime.

---

## 2. Topologia Real de Branches do Repositório (`Drill23/lume-music`)

| Branch | Papel | O que contém |
| :--- | :--- | :--- |
| **`main`** | Branch padrão no GitHub + deploy automático do site | `docs/` (Cloudflare Pages + GitHub Pages), `config/painel.json`, `scripts/check-downloads.py`, `scripts/checkout-continuity.test.mjs`, `REGRAS-RECOMENDACAO.md`, `AGENTS.md`, `CLAUDE.md`, `diario-ia/`, `README.md`. **Push em `main` tocando `docs/**` dispara `.github/workflows/deploy-pages.yml`.** |
| **`release/X.Y.Z`** (ex.: `release/8.0.6`, `release/8.0.7`) | Código-fonte completo de produção das 4 plataformas | `App/` + `Shared/` + `LumeWidget/` (iOS), `android/` (Android celular + TV/Fire Stick), `windows/` (Go + WebView2 + HTML/JS/CSS), `i18n/`, `Tests/`, `diario-ia/`, `AGENTS.md`, `REGRAS-RECOMENDACAO.md`. |
| **GitHub Release `vX.Y.Z`** | Distribuição oficial dos binários verificados | Os 8 binários + `SHA256.txt` baixados pelo workflow `deploy-pages.yml` antes de publicar o site. |

> **REGRA DE OURO DE SINCRONIA:** Sempre mantenha `AGENTS.md`, `CLAUDE.md`, `REGRAS-RECOMENDACAO.md`, `diario-ia/ARQUITETURA-FUNCIONAL.md` e `diario-ia/DIARIO-DE-BORDO.md` **idênticos** tanto na branch `release/X.Y.Z` quanto na `main`! Assim, qualquer IA que abra a `main` ou a branch de release terá a mesma memória viva.

---

## 3. Regras Invioláveis ("Não Quebre o Que Já Funciona")

1. **Nunca reescreva um módulo inteiro do zero** se o pedido for adicionar ou corrigir uma função específica. Estenda preservando assinaturas, persistência e invariantes documentados em `diario-ia/ARQUITETURA-FUNCIONAL.md`.
2. **Paridade entre plataformas:** mudanças de lógica central (importação, rádio/fila, estilos, acesso, streams, letras) devem ser aplicadas de forma coerente em **iOS (`App/`)**, **Android / Fire Stick (`android/`)** e **Windows (`windows/`)**.
   - **Regra permanente do produto, desde 8.0.12** — Toda função nova deve ser avaliada e entregue em iPhone, Android, Android TV, Fire Stick e Windows (x86, x64, atuais e Legacy). Ofereça uma operação equivalente por toque, mouse e controle remoto. Para ações e preferências compartilháveis, implemente sincronização nos dois sentidos entre aparelhos da mesma conta, inclusive de TV e Windows para o celular. Documente o contrato e as exceções, preserve o estado local e teste reenvio, isolamento, versões anteriores e ausência de rede. Registre quais aparelhos foram testados de fato e quais foram simulados.
   - Nas listas de músicas, preserve direita para tocar a seguir e esquerda para **escolher** a playlist. Não adicione automaticamente a uma lista. Preserve toque simples, rolagem, controles de reordenação e exclusão explícita. Exclua rádio ao vivo. Na TV mantenha OK longo e Menu sem capturar as setas.
3. **Fila "A seguir" e Radar:** nunca viole nenhuma das 6 regras de `REGRAS-RECOMENDACAO.md`.
4. **Windows Single-File Loader (`scripts/check-downloads.py`):** os 4 ZIPs portáteis (`32bit`/`64bit` × `Portatil`/`Legacy`) devem conter **EXCLUSIVAMENTE `LumeMusic.exe`** (sem `WebView2Loader.dll` externa!), compilado com `github.com/jchv/go-webview2@56598839c808` (loader embutido em memória com SHA-256 pinado) e recursos de versão embutidos (`go-winres`).
5. **Android / Fire Stick Assinatura:** sempre assinar com `~/.config/lume-music-android/lume-music.jks` (SHA-256 do certificado: `03612cc7cd227d15f1141fb70b0a030fda3019a2e534378c6b29115789196eea`). Nunca altere `applicationId` (`com.adriano.lumemusic`) para que atualizações instalem por cima sem apagar dados.
6. **iOS App Group & Widget:** `scripts/build-ipa.sh` deve assinar ad-hoc **primeiro** `LumeWidget.appex` e **depois** `LumeMusic.app`, ambos com entitlement `group.com.adriano.lumemusic` e mesma `MARKETING_VERSION` / `CURRENT_PROJECT_VERSION`.
7. **Importação do Spotify:** nunca carimbe a capa da playlist do Spotify nas faixas individuais (`artworkURL = ""`), para que `ArtworkResolver` busque a capa HD individual de cada faixa; preserve o ID determinístico `sp_<22chars>` e mantenha fallback para o `__NEXT_DATA__` do embed caso a paginação Pathfinder falhe.
8. **Checkout Pix Web (`docs/acesso.js`):** nunca apague o pedido pendente salvo em `localStorage` em estados incertos (`not_found`, timeout, `expired`, `canceled`, `failed`) sem oferecer consulta em `/obrigado?order=...`. Rode sempre `node --test scripts/checkout-continuity.test.mjs`.
9. **Internacionalização do Site (`docs/idioma.js` + `docs/lang/*.json`):** toda string nova adicionada em `docs/index.html`, `docs/guia.html` ou `docs/acesso.js` deve manter consistência com `docs/idioma.js` (`settings.raw`) e os 23 arquivos `docs/lang/*.json` (cada JSON deve ter exatamente `raw.length + 1` entradas!).
10. **Ordem obrigatória de publicação:** (a) rodar testes de todas as plataformas -> (b) gerar os 8 binários + `SHA256.txt` -> (c) validar com `python3 scripts/check-downloads.py` -> (d) criar/publicar a GitHub Release `vX.Y.Z` com todos os assets -> (e) só então fazer push na `main` atualizando `docs/version.json`, `docs/downloads/SHA256.txt`, `docs/index.html`, etc. (porque `deploy-pages.yml` e `docs/_worker.js` validam os assets na GitHub Release!).

---

## 4. Protocolo Obrigatório de Registro Após Qualquer Alteração

**Nenhuma tarefa está concluída até que a IA atualize:**
1. **`diario-ia/DIARIO-DE-BORDO.md`** — adicione uma nova entrada no topo da seção de registros usando o template padrão (Versão/Build, Data, Plataformas, Problema/Pedido, Como Funcionava ANTES, Como Funciona AGORA, Arquivos e Símbolos Alterados, Invariantes Preservados, Testes Executados e Receita Exata de Rollback).
2. **`diario-ia/ARQUITETURA-FUNCIONAL.md`** — atualize a seção do subsistema modificado para que ela sempre reflita o estado **atual** de produção.
3. Espelhe ambos os arquivos tanto na branch `release/X.Y.Z` quanto na `main`.
