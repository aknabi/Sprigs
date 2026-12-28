import UIKit
import XCTest

/// Leaving the app and coming back, with the real app, a disposable relay on this machine and
/// made-up people. Ben is the app's own client in this process. Prints states, never screens.
@MainActor final class ResumeTests: XCTestCase {
  /// Beside the tests in the simulator, because Xcode starts this process again after some failures
  /// while the app keeps its contact. The script deletes the simulator.
  private final class Memory: ProfileStorage, @unchecked Sendable {
    private static let file = FileManager.default.temporaryDirectory.appending(path: "ben.json")
    private let lock = NSLock()
    private var records = [String: Data]()
    init() {
      if let data = try? Data(contentsOf: Self.file) {
        records = (try? JSONDecoder().decode([String: Data].self, from: data)) ?? [:]
      }
    }
    private func change(_ id: String, _ data: Data?) {
      lock.withLock {
        records[id] = data
        try? JSONEncoder().encode(records).write(to: Self.file, options: .atomic)
      }
    }
    func read(_ id: String) -> Data? { lock.withLock { records[id] } }
    func write(_ data: Data, id: String) { change(id, data) }
    func remove(_ id: String) { change(id, nil) }
  }
  private static var ben: ConnectedModel?
  private let app = XCUIApplication()
  private let system = XCUIApplication(bundleIdentifier: "com.apple.springboard")
  /// The inbox and a chat share the screen.
  private var wide: Bool { UIDevice.current.userInterfaceIdiom == .pad }

  private func named(_ id: String) -> XCUIElement {
    app.descendants(matching: .any).matching(identifier: id).firstMatch
  }
  private var row: XCUIElement { named("chat") }
  private var composer: XCUIElement { named("composer") }
  private var add: XCUIElement { app.buttons["Add"].firstMatch }
  private var chatOpen: Bool { composer.exists && (wide || !add.exists) }

  private func note(_ text: String) { print("RESUME " + text) }
  private func pause(_ seconds: Double) async { try? await Task.sleep(for: .seconds(seconds)) }
  private func until(_ seconds: Double = 10, _ good: () async throws -> Bool) async rethrows -> Bool {
    let end = Date().addingTimeInterval(seconds)
    repeat {
      if try await good() { return true }
      await pause(0.3)
    } while Date() < end
    return false
  }
  private func need(_ what: String, _ seconds: Double = 30, _ good: () async throws -> Bool) async throws {
    guard try await until(seconds, good) else {
      XCTFail(what)
      throw DeviceError.unavailable
    }
  }

