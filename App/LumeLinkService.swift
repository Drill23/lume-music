import AVFoundation
import SwiftUI
import UIKit

// MARK: - Lume Link (6.5): Pareamento por QR Code para Windows & Android TV / Fire Stick

/// Dados lidos do QR Code ou digitados manualmente para conectar ao Lume Music Windows ou Android TV.
struct LumeLinkTarget: Equatable {
  let host: String
  let port: Int
  let token: String
  let deviceName: String
  let platform: String // "windows" | "tv" | "android"
  let hosts: [String]

  var candidateHosts: [String] {
    var out: [String] = []
    for h in [host] + hosts {
      let clean = h.trimmingCharacters(in: .whitespacesAndNewlines)
      if !clean.isEmpty && !out.contains(clean) { out.append(clean) }
    }
    return out
  }

  static func parse(_ raw: String) -> LumeLinkTarget? {
    let trimmed = raw.trimmingCharacters(in: .whitespacesAndNewlines)
    guard !trimmed.isEmpty else { return nil }
    if let url = URL(string: trimmed),
       url.scheme?.lowercased() == "lumelink",
       let comps = URLComponents(url: url, resolvingAgainstBaseURL: false),
       let items = comps.queryItems {
      func q(_ name: String) -> String? { items.first(where: { $0.name == name })?.value }
      guard let host = q("host")?.trimmingCharacters(in: .whitespacesAndNewlines), !host.isEmpty,
            let portStr = q("port"), let port = Int(portStr), port > 0 && port < 65536,
            let token = q("token")?.trimmingCharacters(in: .whitespacesAndNewlines), !token.isEmpty else { return nil }
      let platform = q("platform") ?? "windows"
      let rawName = (q("name") ?? (platform == "windows" ? "Lume Music Windows" : "Lume Music TV"))
        .replacingOccurrences(of: "+", with: " ")
      let extraHosts = (q("hosts") ?? "")
        .split(separator: ",")
        .map { $0.trimmingCharacters(in: .whitespacesAndNewlines) }
        .filter { !$0.isEmpty }
      return LumeLinkTarget(host: host, port: port, token: token, deviceName: rawName, platform: platform, hosts: extraHosts)
    }

    // Entrada manual: "192.168.1.50:49821 ABCDEF123456" ou "192.168.1.50 49821 ABCDEF123456"
    let tokens = trimmed
      .replacingOccurrences(of: "|", with: " ")
      .replacingOccurrences(of: ",", with: " ")
      .split(whereSeparator: { $0.isWhitespace })
      .map(String.init)
    if tokens.count >= 2, tokens[0].contains(":") {
      let hp = tokens[0].split(separator: ":", maxSplits: 1).map(String.init)
      if hp.count == 2, let port = Int(hp[1]), port > 0 && port < 65536, !hp[0].isEmpty, !tokens[1].isEmpty {
        return LumeLinkTarget(host: hp[0], port: port, token: tokens[1].uppercased(), deviceName: "Lume Music TV", platform: "tv", hosts: [])
      }
    } else if tokens.count >= 3, let port = Int(tokens[1]), port > 0 && port < 65536, !tokens[0].isEmpty, !tokens[2].isEmpty {
      return LumeLinkTarget(host: tokens[0], port: port, token: tokens[2].uppercased(), deviceName: "Lume Music TV", platform: "tv", hosts: [])
    }
    return nil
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
  /// Todas as faixas referenciadas pelas playlists e histórico de plays (sem isso, playlists importadas chegavam zeradas no Windows/TV!).
  var playlistTracks: [Track] = []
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
    let recTracks = store.recentIds.prefix(120).compactMap { store.tracksById[$0] }
    let queueSlice = Array(player.queue.prefix(60))
    let clampedIndex = min(max(0, player.currentIndex), max(0, queueSlice.count - 1))

    // Coleta 100% das faixas referenciadas em todas as playlists e playCounts (deduplicadas contra favoritos/recentes)
    // para que nenhuma playlist (ex.: 100+ músicas importadas do Spotify) chegue zerada ou incompleta no Windows/TV!
    var coveredIds = Set<String>()
    for t in favTracks { coveredIds.insert(t.id) }
    for t in recTracks { coveredIds.insert(t.id) }
    var extraTracks: [Track] = []
    for pl in store.playlists {
      for tid in pl.trackIds {
        if coveredIds.insert(tid).inserted, let tr = store.tracksById[tid] {
          extraTracks.append(tr)
        }
      }
    }
    for tid in store.playCounts.keys {
      if coveredIds.insert(tid).inserted, let tr = store.tracksById[tid] {
        extraTracks.append(tr)
      }
    }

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
      playlistTracks: extraTracks,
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

    let hostsToTry = target.candidateHosts
    guard !hostsToTry.isEmpty else {
      errorMessage = L("Endereço de pareamento inválido.")
      return false
    }

    do {
      let payload = buildPayload()
      let data = try JSONEncoder().encode(payload)

      // Sessão efêmera sem cache/keep-alive antigo para suportar múltiplos pareamentos (Windows + Fire Stick + TVs) em sequência!
      let cfg = URLSessionConfiguration.ephemeral
      cfg.timeoutIntervalForRequest = 18
      cfg.timeoutIntervalForResource = 25
      cfg.waitsForConnectivity = false
      let session = URLSession(configuration: cfg)
      defer { session.invalidateAndCancel() }

      // No 1º pareamento no iOS, o alerta de "Rede Local" falha a primeira conexão imediatamente enquanto está na tela.
      // Fazemos até 4 rodadas com pausas progressivas (1.2s, 2.0s, 2.5s) cobrindo todos os IPs candidatos da TV/PC.
      let backoffNs: [UInt64] = [1_200_000_000, 2_000_000_000, 2_500_000_000]
      var lastError: Error?

      for round in 0...backoffNs.count {
        if round == 1 {
          statusMessage = L("Aguardando conexão na rede local (aceite o aviso do iPhone se aparecer)…")
        }
        for candidateHost in hostsToTry {
          guard let url = URL(string: "http://\(candidateHost):\(target.port)/lume-link/pair?token=\(target.token)") else { continue }
          var req = URLRequest(url: url, timeoutInterval: 15)
          req.httpMethod = "POST"
          req.setValue("application/json; charset=utf-8", forHTTPHeaderField: "Content-Type")
          req.setValue(target.token, forHTTPHeaderField: "X-Lume-Token")
          req.setValue("close", forHTTPHeaderField: "Connection")
          req.httpBody = data

          do {
            let (respData, resp) = try await session.data(for: req)
            guard let http = resp as? HTTPURLResponse else {
              throw URLError(.badServerResponse)
            }
            if (200..<300).contains(http.statusCode) {
              applySyncBackIfPresent(respData)
              Haptics.success()
              statusMessage = L("Conta e reprodução enviadas para {0}!", target.deviceName)
              return true
            }
            let msg = String(data: respData, encoding: .utf8)?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
            errorMessage = msg.isEmpty ? L("Não foi possível conectar ({0}). Verifique se os dois aparelhos estão no mesmo Wi-Fi.", http.statusCode) : msg
            return false
          } catch {
            lastError = error
          }
        }
        if round < backoffNs.count {
          try? await Task.sleep(nanoseconds: backoffNs[round])
        }
      }

      let nsErr = lastError as NSError?
      let detail = nsErr?.localizedDescription ?? ""
      let localNetworkHint = L("Confira se ambos estão no mesmo Wi-Fi e se Rede Local está ativada em Ajustes › Privacidade e Segurança › Rede Local › Lume Music.")
      errorMessage = detail.isEmpty
        ? L("Sem resposta de {0}. {1}", target.deviceName, localNetworkHint)
        : L("Sem resposta de {0} ({1}). {2}", target.deviceName, detail, localNetworkHint)
      return false
    } catch {
      errorMessage = L("Erro ao preparar dados da conta: {0}", error.localizedDescription)
      return false
    }
  }

