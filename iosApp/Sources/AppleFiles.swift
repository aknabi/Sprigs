import CryptoKit
import Foundation
import Security
import SQLite3

// Per-installation file key. Losing it never replaces the existing vault.
struct AppleFiles: ProfileStorage {
  private let folder: URL
  private let key: SymmetricKey

  private static func location(_ profile: String) throws -> URL {
    guard AppleProfiles.valid(profile) else { throw DeviceError.invalid }
    return try FileManager.default.url(
      for: .applicationSupportDirectory, in: .userDomainMask, appropriateFor: nil, create: true
    ).appendingPathComponent(
      profile == AppleProfiles.main ? "Sprigs4" : "Sprigs4-" + profile, isDirectory: true)
  }
  private static func secret(_ profile: String) -> [String: Any] {
    [
      kSecClass as String: kSecClassGenericPassword,
      kSecAttrService as String: Bundle.main.bundleIdentifier ?? "Messaging",
      kSecAttrAccount as String: profile == AppleProfiles.main
        ? "local-vault-v4" : "local-vault-v4-" + profile,
      kSecUseDataProtectionKeychain as String: true,
    ]
  }

  /// Erases this profile or keeps it whole. Its folder moves aside first, so a new profile
  /// with the same name never meets files of an old key. Without the key they are unreadable.
  static func erase(_ profile: String) throws {
    let fm = FileManager.default
    let folder = try location(profile)
    let aside = folder.deletingLastPathComponent()
      .appendingPathComponent("Erased-" + UUID().uuidString, isDirectory: true)
    let stored = fm.fileExists(atPath: folder.path)
    if stored { try fm.moveItem(at: folder, to: aside) }
    let status = SecItemDelete(secret(profile) as CFDictionary)
    guard status == errSecSuccess || status == errSecItemNotFound else {
      if stored { try fm.moveItem(at: aside, to: folder) }
      throw DeviceError.unavailable
    }
    if stored { try? fm.removeItem(at: aside) }
  }

  init(profile: String = AppleProfiles.main) throws {
    let fm = FileManager.default
    folder = try Self.location(profile)
    try fm.createDirectory(at: folder, withIntermediateDirectories: true)
    var location = folder
    var flags = URLResourceValues()
    flags.isExcludedFromBackup = true
    try location.setResourceValues(flags)
    let query = Self.secret(profile)
    var search = query
    search[kSecReturnData as String] = true
    var result: CFTypeRef?
    let status = SecItemCopyMatching(search as CFDictionary, &result)
    if status == errSecSuccess, let data = result as? Data, data.count == 32 {
      key = SymmetricKey(data: data)
    } else {
      guard status == errSecItemNotFound,
        !fm.fileExists(atPath: folder.appendingPathComponent("profile.sqlite").path)
      else { throw DeviceError.unavailable }
      let fresh = SymmetricKey(size: .bits256)
      var add = query
      add[kSecValueData as String] = fresh.withUnsafeBytes { Data($0) }
      add[kSecAttrAccessible as String] = kSecAttrAccessibleWhenUnlockedThisDeviceOnly
      guard SecItemAdd(add as CFDictionary, nil) == errSecSuccess else {
        throw DeviceError.unavailable
      }
      key = fresh
    }
  }
  // Each independently sealed record is committed atomically. Use a short-lived
  // connection so background suspension cannot leave an idle write transaction.
  private func run(_ sql: String, id: String, body: Data? = nil) throws -> Data? {
    var db: OpaquePointer?
    let path = folder.appendingPathComponent("profile.sqlite").path
    defer { sqlite3_close(db) }
    guard sqlite3_open_v2(path, &db, SQLITE_OPEN_CREATE | SQLITE_OPEN_READWRITE, nil) == SQLITE_OK,
      sqlite3_busy_timeout(db, 5000) == SQLITE_OK,
      sqlite3_exec(db, "CREATE TABLE IF NOT EXISTS records (id BLOB PRIMARY KEY, body BLOB NOT NULL)", nil, nil, nil) == SQLITE_OK
    else { throw DeviceError.unavailable }
    var statement: OpaquePointer?
    defer { sqlite3_finalize(statement) }
    guard sqlite3_prepare_v2(db, sql, -1, &statement, nil) == SQLITE_OK else {
      throw DeviceError.unavailable
    }
    func bind(_ data: Data, _ n: Int32) throws {
      let transient = unsafeBitCast(-1, to: sqlite3_destructor_type.self)
      guard data.count <= Int32.max,
        data.withUnsafeBytes({ sqlite3_bind_blob(statement, n, $0.baseAddress, Int32($0.count), transient) }) == SQLITE_OK
      else { throw DeviceError.unavailable }
    }
    let index = HKDF<SHA256>.deriveKey(inputKeyMaterial: key, info: Data("sprigs/index/4".utf8), outputByteCount: 32)
    try bind(Data(HMAC<SHA256>.authenticationCode(for: Data(id.utf8), using: index)), 1)
    if let body { try bind(body, 2) }
    switch sqlite3_step(statement) {
    case SQLITE_DONE: return nil
    case SQLITE_ROW:
      guard let bytes = sqlite3_column_blob(statement, 0) else { throw DeviceError.invalid }
      return Data(bytes: bytes, count: Int(sqlite3_column_bytes(statement, 0)))
    default: throw DeviceError.unavailable
    }
  }
  func remove(_ id: String) throws {
    _ = try run("DELETE FROM records WHERE id=?", id: id)
  }
  func read(_ id: String) throws -> Data? {
    guard let data = try run("SELECT body FROM records WHERE id=?", id: id) else { return nil }
    return try AES.GCM.open(
      AES.GCM.SealedBox(combined: data), using: key, authenticating: Data(id.utf8))
  }
  func write(_ data: Data, id: String) throws {
    guard let encrypted = try AES.GCM.seal(data, using: key, authenticating: Data(id.utf8)).combined
    else { throw DeviceError.invalid }
    _ = try run("INSERT OR REPLACE INTO records VALUES(?,?)", id: id, body: encrypted)
  }
}
