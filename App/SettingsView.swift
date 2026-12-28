import SwiftUI

private struct DisconnectLinkedDevicesRow:View {
  @ObservedObject private var access=AccessService.shared
  @State private var asking=false
  @State private var working=false
  var body:some View {
    if access.isLifetime {
      Button { asking=true } label: {
        SettingsLabel(working ? L("Aguarde…") : L("Desconectar dispositivos vinculados"),
          "rectangle.connected.to.line.below",SettingsTint.red,titleColor:Theme.danger)
          .frame(maxWidth:.infinity,minHeight:44,alignment:.leading).contentShape(Rectangle())
      }
      .buttonStyle(.plain)
      .disabled(working)
      .confirmationDialog(L("Desconectar dispositivos vinculados"),isPresented:$asking,titleVisibility:.visible) {
        Button(L("Desconectar"),role:.destructive) {
          working=true
          Task {
            defer {working=false}
            do {
              try await CloudLibrary.shared.disconnectDevices()
              AppModel.shared.showToast(L("Dispositivos desconectados."))
            } catch let error as LibraryIssue {AppModel.shared.showToast(error.message)}
              catch {AppModel.shared.showToast(L("Não foi possível concluir. Tente novamente."))}
          }
        }
        Button(L("Cancelar"),role:.cancel) {}
      } message: {
        Text(L("As TVs e os computadores deixarão de sincronizar. Para reconectar, leia o QR novamente."))
      }
    }
  }
}

// MARK: - Ícone colorido das linhas de Ajustes (estilo Ajustes do iPhone)

/// Quadradinho de 29 pt (cantos 8) com glifo branco. Cor sólida: sem vidro, leve para listas longas.
struct SettingsIcon: View {
  let systemName: String
  let color: Color

  var body: some View {
    Image(systemName: systemName)
      .font(.system(size: 15, weight: .semibold))
      .foregroundStyle(Theme.text)
      .frame(width: 33, height: 33)
      .background(Circle().fill(color.opacity(0.21)))
      .overlay(Circle().stroke(color.opacity(0.48), lineWidth: 0.8))
      .accessibilityHidden(true)
  }
}

/// Rótulo de linha: ícone colorido à esquerda + texto numa linha (e, se precisar, uma linha pequena embaixo).
struct SettingsLabel: View {
  let title: String
  let icon: String
  let color: Color
  var subtitle: String? = nil
  var titleColor: Color = Theme.text

  init(_ title: String, _ icon: String, _ color: Color, subtitle: String? = nil, titleColor: Color = Theme.text) {
    self.title = title
    self.icon = icon
    self.color = color
    self.subtitle = subtitle
    self.titleColor = titleColor
  }

  var body: some View {
    HStack(spacing: 12) {
      SettingsIcon(systemName: icon, color: color)
      VStack(alignment: .leading, spacing: 1) {
        Text(title)
          .foregroundStyle(titleColor)
        if let subtitle {
          Text(subtitle)
            .font(Theme.font(12))
            .foregroundStyle(Theme.secondary)
        }
      }
    }
  }
}

/// Cores dos ícones de Ajustes.
enum SettingsTint {
  static let pink = Color(hex: 0xFF7EB3)
  static let pink2 = Color(hex: 0xF472B6)
  static let lavender = Color(hex: 0x9C7BFF)
  static let indigo = Color(hex: 0x7C6CF2)
  static let peach = Color(hex: 0xFF9F6E)
  static let mint = Color(hex: 0x43CDB4)
  static let sky = Color(hex: 0x5DA9FF)
  static let blue = Color(hex: 0x3B82F6)
  static let green = Color(hex: 0x34C77B)
  static let gray = Color(hex: 0x8E8E93)
  static let red = Color(hex: 0xFF453A)
}

/// Título grande no topo da lista de Ajustes (mesmo padrão das outras telas) — primeira linha, sem fundo.
private struct SettingsTitleRow: View {
  let title: String

