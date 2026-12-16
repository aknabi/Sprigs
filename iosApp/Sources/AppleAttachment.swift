import AVFoundation
import PhotosUI
import SwiftUI
import UniformTypeIdentifiers

@MainActor struct AppleAttachment: View {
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
