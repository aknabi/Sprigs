import Foundation

/// Independent profiles on one device. Each ID has its own folder, Keychain key and records.
/// The first one keeps the names earlier releases used, so an existing inbox opens in place.
enum AppleProfiles {
  static let main = "main"
  static let limit = 8

  static func valid(_ id: String) -> Bool {
    id == main
      || (id.utf8.count == 32
        && id.utf8.allSatisfy { (48...57).contains($0) || (97...102).contains($0) })
  }
  static var all: [String] {
    var seen = Set<String>()
    let saved = (UserDefaults.standard.stringArray(forKey: "profiles") ?? [main])
      .filter { valid($0) && seen.insert($0).inserted }
    return saved.isEmpty ? [main] : saved
  }
  static var current: String {
    let id = UserDefaults.standard.string(forKey: "profile") ?? main
    let known = all
    return known.contains(id) ? id : known[0]
  }
  static func select(_ id: String) throws {
    let known = all
    guard valid(id), known.contains(id) || known.count < limit else { throw DeviceError.invalid }
    if !known.contains(id) { UserDefaults.standard.set(known + [id], forKey: "profiles") }
    UserDefaults.standard.set(id, forKey: "profile")
  }
  static func remove(_ id: String) {
    let left = all.filter { $0 != id }
    UserDefaults.standard.set(left, forKey: "profiles")
    UserDefaults.standard.set(left.first ?? main, forKey: "profile")
  }
  static func newID() -> String {
    UUID().uuidString.lowercased().replacingOccurrences(of: "-", with: "")
  }
  /// Notification identifiers of the first profile stay as they were.
  static func tag(_ kind: String, _ id: String) -> String { id == main ? kind : kind + "/" + id }
}
