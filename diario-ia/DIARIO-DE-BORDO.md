# Diário de Bordo de Engenharia (Registro Vivo para IAs) — Lume Music

> **Propósito:** Registrar cronologicamente **toda alteração feita no Lume Music** (iOS, Android, Fire Stick/TV, Windows, Site e Painel), explicando **como funcionava antes**, **como funciona agora**, **por que foi feito assim**, **quais testes comprovaram** e **como reverter rapidamente** sem precisar adivinhar nada.
>
> **Para IAs futuras:** Ao concluir qualquer alteração, adicione uma nova entrada no **TOPO** da seção `## Entradas do Diário` seguindo o template abaixo, e mantenha este arquivo sincronizado entre `release/*` e `main`.

---

## Template Obrigatório para Novas Entradas

```markdown
### [YYYY-MM-DD] vX.Y.Z (build N) — Título curto da mudança
- **Commit / Tag / Branch:** `hash` (`tag`, `branch`)
- **Plataformas afetadas:** iOS / Android / Fire Stick (TV) / Windows / Site / Painel
- **Pedido / Problema:** O que motivou a mudança.
- **Como funcionava ANTES:** Descrição exata da implementação anterior (arquivos, símbolos, comportamento e limites).
- **Como funciona AGORA:** Descrição exata da nova implementação (arquivos, símbolos, endpoints, algoritmos, fallbacks).
- **Invariantes preservados:** O que foi explicitamente protegido para não regredir.
- **Verificação / Testes executados:** Comandos reais rodados e resultados observados.
- **Receita rápida de Rollback:** Como voltar exatamente ao estado anterior (commit/tag/arquivos).
```

---

## Entradas do Diário

### [2027-01-01] v8.1.2 (build 85) — Extensão do IPA nos downloads repetidos

- **Bases e plataformas** — Site e GitHub em `main` sobre `161fde6`. Registro em `release/8.1.2` sobre `1b693cd`. A tag `v8.1.2` continua no mesmo commit.
- **Problema e estado anterior** — Relato de arquivo salvo com final `.ipa 17`. Os dois servidores entregaram o mesmo IPA íntegro com final `.ipa`. A página sugeria o mesmo nome para todas as versões. A origem exata do sufixo no aparelho não foi observada.
- **Alteração** — O botão, o guia em 24 idiomas, o Worker e o README usam a versão antes da extensão. `docs/site.js` numera cliques repetidos antes da extensão. `docs/_worker.js` serve o IPA verificado. A release ganhou a cópia `Lume-Music-iPhone-8.1.2.ipa` para download manual.
- **Preservado** — Mesmo binário, URL do atualizador, versão, widget, manifesto, lista dos hashes, painel e demais instaladores.
- **Testes** — `node --test scripts/*.test.mjs` passou nos 11 testes. `shasum -a 256 -c SHA256.txt` e `python3 scripts/check-downloads.py` passaram. As duas cópias do GitHub têm SHA-256 `70e3aaf2b5ad4a5e77b25f36653262b3d3f918e486a26784adfaded5b31a8ed8`. O WebKit no Mac salvou 18 arquivos idênticos em teste local, com recarga após o nono clique. Sem teste em iPhone físico.
- **Reversão** — Reverter apenas o commit deste ajuste na `main` com `git revert` e publicar. A cópia adicional pode permanecer na release para preservar os links. Conservar o IPA do atualizador e a tag original.

### [2026-12-31] v8.1.2 (build 85) — Indicação em compra web e móvel

- **Versão e bases** — release/8.1.2 e v8.1.2 sobre fee1d22. Site main sobre ac359eb. Painel v49 com 0015.
- **Pedido e plataformas** — conhecer o produto antes de comprar e conservar a visita no Pix web, Android móvel, iPhone e iPad. TV, Fire e Windows seguem com ativação por código.
- **Antes e depois** — antes a referência era lida apenas da URL da compra web. Agora origem.js guarda a visita e continuar.js confirma o desafio junto ao Worker. PurchaseService, AccessPlatform, MainActivity e LumeMusicApp verificam retorno e recibo antes do novo Pix. O funcionamento detalhado, os testes de concorrência e os limites do navegador estão nas entradas da R2 e na arquitetura.
- **Invariantes** — compra existente, preço, oferta beta, biblioteca, acessos, recomendações, assinatura do Android, widget e distribuição Windows de arquivo único. A atualização é opcional.
- **Testes** — 191 testes do painel, checkout-continuity, testReleaseUnitTest nas duas variantes, testes de retorno Swift, build de iOS, go test e testes de interface Windows. Validar instalação física e pagamento de ponta a ponta em separado.
- **Reversão** — restaurar a distribuição 8.1.1 e a página anterior preservando o suporte do painel aos apps 8.1.2, a tabela 0015 e as vendas posteriores.

### [2026-12-31] v8.1.1 (84) — Indicações, revisão privada R2

- **Commit / Tag / Branch** — bases fee1d22 do app, ac359eb do site e 7c4bec3 do painel v48. Sem nova versão pública, tag ou migração remota.
- **Plataformas afetadas** — Android móvel, iPhone, iPad, site e painel.
- **Pedido / Problema** — impedir a criação prematura de Pix em navegadores lentos ou tela dividida e a perda da indicação em recusa beta simultânea.
- **Como funcionava ANTES** — a primeira proposta usava 450 ms antes de verificar o retorno. O consumo podia ocorrer no preço provisório. O retorno dependia do esquema no iOS.
- **Como funciona AGORA** — AccessPlatform.kt, MainActivity.kt, PurchaseService.kt, PurchaseService.swift e LumeMusicApp.swift exigem saída e retorno ou callback correspondente, além do recibo de origem validado pelo servidor e limite de 120 segundos. continuar.html e continuar.js orientam o retorno manual no LiveContainer e permitem tentar novamente. compras.js usa o mesmo relógio, reserva no lote e confirma o consumo após o preço final. A tabela de 0015 e o schema da proposta foram sincronizados. Ajustes em PurchaseProtectionTest.kt e compras.test.mjs.
- **Invariantes preservados** — preço definido no painel, pedido aberto, comissão por venda elegível, Stripe, biblioteca, histórico, recomendações e códigos. TV, Windows e Fire Stick do Music continuam ativando pelo celular ou site.
- **Verificação / Testes executados** — testReleaseUnitTest com 264 aprovados e 6 externos ignorados, xcodebuild Debug sem assinatura, testes do retorno Swift, node --test com SQLite e provedor simulado, Chrome e Vision. Incluídas as recusas durante a chamada e na confirmação do preço. A validação no aparelho físico e em ambiente externo permanece pendente.
- **Receita rápida de Rollback** — nas cópias descartáveis, executar git apply -R para o patch do respectivo componente sobre a R2. Os arquivos originais e os identificadores das bases acompanham a entrega. Nenhum banco remoto foi modificado.

### [2026-12-31] Auditoria privada de indicação após download · base 8.1.1 (84)

- **Bases** — main ac359eb, release/8.1.1 fee1d22 e painel v48 7c4bec3. Sem nova tag, publicação, alteração de contas ou migração remota.
- **Plataformas** — site, painel, Android móvel, iPhone e iPad. TV, Fire Stick e Windows mantêm a ativação por telefone ou web.
- **Pedido e motivo** — permitir conhecer o produto, instalar e pagar depois pelo Pix sem digitar a indicação.
- **Antes** — somente um novo pedido web com ref explícito podia ter divulgador. A URL antiga pulava para a seção de compra.
- **Agora** — a página inicial memoriza a visita, o QR permite abrir no celular e o Pix móvel consulta o navegador por meio de um desafio descartável. A compra só rende uma comissão por pedido elegível pago. O vínculo entre navegadores independentes não é inferido.
- **Arquivos e símbolos** — docs/index.html, acesso.js, site.css, origem.js, continuar.html, continuar.js, termos.html, PurchaseService.swift e .kt, LumeMusicApp.swift, MainActivity.kt, AccessPlatform.kt, PurchaseProtectionTest.kt, worker/compras.js, index.js, partners.js, db/schema.ts, drizzle/0015 e tests/compras.test.mjs. Ver seção 9.
- **Preservado** — pedidos abertos, preços, acessos e códigos, PIN, biblioteca, histórico, recomendação, Stripe, credenciais, atualização, hashes dos binários públicos e assinatura de distribuição.
- **Verificação local** — 187 testes do painel, 6 de continuidade web, 262 de Android com outros 6 externos ignorados, compilação Android e iOS sem publicação, Chrome isolado, SQLite e Mercado Pago simulado. Sem instalação, teste físico ou homologação remota.
- **Reversão** — na cópia privada, aplicar individualmente o patch inverso da pasta patches na respectiva base. Para um retorno após eventual implantação, restaurar o site e os apps anteriores antes de retirar a rota de compatibilidade do painel. Conservar a tabela adicional e as origens de pedidos já registrados. Nunca substituir o banco com o conteúdo de teste.

