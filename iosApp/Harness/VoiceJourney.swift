import Foundation

/// Voice messages: kept parts, words, cleanup and what a recall takes away.
@MainActor func voiceJourney(_ origin: String, _ root: URL) async throws {
  struct Failed: Error { let step: String }
  func require(_ step: String, _ good: Bool) throws { if !good { throw Failed(step: step) } }
  func store(_ name: String) throws -> TestStore {
    try TestStore(root.appendingPathComponent("voice-" + name))
  }
  func person(_ name: String) async throws -> ConnectedModel {
    let model = ConnectedModel { try store(name) }
    if model.display.isEmpty { try await model.create(name, origin, "") }
    return model
  }
  func sync(_ people: ConnectedModel...) async {
    for _ in 0..<3 { for p in people { await p.poll() } }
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
  let folder = root.appendingPathComponent("voice-Ben")
  func parts() throws -> Int {
    try FileManager.default.contentsOfDirectory(atPath: folder.path).filter { $0.hasPrefix("part-") }
      .count
  }
  func holds(_ text: String) throws -> Bool {
    try FileManager.default.contentsOfDirectory(atPath: folder.path).contains {
      try Data(contentsOf: folder.appendingPathComponent($0)).range(of: Data(text.utf8)) != nil
    }
  }
  let ann = try await person("Ann")
  var ben = try await person("Ben")
  let cy = try await person("Cy")
  let (toBen, chat) = try await pair(ann, ben)
  let (toCy, _) = try await pair(ann, cy)
  try ann.createGroup("All", [toBen, toCy], secure: false)
  guard let group = ann.selected else { throw Failed(step: "group") }
  await sync(ann, ben, cy)
  for p in [ben, cy] { try p.modify(group) { try $0.join() } }
  await sync(ben, cy, ann, ben, cy)
  let audio = Data((0..<5000).map { UInt8(truncatingIfNeeded: $0) })
  func send(_ to: String, _ here: String, _ name: String = "Voice.m4a", _ type: String = "audio/mp4")
    async throws -> Line
  {
    try await ann.attach(to, "main", "", name, type, audio)
    await sync(ann, ben, cy)
    guard let line = ben.lines(here).last else { throw Failed(step: "send") }
    return line
  }
  func read() { for id in [chat, group] { if let l = ben.lines(id).last { ben.read(id, "main", through: l.id) } } }

  let first = try await send(toBen, chat)
  try require("voice", first.isVoice && ben.voice(chat, first.id) != nil && ben.voiceDays == 0)
  try require(
    "noted",
    try ben.noteVoice(chat, first) {
      $0.wave = String(repeating: "f", count: VoiceNote.bars)
      $0.seconds = 2.5
      $0.words = "Meet at the boathouse"
    })
  try require("kept", try await ben.keepVoice(chat, first, true) && parts() == 1)
  try require("sizes", ben.storage().kept == 1 && ben.storage().keptBytes == 5028 && ben.storage().written == 1)
  ben = try await person("Ben")
  await ben.poll()
  try require("restart", ben.voice(chat, first.id)?.seconds == 2.5)
  try require(
    "found", ben.find(chat, "BOATHOUSE", main: "Main") == .voice
      && ben.spoken(chat, "boathouse")?.id == first.id && ben.spoken(chat, "") == nil)
  guard let file = first.file else { throw Failed(step: "file") }
  try require("plays", try await ben.download(file) == audio)
  // The parts as they are stored don't open without the message.
  let stored = try store("Ben").read("part-" + file.hash)
  try require("still sealed", stored?.count == 5028 && stored?.range(of: audio.prefix(200)) == nil)
  try await ben.send(chat, "main", "", "Not a word about it")
  await sync(ben, ann)
  let theirs = root.appendingPathComponent("voice-Ann")
  for name in try FileManager.default.contentsOfDirectory(atPath: theirs.path) {
    let data = try Data(contentsOf: theirs.appendingPathComponent(name))
    try require("told", data.range(of: Data("boathouse".utf8)) == nil)
  }

  // A recall takes the words and the parts.
  guard let mine = ann.lines(toBen).first(where: { $0.id == first.id }) else { throw Failed(step: "own") }
  try await ann.change(toBen, mine)
  await sync(ann, ben)
  try require("recalled", ben.voice(chat, first.id) == nil && (try parts()) == 0 && !(try holds("boathouse")))
  try require("too late", try !ben.noteVoice(chat, first) { $0.words = "Too late" })
  let gone = try await ben.keepVoice(chat, first, true)
  try require("too late to keep", !gone && (try parts()) == 0)
  let photo = try await send(toBen, chat, "a.jpg", "image/jpeg")
  try require("no photo", try await !ben.keepVoice(chat, photo, true))

  // Cleanup. Off at first, and it spares what is kept or unread.
  let old = try await send(toBen, chat)
  let kept = try await send(toBen, chat)
  let shared = try await send(group, group)
  read()
  try require("kept again", try await ben.keepVoice(chat, kept, true))
  let start = Date()
  ben.clock = { start.addingTimeInterval(31 * 86400) }
  let fresh = try await send(toBen, chat)
  let keys = [old, shared, kept].compactMap(\.file?.key)
  try require("due", Set(ben.dueVoices(30).map(\.line.id)) == [old.id, shared.id] && ben.dueVoices(1).isEmpty)
  await ben.poll()
  try require("off", ben.lines(chat).contains { $0.id == old.id && $0.isVoice })
  try require("no such time", (try? await ben.setVoiceDays(1)) == nil)
  try await ben.setVoiceDays(30)
  try require(
    "cleaned", ben.voice(chat, old.id)?.cleaned == true && ben.voice(group, shared.id)?.cleaned == true
      && ben.lines(chat).first { $0.id == old.id }?.file == nil
      && ben.lines(group).first { $0.id == shared.id }?.file == nil)
  try require("keys", try !holds(keys[0]) && !holds(keys[1]) && holds(keys[2]))
  try require("spared", ben.voice(chat, kept.id)?.keep == true && ben.lines(chat).contains { $0.id == fresh.id && $0.isVoice })
  read()
  ben.clock = { start.addingTimeInterval(80 * 86400) }
  for skew in [nil, 86400, -86400] as [TimeInterval?] { try await ben.cleanVoices(skew) }
  try require("doubtful clock", ben.lines(chat).contains { $0.id == fresh.id && $0.isVoice })
  await sync(ben)
  try require("in time", ben.voice(chat, fresh.id)?.cleaned == true)
  ben = try await person("Ben")
  await ben.poll()
  try require(
    "after a restart", ben.voiceDays == 30 && ben.voice(chat, old.id)?.cleaned == true
      && ben.lines(chat).first { $0.id == old.id }?.file == nil)
  let all = ben.lines(chat)
  try require("clear", try await ben.clear(chat, last: all.last?.id, count: all.count) && parts() == 0)
  print("PASS Swift voice messages: kept parts, words, search, recall and cleanup")
}
