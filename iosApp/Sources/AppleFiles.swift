import CryptoKit
import Foundation
import Security

// Per-installation file key. Losing it never replaces the existing vault.
struct AppleFiles: ProfileStorage {
  private let folder: URL
  private let key: SymmetricKey

  init() throws {
    let fm = FileManager.default
    folder = try fm.url(
      for: .applicationSupportDirectory, in: .userDomainMask, appropriateFor: nil, create: true
    ).appendingPathComponent("Messaging", isDirectory: true)
    try fm.createDirectory(at: folder, withIntermediateDirectories: true)
    var location = folder
    var flags = URLResourceValues()
    flags.isExcludedFromBackup = true
    try location.setResourceValues(flags)
    let query: [String: Any] = [
      kSecClass as String: kSecClassGenericPassword,
      kSecAttrService as String: Bundle.main.bundleIdentifier ?? "Messaging",
      kSecAttrAccount as String: "local-vault-v1",
      kSecUseDataProtectionKeychain as String: true,
    ]
    var search = query
    search[kSecReturnData as String] = true
    var result: CFTypeRef?
    let status = SecItemCopyMatching(search as CFDictionary, &result)
    if status == errSecSuccess, let data = result as? Data, data.count == 32 {
      key = SymmetricKey(data: data)
    } else {
      guard status == errSecItemNotFound,
        !fm.fileExists(atPath: folder.appendingPathComponent("index").path)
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
  func remove(_ id: String) throws {
    let url = folder.appendingPathComponent(id)
    if FileManager.default.fileExists(atPath: url.path) {
      try FileManager.default.removeItem(at: url)
    }
  }
  func read(_ id: String) throws -> Data? {
    let url = folder.appendingPathComponent(id)
    guard FileManager.default.fileExists(atPath: url.path) else { return nil }
    return try AES.GCM.open(
      AES.GCM.SealedBox(combined: Data(contentsOf: url)), using: key, authenticating: Data(id.utf8))
  }
  func write(_ data: Data, id: String) throws {
    guard let encrypted = try AES.GCM.seal(data, using: key, authenticating: Data(id.utf8)).combined
    else { throw DeviceError.invalid }
    try encrypted.write(to: folder.appendingPathComponent(id), options: .atomic)
  }
}
