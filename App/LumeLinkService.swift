import AVFoundation
import SwiftUI
import UIKit

// MARK: - Lume Link (6.5): Pareamento por QR Code para Windows & Android TV / Fire Stick

/// Dados lidos do QR Code gerado pelo Lume Music Windows ou Android TV.
struct LumeLinkTarget: Equatable {
  let host: String
  let port: Int
  let token: String
  let deviceName: String
  let platform: String // "windows" | "tv" | "android"

  static func parse(_ raw: String) -> LumeLinkTarget? {
    let trimmed = raw.trimmingCharacters(in: .whitespacesAndNewlines)
    guard let url = URL(string: trimmed),
          url.scheme?.lowercased() == "lumelink",
          let comps = URLComponents(url: url, resolvingAgainstBaseURL: false),
          let items = comps.queryItems else { return nil }
    func q(_ name: String) -> String? { items.first(where: { $0.name == name })?.value }
    guard let host = q("host"), !host.isEmpty,
          let portStr = q("port"), let port = Int(portStr), port > 0 && port < 65536,
          let token = q("token"), !token.isEmpty else { return nil }
    let name = q("name") ?? (q("platform") == "windows" ? "Lume Music Windows" : "Lume Music TV")
    let platform = q("platform") ?? "windows"
    return LumeLinkTarget(host: host, port: port, token: token, deviceName: name, platform: platform)
  }
}

/// Snapshot completo da conta + reprodução ao vivo transferido pelo Lume Link (JSON compatível com iOS, Android, TV e Windows).
struct LumeLinkPayload: Codable {
  struct AccessTransfer: Codable {
    var lifetimeCode: String?
    var lifetimeOrder: String?
    var token: String?
    var plan: String?
    var isLifetime: Bool
    var hasAccess: Bool
    var deviceId: String
  }
  /// DTO compatível com Windows (Go) e Fire Stick / Android TV (Kotlin): datas em epoch ms inteiros!
  struct PlaylistTransfer: Codable {
    var id: String
    var name: String
    var subtitle: String
    var artworkURL: String
    var trackIds: [String]
    var sourceBadge: String
    var createdAt: Int64
    var updatedAt: Int64

    init(from p: MusicPlaylist) {
      self.id = p.id
      self.name = p.name
      self.subtitle = p.subtitle
      self.artworkURL = p.artworkURL
      self.trackIds = p.trackIds
      self.sourceBadge = p.sourceBadge
      self.createdAt = Int64(p.createdAt.timeIntervalSince1970 * 1000.0)
      self.updatedAt = Int64((p.updatedAt ?? p.createdAt).timeIntervalSince1970 * 1000.0)
    }
  }
  struct PreferencesTransfer: Codable {
    var crossfadeSeconds: Double
    var soundProfile: String
    var customEQGains: [Float]
    var turntableFinish: String
    var vinylEdition: String
    var turntable3D: Bool
    var cassetteStyle: String
    var visualizerStyle: String
    var economyMode: Bool
    var language: String
    var region: String
  }
  struct PlaybackTransfer: Codable {
    var currentTrack: Track?
    var queue: [Track]
    var currentIndex: Int
    var currentTime: Double
    var isPlaying: Bool
    var shuffleEnabled: Bool
    var repeatMode: String
    var contextTitle: String
  }

  var version: Int = 1
  var sentAt: Double
  var sourceDevice: String
  var userName: String
  var access: AccessTransfer
  var favorites: [Track]
  var recentTracks: [Track]
  var playlists: [PlaylistTransfer]
  var followedArtists: [String]
  var savedAlbums: [AlbumShowcase]
  var playCounts: [String: Int]
  var playedFingerprints: [String]
  var onboardingGenres: [String]
  var totalListeningSeconds: Double
  var preferences: PreferencesTransfer
  var playback: PlaybackTransfer
}

@MainActor
final class LumeLinkSender: ObservableObject {
  static let shared = LumeLinkSender()

  @Published var busy = false
  @Published var statusMessage: String?
  @Published var errorMessage: String?

  private init() {}

