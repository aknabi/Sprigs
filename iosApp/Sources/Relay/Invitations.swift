import Foundation

enum InviteIssue: Error, Equatable {
  case invalid, service, otherService, ended, limited, unsupported, full
  /// Another profile took the place of the one on the card, or it was removed.
  case replaced
}

/// An opened, scanned or pasted invitation. Holding one has no effect on any service.
struct Invitation: Codable, Equatable, Sendable {
  static let alphabet = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
  static let path = "/ui/connect"
  let code: String
  let origin: String
  var reusable: Bool { code.count == 20 }

  static func clean(_ text: String) -> String {
    text.uppercased().filter { !$0.isWhitespace && $0 != "-" }
  }
  static func valid(_ code: String) -> Bool {
    (code.utf8.count == 12 || code.utf8.count == 20) 
      && code.allSatisfy { alphabet.contains($0) }
  }
  static func grouped(_ code: String) -> String {
    stride(from: 0, to: code.count, by: 4).map { String(code.dropFirst($0).prefix(4)) }
      .joined(separator: " ")
  }
  static func link(_ origin: String, _ code: String) -> String { origin + path + "#" + code }

  /// One strict parser for every source. Never fall back to the last part of a refused link.
  static func parse(_ raw: String) throws -> Invitation {
    let text = raw.trimmingCharacters(in: .whitespacesAndNewlines)
    let lower = text.lowercased()
    guard !text.isEmpty, text.utf8.count <= 400 else { throw InviteIssue.invalid }
    if lower.hasPrefix("sprigs://relay/") { throw InviteIssue.service }
    if lower.hasPrefix("sprigs://") {
      let prefix = "sprigs://connect/"
      guard lower.hasPrefix(prefix) else { throw InviteIssue.invalid }
      let code = clean(String(text.dropFirst(prefix.count)))
      guard valid(code), code.count == 12 else { throw InviteIssue.invalid }
      return Invitation(code: code, origin: "")
    }
    if lower.hasPrefix("https://") || lower.hasPrefix("http://") {
      // Foundation decodes %61, look-alike dots and xn-- in a host. Read it as written.
      let server = text.dropFirst(lower.hasPrefix("https") ? 8 : 7).prefix { $0 != "/" }
      guard text.utf8.allSatisfy({ $0 > 32 && $0 < 127 }), !server.contains("%"),
        let url = URLComponents(string: text), let scheme = url.scheme?.lowercased(),
        url.host != nil, url.percentEncodedPath == path,
        url.percentEncodedQuery == nil, url.user == nil, url.password == nil,
        let fragment = url.percentEncodedFragment
      else { throw InviteIssue.invalid }
      let host = server.lowercased().replacingOccurrences(
        of: ":[0-9]*$", with: "", options: .regularExpression)
      let origin = scheme + "://" + host + (url.port.map { ":" + String($0) } ?? "")
      let code = clean(fragment)
      guard DeviceProfile.validOrigin(origin), valid(code) else { throw InviteIssue.invalid }
      return Invitation(code: code, origin: origin)
    }
    let code = clean(text)
    guard valid(code) else { throw InviteIssue.invalid }
    return Invitation(code: code, origin: "")
  }

  /// Saved addresses keep their spelling. Compare the endpoint they reach.
  static func sameService(_ a: String, _ b: String) -> Bool {
    func endpoint(_ value: String) -> String? {
      guard DeviceProfile.validOrigin(value), let url = URLComponents(string: value),
        let host = url.host?.lowercased()
      else { return nil }
      let name = host.hasSuffix(".") ? String(host.dropLast()) : host
      let port = url.port ?? (url.scheme == "http" ? 80 : 443)
      return (url.scheme ?? "") + "/" + name + "/" + String(port)
    }
    guard let first = endpoint(a) else { return false }
    return first == endpoint(b)
  }
}

