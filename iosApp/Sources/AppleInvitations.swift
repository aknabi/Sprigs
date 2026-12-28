import AVFoundation
import CoreImage
import CoreImage.CIFilterBuiltins
import CoreTransferable
import PhotosUI
import SwiftUI

enum InvitePage: String, Identifiable {
  case review, invites, scan, profiles, share, pending
  case quiet, privacy, identity, card
  var id: String { rawValue }
}

extension InviteIssue {
  var text: LocalizedStringKey {
    switch self {
    case .invalid: return "not_invite"
    case .service: return "service_code"
    case .otherService: return "review_other"
    case .ended: return "invite_ended"
    case .limited: return "invites_limit"
    case .unsupported: return "invites_unsupported"
    case .full: return "invites_full"
    case .replaced: return "profile_changed"
    }
  }
}

@MainActor struct IssueText: View {
  @ObservedObject var model: ConnectedModel
  var body: some View {
    if let issue = model.issue {
      Text(issue.text).font(.callout).foregroundStyle(.red)
    } else if model.failed {
      Text("Check the service and try again.").font(.callout).foregroundStyle(.red)
    }
  }
}

/// Asked for its link only when something is really shared. A screen can be a moment behind.
struct SharedInvitation: Transferable, Sendable {
  let link: String
  let until: Date
  static var transferRepresentation: some TransferRepresentation {
    ProxyRepresentation { (item: SharedInvitation) throws -> String in
      guard item.until > Date() else { throw InviteIssue.ended }
      return item.link
    }
  }
}

/// Drawn on this device. The name matters most here, where nothing else shows the profile.
struct InviteCode: View {
  let origin: String
  let code: String
  let name: String
  let until: Date
  private var link: String { Invitation.link(origin, code) }

  static func draw(_ text: String) -> CGImage? {
    let filter = CIFilter.qrCodeGenerator()
    filter.message = Data(text.utf8)
    filter.correctionLevel = "M"
    guard let image = filter.outputImage else { return nil }
    return CIContext().createCGImage(image, from: image.extent)
  }
  var body: some View {
    VStack(spacing: 16) {
      if let image = Self.draw(link) {
        Image(decorative: image, scale: 1).interpolation(.none).resizable().scaledToFit()
          .frame(maxWidth: 240).padding(18).background(.white, in: RoundedRectangle(cornerRadius: 14))
          .accessibilityElement().accessibilityLabel("qr_label")
      }
      Text(verbatim: Invitation.grouped(code)).font(.system(.title3, design: .monospaced))
        .textSelection(.enabled).multilineTextAlignment(.center)
      Text(verbatim: String(format: String(localized: "shared_name"), name)).fontWeight(.semibold)
      Text(verbatim: origin).font(.footnote).foregroundStyle(.secondary)
      ShareLink(
        item: SharedInvitation(link: link, until: until), preview: SharePreview(Text(verbatim: name))
      ).buttonStyle(.borderedProminent)
    }.padding()
  }
}

@MainActor struct InviteSheet: View {
  @ObservedObject var model: ConnectedModel
  @State var page: InvitePage
  let requests: () -> Void
  @State private var chosen: Invitation?
  @State private var shown: String?
  @State private var person = ""
  @Environment(\.dismiss) private var dismiss
  private var title: LocalizedStringKey {
    switch page {
    case .review: return "review_invite"
    case .invites: return "invites"
    case .scan: return "scan_code"
    case .profiles: return "profiles"
    case .share: return "show_qr"
    case .pending: return "pending_title"
    case .quiet: return "quiet_title"
    case .privacy: return "privacy_title"
    case .identity: return "identity_title"
    case .card: return "card_title"
    }
  }
  var body: some View {
    NavigationStack {
      Group {
        switch page {
        case .review: ReviewForm(model: model, chosen: chosen, close: { dismiss() })
        case .pending:
          PendingForm(
            model: model, close: { dismiss() },
            review: {
              chosen = $0
              page = .review
            },
            invite: {
              shown = $0
              page = .invites
            },
            requests: {
              dismiss()
              requests()
            },
            card: {
              person = $0
              page = .card
            })
        case .card: CardReview(model: model, id: person, done: { page = .pending })
        case .quiet: QuietForm(model: model)
        case .privacy: PrivacyForm(model: model)
        case .identity: IdentityForm(model: model)
        case .invites: InvitesForm(model: model, selected: $shown, close: { dismiss() })
        case .scan: ScanForm(model: model, found: { page = .review }, manual: { dismiss() })
        case .profiles:
          ProfilesForm(model: model, close: { dismiss() }, share: { page = .share })
        case .share:
          ShareForm(model: model, close: { dismiss() }, more: { page = .invites })
        }
      }
      .formStyle(.grouped)
      .navigationTitle(title)
      .toolbar {
        ToolbarItem(placement: .confirmationAction) { Button("Done") { dismiss() } }
      }
    }
    .frame(minWidth: 320, minHeight: 440)
    .onAppear { model.issue = nil }
  }
}

