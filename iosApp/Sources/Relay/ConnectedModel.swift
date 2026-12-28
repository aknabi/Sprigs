import Foundation

#if canImport(Combine)
  import Combine
#endif
protocol ProfileStorage: Sendable {
  func remove(_ id: String) throws
  func read(_ id: String) throws -> Data?
  func write(_ data: Data, id: String) throws
}

/// Ends every write of a profile that is being erased. A request still in flight could
/// otherwise save records into the folder of a new profile that reuses the same name.
private final class ProfileGate: ProfileStorage, @unchecked Sendable {
  private let store: any ProfileStorage
  private let lock = NSLock()
  private var closed = false
  init(_ store: any ProfileStorage) { self.store = store }
  func close() { lock.withLock { closed = true } }
  func read(_ id: String) throws -> Data? { try whileOpen { try store.read(id) } }
  func write(_ data: Data, id: String) throws { try whileOpen { try store.write(data, id: id) } }
  func remove(_ id: String) throws { try whileOpen { try store.remove(id) } }
  private func whileOpen<T>(_ work: () throws -> T) throws -> T {
    try lock.withLock {
      guard !closed else { throw DeviceError.unavailable }
      return try work()
    }
  }
}

private struct ChatSettings: Codable {
  var muted: Set<String>?
  var seen = Set<String>()
  var removed = Set<String>()
  var aliases = [String: String]()
  var archived = [String: String]()
  /// This profile's own words about a contact. Read only by the details screen.
  var note: String?
  /// This reader's own name for a contact. Groups and cards use the one the person chose.
  var nick: String?
  var voices: [String: VoiceNote]?

  func isUnread(_ line: Line) -> Bool {
    !line.outgoing && !line.body.isEmpty && !removed.contains(line.id) && !seen.contains(line.id)
  }
}

private struct AccountIndex: Codable {
  var profile: DeviceProfile?
  var contacts = [Entry]()
  var book: GroupBook?
  var blocked: [String: String]?
  var settings: [String: ChatSettings]?
  var invites: [ContactInvite]?
  var closedRoutes: [String]?
  var quiet: Quiet?
  var deliveryPaused: Bool?
  var shared: SharedIdentity?
  var voiceDays: Int?
  struct Entry: Codable, Identifiable {
    var id = UUID().uuidString
    let route: String
    var invitation: String?
    // Optional for profiles written by earlier releases. Saved only in the sealed index.
    var drafts: [String: String]?
    var draftOrder: [String]?
    /// The ID that the message in a draft will have, stored before it is sent.
    var attempts: [String: String]?
    var via: String?
    var reusable: Bool?
    /// When a one-time code was made. Missing in entries of earlier releases.
    var created: Date?
    /// Missing in entries of earlier releases, like the two after it.
    var source: String?
    var inviteId: String?
    var approvedAt: Date?
    // Only on a fresh invitation created from a verified contact. Never infer this from a name.
    var expectedIdentity: String?
    var slot: String { route.components(separatedBy: ".").dropFirst().first ?? "" }
  }
}

@MainActor final class ConnectedModel: ObservableObject {
  private var files: ProfileGate?
  @Published private var index = AccountIndex()
  private var access: DeviceAccess?
  private let photos: NSCache<NSString, NSData> = {
    let cache = NSCache<NSString, NSData>()
    cache.totalCostLimit = 16 * 1024 * 1024
    cache.countLimit = 64
    return cache
  }()
  private var transfers = [String: Task<Data, Error>]()
  private var peers = [String: RelayPeer]()
  @Published private(set) var views = [String: PeerView]()
  @Published private(set) var ids = [String]()
  @Published var display = ""
  @Published var selected: String?
  @Published var failed = false
  @Published var unavailable = false
  @Published var busy = false
  private var polling = false
  @Published private var timers = AlertWindows()
  var cancellation: UInt64 { timers.cancellation }

  func pushRegistered() async -> Bool {
    guard let access else { return false }
    return (try? await access.pushRegistered()) == true
  }
  func registerPush(_ token: String?) async throws {
    guard let access else { throw DeviceError.unavailable }
    try await access.setPush(token)
  }
  func muted(_ id: String, _ topic: String) -> Bool {
    preferences(id).muted?.contains(topic) == true
  }
  func toggleMute(_ id: String, _ topic: String) {
    temporary(id, topic, hours: 0)
    update(id) { settings in
      var topics = settings.muted ?? []
      if !topics.insert(topic).inserted { topics.remove(topic) }
      settings.muted = topics
    }
  }
  func until(_ id: String, _ topic: String) -> Date? {
    timers.until(id, topic)
  }
  func temporary(_ id: String, _ topic: String, hours: Int) {
    guard hours == 0 || muted(id, topic) else { return }
    timers.change(id, topic, hours: hours)
  }
  func stopTimers() { timers.stop() }

  var badge: Int {
    ids.filter { views[$0]?.ready == true }.reduce(0) { count, id in
      let settings = preferences(id)
      return count
        + (views[id]?.direct ?? []).lazy.filter {
          settings.isUnread($0) && settings.muted?.contains($0.topic) != true
        }.count
    }
  }
  enum Alert: Equatable {
    case ordinary(Int)
    case temporary(Date, UInt64)
    /// Something arrived in quiet time. Tell once when it ends, if it does. The count shows now.
    case later(Date, Int)
  }
  var quiet: Quiet { index.quiet ?? Quiet() }
  func setQuiet(_ next: Quiet) throws {
    let old = index.quiet
    index.quiet = next
    do { try persist() } catch {
      index.quiet = old
      throw error
    }
  }
  /// Load persisted peer state without contacting a relay or marking anything read.
  func loadOverviewLocally() async {
    for (id, peer) in peers where views[id] == nil {
      guard !Task.isCancelled else { return }
      let view = await peer.view()
      if peers[id] === peer, views[id] == nil { views[id] = view }
    }
  }
  func checkAlerts() async -> Alert? {
    guard !busy, !polling, !unavailable, !deliveryPaused else { return nil }
    // Reload persisted rows before the first poll so a cold wake cannot alert on history.
    await loadOverviewLocally()
    // IDs are scoped to a chat and survive moves between topics.
    let old = views.mapValues { Set($0.direct.lazy.map(\.id)) }
    let generation = cancellation
    await poll(background: true)
    guard !Task.isCancelled else { return nil }
    var expiry: Date?
    // Quiet time wins over every chat, topic and temporary alert.
    let hush = quiet.until(clock())
    for id in ids where views[id]?.ready == true {
      for line in unread(id) where old[id]?.contains(line.id) != true {
        if !muted(id, line.topic) { return hush.map { .later($0, badge) } ?? .ordinary(badge) }
        if generation == cancellation, let end = until(id, line.topic) {
          expiry = min(expiry ?? end, end)
        }
      }
    }
    return hush == nil ? expiry.map { .temporary($0, generation) } : nil
  }

  // MARK: The name and photo this profile shares

