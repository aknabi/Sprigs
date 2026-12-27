import SwiftUI

enum HandlePage: String, Identifiable {
  case manage, find, requests
  var id: String { rawValue }
  var title: LocalizedStringKey {
    switch self {
    case .manage: return "my_handle"
    case .find: return "find_handle"
    case .requests: return "first_contacts"
    }
  }
}

extension HandleMode {
  fileprivate var title: LocalizedStringKey {
    switch self {
    case .closed: return "handle_closed"
    case .requests: return "handle_requests"
    case .public: return "handle_public"
    }
  }
  fileprivate var explanation: LocalizedStringKey {
    switch self {
    case .closed: return "handle_closed_help"
    case .requests: return "handle_requests_help"
    case .public: return "handle_public_help"
    }
  }
}

@MainActor struct HandleSheet: View {
  @ObservedObject var model: ConnectedModel
  let directory: HandleDirectory
  let page: HandlePage
  @Environment(\.dismiss) private var dismiss
  @State private var data: HandleInbox?
  @State private var mode = HandleMode.closed
  @State private var name = ""
  @State private var found: HandleMatch?
  @State private var text = ""
  @State private var replyingTo: String?
  @State private var blocking: HandleRequest?
  @State private var busy = false
  @State private var error: LocalizedStringKey?
  @State private var confirmation: LocalizedStringKey?
  @State private var sent = false

  private func run(_ action: @escaping @MainActor () async throws -> Void) {
    guard !busy else { return }
    busy = true
    error = nil
    confirmation = nil
    Task {
      defer { busy = false }
      do { try await action() } catch let issue as HandleIssue {
        switch issue {
        case .invalid: self.error = "handle_bad"
        case .changed:
          found = nil
          self.error = "handle_changed"
        case .refused:
          found = nil
          self.error = "handle_review"
        case .pending: self.error = "handle_pending"
        case .cleanup: self.error = "handle_cleanup"
        case .unavailable: self.error = "handle_unavailable"
        case .missing: self.error = "handle_missing"
        case .conflict: self.error = "handle_conflict"
        case .limited: self.error = "handle_limited"
        }
      } catch {
        self.error = "Check the service and try again."
      }
    }
  }

  private func refresh() async throws {
    if page == .find { found = nil }
    let next = try await directory.inbox()
    if let replyingTo, !next.notes.contains(where: { $0.id == replyingTo }) {
      self.replyingTo = nil
      text = ""
    }
    data = next
    model.firstContacts = next.notes.count
    mode = next.mine?.mode ?? .closed
    if let card = next.mine, page == .manage { name = card.name }
  }

  var body: some View {
    NavigationStack {
      Form {
        Section { Text(model.serviceOrigin).font(.footnote).foregroundStyle(.secondary) }
        if let data {
          if !data.live { Text("handle_unavailable") }
          switch page {
          case .manage: manage(data).disabled(!data.live)
          case .find: find(data).disabled(!data.live)
          case .requests: requests(data)
          }
        }
        if let confirmation { Text(confirmation).foregroundStyle(.secondary) }
        if page == .requests || data?.live != true || error != nil {
          Button("handle_refresh") { run { try await refresh() } }
        }
      }
      .formStyle(.grouped)
      .disabled(busy)
      .safeAreaInset(edge: .bottom) {
        if let error { Text(error).font(.callout).padding().background(.regularMaterial) }
        if busy { ProgressView().padding() }
      }
      .navigationTitle(page.title)
      .toolbar {
        ToolbarItem(placement: .confirmationAction) {
          Button("Done") { dismiss() }.disabled(busy)
        }
      }
      .confirmationDialog(
        "handle_block",
        isPresented: Binding(
          get: { blocking != nil }, set: { if !$0 { blocking = nil } }
        ), presenting: blocking
      ) { item in
        Button("handle_block", role: .destructive) {
          run {
            try await directory.dismiss(item, block: true)
            try await refresh()
          }
        }
        Button("Cancel", role: .cancel) {}
      } message: { _ in
        Text("handle_confirm")
      }
    }
    .frame(minWidth: 300, minHeight: 360)
    .interactiveDismissDisabled(busy)
    .onAppear {
      model.viewingHandles = true
      run { try await refresh() }
    }
  }

  private var field: some View {
    TextField("handle_field", text: $name, prompt: Text(verbatim: "@petra"))
      .autocorrectionDisabled()
      #if os(iOS)
        .textInputAutocapitalization(.never)
      #endif
      .onChange(of: name) { _, _ in
        found = nil
        text = ""
        confirmation = nil
      }
  }
  private var message: some View {
    VStack(alignment: .trailing) {
      TextField("handle_note", text: $text, axis: .vertical).lineLimit(2...5)
      Text(verbatim: "\(text.utf16.count) / 360").font(.caption).foregroundStyle(.secondary)
    }
  }
  private var invalidText: Bool {
    text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty || text.utf16.count > 360
      || text.utf8.count > 1200
  }

