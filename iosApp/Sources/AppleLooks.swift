import ImageIO
import PhotosUI
import SwiftUI
import UniformTypeIdentifiers

extension ProfileLook.Accent {
  var color: Color {
    switch self {
    case .orange: return Color(red: 0.97, green: 0.47, blue: 0.20)
    case .rose: return Color(red: 0.95, green: 0.65, blue: 0.68)
    case .plum: return Color(red: 0.80, green: 0.71, blue: 0.91)
    case .blue: return Color(red: 0.61, green: 0.78, blue: 0.92)
    case .teal: return Color(red: 0.56, green: 0.82, blue: 0.76)
    case .olive: return Color(red: 0.77, green: 0.81, blue: 0.49)
    }
  }
  var label: LocalizedStringKey { LocalizedStringKey("accent_" + rawValue) }
}
extension ProfileLook.Symbol {
  var icon: String {
    switch self {
    case .leaf: return "leaf"
    case .home: return "house"
    case .work: return "briefcase"
    case .study: return "book"
    case .heart: return "heart"
    case .star: return "star"
    case .music: return "music.note"
    case .travel: return "paperplane"
    }
  }
  var label: LocalizedStringKey { LocalizedStringKey("symbol_" + rawValue) }
}

enum LookPhoto {
  static func image(_ data: Data) -> CGImage? {
    CGImageSourceCreateWithData(data as CFData, nil).flatMap {
      CGImageSourceCreateImageAtIndex($0, 0, nil)
    }
  }
  /// Draws the picture again, upright, small and square. That drops its place and other metadata.
  static func shrink(
    _ data: Data, side: Int = 192, limit: Int = ProfileLook.photoLimit,
    qualities: [Double] = [0.85, 0.7, 0.5]
  ) -> Data? {
    guard data.count <= 32 * 1024 * 1024,
      let source = CGImageSourceCreateWithData(data as CFData, nil),
      let image = CGImageSourceCreateThumbnailAtIndex(
        source, 0,
        [
          kCGImageSourceCreateThumbnailFromImageAlways: true,
          kCGImageSourceCreateThumbnailWithTransform: true,
          kCGImageSourceThumbnailMaxPixelSize: 768,
        ] as CFDictionary),
      let space = CGColorSpace(name: CGColorSpace.sRGB),
      let pen = CGContext(
        data: nil, width: side, height: side, bitsPerComponent: 8, bytesPerRow: 0, space: space,
        bitmapInfo: CGImageAlphaInfo.noneSkipLast.rawValue)
    else { return nil }
    let edge = CGFloat(side)
    let scale = edge / CGFloat(min(image.width, image.height))
    let size = CGSize(width: CGFloat(image.width) * scale, height: CGFloat(image.height) * scale)
    pen.setFillColor(CGColor(red: 1, green: 1, blue: 1, alpha: 1))
    pen.fill(CGRect(x: 0, y: 0, width: edge, height: edge))
    pen.interpolationQuality = .high
    pen.draw(
      image,
      in: CGRect(origin: CGPoint(x: (edge - size.width) / 2, y: (edge - size.height) / 2), size: size))
    guard let small = pen.makeImage() else { return nil }
    for quality in qualities {
      let out = NSMutableData()
      guard
        let target = CGImageDestinationCreateWithData(
          out, UTType.jpeg.identifier as CFString, 1, nil)
      else { return nil }
      CGImageDestinationAddImage(
        target, small, [kCGImageDestinationLossyCompressionQuality: quality] as CFDictionary)
      if CGImageDestinationFinalize(target), out.length <= limit {
        return out as Data
      }
    }
    return nil
  }
}

