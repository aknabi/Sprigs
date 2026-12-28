import ImageIO
import SwiftUI
import UniformTypeIdentifiers

@MainActor struct AppleConversation: View {
  @ObservedObject var model: ConnectedModel
  let id: String
  let covered: Bool
  /// Where the inbox search found something that was said.
  var sought: Line?
  var initialTopic: String? = nil
  @ObservedObject private var recorder = VoiceRecorder.shared
  @AppStorage("appLock") private var locks = false
  @Environment(\.scenePhase) private var phase
  @State private var routed = false
  @State private var searching = false
  @State private var attachmentOpen = false
  @State private var clearing = false
  @State private var clearThrough: String?
  @State private var clearFailed = false
  @State private var actions: Line?
  @State private var previewOpen = false
  @State private var showing: Line?
  @State private var topic = "main"
  @State private var adding = false
  @State private var sentAt = Date.distantPast
  @State private var newTitle = ""
  @State private var rename = false
  @State private var localTitle = ""
  @State private var remove = false
  @State private var noting = false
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
  private var reading: Bool {
    phase == .active && !covered && !noting && !exporting && !remove && !rename
      && !searching && !attachmentOpen && !clearing && !clearFailed
      && showing == nil && actions == nil && !previewOpen && model.selected == id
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
        if !adding && (!lines.isEmpty || !model.draft(id, topic).isEmpty) {
          Divider()
          Button("thread_clear", role: .destructive) {
            clearThrough = lines.last?.id
            clearing = true
          }.disabled(model.busy || recording)
        }
      } label: {
        Label(title(topic), systemImage: "chevron.down").lineLimit(1)
      }
      Spacer()
      if !adding {
        Button { searching = true } label: {
          Label("thread_search", systemImage: "magnifyingglass").labelStyle(.iconOnly)
            .frame(minWidth: 44, minHeight: 44)
        }.disabled(recording).accessibilityIdentifier("thread-search")
      }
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

  private func save(_ file: MediaDescriptor, _ name: String) {
    model.action {
      exported = AppleDocument(bytes: try await model.download(file))
      filename = String(name.prefix(96)).components(
        separatedBy: CharacterSet(charactersIn: "/\\:").union(.controlCharacters)
      ).joined(separator: "_")
      exporting = true
    }
  }
  private var place: VoiceRecorder.Place {
    .init(model: ObjectIdentifier(model), chat: id, topic: topic)
  }
  private var recording: Bool {
    !adding && (recorder.place == place || recorder.drafts[place] != nil)
  }
  @ViewBuilder private func bubble(_ line: Line) -> some View {
    VStack(alignment: .leading, spacing: 4) {
      if !line.writer.isEmpty && !line.outgoing { Text(line.writer).font(.caption.bold()) }
      if line.deliveryUnconfirmed == true {
        Text("mls_uncertain").font(.caption).foregroundStyle(.secondary)
      } else if model.waits(id, line) {
        Text("line_waiting").font(.caption).foregroundStyle(.secondary)
      }
      if !line.body.isEmpty, let quote = quoted(line.replyTo) {
        HStack(spacing: 6) {
          RoundedRectangle(cornerRadius: 2).fill(Color.accentColor).frame(width: 3)
          VStack(alignment: .leading) {
            if !quote.writer.isEmpty { Text(quote.writer).bold() }
            Text(quote.body).lineLimit(2)
          }.font(.caption).foregroundStyle(.secondary)
        }.fixedSize(horizontal: false, vertical: true)
      }
      if line.isVoice {
        VoiceBubble(model: model, id: id, line: line)
      } else if model.voice(id, line.id)?.cleaned == true {
        Text("voice_cleaned").foregroundStyle(.secondary)
      } else if !line.body.isEmpty, let file = line.file {
        if file.photoKey != nil {
          InlinePhoto(
            model: model, file: file, name: line.body,
            active: reading, open: { showing = line }
          )
        }
        Button {
          save(file, line.body)
        } label: {
          Label(line.body, systemImage: "arrow.down.circle")
        }
      } else {
        Text(line.body.isEmpty ? String(localized: "Message recalled") : line.body)
      }
      HStack(spacing: 6) {
        if let time = line.localTime {
          Text(time, style: .time).font(.caption2).foregroundStyle(.secondary)
        }
        Button { actions = line } label: {
          Label("thread_actions", systemImage: "ellipsis").labelStyle(.iconOnly)
            .frame(minWidth: 40, minHeight: 28).contentShape(Rectangle())
        }.buttonStyle(.plain)
      }
    }.padding(.horizontal, 12).padding(.top, 10).padding(.bottom, 4)
      .background(
        line.outgoing ? Color.orange.opacity(0.22) : Color.secondary.opacity(0.14),
        in: RoundedRectangle(cornerRadius: 16)
      )
      #if os(iOS)
        .contextMenu { messageActions(line) } preview: {
          Text(verbatim: line.body).padding().lineLimit(6)
            .onAppear { previewOpen = true }
            .onDisappear { previewOpen = false }
        }
      #else
        .contextMenu { messageActions(line) }
      #endif
      .frame(maxWidth: .infinity, alignment: line.outgoing ? .trailing : .leading)
  }

