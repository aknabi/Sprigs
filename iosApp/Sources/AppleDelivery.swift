import SwiftUI
import UserNotifications

#if os(iOS)
  import UIKit
#else
  import AppKit
#endif

/// APNs is only a wake source. Never create a second writer to process a background event.
@MainActor final class AppleDelivery: ObservableObject {
  static let shared = AppleDelivery()
  private let center = UNUserNotificationCenter.current()
  private let keeper = ProfileKeeper(
    .init(open: { try AppleFiles(profile: $0) }, erase: { try AppleFiles.erase($0) }))
  var profile: String { keeper.profile }
  var revision: Int { keeper.revision }
  /// An opened link. Memory only until an unlocked profile has stored it.
  private var opened: Invitation?
  private var generation = 0
  @Published private var refused = false
  var failed: Bool { refused || keeper.failures.contains(profile) }
  var enabled: Bool { keeper.enabled }
  private init() {
    keeper.willChange = { [weak self] in self?.objectWillChange.send() }
    keeper.selected = { [weak self] _ in self?.clearPosted() }
    keeper.erased = { [weak self] in self?.clear($0) }
  }
  private var foreground: Bool {
    #if os(iOS)
      return UIApplication.shared.applicationState == .active
    #else
      return NSApp.isActive
    #endif
  }

  func model() -> ConnectedModel {
    let current = keeper.model(for: profile)
    if let item = opened, !current.unavailable {
      opened = nil
      do { try current.hold(item) } catch {
        current.issue = error as? InviteIssue
        if current.issue == nil { opened = item }
      }
    }
    return current
  }
  typealias Ticket = ProfileKeeper.Ticket
  typealias Listed = ProfileKeeper.Listed
  var listed: [Listed] { keeper.listed }
  var blank: String? { keeper.blank }
  func include(_ row: Listed, inOverview include: Bool, from ticket: Ticket) throws {
    guard foreground else { throw ProfileChanged() }
    try keeper.include(row, inOverview: include, from: ticket)
  }
  func overview(_ row: Listed, from ticket: Ticket) async -> ProfileKeeper.Counts? {
    guard foreground else { return nil }
    let result = await keeper.overview(row, from: ticket)
    return foreground ? result : nil
  }
  /// Take this while handling a tap, before scheduling any work for it.
  func ticket(for model: ConnectedModel) -> Ticket? { keeper.ticket(for: model) }
  func change(to id: String, carrying item: Invitation? = nil, from ticket: Ticket? = nil) throws {
    try keeper.change(to: id, carrying: item, from: ticket)
  }
  func change(
    to row: Listed, carrying item: Invitation? = nil, from ticket: Ticket, sharing: Bool = false
  ) throws {
    try keeper.change(to: row, carrying: item, from: ticket, sharing: sharing)
  }
  func wantsShare(_ model: ConnectedModel) -> Bool { keeper.wantsShare(model) }
  // Read once for each opened profile. Views ask for it with every update.
  private var known: (revision: Int, look: ProfileLook)?
  var look: ProfileLook {
    if let known, known.revision == revision { return known.look }
    let look = keeper.look
    known = (revision, look)
    return look
  }
  func decorate(_ row: Listed, _ look: ProfileLook) throws {
    try keeper.decorate(row, look)
    known = nil
    objectWillChange.send()
  }
  func erase(_ ticket: Ticket, anyway: Bool) async throws -> [Date] {
    try await keeper.erase(ticket, anyway: anyway)
  }
  /// Strict parsing decides. Opening a link never contacts any service.
  func open(_ url: URL) {
    guard let item = try? Invitation.parse(url.absoluteString) else { return }
    opened = item
    // A locked inbox takes it after authentication, when it asks for its model.
    if keeper.engine != nil { _ = model() }
  }

  func activate() {
    #if os(iOS)
      UIApplication.shared.shortcutItems = [
        UIApplicationShortcutItem(
          type: "endTimers", localizedTitle: String(localized: "End temporary alerts"),
          localizedSubtitle: nil, icon: UIApplicationShortcutIcon(systemImageName: "bell.slash"),
          userInfo: nil)
      ]
    #endif
    clearPosted()
    if enabled {
      #if os(iOS)
        UIApplication.shared.registerForRemoteNotifications()
      #else
        NSApp.registerForRemoteNotifications()
      #endif
    }
    renew()
  }

