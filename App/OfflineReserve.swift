import AVFoundation
import Combine
import Network
import SwiftUI

/// Só músicas do histórico deste aparelho. Mantém espaço para descobertas recentes
/// mesmo quando já existem muitas músicas com seis ou mais execuções.
enum ReservePolicy {
  static let limit = 20
  static let budget: Int64 = 200 * 1024 * 1024
  static let fileLimit: Int64 = 40 * 1024 * 1024

  static func picks(_ recent: [Track], counts: [String: Int]) -> [Track] {
    let songs = SmartRadio.fresh(Array(recent.prefix(40)).filter {
      !$0.deviceAudio && !["Radio", "Podcast"].contains($0.sourceService)
    }, excluding: [])
    let favorites = songs.filter { counts[$0.id, default: 0] > 5 }
      .sorted { counts[$0.id, default: 0] > counts[$1.id, default: 0] }.prefix(14)
    let ids = Set(favorites.map(\.id))
    return Array((Array(favorites) + songs.filter { !ids.contains($0.id) }).prefix(limit))
  }

  static func complete(status: Int, range: String?, bytes: Int64, expected: Int64) -> Bool {
    guard bytes > 32_768, bytes <= fileLimit, expected <= 0 || expected == bytes else { return false }
    if status == 200 { return range == nil }
    return status == 206 && range?.lowercased() == "bytes 0-\(bytes - 1)/\(bytes)"
  }

  static func same(_ a: Track, _ b: Track) -> Bool {
    if let v = a.videoId, !v.isEmpty, let w = b.videoId, !w.isEmpty { return v == w }
    return a.id == b.id || (Track.stableId(title: a.title, artist: a.artist) == Track.stableId(title: b.title, artist: b.artist))
  }
}

struct ReserveFile: Codable, Equatable {
  let track: Track
  let id: UUID
  let ext: String
  let bytes: Int64

  func url(in folder: URL) -> URL { folder.appendingPathComponent(id.uuidString).appendingPathExtension(ext) }

  func valid(in folder: URL) -> Bool {
    guard ["m4a", "mp4"].contains(ext), (32_769...ReservePolicy.fileLimit).contains(bytes),
          let attrs = try? FileManager.default.attributesOfItem(atPath: url(in: folder).path) else { return false }
    return (attrs[.size] as? Int64) == bytes
  }
}

@MainActor
final class OfflineReserve: ObservableObject {
  static let shared = OfflineReserve()
  static let key = "lume.offlineReserve"
  @Published private(set) var enabled = UserDefaults.standard.bool(forKey: key)
  @Published private(set) var files: [ReserveFile] = []
  @Published private(set) var disconnected = false
  @Published private(set) var wifi = false
  @Published private(set) var preparing = false
  @Published private(set) var paused = false
  private var started = false
  private var monitor: NWPathMonitor?
  private var subscriptions = Set<AnyCancellable>()
  private var task: Task<Void, Never>?
  private var retryAfter: [String: Date] = [:]
  private let folder = URL.cachesDirectory.appendingPathComponent("LumeOfflineReserve", isDirectory: true)
  private var index: URL { folder.appendingPathComponent("index.json") }
  private var canFill: Bool { enabled && wifi && !LibraryStore.shared.offlineMode }
  var tracks: [Track] { files.map(\.track).filter { !MusicStyle.hidden($0) } }
  var summary: String {
    let list = tracks
    if list.isEmpty { return L("Nenhuma música pronta") }
    let count = list.count == 1 ? L("1 música") : L("{0} músicas", list.count)
    let minutes = max(1, Int(list.reduce(0.0) { $0 + $1.duration } / 60))
    return count + " · " + (minutes < 60 ? "\(minutes) min" : "\(minutes / 60) h \(minutes % 60) min")
  }
  var status: String {
    if disconnected { return L("Sem internet") }
    if paused { return L("Modo Offline") }
    if !wifi { return L("Aguardando Wi-Fi") }
    if preparing { return L("Preparando músicas…") }
    if tracks.isEmpty {
      return retryAfter.isEmpty ? L("Ouça músicas para formar sua reserva.") : L("Não foi possível preparar as faixas. Vamos tentar de novo mais tarde.")
    }
    return L("Disponível sem internet")
  }

