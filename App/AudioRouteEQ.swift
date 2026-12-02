import AVFoundation
import CoreImage
import CoreImage.CIFilterBuiltins
import SwiftUI
import UIKit

// MARK: - 6.0 · Auto-EQ por dispositivo de áudio

/// Monitora a saída de áudio atual (AirPods, Bluetooth do carro, caixa de som, fone com fio, alto-falante)
/// e lembra automaticamente o Perfil de Som escolhido para cada dispositivo.
@MainActor
final class AudioRouteManager: ObservableObject {
  static let shared = AudioRouteManager()

  @Published private(set) var currentDeviceName: String = L("Alto-falante")
  @Published private(set) var currentDeviceIcon: String = "speaker.wave.2.fill"
  @Published private(set) var isExternalOutput: Bool = false
  @Published private(set) var isCarOutput: Bool = false

  @Published var autoEQEnabled: Bool = {
    if UserDefaults.standard.object(forKey: "lume.autoEQByDevice") == nil { return true }
    return UserDefaults.standard.bool(forKey: "lume.autoEQByDevice")
  }() {
    didSet { UserDefaults.standard.set(autoEQEnabled, forKey: "lume.autoEQByDevice") }
  }

  private let mapKey = "lume.deviceSoundProfiles"
  private var profilesByDevice: [String: String]
  private var observer: NSObjectProtocol?
  private var started = false
  private var lastDeviceKey: String = ""

  private init() {
    profilesByDevice = (UserDefaults.standard.dictionary(forKey: mapKey) as? [String: String]) ?? [:]
    refreshRoute(applyProfile: false)
  }

  func start() {
    guard !started else { return }
    started = true
    refreshRoute(applyProfile: false)
    observer = NotificationCenter.default.addObserver(
      forName: AVAudioSession.routeChangeNotification,
      object: nil,
      queue: .main
    ) { [weak self] _ in
      MainActor.assumeIsolated {
        self?.refreshRoute(applyProfile: true)
      }
    }
  }

  /// Salva o perfil de som escolhido manualmente para o dispositivo atual.
  func recordProfile(_ profile: SoundProfile) {
    let key = normalizedKey(currentDeviceName)
    guard !key.isEmpty else { return }
    profilesByDevice[key] = profile.rawValue
    UserDefaults.standard.set(profilesByDevice, forKey: mapKey)
  }

  /// Perfil salvo para o dispositivo conectado agora (se houver).
  var savedProfileForCurrentDevice: SoundProfile? {
    let key = normalizedKey(currentDeviceName)
    guard let raw = profilesByDevice[key] else { return nil }
    return SoundProfile(rawValue: raw)
  }

  func refreshRoute(applyProfile: Bool) {
    let outputs = AVAudioSession.sharedInstance().currentRoute.outputs
    let port = outputs.first
    let (name, icon, external, car) = Self.describe(port: port)
    let key = normalizedKey(name)
    let changed = !lastDeviceKey.isEmpty && lastDeviceKey != key
    lastDeviceKey = key
    currentDeviceName = name
    currentDeviceIcon = icon
    isExternalOutput = external
    isCarOutput = car

    if applyProfile && changed && autoEQEnabled,
       let raw = profilesByDevice[key],
       let saved = SoundProfile(rawValue: raw),
       LibraryStore.shared.soundProfile != saved {
      AudioPlayer.shared.applySoundProfile(saved, fromAutoRoute: true)
      AppModel.shared.showToast(L("Som “{0}” aplicado em {1}", saved.label, name))
    }
  }

  private func normalizedKey(_ raw: String) -> String {
    raw.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
  }