  func buildPayload() -> LumeLinkPayload {
    let store = LibraryStore.shared
    let player = AudioPlayer.shared
    let access = AccessService.shared

    let favTracks = store.favoriteIds.compactMap { store.tracksById[$0] }
    let recTracks = store.recentIds.prefix(80).compactMap { store.tracksById[$0] }
    let queueSlice = Array(player.queue.prefix(60))
    let clampedIndex = min(max(0, player.currentIndex), max(0, queueSlice.count - 1))

    return LumeLinkPayload(
      sentAt: Date().timeIntervalSince1970,
      sourceDevice: UIDevice.current.name,
      userName: store.userName,
      access: LumeLinkPayload.AccessTransfer(
        lifetimeCode: access.lifetimeCode,
        lifetimeOrder: access.lifetimeOrder,
        token: access.token,
        plan: access.isLifetime ? "Vitalício" : nil,
        isLifetime: access.isLifetime,
        hasAccess: !access.needsCode || access.hasValidAccess || access.isLifetime || access.token != nil,
        deviceId: access.deviceId
      ),
      favorites: favTracks,
      recentTracks: recTracks,
      playlists: store.playlists.map { LumeLinkPayload.PlaylistTransfer(from: $0) },
      followedArtists: store.followedArtists,
      savedAlbums: store.savedAlbums,
      playCounts: store.playCounts,
      playedFingerprints: LumeDNAEngine.shared.exportFingerprints(),
      onboardingGenres: (UserDefaults.standard.array(forKey: "lume.onboarding.genres") as? [String]) ?? [],
      totalListeningSeconds: store.totalListeningSeconds,
      preferences: .init(
        crossfadeSeconds: store.crossfadeSeconds,
        soundProfile: store.soundProfile.rawValue,
        customEQGains: store.customEQGains,
        turntableFinish: store.turntableFinish.rawValue,
        vinylEdition: store.vinylEdition.rawValue,
        turntable3D: store.turntable3D,
        cassetteStyle: store.cassetteStyle.rawValue,
        visualizerStyle: store.visualizerStyle.rawValue,
        economyMode: store.economyMode,
        language: LanguageManager.shared.resolvedCode,
        region: RegionService.current
      ),
      playback: .init(
        currentTrack: player.currentTrack,
        queue: queueSlice,
        currentIndex: clampedIndex,
        currentTime: PlaybackClock.shared.currentTime,
        isPlaying: player.isPlaying,
        shuffleEnabled: player.shuffleEnabled,
        repeatMode: player.repeatMode.rawValue,
        contextTitle: player.contextTitle
      )
    )
  }

  func pair(with target: LumeLinkTarget) async -> Bool {
    guard !busy else { return false }
    busy = true
    errorMessage = nil
    statusMessage = L("Conectando a {0}…", target.deviceName)
    defer { busy = false }

    guard let url = URL(string: "http://\(target.host):\(target.port)/lume-link/pair?token=\(target.token)") else {
      errorMessage = L("Endereço de pareamento inválido.")
      return false
    }

    do {
      let payload = buildPayload()
      let data = try JSONEncoder().encode(payload)

      // Sessão efêmera sem cache/keep-alive antigo para suportar múltiplos pareamentos (Windows + Fire Stick + TVs) em sequência!
      let cfg = URLSessionConfiguration.ephemeral
      cfg.timeoutIntervalForRequest = 20
      cfg.timeoutIntervalForResource = 25
      cfg.waitsForConnectivity = false
      let session = URLSession(configuration: cfg)
      defer { session.invalidateAndCancel() }

      var req = URLRequest(url: url, timeoutInterval: 20)
      req.httpMethod = "POST"
      req.setValue("application/json; charset=utf-8", forHTTPHeaderField: "Content-Type")
      req.setValue(target.token, forHTTPHeaderField: "X-Lume-Token")
      req.setValue("close", forHTTPHeaderField: "Connection")
      req.httpBody = data

      var lastError: Error?
      for attempt in 1...2 {
        do {
          let (respData, resp) = try await session.data(for: req)
          guard let http = resp as? HTTPURLResponse else {
            throw URLError(.badServerResponse)
          }
          if (200..<300).contains(http.statusCode) {
            Haptics.success()
            statusMessage = L("Conta e reprodução enviadas para {0}!", target.deviceName)
            return true
          }
          let msg = String(data: respData, encoding: .utf8)?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
          errorMessage = msg.isEmpty ? L("Não foi possível conectar ({0}). Verifique se os dois aparelhos estão no mesmo Wi-Fi.", http.statusCode) : msg
          return false
        } catch {
          lastError = error
          if attempt < 2 {
            try? await Task.sleep(nanoseconds: 450_000_000)
          }
        }
      }
      let detail = (lastError as NSError?)?.localizedDescription ?? ""
      errorMessage = detail.isEmpty
        ? L("Sem resposta de {0}. Confira se ambos estão na mesma rede Wi-Fi.", target.deviceName)
        : L("Sem resposta de {0} ({1}). Confira se ambos estão na mesma rede Wi-Fi.", target.deviceName, detail)
      return false
    } catch {
      errorMessage = L("Erro ao preparar dados da conta: {0}", error.localizedDescription)
      return false
    }
  }
}

// MARK: - Scanner de Câmera QR Code (AVFoundation)

struct LumeLinkScannerSheet: View {
  @Environment(\.dismiss) private var dismiss
  @ObservedObject private var sender = LumeLinkSender.shared
  @State private var detected: LumeLinkTarget?
  @State private var manualText = ""
  @State private var showManual = false
  @State private var cameraDenied = false
  @State private var pairedOK = false

