import Foundation

// Only synthetic identities. The Apple platform uses AppleFiles and Keychain.
struct TestStore: ProfileStorage {
  let path: URL
  init(_ url: URL) throws {
    path = url
    try FileManager.default.createDirectory(at: url, withIntermediateDirectories: true)
  }
  func read(_ id: String) throws -> Data? {
    let url = path.appendingPathComponent(id)
    return FileManager.default.fileExists(atPath: url.path) ? try Data(contentsOf: url) : nil
  }
  func write(_ data: Data, id: String) throws {
    try data.write(to: path.appendingPathComponent(id), options: .atomic)
  }
  func remove(_ id: String) throws {
    try FileManager.default.removeItem(at: path.appendingPathComponent(id))
  }
}
@MainActor func modelJourney(_ origin: String) async throws {
  let root = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
  defer { try? FileManager.default.removeItem(at: root) }
  func person(_ name: String) -> ConnectedModel {
    ConnectedModel { try TestStore(root.appendingPathComponent(name)) }
  }
  guard let report = try await RelayReport.check(origin), report.directory == "local",
    report.peers.isEmpty, !report.push.contains("apns"),
    !DeviceProfile.validOrigin("https://relay.example@different.example")
  else { throw DeviceError.invalid }
  let pat = person("Pat")
  var petra = person("Petra")
  let alex = person("Alex")
  for (p, name) in [(pat, "Pat"), (petra, "Petra"), (alex, "Alex")] {
    try await p.create(name, origin, "")
  }
  func sync() async {
    for _ in 0..<3 {
      await pat.poll()
      await petra.poll()
      await alex.poll()
    }
  }
  for p in [petra, alex] {
    try await pat.pair(nil)
    guard let id = pat.selected, let code = pat.invitation(id) else { throw DeviceError.invalid }
    try await p.pair(code)
    await sync()
    guard let reverse = p.selected, let fingerprint = p.views[reverse]?.fingerprint,
      fingerprint == pat.views[id]?.fingerprint
    else { throw DeviceError.invalid }
    try await pat.approve(id)
    try await p.approve(reverse)
    await sync()
  }
  guard let petraID = pat.contacts.first(where: { pat.views[$0]?.name == "Petra" }),
    let patID = petra.contacts.first
  else { throw DeviceError.invalid }
  func deliver(_ message: String) async throws -> ConnectedModel.Alert? {
    try await pat.send(petraID, "main", "", message)
    await pat.poll()
    return await petra.checkAlerts()
  }
  guard try await deliver("First") == (.ordinary(1)) else { throw DeviceError.invalid }
  guard let firstPost = pat.lines(petraID).last else { throw DeviceError.invalid }
  let jobs = UUID().uuidString.lowercased()
  try await pat.change(petraID, firstPost, to: jobs, title: "Jobs")
  await pat.poll()
  guard await petra.checkAlerts() == nil, petra.unread(patID).first?.topic == jobs else {
    throw DeviceError.invalid
  }
  try await pat.change(petraID, firstPost)
  guard try await deliver("Replaced") == .ordinary(1) else { throw DeviceError.invalid }
  petra.toggleMute(patID, "main")
  guard try await deliver("Quiet") == nil, petra.badge == 0 else { throw DeviceError.invalid }
  petra.temporary(patID, "main", hours: 1)
  guard case .temporary = try await deliver("Here"), petra.badge == 0 else {
    throw DeviceError.invalid
  }
  petra.stopTimers()
  guard try await deliver("End") == nil else { throw DeviceError.invalid }
  petra = person("Petra")
  guard await petra.checkAlerts() == nil, petra.muted(patID, "main") else {
    throw DeviceError.invalid
  }
  print("PASS Swift ordinary, mute, temporary, emergency cancellation and cold wake")
  try pat.createGroup("Picnic", Set(pat.contacts), secure: false)
  await sync()
  guard let group = pat.selected, petra.group(group)?.joined == false else {
    throw DeviceError.invalid
  }
  try petra.modify(group) { try $0.join() }
  try alex.modify(group) { try $0.join() }
  await sync()
  let topic = UUID().uuidString.lowercased()
  try await alex.send(group, topic, "Jobs", "Tomorrow?")
  await sync()
  guard let first = petra.unread(group).first, first.body == "Tomorrow?", first.writer == "Alex",
    petra.contacts.count == 1
  else { throw DeviceError.invalid }
  petra.read(group, topic, through: first.id)
  petra.rename(group, topic, "Local name")
  petra.archive(group, topic)
  petra = person("Petra")
  await sync()
  guard petra.archived(group, topic), petra.unread(group).isEmpty,
    petra.label(group, topic, "Jobs") == "Local name"
  else { throw DeviceError.invalid }
  try await petra.send(group, topic, "Jobs", "Yes", reply: first.id)
  await sync()
  guard alex.lines(group).last?.replyTo == first.id, petra.archived(group, topic) == false else {
    throw DeviceError.invalid
  }
  try await alex.change(group, alex.lines(group)[0])
  await sync()
  guard petra.lines(group).first?.body == "" else { throw DeviceError.invalid }
  guard let member = pat.contacts.first(where: { pat.views[$0]?.name == "Alex" }) else {
    throw DeviceError.invalid
  }
  try pat.modify(group) { $0.expel(member, display: "Pat") }
  await sync()
  guard alex.group(group)?.closed == true else { throw DeviceError.invalid }
  if MLSDelivery.available {
    try pat.createGroup("Garden", Set(pat.contacts))
    await sync()
    guard let group = pat.selected, petra.group(group)?.mls != nil else { throw DeviceError.invalid }
    try petra.modify(group) { try $0.join() }
    await sync()
    try alex.modify(group) { try $0.join() }
    await sync()
    guard petra.group(group)?.joined == true, alex.group(group)?.joined == true else {
      throw DeviceError.invalid
    }
    try await petra.send(group, topic, "Jobs", "Offline owner")
    await petra.poll()
    await alex.poll()
    guard let message = alex.lines(group).last, message.body == "Offline owner",
      message.writer == "Petra"
    else { throw DeviceError.invalid }
    let bytes = Data(repeating: 75, count: 710000)
    try await alex.attach(group, topic, "Jobs", "sample.bin", "application/octet-stream", bytes)
    await alex.poll()
    petra = person("Petra")
    await petra.poll()
    guard let file = petra.lines(group).last?.file, file.chunks?.count == 2,
      try await petra.download(file) == bytes
    else { throw DeviceError.invalid }
    try await petra.change(group, petra.lines(group)[0])
    await petra.poll()
    await alex.poll()
    guard alex.lines(group).first?.body == "" else { throw DeviceError.invalid }
    await sync()
    try pat.modify(group) { $0.expel(member, display: "Pat") }
    await sync()
    guard alex.group(group)?.closed == true else { throw DeviceError.invalid }
    try await petra.send(group, "main", "", "After removal")
    await sync()
    guard pat.lines(group).last?.body == "After removal", alex.lines(group).count == 2 else {
      throw DeviceError.invalid
    }
    print("PASS Swift MLS enrollment, offline owner, restart, chunked file, recall and removal")
  }
  try await invitationJourney(origin, root)
  try await profileJourney(origin, root)
  try await lookJourney(origin, root)
  try await peopleJourney(origin, root)
  try await cardJourney(origin, root)
  try await voiceJourney(origin, root)
  try await sendingJourney(origin, root)
  try pat.remove(member, block: true)
  guard pat.blocked.count == 1, pat.contacts.count == 1 else { throw DeviceError.invalid }
  print(
    "PASS Swift connected model, three identities, group consent, topic reply, restart, archive, recall, removal and block"
  )
}