  var body: some View {
    Section {
      LumeLargeTitle(title)
        .listRowInsets(EdgeInsets())
        .listRowBackground(Color.clear)
        .listRowSeparator(.hidden)
        .id(LumeScrollTop.anchorId)
    }
  }
}

/// Ajustes — lista agrupada nativa, grupos curtos com ícones coloridos.
struct SettingsView: View {
  @ObservedObject private var app = AppModel.shared
  @ObservedObject private var store = LibraryStore.shared
  @ObservedObject private var player = AudioPlayer.shared
  @ObservedObject private var update = UpdateService.shared
  @ObservedObject private var lang = LanguageManager.shared
  @ObservedObject private var homeStore = HomeStore.shared   // recarrega o rótulo do país depois de trocar
  @AppStorage("lume.appearance") private var appearance = "system"
  @State private var confirmClear = false
  @State private var confirmHistory = false
  @ObservedObject private var libraryCloud=CloudLibrary.shared
  @State private var showLumeLinkScanner = false

  private var currentPlayerStyleName: String {
    if let o = PlayerStage.options.first(where: { $0.0 == (store.stage?.mode ?? 1) }) { return L(o.1) }
    return L("Capa")
  }

  var body: some View {
    List {
      SettingsTitleRow(title: L("Ajustes"))

      if AccessService.shared.gateEnabled {
        Section {
          AccessSummaryRow()
        }
        .listRowBackground(Theme.canvasRaised)
      }

      // PERFIL & LUME LINK (QR CODE PARA WINDOWS / TV)
      Section {
        HStack(spacing: 12) {
          SettingsIcon(systemName: "person.crop.circle.fill", color: SettingsTint.pink)
          TextField(L("Seu nome (para “Feito para você”)"), text: $store.userName)
            .textContentType(.givenName)
            .submitLabel(.done)
        }
        Button {
          Haptics.medium()
          showLumeLinkScanner = true
        } label: {
          SettingsLabel(
            L("Conectar TV ou Windows (QR Code)"),
            "qrcode.viewfinder",
            SettingsTint.indigo,
            subtitle: L("Leva sua conta, biblioteca e a música atual direto para a tela grande")
          )
          .frame(maxWidth: .infinity, minHeight: 44, alignment: .leading)
          .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        DisconnectLinkedDevicesRow()
        if !libraryCloud.status.isEmpty {Text(libraryCloud.status).font(Theme.font(13)).foregroundStyle(Theme.secondary)}
      } header: {
        Text(L("Conta e dispositivos"))
      }
      .listRowBackground(Theme.canvasRaised)
      .sheet(isPresented: $showLumeLinkScanner) {
        LumeLinkScannerSheet()
      }

      // SOM
      Section {
        NavigationLink(value: LumeRoute.equalizer) {
          LabeledContent {
            Text(store.soundProfile.label)
          } label: {
            SettingsLabel(L("Equalizador e perfil"), "slider.vertical.3", SettingsTint.pink)
          }
        }
        Picker(selection: $store.crossfadeSeconds) {
          Text(L("Desligado")).tag(0.0)
          Text(L("Inteligente")).tag(-1.0)
          Text(L("3 segundos")).tag(3.0)
          Text(L("6 segundos")).tag(6.0)
          Text(L("9 segundos")).tag(9.0)
        } label: {
          SettingsLabel(L("Transição entre faixas"), "waveform.path", SettingsTint.lavender)
        }
        .onChange(of: store.crossfadeSeconds) { _, _ in
          player.audioPrefsChanged()
        }
        SettingsAudioExtras()
      } header: {
        Text(L("Som"))
      } footer: {
        Text(SettingsAudioExtras.footerText)
      }
      .listRowBackground(Theme.canvasRaised)

      // REPRODUÇÃO
      Section {
        Toggle(isOn: $player.autoplayRadio) {
          SettingsLabel(L("Rádio automática"), "dot.radiowaves.left.and.right", SettingsTint.mint)
        }
        Toggle(isOn: $store.autoTranslateLyrics) {
          SettingsLabel(L("Traduzir letras"), "translate", SettingsTint.sky)
        }
        Toggle(isOn: $store.animatedArtEnabled) {
          SettingsLabel(L("Capas animadas"), "sparkles.tv", SettingsTint.pink2)
        }
      } header: {
        Text(L("Reprodução"))
      } footer: {
        Text(L("Mostra a tradução no seu idioma abaixo de cada linha"))
      }
      .listRowBackground(Theme.canvasRaised)

      // APARÊNCIA E IDIOMA
      Section {
        NavigationLink {
          PlayerStyleScreen()
        } label: {
          LabeledContent {
            Text(currentPlayerStyleName)
          } label: {
            SettingsLabel(L("Estilo do player"), "opticaldisc", SettingsTint.indigo)
          }
        }
        Picker(selection: $appearance) {
          Text(L("Automático")).tag("system")
          Text(L("Claro")).tag("light")
          Text(L("Escuro")).tag("dark")
        } label: {
          SettingsLabel(L("Aparência"), "circle.lefthalf.filled", SettingsTint.gray)
        }
        .onChange(of: appearance) { _, _ in Haptics.selection() }
        Toggle(isOn: $store.introEnabled) {
          SettingsLabel(L("Abertura animada"), "sparkles", SettingsTint.peach)
        }
        Button {
          Haptics.success()
          Onboarding.reset()
        } label: {
          SettingsLabel(L("Rever apresentação"), "play.rectangle.on.rectangle", SettingsTint.pink)
            .frame(maxWidth: .infinity, minHeight: 44, alignment: .leading)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        NavigationLink(value: LumeRoute.language) {
          LabeledContent {
            Text(lang.currentName)
          } label: {
            SettingsLabel(L("Idioma"), "globe", SettingsTint.blue)
          }
        }
        NavigationLink(value: LumeRoute.region) {
          LabeledContent {
            Text(RegionService.manual == nil ? L("Automático") : RegionService.localizedName(RegionService.current))
          } label: {
            SettingsLabel(L("País da música"), "map", SettingsTint.green)
          }
        }
      } header: {
        Text(L("Aparência e idioma"))
      }
      .listRowBackground(Theme.canvasRaised)

      Section(L("Estúdio Vinil & K7")) {
        Picker(selection: $store.turntableFinish) {
          ForEach(TurntableFinish.allCases) { Text($0.label).tag($0) }
        } label: {
          SettingsLabel(L("Acabamento do toca-discos"), "paintpalette", SettingsTint.peach)
        }
        Picker(selection: $store.vinylEdition) {
          ForEach(VinylEdition.allCases) { Text($0.label).tag($0) }
        } label: {
          SettingsLabel(L("Edição do disco"), "record.circle", SettingsTint.pink)
        }
        Toggle(isOn: $store.turntable3D) {
          SettingsLabel(L("Perspectiva 3D no Vinil"), "cube", SettingsTint.lavender)
        }
        Picker(selection: $store.cassetteStyle) {
          ForEach(CassetteStyle.allCases) { Text($0.label).tag($0) }
        } label: {
          SettingsLabel(L("Estilo da fita K7"), "recordingtape", SettingsTint.sky)
        }
      }
      .listRowBackground(Theme.canvasRaised)

      Section {
        Picker(selection: Binding(
          get: { store.lockArtStyle },
          set: { v in
            Haptics.selection()
            store.lockArtStyle = v
            player.refreshLockScreenArtwork()
          }
        )) {
          ForEach(LockArtStyle.allCases) { Text($0.title).tag($0) }
        } label: {
          SettingsLabel(L("Arte na tela de bloqueio"), "lock.iphone", SettingsTint.gray)
        }
      } header: {
        Text(L("Tela de bloqueio"))
      } footer: {
        Text(L("Com o celular bloqueado aparece o disco de vinil ou a fita K7 com a capa da música. No Automático, segue o estilo do Tocando agora."))
      }
      .listRowBackground(Theme.canvasRaised)

      Section {
        Toggle(isOn: $store.economyMode) {
          SettingsLabel(L("Modo economia"), "leaf", SettingsTint.green)
        }
      } header: {
        Text(L("Desempenho"))
      } footer: {
        Text(L("Menos quadros por segundo e efeitos mais leves: o celular esquenta menos e a bateria dura mais. Liga sozinho no Modo de Pouca Energia ou quando o aparelho está quente."))
      }
      .listRowBackground(Theme.canvasRaised)

      SettingsScrobbleSection()

      SettingsBackupSection()

      Section(L("Biblioteca")) {
        NavigationLink(value: LumeRoute.replay) {
          SettingsLabel(L("Lume Replay · Seu Resumo"), "sparkles", SettingsTint.pink)
        }
        NavigationLink(value: LumeRoute.importHub) {
          SettingsLabel(L("Importar músicas"), "square.and.arrow.down", SettingsTint.sky)
        }
        if store.followedArtists.isEmpty {
          LabeledContent {
            Text("0")
          } label: {
            SettingsLabel(L("Artistas seguidos"), "person.2", SettingsTint.lavender)
          }
        } else {
          NavigationLink(value: LumeRoute.artists(L("Artistas seguidos"), followedInfos)) {
            LabeledContent {
              Text("\(store.followedArtists.count)")
            } label: {
              SettingsLabel(L("Artistas seguidos"), "person.2", SettingsTint.lavender)
            }
          }
        }
      }
      .listRowBackground(Theme.canvasRaised)

      Section(L("Armazenamento & Offline")) {
        Toggle(isOn: $store.offlineMode) {
          SettingsLabel(L("Modo Offline"), "airplane.circle", SettingsTint.sky)
        }
        ReserveSetting()
        Toggle(isOn: $store.autoDownloadFavorites) {
          SettingsLabel(L("Baixar curtidas automaticamente"), "heart.circle", SettingsTint.pink)
        }
        NavigationLink(value: LumeRoute.downloads) {
          LabeledContent {
            Text(store.offlineStorageFormatted)
          } label: {
            SettingsLabel(L("Central de Downloads"), "arrow.down.circle", SettingsTint.mint)
          }
        }
        Button { confirmHistory=true } label: {
          SettingsLabel(L("Limpar histórico de reprodução"),"clock.arrow.circlepath",SettingsTint.red,titleColor:Theme.danger)
            .frame(maxWidth:.infinity,minHeight:44,alignment:.leading).contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        Button {
          Haptics.light()
          confirmClear = true
        } label: {
          SettingsLabel(L("Limpar cache de imagens e letras"), "trash", SettingsTint.red, titleColor: Theme.danger)
            .frame(maxWidth: .infinity, minHeight: 44, alignment: .leading)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
      }
      .listRowBackground(Theme.canvasRaised)

      Section {
        Button {
          guard !update.checking else { return }
          Haptics.light()
          Task {
            let outcome = await update.check(manual: true)
            switch outcome {
            case .found:
              Haptics.success()
            case .upToDate:
              app.showToast(L("Você já está na versão mais recente ({0})", AccessConfig.appVersion))
            case .offline:
              app.showToast(L("Sem conexão para verificar atualizações"))
            }
          }
        } label: {
          HStack {
            SettingsLabel(update.checking ? L("Verificando atualizações…") : L("Verificar atualizações"), "arrow.down.circle", SettingsTint.blue)
            Spacer()
            if update.checking {
              ProgressView().controlSize(.small)
            } else {
              Text(L("v{0}", AccessConfig.appVersion))
                .font(Theme.font(14))
                .foregroundStyle(Theme.secondary)
            }
          }
          .frame(maxWidth: .infinity, minHeight: 44, alignment: .leading)
          .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .disabled(update.checking)
        LabeledContent(L("Versão"), value: versionString)
        NavigationLink {
          TermsOfUseScreen()
        } label: {
          SettingsLabel(L("Termos de Uso e aviso legal"), "doc.text", SettingsTint.gray)
        }
        VStack(alignment: .leading, spacing: 6) {
          Text(Theme.credit)
            .font(Theme.font(14, .medium))
            .foregroundStyle(Theme.text)
          Text(L("Fontes: catálogos e bases de dados públicos de música e letras"))
            .font(Theme.font(12.5))
            .foregroundStyle(Theme.secondary)
        }
        .padding(.vertical, 2)
      } header: {
        Text(L("Sobre"))
      }
      .listRowBackground(Theme.canvasRaised)
    }
    .listStyle(.insetGrouped)
    .scrollContentBackground(.hidden)
    .lumeTabScroll()
    .background(Theme.canvas.ignoresSafeArea())
    .tint(Theme.accent)
    .lumeDetailChrome(title: L("Ajustes"))
    .confirmationDialog(L("Limpar histórico de reprodução"),isPresented:$confirmHistory,titleVisibility:.visible) {
      Button(L("Limpar"),role:.destructive) { store.clearListeningHistory() }
      Button(L("Cancelar"),role:.cancel) {}
    } message: { Text(L("Apagar músicas recentes e estatísticas desta conta em todos os dispositivos?")) }
    .confirmationDialog(L("Limpar cache?"), isPresented: $confirmClear, titleVisibility: .visible) {
      Button(L("Limpar cache"), role: .destructive) { clearCache() }
      Button(L("Cancelar"), role: .cancel) {}
    } message: {
      Text(L("Imagens e letras salvas serão apagadas e baixadas de novo quando precisar. Suas músicas baixadas não são afetadas."))
    }
  }

  private var followedInfos: [ArtistInfo] {
    store.followedArtists.map { ArtistInfo(id: "lib_" + $0, name: $0, pictureURL: "", deezerId: nil, fans: nil, rank: nil) }
  }

  private var versionString: String {
    let info = Bundle.main.infoDictionary
    let v = info?["CFBundleShortVersionString"] as? String
    let b = info?["CFBundleVersion"] as? String
    if let v, let b { return "\(v) (\(b))" }
    return "5.3.1 (22)"
  }

  private func clearCache() {
    URLCache.shared.removeAllCachedResponses()
    BlurredArtworkCache.clear()
    Task { await ImagePipeline.shared.clearCache() }
    if let caches = FileManager.default.urls(for: .cachesDirectory, in: .userDomainMask).first {
      try? FileManager.default.removeItem(at: caches.appendingPathComponent("LumeMusicLyrics", isDirectory: true))
    }
    Haptics.success()
    app.showToast(L("Cache limpo"))
  }
}

// MARK: - Conta numa linha só

/// Linha-cartão compacta do acesso: abre a subtela com o `AccessStatusCard` completo.
private struct AccessSummaryRow: View {
  @ObservedObject private var access = AccessService.shared

  private var valid: Bool {
    guard access.gateEnabled, let i = access.info, access.lockedMessage == nil else { return false }
    return i.stillValid
  }

  private var title: String {
    guard let i = access.info else { return L("Seu acesso") }
    if access.lockedMessage != nil { return L("Acesso interrompido") }
    if i.lifetime { return L("Lume Vitalício") }
    if let d = i.expiresDate {
      guard d > Date() else { return L("Venceu em {0}", AccessService.shortDate(d)) }
      let n = i.daysLeft ?? 0
      return n == 1 ? L("Grátis · falta 1 dia") : L("Grátis · faltam {0} dias", n)
    }
    return L("Ativo")
  }

  private var subtitle: String {
    if let i = access.info, i.lifetime { return L("Código {0} · PIN, transferir, restaurar", i.maskedCode) }
    return L("Código, PIN, transferir e restaurar")
  }

  var body: some View {
    NavigationLink {
      AccessDetailScreen()
    } label: {
      HStack(spacing: 13) {
        Image(systemName: access.info?.lifetime == true ? "infinity" : "key.fill")
          .font(.system(size: 20, weight: .bold))
          .foregroundStyle(Theme.onPrism)
          .frame(width: 46, height: 46)
          .background(Circle().fill(Theme.prismDiagonal))
        VStack(alignment: .leading, spacing: 2) {
          HStack(spacing: 7) {
            Text(title)
              .font(Theme.font(17, .bold))
              .foregroundStyle(Theme.text)
              .lineLimit(1)
              .minimumScaleFactor(0.8)
            if valid && access.info?.lifetime == true {
              Text(L("ATIVO"))
                .font(Theme.font(11.5, .bold))
                .foregroundStyle(SettingsTint.green)
                .padding(.horizontal, 7)
                .padding(.vertical, 2)
                .background(RoundedRectangle(cornerRadius: 6, style: .continuous).fill(SettingsTint.green.opacity(0.14)))
                .fixedSize()
            }
          }
          Text(subtitle)
            .font(Theme.font(13))
            .foregroundStyle(Theme.secondary)
            .lineLimit(1)
            .minimumScaleFactor(0.85)
        }
      }
      .padding(.vertical, 4)
    }
  }
}

/// Subtela "Seu acesso": o cartão completo de sempre (código, PIN, transferir, restaurar).
private struct AccessDetailScreen: View {
  var body: some View {
    LumeScroll {
      VStack(alignment: .leading, spacing: 18) {
        LumeLargeTitle(L("Seu acesso"))
        AccessStatusCard()
          .padding(.horizontal, 20)
      }
      .padding(.top, 2)
      .padding(.bottom, 24)
    }
    .lumeTabScroll()
    .background(Theme.canvas.ignoresSafeArea())
    .lumeDetailChrome(title: L("Seu acesso"))
  }
}

/// Subtela "Estilo do player": as miniaturas de sempre.
private struct PlayerStyleScreen: View {
  @ObservedObject private var store = LibraryStore.shared
  var body: some View {
    List {
      Section {
        LumeLargeTitle(L("Estilo do player"))
          .listRowInsets(EdgeInsets())
          .listRowBackground(Color.clear)
          .listRowSeparator(.hidden)
          .id(LumeScrollTop.anchorId)
      }
      Section {
        ForEach(PlayerStage.options, id: \.0) { item in
          Button { store.selectStage(item.0) } label: {
            HStack {
              Text(L(item.1)).foregroundStyle(Theme.text)
              Spacer()
              if (store.stage?.mode ?? 1) == item.0 { Image(systemName:"checkmark") }
            }
          }
        }
      } footer: {
        Text(L("Escolha como a capa aparece na tela de reprodução."))
      }
    }
    .listStyle(.insetGrouped)
    .scrollContentBackground(.hidden)
    .lumeTabScroll()
    .background(Theme.canvas.ignoresSafeArea())
    .tint(Theme.accent)
    .lumeDetailChrome(title: L("Estilo do player"))
  }
}

// MARK: - Seletor visual do estilo do Tocando agora

struct PlayerStylePicker: View {
  @ObservedObject private var app = AppModel.shared
  @ObservedObject private var player = AudioPlayer.shared
  @ObservedObject private var store = LibraryStore.shared

  var body: some View {
    ScrollView(.horizontal, showsIndicators: false) {
      HStack(spacing: 12) {
        ForEach(PlayerStyleOption.all) { option in
          card(option)
        }
      }
      .padding(.horizontal, 20)
      .padding(.vertical, 8)
      .environment(\.lumeFlatGlass, true)   // 5 cartões numa lista rolando: superfície leve em vez de 5 vidros
    }
    .scrollClipDisabled()
  }

  private func card(_ option: PlayerStyleOption) -> some View {
    let selected = app.playerStyle == option.style
    let shape = RoundedRectangle(cornerRadius: 22, style: .continuous)
    return Button {
      Haptics.selection()
      withAnimation(.spring(response: 0.3, dampingFraction: 0.8)) { app.playerStyle = option.style }
    } label: {
      VStack(spacing: 6) {
        preview(option.style)
          .frame(width: 116, height: 92)
          .clipped()
        VStack(spacing: 2) {
          Text(L(option.title))
            .font(Theme.font(13, .semibold))
            .foregroundStyle(Theme.text)
            .lineLimit(1)
          Text(L(option.subtitle))
            .font(Theme.font(10.5))
            .foregroundStyle(Theme.secondary)
            .multilineTextAlignment(.center)
            .lineLimit(2)
            .minimumScaleFactor(0.9)
        }
        .frame(maxWidth: .infinity)
      }
      .padding(.horizontal, 8)
      .padding(.vertical, 10)
      .frame(width: 132, height: 168)
      .glass(22)
      .overlay {
        if selected {
          shape.strokeBorder(Theme.prismDiagonal, lineWidth: 2)
        }
      }
      .overlay(alignment: .topTrailing) {
        if selected {
          Image(systemName: "checkmark.circle.fill")
            .font(.system(size: 19))
            .symbolRenderingMode(.palette)
            .foregroundStyle(Theme.onPrism, Theme.rose)
            .background(Circle().fill(.white).padding(3))
            .padding(8)
            .transition(.scale.combined(with: .opacity))
        }
      }
      .contentShape(shape)
    }
    .buttonStyle(PressableStyle(scale: 0.96))
    .accessibilityLabel(L(option.title))
    .accessibilityAddTraits(selected ? [.isSelected] : [])
  }

  @ViewBuilder
  private func preview(_ style: PlayerSurfaceTab) -> some View {
    let art = player.currentArtwork
    switch style {
    case .artwork, .lyrics:
      ZStack {
        if art.isEmpty {
          RoundedRectangle(cornerRadius: 12, style: .continuous).fill(Theme.prismDiagonal)
        } else {
          ArtworkImage(url: art, cornerRadius: 12, maxPixel: 300)
        }
      }
      .frame(width: 84, height: 84)
      .overlay(RoundedRectangle(cornerRadius: 12, style: .continuous).stroke(Theme.hairline, lineWidth: 0.5))
      .lumeShadow(8, y: 5, opacity: 0.6)
    case .vinyl:
      RecordDisc(side: 120, artworkURL: art, edition: store.vinylEdition)
        .frame(width: 120, height: 120)
        .scaleEffect(0.78)
        .frame(width: 96, height: 92)
    case .cassette:
      CassetteTape(width: 116, title: "Lume", artist: "Mix", artworkURL: art, sideB: false, progress: 0.35, seconds: 200, style: store.cassetteStyle)
    case .waves:
      WavesPreview()
        .frame(width: 112, height: 84)
    }
  }
}

/// Mini prévia estática do visualizador "Ondas 3D".
private struct WavesPreview: View {
  var body: some View {
    Canvas { ctx, size in
      let lines = 6
      let gradient = Gradient(colors: Theme.prismColors)
      for i in 0..<lines {
        let t = CGFloat(i) / CGFloat(lines - 1)
        let baseY = size.height * (0.22 + 0.62 * t)
        let amp = size.height * (0.05 + 0.13 * (1 - abs(t - 0.45)))
        var path = Path()
        let steps = 56
        for s in 0...steps {
          let x = size.width * CGFloat(s) / CGFloat(steps)
          let nx = CGFloat(s) / CGFloat(steps)
          let envelope = sin(nx * .pi)
          let y = baseY - amp * envelope * sin(nx * .pi * 3.2 + t * 2.4)
          if s == 0 { path.move(to: CGPoint(x: x, y: y)) } else { path.addLine(to: CGPoint(x: x, y: y)) }
        }
        ctx.opacity = 0.45 + 0.55 * Double(t)
        ctx.stroke(
          path,
          with: .linearGradient(gradient, startPoint: CGPoint(x: 0, y: 0), endPoint: CGPoint(x: size.width, y: 0)),
          style: StrokeStyle(lineWidth: 1.6, lineCap: .round, lineJoin: .round)
        )
      }
    }
    .accessibilityHidden(true)
  }
}
