import Foundation

/// The name and photo people share about themselves. A card never travels by itself: its owner sends
/// it, and it shows only after the other person accepts. It proves nothing, and touches no key.
struct SharedCard: Codable, Equatable, Sendable {
  /// A shared photo is a JPEG of at most this many bytes, so a card fits one message.
  static let photoLimit = 8000
  static let sideLimit = 512

  /// Names this very card, so an answer can't reach a newer one.
  var id = UUID().uuidString
  var name: String
  var photo: Data?
  /// A name signed for the whole connection, as earlier releases send it. The photo stays.
  var nameOnly: Bool?

  /// The name and photo alone decide whether two of them say the same.
  func matches(_ other: SharedCard) -> Bool { name == other.name && photo == other.photo }

  private struct Wire: Codable {
    let name, photo: String
  }
  func body() throws -> String {
    let data = try JSONEncoder().encode(
      Wire(name: name, photo: photo?.base64EncodedString() ?? ""))
    return String(decoding: data, as: UTF8.self)
  }
  /// Anything but a small, complete card is refused.
  static func read(_ body: String) -> SharedCard? {
    guard let wire = try? JSONDecoder().decode(Wire.self, from: Data(body.utf8)),
      validName(wire.name)
    else { return nil }
    if wire.photo.isEmpty { return SharedCard(name: wire.name) }
    guard wire.photo.utf8.count <= (photoLimit + 2) / 3 * 4,
      let photo = Data(base64Encoded: wire.photo), validPhoto(photo)
    else { return nil }
    return SharedCard(name: wire.name, photo: photo)
  }
  /// The card in a direct message, or nil if it is another kind of message.
  static func event(_ body: String) -> (id: String, card: SharedCard?)? {
    // A cheap look first. Nearly every message is something else.
    guard body.contains("\"card\""),
      let e = try? JSONDecoder().decode(ChatEvent.self, from: Data(body.utf8)),
      e.type == "card", e.group.isEmpty
    else { return nil }
    return (e.id, read(e.body))
  }

  // Marks nobody sees could make one name pass for another. Joiners stay, because Persian and many
  // emoji need them.
  static func validName(_ name: String) -> Bool {
    (1...40).contains(name.utf16.count) && name.utf8.count <= 120
      && name == name.trimmingCharacters(in: .whitespacesAndNewlines)
      && name.unicodeScalars.allSatisfy {
        let kind = $0.properties.generalCategory
        return kind != .control && (kind != .format || $0.value == 0x200c || $0.value == 0x200d)
      }
  }
  static func validPhoto(_ data: Data) -> Bool {
    guard data.count <= photoLimit, let size = jpegSize(data) else { return false }
    return (1...sideLimit).contains(size.0) && (1...sideLimit).contains(size.1)
  }
  /// The size a JPEG states, or nil. It is read before anything decodes the picture, because a few
  /// bytes can claim a huge one.
  static func jpegSize(_ data: Data) -> (Int, Int)? {
    let b = [UInt8](data)
    func two(_ i: Int) -> Int? { i + 1 < b.count ? Int(b[i]) << 8 | Int(b[i + 1]) : nil }
    guard two(0) == 0xffd8 else { return nil }
    var size: (Int, Int)?
    var i = 2
    while i < b.count, b[i] == 0xff {
      while i < b.count, b[i] == 0xff { i += 1 }
      guard i < b.count, let length = two(i + 1) else { return nil }
      let mark = b[i]
      i += 1
      guard (0xc0...0xfe).contains(mark), !(0xd0...0xd9).contains(mark), length >= 2,
        i + length <= b.count
      else { return nil }
      if mark == 0xda { return size }
      if mark <= 0xcf, ![0xc4, 0xc8, 0xcc].contains(mark) {
        guard size == nil, mark <= 0xc2, length >= 8, b[i + 2] == 8, let w = two(i + 5),
          let h = two(i + 3)
        else { return nil }
        size = (w, h)
      }
      i += length
    }
    return nil
  }
  /// Both read as the same name. Letters that only look alike are not recognized.
  static func same(_ a: String, _ b: String) -> Bool { plain(a) == plain(b) }
  private static func plain(_ name: String) -> String {
    let shown = String(
      String.UnicodeScalarView(
        name.precomposedStringWithCompatibilityMapping.unicodeScalars.filter {
          $0.properties.generalCategory != .format
        }))
    return shown.split(whereSeparator: \.isWhitespace).joined(separator: " ").lowercased()
  }
}

/// One line of the local history. It names no key, because names and photos never change one.
struct NameChange: Codable, Equatable, Sendable {
  enum Kind: String, Codable, Sendable { case name, photo, sent, contact, contactPhoto }
  static let limit = 100
  let at: Date
  let kind: Kind
  var who: String?
  var from = ""
  var to = ""
  var photo = false
  var count = 0
}

/// What this profile last handed over for one contact. Whether they use it is never reported back.
struct ToldCard: Codable, Equatable, Sendable {
  let event: String
  let name: String
  let photo: Bool
  let at: Date
}

/// What a profile shares, and with whom. Part of the sealed index.
struct SharedIdentity: Codable, Sendable {
  var photo: Data?
  var history = [NameChange]()
  /// Cards that haven't left yet. Only the newest for each contact.
  var waiting = [String: SharedCard]()
  var told = [String: ToldCard]()
  /// How a contact knows this profile, once its name has changed.
  var shownAs = [String: String]()
  mutating func log(_ item: NameChange) {
    history = Array(([item] + history).prefix(NameChange.limit))
  }
}