  private var shared: SharedIdentity { index.shared ?? SharedIdentity() }
  /// What the editor shows and what would be sent now.
  var card: SharedCard { SharedCard(name: display, photo: shared.photo) }
  var history: [NameChange] { shared.history }
  func told(_ id: String) -> ToldCard? { shared.told[id] }
  func cardWaits(_ id: String) -> Bool {
    shared.waiting[id] != nil
      || (views[id]?.sending != nil && views[id]?.sending == shared.told[id]?.event)
  }
  func sameName(_ id: String, _ name: String) -> String? {
    contacts.first { other in
      other != id
        && [nick(other), views[other]?.name ?? ""].contains {
          !$0.isEmpty && SharedCard.same($0, name)
        }
    }
  }
  /// Every message, roster and group card names its sender. It names them the way that chat knows
  /// them, so a new name reaches nobody it wasn't sent to.
  func nameFor(_ id: String) -> String {
    if let group = group(id) { return group.shownAs ?? group.owner.map(nameFor) ?? display }
    return shared.told[id]?.name ?? shared.shownAs[id] ?? display
  }
  /// In a new group: the name all of its members know, or the present one.
  func nameFor(_ people: Set<String>) -> String {
    let names = Set(people.map { nameFor($0) })
    return names.count == 1 ? names.first ?? display : display
  }
  // Stores all of it, or takes it back.
  private func revise(_ work: (inout AccountIndex) throws -> Void) throws {
    let old = index
    var next = index
    try work(&next)
    index = next
    do { try persist() } catch {
      index = old
      throw error
    }
  }
  /// Local only. Contacts keep what they know until `share`. False means that another choice was
  /// saved since `was`, and that one stands.
  func setIdentity(_ name: String, _ photo: Data?, was: SharedCard) throws -> Bool {
    let name = name.trimmingCharacters(in: .whitespacesAndNewlines)
    guard let profile = index.profile, let access, SharedCard.validName(name),
      photo.map(SharedCard.validPhoto) != false
    else { throw DeviceError.invalid }
    guard card.matches(was) else { return false }
    let next = try profile.named(name)
    let now = clock()
    try revise { index in
      var shared = index.shared ?? SharedIdentity()
      if name != profile.name {
        for entry in index.contacts where views[entry.id]?.fingerprint != nil {
          if shared.shownAs[entry.id] == nil { shared.shownAs[entry.id] = nameFor(entry.id) }
        }
        for id in (index.book?.groups ?? [:]).keys { index.book?.groups[id]?.shownAs = nameFor(id) }
        shared.log(NameChange(at: now, kind: .name, from: profile.name, to: name))
      }
      if photo != shared.photo { shared.log(NameChange(at: now, kind: .photo, photo: photo != nil)) }
      shared.photo = photo
      index.shared = shared
      index.profile = next
    }
    access.use(next)
    display = name
    return true
  }
  /// Exactly these contacts get exactly the `shown` name and photo. False means that one of them
  /// changed since, and nobody gets anything.
  func share(_ people: Set<String>, _ shown: SharedCard) throws -> Bool {
    guard !people.isEmpty, people.isSubset(of: contacts), card.matches(shown) else { return false }
    guard SharedCard.validName(shown.name) else { throw DeviceError.invalid }
    let now = clock()
    try revise { index in
      var shared = index.shared ?? SharedIdentity()
      for id in people {
        // One that hasn't left yet is replaced, so only the newest choice goes out.
        let card = SharedCard(id: UUID().uuidString.lowercased(), name: shown.name, photo: shown.photo)
        shared.waiting[id] = card
        shared.told[id] = ToldCard(
          event: card.id, name: card.name, photo: card.photo != nil, at: now)
      }
      shared.log(
        NameChange(
          at: now, kind: .sent, to: shown.name, photo: shown.photo != nil, count: people.count))
      index.shared = shared
    }
    return true
  }
  private func drainCards() async {
    for (id, card) in shared.waiting {
      guard !busy, !Task.isCancelled else { return }
      guard let peer = peers[id], views[id]?.ready == true else { continue }
      do {
        try await peer.share(card)
        views[id] = await peer.view()
        // A newer choice may have taken its place meanwhile.
        if index.shared?.waiting[id]?.id == card.id {
          try revise { $0.shared?.waiting[id] = nil }
        }
      } catch { failed = true }
    }
  }
  /// False if this very card no longer waits here. A newer one must be looked at first.
  func answer(_ id: String, _ shown: SharedCard, use: Bool) async throws -> Bool {
    guard let peer = peers[id], contacts.contains(id) else { return false }
    guard let old = try await peer.answer(shown.id, use: use) else {
      views[id] = await peer.view()
      return false
    }
    let now = await peer.view()
    guard peers[id] === peer else { return false }
    views[id] = now
    // The history only helps to remember. The choice stands even if it can't be written.
    let time = clock()
    try? revise { index in
      var shared = index.shared ?? SharedIdentity()
      if now.name != old.name {
        shared.log(
          NameChange(
            at: time, kind: .contact, who: id, from: old.name ?? "", to: now.name ?? ""))
      }
      if now.photo != old.photo {
        shared.log(NameChange(at: time, kind: .contactPhoto, who: id, photo: now.photo != nil))
      }
      index.shared = shared
    }
    return true
  }
  func clearHistory() throws { try revise { $0.shared?.history = [] } }

  // MARK: Voice messages

  private func kept(_ keep: Bool = false) -> KeptParts {
    guard let files else { return .none }
    return KeptParts(
      read: { try files.read("part-" + $0) }, write: { try files.write($0, id: "part-" + $1) },
      keep: keep)
  }
  private func release(_ parts: [String]) {
    for part in parts { try? files?.remove("part-" + part) }
  }
  func voice(_ id: String, _ line: String) -> VoiceNote? { preferences(id).voices?[line] }
  private func current(_ id: String, _ line: Line) -> Line? {
    lines(id).first { $0.id == line.id && $0.isVoice }
  }
  /// The newest voice message whose words were written out here.
  func spoken(_ id: String, _ query: String) -> Line? {
    guard let voices = preferences(id).voices, !query.isEmpty else { return nil }
    return lines(id).last {
      !archived(id, $0.topic)
        && voices[$0.id]?.words?.localizedCaseInsensitiveContains(query) == true
    }
  }
  /// Changes what this device knows about one voice message, if it is still there.
  func noteVoice(_ id: String, _ line: Line, _ change: (inout VoiceNote) -> Void) throws -> Bool {
    guard current(id, line) != nil else { return false }
    var note = voice(id, line.id) ?? VoiceNote(seen: clock())
    change(&note)
    try store([id: [line.id: note]])
    return true
  }
  // Nil takes a note away.
  private func store(_ notes: [String: [String: VoiceNote?]]) throws {
    try revise { index in
      for (id, changes) in notes {
        var settings = index.settings?[id] ?? ChatSettings()
        var voices = settings.voices ?? [:]
        for (line, note) in changes { voices[line] = note }
        settings.voices = voices
        index.settings = (index.settings ?? [:]).merging([id: settings]) { $1 }
      }
    }
  }
  /// Fetches what is missing before it says that the message stays.
  func keepVoice(_ id: String, _ line: Line, _ on: Bool) async throws -> Bool {
    guard let access, let file = current(id, line)?.file, !cleaning.contains(line.id) else {
      return false
    }
    if !on {
      let parts = voice(id, line.id)?.parts ?? []
      guard try noteVoice(id, line, { $0.parts = nil }) else { return false }
      release(parts)
      return true
    }
    // Cleanup waits for it.
    keeping.insert(line.id)
    defer { keeping.remove(line.id) }
    _ = try await access.download(file, kept: kept(true))
    // It may have been recalled or removed meanwhile.
    do {
      if try noteVoice(id, line, { $0.parts = file.parts }) { return true }
    } catch {
      release(file.parts)
      throw error
    }
    release(file.parts)
    return false
  }
  private var keeping = Set<String>()
  private var cleaning = Set<String>()
  // Notes begin when a voice message is first seen, and end with it.
  private func tidyVoices() throws {
    var changes = [String: [String: VoiceNote?]]()
    var gone = [String]()
    for id in ids {
      let known = preferences(id).voices ?? [:]
      let voices = Set(lines(id).lazy.filter(\.isVoice).map(\.id))
      for line in voices where known[line] == nil { changes[id, default: [:]][line] = VoiceNote(seen: clock()) }
      for (line, note) in known where !voices.contains(line) && note.cleaned != true {
        changes[id, default: [:]].updateValue(nil, forKey: line)
        gone += note.parts ?? []
      }
    }
    guard !changes.isEmpty else { return }
    try store(changes)
    release(gone)
  }
  var voiceDays: Int { index.voiceDays ?? 0 }
  /// Voice messages that cleanup after `days` would remove now.
  func dueVoices(_ days: Int) -> [(chat: String, line: Line)] {
    guard VoiceNote.days.contains(days) else { return [] }
    let before = clock().addingTimeInterval(-Double(days) * 86400)
    return ids.flatMap { id in
      let settings = preferences(id)
      return lines(id).filter { line in
        guard line.isVoice, !settings.isUnread(line), !keeping.contains(line.id), let note = settings.voices?[line.id] else {
          return false
        }
        return !note.keep && note.seen <= before
      }.map { (id, $0) }
    }
  }
  func setVoiceDays(_ days: Int) async throws {
    guard days == 0 || VoiceNote.days.contains(days) else { throw DeviceError.invalid }
    try revise { $0.voiceDays = days == 0 ? nil : days }
    try await cleanVoices(access?.clock.skew)
  }
  /// Takes the keys of old voice messages, so nobody here can open them again. Does nothing while
  /// this device's clock is a day or more away from the service's, or if it hasn't answered yet.
  func cleanVoices(_ skew: TimeInterval?) async throws {
    guard let skew, abs(skew) < 86400 else { return }
    let due = dueVoices(voiceDays)
    guard !due.isEmpty else { return }
    // Nothing that is under way here can be kept any more.
    let ends = Set(due.map(\.line.id))
    cleaning.formUnion(ends)
    defer { cleaning.subtract(ends) }
    var changes = [String: [String: VoiceNote?]]()
    for (id, line) in due {
      changes[id, default: [:]][line.id] = VoiceNote(seen: clock(), cleaned: true)
    }
    let gone = Set(due.map(\.line.id))
    let direct = Set(due.map(\.chat)).subtracting(due.map(\.chat).filter { group($0) != nil })
    // An event of a group came through a contact, so its key is stored there too.
    for (contact, peer) in peers where direct.contains(contact) || direct.count < Set(due.map(\.chat)).count {
      try await peer.strip(gone)
      views[contact] = await peer.view()
    }
    try revise { index in
      for id in changes.keys {
        guard var group = index.book?.groups[id] else { continue }
        for i in group.lines.indices where gone.contains(group.lines[i].id) { group.lines[i].file = nil }
        index.book?.groups[id] = group
      }
    }
    try store(changes)
    rebuildGroups()
  }
  func forgetWords() throws {
    try revise { index in
      for id in (index.settings ?? [:]).keys {
        for line in (index.settings?[id]?.voices ?? [:]).keys {
          index.settings?[id]?.voices?[line]?.words = nil
        }
      }
    }
  }

