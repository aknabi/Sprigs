import Foundation

#if canImport(FoundationNetworking)
  import FoundationNetworking
#endif
#if canImport(CryptoKit)
  import CryptoKit
#else
  import Crypto
#endif

extension Data {
  var base64URL: String {
    base64EncodedString().replacingOccurrences(of: "+", with: "-")
      .replacingOccurrences(of: "/", with: "_").replacingOccurrences(of: "=", with: "")
  }
  init?(base64URL value: String) {
    let s = value.replacingOccurrences(of: "-", with: "+").replacingOccurrences(of: "_", with: "/")
    self.init(base64Encoded: s + String(repeating: "=", count: (4 - s.count % 4) % 4))
  }
}
enum MediaIssue: Error { case gone, limited }
enum DeviceError: Error { case invalid, pending, unavailable }
struct DeviceProfile: Codable, Sendable {
  private(set) var name: String
  let origin: String
  let identity: Data
  let device: Data
  static func validOrigin(_ origin: String) -> Bool {
    guard let url = URLComponents(string: origin), let host = url.host, !host.isEmpty,
      url.user == nil, url.password == nil, url.query == nil, url.fragment == nil, url.path.isEmpty,
      (1...65535).contains(url.port ?? 443)
    else { return false }
    return url.scheme == "https" || (url.scheme == "http" && host == "127.0.0.1")
  }
  init(name: String, origin: String) throws {
    guard Self.validOrigin(origin), !name.isEmpty, name.utf8.count <= 120, name.utf16.count <= 40,
      name.rangeOfCharacter(from: .controlCharacters) == nil
    else { throw DeviceError.invalid }
    self.origin = origin
    self.name = name
    identity = P256.Signing.PrivateKey().rawRepresentation
    device = P256.Signing.PrivateKey().rawRepresentation
  }
  /// The same profile with another name. No key changes.
  func named(_ name: String) throws -> DeviceProfile {
    guard SharedCard.validName(name) else { throw DeviceError.invalid }
    var copy = self
    copy.name = name
    return copy
  }
  func card(session: String, sender: String) throws -> String {
    let signing = try P256.Signing.PrivateKey(rawRepresentation: identity)
    let encoded = Data(name.utf8).base64URL
    let text = "Sprigs/profile/v2/" + session + "/" + sender + "/" + encoded
    let signature = try signing.signature(for: Data(text.utf8)).derRepresentation
    return ["sp2", signing.publicKey.derRepresentation.base64URL, signature.base64URL, encoded]
      .joined(separator: ".")
  }
  static func verify(_ card: String, session: String, sender: String) throws -> (String, String) {
    let parts = card.components(separatedBy: ".")
    guard parts.count == 4, parts[0] == "sp2", let pub = Data(base64URL: parts[1]),
      let proof = Data(base64URL: parts[2]),
      let label = Data(base64URL: parts[3]), let name = String(data: label, encoding: .utf8),
      !name.isEmpty, name.utf16.count <= 40,
      name.rangeOfCharacter(from: .controlCharacters) == nil
    else { throw DeviceError.invalid }
    let verifier = try P256.Signing.PublicKey(derRepresentation: pub)
    let signature = try P256.Signing.ECDSASignature(derRepresentation: proof)
    let text = "Sprigs/profile/v2/" + session + "/" + sender + "/" + parts[3]
    guard verifier.isValidSignature(signature, for: Data(text.utf8)) else {
      throw DeviceError.invalid
    }
    return (name, parts[1])
  }
}
final class NoRedirect: NSObject, URLSessionTaskDelegate {
  func urlSession(
    _ session: URLSession, task: URLSessionTask,
    willPerformHTTPRedirection response: HTTPURLResponse,
    newRequest request: URLRequest,
    completionHandler: @escaping (URLRequest?) -> Void
  ) {
    completionHandler(nil)
  }
}
struct Registration: Sendable {
  let status: String
  var methods: [String] = []
  var tickets: [String] = []
  var id: String = ""
  var link: URL?
}
/// Its name can change while connections use it.
private final class CurrentProfile: @unchecked Sendable {
  private let lock = NSLock()
  private var value: DeviceProfile
  private var stopped = false
  var paused: Bool { lock.withLock { stopped } }
  func pause(_ value: Bool) { lock.withLock { stopped = value } }
  init(_ value: DeviceProfile) { self.value = value }
  func get() -> DeviceProfile { lock.withLock { value } }
  func set(_ next: DeviceProfile) { lock.withLock { value = next } }
}
actor DeviceAccess {
  private nonisolated let current: CurrentProfile
  nonisolated var profile: DeviceProfile { current.get() }
  /// New contacts see this name from now on.
  nonisolated func use(_ profile: DeviceProfile) { current.set(profile) }
  // Shared by the foreground client, push registration and every existing mailbox.
  nonisolated func pause(_ value: Bool) { current.pause(value) }
  private nonisolated func requireActive() throws {
    guard !current.paused else { throw DeviceError.unavailable }
  }
  private var grant = ""
  private var expires = Date.distantPast
  private let network = URLSession(
    configuration: .ephemeral, delegate: NoRedirect(), delegateQueue: nil)
  nonisolated let clock = ServiceClock()
  init(_ profile: DeviceProfile) { current = CurrentProfile(profile) }
  private func post(_ path: String, _ fields: [String: String]) async throws -> [String: Any] {
    try requireActive()
    guard let url = URL(string: profile.origin + "/v3/" + path) else { throw DeviceError.invalid }
    var request = URLRequest(url: url, timeoutInterval: 10)
    request.httpMethod = "POST"
    request.setValue("application/json", forHTTPHeaderField: "Content-Type")
    request.httpBody = try JSONEncoder().encode(fields)
    let (data, reply) = try await network.data(for: request)
    if let http = reply as? HTTPURLResponse { clock.note(http) }
    guard let http = reply as? HTTPURLResponse, [200, 202].contains(http.statusCode),
      let result = try JSONSerialization.jsonObject(with: data) as? [String: Any]
    else { throw DeviceError.unavailable }
    return result
  }
  func register(mode: String = "", ticket: String = "", email: String = "", code: String = "")
    async throws -> Registration
  {
    let info = try await post("nonce", [:])
    guard let nonce = info["nonce"] as? String, nonce.count == 43 else { throw DeviceError.invalid }
    let methods = (info["methods"] as? [String] ?? []).filter {
      ["open", "manual", "invite", "email"].contains($0) || $0.hasPrefix("oidc-")
    }
    let tickets = info["ticketMethods"] as? [String] ?? []
    var choice = mode
    if choice.isEmpty {
      if !ticket.isEmpty && methods.contains("invite") {
        choice = "invite"
      } else if methods == ["open"] {
        choice = "open"
      } else {
        return Registration(status: "choose", methods: methods, tickets: tickets)
      }
    }
    guard methods.contains(choice) || choice == "open" || choice == "resume" else {
      throw DeviceError.invalid
    }
    let key = try P256.Signing.PrivateKey(rawRepresentation: profile.device)
    let proof = try key.signature(for: Data(("Sprigs/access/v1/" + nonce).utf8))
    let result = try await post(
      "session",
      [
        "key": key.publicKey.derRepresentation.base64URL, "nonce": nonce,
        "signature": proof.derRepresentation.base64URL,
        "name": "Apple device", "mode": choice, "ticket": ticket, "email": email, "code": code,
      ])
    guard let status = result["status"] as? String else { throw DeviceError.invalid }
    var response = Registration(
      status: status, methods: methods, tickets: tickets, id: result["id"] as? String ?? "")
    switch status {
    case "active":
      guard let session = result["session"] as? String, session.count == 43 else {
        throw DeviceError.invalid
      }
      grant = session
      expires = Date().addingTimeInterval(830)
    case "pending":
      guard response.id == MediaDescriptor.digest(key.publicKey.derRepresentation) else {
        throw DeviceError.invalid
      }
    case "email": guard choice == "email" else { throw DeviceError.invalid }
    case "signin":
      guard choice.hasPrefix("oidc-"), let raw = result["url"] as? String,
        profile.origin.hasPrefix("https://"), raw.hasPrefix(profile.origin + "/v3/signin?start="),
        let url = URL(string: raw)
      else { throw DeviceError.invalid }
      response.link = url
    default: throw DeviceError.invalid
    }
    return response
  }
  func session(ticket: String = "") async throws -> String {
    try requireActive()
    if expires > Date() { return grant }
    let result = try await register(
      mode: ticket.isEmpty ? (grant.isEmpty ? "open" : "resume") : "invite", ticket: ticket)
    try requireActive()
    guard result.status == "active" else { throw DeviceError.pending }
    return grant
  }
  func pushRegistered() async throws -> Bool {
    guard let data = try await RelayReport.read(profile.origin, grant: session()) else {
      return false
    }
    struct Status: Decodable { let registered: String }
    return try JSONDecoder().decode(Status.self, from: data).registered == "apns"
  }

  func setPush(_ token: String?) async throws {
    try requireActive()
    if token != nil, let info = try await RelayReport.check(profile.origin),
      !info.push.contains("apns")
    {
      throw DeviceError.unavailable
    }
    guard let url = URL(string: profile.origin + "/v3/push") else { throw DeviceError.invalid }
    var request = URLRequest(url: url, timeoutInterval: 8)
    request.httpMethod = token == nil ? "DELETE" : "POST"
    request.setValue(try await session(), forHTTPHeaderField: "X-Device")
    if let token {
      request.setValue("application/json", forHTTPHeaderField: "Content-Type")
      request.httpBody = try JSONEncoder().encode(["provider": "apns", "token": token])
    }
    let (_, response) = try await network.data(for: request)
    guard (response as? HTTPURLResponse)?.statusCode == 204 else { throw DeviceError.unavailable }
  }

  func directoryRequest(_ payload: Data) async throws -> Data {
    guard payload.count <= 8192, let url = URL(string: profile.origin + "/v3/names") else {
      throw HandleIssue.invalid
    }
    var request = URLRequest(url: url, timeoutInterval: 12)
    request.httpMethod = "POST"
    request.setValue("application/json", forHTTPHeaderField: "Content-Type")
    request.setValue(try await session(), forHTTPHeaderField: "X-Device")
    request.httpBody = payload
    #if os(Linux)
      let (data, reply) = try await network.data(for: request)
    #else
      let (stream, reply) = try await network.bytes(for: request)
      var data = Data()
      for try await byte in stream {
        guard data.count < 262144 else { throw HandleIssue.invalid }
        data.append(byte)
      }
    #endif
    guard data.count <= 262144, let http = reply as? HTTPURLResponse else {
      throw HandleIssue.invalid
    }
    switch http.statusCode {
    case 200: return data
    case 400: throw HandleIssue.invalid
    case 401:
      invalidate()
      throw HandleIssue.unavailable
    case 403: throw HandleIssue.refused
    case 404: throw HandleIssue.missing
    case 409: throw HandleIssue.conflict
    case 429: throw HandleIssue.limited
    default: throw HandleIssue.unavailable
    }
  }
  func invalidate() { expires = .distantPast }
  static func code(length: Int = 12) -> String {
    let alphabet = Array(Invitation.alphabet)
    return String((0..<length).map { _ in alphabet.randomElement()! })
  }
  private func invitationRequest(_ code: String, action: String, introduction: String? = nil)
    async throws -> (Data, Int)
  {
    guard code.count == 12, code.allSatisfy({ "ABCDEFGHJKLMNPQRSTUVWXYZ23456789".contains($0) }),
      let url = URL(string: profile.origin + "/v2/" + action)
    else { throw DeviceError.invalid }
    var request = URLRequest(url: url, timeoutInterval: 10)
    request.httpMethod = "POST"
    let key = try P256.Signing.PrivateKey(rawRepresentation: profile.device)
    request.setValue(
      "Bearer " + Data(SHA256.hash(data: key.publicKey.derRepresentation)).base64URL,
      forHTTPHeaderField: "Authorization")
    request.setValue(try await session(), forHTTPHeaderField: "X-Device")
    request.setValue(code, forHTTPHeaderField: "X-Invitation")
    if let introduction {
      guard introduction.utf8.count == 32,
        introduction.utf8.allSatisfy({ (48...57).contains($0) || (97...102).contains($0) })
      else { throw DeviceError.invalid }
      request.setValue(introduction, forHTTPHeaderField: "X-Introduction")
    }
    let (data, reply) = try await network.data(for: request)
    guard let status = (reply as? HTTPURLResponse)?.statusCode else {
      throw DeviceError.unavailable
    }
    if status == 401 { invalidate() }
    return (data, status)
  }
  func invitationExpired(_ code: String) async throws -> Bool {
    let (data, status) = try await invitationRequest(code, action: "invitation-status")
    guard status == 200 else { throw HandleIssue.pending }
    return String(decoding: data, as: UTF8.self) == "expired"
  }
  /// Returns once the code can bring no new request. A code used a moment ago already did.
  func withdraw(_ code: String) async throws {
    let (_, status) = try await invitationRequest(code, action: "cancel")
    guard [204, 404, 409].contains(status) else { throw DeviceError.unavailable }
  }
  func cancelInvitation(_ code: String) async throws {
    let (_, status) = try await invitationRequest(code, action: "cancel")
    guard status == 204 || status == 404 else { throw HandleIssue.pending }
  }
  func pair(_ code: String, create: Bool, introduction: String? = nil) async throws -> String {
    let action = (introduction == nil ? "" : "federated-") + (create ? "invite" : "join")
    let (data, status) = try await invitationRequest(
      code, action: action, introduction: introduction)
    guard status == 200,
      let value = String(data: data, encoding: .utf8), value.count < 200,
      value.hasPrefix(introduction == nil ? "spr1." : "sprf.")
    else { throw DeviceError.unavailable }
    return value
  }
}