  @ViewBuilder private func messageActions(_ line: Line) -> some View {
    if line.isVoice, let file = line.file {
      let keeps = model.voice(id, line.id)?.keep == true
      Button(keeps ? "voice_unkeep" : "voice_keep") {
        actions = nil
        model.action {
          do {
            let done = try await model.keepVoice(id, line, !keeps)
            if !done { VoicePlayer.shared.problem = (line.id, "voice_gone") }
          } catch MediaIssue.gone {
            VoicePlayer.shared.problem = (line.id, "voice_gone")
          }
        }
      }
      Button("voice_save") {
        actions = nil
        save(file, line.body)
      }
      if model.voice(id, line.id)?.words != nil {
        Button("voice_forget") {
          actions = nil
          model.action { _ = try model.noteVoice(id, line) { $0.words = nil } }
        }
      }
    }
    if !line.body.isEmpty {
      Button("Reply") {
        actions = nil
        adding = false
        reply = line.id
      }
      if line.outgoing {
        if topics.count > 1 {
          Menu("Move") {
            ForEach(topics.keys.sorted().filter { $0 != topic }, id: \.self) { key in
              Button(title(key)) {
                actions = nil
                model.action {
                  try await model.change(
                    id, line, to: key, title: key == "main" ? "" : topics[key] ?? "")
                }
              }
            }
          }
        }
        Button("Recall for everyone", role: .destructive) {
          actions = nil
          model.action { try await model.change(id, line) }
        }
      }
    }
    Button("Delete for me", role: .destructive) {
      actions = nil
      model.erase(id, line)
    }
  }

