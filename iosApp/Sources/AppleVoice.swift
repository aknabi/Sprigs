import AVFoundation
import Speech
import SwiftUI

// Voice messages: recording for review, one player for a chat, and writing out on this device.

private func clock(_ seconds: Double) -> String {
  String(format: "%d:%02d", Int(seconds) / 60, Int(seconds) % 60)
}

/// The samples of a voice message, read once. AVFoundation needs a file, so one exists for a moment.
private struct Sound: @unchecked Sendable {
  let buffer: AVAudioPCMBuffer
  var seconds: Double { Double(buffer.frameLength) / buffer.format.sampleRate }
  var wave: String {
    guard let samples = buffer.floatChannelData?[0] else { return "" }
    return VoiceNote.wave(VoiceNote.bars, Int(buffer.frameLength)) { samples[$0] }
  }
  init(_ data: Data) throws {
    let url = FileManager.default.temporaryDirectory.appendingPathComponent(
      "voice-" + UUID().uuidString + ".m4a")
    defer { try? FileManager.default.removeItem(at: url) }
    #if os(iOS)
      try data.write(to: url, options: [.completeFileProtection])
    #else
      try data.write(to: url)
    #endif
    let file = try AVAudioFile(forReading: url)
    guard file.length > 0, file.length < 48000 * 60 * 30,
      let buffer = AVAudioPCMBuffer(
        pcmFormat: file.processingFormat, frameCapacity: AVAudioFrameCount(file.length))
    else { throw DeviceError.invalid }
    try file.read(into: buffer)
    self.buffer = buffer
  }
}

/// Speech to text by this device or not at all. A request that can't stay here is never made.
enum OfflineSpeech {
  /// The reader's own languages that this device recognizes without a network.
  static func languages() -> [Locale] {
    Array(
      Locale.preferredLanguages.prefix(6).map(Locale.init(identifier:)).filter {
        SFSpeechRecognizer(locale: $0)?.supportsOnDeviceRecognition == true
      }.prefix(3))
  }
  static func write(_ data: Data, _ language: Locale) async throws -> String {
    let allowed = await withCheckedContinuation { next in
      SFSpeechRecognizer.requestAuthorization { next.resume(returning: $0 == .authorized) }
    }
    try Task.checkCancellation()
    guard allowed, let recognizer = SFSpeechRecognizer(locale: language),
      recognizer.supportsOnDeviceRecognition
    else { throw DeviceError.unavailable }
    let sound = try await Task.detached { try Sound(data) }.value
    try Task.checkCancellation()
    let request = SFSpeechAudioBufferRecognitionRequest()
    // Fails rather than sending anything to Apple.
    request.requiresOnDeviceRecognition = true
    request.shouldReportPartialResults = false
    request.addsPunctuation = true
    request.append(sound.buffer)
    request.endAudio()
    let job = Job()
    return try await withTaskCancellationHandler {
      try await withCheckedThrowingContinuation { next in
        job.start(next) { done in
          recognizer.recognitionTask(with: request) { result, error in
            if let result, result.isFinal {
              done(.success(result.bestTranscription.formattedString))
            } else if let error {
              done(.failure(error))
            }
          }
        }
      }
    } onCancel: {
      job.cancel()
    }
  }
  /// Answers once, whatever the recognizer calls afterwards.
  private final class Job: @unchecked Sendable {
    private let lock = NSLock()
    private var next: CheckedContinuation<String, Error>?
    private var task: SFSpeechRecognitionTask?
    private var over = false
    private func finish(_ result: Result<String, Error>) {
      let waiting = lock.withLock {
        over = true
        defer { next = nil }
        return next
      }
      waiting?.resume(with: result)
    }
    func start(
      _ continuation: CheckedContinuation<String, Error>,
      _ work: (@escaping (Result<String, Error>) -> Void) -> SFSpeechRecognitionTask
    ) {
      lock.withLock { next = continuation }
      if lock.withLock({ over }) { return finish(.failure(CancellationError())) }
      let running = work { self.finish($0) }
      // Cancelled while it was starting.
      if lock.withLock({ task = running; return over }) { running.cancel() }
    }
    func cancel() {
      lock.withLock { task }?.cancel()
      finish(.failure(CancellationError()))
    }
  }
}

