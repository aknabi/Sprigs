import Foundation

#if canImport(FoundationNetworking)
  import FoundationNetworking
#endif
#if canImport(CryptoKit)
  import CryptoKit
#else
  import Crypto
#endif

// The SwiftUI debug client and the host harness both compile this file.
struct PeerText: Codable, Sendable {
  let outgoing: Bool
  let topic: String
  let body: String
  // Local queue/receipt time only. Existing histories decode without a timestamp.
  var localTime: Date?
}

struct PeerView: Codable, Sendable {
  var fingerprint: String?
  var name: String?
  var identity: String?
  var ended = false
  var approved = false
  var confirmed = false
  var pending = false
  /// The photo of an accepted card.
  var photo: Data?
  /// A new name or photo this reader hasn't answered yet.
  private(set) var offered: SharedCard?
  /// The signed name of this connection, as last received.
  private var signed: String?
  /// The card that is on its way now.
  var sending: String?
  /// What waits for the service, by the token it was handed over with.
  var waiting: String?
  // Derived when taking a view. Only the peer persists the queued packets and their tokens.
  var queuedTokens = Set<String>()
  private var history = DirectHistory()
  private enum CodingKeys: String, CodingKey {
    case fingerprint, name, identity, ended, approved, confirmed, pending
    case photo, offered, signed, sending, waiting
    case history = "messages"
  }
  var messages: [PeerText] { history.messages }
  var groupLines: [Line]?
  var direct: [Line] { groupLines ?? history.lines }
  mutating func record(_ message: PeerText) {
    // Kept beside the messages, so no photo stays in the history.
    if let (_, card) = SharedCard.event(message.body) {
      if !message.outgoing, let card { offer(card) }
      return
    }
    history.record(message)
  }
  mutating func clear(group: String) { history.clear(group: group) }
  mutating func strip(_ ids: Set<String>) { history.strip(ids) }
  /// The newest one waits for its reader. One that changes nothing ends it.
  private mutating func offer(_ card: SharedCard) {
    offered = card.name == name && card.photo == photo ? nil : card
  }
  /// Earlier versions sign and send a changed name to everyone. After the safety code was accepted it
  /// waits for its reader like any other new name.
  mutating func introduce(_ label: String) {
    defer { signed = label }
    guard approved else {
      name = label
      return
    }
    if label == name {
      if offered?.nameOnly == true { offered = nil }
    } else if label != signed, SharedCard.validName(label) {
      offered = SharedCard(name: label, nameOnly: true)
    }
  }
  /// False if this very card no longer waits here.
  mutating func answer(_ id: String, use: Bool) -> Bool {
    guard ready, let card = offered, card.id == id else { return false }
    if use {
      name = card.name
      if card.nameOnly != true { photo = card.photo }
    }
    offered = nil
    return true
  }
  var ready: Bool { approved && confirmed && !ended }
}

private enum PeerError: Error { case invalid, unavailable, busy }

private func check(_ condition: Bool) throws {
  if !condition { throw PeerError.invalid }
}

private func validID(_ value: String) -> Bool {
  value.utf8.count == 32
    && value.utf8.allSatisfy { (48...57).contains($0) || (97...102).contains($0) }
}

private func hex(_ bytes: Data) -> String {
  bytes.map { String(format: "%02x", $0) }.joined()
}

private struct Packet: Codable, Sendable {
  let id: String
  let bytes: Data
  var media: String?
}

private struct Upload: Codable, Sendable {
  var card = false
  let packet: Packet
  var text: PeerText?
  var approval = false
}

private struct QueuedText: Codable, Sendable {
  let packet: Packet
  let token: String
}

private struct Mailboxes: Sendable {
  let access: DeviceAccess?
  let mine: String
  let theirs: String
  private let federated: Bool
  private let reader: String
  private let writer: String
  private let base: URL
  private static let transport: URLSession = {
    let config = URLSessionConfiguration.ephemeral
    config.urlCache = nil
    config.httpCookieStorage = nil
    config.urlCredentialStorage = nil
    config.timeoutIntervalForRequest = 5
    config.timeoutIntervalForResource = 10
    config.connectionProxyDictionary = [:]
    return URLSession(configuration: config, delegate: NoRedirect(), delegateQueue: nil)
  }()

