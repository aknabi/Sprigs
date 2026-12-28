import PhotosUI
import SwiftUI

// The open profile itself: quiet time, the name and photo it shares, and what is stored.

extension ConnectedModel {
  /// The photo a contact shared and this reader accepted.
  func face(_ id: String) -> ProfileLook { ProfileLook(photo: views[id]?.photo) }
}

extension Quiet {
  /// Nil while it isn't quiet.
  func text(_ now: Date = Date()) -> String? {
    guard let end = until(now) else { return nil }
    if end == .distantFuture { return String(localized: "quiet_open") }
    let time =
      end.timeIntervalSince(now) < 86400
      ? end.formatted(date: .omitted, time: .shortened)
      : end.formatted(date: .abbreviated, time: .shortened)
    return String(format: String(localized: "quiet_until"), time)
  }
}

private struct NotSaved: View {
  let shown: Bool
  var body: some View { if shown { Text("not_saved").foregroundStyle(.red) } }
}

// MARK: Quiet time

@MainActor struct QuietForm: View {
  @ObservedObject var model: ConnectedModel
  @State private var editing: Draft?
  @State private var refused = false

  private struct Draft: Identifiable {
    let id = UUID()
    /// What this started from. It may have changed or gone when it is saved.
    let known: QuietPlan?
    var plan: QuietPlan
  }
  // Monday first, like the plans.
  private static func day(_ d: Int, _ symbols: [String]) -> String { symbols[(d + 1) % 7] }
  static func days(_ plan: QuietPlan) -> String {
    if plan.days.count == 7 { return String(localized: "quiet_daily") }
    let names = Calendar.current.shortStandaloneWeekdaySymbols
    return plan.days.sorted().map { day($0, names) }.joined(separator: ", ")
  }
  static func clock(_ minutes: Int) -> String {
    moment(minutes).formatted(date: .omitted, time: .shortened)
  }
  // Any day without a clock change will do. Only the hour and minute count.
  private static func moment(_ minutes: Int) -> Date {
    let day = DateComponents(year: 2024, month: 1, day: 1, hour: minutes / 60, minute: minutes % 60)
    return Calendar.current.date(from: day) ?? Date()
  }
  private func change(_ next: () throws -> Quiet) {
    do {
      try model.setQuiet(next())
      refused = false
    } catch { refused = true }
  }
  private func start(_ name: LocalizedStringKey, _ hours: Int?) -> some View {
    Button(name) { change { model.quiet.start(hours: hours) } }
  }
  var body: some View {
    Form {
      if let draft = editing { editor(draft) } else { overview }
    }
  }
  @ViewBuilder private var overview: some View {
    Section {
      TimelineView(.periodic(from: .now, by: 20)) { context in
        Text(verbatim: model.quiet.text(context.date) ?? String(localized: "quiet_none"))
          .fontWeight(.semibold)
      }
      if model.quiet.until() != nil {
        Button("quiet_end") { change { model.quiet.end() } }
      }
      NotSaved(shown: refused)
    } footer: {
      Text("quiet_info")
    }
    Section("quiet_now") {
      start("quiet_1", 1)
      start("quiet_4", 4)
      start("quiet_12", 12)
      start("quiet_manual", nil)
    }
    Section("quiet_weekly") {
      ForEach(model.quiet.schedule, id: \.self) { plan in
        Button {
          editing = Draft(known: plan, plan: plan)
        } label: {
          VStack(alignment: .leading) {
            Text(verbatim: Self.clock(plan.from) + " – " + Self.clock(plan.to)).fontWeight(.semibold)
            Text(
              verbatim: Self.days(plan) + (plan.on ? "" : " · " + String(localized: "quiet_off"))
            ).font(.footnote).foregroundStyle(.secondary)
          }
        }
      }
      if model.quiet.schedule.count < Quiet.planLimit {
        Button("quiet_add") { editing = Draft(known: nil, plan: QuietPlan(days: Array(0...6))) }
      }
    }
  }
  private func time(_ path: WritableKeyPath<QuietPlan, Int>) -> Binding<Date> {
    Binding(
      get: { Self.moment(editing?.plan[keyPath: path] ?? 0) },
      set: {
        let parts = Calendar.current.dateComponents([.hour, .minute], from: $0)
        editing?.plan[keyPath: path] = (parts.hour ?? 0) * 60 + (parts.minute ?? 0)
      })
  }
  // Nil leaves the time out. One that was changed elsewhere meanwhile stays as it is.
  private func store(_ plan: QuietPlan?, _ known: QuietPlan?) {
    change {
      var plans = model.quiet.schedule
      if let known {
        guard let i = plans.firstIndex(of: known) else { return model.quiet }
        plans.remove(at: i)
        if let plan { plans.insert(plan, at: i) }
      } else if let plan {
        plans.append(plan)
      }
      return try model.quiet.with(plans)
    }
    if !refused { editing = nil }
  }
  @ViewBuilder private func editor(_ draft: Draft) -> some View {
    let plan = draft.plan
    Section {
      DatePicker("quiet_from", selection: time(\.from), displayedComponents: .hourAndMinute)
      DatePicker("quiet_to", selection: time(\.to), displayedComponents: .hourAndMinute)
      Toggle("quiet_on", isOn: Binding(get: { plan.on }, set: { editing?.plan.on = $0 }))
    } footer: {
      if plan.to == plan.from {
        Text("quiet_day_long")
      } else if plan.to < plan.from {
        Text("quiet_next_day")
      }
    }
    Section("quiet_days") {
      let names = Calendar.current.standaloneWeekdaySymbols
      ForEach(0..<7, id: \.self) { d in
        Toggle(
          isOn: Binding(
            get: { plan.days.contains(d) },
            set: { on in
              editing?.plan.days.removeAll { $0 == d }
              if on { editing?.plan.days.append(d) }
            })
        ) { Text(verbatim: Self.day(d, names)) }
      }
    }
    Section {
      Button("Save") { store(plan, draft.known) }.disabled(!plan.valid)
      if let known = draft.known {
        Button("quiet_delete", role: .destructive) { store(nil, known) }
      }
      Button("Cancel") {
        refused = false
        editing = nil
      }
      NotSaved(shown: refused)
    }
  }
}

