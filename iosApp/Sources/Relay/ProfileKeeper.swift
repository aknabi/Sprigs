import Foundation

/// The profile someone acted on is no longer the one on screen. Nothing was erased or moved.
struct ProfileChanged: Error {}

/// Selects, erases and registers profiles. Every method runs on the main actor, but erasing
/// waits for the network. A notification can open another profile during any of those waits,
/// so an erasure belongs to the ticket its reader confirmed and never to "the current profile".
@MainActor final class ProfileKeeper {
  /// Made while handling the tap, before any work is scheduled.
  struct Ticket {
    let id: String
    let model: ConnectedModel
    fileprivate let revision: Int
  }
  /// A profile on the list. The ID says where it is stored, not who it is. A fresh first
  /// profile can take the place of an erased one, so a tap on a row names its identity too.
  struct Listed: Identifiable {
    let id: String
    var name = ""
    var origin = ""
    var identity = ""
    var look = ProfileLook()
    /// Exact for the open profile. A code of another one may have been used since, so its
    /// number is a limit.
    var invites = 0
    var included = false
    var quiet = Quiet()
    /// Its storage can't be read. Then nothing else about it is shown.
    var unavailable = false
  }
  /// Files and keys on the device. Tests replace them.
  struct Shelf {
    var open: (String) throws -> any ProfileStorage
    var erase: (String) throws -> Void
  }

  private let shelf: Shelf
  // One writer per profile, shared by the open inbox and background wakes.
  private var engines = [String: ConnectedModel]()
  private(set) var profile = AppleProfiles.current
  /// Changes with every switch, also when a fresh first profile reuses its ID.
  private(set) var revision = 0
  private var removing = false

  var willChange: () -> Void = {}
  var selected: (String) -> Void = { _ in }
  var erased: (String) -> Void = { _ in }
  // The two requests an erasure waits for. Tests suspend them.
  var withdraw: @MainActor (ConnectedModel) async throws -> [Date] = {
    try await $0.withdrawInvites()
  }
  var register: @MainActor (ConnectedModel, String?) async throws -> Void = {
    try await $0.registerPush($1)
  }

  init(_ shelf: Shelf) { self.shelf = shelf }

  var engine: ConnectedModel? { engines[profile] }
  func model(for id: String) -> ConnectedModel {
    if let known = engines[id], !known.unavailable { return known }
    let current = ConnectedModel { try shelf.open(id) }
    if !current.unavailable { engines[id] = current }
    return current
  }
  func holds(_ model: ConnectedModel, as id: String) -> Bool { engines[id] === model }
  func badges(except id: String) -> Int {
    engines.filter { $0.key != id }.values.reduce(0) { $0 + $1.badge }
  }
  func stopTimers() { engines.values.forEach { $0.stopTimers() } }

  // MARK: Selection

  /// Nil for a view that still shows a profile after another one was opened.
  func ticket(for model: ConnectedModel) -> Ticket? {
    holds(model, as: profile) ? Ticket(id: profile, model: model, revision: revision) : nil
  }
  private func check(_ ticket: Ticket) throws {
    guard ticket.id == profile, ticket.revision == revision, holds(ticket.model, as: ticket.id)
    else { throw ProfileChanged() }
  }

  /// Read names on the device only. Call this from an unlocked inbox.
  var listed: [Listed] {
    AppleProfiles.all.map { id in
      do {
        let store = try shelf.open(id)
        guard let saved = try ConnectedModel.peek(store) else { return Listed(id: id) }
        let open = engines[id].flatMap { $0.unavailable ? nil : $0 }
        return Listed(
          id: id, name: saved.name, origin: saved.origin, identity: saved.identity,
          look: Self.look(store), invites: open?.activeInvites ?? saved.invites,
          included: Self.included(store, saved.identity), quiet: saved.quiet)
      } catch { return Listed(id: id, unavailable: true) }
    }
  }
  private static func look(_ store: any ProfileStorage) -> ProfileLook {
    guard let bytes = try? store.read("look") else { return ProfileLook() }
    return (try? JSONDecoder().decode(ProfileLook.self, from: bytes)) ?? ProfileLook()
  }
  /// How the open profile looks to its owner.
  var look: ProfileLook {
    guard let store = try? shelf.open(profile), (try? ConnectedModel.peek(store)) != nil else {
      return ProfileLook()
    }
    return Self.look(store)
  }
  // Nothing suspends between this check and what follows it.
  private func verify(_ row: Listed) throws -> any ProfileStorage {
    guard !row.unavailable, AppleProfiles.all.contains(row.id) else { throw InviteIssue.replaced }
    let store = try shelf.open(row.id)
    guard try ConnectedModel.peek(store)?.identity ?? "" == row.identity else {
      throw InviteIssue.replaced
    }
    return store
  }
  // MARK: Local overview