struct MediaDescriptor: Codable, Sendable {
  static let limit = 8 * 1024 * 1024
  static let partSize = 512 * 1024
  var hash: String { singleHash ?? "" }
  let key: String
  let type: String
  let size: Int
  let chunks: [String]?
  private let singleHash: String?
  enum CodingKeys: String, CodingKey {
    case key, type, size, chunks
    case singleHash = "hash"
  }
  init(hash: String? = nil, key: String, type: String, size: Int, chunks: [String]? = nil) {
    self.singleHash = hash
    self.key = key
    self.type = type
    self.size = size
    self.chunks = chunks
  }
  var valid: Bool {
    guard (1...Self.limit).contains(size) else { return false }
    if let chunks, !hash.isEmpty || chunks.count != (size + Self.partSize - 1) / Self.partSize {
      return false
    }
    return (chunks ?? [hash]).allSatisfy {
      $0.utf8.count == 64
        && $0.utf8.allSatisfy { (48...57).contains($0) || (97...102).contains($0) }
    }
      && key.utf8.count == 43 && Data(base64URL: key)?.base64URL == key && type.utf8.count <= 120
      && type.wholeMatch(of: try! Regex("[A-Za-z0-9._+-]+/[A-Za-z0-9._+-]+")) != nil
  }
  /// Include every authenticated field. A different key or chunk order must miss the cache.
  var photoKey: String? {
    switch type.lowercased() {
    case "image/jpeg", "image/png", "image/webp", "image/gif", "image/heic", "image/heif",
      "image/avif":
      guard valid else { return nil }
      return "\(type):\(size):\(key):\(hash):" + (chunks ?? []).joined(separator: ",")
    default: return nil
    }
  }
  static func digest(_ data: Data) -> String {
    SHA256.hash(data: data).map { String(format: "%02x", $0) }.joined()
  }
}

