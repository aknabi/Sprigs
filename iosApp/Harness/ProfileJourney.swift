import Foundation

/// Files and keys as Apple keeps them: one folder and one key per profile.
@MainActor private final class TestDevice {
  let root: URL
  var refuseErasure = false
  var unreadable = Set<String>()
  private(set) var erased = [String]()
  init(_ root: URL) { self.root = root }
  private func key(_ id: String) -> URL { root.appendingPathComponent("key-" + id) }
  private func folder(_ id: String) -> URL { root.appendingPathComponent("files-" + id) }
  func open(_ id: String) throws -> any ProfileStorage {
    if unreadable.contains(id) { throw DeviceError.unavailable }
    let store = try TestStore(folder(id))
    if !FileManager.default.fileExists(atPath: key(id).path) {
      try Data(UUID().uuidString.utf8).write(to: key(id))
    }
    return store
  }
  func erase(_ id: String) throws {
    if refuseErasure { throw DeviceError.unavailable }
    erased.append(id)
    try FileManager.default.removeItem(at: key(id))
    try FileManager.default.removeItem(at: folder(id))
  }
  /// Every stored byte of a profile, with its key.
  func contents(_ id: String) throws -> [String: Data] {
    guard FileManager.default.fileExists(atPath: folder(id).path) else { return [:] }
    var all = ["key": try Data(contentsOf: key(id))]
    for name in try FileManager.default.contentsOfDirectory(atPath: folder(id).path) {
      all[name] = try Data(contentsOf: folder(id).appendingPathComponent(name))
    }
    return all
  }
}

private struct Failed: Error { let step: String }

