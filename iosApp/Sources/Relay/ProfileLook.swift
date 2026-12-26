import Foundation

/// How a profile looks to its owner. It is a record of its own beside the profile, so no
/// message, name card or request can contain it. Erased with the profile.
struct ProfileLook: Codable, Equatable, Sendable {
  enum Accent: String, CaseIterable, Sendable { case orange, rose, plum, blue, teal, olive }
  enum Symbol: String, CaseIterable, Sendable {
    case leaf, home, work, study, heart, star, music, travel
  }
  static let labelLimit = 24
  static let photoLimit = 48_000

  let label: String
  var accent = Accent.orange
  var symbol: Symbol?
  var photo: Data?

  init(_ label: String = "", accent: Accent = .orange, symbol: Symbol? = nil, photo: Data? = nil) {
    let words = label.filter { $0.unicodeScalars.allSatisfy { $0.properties.generalCategory != .control } }
    self.label = Self.clip(words.trimmingCharacters(in: .whitespacesAndNewlines))
      .trimmingCharacters(in: .whitespacesAndNewlines)
    self.accent = accent
    self.symbol = symbol
    self.photo = photo.flatMap { (1...Self.photoLimit).contains($0.count) ? $0 : nil }
  }
  /// At most the limit in UTF-16 units, as in the other clients, and never half a character.
  static func clip(_ text: String) -> String {
    var out = ""
    for c in text {
      if out.utf16.count + String(c).utf16.count > labelLimit { break }
      out.append(c)
    }
    return out
  }
  /// The first letter, number or emoji of the first two words that have one. All clients read
  /// protocol/fixtures/initials.json.
  static func initials(_ name: String) -> String {
    let shown: Set<Unicode.GeneralCategory> = [
      .uppercaseLetter, .lowercaseLetter, .titlecaseLetter, .modifierLetter, .otherLetter,
      .decimalNumber, .letterNumber, .otherNumber, .otherSymbol,
    ]
    return name.split(whereSeparator: \.isWhitespace).compactMap { word in
      word.first { $0.unicodeScalars.contains { shown.contains($0.properties.generalCategory) } }
    }.prefix(2).map { String($0) }.joined().uppercased()
  }

  private enum Keys: String, CodingKey { case label, accent, symbol, photo }
  // An unknown value falls back to the plain look. It never keeps a profile from opening.
  init(from decoder: Decoder) throws {
    let box = try decoder.container(keyedBy: Keys.self)
    func text(_ key: Keys) -> String { (try? box.decode(String.self, forKey: key)) ?? "" }
    self.init(
      text(.label), accent: Accent(rawValue: text(.accent)) ?? .orange,
      symbol: Symbol(rawValue: text(.symbol)), photo: try? box.decode(Data.self, forKey: .photo))
  }
  func encode(to encoder: Encoder) throws {
    var box = encoder.container(keyedBy: Keys.self)
    try box.encode(label, forKey: .label)
    try box.encode(accent.rawValue, forKey: .accent)
    try box.encodeIfPresent(symbol?.rawValue, forKey: .symbol)
    try box.encodeIfPresent(photo, forKey: .photo)
  }
}

/// One invitation of the open profile, as the person who scans it may see it.
struct PresentedCode: Equatable, Sendable {
  let id: String
  let code: String
  let uses: Int
  let until: Date
}
