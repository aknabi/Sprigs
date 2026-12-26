import Foundation

#if canImport(SprigsEngine)
  import SprigsEngine
#endif

// Only the explicitly typed delivery command crosses the network. The transition
// result also includes secret storage and must stay in the encrypted profile.
private typealias Object = [String: Any]
private func object(_ value: some Encodable) throws -> Object {
  guard let dict = try JSONSerialization.jsonObject(with: JSONEncoder().encode(value)) as? Object
  else { throw DeviceError.invalid }
  return dict
}

private func runMLS(_ command: Object) throws -> Object {
  #if canImport(SprigsEngine)
    let input = try JSONSerialization.data(withJSONObject: command)
    guard let output = String(decoding: input, as: UTF8.self).withCString({ sprigs_transition($0) })
    else { throw DeviceError.invalid }
    defer { sprigs_free(output) }
    guard let text = String(validatingUTF8: output),
      let result = try JSONSerialization.jsonObject(with: Data(text.utf8)) as? Object,
      result["error"] == nil
    else { throw DeviceError.invalid }
    return result
  #else
    throw DeviceError.unavailable
  #endif
}

private func opaqueID() -> String {
  Data((0..<32).map { _ in UInt8.random(in: 0...255) }).base64URL
}
private func eventID(_ id: String) throws -> String {
  if id == "main" || id.isEmpty { return id }
  guard var uuid = UUID(uuidString: id)?.uuid else { throw DeviceError.invalid }
  return withUnsafeBytes(of: &uuid) { Data($0).base64URL }
}
private func localID(_ id: String) throws -> String {
  if id == "main" || id.isEmpty { return id }
  guard let bytes = Data(base64URL: id), bytes.count == 16 else { throw DeviceError.invalid }
  return bytes.withUnsafeBytes {
    UUID(uuid: $0.loadUnaligned(as: uuid_t.self)).uuidString.lowercased()
  }
}

struct MLSListing: Codable, Sendable {
  let person: String
  let devices: [String]
  let routes: [String]
  let revision: Int
  let signature: String
}
struct MLSCard: Codable, Sendable {
  let name: String
  let listing: MLSListing
  func verify() throws -> String {
    guard (1...40).contains(name.utf16.count), listing.devices.count == 1 else {
      throw DeviceError.invalid
    }
    _ = try runMLS([
      "op": "verify", "listing": object(listing), "person": listing.person, "after": 0,
    ])
    return listing.devices[0]
  }
}

struct MLSProfile: Codable, Sendable {
  let signingKey: String
  let deviceKey: String
  private(set) var card: MLSCard

  /// The same keys under the name a group knows.
  func named(_ name: String) -> MLSProfile {
    var copy = self
    copy.card = MLSCard(name: name, listing: card.listing)
    return copy
  }

  init(_ name: String) throws {
    let identity = try runMLS(["op": "key"])
    let device = try runMLS(["op": "key"])
    guard let root = identity["private"] as? String, let secret = device["private"] as? String,
      let person = identity["public"] as? String, let pub = device["public"] as? String
    else { throw DeviceError.invalid }
    signingKey = root
    deviceKey = secret
    let initial = MLSListing(person: person, devices: [pub], routes: [], revision: 1, signature: "")
    let signed = try runMLS(["op": "authorize", "private": root, "listing": object(initial)])
    card = MLSCard(
      name: name,
      listing: try JSONDecoder().decode(
        MLSListing.self,
        from: JSONSerialization.data(withJSONObject: signed)))
  }
}

struct MLSFields: Codable, Sendable {
  var name: String?
  var route: String?
  var direct: Bool?
  var card: MLSCard?
  var wire: String?
  var target: String?
  var roster: [MLSCard]?
}

struct MLSControl: Decodable {
  let group: String
  let type: String
  let foundation: MLSFields
}

struct MLSCommand: Codable, Sendable {
  let action: String
  let group: String
  var id: String?
  var epoch: Int?
  var wire: String?
  var welcome: String?
  var target: String?
}

struct MLSDelivery: Codable, Sendable {
  struct Guest: Codable, Sendable {
    let person: String
    let device: String
    let target: String
  }
  struct Pending: Codable, Sendable {
    let command: MLSCommand
    var localMessage: String?
  }

  static var available: Bool {
    #if canImport(SprigsEngine)
      true
    #else
      false
    #endif
  }

  let route: String
  let owner: String
  let direct: Bool
  let card: MLSCard
  let deviceKey: String
  var roster: [MLSCard]
  var target = opaqueID()
  var guests = [String: Guest]()
  var checkpoint: Data?
  var offer: String?
  var ack: String?
  var confirmed = false
  var pending = [Pending]()
  var upload: MLSUpload?

