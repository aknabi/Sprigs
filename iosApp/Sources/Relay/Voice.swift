import Foundation

#if canImport(FoundationNetworking)
  import FoundationNetworking
#endif

/// What this device knows about a voice message. Part of the sealed index and never sent.
struct VoiceNote: Codable, Equatable, Sendable {
  static let limit = 120.0
  static let bars = 40
  static let speeds: [Float] = [1, 1.5, 2]
  /// After how many days cleanup may remove one. Off unless one of them was chosen.
  static let days = [7, 30, 90]

  /// Messages here have no time of their own, so age counts from when this version first saw one.
  var seen: Date
  /// The bars and length, once it was played here.
  var wave: String?
  var seconds: Double?
  /// What this device wrote out by itself.
  var words: String?
  /// Its encrypted parts stay here under these names, and cleanup leaves it alone.
  var parts: [String]?
  /// Cleanup took its key. It can't be played here any more.
  var cleaned: Bool?
  var keep: Bool { parts != nil }

  /// The loudest moment of each part as one hex digit. The loudest of all is f.
  static func wave(_ count: Int, _ size: Int, _ sample: (Int) -> Float) -> String {
    let peaks = (0..<count).map { i in
      (i * size / count..<(i + 1) * size / count).reduce(Float(0)) { max($0, abs(sample($1))) }
    }
    let top = peaks.max() ?? 0
    return peaks.map {
      String(top > 0 ? Int((Double($0) / Double(top) * 15).rounded()) : 0, radix: 16)
    }.joined()
  }
}

extension Line {
  var isVoice: Bool { !body.isEmpty && file?.type.hasPrefix("audio/") == true }
}
extension MediaDescriptor {
  var parts: [String] { chunks ?? [hash] }
}

/// How far this device's clock is from the service's. Nothing is cleaned up in doubt.
final class ServiceClock: @unchecked Sendable {
  private let lock = NSLock()
  private var value: TimeInterval?
  var skew: TimeInterval? { lock.withLock { value } }
  func note(_ reply: HTTPURLResponse) {
    guard let text = reply.value(forHTTPHeaderField: "Date") else { return }
    let format = DateFormatter()
    format.locale = Locale(identifier: "en_US_POSIX")
    format.timeZone = TimeZone(identifier: "GMT")
    format.dateFormat = "EEE, dd MMM yyyy HH:mm:ss zzz"
    guard let date = format.date(from: text) else { return }
    lock.withLock { value = date.timeIntervalSinceNow }
  }
}

/// Parts on this device. With `keep` it gets every one that isn't there yet.
struct KeptParts: Sendable {
  var read: @Sendable (String) throws -> Data?
  var write: @Sendable (Data, String) throws -> Void
  var keep = false
  static let none = KeptParts(read: { _ in nil }, write: { _, _ in })
}