@MainActor private func refused(_ issue: InviteIssue, _ work: () async throws -> Void) async throws {
  do { try await work() } catch let problem as InviteIssue where problem == issue { return }
  throw DeviceError.invalid
}

// Separate people in separate stores, as separate Apple profiles are.
@MainActor private func invitationJourney(_ origin: String, _ root: URL) async throws {
  func person(_ name: String) -> ConnectedModel {
    ConnectedModel { try TestStore(root.appendingPathComponent("invite-" + name)) }
  }
  var rosa = person("Rosa")
  // A link can arrive before the profile exists. It waits and changes nothing.
  let ivo = person("Ivo")
  let foreign = Invitation(code: "ABCDEFGHJKLMNPQRSTUV", origin: "https://other.example.org")
  try ivo.hold(foreign)
  try ivo.hold(foreign)
  let again = person("Ivo")
  guard again.held.map(\.item) == [foreign], again.display.isEmpty, !again.reviewing else {
    throw DeviceError.invalid
  }
  for (p, name) in [(rosa, "Rosa"), (again, "Ivo")] { try await p.create(name, origin, "") }
  guard again.reviewing, !again.usable(foreign) else { throw DeviceError.invalid }
  try await refused(.otherService) { try await again.accept(foreign) }
  guard again.held.count == 1, again.ids.isEmpty else { throw DeviceError.invalid }

  let id = try await rosa.createInvite("Climbers", uses: 2, seconds: 3600)
  guard let made = rosa.invites.first, made.id == id, made.open, made.code.count == 20 else {
    throw DeviceError.invalid
  }
  let link = Invitation.link(origin, made.code)
  try await refused(.ended) { try await rosa.pair(link) }
  for bad in ["https://other.example.org/x/" + made.code, origin + "/ui/connect/" + made.code] {
    try await refused(.invalid) { try await again.pair(bad) }
  }
  try await again.pair(link)
  try await again.pair(made.code)
  guard again.ids.count == 1, again.held.count == 1 else { throw DeviceError.invalid }
  let lin = person("Lin")
  try await lin.create("Lin", origin, "")
  try await lin.pair(link)
  let late = person("Late")
  try await late.create("Late", origin, "")
  try await refused(.ended) { try await late.pair(link) }
  // The creator restarts before collecting and still finds two separate requests.
  rosa = person("Rosa")
  try await rosa.refreshInvites()
  try await rosa.refreshInvites()
  guard rosa.ids.count == 2, rosa.ids.allSatisfy({ rosa.via($0) == "Climbers" }),
    rosa.invites.first?.state == "used", rosa.invites.first?.code == ""
  else { throw DeviceError.invalid }
  func sync() async {
    for _ in 0..<3 { for p in [rosa, again, lin] { await p.poll() } }
  }
  await sync()
  let codes = rosa.ids.compactMap { rosa.views[$0]?.fingerprint }
  guard Set(codes).count == 2, let guest = again.selected,
    codes.contains(again.views[guest]?.fingerprint ?? "")
  else { throw DeviceError.invalid }
  for key in rosa.ids { try await rosa.approve(key) }
  await sync()
  guard again.views[guest]?.ready == false else { throw DeviceError.invalid }
  try await again.approve(guest)
  await sync()
  guard again.views[guest]?.ready == true,
    let ivoID = rosa.contacts.first(where: { rosa.views[$0]?.name == "Ivo" })
  else { throw DeviceError.invalid }

  let note = "Met at the climbing wall"
  try rosa.setNote(ivoID, "  " + note + " ")
  try await rosa.send(ivoID, "main", "", "Saturday?")
  await sync()
  guard rosa.note(ivoID) == note, again.lines(guest).last?.body == "Saturday?",
    again.note(guest).isEmpty, person("Rosa").note(ivoID) == note,
    (try? rosa.setNote(ivoID, String(repeating: "x", count: 2001))) == nil
  else { throw DeviceError.invalid }
  let stored = try TestStore(root.appendingPathComponent("invite-Ivo"))
  for file in ["index", guest] {
    guard let data = try stored.read(file),
      !String(decoding: data, as: UTF8.self).contains("climbing wall")
    else { throw DeviceError.invalid }
  }
  // Removing the contact ends this invitation for the guest as well.
  try again.remove(guest)
  try await refused(.ended) { try await again.pair(link) }

  _ = try await rosa.createInvite("", uses: 5, seconds: 900)
  try await rosa.pair(nil)
  guard let quickID = rosa.selected, let quick = rosa.invitation(quickID),
    let open = rosa.invites.first(where: \.open)?.code,
    try await rosa.withdrawInvites().isEmpty
  else { throw DeviceError.invalid }
  try await refused(.ended) { try await late.pair(open) }
  guard (try? await late.pair(quick)) == nil, late.ids.isEmpty else { throw DeviceError.invalid }
  // An erased profile never writes again, not even from a request that was still running.
  let folder = root.appendingPathComponent("invite-Rosa")
  let gone = rosa
  let running = Task { await gone.poll() }
  await Task.yield()
  gone.close()
  try FileManager.default.removeItem(at: folder)
  _ = try TestStore(folder)
  await running.value
  guard (try? gone.hold(foreign)) == nil,
    try FileManager.default.contentsOfDirectory(atPath: folder.path).isEmpty
  else { throw DeviceError.invalid }
  print("PASS Swift held links, separate invited contacts, strict codes, private note and withdrawal")
}

