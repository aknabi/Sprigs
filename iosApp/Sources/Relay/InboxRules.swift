import Foundation

enum ChatScope: String, CaseIterable {
  case all, unread, groups, drafts

  func matches(group: Bool, unread: Bool, draft: Bool) -> Bool {
    switch self {
    case .all: return true
    case .groups: return group
    case .drafts: return draft
    case .unread: return unread
    }
  }
}

@MainActor extension ConnectedModel {
  func inboxChats(_ scope: ChatScope, query: String, main: String) -> [String] {
    let elsewhere = query.isEmpty && guests == nil ? pending.unready : []
    let matches = ids.filter { id in
      if elsewhere.contains(id) && selected != id { return false }
      if let guests, !through(id, guests) { return false }
      guard scope.matches(group: group(id) != nil, unread: !unread(id).isEmpty,
                          draft: draftTopic(id) != nil) else { return false }
      return query.isEmpty || find(id, query, main: main) != nil
    }
    // Preserve the saved order for old conversations with no trustworthy local time.
    return matches.map { id in
      (id, lines(id).last(where: { !archived(id, $0.topic) })?.localTime ?? .distantPast)
    }.sorted { $0.1 > $1.1 }.map { $0.0 }
  }
}