  private static func describe(port: AVAudioSessionPortDescription?) -> (String, String, Bool, Bool) {
    guard let port else {
      return (L("Alto-falante"), "speaker.wave.2.fill", false, false)
    }
    let clean = port.portName.trimmingCharacters(in: .whitespacesAndNewlines)
    let lower = clean.lowercased()
    switch port.portType {
    case .carAudio:
      return (clean.isEmpty ? L("Carro") : clean, "car.fill", true, true)
    case .bluetoothA2DP, .bluetoothHFP, .bluetoothLE:
      let looksCar = lower.contains("car") || lower.contains("multim") || lower.contains("my link")
        || lower.contains("mylink") || lower.contains("sync") || lower.contains("uconnect")
        || lower.contains("vw") || lower.contains("honda") || lower.contains("toyota") || lower.contains("chevrolet")
      let looksBuds = lower.contains("airpod") || lower.contains("bud") || lower.contains("pod")
      let icon = looksCar ? "car.fill" : (looksBuds ? "airpodspro" : "hifispeaker.fill")
      return (clean.isEmpty ? "Bluetooth" : clean, icon, true, looksCar)
    case .headphones, .headsetMic, .usbAudio:
      return (clean.isEmpty ? L("Fone de ouvido") : clean, "headphones", true, false)
    case .airPlay:
      return (clean.isEmpty ? "AirPlay" : clean, "airplayaudio", true, false)
    case .HDMI:
      return (clean.isEmpty ? "HDMI" : clean, "tv.fill", true, false)
    case .builtInSpeaker, .builtInReceiver:
      return (L("Alto-falante"), "speaker.wave.2.fill", false, false)
    default:
      return (clean.isEmpty ? L("Alto-falante") : clean, "speaker.wave.2.fill", false, false)
    }
  }
}

// MARK: - 6.0 · Fila Colaborativa / Jam Rápida via QR Code & Link (lumemusic://queue?...)

enum QueueShareCodec {
  private struct CompactPayload: Codable {
    let n: String?
    let t: [[String]] // [id, videoId, title, artist, artworkURL]
  }

  /// Tamanho máximo do link para o QR Code. 15 faixas com capa davam ~5.000 caracteres, acima do limite do QR
  /// (2.331 bytes no nível M): o gerador falhava e a tela mostrava "Fila vazia". Com até 1.400 o QR fica
  /// num tamanho que a câmera lê fácil na tela de outro celular.
  static let qrMaxChars = 1400

  /// Gera link `lumemusic://queue?d=<base64url>` com até 15 faixas da fila atual (compacto para leitura rápida no QR).
  static func shareURL(tracks: [Track], name: String? = nil) -> URL? {
    shareLink(tracks: tracks, name: name)?.url
  }

  /// Link que sempre cabe no QR + quantas faixas foram nele. Tenta primeiro todas as faixas com capa; se não couber,
  /// tira as capas (o app que recebe busca a capa sozinho) e, se ainda for grande, diminui o número de faixas.
  /// O formato é o mesmo da 6.0.0: quem ainda não atualizou continua lendo.
  static func shareLink(tracks: [Track], name: String? = nil) -> (url: URL, count: Int)? {
    let slice = Array(tracks.prefix(15))
    guard !slice.isEmpty else { return nil }
    if let u = build(slice, name: name, compact: false), u.absoluteString.count <= qrMaxChars { return (u, slice.count) }
    for count in stride(from: slice.count, through: 1, by: -1) {
      if let u = build(Array(slice.prefix(count)), name: name, compact: true), u.absoluteString.count <= qrMaxChars {
        return (u, count)
      }
    }
    return build([slice[0]], name: nil, compact: true).map { ($0, 1) }
  }