  /// Pairs once. Each test then starts the app afresh, with everything it had stored.
  @discardableResult private func start() async throws -> ConnectedModel {
    continueAfterFailure = true
    if wide { XCUIDevice.shared.orientation = .landscapeLeft }
    if Self.ben == nil { Self.ben = try await pair() }
    app.terminate()
    app.launch()
    try await need("the inbox") { row.exists }
    await pause(1)
    return try XCTUnwrap(Self.ben)
  }
  private func pair() async throws -> ConnectedModel {
    let memory = Memory()
    let ben = ConnectedModel { memory }
    if let id = ben.ids.first, ben.views[id]?.ready == true { return ben }
    try await ben.create("Ben", "http://127.0.0.1:8789", "")
    try await ben.pair(nil)
    let code = try XCTUnwrap(ben.offers.first?.code)
    app.launch()
    let name = app.textFields["Your name"]
    try await need("setup") { name.exists }
    name.tap()
    name.typeText("Ann")
    app.buttons["Create profile"].tap()
    let connect = app.buttons["Connect with someone"]
    try await need("an empty inbox") { connect.exists }
    connect.tap()
    let field = app.textFields["Invitation code or link"]
    try await need("the code field") { field.exists }
    field.tap()
    field.typeText(code)
    app.buttons["Request connection"].tap()
    let id = try XCTUnwrap(ben.ids.first)
    let accept = app.buttons["Codes match · Accept"]
    try await need("codes to compare") {
      await ben.poll()
      return ben.views[id]?.identity != nil && accept.exists
    }
    accept.tap()
    try await ben.approve(id)
    try await need("a trusted contact") {
      await ben.poll()
      return ben.views[id]?.ready == true && chatOpen
    }
    return ben
  }
  private func open(_ when: String) async throws {
    row.tap()
    let good = await until(6) { chatOpen }
    note(when + ": " + (good ? "opened" : "did NOT open"))
    if !good { throw XCTFailure("the chat opens " + when) }
  }
  private struct XCTFailure: Error, CustomStringConvertible {
    let description: String
    init(_ text: String) { description = text }
  }
  /// The chat is really gone, so a composer seen later is a new one.
  private func closed(_ when: String) async {
    let good = await until(6) { !composer.exists && add.exists && row.exists }
    note(when + ": " + (good ? "the inbox, no chat" : "NOT the plain inbox"))
    XCTAssert(good, "the chat is closed " + when)
  }
  /// Compact only. In a wide window there is nothing to go back from.
  private func back() async {
    XCTAssertFalse(wide)
    app.navigationBars.buttons.element(boundBy: 0).tap()
    await closed("after Back")
  }
  /// Behind what is there already. Whole words, because a tap on a misspelt one selects it.
  private func type(_ text: String) {
    composer.coordinate(withNormalizedOffset: CGVector(dx: 0.95, dy: 0.5)).tap()
    composer.typeText(text)
  }
  private func home(_ seconds: Double) async {
    XCUIDevice.shared.press(.home)
    let gone = await until(5) { app.state != .runningForeground }
    XCTAssert(gone, "the app left the screen")
    await pause(seconds)
    app.activate()
    XCTAssert(app.wait(for: .runningForeground, timeout: 10))
  }
  private var draft: String { composer.value as? String ?? "" }
  /// The number beside Ben, wherever this system tells it.
  private var badge: String? {
    guard named("chat-unread").exists else { return nil }
    return (row.value as? String).flatMap { $0.isEmpty ? nil : $0 }
  }
  /// The draft is there, and this composer is alive. A field with nothing in it tells its prompt.
  private func edit(_ before: String, _ when: String) async -> String {
    XCTAssertEqual(draft, before, "the draft stays " + when)
    type(" ok")
    let edited = await until(5) { draft == before + " ok" }
    XCTAssert(edited, "the draft can be edited " + when)
    return before + " ok"
  }
  /// Leaves nothing for the next test, whose row would tell this draft.
  private func empty() async {
    type(String(repeating: XCUIKeyboardKey.delete.rawValue, count: 40))
    let gone = await until(5) { !draft.contains("Hello") }
    XCTAssert(gone, "the draft is gone")
  }
  /// The app's cover, and not the gesture, is the proof that something lay over it.
  private func controlCenter() async throws {
    // The gesture that closes it also leaves the app there.
    if wide { throw XCTSkip("Check Control Center on an iPad by hand.") }
    func drag(_ x: Double, _ from: Double, _ to: Double) {
      system.coordinate(withNormalizedOffset: CGVector(dx: x, dy: from)).press(
        forDuration: 0.1, thenDragTo: system.coordinate(withNormalizedOffset: CGVector(dx: x, dy: to)))
    }
    let cover = app.images.matching(NSPredicate(format: "identifier == 'lock.fill'")).firstMatch
    drag(0.93, 0.005, 0.7)
    let covered = await until(5) { cover.exists }
    note("Control Center covered the app: \(covered)")
    guard covered else {
      throw XCTSkip("Control Center did not open in this simulator. Check it on a device.")
    }
    drag(0.5, 0.995, 0.4)
    try await need("Control Center closes", 10) { !cover.exists && app.state == .runningForeground }
    await pause(1)
  }

  // First, because everything else matters less.
  func test1TheOpenChatOpensAgainAfterHome() async throws {
    try await start()
    try await open("at first")
    var text = "Hello"
    type(text)
    for (round, seconds) in [5.0, 1.0, 5.0].enumerated() {
      let when = "after Home, round \(round + 1)"
      await home(seconds)
      await closed(when)
      try await open(when)
      text = await edit(text, when)
    }
    if !wide {
      await back()
      try await open("after a normal Back")
      text = await edit(text, "after a normal Back")
    }
    await empty()
  }

  /// No chat was opened since the app started. This went dead too.
  func testAnUntouchedInboxStillOpensAfterHome() async throws {
    try await start()
    await home(3)
    try await open("from an untouched inbox")
  }

  func testAnUntouchedInboxStillOpensAfterControlCenter() async throws {
    try await start()
    try await controlCenter()
    try await open("from an untouched inbox")
  }