@MainActor private struct ReviewForm: View {
  @ObservedObject var model: ConnectedModel
  let chosen: Invitation?
  let close: () -> Void
  @State private var reviewing: Invitation?
  @State private var moving = false
  @State private var others = [AppleDelivery.Listed]()
  @State private var room = false

  private func move(_ item: Invitation, _ row: AppleDelivery.Listed) {
    guard let ticket = AppleDelivery.shared.ticket(for: model) else { return }
    model.action {
      try AppleDelivery.shared.change(to: row, carrying: item, from: ticket)
      close()
    }
  }
  private func move(_ item: Invitation, _ id: String) {
    guard let ticket = AppleDelivery.shared.ticket(for: model) else { return }
    model.action {
      try AppleDelivery.shared.change(to: id, carrying: item, from: ticket)
      close()
    }
  }
  var body: some View {
    Form {
      if let item = reviewing, model.held.contains(where: { $0.current && $0.item == item }) {
        let usable = model.usable(item)
        let sender = model.display
        Section {
          Text("review_intro")
          LabeledContent("review_service") {
            Text(verbatim: item.origin.isEmpty ? model.serviceOrigin : item.origin)
          }
          if usable {
            HStack(spacing: 12) {
              // No private portrait or unsent profile photo in the public preview.
              Portrait(name: sender, look: ProfileLook())
              VStack(alignment: .leading, spacing: 4) {
                Text("review_visible").font(.caption).foregroundStyle(.secondary)
                Text(verbatim: sender).font(.headline)
                Text("review_stays_private").font(.footnote).foregroundStyle(.secondary)
              }
            }
          } else {
            LabeledContent("review_profile") { Text(verbatim: sender) }
          }
        } footer: {
          Text(usable ? LocalizedStringKey("review_hint") : LocalizedStringKey("review_other"))
        }
        if usable {
          Button("Request connection") {
            let revision = AppleDelivery.shared.revision
            model.action {
              guard AppleDelivery.shared.revision == revision,
                AppleDelivery.shared.ticket(for: model) != nil
              else { throw ProfileChanged() }
              guard model.display == sender else { throw InviteIssue.replaced }
              guard model.held.contains(where: { $0.current && $0.item == item })
              else { throw InviteIssue.ended }
              try await model.accept(item)
              close()
            }
          }.disabled(model.busy || moving || model.deliveryPaused)
          if model.deliveryPaused { Label("service_paused", systemImage: "pause.circle") }
        }
        Section {
          if moving || !usable {
            ForEach(others) { row in
              // Another service always needs a profile that belongs to it.
              if item.origin.isEmpty || row.origin.isEmpty
                || Invitation.sameService(row.origin, item.origin)
              {
                Button { move(item, row) } label: { ProfileFace(row: row) }.disabled(row.unavailable)
              }
            }
            if usable {
              Button("Cancel") { moving = false }
            }
            if room {
              Button("profile_new") {
                if let id = AppleDelivery.shared.blank { move(item, id) }
              }
            }
          } else {
            Button("review_move") { moving = true }
          }
        }
        Button("review_later", action: close).disabled(model.busy)
        IssueText(model: model)
        Button("review_discard", role: .destructive) {
          model.action {
            try model.release(item)
            close()
          }
        }
      } else {
        Text("no_reviews")
      }
    }
    .onChange(of: chosen, initial: true) { _, selected in
      // An incoming link must never replace a different invitation mid-review.
      reviewing = selected ?? model.held.first(where: { $0.current })?.item
    }
    .onAppear {
      others = AppleDelivery.shared.listed.filter { $0.id != AppleDelivery.shared.profile }
      room = AppleDelivery.shared.blank != nil
    }
  }
}