  private static func build(_ slice: [Track], name: String?, compact: Bool) -> URL? {
    let rows = slice.map { tr -> [String] in
      // id vazio = o app que recebe recria (pelo videoId ou pelo id estável de título + artista).
      let derivable = tr.id == tr.videoId || tr.id == Track.stableId(title: tr.title, artist: tr.artist)
      return [
        compact && (derivable || tr.id.count > 24) ? "" : tr.id,
        tr.videoId ?? "",
        String(tr.title.prefix(compact ? 48 : 64)),
        String(tr.artist.prefix(compact ? 32 : 48)),
        !compact && tr.artworkURL.count <= 140 ? tr.artworkURL : ""
      ]
    }
    let cleanName = (name ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
    let payload = CompactPayload(n: cleanName.isEmpty ? nil : String(cleanName.prefix(40)), t: rows)
    let encoder = JSONEncoder()
    encoder.outputFormatting = [.withoutEscapingSlashes]
    guard let data = try? encoder.encode(payload) else { return nil }
    let b64 = data.base64EncodedString()
      .replacingOccurrences(of: "+", with: "-")
      .replacingOccurrences(of: "/", with: "_")
      .replacingOccurrences(of: "=", with: "")
    var comps = URLComponents()
    comps.scheme = "lumemusic"
    comps.host = "queue"
    comps.queryItems = [URLQueryItem(name: "d", value: b64)]
    return comps.url
  }

  /// Decodifica um link `lumemusic://queue?d=...` recebido via QR Code ou compartilhamento.
  static func decode(url: URL) -> (name: String, tracks: [Track])? {
    guard url.scheme?.lowercased() == "lumemusic",
          url.host?.lowercased() == "queue",
          let comps = URLComponents(url: url, resolvingAgainstBaseURL: false),
          let raw = comps.queryItems?.first(where: { $0.name == "d" })?.value,
          !raw.isEmpty
    else { return nil }

    var b64 = raw
      .replacingOccurrences(of: "-", with: "+")
      .replacingOccurrences(of: "_", with: "/")
    let rem = b64.count % 4
    if rem > 0 { b64 += String(repeating: "=", count: 4 - rem) }
    guard let data = Data(base64Encoded: b64),
          let payload = try? JSONDecoder().decode(CompactPayload.self, from: data)
    else { return nil }

    let tracks: [Track] = payload.t.compactMap { row in
      guard row.count >= 4 else { return nil }
      let id = row[0]
      let vid = row[1].isEmpty ? nil : row[1]
      let title = row[2]
      let artist = row[3]
      let art = row.count >= 5 ? row[4] : ""
      guard !title.isEmpty else { return nil }
      return Track(id: id.isEmpty ? nil : id, videoId: vid, title: title, artist: artist, artworkURL: art)
    }
    guard !tracks.isEmpty else { return nil }
    return (payload.n ?? L("Fila compartilhada"), tracks)
  }

  /// Gera um QR Code nítido (nearest-neighbor) usando CoreImage nativo.
  static func qrImage(for text: String, size: CGFloat = 560) -> UIImage? {
    let filter = CIFilter.qrCodeGenerator()
    filter.message = Data(text.utf8)
    filter.correctionLevel = "M"
    guard let output = filter.outputImage else { return nil }
    let scale = max(4, floor(size / max(output.extent.width, 1)))
    let scaled = output.transformed(by: CGAffineTransform(scaleX: scale, y: scale))
    let context = CIContext()
    guard let cg = context.createCGImage(scaled, from: scaled.extent) else { return nil }
    return UIImage(cgImage: cg)
  }
}

struct QueueShareSheet: View {
  enum ShareTab: String, CaseIterable, Identifiable {
    case show = "Mostrar QR"
    case scan = "Ler QR / Link"
    var id: String { rawValue }
    var label: String {
      switch self {
      case .show: return L("Mostrar QR")
      case .scan: return L("Ler QR / Link")
      }
    }
  }

  let initialTab: ShareTab
  @ObservedObject private var player = AudioPlayer.shared
  @ObservedObject private var store = LibraryStore.shared
  @ObservedObject private var app = AppModel.shared
  @Environment(\.dismiss) private var dismiss

  @State private var tab: ShareTab
  @State private var copied = false
  @State private var link: (url: URL, count: Int)?
  @State private var qr: UIImage?
  @State private var ready = false
  @State private var scannedPayload: (name: String, tracks: [Track])?
  @State private var scanError: String?
  @State private var cameraPermission: AVAuthorizationStatus = AVCaptureDevice.authorizationStatus(for: .video)

  init(initialTab: ShareTab = .show) {
    self.initialTab = initialTab
    _tab = State(initialValue: initialTab)
  }

  private var shareTracks: [Track] {
    guard !player.queue.isEmpty else { return player.currentTrack.map { [$0] } ?? [] }
    let start = max(0, min(player.currentIndex, player.queue.count - 1))
    return Array(player.queue[start...].prefix(15))
  }

  private func prepare() {
    link = QueueShareCodec.shareLink(
      tracks: shareTracks,
      name: player.contextTitle.isEmpty ? L("Jam no Lume Music") : player.contextDisplay
    )
    qr = link.flatMap { QueueShareCodec.qrImage(for: $0.url.absoluteString) }
    ready = true
  }

  private var shareURL: URL? { link?.url }

  private func handleIncomingText(_ raw: String) {
    let trimmed = raw.trimmingCharacters(in: .whitespacesAndNewlines)
    if let range = trimmed.range(of: "lumemusic://queue", options: .caseInsensitive) {
      let candidate = String(trimmed[range.lowerBound...]).components(separatedBy: .whitespacesAndNewlines).first ?? trimmed
      if let url = URL(string: candidate), let decoded = QueueShareCodec.decode(url: url) {
        Haptics.success()
        scanError = nil
        scannedPayload = decoded
        return
      }
    }
    if let url = URL(string: trimmed), let decoded = QueueShareCodec.decode(url: url) {
      Haptics.success()
      scanError = nil
      scannedPayload = decoded
      return
    }
    scanError = L("QR Code ou link não é uma fila válida do Lume Music.")
  }