  /// What this profile takes on this device. Files stay with the service.
  struct Storage: Sendable {
    var total = 0
    var chats = [(id: String, bytes: Int, messages: Int)]()
    var kept = 0
    var keptBytes = 0
    var written = 0
  }
  func storage() -> Storage {
    guard let files else { return Storage() }
    func size(_ id: String) -> Int { ((try? files.read(id)) ?? nil)?.count ?? 0 }
    var out = Storage()
    out.total = ["index", "handles", "held", "look"].reduce(0) { $0 + size($1) }
    for entry in index.contacts {
      let bytes = size(entry.id)
      out.total += bytes
      out.chats.append((entry.id, bytes, lines(entry.id).count))
    }
    for group in (index.book?.groups ?? [:]).values {
      let bytes = (try? JSONEncoder().encode(group.lines))?.count ?? 0
      out.chats.append((group.id, bytes, lines(group.id).count))
    }
    for note in (index.settings ?? [:]).values.flatMap({ ($0.voices ?? [:]).values }) {
      if note.words != nil { out.written += 1 }
      guard let parts = note.parts else { continue }
      out.kept += 1
      out.keptBytes += parts.reduce(0) { $0 + size("part-" + $1) }
    }
    out.total += out.keptBytes
    out.chats.sort { $0.bytes > $1.bytes }
    return out
  }

  /// Deletes the messages and drafts of one chat here, for good. False if something changed since
  /// its reader saw the `last` one, and then nothing is deleted.
  func clear(_ id: String, last: String?, count: Int) async throws -> Bool {
    let now = lines(id)
    guard ids.contains(id), now.last?.id == last, now.count == count else { return false }
    let key = group(id) == nil ? "" : id
    let parts = (preferences(id).voices ?? [:]).values.flatMap { $0.parts ?? [] }
    defer { release(parts) }
    for (contact, peer) in peers where key.isEmpty ? contact == id : true {
      try await peer.clear(group: key)
      views[contact] = await peer.view()
    }
    try revise { index in
      if var group = index.book?.groups[id] {
        // One that came meanwhile stays.
        let gone = Set(now.map(\.id))
        group.lines.removeAll { gone.contains($0.id) }
        index.book?.groups[id] = group
      }
      index.settings?[id]?.seen = []
      index.settings?[id]?.voices = nil
      index.settings?[id]?.removed = []
      if let i = index.contacts.firstIndex(where: { $0.id == id }) {
        index.contacts[i].drafts = nil
        index.contacts[i].draftOrder = nil
        index.contacts[i].attempts = nil
      }
    }
    rebuildGroups()
    return true
  }

  private(set) var directory: HandleDirectory?
  private(set) var serviceOrigin = ""
  @Published var firstContacts = 0
  private var nextCount = Date.distantPast
  var viewingHandles = false

  var deliveryPaused: Bool { index.deliveryPaused == true }

  /// Persist first so a failed write cannot leave the network in a different state
  /// from the restored profile. Requests already in flight may finish.
  func pauseDelivery(_ paused: Bool) throws {
    guard let access, !unavailable else { throw DeviceError.invalid }
    try revise { $0.deliveryPaused = paused }
    access.pause(paused)
    if paused {
      for transfer in transfers.values { transfer.cancel() }
    }
  }

  private func useService(_ service: DeviceAccess) throws {
    guard let files else { throw DeviceError.unavailable }
    service.pause(deliveryPaused)
    access = service
    serviceOrigin = service.profile.origin
    directory = try HandleDirectory(access: service, stored: files.read("handles")) {
      try files.write($0, id: "handles")
    }
  }