/// A finished recording. In memory only, at the chat and topic where it was made.
struct VoiceDraft {
  /// Its message gets this ID, so another try is the same message.
  let id = UUID().uuidString.lowercased()
  let data: Data
  let wave: String
  let seconds: Double
}

/// One recording at a time, for the whole app.
@MainActor final class VoiceRecorder: NSObject, ObservableObject, AVAudioRecorderDelegate {
  static let shared = VoiceRecorder()
  struct Place: Hashable {
    let model: ObjectIdentifier
    let chat: String
    let topic: String
  }
  enum State { case waiting, recording }
  @Published private(set) var place: Place?
  @Published private(set) var state = State.waiting
  @Published private(set) var levels = [Float](repeating: 0, count: VoiceNote.bars)
  @Published private(set) var seconds = 0.0
  @Published private(set) var drafts = [Place: VoiceDraft]()
  @Published var problem: LocalizedStringKey?
  private var recorder: AVAudioRecorder?
  private var work: Task<Void, Never>?

  private override init() {
    super.init()
    // One can be left if the app was killed while it recorded.
    let files = FileManager.default
    for left in (try? files.contentsOfDirectory(
      at: files.temporaryDirectory, includingPropertiesForKeys: nil)) ?? []
    where left.lastPathComponent.hasPrefix("voice-") { try? files.removeItem(at: left) }
    #if os(iOS)
      // A call or another app takes the microphone. What was said until then stays for review.
      NotificationCenter.default.addObserver(
        forName: AVAudioSession.interruptionNotification, object: nil, queue: .main
      ) { note in
        // Its end is reported too, and may come after the next recording began.
        let type = note.userInfo?[AVAudioSessionInterruptionTypeKey] as? UInt
        guard type == AVAudioSession.InterruptionType.began.rawValue else { return }
        Task { @MainActor in VoiceRecorder.shared.finish(true) }
      }
    #endif
  }
  func start(_ here: Place) {
    finish(true)
    problem = nil
    place = here
    state = .waiting
    seconds = 0
    levels = levels.map { _ in 0 }
    work = Task {
      let allowed = await AVCaptureDevice.requestAccess(for: .audio)
      // Permission can come long after its question was left.
      guard !Task.isCancelled, place == here else { return }
      guard allowed else { return fail() }
      let url = FileManager.default.temporaryDirectory.appendingPathComponent(
        "voice-" + UUID().uuidString + ".m4a")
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
        audio.isMeteringEnabled = true
        recorder = audio
        guard audio.record(forDuration: VoiceNote.limit) else { throw DeviceError.unavailable }
        state = .recording
        while !Task.isCancelled, audio.isRecording {
          audio.updateMeters()
          levels.removeFirst()
          levels.append(max(0, min(1, (audio.averagePower(forChannel: 0) + 50) / 50)))
          seconds = audio.currentTime
          try? await Task.sleep(for: .milliseconds(100))
        }
        // It reached its end by itself.
        if !Task.isCancelled { finish(true) }
      } catch {
        try? FileManager.default.removeItem(at: url)
        recorder = nil
        fail()
      }
    }
  }
  private func fail() {
    place = nil
    problem = "voice_unavailable"
  }
  /// Turns the microphone off at once.
  func finish(_ keep: Bool) {
    work?.cancel()
    work = nil
    guard let here = place else { return }
    place = nil
    guard let audio = recorder else { return }
    recorder = nil
    audio.stop()
    #if os(iOS)
      try? AVAudioSession.sharedInstance().setActive(false, options: .notifyOthersOnDeactivation)
    #endif
    let data = keep ? try? Data(contentsOf: audio.url) : nil
    try? FileManager.default.removeItem(at: audio.url)
    guard keep else { return }
    guard let data, data.count <= MediaDescriptor.limit, let sound = try? Sound(data),
      sound.seconds >= 0.3
    else {
      problem = "voice_nothing"
      return
    }
    drafts[here] = VoiceDraft(data: data, wave: sound.wave, seconds: sound.seconds)
  }
  func drop(_ here: Place) { drafts[here] = nil }
  /// The app was left. With a lock, nothing of it stays.
  func leave(locked: Bool) {
    finish(!locked)
    if locked { drafts = [:] }
  }
}