  var body: some View {
    NavigationStack {
      ZStack {
        Theme.canvas.ignoresSafeArea()
        VStack(spacing: 18) {
          if pairedOK {
            VStack(spacing: 14) {
              Image(systemName: "checkmark.circle.fill")
                .font(.system(size: 64))
                .foregroundStyle(Theme.mint)
              Text(L("Conectado com sucesso!"))
                .font(Theme.font(24, .bold))
                .foregroundStyle(Theme.text)
              if let msg = sender.statusMessage {
                Text(msg)
                  .font(Theme.font(15))
                  .foregroundStyle(Theme.secondary)
                  .multilineTextAlignment(.center)
              }
              PrismButton(title: L("Concluir")) { dismiss() }
                .padding(.top, 10)
            }
            .padding(28)
          } else if let target = detected {
            confirmCard(target)
          } else if showManual || cameraDenied {
            manualEntryView
          } else {
            cameraScannerView
          }
        }
        .padding(.horizontal, 20)
        .padding(.bottom, 20)
      }
      .navigationTitle(L("Conectar TV ou Windows"))
      .navigationBarTitleDisplayMode(.inline)
      .toolbar {
        ToolbarItem(placement: .topBarLeading) {
          Button(L("Fechar")) { dismiss() }
        }
        if !pairedOK && detected == nil {
          ToolbarItem(placement: .topBarTrailing) {
            Button(showManual ? L("Câmera") : L("Digitar código")) {
              withAnimation { showManual.toggle() }
            }
          }
        }
      }
    }
  }

  private var cameraScannerView: some View {
    VStack(spacing: 16) {
      ZStack {
        QRScannerCameraView(
          onCode: { code in
            if let t = LumeLinkTarget.parse(code) {
              Haptics.success()
              withAnimation { detected = t }
            }
          },
          onDenied: { cameraDenied = true }
        )
        .clipShape(RoundedRectangle(cornerRadius: 28, style: .continuous))
        .overlay(
          RoundedRectangle(cornerRadius: 28, style: .continuous)
            .stroke(Theme.prismDiagonal, lineWidth: 2.5)
        )
        RoundedRectangle(cornerRadius: 18, style: .continuous)
          .stroke(Color.white.opacity(0.85), style: StrokeStyle(lineWidth: 2.5, dash: [18, 12]))
          .frame(width: 220, height: 220)
      }
      .frame(maxWidth: .infinity)
      .frame(height: 360)

      VStack(spacing: 6) {
        Text(L("Aponte para o QR Code na tela"))
          .font(Theme.font(18, .bold))
          .foregroundStyle(Theme.text)
        Text(L("Abra o Lume Music no Windows ou na sua TV Android / Fire Stick e escaneie o QR Code. Toda a sua conta, biblioteca e a música atual vão direto para lá."))
          .font(Theme.font(13.5))
          .foregroundStyle(Theme.secondary)
          .multilineTextAlignment(.center)
      }
      Spacer(minLength: 0)
    }
  }

  private func confirmCard(_ target: LumeLinkTarget) -> some View {
    VStack(spacing: 18) {
      Image(systemName: target.platform == "windows" ? "desktopcomputer" : "tv")
        .font(.system(size: 52, weight: .semibold))
        .foregroundStyle(Theme.prismDiagonal)
        .padding(.top, 18)

      Text(target.deviceName)
        .font(Theme.font(24, .bold))
        .foregroundStyle(Theme.text)

      Text(L("Enviar sua conta, biblioteca, playlists, histórico do Lume DNA e o que está tocando agora para este aparelho?"))
        .font(Theme.font(14.5))
        .foregroundStyle(Theme.secondary)
        .multilineTextAlignment(.center)

      if let err = sender.errorMessage {
        Text(err)
          .font(Theme.font(13, .medium))
          .foregroundStyle(Color.red)
          .multilineTextAlignment(.center)
      }

      if sender.busy {
        ProgressView(sender.statusMessage ?? L("Enviando…"))
          .padding(.vertical, 8)
      } else {
        PrismButton(title: L("Conectar e sincronizar"), systemImage: "qrcode.viewfinder") {
          Task {
            if await sender.pair(with: target) {
              withAnimation { pairedOK = true }
            }
          }
        }
        GlassButton(title: L("Escanear outro")) {
          sender.errorMessage = nil
          withAnimation { detected = nil }
        }
      }
      Spacer(minLength: 0)
    }
  }