  func start() {
    guard enabled, !started else { return }
    started = true
    let fm = FileManager.default
    if let data = try? Data(contentsOf: index),
       let saved = try? JSONDecoder().decode([ReserveFile].self, from: data) {
      files = saved.filter { $0.valid(in: folder) }
    }
    let keep = Set(files.map { $0.url(in: folder).lastPathComponent } + [index.lastPathComponent])
    for url in (try? fm.contentsOfDirectory(at: folder, includingPropertiesForKeys: nil)) ?? [] where !keep.contains(url.lastPathComponent) {
      try? fm.removeItem(at: url)
    }
    let store = LibraryStore.shared
    Publishers.CombineLatest3(store.$playCounts, store.$recentIds, store.$downloadedIds)
      .debounce(for: .seconds(2), scheduler: RunLoop.main)
      .sink { [weak self] _ in self?.refresh() }.store(in: &subscriptions)
    store.$offlineMode.removeDuplicates().receive(on: RunLoop.main)
      .sink { [weak self] value in self?.paused = value; self?.refresh() }.store(in: &subscriptions)
    let pathMonitor = NWPathMonitor()
    monitor = pathMonitor
    pathMonitor.pathUpdateHandler = { [weak self, weak pathMonitor] path in
      let lost = path.status != .satisfied
      let allowed = !lost && path.usesInterfaceType(.wifi) && !path.isExpensive && !path.isConstrained
      Task { @MainActor in
        guard let self, self.enabled, self.monitor === pathMonitor else { return }
        self.disconnected = lost
        self.wifi = allowed
        self.refresh()
      }
    }
    pathMonitor.start(queue: DispatchQueue(label: "lume.reserve.wifi", qos: .utility))
    refresh()
  }

  func setEnabled(_ value: Bool) {
    guard enabled != value else { return }
    enabled = value
    UserDefaults.standard.set(value, forKey: Self.key)
    if value { start(); return }
    stopFilling()
    subscriptions.removeAll()
    monitor?.cancel()
    monitor = nil
    started = false
    disconnected = false
    wifi = false
    files = []
    retryAfter.removeAll()
    try? FileManager.default.removeItem(at: folder)
  }

  func url(for track: Track) -> URL? {
    guard enabled, !track.deviceAudio, !["Radio", "Podcast"].contains(track.sourceService),
          let file = files.first(where: { ReservePolicy.same($0.track, track) }) else { return nil }
    guard file.valid(in: folder) else { discard(file.url(in: folder)); return nil }
    return file.url(in: folder)
  }

  func discard(_ url: URL) {
    guard files.contains(where: { $0.url(in: folder) == url }) else { return }
    replace(with: files.filter { $0.url(in: folder) != url })
  }

  private func replace(with next: [ReserveFile]) {
    guard files != next else { return }
    let keep = Set(next.map(\.id))
    for file in files where !keep.contains(file.id) { try? FileManager.default.removeItem(at: file.url(in: folder)) }
    files = next
    try? JSONEncoder().encode(next).write(to: index, options: .atomic)
  }

  private func picks() -> [Track] {
    let s = LibraryStore.shared
    return ReservePolicy.picks(s.recentTracks.filter { !s.isDownloaded($0) }, counts: s.playCounts)
  }

  private func stopFilling() {
    task?.cancel()
    task = nil
    preparing = false
  }

  func refresh() {
    guard enabled, started else { return }
    let store = LibraryStore.shared
    replace(with: files.filter { $0.valid(in: folder) && !store.isDownloaded($0.track) && !MusicStyle.hidden($0.track) })
    guard canFill else { stopFilling(); return }
    guard task == nil else { return }
    task = Task(priority: .utility) { [weak self] in
      guard let self else { return }
      await self.fill()
      if !Task.isCancelled { self.preparing = false; self.task = nil }
    }
  }