// MARK: Name and photo

@MainActor struct IdentityForm: View {
  @ObservedObject var model: ConnectedModel
  /// What this editor started from. A choice saved since then stands.
  @State private var was = SharedCard(name: "")
  @State private var name = ""
  @State private var photo: Data?
  @State private var picked: PhotosPickerItem?
  @State private var loading = false
  @State private var bad = false
  @State private var refused = false
  @State private var changed = false
  @State private var sending = false

  private func load() {
    was = model.card
    name = was.name
    photo = was.photo
  }
  private var trimmed: String { name.trimmingCharacters(in: .whitespacesAndNewlines) }
  private func save() {
    do {
      let stored = try model.setIdentity(name, photo, was: was)
      refused = false
      changed = !stored
      load()
      if stored { sending = true }
    } catch { refused = true }
  }
  var body: some View {
    Form {
      Section {
        HStack(spacing: 14) {
          Portrait(name: trimmed, look: ProfileLook(photo: photo), size: 72)
          Text(verbatim: trimmed).font(.title2)
        }
        TextField("identity_name", text: $name)
        PhotosPicker("identity_photo", selection: $picked, matching: .images)
        if photo != nil || loading {
          Button("identity_photo_remove") {
            // Ends the reading of a chosen one, which would otherwise come back.
            picked = nil
            loading = false
            photo = nil
          }
        }
        if bad { Text("look_photo_bad").foregroundStyle(.red) }
      } footer: {
        Text("identity_info")
      }
      Section {
        Button("Save", action: save).disabled(loading || !SharedCard.validName(trimmed))
        if loading { ProgressView() }
        if !trimmed.isEmpty && !SharedCard.validName(trimmed) { Text("identity_bad") }
        if changed { Text("identity_changed") }
        NotSaved(shown: refused)
      }
      Section {
        NavigationLink("identity_send") { SendForm(model: model) }
        NavigationLink("identity_history") { HistoryForm(model: model) }
      }
    }
    .navigationDestination(isPresented: $sending) { SendForm(model: model) }
    .onAppear { if was.name.isEmpty { load() } }
    // Another choice cancels this one, and so does leaving.
    .task(id: picked) {
      guard let picked else { return }
      loading = true
      bad = false
      let data = try? await picked.loadTransferable(type: Data.self)
      let small = await Task.detached {
        data.flatMap {
          LookPhoto.shrink(
            $0, side: 128, limit: SharedCard.photoLimit, qualities: [0.8, 0.6, 0.4, 0.25])
        }
      }.value
      guard !Task.isCancelled else { return }
      if let small, SharedCard.validPhoto(small) { photo = small } else { bad = true }
      loading = false
    }
  }
}