### [2026-12-31] v8.1.1 (build 84) — Filtros de busca na TV e no Windows
- **Branches e bases** — release/8.1.1 e tag v8.1.1 sobre fe4acff1. Página de downloads na main sobre 95a8c540. Painel v47 com a 0014 preservada.
- **Pedido** — Escolher uma categoria depois de pesquisar pelo nome do artista no controle remoto, teclado ou mouse. Preservar os atalhos do Windows.
- **Antes** — A TV e o Windows mostravam faixas. Na revisão de teste, Ctrl + setas podia ser consumido pela lista ou grade. O celular já oferecia os filtros.
- **Agora** — Android celular e TV usam CatalogSearch.kt. TvModeScreen.kt, TvComponents.kt e TvBrowseScreens.kt mantêm a navegação entre campo, filtros, resultados e detalhes. No Windows, search.go, import.go, main.go, web/app.js, index.html, styles.css e explore-data.js integram a consulta e a seleção por categoria. O complemento de atalhos tem regressão em windows/tests/search.cjs. Detalhes na seção 10 da arquitetura.
- **Distribuição** — Versão, projeto e widget do iPhone, Gradle, recursos, instalação e revisão dos arquivos do Windows atualizados. Manifesto, hashes, guia, termos, 24 idiomas e links do site alinhados. Atualização opcional. Sem alteração de recomendação, assinatura Android, dados de conta, edição de teste, versão estável alternativa ou aviso global.
- **Testes** — Android e TV com testReleaseUnitTest e assembleRelease, 260 aprovados e seis opcionais pulados em cada edição, certificado oficial e TV_EDITION conferidos. Windows com go test -count=1 ./..., TestSearchFiltersBrowser com LUME_BROWSER_TEST=1, 12 testes Node, quatro compilações e NSIS. Checkout com seis testes. Validação de idiomas, IPA, widget, hashes e scripts/check-downloads.py. Sem instalação em aparelhos físicos ou execução nativa em Windows nesta publicação.
- **Reversão** — Restaurar os arquivos de distribuição de docs e README.md de 95a8c540 na main e publicar após conferir os oito arquivos da v8.1.0. Preservar o checkout, o painel e o D1. Se necessário, corrigir a partir de release/8.1.0 com build superior ao 84, assinatura original e nova tag. Não reduzir o build de instalações existentes nem pedir desinstalação.

### [2026-12-31] Painel v47 e site — Divulgadores e atribuição de Pix
- **Bases** — Painel v43, migração v46 e Worker v47. Checkout em main sobre eecf1a5f. Aplicativos ainda na versão 8.1.0, build 83, nesta etapa.
- **Problema** — As compras por indicação não apareciam por divulgador e mês. Os pedidos diretos já funcionavam.
- **Mudanças** — A migração 0014 acrescentou a referência opcional e os índices sem alterar os pedidos existentes. A aba Divulgadores permite cadastrar nomes, copiar links, pausar a divulgação e conferir as comissões por mês. O site envia a referência na criação do pedido. Contrato, critérios de elegibilidade e arquivos na seção 9 da arquitetura.
- **Preservação** — Repasse manual. O link não altera o preço nem atribui pedidos anteriores. O checkout continua permitindo recuperar um Pix pendente. Nenhuma notificação global.
- **Verificação** — Cópia privada do D1 restaurada e comparada antes da migração. Teste da 0014 em memória e conferência das quatro estruturas em produção. Build e validação do pacote, 180 testes do painel e seis testes de continuidade do site aprovados. Leitura de saúde, tela e arquivos públicos, com acesso administrativo protegido. A função temporária de leitura foi removida do pacote final.
- **Reversão** — Interromper a divulgação. Para o checkout, restaurar docs/acesso.js e scripts/checkout-continuity.test.mjs do commit eecf1a5f, testar e publicar na main. Para o serviço, reaplicar os arquivos worker e scripts da v43 sobre a v47 preservando schema e migrações até a 0014. Revalidar e republicar. Conservar dados de venda e comissão para conciliação. Não restaurar versões transitórias de manutenção.

### [2026-12-31] Base v8.1.0 (build 83) — Revisão privada 2 após o parecer do Neon
- **Commit / Tag / Branch** — Sem novo commit ou publicação. Bases de trabalho `release/8.1.0` em `fe4acff1d98e3c14ffbc53defdefce36aae6f2f6`, `main` em `eecf1a5f0811825d811725b0b902fdf797be891e` e painel Sites Lume Music v43 em `a87cffe203cbdd97858ac20ef8fefa7493db937f`.
- **Plataformas afetadas** — Painel, Windows atual e Legacy (x86 e x64), Android TV e Fire Stick, componente compartilhado do Android celular. Sem mudança adicional no checkout ou iOS.
- **Pedido / Problema** — Corrigir os nove itens da primeira auditoria e reapresentar para revisão antes de publicar.
- **Como funcionava antes** — Um Pix insuficiente liberado manualmente e códigos revogados podiam entrar no relatório. O cadastro permitia duplicar nomes sem acento. O Windows deixava o player capturar teclas dos resultados e o foco refazia a busca dentro de uma coleção. Faltavam validações locais, prévia limitada, conservação de filtro nos recentes e duas traduções. A TV repetia as consultas concluídas ao retornar antes do último resultado e podia pedir foco a componentes já removidos.
- **Como funciona agora** — `worker/compras.js` marca a liberação de valor insuficiente como `pix_manual`. `worker/partners.js` filtra valor e código no total e no detalhe e normaliza a chave do nome. `worker/index.js` explica o efeito das revogações. No Windows, `web/app.js` separa seleção e reprodução, mantém a tela ao focar o termo, respeita o bloqueio, os recentes e o idioma. `search.go` e `import.go` validam a requisição e reaproveitam a paginação para uma prévia de até 500 faixas com resultados parciais. `CatalogSearch.kt` registra as fontes concluídas e `TvModeScreen.kt` retoma as pendentes e protege o foco.
- **Invariantes preservados** — O código vitalício pode ser liberado por decisão do administrador. Não há comissão sobre essa exceção. A conta recebe a compra uma só vez. Mantidos o valor do pedido, a origem, a comissão de 30%, os repasses manuais e a migração 0014 original. A importação de playlists mantém seu limite anterior. Nenhuma versão, assinatura ou dado real alterado.
- **Verificação / Testes executados** — Antes dos ajustes falharam os três novos casos de `tests/compras.test.mjs`, a retomada em `CatalogSearchTest.kt` e Ctrl+K bloqueado em `windows/tests/search.cjs`. Após as correções, `npm run build && npm run validate && npm test` (180 aprovados), simulação `node tests/checkout-local.mjs` e `node --test scripts/checkout-continuity.test.mjs` (6). `go test -count=1 ./...`, `search_test.go`, 12 testes Node, oito testes Playwright e metadados de álbum, mais reprodução com WAV silencioso local em cópia de teste e quatro compilações cruzadas. `./gradlew :app:testDebugUnitTest :app:assembleDebug` com e sem `-PlumeTV=true` (260 aprovados, seis opcionais pulados em cada modo). Sem Pix real, Windows nativo ou dispositivo físico.
- **Receita rápida de rollback** — A produção continua nas bases originais. Em cópia limpa da revisão 2, para retornar à revisão 1 aplicar apenas os arquivos de `desde-revisao-1/` no sentido inverso nas pastas correspondentes. Validar antes com `git apply --check -R arquivo.patch` e então usar `git apply -R arquivo.patch`. Para desfazer as duas revisões usar os diffs completos de `patches/` sobre a revisão 2. Preservar dados e esquemas. Publicação futura só após autorização e conferência das bases e do backup.

