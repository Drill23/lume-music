# CLAUDE.md — Lume Music

Leia e siga integralmente **[`AGENTS.md`](./AGENTS.md)** antes de modificar qualquer arquivo.

## Documentos obrigatórios de consulta antes de agir
- [`diario-ia/ARQUITETURA-FUNCIONAL.md`](./diario-ia/ARQUITETURA-FUNCIONAL.md) — Mapa vivo de todas as funções em produção (iOS, Android, Fire Stick/TV, Windows, Site, Painel/Pix) com arquivos, símbolos e invariantes.
- [`diario-ia/DIARIO-DE-BORDO.md`](./diario-ia/DIARIO-DE-BORDO.md) — Diário cronológico de mudanças com estado ANTES/DEPOIS e comandos exatos de rollback.
- [`REGRAS-RECOMENDACAO.md`](./REGRAS-RECOMENDACAO.md) — Regras permanentes da fila "A seguir" e Radar.

## Regra pós-alteração
Toda mudança no app, site ou build **deve** ser registrada no topo de `diario-ia/DIARIO-DE-BORDO.md` (incluindo como funcionava antes e como reverter) e refletida em `diario-ia/ARQUITETURA-FUNCIONAL.md`, sincronizando tanto `release/*` quanto `main`.