  func testControlCenterKeepsTheChatOpen() async throws {
    try await start()
    try await open("at first")
    if !wide { type("Hello") }
    try await controlCenter()
    let stays = await until(5) { chatOpen }
    note("the chat is still open: \(stays)")
    XCTAssert(stays, "the chat was never closed")
    _ = await edit("Hello", "after Control Center")
    if !wide {
      await back()
      try await open("after Control Center and Back")
    }
    await empty()
  }

  func testIncomingPhotoAppearsWithoutTappingDownload() async throws {
    let ben = try await start()
    try await open("before an incoming photo")
    let renderer = UIGraphicsImageRenderer(size: CGSize(width: 120, height: 80))
    let png = renderer.pngData { context in
      UIColor.systemGreen.setFill()
      context.fill(CGRect(x: 0, y: 0, width: 120, height: 80))
    }
    try await ben.attach(ben.ids[0], "main", "", "Garden.png", "image/png", png)
    await ben.poll()
    try await need("the decoded photo in the thread") { named("inline-photo").exists }
    XCTAssertTrue(chatOpen)
    XCTAssertTrue(app.buttons["Garden.png"].firstMatch.exists)
    named("inline-photo").tap()
    try await need("the photo viewer") { named("photo-zoom-in").exists }
    named("photo-zoom-in").tap()
    named("photo-done").tap()
    try await need("the original thread") { chatOpen }
  }

  func testWhatArrivesWhileAwayStaysUnread() async throws {
    let ben = try await start()
    XCTAssertNil(badge, "nothing is unread before")
    try await open("at first")
    if draft.contains("Hello") { await empty() }
    let text = "Away " + String(UUID().uuidString.filter(\.isLetter).prefix(6))
    XCUIDevice.shared.press(.home)
    let gone = await until(5) { app.state != .runningForeground }
    XCTAssert(gone, "the app left the screen")
    try await ben.send(ben.ids[0], "main", "", text)
    await ben.poll()
    await pause(3)
    app.activate()
    await closed("after Home")
    try await need("it arrives", 20) { row.label.contains(text) }
    // Several polls later nobody has read it, because no chat is open.
    await pause(7)
    note("unread after return: " + (badge ?? "none told"))
    XCTAssertEqual(badge, "1", "it is still unread")
    try await open("with something unread")
    XCTAssert(app.staticTexts[text].firstMatch.waitForExistence(timeout: 5))
    if !wide { await back() }
    let read = await until(8) { badge == nil }
    XCTAssert(read, "opening it reads it")
  }

  func testASheetAndWhatWasTypedInItStay() async throws {
    try await start()
    if wide { try await open("behind the sheet") }
    add.tap()
    let field = app.textFields["Invitation code or link"]
    try await need("the code field") { field.exists }
    field.tap()
    field.typeText("ABCD")
    await home(5)
    let stays = await until(6) { field.exists }
    note("sheet stays: \(stays)")
    XCTAssert(stays, "the sheet stays")
    XCTAssertEqual(field.value as? String, "ABCD")
    app.buttons["Cancel"].firstMatch.tap()
    await closed("after the sheet")
    try await open("after the sheet")
  }

  /// This sheet belongs to the chat, so it closes with it. That was so before.
  func testAnOpenContactSheetLeavesTheChatReachable() async throws {
    try await start()
    try await open("at first")
    app.buttons["Contact details"].firstMatch.tap()
    let sheet = app.navigationBars["Contact details"]
    try await need("contact details") { sheet.exists }
    await home(5)
    note("contact details still shown: \(sheet.exists)")
    await closed("after contact details")
    try await open("after contact details")
  }

  func testZTwoRoutesKeepADraftSeparateFromUnread() async throws {
    guard !wide else { throw XCTSkip("Compact inbox and detail navigation only") }
    let ben = try await start()
    try await open("to leave a draft")
    await empty()
    type("Remember")
    await back()
    let travel = UUID().uuidString.lowercased()
    try await ben.send(ben.ids[0], travel, "Travel", "Boarding now")
    await ben.poll()
    try await need("a separate unread shortcut") { named("chat-unread").exists }
    named("filter-drafts").tap()
    try await open("the name resumes Main")
    XCTAssertEqual(draft, "Remember")
    await back()
    try await need("the other topic is still unread") { named("chat-unread").exists }
    named("chat-unread").tap()
    try await need("the unread topic") { app.staticTexts["Boarding now"].firstMatch.exists }
    XCTAssertFalse(draft.contains("Remember"))
    await back()
    try await open("the draft survives catch-up")
    XCTAssertEqual(draft, "Remember")
    await empty()
  }
}
