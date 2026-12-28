import Foundation

/// A temporary, explicitly enabled sequence of UI events. No free-form fields, timestamps,
/// navigation destinations, message bodies, identifiers, network logs or disk writes.
@MainActor final class NavigationReport {
  static let shared = NavigationReport()
  enum Event: String {
    case active, inactive, background, inbox, tap, unreadTap, topicTap
    case selection, detail, conversation, composerReady
  }
  private(set) var enabled = false
  private(set) var events = [Event]()
  func enable(_ on: Bool) {
    events.removeAll()
    enabled = on
  }
  func record(_ event: Event) {
    guard enabled else { return }
    if events.count == 64 { events.removeFirst() }
    events.append(event)
  }
  var preview: String {
    let bundle = Bundle.main
    let version = bundle.object(forInfoDictionaryKey: "CFBundleShortVersionString") as? String ?? "?"
    let build = bundle.object(forInfoDictionaryKey: "CFBundleVersion") as? String ?? "?"
    let os = ProcessInfo.processInfo.operatingSystemVersion
    return (["Sprigs \(version) (\(build))", "OS \(os.majorVersion).\(os.minorVersion).\(os.patchVersion)"]
      + events.map(\.rawValue)).joined(separator: "\n")
  }
}
