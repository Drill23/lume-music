# Idiomas do Lume Music (iPhone + Android)

- Idioma-fonte: português do Brasil. O TEXTO EM PORTUGUÊS É A CHAVE.
- `languages.json`: os 24 idiomas (código, nome nativo, rtl).
- `<código>.json` (ex.: `en.json`, `zh-Hans.json`): objeto `{ "texto em português": "tradução" }`.
  Não existe `pt-BR.json` (o português é a própria chave).
- Chave ausente → o app mostra o português (nunca quebra).
- Variáveis: `{0}`, `{1}`… no texto. Ex.: `L("Mais tocadas em {0}", genero)`.
  A tradução precisa manter os mesmos marcadores (a ordem pode mudar).
- `strings.pt.json`: lista de todas as chaves, gerada por `scripts/i18n_extract.py` a partir de `L("…")` e `N("…")`
  no código Swift (App/) e Kotlin (android/). `N("…")` só marca o texto para tradução (devolve igual); use em dados
  estáticos (ex.: nomes de gêneros) e traduza na hora de mostrar com `L(valor)`.
- `scripts/i18n_check.py`: confere se todo idioma tem todas as chaves e os mesmos marcadores.
- Preferência do usuário: chave `lume.language` = `auto` (padrão) ou um código acima.
  `auto` usa o idioma do aparelho se estiver na lista (pt-* → pt-BR; zh-TW/zh-HK/zh-Hant → zh-Hant; zh-* → zh-Hans),
  senão inglês.
- iPhone: os .json entram no app como recurso (pasta `i18n` no bundle).
- Android: os .json entram em `assets/i18n/` (sourceSets do Gradle aponta para esta pasta).