  private var manualEntryView: some View {
    VStack(spacing: 16) {
      Image(systemName: "keyboard")
        .font(.system(size: 42))
        .foregroundStyle(Theme.accent)
        .padding(.top, 20)
      Text(L("Conectar por endereço manual"))
        .font(Theme.font(20, .bold))
        .foregroundStyle(Theme.text)
      Text(L("Cole o link `lumelink://...` ou digite IP:porta e código mostrados na tela do Windows ou TV."))
        .font(Theme.font(13.5))
        .foregroundStyle(Theme.secondary)
        .multilineTextAlignment(.center)

      TextField("lumelink://pair?host=192.168...", text: $manualText)
        .textInputAutocapitalization(.never)
        .autocorrectionDisabled()
        .padding(14)
        .background(RoundedRectangle(cornerRadius: 14, style: .continuous).fill(Theme.fill))

      if let err = sender.errorMessage {
        Text(err).font(Theme.font(13)).foregroundStyle(.red)
      }

      PrismButton(title: L("Continuar")) {
        if let t = LumeLinkTarget.parse(manualText) {
          sender.errorMessage = nil
          withAnimation { detected = t }
        } else {
          sender.errorMessage = L("Código inválido. Escaneie o QR Code ou cole o link completo.")
        }
      }
      Spacer(minLength: 0)
    }
  }
}

/// Wrapper UIKit leve para `AVCaptureSession` focado exclusivamente em leitura instantânea de QR Code.
private struct QRScannerCameraView: UIViewControllerRepresentable {
  let onCode: (String) -> Void
  let onDenied: () -> Void

  func makeUIViewController(context: Context) -> QRScannerVC {
    let vc = QRScannerVC()
    vc.onCode = onCode
    vc.onDenied = onDenied
    return vc
  }

  func updateUIViewController(_ uiViewController: QRScannerVC, context: Context) {}

  final class QRScannerVC: UIViewController, AVCaptureMetadataOutputObjectsDelegate {
    var onCode: ((String) -> Void)?
    var onDenied: (() -> Void)?
    private let session = AVCaptureSession()
    private var preview: AVCaptureVideoPreviewLayer?
    private var fired = false

    override func viewDidLoad() {
      super.viewDidLoad()
      view.backgroundColor = .black
      switch AVCaptureDevice.authorizationStatus(for: .video) {
      case .authorized:
        setupCamera()
      case .notDetermined:
        AVCaptureDevice.requestAccess(for: .video) { [weak self] ok in
          DispatchQueue.main.async {
            if ok { self?.setupCamera() } else { self?.onDenied?() }
          }
        }
      default:
        DispatchQueue.main.async { [weak self] in self?.onDenied?() }
      }
    }

    private func setupCamera() {
      guard let device = AVCaptureDevice.default(.builtInWideAngleCamera, for: .video, position: .back)
              ?? AVCaptureDevice.default(for: .video),
            let input = try? AVCaptureDeviceInput(device: device) else {
        onDenied?()
        return
      }
      session.beginConfiguration()
      if session.canSetSessionPreset(.high) { session.sessionPreset = .high }
      guard session.canAddInput(input) else {
        session.commitConfiguration()
        onDenied?()
        return
      }
      session.addInput(input)
      let output = AVCaptureMetadataOutput()
      guard session.canAddOutput(output) else {
        session.commitConfiguration()
        return
      }
      session.addOutput(output)
      output.setMetadataObjectsDelegate(self, queue: .main)
      if output.availableMetadataObjectTypes.contains(.qr) {
        output.metadataObjectTypes = [.qr]
      }
      session.commitConfiguration()

      let layer = AVCaptureVideoPreviewLayer(session: session)
      layer.videoGravity = .resizeAspectFill
      layer.frame = view.bounds
      view.layer.insertSublayer(layer, at: 0)
      preview = layer

      DispatchQueue.global(qos: .userInitiated).async { [weak self] in
        self?.session.startRunning()
      }
    }

    override func viewDidAppear(_ animated: Bool) {
      super.viewDidAppear(animated)
      preview?.frame = view.bounds
      if preview != nil && !session.isRunning && !fired {
        DispatchQueue.global(qos: .userInitiated).async { [weak self] in
          self?.session.startRunning()
        }
      }
    }

    override func viewDidLayoutSubviews() {
      super.viewDidLayoutSubviews()
      CATransaction.begin()
      CATransaction.setDisableActions(true)
      preview?.frame = view.bounds
      CATransaction.commit()
    }

    override func viewWillDisappear(_ animated: Bool) {
      super.viewWillDisappear(animated)
      if session.isRunning {
        DispatchQueue.global(qos: .utility).async { [weak self] in
          self?.session.stopRunning()
        }
      }
    }

    func metadataOutput(_ output: AVCaptureMetadataOutput, didOutput metadataObjects: [AVMetadataObject], from connection: AVCaptureConnection) {
      guard !fired,
            let obj = metadataObjects.first as? AVMetadataMachineReadableCodeObject,
            let str = obj.stringValue,
            str.lowercased().hasPrefix("lumelink://") else { return }
      fired = true
      session.stopRunning()
      onCode?(str)
    }
  }
}