  @ViewBuilder private func manage(_ data: HandleInbox) -> some View {
    Section {
      if let mine = data.mine {
        ShareLink(item: "@" + mine.name) {
          Label("@" + mine.name, systemImage: "square.and.arrow.up")
        }
      } else {
        field
        Text("handle_rules").font(.footnote)
        Text("handle_permanent").font(.footnote)
      }
    } footer: {
      if data.shared { Text("handle_scope_shared") } else { Text("handle_scope_local") }
    }
    Section {
      Picker("handle_who", selection: $mode) {
        ForEach(HandleMode.allCases, id: \.self) { value in Text(value.title).tag(value) }
      }.pickerStyle(.inline)
    } footer: {
      Text(mode.explanation)
    }
    Button(
      data.mine == nil ? LocalizedStringKey("handle_claim") : LocalizedStringKey("handle_save")
    ) {
      run {
        try await directory.claim(name, mode: mode, expected: data)
        try await refresh()
        confirmation = "handle_saved"
      }
    }.disabled((try? normalizeHandle(name)) == nil || mode == data.mine?.mode)
  }

  @ViewBuilder private func find(_ data: HandleInbox) -> some View {
    if sent {
      Text("handle_sent")
      Button("handle_again") {
        name = ""
        found = nil
        sent = false
        text = ""
      }
    } else {
      Section {
        field
        if found == nil {
          Button("handle_find") { run { found = try await directory.find(name) } }
            .disabled((try? normalizeHandle(name)) == nil)
        }
      } footer: {
        if data.shared { Text("find_shared") } else { Text("find_local") }
        Text("handle_explain")
      }
      if let found {
        let card = found.card
        Section {
          Text(verbatim: "@" + card.name).font(.headline)
          if let origin = found.homeOrigin { Text(verbatim: origin).font(.footnote) }
          if found.sameRelay {
            Text("reach_same")
          } else if found.federated {
            Text("reach_federated")
          } else {
            Text("reach_other")
          }
          if card.mode == .public { message } else { Text("handle_requests_help") }
          Text("handle_identity").font(.footnote)
          Button(
            card.mode == .public
              ? LocalizedStringKey("handle_send_note") : LocalizedStringKey("handle_send")
          ) {
            run {
              try await directory.send(to: card, text: card.mode == .public ? text : "")
              text = ""
              sent = true
            }
          }.disabled(card.mode == .public && invalidText)
        }
      }
    }
  }

  @ViewBuilder private func requests(_ data: HandleInbox) -> some View {
    if data.notes.isEmpty { Text("handle_empty") } else { Text("handle_consent").font(.footnote) }
    ForEach(data.notes) { item in
      Section {
        if item.verified {
          if item.isReply {
            Text("handle_answer").font(.caption)
          } else {
            Text("handle_from").font(.caption)
          }
          Text(verbatim: item.name).font(.headline)
          if !item.text.isEmpty { Text(verbatim: item.text) }
          if !item.isReply && !item.canInvite { Text("reach_other").font(.footnote) }
          if let pending = item.pending {
            Button(
              pending == .cleanup
                ? LocalizedStringKey("handle_finish") : LocalizedStringKey("handle_retry")
            ) {
              run {
                try await model.answer(item, .retry)
                try await refresh()
                confirmation = "handle_reply_sent"
              }
            }.disabled(!data.live)
          } else if item.hasInvitation {
            Button("handle_accept") {
              run {
                try await model.acceptInvitation(item)
                try await refresh()
                dismiss()
              }
            }.disabled(!data.live)
          } else if !item.isReply {
            if replyingTo == item.id {
              message
              Button("handle_reply") {
                run {
                  try await model.answer(item, .message(text))
                  replyingTo = nil
                  text = ""
                  try await refresh()
                  confirmation = "handle_reply_sent"
                }
              }.disabled(!data.live || invalidText)
              Button("Cancel") {
                replyingTo = nil
                text = ""
              }
            } else {
              Button("handle_reply") {
                replyingTo = item.id
                text = ""
              }
              .disabled(!data.live || replyingTo != nil)
              if item.canInvite {
                Button("handle_invite") {
                  run {
                    try await model.answer(item, .invite)
                    try await refresh()
                    dismiss()
                  }
                }.disabled(!data.live)
              }
            }
          }
        } else {
          Text("handle_invalid")
        }
        Button("handle_dismiss") {
          run {
            try await directory.dismiss(item)
            try await refresh()
          }
        }
        Button("handle_block", role: .destructive) { blocking = item }
      }
    }
  }
}