  struct Counts: Equatable {
    let unread: Int
    let pending: Int
  }

  /// Profile storage is sealed, device-only and erased with that profile. A new owner
  /// of the same slot cannot inherit even a stray copy of the old preference.
  private static func included(_ store: any ProfileStorage, _ identity: String) -> Bool {
    !identity.isEmpty && (try? store.read("overview")) == Data(identity.utf8)
  }
  /// Only the open profile can opt itself in or out.
  func include(_ row: Listed, inOverview include: Bool, from ticket: Ticket) throws {
    try check(ticket)
    guard row.id == profile, !row.identity.isEmpty, !ticket.model.unavailable else {
      throw InviteIssue.replaced
    }
    let store = try verify(row)
    if include {
      try store.write(Data(row.identity.utf8), id: "overview")
    } else {
      try store.remove("overview")
    }
  }

  /// Read the last local state without contacting a service, draining queues, opening
  /// conversations or marking them read. Never show an unavailable profile as zero.
  func overview(_ row: Listed, from ticket: Ticket) async -> Counts? {
    func allowed() -> Bool {
      guard !Task.isCancelled, row.included, !ticket.model.unavailable,
        (try? check(ticket)) != nil, let store = try? verify(row)
      else { return false }
      return Self.included(store, row.identity)
    }
    guard allowed() else { return nil }
    let client = model(for: row.id)
    guard !client.unavailable else { return nil }
    await client.loadOverviewLocally()
    guard allowed(), !client.unavailable, holds(client, as: row.id) else { return nil }
    let unread = client.ids.filter { client.views[$0]?.ready == true }
      .reduce(0) { $0 + client.unread($1).count }
    return Counts(unread: unread, pending: client.pending.todo)
  }

  /// Changes only how a listed profile looks here, unless it was erased or replaced.
  func decorate(_ row: Listed, _ look: ProfileLook) throws {
    let store = try verify(row)
    guard !row.identity.isEmpty else { throw InviteIssue.replaced }
    willChange()
    try store.write(JSONEncoder().encode(look), id: "look")
  }
  /// Opens a listed profile. "Show QR" also asks for its invitations.
  func change(
    to row: Listed, carrying item: Invitation? = nil, from ticket: Ticket, sharing: Bool = false
  ) throws {
    try check(ticket)
    _ = try verify(row)
    try change(to: row.id, carrying: item, from: ticket)
    if sharing { share = (row.identity, revision) }
  }
  private var share: (identity: String, revision: Int)?
  /// True once, for the profile that was asked for and only until another one opens.
  func wantsShare(_ model: ConnectedModel) -> Bool {
    guard let wish = share, holds(model, as: profile) else { return false }
    share = nil
    let now = (try? shelf.open(profile)).flatMap { try? ConnectedModel.peek($0) }
    return wish.revision == revision && !wish.identity.isEmpty && wish.identity == now?.identity
  }
  /// Where "Create a new profile" leads. An earlier one that was opened and left without
  /// entering anything is used again. One with a stored key or invitation is never touched.
  var blank: String? {
    let known = AppleProfiles.all
    let left = known.first { id in
      id != profile && engines[id]?.busy != true
        && (try? shelf.open(id)).map(ConnectedModel.vacant) == true
    }
    return left ?? (known.count < AppleProfiles.limit ? AppleProfiles.newID() : nil)
  }

  /// The invitation is stored by the other profile before this one lets go of it.
  /// A tap in an inbox passes its ticket. Opening an alert needs none.
  func change(to id: String, carrying item: Invitation? = nil, from ticket: Ticket? = nil) throws {
    if let ticket { try check(ticket) }
    guard id != profile else { return }
    let known = AppleProfiles.all
    guard known.contains(id) || known.count < AppleProfiles.limit else { throw DeviceError.invalid }
    let target = model(for: id)
    guard !target.unavailable else { throw DeviceError.unavailable }
    let source = engine
    if let item {
      try target.hold(item)
      try source?.release(item)
    }
    source?.selected = nil
    source?.reviewing = false
    source?.endPresentation()
    try AppleProfiles.select(id)
    show(id)
    selected(id)
    refreshPush()
  }
  private func show(_ id: String) {
    willChange()
    share = nil
    profile = id
    revision += 1
  }

  // MARK: Removal