extension DeviceAccess {
  private func media(_ descriptor: MediaDescriptor, uploading: Data? = nil) async throws -> Data {
    guard descriptor.valid, let url = URL(string: profile.origin + "/v3/media/" + descriptor.hash)
    else { throw DeviceError.invalid }
    var request = URLRequest(url: url, timeoutInterval: 25)
    request.httpMethod = uploading == nil ? "GET" : "PUT"
    request.setValue(try await session(), forHTTPHeaderField: "X-Device")
    request.httpBody = uploading
    let limit = uploading == nil ? descriptor.size + 28 : 1024
    #if os(Linux)
      let (data, reply) = try await network.data(for: request)
    #else
      let (stream, reply) = try await network.bytes(for: request)
      var data = Data()
      for try await byte in stream {
        guard data.count < limit else { throw DeviceError.invalid }
        data.append(byte)
      }
    #endif
    guard let status = (reply as? HTTPURLResponse)?.statusCode, data.count <= limit else {
      throw DeviceError.invalid
    }
    if status == 401 { invalidate() }
    if uploading == nil, status == 404 || status == 410 { throw MediaIssue.gone }
    if uploading == nil, status == 429 { throw MediaIssue.limited }
    guard (200...204).contains(status) else { throw DeviceError.unavailable }
    return data
  }