  private func fill() async {
    let fm = FileManager.default
    try? fm.createDirectory(at: folder, withIntermediateDirectories: true)
    retryAfter = retryAfter.filter { $0.value > Date() }
    var attempted = Set<String>()
    while canFill, !Task.isCancelled {
      let targets = picks()
      let ordered = targets.compactMap { t in files.first { ReservePolicy.same($0.track, t) } }
      let old = files.filter { !ordered.contains($0) }
      replace(with: ordered + old)
      guard let track = targets.first(where: {
        !attempted.contains($0.id) && retryAfter[$0.id] == nil && url(for: $0) == nil
      }) else {
        if targets.isEmpty { replace(with: []) }
        break
      }
      attempted.insert(track.id)
      let available = (try? folder.resourceValues(forKeys: [.volumeAvailableCapacityKey]).volumeAvailableCapacity) ?? 0
      guard available > 150 * 1024 * 1024 else { break }
      preparing = true
      guard let result = await Self.prepare(track, in: folder) else {
        if Task.isCancelled { return }
        retryAfter[track.id] = Date().addingTimeInterval(900)
        continue
      }
      let nextURL = result.url(in: folder)
      guard canFill, !Task.isCancelled, result.valid(in: folder),
            let rank = picks().firstIndex(where: { $0.id == track.id }), url(for: result.track) == nil else {
        try? fm.removeItem(at: nextURL)
        continue
      }
      var next = files
      next.insert(result, at: min(rank, next.count))
      while next.count > ReservePolicy.limit || next.reduce(Int64(0), { $0 + $1.bytes }) > ReservePolicy.budget {
        next.removeLast()
      }
      if !next.contains(result) {
        try? fm.removeItem(at: nextURL)
        retryAfter[track.id] = Date().addingTimeInterval(3600)
      } else {
        replace(with: next)
      }
    }
  }

  nonisolated private static func prepare(_ track: Track, in folder: URL) async -> ReserveFile? {
    guard let vid = await MusicEngine.shared.resolveVideoId(for: track), !Task.isCancelled,
          let stream = await MusicEngine.shared.resolveStream(videoId: vid), !Task.isCancelled else { return nil }
    let id = UUID()
    let work = folder.appendingPathComponent(id.uuidString, isDirectory: true)
    let fm = FileManager.default
    do {
      try fm.createDirectory(at: work, withIntermediateDirectories: false)
      defer { try? fm.removeItem(at: work) }
      var request = URLRequest(url: stream.url, timeoutInterval: 45)
      request.allowsCellularAccess = false
      request.allowsConstrainedNetworkAccess = false
      request.allowsExpensiveNetworkAccess = false
      request.networkServiceType = .background
      for (k, v) in stream.headers { request.setValue(v, forHTTPHeaderField: k) }
      request.setValue("bytes=0-", forHTTPHeaderField: "Range")
      let raw = work.appendingPathComponent("audio.dl.mp4")
      _ = try await NativeFileDownloader.download(request: request, destination: raw, reserve: true, onProgress: { _ in })
      guard !Task.isCancelled,
            let output = await DownloadManager.stripVideoTrackPassthrough(from: raw, toM4A: work.appendingPathComponent("audio.m4a"), fallbackMP4: work.appendingPathComponent("audio.mp4")),
            let bytes = try fm.attributesOfItem(atPath: output.path)[.size] as? Int64, bytes <= ReservePolicy.fileLimit,
            let audio = try await AVURLAsset(url: output).loadTracks(withMediaType: .audio).first else { return nil }
      let seconds = try await audio.load(.timeRange).duration.seconds
      guard seconds.isFinite, seconds > 0, !Task.isCancelled else { return nil }
      var song = track
      song.videoId = vid
      song.duration = seconds
      let result = ReserveFile(track: song, id: id, ext: output.pathExtension, bytes: bytes)
      try fm.moveItem(at: output, to: result.url(in: folder))
      return result
    } catch { return nil }
  }
}

struct ReserveSetting: View {
  @ObservedObject private var reserve = OfflineReserve.shared
  var body: some View {
    Toggle(isOn: Binding(get: { reserve.enabled }, set: { reserve.setEnabled($0) })) {
      SettingsLabel(L("Reserva offline"), "waveform.circle", SettingsTint.mint,
        subtitle: L("Guarda até 20 músicas no Wi-Fi (200 MB). Desativar limpa só a reserva."))
    }
  }
}

private struct ReserveArtwork: View {
  let size: CGFloat
  var body: some View {
    ZStack {
      RoundedRectangle(cornerRadius: size * 0.24, style: .continuous)
        .fill(LinearGradient(colors: [Color(hex: 0x446689), Color(hex: 0x163755), Color(hex: 0x056057)],
                              startPoint: .topLeading, endPoint: .bottomTrailing))
      Image(systemName: "waveform")
        .font(.system(size: size * 0.46, weight: .bold, design: .rounded))
        .foregroundStyle(LinearGradient(colors: [Theme.sky, Theme.mint], startPoint: .topLeading, endPoint: .bottomTrailing))
      Image(systemName: "checkmark.circle.fill")
        .symbolRenderingMode(.palette).foregroundStyle(Color(hex: 0x153852), Theme.mint)
        .font(.system(size: size * 0.28, weight: .bold))
        .offset(x: size * 0.28, y: size * 0.28)
        .opacity(OfflineReserve.shared.tracks.isEmpty ? 0 : 1)
    }
    .frame(width: size, height: size)
    .accessibilityHidden(true)
  }
}