  init(store: () throws -> any ProfileStorage) {
    do {
      let store = ProfileGate(try store())
      files = store
      if let saved = try store.read("setup") {
        incomplete = try JSONDecoder().decode(DeviceProfile.self, from: saved)
      }
      if let bytes = try store.read("held") {
        held = try JSONDecoder().decode([HeldInvitation].self, from: bytes).filter(\.current)
      }
      if let bytes = try store.read("index") {
        index = try JSONDecoder().decode(AccountIndex.self, from: bytes)
        guard let profile = index.profile else { throw DeviceError.invalid }
        try useService(DeviceAccess(profile))
        display = profile.name
        for entry in index.contacts where !entry.route.isEmpty { try load(entry) }
        rebuildGroups()
      }
    } catch { unavailable = true }
  }
  private func load(_ entry: AccountIndex.Entry) throws {
    guard let files, let access else { throw DeviceError.invalid }
    let id = entry.id
    peers[id] = try RelayPeer(
      setupCode: entry.route, access: access, stored: files.read(id),
      persist: { try files.write($0, id: id) })
    ids.append(id)
  }
  private func persist() throws {
    guard let files else { throw DeviceError.unavailable }
    try files.write(JSONEncoder().encode(index), id: "index")
  }
  func draft(_ id: String, _ topic: String) -> String {
    index.contacts.first { $0.id == id }?.drafts?[topic] ?? ""
  }
  func draftTopic(_ id: String) -> String? {
    index.contacts.first { $0.id == id }?.draftOrder?.last
  }
  func edit(_ id: String, _ topic: String, _ body: String) {
    guard let i = index.contacts.firstIndex(where: { $0.id == id }) else { return }
    var entry = index.contacts[i]
    var drafts = entry.drafts ?? [:]
    var order = entry.draftOrder ?? []
    order.removeAll { $0 == topic }
    if body.isEmpty {
      drafts.removeValue(forKey: topic)
    } else {
      drafts[topic] = body
      if !body.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty { order.append(topic) }
    }
    entry.drafts = drafts
    entry.draftOrder = order
    index.contacts[i] = entry
    do { try persist() } catch { failed = true }
  }
  /// Sends what is written in one draft, once. Another try is the same message, also after a
  /// restart in the middle of the first. If it throws, nothing was sent and the draft is as it was.
  func sendDraft(
    _ id: String, _ key: String, to topic: String, _ title: String, reply: String = ""
  ) async throws {
    guard !deliveryPaused else { throw DeviceError.unavailable }
    let body = draft(id, key)
    guard index.contacts.contains(where: { $0.id == id }) else { throw DeviceError.invalid }
    if group(id) == nil { views[id] = await peers[id]?.view() }
    settle(id)
    // It was sent before. Only its draft had been left behind.
    guard draft(id, key) == body,
      !body.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
    else { return }
    let event = attempt(id, key) ?? UUID().uuidString.lowercased()
    if attempt(id, key) == nil {
      try revise { index in
        guard let i = index.contacts.firstIndex(where: { $0.id == id }) else { return }
        index.contacts[i].attempts = (index.contacts[i].attempts ?? [:]).merging([key: event]) { $1 }
      }
    }
    try await send(id, topic, title, body, reply: reply, as: event)
    settle(id)
  }
  private func attempt(_ id: String, _ key: String) -> String? {
    index.contacts.first { $0.id == id }?.attempts?[key]
  }
  // Empties drafts that were sent. Something typed since stays, as a new message.
  private func settle(_ id: String) {
    guard let i = index.contacts.firstIndex(where: { $0.id == id }),
      let attempts = index.contacts[i].attempts
    else { return }
    for (key, event) in attempts {
      guard let line = sent(id, event) else { continue }
      index.contacts[i].attempts?[key] = nil
      if index.contacts[i].drafts?[key] == line.body {
        index.contacts[i].drafts?[key] = nil
        index.contacts[i].draftOrder?.removeAll { $0 == key }
      }
    }
    // If this can't be stored now, the next start finds the same and does it again.
    if index.contacts[i].attempts != attempts { try? persist() }
  }
  private func sent(_ id: String, _ event: String) -> Line? {
    views[id]?.direct.last { $0.id == event && $0.outgoing }
  }
  /// It is stored here, and the service hasn't taken it yet.
  func waits(_ id: String, _ line: Line) -> Bool {
    guard line.outgoing else { return false }
    if let group = group(id) {
      return group.mls?.pending.contains { $0.localMessage == line.id }
        ?? group.outbox.contains { $0.event.id == line.id }
    }
    let token = Self.token(ChatEvent(id: line.id))
    return views[id]?.waiting == token || views[id]?.queuedTokens.contains(token) == true
  }
  private static func token(_ event: ChatEvent) -> String {
    [event.type, event.id, String(event.revision ?? 0)].joined(separator: "/")
  }
  func invitation(_ id: String) -> String? {
    index.contacts.first { $0.id == id && !$0.route.hasPrefix("sprf.") }?.invitation
  }
  func action(_ work: @escaping @MainActor () async throws -> Void) {
    guard !busy, !unavailable else { return }
    busy = true
    Task {
      defer { busy = false }
      issue = nil
      do {
        try await work()
        failed = false
      } catch let problem as InviteIssue {
        issue = problem
      } catch is ProfileChanged {
        // Its reader opened another profile. This one stays as it was.
      } catch { failed = true }
    }
  }
  @Published var issue: InviteIssue?
  @Published private(set) var held = [HeldInvitation]()
  @Published var reviewing = false
  var invites: [ContactInvite] {
    (index.invites ?? []).sorted { $0.created > $1.created }
  }
  private var nextInvites = Date.distantPast

  struct Glance {
    let name: String
    let origin: String
    /// Tells this profile from another one that takes its place later. Not a key.
    let identity: String
    /// Codes that could still reach it, as far as this device knows.
    let invites: Int
    let quiet: Quiet
  }
  /// A stored profile without opening its mailboxes. Nil if it isn't set up yet. Throws if it
  /// can't be read, and then nothing about it may be shown.
  static func peek(_ store: any ProfileStorage) throws -> Glance? {
    guard let bytes = try store.read("index") else { return nil }
    let index = try JSONDecoder().decode(AccountIndex.self, from: bytes)
    guard let profile = index.profile else { throw DeviceError.invalid }
    let now = Date()
    let quick = index.contacts.filter { own($0) && quickEnd($0) > now }
    let reusable = (index.invites ?? []).filter { $0.active && $0.until > now }
    return Glance(
      name: profile.name, origin: profile.origin,
      identity: MediaDescriptor.digest(profile.identity + profile.device),
      invites: quick.count + reusable.count, quiet: index.quiet ?? Quiet())
  }
  // An entry without a time was made before this launch. Its code ends at the latest now + 15 min.
  private static let launched = Date()
  private static func quickEnd(_ entry: AccountIndex.Entry) -> Date {
    (entry.created ?? launched).addingTimeInterval(900)
  }

  // A code to hand to anyone. One made as an answer to a message request is for that person.
  private static func own(_ entry: AccountIndex.Entry) -> Bool {
    entry.invitation != nil && !entry.route.hasPrefix("sprf.")
      && entry.source != ContactSource.handle.rawValue
  }
  /// Spent as soon as someone's key has arrived, before their name does.
  private func unused(_ entry: AccountIndex.Entry) -> Bool {
    Self.own(entry) && views[entry.id]?.fingerprint == nil && views[entry.id]?.ended != true
  }

  // MARK: Showing one invitation

  /// Replaces the whole inbox while someone else scans it.
  @Published private(set) var presented: PresentedCode?

  /// This device's time. Tests move it.
  var clock: () -> Date = { Date() }
  /// Every code of this profile that works right now, one-time codes first.
  var offers: [PresentedCode] {
    let now = clock()
    let quick = index.contacts.reversed().compactMap { entry -> PresentedCode? in
      guard unused(entry), let code = entry.invitation else { return nil }
      return PresentedCode(id: entry.id, code: code, uses: 1, until: Self.quickEnd(entry))
    }
    let reusable = invites.filter(\.open).map {
      PresentedCode(id: $0.id, code: $0.code, uses: $0.uses, until: $0.until)
    }
    return (quick + reusable).filter { $0.until > now }
  }
  /// Includes codes the service has not confirmed yet, because it may already have them.
  var activeInvites: Int {
    offers.count + invites.filter { $0.state == "creating" && $0.until > clock() }.count
  }
  /// Asked again with every change, so a late answer can't keep or bring back a used code.
  func offers(_ item: PresentedCode) -> Bool { offers.contains { $0.id == item.id && $0.code == item.code } }
  func present(_ id: String) { presented = offers.first { $0.id == id } }
  // Leaving the app or this profile, even for a moment, also ends what was about to be shown.
  private var turn = 0
  func endPresentation() {
    turn += 1
    presented = nil
  }
  /// The request for a new code. Tests suspend it.
  var makeCode: @MainActor (DeviceAccess, String) async throws -> String = {
    try await $0.pair($1, create: true)
  }
  /// A new one-time code. Its request stays in the inbox and isn't opened. What the reader
  /// has selected is theirs and may change at any time, so it plays no part here.
  func createOffer() async throws -> String {
    guard let access else { throw DeviceError.invalid }
    let code = DeviceAccess.code()
    return try add(await makeCode(access, code), invitation: code, source: .code).id
  }
  /// Use a separate mailbox. Never copy session state, migrate queued sends, or
  /// replace the existing history if the invitation is intercepted or abandoned.
  func reconnectOffer(_ id: String) async throws -> String {
    guard let access, !deliveryPaused, group(id) == nil,
      let old = views[id], old.approved, let key = old.identity, blocked[key] == nil
    else { throw DeviceError.invalid }
    let code = DeviceAccess.code()
    let route = try await makeCode(access, code)
    guard views[id]?.identity == key, blocked[key] == nil, !deliveryPaused,
      !index.contacts.contains(where: { $0.route == route })
    else { throw DeviceError.invalid }
    var item = AccountIndex.Entry(route: route, invitation: code)
    item.expectedIdentity = key
    item.created = Date()
    item.source = ContactSource.code.rawValue
    try revise { $0.contacts.append(item) }
    try load(item)
    return item.id
  }

