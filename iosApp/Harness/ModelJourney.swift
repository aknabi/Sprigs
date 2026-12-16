import Foundation

// Only synthetic identities. The Apple platform uses AppleFiles and Keychain.
private struct TestStore: ProfileStorage {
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
  var hans = person("Hans")
  let alex = person("Alex")
  for (p, name) in [(pat, "Pat"), (hans, "Hans"), (alex, "Alex")] {
    try await p.create(name, origin, "")
  }
  func sync() async {
    for _ in 0..<3 {
      await pat.poll()
      await hans.poll()
      await alex.poll()
    }
  }
  for p in [hans, alex] {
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
  guard let hansID = pat.contacts.first(where: { pat.views[$0]?.name == "Hans" }),
    let patID = hans.contacts.first
  else { throw DeviceError.invalid }
  func deliver(_ message: String) async throws -> ConnectedModel.Alert? {
    try await pat.send(hansID, "main", "", message)
    await pat.poll()
    return await hans.checkAlerts()
  }
  guard try await deliver("First") == (.ordinary(1)) else { throw DeviceError.invalid }
  guard let firstPost = pat.lines(hansID).last else { throw DeviceError.invalid }
  let jobs = UUID().uuidString.lowercased()
  try await pat.change(hansID, firstPost, to: jobs, title: "Jobs")
  await pat.poll()
  guard await hans.checkAlerts() == nil, hans.unread(patID).first?.topic == jobs else {
    throw DeviceError.invalid
  }
  try await pat.change(hansID, firstPost)
  guard try await deliver("Replaced") == .ordinary(1) else { throw DeviceError.invalid }
  hans.toggleMute(patID, "main")
  guard try await deliver("Quiet") == nil, hans.badge == 0 else { throw DeviceError.invalid }
  hans.temporary(patID, "main", hours: 1)
  guard case .temporary = try await deliver("Here"), hans.badge == 0 else {
    throw DeviceError.invalid
  }
  hans.stopTimers()
  guard try await deliver("End") == nil else { throw DeviceError.invalid }
  hans = person("Hans")
  guard await hans.checkAlerts() == nil, hans.muted(patID, "main") else {
    throw DeviceError.invalid
  }
  print("PASS Swift ordinary, mute, temporary, emergency cancellation and cold wake")
  try pat.createGroup("Picnic", Set(pat.contacts))
  await sync()
  guard let group = pat.selected, hans.group(group)?.joined == false else {
    throw DeviceError.invalid
  }
  try hans.modify(group) { try $0.join() }
  try alex.modify(group) { try $0.join() }
  await sync()
  let topic = UUID().uuidString.lowercased()
  try await alex.send(group, topic, "Jobs", "Tomorrow?")
  await sync()
  guard let first = hans.unread(group).first, first.body == "Tomorrow?", first.writer == "Alex",
    hans.contacts.count == 1
  else { throw DeviceError.invalid }
  hans.read(group, topic, through: first.id)
  hans.rename(group, topic, "Local name")
  hans.archive(group, topic)
  hans = person("Hans")
  await sync()
  guard hans.archived(group, topic), hans.unread(group).isEmpty,
    hans.label(group, topic, "Jobs") == "Local name"
  else { throw DeviceError.invalid }
  try await hans.send(group, topic, "Jobs", "Yes", reply: first.id)
  await sync()
  guard alex.lines(group).last?.replyTo == first.id, hans.archived(group, topic) == false else {
    throw DeviceError.invalid
  }
  try await alex.change(group, alex.lines(group)[0])
  await sync()
  guard hans.lines(group).first?.body == "" else { throw DeviceError.invalid }
  guard let member = pat.contacts.first(where: { pat.views[$0]?.name == "Alex" }) else {
    throw DeviceError.invalid
  }
  try pat.modify(group) { $0.expel(member, display: "Pat") }
  await sync()
  guard alex.group(group)?.closed == true else { throw DeviceError.invalid }
  try pat.remove(member, block: true)
  guard pat.blocked.count == 1, pat.contacts.count == 1 else { throw DeviceError.invalid }
  print(
    "PASS Swift connected model, three identities, group consent, topic reply, restart, archive, recall, removal and block"
  )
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