/// Decorative. The name beside it says the same in words.
struct Portrait: View {
  let name: String
  let look: ProfileLook
  var size: CGFloat = 40
  var body: some View {
    ZStack {
      Circle().fill(look.accent.color)
      if let photo = look.photo.flatMap(LookPhoto.image) {
        // The accent stays visible as a ring.
        Image(decorative: photo, scale: 1).resizable().scaledToFill()
          .frame(width: size - max(2, size / 9), height: size - max(2, size / 9))
          .clipShape(Circle())
      } else if let symbol = look.symbol {
        Image(systemName: symbol.icon).font(.system(size: size * 0.44, weight: .semibold))
      } else {
        Text(verbatim: ProfileLook.initials(name).isEmpty ? "+" : ProfileLook.initials(name))
          .font(.system(size: size * 0.36, weight: .semibold))
      }
    }
    .foregroundStyle(Color(red: 0.14, green: 0.10, blue: 0.05))
    .frame(width: size, height: size).accessibilityHidden(true)
  }
}

private func beside(_ name: String, _ look: ProfileLook) -> String {
  look.label.isEmpty ? name : name + " · " + look.label
}

/// Who messages go out as: the name that chat knows, which can be an earlier one. The label is this device's own reminder and is never sent.
@MainActor struct SenderLine: View {
  let name: String
  @ObservedObject private var delivery = AppleDelivery.shared
  var body: some View {
    HStack(alignment: .top, spacing: 6) {
      Portrait(name: name, look: delivery.look, size: 18)
      Text(verbatim: String(format: String(localized: "sender"), beside(name, delivery.look)))
        // Never cut. It says who a message goes out as, and both names have a limit.
        .font(.footnote).foregroundStyle(.secondary).fixedSize(horizontal: false, vertical: true)
      Spacer(minLength: 0)
    }.accessibilityElement(children: .combine)
  }
}

/// The open profile at the top of the inbox. Leads to the others.
@MainActor struct OwnProfile: View {
  let name: String
  let quiet: Quiet
  let open: () -> Void
  @ObservedObject private var delivery = AppleDelivery.shared
  var body: some View {
    Button(action: open) {
      HStack {
        Portrait(name: name, look: delivery.look)
        VStack(alignment: .leading) {
          Text(verbatim: delivery.look.label.isEmpty ? name : delivery.look.label)
            .fontWeight(.semibold)
          if !delivery.look.label.isEmpty {
            Text(verbatim: name).font(.footnote).foregroundStyle(.secondary)
          }
          TimelineView(.periodic(from: .now, by: 20)) { context in
            if let text = quiet.text(context.date) {
              Label { Text(verbatim: text) } icon: { Image(systemName: "moon") }
                .font(.footnote).foregroundStyle(.secondary)
            }
          }
        }
        Spacer()
        Image(systemName: "chevron.up.chevron.down").foregroundStyle(.secondary)
          .accessibilityHidden(true)
      }
    }
    .accessibilityLabel(
      Text(verbatim: String(format: String(localized: "profiles_open"), beside(name, delivery.look))))
  }
}

/// The owner's label first, then the name contacts see.
struct ProfileFace: View {
  let row: AppleDelivery.Listed
  var body: some View {
    HStack(spacing: 12) {
      Portrait(name: row.name, look: row.look)
      VStack(alignment: .leading) {
        if row.unavailable {
          Text("profile_unavailable")
        } else if row.name.isEmpty {
          Text("profile_unnamed")
        } else {
          Text(verbatim: row.look.label.isEmpty ? row.name : row.look.label).fontWeight(.semibold)
          if !row.look.label.isEmpty {
            Text(verbatim: String(format: String(localized: "contacts_see"), row.name))
              .font(.footnote).foregroundStyle(.secondary)
          }
        }
        if !row.origin.isEmpty {
          Text(verbatim: row.origin).font(.footnote).foregroundStyle(.secondary)
        }
      }
    }
  }
}

