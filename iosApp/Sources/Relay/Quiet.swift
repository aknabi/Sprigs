import Foundation

/// Days count from Monday as 0. Times are minutes of the day on the local clock.
struct QuietPlan: Codable, Equatable, Hashable, Sendable {
  var days: [Int]
  var from = 22 * 60
  var to = 7 * 60
  var on = true
  var valid: Bool {
    !days.isEmpty && Set(days).count == days.count && days.allSatisfy { (0...6).contains($0) }
      && (0...1439).contains(from) && (0...1439).contains(to)
  }
}

/// Quiet time of one profile. While it lasts nothing alerts: no chat, no topic and no temporary
/// alert. Messages still arrive and count as unread.
struct Quiet: Codable, Equatable, Sendable {
  struct Span: Codable, Equatable, Sendable {
    let since: Date
    let until: Date?
  }
  static let week = 10080
  static let planLimit = 8

  private(set) var plans = [QuietPlan]()
  /// Started by hand. Without an end it lasts until its reader ends it.
  private(set) var timed: Span?
  /// The part of a plan its reader ended early.
  private(set) var skip: Span?

  var schedule: [QuietPlan] { Array(plans.filter(\.valid).prefix(Self.planLimit)) }

  /// The end, `.distantFuture` if it has none, or nil if it isn't quiet.
  func until(_ now: Date = Date(), _ calendar: Calendar = .current) -> Date? {
    var hand: Date?
    // A clock set back ends what was started by hand, rather than prolonging it.
    if let timed, now >= timed.since {
      guard let end = timed.until else { return .distantFuture }
      if now < end { hand = end }
    }
    if hand == nil, let skip, let end = skip.until, now >= skip.since, now < end { return nil }
    return [hand, planned(hand ?? now, calendar)].compactMap { $0 }.max()
  }
  func start(hours: Int?, now: Date = Date()) -> Quiet {
    Quiet(
      plans: schedule,
      timed: Span(since: now, until: hours.map { now.addingTimeInterval(Double($0) * 3600) }))
  }
  /// Ends what was started by hand, and skips the rest of a plan that is running. Where the clock
  /// repeats an hour soon, the same rest isn't started once more.
  func end(_ now: Date = Date(), _ calendar: Calendar = .current) -> Quiet {
    guard var rest = planned(now, calendar) else { return Quiet(plans: schedule) }
    if rest == .distantFuture {
      rest = now.addingTimeInterval(86400)
    } else {
      let from = Self.minute(now)
      let zone = calendar.timeZone
      if let again = Self.shift(from, rest.addingTimeInterval(7200), zone) {
        let repeated = (zone.secondsFromGMT(for: from) - zone.secondsFromGMT(for: again)) / 60
        for m in 0..<max(repeated, 0) {
          if let later = planned(again.addingTimeInterval(Double(m) * 60), calendar) {
            rest = max(rest, later)
            break
          }
        }
      }
    }
    return Quiet(plans: schedule, skip: Span(since: now, until: rest))
  }
  /// A new plan takes effect at once. An earlier "not now" was about the old ones.
  func with(_ next: [QuietPlan]) throws -> Quiet {
    guard next.count <= Self.planLimit, next.allSatisfy(\.valid) else { throw DeviceError.invalid }
    return Quiet(plans: next, timed: timed)
  }

  // The first real minute whose wall clock isn't quiet, also when that clock skips or repeats an
  // hour.
  private func planned(_ now: Date, _ calendar: Calendar) -> Date? {
    let plans = schedule
    var t = Self.minute(now)
    while true {
      let parts = calendar.dateComponents([.weekday, .hour, .minute], from: t)
      guard let weekday = parts.weekday, let hour = parts.hour, let minute = parts.minute else {
        return nil
      }
      let left = Self.left(plans, at: (weekday + 5) % 7 * 1440 + hour * 60 + minute)
      if left < 0 { return .distantFuture }
      if left == 0 { return t > now ? t : nil }
      let next = t.addingTimeInterval(Double(left) * 60)
      t = Self.shift(t, next, calendar.timeZone) ?? next
    }
  }
  private static func minute(_ date: Date) -> Date {
    Date(timeIntervalSince1970: (date.timeIntervalSince1970 / 60).rounded(.down) * 60)
  }
  /// The first minute after `from` with another clock offset, up to `to`.
  private static func shift(_ from: Date, _ to: Date, _ zone: TimeZone) -> Date? {
    var lo = from
    while lo < to {
      var hi = min(lo.addingTimeInterval(86400), to)
      if zone.secondsFromGMT(for: lo) == zone.secondsFromGMT(for: hi) {
        lo = hi
        continue
      }
      while hi.timeIntervalSince(lo) > 60 {
        let mid = minute(lo.addingTimeInterval(hi.timeIntervalSince(lo) / 2))
        if zone.secondsFromGMT(for: mid) == zone.secondsFromGMT(for: lo) { lo = mid } else { hi = mid }
      }
      return hi
    }
    return nil
  }
  /// How many minutes from this one stay quiet. A plan that crosses midnight belongs to the day
  /// it starts on. The same start and end last a whole day. -1 is always.
  static func left(_ plans: [QuietPlan], at minute: Int) -> Int {
    func covered(_ m: Int) -> Int {
      var best = 0
      for p in plans where p.on {
        let length = p.to > p.from ? p.to - p.from : p.to - p.from + 1440
        for d in p.days {
          let since = ((m - d * 1440 - p.from) % week + week) % week
          best = max(best, length - since)
        }
      }
      return best
    }
    var total = 0
    while true {
      let more = covered((minute + total) % week)
      if more == 0 { return total }
      total += more
      if total >= week { return -1 }
    }
  }
}
