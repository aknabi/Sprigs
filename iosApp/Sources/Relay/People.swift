import Foundation

/// How a contact came to this profile. Local only, like nicknames and notes.
enum ContactSource: String, Sendable { case code, joined, invite, handle }

/// Shows only the guests of one invitation. The label is for the reader. It can be used twice or
/// left blank, so only the ID decides.
struct GuestFilter: Equatable, Sendable {
  let id: String
  let label: String
}

/// Where a search found someone, so the inbox can say why.
enum Found: Equatable, Sendable { case name, topic, invite, note, voice }

/// Everything of the open profile that isn't a chat yet. Only `todo` needs its reader.
struct PendingWork: Equatable, Sendable {
  var review = [Invitation]()
  var messages = 0
  var checks = [String]()
  var groups = [String]()
  /// Contacts who want to change their name or photo.
  var cards = [String]()
  var waiting = [String]()
  var codes = [PresentedCode]()
  var invites = [ContactInvite]()
  /// Past their time here. Each goes by itself once the service confirms that nobody used it.
  var expired = [String]()
  var ended = [ContactInvite]()
  var todo: Int { review.count + messages + checks.count + groups.count + cards.count }
  /// Chats that aren't any yet. The inbox leaves them to this list.
  var unready: Set<String> { Set(checks + groups + waiting + expired + codes.map(\.id)) }
  var isEmpty: Bool {
    todo + waiting.count + codes.count + invites.count + expired.count + ended.count == 0
  }
}