// Creates one invitation and answers another, beside a different client.
@MainActor func contactPeer(_ origin: String) async throws {
  guard origin.hasPrefix("http://127.0.0.1:") else { throw DeviceError.invalid }
  let root = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
  defer { try? FileManager.default.removeItem(at: root) }
  let peer = ConnectedModel { try TestStore(root) }
  func signal(_ value: String) {
    print(value)
    fflush(stdout)
  }
  func until(_ done: () -> Bool) async throws {
    for _ in 0..<400 {
      if done() { return }
      await peer.poll()
      try await Task.sleep(nanoseconds: 100_000_000)
    }
    throw DeviceError.unavailable
  }
  try await peer.create("Hans", origin, "")
  _ = try await peer.createInvite("Never leaves Apple", uses: 3, seconds: 3600)
  guard let made = peer.invites.first else { throw DeviceError.invalid }
  signal(Invitation.link(origin, made.code))
  guard let link = readLine() else { throw DeviceError.invalid }
  try await peer.pair(link)
  signal("asked")
  try await until { peer.ids.count == 2 && peer.ids.allSatisfy { peer.views[$0]?.name != nil } }
  signal(peer.ids.compactMap { peer.views[$0]?.fingerprint }.sorted().joined(separator: "|"))
  guard readLine() == "accept" else { throw DeviceError.invalid }
  for id in peer.ids { try await peer.approve(id) }
  try await until { peer.contacts.count == 2 }
  for id in peer.contacts {
    try peer.setNote(id, "Never leaves Apple")
    try await peer.send(id, "main", "", "From Apple")
  }
  signal("sent")
  try await until { peer.contacts.allSatisfy { peer.lines($0).contains { !$0.outgoing } } }
  signal("complete")
}