/// One sound at a time.
@MainActor final class VoicePlayer: NSObject, ObservableObject, AVAudioPlayerDelegate {
  static let shared = VoicePlayer()
  @Published private(set) var id: String?
  @Published private(set) var playing = false
  @Published private(set) var loading = false
  @Published private(set) var position = 0.0
  @Published private(set) var seconds = 0.0
  @Published private(set) var speed = VoiceNote.speeds[0]
  @Published var problem: (id: String, text: LocalizedStringKey)?
  private var player: AVAudioPlayer?
  private var ticking: Task<Void, Never>?

  func stop(_ only: String? = nil) {
    guard only == nil || only == id else { return }
    ticking?.cancel()
    player?.stop()
    player = nil
    id = nil
    playing = false
    loading = false
    position = 0
    // The length of this one is not the length of the next.
    seconds = 0
  }
  func toggle(_ next: String, learn: @escaping (String, Double) -> Void, load: @escaping () async throws -> Data)
  {
    problem = nil
    if id == next, let player {
      if player.isPlaying { player.pause() } else { player.play() }
      tick()
      return
    }
    stop()
    id = next
    loading = true
    ticking = Task {
      do {
        let data = try await load()
        let sound = try await Task.detached { try Sound(data) }.value
        // Only the newest press counts.
        guard !Task.isCancelled, id == next else { return }
        learn(sound.wave, sound.seconds)
        #if os(iOS)
          try? AVAudioSession.sharedInstance().setCategory(.playback)
          try? AVAudioSession.sharedInstance().setActive(true)
        #endif
        let audio = try AVAudioPlayer(data: data)
        audio.delegate = self
        audio.enableRate = true
        audio.rate = speed
        player = audio
        seconds = audio.duration
        loading = false
        audio.play()
        tick()
      } catch {
        guard !Task.isCancelled, id == next else { return }
        stop()
        switch error {
        case MediaIssue.gone: problem = (next, "voice_gone")
        case MediaIssue.limited: problem = (next, "voice_limited")
        default: problem = (next, "voice_broken")
        }
      }
    }
  }
  private func tick() {
    ticking?.cancel()
    playing = player?.isPlaying == true
    ticking = Task {
      while !Task.isCancelled, let player {
        position = player.currentTime
        playing = player.isPlaying
        if !playing { return }
        try? await Task.sleep(for: .milliseconds(100))
      }
    }
  }
  func seek(_ to: Double) {
    player?.currentTime = to
    position = to
  }
  func faster() {
    let at = VoiceNote.speeds.firstIndex(of: speed) ?? 0
    speed = VoiceNote.speeds[(at + 1) % VoiceNote.speeds.count]
    player?.rate = speed
  }
  nonisolated func audioPlayerDidFinishPlaying(_ player: AVAudioPlayer, successfully flag: Bool) {
    Task { @MainActor in
      self.playing = false
      self.seek(0)
    }
  }
}

private struct Bars: View {
  let heights: [Double]
  let played: Double
  var body: some View {
    GeometryReader { area in
      HStack(spacing: 2) {
        ForEach(Array(heights.enumerated()), id: \.offset) { i, height in
          Capsule().fill(
            Double(i) < played * Double(heights.count) ? Color.accentColor : Color.secondary.opacity(0.5)
          ).frame(height: max(3, height * area.size.height))
        }
      }.frame(maxHeight: .infinity)
    }.frame(height: 30).accessibilityHidden(true)
  }
}