  private func leave() {
    recorder.finish(true)
    recorder.problem = nil
    VoicePlayer.shared.stop()
  }
  private var history: some View {
    TopicHistory(
      lines: lines, active: reading,
      unread: model.unread(id).filter { $0.topic == topic }.count,
      target: initialTopic == nil && sought?.topic == topic ? sought?.id : nil,
      read: { if reading { model.read(id, topic, through: $0) } },
      bubble: { bubble($0) }
    ).id(topic)
  }
  @ViewBuilder private var composer: some View {
    let draft = adding ? "new" : topic
    if model.deliveryPaused {
      Label("service_paused", systemImage: "pause.circle").font(.footnote)
    }
    if let source = quoted(reply), !adding {
      HStack {
        Text(source.body).font(.caption).lineLimit(2)
        Spacer()
        Button("Cancel") { reply = "" }
      }
    }
    if recording {
      // Pausing delivery must leave Stop, Discard and local playback available.
      VoicePanel(model: model, place: place, title: topic == "main" ? "" : topics[topic] ?? "")
    } else {
    HStack {
      if !adding {
        AppleAttachment(
          model: model, id: id, topic: topic, title: topic == "main" ? "" : topics[topic] ?? "",
          open: $attachmentOpen
        ).id(topic).disabled(model.deliveryPaused)
      }
      TextField(
        "Message",
        text: Binding(get: { model.draft(id, draft) }, set: { model.edit(id, draft, $0) }),
        axis: .vertical
      )
      .textFieldStyle(.roundedBorder).lineLimit(1...5)
      .accessibilityIdentifier("composer")
      .onAppear { NavigationReport.shared.record(.composerReady) }
      // One button, for whichever makes sense.
      if !adding, model.draft(id, draft).trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
        Button {
          // The second half of a double tap on Send must not open the microphone.
          guard Date().timeIntervalSince(sentAt) > 0.4 else { return }
          VoicePlayer.shared.stop()
          recorder.start(place)
        } label: {
          Label("voice_record", systemImage: "mic.fill").labelStyle(.iconOnly)
            .frame(minWidth: 44, minHeight: 44)
        }.disabled(model.busy || model.deliveryPaused)
      } else {
      Button("Send") {
        let key = adding ? UUID().uuidString.lowercased() : topic
        let original = adding ? newTitle : (topic == "main" ? "" : topics[topic] ?? "")
        let reference = quoted(reply)?.id ?? ""
        model.action {
          try await model.sendDraft(id, draft, to: key, original, reply: reference)
          sentAt = Date()
          adding = false
          newTitle = ""
          topic = key
          if reply == reference { reply = "" }
        }
      }.disabled(
        model.deliveryPaused || model.busy || model.draft(id, draft).trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
          || (adding && !availableTitle))
      }
    }
    }
    if let problem = recorder.problem {
      Text(problem).font(.footnote).foregroundStyle(.red)
    }
  }

  @ViewBuilder private func members(_ g: AppleGroup) -> some View {
    Menu {
      ForEach(g.members, id: \.id) { member in
        if g.owner == nil && !g.closed {
          Menu(member.name) {
            Button("Remove", role: .destructive) {
              model.action { try model.modify(id) { $0.expel(member.id, display: model.nameFor(id)) } }
            }
          }
        } else {
          Text(member.name)
        }
      }
      if g.owner == nil && !g.closed && g.mls?.direct != true {
        Menu("Invite someone") {
          ForEach(
            model.contacts.filter { person in
              (g.mls == nil || model.localContact(person))
                && !g.members.contains(where: { $0.id == person })
            },
            id: \.self
          ) { person in
            Button(model.called(person) ?? "") {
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
  private var conversation: some View {
    VStack(spacing: 14) {
      if view.ended {
        Text("Connection ended")
      } else if view.ready {
        if routed {
          topicMenu
          SenderLine(name: model.nameFor(id))
          history
          composer
        }
      } else if let group {
        Text(group.name).font(.title2)
        Text(group.members.first?.name ?? "")
        if group.mls != nil { Text("mls_join_hint").font(.footnote) }
        if group.mls?.checkpoint != nil {
          Text("mls_wait")
        } else {
          Button("Join group") { model.action { try model.modify(id) { try $0.join() } } }
            .buttonStyle(.borderedProminent)
        }
      } else if let code = view.fingerprint, view.name != nil {
        Text("Compare all eight groups over a trusted channel. Stop if they differ.")
        Text(code).font(.system(.title3, design: .monospaced))
        if let via = model.via(id) {
          Text(
            verbatim: via.isEmpty
              ? String(localized: "via_unlabelled")
              : String(format: String(localized: "via_invite"), via)
          ).font(.footnote).foregroundStyle(.secondary)
        }
        if model.reconnectMatch(id) == true {
          Text("repair_same")
        }
        if model.reconnectMatch(id) == false {
          Label("repair_wrong", systemImage: "exclamationmark.shield").foregroundStyle(.red)
        } else if view.approved {
          Text("Waiting for approval")
        } else {
          Button("Codes match · Accept") { model.action { try await model.approve(id) } }
            .buttonStyle(.borderedProminent)
        }
      } else if let offer = model.offers.first(where: { $0.id == id }) {
        WhileValid(until: offer.until) {
          ScrollView {
            InviteCode(
              origin: model.serviceOrigin, code: offer.code, name: model.display, until: offer.until)
            Button("show_code_only") { model.present(id) }
          }
        } ended: {
          Text("pending_expired")
        }
      } else if model.pending.expired.contains(id) {
        Text("pending_expired")
      } else {
        ProgressView()
        Text("pending_answer")
      }
    }.padding().navigationTitle(model.called(id) ?? String(localized: "Invitation"))
      .onAppear { NavigationReport.shared.record(.conversation) }
      .onChange(of: view.ready, initial: true) { _, ready in
        guard ready != routed else { return }
        routed = ready
        if ready {
          if let initialTopic, topics[initialTopic] != nil {
            topic = initialTopic
          } else if let sought {
            topic = sought.topic
          } else if let k = model.draftTopic(id) {
            if k == "new" { adding = true } else if topics[k] != nil { topic = k }
          } else {
            topic = model.unread(id).last?.topic ?? "main"
          }
        }
      }
      .toolbar {
        if let group { members(group) }
        if group == nil && view.ready {
          Button {
            noting = true
          } label: {
            Label("contact_details", systemImage: "person.text.rectangle")
          }
        }
        if group?.closed != true {
          Button {
            remove = true
          } label: {
            Label("Remove", systemImage: "trash")
          }
        }
      }
      // Leaving a topic turns the microphone off. What was said waits there.
      .onChange(of: topic) { _, _ in
        leave()
        attachmentOpen = false
        previewOpen = false
      }
      .onChange(of: phase) { _, now in
        if now == .background {
          recorder.leave(locked: locks)
          VoicePlayer.shared.stop()
        }
      }
      .onDisappear { leave() }
  }

  var body: some View {
    conversation
      .sheet(isPresented: $searching) {
        TopicSearch(model: model, id: id, topic: topic)
      }
      .sheet(item: $actions) { selected in
        NavigationStack {
          List {
            if let current = lines.first(where: { $0.id == selected.id }) {
              if !current.body.isEmpty {
                Text(verbatim: current.body).lineLimit(4).textSelection(.enabled)
              }
              messageActions(current)
            } else {
              Text("Message recalled")
            }
          }
          .navigationTitle("thread_actions")
          .toolbar { Button("Done") { actions = nil } }
        }
        #if os(macOS)
          .frame(minWidth: 360, minHeight: 320)
        #else
          .presentationDetents([.medium, .large])
        #endif
      }
      #if os(iOS)
        .fullScreenCover(item: $showing) { line in
          PhotoViewer(model: model, chat: id, line: line)
        }
      #else
        .sheet(item: $showing) { line in
          PhotoViewer(model: model, chat: id, line: line).frame(minWidth: 580, minHeight: 420)
        }
      #endif
      .confirmationDialog("thread_clear", isPresented: $clearing) {
        Button("thread_clear", role: .destructive) {
          if model.clearTopic(id, topic, through: clearThrough) {
            reply = ""
            VoicePlayer.shared.stop()
          } else {
            clearFailed = true
          }
        }
      } message: {
        Text("thread_clear_info")
      }
      .alert("thread_clear_failed", isPresented: $clearFailed) { Button("Done", role: .cancel) {} }
      .sheet(isPresented: $noting) {
        ContactSheet(model: model, id: id)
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

@MainActor private struct InlinePhoto: View {
  let model: ConnectedModel
  let file: MediaDescriptor
  let name: String
  let active: Bool
  let open: () -> Void
  @ObservedObject private var preferences = PhotoPreferences.shared
  @State private var image: CGImage?
  @State private var attempt = 0
  @State private var failed = false
  @State private var unsupported = false

  @State private var manual = false
  @State private var consumed = 0
  @State private var loading = false
  private struct Request: Equatable {
    let active: Bool
    let automatic: Bool
    let attempt: Int
  }

  var body: some View {
    ZStack {
      if let image {
        Button(action: open) {
          Image(image, scale: 1, orientation: .up, label: Text(verbatim: name))
            .resizable().scaledToFit()
            .clipShape(RoundedRectangle(cornerRadius: 10))
        }
        .buttonStyle(.plain)
        .accessibilityLabel("thread_open_photo")
        .accessibilityIdentifier("inline-photo")
      } else if unsupported {
        Image(systemName: "photo.badge.exclamationmark")
          .accessibilityLabel("photo_unavailable")
      } else if failed {
        Button { attempt += 1 } label: { Label("Retry", systemImage: "arrow.clockwise") }
      } else if manual && !loading {
        Button { attempt += 1 } label: { Label("photo_load", systemImage: "photo") }
      } else if active {
        ProgressView()
      }
    }
    // Reserve room before the transfer finishes so the reader's scroll position stays put.
    .frame(width: 208, height: 156)
    .disabled(model.deliveryPaused && image == nil)
    .task(id: Request(active: active, automatic: preferences.automatic && !model.deliveryPaused, attempt: attempt)) {
      guard active, image == nil, !unsupported else { return }
      let cached = model.cachedPhoto(file)
      // Tapping Load authorizes one transfer only, even after a later network change.
      let permitted = !model.deliveryPaused && (preferences.automatic || attempt != consumed)
      consumed = attempt
      manual = !permitted && cached == nil
      guard !manual else { return }
      failed = false
      loading = true
      defer { loading = false }
      do {
        let data: Data
        if let cached { data = cached }
        else { data = try await model.download(file) }
        try Task.checkCancellation()
        let thumbnail = await Self.thumbnail(data)
        try Task.checkCancellation()
        image = thumbnail
        unsupported = thumbnail == nil
      } catch {
        if !Task.isCancelled { failed = true }
      }
    }
  }

  /// Never render documents or vector content based on a sender's MIME label. Inspect the
  /// actual raster format and dimensions first, then downsample and orient only frame zero.
  nonisolated static func thumbnail(_ data: Data, edge: Int = 640) async -> CGImage? {
    guard let source = CGImageSourceCreateWithData(data as CFData, nil),
      let type = CGImageSourceGetType(source),
      ["public.jpeg", "public.png", "org.webmproject.webp", "com.compuserve.gif",
       "public.heic", "public.heif", "public.avif"].contains(type as String),
      let info = CGImageSourceCopyPropertiesAtIndex(source, 0, nil) as? [CFString: Any],
      let width = info[kCGImagePropertyPixelWidth] as? Int,
      let height = info[kCGImagePropertyPixelHeight] as? Int,
      (1...16000).contains(width), (1...16000).contains(height), width * height <= 64_000_000
    else { return nil }
    let options: [CFString: Any] = [
      kCGImageSourceCreateThumbnailFromImageAlways: true,
      kCGImageSourceCreateThumbnailWithTransform: true,
      kCGImageSourceShouldCacheImmediately: true,
      kCGImageSourceThumbnailMaxPixelSize: edge,
    ]
    return CGImageSourceCreateThumbnailAtIndex(source, 0, options as CFDictionary)
  }
}

@MainActor private struct PhotoViewer: View {
  @ObservedObject var model: ConnectedModel
  let chat: String
  let line: Line
  @Environment(\.scenePhase) private var phase
  @Environment(\.dismiss) private var dismiss
  @State private var image: CGImage?
  @State private var failed = false
  @State private var attempt = 0

  private var available: Bool {
    model.selected == chat && model.lines(chat).contains {
      $0.id == line.id && !$0.body.isEmpty && $0.file?.photoKey != nil
    }
  }

  var body: some View {
    ZStack {
      Color.black.ignoresSafeArea()
      if phase == .active && available {
        if let image {
          ZoomablePhoto(image: image, name: line.body)
        } else if failed {
          Button("Retry") { attempt += 1 }.buttonStyle(.bordered)
        } else {
          ProgressView().tint(.white)
        }
      }
    }
    .safeAreaInset(edge: .top) {
      HStack {
        Spacer()
        Button("Done") { dismiss() }
          .font(.headline).padding().accessibilityIdentifier("photo-done")
      }.background(.black)
    }
    .preferredColorScheme(.dark)
    .privacySensitive()
    .onChange(of: available) { _, visible in if !visible { dismiss() } }
    .onChange(of: phase) { _, state in if state == .background { dismiss() } }
    .task(id: attempt) {
      guard available, let file = line.file else { dismiss(); return }
      failed = false
      do {
        let data = try await model.download(file)
        try Task.checkCancellation()
        let full = await InlinePhoto.thumbnail(data, edge: 2560)
        try Task.checkCancellation()
        image = full
        failed = full == nil
      } catch {
        if !Task.isCancelled { failed = true }
      }
    }
  }
}

private struct ZoomablePhoto: View {
  let image: CGImage
  let name: String
  @State private var zoom: CGFloat = 1
  @State private var pan = CGSize.zero
  @GestureState private var pinch: CGFloat = 1
  @GestureState private var drag = CGSize.zero

  private func bounded(_ value: CGFloat) -> CGFloat { min(max(1, value), 6) }
  private func limit(_ change: CGSize, in size: CGSize, scale: CGFloat) -> CGSize {
    let ratio = min(size.width / CGFloat(image.width), size.height / CGFloat(image.height))
    let maxX = max(0, (CGFloat(image.width) * ratio * scale - size.width) / 2)
    let maxY = max(0, (CGFloat(image.height) * ratio * scale - size.height) / 2)
    return CGSize(
      width: min(maxX, max(-maxX, change.width + pan.width)),
      height: min(maxY, max(-maxY, change.height + pan.height)))
  }
  private func setZoom(_ value: CGFloat, in size: CGSize) {
    zoom = bounded(value)
    pan = limit(.zero, in: size, scale: zoom)
  }

  var body: some View {
    GeometryReader { area in
      let scale = bounded(zoom * pinch)
      let magnify = MagnifyGesture()
        .updating($pinch) { value, state, _ in state = value.magnification }
        .onEnded { value in setZoom(zoom * value.magnification, in: area.size) }
      let move = DragGesture()
        .updating($drag) { value, state, _ in state = value.translation }
        .onEnded { value in pan = limit(value.translation, in: area.size, scale: zoom) }
      Image(image, scale: 1, orientation: .up, label: Text(verbatim: name))
        .resizable().scaledToFit()
        .frame(width: area.size.width, height: area.size.height)
        .scaleEffect(scale).offset(limit(drag, in: area.size, scale: scale))
        .contentShape(Rectangle())
        .gesture(magnify.simultaneously(with: move))
        .onTapGesture(count: 2) { setZoom(zoom > 1 ? 1 : 2, in: area.size) }
    }
    .clipped()
    .safeAreaInset(edge: .bottom) {
      HStack(spacing: 28) {
        Button { zoom = bounded(zoom / 2); pan = .zero } label: {
          Label("thread_zoom_out", systemImage: "minus.magnifyingglass")
        }.disabled(zoom == 1)
        Button { zoom = 1; pan = .zero } label: {
          Label("thread_fit", systemImage: "arrow.down.right.and.arrow.up.left")
        }.disabled(zoom == 1)
        Button { zoom = bounded(zoom * 2) } label: {
          Label("thread_zoom_in", systemImage: "plus.magnifyingglass")
        }.disabled(zoom == 6).accessibilityIdentifier("photo-zoom-in")
      }.labelStyle(.iconOnly).font(.title2).buttonStyle(.bordered).padding(10)
        .frame(maxWidth: .infinity).background(.black)
    }
  }
}
