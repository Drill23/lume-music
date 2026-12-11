import Foundation
import MediaPlayer
import AVFoundation
import ObjectiveC

extension Track {
  var deviceAudio: Bool { id.hasPrefix("files_") || id.hasPrefix("ipod_") }
}

// O acesso à pasta permanece aberto somente enquanto o AVURLAsset estiver em uso.
private final class FolderAccess {
  let root: URL
  init?(_ root: URL) {
    self.root = root
    guard root.startAccessingSecurityScopedResource() else { return nil }
  }
  deinit { root.stopAccessingSecurityScopedResource() }
}

enum DeviceAudio {
  private static var scopeKey: UInt8 = 0
  struct Location: Codable {
    let bookmark: Data
    let relative: String
  }
  static var index: URL {
    FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0]
      .appendingPathComponent("AudioLocations", isDirectory: true)
  }
  static func asset(for track: Track) -> AVURLAsset? {
    if track.id.hasPrefix("ipod_"), let id = UInt64(track.id.dropFirst(5)),
       MPMediaLibrary.authorizationStatus() == .authorized {
      let query = MPMediaQuery.songs()
      query.addFilterPredicate(MPMediaPropertyPredicate(value: NSNumber(value: id), forProperty: MPMediaItemPropertyPersistentID))
      guard let item = query.items?.first, item.persistentID == id, !item.hasProtectedAsset,
            let url = item.assetURL else { return nil }
      return AVURLAsset(url: url)
    }
    guard track.id.range(of: "^files_tr_[a-f0-9]{16}$", options: .regularExpression) != nil,
          let data = try? Data(contentsOf: index.appendingPathComponent(track.id)),
          let ref = try? PropertyListDecoder().decode(Location.self, from: data) else { return nil }
    var stale = false
    guard let root = try? URL(resolvingBookmarkData: ref.bookmark, options: [.withoutUI], relativeTo: nil, bookmarkDataIsStale: &stale),
          let access = FolderAccess(root) else { return nil }
    let file = root.appendingPathComponent(ref.relative)
    guard file.standardizedFileURL.path.hasPrefix(root.standardizedFileURL.path + "/"),
          FileManager.default.fileExists(atPath: file.path) else { return nil }
    let asset = AVURLAsset(url: file)
    objc_setAssociatedObject(asset, &scopeKey, access, .OBJC_ASSOCIATION_RETAIN_NONATOMIC)
    return asset
  }
}

extension ImportService {
  func folders(at root: URL) throws -> [ImportResult] {
    let fm = FileManager.default
    guard let access = FolderAccess(root) else { throw CocoaError(.fileReadNoPermission) }
    defer { withExtendedLifetime(access) {} }
    let bookmark = try root.bookmarkData(options: .minimalBookmark, includingResourceValuesForKeys: nil, relativeTo: nil)
    try fm.createDirectory(at: DeviceAudio.index, withIntermediateDirectories: true)
    var groups = [String: [Track]]()
    let allowed = Set(["aac","m4a","mp3","wav","aiff","aif","flac","caf","alac"])
    guard let list = fm.enumerator(at: root, includingPropertiesForKeys: [.isRegularFileKey,.isSymbolicLinkKey], options: [.skipsHiddenFiles,.skipsPackageDescendants]) else { throw CocoaError(.fileReadNoPermission) }
    let prefix = root.standardizedFileURL.path + "/"
    for case let file as URL in list {
      try Task.checkCancellation()
      guard allowed.contains(file.pathExtension.lowercased()), file.standardizedFileURL.path.hasPrefix(prefix),
            let flags = try? file.resourceValues(forKeys: [.isRegularFileKey,.isSymbolicLinkKey]),
            flags.isRegularFile == true, flags.isSymbolicLink != true else { continue }
      let relative = String(file.standardizedFileURL.path.dropFirst(prefix.count))
      let folder = file.deletingLastPathComponent()
      let id = "files_" + Track.stableId(title: relative, artist: root.path)
      let ref = DeviceAudio.Location(bookmark: bookmark, relative: relative)
      try PropertyListEncoder().encode(ref).write(to: DeviceAudio.index.appendingPathComponent(id), options: .atomic)
      groups[folder.path, default: []].append(Track(id: id, title: file.deletingPathExtension().lastPathComponent,
        artist: "", album: folder.lastPathComponent, sourceService: "Arquivos"))
    }
    if groups.isEmpty { throw NSError(domain: "LumeMusic", code: 22, userInfo: [NSLocalizedDescriptionKey: L("Nenhuma música compatível nessa pasta.")]) }
    return groups.keys.sorted().map { path in
      ImportResult(playlistName: URL(fileURLWithPath: path).lastPathComponent, sourceBadge: "Arquivos", artworkURL: "",
                   tracks: groups[path, default: []].sorted { $0.title.localizedStandardCompare($1.title) == .orderedAscending })
    }
  }
}