  /// nil for ordinary invitations. Explicit safety-code comparison is still required.
  func reconnectMatch(_ id: String) -> Bool? {
    guard let expected = index.contacts.first(where: { $0.id == id })?.expectedIdentity
    else { return nil }
    return views[id]?.identity == expected
  }

  /// Creates a code and shows it, unless its reader left meanwhile. It then waits in the inbox.
  func presentNew(while wanted: @MainActor () -> Bool, then ready: @MainActor () -> Void) async throws {
    let asked = turn
    let id = try await createOffer()
    guard asked == turn, wanted() else { return }
    ready()
    present(id)
  }

  /// True if nothing was ever stored: no profile, no key of an unfinished registration and
  /// no waiting invitation. Unreadable records count as something.
  static func vacant(_ store: any ProfileStorage) -> Bool {
    do {
      guard try store.read("index") == nil, try store.read("setup") == nil else { return false }
      guard let bytes = try store.read("held") else { return true }
      return try !JSONDecoder().decode([HeldInvitation].self, from: bytes).contains(where: \.current)
    } catch { return false }
  }

  /// Keep opened invitations until their reader decides, newest first. This works before the
  /// profile exists. The same characters on another service are a different invitation.
  func hold(_ item: Invitation) throws {
    guard let files, !unavailable else { throw DeviceError.unavailable }
    let others = held.filter { $0.current && !same($0.item, item) }
    guard others.count < 8 else { throw InviteIssue.full }
    let next = [HeldInvitation(item: item, received: Date())] + others
    try files.write(JSONEncoder().encode(next), id: "held")
    held = next
    reviewing = !display.isEmpty
  }
  func release(_ item: Invitation) throws {
    guard let files else { throw DeviceError.unavailable }
    let next = held.filter { !same($0.item, item) }
    guard next.count != held.count else { return }
    try files.write(JSONEncoder().encode(next), id: "held")
    held = next
  }
  private func same(_ a: Invitation, _ b: Invitation) -> Bool {
    func service(_ item: Invitation) -> String {
      item.origin.isEmpty ? serviceOrigin : item.origin
    }
    return a.code == b.code
      && (service(a) == service(b) || Invitation.sameService(service(a), service(b)))
  }
  /// Every Apple profile belongs to one service. Never move an invitation to it by itself.
  func usable(_ item: Invitation) -> Bool {
    item.origin.isEmpty || Invitation.sameService(item.origin, serviceOrigin)
  }

  func accept(_ item: Invitation) async throws {
    guard let access else { throw DeviceError.invalid }
    guard usable(item) else { throw InviteIssue.otherService }
    let setup: String
    if item.reusable {
      setup = try await access.claim(item.code)
      // The service repeats a claim for this device. Never revive a removed contact.
      if index.closedRoutes?.contains(AccountIndex.Entry(route: setup).slot) == true {
        throw InviteIssue.ended
      }
    } else {
      setup = try await access.pair(item.code, create: false)
    }
    try await install(setup, invitation: nil, reusable: item.reusable, source: .joined)
    try release(item)
  }

  func createInvite(_ label: String, uses: Int, seconds: Int) async throws -> String {
    guard let access else { throw DeviceError.invalid }
    guard !deliveryPaused else { throw DeviceError.unavailable }
    guard try await RelayReport.check(serviceOrigin)?.contacts == true else {
      throw InviteIssue.unsupported
    }
    let item = try ContactInvite(label: label, uses: uses, seconds: seconds)
    // Save first. A lost response is repeated with the same ID and code.
    index.invites = (index.invites ?? []) + [item]
    try persist()
    try await register(item.id, access)
    return item.id
  }
  private func register(_ id: String, _ access: DeviceAccess) async throws {
    guard let item = index.invites?.first(where: { $0.id == id }), item.state == "creating" else {
      return
    }
    do {
      try update(await access.register(item))
    } catch let problem as InviteIssue {
      index.invites?.removeAll { $0.id == id }
      try persist()
      throw problem
    }
  }
  private func update(_ report: ContactReport) throws {
    guard let i = index.invites?.firstIndex(where: { $0.id == report.id }),
      var item = index.invites?[i]
    else { return }
    let old = item
    try item.apply(report)
    guard item != old else { return }
    index.invites?[i] = item
    try persist()
  }
  func revokeInvite(_ id: String) async throws {
    guard let access else { throw DeviceError.invalid }
    try await register(id, access)
    try update(await access.revoke(id))
  }
  func refreshInvites() async throws {
    guard let access else { return }
    try await syncInvites(access)
  }
  /// Turn each new claim into its own request. The entry with its route is saved before the
  /// claim settles, so an interruption repeats the same mailbox and never loses a guest.
  private func syncInvites(_ access: DeviceAccess) async throws {
    guard let known = index.invites, !known.isEmpty else { return }
    nextInvites = Date().addingTimeInterval(8)
    for item in known where item.state == "creating" {
      do { try await register(item.id, access) } catch is InviteIssue {}
    }
    let reports = try await access.invites()
    for item in index.invites ?? [] {
      guard let report = reports.first(where: { $0.id == item.id }) else {
        // Created after this list was read, or no longer kept by the service.
        if known.contains(where: { $0.id == item.id }) {
          index.invites?.removeAll { $0.id == item.id }
          try persist()
        }
        continue
      }
      try update(report)
      for claim in report.claims where claim.state == "waiting" {
        if Task.isCancelled { return }
        guard claim.id.utf8.count == 32,
          claim.id.utf8.allSatisfy({ (48...57).contains($0) || (97...102).contains($0) })
        else { throw InviteIssue.invalid }
        do {
          var entry = AccountIndex.Entry(route: try await access.collect(item.id, claim.id))
          entry.via = item.label
          entry.inviteId = item.id
          entry.source = ContactSource.invite.rawValue
          entry.created = Date()
          entry.reusable = true
          if !index.contacts.contains(where: { $0.route == entry.route }),
            index.closedRoutes?.contains(entry.slot) != true
          {
            index.contacts.append(entry)
            try persist()
            try load(entry)
          }
        } catch InviteIssue.ended {
          // The guest left. Settle so later guests are not held up.
        }
        try await access.settle(item.id, claim.id)
      }
    }
  }
  /// Nothing can read or save through this model afterwards.
  func close() {
    files?.close()
    for transfer in transfers.values { transfer.cancel() }
    photos.removeAllObjects()
    selected = nil
    endPresentation()
  }

  /// Withdraw every code that could still reach this profile. Returns when each one the
  /// service did not confirm will end by itself.
  func withdrawInvites() async throws -> [Date] {
    guard let access else { return [] }
    var left = [Date]()
    for item in invites where item.active {
      do {
        do { try await revokeInvite(item.id) } catch InviteIssue.ended {
          // A service without this feature also answers 404, and keeps the invitation until
          // it is updated again. Only its own list can confirm that nothing is left.
          guard try await !access.invites().contains(where: { $0.id == item.id }) else {
            throw DeviceError.unavailable
          }
        }
      } catch { left.append(item.until) }
    }
    for entry in index.contacts {
      guard let code = entry.invitation, !entry.route.hasPrefix("sprf."),
        views[entry.id]?.fingerprint == nil
      else { continue }
      do {
        try await access.withdraw(code)
        if let i = index.contacts.firstIndex(where: { $0.id == entry.id }) {
          index.contacts[i].invitation = nil
        }
      } catch { left.append(Date().addingTimeInterval(900)) }
    }
    try persist()
    return left
  }
  /// Asks the service about one code. Tests answer for it.
  var askExpired: @MainActor (DeviceAccess, String) async throws -> Bool = {
    try await $0.invitationExpired($1)
  }
  private var nextExpiry = Date.distantPast
  // This device's clock only hides a code. Someone may have used it in time while the app was
  // closed, so it goes only when the service says that nobody did.
  private func retireExpired(_ access: DeviceAccess) async {
    nextExpiry = clock().addingTimeInterval(30)
    for id in pending.expired {
      guard !busy, !Task.isCancelled, let code = index.contacts.first(where: { $0.id == id })?.invitation,
        (try? await askExpired(access, code)) == true,
        // Its request may have arrived while the service was answering.
        !busy, pending.expired.contains(id)
      else { continue }
      do { try detach(id) } catch { failed = true }
    }
  }

