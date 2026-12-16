import Foundation

// Local to the running app. A longer wall-clock interval can never extend a grant.
struct AlertWindows {
  private struct Topic: Hashable {
    let chat: String
    let topic: String
  }

  private struct Window {
    let start: Date
    let end: Date
    let deadline: ContinuousClock.Instant
  }

  private var windows = [Topic: Window]()
  private(set) var cancellation: UInt64 = 0

  func until(
    _ chat: String, _ topic: String, now: Date = Date(), elapsed: ContinuousClock.Instant = .now
  ) -> Date? {
    guard let window = windows[Topic(chat: chat, topic: topic)],
      now >= window.start, now < window.end, elapsed < window.deadline
    else { return nil }
    return window.end
  }

  mutating func change(
    _ chat: String, _ topic: String, hours: Int, now: Date = Date(),
    elapsed: ContinuousClock.Instant = .now
  ) {
    let key = Topic(chat: chat, topic: topic)
    if hours == 0 {
      windows[key] = nil
      cancellation &+= 1
      return
    }
    guard [1, 4, 12, 24].contains(hours) else { return }
    let duration = hours * 3600
    windows[key] = Window(
      start: now, end: now.addingTimeInterval(Double(duration)),
      deadline: elapsed.advanced(by: .seconds(duration)))
  }

  mutating func stop() {
    windows.removeAll()
    cancellation &+= 1
  }
}