### [2026-12-31] Base v8.1.0 (build 83) — Filtros de busca e comissões de divulgadores em auditoria local
- **Commit / Tag / Branch** — Alterações privadas sem commit, versão nova ou publicação. Bases do app `release/8.1.0` em `fe4acff1d98e3c14ffbc53defdefce36aae6f2f6`, site `main` em `eecf1a5f0811825d811725b0b902fdf797be891e` e painel Lume Music Sites v43 em `a87cffe203cbdd97858ac20ef8fefa7493db937f`.
- **Plataformas afetadas** — Android celular, Android TV e Fire Stick, Windows 32/64 bits atual e Legacy, site e painel. iOS já tinha os filtros e serviu de referência.
- **Pedido / Problema** — Permitir buscar um artista e escolher Álbuns pelo controle ou teclado. Permitir ao administrador criar links por divulgador e apurar 30% por venda Pix do site para repasse manual mensal.
- **Como funcionava antes** — A busca por texto da TV e do Windows mostrava músicas. O Android celular tinha as chamadas de cada categoria em `SearchScreen.kt`. O site criava pedidos sem origem de divulgação e o painel não calculava comissão.
- **Como funciona agora** — `CatalogSearch.kt` compartilha consultas e filtros com `SearchScreen.kt` e `TvModeScreen.kt`. `TvComponents.kt` e `TvBrowseScreens.kt` tratam foco e detalhes. No Windows, `main.go`, `search.go`, `web/{app.js,index.html,styles.css,explore-data.js}` e `scripts/windows-explore-i18n.py` ligam as seis categorias à busca e aos detalhes. Ver seção 10 da arquitetura.
- **Site e painel** — `docs/acesso.js` transmite a referência opcional do link. `worker/compras.js` grava a origem na criação do Pix. `worker/partners.js`, `worker/index.js` e `scripts/bundle.mjs` integram a aba Divulgadores à administração existente. `db/schema.ts`, `drizzle/0014_referral_partners.sql` e metadados incluem tabela, coluna opcional e índices. Migração executada apenas em banco de teste. Ver seção 9.
- **Invariantes preservados** — A busca é transitória por aparelho. Biblioteca, fila e recomendações mantêm seus contratos. Pedido aberto conserva preço, origem e código. Pix automático, resgate, teste e Stripe seguem os fluxos existentes. O relatório não movimenta dinheiro. Nenhuma alteração de assinatura, manifesto, preço, dados reais ou aviso.
- **Verificação / Testes executados** — Android `./gradlew :app:testDebugUnitTest :app:assembleDebug` com e sem `-PlumeTV=true` (259 aprovados e 6 opcionais pulados em cada modo, incluindo a suíte nova `CatalogSearchTest.kt` entre os aprovados). Emulador API 35 com sessão de teste isolada, D-pad, Bruno e Marrone, Álbum, faixas e retorno. Windows `go test ./...`, `search_test.go`, seis testes de navegador incluindo `tests/search.cjs`, consulta de metadados, `node --test tests/library-cloud.test.cjs` e quatro compilações cruzadas. Site `node --test scripts/checkout-continuity.test.mjs` (6 aprovados). Painel `npm run build && npm run validate && npm test` (177 aprovados incluindo `tests/compras.test.mjs`). Navegador com banco em memória e provedor simulado, quatro Pix de R$ 10, quatro códigos, R$ 9 de comissão e R$ 31 para o dono antes das taxas. Sem teste de aparelho físico, áudio real, Windows nativo ou Pix real.
- **Receita rápida de rollback** — Antes de publicar, basta manter as três bases originais. Para reverter as cópias isoladas sem outras edições, na raiz de cada cópia validar com `git apply --check -R /caminho/patches/NOME.patch` e então executar `git apply -R /caminho/patches/NOME.patch` usando respectivamente `app`, `site` e `painel`. Não remover dados. Em eventual reversão após implantação, suspender a divulgação, reverter o checkout antes do serviço e preservar as estruturas aditivas e históricos para conciliação.

### [2026-12-27] v8.1.0 (build 83) — Playlists por link, sincronização da conta e teclado no Pix
- **Commit, tag e branch** — `release/8.1.0` e `v8.1.0` sobre `23a33a903deb9f69ad9ebc60a4ccae6c9878f4d2`. Site na `main` sobre `4ce5212218211f76cc041bfaf1cc0d38183c0047`. Painel v43 sobre v42.
- **Plataformas afetadas** — Android, Android TV, Fire Stick, TV Box compatível, iPhone, Windows 32/64 bits e Legacy, site e serviço de biblioteca.
- **Pedido e problema** — Distribuir a segunda revisão validada após a correção dos 13 itens de auditoria. A oferta de atualização no aplicativo terá uma etapa própria.
- **Como funcionava antes** — Em 8.0.14, o teclado podia fechar no Pix, compartilhar uma cópia da playlist exigia outro meio e a sincronização entre TV, PC e celular dependia da rede local. O guia mandava reler o QR em cada atualização.
- **Como funciona agora** — `UpgradeSheet.kt` isola a entrada do teclado. `CloudLibrary` nos celulares e na TV e `library-cloud.js` no Windows conciliam as edições por perfil com `/api/library/sync`. `/api/playlists/*` cria, lê e cancela cópias por link. O painel v43 inclui as migrações 0011 a 0013. Na `main`, `version.json`, `downloads/SHA256.txt`, páginas de download, guia, nota sobre sincronização, traduções e README acompanham os oito arquivos da segunda revisão.
- **Invariantes preservados** — Assinatura Android e TV, grupo do widget iOS, executáveis únicos do Windows, acesso e acervo na compra, isolamento entre perfis, comportamento da fila e do Radar, checkout, versão de teste e alternativa 7.2.1. A liberação manual requer separar temporariamente o evento de publicação da importação automática do painel e restaurar a configuração logo após a entrega.
- **Verificação e testes executados** — Integridade de 715 arquivos, oito assinaturas de auditoria, `scripts/check-downloads.py`, assinaturas APK e IPA, inspeção do instalador e quatro ZIPs. `npm test` do painel com 173 testes aprovados, migrações conferidas no D1, 48 envios concorrentes em ambiente local, Go e `go vet`, 12 testes de JavaScript, 11 de modelos Swift, dois testes do checkout e 84 páginas no Chrome em 24 idiomas. Android e iPhone testados em emulador e simulador. Sem compra real ou validação em hardware do caso relatado. Permanecem detalhes visuais e uma possível rejeição passageira de preferências quando o relógio do Windows está no limite de tolerância.
- **Receita de rollback** — Para suspender a distribuição, interrompa a oferta da build 83 se já estiver ativa. Restaure os arquivos da versão 8.0.14 pela release `v8.0.14` e reverta apenas o commit de distribuição do site com `git revert <commit-da-publicação-8.1.0>` em `main`, preservando ajustes posteriores. Confira instaladores, SHA-256 e manifesto. Preserve o painel compatível, migrações e bibliotecas existentes. Evite instalar versões anteriores sobre dados em uso. Abaixo, ficam registrados os testes e os procedimentos das duas etapas anteriores em cópias locais.