struct ReserveCard: View {
  @ObservedObject private var reserve = OfflineReserve.shared
  @State private var show = false
  var body: some View {
    if reserve.enabled {
      Button { reserve.refresh(); show = true } label: {
        HStack(spacing: 13) {
          ReserveArtwork(size: 58)
          VStack(alignment: .leading, spacing: 4) {
            Text(L("Reserva offline")).font(Theme.font(17, .bold)).foregroundStyle(Theme.text)
            Text(reserve.tracks.isEmpty ? reserve.status : reserve.summary)
              .font(Theme.font(14, .medium)).foregroundStyle(Theme.secondary)
            if !reserve.tracks.isEmpty && (reserve.disconnected || reserve.paused) {
              Text(reserve.status).font(Theme.font(12, .bold)).foregroundStyle(Theme.accent)
            }
          }
          Spacer()
          if reserve.preparing { ProgressView().controlSize(.small) }
          Image(systemName: "chevron.right").font(.subheadline.bold()).foregroundStyle(Theme.secondary)
        }
        .multilineTextAlignment(.leading)
        .padding(14)
        .background(Theme.canvasRaised, in: RoundedRectangle(cornerRadius: 21, style: .continuous))
        .overlay(RoundedRectangle(cornerRadius: 21).stroke(Theme.mint.opacity(0.24)))
      }
      .buttonStyle(.plain)
      .padding(.horizontal, FeedLayout.gutter)
      .sheet(isPresented: $show) { ReserveSheet() }
    }
  }
}

private struct ReserveSheet: View {
  @Environment(\.dismiss) private var dismiss
  @ObservedObject private var reserve = OfflineReserve.shared

  private func play(_ track: Track, in list: [Track]) {
    AudioPlayer.shared.play(track, in: list, context: L("Reserva offline"), reserve: true)
    dismiss()
  }

  var body: some View {
    let songs = reserve.tracks
    NavigationStack {
      ScrollView {
        LazyVStack(spacing: 12) {
          ReserveArtwork(size: 132)
          Text(L("Reserva offline")).font(Theme.font(26, .bold)).foregroundStyle(Theme.text)
          Text(reserve.summary).font(Theme.font(17, .semibold)).foregroundStyle(Theme.accent)
          HStack {
            if reserve.preparing { ProgressView().controlSize(.small) }
            Text(reserve.status).font(Theme.font(14, .medium)).foregroundStyle(Theme.secondary)
          }
          Text(L("Suas mais ouvidas e as recentes, atualizadas no Wi-Fi. Se precisar de espaço, o sistema pode liberar a reserva."))
            .font(Theme.font(14)).foregroundStyle(Theme.secondary).multilineTextAlignment(.center)
          if let first = songs.first {
            HStack(spacing: 12) {
              Button { play(first, in: songs) } label: {
                Label(L("Tocar"), systemImage: "play.fill").frame(maxWidth: .infinity)
              }.buttonStyle(.borderedProminent)
              Button {
                let mixed = songs.shuffled()
                if let start = mixed.first { play(start, in: mixed) }
              } label: {
                Label(L("Aleatório"), systemImage: "shuffle").frame(maxWidth: .infinity)
              }.buttonStyle(.bordered)
            }
            .controlSize(.large).tint(Theme.accent).padding(.vertical, 8)
            ForEach(songs) { t in
              TrackRow(track: t, queue: songs, continuesList: true, onPlay: { play(t, in: songs) })
            }
          }
        }
        .padding(.horizontal, FeedLayout.gutter)
        .padding(.bottom, 30)
      }
      .background(LinearGradient(colors: [Theme.mint.opacity(0.14), .clear], startPoint: .top, endPoint: .center).background(Theme.canvas))
      .navigationBarTitleDisplayMode(.inline)
      .toolbar {
        ToolbarItem(placement: .confirmationAction) {
          Button(L("Fechar")) { dismiss() }
        }
      }
    }
    .presentationDragIndicator(.visible)
  }
}