@MainActor private struct InvitesForm: View {
  @ObservedObject var model: ConnectedModel
  @Binding var selected: String?
  let close: () -> Void
  @State private var creating = false
  @State private var label = ""
  @State private var uses = 5
  @State private var span = 86400
  @State private var confirming = false

  private func spanLabel(_ seconds: Int) -> LocalizedStringKey {
    switch seconds {
    case 900: return "span_15m"
    case 3600: return "span_1h"
    case 86400: return "span_1d"
    case 604800: return "span_7d"
    default: return "span_30d"
    }
  }
  @ViewBuilder private func row(_ item: ContactInvite) -> some View {
    Button {
      selected = item.id
    } label: {
      VStack(alignment: .leading) {
        if item.label.isEmpty { Text("invite_unlabelled") } else { Text(verbatim: item.label) }
        Text(verbatim: item.summary).font(.footnote).foregroundStyle(.secondary)
      }
    }
  }
  var body: some View {
    Form {
      if creating {
        TextField("invite_label", text: $label)
        Picker("invite_uses", selection: $uses) {
          ForEach(ContactInvite.uses, id: \.self) { Text(verbatim: String($0)).tag($0) }
        }
        Picker("invite_expiry", selection: $span) {
          ForEach(ContactInvite.spans, id: \.self) { Text(spanLabel($0)).tag($0) }
        }
        Section {
          Button("invite_create") {
            model.action {
              selected = try await model.createInvite(label, uses: uses, seconds: span)
              label = ""
              creating = false
            }
          }.disabled(model.busy || label.utf16.count > 40)
          Button("Cancel") { creating = false }
        } footer: {
          Text("invite_create_hint")
        }
      } else if let item = model.invites.first(where: { $0.id == selected }) {
        Section {
          if item.label.isEmpty { Text("invite_unlabelled") } else { Text(verbatim: item.label) }
          WhileValid(until: item.until) {
            Text(verbatim: item.summary).foregroundStyle(.secondary)
            if item.open {
              InviteCode(origin: model.serviceOrigin, code: item.code, name: model.display, until: item.until)
                .frame(maxWidth: .infinity)
              Button("show_code_only") {
                close()
                model.present(item.id)
              }
            }
          } ended: {
            Text(verbatim: item.summary).foregroundStyle(.secondary)
          }
          let filter = GuestFilter(id: item.id, label: item.label)
          if model.guestCount(filter) > 0 {
            Button {
              model.guests = filter
              model.selected = nil
              close()
            } label: {
              Text(
                verbatim: String(
                  format: String(localized: "invite_guests"), model.guestCount(filter)))
            }
          }
        }
        if item.active && item.until > Date() {
          Button("invite_revoke", role: .destructive) { confirming = true }.disabled(model.busy)
            .confirmationDialog("invite_revoke", isPresented: $confirming) {
              Button("invite_revoke", role: .destructive) {
                model.action { try await model.revokeInvite(item.id) }
              }
            } message: {
              Text("invite_revoke_info")
            }
        }
        Button("invites") { selected = nil }
      } else {
        Section {
          Button("invite_create") { creating = true }
        } footer: {
          Text("invites_intro")
        }
        Section("invites_active") {
          let active = model.invites.filter { $0.active && $0.until > Date() }
          if active.isEmpty { Text("invites_none") }
          ForEach(active) { row($0) }
        }
        let ended = model.invites.filter { !($0.active && $0.until > Date()) }
        if !ended.isEmpty { Section("invites_ended") { ForEach(ended) { row($0) } } }
      }
      IssueText(model: model)
      if model.busy { ProgressView() }
    }
    .onAppear { model.action { try await model.refreshInvites() } }
  }
}

// MARK: - Scanning

@MainActor private struct ScanForm: View {
  @ObservedObject var model: ConnectedModel
  let found: () -> Void
  let manual: () -> Void
  @Environment(\.scenePhase) private var phase
  @State private var photo: PhotosPickerItem?
  @State private var problem: LocalizedStringKey?
  @State private var camera = true

