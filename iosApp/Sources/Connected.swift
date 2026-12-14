import CryptoKit
import Security
import SwiftUI

// Per-installation file key. Losing it never replaces the existing vault.
private struct AppleFiles: Sendable {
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
private struct AccountIndex: Codable {
  var profile: DeviceProfile?
  var contacts = [Entry]()
  struct Entry: Codable, Identifiable {
    var id = UUID().uuidString
    let route: String
    var invitation: String?
    // Optional for profiles written by earlier releases. Saved only in the sealed index.
    var drafts: [String: String]?
    var draftOrder: [String]?
  }
}

@MainActor final class ConnectedModel: ObservableObject {
  private var files: AppleFiles?
  @Published private var index = AccountIndex()
  private var access: DeviceAccess?
  private var peers = [String: RelayPeer]()
  @Published private(set) var views = [String: PeerView]()
  @Published private(set) var ids = [String]()
  @Published var display = ""
  @Published var selected: String?
  @Published var failed = false
  @Published var unavailable = false
  @Published var busy = false
  private var polling = false
  private(set) var directory: HandleDirectory?
  private(set) var serviceOrigin = ""
  @Published var firstContacts = 0
  private var nextCount = Date.distantPast
  var viewingHandles = false

  private func useService(_ service: DeviceAccess) throws {
    guard let files else { throw DeviceError.unavailable }
    access = service
    serviceOrigin = service.profile.origin
    directory = try HandleDirectory(access: service, stored: files.read("handles")) {
      try files.write($0, id: "handles")
    }
  }

