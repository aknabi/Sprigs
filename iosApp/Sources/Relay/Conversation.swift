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
  struct Participant: Codable, Sendable {
    var id: String
    var name: String
    var active: Bool
  }
  func encoded() throws -> String {
    let data = try JSONEncoder().encode(self)
    guard data.count <= 14000, body.utf8.count <= 12000 else { throw DeviceError.invalid }
    return String(decoding: data, as: UTF8.self)
  }
}
struct Line: Identifiable, Sendable {
  let id: String
  var topic: String
  var title: String
  var body: String
  let outgoing: Bool
}
extension PeerView {
  // Only the author may change or recall a direct message. Group frames never
  // grant private access or appear as private messages.
  var direct: [Line] {
    var lines = [Line]()
    for message in messages {
      guard let e = try? JSONDecoder().decode(ChatEvent.self, from: Data(message.body.utf8)),
        e.group.isEmpty, UUID(uuidString: e.id) != nil
      else { continue }
      if let i = lines.firstIndex(where: { $0.id == e.id }) {
        guard lines[i].outgoing == message.outgoing else { continue }
        if e.type == "recall" { lines[i].body = "" }
        if e.type == "move" {
          lines[i].topic = e.topic
          lines[i].title = e.title
        }
      } else if e.type == "text" {
        lines.append(
          Line(id: e.id, topic: e.topic, title: e.title, body: e.body, outgoing: message.outgoing))
      }
    }
    return lines
  }
}
