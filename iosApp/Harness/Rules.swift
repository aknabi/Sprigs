import Foundation

func checkRules(_ path: String) throws {
  struct Example: Decodable { let input, expected: String }
  let examples = try JSONDecoder().decode(
    [Example].self, from: Data(contentsOf: URL(fileURLWithPath: path)))
  for item in examples {
    let event = ChatEvent(topic: UUID().uuidString.lowercased(), title: item.input, body: "test")
    let result = try? event.encoded()
    if item.expected.isEmpty {
      guard result == nil else { throw DeviceError.invalid }
    } else {
      guard let result,
        try JSONDecoder().decode(ChatEvent.self, from: Data(result.utf8)).title == item.expected
      else { throw DeviceError.invalid }
    }
  }
  var peer = PeerView()
  var event = ChatEvent(body: "one")
  func add(_ outgoing: Bool) throws {
    peer.record(PeerText(outgoing: outgoing, topic: "", body: try event.encoded()))
  }
  try add(false)
  try add(false)
  event.type = "recall"
  try add(true)
  guard peer.direct.count == 1, peer.direct.first?.body == "one" else { throw DeviceError.invalid }
  event.type = "move"
  event.topic = UUID().uuidString.lowercased()
  event.title = "New topic"
  try add(false)
  guard peer.direct.first?.topic == event.topic else { throw DeviceError.invalid }
  event.type = "recall"
  try add(false)
  let restored = try JSONDecoder().decode(PeerView.self, from: JSONEncoder().encode(peer))
  guard restored.direct.count == 1, restored.direct[0].body.isEmpty else {
    throw DeviceError.invalid
  }
}
