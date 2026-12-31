import SwiftUI

@main
struct LumeMusicApp: App {
  /// Controla a orientação do app (só retrato; o Cover Flow libera paisagem). Ver OrientationKit.swift.
  @UIApplicationDelegateAdaptor(OrientationAppDelegate.self) private var orientationDelegate
  @State private var showOnboarding = !Onboarding.isDone && !ProcessInfo.processInfo.arguments.contains("-LMDebugCarMode") || Onboarding.debugForced
  @State private var showIntro = LibraryStore.shared.introEnabled && Onboarding.isDone && !Onboarding.debugForced && !ProcessInfo.processInfo.arguments.contains("-LMDebugCarMode")
  @State private var invitation:PlaylistInvitation?
  @StateObject private var access = AccessService.shared
  @StateObject private var popups = Popups.shared
  @StateObject private var lang = LanguageManager.shared
  @Environment(\.scenePhase) private var scenePhase
  @AppStorage("lume.appearance") private var appearance = "system"

  var body: some Scene {
    WindowGroup {
      let needsCode = access.needsCode
      ZStack {
        // .id(idioma): a interface inteira se redesenha na troca (abaixo do estado da abertura/onboarding, que não reinicia).
        RootView()
          .id(lang.resolvedCode)

        // Modo Carro em camada direta (isolado para que mudanças de aba/toast em AppModel não reavaliem o WindowGroup).
        CarModeHostLayer()
          .zIndex(85)

        // Código de acesso: usuário que perdeu o acesso (ou sem código) vê a tela de código; a biblioteca fica intacta.
        if !showOnboarding && needsCode && !ProcessInfo.processInfo.arguments.contains("-LMDebugCarMode") {
          AccessGateView()
            .zIndex(90)
            .transition(.opacity)
        }

        if showOnboarding {
          OnboardingView {
            withAnimation(.easeOut(duration: 0.2)) { showOnboarding = false }
            access.onboardingFinished()
          }
          .zIndex(110)
          .transition(.opacity)
        } else if showIntro {
          IntroView {
            withAnimation(.easeOut(duration: 0.25)) { showIntro = false }
          }
          .zIndex(100)
          .transition(.opacity)
        }

        // Pop-ups de vidro: boas-vindas, pagamento confirmado, PIN, transferência e nova versão.
        PopupHost(blocked: showOnboarding || showIntro || needsCode)
          .zIndex(200)
      }
      .sheet(isPresented: $popups.showUpgrade) { UpgradeView() }
      .sheet(item:Binding(get:{ (needsCode || showOnboarding || showIntro || popups.showUpgrade) ? nil : invitation },
                          set:{ invitation=$0 })) { value in ReceivePlaylistSheet(invitation:value) }
      .task(id:scenePhase) {
        guard scenePhase == .active else { return }
        await CloudLibrary.shared.monitor()
      }
      .onChange(of:access.info,initial:true) { _,_ in
        if access.prepareLibrary() { CloudLibrary.shared.changed() }
      }
      .onReceive(NotificationCenter.default.publisher(for:.lumeLifetimeAdopted)) { _ in CloudLibrary.shared.changed() }
      .background(Theme.canvas.ignoresSafeArea())
      .preferredColorScheme(scheme)
      .environment(\.locale, lang.locale)
      .environment(\.layoutDirection, lang.layoutDirection)
      .animation(.easeInOut(duration: 0.3), value: needsCode)
      .task(id: scenePhase) {
        guard scenePhase == .active else { return }
        await LumeLinkSender.shared.monitor()
      }
      .task(id: scenePhase) {
        guard scenePhase == .active else { return }
        while !Task.isCancelled {
          await LumeLinkSender.shared.syncActions()
          try? await Task.sleep(for:.seconds(10))
        }
      }
      .task(id: scenePhase) {
        guard scenePhase == .active else { return }
        while !Task.isCancelled {
          await LumeLinkSender.shared.syncStage()
          try? await Task.sleep(for:.seconds(45))
        }
      }
      .task {
        LumeExtras.start()
        OfflineReserve.shared.start()
        AudioRouteManager.shared.start()
        LumeTextures.shared.prewarmInBackground()
        access.startMonitoring()
        UpdateService.shared.start()
        if Onboarding.isDone && !Onboarding.debugForced { await access.ensureConfig(); await access.ensureTrialIfNeeded() }
        LumeExtras.accessReady()
        if ProcessInfo.processInfo.arguments.contains("-LMSelfTest") { await AccessSelfTest.run() }
      }
      .onChange(of: scenePhase) { _, phase in
        PerfGovernor.shared.syncScenePhase(phase)
        if phase == .background { PurchaseService.shared.checkoutBackground(); CloudLibrary.shared.onBackground() }
        if phase == .active {
          OfflineReserve.shared.refresh()
          Task { await UpdateService.shared.checkWhenActive() }
          Task {
            await access.checkIfDue()
            if Onboarding.isDone { await access.ensureTrialIfNeeded() }
          }
        }
      }
      .onReceive(NotificationCenter.default.publisher(for: Onboarding.reopenNotification)) { _ in
        showIntro = false
        withAnimation(.easeInOut(duration: 0.3)) { showOnboarding = true }
      }
      .onOpenURL { url in
        guard url.scheme?.lowercased() == "lumemusic" else { return }
        // Returning from the checkout cannot approve a payment or open the player.
        if url.host?.lowercased()=="checkout-ready" { PurchaseService.shared.checkoutReturned(url.fragment); return }
        if url.host?.lowercased()=="playlist" {
          invitation=PlaylistInvitation(raw:url.absoluteString)
          return
        }
        if let shared = QueueShareCodec.decode(url: url), let first = shared.tracks.first {
          for tr in shared.tracks { LibraryStore.shared.register(tr) }
          AudioPlayer.shared.play(first, in: shared.tracks, context: shared.name)
          AppModel.shared.showPlayer = true
          AppModel.shared.showToast(L("Fila “{0}” carregada ({1} músicas)", shared.name, shared.tracks.count))
          return
        }
        if AudioPlayer.shared.currentTrack != nil {
          AppModel.shared.showPlayer = true
        }
      }
    }
  }

  private var scheme: ColorScheme? {
    switch appearance {
    case "light": return .light
    case "dark": return .dark
    default: return nil
    }
  }
}

private struct CarModeHostLayer: View {
  @ObservedObject private var app = AppModel.shared
  var body: some View {
    if app.showCarMode {
      CarModeView()
        .transition(.opacity)
    }
  }
}
