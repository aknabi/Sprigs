import SwiftUI

/// Draws again when an end time passes, so an open screen stops offering a code at its end. The
/// service's last "open" can be older than that.
struct WhileValid<Content: View, Ended: View>: View {
  let until: Date
  @ViewBuilder let content: Content
  @ViewBuilder let ended: Ended
  @State private var over = false
  var body: some View {
    Group { if over || until <= Date() { ended } else { content } }
      .task(id: until) {
        over = false
        while !Task.isCancelled, until > Date() {
          try? await Task.sleep(for: .seconds(min(60, max(0.05, until.timeIntervalSinceNow))))
        }
        if !Task.isCancelled { over = true }
      }
  }
}

private struct WaitingRow: View {
  let title: Text
  let detail: Text
  var face: String?
  var look = ProfileLook()
  let open: () -> Void
  var body: some View {
    Button(action: open) {
      HStack(spacing: 12) {
        if let face { Portrait(name: face, look: look, size: 36) }
        VStack(alignment: .leading) {
          title.fontWeight(.semibold)
          detail.font(.footnote).foregroundStyle(.secondary)
        }
      }
    }
  }
}

extension PendingWork {
  /// What needs the reader, by name where there is one.
  @MainActor func names(_ model: ConnectedModel) -> [String] {
    review.map { _ in String(localized: "review_invite") }
      + (checks + groups + cards).compactMap(model.called)
      + (messages > 0 ? [String(localized: "first_contacts")] : [])
  }
}

/// One list for everything of this profile that isn't a chat yet.
@MainActor struct PendingForm: View {
  @ObservedObject var model: ConnectedModel
  let close: () -> Void
  let review: (Invitation) -> Void
  let invite: (String) -> Void
  let requests: () -> Void
  let card: (String) -> Void

  private func open(_ id: String) {
    model.selected = id
    close()
  }
  private func contact(_ id: String, _ detail: LocalizedStringKey) -> some View {
    WaitingRow(
      title: model.called(id).map { Text(verbatim: $0) } ?? Text("pending_sent"),
      detail: Text(detail), face: model.called(id), open: { open(id) })
  }
  var body: some View {
    let work = model.pending
    Form {
      Section {
        if work.todo == 0 { Text("pending_nothing") }
        if work.messages > 0 {
          WaitingRow(
            title: Text("first_contacts") + Text(verbatim: " · " + String(work.messages)),
            detail: Text("pending_handle"), open: requests)
        }
        ForEach(work.review, id: \.code) { item in
          WaitingRow(
            title: Text("review_invite"), detail: Text("pending_review"), open: { review(item) })
        }
        ForEach(work.checks, id: \.self) { contact($0, "pending_check") }
        ForEach(work.groups, id: \.self) { contact($0, "pending_group") }
        ForEach(work.cards, id: \.self) { id in
          WaitingRow(
            title: Text(verbatim: model.called(id) ?? ""), detail: Text("pending_card"),
            face: model.called(id), look: model.face(id), open: { card(id) })
        }
      } header: {
        Text("pending_todo")
      } footer: {
        Text(verbatim: String(format: String(localized: "pending_for"), model.display))
      }
      if !work.waiting.isEmpty {
        Section("pending_waiting") {
          ForEach(work.waiting, id: \.self) {
            contact($0, model.called($0) == nil ? "pending_answer" : "pending_accepted")
          }
        }
      }
      if !work.codes.isEmpty || !work.invites.isEmpty {
        Section("invites_active") {
          ForEach(work.codes, id: \.id) { code in
            WaitingRow(
              title: Text("one_time_code"), detail: Text(verbatim: code.limits),
              open: { open(code.id) })
          }
          ForEach(work.invites) { item in inviteRow(item) }
        }
      }
      if !work.expired.isEmpty || !work.ended.isEmpty {
        Section("invites_ended") {
          ForEach(work.expired, id: \.self) { id in
            WaitingRow(
              title: Text("one_time_code"), detail: Text("pending_expired"), open: { open(id) })
          }
          ForEach(work.ended) { item in inviteRow(item) }
        }
      }
    }
  }
  private func inviteRow(_ item: ContactInvite) -> some View {
    WaitingRow(
      title: item.label.isEmpty ? Text("invite_unlabelled") : Text(verbatim: item.label),
      detail: Text(verbatim: item.summary), open: { invite(item.id) })
  }
}

extension ContactInvite {
  var summary: String {
    switch state {
    case "creating": return String(localized: "invite_unconfirmed")
    case "open" where until > Date():
      let count = String(format: String(localized: "invite_used"), used, uses)
      let end = until.formatted(date: .abbreviated, time: .shortened)
      return count + " · " + String(format: String(localized: "invite_until"), end)
    case "used": return String(localized: "invite_full")
    case "revoked": return String(localized: "invite_revoked")
    default: return String(localized: "invite_expired")
    }
  }
}

/// Explain the scope before somebody needs the destructive controls.
struct ConnectionChoices: View {
  var body: some View {
    DisclosureGroup("contact_choices") {
      Text("contact_mute_explained")
      Text("contact_delete_explained")
      Text("contact_remove_explained")
      Text("contact_block_explained")
    }
  }
}

/// What this profile knows about a contact. All of it stays on this device.
@MainActor struct ContactSheet: View {
  @ObservedObject var model: ConnectedModel
  let id: String
  @State private var reconnecting: String?
  @State private var nick = ""
  @State private var note = ""
  @State private var refused = false
  @State private var loaded = false
  @Environment(\.dismiss) private var dismiss

