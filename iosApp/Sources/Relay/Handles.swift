import Foundation

#if canImport(CryptoKit)
  import CryptoKit
#else
  import Crypto
#endif

enum HandleIssue: Error, Equatable {
  case invalid, changed, unavailable, missing, conflict, limited, refused, pending, cleanup
}
enum HandleMode: String, Codable, Sendable, CaseIterable { case closed, requests, `public` }

func normalizeHandle(_ input: String) throws -> String {
  var name = input.trimmingCharacters(in: .whitespacesAndNewlines)
  if name.first == "@" { name.removeFirst() }
  guard name.utf8.count >= 3, name.utf8.count <= 24, name.utf8.allSatisfy({ $0 < 128 }),
    name.range(of: "^[A-Za-z][A-Za-z0-9_]{2,23}$", options: .regularExpression) != nil
  else { throw HandleIssue.invalid }
  return name.lowercased()
}
private func binary(_ string: String, _ size: Int? = nil) throws -> Data {
  guard let bytes = Data(base64URL: string), bytes.base64URL == string,
    size == nil || size == bytes.count
  else { throw HandleIssue.invalid }
  return bytes
}
private func verifyBinding(_ owner: String, _ data: String, _ proof: String) throws {
  let signer = try P256.Signing.PublicKey(derRepresentation: binary(owner, 91))
  let sig = try P256.Signing.ECDSASignature(derRepresentation: binary(proof))
  guard signer.derRepresentation.base64URL == owner,
    signer.isValidSignature(sig, for: Data(data.utf8))
  else { throw HandleIssue.changed }
}
struct HandleCard: Codable, Sendable, Equatable {
  let network, name, home, account, owner, box: String
  let mode: HandleMode
  let revision: Int64
  var proof = ""
  var message: String {
    ["Sprigs/handle/v1", network, name, home, account, owner, box, mode.rawValue, String(revision)]
      .joined(separator: "/")
  }
  func check() throws {
    guard try normalizeHandle(name) == name, revision > 0, revision < 9_007_199_254_740_992 else {
      throw HandleIssue.invalid
    }
    for token in [network, home, account] { _ = try binary(token, 32) }
    _ = try P256.KeyAgreement.PublicKey(x963Representation: binary(box, 65))
    try verifyBinding(owner, message, proof)
  }
}
private struct Introduction: Codable, Sendable {
  let network, id, kind, from, account, to, recipient, target: String
  let revision: Int64
  let sender, key, returnKey: String
  let until: Int64
  var content = ""
  var proof = ""
  var header: String {
    [
      "Sprigs/introduction/v1", network, id, kind, from, account, to, recipient, target,
      String(revision), sender, key, returnKey, String(until),
    ].joined(separator: "/")
  }
  func aes(_ local: P256.KeyAgreement.PrivateKey, _ remote: String) throws -> SymmetricKey {
    let other = try P256.KeyAgreement.PublicKey(x963Representation: binary(remote, 65))
    let secret = try local.sharedSecretFromKeyAgreement(with: other)
    return secret.hkdfDerivedSymmetricKey(
      using: SHA256.self, salt: Data(SHA256.hash(data: Data(header.utf8))),
      sharedInfo: Data("Sprigs/public-inbox/v1".utf8), outputByteCount: 32)
  }
}
private struct IntroBody: Codable { let name, text, invitation: String }
private struct DirectoryStatus: Decodable {
  let network, home, account: String
  let live, shared: Bool
  let federation: Bool?
  let mine: HandleCard?
  let notes: [Introduction]
  var scope: String {
    [network, home, account, String(shared), mine?.message ?? ""].joined(separator: "/")
  }
}
private struct NameQuery: Encodable, Sendable {
  let action: String
  var name: String?
  var card: HandleCard?
  var note: Introduction?
  var id: String?
}
enum HandleAnswer: Sendable {
  case message(String)
  case invite, retry
}
enum ReplyStage: String, Codable, Sendable { case delivery, cleanup }
private struct SavedReply: Codable, Sendable {
  let proof: String
  let note: Introduction
  let code: String
  let expires: Int64
  var setup: String?
  var stage: ReplyStage = .delivery
}
struct HandleRequest: Identifiable, Sendable {
  let pending: ReplyStage?
  let id, name, text: String
  let verified, isReply, canInvite, hasInvitation: Bool
  fileprivate let proof: String
}
struct HandleMatch: Sendable {
  let card: HandleCard
  let sameRelay, federated: Bool
  let homeOrigin: String?
}
struct HandleInbox: Sendable {
  let shared, live: Bool
  let mine: HandleCard?
  let notes: [HandleRequest]
  fileprivate let scope: String
}

