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

  // Queue texts before and after a restart. Equal bodies are two distinct sends.
  route.fault = .away
  for n in 1...3 {
    let body = "Offline \(n)"
    ann.edit(group, "main", body)
    try await ann.sendDraft(group, "main", to: "main", "")
  }
  let texts = ["Offline private 1", "Offline private 2", "Offline private 2", "Offline private 4"]
  let start = ann.lines(toBen).count
  let received = ben.lines(fromAnn).count
  for (n, text) in texts.enumerated() {
    ann.edit(toBen, "main", text)
    if n == 1 {
      refusing.only = { $0 == toBen }
      refusing.skip = 0
      let hits = refusing.hit
      let refused: Void? = try? await ann.sendDraft(toBen, "main", to: "main", "")
      refusing.stop()
      try require("rejected append", refused == nil && refusing.hit > hits)
      try require("unchanged", ann.draft(toBen, "main") == text && ann.lines(toBen).count == start + n)
    }
    try await ann.sendDraft(toBen, "main", to: "main", "")
    try require("ready for another", ann.draft(toBen, "main").isEmpty)
    // A single packet uses the earlier app's storage format.
    if n == 0 || n == 2 {
      ann = try await person("Ann")
      await ann.poll()
    }
    let queued = ann.lines(toBen).dropFirst(start)
    try require("queued in order", queued.map(\.body) == Array(texts.prefix(n + 1)))
    try require("each waits", queued.allSatisfy { ann.waits(toBen, $0) })
  }
  ann.edit(toBen, "main", "Still a draft")
  let before = ann.lines(toBen).count
  let sent = try? await ann.attach(toBen, "main", "", "Voice.m4a", "audio/mp4", Data(count: 500))
  try require("no file", sent == nil && ann.lines(toBen).count == before)
  ann = try await person("Ann")
  await ann.poll()
  let queued = ann.lines(toBen).dropFirst(start)
  try require("all survived", queued.map(\.body) == texts && queued.allSatisfy { ann.waits(toBen, $0) })
  try require("still offline", ben.lines(fromAnn).count == received)
  // The relay took the first packet. The sender must retry it without overtaking or duplicating it.
  route.fault = .loseAnswer
  await ann.poll()
  await ben.poll()
  try require("only the head", ben.lines(fromAnn).dropFirst(received).map(\.body) == [texts[0]])
  ann = try await person("Ann")
  route.fault = .none
  // The head is accepted again but storage fails while promoting its successor.
  refusing.only = { $0 == toBen }
  refusing.skip = 1
  let hits = refusing.hit
  await ann.poll()
  refusing.stop()
  try require("promotion refused", refusing.hit > hits)
  ann = try await person("Ann")
  await sync(ann, ben, cy)
  for n in 1...3 { try require("group \(n)", got(ben, group, "Offline \(n)") == 1) }
  let delivered = ben.lines(fromAnn).dropFirst(received)
  try require("once, in order", delivered.map(\.id) == queued.map(\.id) && delivered.map(\.body) == texts)
  try require("nothing waiting", queued.allSatisfy { !ann.waits(toBen, $0) })
  try require("draft preserved", ann.draft(toBen, "main") == "Still a draft")
  print("PASS Swift offline queue, refused append, restarts, lost answer, ordered delivery and draft")

  // Originals stay with the open profile, including when a later save cannot reach the relay.
  let png = Data(base64Encoded:
    "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII=")!
  try await ann.attach(toBen, "main", "", "Garden.png", "image/png", png)
  await sync(ann, ben)
  guard let file = ben.lines(fromAnn).last?.file, file.photoKey != nil else {
    throw Failed(step: "incoming photo")
  }
  let renamed = MediaDescriptor(hash: file.hash, key: file.key, type: "image/svg+xml", size: file.size)
  try require("exclude vectors", renamed.photoKey == nil)
  try require("receive original", try await ben.download(file) == png)
  route.fault = .away
  try require("offline photo", try await ben.download(file) == png)
  let fresh = try await person("Ben")
  try require("no persisted copy", (try? await fresh.download(file)) == nil)
  route.fault = .none
  print("PASS Swift incoming photo, offline reuse and fresh session")

  let diagnostic = NavigationReport()
  diagnostic.record(.tap)
  try require("disabled by default", diagnostic.events.isEmpty)
  diagnostic.enable(true)
  for _ in 0..<90 { diagnostic.record(.tap) }
  diagnostic.record(.composerReady)
  try require("bounded report", diagnostic.events.count == 64 && diagnostic.events.last == .composerReady)
  diagnostic.enable(false)
  try require("reset on lock", diagnostic.events.isEmpty)
  let trip = UUID().uuidString.lowercased()
  try await ben.send(fromAnn, trip, "Travel", "boarding")
  await sync(ben, ann)
  let end = ann.unread(toBen).last
  try require("arrival time", end?.localTime != nil && end?.topic == trip)
  try require("draft scope", ann.inboxChats(.drafts, query: "Travel", main: "Main").contains(toBen))
  try require("unread scope", ann.inboxChats(.unread, query: "Travel", main: "Main").contains(toBen))
  try require("no group", !ann.inboxChats(.groups, query: "", main: "Main").contains(toBen))
  try require("stale clear", !ann.clearTopic(toBen, trip, through: nil))
  ann.edit(toBen, trip, "private draft")
  refusing.only = { $0 == "index" }
  refusing.skip = 0
  try require("refused clear", !ann.clearTopic(toBen, trip, through: end?.id))
  refusing.stop()
  try require("refused draft remains", ann.draft(toBen, trip) == "private draft")
  try require("one topic only", ann.clearTopic(toBen, trip, through: end?.id))
  let again = try await person("Ann")
  await again.loadOverviewLocally()
  try require("cleared topic stayed clear", again.lines(toBen).allSatisfy { $0.topic != trip })
  try require("unrelated draft intact", again.draft(toBen, "main") == "Still a draft")
  try require("timestamps persist", again.lines(toBen).last?.localTime != nil)
  print("PASS Swift bounded diagnostics, topic filters, time, refused and durable local clears")

  refusing.only = { $0 == "index" }
  refusing.skip = 0
  do {
    try again.pauseDelivery(true)
    throw Failed(step: "pause despite storage failure")
  } catch DeviceError.unavailable {}
  refusing.stop()
  try require("pause rolled back", !again.deliveryPaused)
  try again.pauseDelivery(true)
  let paused = try await person("Ann")
  let calls = route.requests
  await paused.poll()
  try require("pause persisted with local history", paused.deliveryPaused && !paused.lines(toBen).isEmpty)
  try require("pause blocks sends", (try? await paused.send(toBen, "main", "", "blocked")) == nil)
  try require("pause blocks public checks", (try? await paused.createInvite("test", uses: 1, seconds: 900)) == nil)
  try require("pause blocks attachments", (try? await paused.download(file)) == nil)
  try require("pause blocks registration", !(await paused.pushRegistered()))
  try require("pause prevents new requests", route.requests == calls)
  try paused.pauseDelivery(false)
  await paused.poll()
  try require("resumed same service", route.requests > calls && !paused.deliveryPaused)
  print("PASS Swift pause, restart, zero new relay requests and resume")

  let priorHistory = paused.lines(toBen).map(\.id)
  let wrong = try await paused.reconnectOffer(toBen)
  try await cy.pair(paused.invitation(wrong))
  await sync(cy, paused)
  let restored = try await person("Ann")
  await restored.loadOverviewLocally()
  try require("different signed profile after restart", restored.views[wrong]?.identity != nil
    && restored.reconnectMatch(wrong) == false)
  do {
    try await restored.approve(wrong)
    throw Failed(step: "approved a different identity")
  } catch DeviceError.invalid {}
  let right = try await restored.reconnectOffer(toBen)
  try await ben.pair(restored.invitation(right))
  guard let newAnn = ben.selected else { throw Failed(step: "new chat") }
  await sync(ben, restored)
  try require("matching key still needs approval", restored.reconnectMatch(right) == true
    && restored.views[right]?.approved == false && newAnn != fromAnn)
  try await restored.approve(right)
  try await ben.approve(newAnn)
  await sync(ben, restored)
  try require("separate verified connection", restored.views[right]?.ready == true
    && restored.lines(right).isEmpty && restored.lines(toBen).map(\.id) == priorHistory
    && restored.draft(toBen, "main") == "Still a draft")
  print("PASS Swift reconnection checks the original profile after restart and preserves the old chat")
}