struct HeldInvitation: Codable, Equatable, Sendable {
  let item: Invitation
  let received: Date
  var current: Bool { Date().timeIntervalSince(received) < 2_592_000 }
}

/// The code and label stay in the encrypted profile. The service gets a digest and limits.
struct ContactInvite: Codable, Identifiable, Equatable, Sendable {
  static let maximumUses = 20
  static let uses = [1, 2, 3, 5, 10, maximumUses]
  static let spans = [900, 3600, 86400, 604800, 2_592_000]
  let id: String
  var code: String
  let label: String
  var uses: Int
  let seconds: Int
  let created: Date
  var until: Date
  var used = 0
  var state = "creating"
  var open: Bool { state == "open" }
  var active: Bool { open || state == "creating" }

  init(label: String, uses: Int, seconds: Int) throws {
    let text = label.trimmingCharacters(in: .whitespacesAndNewlines)
    guard text.utf16.count <= 40, text.rangeOfCharacter(from: .controlCharacters) == nil,
      (1...Self.maximumUses).contains(uses), (900...2_592_000).contains(seconds)
    else { throw InviteIssue.invalid }
    id = UUID().uuidString.lowercased().replacingOccurrences(of: "-", with: "")
    code = DeviceAccess.code(length: 20)
    self.label = text
    self.uses = uses
    self.seconds = seconds
    created = Date()
    until = created.addingTimeInterval(Double(seconds))
  }

  mutating func apply(_ report: ContactReport) throws {
    guard report.id == id, ["open", "used", "expired", "revoked"].contains(report.state),
      (1...Self.maximumUses).contains(report.uses), (0...report.uses).contains(report.used)
    else { throw InviteIssue.invalid }
    state = report.state
    uses = report.uses
    used = report.used
    until = Date(timeIntervalSince1970: Double(report.until))
    if !open { code = "" }
  }
}

struct ContactReport: Decodable, Sendable {
  struct Claim: Decodable, Sendable { let id, state: String }
  let id, state: String
  let until: Int
  let uses, used: Int
  let claims: [Claim]
}

struct ContactCommand: Encodable, Sendable {
  let action: String
  var id: String?
  var digest: String?
  var code: String?
  var claim: String?
  var uses: Int?
  var seconds: Int?
}

extension DeviceAccess {
  func register(_ item: ContactInvite) async throws -> ContactReport {
    let digest = MediaDescriptor.digest(Data(("Sprigs/contact-invite/v1/" + item.code).utf8))
    let data = try await contacts(
      ContactCommand(
        action: "create", id: item.id, digest: digest, uses: item.uses, seconds: item.seconds))
    return try JSONDecoder().decode(ContactReport.self, from: data)
  }
  func revoke(_ id: String) async throws -> ContactReport {
    try JSONDecoder().decode(
      ContactReport.self, from: await contacts(ContactCommand(action: "revoke", id: id)))
  }
  func invites() async throws -> [ContactReport] {
    struct List: Decodable { let invites: [ContactReport] }
    let list = try JSONDecoder().decode(
      List.self, from: await contacts(ContactCommand(action: "list"))
    ).invites
    // Matches the largest list a permitted relay policy can produce.
    guard list.count <= 600, list.allSatisfy({ $0.claims.count <= ContactInvite.maximumUses })
    else { throw InviteIssue.invalid }
    return list
  }
  private struct Setup: Decodable { let setup: String }
  func collect(_ id: String, _ claim: String) async throws -> String {
    try JSONDecoder().decode(
      Setup.self,
      from: await contacts(ContactCommand(action: "collect", id: id, claim: claim))
    ).setup
  }
  func settle(_ id: String, _ claim: String) async throws {
    _ = try await contacts(ContactCommand(action: "settle", id: id, claim: claim))
  }
  func claim(_ code: String) async throws -> String {
    try JSONDecoder().decode(
      Setup.self, from: await contacts(ContactCommand(action: "claim", code: code))
    ).setup
  }
}