  init(profile: MLSProfile, ownerCard: MLSCard, direct: Bool, route: String = opaqueID()) throws {
    guard Data(base64URL: route)?.count == 32 else { throw DeviceError.invalid }
    self.route = route
    self.direct = direct
    self.owner = try ownerCard.verify()
    self.card = profile.card
    self.deviceKey = profile.deviceKey
    self.roster = [ownerCard]
  }

  private mutating func step(
    _ op: String, _ fields: Object = [:], target: String? = nil,
    message: String? = nil
  ) throws -> Object {
    var req: Object = [
      "op": op, "private": deviceKey, "person": card.listing.person,
      "group": route, "owner": owner, "direct": direct,
      "roster": try roster.map { try object($0.listing) },
    ]
    if let checkpoint { req["state"] = try JSONSerialization.jsonObject(with: checkpoint) }
    let result = try runMLS(req.merging(fields) { _, rhs in rhs })
    guard let state = result["state"] as? Object else { throw DeviceError.invalid }
    checkpoint = try JSONSerialization.data(withJSONObject: state)
    if ["send", "add", "remove"].contains(op) {
      guard let wire = result["wire"] as? String, let epoch = result["epoch"] as? Int else {
        throw DeviceError.invalid
      }
      let request = MLSCommand(
        action: op, group: route,
        id: UUID().uuidString.lowercased().replacingOccurrences(of: "-", with: ""),
        epoch: epoch, wire: wire, welcome: result["welcome"] as? String, target: target)
      pending.append(Pending(command: request, localMessage: message))
    }
    return result
  }

  mutating func begin(owner: Bool) throws {
    guard checkpoint == nil else { throw DeviceError.invalid }
    if !owner { roster.append(card) }
    let op = owner ? "create" : "offer"
    offer = try step(op)["wire"] as? String
    pending.append(Pending(command: MLSCommand(action: op, group: route, target: target)))
  }

  mutating func admit(_ guest: MLSCard, peer: String, target: String, package: String) throws {
    let key = try guest.verify()
    guard Data(base64URL: target)?.count == 32,
      !roster.contains(where: {
        $0.listing.person == guest.listing.person
      })
    else { throw DeviceError.invalid }
    roster.append(guest)
    _ = try step("add", ["accept": key, "wire": package], target: target)
    guests[peer] = Guest(person: guest.listing.person, device: key, target: target)
  }
  mutating func remove(_ peer: String) throws {
    guard let guest = guests.removeValue(forKey: peer) else { return }
    _ = try step("remove", ["device": guest.device], target: guest.target)
    roster.removeAll { $0.listing.person == guest.person }
  }

  mutating func post(_ e: ChatEvent) throws {
    guard let action = ["text": 1, "move": 2, "recall": 3][e.type] else {
      throw DeviceError.invalid
    }
    let attachment = try e.file.map {
      String(decoding: try JSONEncoder().encode($0), as: UTF8.self)
    }
    let event: Object = [
      "version": 4, "event_id": try eventID(UUID().uuidString),
      "message_id": try eventID(e.id), "action": action, "revision": e.revision ?? 0,
      "body": e.body,
      "topic": action == 3 ? "" : try eventID(e.topic), "title": action == 3 ? "" : e.title,
      "reply_to": try eventID(e.replyTo), "attachment": attachment ?? "",
    ]
    _ = try step("send", ["event": event], message: e.id)
  }

  mutating func receive(_ wire: String, joined: Bool) throws -> ChatEvent? {
    let result = try step(joined ? "receive" : "join", ["wire": wire])
    guard let change = result["change"] as? Object, let key = change["key"] as? String,
      let part = key.split(separator: "/").last, let author = result["author"] as? String
    else { return nil }
    let name = roster.first { $0.listing.person == author }?.name ?? "Member"
    let id = try localID(String(part))
    if change["recalled"] as? Bool == true {
      return ChatEvent(type: "recall", id: id, author: author, writer: name, revision: 1)
    }
    guard let post = change["post"] as? Object, let action = post["action"] as? Int,
      let topic = post["topic"] as? String, let body = post["body"] as? String
    else { return nil }
    let file = (post["attachment"] as? String).flatMap {
      try? JSONDecoder().decode(MediaDescriptor.self, from: Data($0.utf8))
    }
    return ChatEvent(
      type: action == 1 ? "text" : action == 2 ? "move" : "edit",
      id: id, topic: try localID(topic), title: post["title"] as? String ?? "", body: body,
      author: author, writer: name, replyTo: try localID(post["reply_to"] as? String ?? ""),
      file: file, revision: post["revision"] as? Int)
  }
}