  init() {
    do {
      let store = try AppleFiles()
      files = store
      if let bytes = try store.read("index") {
        index = try JSONDecoder().decode(AccountIndex.self, from: bytes)
        guard let profile = index.profile else { throw DeviceError.invalid }
        try useService(DeviceAccess(profile))
        display = profile.name
        for entry in index.contacts { try load(entry) }
      }
    } catch { unavailable = true }
  }
  private func load(_ entry: AccountIndex.Entry) throws {
    guard let files, let access else { throw DeviceError.invalid }
    let id = entry.id
    peers[id] = try RelayPeer(
      setupCode: entry.route, access: access, stored: files.read(id),
      persist: { try files.write($0, id: id) })
    ids.append(id)
  }
  private func persist() throws {
    guard let files else { throw DeviceError.unavailable }
    try files.write(JSONEncoder().encode(index), id: "index")
  }
  func draft(_ id: String, _ topic: String) -> String {
    index.contacts.first { $0.id == id }?.drafts?[topic] ?? ""
  }
  func draftTopic(_ id: String) -> String? {
    index.contacts.first { $0.id == id }?.draftOrder?.last
  }
  func edit(_ id: String, _ topic: String, _ body: String) {
    guard let i = index.contacts.firstIndex(where: { $0.id == id }) else { return }
    var entry = index.contacts[i]
    var drafts = entry.drafts ?? [:]
    var order = entry.draftOrder ?? []
    order.removeAll { $0 == topic }
    if body.isEmpty {
      drafts.removeValue(forKey: topic)
    } else {
      drafts[topic] = body
      if !body.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty { order.append(topic) }
    }
    entry.drafts = drafts
    entry.draftOrder = order
    index.contacts[i] = entry
    do { try persist() } catch { failed = true }
  }
  func invitation(_ id: String) -> String? { index.contacts.first { $0.id == id }?.invitation }
  func action(_ work: @escaping @MainActor () async throws -> Void) {
    guard !busy, !unavailable else { return }
    busy = true
    Task {
      defer { busy = false }
      do {
        try await work()
        failed = false
      } catch { failed = true }
    }
  }
  func create(_ name: String, _ origin: String, _ ticket: String) async throws {
    let profile = try DeviceProfile(
      name: name.trimmingCharacters(in: .whitespacesAndNewlines), origin: origin)
    // Store the signing key before consuming any single-use ticket.
    var pending: DeviceProfile?
    if let bytes = try files?.read("setup") {
      pending = try JSONDecoder().decode(DeviceProfile.self, from: bytes)
    }
    let chosen =
      (pending?.origin == origin && pending?.name == profile.name) ? (pending ?? profile) : profile
    let service = DeviceAccess(chosen)
    try files?.write(JSONEncoder().encode(chosen), id: "setup")
    if !ticket.isEmpty { _ = try await service.session(ticket: ticket) }
    index.profile = chosen
    try persist()
    try? files?.remove("setup")
    try useService(service)
    display = profile.name
  }
  func pair(_ text: String?) async throws {
    guard let access else { throw DeviceError.invalid }
    let code =
      text?.components(separatedBy: "/").last?.uppercased().filter { !$0.isWhitespace && $0 != "-" }
      ?? DeviceAccess.code()
    let setup = try await access.pair(code, create: text == nil)
    try await install(setup,invitation:text==nil ? code:nil)
  }
  func answer(_ request:HandleRequest,_ choice:HandleAnswer)async throws {
    guard let directory else {throw DeviceError.invalid}
    try await directory.answer(request,choice) { setup,code in
      try await self.install(setup,invitation:code)
    }
  }
  private func install(_ setup:String,invitation:String?) async throws {
    if let existing=index.contacts.first(where: {$0.route==setup}) {
      try persist()
      if peers[existing.id]==nil {try load(existing)}
      selected=existing.id
      return
    }
    let item = AccountIndex.Entry(route: setup, invitation: invitation)
    index.contacts.append(item)
    try persist()
    try load(item)
    selected = item.id
    try await refresh(item.id)
  }
  func poll() async {
    guard !busy, !unavailable, !polling else { return }
    polling = true
    defer { polling = false }
    if !viewingHandles, let directory, Date() >= nextCount, !Task.isCancelled {
      nextCount = Date().addingTimeInterval(15)
      if let count = try? await directory.count(), !Task.isCancelled { firstContacts = count }
    }
    for id in ids {
      if busy || Task.isCancelled { return }
      do { try await refresh(id) } catch { failed = true }
    }
  }
  private func refresh(_ id: String) async throws {
    guard let peer = peers[id] else { return }
    views[id] = await peer.view()
    if views[id]?.ended == true { return }
    try await peer.sync()
    guard peers[id] === peer else { return }
    views[id] = await peer.view()
    if views[id]?.name != nil, let i = index.contacts.firstIndex(where: { $0.id == id }),
      index.contacts[i].invitation != nil
    {
      index.contacts[i].invitation = nil
      try persist()
    }
  }
  func approve(_ id: String) async throws {
    guard let peer = peers[id] else { throw DeviceError.invalid }
    try await peer.approve()
    views[id] = await peer.view()
  }
  func send(_ id: String, _ topic: String, _ title: String, _ body: String) async throws {
    guard let peer = peers[id] else { throw DeviceError.invalid }
    let event = ChatEvent(topic: topic, title: title, body: body, writer: display)
    try await peer.send(topic: "", body: event.encoded())
    views[id] = await peer.view()
  }
  func remove(_ id: String) throws {
    guard !polling else { throw DeviceError.unavailable }
    index.contacts.removeAll { $0.id == id }
    try persist()
    peers.removeValue(forKey: id)
    views.removeValue(forKey: id)
    ids.removeAll { $0 == id }
    selected = nil
    try files?.remove(id)
  }
}

struct ConnectedInbox: View {
  @ObservedObject var model: ConnectedModel
  @Environment(\.scenePhase) private var phase
  @State private var name = ""
  @State private var relay: String = {
    let host = Bundle.main.object(forInfoDictionaryKey: "SprigsRelayHost") as? String ?? ""
    return host.isEmpty ? "http://127.0.0.1:8789" : "https://" + host
  }()
  @State private var query = ""
  @State private var ticket = ""
  @State private var handlePage: HandlePage?
  @State private var findAfterDismiss = false
  @State private var add = false
  @State private var credits = false
  @State private var code = ""
  var body: some View {
    Group {
      if model.unavailable {
        Text("Unable to open encrypted storage")
      } else if model.display.isEmpty {
        VStack(alignment: .leading, spacing: 22) {
          Text(
            Bundle.main.object(forInfoDictionaryKey: "CFBundleDisplayName") as? String ?? "Sprigs"
          ).font(.system(.largeTitle, design: .serif))
          Text("One chat for each person. A topic for each conversation.").font(.title2)
          TextField("Your name", text: $name).textFieldStyle(.roundedBorder)
          DisclosureGroup("Delivery service") {
            TextField("Address", text: $relay).textFieldStyle(.roundedBorder)
            SecureField("Invitation ticket", text: $ticket).textFieldStyle(.roundedBorder)
          }
          Button("Create profile") { model.action { try await model.create(name, relay, ticket) } }
            .buttonStyle(.borderedProminent).disabled(name.isEmpty || model.busy)
          Text("Sample data only").font(.footnote)
          if model.failed { Text("Check the service and try again.") }
        }.padding(28).frame(maxWidth: 510)
      } else {
        NavigationSplitView {
          List(selection: $model.selected) {
            if model.firstContacts > 0 {
              Button { handlePage = .requests } label: {
                Label("first_contacts", systemImage: "tray")
              }.badge(model.firstContacts)
            }
            ForEach(model.ids.filter { id in
              let view = model.views[id]
              return query.isEmpty || (view?.name ?? "").localizedCaseInsensitiveContains(query)
                || view?.direct.contains(where: { $0.title.localizedCaseInsensitiveContains(query) }) == true
            }, id: \.self) { id in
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
                    } else if let last = view?.direct.last {
                      let caption = last.body.isEmpty ? String(localized: "Message recalled") : last.body
                      let preview = caption.hasPrefix("sprigs://relay/") ? String(localized: "Invitation") : caption
                      Text((last.topic == "main" ? "" : last.title + " · ") + preview)
                        .font(.subheadline).foregroundStyle(.secondary).lineLimit(1)
                    }
                  }
                }
              }
            }
          }.navigationTitle("Inbox")
          .searchable(text: $query, prompt: "Search chats and topics")
          .toolbar {
            Menu {
              Button("my_handle") { handlePage = .manage }
              Button("first_contacts") { handlePage = .requests }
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
          .overlay { if model.ids.isEmpty && model.firstContacts == 0 { Button("Connect with someone") { add = true } } }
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
                let text = try? String(contentsOf: url, encoding: .utf8) {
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
        .sheet(isPresented: $add, onDismiss: {
          if findAfterDismiss { findAfterDismiss = false; handlePage = .find }
        }) {
          VStack(spacing: 18) {
            Button("find_handle") { findAfterDismiss = true; add = false }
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
            if model.failed { Text("Check the service and try again.") }
            Button("Cancel") { add = false }
          }.padding(28).frame(minWidth: 300)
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
      .task(id: phase) {
        guard phase == .active else { return }
        while !Task.isCancelled {
          await model.poll()
          do { try await Task.sleep(for: .seconds(3)) } catch { return }
        }
      }
  }
}

private struct AppleConversation: View {
  @ObservedObject var model: ConnectedModel
  let id: String
  @State private var topic = "main"
  @State private var newTitle = ""
  @State private var adding = false
  @State private var remove = false
  private var view: PeerView { model.views[id] ?? PeerView() }
  private var topics: [String: String] {
    var list = ["main": String(localized: "Main")]
    for line in view.direct where line.topic != "main" { list[line.topic] = line.title }
    return list
  }
  private var availableTitle: Bool {
    guard let title = ChatEvent.topicTitle(newTitle) else { return false }
    return !topics.values.contains { $0.lowercased() == title.lowercased() }
  }
  var body: some View {
    VStack(spacing: 16) {
      if view.ended {
        Text("Connection ended")
      } else if view.ready {
        HStack {
          Picker("Topic", selection: $topic) {
            ForEach(topics.keys.sorted(), id: \.self) { k in Text(topics[k] ?? "").tag(k) }
          }
          Spacer()
          Button("New topic") { adding.toggle() }
        }
        if adding {
          TextField("Topic name", text: $newTitle).textFieldStyle(.roundedBorder)
          if !newTitle.isEmpty && !availableTitle {
            Text("Choose a shorter, unused topic name (up to 64 characters).").font(.caption)
          }
        }
        ScrollViewReader { scroll in
          ScrollView {
            LazyVStack(spacing: 10) {
              ForEach(view.direct.filter { $0.topic == topic }) { line in
                Text(line.body.isEmpty ? String(localized: "Message recalled") : line.body)
                  .padding(12).background(
                    line.outgoing ? Color.orange.opacity(0.22) : Color.secondary.opacity(0.14),
                    in: RoundedRectangle(cornerRadius: 16)
                  )
                  .frame(maxWidth: .infinity, alignment: line.outgoing ? .trailing : .leading).id(
                    line.id)
              }
            }
          }.onChange(of: view.direct.last(where: { $0.topic == topic })?.id, initial: true) { _, _ in
            if let last = view.direct.last(where: { $0.topic == topic }) {
              scroll.scrollTo(last.id, anchor: .bottom)
            }
          }
        }
        HStack {
          let draft = adding ? "new" : topic
          TextField(
            "Message", text: Binding(get: { model.draft(id, draft) }, set: { model.edit(id, draft, $0) }),
            axis: .vertical
          ).textFieldStyle(.roundedBorder)
          Button("Send") {
            let body = model.draft(id, draft)
            let key = adding ? UUID().uuidString.lowercased() : topic
            let title = adding ? newTitle : (topic == "main" ? "" : topics[topic] ?? "")
            model.action {
              try await model.send(id, key, title, body)
              if model.draft(id, draft) == body { model.edit(id, draft, "") }
              adding = false
              newTitle = ""
              topic = key
            }
          }.disabled(
            model.busy
              || model.draft(id, draft).trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
              || (adding && !availableTitle))
        }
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
        if ready, let k = model.draftTopic(id) {
          if k == "new" { adding = true }
          else if topics[k] != nil { topic = k }
        }
      }
      .toolbar {
        Button {
          remove = true
        } label: {
          Image(systemName: "trash")
        }
      }
      .confirmationDialog("Remove locally?", isPresented: $remove) {
        Button("Remove", role: .destructive) { model.action { try model.remove(id) } }
      }
  }
}