  func upload(_ bytes: Data, type: String) async throws -> MediaDescriptor {
    let key = SymmetricKey(size: .bits256)
    guard (1...MediaDescriptor.limit).contains(bytes.count),
      let data = try AES.GCM.seal(bytes, using: key, authenticating: Data(type.utf8)).combined
    else { throw DeviceError.invalid }
    let descriptor = MediaDescriptor(
      hash: MediaDescriptor.digest(data), key: key.withUnsafeBytes { Data($0).base64URL },
      type: type, size: bytes.count)
    _ = try await media(descriptor, uploading: data)
    return descriptor
  }

  private func part(_ descriptor: MediaDescriptor, _ kept: KeptParts) async throws -> Data {
    let here = try kept.read(descriptor.hash)
    let data: Data
    if let here { data = here } else { data = try await media(descriptor) }
    guard data.count == descriptor.size + 28, MediaDescriptor.digest(data) == descriptor.hash else {
      throw DeviceError.invalid
    }
    if kept.keep, here == nil { try kept.write(data, descriptor.hash) }
    return data
  }
  func download(_ descriptor: MediaDescriptor, kept: KeptParts = .none) async throws -> Data {
    guard descriptor.valid else { throw DeviceError.invalid }
    if let chunks = descriptor.chunks {
      guard let key = Data(base64URL: descriptor.key) else { throw DeviceError.invalid }
      var result = Data()
      for (i, id) in chunks.enumerated() {
        let n = min(MediaDescriptor.partSize, descriptor.size - result.count)
        let part = MediaDescriptor(hash: id, key: descriptor.key, type: descriptor.type, size: n)
        let blob = try await self.part(part, kept)
        let bytes = try AES.GCM.open(
          AES.GCM.SealedBox(combined: blob), using: SymmetricKey(data: key),
          authenticating: MLSUpload.aad(descriptor.type, descriptor.size, i))
        result.append(bytes)
      }
      return result
    }
    let data = try await part(descriptor, kept)
    guard let secret = Data(base64URL: descriptor.key), secret.count == 32
    else { throw DeviceError.invalid }
    return try AES.GCM.open(
      AES.GCM.SealedBox(combined: data), using: SymmetricKey(data: secret),
      authenticating: Data(descriptor.type.utf8))
  }
}