  private func use(_ text: String) {
    do {
      let item = try Invitation.parse(text)
      camera = false
      try model.hold(item)
      model.reviewing = false
      found()
    } catch {
      problem = (error as? InviteIssue)?.text ?? "Check the service and try again."
    }
  }
  var body: some View {
    Form {
      #if os(iOS)
        if camera && phase == .active {
          CodeCamera(found: use, failed: { problem = "no_camera" })
            .frame(height: 280).clipShape(RoundedRectangle(cornerRadius: 12))
            .accessibilityLabel("scan_code")
          Text("scan_hint").font(.footnote)
        }
      #endif
      PhotosPicker("scan_picture", selection: $photo, matching: .images)
      if let problem { Text(problem).foregroundStyle(.red) }
      Button("scan_manual") {
        camera = false
        manual()
      }
    }
    .onDisappear { camera = false }
    .task(id: photo) {
      guard let photo else { return }
      let data = try? await photo.loadTransferable(type: Data.self)
      guard !Task.isCancelled else { return }
      if let data, let text = Self.read(data) { use(text) } else { problem = "no_code" }
      self.photo = nil
    }
  }
  /// Decoded in memory by the system. No picture leaves the device.
  static func read(_ data: Data) -> String? {
    guard data.count <= 32 * 1024 * 1024, let image = CIImage(data: data) else { return nil }
    let detector = CIDetector(
      ofType: CIDetectorTypeQRCode, context: nil,
      options: [CIDetectorAccuracy: CIDetectorAccuracyHigh])
    return detector?.features(in: image).lazy.compactMap {
      ($0 as? CIQRCodeFeature)?.messageString
    }.first
  }
}

#if os(iOS)
  /// Runs only while this view is on screen. Removing the view for any reason ends the
  /// session, and a permission granted after that starts nothing.
  private struct CodeCamera: UIViewRepresentable {
    let found: (String) -> Void
    let failed: () -> Void

    final class Preview: UIView {
      override class var layerClass: AnyClass { AVCaptureVideoPreviewLayer.self }
      var video: AVCaptureVideoPreviewLayer? { layer as? AVCaptureVideoPreviewLayer }
    }
    final class Coordinator: NSObject, AVCaptureMetadataOutputObjectsDelegate {
      private let session = AVCaptureSession()
      private let queue = DispatchQueue(label: "sprigs.scan")
      private var active = true
      private var last = ""
      var found: (String) -> Void
      let failed: () -> Void
      init(found: @escaping (String) -> Void, failed: @escaping () -> Void) {
        self.found = found
        self.failed = failed
      }
      func start(_ view: Preview) {
        AVCaptureDevice.requestAccess(for: .video) { allowed in
          DispatchQueue.main.async { [weak self, weak view] in
            guard let self, let view, self.active else { return }
            self.configure(view, allowed)
          }
        }
      }
      private func configure(_ view: Preview, _ allowed: Bool) {
        let output = AVCaptureMetadataOutput()
        guard allowed, let device = AVCaptureDevice.default(for: .video),
          let input = try? AVCaptureDeviceInput(device: device), session.canAddInput(input),
          session.canAddOutput(output)
        else {
          failed()
          return
        }
        session.addInput(input)
        session.addOutput(output)
        guard output.availableMetadataObjectTypes.contains(.qr) else {
          failed()
          return
        }
        output.setMetadataObjectsDelegate(self, queue: .main)
        output.metadataObjectTypes = [.qr]
        view.video?.session = session
        view.video?.videoGravity = .resizeAspectFill
        queue.async { [session] in session.startRunning() }
      }
      func stop() {
        active = false
        queue.async { [session] in session.stopRunning() }
      }
      func metadataOutput(
        _ output: AVCaptureMetadataOutput, didOutput objects: [AVMetadataObject],
        from connection: AVCaptureConnection
      ) {
        guard active,
          let text = (objects.first as? AVMetadataMachineReadableCodeObject)?.stringValue,
          text != last
        else { return }
        last = text
        found(text)
      }
    }
    func makeCoordinator() -> Coordinator { Coordinator(found: found, failed: failed) }
    func makeUIView(context: Context) -> Preview {
      let view = Preview()
      context.coordinator.start(view)
      return view
    }
    func updateUIView(_ view: Preview, context: Context) { context.coordinator.found = found }
    static func dismantleUIView(_ view: Preview, coordinator: Coordinator) { coordinator.stop() }
  }
