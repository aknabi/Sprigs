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
  private var engine: ConnectedModel?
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
    if let engine, !engine.unavailable { return engine }
    let current = ConnectedModel { try AppleFiles() }
    if !current.unavailable { engine = current }
    return current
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

  private func clearPosted() {
    center.removeDeliveredNotifications(withIdentifiers: ["inbox", "temporary"])
    center.removePendingNotificationRequests(withIdentifiers: ["inbox", "temporary"])
    Task { try? await center.setBadgeCount(0) }
  }
  func stop() {
    engine?.stopTimers()
    clearTemporary()
  }
  func clearTemporary() {
    center.removePendingNotificationRequests(withIdentifiers: ["temporary"])
    center.removeDeliveredNotifications(withIdentifiers: ["temporary"])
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
    let client = model()
    let version = generation
    guard let decision = await client.checkAlerts(), enabled, version == generation, !foreground
    else { return false }
    let content = UNMutableNotificationContent()
    content.body = String(localized: "New message")
    content.sound = .default
    var tag = "inbox"
    var expiry: Date?
    var timerVersion: UInt64?
    switch decision {
    case .ordinary(let count): content.badge = NSNumber(value: count)
    case .temporary(let until, let value):
      guard until > Date(), value == client.cancellation else { return false }
      expiry = until
      timerVersion = value
      tag = "temporary"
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

#if os(iOS)
  @MainActor final class WakeDelegate: NSObject, UIApplicationDelegate {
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
