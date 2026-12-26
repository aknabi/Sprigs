import Foundation

/// Cards, private looks and presented codes of several profiles on one device.
@MainActor func lookJourney(_ origin: String, _ root: URL) async throws {
  struct Failed: Error { let step: String }
  func require(_ step: String, _ good: Bool) throws { if !good { throw Failed(step: step) } }
  func refused(_ step: String, _ work: () throws -> Void) throws {
    do { try work() } catch InviteIssue.replaced { return }
    throw Failed(step: step)
  }
  let suite = "sprigs-test-" + UUID().uuidString
  guard let defaults = UserDefaults(suiteName: suite) else { throw DeviceError.invalid }
  AppleProfiles.defaults = defaults
  defer {
    AppleProfiles.defaults = .standard
    defaults.removePersistentDomain(forName: suite)
  }
  var unreadable = Set<String>()
  func folder(_ id: String) -> URL { root.appendingPathComponent("looks-" + id) }
  let keeper = ProfileKeeper(
    .init(
      open: {
        if unreadable.contains($0) { throw DeviceError.unavailable }
        return try TestStore(folder($0))
      }, erase: { try FileManager.default.removeItem(at: folder($0)) }))
  func row(_ id: String) throws -> ProfileKeeper.Listed {
    guard let row = keeper.listed.first(where: { $0.id == id }) else { throw Failed(step: "row") }
    return row
  }
  func ticket() throws -> ProfileKeeper.Ticket {
    guard let ticket = keeper.ticket(for: keeper.model(for: keeper.profile)) else {
      throw Failed(step: "ticket")
    }
    return ticket
  }
  func erase() async throws { _ = try await keeper.erase(try ticket(), anyway: true) }

  var leaving: () -> Void = {}
  /// Creates a code, and lets something happen while its request is under way.
  func interrupted(_ step: String, shown: Bool = false, _ meanwhile: @escaping () throws -> Void) async throws {
    let model = keeper.model(for: keeper.profile)
    let real = model.makeCode
    let before = Set(model.offers.map(\.id))
    var made = ""
    model.makeCode = { access, code in
      made = code
      let setup = try await real(access, code)
      try meanwhile()
      return setup
    }
    defer { model.makeCode = real }
    var wanted = true
    leaving = { wanted = false }
    try await model.presentNew(while: { wanted }, then: {})
    let added = model.offers.filter { !before.contains($0.id) }
    try require(step + ": kept as an invitation", added.map(\.code) == [made])
    try require(step + ": shown", (model.presented?.code == made) == shown)
    model.endPresentation()
  }

  // One phone, whose first profile is replaced by another person with the same name.
  let one = AppleProfiles.main
  try await keeper.model(for: one).create("Alex", origin, "")
  let secret = "Night shift"
  try keeper.decorate(row(one), ProfileLook(secret, accent: .teal, symbol: .work, photo: Data([1])))
  try require("look", keeper.look.label == secret && keeper.look.symbol == .work)
  let model = keeper.model(for: one)
  for name in try FileManager.default.contentsOfDirectory(atPath: folder(one).path)
  where name != "look" {
    let bytes = try Data(contentsOf: folder(one).appendingPathComponent(name))
    try require("look stays out of " + name, bytes.range(of: Data(secret.utf8)) == nil)
  }
  // A code is presented until it is used, and never for a profile that isn't open.
  let quick = try await model.createOffer()
  try require("request stays closed", model.selected == nil)
  model.present("unknown")
  try require("unknown code", model.presented == nil)
  model.present(quick)
  guard let shown = model.presented else { throw Failed(step: "presented") }
  try require("one use", shown.uses == 1 && shown.until.timeIntervalSinceNow <= 900)
  try require("count", try row(one).invites == 1 && model.activeInvites == 1)
  let guest = ConnectedModel { try TestStore(root.appendingPathComponent("looks-guest")) }
  try await guest.create("Lea", origin, "")
  try await guest.pair(shown.code)
  for _ in 0..<100 where model.offers(shown) {
    await guest.poll()
    await model.poll()
    try await Task.sleep(for: .milliseconds(30))
  }
  try require("used code ends", !model.offers(shown) && model.presented == shown)
  try require("used code isn't counted", model.activeInvites == 0)
  model.endPresentation()

  // Nobody's selection is changed or used, and a late code never appears by itself.
  let chats = model.ids
  model.selected = "A"
  try await interrupted("undisturbed", shown: true) {}
  try require("selection stays", model.selected == "A")
  try await interrupted("another chat", shown: true) { model.selected = "B" }
  try require("new selection stays", model.selected == "B")
  try await interrupted("nothing selected", shown: true) { model.selected = nil }
  try require("no selection comes back", model.selected == nil)
  try await interrupted("closed") { leaving() }
  // As the inbox does whenever the app leaves the screen, with or without its lock.
  try await interrupted("in the background") {
    model.selected = nil
    model.endPresentation()
  }
  try require("background selection", model.selected == nil && model.ids.count == chats.count + 5)

  guard let two = keeper.blank else { throw Failed(step: "room") }
  try await interrupted("there and back") {
    try keeper.change(to: two)
    try keeper.change(to: one)
  }
  let away = try ticket()
  model.present(model.offers[0].id)
  try require("presented again", model.presented != nil)
  try keeper.change(to: two, from: away)
  try require("presentation ends with a switch", model.presented == nil)
  try await keeper.model(for: two).create("Second", origin, "")
  let old = try row(one)
  try require("card", old.name == "Alex" && old.look.label == secret && !old.identity.isEmpty)

  // Storage that can't be read says nothing, even if its look still could be.
  unreadable = [one]
  let closed = try row(one)
  try require(
    "unavailable", closed.unavailable && closed.name.isEmpty && closed.look == ProfileLook()
      && closed.identity.isEmpty)
  try refused("edit of an unavailable profile") { try keeper.decorate(closed, ProfileLook("x")) }
  do {
    try keeper.decorate(old, ProfileLook("x"))
    throw Failed(step: "unreadable edit")
  } catch is DeviceError {}
  unreadable = []

  // Show QR opens the chosen profile once, and only that one.
  try keeper.change(to: old, from: try ticket(), sharing: true)
  try require("wrong model", !keeper.wantsShare(keeper.model(for: two)))
  try require("asked once", keeper.wantsShare(keeper.model(for: one)))
  try require("not again", !keeper.wantsShare(keeper.model(for: one)))
  try keeper.change(to: row(two), from: try ticket(), sharing: true)
  try keeper.change(to: one)
  try require("ended by another switch", !keeper.wantsShare(keeper.model(for: one)))

  // Erase everything. The first profile's ID is used again, by another identity.
  try await erase()
  try await erase()
  try require("fresh first profile", keeper.profile == one)
  try await keeper.model(for: one).create("Alex", origin, "")
  try require("no inherited look", keeper.look == ProfileLook())
  try require("another identity", try row(one).identity != old.identity)
  guard let three = keeper.blank else { throw Failed(step: "room") }
  try keeper.change(to: three)
  try await keeper.model(for: three).create("Third", origin, "")
  try refused("late edit") { try keeper.decorate(old, ProfileLook("LABEL_A")) }
  try refused("late switch") { try keeper.change(to: old, from: try ticket()) }
  try refused("late QR") { try keeper.change(to: old, from: try ticket(), sharing: true) }
  let item = Invitation(code: "ABCDEFGHJKLMNPQRSTUV", origin: "")
  try keeper.model(for: three).hold(item)
  try refused("late move") { try keeper.change(to: old, carrying: item, from: try ticket()) }
  try require(
    "nothing done", keeper.profile == three && keeper.model(for: one).held.isEmpty
      && keeper.model(for: three).held.count == 1)
  try require("still plain", try row(one).look == ProfileLook())

  // Whole characters, and values this release doesn't know.
  let family = "👨‍👩‍👧‍👦", flag = "🇳🇱"
  let twenty = String(repeating: "x", count: 20)
  try require("emoji label", ProfileLook(twenty + family).label == twenty)
  try require("flag label", ProfileLook(twenty + flag + "y").label == twenty + flag)
  try require("initials", ProfileLook.initials(family + " " + flag) == family + flag)
  try require("control characters", ProfileLook(" Work\u{7} ").label == "Work")
  let odd = Data(#"{"label":7,"accent":"red","symbol":"x","photo":"!"}"#.utf8)
  try require("unknown values", try JSONDecoder().decode(ProfileLook.self, from: odd) == ProfileLook())
  print("PASS Swift private looks, replaced profiles and presented codes")
}