/// Play, position and speed. The same for a message and for a recording under review.
@MainActor struct VoiceControls: View {
  let id: String
  let wave: String?
  let seconds: Double?
  let learn: (String, Double) -> Void
  let load: () async throws -> Data
  @ObservedObject private var player = VoicePlayer.shared
  private var here: Bool { player.id == id }
  private var total: Double { here && player.seconds > 0 ? player.seconds : seconds ?? 0 }
  private var at: Double { here ? player.position : 0 }
  private var heights: [Double] {
    let known = (wave ?? "").compactMap(\.hexDigitValue)
    return known.count == VoiceNote.bars
      ? known.map { 0.1 + Double($0) * 0.06 } : [Double](repeating: 0.2, count: VoiceNote.bars)
  }
  var body: some View {
    VStack(alignment: .leading, spacing: 4) {
      HStack(spacing: 10) {
        Button {
          player.toggle(id, learn: learn, load: load)
        } label: {
          Image(systemName: here && player.playing ? "pause.fill" : "play.fill").frame(
            width: 44, height: 44)
        }
        .buttonStyle(.plain).disabled(here && player.loading)
        .accessibilityLabel(here && player.playing ? "voice_pause" : "voice_play")
        ZStack {
          Bars(heights: heights, played: total > 0 ? at / total : 0)
          // The slider does the work. The bars are only its picture.
          Slider(
            value: Binding(get: { min(at, max(total, 0.1)) }, set: { if here { player.seek($0) } }),
            in: 0...max(total, 0.1)
          )
          .opacity(0.02).disabled(!here || player.loading)
          .accessibilityLabel("voice_position")
          .accessibilityValue(Text(verbatim: clock(at) + " / " + clock(total)))
        }.frame(minWidth: 90)
        if total > 0 {
          Text(verbatim: clock(at) + " / " + clock(total)).font(.footnote.monospacedDigit())
            .foregroundStyle(.secondary).accessibilityHidden(true)
        }
        Button {
          player.faster()
        } label: {
          Text(verbatim: player.speed.formatted() + "×").font(.footnote.weight(.semibold)).frame(
            minWidth: 40, minHeight: 44)
        }.buttonStyle(.plain)
          .accessibilityLabel(
            Text(verbatim: String(format: String(localized: "voice_speed"), player.speed.formatted())))
      }
      if let problem = player.problem, problem.id == id {
        Text(problem.text).font(.footnote).foregroundStyle(.red)
      }
    }
  }
}

/// Takes the place of the message field while something is recorded or waits for review.
@MainActor struct VoicePanel: View {
  @ObservedObject var model: ConnectedModel
  let place: VoiceRecorder.Place
  let title: String
  @ObservedObject private var recorder = VoiceRecorder.shared

  var body: some View {
    if recorder.place == place {
      HStack(spacing: 12) {
        Button("Discard", role: .destructive) { recorder.finish(false) }
        if recorder.state == .waiting {
          Text("voice_waiting")
          Spacer()
        } else {
          Image(systemName: "record.circle").foregroundStyle(.red).accessibilityLabel(
            "voice_recording")
          Bars(heights: recorder.levels.map { Double($0) }, played: 1)
          Text(verbatim: clock(recorder.seconds) + " / " + clock(VoiceNote.limit)).font(
            .footnote.monospacedDigit())
          Button("Stop") { recorder.finish(true) }.buttonStyle(.borderedProminent)
        }
      }.frame(minHeight: 44)
    } else if let draft = recorder.drafts[place] {
      VStack(spacing: 6) {
        VoiceControls(
          id: draft.id, wave: draft.wave, seconds: draft.seconds, learn: { _, _ in },
          load: { draft.data })
        HStack {
          Button("Discard", role: .destructive) {
            VoicePlayer.shared.stop(draft.id)
            recorder.drop(place)
          }.disabled(model.busy)
          Spacer()
          Button("Send") {
            VoicePlayer.shared.stop(draft.id)
            model.action {
              // If this throws, nothing of it was sent and it stays here. Otherwise it is stored for
              // sending, also while the service is away.
              let line = try await model.attach(
                place.chat, place.topic, title, "Voice.m4a", "audio/mp4", draft.data, as: draft.id)
              recorder.drop(place)
              if let sent = model.lines(place.chat).first(where: { $0.id == line }) {
                _ = try? model.noteVoice(place.chat, sent) {
                  $0.wave = draft.wave
                  $0.seconds = draft.seconds
                }
              }
            }
          }.buttonStyle(.borderedProminent).disabled(model.busy || model.deliveryPaused)
        }
      }
    }
  }
}

