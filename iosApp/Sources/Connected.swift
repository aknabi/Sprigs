import LocalAuthentication
import SwiftUI
#if os(iOS)
  import UIKit
#elseif os(macOS)
  import AppKit
#endif

@MainActor struct PrivateInbox: View {
  @Environment(\.scenePhase) private var phase
  @AppStorage("appLock") private var enabled = false
  @State private var authorized = false
  @State private var model: ConnectedModel?
  @State private var prompt: LAContext?
  @State private var denied = false
  @ObservedObject private var delivery = AppleDelivery.shared
  private func authenticate(change: Bool = false) {
    guard prompt == nil else { return }
    let context = LAContext()
    prompt = context
    Task {
      let success =
        (try? await context.evaluatePolicy(
          .deviceOwnerAuthentication, localizedReason: String(localized: "Unlock your inbox")))
        == true
      guard prompt === context else { return }
      prompt = nil
      denied = !success
      if success {
        if change { enabled.toggle() }
        authorized = true
        model = AppleDelivery.shared.model()
      }
    }
  }
  var body: some View {
    Group {
      if let model, !enabled || authorized {
        ConnectedInbox(
          lockEnabled: enabled, changeLock: { authenticate(change: true) }, model: model
        )
        .id(delivery.revision)
        .privacySensitive()
      } else {
        VStack {
          Image(systemName: "lock.fill")
          Button("Unlock your inbox") { authenticate() }.disabled(prompt != nil)
          Button("End temporary alerts") { AppleDelivery.shared.stop() }
        }
      }
    }.overlay {
      let same = UserDefaults.standard.integer(forKey: "nav") == 4
      if same || phase != .active {
        Rectangle().fill(.background).ignoresSafeArea().overlay(Image(systemName: "lock.fill"))
          .opacity(phase == .active ? 0 : 1).allowsHitTesting(phase != .active)
      }
    }
    .onOpenURL { delivery.open($0) }
    .onContinueUserActivity(NSUserActivityTypeBrowsingWeb) { activity in
      if let url = activity.webpageURL { delivery.open(url) }
    }
    .onChange(of: delivery.revision) { _, _ in
      // A recording never follows its reader to another profile.
      VoiceRecorder.shared.leave(locked: true)
      VoicePlayer.shared.stop()
      // Each profile is a separate model. Never show one before unlocking.
      model = !enabled || authorized ? delivery.model() : nil
    }
    .onChange(of: phase, initial: true) { old, value in
      #if os(iOS)
        // Not after Control Center or an alert. The app never went away then.
        if old == .background, value != .background { model?.comeBack() }
      #endif
      if value == .background {
        prompt?.invalidate()
        prompt = nil
        authorized = false
        VoiceRecorder.shared.leave(locked: enabled)
        model?.leave()
        model?.endPresentation()
      } else if value == .active && !enabled && model == nil {
        model = AppleDelivery.shared.model()
      }
    }
    .alert("Authentication failed", isPresented: $denied) { Button("Done") {} }
  }
}
@MainActor struct ConnectedInbox: View {
  let lockEnabled: Bool
  let changeLock: () -> Void
  @ObservedObject var model: ConnectedModel
  @Environment(\.scenePhase) private var phase
  @State private var name = ""
  @State private var relay: String = {
    let host = Bundle.main.object(forInfoDictionaryKey: "SprigsRelayHost") as? String ?? ""
    return host.isEmpty ? "http://127.0.0.1:8789" : "https://" + host
  }()
  @State private var query = ""
  @State private var ticket = ""
  @State private var method = ""
  @State private var address = ""
  @State private var proof = ""
  @State private var handlePage: HandlePage?
  @State private var findAfterDismiss = false
  @State private var add = false
  @State private var makingGroup = false
  @State private var secureGroup = MLSDelivery.available
  @State private var directOnly = false
  @State private var groupTitle = ""
  @State private var participants = Set<String>()
  @State private var credits = false
  @State private var showService = false
  @State private var code = ""
  @State private var page: InvitePage?
  @State private var pageAfterDismiss: InvitePage?
  @State private var requestsAfter = false
  /// Something lies over the open chat, so nothing in it counts as read.
  private var covered: Bool {
    page != nil || add || handlePage != nil || showService || credits
  }
  // DIAGNOSTIC, never to be merged. Which part of the split view goes dead, and what revives it.
  private var nav: Int { UserDefaults.standard.integer(forKey: "nav") }
  @State private var column = NavigationSplitViewColumn.sidebar
  @State private var resets = 0
  private var split: NavigationSplitView<some View, EmptyView, some View> {
    nav == 2 || nav == 5
      ? NavigationSplitView(preferredCompactColumn: $column, sidebar: { side }, detail: { det })
      : NavigationSplitView(sidebar: { side }, detail: { det })
  }
  @ViewBuilder private var side: some View {
          List(selection: $model.selected) {
            OwnProfile(name: model.display, quiet: model.quiet) { page = .profiles }
            let work = model.pending
            if !work.isEmpty {
              Button {
                page = .pending
              } label: {
                Label {
                  VStack(alignment: .leading) {
                    Text("pending_title")
                    // Who or what waits for the reader, as this row stands for all of it.
                    let names = work.names(model)
                    if !names.isEmpty {
                      Text(
                        verbatim: names.prefix(2).joined(separator: ", ")
                          + (names.count > 2 ? " +" + String(names.count - 2) : "")
                      ).font(.footnote).foregroundStyle(.secondary).lineLimit(1)
                    }
                  }
                } icon: {
                  Image(systemName: "tray.full")
                }
              }.badge(work.todo)
            }
            if let filter = model.guests {
              Button {
                model.guests = nil
              } label: {
                Label {
                  Text(
                    verbatim: String(
                      format: String(localized: "guests_only"),
                      filter.label.isEmpty ? String(localized: "source_invite") : filter.label))
                } icon: {
                  Image(systemName: "line.3.horizontal.decrease.circle")
                }
              }
            }
            // Pending has them, with what each one needs. One that is open stays selected here.
            let elsewhere =
              query.isEmpty && model.guests == nil
              ? work.unready.subtracting([model.selected].compactMap { $0 }) : []
            ForEach(
              model.ids.filter { id in
                if elsewhere.contains(id) { return false }
                if let filter = model.guests, !model.through(id, filter) { return false }
                return query.isEmpty
                  || model.find(id, query, main: String(localized: "Main")) != nil
              }, id: \.self
            ) { id in
              Group {
                if nav == 3 || nav == 6 {
                  Button { model.selected = id } label: { line(id) }.tag(id)
                } else {
                  NavigationLink(value: id) { line(id) }
                }
              }.badge(model.unread(id).count)
                .accessibilityIdentifier("chat")
            }
          }
          // Only the list. Its search, the open chat's column and every sheet stay.
          .id(nav >= 5 ? 0 : nav == 1 ? resets : model.returns)
          .navigationTitle("Inbox")
            .searchable(text: $query, prompt: "Search chats and topics")
            .toolbar {
              Menu {
                NotificationMenu()
                Button("Delivery service") { showService = true }
                Button("my_handle") { handlePage = .manage }
                Button("first_contacts") { handlePage = .requests }
                Button("invites") { page = .invites }
                Button("profiles") { page = .profiles }
                Button("identity_title") { page = .identity }
                Button("quiet_title") { page = .quiet }
                Button("privacy_title") { page = .privacy }
                if lockEnabled {
                  Button("Turn off app lock", action: changeLock)
                } else {
                  Button("Turn on app lock", action: changeLock)
                }
                if !model.blocked.isEmpty {
                  Menu("Unblock contact") {
                    ForEach(model.blocked.keys.sorted(), id: \.self) { key in
                      Button(model.blocked[key] ?? "") { model.action { try model.unblock(key) } }
                    }
                  }
                }
                Button("Licenses and credits") { credits = true }
              } label: {
                Label("my_handle", systemImage: "person.crop.circle")
              }
              Button {
                add = true
              } label: {
                Image(systemName: "plus")
              }
            }
            .overlay {
              if model.ids.isEmpty && model.firstContacts == 0 {
                Button("Connect with someone") { add = true }
              }
            }
  }
  @ViewBuilder private var det: some View {
          if let id = model.selected {
            AppleConversation(
              model: model, id: id, covered: covered,
              sought: model.find(id, query, main: String(localized: "Main")) == .voice
                ? model.spoken(id, query) : nil
            ).id(id)
          } else {
            Text("Choose a conversation")
          }
  }
  @ViewBuilder private func line(_ id: String) -> some View {
                HStack {
                  Portrait(name: model.called(id) ?? "+", look: model.face(id), size: 38)
                  VStack(alignment: .leading) {
                    Text(model.called(id) ?? String(localized: "Invitation"))
                    // Say why someone was found if neither name shows it.
                    let found =
                      query.isEmpty
                      ? nil : model.find(id, query, main: String(localized: "Main"))
                    if found == .invite {
                      Text(
                        verbatim: String(
                          format: String(localized: "source_label"), model.via(id) ?? "")
                      ).font(.footnote).foregroundStyle(.secondary)
                    } else if found == .note {
                      Text("found_note").font(.footnote).foregroundStyle(.secondary)
                    } else if found == .voice {
                      Text(
                        verbatim: String(
                          format: String(localized: "found_voice"),
                          model.spoken(id, query).flatMap { model.voice(id, $0.id)?.words } ?? "")
                      ).font(.footnote).foregroundStyle(.secondary).lineLimit(2)
                    }
                    if let k = model.draftTopic(id) {
                      Text(String(localized: "Draft") + " · " + model.draft(id, k))
                        .font(.subheadline).foregroundStyle(Color.accentColor).lineLimit(1)
                    } else if let last = model.lines(id).last(where: {
                      !model.archived(id, $0.topic)
                    }) {
                      let caption =
                        last.body.isEmpty
                        ? String(localized: "Message recalled")
                        : last.isVoice || model.voice(id, last.id)?.cleaned == true
                          ? String(localized: "Voice message") : last.body
                      let preview =
                        caption.hasPrefix("sprigs://relay/")
                        ? String(localized: "Invitation") : caption
                      Text(
                        (last.topic == "main"
                          ? "" : model.label(id, last.topic, last.title) + " · ") + preview
                      )
                      .font(.subheadline).foregroundStyle(.secondary).lineLimit(1)
                    }
                  }
                  if model.group(id) != nil { Image(systemName: "person.2") }
                }
  }
  private func review() {
    // Someone else may be looking at the screen. This waits for them.
    guard model.reviewing, !model.display.isEmpty, model.presented == nil else { return }
    model.reviewing = false
    // Never cover something the reader is in the middle of.
    if add { pageAfterDismiss = .review } else { page = .review }
  }
  var body: some View {
    Group {
      if model.unavailable {
        Text("Unable to open encrypted storage")
      } else if model.display.isEmpty {
        ScrollView {
          VStack(alignment: .leading, spacing: 22) {
            Text(
              Bundle.main.object(forInfoDictionaryKey: "CFBundleDisplayName") as? String ?? "Sprigs"
            ).font(.system(.largeTitle, design: .serif))
            Text("One chat for each person. A topic for each conversation.").font(.title2)
            if let item = model.held.first?.item {
              Text("invite_after_setup").font(.callout.weight(.medium))
              if !item.origin.isEmpty { Text(verbatim: item.origin).font(.callout) }
            }
            TextField("Your name", text: $name).textFieldStyle(.roundedBorder)
            DisclosureGroup("Delivery service") {
              TextField("Address", text: $relay).textFieldStyle(.roundedBorder)
              Button("feature_check_action") { showService = true }
                .disabled(!DeviceProfile.validOrigin(relay))
            }
            if let info = model.registration {
              if info.status == "pending" {
                PendingRequest(code: info.id).id(info.id)
              } else if info.methods.isEmpty {
                Text("Registration is closed")
              } else {
                Picker("Registration", selection: $method) {
                  ForEach(info.methods, id: \.self) { mode in
                    Text(registrationLabel(mode)).tag(mode)
                  }
                }.onChange(of: method) { _, _ in
                  proof = ""
                  ticket = ""
                }
                if info.tickets.contains(method) || method == "email" || method.hasPrefix("oidc-") {
                  SecureField("Invitation ticket", text: $ticket).textFieldStyle(.roundedBorder)
                }
                if method == "email" {
                  TextField("Email", text: $address).textFieldStyle(.roundedBorder)
                }
                if method == "email" || method.hasPrefix("oidc-") {
                  if info.status == "email" { Text("Check your email for a code") }
                  if let url = info.link, method.hasPrefix("oidc-") {
                    Link("Sign in and return with the code", destination: url)
                  }
                  SecureField("Verification code", text: $proof).textFieldStyle(.roundedBorder)
                }
              }
            }
            Button(model.registration?.status == "pending" ? "Check approval" : "Create profile") {
              let choice = model.registration?.status == "pending" ? "resume" : method
              model.action {
                try await model.create(
                  name, relay, ticket, mode: choice, email: address, code: proof)
                if method.isEmpty { method = model.registration?.methods.first ?? "" }
              }
            }.buttonStyle(.borderedProminent).disabled(name.isEmpty || model.busy)
            if model.incomplete?.origin == relay && model.incomplete?.name == name
              && model.registration == nil
            {
              Button("Check approval") {
                model.action { try await model.create(name, relay, "", mode: "resume") }
              }
            }
            Text("Sample data only").font(.footnote)
            if model.failed { Text("Check the service and try again.") }
            ProfileReturn(model: model)
          }.padding(28).frame(maxWidth: 510)
        }.onAppear {
          if let profile = model.incomplete {
            name = profile.name
            relay = profile.origin
          } else if let origin = model.held.first?.item.origin, !origin.isEmpty {
            // Shown above and editable. Joining still takes the button below.
            relay = origin
          }
        }
        .onChange(of: relay) { _, _ in
          model.registration = nil
          ticket = ""
          method = ""
          proof = ""
          address = ""
        }
        .onChange(of: name) { _, _ in
          model.registration = nil
          ticket = ""
          method = ""
          proof = ""
        }
      } else if let code = model.presented {
        PresentedInvitation(model: model, code: code)
      } else {
        split.onChange(of: model.selected) { _, now in column = now == nil ? .sidebar : .detail }
        .overlay(alignment: .bottom) {
          Text(verbatim: "sel=\(model.selected == nil ? "none" : "yes") col=\(column) resets=\(resets)")
            .font(.system(size: 6)).allowsHitTesting(false).accessibilityIdentifier("probe")
        }
        .onChange(of: phase) { _, now in if nav == 1, now == .active { resets += 1 } }
        .sheet(isPresented: $credits) {
          VStack {
            HStack {
              Text("Licenses and credits").font(.headline)
              Spacer()
              Button("Done") { credits = false }
            }
            ScrollView {
              if let url = Bundle.main.url(forResource: "credits", withExtension: "txt"),
                let text = try? String(contentsOf: url, encoding: .utf8)
              {
                Text(text).font(.footnote).textSelection(.enabled)
              } else {
                Text("Credits unavailable")
              }
            }
          }.padding().frame(minWidth: 300, minHeight: 340)
        }
        .sheet(item: $handlePage, onDismiss: { model.viewingHandles = false }) { page in
          if let directory = model.directory {
            HandleSheet(model: model, directory: directory, page: page)
          } else {
            Text("handle_unavailable").padding()
          }
        }
        .sheet(
          isPresented: $add,
          onDismiss: {
            makingGroup = false
            groupTitle = ""
            if findAfterDismiss {
              findAfterDismiss = false
              handlePage = .find
            }
            if let next = pageAfterDismiss {
              pageAfterDismiss = nil
              page = next
            }
          }
        ) {
          ScrollView {
            VStack(spacing: 18) {
              if makingGroup {
                TextField("Group name", text: $groupTitle).textFieldStyle(.roundedBorder)
                if MLSDelivery.available {
                  Toggle("mls_option", isOn: $secureGroup)
                    .onChange(of: secureGroup) { _, enabled in
                      if enabled { participants = participants.filter(model.localContact) }
                      directOnly = false
                    }
                }
                Text(
                  verbatim: String(
                    format: String(localized: "group_name_seen"), model.nameFor(participants)))
                Text(secureGroup ? LocalizedStringKey("mls_scope") : LocalizedStringKey("group_compat"))
                  .font(.footnote).foregroundStyle(.secondary)
                ForEach(model.contacts.filter { !secureGroup || model.localContact($0) }, id: \.self) { person in
                  Toggle(
                    model.called(person) ?? "",
                    isOn: Binding(
                      get: { participants.contains(person) },
                      set: {
                        if $0 { participants.insert(person) } else { participants.remove(person) }
                      }))
                }
                if secureGroup && participants.count == 1 {
                  Toggle("mls_direct", isOn: $directOnly)
                }
                Button("Create group") {
                  model.action {
                    try model.createGroup(groupTitle, participants, secure: secureGroup, direct: directOnly)
                    secureGroup = MLSDelivery.available
                    directOnly = false
                    groupTitle = ""
                    participants = []
                    makingGroup = false
                    add = false
                  }
                }.onChange(of: participants) { _, _ in directOnly = false }
                .disabled(
                  participants.isEmpty || participants.count > 20 || groupTitle.isEmpty
                    || (secureGroup && !participants.allSatisfy(model.localContact))
                    || groupTitle.utf16.count > 48)
              } else {
                if !model.contacts.isEmpty {
                  Button("New group") {
                    secureGroup = MLSDelivery.available
                    directOnly = false
                    participants = []
                    makingGroup = true
                  }
                }
                Button("find_handle") {
                  findAfterDismiss = true
                  add = false
                }
                Button("Invite someone") {
                  model.action {
                    try await model.pair(nil)
                    add = false
                  }
                }.buttonStyle(.borderedProminent)
                Button("invites") {
                  pageAfterDismiss = .invites
                  add = false
                }
                TextField("Invitation code or link", text: $code).textFieldStyle(.roundedBorder)
                Button("Request connection") {
                  model.action {
                    // A typed code is an explicit request. A link names a service to review.
                    let item = try Invitation.parse(code)
                    if item.origin.isEmpty {
                      try await model.accept(item)
                    } else {
                      try model.hold(item)
                      model.reviewing = false
                      pageAfterDismiss = .review
                    }
                    code = ""
                    add = false
                  }
                }.disabled(code.isEmpty)
                Button("scan_code") {
                  pageAfterDismiss = .scan
                  add = false
                }
                IssueText(model: model)
              }
              if model.failed { Text("Check the service and try again.") }
              Button("Cancel") {
                makingGroup = false
                add = false
              }
            }.padding(28).frame(minWidth: 300)
          }.frame(minHeight: 310)
        }
        .safeAreaInset(edge: .bottom) {
          if model.failed {
            Button("Retry") {
              model.failed = false
              Task { await model.poll() }
            }
          }
        }
      }
    }.tint(Color(red: 0.80, green: 0.31, blue: 0.04))
      .sheet(
        item: $page,
        onDismiss: {
          if requestsAfter {
            requestsAfter = false
            handlePage = .requests
          }
        }
      ) { page in
        InviteSheet(model: model, page: page, requests: { requestsAfter = true })
      }
      .onChange(of: model.reviewing, initial: true) { _, _ in review() }
      .onChange(of: model.presented) { old, now in
        guard old != nil, now == nil else { return }
        if model.reviewing { review() } else { page = .share }
      }
      // The new model can arrive just after this view did.
      .task(id: ObjectIdentifier(model)) {
        if AppleDelivery.shared.wantsShare(model) { page = .share }
      }
      .sheet(isPresented: $showService) {
        ServiceSheet(model: model, origin: model.display.isEmpty ? relay : model.serviceOrigin)
      }
      .onChange(of: model.display) { _, name in
        // A finished setup gets its alerts at once.
        if !name.isEmpty { AppleDelivery.shared.renew() }
      }
      .task(id: phase) {
        guard phase == .active else { return }
        AppleDelivery.shared.activate()
        while !Task.isCancelled {
          AppleDelivery.shared.renew()
          await model.poll()
          do { try await Task.sleep(for: .seconds(3)) } catch { return }
        }
      }
  }
}