### [2026-12-27] v8.1.0 (build 83) — Revisão privada 2 dos 13 apontamentos da auditoria
- **Commit, tag e branch** — Base `23a33a903deb9f69ad9ebc60a4ccae6c9878f4d2` de `release/8.0.14` e instantâneo local do painel Lume Music v42. O ZIP da primeira rodada foi preservado. Sem commit, tag, migração remota, publicação ou ativação.
- **Plataformas afetadas** — Android, Fire Stick e TV Box, iPhone, Windows e o serviço da biblioteca do Lume Music.
- **Pedido e problema** — Corrigir todos os 13 pontos da revisão independente, registrar evidências reproduzíveis e preparar nova conferência privada.
- **Como funcionava antes** — O código Vitalício podia trocar o arquivo da TV e deixar links do Teste fora do alcance do comprador. O PC exigia chave de biblioteca para ler convites e aceitava outro celular sobre um Teste ativo. Uma troca de conta podia misturar dados e marcas. Ações sem carimbo de edição, atraso de relógio e IDs sem metadados atrapalhavam a convergência. A sincronização repetia a resposta integral. Os campos secundários ainda herdavam o gesto de ocultar teclado, e a rolagem do QR podia levar o botão de fechar para fora da tela. O pacote de fontes omitia `docs/stream-config.json`.
- **Como funciona agora** — `LumeLink.kt`, `LibraryProfiles.kt`, `LibraryStore.kt` e os equivalentes Swift preservam o arquivo na promoção do teste e separam os dados por conta. `AccessService` verifica a sessão após respostas assíncronas. `windows/main.go`, `librarycloud.go` e a interface web distinguem leitura de convite, pareamento, troca e publicação. Os modelos de biblioteca usam hora lógica, marcas de alteração, leitura parcial e conciliação de ações. O painel em `worker/{biblioteca,sincronia,partilha}.js` trata mudança do dono dos links, endereço canônico, resposta compacta, cota de escrita e desconexão confirmada pelas telas de Ajustes dos celulares. As migrações `0012` e `0013` são aditivas. A titularidade do backup antigo, das ações e do palco também é conferida por perfil. `UpgradeSheet.kt` mantém o cabeçalho fixo e isola as quatro entradas. O ZIP volta a incluir a configuração real do teste.
- **Invariantes preservados** — Arquivo da primeira conta, migração do acervo de quem compra no mesmo celular, cópias já importadas por amigos, leitura pública sem token, reprodução sob controle do usuário, dados locais e permissões de cada plataforma. A edição da playlist não exige novo pareamento. Cadastro inicial, promoção para obter a chave do Vitalício e revogação continuam fluxos próprios.
- **Verificação e testes executados** — `npm run build`, `npm run validate` e `npm test` com 173 aprovações. `node qa/upgrade-db.mjs` conferiu as 23 tabelas anteriores à 0011, as 27 anteriores à 0012 e as 29 anteriores à 0013. `node qa/edicoes.mjs` reuniu 48 envios concorrentes. `node qa/bench.mjs` confirmou 41 bytes em resposta repetida e 6.276.186 na revisão antiga. Testes do Windows com Go, vet, JavaScript, Chrome e ponte local. Gradle com 254 aprovações e seis testes externos ignorados. Swift com 11 testes de modelos e Xcode com 33 aprovações e dois testes externos ignorados. No emulador Android 15, a referência falhou nos quatro cenários de foco e a candidata passou em 8/8. O leitor ZXing confirmou os dois QRs de compra simulada e o QR de playlist da TV. O teste de rede local devolveu 200 para a promoção do mesmo titular e 409 para outro. A troca de conta foi verificada nos dois celulares simulados. A edição no computador chegou ao telefone e à TV sem novo pareamento e os arquivos foram conferidos após reabertura offline. Na desconexão, o erro 503 preservou os vínculos e a resposta 200 foi seguida de 403 para as três permissões revogadas. Os oito arquivos compilados passaram em `qa/check-packages.py` e na verificação das assinaturas externas locais. Os executáveis Windows permanecem sem Authenticode. Os testes adicionais, capturas e limites de validação desta rodada ficam em `AUDITORIA-LUME-MUSIC.md` e `evidencias/`.
- **Receita de rollback** — Na etapa de auditoria, o ambiente publicado permaneceu como estava. Para reproduzir a primeira rodada em cópias descartáveis extraídas, execute `python3 qa/check-review.py` e, para cada diretório `app`, `painel`, `qa` e `memoria-main`, aplique de dentro dele `git apply -R --binary ../patches/rodada-2/NOME.patch` substituindo NOME pelo diretório. Para voltar direto à referência de produção nos códigos, use os patches integrais em `patches/` sobre outra extração limpa. Não execute as duas reversões em sequência. As bases de teste são efêmeras.

### [2026-12-27] v8.1.0 (build 83) — Candidata privada para auditoria do Pix, da biblioteca e dos links
- **Commit / Tag / Branch** — Base `23a33a903deb9f69ad9ebc60a4ccae6c9878f4d2` em `release/8.0.14` (82) e cópia da versão 42 do painel Lume Music. A candidata existe apenas em arquivos locais. Nenhum commit de distribuição, tag, envio de arquivos ao GitHub, migração remota, publicação no site ou ativação de aviso.
- **Plataformas afetadas** — Android celular e TV, Fire Stick, TV Box, iPhone, Windows 32 e 64 bits atual e Legacy e painel de acesso Lume Music. O site de distribuição mantém a versão anterior.
- **Pedido / Problema** — O teclado do e-mail do Pix no OPPO Find X8 Pro aparecia e se fechava. Faltava compartilhar uma seleção por link e as playlists criadas no computador podiam não chegar ao celular automaticamente.
- **Como funcionava antes** — `UpgradeSheet.kt` usava `GlassOverlay` sob `keyboardDismissing`, embora a entrada de recuperação já tivesse janela própria. A tela se deslocava ao receber o teclado. O rastreamento no emulador mostrou solicitação de ocultação pelo cliente 255 ms após exibição. A sincronização completa do Lume Link v2 dependia da rede local e da disponibilidade simultânea. Backup v1, ações de faixa e palco tinham escopos distintos.
- **Como funciona agora** — A compra usa `InputDialog` próprio, campo único com ícone e cabeçalho compacto em telas baixas. `PixSection` revela o QR e o botão de cópia após a resposta. `MainActivity.kt`, `LumeMusicApp.swift`, `CloudDocument`, `CloudLibrary`, `LibraryStore`, `LumeLink.kt` e `LumeLinkService.swift` coordenam as alterações privadas. `windows/librarycloud.go`, `linksync.go`, `main.go` e `web/{library-cloud.js,library-ui.js,app.js}` integram o PC. `POST /api/library/sync` troca revisões e marcas por edição, respeita exclusões, conserva faixas privadas, acerta a ordem entre aparelhos e separa a retomada da fila ativa. A conta comprada segue o pedido. O celular atualizado cadastra os vínculos v2 válidos quando abre online. Um novo aparelho ainda exige autorização inicial.
- **Compartilhamento e painel** — `PlaylistLinksScreen.kt`, `PlaylistLinksView.swift`, telas de biblioteca, importação e TV e o menu do Windows usam `POST /api/playlists/{share,read,revoke}`. `worker/{index,biblioteca,sincronia,partilha}.js` e `drizzle/0011_library_sync_shares.sql` acrescentam os serviços e quatro tabelas. A página `/p/#<chave>` apresenta metadados, abre `lumemusic://playlist/<chave>`, oferece buscas e CSV. Link cancelável por 30 dias, cópia independente após confirmação, QR na TV. Não cria listas em contas externas.
- **Invariantes preservados** — Aplicativos e certificados Android, grupo e widget iOS, executáveis portáteis únicos, preferências locais, gestos, fila, Radar, biblioteca v1 e acervo do período de teste, preço e regras de pagamento. Regras de instalação e publicação continuam exigindo autorização. O pacote de auditoria contém o espelho de documentação para uma eventual atualização posterior da main.
- **Verificação / Testes executados** — Android `:app:testDebugUnitTest` com 251 aprovações e 1 teste externo ignorado. Emulador Pix de 0/4 na referência a 6/6 na candidata e dois QR decodificados. XCTest com 29 aprovações e 2 testes externos ignorados. 163 testes do painel, 31 em Go, `go vet`, 10 de JavaScript e 10 de navegador do Windows, além de validação das rotas e da ponte, migração em SQLite isolado, 23 idiomas e oito pacotes verificados. Perfis Windows, iOS, Android e TV trocaram dados no serviço local e os dois perfis Android persistiram as seis listas na ordem do computador. Sem uso de dados de clientes, cobrança, Windows nativo ou validação física do OPPO, iPhone, TV Box e Fire Stick. Consulte `TESTES-LOCAIS.md` e `evidencias/` na auditoria.
- **Receita rápida de rollback local** — Antes de publicar basta manter a versão 8.0.14 (82) e o painel v42. Para conferir em cópias extraídas limpas, use `python3 qa/check-review.py`. Para reconstruir os arquivos alterados da base em cópias descartáveis, use `(cd app && git apply -R --binary ../patches/app.patch)`, `(cd painel && git apply -R --binary ../patches/painel.patch)` e `(cd memoria-main && git apply -R --binary ../patches/memoria-main.patch)`. Confira os blobs com os TSV. Não desfazer tabelas com dados nem instalar uma versão antiga por cima de bibliotecas em uso.

