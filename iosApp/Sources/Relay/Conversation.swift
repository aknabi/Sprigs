import Foundation

struct ChatEvent: Codable, Sendable {
  var type = "text"
  var group = ""
  var id = UUID().uuidString.lowercased()
  var topic = "main"
  var title = ""
  var body = ""
  var author = "owner"
  var writer = ""
  var replyTo = ""
  var members = [Participant]()
  var file: MediaDescriptor?
  var generation: Int?
  var revision: Int?
  var foundation: MLSFields?
  struct Participant: Codable, Sendable {
    var id: String
    var name: String
    var active: Bool
  }
  static func topicTitle(_ raw: String) -> String? {
    let name = raw.trimmingCharacters(in: .whitespacesAndNewlines)
    guard (1...64).contains(name.utf16.count),
      !["main", "allgemein"].contains(name.lowercased())
    else { return nil }
    return name
  }

  func encoded() throws -> String {
    var event = self
    if topic != "main" && (type == "text" || type == "move") {
      guard UUID(uuidString: topic) != nil, let label = Self.topicTitle(title) else {
        throw DeviceError.invalid
      }
      event.title = label
    }
    let data = try JSONEncoder().encode(event)
    guard file?.valid != false, data.count <= 14000, body.utf8.count <= 12000 else {
      throw DeviceError.invalid
    }
    return String(decoding: data, as: UTF8.self)
  }
}
struct Line: Identifiable, Sendable, Codable {
  let id: String
  var topic: String
  var title: String
  var body: String
  let outgoing: Bool
  var deliveryUnconfirmed: Bool?
  var file: MediaDescriptor?
  var replyTo = ""
  var author = ""
  var writer = ""
  var revision: Int?
  var localTime: Date?
}

// Scope a delayed edit to its authenticated sender. Store no original body or file key.
struct EarlyChanges: Codable, Sendable {
  private var pending = [String: ChatEvent]()
  mutating func save(_ e: ChatEvent, from: String) -> Bool {
    let key = from + "/" + e.id
    let old = pending[key]
    guard e.type == "move" || e.type == "recall", old != nil || pending.count < 256,
      old?.type != "recall", e.type == "recall" || (old?.revision ?? 0) <= (e.revision ?? 0)
    else { return false }
    pending[key] = ChatEvent(
      type: e.type, id: e.id, topic: e.topic, title: e.title, revision: e.revision)
    return true
  }
  mutating func resolve(_ line: inout Line, from: String) {
    guard let edit = pending.removeValue(forKey: from + "/" + line.id) else { return }
    if edit.type == "recall" {
      line.body = ""
      line.file = nil
    } else {
      line.topic = edit.topic
      line.title = edit.title
      line.revision = edit.revision
    }
  }
}
// Persist the original array only. Replay once when opening a profile and
// incrementally update the projection as each envelope is recorded.
struct DirectHistory: Codable, Sendable {
  private(set) var messages = [PeerText]()
  private(set) var lines = [Line]()
  private var early = EarlyChanges()
  private var positions = [String: Int]()

  init() {}
  init(from decoder: Decoder) throws {
    messages = try [PeerText](from: decoder)
    for message in messages { project(message) }
  }
  func encode(to encoder: Encoder) throws { try messages.encode(to: encoder) }

  mutating func record(_ message: PeerText) {
    messages.append(message)
    project(message)
  }

  /// Removes the words of one chat for good. Empty records stay, because groups count them.
  mutating func clear(group: String) {
    for i in messages.indices {
      guard let e = try? JSONDecoder().decode(ChatEvent.self, from: Data(messages[i].body.utf8)),
        e.group == group, ["text", "move", "recall"].contains(e.type)
      else { continue }
      messages[i] = PeerText(outgoing: messages[i].outgoing, topic: "", body: "")
    }
    if group.isEmpty {
      lines = []
      positions = [:]
      early = EarlyChanges()
    }
  }

  /// Forgets the files of these messages. Their keys go from the stored events as well.
  mutating func strip(_ ids: Set<String>) {
    for i in messages.indices {
      guard var e = try? JSONDecoder().decode(ChatEvent.self, from: Data(messages[i].body.utf8)),
        ids.contains(e.id), e.file != nil
      else { continue }
      e.file = nil
      guard let data = try? JSONEncoder().encode(e) else { continue }
      messages[i] = PeerText(
        outgoing: messages[i].outgoing, topic: messages[i].topic,
        body: String(decoding: data, as: UTF8.self), localTime: messages[i].localTime)
    }
    for i in lines.indices where ids.contains(lines[i].id) { lines[i].file = nil }
  }

  private mutating func project(_ message: PeerText) {
    guard let e = try? JSONDecoder().decode(ChatEvent.self, from: Data(message.body.utf8)),
      e.group.isEmpty, e.file?.valid != false, UUID(uuidString: e.id) != nil
    else { return }
    guard (0...9_007_199_254_740_991).contains(e.revision ?? 0) else { return }
    let sender = message.outgoing ? "self" : "peer"
    if positions[e.id] == nil && (e.type == "move" || e.type == "recall") {
      if (try? e.encoded()) != nil { _ = early.save(e, from: sender) }
      return
    }
    if e.type == "recall" {
      guard let i = positions[e.id], lines[i].outgoing == message.outgoing else { return }
      lines[i].body = ""
      lines[i].file = nil
      return
    }
    let title: String
    if e.topic == "main" {
      title = ""
    } else {
      guard UUID(uuidString: e.topic) != nil, let label = ChatEvent.topicTitle(e.title) else {
        return
      }
      title = label
    }
    if let i = positions[e.id] {
      guard e.type == "move", lines[i].outgoing == message.outgoing, !lines[i].body.isEmpty else {
        return
      }
      if let revision = lines[i].revision, revision >= (e.revision ?? 0) { return }
      lines[i].revision = e.revision
      lines[i].topic = e.topic
      lines[i].title = title
    } else if e.type == "text", !e.body.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty,
      e.body.utf8.count <= 12000
    {
      positions[e.id] = lines.count
      lines.append(
        Line(
          id: e.id, topic: e.topic, title: title, body: e.body, outgoing: message.outgoing,
          file: e.file, replyTo: e.replyTo, localTime: message.localTime))
      early.resolve(&lines[lines.count - 1], from: sender)
    }
  }
}