@MainActor struct ProfileCard: View {
  let row: AppleDelivery.Listed
  let open: () -> Void
  let share: () -> Void
  let edit: () -> Void
  private var mine: Bool { row.id == AppleDelivery.shared.profile }
  private var facts: String {
    let alerts = String(
      localized: AppleDelivery.shared.enabled ? "fact_alerts_on" : "fact_alerts_off")
    let format =
      row.invites == 0
      ? String(localized: "fact_no_invites")
      : String(localized: mine ? "fact_invites" : "fact_invites_up_to")
    var parts = [alerts, row.invites == 0 ? format : String(format: format, row.invites)]
    if row.unread > 0 && !mine {
      parts.append(String(format: String(localized: "fact_unread"), row.unread))
    }
    if let text = row.quiet.text() { parts.append(text) }
    return parts.joined(separator: " · ")
  }
  private var title: String { row.look.label.isEmpty ? row.name : row.look.label }
  var body: some View {
    VStack(alignment: .leading, spacing: 10) {
      Button(action: open) {
        HStack(alignment: .top) {
          VStack(alignment: .leading, spacing: 4) {
            ProfileFace(row: row)
            if !row.name.isEmpty {
              Text(verbatim: facts).font(.footnote).foregroundStyle(.secondary)
            }
          }
          Spacer(minLength: 0)
          if mine { Image(systemName: "checkmark").accessibilityLabel("profile_current") }
        }.contentShape(Rectangle())
      }.buttonStyle(.plain).accessibilityAddTraits(mine ? .isSelected : [])
      if !row.name.isEmpty {
        HStack(spacing: 24) {
          Button("show_qr", action: share)
            .accessibilityLabel(Text(verbatim: String(localized: "show_qr") + " · " + title))
          Button("edit_look", action: edit)
            .accessibilityLabel(Text(verbatim: String(localized: "edit_look") + " · " + title))
        }.buttonStyle(.borderless).frame(minHeight: 44)
      }
    }
  }
}

@MainActor struct LookForm: View {
  @ObservedObject var model: ConnectedModel
  let row: AppleDelivery.Listed
  let done: () -> Void
  @State private var label = ""
  @State private var draft = ProfileLook()
  @State private var picked: PhotosPickerItem?
  @State private var loading = false
  @State private var bad = false

  private func swatch(
    _ name: LocalizedStringKey, _ look: ProfileLook, _ chosen: Bool, _ pick: @escaping () -> Void
  ) -> some View {
    Button(action: pick) {
      Portrait(name: row.name, look: look).padding(4)
        .overlay(Circle().stroke(chosen ? Color.accentColor : .clear, lineWidth: 2))
    }.buttonStyle(.plain).accessibilityLabel(name)
      .accessibilityAddTraits(chosen ? .isSelected : [])
  }
  private let columns = [GridItem(.adaptive(minimum: 52))]
  var body: some View {
    Section {
      HStack(spacing: 14) {
        Portrait(name: row.name, look: draft, size: 72)
        Text(verbatim: ProfileLook(label).label.isEmpty ? row.name : ProfileLook(label).label)
          .font(.title2)
      }
      TextField("look_label", text: $label)
        .onChange(of: label) { _, value in
          if value.utf16.count > ProfileLook.labelLimit { label = ProfileLook.clip(value) }
        }
    } footer: {
      Text(verbatim: String(format: String(localized: "look_info"), row.name))
    }
    Section("look_accent") {
      LazyVGrid(columns: columns) {
        ForEach(ProfileLook.Accent.allCases, id: \.self) { accent in
          swatch(accent.label, ProfileLook(accent: accent, symbol: draft.symbol), draft.accent == accent)
          { draft.accent = accent }
        }
      }
    }
    Section("look_symbol") {
      LazyVGrid(columns: columns) {
        swatch("symbol_initials", ProfileLook(accent: draft.accent), draft.symbol == nil) {
          draft.symbol = nil
        }
        ForEach(ProfileLook.Symbol.allCases, id: \.self) { symbol in
          swatch(symbol.label, ProfileLook(accent: draft.accent, symbol: symbol), draft.symbol == symbol)
          { draft.symbol = symbol }
        }
      }
    }
    Section {
      PhotosPicker("look_photo", selection: $picked, matching: .images)
      if draft.photo != nil || loading {
        Button("look_photo_remove") {
          // Ends the reading of a chosen one, which would otherwise come back.
          picked = nil
          loading = false
          draft.photo = nil
        }
      }
      if bad { Text("look_photo_bad").foregroundStyle(.red) }
    }
    Section {
      Button("Save") {
        let next = ProfileLook(
          label, accent: draft.accent, symbol: draft.symbol, photo: draft.photo)
        model.action {
          try AppleDelivery.shared.decorate(row, next)
          done()
        }
      }.disabled(model.busy || loading)
      if loading { ProgressView() }
      Button("Cancel", action: done)
    }
    .onAppear {
      label = row.look.label
      draft = row.look
    }
    // Another choice cancels this one, so the last picture wins.
    .task(id: picked) {
      guard let picked else { return }
      loading = true
      bad = false
      let data = try? await picked.loadTransferable(type: Data.self)
      let small = await Task.detached { data.flatMap { LookPhoto.shrink($0) } }.value
      guard !Task.isCancelled else { return }
      if let small { draft.photo = small } else { bad = true }
      loading = false
    }
  }
}

