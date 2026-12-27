import Foundation

/// Pending work, nicknames, origins and codes that end.
@MainActor func peopleJourney(_ origin: String, _ root: URL) async throws {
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
      Store(store: try TestStore(root.appendingPathComponent("people-" + name)), refusing: refusing)
    }
    if model.display.isEmpty { try await model.create(name, origin, "") }
    return model
  }
  func sync(_ people: ConnectedModel...) async {
    for _ in 0..<4 { for p in people { await p.poll() } }
  }
  var ann = try await person("Ann")
  let ben = try await person("Ben")
  let cy = try await person("Cy")
  try require("nothing waits", ann.pending.isEmpty)

  let invite = try await ann.createInvite("Garden club", uses: 5, seconds: 3600)
  guard let shared = ann.invites.first?.code else { throw Failed(step: "invite") }
  try await ben.pair(shared)
  let quick = try await ann.createOffer()
  try ann.hold(Invitation(code: "ABCDEFGHJKLM", origin: ""))
  try await ann.refreshInvites()
  await sync(ben, ann)
  var work = ann.pending
  try require("two need Ann", work.todo == 2 && work.checks.count == 1 && work.review.count == 1)
  try require("open codes", work.codes.map(\.id) == [quick] && work.invites.map(\.id) == [invite])
  try ann.release(ann.held[0].item)
  let benID = work.checks[0]
  try require("left to Pending", work.unready.contains(benID))
  try await ann.approve(benID)
  try require("now Ben has to", ann.pending.todo == 0 && ann.pending.waiting == [benID])
  try await ben.approve(ben.ids[0])
  await sync(ben, ann)
  try require("connected", ann.pending.waiting.isEmpty && ann.views[benID]?.ready == true)
  try require("back in the inbox", !ann.pending.unready.contains(benID) && ann.ids.contains(benID))

  // Leaving the app closes the open chat and nothing else. Coming back asks for a new list only
  // if a chat was closed, or opened by something that ended meanwhile.
  try await ben.send(ben.ids[0], "main", "", "While you were away")
  await sync(ben, ann)
  ann.selected = nil
  ann.leave()
  ann.comeBack()
  try require("nothing was open", ann.returns == 0)
  ann.selected = benID
  ann.edit(benID, "main", "Unsent")
  let unread = ann.unread(benID).count
  ann.leave()
  try require("closed", ann.selected == nil && ann.returns == 0)
  ann.leave()
  ann.comeBack()
  try require("one new list", ann.selected == nil && ann.returns == 1)
  try require(
    "kept", ann.draft(benID, "main") == "Unsent" && unread == 1 && ann.unread(benID).count == 1)
  ann.comeBack()
  try require("only once", ann.returns == 1)
  ann.leave()
  ann.selected = benID
  ann.comeBack()
  try require("opened meanwhile", ann.selected == benID && ann.returns == 2)
  ann.selected = nil
  ann.edit(benID, "main", "")
  ann.read(benID, "main", through: ann.lines(benID).last?.id ?? "")
  let filter = GuestFilter(id: invite, label: "Garden club")
  try require(
    "origins", ann.source(benID) == .invite && ann.through(benID, filter)
      && ann.guestCount(filter) == 1 && ben.source(ben.ids[0]) == .joined
      && ann.added(benID) != nil && ann.approvedAt(benID) != nil)

  // Another invitation with the same label is another invitation.
  try require("same label", !ann.through(benID, GuestFilter(id: "id2", label: "Garden club")))
  try require("blank", !ann.through(benID, GuestFilter(id: "", label: "")))

  // Local words. Storage that refuses changes nothing, and trying again works.
  let nick = "Nickname-canary-91b7f3"
  refusing.on = true
  try require("refused", (try? ann.describe(benID, nick: nick, note: "Lake")) == nil)
  try require("taken back", ann.called(benID) == "Ben" && ann.note(benID).isEmpty)
  refusing.on = false
  try ann.describe(benID, nick: " " + nick + " ", note: "Lake")
  try require("own name", ann.called(benID) == nick && ann.views[benID]?.name == "Ben")
  try require("too long", (try? ann.describe(benID, nick: String(repeating: "x", count: 41), note: "")) == nil)
  try require(
    "found", ann.find(benID, "canary", main: "Main") == .name
      && ann.find(benID, "ben", main: "Main") == .name
      && ann.find(benID, "garden", main: "Main") == .invite
      && ann.find(benID, "lake", main: "Main") == .note && ann.find(benID, "zz", main: "Main") == nil)

  // Cy uses the one-time code in time. Ann comes back long after its end.
  guard let code = ann.invitation(quick) else { throw Failed(step: "code") }
  try await ann.send(benID, "main", "", "Hello")
  try await cy.pair(code)
  await sync(cy)
  ann = try await person("Ann")
  try require("kept after a restart", ann.called(benID) == nick)
  ann.clock = { Date().addingTimeInterval(1000) }
  try require("only hidden", ann.pending.codes.isEmpty && ann.pending.expired == [quick])
  // Even a wrong answer can't remove a request that has arrived.
  ann.askExpired = { _, _ in true }
  await sync(ann, cy)
  try require(
    "late request", ann.pending.checks == [quick] && ann.pending.expired.isEmpty
      && ann.source(quick) == .code)

  // One that nobody used stays while the service can't answer or says otherwise.
  let old = try await ann.createOffer()
  let start = Date()
  var step = 2000.0
  ann.clock = { start.addingTimeInterval(step) }
  ann.askExpired = { _, _ in throw DeviceError.unavailable }
  await ann.poll()
  try require("no answer", ann.pending.expired == [old])
  ann.askExpired = { _, _ in false }
  step += 60
  await ann.poll()
  try require("still accepted there", ann.pending.expired == [old])
  ann.askExpired = { _, _ in true }
  step += 60
  ann.selected = benID
  await ann.poll()
  try require("gone when confirmed", !ann.ids.contains(old) && ann.pending.expired.isEmpty)
  try require("selection stays", ann.selected == benID)
  // Ben never hears his nickname, his note or the label.
  await sync(ben, ann)
  let folder = root.appendingPathComponent("people-Ben")
  for name in try FileManager.default.contentsOfDirectory(atPath: folder.path) {
    let data = try Data(contentsOf: folder.appendingPathComponent(name))
    for secret in [nick, "Garden club"] {
      try require("leak in " + name, data.range(of: Data(secret.utf8)) == nil)
    }
  }
  print("PASS Swift pending work, nicknames, origins, refused storage and codes that end")
}