### [2026-12-19] v8.0.14 (82) — Abertura do player sem capa intermediária e sem tela azul
- **Referência** — `release/8.0.14`, `v8.0.14`, base `abbef87`, site sobre `f664510`.
- **Plataformas** — TV Box, Android TV, Fire Stick, Android celular, iPhone e Windows 32 e 64 bits, atual e Legacy.
- **Antes** — A gravação mostrou capa provisória, tela azul por vários segundos e finalmente o vinil do player nativo. A TV iniciava o WebView mesmo com palco nativo disponível. O retorno de uma avaliação de JavaScript que falhou era tratado como quadro pronto. No teste sem `Element.replaceChildren`, o primeiro envio falhou e deixou o player com opacidade zero. A versão do WebView do aparelho filmado é desconhecida.
- **Agora** — `TvPlayerRoute.kt` e `TvBrowseScreens.kt` abrem o palco nativo diretamente para Capa, Vinil e Cassete. `Studio.kt` remove as duas telas provisórias e verifica o desenho. `windows/web/studio.html` trata a área inicialmente vazia e confirma o modo renderizado. `App/Studio.swift` e `windows/web/master.js` também aguardam essa confirmação e recuperam o player em caso de falha.
- **Preservado** — Preferência por conta, dez palcos acessíveis, atalhos, animação mecânica, navegação, fila, letras, QR, rádios, biblioteca, regras de recomendação, assinaturas e dados. Sem mudanças no painel.
- **Testes** — Gradle para ambos os APKs, XCTest com WKWebView no simulador, Go, Node e Playwright. Teste de abertura sem replaceChildren, primeiro layout vazio, troca de música, erro simulado no Windows, GPU e Canvas, 272 verificações de layout, contraste, acessibilidade, letra e toque. Abertura de Vinil, Cassete e Íris em cópia isolada da interface de TV no emulador Android com faixa sintética. As texturas carregam de forma assíncrona. Validação dos oito pacotes e checkout do site. Sem teste físico na TV Box do relato.
- **Reversão** — Restaurar Latest em `v8.0.13`, reverter o commit de distribuição da main para a base `f664510` e conferir o deploy. Para atualizar sobre instalações existentes, recompilar `abbef87` com versão superior a 8.0.14, build acima de 82 e as mesmas assinaturas. Validar e publicar os oito pacotes antes do manifesto. Nunca desinstalar.

### [2026-12-19] v8.0.13 (81) — Leitura do QR e reconexão do Lume Link
- **Referência** — `release/8.0.13`, `v8.0.13`, base `da27416`, site sobre `0a3b0c3`. Windows 32 e 64 bits atual e Legacy, Android, Android TV, Fire Stick e iPhone.
- **Relato e diagnóstico** — O celular não lia o QR do PC mesmo após reinstalar. A foto foi lida por Vision e Core Image. O ZXing original falhou em duas resoluções. O Windows redimensionava de 280 para 232 px com módulos desiguais. A colagem rejeitava links protegidos. Uma resposta perdida fazia o celular repetir o mesmo envelope, recusado pelo receptor. A rede do usuário não foi testada.
- **Agora** — `windows/main.go` e `windows/web/{index.html,app.js,styles.css}` geram QR compacto com escala inteira, ampliação, cópia e confirmação alternativa por revisão. `TvModeScreen.kt` alinha os módulos. `QrScannerView.kt` e `ScreenQr.java` recuperam traços finos. `SettingsScreens.kt`, `LumeLink.kt` e `App/LumeLinkService.swift` aceitam o link protegido e renovam o envelope a cada envio. A câmera iOS continua ativa diante de código inválido.
- **Preservado** — Vínculo v2, proteção contra repetição, chaves de sincronização, biblioteca, recomendações, ações, capas e rádios. Sem mudança no painel ou banco.
- **Verificação** — A nova leitura Android reconheceu a foto em ambas as resoluções. Cinco testes no simulador iOS. Gradle nos dois APKs, matriz da TV e links antigos e compactos. Testes Go de preservação de playlist, resposta perdida e rejeição de reenvio idêntico. Chromium com 100%, 125%, 150%, 175% e 200% em visor normal e ampliado, lidos por ZXing e leitores Apple. Teste sem evento de conclusão e recuperação de rede. Sem ensaio no equipamento do cliente.
- **Reversão** — Marcar `v8.0.12` como Latest, reverter na main o commit de distribuição desta versão sobre `0a3b0c3` e validar o deploy. Para atualização por cima dos apps, reconstruir `da27416` com versão superior a 8.0.13, build acima de 81 e mesmas assinaturas. Revalidar os oito pacotes, publicar a release e depois o manifesto. Preservar os dados.

### [2026-12-19] v8.0.12 (80) — Tocar a seguir e escolher playlist
- **Referência** — `release/8.0.12`, `v8.0.12`, base `3d410f1`, site sobre `438f1dc`, painel versão 42.
- **Plataformas** — iPhone, Android, Android TV, Fire Stick, Windows, downloads, serviço da conta.
- **Pedido e situação anterior** — Faltavam gestos nas listas. Na fila, deslizar podia apagar uma faixa. Windows oferecia só 14 playlists. A ação de tocar em seguida era local.
- **Agora** — A direita prioriza a música e a esquerda abre todas as playlists. TV oferece OK longo e Menu. Gestos em TrackSwipe.swift, TrackSwipe.kt, componentes, Studio e app.js. AudioPlayer, QueueLogic e app.js preservam a ordem das outras faixas. LumeLinkService, LumeLink, actions.go e o painel sincronizam operações incrementais com cursor por conta. AGENTS.md registra a regra permanente de paridade e sincronização bidirecional.
- **Preservado** — Rádios ao vivo, critérios de recomendação e bloqueio, reprodução local, lista de favoritos, biblioteca existente, estilos do player, IDs, assinaturas e atalhos entre sites.
- **Verificação** — Testes de fila, palco e estilos no simulador de iPhone, testes Gradle e builds dos APKs, Go e Studio, 148 testes no painel, Chrome no Mac com 22 playlists e resposta de sincronização simulada, checkout e conferência de pacotes. Sem validação ponta a ponta em aparelhos físicos.
- **Reversão** — Restaurar os arquivos da main em `438f1dc` e marcar `v8.0.11` como Latest. Recompilar `3d410f1` com build superior a 80 para instalar sobre a nova versão. A rota é opcional para clientes antigos. Se necessário, reimplantar a versão 41 do painel mantendo as tabelas e os dados.

### [2026-12-19] v8.0.11 (79) — Atalhos no site

- **Plataforma** — Site. No cabeçalho, o link de download e o seletor de idiomas passam a ter ao lado os ícones do Lume TV Player e do Marginália.
- **Arquivos** — `docs/index.html` (grupo `.family-links`), `docs/assets/lume-tv.webp` e `docs/assets/marginalia.svg`.
- **Invariantes** — Mantidos os 33 destinos anteriores, os instaladores, a versão, o fluxo de pagamento e as chaves de tradução. Os dois nomes próprios permanecem na grafia oficial.
- **Testes locais** — Conferência do HTML público após substituição do SHA prevista no workflow, 24 idiomas no Chromium em larguras de 320 a 1440 px, 23 dicionários de 455 entradas, checkout pt-BR e en.
- **Reversão** — Reverter apenas o commit dos atalhos. Na base `faf8887` o site não tinha os dois arquivos de ícone e o grupo de links. Preservar mudanças posteriores e deixar o workflow verificar os instaladores.

### [2026-12-19] v8.0.11 (79) — Rádios do Rio Grande do Norte
- **Tag e branch** — `v8.0.11`, `release/8.0.11` sobre `38f5064`. Site em `main` sobre `27ff1f0`.
- **Plataformas** — iOS, Android, Android TV, Fire Stick, Windows x86/x64 atuais e Legacy, site.
- **Pedido e situação anterior** — As 11 emissoras do RN dependiam dos resultados do diretório externo, sem seleção por estado.
- **Agora** — `windows/style/radios-rn.json` é compartilhado pelo bundle do iOS, assets Android e go:embed. `WorldRadioView.swift`, `LumeApp.kt`, `WorldRadioScreen.kt`, `windows/potiguar.go`, `main.go` e `web/app.js` oferecem Brasil → Rio Grande do Norte (RN) direto no app. Na busca móvel, 95,0 e 97,0 também encontram 95 Mais (95,9) e 97 FM (97,9) de Natal. Olho D’Água é de São José de Mipibu. Atualizados manifesto, downloads e textos do site.
- **Preservado** — Diretório, favoritos e IDs existentes, ajustes de palco, fila, credenciais, assinaturas, biblioteca e painel. Sem migração.
- **Testes** — FFmpeg, reprodução das 11 no AVPlayer em simulador e no Chrome pelo serviço Go no Mac, quatro testes iOS com xcodebuild, testes Gradle e builds dos dois APKs, `go test ./...`, oito testes do Studio, dois do checkout, catálogo idêntico no IPA, APKs e quatro ZIPs, SHA-256 e `scripts/check-downloads.py`. Sem reprodução em dispositivos físicos.
- **Reversão** — Restaurar docs, README e diário da main `27ff1f0` e marcar v8.0.10 como Latest. Para instalar sobre o build 79, recompilar a fonte `38f5064` com número superior e republicar.

### [2026-12-19] v8.0.10 (78) — Estilo padrão por conta

