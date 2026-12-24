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
  // One writer per profile, shared by the open inbox and background wakes.
  private var engines = [String: ConnectedModel]()
  private var engine: ConnectedModel? { engines[profile] }
  @Published private(set) var profile = AppleProfiles.current
  /// Changes with every switch, also when a fresh first profile reuses its ID.
  @Published private(set) var revision = 0
  /// An opened link. Memory only until an unlocked profile has stored it.
  private var opened: Invitation?
  private var token: String?
  private var renewal = Date.distantPast
  private var sending = false
  private var generation = 0
  @Published private(set) var failed = false
  @Published private(set) var enabled = UserDefaults.standard.bool(forKey: "pushEnabled")
  private var foreground: Bool {
    #if os(iOS)
      return UIApplication.shared.applicationState == .active
    #else
      return NSApp.isActive
    #endif
  }

  func model() -> ConnectedModel {
    let current = model(for: profile)
    if let item = opened, !current.unavailable {
      opened = nil
      do { try current.hold(item) } catch {
        current.issue = error as? InviteIssue
        if current.issue == nil { opened = item }
      }
    }
    return current
  }
  private func model(for id: String) -> ConnectedModel {
    if let known = engines[id], !known.unavailable { return known }
    let current = ConnectedModel { try AppleFiles(profile: id) }
    if !current.unavailable { engines[id] = current }
    return current
  }

  struct Listed: Identifiable {
    let id: String
    let name: String
    let origin: String
  }
  /// Read names on the device only. Call this from an unlocked inbox.
  var listed: [Listed] {
    AppleProfiles.all.map { id in
      let saved = (try? AppleFiles(profile: id)).flatMap { ConnectedModel.peek($0) }
      return Listed(id: id, name: saved?.name ?? "", origin: saved?.origin ?? "")
    }
  }
  /// The invitation is stored by the other profile before this one lets go of it.
  func change(to id: String, carrying item: Invitation? = nil) throws {
    guard id != profile else { return }
    let known = AppleProfiles.all
    guard known.contains(id) || known.count < AppleProfiles.limit else { throw DeviceError.invalid }
    let target = model(for: id)
    guard !target.unavailable else { throw DeviceError.unavailable }
    if let item {
      try target.hold(item)
      try engine?.release(item)
    }
    engine?.selected = nil
    engine?.reviewing = false
    try AppleProfiles.select(id)
    profile = id
    revision += 1
    renewal = .distantPast
    clearPosted()
    renew()
  }
  /// The caller has withdrawn invitations, or its reader chose to go on without that.
  func eraseCurrent() async throws {
    let gone = profile
    if enabled { try? await engine?.registerPush(nil) }
    engines[gone]?.close()
    engines[gone] = nil
    do { try AppleFiles.erase(gone) } catch {
      // Show what is still stored instead of the closed model.
      revision += 1
      throw error
    }
    let tags = ["inbox", "temporary"].map { AppleProfiles.tag($0, gone) }
    center.removeDeliveredNotifications(withIdentifiers: tags)
    AppleProfiles.remove(gone)
    profile = AppleProfiles.current
    revision += 1
    generation += 1
    renewal = .distantPast
  }
  /// Strict parsing decides. Opening a link never contacts any service.
  func open(_ url: URL) {
    guard let item = try? Invitation.parse(url.absoluteString) else { return }
    opened = item
    // A locked inbox takes it after authentication, when it asks for its model.
    if engine != nil { _ = model() }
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
        failed = true
        return
      }
    }
    enabled = on
    generation += 1
    failed = false
    let prefs = UserDefaults.standard
    prefs.set(on, forKey: "pushEnabled")
    prefs.set(!on, forKey: "pushWithdrawal")
    renewal = .distantPast
    if on {
      activate()
    } else {
      stop()
      token = nil
      #if os(iOS)
        UIApplication.shared.unregisterForRemoteNotifications()
      #else
        NSApp.unregisterForRemoteNotifications()
      #endif
      clearPosted()
      renew()
    }
  }

  // Opening one profile clears its own alerts and leaves the others in place.
  private func clearPosted() {
    let tags = ["inbox", "temporary"].map { AppleProfiles.tag($0, profile) }
    center.removeDeliveredNotifications(withIdentifiers: tags)
    center.removePendingNotificationRequests(withIdentifiers: tags)
    let others = engines.filter { $0.key != profile }.values.reduce(0) { $0 + $1.badge }
    Task { try? await center.setBadgeCount(others) }
  }
  func stop() {
    engines.values.forEach { $0.stopTimers() }
    clearTemporary()
  }
  func clearTemporary() {
    let tags = AppleProfiles.all.map { AppleProfiles.tag("temporary", $0) }
    center.removePendingNotificationRequests(withIdentifiers: tags)
    center.removeDeliveredNotifications(withIdentifiers: tags)
  }

  func registered(_ value: Data) {
    guard enabled else { return }
    let current = value.map { String(format: "%02x", $0) }.joined()
    if token != current {
      generation += 1
      renewal = .distantPast
    }
    token = current
    renew()
  }
  func unavailable() { if enabled { failed = true } }

  func renew() {
    let prefs = UserDefaults.standard
    guard !sending, Date() >= renewal, let engine, !engine.display.isEmpty,
      enabled ? token != nil : prefs.bool(forKey: "pushWithdrawal")
    else { return }
    let version = generation
    let target = enabled ? token : nil
    sending = true
    Task {
      defer {
        sending = false
        if generation != version { renew() }
      }
      do {
        try await engine.registerPush(target)
        // Apple gives the app one address, so every profile registers the same one.
        for id in AppleProfiles.all where id != profile {
          let other = model(for: id)
          if !other.unavailable, !other.display.isEmpty { try await other.registerPush(target) }
        }
        guard generation == version else { return }
        prefs.set(false, forKey: "pushWithdrawal")
        failed = false
        renewal = Date().addingTimeInterval(3600)
      } catch {
        guard generation == version else { return }
        renewal = Date().addingTimeInterval(60)
        failed = true
      }
    }
  }

  func wake() async -> Bool {
    // Never weaken Keychain protection for background delivery.
    guard enabled, !foreground else { return false }
    #if os(iOS)
      guard UIApplication.shared.isProtectedDataAvailable else { return false }
    #endif
    if engine == nil && UserDefaults.standard.bool(forKey: "appLock") { return false }
    var posted = false
    for id in AppleProfiles.all {
      if Task.isCancelled { break }
      if await wake(id) { posted = true }
    }
    return posted
  }
  // The wake names no profile. Each one checks its own service and alerts separately.
  private func wake(_ id: String) async -> Bool {
    let client = model(for: id)
    guard !client.unavailable, !client.display.isEmpty else { return false }
    let version = generation
    guard let decision = await client.checkAlerts(), enabled, version == generation, !foreground
    else { return false }
    let content = UNMutableNotificationContent()
    content.body = String(localized: "New message")
    content.sound = .default
    content.userInfo = ["profile": id]
    var tag = AppleProfiles.tag("inbox", id)
    var expiry: Date?
    var timerVersion: UInt64?
    switch decision {
    case .ordinary(let count):
      let others = engines.filter { $0.key != id }.values.reduce(0) { $0 + $1.badge }
      content.badge = NSNumber(value: count + others)
    case .temporary(let until, let value):
      guard until > Date(), value == client.cancellation else { return false }
      expiry = until
      timerVersion = value
      tag = AppleProfiles.tag("temporary", id)
    }
    do {
      try await center.add(UNNotificationRequest(identifier: tag, content: content, trigger: nil))
      if foreground || !enabled || generation != version || (expiry ?? .distantFuture) <= Date()
        || (timerVersion != nil && timerVersion != client.cancellation)
      {
        center.removeDeliveredNotifications(withIdentifiers: [tag])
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