  /// Sincronia bidirecional: se o Windows/TV devolveu `syncBack` no 200 OK, importa no iPhone playlists e curtidas criadas lá.
  private struct PairSyncBackResponse: Decodable {
    struct SyncBack: Decodable {
      var favorites: [Track]?
      var playlistTracks: [Track]?
      var playlists: [IncomingPlaylist]?
      var followedArtists: [String]?
      var savedAlbums: [AlbumShowcase]?
    }
    struct IncomingPlaylist: Decodable {
      var id: String
      var name: String
      var subtitle: String?
      var artworkURL: String?
      var trackIds: [String]?
      var sourceBadge: String?
      var createdAt: Double?
      var updatedAt: Double?
    }
    var syncBack: SyncBack?
  }

  private func applySyncBackIfPresent(_ data: Data) {
    guard !data.isEmpty,
          let resp = try? JSONDecoder().decode(PairSyncBackResponse.self, from: data),
          let back = resp.syncBack else { return }
    let converted: [MusicPlaylist] = (back.playlists ?? []).map { p in
      func toDate(_ v: Double?) -> Date {
        guard let v, v.isFinite, v > 0 else { return Date() }
        return Date(timeIntervalSince1970: v > 10_000_000_000 ? v / 1000.0 : v)
      }
      return MusicPlaylist(
        id: p.id.isEmpty ? UUID().uuidString : p.id,
        name: p.name.isEmpty ? "Playlist" : p.name,
        subtitle: p.subtitle ?? "",
        artworkURL: p.artworkURL ?? "",
        trackIds: p.trackIds ?? [],
        sourceBadge: p.sourceBadge ?? "Lume",
        createdAt: toDate(p.createdAt),
        updatedAt: p.updatedAt.map(toDate)
      )
    }
    LibraryStore.shared.mergeFromLumeLink(
      favorites: back.favorites ?? [],
      playlistTracks: back.playlistTracks ?? [],
      incomingPlaylists: converted,
      followedArtists: back.followedArtists ?? [],
      savedAlbums: back.savedAlbums ?? []
    )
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

      TextField("192.168.1.50:49821 CODIGO ou lumelink://...", text: $manualText)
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
