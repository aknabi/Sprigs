import Foundation

// Local test process only. The setup capability arrives over stdin. Never print keys or tokens.
@main
struct Driver {
  static func main() async {
    if CommandLine.arguments.count == 3, CommandLine.arguments[1] == "managed" {
      do { try await managed(origin: CommandLine.arguments[2]) } catch { print("failed") }
      return
    }
    guard CommandLine.arguments.count == 2, let port = Int(CommandLine.arguments[1]),
      let setup = readLine(), let peer = try? RelayPeer(setupCode: setup, port: port)
    else { return }
    while let command = readLine() {
      let fields = command.components(separatedBy: " ")
      var status = "ok"
      do {
        switch fields[0] {
        case "sync": try await peer.sync()
        case "approve": try await peer.approve()
        case "send":
          guard fields.count == 3 else { return }
          try await peer.send(topic: decode(fields[1]), body: decode(fields[2]))
        default: return
        }
      } catch { status = "error" }
      let view = await peer.view()
      let last = view.messages.last
      let line = [
        status, view.fingerprint ?? "-", view.approved ? "1" : "0",
        view.confirmed ? "1" : "0", view.pending ? "1" : "0",
        String(view.messages.count), encode(last?.topic), encode(last?.body),
      ]
      .joined(separator: "|")
      FileHandle.standardOutput.write(Data((line + "\n").utf8))
    }
  }

  static func managed(origin: String) async throws {
    let p = try DeviceProfile(name: "Hans", origin: origin)
    let access = DeviceAccess(p)
    let code = DeviceAccess.code()
    let setup = try await access.pair(code, create: true)
    let file = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
    defer { try? FileManager.default.removeItem(at: file) }
    let save: @Sendable (Data) throws -> Void = { try $0.write(to: file, options: .atomic) }
    var peer = try RelayPeer(setupCode: setup, access: access, persist: save)
    try await peer.sync()
    func output(_ value: String) { FileHandle.standardOutput.write(Data((value + "\n").utf8)) }
    output(code)
    while let command = readLine() {
      switch command {
      case "sync": try await peer.sync()
      case "approve": try await peer.approve()
      case "restart":
        peer = try RelayPeer(
          setupCode: setup, access: access, stored: Data(contentsOf: file), persist: save)
      case "send":
        let event = ChatEvent(
          topic: UUID().uuidString.lowercased(), title: "Drinks", body: "Thursday at seven?",
          writer: p.name)
        try await peer.send(topic: "", body: event.encoded())
      default: return
      }
      let v = await peer.view()
      output(
        [
          v.fingerprint ?? "-", v.name ?? "-", v.ready ? "yes" : "no", String(v.direct.count),
          v.direct.last?.body ?? "-",
        ].joined(separator: "|"))
    }
  }

  private static func encode(_ text: String?) -> String {
    guard let text, !text.isEmpty else { return "-" }
    return Data(text.utf8).base64EncodedString()
  }

  private static func decode(_ text: String) -> String {
    String(decoding: Data(base64Encoded: text) ?? Data(), as: UTF8.self)
  }
}
