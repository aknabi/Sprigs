import AVFoundation
import PhotosUI
import SwiftUI
import UniformTypeIdentifiers

@MainActor struct AppleAttachment: View {
  @ObservedObject var model: ConnectedModel
  let id: String
  let topic: String
  let title: String
  @Binding var open: Bool
  @State private var choosingPhoto = false
  @Environment(\.scenePhase) private var phase
  @State private var importing = false
  @State private var capturing = false
  @State private var photo: PhotosPickerItem?
  @State private var staged: Data?
  @State private var label = ""
  @State private var mime = ""
  @State private var review = false
  // Another try is the same message.
  @State private var event = ""
  @State private var playback: AVAudioPlayer?
  private func stage(_ data: Data?, name: String, type: String) {
    guard let data, (1...MediaDescriptor.limit).contains(data.count) else {
      model.failed = true
      return
    }
    staged = data
    label = String(name.prefix(96))
    mime = type
    event = UUID().uuidString.lowercased()
    review = true
  }
  private func cancel() {
    playback?.stop()
    playback = nil
    staged = nil
    review = false
  }
  var body: some View {
    Group {
        Menu {
          Button { choosingPhoto = true } label: {
            Label("Photos", systemImage: "photo")
          }
          #if os(iOS)
            if UIImagePickerController.isSourceTypeAvailable(.camera) {
              Button("Take photo") { capturing = true }
            }
          #endif
          Button("Choose file") { importing = true }
        } label: {
          Label("Attach", systemImage: "plus.circle").labelStyle(.iconOnly)
        }
    }
    .photosPicker(isPresented: $choosingPhoto, selection: $photo, matching: .images)
    .onChange(of: choosingPhoto || photo != nil || importing || capturing || review) { _, value in
      open = value
    }
    .task(id: photo) {
      guard let item = photo else { return }
      let data = try? await item.loadTransferable(type: Data.self)
      guard !Task.isCancelled, model.selected == id else { return }
      let format = item.supportedContentTypes.first ?? .image
      stage(
        data, name: "Photo." + (format.preferredFilenameExtension ?? "jpg"),
        type: format.preferredMIMEType ?? "application/octet-stream")
      photo = nil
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
              try await model.attach(id, topic, title, label, mime, staged, as: event)
              review = false
            }
          }.disabled(model.busy).buttonStyle(.borderedProminent)
          if model.failed { Text("Check the service and try again.") }
        }
        // What is being sent can't be discarded any more.
        Button("Discard") { review = false }.disabled(model.busy)
      }.interactiveDismissDisabled(model.busy).padding().frame(minWidth: 300, minHeight: 260)
    }
    .onChange(of: phase) { _, value in
      if value == .background {
        photo = nil
        cancel()
      }
    }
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