  init(_ code: String, port: Int, access: DeviceAccess?) throws {
    self.access = access
    let fields = code.trimmingCharacters(in: .whitespacesAndNewlines)
      .components(separatedBy: ".")
    federated = fields.first == "sprf"
    try check(fields.count == 5 && (fields[0] == "spr1" || federated) && (1...65535).contains(port))
    mine = fields[1]
    reader = fields[2]
    theirs = fields[3]
    writer = fields[4]
    try check(validID(mine) && validID(theirs) && mine != theirs && reader != writer)
    for token in [reader, writer] {
      try check(
        token.utf8.count == 43
          && token.utf8.allSatisfy {
            (65...90).contains($0) || (97...122).contains($0) || (48...57).contains($0) || $0 == 45
              || $0 == 95
          })
    }
    guard let origin = URL(string: (access?.profile.origin ?? "http://127.0.0.1:\(port)") + "/v1/")
    else { throw PeerError.invalid }
    base = origin
  }

  @discardableResult
  func request(_ method: String, _ path: String, packet: Packet? = nil) async throws -> Packet? {
    var request = URLRequest(url: base.appendingPathComponent(path))
    let put = method == "PUT"
    request.httpMethod = method
    if let access { request.setValue(try await access.session(), forHTTPHeaderField: "X-Device") }
    request.setValue("identity", forHTTPHeaderField: "Accept-Encoding")
    request.setValue("Bearer " + (put ? writer : reader), forHTTPHeaderField: "Authorization")
    request.setValue(put ? theirs : mine, forHTTPHeaderField: "X-Slot")
    if put {
      request.httpBody = packet?.bytes
      if federated, let hash = packet?.media {
        try check(
          hash.utf8.count == 64
            && hash.utf8.allSatisfy { (48...57).contains($0) || (97...102).contains($0) })
        request.setValue(hash, forHTTPHeaderField: "X-Media")
      }
      request.setValue("application/octet-stream", forHTTPHeaderField: "Content-Type")
    } else if method == "POST" {
      request.setValue(packet?.id, forHTTPHeaderField: "X-Envelope-ID")
    }
    let (data, reply) = try await Self.transport.data(for: request)
    guard let http = reply as? HTTPURLResponse else { throw PeerError.unavailable }
    if http.statusCode == 401 { await access?.invalidate() }
    if http.statusCode == 204 || (put && http.statusCode == 201) { return nil }
    guard method == "GET", http.statusCode == 200,
      let id = http.value(forHTTPHeaderField: "X-Envelope-ID"), validID(id),
      (1...65536).contains(data.count)
    else { throw PeerError.unavailable }
    return Packet(id: id, bytes: data)
  }
}