  // MARK: What waits, and who is who

  var pending: PendingWork {
    var work = PendingWork()
    work.review = held.map(\.item)
    work.messages = firstContacts
    work.codes = offers.filter { $0.uses == 1 && index.contacts.map(\.id).contains($0.id) }
    let live = Set(work.codes.map(\.id))
    for id in ids {
      let view = views[id]
      if view?.ready == true, view?.offered != nil, group(id) == nil { work.cards.append(id) }
      if view?.ended == true || view?.ready == true { continue }
      if let group = group(id) {
        if group.closed { continue }
        if group.mls?.checkpoint != nil { work.waiting.append(id) } else { work.groups.append(id) }
      } else if view?.name != nil {
        if view?.approved == true { work.waiting.append(id) } else { work.checks.append(id) }
      } else if let entry = index.contacts.first(where: { $0.id == id }), unused(entry) {
        if !live.contains(id) { work.expired.append(id) }
      } else {
        work.waiting.append(id)
      }
    }
    let now = clock()
    work.invites = invites.filter { $0.active && $0.until > now }
    work.ended = invites.filter { !($0.active && $0.until > now) }
    return work
  }

  @Published var guests: GuestFilter?
  func through(_ id: String, _ filter: GuestFilter) -> Bool {
    inviteID(id) == filter.id
  }
  func guestCount(_ filter: GuestFilter) -> Int {
    ids.filter { views[$0]?.ended != true && through($0, filter) }.count
  }
  func source(_ id: String) -> ContactSource? {
    guard let entry = index.contacts.first(where: { $0.id == id }) else { return nil }
    if let known = entry.source.flatMap(ContactSource.init(rawValue:)) { return known }
    if entry.via != nil { return .invite }
    return entry.reusable == true ? .joined : nil
  }
  func inviteID(_ id: String) -> String? { index.contacts.first { $0.id == id }?.inviteId }
  func added(_ id: String) -> Date? { index.contacts.first { $0.id == id }?.created }
  func approvedAt(_ id: String) -> Date? { index.contacts.first { $0.id == id }?.approvedAt }

  static let nickLimit = 40
  func nick(_ id: String) -> String { preferences(id).nick ?? "" }
  /// For this reader's eyes. Nil until the other person's name is known.
  func called(_ id: String) -> String? { preferences(id).nick ?? views[id]?.name }
  func find(_ id: String, _ query: String, main: String) -> Found? {
    func has(_ text: String?) -> Bool { text?.localizedCaseInsensitiveContains(query) == true }
    let settings = preferences(id)
    if has(settings.nick) || has(views[id]?.name) { return .name }
    if lines(id).contains(where: { has(label(id, $0.topic, $0.topic == "main" ? main : $0.title)) }) {
      return .topic
    }
    if has(via(id)) { return .invite }
    if has(settings.note) { return .note }
    return spoken(id, query) == nil ? nil : .voice
  }
  func via(_ id: String) -> String? { index.contacts.first { $0.id == id }?.via }

  func note(_ id: String) -> String { preferences(id).note ?? "" }
  func setNote(_ id: String, _ text: String) throws { try describe(id, nick: nick(id), note: text) }
  /// Saves both together, or neither.
  func describe(_ id: String, nick: String, note text: String) throws {
    let value = text.trimmingCharacters(in: .whitespacesAndNewlines)
    let name = nick.trimmingCharacters(in: .whitespacesAndNewlines)
    guard group(id) == nil, value.utf16.count <= 2000, name.utf16.count <= Self.nickLimit,
      name.rangeOfCharacter(from: .controlCharacters) == nil
    else { throw DeviceError.invalid }
    let old = index.settings
    var settings = preferences(id)
    settings.note = value.isEmpty ? nil : value
    settings.nick = name.isEmpty || name == views[id]?.name ? nil : name
    index.settings = (old ?? [:]).merging([id: settings]) { $1 }
    // The editor stays open unless this was stored.
    do { try persist() } catch {
      index.settings = old
      throw error
    }
  }

