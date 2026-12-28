import SwiftUI

private extension ChatScope {
  var name: LocalizedStringKey {
    switch self {
    case .all: return "scope_all"
    case .unread: return "scope_unread"
    case .groups: return "scope_groups"
    case .drafts: return "scope_drafts"
    }
  }
  var empty: LocalizedStringKey {
    switch self {
    case .all: return "scope_none"
    case .unread: return "scope_caught_up"
    case .groups: return "scope_no_groups"
    case .drafts: return "scope_no_drafts"
    }
  }
}

@MainActor struct AppleInboxRows: View {
  @ObservedObject var model: ConnectedModel
  let query: String
  let open: (String, String?, NavigationReport.Event) -> Void
  @State private var scope = ChatScope.all
  @State private var expanded = Set<String>()

  var body: some View {
    if !model.ids.isEmpty {
      ScrollView(.horizontal, showsIndicators: false) {
        HStack(spacing: 6) {
          ForEach(ChatScope.allCases, id: \.self) { item in
            Button { scope = item } label: {
              Text(item.name).font(.subheadline.weight(.medium))
                .padding(.horizontal, 12).padding(.vertical, 7)
                .background(scope == item ? Color.accentColor.opacity(0.20) : .secondary.opacity(0.09),
                            in: Capsule())
                .frame(minHeight: 44).contentShape(Rectangle())
            }.buttonStyle(.plain)
              .accessibilityAddTraits(scope == item ? .isSelected : [])
              .accessibilityIdentifier("filter-" + item.rawValue)
          }
        }
      }.listRowInsets(EdgeInsets(top: 0, leading: 12, bottom: 0, trailing: 12))
      let visible = model.inboxChats(scope, query: query, main: String(localized: "Main"))
      if visible.isEmpty && (scope != .all || !query.isEmpty || model.guests != nil) {
        Text(query.isEmpty && model.guests == nil ? scope.empty : "scope_none")
          .foregroundStyle(.secondary)
      }
      ForEach(visible, id: \.self) { id in
        chat(id)
      }
    }
  }

  private func title(_ id: String, _ key: String, _ lines: [Line]) -> String {
    if key == "main" { return String(localized: "Main") }
    if key == "new" { return String(localized: "New topic") }
    return model.label(id, key, lines.last { $0.topic == key }?.title ?? model.views[id]?.direct.last { $0.topic == key }?.title ?? "")
  }
  private func summary(_ id: String, _ lines: [Line], _ last: Line?) -> String {
    if let key = model.draftTopic(id) {
      return [String(localized: "Draft"), title(id, key, lines), model.draft(id, key)].joined(separator: " · ")
    }
    guard let last else { return "" }
    var parts = [String]()
    if last.topic != "main" { parts.append(title(id, last.topic, lines)) }
    if model.group(id) != nil && !last.writer.isEmpty { parts.append(last.writer) }
    if model.waits(id, last) { parts.append(String(localized: "line_waiting")) }
    if last.deliveryUnconfirmed == true { parts.append(String(localized: "mls_uncertain")) }
    if last.body.isEmpty { parts.append(String(localized: "Message recalled")) }
    else if last.isVoice || model.voice(id, last.id)?.cleaned == true {
      parts.append(String(localized: "Voice message"))
    } else {
      parts.append(last.body.hasPrefix("sprigs://relay/") ? String(localized: "Invitation") : last.body)
    }
    return parts.joined(separator: " · ")
  }