  func setEnabled(_ on: Bool) async {
    if on {
      guard (try? await center.requestAuthorization(options: [.alert, .badge, .sound])) == true
      else {
        refused = true
        return
      }
    }
    objectWillChange.send()
    generation += 1
    refused = false
    keeper.setPush(on)
    if on {
      activate()
    } else {
      stop()
      #if os(iOS)
        UIApplication.shared.unregisterForRemoteNotifications()
      #else
        NSApp.unregisterForRemoteNotifications()
      #endif
      clearPosted()
      // One that waits for the end of quiet time in another profile must not come either.
      center.removePendingNotificationRequests(
        withIdentifiers: AppleProfiles.all.map { AppleProfiles.tag("inbox", $0) })
    }
  }

  // Opening one profile clears its own alerts and leaves the others in place.
  private func clearPosted() { clear(profile) }
  private func clear(_ id: String) {
    let tags = ["inbox", "temporary"].map { AppleProfiles.tag($0, id) }
    center.removeDeliveredNotifications(withIdentifiers: tags)
    center.removePendingNotificationRequests(withIdentifiers: tags)
    let others = keeper.badges(except: id)
    Task { try? await center.setBadgeCount(others) }
  }
  func stop() {
    keeper.stopTimers()
    clearTemporary()
  }
  func clearTemporary() {
    let tags = AppleProfiles.all.map { AppleProfiles.tag("temporary", $0) }
    center.removePendingNotificationRequests(withIdentifiers: tags)
    center.removeDeliveredNotifications(withIdentifiers: tags)
  }

  func registered(_ value: Data) {
    guard enabled else { return }
    refused = false
    let current = value.map { String(format: "%02x", $0) }.joined()
    if keeper.token != current { generation += 1 }
    keeper.setToken(current)
  }
  func unavailable() { if enabled { refused = true } }
  func renew() { keeper.renew() }

  func wake() async -> Bool {
    // Never weaken Keychain protection for background delivery.
    guard enabled, !foreground else { return false }
    #if os(iOS)
      guard UIApplication.shared.isProtectedDataAvailable else { return false }
    #endif
    if keeper.engine == nil && UserDefaults.standard.bool(forKey: "appLock") { return false }
    var posted = false
    for id in AppleProfiles.all {
      if Task.isCancelled { break }
      if await wake(id) { posted = true }
    }
    return posted
  }
  // The wake names no profile. Each one checks its own service and alerts separately.
  private func wake(_ id: String) async -> Bool {
    let client = keeper.model(for: id)
    guard !client.unavailable, !client.display.isEmpty else { return false }
    let version = generation
    guard let decision = await client.checkAlerts(), enabled, version == generation, !foreground,
      keeper.holds(client, as: id)
    else { return false }
    let content = UNMutableNotificationContent()
    content.body = String(localized: "New message")
    content.sound = .default
    content.userInfo = ["profile": id]
    var tag = AppleProfiles.tag("inbox", id)
    var expiry: Date?
    var timerVersion: UInt64?
    var trigger: UNNotificationTrigger?
    switch decision {
    case .ordinary(let count):
      let others = keeper.badges(except: id)
      content.badge = NSNumber(value: count + others)
    case .temporary(let until, let value):
      guard until > Date(), value == client.cancellation else { return false }
      expiry = until
      timerVersion = value
      tag = AppleProfiles.tag("temporary", id)
    case .later(let end, let count):
      let sum = count + keeper.badges(except: id)
      try? await center.setBadgeCount(sum)
      // Without an end nothing follows. Opening the inbox removes this one like any other alert.
      guard end != .distantFuture else { return false }
      content.badge = NSNumber(value: sum)
      trigger = UNTimeIntervalNotificationTrigger(
        timeInterval: max(1, end.timeIntervalSinceNow), repeats: false)
    }
    do {
      try await center.add(
        UNNotificationRequest(identifier: tag, content: content, trigger: trigger))
      if foreground || !enabled || generation != version || !keeper.holds(client, as: id)
        || (expiry ?? .distantFuture) <= Date()
        || (timerVersion != nil && timerVersion != client.cancellation)
      {
        center.removeDeliveredNotifications(withIdentifiers: [tag])
        center.removePendingNotificationRequests(withIdentifiers: [tag])
        return false
      }
      return true
    } catch { return false }
  }
}