  @Published var registration: Registration?
  @Published private(set) var incomplete: DeviceProfile?
  func create(
    _ name: String, _ origin: String, _ ticket: String, mode: String = "", email: String = "",
    code: String = ""
  ) async throws {
    let profile = try DeviceProfile(
      name: name.trimmingCharacters(in: .whitespacesAndNewlines), origin: origin)
    // Store the signing key before consuming any single-use ticket.
    var pending: DeviceProfile?
    if let bytes = try files?.read("setup") {
      pending = try JSONDecoder().decode(DeviceProfile.self, from: bytes)
    }
    let chosen =
      (pending?.origin == origin && pending?.name == profile.name) ? (pending ?? profile) : profile
    let service = DeviceAccess(chosen)
    try files?.write(JSONEncoder().encode(chosen), id: "setup")
    let outcome = try await service.register(mode: mode, ticket: ticket, email: email, code: code)
    registration = outcome
    if outcome.status != "active" { return }
    index.profile = chosen
    try persist()
    try? files?.remove("setup")
    try useService(service)
    display = profile.name
    reviewing = !held.isEmpty
  }
  /// Creates a quick invitation, or accepts one that passes the strict parser.
  func pair(_ text: String?) async throws {
    guard let access else { throw DeviceError.invalid }
    if let text {
      try await accept(Invitation.parse(text))
      return
    }
    let code = DeviceAccess.code()
    try await install(await access.pair(code, create: true), invitation: code, source: .code)
  }
  func acceptInvitation(_ item: HandleRequest) async throws {
    guard let directory else { throw DeviceError.invalid }
    let setup = try await directory.claimInvitation(item)
    try await install(setup, invitation: nil, source: .handle)
    try await directory.dismiss(item)
  }
  func answer(_ request: HandleRequest, _ choice: HandleAnswer) async throws {
    guard let directory else { throw DeviceError.invalid }
    try await directory.answer(request, choice) { setup, code in
      try await self.install(setup, invitation: code, source: .handle)
    }
  }
  private func install(
    _ setup: String, invitation: String?, reusable: Bool = false, source: ContactSource
  ) async throws {
    let known = index.contacts.contains { $0.route == setup }
    let item = try add(setup, invitation: invitation, reusable: reusable, source: source)
    selected = item.id
    if !known { try await refresh(item.id) }
  }
  private func add(
    _ setup: String, invitation: String?, reusable: Bool = false, source: ContactSource
  ) throws -> AccountIndex.Entry {
    if let existing = index.contacts.first(where: { $0.route == setup }) {
      try persist()
      if peers[existing.id] == nil { try load(existing) }
      return existing
    }
    var item = AccountIndex.Entry(route: setup, invitation: invitation)
    if reusable { item.reusable = true }
    item.created = Date()
    item.source = source.rawValue
    index.contacts.append(item)
    try persist()
    try load(item)
    return item
  }
  func poll(background: Bool = false) async {
    guard !busy, !unavailable, !polling else { return }
    if deliveryPaused {
      await loadOverviewLocally()
      return
    }
    polling = true
    defer { polling = false }
    if !background, !viewingHandles, let directory, Date() >= nextCount, !Task.isCancelled {
      nextCount = Date().addingTimeInterval(15)
      if let count = try? await directory.count(), !Task.isCancelled { firstContacts = count }
    }
    if let access, Date() >= nextInvites, !Task.isCancelled {
      // Independent of private chats. The next poll repeats the same requests.
      do { try await syncInvites(access) } catch {}
    }
    for id in ids where group(id) != nil { settle(id) }
    for id in ids where peers[id] != nil {
      if busy || Task.isCancelled { return }
      do {
        try await refresh(id)
      } catch { failed = true }
    }
    if let access, clock() >= nextExpiry { await retireExpired(access) }
    // Finish processing enrollment first. A late offer may enqueue signed
    // credentials for contacts visited earlier in this poll.
    for id in ids where peers[id] != nil {
      if busy || Task.isCancelled { return }
      do { try await drain(id) } catch { failed = true }
    }
    await drainCards()
    do {
      try tidyVoices()
      try await cleanVoices(access?.clock.skew)
    } catch { failed = true }
    guard let access, MLSDelivery.available else { return }
    for id in ids where group(id)?.mls != nil {
      if busy || Task.isCancelled { return }
      do { try await drainMLS(id, access: access) } catch { failed = true }
    }
  }
  private func refresh(_ id: String) async throws {
    guard let peer = peers[id] else { return }
    views[id] = await peer.view()
    settle(id)
    if views[id]?.ended == true { return }
    try await peer.sync()
    guard peers[id] === peer else { return }
    views[id] = await peer.view()
    if let view = views[id] {
      if let key = view.identity, blocked[key] != nil {
        try detach(id)
        return
      }
      if view.ready {
        var book = index.book ?? GroupBook()
        if book.needsUpdate(view, from: id) {
          book.consume(view, from: id, display: nameFor(id), local: localContact(id))
          index.book = book
          rebuildGroups()
          try persist()
        }
      } else if view.ended {
        detachFromGroups(id)
        try persist()
      }
    }
    if views[id]?.name != nil, let i = index.contacts.firstIndex(where: { $0.id == id }),
      index.contacts[i].invitation != nil
    {
      index.contacts[i].invitation = nil
      try persist()
    }
  }
  func approve(_ id: String) async throws {
    guard let peer = peers[id], let key = views[id]?.identity, blocked[key] == nil,
      reconnectMatch(id) != false else {
      throw DeviceError.invalid
    }
    try await peer.approve()
    if let i = index.contacts.firstIndex(where: { $0.id == id }) {
      index.contacts[i].approvedAt = Date()
      try persist()
    }
    views[id] = await peer.view()
  }
  @discardableResult func send(
    _ id: String, _ topic: String, _ title: String, _ body: String, reply: String = "",
    file: MediaDescriptor? = nil, as key: String? = nil
  ) async throws -> String {
    let event = ChatEvent(
      id: key ?? UUID().uuidString.lowercased(), topic: topic, title: title, body: body, writer: nameFor(id), replyTo: reply, file: file)
    try await transmit(id, event)
    return event.id
  }
  /// Returns the ID of the new message.
  @discardableResult func attach(
    _ id: String, _ topic: String, _ title: String, _ name: String, _ type: String, _ data: Data,
    as key: String? = nil
  ) async throws -> String {
    guard let access, views[id]?.ready == true else { throw DeviceError.invalid }
    // Whoever asks again after it was stored gets the same message, and nothing is uploaded.
    if let key {
      if group(id) == nil { views[id] = await peers[id]?.view() }
      if sent(id, key) != nil { return key }
    }
    let descriptor: MediaDescriptor
    if group(id)?.mls != nil {
      guard (1...MediaDescriptor.limit).contains(data.count) else { throw DeviceError.invalid }
      var upload = MLSUpload(data, type)
      if let prior = group(id)?.mls?.upload, prior.type == type, prior.digest == upload.digest,
        (0...900).contains(Date().timeIntervalSince(prior.started))
      {
        upload = prior
      }
      try modify(id) { $0.mls?.upload = upload }
      while upload.chunks.count * MediaDescriptor.partSize < data.count {
        let hash = try await access.uploadPart(upload, data: data)
        upload.chunks.append(hash)
        try modify(id) { $0.mls?.upload = upload }
      }
      descriptor = MediaDescriptor(
        key: upload.key, type: type, size: data.count, chunks: upload.chunks)
    } else {
      descriptor = try await access.upload(data, type: type)
    }
    let sent = try await send(id, topic, title, name, file: descriptor, as: key)
    if let photo = descriptor.photoKey {
      photos.setObject(data as NSData, forKey: photo as NSString, cost: data.count)
    }
    return sent
  }
  func cachedPhoto(_ file: MediaDescriptor) -> Data? {
    guard let key = file.photoKey, let bytes = photos.object(forKey: key as NSString) else { return nil }
    return bytes as Data
  }
  func download(_ file: MediaDescriptor) async throws -> Data {
    guard let access else { throw DeviceError.invalid }
    let parts = kept()
    guard let key = file.photoKey else { return try await access.download(file, kept: parts) }
    // A row, the inbox and an explicit save share one authenticated download.
    // Wait outside the transfer table so rows scrolled away can drop out before starting.
    while true {
      try Task.checkCancellation()
      if let data = photos.object(forKey: key as NSString) { return data as Data }
      if let transfer = transfers[key] { return try await transfer.value }
      guard transfers.count >= 2, let current = transfers.values.first else { break }
      _ = await current.result
    }
    let transfer = Task {
      defer { self.transfers[key] = nil }
      let data = try await access.download(file, kept: parts)
      try Task.checkCancellation()
      self.photos.setObject(data as NSData, forKey: key as NSString, cost: data.count)
      return data
    }
    transfers[key] = transfer
    return try await transfer.value
  }
  func change(_ id: String, _ line: Line, to topic: String? = nil, title: String = "") async throws
  {
    guard line.outgoing, !line.body.isEmpty else { throw DeviceError.invalid }
    try await transmit(
      id,
      ChatEvent(
        type: topic == nil ? "recall" : "move", id: line.id, topic: topic ?? "main", title: title,
        writer: nameFor(id), revision: (line.revision ?? 0) + 1))
  }
  private func transmit(_ id: String, _ event: ChatEvent) async throws {
    guard !deliveryPaused else { throw DeviceError.unavailable }
    if group(id) != nil {
      if event.type == "text", sent(id, event.id) != nil { return }
      try modify(id) {
        try $0.send(event, display: event.writer)
        if event.file != nil { $0.mls?.upload = nil }
      }
      return
    }
    guard let peer = peers[id] else { throw DeviceError.invalid }
    do {
      try await peer.send(
        topic: "", body: event.encoded(), media: event.file?.hash, token: Self.token(event),
        queueText: event.type == "text" && event.file == nil)
    } catch {
      views[id] = await peer.view()
      throw error
    }
    views[id] = await peer.view()
  }
  private func preferences(_ id: String) -> ChatSettings { index.settings?[id] ?? ChatSettings() }
  private func update(_ id: String, _ work: (inout ChatSettings) -> Void) {
    var settings = preferences(id)
    work(&settings)
    if index.settings == nil { index.settings = [:] }
    index.settings?[id] = settings
    do { try persist() } catch { failed = true }
  }
  func lines(_ id: String) -> [Line] {
    let settings = preferences(id)
    return (views[id]?.direct ?? []).filter { !settings.removed.contains($0.id) }
  }
  func unread(_ id: String) -> [Line] {
    let settings = preferences(id)
    return (views[id]?.direct ?? []).filter(settings.isUnread)
  }
  func read(_ id: String, _ topic: String, through: String) {
    let target = lines(id).filter { $0.topic == topic }
    guard let i = target.firstIndex(where: { $0.id == through }) else { return }
    let fresh = target[...i].filter { !$0.outgoing }.map { $0.id }
    if !preferences(id).seen.isSuperset(of: fresh) { update(id) { $0.seen.formUnion(fresh) } }
  }
  /// Same local visibility rule as Delete for me. This does not recall messages or
  /// destroy the peer transcript. Clear the draft in the same encrypted index update.
  func clearTopic(_ id: String, _ topic: String, through last: String?) -> Bool {
    let rows = lines(id).filter { $0.topic == topic }
    guard let i = index.contacts.firstIndex(where: { $0.id == id }),
      rows.last?.id == last, !busy, !unavailable,
      index.contacts[i].attempts?[topic] == nil,
      !rows.contains(where: { waits(id, $0) || $0.deliveryUnconfirmed == true })
    else { return false }
    let removed = Set(rows.map(\.id))
    var settings = preferences(id)
    let parts = removed.flatMap { settings.voices?[$0]?.parts ?? [] }
    settings.removed.formUnion(removed)
    for post in removed { settings.voices?[post] = nil }
    do {
      try revise { index in
        index.settings = (index.settings ?? [:]).merging([id: settings]) { $1 }
        index.contacts[i].drafts?[topic] = nil
        index.contacts[i].draftOrder?.removeAll { $0 == topic }
      }
      release(parts)
      return true
    } catch { failed = true; return false }
  }
  func erase(_ id: String, _ line: Line) { update(id) { $0.removed.insert(line.id) } }
  func label(_ id: String, _ topic: String, _ original: String) -> String {
    preferences(id).aliases[topic] ?? original
  }
  func rename(_ id: String, _ topic: String, _ label: String) {
    guard topic != "main" else { return }
    update(id) { $0.aliases[topic] = ChatEvent.topicTitle(label) }
  }
  func archived(_ id: String, _ topic: String) -> Bool {
    guard let checkpoint = preferences(id).archived[topic] else { return false }
    return checkpoint == (views[id]?.direct.last(where: { $0.topic == topic })?.id ?? "")
  }
  func archive(_ id: String, _ topic: String) {
    guard topic != "main", draft(id, topic).isEmpty,
      !unread(id).contains(where: { $0.topic == topic })
    else { return }
    let checkpoint =
      archived(id, topic) ? nil : (views[id]?.direct.last(where: { $0.topic == topic })?.id ?? "")
    update(id) { $0.archived[topic] = checkpoint }
  }
  func group(_ id: String) -> AppleGroup? { index.book?.groups[id] }
  var contacts: [String] { ids.filter { group($0) == nil && views[$0]?.ready == true } }
  private func rebuildGroups() {
    guard let book = index.book else { return }
    for group in book.groups.values {
      let id = group.id
      if !ids.contains(id) { ids.append(id) }
      if !index.contacts.contains(where: { $0.id == id }) {
        index.contacts.append(.init(id: id, route: ""))
      }
      var view = PeerView()
      view.groupLines = group.lines
      view.approved = group.joined
      view.confirmed = group.joined
      view.name = group.name
      view.ended = group.closed
      views[id] = view
    }
  }
  func localContact(_ id: String) -> Bool {
    index.contacts.contains { $0.id == id && !$0.route.hasPrefix("sprf.") && !$0.route.isEmpty }
  }