/// The open profile's invitations. Nothing is created here before a tap.
@MainActor struct ShareForm: View {
  @ObservedObject var model: ConnectedModel
  let close: () -> Void
  let more: () -> Void
  @State private var shown = true

  private func show(_ id: String) {
    close()
    model.present(id)
  }
  var body: some View {
    Form {
      Section {
        ForEach(model.offers, id: \.id) { offer in
          let invite = model.invites.first { $0.id == offer.id }
          Button {
            show(offer.id)
          } label: {
            VStack(alignment: .leading) {
              if let invite, !invite.label.isEmpty {
                Text(verbatim: invite.label)
              } else {
                Text(invite == nil ? LocalizedStringKey("one_time_code") : LocalizedStringKey("invite_unlabelled"))
              }
              Text(verbatim: offer.limits).font(.footnote).foregroundStyle(.secondary)
            }
          }
        }
        Button("new_one_time") {
          model.action {
            // Its reader may have closed this or gone on to something else.
            try await model.presentNew(while: { shown }, then: close)
          }
        }.disabled(model.busy)
        Button("new_reusable", action: more)
      } header: {
        Text(verbatim: String(format: String(localized: "share_as"), model.display))
      } footer: {
        Text(verbatim: String(format: String(localized: "shared_name"), model.display))
      }
      IssueText(model: model)
      if model.busy { ProgressView() }
    }
    .onAppear { shown = true }
    .onDisappear { shown = false }
  }
}

extension PresentedCode {
  var limits: String {
    let people =
      uses == 1
      ? String(localized: "for_one") : String(format: String(localized: "for_people"), uses)
    let end = until.formatted(date: .abbreviated, time: .shortened)
    return people + " · " + String(format: String(localized: "invite_until"), end)
  }
}

/// Takes the place of the whole inbox, so neither the screen nor VoiceOver gets anything else.
/// The code goes as soon as it was used, revoked or has expired.
@MainActor struct PresentedInvitation: View {
  @ObservedObject var model: ConnectedModel
  let code: PresentedCode
  @State private var ended = false
  private var works: Bool { !ended && model.offers(code) }
  var body: some View {
    ScrollView {
      VStack(spacing: 18) {
        if works, let image = InviteCode.draw(Invitation.link(model.serviceOrigin, code.code)) {
          Image(decorative: image, scale: 1).interpolation(.none).resizable().scaledToFit()
            .frame(maxWidth: 380).padding(24)
            .background(.white, in: RoundedRectangle(cornerRadius: 14))
            .accessibilityElement()
            .accessibilityLabel(
              Text(verbatim: String(format: String(localized: "qr_of"), model.display)))
        }
        Text(verbatim: model.display).font(.system(.largeTitle, design: .serif))
          .multilineTextAlignment(.center).accessibilityAddTraits(.isHeader)
        if works {
          Text(verbatim: code.limits).foregroundStyle(.secondary)
        } else {
          Text("invite_over").multilineTextAlignment(.center)
        }
        Button("Done") { model.endPresentation() }.buttonStyle(.borderedProminent)
          .controlSize(.large)
      }.padding(24).frame(maxWidth: .infinity)
    }
    .navigationTitle(Text(verbatim: ""))
    .task(id: code) {
      while !Task.isCancelled, code.until > Date() {
        try? await Task.sleep(for: .seconds(min(60, max(0.05, code.until.timeIntervalSinceNow))))
      }
      if !Task.isCancelled { ended = true }
    }
  }
}