@MainActor private struct ServiceSheet: View {
  let model: ConnectedModel
  let origin: String
  @Environment(\.dismiss) private var dismiss
  @State private var report: RelayReport?
  @State private var registered = false
  @State private var checking = true

  private var pushLabel: LocalizedStringKey {
    guard let report else { return "feature_unknown" }
    if report.push.contains("simulated") { return "feature_simulated" }
    if !report.push.contains("apns") { return "feature_none" }
    if model.display.isEmpty { return "feature_apple" }
    if !AppleDelivery.shared.enabled { return "feature_disabled" }
    return registered ? "feature_registered" : "feature_unconfirmed"
  }
  var body: some View {
    NavigationStack {
      Form {
        Text(verbatim: origin).font(.footnote).textSelection(.enabled)
        if checking {
          ProgressView("feature_check")
        } else if let report {
          Label(pushLabel, systemImage: "bell")
          Section {
            switch report.directory {
            case "stale": Text("handle_unavailable")
            case "off": Text("feature_off")
            case "shared" where !report.peers.isEmpty:
              Text("find_shared")
              if let host = Bundle.main.object(forInfoDictionaryKey: "SprigsRelayHost") as? String,
                !host.isEmpty, origin.lowercased() != "https://" + host.lowercased()
              {
                let starter = "https://" + host
                let included = report.peers.contains { $0.lowercased() == starter.lowercased() }
                let format =
                  included
                  ? String(localized: "feature_includes") : String(localized: "feature_excludes")
                Text(verbatim: String(format: format, starter))
              }
              DisclosureGroup("feature_peers") {
                ForEach(report.peers, id: \.self) { Text(verbatim: $0).font(.footnote) }
              }
            default: Text("find_local")
            }
          } footer: {
            if report.chat == "federated" {
              Text("feature_federated")
            } else {
              Text("feature_chat")
            }
          }
        } else {
          Text("feature_unknown")
          Button("Retry") { checking = true }
        }
      }
      .formStyle(.grouped)
      .navigationTitle("Delivery service")
      .toolbar {
        ToolbarItem(placement: .confirmationAction) { Button("Done") { dismiss() } }
      }
    }
    .frame(minWidth: 300, minHeight: 360)
    .task(id: checking) {
      guard checking else { return }
      report = try? await RelayReport.check(origin)
      if report?.push.contains("apns") == true, !model.display.isEmpty, AppleDelivery.shared.enabled
      {
        registered = await model.pushRegistered()
      }
      checking = false
    }
  }
}