/// A voice message in the history. Nothing is fetched before someone plays it.
@MainActor struct VoiceBubble: View {
  @ObservedObject var model: ConnectedModel
  let id: String
  let line: Line
  @State private var languages = [Locale]()
  @State private var writing: Task<Void, Never>?
  @State private var turn = 0
  @State private var failed = false
  private var note: VoiceNote? { model.voice(id, line.id) }

  private func load() async throws -> Data {
    guard let file = line.file else { throw MediaIssue.gone }
    return try await model.download(file)
  }
  private func write(_ language: Locale) {
    VoicePlayer.shared.stop()
    cancel()
    failed = false
    let mine = turn
    writing = Task {
      do {
        let data = try await load()
        try Task.checkCancellation()
        let words = try await OfflineSpeech.write(data, language)
        guard mine == turn else { return }
        // It may have been recalled or removed meanwhile. Then there is nothing to add to.
        if !Task.isCancelled, !words.isEmpty {
          _ = try model.noteVoice(id, line) { $0.words = String(words.prefix(12000)) }
        }
        failed = words.isEmpty
      } catch { if mine == turn { failed = !Task.isCancelled } }
      if mine == turn { writing = nil }
    }
  }
  // At once, even while the system still answers. What comes later belongs to nobody.
  private func cancel() {
    turn += 1
    writing?.cancel()
    writing = nil
  }
  var body: some View {
    VStack(alignment: .leading, spacing: 6) {
      VoiceControls(
        id: line.id, wave: note?.wave, seconds: note?.seconds,
        learn: { wave, seconds in
          guard note?.wave == nil else { return }
          _ = try? model.noteVoice(id, line) {
            $0.wave = wave
            $0.seconds = seconds
          }
        }, load: load)
      if let words = note?.words {
        Text(verbatim: words).textSelection(.enabled)
          .accessibilityLabel(
            Text(verbatim: String(format: String(localized: "voice_words"), words)))
      } else if writing != nil {
        HStack {
          ProgressView()
          Text("voice_writing").font(.footnote)
          Button("Cancel") { cancel() }
        }
      } else {
        ForEach(languages, id: \.identifier) { language in
          Button {
            write(language)
          } label: {
            Text("voice_write")
              + Text(
                verbatim: languages.count > 1
                  ? " · "
                    + (Locale.current.localizedString(forIdentifier: language.identifier) ?? "")
                  : "")
          }.font(.footnote)
        }
        if failed { Text("voice_write_failed").font(.footnote).foregroundStyle(.red) }
      }
      if note?.keep == true {
        Label("voice_kept", systemImage: "pin").font(.caption).foregroundStyle(.secondary)
      }
    }
    .frame(minWidth: 240, maxWidth: 400)
    .task { languages = OfflineSpeech.languages() }
    .onDisappear { cancel() }
  }
}

/// How long voice messages stay. Off until someone turns it on, and it says what goes at once.
@MainActor struct VoiceCleanup: View {
  @ObservedObject var model: ConnectedModel
  let changed: () -> Void
  @State private var asked: Int?

  private func span(_ days: Int) -> String {
    days == 0
      ? String(localized: "voice_never") : String(format: String(localized: "voice_after"), days)
  }
  private func turn(_ days: Int) {
    model.action {
      try await model.setVoiceDays(days)
      changed()
    }
  }
  var body: some View {
    Picker(
      "voice_cleanup",
      selection: Binding(get: { model.voiceDays }, set: { if $0 == 0 { turn(0) } else { asked = $0 } })
    ) {
      ForEach([0] + VoiceNote.days, id: \.self) { Text(verbatim: span($0)).tag($0) }
    }
    .confirmationDialog(
      Text(verbatim: String(localized: "voice_cleanup") + " · " + span(asked ?? 0)),
      isPresented: Binding(get: { asked != nil }, set: { if !$0 { asked = nil } }),
      titleVisibility: .visible, presenting: asked
    ) { days in
      let due = model.dueVoices(days).count
      Button(role: .destructive) {
        turn(days)
      } label: {
        Text(
          verbatim: due == 0
            ? String(localized: "voice_turn_on")
            : String(format: String(localized: "voice_remove_now"), due))
      }
    } message: { _ in
      Text("voice_cleanup_info")
    }
  }
}