- **Antes** — O ajuste clássico oferecia três opções independentes do Studio. A TV entrava em Álbum mesmo com Vinil selecionado. A conta não compartilhava esse ajuste.
- **Agora** — Dez opções em Ajustes para qualquer origem, inclusive importação, rádio e podcast. O estilo salvo prevalece ao trocar de faixa. A TV abre diretamente o palco escolhido. A edição mais recente é propagada por Lume Link e pelo painel v37.
- **Arquivos** — LibraryStore, SettingsView, Studio, LumeLinkService, LumeMusicApp e CarModeView no iOS. LibraryStore, SettingsScreens, TvBrowseScreens, Studio, CarModeScreen, MainActivity e LumeLink no Android. stage.go, linksync.go, main.go, web/app.js, master.js e studio.html no Windows. No painel, biblioteca.js e migração aditiva 0009. Áudio, fila, acesso, biblioteca, pedidos e chaves de assinatura preservados.
- **Testes** — 138 do painel, 237 aprovados e 1 ignorado na suíte Android, builds celular e TV, Go, 8 testes do Studio, 4 no simulador iOS, 10 palcos em Canvas e WebGL, 24 idiomas, 2 de checkout e check-downloads.py. A WebView do teste iOS precisa estar em janela. No teste de movimento reduzido, aguardar os dois callbacks do modo cinema antes da medição. Falta validar visualmente em aparelhos físicos vinculados.
- **Reversão** — Para reverter a distribuição, restaurar os arquivos rastreados de docs e README.md da main b155038 e marcar v8.0.9 como Latest. Para uma correção instalável por cima, recompilar a base 9db8930 com build superior a 78. Se necessário republicar o Worker v36 mantendo as tabelas aditivas e todas as contas.


### [2026-12-17] v8.0.9 (77) — Lume Link, áudio de TV e controles de reprodução
- **Estado** — Versão `v8.0.9`, branch `release/8.0.9`, binários de `cc0f8f0` com base em `3f2a65a`. Sem migração de servidor.
- **Pedido e comportamento anterior** — No Windows, syncBack só existia no pareamento. Omissão de isExplicit e campos de álbuns podia invalidar a decodificação no iPhone. A TV só devolvia ok. Relatos de rádio funcionando sem músicas na TV e pontos na aba Capa e em Play/Pause no Android.
- **Alterações** — LumeLinkService.swift, LumeLink.kt, LinkWire.kt, LibraryStore nas duas plataformas, windows/main.go, linksync.go e web/app.js implementam vínculo v2, troca periódica e retomada. Os receptores exigem câmera e celular atualizado inclusive para vínculos antigos. A biblioteca sobrevive à atualização. O arquivo de outra conta fica separado em trocas posteriores. PlayerHolder.kt passa o User-Agent padrão antes do perfil específico. StartupWatch e MusicEngine dão mais tempo ao primeiro carregamento na TV. studio.html retira o ruído e simplifica a composição dos controles na WebView Android.
- **Invariantes** — Sem alterações no plano, validade, QR de compra, backup remoto, licença primária, regras de recomendação, identificador ou assinatura. A sincronização não dá play por conta própria. O envio explícito pelo QR mantém o handoff anterior.
- **Verificação** — Gradle assembleRelease e testReleaseUnitTest com e sem -PlumeTV=true, suíte Android com 237 aprovados, 1 ignorado. go test ./... e teste de CSV com 5.290 itens no serviço de PC com cliente Swift. QR, leitura de volta e reinício em emulador Android com APK TV de desenvolvimento desta versão, antes da separação de perfis. Cinco testes no simulador iOS incluindo Link, Studio, fila e importação. build-ipa.sh, build-release.sh, SHA-256, check-downloads.py com manifesto local e checkout-continuity.test.mjs. Sem ensaio de áudio na TV afetada nem confirmação visual no Android do vídeo.
- **Rollback** — Para restaurar o site anterior, reverter o commit de distribuição da 8.0.9 sobre `be4e4a0`. Para o app, voltar a 3f2a65a e recompilar. Guardar cópias dos perfis e bibliotecas locais antes de testar downgrade. Não desinstalar nem apagar dados.

### [2026-12-15] v8.0.8 (build 76) — Correção da Animação do Disco de Vinil (e Cassete / Álbum) na TV (Android TV / Fire Stick)
- **Commit / Tag / Branch:** `3f2a65a` (`tag: v8.0.8`, branch `release/8.0.8`, build 76) e espelho na `main`
- **Plataformas afetadas:** Android TV / Fire Stick (`android/.../Studio.kt` + `windows/web/studio.html`), Android celular, iOS (`App/Studio.swift` consome o mesmo `studio.html`), Windows (`windows/web/studio.html`), Site (`docs/`).
- **Pedido / Problema:**
  - Usuário (Flávio Dantas) reportou com foto que a animação do disco de vinil no palco **Vinil** parou de girar na TV (inclusive em rádio ao vivo `Ao vivo · AAC+ · 64k`, com LED verde aceso, botão `||` em reprodução e braço apoiado no sulco, mas o selo central travado exatamente em `0°`), enquanto no celular continuava funcionando normalmente.
- **Como funcionava ANTES (`v8.0.1`–`v8.0.7` / builds `62`–`75`, `Studio.kt` + `windows/web/studio.html`):**
  - Diferente do palco clássico em Compose (`TurntableStage.kt:347` e `CassetteStage.kt:372`, que desde a v6.5 explicitamente giravam o prato e os carretéis mesmo com escala de animação do Android em `0x`), o novo `Studio.kt` (`linha 384`) enviava `"reduced": !ValueAnimator.areAnimatorsEnabled()` para `windows/web/studio.html`, e a WebView da TV também marcava `matchMedia('(prefers-reduced-motion: reduce)')` como `true` sempre que a TV/TV Box/Fire Stick estivesse com **"Remover animações"** ou **"Escala de duração do Animator = 0x"** (muito comum em Android TV/Fire Stick/ROMs de TV).
  - Em `windows/web/studio.html`, `tick(ts)` abortava imediatamente (`if (document.hidden || canvas.hidden || reduce) return`), `window.lume` não agendava `schedule()` quando `reduce === true`, e as regras CSS `body.calm *` / `@media(prefers-reduced-motion:reduce)` também congelavam o disco do palco **Álbum** (`#pressing i`).
  - Além disso, `schedule()` não tinha watchdog caso uma WebView de TV derrubasse ou pausasse um `requestAnimationFrame` pendente (deixando `painting = true` preso), `tick(ts)` não protegia contra salto regressivo de timestamp (`dt` negativo / `nextPaint` travado), e `Studio.kt` não chamava `web.onResume()` / `web.resumeTimers()` / `lumeWake()` no evento `ON_RESUME`.
- **Como funciona AGORA (`v8.0.8` / build `76`):**
  - **`windows/web/studio.html`**:
    1. Introduzidos `mechanicalStage(m) = (m === 1 || m === 3)` e `stageCanAnimate() = !reduce || mechanicalStage(pref.mode)`: os palcos mecânicos **Vinil (`mode 1`)** e **Cassete (`mode 3`)** sempre giram enquanto há reprodução (músicas normais e rádio ao vivo `duration = 0`), mesmo com `reduce === true` / `ANIMATOR_DURATION_SCALE = 0x`, restaurando a regra da v6.5 sem alterar a acessibilidade dos demais palcos nem as transições de interface (`body.calm` continua ativa e os 6 palcos visuais `15..20` continuam respeitando `reduced: true`).
    2. Regra CSS específica para `body.panorama.album #pressing i` mantém o disco do palco **Álbum (`mode 13`)** girando durante a reprodução (e pausado em `.stopped`), mesmo sob `body.calm` / `prefers-reduced-motion`.
    3. Loop de animação blindado (`stopLoop`, `onRaf`, watchdog `fallbackTimer` + recuperação `rafStalled` + limpeza automática ao pausar/ocultar) para continuar girando mesmo se uma WebView de TV/Fire OS derrubar ou atrasar `requestAnimationFrame`, devolvendo o controle ao VSync assim que `rAF` responder.
    4. Cálculo de `dt` e `nextPaint` protegido contra saltos regressivos de relógio (`now < lastPaint`), além de `window.lumeWake()` para retomada imediata.
  - **`android/app/src/main/java/com/adriano/lumemusic/ui/screens/Studio.kt`**:
    - `StudioPlayer` agora chama `web.onResume()` e `web.resumeTimers()` na criação e observa `Lifecycle.Event.ON_RESUME` para chamar `web.onResume()`, `web.resumeTimers()` e `window.lumeWake&&lumeWake()`, garantindo retomada limpa após protetor de tela, standby ou troca de aplicativo na TV.
  - **Bump de versão para `8.0.8` (build `76`)** nas 4 plataformas para que o verificador de atualização (`UpdateService.isNewer` — `build > currentBuild`) notifique automaticamente todas as TVs e aparelhos já na `8.0.6 (74)` ou `8.0.7 (75)`.