private struct PendingRequest: View {
  let code: String
  @State private var copied = false

  var body: some View {
    let groups = stride(from: 0, to: code.count, by: 4).map {
      String(code.dropFirst($0).prefix(4)).uppercased()
    }
    VStack(alignment: .leading, spacing: 12) {
      Text(String(format: String(localized: "request_ref"), groups.prefix(2).joined(separator: " ")))
        .font(.headline)
      Text("awaiting").font(.callout)
      Button {
        #if os(iOS)
          UIPasteboard.general.string = code
        #elseif os(macOS)
          NSPasteboard.general.clearContents()
          NSPasteboard.general.setString(code, forType: .string)
        #endif
        copied = true
      } label: {
        Text(copied ? LocalizedStringKey("request_copied") : LocalizedStringKey("copy_request"))
      }.buttonStyle(.bordered)
      DisclosureGroup("show_full_request") {
        Text(groups.joined(separator: " ")).font(.body.monospaced()).textSelection(.enabled)
      }
    }
  }
}

private func registrationLabel(_ value: String) -> String {
  switch value {
  case "open": return String(localized: "Open enrollment")
  case "manual": return String(localized: "Request approval")
  case "invite": return String(localized: "Invitation ticket")
  case "email": return String(localized: "Email")
  default: return String(value.dropFirst(5)).capitalized
  }
}
