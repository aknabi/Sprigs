import AVFoundation
import CryptoKit
import LocalAuthentication
import PhotosUI
import Security
import SwiftUI
import UniformTypeIdentifiers

// Per-installation file key. Losing it never replaces the existing vault.
struct AppleFiles: ProfileStorage {
  private let folder: URL
  private let key: SymmetricKey

  init() throws {
    let fm = FileManager.default
    folder = try fm.url(
      for: .applicationSupportDirectory, in: .userDomainMask, appropriateFor: nil, create: true
    ).appendingPathComponent("Messaging", isDirectory: true)
    try fm.createDirectory(at: folder, withIntermediateDirectories: true)
    var location = folder
    var flags = URLResourceValues()
    flags.isExcludedFromBackup = true
    try location.setResourceValues(flags)
    let query: [String: Any] = [
      kSecClass as String: kSecClassGenericPassword,
      kSecAttrService as String: Bundle.main.bundleIdentifier ?? "Messaging",
      kSecAttrAccount as String: "local-vault-v1",
      kSecUseDataProtectionKeychain as String: true,
    ]
    var search = query
    search[kSecReturnData as String] = true
    var result: CFTypeRef?
    let status = SecItemCopyMatching(search as CFDictionary, &result)
    if status == errSecSuccess, let data = result as? Data, data.count == 32 {
      key = SymmetricKey(data: data)
    } else {
      guard status == errSecItemNotFound,
        !fm.fileExists(atPath: folder.appendingPathComponent("index").path)
      else { throw DeviceError.unavailable }
      let fresh = SymmetricKey(size: .bits256)
      var add = query
      add[kSecValueData as String] = fresh.withUnsafeBytes { Data($0) }
      add[kSecAttrAccessible as String] = kSecAttrAccessibleWhenUnlockedThisDeviceOnly
      guard SecItemAdd(add as CFDictionary, nil) == errSecSuccess else {
        throw DeviceError.unavailable
      }
      key = fresh
    }
  }
  func remove(_ id: String) throws {
    let url = folder.appendingPathComponent(id)
    if FileManager.default.fileExists(atPath: url.path) {
      try FileManager.default.removeItem(at: url)
    }
  }
  func read(_ id: String) throws -> Data? {
    let url = folder.appendingPathComponent(id)
    guard FileManager.default.fileExists(atPath: url.path) else { return nil }
    return try AES.GCM.open(
      AES.GCM.SealedBox(combined: Data(contentsOf: url)), using: key, authenticating: Data(id.utf8))
  }
  func write(_ data: Data, id: String) throws {
    guard let encrypted = try AES.GCM.seal(data, using: key, authenticating: Data(id.utf8)).combined
    else { throw DeviceError.invalid }
    try encrypted.write(to: folder.appendingPathComponent(id), options: .atomic)
  }
}
@MainActor struct PrivateInbox: View {
  @Environment(\.scenePhase) private var phase
  @AppStorage("appLock") private var enabled = false
  @State private var authorized = false
  @State private var model: ConnectedModel?
  @State private var prompt: LAContext?
  @State private var denied = false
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
        if model == nil { model = AppleDelivery.shared.model() }
      }
    }
  }
  var body: some View {
    Group {
      if let model, !enabled || authorized {
        ConnectedInbox(
          lockEnabled: enabled, changeLock: { authenticate(change: true) }, model: model
        )
        .privacySensitive()
      } else {
        VStack {
          Image(systemName: "lock.fill")
          Button("Unlock your inbox") { authenticate() }.disabled(prompt != nil)
          Button("End temporary alerts") { AppleDelivery.shared.stop() }
        }
      }
    }.overlay {
      if phase != .active {
        Rectangle().fill(.background).ignoresSafeArea().overlay(Image(systemName: "lock.fill"))
      }
    }
    .onChange(of: phase, initial: true) { _, value in
      if value == .background {
        prompt?.invalidate()
        prompt = nil
        authorized = false
        model?.selected = nil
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
  @State private var groupTitle = ""
  @State private var participants = Set<String>()
  @State private var credits = false
  @State private var showService = false
  @State private var code = ""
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
            TextField("Your name", text: $name).textFieldStyle(.roundedBorder)
            DisclosureGroup("Delivery service") {
              TextField("Address", text: $relay).textFieldStyle(.roundedBorder)
              Button("feature_check_action") { showService = true }
                .disabled(!DeviceProfile.validOrigin(relay))
            }
            if let info = model.registration {
              if info.status == "pending" {
                Text("Verify this device ID with the operator")
                Text(info.id).font(.caption.monospaced()).textSelection(.enabled)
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
          }.padding(28).frame(maxWidth: 510)
        }.onAppear {
          if let profile = model.incomplete {
            name = profile.name
            relay = profile.origin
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
      } else {
        NavigationSplitView {
          List(selection: $model.selected) {
            if model.firstContacts > 0 {
              Button {
                handlePage = .requests
              } label: {
                Label("first_contacts", systemImage: "tray")
              }.badge(model.firstContacts)
            }
            ForEach(
              model.ids.filter { id in
                let view = model.views[id]
                return query.isEmpty || (view?.name ?? "").localizedCaseInsensitiveContains(query)
                  || model.lines(id).contains(where: {
                    model.label(id, $0.topic, $0.title).localizedCaseInsensitiveContains(query)
                  })
              }, id: \.self
            ) { id in
              let view = model.views[id]
              NavigationLink(value: id) {
                HStack {
                  Text(String((view?.name ?? "+").prefix(1)).uppercased()).font(
                    .system(.body, design: .default, weight: .semibold)
                  ).foregroundStyle(.black).frame(width: 38, height: 38).background(
                    .orange, in: Circle())
                  VStack(alignment: .leading) {
                    Text(view?.name ?? String(localized: "Invitation"))
                    if let k = model.draftTopic(id) {
                      Text(String(localized: "Draft") + " · " + model.draft(id, k))
                        .font(.subheadline).foregroundStyle(Color.accentColor).lineLimit(1)
                    } else if let last = model.lines(id).last(where: {
                      !model.archived(id, $0.topic)
                    }) {
                      let caption =
                        last.body.isEmpty ? String(localized: "Message recalled") : last.body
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
              }.badge(model.unread(id).count)
            }
          }.navigationTitle("Inbox")
            .searchable(text: $query, prompt: "Search chats and topics")
            .toolbar {
              Menu {
                NotificationMenu()
                Button("Delivery service") { showService = true }
                Button("my_handle") { handlePage = .manage }
                Button("first_contacts") { handlePage = .requests }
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
        } detail: {
          if let id = model.selected {
            AppleConversation(model: model, id: id).id(id)
          } else {
            Text("Choose a conversation")
          }
        }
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
            if findAfterDismiss {
              findAfterDismiss = false
              handlePage = .find
            }
          }
        ) {
          ScrollView {
            VStack(spacing: 18) {
              if makingGroup {
                TextField("Group name", text: $groupTitle).textFieldStyle(.roundedBorder)
                ForEach(model.contacts, id: \.self) { person in
                  Toggle(
                    model.views[person]?.name ?? "",
                    isOn: Binding(
                      get: { participants.contains(person) },
                      set: {
                        if $0 { participants.insert(person) } else { participants.remove(person) }
                      }))
                }
                Button("Create group") {
                  model.action {
                    try model.createGroup(groupTitle, participants)
                    groupTitle = ""
                    participants = []
                    makingGroup = false
                    add = false
                  }
                }.disabled(
                  participants.isEmpty || participants.count > 20 || groupTitle.isEmpty
                    || groupTitle.utf16.count > 48)
              } else {
                if !model.contacts.isEmpty { Button("New group") { makingGroup = true } }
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
                TextField("Invitation code or link", text: $code).textFieldStyle(.roundedBorder)
                Button("Request connection") {
                  model.action {
                    try await model.pair(code)
                    code = ""
                    add = false
                  }
                }.disabled(code.isEmpty)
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
      .sheet(isPresented: $showService) {
        ServiceSheet(model: model, origin: model.display.isEmpty ? relay : model.serviceOrigin)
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

@MainActor private struct AppleConversation: View {
  @ObservedObject var model: ConnectedModel
  let id: String
  @Environment(\.scenePhase) private var phase
  @State private var topic = "main"
  @State private var adding = false
  @State private var newTitle = ""
  @State private var rename = false
  @State private var localTitle = ""
  @State private var remove = false
  @State private var reply = ""
  @State private var exported: AppleDocument?
  @State private var exporting = false
  @State private var filename = ""
  private var view: PeerView { model.views[id] ?? PeerView() }
  private var group: AppleGroup? { model.group(id) }
  private var topics: [String: String] {
    var list = ["main": String(localized: "Main")]
    for line in view.direct where line.topic != "main" { list[line.topic] = line.title }
    return list
  }
  private func title(_ key: String) -> String { model.label(id, key, topics[key] ?? "") }
  private var availableTitle: Bool {
    guard let label = ChatEvent.topicTitle(newTitle) else { return false }
    return !topics.keys.contains { title($0).lowercased() == label.lowercased() }
  }
  private var lines: [Line] { model.lines(id).filter { $0.topic == topic } }
  private func quoted(_ post: String) -> Line? {
    post.isEmpty ? nil : lines.first { $0.id == post && !$0.body.isEmpty }
  }
  @ViewBuilder private var topicMenu: some View {
    HStack {
      Menu {
        ForEach(topics.keys.sorted(), id: \.self) { k in
          Button {
            adding = false
            reply = ""
            topic = k
          } label: {
            Label(
              title(k),
              systemImage: model.archived(id, k)
                ? "archivebox" : (topic == k ? "checkmark" : "bubble.left"))
          }
        }
        Divider()
        if model.muted(id, topic) {
          Button("Unmute") {
            model.toggleMute(id, topic)
            AppleDelivery.shared.clearTemporary()
          }
          if let end = model.until(id, topic) {
            Text(end, style: .time)
            Button("Turn off temporary alerts") {
              model.temporary(id, topic, hours: 0)
              AppleDelivery.shared.clearTemporary()
            }
          } else {
            Menu("Temporary alerts") {
              Button("For 1 hour") { model.temporary(id, topic, hours: 1) }
              Button("For 4 hours") { model.temporary(id, topic, hours: 4) }
              Button("For 12 hours") { model.temporary(id, topic, hours: 12) }
              Button("For 24 hours") { model.temporary(id, topic, hours: 24) }
            }.disabled(!AppleDelivery.shared.enabled)
          }
        } else {
          Button("Mute") { model.toggleMute(id, topic) }
        }
        if topic != "main" {
          Divider()
          Button("Rename for me") {
            localTitle = title(topic)
            rename = true
          }
          if model.draft(id, topic).isEmpty
            && !model.unread(id).contains(where: { $0.topic == topic })
          {
            Button(model.archived(id, topic) ? "Restore topic" : "Archive topic") {
              model.archive(id, topic)
              if model.archived(id, topic) {
                topic = "main"
                reply = ""
              }
            }
          }
        }
      } label: {
        Label(title(topic), systemImage: "chevron.down")
      }
      Spacer()
      if adding {
        Button("Cancel") { adding = false }
      } else {
        Button("New topic") {
          reply = ""
          adding = true
        }
      }
    }
    if adding {
      TextField("Topic name", text: $newTitle).textFieldStyle(.roundedBorder)
      if !newTitle.isEmpty && !availableTitle {
        Text("Choose a shorter, unused topic name (up to 64 characters).").font(.caption)
      }
    }
  }

  @ViewBuilder private func bubble(_ line: Line) -> some View {
    VStack(alignment: .leading, spacing: 4) {
      if !line.writer.isEmpty && !line.outgoing { Text(line.writer).font(.caption.bold()) }
      if !line.body.isEmpty, let quote = quoted(line.replyTo) {
        Text(quote.body).font(.caption).lineLimit(2).foregroundStyle(.secondary)
      }
      if let file = line.file {
        Button {
          model.action {
            exported = AppleDocument(bytes: try await model.download(file))
            filename = String(line.body.prefix(96)).components(
              separatedBy: CharacterSet(charactersIn: "/\\:").union(.controlCharacters)
            ).joined(separator: "_")
            exporting = true
          }
        } label: {
          Label(line.body, systemImage: "arrow.down.circle")
        }
      } else {
        Text(line.body.isEmpty ? String(localized: "Message recalled") : line.body)
      }
    }.padding(12)
      .background(
        line.outgoing ? Color.orange.opacity(0.22) : Color.secondary.opacity(0.14),
        in: RoundedRectangle(cornerRadius: 16)
      )
      .contextMenu {
        if !line.body.isEmpty {
          Button("Reply") {
            adding = false
            reply = line.id
          }
          if line.outgoing {
            if topics.count > 1 {
              Menu("Move") {
                ForEach(topics.keys.sorted().filter { $0 != topic }, id: \.self) { key in
                  Button(title(key)) {
                    model.action {
                      try await model.change(
                        id, line, to: key, title: key == "main" ? "" : topics[key] ?? "")
                    }
                  }
                }
              }
            }
            Button("Recall for everyone", role: .destructive) {
              model.action { try await model.change(id, line) }
            }
          }
        }
        Button("Delete for me", role: .destructive) { model.erase(id, line) }
      }.frame(maxWidth: .infinity, alignment: line.outgoing ? .trailing : .leading).id(line.id)
  }

  private var history: some View {
    ScrollViewReader { scroll in
      ScrollView {
        LazyVStack(spacing: 10) { ForEach(lines) { line in bubble(line) } }
      }.onChange(of: lines.last?.id, initial: true) { _, _ in
        if let last = lines.last { scroll.scrollTo(last.id, anchor: .bottom) }
      }
      .task(id: lines.last?.id) {
        if phase == .active, let last = lines.last { model.read(id, topic, through: last.id) }
      }
      .onChange(of: phase) { _, value in
        if value == .active, let last = lines.last { model.read(id, topic, through: last.id) }
      }
    }
  }
  @ViewBuilder private var composer: some View {
    let draft = adding ? "new" : topic
    if let source = quoted(reply), !adding {
      HStack {
        Text(source.body).font(.caption).lineLimit(2)
        Spacer()
        Button("Cancel") { reply = "" }
      }
    }
    HStack {
      if !adding {
        AppleAttachment(
          model: model, id: id, topic: topic, title: topic == "main" ? "" : topics[topic] ?? ""
        ).id(topic)
      }
      TextField(
        "Message",
        text: Binding(get: { model.draft(id, draft) }, set: { model.edit(id, draft, $0) }),
        axis: .vertical
      )
      .textFieldStyle(.roundedBorder).lineLimit(1...5)
      Button("Send") {
        let body = model.draft(id, draft)
        let key = adding ? UUID().uuidString.lowercased() : topic
        let original = adding ? newTitle : (topic == "main" ? "" : topics[topic] ?? "")
        let reference = quoted(reply)?.id ?? ""
        model.action {
          try await model.send(id, key, original, body, reply: reference)
          if model.draft(id, draft) == body { model.edit(id, draft, "") }
          adding = false
          newTitle = ""
          topic = key
          reply = ""
        }
      }.disabled(
        model.busy || model.draft(id, draft).trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
          || (adding && !availableTitle))
    }
  }

  @ViewBuilder private func members(_ g: AppleGroup) -> some View {
    Menu {
      ForEach(g.members, id: \.id) { member in
        if g.owner == nil && !g.closed {
          Menu(member.name) {
            Button("Remove", role: .destructive) {
              model.action { try model.modify(id) { $0.expel(member.id, display: model.display) } }
            }
          }
        } else {
          Text(member.name)
        }
      }
      if g.owner == nil && !g.closed {
        Menu("Invite someone") {
          ForEach(
            model.contacts.filter { person in !g.members.contains(where: { $0.id == person }) },
            id: \.self
          ) { person in
            Button(model.views[person]?.name ?? "") {
              model.action {
                try model.modify(id) {
                  try $0.invite(person, name: model.views[person]?.name ?? "")
                }
              }
            }
          }
        }
      }
    } label: {
      Label("Members", systemImage: "person.2")
    }
  }
  var body: some View {
    VStack(spacing: 14) {
      if view.ended {
        Text("Connection ended")
      } else if view.ready {
        topicMenu
        history
        composer
      } else if let group {
        Text(group.name).font(.title2)
        Text(group.members.first?.name ?? "")
        Button("Join group") { model.action { try model.modify(id) { try $0.join() } } }
          .buttonStyle(.borderedProminent)
      } else if let code = view.fingerprint, view.name != nil {
        Text("Compare all eight groups over a trusted channel. Stop if they differ.")
        Text(code).font(.system(.title3, design: .monospaced))
        if view.approved {
          Text("Waiting for approval")
        } else {
          Button("Codes match · Accept") { model.action { try await model.approve(id) } }
            .buttonStyle(.borderedProminent)
        }
      } else if let code = model.invitation(id) {
        Text(code).font(.system(.title2, design: .monospaced)).textSelection(.enabled)
        ShareLink(item: "sprigs://connect/" + code)
      } else {
        ProgressView()
      }
    }.padding().navigationTitle(view.name ?? String(localized: "Invitation"))
      .onChange(of: view.ready, initial: true) { _, ready in
        if ready {
          if let k = model.draftTopic(id) {
            if k == "new" { adding = true } else if topics[k] != nil { topic = k }
          } else {
            topic = model.unread(id).last?.topic ?? "main"
          }
        }
      }
      .toolbar {
        if let group { members(group) }
        if group?.closed != true {
          Button {
            remove = true
          } label: {
            Label("Remove", systemImage: "trash")
          }
        }
      }
      .confirmationDialog("Remove", isPresented: $remove) {
        if let group {
          Button(group.owner == nil ? "Close group" : "Leave group", role: .destructive) {
            model.action {
              try model.modify(id) { $0.close() }
              model.selected = nil
            }
          }
        } else {
          if view.identity != nil {
            Button("Block contact", role: .destructive) {
              model.action { try model.remove(id, block: true) }
            }
          }
          Button("Remove locally?", role: .destructive) { model.action { try model.remove(id) } }
        }
      }
      .alert("Rename for me", isPresented: $rename) {
        TextField("Topic name", text: $localTitle)
        Button("Save") { model.rename(id, topic, localTitle) }.disabled(
          !localTitle.isEmpty && ChatEvent.topicTitle(localTitle) == nil)
        Button("Cancel", role: .cancel) {}
      }
      .fileExporter(
        isPresented: $exporting, document: exported, contentType: .data, defaultFilename: filename
      ) { result in
        if case .failure = result { model.failed = true }
        exported = nil
      }
  }
}

private struct AppleDocument: FileDocument {
  static let readableContentTypes: [UTType] = [.data]
  let bytes: Data
  init(bytes: Data) { self.bytes = bytes }
  init(configuration: ReadConfiguration) throws {
    guard let data = configuration.file.regularFileContents else { throw DeviceError.invalid }
    bytes = data
  }
  func fileWrapper(configuration: WriteConfiguration) throws -> FileWrapper {
    FileWrapper(regularFileWithContents: bytes)
  }
}

@MainActor private struct AppleAttachment: View {
  @ObservedObject var model: ConnectedModel
  let id: String
  let topic: String
  let title: String
  @Environment(\.scenePhase) private var phase
  @State private var importing = false
  @State private var capturing = false
  @State private var photo: PhotosPickerItem?
  @State private var staged: Data?
  @State private var label = ""
  @State private var mime = ""
  @State private var review = false
  @State private var recorder: AVAudioRecorder?
  @State private var playback: AVAudioPlayer?
  @State private var deadline: Task<Void, Never>?
  @State private var permission: Task<Void, Never>?
  private func stage(_ data: Data?, name: String, type: String) {
    guard let data, (1...MediaDescriptor.limit).contains(data.count) else {
      model.failed = true
      return
    }
    staged = data
    label = String(name.prefix(96))
    mime = type
    review = true
  }
  private func stop(_ keep: Bool) {
    deadline?.cancel()
    deadline = nil
    guard let audio = recorder else { return }
    audio.stop()
    recorder = nil
    defer { try? FileManager.default.removeItem(at: audio.url) }
    #if os(iOS)
      try? AVAudioSession.sharedInstance().setActive(false)
    #endif
    if keep { stage(try? Data(contentsOf: audio.url), name: "Voice.m4a", type: "audio/mp4") }
  }
  private func begin() {
    permission?.cancel()
    permission = Task {
      let allowed = await AVCaptureDevice.requestAccess(for: .audio)
      guard !Task.isCancelled else { return }
      guard allowed, phase != .background else {
        model.failed = true
        return
      }
      let url = FileManager.default.temporaryDirectory.appendingPathComponent(
        UUID().uuidString + ".m4a")
      do {
        #if os(iOS)
          try AVAudioSession.sharedInstance().setCategory(
            .playAndRecord, mode: .default, options: .defaultToSpeaker)
          try AVAudioSession.sharedInstance().setActive(true)
        #endif
        let audio = try AVAudioRecorder(
          url: url,
          settings: [
            AVFormatIDKey: kAudioFormatMPEG4AAC, AVSampleRateKey: 44100, AVNumberOfChannelsKey: 1,
            AVEncoderBitRateKey: 64000,
          ])
        recorder = audio
        guard audio.record(forDuration: 120) else { throw DeviceError.unavailable }
        deadline = Task {
          do {
            try await Task.sleep(for: .seconds(120))
            stop(true)
          } catch {}
        }
      } catch {
        stop(false)
        try? FileManager.default.removeItem(at: url)
        model.failed = true
      }
    }
  }
  private func cancel() {
    permission?.cancel()
    stop(false)
    playback?.stop()
    playback = nil
    staged = nil
    review = false
  }
  var body: some View {
    Group {
      if recorder != nil {
        Button("Stop") { stop(true) }
        Button("Discard") { stop(false) }
      } else {
        Menu {
          PhotosPicker(selection: $photo, matching: .images) {
            Label("Photos", systemImage: "photo")
          }
          #if os(iOS)
            if UIImagePickerController.isSourceTypeAvailable(.camera) {
              Button("Take photo") { capturing = true }
            }
          #endif
          Button("Choose file") { importing = true }
          Button("Voice message") { begin() }
        } label: {
          Label("Attach", systemImage: "plus.circle").labelStyle(.iconOnly)
        }
      }
    }
    .onChange(of: photo) { _, item in
      guard let item else { return }
      Task {
        let data = try? await item.loadTransferable(type: Data.self)
        let format = item.supportedContentTypes.first ?? .image
        stage(
          data, name: "Photo." + (format.preferredFilenameExtension ?? "jpg"),
          type: format.preferredMIMEType ?? "application/octet-stream")
        photo = nil
      }
    }
    #if os(iOS)
      .fullScreenCover(isPresented: $capturing) {
        StillCamera { data in
          capturing = false
          if let data { stage(data, name: "Photo.jpg", type: "image/jpeg") }
        }.ignoresSafeArea()
      }
    #endif
    .fileImporter(isPresented: $importing, allowedContentTypes: [.data]) { result in
      do {
        let url = try result.get()
        let scoped = url.startAccessingSecurityScopedResource()
        defer { if scoped { url.stopAccessingSecurityScopedResource() } }
        let handle = try FileHandle(forReadingFrom: url)
        defer { try? handle.close() }
        let data = try handle.read(upToCount: MediaDescriptor.limit + 1)
        stage(
          data, name: url.lastPathComponent,
          type: UTType(filenameExtension: url.pathExtension)?.preferredMIMEType
            ?? "application/octet-stream")
      } catch { model.failed = true }
    }
    .sheet(isPresented: $review, onDismiss: cancel) {
      VStack(spacing: 16) {
        Text(label)
        if let staged {
          Text(ByteCountFormatter.string(fromByteCount: Int64(staged.count), countStyle: .file))
          if mime.hasPrefix("image/") {
            #if os(iOS)
              if let image = UIImage(data: staged) {
                Image(uiImage: image).resizable().scaledToFit().frame(maxHeight: 200)
              }
            #else
              if let image = NSImage(data: staged) {
                Image(nsImage: image).resizable().scaledToFit().frame(maxHeight: 200)
              }
            #endif
          }
          if mime.hasPrefix("audio/") {
            Button("Play") {
              playback = try? AVAudioPlayer(data: staged)
              playback?.play()
            }
          }
          Button("Send") {
            model.action {
              try await model.attach(id, topic, title, label, mime, staged)
              review = false
            }
          }.disabled(model.busy).buttonStyle(.borderedProminent)
          if model.failed { Text("Check the service and try again.") }
        }
        Button("Discard") { review = false }
      }.padding().frame(minWidth: 300, minHeight: 260)
    }
    .onChange(of: phase) { _, value in if value == .background { cancel() } }
    .onDisappear { cancel() }
  }
}
#if os(iOS)
  private struct StillCamera: UIViewControllerRepresentable {
    let finish: (Data?) -> Void
    func makeCoordinator() -> Coordinator { Coordinator(finish) }
    func makeUIViewController(context: Context) -> UIImagePickerController {
      let picker = UIImagePickerController()
      picker.sourceType = .camera
      picker.delegate = context.coordinator
      return picker
    }
    func updateUIViewController(_ uiViewController: UIImagePickerController, context: Context) {}
    final class Coordinator: NSObject, UIImagePickerControllerDelegate,
      UINavigationControllerDelegate
    {
      let finish: (Data?) -> Void
      init(_ finish: @escaping (Data?) -> Void) { self.finish = finish }
      func imagePickerControllerDidCancel(_ picker: UIImagePickerController) { finish(nil) }
      func imagePickerController(
        _ picker: UIImagePickerController,
        didFinishPickingMediaWithInfo info: [UIImagePickerController.InfoKey: Any]
      ) {
        finish((info[.originalImage] as? UIImage)?.jpegData(compressionQuality: 0.87))
      }
    }
  }
#endif

private func registrationLabel(_ value: String) -> String {
  switch value {
  case "open": return String(localized: "Open enrollment")
  case "manual": return String(localized: "Request approval")
  case "invite": return String(localized: "Invitation ticket")
  case "email": return String(localized: "Email")
  default: return String(value.dropFirst(5)).capitalized
  }
}