- **Invariantes preservados:**
  - `body.calm` continua removendo transições decorativas, bounce e glass blur sob `reduced: true`.
  - Palcos visuais WebGL/Canvas (`15..20`, como `Água-viva`) continuam parando com `0` frames quando `reduced: true` (contrato de `windows/tests/palcos.cjs`).
  - Ao pausar (`playing: false`), o prato desacelera suavemente e encerra todos os timers/rAF (`painting === false`, `fallbackTimer === 0`, zero consumo ocioso).
  - Todos os 9 assets base64 embutidos em `studio.html` e o script de viewport Android (`studio-viewport.cjs`) seguem 100% íntegros.
  - Nenhuma alteração em `TvAlbumPlayer.kt`, `AudioPlayer`, `SmartRadio`, `ImportService` ou checkout Pix.
- **Verificação / Testes executados:**
  - `node --test android/tests/studio-vinyl-spin.test.mjs` -> **7/7 PASS** (Vinil na TV em rádio ao vivo com `reduced=true` + `prefers-reduced-motion`, Cassete com `reduced=true`, Água-viva pausada com `reduced=true`, recuperação de rAF travado via watchdog, proteção contra `ts` regressivo, parada limpa sem timers ao pausar, CSS do palco Álbum).
  - Verificação real em **Google Chrome headless** (1280×720, `reduced_motion="reduce"`, HTML exato injetado por `Studio.kt` na TV): Vinil girou de `0.45 -> 2.53 rad` com mudança real de pixels; Cassete girou de `3.42 -> 5.27 rad` com mudança real de pixels; Água-viva com `0` draws sob `reduced=true`; Álbum `labelSpin running` / `paused`; `9/9` assets íntegros; `0` erros JS.
  - Android & Fire Stick: `./gradlew testDebugUnitTest --no-daemon` -> **BUILD SUCCESSFUL** (incluindo novo `StudioVinylRegressionTest.kt` + 30 suites existentes).
  - Windows (Go): `go test ./...` -> **PASS**.
  - Site & Binários: `shasum -a 256 -c SHA256.txt`, `python3 scripts/check-downloads.py`, `node --test scripts/checkout-continuity.test.mjs`.
- **Receita rápida de Rollback:**
  - App (código): `git checkout v8.0.7` (commit `da19d0c`, build 75).
  - Site (`main`): restaurar `docs/` para commit `96fdd23` (`v8.0.7`).

---

### [2026-12-15] v8.0.7 (build 75) — Importação Ilimitada de Playlists (Spotify, YouTube Music, Deezer, Apple Music, CSV/Texto) em Todas as Plataformas + Diário de Bordo IA + Auditoria Pix
- **Commit / Tag / Branch:** branch `release/8.0.7`, tag `v8.0.7` (build 75) e espelho na `main`
- **Plataformas afetadas:** iOS (`App/`), Android & Fire Stick (`android/`), Windows (`windows/`), Site (`docs/`), Documentação IA (`AGENTS.md`, `CLAUDE.md`, `diario-ia/`).
- **Pedido / Problema:**
  1. Usuários relataram que, ao importar playlists do Spotify por link, o Lume Music parava em **100 músicas**.
  2. O mesmo limite de ~100 músicas também atingia playlists grandes do **YouTube Music** (que só lia a 1ª página da InnerTube), o **Deezer** tinha teto artificial de 2.000 faixas, álbuns do **Apple Music** via iTunes Lookup não enviavam `limit=200`, e o **Windows** não possuía importador próprio de playlists.
  3. Necessidade de criar um **Diário de Bordo + Registro Vivo de Arquitetura** no GitHub para futuras sessões de IA nunca quebrarem funções que já funcionam e saberem reverter rápido.
  4. Necessidade de atualizar o site destacando o diferencial da importação ilimitada de músicas.
  5. Auditoria completa do **Pix** devido a pedidos pendentes registrados hoje (`00:09`, `01:33`, `09:12`, `09:28`, `09:51`, `10:28`).
- **Como funcionava ANTES (`v8.0.6` / build `74`, commit `8e3e58c`):**
  - **Spotify (`App/ImportService.swift:438-507`, `android/.../ImportService.kt:424-471`)**: buscava apenas `https://open.spotify.com/embed/{kind}/{id}` e lia `entity.trackList` do `__NEXT_DATA__`. O endpoint de embed do Spotify sempre trunca `trackList` em exatamente **100 faixas**.
  - **YouTube Music (`App/MusicEngine.swift:309-329`, `android/.../MusicEngine.kt:183-189`)**: `fetchYTMPlaylist` fazia apenas **1 chamada** `POST /youtubei/v1/browse` sem seguir tokens de `continuation` -> máximo ~100 faixas.
  - **Deezer (`App/ImportService.swift:424`, `android/.../ImportService.kt:409`)**: `while index < 2000` impunha teto artificial de 2.000 faixas.
  - **Apple Music (`App/ImportService.swift:528`, `android/.../ImportService.kt:491`)**: iTunes Lookup de álbum não passava `&limit=200` (padrão da Apple é 50); playlists públicas liam só `application/ld+json` sem aproveitar `script#serialized-server-data`.
  - **iOS multi-link**: `ImportService.swift` lia apenas o primeiro link colado (`firstLink`), enquanto o Android já tinha `importMultipleURLs`.
  - **Windows (`windows/main.go`, `windows/web/app.js`)**: não tinha rota `/api/import` nem interface de importação de playlists (dependia de sincronizar playlists do celular via Lume Link).