/// Everyone decides separately. Nobody is chosen beforehand.
extension ConnectedModel {
  func sharingStatus(_ id: String) -> String {
    guard let told = told(id) else {
      return String(format: String(localized: "send_known"), nameFor(id))
    }
    let what = told.photo ? String(format: String(localized: "send_with_photo"), told.name) : told.name
    if cardWaits(id) { return String(format: String(localized: "send_waits"), what) }
    let day = told.at.formatted(date: .abbreviated, time: .shortened)
    return String(format: String(localized: "send_sent"), day, what)
  }
}

@MainActor struct SendForm: View {
  @ObservedObject var model: ConnectedModel
  var recipient: String? = nil
  @State private var shown = SharedCard(name: "")
  @State private var chosen = Set<String>()
  @State private var refused = false
  @State private var changed = false

  private var people: [String] {
    model.contacts.filter { recipient == nil || $0 == recipient }
  }
  var body: some View {
    Form {
      Section {
        HStack(spacing: 14) {
          Portrait(name: shown.name, look: ProfileLook(photo: shown.photo), size: 56)
          VStack(alignment: .leading) {
            Text(verbatim: shown.name).font(.title3)
            Text(shown.photo == nil ? "send_no_photo" : "send_photo").font(.footnote)
              .foregroundStyle(.secondary)
          }
        }
      } footer: {
        Text("send_info")
      }
      Section {
        if people.isEmpty { Text("send_nobody") }
        ForEach(people, id: \.self) { id in
          Toggle(
            isOn: Binding(
              get: { chosen.contains(id) },
              set: { if $0 { chosen.insert(id) } else { chosen.remove(id) } })
          ) {
            VStack(alignment: .leading) {
              Text(verbatim: model.called(id) ?? "")
              Text(verbatim: model.sharingStatus(id)).font(.footnote).foregroundStyle(.secondary)
            }
          }
        }
      }
      Section {
        Button {
          do {
            guard chosen.isSubset(of: people) else {
              chosen = []
              changed = true
              return
            }
            changed = try !model.share(chosen, shown)
            refused = false
            shown = model.card
            chosen = []
            Task { await model.poll() }
          } catch { refused = true }
        } label: {
          Text(verbatim: String(format: String(localized: "send_to"), chosen.count))
        }.disabled(chosen.isEmpty || model.deliveryPaused)
        if model.deliveryPaused { Label("service_paused", systemImage: "pause.circle") }
        if changed { Text("send_changed") }
        NotSaved(shown: refused)
      }
    }
    .formStyle(.grouped).navigationTitle("identity_send")
    .onAppear { shown = model.card }
  }
}

@MainActor struct HistoryForm: View {
  @ObservedObject var model: ConnectedModel
  var contact: String? = nil
  @State private var refused = false
  private var entries: [NameChange] {
    guard let contact else { return model.history }
    return model.history.filter { $0.who == contact && ($0.kind == .contact || $0.kind == .contactPhoto) }
  }

