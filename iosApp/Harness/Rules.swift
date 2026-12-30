import Foundation

func checkRules(_ path: String) throws {
  try checkGroups()
  try checkAlertWindows()
  try checkInvitations()
  try checkLinks(URL(fileURLWithPath: path).deletingLastPathComponent())
  try checkQuiet(URL(fileURLWithPath: path).deletingLastPathComponent())
  try checkVoice(URL(fileURLWithPath: path).deletingLastPathComponent())
  try checkInitials(URL(fileURLWithPath: path).deletingLastPathComponent())
  try checkCards(URL(fileURLWithPath: path).deletingLastPathComponent())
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
  var reorder = PeerView()
  let post = ChatEvent(body: "late")
  var edit = post
  edit.type = "recall"
  for e in [edit,post] {
    reorder.record(PeerText(outgoing: false, topic: "", body: try e.encoded()))
  }
  let saved = try JSONDecoder().decode(PeerView.self, from: JSONEncoder().encode(reorder))
  guard saved.direct.count == 1, saved.direct[0].body.isEmpty else { throw DeviceError.invalid }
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

func checkGroups() throws {
  var group = AppleGroup(
    id: UUID().uuidString.lowercased(), name: "Book club", owner: nil, me: "owner", joined: true)
  let alex = UUID().uuidString
  let petra = UUID().uuidString
  try group.invite(alex, name: "Alex")
  try group.invite(petra, name: "Petra")
  func receive(_ event: ChatEvent, _ sender: String) {
    group.receive(event, from: sender, name: sender == alex ? "Alex" : "Petra", display: "Pat")
  }
  var event = ChatEvent(group: group.id, body: "test", author: petra)
  receive(event, alex)
  guard group.lines.isEmpty else { throw DeviceError.invalid }
  for id in [alex, petra] { receive(ChatEvent(type: "join", group: group.id), id) }
  receive(event, alex)
  guard group.lines.first?.author == alex, group.outbox.last?.to == petra else {
    throw DeviceError.invalid
  }
  event.type = "recall"
  receive(event, petra)
  guard group.lines.first?.body == "test" else { throw DeviceError.invalid }
  receive(event, alex)
  guard group.lines.first?.body == "" else { throw DeviceError.invalid }
  group.expel(alex, display: "Pat")
  try group.invite(alex, name: "Alex")
  receive(ChatEvent(type: "join", group: group.id), alex)
  guard group.members.last?.active == false else { throw DeviceError.invalid }
  receive(ChatEvent(type: "join", group: group.id, generation: 1), alex)
  guard group.members.last?.active == true else { throw DeviceError.invalid }
}

/// The same examples as in the browser and Kotlin tests.
private func checkLinks(_ folder: URL) throws {
  struct Link: Decodable { let text, code, origin: String }
  let links = try JSONDecoder().decode(
    [Link].self, from: Data(contentsOf: folder.appendingPathComponent("invitation-links.json")))
  for link in links {
    let found = try? Invitation.parse(link.text)
    guard found?.code ?? "" == link.code,
      (found?.origin ?? "").replacingOccurrences(of: ":443", with: "") == link.origin
    else { throw DeviceError.invalid }
  }
}
private func checkInvitations() throws {
  let quick = "ABCD2345EFGH"
  let long = "ABCDEFGHJKLMNPQRSTUV"
  func refused(_ text: String, _ issue: InviteIssue = .invalid) throws {
    do { _ = try Invitation.parse(text) } catch let problem as InviteIssue where problem == issue {
      return
    }
    throw DeviceError.invalid
  }
  for code in [quick, long] {
    let link = try Invitation.parse(Invitation.link("https://chat.example.org", code))
    guard link.code == code, link.origin == "https://chat.example.org",
      try Invitation.parse(Invitation.grouped(code).lowercased())
        == Invitation(code: code, origin: "")
    else { throw DeviceError.invalid }
    for text in [
      "https://chat.example.org/ui/connect/\(code)", "https://chat.example.org/ui/connect?a=1#\(code)",
      "https://chat.example.org/ui/#\(code)", "https://evil.example/\(code)",
      "https://user@chat.example.org/ui/connect#\(code)", "http://chat.example.org/ui/connect#\(code)",
      "https://chat.example.org/ui/connect#\(code)/extra", "sprigs://other/\(code)", "/\(code)",
      "sprigs://connect/extra/\(code)", "javascript:\(code)",
    ] { try refused(text) }
    try refused("sprigs://relay/" + code, .service)
  }
  try refused("")
  try refused("sprigs://connect/" + long)
  try refused(String(repeating: "x", count: 401))
  guard try Invitation.parse("sprigs://connect/" + quick).code == quick,
    try Invitation.parse("https://Chat.Example.org:8443/ui/connect#" + long).origin
      == "https://chat.example.org:8443",
    Invitation.sameService("https://chat.example.org", "https://CHAT.example.org:443"),
    !Invitation.sameService("https://chat.example.org", "https://chat.example.org:8443")
  else { throw DeviceError.invalid }
}

#if !canImport(Combine)
  // The host executable runs the model without a UI or an observation runtime.
  protocol ObservableObject: AnyObject {}
  @propertyWrapper struct Published<Value> { var wrappedValue: Value }
#endif

private func checkAlertWindows() throws {
  let wall = Date(timeIntervalSince1970: 10000)
  let clock = ContinuousClock.now
  var timers = AlertWindows()
  timers.change("pat", "jobs", hours: 1, now: wall, elapsed: clock)
  func active(_ offset: Double, _ elapsed: Int) -> Bool {
    timers.until(
      "pat", "jobs", now: wall.addingTimeInterval(offset),
      elapsed: clock.advanced(by: .seconds(elapsed))) != nil
  }
  guard active(3599, 3599), !active(3600, 0), !active(0, 3600), !active(-1, 10),
    timers.until("alex", "jobs", now: wall, elapsed: clock) == nil
  else { throw DeviceError.invalid }
  let generation = timers.cancellation
  timers.stop()
  guard timers.cancellation != generation, !active(1, 1) else { throw DeviceError.invalid }
}

/// The same bars as in the browser and Kotlin tests.
private func checkVoice(_ folder: URL) throws {
  struct File: Decodable {
    struct Case: Decodable {
      let note, wave: String
      let bars: Int
      let samples: [Float]
    }
    let cases: [Case]
  }
  struct Failed: Error { let why: String }
  let data = try Data(contentsOf: folder.appendingPathComponent("voice-peaks.json"))
  for c in try JSONDecoder().decode(File.self, from: data).cases {
    let wave = VoiceNote.wave(c.bars, c.samples.count) { c.samples[$0] }
    if wave != c.wave { throw Failed(why: c.note + " " + wave) }
  }
}

/// Every client accepts and refuses the same cards.
private func checkCards(_ folder: URL) throws {
  struct File: Decodable {
    struct Case: Decodable {
      let note, body: String
      let ok: Bool
    }
    let cases: [Case]
  }
  struct Failed: Error { let why: String }
  let data = try Data(contentsOf: folder.appendingPathComponent("cards.json"))
  for c in try JSONDecoder().decode(File.self, from: data).cases {
    if (SharedCard.read(c.body) != nil) != c.ok { throw Failed(why: c.note) }
  }
  let all = try JSONSerialization.jsonObject(with: data) as? [String: Any]
  for row in all?["same"] as? [[Any]] ?? [] {
    guard let a = row[0] as? String, let b = row[1] as? String, let alike = row[2] as? Bool,
      SharedCard.same(a, b) == alike
    else { throw Failed(why: "\(row)") }
  }
}

/// The same cases as in the browser and Kotlin tests.
private func checkQuiet(_ folder: URL) throws {
  struct File: Decodable {
    struct Case: Decodable {
      let why: String
      let plans: [QuietPlan]
      let minute, left: Int
    }
    struct Moment: Decodable {
      let why, zone, at: String
      let until, endedUntil: String?
      let plans: [QuietPlan]
    }
    let cases: [Case]
    let moments: [Moment]
  }
  struct Failed: Error { let why: String }
  func require(_ why: String, _ good: Bool) throws { if !good { throw Failed(why: why) } }
  let file = try JSONDecoder().decode(
    File.self, from: Data(contentsOf: folder.appendingPathComponent("quiet-hours.json")))
  for c in file.cases {
    try require(c.why, c.plans.allSatisfy(\.valid) && Quiet.left(c.plans, at: c.minute) == c.left)
  }
  let iso = ISO8601DateFormatter()
  for c in file.moments {
    var local = Calendar(identifier: .gregorian)
    guard let zone = TimeZone(identifier: c.zone), let now = iso.date(from: c.at) else {
      throw Failed(why: c.why)
    }
    local.timeZone = zone
    let quiet = try Quiet().with(c.plans)
    let until = c.until == "never" ? .distantFuture : c.until.flatMap(iso.date(from:))
    try require(c.why, quiet.until(now, local) == until)
    guard let over = c.endedUntil.flatMap(iso.date(from:)) else { continue }
    let ended = quiet.end(now, local)
    try require(c.why + ", ended", ended.skip?.until == over)
    for t in stride(from: now, to: over, by: 60) {
      try require(c.why + ", ended", ended.until(t, local) == nil)
    }
  }
  var madrid = Calendar(identifier: .gregorian)
  guard let zone = TimeZone(identifier: "Europe/Madrid") else { throw Failed(why: "zone") }
  madrid.timeZone = zone
  func at(_ y: Int, _ m: Int, _ d: Int, _ h: Int, _ min: Int = 0) -> Date {
    madrid.date(from: DateComponents(year: y, month: m, day: d, hour: h, minute: min))!
  }
  let now = at(2026, 12, 24, 23, 15)
  let nights = try Quiet().with([QuietPlan(days: Array(0...6))])
  try require("not quiet", Quiet().until(now, madrid) == nil)
  try require("night", nights.until(now.addingTimeInterval(30), madrid) == at(2026, 12, 25, 7))
  try require("clock forward", nights.until(at(2026, 3, 28, 23), madrid) == at(2026, 3, 29, 7))
  try require("clock back", nights.until(at(2026, 10, 24, 23), madrid) == at(2026, 10, 25, 7))
  try require("an hour", Quiet().start(hours: 1, now: now).until(now, madrid) == now.addingTimeInterval(3600))
  try require(
    "joined", nights.start(hours: 4, now: at(2026, 12, 24, 19)).until(at(2026, 12, 24, 20), madrid)
      == at(2026, 12, 25, 7))
  try require(
    "no end", Quiet().start(hours: nil, now: now).until(now.addingTimeInterval(1), madrid)
      == .distantFuture)
  try require(
    "clock set back", Quiet().start(hours: 4, now: now).until(now.addingTimeInterval(-1), madrid) == nil)
  let skipped = nights.end(now, madrid)
  try require("ended early", skipped.until(now.addingTimeInterval(60), madrid) == nil)
  try require("next night", skipped.until(at(2026, 12, 25, 22), madrid) == at(2026, 12, 26, 7))
  try require("bad plan", (try? Quiet().with([QuietPlan(days: [7])])) == nil)
}

/// The same examples as in the browser and Kotlin tests.
private func checkInitials(_ folder: URL) throws {
  struct Example: Decodable { let name, initials: String }
  let all = try JSONDecoder().decode(
    [Example].self, from: Data(contentsOf: folder.appendingPathComponent("initials.json")))
  for item in all where ProfileLook.initials(item.name) != item.initials {
    print("initials", item.name, ProfileLook.initials(item.name))
    throw DeviceError.invalid
  }
}
