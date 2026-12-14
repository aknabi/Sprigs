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
  var file: MediaDescriptor?
  var replyTo = ""
  var author = ""
  var writer = ""
}
// Persist the original array only. Replay once when opening a profile and
// incrementally update the projection as each envelope is recorded.
struct DirectHistory: Codable, Sendable {
  private(set) var messages = [PeerText]()
  private(set) var lines = [Line]()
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

  private mutating func project(_ message: PeerText) {
    guard let e = try? JSONDecoder().decode(ChatEvent.self, from: Data(message.body.utf8)),
      e.group.isEmpty, e.file?.valid != false, UUID(uuidString: e.id) != nil
    else { return }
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
      lines[i].topic = e.topic
      lines[i].title = title
    } else if e.type == "text", !e.body.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty,
      e.body.utf8.count <= 12000
    {
      positions[e.id] = lines.count
      lines.append(
        Line(
          id: e.id, topic: e.topic, title: title, body: e.body, outgoing: message.outgoing,
          file: e.file, replyTo: e.replyTo))
    }
  }
}