#endif

// MARK: - Profiles

/// Leaves a profile that was never finished. Its opened invitation goes along.
@MainActor struct ProfileReturn: View {
  @ObservedObject var model: ConnectedModel
  @State private var others = [AppleDelivery.Listed]()
  @State private var confirming = false
  private func leave(_ row: AppleDelivery.Listed) {
    guard let ticket = AppleDelivery.shared.ticket(for: model) else { return }
    let item = model.held.first?.item
    model.action { try AppleDelivery.shared.change(to: row, carrying: item, from: ticket) }
  }
  private func discard() {
    guard let ticket = AppleDelivery.shared.ticket(for: model) else { return }
    model.action { _ = try await AppleDelivery.shared.erase(ticket, anyway: false) }
  }
  var body: some View {
    // A group with a stable identity, so it can load the rows before there are any.
    VStack(alignment: .leading, spacing: 12) {
      ForEach(others) { row in
        Button {
          leave(row)
        } label: {
          HStack {
            Image(systemName: "arrow.uturn.backward")
            ProfileFace(row: row)
          }
        }.disabled(row.unavailable)
      }
      if !others.isEmpty {
        Button("setup_discard", role: .destructive) { confirming = true }
          .confirmationDialog("setup_discard", isPresented: $confirming, titleVisibility: .visible)
        {
          Button("setup_discard", role: .destructive) { discard() }
        } message: {
          Text("setup_discard_info")
        }
      }
    }
    .disabled(model.busy)
    .onAppear {
      others = AppleDelivery.shared.listed.filter { $0.id != AppleDelivery.shared.profile }
    }
  }
}

@MainActor private struct ProfilesForm: View {
  @ObservedObject var model: ConnectedModel
  let close: () -> Void
  let share: () -> Void
  @State private var editing: AppleDelivery.Listed?
  @State private var rows = [AppleDelivery.Listed]()
  @Environment(\.scenePhase) private var phase
  @State private var generation = 0
  @State private var counts = [String: ProfileKeeper.Counts]()
  @State private var refused = false
  @State private var removing = false
  @State private var typed = ""
  @State private var left = [Date]()
  @State private var room = true

  private func change(_ id: String) {
    guard let ticket = AppleDelivery.shared.ticket(for: model) else { return }
    model.action {
      try AppleDelivery.shared.change(to: id, from: ticket)
      close()
    }
  }
  private func change(_ row: AppleDelivery.Listed, sharing: Bool) {
    guard let ticket = AppleDelivery.shared.ticket(for: model) else { return }
    model.action {
      do {
        try AppleDelivery.shared.change(to: row, from: ticket, sharing: sharing)
        close()
      } catch InviteIssue.replaced {
        reload()
        throw InviteIssue.replaced
      }
    }
  }
  private func erase(anyway: Bool) {
    // The typed name belongs to this model. Bind the work to it before anything can suspend.
    guard let ticket = AppleDelivery.shared.ticket(for: model) else { return }
    model.action {
      left = try await AppleDelivery.shared.erase(ticket, anyway: anyway)
      if left.isEmpty { close() }
    }
  }
  private func reload() {
    counts.removeAll()
    generation += 1
    rows = AppleDelivery.shared.listed
    room = AppleDelivery.shared.blank != nil
  }
  private func include(_ row: AppleDelivery.Listed, _ enabled: Bool) {
    guard phase == .active, let ticket = AppleDelivery.shared.ticket(for: model) else { return }
    do {
      try AppleDelivery.shared.include(row, inOverview: enabled, from: ticket)
      refused = false
    } catch { refused = true }
    reload()
  }
  var body: some View {
    let visible = phase == .active && AppleDelivery.shared.ticket(for: model) != nil
    Form {
      // Keep the look editor alive when an image picker temporarily covers the app.
      if let row = editing {
        LookForm(model: model, row: row) {
          editing = nil
          reload()
        }
        IssueText(model: model)
      } else if visible {
        overview
        list
      }
    }
    .privacySensitive()
    .opacity(visible ? 1 : 0)
    .allowsHitTesting(visible)
    .accessibilityHidden(!visible)
    .onChange(of: phase, initial: true) { _, value in
      if value == .active, AppleDelivery.shared.ticket(for: model) != nil {
        reload()
      } else {
        rows.removeAll()
        counts.removeAll()
      }
    }
    .task(id: generation) {
      let run = generation
      guard phase == .active, let ticket = AppleDelivery.shared.ticket(for: model) else { return }
      for row in rows where row.included {
        let latest = await AppleDelivery.shared.overview(row, from: ticket)
        guard !Task.isCancelled, phase == .active, generation == run else { return }
        counts[row.identity] = latest
      }
    }
  }