  @ViewBuilder private func chat(_ id: String) -> some View {
    let unread = model.unread(id)
    let lines = model.lines(id)
    let last = lines.last { !model.archived(id, $0.topic) }
    let name = model.called(id) ?? String(localized: "Invitation")
    let topics = ["main"] + Set((model.views[id]?.direct ?? []).map(\.topic)).subtracting(["main"]).sorted()
    let show = expanded.contains(id) || !query.isEmpty
    VStack(alignment: .leading, spacing: 4) {
      HStack(spacing: 0) {
        Button { open(id, nil, .tap) } label: {
          HStack(spacing: 10) {
            Portrait(name: name, look: model.face(id), size: 38)
            VStack(alignment: .leading, spacing: 3) {
              HStack {
                Text(verbatim: name).font(.headline).lineLimit(2)
                if model.group(id) != nil { Image(systemName: "person.2").font(.caption) }
                Spacer(minLength: 0)
                if let time = last?.localTime {
                  Text(time, style: Calendar.current.isDateInToday(time) ? .time : .date)
                    .font(.caption2).foregroundStyle(.secondary)
                }
              }
              reason(id)
              let preview = summary(id, lines, last)
              if !preview.isEmpty {
                Text(verbatim: preview).font(.subheadline)
                  .foregroundStyle(model.draftTopic(id) == nil ? Color.secondary : Color.accentColor)
                  .lineLimit(2)
              }
            }
          }.frame(maxWidth: .infinity, minHeight: 50, alignment: .leading).contentShape(Rectangle())
        }.buttonStyle(.plain).accessibilityIdentifier("chat")
          .accessibilityValue(Text(verbatim: unread.isEmpty ? "" : String(unread.count)))
        if let newest = unread.last {
          Button { open(id, newest.topic, .unreadTap) } label: {
            Text(verbatim: String(unread.count)).font(.caption.bold()).monospacedDigit()
              .padding(7).background(Color.accentColor.opacity(0.2), in: Capsule())
              .frame(minWidth: 44, minHeight: 44).contentShape(Rectangle())
          }.buttonStyle(.plain).accessibilityLabel("inbox_catch_up")
            .accessibilityValue(Text(verbatim: name + " · " + String(unread.count)))
            .accessibilityIdentifier("chat-unread")
        }
        if topics.count > 1 && query.isEmpty {
          Button {
            if show { expanded.remove(id) } else { expanded.insert(id) }
          } label: {
            Image(systemName: show ? "chevron.up" : "chevron.down")
              .font(.callout).frame(width: 44, height: 44).contentShape(Rectangle())
          }.buttonStyle(.plain).accessibilityLabel(show ? Text("topics_close") : Text("topics_open"))
            .accessibilityValue(Text(verbatim: name)).accessibilityIdentifier("chat-topics")
        }
      }
      if show && topics.count > 1 {
        ForEach(topics, id: \.self) { topic in
          Button { open(id, topic, .topicTap) } label: {
            HStack {
              if model.archived(id, topic) { Image(systemName: "archivebox") }
              Text(verbatim: title(id, topic, lines)).lineLimit(2)
              Spacer()
              if !model.draft(id, topic).isEmpty { Text("Draft").font(.caption).foregroundStyle(Color.accentColor) }
              if model.muted(id, topic) { Image(systemName: "bell.slash") }
              let count = unread.filter { $0.topic == topic }.count
              if count > 0 { Text(verbatim: String(count)).bold() }
            }.font(.subheadline).padding(.leading, 48).frame(minHeight: 44).contentShape(Rectangle())
          }.buttonStyle(.plain).accessibilityIdentifier("chat-topic")
        }
      }
    }.listRowBackground(model.selected == id ? Color.accentColor.opacity(0.09) : Color.clear)
  }

  @ViewBuilder private func reason(_ id: String) -> some View {
    if !query.isEmpty {
      let found = model.find(id, query, main: String(localized: "Main"))
      if found == .invite {
        Text(verbatim: String(format: String(localized: "source_label"), model.via(id) ?? ""))
          .font(.footnote).foregroundStyle(.secondary)
      } else if found == .note {
        Text("found_note").font(.footnote).foregroundStyle(.secondary)
      } else if found == .voice {
        Text(verbatim: String(format: String(localized: "found_voice"),
             model.spoken(id, query).flatMap { model.voice(id, $0.id)?.words } ?? ""))
          .font(.footnote).foregroundStyle(.secondary).lineLimit(2)
      }
    }
  }
}