/// Notifications, removal and push registration of several profiles on one device.
@MainActor func profileJourney(_ origin: String, _ root: URL) async throws {
  let suite = "sprigs-test-" + UUID().uuidString
  guard let defaults = UserDefaults(suiteName: suite) else { throw DeviceError.invalid }
  AppleProfiles.defaults = defaults
  defer {
    AppleProfiles.defaults = .standard
    defaults.removePersistentDomain(forName: suite)
  }
  let device = TestDevice(root.appendingPathComponent("device"))
  try FileManager.default.createDirectory(at: device.root, withIntermediateDirectories: true)
  var calls = [String]()
  var cleared = [String]()
  var offline = Set<String>()
  // Runs while a request of the erasure is suspended.
  var duringWithdrawal: () throws -> Void = {}
  var duringUnregister: () throws -> Void = {}
  let shelf = ProfileKeeper.Shelf(open: device.open, erase: device.erase)
  let keeper = ProfileKeeper(shelf)
  keeper.erased = { cleared.append($0) }
  keeper.withdraw = { model in
    let left = try await model.withdrawInvites()
    calls.append("withdraw " + model.display)
    try duringWithdrawal()
    return left
  }
  keeper.register = { model, token in
    await Task.yield()
    calls.append((token ?? "none") + " " + model.display)
    if token == nil { try duringUnregister() }
    if offline.contains(model.display) { throw DeviceError.unavailable }
  }
  func require(_ step: String, _ good: Bool) throws { if !good { throw Failed(step: step) } }
  func confirm() throws -> ProfileKeeper.Ticket {
    guard let ticket = keeper.ticket(for: keeper.model(for: keeper.profile)) else {
      throw Failed(step: "ticket")
    }
    return ticket
  }
  func add(_ name: String) async throws -> String {
    guard let id = keeper.blank else { throw Failed(step: "room for " + name) }
    try keeper.change(to: id)
    try await keeper.model(for: id).create(name, origin, "")
    return id
  }

  let one = AppleProfiles.main
  try await keeper.model(for: one).create("One", origin, "")
  keeper.setPush(true)
  keeper.setToken("t")
  await keeper.settled()
  try require("first address", calls == ["t One"])
  // A setup finishes after the pass that found it without a name.
  guard let two = keeper.blank else { throw Failed(step: "room for Two") }
  try keeper.change(to: two)
  await keeper.settled()
  calls = []
  keeper.renew()
  await keeper.settled()
  try require("nothing to register yet", calls.isEmpty)
  try await keeper.model(for: two).create("Two", origin, "")
  keeper.renew()
  await keeper.settled()
  try require("prompt registration", calls == ["t Two"])
  keeper.renew()
  await keeper.settled()
  try require("registered once", calls == ["t Two"])
  // Another one finishes while a pass that already went by it is still under way.
  guard let three = keeper.blank else { throw Failed(step: "room for Three") }
  calls = []
  let spy = keeper.register
  var resume: CheckedContinuation<Void, Never>?
  keeper.register = { model, token in
    if resume == nil { await withCheckedContinuation { resume = $0 } }
    try await spy(model, token)
  }
  try keeper.change(to: three)
  for _ in 0..<1000 where resume == nil { await Task.yield() }
  try require("pass under way", resume != nil && calls.isEmpty)
  // The keeper visits the profile on screen first, and found it blank.
  keeper.model(for: three).display = "Three"
  keeper.renew()
  try require("one pass at a time", calls.isEmpty)
  resume?.resume()
  await keeper.settled()
  try require(
    "registered after that pass", calls.last == "t Three" && calls.filter { $0 == "t Three" }.count == 1)
  keeper.register = spy
  keeper.model(for: three).display = ""
  try await keeper.model(for: three).create("Three", origin, "")

  // The first service in line is offline. The others register now, and only this one again.
  calls = []
  offline = ["Three"]
  let start = Date()
  keeper.setToken("u")
  await keeper.settled()
  try require("failure is contained", Set(calls) == ["u One", "u Two", "u Three"])
  try require("failure is known", keeper.failures == [three])
  calls = []
  keeper.renew(now: start.addingTimeInterval(30))
  await keeper.settled()
  try require("no early retry", calls.isEmpty)
  keeper.renew(now: Date().addingTimeInterval(61))
  await keeper.settled()
  try require("one retry", calls == ["u Three"])
  calls = []
  keeper.renew(now: Date().addingTimeInterval(3601))
  await keeper.settled()
  try require("others stay renewed", calls.count == 3)
  // Turning notifications off reaches every service that answers, and remembers the rest.
  calls = []
  keeper.setPush(false)
  await keeper.settled()
  try require("withdrawn", Set(calls) == ["none One", "none Two", "none Three"])
  try require("withdrawal pending", defaults.bool(forKey: "pushWithdrawal"))
  // A profile that can't be read for now may still be registered. That isn't a success.
  offline = []
  device.unreadable = [two]
  let unread = keeper.model(for: two)
  unread.unavailable = true
  keeper.setPush(true)
  keeper.setToken("w")
  await keeper.settled()
  calls = []
  keeper.setPush(false)
  await keeper.settled()
  try require("unread profile is known", keeper.failures == [two])
  try require("others withdrawn", Set(calls) == ["none One", "none Three"])
  for minute in 1...3 {
    keeper.renew(now: Date().addingTimeInterval(Double(minute) * 61))
    await keeper.settled()
    try require("still pending", defaults.bool(forKey: "pushWithdrawal"))
  }
  try require("others left alone", calls.count == 2)
  device.unreadable = []
  keeper.renew(now: Date().addingTimeInterval(300))
  await keeper.settled()
  try require("withdrawn once readable", calls.last == "none Two" && calls.count == 3)
  try require("withdrawal done", !defaults.bool(forKey: "pushWithdrawal"))
  keeper.setPush(true)
  keeper.setToken("v")
  await keeper.settled()

  /// Runs an erasure that a notification interrupts. Nothing may be gone afterwards.
  func interrupted(
    _ step: String, anyway: Bool = false, before: () throws -> Void = {}
  ) async throws {
    try keeper.change(to: one)
    await keeper.settled()
    let kept = try [one, two, three].map { try device.contents($0) }
    calls = []
    let ticket = try confirm()
    try before()
    do {
      _ = try await keeper.erase(ticket, anyway: anyway)
      throw Failed(step: step + " erased a profile")
    } catch is ProfileChanged {}
    duringWithdrawal = {}
    duringUnregister = {}
    try require(step + ": no erasure", device.erased.isEmpty && cleared.isEmpty)
    try require(step + ": all listed", AppleProfiles.all == [one, two, three])
    let now = try [one, two, three].map { try device.contents($0) }
    // Withdrawing codes saves the confirmed profile again. The others stay byte for byte.
    try require(step + ": same bytes", now[1] == kept[1] && now[2] == kept[2])
    try require(
      step + ": same key and files",
      now[0]["key"] == kept[0]["key"] && Set(now[0].keys) == Set(kept[0].keys))
    try require(step + ": usable", (try? keeper.model(for: one).setNote("x", "y")) != nil)
    await keeper.settled()
    for name in ["One", "Two", "Three"] {
      try require(
        step + ": alerts of " + name, calls.last { $0.hasSuffix(" " + name) } == "v " + name)
    }
    try require(step + ": no other withdrawal", !calls.contains { ["none Two", "none Three"].contains($0) })
  }
  func notified(_ ids: String...) throws { for id in ids { try keeper.change(to: id) } }
  try await interrupted("before start") { try notified(two) }
  try await interrupted("there and back before start") { try notified(two, one) }
  try await interrupted("override before start", anyway: true) { try notified(two) }
  duringWithdrawal = { try notified(two) }
  try await interrupted("during withdrawal")
  duringWithdrawal = { try notified(two, one) }
  try await interrupted("there and back during withdrawal")
  duringUnregister = {
    duringUnregister = {}
    try notified(two)
  }
  try await interrupted("during unregister")
  duringUnregister = {
    duringUnregister = {}
    try notified(three, one)
  }
  try await interrupted("override, there and back during unregister", anyway: true)

  // A view that still shows the first profile cannot start work for the second.
  let stale = keeper.model(for: one)
  try notified(one, two)
  try require("no ticket for an old view", keeper.ticket(for: stale) == nil)
  // An invitation leaves the profile it was reviewed in, never the one opened meanwhile.
  let item = Invitation(code: "ABCDEFGHJKLMNPQRSTUV", origin: "")
  for id in [one, two] { try keeper.model(for: id).hold(item) }
  try notified(one)
  // Only an open profile can opt itself in. The summary visits local records only.
  let moving = try confirm()
  guard let off = keeper.listed.first(where: { $0.id == one }) else { throw Failed(step: "row") }
  try require("overview off", !off.included)
  try require("no count until opt-in", await keeper.overview(off, from: moving) == nil)
  try keeper.include(off, inOverview: true, from: moving)
  guard let opted = keeper.listed.first(where: { $0.id == one }) else { throw Failed(step: "row") }
  try require("opted in", opted.included)
  try require("pending count", await keeper.overview(opted, from: moving) == .init(unread: 0, pending: 1))
  try notified(two)
  let here = try confirm()
  try require("stale overview", await keeper.overview(opted, from: moving) == nil)
  try require("can't opt another out", (try? keeper.include(opted, inOverview: false, from: here)) == nil)
  try require("counts without switching", await keeper.overview(opted, from: here)?.pending == 1)
  try require("same profile", keeper.profile == two)
  device.unreadable = [one]
  try require("locked profile has no counts", await keeper.overview(opted, from: here) == nil)
  device.unreadable = []
  try notified(one)
  try keeper.include(opted, inOverview: false, from: confirm())
  try require("stale opt-in", await keeper.overview(opted, from: confirm()) == nil)
  try keeper.include(off, inOverview: true, from: confirm())
  try notified(two)
  try require(
    "stale move", (try? keeper.change(to: three, carrying: item, from: moving)) == nil)
  try require(
    "invitation kept",
    [one, two].allSatisfy { keeper.model(for: $0).held.map(\.item) == [item] }
      && keeper.model(for: three).held.isEmpty && keeper.profile == two)
  for id in [one, two] { try keeper.model(for: id).release(item) }

  // Read a real local inbox after its model has been reloaded. Inspecting its
  // count from the second profile must leave the message unread on the first.
  let recipient = keeper.model(for: one)
  let sender = keeper.model(for: two)
  let receive = try await recipient.createOffer()
  try await sender.pair(recipient.invitation(receive))
  for _ in 0..<3 { await sender.poll(); await recipient.poll() }
  guard let send = sender.ids.first else { throw Failed(step: "overview pair") }
  try await recipient.approve(receive)
  try await sender.approve(send)
  for _ in 0..<3 { await recipient.poll(); await sender.poll() }
  try await sender.send(send, "main", "", "Unread")
  for _ in 0..<3 { await sender.poll(); await recipient.poll() }
  try require("fixture unread", recipient.unread(receive).count == 1)
  recipient.unavailable = true
  let snapshot = await keeper.overview(opted, from: try confirm())
  try require("cold inbox count", snapshot == .init(unread: 1, pending: 0))
  try require("overview leaves it unread", keeper.profile == two
    && keeper.model(for: one).unread(receive).count == 1)

  // The same ID with another model is not what was confirmed.
  try notified(one)
  let replaced = try confirm()
  replaced.model.unavailable = true
  let fresh = keeper.model(for: one)
  try require("replacement", fresh !== replaced.model && fresh.display == "One")
  do {
    _ = try await keeper.erase(replaced, anyway: true)
    throw Failed(step: "replaced model erased")
  } catch is ProfileChanged {}
  try require("replacement kept", device.erased.isEmpty)

  // A code its service did not confirm keeps everything until the reader decides.
  let until = Date().addingTimeInterval(600)
  let confirmed = keeper.withdraw
  keeper.withdraw = { _ in [until] }
  let left = try await keeper.erase(try confirm(), anyway: false)
  try require("unconfirmed code", left == [until] && device.erased.isEmpty)
  keeper.withdraw = confirmed
  // Storage that refuses leaves a profile that opens again.
  await keeper.settled()
  device.refuseErasure = true
  do {
    _ = try await keeper.erase(try confirm(), anyway: false)
    throw Failed(step: "refused erasure")
  } catch is DeviceError {}
  device.refuseErasure = false
  try require(
    "opens again", keeper.profile == one && keeper.model(for: one).display == "One"
      && (try? keeper.model(for: one).setNote("x", "z")) != nil)

  // Without an interruption exactly the confirmed profile goes, with its own alerts and address.
  await keeper.settled()
  let kept = try [two, three].map { try device.contents($0) }
  calls = []
  let done = try await keeper.erase(try confirm(), anyway: false)
  try require("success", done.isEmpty && device.erased == [one] && cleared == [one])
  try require("next profile", keeper.profile == two && AppleProfiles.all == [two, three])
  try require("erased profile has no counts", await keeper.overview(opted, from: confirm()) == nil)
  try require("late tap cannot restore it", (try? keeper.change(to: opted, from: confirm())) == nil)
  try require("other bytes", try [two, three].map { try device.contents($0) } == kept)
  try require("one address withdrawn", calls.filter { $0.hasPrefix("none") } == ["none One"])
  await keeper.settled()
  // Two profiles fail to register and one of them is erased. Only the other stays pending.
  offline = ["Two", "Three"]
  keeper.setToken("y")
  await keeper.settled()
  try require("both pending", keeper.failures == [two, three])
  offline = ["Three"]
  // The override path takes the same route and skips only the invitations.
  calls = []
  keeper.withdraw = { _ in throw Failed(step: "override withdrew") }
  _ = try await keeper.erase(try confirm(), anyway: true)
  keeper.withdraw = confirmed
  try require("override", device.erased == [one, two] && AppleProfiles.all == [three])
  try require("last bytes", try device.contents(three) == kept[1])
  await keeper.settled()
  try require("erased one forgotten, survivor pending", keeper.failures == [three])
  keeper.setPush(false)
  await keeper.settled()
  try require("survivor not withdrawn", defaults.bool(forKey: "pushWithdrawal"))
  offline = []
  calls = []
  keeper.renew(now: Date().addingTimeInterval(65))
  await keeper.settled()
  try require("survivor withdrawn", calls == ["none Three"] && keeper.failures.isEmpty)
  try require("nothing pending", !defaults.bool(forKey: "pushWithdrawal"))
  // An unfinished setup that is erased leaves nothing to wait for either.
  keeper.setPush(true)
  keeper.setToken("z")
  guard let unfinished = keeper.blank else { throw Failed(step: "room for a setup") }
  try notified(unfinished)
  await keeper.settled()
  _ = try await keeper.erase(try confirm(), anyway: false)
  await keeper.settled()
  try require("setup forgotten", keeper.failures.isEmpty && keeper.profile == three)

  // An abandoned setup is used again. One with a key or an invitation is not.
  var setups = [String]()
  guard let empty = keeper.blank else { throw Failed(step: "blank") }
  try notified(empty, three)
  for _ in 0..<10 { try require("reused", keeper.blank == empty) }
  try keeper.model(for: empty).hold(item)
  setups.append(empty)
  while let id = keeper.blank {
    try require("untouched", !setups.contains(id))
    try notified(id)
    if setups.count == 1 {
      // A registration that failed has already stored its signing key.
      _ = try? await keeper.model(for: id).create("Nobody", "http://127.0.0.1:1", "")
      try require("setup key", keeper.model(for: id).display.isEmpty)
      try notified(three)
    } else {
      try keeper.change(to: three, from: try confirm())
      try keeper.model(for: id).hold(item)
    }
    setups.append(id)
  }
  try require("full", AppleProfiles.all.count == AppleProfiles.limit && setups.count == 7)
  let before = try setups.map { try device.contents($0) }
  try require("full switch", (try? keeper.change(to: AppleProfiles.newID())) == nil)
  try require("nothing dropped", try setups.map { try device.contents($0) } == before)
  // Discarding one explicitly makes room and leaves the rest alone.
  try notified(setups[3])
  _ = try await keeper.erase(try confirm(), anyway: false)
  try require("room again", keeper.blank != nil && AppleProfiles.all.count == 7)
  try require(
    "others kept",
    try setups.enumerated().allSatisfy {
      try $0.offset == 3 || device.contents($0.element) == before[$0.offset]
    })
  try require("only that one", device.erased == [one, two, unfinished, setups[3]])
  print("PASS Swift erasures bound to one profile, independent push and reusable setups")
}