- **Como funciona AGORA (`v8.0.7` / build `75`):**
  - **Spotify (iOS, Android, Windows — SEM LIMITE de 100 faixas)**:
    1. Continua abrindo `https://open.spotify.com/embed/{kind}/{id}` para obter metadados, lista fallback (100 faixas) e o **`accessToken` anônimo** em `props.pageProps.state.settings.session.accessToken`.
    2. Para playlists (`kind == "playlist"`): pagina `https://api-partner.spotify.com/pathfinder/v1/query?operationName=fetchPlaylist` (`sha256Hash = b39f62e9b566aa849b1780927de1450f47e02c54abf1e66e513f96e849591e41`) em blocos de **500 faixas por requisição** (`offset = 0, 500, 1000, ...`) até `offset >= totalCount` (testado ao vivo em playlist pública de **5.295 faixas**; guarda anti-loop em 50.000 faixas), com 1 retry automático por página e atualização contínua de progresso.
    3. Para álbuns (`kind == "album"`): pagina `operationName=getAlbum` (`sha256Hash = 46ae954ef2d2fe7732b4b2b4022157b2e18b7ea84f70591ceb164e4de1b5d5d3`) em blocos de 300 faixas.
    4. Fallback automático para a `trackList` do embed se o Pathfinder falhar na página inicial.
  - **YouTube Music (iOS, Android, Windows — SEM LIMITE de 100 faixas)**:
    - `fetchYTMPlaylist` agora segue tokens de `continuation` (`continuationItemRenderer` / `nextContinuationData`) restritos aos containers da playlist (`musicPlaylistShelfRenderer`, `musicPlaylistShelfContinuation`, `appendContinuationItemsAction`, `sectionListRenderer`), com `seenContinuations`, `seenVideoIds`, progresso em tempo real e guarda anti-loop de 200 páginas (~20.000 faixas).
  - **Deezer (iOS, Android, Windows — SEM LIMITE artificial de 2.000)**:
    - Paginação até `next == nil` / página vazia (guarda anti-loop em 50.000 faixas).
  - **Apple Music (iOS, Android, Windows)**:
    - Álbuns com `&limit=200`; playlists combinam `application/ld+json` + `script#serialized-server-data` (escolhendo o conjunto mais completo). Biblioteca local no iPhone continua ilimitada.
  - **iOS Multi-link**: `ImportService.importMultipleURLs` adicionado em paridade com o Android.
  - **Windows (`windows/import.go` + `windows/web/app.js` + `windows/web/index.html`)**:
    - Adicionados endpoints `/api/import` (links Spotify/YouTube Music/Deezer/Apple Music/Amazon/Tidal, múltiplos links ou texto/CSV/M3U) e `/api/import/file`, além do modal "Importar playlist" na Biblioteca e barra lateral do Windows (sincronizando de volta para o celular via `syncBack` no Lume Link). `/api/state` ampliado para 32 MB para suportar bibliotecas com milhares de faixas.
  - **Auditoria do Pix (2026-12-15)**:
    - Confirmado ao vivo que o checkout Pix está 100% operacional (`GET /api/purchase/config` 200 `automatic: true` `R$ 10,00`; CORS OK para `lume-music-enq.pages.dev` e `drill23.github.io`; `POST /api/purchase/create` retornou pedido real `LM-EKVM49` com BR Code dinâmico do Mercado Pago `mpqrinter195477983116` e CRC-16 válido; `GET /api/purchase/status` 200 para User-Agents Safari/iOS/OkHttp/Go; `qrSvg` do site decodificado com 100% de fidelidade no CoreImage; PR #3 `fix/preserve-pending-web-pix` já está publicado em produção). Conclusão: os pedidos pendentes de hoje não foram causados por erro de geração/QR/CORS no site nem no painel — indicam desistência/abandono comum após gerar o QR ou eventual recusa antifraude do banco/Mercado Pago (conferível em Atividade no Mercado Pago).
  - **Site (`docs/index.html`, `docs/guia.html`, `docs/idioma.js`, `docs/lang/*.json`)**:
    - Destaque natural na seção "Dentro do player" e FAQ informando importação **sem limite de músicas** (Spotify, YouTube Music, Deezer, Apple Music, Amazon Music, Tidal e CSV/M3U) em todas as plataformas, com atualização de versão para `8.0.7` (build `75`).
  - **Documentação IA (`AGENTS.md`, `CLAUDE.md`, `diario-ia/ARQUITETURA-FUNCIONAL.md`, `diario-ia/DIARIO-DE-BORDO.md`, `README.md`)**:
    - Criada e sincronizada entre `release/8.0.7` e `main`.
- **Invariantes preservados:**
  - Todas as 6 regras de `REGRAS-RECOMENDACAO.md` intocadas e verificadas por testes.
  - Faixas importadas do Spotify continuam com `artworkURL = ""` e ID `sp_<22chars>`.
  - Windows ZIPs portáteis continuam em formato single-file (`LumeMusic.exe` apenas, com loader `jchv/go-webview2@56598839c808` verificado por `check-downloads.py`).
  - Checkout Pix web e nativo preservados sem alterações de risco (`checkout-continuity.test.mjs` passando).
- **Verificação / Testes executados:**
  - **Windows (Go):** `go test -v ./...` -> **PASS** (`TestSpotifyPathfinderPlaylistAndEmbedToken`, `TestYTMContinuationScopedToPlaylist`, `TestImportUnlimitedCSVAndEndpoint`, `TestQueueCoherenceFirewallAndSubstyles`, `TestNoStaleUI`, `TestMediaProbe`, `TestSongBufferEarlyDisconnectNoRace`, etc.).
  - **Teste ao vivo (E2E real):** `importSingleURL` em `https://open.spotify.com/playlist/4rnleEAOdmFAbRcNCgZMpY` importou **5.290 faixas** em 8,8 s (da 1ª *"Take Me To Church"* até a última *"telepatía"*); em `https://music.youtube.com/playlist?list=PLMC9KNkIncKtPzgY-5rmhvj7fax8fdxoj` importou **200 faixas** via continuation.
  - **Android & Fire Stick:** `./gradlew testDebugUnitTest --no-daemon` -> **30 suites, 233 testes, 0 falhas, 0 erros** (incluindo `ImportUnlimitedTest`, `QueueCoherenceRegressionTest`, `Audit806IndependentTest`, `AudioSectionCTest`, `PurchaseProtectionTest`).
  - **iOS (Simulator iPhone 17 Pro):** `xcodebuild test` -> **TEST SUCCEEDED** (`testUnlimitedSpotifyAndYTMImportParsers`, `testQueueCoherenceSubstyleAndPopFirewall`, `testContinuousStation`).
  - **Site & Binários:** `shasum -a 256 -c SHA256.txt` (8/8 OK), `python3 scripts/check-downloads.py` (APK Android + APK FireStick assinatura oficial + IPA iOS app & widget + 4 ZIPs Windows single-file com loader `jchv/go-webview2@56598839c808` + EXE instalador: **PASS**), `node --test scripts/checkout-continuity.test.mjs` (**2/2 PASS**).
  - **Pix ao vivo:** `GET /api/purchase/config` 200 (`automatic: true`, `R$ 10,00`), CORS 204 validado, `POST /api/purchase/create` 200 (pedido diagnóstico `LM-EKVM49`, BR Code Mercado Pago `mpqrinter195477983116`, CRC-16 válido), `GET /api/purchase/status` 200 para iOS/Android/Safari/Windows, QR SVG decodificado 100% pelo CoreImage.
- **Receita rápida de Rollback:**
  - App (código): `git checkout v8.0.6` (commit `8e3e58c`, build 74).
  - Site (`main`): reverter o commit da `8.0.7` em `docs/` e restaurar `docs/version.json` + `docs/downloads/SHA256.txt` para `v8.0.6` (commit `fd61b07`). A opção de emergência `estavel/7.2.1` no site permanece sempre intacta.

---

### [2026-12-15] Correções Web/CI sobre `main` (PRs #2, #3, #4, #5)
- **Commits:** `862125b` (PR #2), `967f27d` (PR #3), `f129083` (PR #4), `fd61b07` (PR #5) na branch `main`.
- **Plataformas afetadas:** Site (`docs/`) e CI (`scripts/`).
- **O que foi feito e por que deve ser preservado:**
  1. **PR #2 (`fix/android-pages-download-digest`)**: `scripts/check-downloads.py` passou a exigir que os 4 ZIPs Windows contenham **apenas `LumeMusic.exe`** com o loader embutido `jchv/go-webview2@56598839c808` verificado por PE + arquitetura + tamanho + SHA-256 exato; botão Android no Pages com hash verificado.
  2. **PR #3 (`fix/preserve-pending-web-pix`)**: `docs/acesso.js` passou a consultar `statusVersion=2` e **preservar** `lume.web.order` em `localStorage` nos estados `not_found`, timeout, `expired`, `canceled` e `failed`, exibindo link para `/obrigado?order=LM-...` (compatível com painel v36 que aceita aprovação tardia de Pix expirado). Teste: `scripts/checkout-continuity.test.mjs`.
  3. **PR #4 & PR #5 (`docs/guia.html`, `docs/idioma.js`, `docs/lang/en.json`, `docs/styles.css`)**: detalhamento dos dois caminhos de VPN local no iPhone (LocalDevVPN existente vs WireGuard para instalações novas) e correção visual dos selos numerados no guia.
- **Rollback:** `git revert <sha>` individual do PR em `main`.

---

### [2026-12-14 / 2026-12-15] v8.0.6 (build 74) — Baseline Estável Multiplataforma
- **Commit / Tag / Branch:** `8e3e58c` (`tag: v8.0.6`, `release/8.0.6`) e `4a26513` (`main`).
- **Plataformas:** iOS, Android, Fire Stick/TV, Windows, Site.
- **Resumo do estado consolidado (o que está funcionando perfeitamente nessa base):**
  - **Fila "A seguir" coerente por música e sub-ritmo** (`REGRAS-RECOMENDACAO.md`): separação de `funk_automotivo`, `funk_pop`, `funk_consciente`, `trap_br`; prioridade `RDAMVM` + `followCoherent`; firewall Pop vs Sertanejo/Funk/Eletrônica/Pagode/Forró/Gospel/Anime-OST.
  - **TV otimizada (Android TV / Fire Stick)**: player de álbum nativo (`TvAlbumPlayer`), foco D-Pad estável, menor uso de memória, modo claro/escuro e Palcos em 1 clique.
  - **DSP real**: EQ 5 bandas real, crossfade dual-deck (Lume Seamless Mix), normalização `-11 LUFS`, peak limiter `-1 dBFS` e pular silêncio em iOS, Android e Windows.
  - **Reserva offline com capas**: `ReserveCover` preserva capas em disco para uso sem rede (introduzido em 8.0.4 build 67).
  - **Recuperação de áudio parado & duração MP4 fragmentado** (7.0.7 / 8.0.5): correção do silêncio no fim da faixa no iPhone e recuperação automática de stream expirado.
  - **24 idiomas** no app e no site.
- **Rollback de emergência:** GitHub Release `v8.0.6` (build 74) ou `v7.2.1` (build 58, fixa em `docs/estavel/7.2.1/`).
