import Foundation

/// A visible marker belongs to one exact message. Layout for the previous frame is
/// never evidence that a later arrival has been seen.
struct ThreadReading {
  var visibleEnd: String?

  func canRead(_ newest: String?, active: Bool) -> Bool {
    active && newest != nil && visibleEnd == newest
  }

  func follows(previous: String?, outgoing: Bool, active: Bool) -> Bool {
    outgoing || (active && (previous == nil || previous == visibleEnd))
  }

  static func matches(_ text: String, words: String?, query: String) -> Bool {
    guard !text.isEmpty else { return false }
    let term = query.trimmingCharacters(in: .whitespacesAndNewlines)
    return term.isEmpty || text.localizedStandardContains(term)
      || words?.localizedStandardContains(term) == true
  }
}