extension DeviceAccess {
  func contacts(_ command: ContactCommand) async throws -> Data {
    guard let url = URL(string: profile.origin + "/v4/contacts") else { throw DeviceError.invalid }
    var request = URLRequest(url: url, timeoutInterval: 10)
    request.httpMethod = "POST"
    request.setValue(try await session(), forHTTPHeaderField: "X-Device")
    request.setValue("application/json", forHTTPHeaderField: "Content-Type")
    request.httpBody = try JSONEncoder().encode(command)
    let (data, reply) = try await network.data(for: request)
    guard let http = reply as? HTTPURLResponse, data.count <= 1_048_576 else {
      throw DeviceError.invalid
    }
    switch http.statusCode {
    case 200, 201, 204: return data
    case 400, 404, 409, 410: throw InviteIssue.ended
    case 429: throw InviteIssue.limited
    case 401:
      invalidate()
      throw DeviceError.unavailable
    default: throw DeviceError.unavailable
    }
  }
}

struct MLSUpload: Codable, Sendable {
  let key: String
  let type: String
  let digest: String
  var started = Date()
  var chunks = [String]()

  init(_ data: Data, _ type: String) {
    self.type = type
    digest = MediaDescriptor.digest(data)
    key = SymmetricKey(size: .bits256).withUnsafeBytes { Data($0).base64URL }
  }
  static func aad(_ type: String, _ size: Int, _ index: Int) -> Data {
    Data("Sprigs/media/4/\(size)/\(index)/\(type)".utf8)
  }
}
struct MLSPacket: Decodable, Sendable {
  let wire: String
  let id: String
}
struct MLSConflict: Error {}