  var body: some View {
    NavigationStack {
      ScrollView {
        VStack(spacing: 18) {
          Picker(L("Modo"), selection: $tab) {
            ForEach(ShareTab.allCases) { Text($0.label).tag($0) }
          }
          .pickerStyle(.segmented)

          if tab == .show {
            showQRSection
          } else {
            scanQRSection
          }
        }
        .padding(20)
      }
      .lumeSheetScroll()
      .onAppear {
        if !ready { prepare() }
        cameraPermission = AVCaptureDevice.authorizationStatus(for: .video)
      }
      .background(Theme.canvas.ignoresSafeArea())
      .navigationTitle(L("Jam por QR Code"))
      .navigationBarTitleDisplayMode(.inline)
      .toolbar {
        ToolbarItem(placement: .confirmationAction) {
          Button(L("Fechar")) { dismiss() }
        }
      }
    }
  }

  @ViewBuilder
  private var showQRSection: some View {
    if !ready {
      ProgressView().padding(.top, 60)
    } else if let url = shareURL {
      VStack(spacing: 14) {
        if let qr {
          Image(uiImage: qr)
            .interpolation(.none)
            .resizable()
            .scaledToFit()
            .frame(width: 230, height: 230)
            .padding(18)
            .background(RoundedRectangle(cornerRadius: 24, style: .continuous).fill(.white))
            .shadow(color: .black.opacity(0.28), radius: 18, y: 8)
        }

        Text(L("Jam Rápida · {0} músicas", link?.count ?? shareTracks.count))
          .font(Theme.font(18, .bold))
          .foregroundStyle(Theme.text)

        Text(L("No outro celular, abra o Lume Music → Biblioteca (ou Fila) → ícone QR → Ler QR e aponte a câmera para cá."))
          .font(Theme.font(13.5))
          .foregroundStyle(Theme.secondary)
          .multilineTextAlignment(.center)
          .padding(.horizontal, 10)
      }
      .padding(22)
      .frame(maxWidth: .infinity)
      .glass(28)

      HStack(spacing: 12) {
        Button {
          UIPasteboard.general.string = url.absoluteString
          Haptics.success()
          copied = true
          app.showToast(L("Link da fila copiado"))
          DispatchQueue.main.asyncAfter(deadline: .now() + 2) { copied = false }
        } label: {
          Label(copied ? L("Copiado!") : L("Copiar link"), systemImage: copied ? "checkmark" : "doc.on.doc")
            .font(Theme.font(15, .semibold))
            .foregroundStyle(Theme.text)
            .frame(maxWidth: .infinity)
            .frame(height: 50)
            .glassCapsule(interactive: true)
        }
        .buttonStyle(.plain)

        ShareLink(item: url) {
          Label(L("Enviar"), systemImage: "square.and.arrow.up")
            .font(Theme.font(15, .bold))
            .foregroundStyle(Theme.onPrism)
            .frame(maxWidth: .infinity)
            .frame(height: 50)
            .background(Capsule().fill(Theme.prismDiagonal))
        }
      }
    } else {
      EmptyStateView(
        icon: "qrcode",
        title: L("Fila vazia"),
        message: L("Comece a tocar uma música para mostrar seu QR Code, ou troque para “Ler QR / Link” acima para importar de um amigo.")
      )
    }
  }