/// Opening an alert shows the profile it belongs to. The alert itself never names one.
final class AlertOpener: NSObject, UNUserNotificationCenterDelegate {
  static let shared = AlertOpener()
  func userNotificationCenter(
    _ center: UNUserNotificationCenter, didReceive response: UNNotificationResponse
  ) async {
    let target = response.notification.request.content.userInfo["profile"] as? String
    await MainActor.run {
      guard let target, AppleProfiles.all.contains(target) else { return }
      try? AppleDelivery.shared.change(to: target)
    }
  }
}

#if os(iOS)
  @MainActor final class WakeDelegate: NSObject, UIApplicationDelegate {
    func application(
      _ application: UIApplication,
      didFinishLaunchingWithOptions options: [UIApplication.LaunchOptionsKey: Any]? = nil
    ) -> Bool {
      UNUserNotificationCenter.current().delegate = AlertOpener.shared
      return true
    }
    func application(
      _ application: UIApplication, didRegisterForRemoteNotificationsWithDeviceToken token: Data
    ) { AppleDelivery.shared.registered(token) }
    func application(
      _ application: UIApplication, didFailToRegisterForRemoteNotificationsWithError error: Error
    ) { AppleDelivery.shared.unavailable() }
    func application(
      _ application: UIApplication, didReceiveRemoteNotification info: [AnyHashable: Any],
      fetchCompletionHandler completion: @escaping (UIBackgroundFetchResult) -> Void
    ) {
      // Finish the system callback once, even when a relay stalls.
      let work = Task { await AppleDelivery.shared.wake() }
      var completed = false
      let limit = Task {
        try? await Task.sleep(for: .seconds(22))
        guard !Task.isCancelled, !completed else { return }
        completed = true
        work.cancel()
        completion(.failed)
      }
      Task {
        let result = await work.value
        guard !completed else { return }
        completed = true
        limit.cancel()
        completion(result ? .newData : .noData)
      }
    }
    func application(
      _ application: UIApplication, configurationForConnecting session: UISceneSession,
      options: UIScene.ConnectionOptions
    ) -> UISceneConfiguration {
      if options.shortcutItem?.type == "endTimers" { AppleDelivery.shared.stop() }
      let config = UISceneConfiguration(name: nil, sessionRole: session.role)
      config.delegateClass = AlertScene.self
      return config
    }
  }
  @MainActor final class AlertScene: NSObject, UIWindowSceneDelegate {
    func windowScene(
      _ windowScene: UIWindowScene, performActionFor item: UIApplicationShortcutItem,
      completionHandler: @escaping (Bool) -> Void
    ) {
      if item.type == "endTimers" {
        AppleDelivery.shared.stop()
        completionHandler(true)
      } else {
        completionHandler(false)
      }
    }
  }
#else
  @MainActor final class WakeDelegate: NSObject, NSApplicationDelegate {
    func applicationDidFinishLaunching(_ notification: Notification) {
      UNUserNotificationCenter.current().delegate = AlertOpener.shared
    }
    func application(
      _ application: NSApplication, didRegisterForRemoteNotificationsWithDeviceToken token: Data
    ) { AppleDelivery.shared.registered(token) }
    func application(
      _ application: NSApplication, didFailToRegisterForRemoteNotificationsWithError error: Error
    ) { AppleDelivery.shared.unavailable() }
    func application(
      _ application: NSApplication, didReceiveRemoteNotification userInfo: [String: Any]
    ) {
      Task { _ = await AppleDelivery.shared.wake() }
    }
  }
#endif

@MainActor struct NotificationMenu: View {
  @ObservedObject private var delivery = AppleDelivery.shared
  var body: some View {
    Button("End temporary alerts") { delivery.stop() }
    if delivery.enabled {
      Button("Turn off notifications") { Task { await delivery.setEnabled(false) } }
    } else {
      Button("Turn on notifications") { Task { await delivery.setEnabled(true) } }
    }
    if delivery.failed { Text("Push unavailable") }
  }
}