private struct DirectoryStore: Codable, Sendable {
  struct Sent: Codable, Sendable {
    let card: HandleCard
    let until: Int64
  }
  let network, home, account: String
  let signer, receiving: Data
  var pins = [String: HandleCard]()
  var sent = [String: Sent]()
  var active = false
  var replies: [String: SavedReply]?
  func signKey() throws -> P256.Signing.PrivateKey {
    try P256.Signing.PrivateKey(rawRepresentation: signer)
  }
  func receiveKey() throws -> P256.KeyAgreement.PrivateKey {
    try P256.KeyAgreement.PrivateKey(rawRepresentation: receiving)
  }
}

// Isolate network state from the regular peer queues. Save private keys and
// reply pins inside the caller's encrypted vault before sending anything.
actor HandleDirectory {
  private let access: DeviceAccess
  private var store: DirectoryStore?
  private let persist: @Sendable (Data) throws -> Void
  private var busy = false
  private var now: Int64 { Int64(Date().timeIntervalSince1970) }
  init(access: DeviceAccess, stored: Data?, persist: @escaping @Sendable (Data) throws -> Void)
    throws
  {
    self.access = access
    self.persist = persist
    if let stored { store = try JSONDecoder().decode(DirectoryStore.self, from: stored) }
  }
  private func save(_ value: DirectoryStore) throws {
    try persist(JSONEncoder().encode(value))
    store = value
  }
  private func begin() throws {
    guard !busy else { throw HandleIssue.unavailable }
    busy = true
  }
  private func post(_ q: NameQuery) async throws -> Data {
    try await access.directoryRequest(JSONEncoder().encode(q))
  }
  private func status() async throws -> DirectoryStatus {
    let bytes = try await post(NameQuery(action: "status"))
    let s = try JSONDecoder().decode(DirectoryStatus.self, from: bytes)
    for token in [s.network, s.home, s.account] { _ = try binary(token, 32) }
    guard s.notes.count <= 40, Set(s.notes.map { $0.id }).count == s.notes.count else {
      throw HandleIssue.invalid
    }
    if let saved = store {
      guard s.network == saved.network, s.home == saved.home, s.account == saved.account else {
        throw HandleIssue.changed
      }
    }
    if let card = s.mine {
      try card.check()
      guard let k = store, card.network == s.network, card.account == s.account,
        card.home == s.home,
        try k.signKey().publicKey.derRepresentation.base64URL == card.owner,
        try k.receiveKey().publicKey.x963Representation.base64URL == card.box
      else { throw HandleIssue.changed }
      var enrolled = k
      enrolled.active = true
      try pin(card, enrolled)
    } else if let k = store {
      let pub = try k.signKey().publicKey.derRepresentation.base64URL
      if k.pins.values.contains(where: { $0.owner == pub }) { throw HandleIssue.changed }
    }
    return s
  }
  private func keys(_ s: DirectoryStatus) throws -> DirectoryStore {
    guard s.live else { throw HandleIssue.unavailable }
    if let store { return store }
    let k = DirectoryStore(
      network: s.network, home: s.home, account: s.account,
      signer: P256.Signing.PrivateKey().rawRepresentation,
      receiving: P256.KeyAgreement.PrivateKey().rawRepresentation)
    try save(k)
    return k
  }
  private func pin(_ c: HandleCard, _ k: DirectoryStore) throws {
    if let old = k.pins[c.name] {
      guard old.owner == c.owner, old.home == c.home, old.account == c.account, old.box == c.box,
        c.revision > old.revision || c.message == old.message
      else { throw HandleIssue.changed }
      if old.message == c.message { return }
    }
    var copy = k
    copy.pins[c.name] = c
    try save(copy)
  }
  func claim(_ raw: String, mode: HandleMode, expected: HandleInbox? = nil) async throws {
    try begin()
    defer { busy = false }
    let name = try normalizeHandle(raw)
    let s = try await status()
    if let expected, expected.scope != s.scope { throw HandleIssue.changed }
    var k = try keys(s)
    if let previous = s.mine, previous.name != name { throw HandleIssue.invalid }
    let key = try k.signKey()
    var c = HandleCard(
      network: s.network, name: name, home: s.home, account: s.account,
      owner: key.publicKey.derRepresentation.base64URL,
      box: try k.receiveKey().publicKey.x963Representation.base64URL, mode: mode,
      revision: (s.mine?.revision ?? 0) + 1)
    c.proof = try key.signature(for: Data(c.message.utf8)).derRepresentation.base64URL
    _ = try await post(NameQuery(action: "claim", card: c))
    k.active = true
    k.pins[name] = c
    try save(k)
  }
  func find(_ raw: String) async throws -> HandleMatch {
    try begin()
    defer { busy = false }
    let name = try normalizeHandle(raw)
    let s = try await status()
    let k = try keys(s)
    let bytes = try await post(NameQuery(action: "lookup", name: name))
    let c = try JSONDecoder().decode(HandleCard.self, from: bytes)
    try c.check()
    guard c.network == s.network, c.name == name, c.account != s.account, c.mode != .closed else {
      throw HandleIssue.invalid
    }
    try pin(c, k)
    struct Hint: Decodable { let homeOrigin: String? }
    let hint = try? JSONDecoder().decode(Hint.self, from: bytes).homeOrigin
    let origin = hint.flatMap { RelayReport.validDisplayOrigin($0) ? $0 : nil }
    return HandleMatch(
      card: c, sameRelay: c.home == s.home, federated: s.federation == true,
      homeOrigin: c.home == s.home ? nil : origin)
  }
  private func open(_ n: Introduction, _ s: DirectoryStatus) throws -> IntroBody {
    guard let k = store, n.network == s.network, n.recipient == s.account, n.to == s.home,
      n.until > now, n.until <= now + 86460,
      n.id.utf8.count == 32, n.id.allSatisfy({ $0.isHexDigit && !$0.isUppercase })
    else { throw HandleIssue.invalid }
    for token in [n.from, n.account] { _ = try binary(token, 32) }
    var verifiedName: String?
    if n.kind == "reply" {
      guard let prior = k.sent[n.target], n.revision == 0, n.until <= prior.until + 86460,
        prior.card.owner == n.sender, prior.card.home == n.from, prior.card.account == n.account
      else { throw HandleIssue.changed }
      verifiedName = "@" + prior.card.name
    } else {
      guard n.kind == "request" || n.kind == "message", let owner = s.mine, owner.name == n.target,
        n.revision > 0, n.revision <= owner.revision,
        n.revision < owner.revision || owner.mode == .public
          || (owner.mode == .requests && n.kind == "request")
      else { throw HandleIssue.invalid }
    }
    try verifyBinding(n.sender, n.header + "/" + n.content, n.proof)
    _ = try P256.KeyAgreement.PublicKey(x963Representation: binary(n.returnKey, 65))
    let data = try binary(n.content)
    guard (29...1536).contains(data.count) else { throw HandleIssue.invalid }
    let bytes = try AES.GCM.open(
      AES.GCM.SealedBox(combined: data), using: n.aes(k.receiveKey(), n.key),
      authenticating: Data(n.header.utf8))
    let body = try JSONDecoder().decode(IntroBody.self, from: bytes)
    guard !body.name.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty,
      body.name.utf16.count <= 40, body.name.rangeOfCharacter(from: .controlCharacters) == nil,
      body.text.utf16.count <= 360,
      body.invitation.isEmpty
        || (n.kind == "reply" && (n.from == s.home || s.federation == true)
          && body.invitation.utf8.count == 12
          && body.invitation.allSatisfy({ "ABCDEFGHJKLMNPQRSTUVWXYZ23456789".contains($0) }))
    else { throw HandleIssue.invalid }
    return IntroBody(
      name: verifiedName ?? body.name, text: n.kind == "request" ? "" : body.text,
      invitation: body.invitation)
  }
  func inbox() async throws -> HandleInbox {
    try begin()
    defer { busy = false }
    let s = try await status()
    if var k = store, let replies = k.replies {
      let live = replies.filter { id, reply in
        s.notes.contains { $0.id == id && $0.proof == reply.proof }
      }
      if live.count != replies.count {
        k.replies = live
        try save(k)
      }
    }
    let notes = s.notes.filter { $0.until > now }.map { n -> HandleRequest in
      let body = try? open(n, s)
      return HandleRequest(
        pending: store?.replies?[n.id]?.stage, id: n.id, name: body?.name ?? "",
        text: body?.text ?? "", verified: body != nil,
        isReply: n.kind == "reply",
        canInvite: body != nil && n.kind != "reply" && (n.from == s.home || s.federation == true),
        hasInvitation: body?.invitation.isEmpty == false, proof: n.proof)
    }
    return HandleInbox(
      shared: s.shared, live: s.live, mine: s.mine, notes: notes, scope: s.scope)
  }
  func count() async throws -> Int {
    guard store?.active == true else { return 0 }
    try begin()
    defer { busy = false }
    let s = try await status()
    return s.notes.filter { $0.until > now }.count
  }
  private func original(_ item: HandleRequest, _ s: DirectoryStatus) throws -> Introduction {
    guard item.verified,
      let n = s.notes.first(where: { $0.id == item.id && $0.proof == item.proof })
    else { throw HandleIssue.missing }
    return n
  }
  func claimInvitation(_ item: HandleRequest) async throws -> String {
    try begin()
    defer { busy = false }
    let s = try await status()
    let note = try original(item, s)
    let code = try open(note, s).invitation
    guard !code.isEmpty else { throw HandleIssue.invalid }
    return try await access.pair(
      code, create: false, introduction: note.from == s.home ? nil : note.id)
  }
  func dismiss(_ item: HandleRequest, block: Bool = false) async throws {
    try begin()
    defer { busy = false }
    _ = try await post(NameQuery(action: block ? "block" : "dismiss", id: item.id))
    try clearReply(item.id)
  }
  private func clearReply(_ id: String) throws {
    guard var k = store, k.replies?[id] != nil else { return }
    k.replies?.removeValue(forKey: id)
    try save(k)
  }
  private func checkpoint(_ reply: SavedReply) throws {
    guard var k = store else { throw HandleIssue.invalid }
    if k.replies == nil { k.replies = [:] }
    k.replies?[reply.note.target] = reply
    try save(k)
  }

  func send(to card: HandleCard, text: String = "") async throws {
    try begin()
    defer { busy = false }
    let s = try await status()
    var k = try keys(s)
    let trimmed = text.trimmingCharacters(in: .whitespacesAndNewlines)
    guard k.pins[card.name] == card, card.mode != .closed, (card.mode == .public) != trimmed.isEmpty
    else { throw HandleIssue.changed }
    let note = try seal(
      k, s, kind: card.mode == .public ? "message" : "request", target: card.name, home: card.home,
      account: card.account, box: card.box, revision: card.revision, trimmed: trimmed)
    k.sent = k.sent.filter { $0.value.until + 86460 > now }
    k.sent[note.id] = DirectoryStore.Sent(card: card, until: note.until)
    k.active = true
    try save(k)
    _ = try await post(NameQuery(action: "send", note: note))
  }

  private func seal(
    _ k: DirectoryStore, _ s: DirectoryStatus, kind: String, target: String, home: String,
    account: String, box: String, revision: Int64, trimmed: String, invitation: String = ""
  ) throws -> Introduction {
    guard trimmed.utf16.count <= 360, trimmed.utf8.count <= 1200 else { throw HandleIssue.invalid }
    let signer = try k.signKey()
    let ephemeral = P256.KeyAgreement.PrivateKey()
    let id = UUID().uuidString.lowercased().replacingOccurrences(of: "-", with: "")
    var note = Introduction(
      network: s.network, id: id, kind: kind, from: s.home, account: s.account, to: home,
      recipient: account,
      target: target, revision: revision, sender: signer.publicKey.derRepresentation.base64URL,
      key: ephemeral.publicKey.x963Representation.base64URL,
      returnKey: try k.receiveKey().publicKey.x963Representation.base64URL, until: now + 86400)
    let body = try JSONEncoder().encode(
      IntroBody(name: access.profile.name, text: trimmed, invitation: invitation))
    guard body.count <= 1508,
      let cipher = try AES.GCM.seal(
        body, using: note.aes(ephemeral, box), authenticating: Data(note.header.utf8)
      ).combined
    else { throw HandleIssue.invalid }
    note.content = cipher.base64URL
    note.proof = try signer.signature(for: Data((note.header + "/" + note.content).utf8))
      .derRepresentation.base64URL
    return note
  }

  private func prepareReply(_ item: HandleRequest, _ choice: HandleAnswer, _ s: DirectoryStatus)
    throws -> SavedReply
  {
    let request = try original(item, s)
    _ = try open(request, s)
    let k = try keys(s)
    guard request.kind != "reply" else { throw HandleIssue.invalid }
    if let saved = k.replies?[item.id] {
      guard saved.proof == item.proof else { throw HandleIssue.changed }
      guard case .retry = choice else {
        throw saved.stage == .cleanup ? HandleIssue.cleanup : HandleIssue.pending
      }
      return saved
    }
    let code: String
    let text: String
    switch choice {
    case .retry: throw HandleIssue.missing
    case .invite:
      guard item.canInvite, request.from == s.home || s.federation == true else {
        throw HandleIssue.invalid
      }
      code = DeviceAccess.code()
      text = ""
    case .message(let value):
      text = value.trimmingCharacters(in: .whitespacesAndNewlines)
      guard !text.isEmpty else { throw HandleIssue.invalid }
      code = ""
    }
    let note = try seal(
      k, s, kind: "reply", target: item.id, home: request.from, account: request.account,
      box: request.returnKey, revision: 0, trimmed: text, invitation: code)
    let saved = SavedReply(proof: item.proof, note: note, code: code, expires: now + 900)
    try checkpoint(saved)
    return saved
  }

  private func deliver(_ saved: SavedReply) async throws -> SavedReply {
    var reply = saved
    if !reply.code.isEmpty {
      if reply.expires <= now {
        let expired = reply.setup == nil ? true : try await access.invitationExpired(reply.code)
        if expired {
          try clearReply(reply.note.target)
          throw HandleIssue.missing
        }
      }
      if reply.setup == nil {
        reply.setup = try await access.pair(
          reply.code, create: true,
          introduction: reply.note.to == reply.note.from ? nil : reply.note.target)
        try checkpoint(reply)
      }
    }
    do {
      _ = try await post(NameQuery(action: "send", note: reply.note))
    } catch let issue as HandleIssue
      where [.refused, .missing, .conflict, .invalid].contains(issue)
    {
      if reply.setup != nil { try await access.cancelInvitation(reply.code) }
      try clearReply(reply.note.target)
      throw issue
    } catch { throw HandleIssue.pending }
    reply.stage = .cleanup
    try checkpoint(reply)
    return reply
  }

  func answer(
    _ item: HandleRequest, _ choice: HandleAnswer,
    install: (@Sendable (String, String) async throws -> Void)? = nil
  ) async throws {
    try begin()
    defer { busy = false }
    var reply = try prepareReply(item, choice, try await status())
    if !reply.code.isEmpty && install == nil { throw HandleIssue.invalid }
    if reply.stage == .delivery { reply = try await deliver(reply) }
    if let setup = reply.setup { try await install?(setup, reply.code) }
    do { _ = try await post(NameQuery(action: "dismiss", id: item.id)) } catch HandleIssue.missing {
    } catch { throw HandleIssue.cleanup }
    try clearReply(item.id)
  }
}
