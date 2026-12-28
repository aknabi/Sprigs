import SwiftUI

private struct EndOfTopic: PreferenceKey {
  static var defaultValue: String? { nil }
  static func reduce(value: inout String?, nextValue: () -> String?) {
    if let next = nextValue() { value = next }
  }
}

@MainActor struct TopicHistory<Row: View>: View {
  let lines: [Line]
  let active: Bool
  let unread: Int
  let target: String?
  let read: (String) -> Void
  let bubble: (Line) -> Row
  @Namespace private var viewport
  @State private var position = ThreadReading()
  @State private var entered = false

  private func advance() {
    if let last = lines.last, unread > 0, position.canRead(last.id, active: active) {
      read(last.id)
    }
  }

  var body: some View {
    GeometryReader { bounds in
      ScrollViewReader { scroll in
        ScrollView {
          LazyVStack(spacing: 10) {
            ForEach(lines) { line in
              bubble(line)
                .background {
                  // LazyVStack can construct offscreen rows. Measure the actual bottom of the
                  // newest bubble in this viewport, including after keyboard or text-size changes.
                  if line.id == lines.last?.id {
                    GeometryReader { item in
                      let bottom = item.frame(in: .named(viewport)).maxY
                      Color.clear.preference(
                        key: EndOfTopic.self,
                        value: bottom > 0 && bottom <= bounds.size.height + 1 ? line.id : nil)
                    }
                  }
                }
                .id(line.id)
            }
          }
        }
        .coordinateSpace(name: viewport)
        .onPreferenceChange(EndOfTopic.self) { visible in
          position.visibleEnd = visible
          advance()
        }
        .onChange(of: active) { _, _ in advance() }
        .onChange(of: unread) { _, _ in advance() }
        .onChange(of: lines.last?.id, initial: true) { previous, current in
          guard let last = lines.last else { return }
          if !entered {
            entered = true
            if let target, lines.contains(where: { $0.id == target }) {
              scroll.scrollTo(target, anchor: .center)
            } else {
              scroll.scrollTo(last.id, anchor: .bottom)
            }
          } else if previous != current,
            previous == nil || lines.contains(where: { $0.id == previous }),
            position.follows(previous: previous, outgoing: last.outgoing, active: active)
          {
            scroll.scrollTo(last.id, anchor: .bottom)
          }
        }
        .overlay(alignment: .bottom) {
          if let newest = lines.last, position.visibleEnd != newest.id {
            Button {
              scroll.scrollTo(newest.id, anchor: .bottom)
            } label: {
              Label {
                HStack(spacing: 6) {
                  Text("thread_latest")
                  if unread > 0 {
                    Text(verbatim: String(format: String(localized: "thread_unread"), unread))
                  }
                }
              } icon: {
                Image(systemName: "arrow.down")
              }
            }
            .buttonStyle(.borderedProminent).buttonBorderShape(.capsule)
            .accessibilityIdentifier("thread-latest")
            .padding(.bottom, 6)
          }
        }
      }
    }
  }
}

/// Search has its own navigation and scroll state. Even inspecting a result in context
/// neither advances the reader's position nor fetches files that happen to match by name.
@MainActor struct TopicSearch: View {
  @ObservedObject var model: ConnectedModel
  let id: String
  let topic: String
  @Environment(\.dismiss) private var dismiss
  @State private var query = ""
  private var rows: [Line] { model.lines(id).filter { $0.topic == topic } }
  private func words(_ line: Line) -> String? {
    guard !line.body.isEmpty, line.isVoice else { return nil }
    return model.voice(id, line.id)?.words
  }
  private func summary(_ line: Line) -> some View {
    VStack(alignment: .leading, spacing: 4) {
      HStack {
        if line.outgoing {
          Text("thread_me").bold()
        } else if !line.writer.isEmpty {
          Text(verbatim: line.writer).bold()
        }
        if let time = line.localTime { Text(time, style: .time).foregroundStyle(.secondary) }
      }.font(.caption)
      if line.body.isEmpty {
        Text("Message recalled").foregroundStyle(.secondary)
      } else {
        Text(verbatim: words(line) ?? line.body)
      }
    }
  }
  var body: some View {
    let matches = rows.reversed().filter {
      ThreadReading.matches($0.body, words: words($0), query: query)
    }
    NavigationStack {
      List(matches) { line in
        NavigationLink(value: line.id) { summary(line).lineLimit(3) }
      }
      .overlay {
        if matches.isEmpty { Text("thread_no_matches").foregroundStyle(.secondary) }
      }
      .navigationTitle("thread_search")
      .searchable(text: $query, prompt: Text("thread_search"))
      .toolbar { Button("Done") { dismiss() } }
      .navigationDestination(for: String.self) { selected in
        ScrollViewReader { reader in
          List(rows) { line in
            summary(line)
              .listRowBackground(
                line.id == selected ? Color.accentColor.opacity(0.18) : Color.clear
              )
              .id(line.id)
          }
          .onAppear { reader.scrollTo(selected, anchor: .center) }
          .navigationTitle("thread_context")
          .toolbar { Button("Done") { dismiss() } }
        }
      }
    }
    #if os(macOS)
      .frame(minWidth: 420, minHeight: 420)
    #endif
  }
}