@MainActor func pendingJourney(_ origin: String) async throws {
  let path = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
  defer { try? FileManager.default.removeItem(at: path) }
  let start = ConnectedModel { try TestStore(path) }
  try await start.create("Mina", origin, "")
  guard start.registration?.methods == ["manual"], start.display.isEmpty else {
    throw DeviceError.invalid
  }
  try await start.create("Mina", origin, "", mode: "manual")
  guard let device = start.registration?.id, device.count == 64,
    start.registration?.status == "pending"
  else { throw DeviceError.invalid }
  let restart = ConnectedModel { try TestStore(path) }
  guard restart.incomplete?.name == "Mina" else { throw DeviceError.invalid }
  try await restart.create("Mina", origin, "", mode: "resume")
  guard restart.registration?.id == device, restart.display.isEmpty else {
    throw DeviceError.invalid
  }
  print("PASS Swift registration preserves pending key")
}

// Same control pipe as the Chromium driver. All messages and files travel
// over an actual disposable relay using the connected Apple application model.
@MainActor func mlsPeer(_ origin: String, mixed: Bool) async throws {
  guard origin.hasPrefix("http://127.0.0.1:") else { throw DeviceError.invalid }
  let root = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
  defer { try? FileManager.default.removeItem(at: root) }
  let peer = ConnectedModel { try TestStore(root) }
  func signal(_ value: String) {
    print(value)
    fflush(stdout)
  }
  func until(_ done: () -> Bool) async throws {
    for _ in 0..<400 {
      if done() { return }
      await peer.poll()
      try await Task.sleep(nanoseconds: 100_000_000)
    }
    throw DeviceError.unavailable
  }
  try await peer.create("Petra", origin, "")
  try await peer.pair(nil)
  guard let id = peer.selected, let code = peer.invitation(id) else { throw DeviceError.invalid }
  signal(code)
  try await until { peer.views[id]?.name == "Pat" }
  guard let fingerprint = peer.views[id]?.fingerprint else { throw DeviceError.invalid }
  signal(fingerprint)
  guard readLine() == "accept" else { throw DeviceError.invalid }
  try await peer.approve(id)
  try await until { peer.views[id]?.ready == true }
  signal("ready")
  try await until { peer.ids.contains { peer.group($0)?.name == "Weekend" } }
  guard let group = peer.ids.first(where: { peer.group($0)?.mls?.direct == !mixed }) else {
    throw DeviceError.invalid
  }
  try peer.modify(group) { try $0.join() }
  try await until { peer.group(group)?.joined == true }
  if mixed {
    signal("joined")
    try await until { peer.lines(group).last?.body == "Park at ten?" }
    guard let first = peer.lines(group).last, first.writer == "Pat" else { throw DeviceError.invalid }
    try await peer.send(group, "main", "", "Yes, by the fountain.", reply: first.id)
    try await until { peer.lines(group).last?.body == "See you there 🍊" }
    guard peer.lines(group).last?.writer == "Jo", peer.contacts.count == 1 else {
      throw DeviceError.invalid
    }
    signal("exchanged")
    try await until { peer.lines(group).last?.body == "All set" }
    signal("complete")
    return
  }
  try await peer.send(group, "main", "", "How about Friday?")
  try await until { peer.lines(group).last?.file != nil }
  guard let descriptor = peer.lines(group).last?.file else { throw DeviceError.invalid }
  let bytes = try await peer.download(descriptor)
  guard bytes.count == 600000, bytes.enumerated().allSatisfy({ Int($0.element) == $0.offset % 223 })
  else { throw DeviceError.invalid }
  try await peer.attach(group, "main", "", "copy.bin", "application/octet-stream", bytes)
  try await until { peer.lines(group).last?.body == "Confirmed" }
  signal("complete")
}