  private func words(_ item: NameChange) -> String {
    func format(_ key: String.LocalizationValue, _ parts: CVarArg...) -> String {
      String(format: String(localized: key), arguments: parts)
    }
    let who = item.who.flatMap(model.called) ?? String(localized: "history_gone")
    switch item.kind {
    case .name: return format("history_name", item.from, item.to)
    case .photo: return String(localized: item.photo ? "history_photo" : "history_no_photo")
    case .sent:
      return item.photo
        ? format("history_sent_photo", item.to, item.count)
        : format("history_sent", item.to, item.count)
    case .contact: return who + ": " + item.from + " → " + item.to
    case .contactPhoto:
      return who + ": "
        + String(localized: item.photo ? "history_their_photo" : "history_their_no_photo")
    }
  }
  var body: some View {
    Form {
      Section {
        if entries.isEmpty { Text("history_empty") }
        ForEach(Array(entries.enumerated()), id: \.offset) { _, item in
          VStack(alignment: .leading) {
            Text(verbatim: words(item))
            Text(verbatim: item.at.formatted(date: .abbreviated, time: .shortened)).font(.footnote)
              .foregroundStyle(.secondary)
          }.accessibilityElement(children: .combine)
        }
      } footer: {
        Text("history_info")
      }
      if contact == nil && !entries.isEmpty {
        Button("history_clear", role: .destructive) {
          do { try model.clearHistory() } catch { refused = true }
        }
      }
      NotSaved(shown: refused)
    }
    .formStyle(.grouped).navigationTitle("identity_history")
  }
}

/// A new name or photo shows only after its reader agrees. Neither proves anything.
@MainActor struct CardReview: View {
  @ObservedObject var model: ConnectedModel
  let id: String
  let done: () -> Void
  /// The very card on the screen. A newer one needs a new look.
  @State private var shown: SharedCard?
  @State private var newer = false
  @State private var refused = false

  private func answer(_ use: Bool) {
    guard let card = shown else { return }
    model.action {
      do {
        if try await model.answer(id, card, use: use) {
          done()
        } else if let next = model.views[id]?.offered {
          shown = next
          newer = true
        } else {
          done()
        }
        refused = false
      } catch { refused = true }
    }
  }
  var body: some View {
    let old = model.views[id]
    Form {
      if let card = shown {
        Section {
          if newer { Text("card_newer") }
          HStack(spacing: 14) {
            Portrait(
              name: card.name,
              look: ProfileLook(photo: card.nameOnly == true ? old?.photo : card.photo), size: 72)
            VStack(alignment: .leading) {
              Text(verbatim: card.name).font(.title2)
              if card.name == old?.name {
                Text("card_same").font(.footnote).foregroundStyle(.secondary)
              } else {
                Text(verbatim: String(format: String(localized: "card_until_now"), old?.name ?? ""))
                  .font(.footnote).foregroundStyle(.secondary)
              }
            }
          }
          if card.nameOnly != true, card.photo != old?.photo {
            Text(
              card.photo == nil
                ? LocalizedStringKey("card_photo_gone") : LocalizedStringKey("card_photo_new"))
          }
          if let other = model.sameName(id, card.name) {
            Label {
              Text(
                verbatim: String(
                  format: String(localized: "card_taken"), model.called(other) ?? ""))
            } icon: {
              Image(systemName: "exclamationmark.triangle")
            }
          }
        } footer: {
          Text("card_info")
        }
        Section {
          Button("card_use") { answer(true) }
          Button("card_keep") { answer(false) }
          NotSaved(shown: refused)
        }.disabled(model.busy)
      } else {
        Text("pending_nothing")
      }
    }
    .onAppear { if shown == nil { shown = model.views[id]?.offered } }
  }
}

// MARK: Privacy and storage

/// Read from this profile. Nothing is asked elsewhere.
@MainActor struct PrivacyForm: View {
  @ObservedObject var model: ConnectedModel
  @State private var storage = ConnectedModel.Storage()
  @State private var clearing: Clearing?
  @State private var changed = false
  @State private var refused = false