// When a store is supplied, checkpoint before upload and before acknowledging.
private struct SavedConversation: Codable {
  let key: Data
  let remote: Data?
  let pending: Upload?
  // Older saves have just the head in pending and its token in state.waiting.
  var queued: [QueuedText]?
  let accepted: [String: Data]
  let state: PeerView
  let introduced: Bool
  var taken: [String]?
}
actor RelayPeer {
  private let boxes: Mailboxes
  private let key: P256.KeyAgreement.PrivateKey
  private var shared: SharedSecret?
  private var salt = Data()
  private var pending: Upload?
  private var queued = [QueuedText]()
  private var accepted: [String: Data] = [:]
  private var state = PeerView()
  private var busy = false
  private var remote: Data?
  private var introduced = false
  // What was handed over lately. Stored together with its packet, so whoever hands it over again
  // after a crash changes nothing.
  private var taken = [String]()
  private let persist: (@Sendable (Data) throws -> Void)?
  private func checkpoint() throws {
    guard let persist else { return }
    try persist(
      JSONEncoder().encode(
        SavedConversation(
          key: key.rawRepresentation, remote: remote, pending: pending,
          queued: queued.isEmpty ? nil : queued, accepted: accepted,
          state: state, introduced: introduced, taken: taken)))
  }

  init(
    setupCode: String, port: Int = 8787, access: DeviceAccess? = nil, stored: Data? = nil,
    persist: (@Sendable (Data) throws -> Void)? = nil
  ) throws {
    self.persist = persist
    boxes = try Mailboxes(setupCode, port: port, access: access)
    if let saved = stored {
      let record = try JSONDecoder().decode(SavedConversation.self, from: saved)
      key = try P256.KeyAgreement.PrivateKey(rawRepresentation: record.key)
      state = record.state
      pending = record.pending
      queued = record.queued ?? []
      accepted = record.accepted
      introduced = record.introduced
      taken = record.taken ?? []
      remote = record.remote
      if let peer = record.remote {
        let result = try Self.derive(peer, key: key, boxes: boxes)
        shared = result.0
        salt = result.1
      }
    } else {
      key = P256.KeyAgreement.PrivateKey(compactRepresentable: false)
      let hello = Data([1]) + key.publicKey.x963Representation
      pending = Upload(packet: Packet(id: Self.newID(), bytes: hello))
      state.pending = true
    }
  }

  func view() -> PeerView {
    var view = state
    view.queuedTokens = Set(queued.map(\.token))
    return view
  }

  private static func newID() -> String {
    SymmetricKey(size: .bits128).withUnsafeBytes { hex(Data($0)) }
  }

  private static func derive(_ peer: Data, key: P256.KeyAgreement.PrivateKey, boxes: Mailboxes)
    throws -> (SharedSecret, Data)
  {
    let local = key.publicKey.x963Representation
    try check(peer.count == 65 && peer.first == 4 && peer != local)
    let other = try P256.KeyAgreement.PublicKey(x963Representation: peer)
    let a = Data(boxes.mine.utf8) + local
    let b = Data(boxes.theirs.utf8) + peer
    let transcript = Data("Sprigs/pair/v1".utf8) + (boxes.mine < boxes.theirs ? a + b : b + a)
    return (try key.sharedSecretFromKeyAgreement(with: other), Data(SHA256.hash(data: transcript)))
  }

  private func establish(_ peer: Data) throws {
    try check(shared == nil)
    let result = try Self.derive(peer, key: key, boxes: boxes)
    shared = result.0
    salt = result.1
    remote = peer
    state.fingerprint = stride(from: 0, to: 16, by: 2)
      .map { hex(salt[$0..<$0 + 2]) }.joined(separator: " ")
  }

  private func material(id: String, sending: Bool) throws -> (SymmetricKey, Data) {
    guard let secret = shared else { throw PeerError.invalid }
    let route = sending ? "\(boxes.mine)/\(boxes.theirs)" : "\(boxes.theirs)/\(boxes.mine)"
    let aad = Data("Sprigs/envelope/v1/\(route)/\(id)".utf8)
    return (
      secret.hkdfDerivedSymmetricKey(
        using: SHA256.self, salt: salt, sharedInfo: aad,
        outputByteCount: 32), aad
    )
  }

  private func seal(_ data: Data) throws -> Packet {
    let id = Self.newID()
    let (key, aad) = try material(id: id, sending: true)
    let box = try AES.GCM.seal(data, using: key, authenticating: aad)
    guard let combined = box.combined else { throw PeerError.invalid }
    return Packet(id: id, bytes: Data([2]) + combined)
  }

  // Stores a packet for sending, or changes nothing. Whatever the service answers later, it goes
  // out exactly as it is here, and the service takes the same packet only once.
  private func commit(_ upload: Upload, token: String? = nil, _ change: () -> Void = {}) throws {
    let old = (pending, queued, state, taken)
    if pending != nil {
      guard let token else { throw PeerError.busy }
      queued.append(QueuedText(packet: upload.packet, token: token))
    } else {
      pending = upload
      state.pending = true
      state.waiting = token
    }
    change()
    do { try checkpoint() } catch {
      (pending, queued, state, taken) = old
      throw error
    }
  }
  private func flush() async throws {
    guard pending != nil else { return }
    try checkpoint()
    while let upload = pending {
      try await deliver(upload)
    }
  }

  private func deliver(_ upload: Upload) async throws {
    let packet = upload.packet
    try await boxes.request("PUT", "envelopes/" + packet.id, packet: packet)
    let old = (state, introduced, queued)
    if upload.card { introduced = true }
    if upload.approval { state.approved = true }
    // Only one stored by an earlier version still waits to be shown.
    if let message = upload.text { state.record(message) }
    state.sending = nil
    if queued.isEmpty {
      pending = nil
      state.pending = false
      state.waiting = nil
    } else {
      let next = queued.removeFirst()
      pending = Upload(packet: next.packet)
      state.waiting = next.token
    }
    do { try checkpoint() } catch {
      // The next try offers the same packet again.
      pending = upload
      (state, introduced, queued) = old
      throw error
    }
  }

  func approve() async throws {
    guard !busy else { throw PeerError.busy }
    busy = true
    defer { busy = false }
    try check(
      (boxes.access == nil || state.identity != nil) && !state.ended && !state.approved
        && pending == nil && state.fingerprint != nil)
    try commit(Upload(packet: try seal(Data([1])), approval: true))
    try await flush()
  }

  /// Returns once the message is stored for sending, so an unreachable service is no failure here.
  /// If it throws, nothing of it exists. The same `token` is taken only once, also after a restart.
  func send(
    topic: String, body: String, media: String? = nil, token: String? = nil,
    queueText: Bool = false
  ) async throws {
    // A mail check or another send can be under way. It ends by itself.
    for _ in 0..<500 where busy { try await Task.sleep(for: .milliseconds(20)) }
    // Only now, because it may have been the same message.
    if let token, taken.contains(token) || state.waiting == token || queued.contains(where: { $0.token == token }) {
      return
    }
    guard !busy else { throw PeerError.busy }
    busy = true
    defer { busy = false }
    try check(state.ready)
    try check(topic.utf8.count <= 128 && (1...16384).contains(body.utf8.count))
    try check(!body.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
    // Texts can wait behind an earlier packet. Finish any legacy upload whose text
    // still needs to enter the history before recording the new message.
    if !queueText || pending?.text != nil { try await flush() }
    let behind = pending != nil
    let payload = Data([2, UInt8(topic.utf8.count)]) + Data(topic.utf8) + Data(body.utf8)
    var packet = try seal(payload)
    packet.media = media
    try commit(Upload(packet: packet), token: token) {
      state.record(PeerText(outgoing: true, topic: topic, body: body, localTime: Date()))
      if let token { taken = (taken + [token]).suffix(256) }
    }
    // A previous attempt already failed. Let the normal poll retry the queue in order.
    if !behind { try? await flush() }
  }

  /// Hands over one card. It returns once the card is stored for upload, so an unreachable service
  /// is no failure here.
  func share(_ card: SharedCard) async throws {
    guard !busy else { throw PeerError.busy }
    busy = true
    defer { busy = false }
    try check(state.ready && pending == nil)
    let event = ChatEvent(type: "card", id: card.id, topic: "", body: try card.body(), author: "")
    try commit(Upload(packet: try seal(Data([2, 0]) + Data(event.encoded().utf8)))) {
      state.sending = card.id
    }
    try? await flush()
  }
  /// Nil if this very card no longer waits here. Otherwise what was shown before.
  func answer(_ id: String, use: Bool) throws -> PeerView? {
    let old = state
    guard state.answer(id, use: use) else { return nil }
    do { try checkpoint() } catch {
      state = old
      throw error
    }
    return old
  }

  func strip(_ ids: Set<String>) throws { try rewrite { $0.strip(ids) } }
  func clear(group: String) throws { try rewrite { $0.clear(group: group) } }
  private func rewrite(_ work: (inout PeerView) -> Void) throws {
    let old = state
    work(&state)
    do { try checkpoint() } catch {
      state = old
      throw error
    }
  }

  private func receive(_ packet: Packet) throws {
    let wire = packet.bytes
    let digest = Data(SHA256.hash(data: wire))
    if let previous = accepted[packet.id] {
      try check(previous == digest)
      return
    }
    try check(accepted.count < (boxes.access == nil ? 256 : 16384))
    switch wire.first {
    case 1:
      try establish(Data(wire.dropFirst()))
    case 2:
      try check((30...16543).contains(wire.count))
      let (key, aad) = try material(id: packet.id, sending: false)
      let box = try AES.GCM.SealedBox(combined: Data(wire.dropFirst()))
      let data = try AES.GCM.open(box, using: key, authenticating: aad)
      if boxes.access != nil, data.first == 3, let session = state.fingerprint,
        let card = String(data: data.dropFirst(), encoding: .utf8)
      {
        let (name, pub) = try DeviceProfile.verify(card, session: session, sender: boxes.theirs)
        try check(state.identity == nil || state.identity == pub)
        state.introduce(name)
        state.identity = pub
      } else if boxes.access != nil && data == Data([4]) {
        state.ended = true
      } else if data == Data([1]) {
        try check(!state.confirmed && (boxes.access == nil || state.identity != nil))
        state.confirmed = true
      } else {
        try check(state.ready && data.count >= 3 && data[0] == 2)
        let split = 2 + Int(data[1])
        try check(split <= 130 && (1...16384).contains(data.count - split))
        guard let topic = String(data: data[2..<split], encoding: .utf8),
          let text = String(data: data[split...], encoding: .utf8),
          !text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
        else { throw PeerError.invalid }
        state.record(PeerText(outgoing: false, topic: topic, body: text, localTime: Date()))
      }
    default: throw PeerError.invalid
    }
    accepted[packet.id] = digest
  }

  private func introduce() async throws {
    if let access = boxes.access, let session = state.fingerprint, !introduced, !state.ended {
      let card = try access.profile.card(session: session, sender: boxes.mine)
      try commit(Upload(card: true, packet: try seal(Data([3]) + Data(card.utf8))))
      try await flush()
    }
  }
  func sync() async throws {
    guard !busy else { throw PeerError.busy }
    busy = true
    defer { busy = false }
    try await flush()
    try await introduce()
    for _ in 0..<32 {
      guard let packet = try await boxes.request("GET", "envelopes") else { break }
      try receive(packet)
      try checkpoint()
      try await boxes.request("POST", "ack", packet: packet)
      if state.ended { return }
      try await introduce()
    }
  }
}
