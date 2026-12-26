import Foundation

/// A message is stored for sending once, or nothing of it exists: storage that refuses at every
/// step, a service that can't be reached or whose answer is lost, restarts and impatient taps.
@MainActor func sendingJourney(_ relay: String, _ root: URL) async throws {
  struct Failed: Error { let step: String }
  func require(_ step: String, _ good: Bool) throws { if !good { throw Failed(step: step) } }
  let route = try FaultyRoute(relay)
  /// Refuses writes to files that match, after `skip` of them.
  final class Refusing: @unchecked Sendable {
    var skip = -1
    var only: (String) -> Bool = { _ in true }
    var hit = 0
    func check(_ id: String) throws {
      guard skip >= 0, only(id) else { return }
      if skip > 0 {
        skip -= 1
        return
      }
      hit += 1
      throw DeviceError.unavailable
    }
    func stop() {
      skip = -1
      only = { _ in true }
    }
  }
  let refusing = Refusing()
  struct Store: ProfileStorage {
    let store: TestStore
    let refusing: Refusing?
    func read(_ id: String) throws -> Data? { try store.read(id) }
    func write(_ data: Data, id: String) throws {
      try refusing?.check(id)
      try store.write(data, id: id)
    }
    func remove(_ id: String) throws { try store.remove(id) }
  }
  func person(_ name: String) async throws -> ConnectedModel {
    let model = ConnectedModel {
      Store(
        store: try TestStore(root.appendingPathComponent("sending-" + name)),
        refusing: name == "Ann" ? refusing : nil)
    }
    if model.display.isEmpty { try await model.create(name, route.origin, "") }
    return model
  }
  func sync(_ people: ConnectedModel...) async {
    for _ in 0..<4 { for p in people { await p.poll() } }
  }
  func pair(_ a: ConnectedModel, _ b: ConnectedModel) async throws -> (String, String) {
    let id = try await a.createOffer()
    try await b.pair(a.invitation(id))
    await sync(b, a)
    guard let other = b.ids.first(where: { b.views[$0]?.fingerprint == a.views[id]?.fingerprint })
    else { throw Failed(step: "pair") }
    try await a.approve(id)
    try await b.approve(other)
    await sync(a, b)
    return (id, other)
  }
  var ann = try await person("Ann")
  let ben = try await person("Ben")
  let cy = try await person("Cy")
  let (toBen, fromAnn) = try await pair(ann, ben)
  let (toCy, _) = try await pair(ann, cy)
  try ann.createGroup("All", [toBen, toCy], secure: false)
  guard let group = ann.selected else { throw Failed(step: "group") }
  await sync(ann, ben, cy)
  for p in [ben, cy] { try p.modify(group) { try $0.join() } }
  await sync(ben, cy, ann, ben, cy)
  try require("joined", ben.group(group)?.members.count == 3)
  // A group with its own encryption, where this build has the engine.
  var sealed = ""
  if MLSDelivery.available {
    try ann.createGroup("Sealed", [toBen, toCy])
    sealed = ann.selected ?? ""
    await sync(ann, ben, cy)
    for p in [ben, cy] { try p.modify(sealed) { try $0.join() } }
    await sync(ben, cy, ann, ben, cy)
    try require("joined sealed", ann.group(sealed)?.mls != nil && ben.views[sealed]?.ready == true)
  }
  let chats = [toBen, group] + (sealed.isEmpty ? [] : [sealed])

  func got(_ p: ConnectedModel, _ chat: String, _ body: String) -> Int {
    p.lines(chat).filter { $0.body == body }.count
  }
  // The text, a file, and one retried by its own ID as a recording is.
  struct Way {
    let name: String
    let body: String
    let send: @MainActor (ConnectedModel, String) async throws -> Void
  }
  let sound = Data((0..<4000).map { UInt8(truncatingIfNeeded: $0) })
  func ways(_ step: String) -> [Way] {
    let event = UUID().uuidString.lowercased()
    return [
      Way(name: "text", body: step + " text") { model, chat in
        try await model.sendDraft(chat, "main", to: "main", "")
      },
      Way(name: "recording", body: step + ".m4a") { model, chat in
        try await model.attach(chat, "main", "", step + ".m4a", "audio/mp4", sound, as: event)
      },
    ]
  }
  for chat in chats {
    let kind = chat == toBen ? "direct " : chat == group ? "group " : "MLS group "
    let here = chat == toBen ? fromAnn : chat

    // Storage refuses first. Nothing exists, and nothing appears later by itself.
    for way in ways(kind + "refused") {
      let step = kind + way.name + " refused"
      if way.name == "text" { ann.edit(chat, "main", way.body) }
      // A draft stores the ID it will have before. The message itself is what is refused here.
      // An MLS upload stores its progress twice before the message.
      for skip in way.name == "text" ? [0, 1] : chat == sealed ? [0, 1, 2] : [0] {
        if skip == 1, chat == toBen { refusing.only = { $0 == toBen } }
        refusing.skip = chat != toBen ? skip : 0
        let hits = refusing.hit
        try require(step, (try? await way.send(ann, chat)) == nil && refusing.hit > hits)
        refusing.stop()
        try require(step + " shows nothing", got(ann, chat, way.body) == 0)
        if way.name == "text" { try require("draft", ann.draft(chat, "main") == way.body) }
        await sync(ann, ben)
        try require(step + " sends nothing", got(ben, here, way.body) == 0)
      }
      // The same after a restart. Then another try sends it once.
      ann = try await person("Ann")
      await sync(ann, ben)
      try require(step + " after a restart", got(ann, chat, way.body) + got(ben, here, way.body) == 0)
      try await way.send(ann, chat)
      try await way.send(ann, chat)
      await sync(ann, ben, cy)
      try require(step + " once", got(ann, chat, way.body) == 1 && got(ben, here, way.body) == 1)
      if way.name == "text" { ann.edit(chat, "main", "") }
    }

    print("PASS Swift " + kind + "sends with storage that refuses")
    // The service can't be reached, or took it and its answer is lost.
    for fault in [FaultyRoute.Fault.refuse, .loseAnswer] {
      for way in ways(kind + "\(fault)") {
        let step = kind + way.name + " \(fault)"
        route.fault = fault
        route.silent = chat == toBen && way.name == "text"
        let uploads = route.uploads
        if way.name == "text" { ann.edit(chat, "main", way.body) }
        try await way.send(ann, chat)
        await ann.poll()
        try require(step + " tried", route.uploads > uploads)
        try require(step + " is shown", got(ann, chat, way.body) == 1)
        try require(step + " leaves no draft", ann.draft(chat, "main").isEmpty)
        if chat != group, let line = ann.lines(chat).last {
          try require(step + " waits", ann.waits(chat, line))
        }
        if way.name == "recording" { try await way.send(ann, chat) }
        ann = try await person("Ann")
        await ann.poll()
        try require(step + " is still there", got(ann, chat, way.body) == 1)
        route.fault = .none
        await sync(ann, ben, cy)
        try require(step + " once", got(ben, here, way.body) == 1 && got(ann, chat, way.body) == 1)
        if let line = ann.lines(chat).last { try require(step + " done", !ann.waits(chat, line)) }
      }
    }
    print("PASS Swift " + kind + "sends without a service or its answer")
  }

  // The same recording twice at the same moment.
  let sender = ann
  for chat in chats {
    let event = UUID().uuidString.lowercased()
    async let one = sender.attach(chat, "main", "", "Both.m4a", "audio/mp4", sound, as: event)
    async let other = sender.attach(chat, "main", "", "Both.m4a", "audio/mp4", sound, as: event)
    let both = try await (one, other)
    await sync(ann, ben, cy)
    try require(
      "at once", both == (event, event) && got(ann, chat, "Both.m4a") == 1
        && got(ben, chat == toBen ? fromAnn : chat, "Both.m4a") == 1)
  }

  // The service has it, and storing that fails. The same packet goes again, and is one message.
  refusing.only = { $0 == toBen }
  refusing.skip = 2
  ann.edit(toBen, "main", "Last step")
  try await ann.sendDraft(toBen, "main", to: "main", "")
  try require("last step", refusing.hit > 0 && got(ann, toBen, "Last step") == 1)
  refusing.stop()
  let twice = route.uploads
  ann = try await person("Ann")
  await sync(ann, ben)
  try require("offered again", route.uploads > twice)
  try require("last step once", got(ben, fromAnn, "Last step") == 1 && got(ann, toBen, "Last step") == 1)

  // It was stored, and emptying its draft was not. The next start empties it, and nothing goes again.
  ann.edit(toBen, "main", "Left behind")
  refusing.only = { $0 == "index" }
  refusing.skip = 1
  try await ann.sendDraft(toBen, "main", to: "main", "")
  refusing.stop()
  ann = try await person("Ann")
  try require("draft is back", ann.draft(toBen, "main") == "Left behind")
  try await ann.sendDraft(toBen, "main", to: "main", "")
  try require("emptied", ann.draft(toBen, "main").isEmpty)
  ann.edit(toBen, "main", "Another one")
  try await ann.sendDraft(toBen, "main", to: "main", "")
  await sync(ann, ben)
  try require("left behind once", got(ben, fromAnn, "Left behind") == 1)
  try require("then a new one", got(ben, fromAnn, "Another one") == 1)

  print("PASS Swift sends whose last write fails")
  // A group's queue. The connection took an item, and this ends before the queue is stored. What
  // the receiver counts are packets, because it would ignore the second of a message anyway.
  func packets(_ p: ConnectedModel, _ chat: String, _ body: String) -> Int {
    (p.views[chat]?.messages ?? []).filter { $0.body.contains(body) }.count
  }
  for crash in [true, false] {
    let body = crash ? "Before the crash" : "Before the refusal"
    try await ann.send(group, "main", "", body)
    refusing.only = { $0 == "index" }
    refusing.skip = 0
    let hits = refusing.hit
    await ann.poll()
    try require(body + " refused", refusing.hit > hits)
    refusing.stop()
    try require(body + " stays queued", ann.group(group)?.outbox.isEmpty == false)
    if crash { ann = try await person("Ann") }
    await sync(ann, ben, cy)
    try require(body + " dequeued", ann.group(group)?.outbox.isEmpty == true)
    try require(body + " once", got(ben, group, body) == 1 && got(cy, group, body) == 1)
    try require(body + " in one packet", packets(ben, fromAnn, body) == 1)
  }
  // Removing someone is refused as a whole too.
  let members = ann.group(group)?.members.count
  refusing.skip = 0
  try require("expel", (try? ann.modify(group) { $0.expel(toCy, display: "Ann") }) == nil)
  refusing.stop()
  try require("still a member", ann.group(group)?.members.count == members)
  refusing.skip = 0
  let groups = ann.ids.count
  try require("new group", (try? ann.createGroup("No", [toBen], secure: false)) == nil)
  refusing.stop()
  try require("no group", ann.ids.count == groups)
  print("PASS Swift sends: stored once or not at all, through refusals, lost answers, crashes and restarts")

  // Without a connection. A private chat holds one text that waits, and the next stays in its
  // field. A group holds them all. Whatever has to be uploaded first is not sent.
  route.fault = .away
  for n in 1...3 {
    let body = "Offline \(n)"
    ann.edit(group, "main", body)
    try await ann.sendDraft(group, "main", to: "main", "")
  }
  ann.edit(toBen, "main", "Offline private")
  try await ann.sendDraft(toBen, "main", to: "main", "")
  ann.edit(toBen, "main", "Too early")
  try require("second waits", (try? await ann.sendDraft(toBen, "main", to: "main", "")) == nil)
  try require("in its field", ann.draft(toBen, "main") == "Too early")
  let before = ann.lines(toBen).count
  let sent = try? await ann.attach(toBen, "main", "", "Voice.m4a", "audio/mp4", Data(count: 500))
  try require("no file", sent == nil && ann.lines(toBen).count == before)
  ann = try await person("Ann")
  route.fault = .none
  await sync(ann, ben, cy)
  for n in 1...3 { try require("group \(n)", got(ben, group, "Offline \(n)") == 1) }
  try require("private once", got(ben, fromAnn, "Offline private") == 1)
  try await ann.sendDraft(toBen, "main", to: "main", "")
  await sync(ann, ben)
  try require("then the next", got(ben, fromAnn, "Too early") == 1)
  print("PASS Swift sends without a connection: what waits, what stays and what fails")
}
