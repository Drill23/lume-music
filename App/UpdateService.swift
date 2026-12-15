import SwiftUI

struct UpdateOffer: Equatable {
  var build: Int
  var versionName: String
  var url: String
  var notes: String
  var mandatory: Bool
}

enum UpdateCheckOutcome {
  case found(UpdateOffer)
  case upToDate
  case offline
}

/// Consulta apenas as atualizações liberadas no painel administrativo.
@MainActor
final class UpdateService: ObservableObject {
  static let shared = UpdateService()

  @Published private(set) var offer: UpdateOffer?
  @Published private(set) var checking = false

  private var loop: Task<Void, Never>?
  private var lastAttempt: TimeInterval = -1800
  private var busy = false
  func checkWhenActive() async {
    guard UIApplication.shared.applicationState == .active,
          ProcessInfo.processInfo.systemUptime - lastAttempt >= 1800 else { return }
    _ = await check(manual: false)
  }
  private let defaults = UserDefaults.standard

  /// Inicia a verificação (chamar uma vez ao abrir o app; verifica no máximo a cada 30 min em segundo plano).
  func start() {
    guard loop == nil else { return }
    loop = Task { [weak self] in
      try? await Task.sleep(for: .seconds(3))
      while !Task.isCancelled {
        await self?.checkWhenActive()
        try? await Task.sleep(for: .seconds(1800))
      }
    }
  }

  static func compareVersions(_ a: String, _ b: String) -> Int {
    func parts(_ v: String) -> [Int] {
      let clean = v.trimmingCharacters(in: .whitespacesAndNewlines)
        .replacingOccurrences(of: "^[vV]", with: "", options: .regularExpression)
        .split(separator: "-", maxSplits: 1).first.map(String.init) ?? ""
      return clean.split(separator: ".").map { seg in
        Int(seg.filter(\.isNumber)) ?? 0
      }
    }
    let pa = parts(a)
    let pb = parts(b)
    let count = max(pa.count, pb.count)
    for i in 0..<count {
      let da = i < pa.count ? pa[i] : 0
      let db = i < pb.count ? pb[i] : 0
      if da != db { return da < db ? -1 : 1 }
    }
    return 0
  }

  private func isNewer(_ o: UpdateOffer) -> Bool {
    let curBuild = Int(AccessConfig.buildNumber) ?? 0
    if o.build > 0 && curBuild > 0 && o.build > curBuild { return true }
    return Self.compareVersions(o.versionName, AccessConfig.appVersion) > 0
  }

  @discardableResult
  func check(manual: Bool = false) async -> UpdateCheckOutcome {
    guard !busy else { return .offline }
    busy = true
    checking = true
    lastAttempt = ProcessInfo.processInfo.systemUptime
    defer { busy = false; checking = false }

    let access = AccessService.shared
    await access.ensureConfig()
    guard access.panelAvailable else {
      return .offline
    }

    do {
      let (status, json) = try await access.send("GET", "/api/app/update",
                                                 query: ["platform": AccessConfig.platform, "build": AccessConfig.buildNumber, "app": AccessConfig.appVersion], timeout: 10)
      guard status == 200, (json["ok"] as? Bool) == true, json["available"] is Bool else {
        return .offline
      }
      guard var released = parsePanel(json), isNewer(released) else {
        offer = nil
        return .upToDate
      }
      if !manual, let shown = offer, shown.build == released.build,
         shown.url == released.url, shown.mandatory == released.mandatory { return .found(shown) }
      if !released.notes.isEmpty && LumeI18n.currentCode != "pt-BR" {
        released.notes = await LyricsService.shared.translatePlainText(released.notes)
      }
      return presentOrDefer(released, manual: manual)
    } catch {
      return .offline
    }
  }

  private func presentOrDefer(_ o: UpdateOffer, manual: Bool) -> UpdateCheckOutcome {
    if !manual && !o.mandatory, let until = defaults.object(forKey: deferKey(o)) as? Date, until > Date() {
      offer = nil
      return .upToDate
    }
    offer = o
    return .found(o)
  }

  private func num(_ v: Any?) -> Int {
    Int((v as? Double) ?? (v as? Int).map(Double.init) ?? (v as? NSNumber)?.doubleValue ?? 0)
  }

  private func parsePanel(_ json: [String: Any]) -> UpdateOffer? {
    guard (json["ok"] as? Bool) == true, (json["available"] as? Bool) == true,
          let url = json["url"] as? String, let asset = URL(string: url),
          asset.scheme == "https", asset.lastPathComponent == "Lume-Music-iPhone.ipa",
          ["github.com", "lume-music-enq.pages.dev"].contains(asset.host?.lowercased() ?? ""),
          (json["platform"] as? String ?? "ios") == "ios" else { return nil }
    let build = num(json["build"])
    let version = (json["versionName"] as? String)?.trimmingCharacters(in: .whitespacesAndNewlines)
    let versionName = (version?.isEmpty == false) ? version! : (build > 0 ? "\(build)" : "nova")
    var notes = ((json["notes"] as? String) ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
    let low = notes.lowercased()
    if ["](", ".apk", ".exe", ".zip", "android", "fire stick", "fire tv", "windows"].contains(where: { low.contains($0) }) {
      notes = "Lume Music " + versionName + " · iPhone"
    }
    return UpdateOffer(build: build, versionName: versionName, url: url, notes: notes, mandatory: (json["mandatory"] as? Bool) ?? false)
  }

  private func deferKey(_ offer: UpdateOffer) -> String {
    offer.build > 0 ? "lume.update.deferred.\(offer.build)" : "lume.update.deferred.v.\(offer.versionName)"
  }

  /// "Depois": adia 24 h para aquela versão.
  func postpone() {
    guard let o = offer, !o.mandatory else { return }
    defaults.set(Date().addingTimeInterval(24 * 3600), forKey: deferKey(o))
    offer = nil
  }

  func openDownload() {
    guard let o = offer, let url = URL(string: o.url) else { return }
    UIApplication.shared.open(url)
    if !o.mandatory { offer = nil }
  }
}

struct UpdatePopupCard: View {
  let offer: UpdateOffer
  @ObservedObject private var update = UpdateService.shared

  var body: some View {
    GlassPopup {
      ZStack {
        Circle().fill(Color.clear).frame(width: 72, height: 72).glassCircle(tint: Theme.sky.opacity(0.35))
        Image(systemName: "arrow.down.circle.fill").font(.system(size: 30, weight: .bold)).foregroundStyle(Theme.prismDiagonal)
      }
      VStack(spacing: 8) {
        Text(L("Nova versão {0} disponível", offer.versionName))
          .font(.system(size: 22, weight: .bold, design: .rounded)).foregroundStyle(Theme.text).multilineTextAlignment(.center)
        if !offer.notes.isEmpty {
          ScrollView {
            Text(offer.notes)
              .font(Theme.font(14)).foregroundStyle(Theme.secondary)
              .frame(maxWidth: .infinity, alignment: .leading)
          }
          .frame(maxHeight: 140)
          .padding(12)
          .glass(16)
        }
        Text(L("Depois de baixar, instale pelo LiveContainer sem perder suas playlists."))
          .font(Theme.font(12.5)).foregroundStyle(Theme.tertiary).multilineTextAlignment(.center)
      }
      VStack(spacing: 10) {
        PrismButton(title: L("Atualizar agora"), systemImage: "arrow.down.to.line", height: 50) { update.openDownload() }
        if !offer.mandatory {
          GlassButton(title: L("Depois"), height: 48) { update.postpone() }
        }
      }
    }
  }
}