extension DeviceAccess {
  func uploadPart(_ upload: MLSUpload, data: Data) async throws -> String {
    let count = upload.chunks.count
    let i = count * MediaDescriptor.partSize
    guard i < data.count, let key = Data(base64URL: upload.key) else { throw DeviceError.invalid }
    let bytes = data[i..<min(data.count, i + MediaDescriptor.partSize)]
    guard
      let sealed = try AES.GCM.seal(
        bytes, using: SymmetricKey(data: key),
        authenticating: MLSUpload.aad(upload.type, data.count, count)
      ).combined
    else {
      throw DeviceError.invalid
    }
    let part = MediaDescriptor(
      hash: MediaDescriptor.digest(sealed), key: upload.key,
      type: upload.type, size: bytes.count)
    _ = try await media(part, uploading: sealed)
    return part.hash
  }

  func deliver(_ command: MLSCommand) async throws -> MLSPacket? {
    guard let url = URL(string: profile.origin + "/v4/group") else { throw DeviceError.invalid }
    var request = URLRequest(url: url, timeoutInterval: 16)
    request.httpMethod = "POST"
    request.setValue(try await session(), forHTTPHeaderField: "X-Device")
    request.setValue("application/json", forHTTPHeaderField: "Content-Type")
    request.httpBody = try JSONEncoder().encode(command)
    #if os(Linux)
      let (data, reply) = try await network.data(for: request)
    #else
      let (stream, reply) = try await network.bytes(for: request)
      var data = Data()
      for try await byte in stream {
        guard data.count < 100000 else { throw DeviceError.invalid }
        data.append(byte)
      }
    #endif
    guard let http = reply as? HTTPURLResponse, data.count <= 100000 else {
      throw DeviceError.invalid
    }
    switch http.statusCode {
    case 200: return try JSONDecoder().decode(MLSPacket.self, from: data)
    case 201, 204: return nil
    case 401:
      invalidate()
      throw DeviceError.unavailable
    case 409: throw MLSConflict()
    default: throw DeviceError.unavailable
    }
  }
}
