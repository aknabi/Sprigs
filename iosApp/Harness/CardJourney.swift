import Foundation

/// Shared names and photos, what each contact and group is told, and quiet time.
@MainActor func cardJourney(_ origin: String, _ root: URL) async throws {
  struct Failed: Error { let step: String }
  func require(_ step: String, _ good: Bool) throws { if !good { throw Failed(step: step) } }
  final class Refusing: @unchecked Sendable { var on = false }
  let refusing = Refusing()
  struct Store: ProfileStorage {
    let store: TestStore
    let refusing: Refusing
    func read(_ id: String) throws -> Data? { try store.read(id) }
    func write(_ data: Data, id: String) throws {
      if refusing.on { throw DeviceError.unavailable }
      try store.write(data, id: id)
    }
    func remove(_ id: String) throws { try store.remove(id) }
  }
  func person(_ name: String) async throws -> ConnectedModel {
    let model = ConnectedModel {
      Store(store: try TestStore(root.appendingPathComponent("card-" + name)), refusing: refusing)
    }
    if model.display.isEmpty { try await model.create(name, origin, "") }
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
  func holds(_ name: String, _ text: String) throws -> Bool {
    let folder = root.appendingPathComponent("card-" + name)
    return try FileManager.default.contentsOfDirectory(atPath: folder.path).contains {
      try Data(contentsOf: folder.appendingPathComponent($0)).range(of: Data(text.utf8)) != nil
    }
  }
  // A header is enough here. Nothing in this test draws it.
  let photo = Data(
    [0xff, 0xd8, 0xff, 0xc0, 0, 11, 8, 0, 128, 0, 128, 1, 1, 0x11, 0, 0xff, 0xda, 0, 8, 1, 1, 0, 0]
      + [63, 0] + [UInt8](repeating: 7, count: 900) + [0xff, 0xd9])

  var ann = try await person("Ann")
  let ben = try await person("Ben")
  let cy = try await person("Cy")
  let (toBen, fromAnn) = try await pair(ann, ben)
  let (toCy, cyAnn) = try await pair(ann, cy)
  try ann.createGroup("Old group", [toBen, toCy], secure: false)
  guard let group = ann.selected else { throw Failed(step: "group") }
  await sync(ann, ben, cy)
  for p in [ben, cy] { try p.modify(group) { try $0.join() } }
  await sync(ben, cy, ann, ben, cy)

  // Saving tells nobody. What a stale editor or a stale list started from doesn't count.
  let start = ann.card
  refusing.on = true
  try require("refused", (try? ann.setIdentity("Annika", photo, was: start)) == nil)
  try require("taken back", ann.display == "Ann" && ann.card.photo == nil)
  refusing.on = false
  try require("saved", try ann.setIdentity(" Annika ", photo, was: start) && ann.display == "Annika")
  try require("stale editor", try !ann.setIdentity("Older", nil, was: start) && ann.display == "Annika")
  await sync(ann, ben, cy)
  try require("nobody told", ben.views[fromAnn]?.offered == nil && ann.told(toBen) == nil)
  try require("nobody chosen", try !ann.share([], ann.card))
  try require("not a contact", try !ann.share([toBen, group], ann.card))
  try require("not what was shown", try !ann.share([toBen], start))

  try require("shared", try ann.share([toBen], ann.card) && ann.cardWaits(toBen))
  await sync(ann, ben, cy)
  try require("handed over", !ann.cardWaits(toBen) && ann.told(toBen)?.name == "Annika")
  guard let first = ben.views[fromAnn]?.offered else { throw Failed(step: "offered") }
  let code = ben.views[fromAnn]?.fingerprint
  try require("waits", ben.views[fromAnn]?.name == "Ann" && ben.pending.cards == [fromAnn])
  try require("only Ben", cy.views[cyAnn]?.offered == nil)
  try require("no messages", ben.lines(fromAnn).isEmpty)

  // A newer one arrives while the older one is still on the screen.
  try require("again", try ann.setIdentity("Anni", photo, was: ann.card))
  try require("shared again", try ann.share([toBen], ann.card))
  await sync(ann, ben)
  for use in [true, false] {
    try require("unseen", try await !ben.answer(fromAnn, first, use: use))
  }
  guard let second = ben.views[fromAnn]?.offered, second.name == "Anni" else {
    throw Failed(step: "kept")
  }
  refusing.on = true
  try require("refused answer", (try? await ben.answer(fromAnn, second, use: true)) == nil)
  refusing.on = false
  await sync(ben)
  try require("still waits", ben.views[fromAnn]?.offered == second && ben.views[fromAnn]?.name == "Ann")
  try require("used", try await ben.answer(fromAnn, second, use: true))
  try require(
    "shown", ben.views[fromAnn]?.name == "Anni" && ben.views[fromAnn]?.photo == photo
      && ben.views[fromAnn]?.fingerprint == code && ben.pending.cards.isEmpty)
  try require("history", ben.history.map(\.kind) == [.contactPhoto, .contact])
  try ben.clearHistory()
  try require("cleared", ben.history.isEmpty)

  // Cy was told nothing, so no message, roster or new group may say it.
  try require("third name", try ann.setIdentity("Secret-name", nil, was: ann.card))
  try await ann.send(toCy, "main", "", "Hi Cy")
  try await ann.send(toBen, "main", "", "Hi Ben")
  try await ann.send(group, "main", "", "Hi all")
  try ann.modify(group) { $0.expel(toBen, display: ann.display) }
  try ann.createGroup("One", [toCy], secure: false)
  await sync(ann, ben, cy)
  try require("said to Cy", cy.lines(cyAnn).last?.body == "Hi Cy" && cy.lines(group).last?.body == "Hi all")
  try require(
    "name known there",
    ann.nameFor(toBen) == "Anni" && ann.nameFor(toCy) == "Ann" && ann.nameFor(group) == "Ann"
      && ann.nameFor([toCy]) == "Ann" && ann.nameFor([toBen, toCy]) == "Secret-name")
  for name in ["Secret-name", "Annika", "Anni"] { try require("told Cy", try !holds("Cy", name)) }
  try require("told Ben", try !holds("Ben", "Secret-name"))
  ann = try await person("Ann")
  try require("restart", ann.display == "Secret-name" && ann.nameFor(toCy) == "Ann")
  let dee = try await person("Dee")
  let (_, deeAnn) = try await pair(ann, dee)
  try require("new contact", dee.views[deeAnn]?.name == "Secret-name")

  // Quiet time. One alert for its end, and none for what is muted.
  let now = Date()
  ben.clock = { now }
  try ben.setQuiet(Quiet().start(hours: 1, now: now))
  try await ann.send(toBen, "main", "", "During quiet time")
  await sync(ann)
  guard case .later(let end, let count) = await ben.checkAlerts() else { throw Failed(step: "later") }
  try require("its end", abs(end.timeIntervalSince(now) - 3600) < 1 && count > 0)
  try require("nothing new", await ben.checkAlerts() == nil)
  ben.toggleMute(fromAnn, "main")
  ben.temporary(fromAnn, "main", hours: 1)
  try await ann.send(toBen, "main", "", "Muted")
  await sync(ann)
  try require("quiet wins", await ben.checkAlerts() == nil)
  let store = ben.storage()
  try require("sizes", store.total > 0 && store.chats.contains { $0.id == fromAnn && $0.messages > 0 })
  // Deleting one chat's messages here is for good, and only what its reader saw.
  let seen = ben.lines(fromAnn)
  try require("newer line", try await !ben.clear(fromAnn, last: seen.first?.id, count: 1))
  try require("held before", try holds("Ben", "During quiet time"))
  try require("deleted", try await ben.clear(fromAnn, last: seen.last?.id, count: seen.count))
  let all = cy.lines(group)
  try require("group", try await cy.clear(group, last: all.last?.id, count: all.count))
  for name in ["During quiet time", "Muted"] { try require("still there", try !holds("Ben", name)) }
  try require("group still there", try !holds("Cy", "Hi all") && holds("Cy", "Hi Cy"))
  try await ann.send(toBen, "main", "", "Afterwards")
  await sync(ann, ben)
  try require("goes on", ben.lines(fromAnn).map(\.body) == ["Afterwards"])
  print("PASS Swift shared names and photos, consent, what each chat is told, and quiet time")
}