  private struct Clearing: Identifiable {
    let id: String
    let last: String?
    let count: Int
  }
  private func size(_ bytes: Int) -> String { Int64(bytes).formatted(.byteCount(style: .file)) }
  private var photo: String {
    guard model.card.photo != nil else { return String(localized: "privacy_photo_none") }
    let told = model.contacts.filter { model.told($0)?.photo == true }
    let waits = told.filter { model.cardWaits($0) }.count
    var parts = [String]()
    if told.count > waits {
      parts.append(String(format: String(localized: "privacy_photo_sent"), told.count - waits))
    }
    if waits > 0 { parts.append(String(format: String(localized: "privacy_photo_waits"), waits)) }
    return parts.isEmpty
      ? String(localized: "privacy_photo_unsent") : parts.joined(separator: " · ")
  }
  private func fact(_ name: LocalizedStringKey, _ value: String) -> some View {
    LabeledContent(name) { Text(verbatim: value) }
  }
  var body: some View {
    Form {
      Section {
        fact("identity_name", model.display)
        fact("privacy_photo", photo)
        LabeledContent("privacy_receipts") { Text("privacy_never") }
        NavigationLink("identity_edit") {
          IdentityForm(model: model).formStyle(.grouped).navigationTitle("identity_title")
        }
      } header: {
        Text("privacy_contacts")
      } footer: {
        Text(verbatim: String(format: String(localized: "pending_for"), model.display))
      }
      Section {
        LabeledContent("privacy_alerts") {
          Text(
            AppleDelivery.shared.enabled
              ? LocalizedStringKey("privacy_alerts_on") : LocalizedStringKey("privacy_alerts_off"))
        }
        fact("privacy_open_invites", String(model.offers.count))
      } header: {
        Text("privacy_service")
      } footer: {
        Text(verbatim: String(format: String(localized: "privacy_service_info"), model.serviceOrigin))
      }
      Section {
        LabeledContent("privacy_picture") {
          Text(
            AppleDelivery.shared.look.photo == nil
              ? LocalizedStringKey("privacy_picture_none") : LocalizedStringKey("privacy_picture_own"))
        }
        NavigationLink("identity_history") { HistoryForm(model: model) }
      } header: {
        Text("privacy_here")
      } footer: {
        Text("privacy_here_info")
      }
      Section {
        fact("privacy_total", size(storage.total))
        fact("privacy_people", String(model.contacts.count))
        fact("privacy_blocked", String(model.blocked.count))
        ConnectionChoices()
        ForEach(storage.chats.filter { $0.messages > 0 }.prefix(8), id: \.id) { chat in
          Button {
            changed = false
            clearing = Clearing(
              id: chat.id, last: model.lines(chat.id).last?.id, count: model.lines(chat.id).count)
          } label: {
            VStack(alignment: .leading) {
              Text(verbatim: model.called(chat.id) ?? "")
              Text(
                verbatim: String(
                  format: String(localized: "privacy_chat"), chat.messages, size(chat.bytes))
              ).font(.footnote).foregroundStyle(.secondary)
            }
          }
        }
        if changed { Text("privacy_changed") }
        NotSaved(shown: refused)
        VoiceCleanup(model: model, changed: { storage = model.storage() })
        fact(
          "voice_kept", String(storage.kept) + (storage.kept > 0 ? " · " + size(storage.keptBytes) : ""))
        fact("voice_written", String(storage.written))
        if storage.written > 0 {
          Button("voice_forget_all", role: .destructive) {
            do {
              try model.forgetWords()
              storage = model.storage()
            } catch { refused = true }
          }
        }
      } header: {
        Text("privacy_storage")
      } footer: {
        Text("privacy_files")
      }
    }
    .onAppear { storage = model.storage() }
    .confirmationDialog(
      Text(verbatim: clearing.flatMap { model.called($0.id) } ?? ""),
      isPresented: Binding(get: { clearing != nil }, set: { if !$0 { clearing = nil } }),
      titleVisibility: .visible, presenting: clearing
    ) { item in
      Button("privacy_clear", role: .destructive) {
        model.action {
          do {
            changed = try await !model.clear(item.id, last: item.last, count: item.count)
            refused = false
          } catch { refused = true }
          storage = model.storage()
        }
      }
    } message: { item in
      Text(verbatim: String(format: String(localized: "privacy_clear_info"), item.count))
    }
  }
}
