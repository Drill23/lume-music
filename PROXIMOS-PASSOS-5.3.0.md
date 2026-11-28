# Lume Music 5.3.0 — o que falta (28/11/2026, branch v5.3.0)

## Já feito (no branch v5.3.0, NÃO publicado)
- Crash da tela MPB no Android (artista duplicado → chave repetida no LazyRow) corrigido + todas as listas deduplicadas (iOS e Android).
- Blindagem: handler de coroutines, relatório do último erro (Android, Ajustes › Sobre), busca cancelável.
- Áudio duplo: contador de geração no player (iOS playGen, Android playGeneration).
- Sugestões "Mais de <artista>" e "Parecidas" (botão ✨ no Tocando agora; Deezer top/radio/related).
- Pop-up único de aviso legal + Termos em Ajustes (texto: legal/termos-de-uso.md).
- Idiomas: infra L()/N() pronta no iPhone (testada no simulador) e Android (em andamento); i18n/languages.json (24).
- Site (docs/): sem marcas, aviso de independência, termos.html, dica de download da IPA, vídeo 06 cortado.
- IPA 404 da release v5.2.4 corrigida (arquivo Lume-Music-iPhone.ipa subido).

## Falta
1. Conferir Android i18n: `cd android && ./gradlew --no-daemon assembleDebug testDebugUnitTest`.
2. `python3 scripts/i18n_extract.py` e completar traduções faltantes (instruções em scratchpad tradutor.md → copiar regras do i18n/README.md); `python3 scripts/i18n_check.py` até tudo ok.
3. PIN mais claro + recuperação por pergunta secreta (ver abaixo).
4. Subir versão (project.yml 2 alvos → 5.3.0 build 21; Android versionCode 21), build IPA (scripts/build-ipa.sh) e APK release, testar, docs/version.json e versão no site, release v5.3.0 com Lume-Music-iPhone.ipa e Lume-Music-Android.apk, merge em main, push, wrangler deploy do site, IPA no iPhone.
5. Prompt de auditoria para o Gemini.
6. Disco do Mac estava cheio (3,5 GB livres): limpar antes de compilar.

## PIN (pedido do Adriano)
- Tela "Ver meu código": explicar claramente "Para ver seu código vitalício você precisa criar um PIN de 6 números. Ele protege seu código se alguém pegar seu celular." 
- Ao criar o PIN: escolher pergunta secreta (ex.: nome do primeiro pet, cidade onde nasceu, comida favorita) + resposta. Resposta guardada só como hash no painel (normalizada: minúsculas, sem acento, sem espaços extras).
- "Esqueci meu PIN": responde a pergunta → painel confere → permite criar PIN novo.
- Painel (Codex): colunas novas recovery_question / recovery_answer_hash em purchases (e manual_lifetime_pins), rotas POST /api/purchase/pin (aceitar question+answer opcionais), GET /api/purchase/recovery-question, POST /api/purchase/pin/reset {order|code, answer, newPin}; limite de tentativas. NUNCA apagar/alterar contas, tokens ou compras existentes; quem já tem PIN continua com ele e só é convidado a cadastrar a pergunta.
- A pasta do painel (~/Documents/Codex/lume-music-painel) estava dando timeout de leitura (iCloud) em 28/11.