  private var name: String { model.views[id]?.name ?? "" }
  private var through: Text {
    switch model.source(id) {
    case .code: return Text("source_code")
    case .joined: return Text("source_joined")
    case .handle: return Text("source_handle")
    case .invite:
      guard let via = model.via(id), !via.isEmpty else { return Text("source_invite") }
      return Text(verbatim: String(format: String(localized: "source_label"), via))
    case nil: return Text("contact_unknown")
    }
  }
  private func moment(_ date: Date) -> String {
    date.formatted(date: .abbreviated, time: .shortened)
  }
  var body: some View {
    NavigationStack {
      Form {
        Section {
          HStack(spacing: 14) {
            Portrait(name: model.called(id) ?? "", look: model.face(id), size: 56)
            VStack(alignment: .leading) {
              Text(verbatim: model.called(id) ?? "").font(.title2)
              if !model.nick(id).isEmpty {
                Text(verbatim: String(format: String(localized: "contact_calls"), name))
                  .font(.footnote).foregroundStyle(.secondary)
              }
            }
          }
          if model.views[id]?.offered != nil {
            NavigationLink("card_review") {
              CardReview(model: model, id: id, done: { dismiss() }).formStyle(.grouped)
                .navigationTitle("card_title")
            }
          }
          NavigationLink("contact_card_history") {
            HistoryForm(model: model, contact: id)
          }
          LabeledContent("contact_added") {
            if let date = model.added(id) {
              Text(verbatim: moment(date))
            } else {
              Text("contact_unknown")
            }
          }
          LabeledContent("contact_through") { through }
          LabeledContent("safety_code") {
            if let date = model.approvedAt(id) {
              Text(verbatim: String(format: String(localized: "contact_accepted"), moment(date)))
            } else {
              Text("contact_accepted_once")
            }
          }
          if let code = model.views[id]?.fingerprint {
            DisclosureGroup("show_safety_code") {
              Text(verbatim: code).font(.system(.body, design: .monospaced)).textSelection(.enabled)
            }
          }
          if let filter = model.inviteID(id).map({ GuestFilter(id: $0, label: model.via(id) ?? "") }),
            model.guestCount(filter) > 1
          {
            Button {
              model.guests = filter
              model.selected = nil
              dismiss()
            } label: {
              Text(
                verbatim: String(
                  format: String(localized: "contact_same"), model.guestCount(filter)))
            }
          }
        }
        if model.contacts.contains(id) {
          Section {
            Text(verbatim: model.sharingStatus(id))
            NavigationLink("contact_card_preview") {
              SendForm(model: model, recipient: id)
            }
          } header: {
            Text("contact_card_title")
          } footer: {
            Text("contact_card_info")
          }
        }
        Section {
          TextField(text: $nick, prompt: Text(verbatim: name)) { Text("nick") }
          // A reusable invitation's label can describe an entire group, not a person.
          if nick.isEmpty, model.nick(id).isEmpty,
            let source = model.inviteID(id),
            let invite = model.invites.first(where: { $0.id == source && $0.uses == 1 }),
            !invite.label.isEmpty, invite.label != name, invite.label == model.via(id)
          {
            Button {
              nick = invite.label
            } label: {
              Text(verbatim: String(format: String(localized: "contact_use_invite"), invite.label))
            }
          }
        } header: {
          Text("contact_private")
        } footer: {
          Text("nick_hint")
        }
        Section {
          TextField("note", text: $note, axis: .vertical).lineLimit(4...12)
        } footer: {
          Text("note_hint")
        }
        if refused { Text("not_saved").foregroundStyle(.red) }
        Section { ConnectionChoices() }
        if model.views[id]?.approved == true, model.views[id]?.identity != nil {
          Section {
            DisclosureGroup("repair_title") {
              Text("repair_hint")
              if let reconnecting {
                if let offer = model.offers.first(where: { $0.id == reconnecting }) {
                  WhileValid(until: offer.until) {
                    InviteCode(origin: model.serviceOrigin, code: offer.code, name: model.display, until: offer.until)
                  } ended: { Text("pending_expired") }
                } else {
                  Text("repair_pending")
                }
              } else {
                Button("repair_create") {
                  model.action { reconnecting = try await model.reconnectOffer(id) }
                }.disabled(model.busy || model.deliveryPaused)
                if model.failed { Text("not_saved").foregroundStyle(.red) }
              }
            }
          }
        }
      }
      .formStyle(.grouped)
      .navigationTitle("contact_details")
      .toolbar {
        ToolbarItem(placement: .cancellationAction) { Button("Cancel") { dismiss() } }
        ToolbarItem(placement: .confirmationAction) {
          Button("Save") {
            // Nothing changes unless it was stored, and the text stays here to try again.
            do {
              try model.describe(id, nick: nick, note: note)
              dismiss()
            } catch { refused = true }
          }.disabled(note.utf16.count > 2000 || nick.utf16.count > ConnectedModel.nickLimit)
        }
      }
    }
    .frame(minWidth: 320, minHeight: 440)
    .onAppear {
      // Return from card preview or history without replacing an unfinished edit.
      guard !loaded else { return }
      loaded = true
      nick = model.nick(id)
      note = model.note(id)
    }
  }
}