  /// Erases the confirmed profile, or nothing. Returns the end times of invitations the
  /// service did not confirm as withdrawn. In that case everything is still in place.
  /// Opening another profile meanwhile throws `ProfileChanged`, even after returning here.
  func erase(_ ticket: Ticket, anyway: Bool) async throws -> [Date] {
    try check(ticket)
    guard !removing else { throw ProfileChanged() }
    removing = true
    defer {
      removing = false
      // Also restores the alerts of a profile that stays after all.
      refreshPush()
    }
    if !anyway {
      let left = try await withdraw(ticket.model)
      try check(ticket)
      guard left.isEmpty else { return left }
    }
    // A registration still under way must not reach the service after its withdrawal.
    renewing?.cancel()
    await renewing?.value
    try check(ticket)
    if enabled || withdrawing {
      try? await register(ticket.model, nil)
      try check(ticket)
    }
    // Nothing suspends from here on.
    ticket.model.close()
    engines[ticket.id] = nil
    do { try shelf.erase(ticket.id) } catch {
      // Show what is still stored instead of the closed model.
      show(ticket.id)
      throw error
    }
    erased(ticket.id)
    AppleProfiles.remove(ticket.id)
    // A fresh first profile can reuse this ID. It must not inherit the state either.
    failures.remove(ticket.id)
    unnamed.remove(ticket.id)
    show(AppleProfiles.current)
    return []
  }

  // MARK: Push registration

  private(set) var enabled = AppleProfiles.defaults.bool(forKey: "pushEnabled")
  private(set) var token: String?
  /// Profiles whose service has not confirmed the last registration.
  private(set) var failures = Set<String>()
  /// Setups the last pass found without a name, and so without anything to register.
  private var unnamed = Set<String>()
  private var renewing: Task<Void, Never>?
  private var version = 0
  private var nextPass = Date.distantPast
  private var nextRetry = Date.distantPast
  private var withdrawing: Bool { AppleProfiles.defaults.bool(forKey: "pushWithdrawal") }

  func setPush(_ on: Bool) {
    enabled = on
    if !on { token = nil }
    AppleProfiles.defaults.set(on, forKey: "pushEnabled")
    AppleProfiles.defaults.set(!on, forKey: "pushWithdrawal")
    refreshPush()
  }
  func setToken(_ value: String) {
    guard enabled else { return }
    if token == value {
      renew()
    } else {
      token = value
      refreshPush()
    }
  }
  private func refreshPush() {
    version += 1
    nextPass = .distantPast
    nextRetry = .distantPast
    renew()
  }

  /// Apple gives the app one address, so every profile registers the same one. Their services
  /// are independent. One that is offline is tried again without holding up the others.
  /// Cheap when nothing is due, so the open inbox calls it with every poll.
  func renew(now: Date = Date()) {
    let full = now >= nextPass
    let retry = !failures.isEmpty && now >= nextRetry
    // A setup that has finished since the last pass must not wait for the next one.
    let ready = unnamed.filter { engines[$0]?.display.isEmpty == false }
    guard renewing == nil, !removing, full || retry || !ready.isEmpty,
      engine != nil, enabled ? token != nil : withdrawing
    else { return }
    let target = enabled ? token : nil
    let current = version
    let order = [profile] + AppleProfiles.all.filter { $0 != profile }
    let chosen =
      full ? order : order.filter { ready.contains($0) || (retry && failures.contains($0)) }
    renewing = Task {
      var failed = Set<String>()
      var blank = Set<String>()
      for id in chosen {
        guard !Task.isCancelled, current == version else { break }
        let client = model(for: id)
        if client.unavailable {
          // Its service may still hold the address. Only a readable profile can tell.
          failed.insert(id)
        } else if client.display.isEmpty {
          blank.insert(id)
        } else {
          do { try await register(client, target) } catch { failed.insert(id) }
        }
      }
      renewing = nil
      if !Task.isCancelled, current == version {
        // An erased profile has nothing left to register or withdraw.
        let known = Set(AppleProfiles.all)
        let open = failures.subtracting(chosen).union(failed).intersection(known)
        if failures != open {
          willChange()
          failures = open
        }
        unnamed = unnamed.subtracting(chosen).union(blank).intersection(known)
        if full || retry || !failed.isEmpty { nextRetry = now.addingTimeInterval(60) }
        if full { nextPass = now.addingTimeInterval(3600) }
        if open.isEmpty { AppleProfiles.defaults.set(false, forKey: "pushWithdrawal") }
      }
      // For whatever changed or finished its setup meanwhile.
      renew(now: now)
    }
  }
  /// Lets tests wait for the pass that is under way.
  func settled() async { while let task = renewing { await task.value } }
}