  /// A deliberate tap uses the same checked switch as the full card below. No contact
  /// name, message, invitation, draft or search index crosses into this summary.
  @ViewBuilder private var overview: some View {
    if let current = rows.first(where: { $0.id == AppleDelivery.shared.profile }),
      !current.identity.isEmpty, !current.unavailable
    {
      Section {
        Toggle(isOn: Binding(get: { current.included }, set: { include(current, $0) })) {
          VStack(alignment: .leading) {
            Text("overview_include")
            Text(verbatim: current.look.label.isEmpty ? current.name : current.look.label)
              .font(.footnote).foregroundStyle(.secondary)
          }
        }.disabled(model.busy)
        if refused { Text("not_saved").foregroundStyle(.red) }
        ForEach(rows.filter(\.included)) { row in
          let mine = row.id == current.id
          Button {
            if mine { close() } else { change(row, sharing: false) }
          } label: {
            VStack(alignment: .leading, spacing: 4) {
              HStack {
                Text(verbatim: row.look.label.isEmpty ? row.name : row.look.label)
                  .fontWeight(.semibold)
                if mine { Image(systemName: "checkmark").accessibilityLabel("profile_current") }
              }
              Text(verbatim: row.origin).font(.caption).foregroundStyle(.secondary)
              if let value = counts[row.identity] {
                Text(verbatim: String(format: String(localized: "overview_counts"),
                  value.unread, value.pending)).font(.subheadline).monospacedDigit()
              } else {
                Text("overview_unavailable").font(.footnote).foregroundStyle(.secondary)
              }
            }
            .frame(maxWidth: .infinity, minHeight: 44, alignment: .leading)
            .contentShape(Rectangle())
          }
          .buttonStyle(.plain)
          .disabled(model.busy || counts[row.identity] == nil)
        }
        if rows.contains(where: \.included) {
          Button("overview_refresh") { reload() }
        }
      } header: {
        Text("overview_title")
      } footer: {
        Text("overview_info")
      }
    }
  }
  @ViewBuilder private var list: some View {
    Section {
      ForEach(rows) { row in
        let mine = row.id == AppleDelivery.shared.profile
        ProfileCard(
          row: row, open: { if mine { close() } else { change(row, sharing: false) } },
          share: { if mine { share() } else { change(row, sharing: true) } },
          edit: { editing = row })
      }
      if room {
        Button("profile_new") {
          if let id = AppleDelivery.shared.blank { change(id) }
        }
      } else {
        Text("profiles_full")
      }
    } footer: {
      Text("profiles_intro")
    }
    Section {
      DisclosureGroup("profile_remove", isExpanded: $removing) {
        Text("profile_remove_info").font(.callout)
        TextField(text: $typed, prompt: Text(verbatim: model.display)) {
          Text("Your name")
        }
        if let end = left.max() {
          Text(
            verbatim: String(
              format: String(localized: "profile_unrevoked"), left.count,
              end.formatted(date: .abbreviated, time: .shortened))
          ).foregroundStyle(.red)
          Button("profile_retry") { erase(anyway: false) }
          Button("profile_erase_anyway", role: .destructive) { erase(anyway: true) }
        } else {
          Button("profile_erase", role: .destructive) { erase(anyway: false) }
            .disabled(
              model.busy
                || typed.trimmingCharacters(in: .whitespacesAndNewlines) != model.display)
        }
      }
    }
    IssueText(model: model)
    if model.busy { ProgressView() }
  }
}