  @ViewBuilder
  private var scanQRSection: some View {
    if let received = scannedPayload {
      VStack(spacing: 16) {
        VStack(spacing: 6) {
          Image(systemName: "checkmark.circle.fill")
            .font(.system(size: 38, weight: .bold))
            .foregroundStyle(Theme.ok)
          Text(received.name)
            .font(Theme.font(20, .bold))
            .foregroundStyle(Theme.text)
            .multilineTextAlignment(.center)
          Text(L("{0} músicas recebidas", received.tracks.count))
            .font(Theme.font(14, .semibold))
            .foregroundStyle(Theme.secondary)
        }

        VStack(alignment: .leading, spacing: 8) {
          ForEach(Array(received.tracks.prefix(6))) { tr in
            HStack(spacing: 10) {
              Image(systemName: "music.note")
                .font(.system(size: 13, weight: .semibold))
                .foregroundStyle(Theme.accent)
              VStack(alignment: .leading, spacing: 1) {
                Text(tr.title).font(Theme.font(14, .semibold)).foregroundStyle(Theme.text).lineLimit(1)
                Text(tr.artist).font(Theme.font(12)).foregroundStyle(Theme.secondary).lineLimit(1)
              }
              Spacer()
            }
          }
          if received.tracks.count > 6 {
            Text(L("+ {0} outras músicas", received.tracks.count - 6))
              .font(Theme.font(12, .semibold))
              .foregroundStyle(Theme.tertiary)
          }
        }
        .padding(14)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(Theme.fill, in: RoundedRectangle(cornerRadius: 16, style: .continuous))

        VStack(spacing: 10) {
          Button {
            for tr in received.tracks { store.register(tr) }
            if let first = received.tracks.first {
              player.play(first, in: received.tracks, context: received.name)
            }
            Haptics.success()
            app.showToast(L("Tocando “{0}” ({1} músicas)", received.name, received.tracks.count))
            dismiss()
            app.showPlayer = true
          } label: {
            Label(L("Tocar fila agora"), systemImage: "play.fill")
              .font(Theme.font(16, .bold))
              .foregroundStyle(Theme.onPrism)
              .frame(maxWidth: .infinity)
              .frame(height: 50)
              .background(Capsule().fill(Theme.prismDiagonal))
          }
          .buttonStyle(.plain)

          Button {
            let pl = store.createPlaylist(name: received.name, sourceBadge: "QR Jam", tracks: received.tracks)
            Haptics.success()
            app.showToast(L("Playlist “{0}” salva na Biblioteca!", pl.name))
            dismiss()
            app.select(.library)
            app.push(.playlist(pl.id))
          } label: {
            Label(L("Salvar como playlist"), systemImage: "music.note.list")
              .font(Theme.font(15, .bold))
              .foregroundStyle(Theme.text)
              .frame(maxWidth: .infinity)
              .frame(height: 48)
              .glassCapsule(interactive: true)
          }
          .buttonStyle(.plain)

          Button {
            for tr in received.tracks {
              store.register(tr)
              player.addToQueue(tr)
            }
            Haptics.success()
            app.showToast(L("{0} músicas adicionadas à sua fila", received.tracks.count))
            dismiss()
          } label: {
            Label(L("Adicionar à minha fila"), systemImage: "text.badge.plus")
              .font(Theme.font(15, .semibold))
              .foregroundStyle(Theme.text)
              .frame(maxWidth: .infinity)
              .frame(height: 46)
              .glassCapsule(interactive: true)
          }
          .buttonStyle(.plain)

          Button(L("Ler outro QR Code")) {
            scannedPayload = nil
            scanError = nil
          }
          .font(Theme.font(13.5, .semibold))
          .foregroundStyle(Theme.secondary)
          .padding(.top, 4)
        }
      }
      .padding(20)
      .frame(maxWidth: .infinity)
      .glass(28)
    } else {
      VStack(spacing: 14) {
        ZStack {
          if cameraPermission == .authorized {
            QRCodeCameraView { code in
              if scannedPayload == nil { handleIncomingText(code) }
            }
            .clipShape(RoundedRectangle(cornerRadius: 24, style: .continuous))
            .overlay(
              RoundedRectangle(cornerRadius: 24, style: .continuous)
                .stroke(Theme.prismDiagonal, lineWidth: 2)
            )
            RoundedRectangle(cornerRadius: 18, style: .continuous)
              .stroke(.white.opacity(0.85), lineWidth: 2.5)
              .frame(width: 180, height: 180)
          } else {
            VStack(spacing: 12) {
              Image(systemName: "qrcode.viewfinder")
                .font(.system(size: 46, weight: .semibold))
                .foregroundStyle(Theme.accent)
              Text(cameraPermission == .denied || cameraPermission == .restricted
                   ? L("Permissão da câmera bloqueada nos Ajustes do iPhone.")
                   : L("Aponte a câmera para o QR Code do celular do seu amigo"))
                .font(Theme.font(14, .medium))
                .foregroundStyle(Theme.secondary)
                .multilineTextAlignment(.center)
                .padding(.horizontal, 16)
              Button {
                if cameraPermission == .notDetermined {
                  AVCaptureDevice.requestAccess(for: .video) { granted in
                    DispatchQueue.main.async {
                      cameraPermission = granted ? .authorized : .denied
                    }
                  }
                } else if let settingsURL = URL(string: UIApplication.openSettingsURLString) {
                  UIApplication.shared.open(settingsURL)
                }
              } label: {
                Label(cameraPermission == .notDetermined ? L("Ativar câmera") : L("Abrir Ajustes"), systemImage: "camera.fill")
                  .font(Theme.font(15, .bold))
                  .foregroundStyle(Theme.onPrism)
                  .padding(.horizontal, 22)
                  .frame(height: 44)
                  .background(Capsule().fill(Theme.prismDiagonal))
              }
              .buttonStyle(.plain)
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity)
            .glass(24)
          }
        }
        .frame(height: 290)

        if let err = scanError {
          Text(err)
            .font(Theme.font(13, .semibold))
            .foregroundStyle(Theme.danger)
            .multilineTextAlignment(.center)
        }

        Button {
          if let text = UIPasteboard.general.string, !text.isEmpty {
            handleIncomingText(text)
          } else {
            scanError = L("Copie um link lumemusic://queue primeiro para colar aqui.")
          }
        } label: {
          Label(L("Colar link da fila"), systemImage: "doc.on.clipboard")
            .font(Theme.font(15, .semibold))
            .foregroundStyle(Theme.text)
            .frame(maxWidth: .infinity)
            .frame(height: 48)
            .glassCapsule(interactive: true)
        }
        .buttonStyle(.plain)

        Text(L("Funciona entre iPhone e Android — depois de ler, você escolhe se quer tocar na hora ou salvar como playlist."))
          .font(Theme.font(12.5))
          .foregroundStyle(Theme.secondary)
          .multilineTextAlignment(.center)
          .padding(.horizontal, 8)
      }
    }
  }
}

/// Leitor nativo de QR Code via AVFoundation (funciona inclusive dentro do LiveContainer).
private struct QRCodeCameraView: UIViewRepresentable {
  let onCode: (String) -> Void

