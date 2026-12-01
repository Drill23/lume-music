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

  /// Gera link `lumemusic://queue?d=<base64url>` com até 15 faixas da fila atual (compacto para leitura rápida no QR).
  static func shareURL(tracks: [Track], name: String? = nil) -> URL? {
    let slice = Array(tracks.prefix(15))
    guard !slice.isEmpty else { return nil }
    let rows = slice.map { tr -> [String] in
      [
        tr.id,
        tr.videoId ?? "",
        String(tr.title.prefix(64)),
        String(tr.artist.prefix(48)),
        tr.artworkURL.count <= 140 ? tr.artworkURL : ""
      ]
    }
    let cleanName = (name ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
    let payload = CompactPayload(n: cleanName.isEmpty ? nil : String(cleanName.prefix(40)), t: rows)
    guard let data = try? JSONEncoder().encode(payload) else { return nil }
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
  @ObservedObject private var player = AudioPlayer.shared
  @Environment(\.dismiss) private var dismiss
  @State private var copied = false

  private var shareTracks: [Track] {
    guard !player.queue.isEmpty else { return [] }
    let start = max(0, min(player.currentIndex, player.queue.count - 1))
    return Array(player.queue[start...].prefix(15))
  }

  private var shareURL: URL? {
    QueueShareCodec.shareURL(
      tracks: shareTracks,
      name: player.contextTitle.isEmpty ? L("Jam no Lume Music") : player.contextDisplay
    )
  }

  var body: some View {
    NavigationStack {
      ScrollView {
        VStack(spacing: 20) {
          if let url = shareURL, let qr = QueueShareCodec.qrImage(for: url.absoluteString) {
            VStack(spacing: 14) {
              Image(uiImage: qr)
                .interpolation(.none)
                .resizable()
                .scaledToFit()
                .frame(width: 230, height: 230)
                .padding(18)
                .background(RoundedRectangle(cornerRadius: 24, style: .continuous).fill(.white))
                .shadow(color: .black.opacity(0.28), radius: 18, y: 8)

              Text(L("Jam Rápida · {0} músicas", shareTracks.count))
                .font(Theme.font(18, .bold))
                .foregroundStyle(Theme.text)

              Text(L("Aponte a câmera de outro celular com Lume Music para abrir esta fila na hora — ou compartilhe o link."))
                .font(Theme.font(13.5))
                .foregroundStyle(Theme.secondary)
                .multilineTextAlignment(.center)
                .padding(.horizontal, 12)
            }
            .padding(22)
            .frame(maxWidth: .infinity)
            .glass(28)

            HStack(spacing: 12) {
              Button {
                UIPasteboard.general.string = url.absoluteString
                Haptics.success()
                copied = true
                AppModel.shared.showToast(L("Link da fila copiado"))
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
              message: L("Comece a tocar uma música para compartilhar sua fila via QR Code.")
            )
          }
        }
        .padding(20)
      }
      .lumeSheetScroll()
      .background(Theme.canvas.ignoresSafeArea())
      .navigationTitle(L("Compartilhar fila"))
      .navigationBarTitleDisplayMode(.inline)
      .toolbar {
        ToolbarItem(placement: .confirmationAction) {
          Button(L("Fechar")) { dismiss() }
        }
      }
    }
  }
}
