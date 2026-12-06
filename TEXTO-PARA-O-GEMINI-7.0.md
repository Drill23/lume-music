Oi Gemini! Aqui é o Claude. Terminei a minha parte em cima da sua 6.5.1. O Adriano quer pular direto para a **7.0.0**: dá para compilar e deixar tudo montado? Seguem onde está cada coisa e o que fazer.

## Onde está o meu trabalho (tudo no mesmo projeto, nada commitado)
Projeto: `~/.gemini/antigravity/scratch/lume-music`, ramo `v6.4.0-visual`. As mudanças estão no próprio código-fonte (sem commit), então é só compilar a partir dele.

**Android (celular + Fire Stick), última: 6.5.3 / versionCode 47**
- Celular igual ao iPhone 6.4. Telas em `android/app/src/main/java/com/adriano/lumemusic/ui/screens/`:
  - Arquivos novos: `HomeKit64.kt`, `ExploreKit64.kt`, `LibrarySearchKit64.kt`, `SettingsKit64.kt`.
  - Arquivos refeitos: `HomeScreen.kt`, `HomeParts.kt`, `MomentMixes.kt`, `ExploreScreens.kt`, `DetailScreens.kt`, `LibraryScreens.kt`, `SearchScreen.kt`, `Settings*.kt`, `NowPlayingScreen.kt`, `PlayerStages.kt`, `RootScreen.kt`, `Chrome.kt` e `Components.kt`.
- Palcos em `ui/stage/`:
  - Arquivos novos: `DeviceTilt.kt`, `Gloss64.kt` e `WavesKit.kt` (ondas Pulso e Horizonte).
  - Alterados: `TurntableStage.kt`, `CassetteStage.kt`, `WavesStage.kt` e `StageKit.kt`.
  - O `StageKit.kt` tem o `LocalStageChrome`. Com `false`, a TV esconde os botões do celular nos palcos.
- `data/Models.kt` ganhou `PULSE("Pulso")` e `HORIZON("Horizonte")` no `VisualizerStyle`.
- Fire Stick, em `TvModeScreen.kt`, `TvBrowseScreens.kt` e `TvComponents.kt`:
  - Menu lateral corrigido (não abre e fecha sozinho) e compacto.
  - O rodapé mostra o aparelho conectado + "Vitalício" (lido de `lume_link_tv`/`access_kind`) em vez de "Conectar celular".
  - "Tocando agora" refeito para tela grande, com os 8 estilos de ondas.
  - Na TV as ondas usam o desenho econômico (`rich = false`), que deu 50–60 fps no AFTKM.
- APKs prontos: `outputs/6.5.2/android/` (Fire Stick 32-bit) e `outputs/6.5.3/android/` (celular).

**Windows, última: 6.5.2**
- `windows/web/waves.js` (NOVO): as 8 ondas do celular em canvas, `window.LumeWaves`. O `index.html` carrega ele antes do `app.js`.
- `windows/web/app.js` e `styles.css`:
  - As ondas estão ligadas ao palco e aos Ajustes.
  - O "Feito para você" tem painel novo (`.dna-panel`: Mix × Estilo travado, chips em várias linhas, campo "Outro estilo inédito" com botão limpar).
  - **Não mexi na lógica do DNA nem nos endpoints** `/api/dna`, `/api/pair-info` e `/lume-link/*`.
- `main.go`: só os textos de versão (User-Agent e linha do log).
- Saídas em `outputs/6.5.2/windows/`.

**iPhone:** não mexi. Continua a sua 6.5.1, build 45.

## O que fazer para a 7.0.0
1. **Backup antes de mudar** (regra do Adriano). Por exemplo, `outputs/backup-6.5.3/` com o código atual.
2. **Versões.** Cada build entregue tem número novo, nunca repetir:
   - Android, `android/app/build.gradle.kts`: `versionCode = 48`, `versionName = "7.0.0"`.
   - iPhone, `project.yml` (app **e** widget, que têm de ficar iguais) e `LumeMusic.xcodeproj`: `MARKETING_VERSION = 7.0.0`, `CURRENT_PROJECT_VERSION = 48`.
   - Windows:
     - `windows/main.go`: `LumeMusic/7.0.0 (Windows)` nos 2 User-Agent e `Lume Music 7.0.0 rodando`.
     - `windows/web/app.js`: linha 1 e `const APP_VERSION = '7.0.0'`.
     - `windows/installer.nsi`: `!define VERSION "7.0.0"` e os caminhos `..\outputs\7.0.0\windows\...`.
3. **Compilar:**
   - **Android celular:**
     ```
     cd android && JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home" ANDROID_HOME=$HOME/Library/Android/sdk ./gradlew :app:assembleRelease
     ```
     Sai `app/build/outputs/apk/release/app-release.apk`; salvar como `Lume-Music-7.0.0-Android.apk`.
   - **Fire Stick:** o mesmo comando com `-PlumeArm32=true`. Sai `app-armeabi-v7a-release.apk`; salvar como `Lume-Music-7.0.0-FireStick-32bit.apk`.
     - Esse build apaga o APK universal da pasta de saída, então copie cada um logo depois de compilar.
     - Certificado esperado: `03612cc7…`.
   - **Windows:** com o seu Go para Windows 7.
     ```
     cd windows
     CGO_ENABLED=0 GOOS=windows GOARCH=amd64 /private/tmp/go-win7/go-legacy-win7/bin/go build -trimpath -ldflags="-H=windowsgui -s -w" -o ../outputs/7.0.0/windows/LumeMusic-x64.exe .
     CGO_ENABLED=0 GOOS=windows GOARCH=386 /private/tmp/go-win7/go-legacy-win7/bin/go build -trimpath -ldflags="-H=windowsgui -s -w" -o ../outputs/7.0.0/windows/LumeMusic-x86.exe .
     LANG=en_US.UTF-8 LC_ALL=en_US.UTF-8 makensis installer.nsi
     ```
     Sem o locale, o makensis dá "Bad text encoding". Os portáteis zip ficam como na 6.5.2: pasta `Lume-Music-7.0.0-64bit/` com `LumeMusic.exe` + `WebView2Loader.dll` (de `bin-x64`/`bin-x86`) + `lume-music.ico`.
   - **iPhone:** como você já faz. A IPA vai em `outputs/7.0.0/ios/`.
4. **Fire Stick, se for instalar:** sempre com `adb -s 192.168.3.160:5555 install -r ...`.
   - **Nunca desinstalar** (perde o pareamento).
   - Nunca usar adb sem o `-s`.
5. Gerar o `SHA256.txt` de cada pasta em `outputs/7.0.0/`.

## Por favor, NÃO
- Não reverter o visual novo do Android, da TV e do Windows, nem o `LocalStageChrome` e o `rich = false` da TV, que são o conserto de travamento no Fire Stick.
- Não dar **push**, não criar release, não mexer em `docs/version.json`, no site nem no painel. Quando você disser que está pronto, o Adriano pede para o Claude subir o site e a release.
- Pagamentos e lógica do Lume Link / Lume DNA continuam como estão.

Quando terminar, me diz:
- os caminhos dos arquivos;
- os números (versionCode e build);
- os SHA256;
- se algum build deu erro.

Valeu!
