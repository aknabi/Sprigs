import Foundation

// Local test process only. The setup capability arrives over stdin. Never print keys or tokens.
@main
struct Driver {
  static func main() async {
    if CommandLine.arguments.count == 3, ["mls-peer", "mls-group"].contains(CommandLine.arguments[1]) {
      do {
        try await mlsPeer(CommandLine.arguments[2], mixed: CommandLine.arguments[1] == "mls-group")
      } catch { exit(1) }
      return
    }
    if CommandLine.arguments.count == 3, CommandLine.arguments[1] == "pending" {
      do { try await pendingJourney(CommandLine.arguments[2]) } catch {
        print("Pending failed", error)
        exit(1)
      }
      return
    }
    if CommandLine.arguments.count == 3, CommandLine.arguments[1] == "contacts" {
      do { try await contactPeer(CommandLine.arguments[2]) } catch {
        print("failed", error)
        exit(1)
      }
      return
    }
    if CommandLine.arguments.count == 3, CommandLine.arguments[1] == "journey" {
      do { try await modelJourney(CommandLine.arguments[2]) } catch {
        print("Journey failed", error)
        exit(1)
      }
      return
    }
    if CommandLine.arguments.count == 3, CommandLine.arguments[1] == "rules" {
      do {
        try checkRules(CommandLine.arguments[2])
        print("PASS Swift conversation rules")
      } catch {
        print("Swift rules failed", error)
        exit(1)
      }
      return
    }
    if CommandLine.arguments.count == 3, CommandLine.arguments[1] == "handles" {
      do { try await handles(origin: CommandLine.arguments[2]) } catch { print("failed") }
      return
    }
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

  // Disposable local profiles only. Never log keys or packet bodies.
  static func handles(origin: String) async throws {
    guard origin.hasPrefix("http://127.0.0.1:") else { throw DeviceError.invalid }
    let profile = try DeviceProfile(name: "Mina", origin: origin)
    let file = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
    defer { try? FileManager.default.removeItem(at: file) }
    func reload() throws -> HandleDirectory {
      try HandleDirectory(
        access: DeviceAccess(profile),
        stored: FileManager.default.fileExists(atPath: file.path) ? Data(contentsOf: file) : nil,
        persist: { try $0.write(to: file, options: .atomic) })
    }
    var directory = try reload()
    var connection: RelayPeer?
    while let command = readLine() {
      var result = "ok"
      do {
        switch command {
        case "claim":
          let shown = try await directory.inbox()
          try await directory.claim("@Mina", mode: .public, expected: shown)
          do {
            try await directory.claim("mina", mode: .closed, expected: shown)
            throw DeviceError.invalid
          } catch HandleIssue.changed {}
        case "remote-request":
          let alex = try await directory.find("@Alex")
          guard !alex.sameRelay, alex.federated else { throw DeviceError.invalid }
          try await directory.send(to: alex.card)
        case "remote-ready", "remote-reply":
          guard let peer = connection else { throw DeviceError.invalid }
          for _ in 0..<80 {
            try await peer.sync()
            let v = await peer.view()
            if v.ready && (command == "remote-ready" || v.direct.count == 2) { break }
            try await Task.sleep(nanoseconds: 100_000_000)
          }
          let v = await peer.view()
          guard v.ready else { throw DeviceError.invalid }
          if command == "remote-reply" {
            let access = DeviceAccess(profile)
            guard v.direct.first?.body == "Thursday?", let line = v.direct.last,
              line.title == "Drinks", let file = line.file,
              try await access.download(file) == Data("From Android".utf8)
            else { throw DeviceError.invalid }
            let upload = try await access.upload(
              Data("From Apple".utf8), type: "application/octet-stream")
            let reply = ChatEvent(
              topic: line.topic, title: line.title, body: "apple.bin", writer: profile.name,
              replyTo: line.id, file: upload)
            try await peer.send(topic: "", body: reply.encoded(), media: upload.hash)
          }
        case "invitation":
          guard let item = try await directory.inbox().notes.first, item.hasInvitation else {
            throw DeviceError.invalid
          }
          let access = DeviceAccess(profile)
          let setup = try await directory.claimInvitation(item)
          connection = try RelayPeer(setupCode: setup, access: access)
          try await connection?.sync()
          try await directory.dismiss(item)
        case "sync": try await connection?.sync()
        case let value where value.hasPrefix("compare "):
          guard let peer = connection, let fp = await peer.view().fingerprint,
            value == "compare " + fp, await peer.view().ready == false
          else { throw DeviceError.invalid }
          try await peer.approve()
        case "ready":
          try await connection?.sync()
          guard await connection?.view().ready == true else { throw DeviceError.invalid }
        case "reload": directory = try reload()
        case "reply":
          let inbox = try await directory.inbox()
          guard let item = inbox.notes.first, item.verified, item.text == "See you at seven?" else {
            throw DeviceError.invalid
          }
          try await directory.answer(item, .message("Bis später 👋"))
        case "send":
          let alex = try await directory.find("@Alex")
          guard alex.sameRelay, alex.homeOrigin == nil else { throw DeviceError.invalid }
          try await directory.send(to: alex.card, text: "Which café?")
        case "check":
          let inbox = try await directory.inbox()
          guard let item = inbox.notes.first, item.verified, item.name == "@alex",
            item.text == "Café Central", item.isReply
          else { throw DeviceError.invalid }
          try await directory.dismiss(item)
        case "stale":
          guard let note = try await directory.inbox().notes.first else {
            throw DeviceError.invalid
          }
          try await directory.dismiss(note)
          do {
            try await directory.answer(note, .invite) { _, _ in throw DeviceError.invalid }
            throw DeviceError.invalid
          } catch HandleIssue.missing {}
        case "block":
          guard let note = try await directory.inbox().notes.first, note.verified else {
            throw DeviceError.invalid
          }
          try await directory.dismiss(note, block: true)
        case "empty":
          guard try await directory.inbox().notes.isEmpty else { throw DeviceError.invalid }
        case "close": try await directory.claim("mina", mode: .closed)
        default: return
        }
      } catch { result = "error" }
      FileHandle.standardOutput.write(Data((result + "\n").utf8))
    }
  }

  static func managed(origin: String) async throws {
    let p = try DeviceProfile(name: "Petra", origin: origin)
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
      case "join-group":
        var book = GroupBook()
        let view = await peer.view()
        book.consume(view, from: "mobile", display: p.name)
        guard var group = book.groups.values.first, !group.joined else { throw DeviceError.invalid }
        try group.join()
        for packet in group.outbox { try await peer.send(topic: "", body: packet.event.encoded()) }
      case "group-reply":
        let v = await peer.view()
        let messages = try v.messages.map {
          try JSONDecoder().decode(ChatEvent.self, from: Data($0.body.utf8))
        }
        guard let invite = messages.first(where: { $0.type == "invite" }) else {
          throw DeviceError.invalid
        }
        var group = AppleGroup(
          id: invite.group, name: invite.title, owner: "mobile", me: invite.author, joined: true)
        for event in messages where event.group == invite.group && event.type != "invite" {
          group.receive(event, from: "mobile", name: "Mina", display: p.name)
        }
        guard let line = group.lines.last, line.body == "See you on Sunday?" else {
          throw DeviceError.invalid
        }
        try group.send(
          ChatEvent(topic: line.topic, title: line.title, body: "Yes!", replyTo: line.id),
          display: p.name)
        for packet in group.outbox { try await peer.send(topic: "", body: packet.event.encoded()) }
      case "media":
        let v = await peer.view()
        guard let incoming = v.direct.last, let file = incoming.file,
          try await access.download(file) == Data("From Android".utf8)
        else { throw DeviceError.invalid }
        let wrong = MediaDescriptor(
          hash: file.hash, key: file.key, type: "audio/mp4", size: file.size)
        guard (try? await access.download(wrong)) == nil else { throw DeviceError.invalid }
        let outgoing = try await access.upload(
          Data("From Apple".utf8), type: "application/octet-stream")
        let attachment = ChatEvent(
          topic: incoming.topic, title: incoming.title, body: "apple.bin", writer: p.name,
          replyTo: incoming.id, file: outgoing)
        try await peer.send(topic: "", body: attachment.encoded())
      case "invalid-topics":
        for title in ["  ", String(repeating: "A", count: 65), String(repeating: "👋", count: 33)] {
          let event = ChatEvent(
            topic: UUID().uuidString.lowercased(), title: title, body: "invalid")
          guard (try? event.encoded()) == nil else { throw DeviceError.invalid }
        }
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