  func makeCoordinator() -> Coordinator { Coordinator(onCode: onCode) }

  func makeUIView(context: Context) -> PreviewUIView {
    let view = PreviewUIView()
    context.coordinator.start(in: view)
    return view
  }

  func updateUIView(_ uiView: PreviewUIView, context: Context) {}

  static func dismantleUIView(_ uiView: PreviewUIView, coordinator: Coordinator) {
    coordinator.stop()
  }

  final class PreviewUIView: UIView {
    override class var layerClass: AnyClass { AVCaptureVideoPreviewLayer.self }
    var previewLayer: AVCaptureVideoPreviewLayer { layer as! AVCaptureVideoPreviewLayer }
  }

  final class Coordinator: NSObject, AVCaptureMetadataOutputObjectsDelegate {
    private let onCode: (String) -> Void
    private let session = AVCaptureSession()
    private var lastFired = Date.distantPast

    init(onCode: @escaping (String) -> Void) { self.onCode = onCode }

    func start(in view: PreviewUIView) {
      guard let device = AVCaptureDevice.default(for: .video),
            let input = try? AVCaptureDeviceInput(device: device),
            session.canAddInput(input)
      else { return }
      session.addInput(input)
      let output = AVCaptureMetadataOutput()
      guard session.canAddOutput(output) else { return }
      session.addOutput(output)
      output.setMetadataObjectsDelegate(self, queue: .main)
      if output.availableMetadataObjectTypes.contains(.qr) {
        output.metadataObjectTypes = [.qr]
      }
      view.previewLayer.session = session
      view.previewLayer.videoGravity = .resizeAspectFill
      DispatchQueue.global(qos: .userInitiated).async { [weak self] in
        self?.session.startRunning()
      }
    }

    func stop() {
      DispatchQueue.global(qos: .userInitiated).async { [weak self] in
        if self?.session.isRunning == true { self?.session.stopRunning() }
      }
    }

    func metadataOutput(_ output: AVCaptureMetadataOutput, didOutput metadataObjects: [AVMetadataObject], from connection: AVCaptureConnection) {
      guard Date().timeIntervalSince(lastFired) > 1.2,
            let obj = metadataObjects.first as? AVMetadataMachineReadableCodeObject,
            let str = obj.stringValue, !str.isEmpty
      else { return }
      lastFired = Date()
      onCode(str)
    }
  }
}