  func createGroup(
    _ name: String, _ participants: Set<String>, secure: Bool = MLSDelivery.available,
    direct: Bool = false
  ) throws {
    guard !direct || (secure && participants.count == 1) else { throw DeviceError.invalid }
    let title = name.trimmingCharacters(in: .whitespacesAndNewlines)
    guard (1...48).contains(title.utf16.count), (1...20).contains(participants.count),
      participants.isSubset(of: contacts)
    else { throw DeviceError.invalid }
    var g = AppleGroup(
      id: UUID().uuidString.lowercased(), name: title, owner: nil, me: "owner", joined: true)
    g.shownAs = nameFor(participants)
    if secure {
      guard MLSDelivery.available, participants.allSatisfy(localContact) else {
        throw DeviceError.invalid
      }
      var book = index.book ?? GroupBook()
      let identity = try book.identity(nameFor(participants))
      g.mls = try MLSDelivery(
        profile: identity, ownerCard: identity.card, direct: direct)
      try g.mls?.begin(owner: true)
      index.book = book
    }
    for member in participants { try g.invite(member, name: views[member]?.name ?? "") }
    if index.book == nil { index.book = GroupBook() }
    index.book?.groups[g.id] = g
    do { try persist() } catch {
      index.book?.groups[g.id] = nil
      throw error
    }
    rebuildGroups()
    selected = g.id
  }
  func modify(_ id: String, _ body: (inout AppleGroup) throws -> Void) throws {
    guard var g = group(id) else { throw DeviceError.invalid }
    let old = index.book
    try body(&g)
    index.book?.groups[id] = g
    do { try persist() } catch {
      // Neither its line nor its queue may outlive the refusal.
      index.book = old
      throw error
    }
    rebuildGroups()
  }
  // Do not advance to the next packet until both the application projection
  // and ratchet state have made it into the same encrypted index record.
  private func drainMLS(_ id: String, access: DeviceAccess) async throws {
    for _ in 0..<64 {
      guard !busy, !Task.isCancelled, let g = group(id), let m = g.mls else { return }
      if let ack = m.ack {
        try persist()
        _ = try await access.deliver(MLSCommand(action: "ack", group: m.route, id: ack))
        try modify(id) { $0.mls?.ack = nil }
      } else if let pending = m.pending.first {
        try persist()
        var conflict = false
        do { _ = try await access.deliver(pending.command) } catch is MLSConflict {
          guard pending.localMessage != nil else { throw DeviceError.unavailable }
          conflict = true
        }
        try modify(id) {
          guard $0.mls?.pending.first?.command.id == pending.command.id,
            $0.mls?.pending.first?.command.action == pending.command.action
          else { return }
          $0.sent(pending, conflict: conflict)
        }
      } else {
        guard !g.closed, g.joined || m.confirmed,
          let packet = try await access.deliver(MLSCommand(action: "read", group: m.route))
        else { return }
        try modify(id) { if !$0.closed { try $0.accept(packet) } }
      }
    }
  }

  private func drain(_ id: String) async throws {
    guard let peer = peers[id], views[id]?.ready == true, let book = index.book else { return }
    for key in book.groups.keys {
      while let next = group(key)?.outbox.first(where: { $0.to == id }) {
        if busy || Task.isCancelled { return }
        // The connection stores the token with the packet. If this ends before the queue is stored,
        // the same item is offered again and changes nothing.
        try await peer.send(
          topic: "", body: next.event.encoded(), media: next.event.file?.hash,
          token: "outbox/" + next.token)
        let old = index.book
        index.book?.groups[key]?.outbox.removeAll { $0.token == next.token }
        do { try persist() } catch {
          index.book = old
          throw error
        }
      }
    }
  }
  private func detachFromGroups(_ id: String) {
    guard var book = index.book else { return }
    for key in book.groups.keys {
      if book.groups[key]?.owner == id {
        book.groups[key]?.closed = true
      } else {
        book.groups[key]?.expel(id, display: display, notify: false)
      }
      book.groups[key]?.outbox.removeAll { $0.to == id }
    }
    index.book = book
    rebuildGroups()
  }
  var blocked: [String: String] { index.blocked ?? [:] }
  func unblock(_ key: String) throws {
    index.blocked?[key] = nil
    try persist()
  }
  func remove(_ id: String, block: Bool = false) throws {
    guard !polling else { throw DeviceError.unavailable }
    if block, let key = views[id]?.identity {
      if index.blocked == nil { index.blocked = [:] }
      index.blocked?[key] = views[id]?.name ?? ""
    }
    try detach(id)
  }
  private func detach(_ id: String) throws {
    let parts = (preferences(id).voices ?? [:]).values.flatMap { $0.parts ?? [] }
    defer { release(parts) }
    detachFromGroups(id)
    index.settings?[id] = nil
    index.shared?.waiting[id] = nil
    index.shared?.told[id] = nil
    index.shared?.shownAs[id] = nil
    if let entry = index.contacts.first(where: { $0.id == id }), entry.reusable == true {
      index.closedRoutes = Array(((index.closedRoutes ?? []) + [entry.slot]).suffix(256))
    }
    index.contacts.removeAll { $0.id == id }
    try persist()
    peers.removeValue(forKey: id)
    views.removeValue(forKey: id)
    ids.removeAll { $0 == id }
    if selected == id { selected = nil }
    try files?.remove(id)
  }
}
