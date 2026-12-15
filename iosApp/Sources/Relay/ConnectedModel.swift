import Foundation

#if canImport(Combine)
  import Combine
#endif
protocol ProfileStorage: Sendable {
  func remove(_ id: String) throws
  func read(_ id: String) throws -> Data?
  func write(_ data: Data, id: String) throws
}

private struct ChatSettings: Codable {
  var muted: Set<String>?
  var seen = Set<String>()
  var removed = Set<String>()
  var aliases = [String: String]()
  var archived = [String: String]()
}

private struct AccountIndex: Codable {
  var profile: DeviceProfile?
  var contacts = [Entry]()
  var book: GroupBook?
  var blocked: [String: String]?
  var settings: [String: ChatSettings]?
  struct Entry: Codable, Identifiable {
    var id = UUID().uuidString
    let route: String
    var invitation: String?
    // Optional for profiles written by earlier releases. Saved only in the sealed index.
    var drafts: [String: String]?
    var draftOrder: [String]?
  }
}

@MainActor final class ConnectedModel: ObservableObject {
  private var files: (any ProfileStorage)?
  @Published private var index = AccountIndex()
  private var access: DeviceAccess?
  private var peers = [String: RelayPeer]()
  @Published private(set) var views = [String: PeerView]()
  @Published private(set) var ids = [String]()
  @Published var display = ""
  @Published var selected: String?
  @Published var failed = false
  @Published var unavailable = false
  @Published var busy = false
  private var polling = false
  @Published private var timers = [String: (until: Date, elapsed: ContinuousClock.Instant)]()
  private(set) var cancellation: UInt64 = 0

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
    guard let timer = timers[id + "/" + topic], timer.elapsed > .now, timer.until > Date() else {
      return nil
    }
    return timer.until
  }
  func temporary(_ id: String, _ topic: String, hours: Int) {
    guard hours == 0 || ([1, 4, 12, 24].contains(hours) && muted(id, topic)) else { return }
    let key = id + "/" + topic
    if hours == 0 {
      timers[key] = nil
      cancellation &+= 1
    } else {
      timers[key] = (
        Date().addingTimeInterval(Double(hours * 3600)), .now.advanced(by: .seconds(hours * 3600))
      )
    }
  }
  func stopTimers() {
    timers.removeAll()
    cancellation &+= 1
  }
  var badge: Int {
    ids.filter { views[$0]?.ready == true }.reduce(0) { count, id in
      count + unread(id).filter { !muted(id, $0.topic) }.count
    }
  }
  enum Alert: Equatable {
    case ordinary(Int)
    case temporary(Date, UInt64)
  }
  func checkAlerts() async -> Alert? {
    guard !busy, !polling, !unavailable else { return nil }
    // Reload persisted rows before the first poll so a cold wake cannot alert on history.
    for (id, peer) in peers where views[id] == nil { views[id] = await peer.view() }
    let old = Set(ids.flatMap { id in lines(id).map { id + "/" + $0.id } })
    let generation = cancellation
    await poll(background: true)
    guard !Task.isCancelled else { return nil }
    var expiry: Date?
    for id in ids where views[id]?.ready == true {
      for line in unread(id) where !old.contains(id + "/" + line.id) {
        if !muted(id, line.topic) { return .ordinary(badge) }
        if generation == cancellation, let end = until(id, line.topic) {
          expiry = min(expiry ?? end, end)
        }
      }
    }
    return expiry.map { .temporary($0, generation) }
  }

  private(set) var directory: HandleDirectory?
  private(set) var serviceOrigin = ""
  @Published var firstContacts = 0
  private var nextCount = Date.distantPast
  var viewingHandles = false

  private func useService(_ service: DeviceAccess) throws {
    guard let files else { throw DeviceError.unavailable }
    access = service
    serviceOrigin = service.profile.origin
    directory = try HandleDirectory(access: service, stored: files.read("handles")) {
      try files.write($0, id: "handles")
    }
  }

  init(store: () throws -> any ProfileStorage) {
    do {
      let store = try store()
      files = store
      if let saved = try store.read("setup") {
        incomplete = try JSONDecoder().decode(DeviceProfile.self, from: saved)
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
  func invitation(_ id: String) -> String? {
    index.contacts.first { $0.id == id && !$0.route.hasPrefix("sprf.") }?.invitation
  }
  func action(_ work: @escaping @MainActor () async throws -> Void) {
    guard !busy, !unavailable else { return }
    busy = true
    Task {
      defer { busy = false }
      do {
        try await work()
        failed = false
      } catch { failed = true }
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
  }
  func pair(_ text: String?) async throws {
    guard let access else { throw DeviceError.invalid }
    let code =
      text?.components(separatedBy: "/").last?.uppercased().filter { !$0.isWhitespace && $0 != "-" }
      ?? DeviceAccess.code()
    let setup = try await access.pair(code, create: text == nil)
    try await install(setup, invitation: text == nil ? code : nil)
  }
  func acceptInvitation(_ item: HandleRequest) async throws {
    guard let directory else { throw DeviceError.invalid }
    let setup = try await directory.claimInvitation(item)
    try await install(setup, invitation: nil)
    try await directory.dismiss(item)
  }
  func answer(_ request: HandleRequest, _ choice: HandleAnswer) async throws {
    guard let directory else { throw DeviceError.invalid }
    try await directory.answer(request, choice) { setup, code in
      try await self.install(setup, invitation: code)
    }
  }
  private func install(_ setup: String, invitation: String?) async throws {
    if let existing = index.contacts.first(where: { $0.route == setup }) {
      try persist()
      if peers[existing.id] == nil { try load(existing) }
      selected = existing.id
      return
    }
    let item = AccountIndex.Entry(route: setup, invitation: invitation)
    index.contacts.append(item)
    try persist()
    try load(item)
    selected = item.id
    try await refresh(item.id)
  }
  func poll(background: Bool = false) async {
    guard !busy, !unavailable, !polling else { return }
    polling = true
    defer { polling = false }
    if !background, !viewingHandles, let directory, Date() >= nextCount, !Task.isCancelled {
      nextCount = Date().addingTimeInterval(15)
      if let count = try? await directory.count(), !Task.isCancelled { firstContacts = count }
    }
    for id in ids where peers[id] != nil {
      if busy || Task.isCancelled { return }
      do {
        try await refresh(id)
        try await drain(id)
      } catch { failed = true }
    }
  }
  private func refresh(_ id: String) async throws {
    guard let peer = peers[id] else { return }
    views[id] = await peer.view()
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
          book.consume(view, from: id, display: display)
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
    guard let peer = peers[id], let key = views[id]?.identity, blocked[key] == nil else {
      throw DeviceError.invalid
    }
    try await peer.approve()
    views[id] = await peer.view()
  }
  func send(
    _ id: String, _ topic: String, _ title: String, _ body: String, reply: String = "",
    file: MediaDescriptor? = nil
  ) async throws {
    try await transmit(
      id,
      ChatEvent(topic: topic, title: title, body: body, writer: display, replyTo: reply, file: file)
    )
  }
  func attach(
    _ id: String, _ topic: String, _ title: String, _ name: String, _ type: String, _ data: Data
  ) async throws {
    guard let access, views[id]?.ready == true else { throw DeviceError.invalid }
    let descriptor = try await access.upload(data, type: type)
    try await send(id, topic, title, name, file: descriptor)
  }
  func download(_ file: MediaDescriptor) async throws -> Data {
    guard let access else { throw DeviceError.invalid }
    return try await access.download(file)
  }
  func change(_ id: String, _ line: Line, to topic: String? = nil, title: String = "") async throws
  {
    guard line.outgoing, !line.body.isEmpty else { throw DeviceError.invalid }
    try await transmit(
      id,
      ChatEvent(
        type: topic == nil ? "recall" : "move", id: line.id, topic: topic ?? "main", title: title,
        writer: display))
  }
  private func transmit(_ id: String, _ event: ChatEvent) async throws {
    if group(id) != nil {
      try modify(id) { try $0.send(event, display: display) }
      return
    }
    guard let peer = peers[id] else { throw DeviceError.invalid }
    try await peer.send(topic: "", body: event.encoded(), media: event.file?.hash)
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
    return lines(id).filter { !$0.outgoing && !$0.body.isEmpty && !settings.seen.contains($0.id) }
  }
  func read(_ id: String, _ topic: String, through: String) {
    let target = lines(id).filter { $0.topic == topic }
    guard let i = target.firstIndex(where: { $0.id == through }) else { return }
    let fresh = target[...i].filter { !$0.outgoing }.map { $0.id }
    if !preferences(id).seen.isSuperset(of: fresh) { update(id) { $0.seen.formUnion(fresh) } }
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
  func createGroup(_ name: String, _ participants: Set<String>) throws {
    let title = name.trimmingCharacters(in: .whitespacesAndNewlines)
    guard (1...48).contains(title.utf16.count), (1...20).contains(participants.count),
      participants.isSubset(of: contacts)
    else { throw DeviceError.invalid }
    var g = AppleGroup(
      id: UUID().uuidString.lowercased(), name: title, owner: nil, me: "owner", joined: true)
    for member in participants { try g.invite(member, name: views[member]?.name ?? "") }
    if index.book == nil { index.book = GroupBook() }
    index.book?.groups[g.id] = g
    rebuildGroups()
    try persist()
    selected = g.id
  }
  func modify(_ id: String, _ body: (inout AppleGroup) throws -> Void) throws {
    guard var g = group(id) else { throw DeviceError.invalid }
    try body(&g)
    index.book?.groups[id] = g
    rebuildGroups()
    try persist()
  }
  private func drain(_ id: String) async throws {
    guard let peer = peers[id], views[id]?.ready == true, let book = index.book else { return }
    for key in book.groups.keys {
      while let next = group(key)?.outbox.first(where: { $0.to == id }) {
        if busy || Task.isCancelled { return }
        try await peer.send(topic: "", body: next.event.encoded(), media: next.event.file?.hash)
        index.book?.groups[key]?.outbox.removeAll { $0.token == next.token }
        try persist()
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
    detachFromGroups(id)
    index.settings?[id] = nil
    index.contacts.removeAll { $0.id == id }
    try persist()
    peers.removeValue(forKey: id)
    views.removeValue(forKey: id)
    ids.removeAll { $0 == id }
    selected = nil
    try files?.remove(id)
  }
}
