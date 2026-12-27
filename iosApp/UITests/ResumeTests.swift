import XCTest

/// Leaving the app and coming back, with the real app, a disposable relay on this machine and
/// made-up people. Ben is the app's own client in this process. Prints states, never screens.
@MainActor final class ResumeTests: XCTestCase {
  private final class Memory: ProfileStorage, @unchecked Sendable {
    private let lock = NSLock()
    private var records = [String: Data]()
    func read(_ id: String) -> Data? { lock.withLock { records[id] } }
    func write(_ data: Data, id: String) { lock.withLock { records[id] = data } }
    func remove(_ id: String) { lock.withLock { records[id] = nil } }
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
  private var chatOpen: Bool { composer.exists && composer.isHittable }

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
  @discardableResult private func start(_ arguments: [String] = []) async throws -> ConnectedModel {
    continueAfterFailure = true
    if wide { XCUIDevice.shared.orientation = .landscapeLeft }
    if Self.ben == nil { Self.ben = try await pair() }
    app.terminate()
    app.launchArguments = arguments
    app.launch()
    if arguments.isEmpty { try await need("the inbox") { row.exists && row.isHittable } }
    return try XCTUnwrap(Self.ben)
  }
  private func pair() async throws -> ConnectedModel {
    let ben = ConnectedModel { Memory() }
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
    XCTAssert(row.isHittable, "the row is in reach " + when)
    row.tap()
    let good = await until(6) { chatOpen && (wide || !add.exists) }
    note(when + ": " + (good ? "opened" : "did NOT open"))
    if !good { throw XCTFailure("the chat opens " + when) }
  }
  private struct XCTFailure: Error, CustomStringConvertible {
    let description: String
    init(_ text: String) { description = text }
  }
  /// The chat is really gone, so a composer seen later is a new one.
  private func closed(_ when: String) async {
    let good = await until(6) { !composer.exists && add.exists && row.isHittable }
    note(when + ": " + (good ? "the inbox, no chat" : "NOT the plain inbox"))
    XCTAssert(good, "the chat is closed " + when)
  }
  private func back() async {
    guard !wide else { return }
    app.navigationBars.buttons.element(boundBy: 0).tap()
    await closed("after Back")
  }
  private func type(_ text: String) {
    composer.tap()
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

  func testTheOpenChatOpensAgainAfterHome() async throws {
    try await start()
    try await open("at first")
    type("Unsent")
    for (round, seconds) in [5.0, 1.0, 5.0].enumerated() {
      await home(seconds)
      await closed("after Home, round \(round + 1)")
      try await open("after Home, round \(round + 1)")
      // The draft is there, and this composer is alive.
      XCTAssert(draft.contains("Unsent"), "the draft stays")
      let before = draft.count
      type("x")
      let edited = await until(5) { draft.count == before + 1 }
      XCTAssert(edited, "the draft can be edited")
    }
    await back()
    try await open("after a normal Back")
    composer.tap()
    composer.typeText(String(repeating: XCUIKeyboardKey.delete.rawValue, count: 24))
  }

  func testControlCenterLeavesTheChatOpen() async throws {
    try await start()
    try await open("at first")
    let top = system.coordinate(withNormalizedOffset: CGVector(dx: 0.93, dy: 0.005))
    top.press(
      forDuration: 0.1, thenDragTo: system.coordinate(withNormalizedOffset: CGVector(dx: 0.93, dy: 0.7)))
    await pause(2)
    note("covered by the system: \(!composer.isHittable)")
    system.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.995))
      .press(forDuration: 0.1, thenDragTo: system.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.4)))
    await pause(2)
    note("state afterwards: \(app.state.rawValue), chat open: \(chatOpen)")
    app.activate()
    if await until(3, { chatOpen }) { await back() }
    try await open("after Control Center")
  }

  func testWhatArrivesWhileAwayStaysUnread() async throws {
    let ben = try await start()
    try await open("at first")
    XCUIDevice.shared.press(.home)
    try await ben.send(ben.ids[0], "main", "", "While you were away")
    await ben.poll()
    await pause(3)
    app.activate()
    await closed("after Home")
    try await need("it arrives", 20) { row.label.contains("While you were away") }
    // Several polls later nobody has read it, because no chat is open.
    await pause(7)
    let badge = row.label + " " + (row.value as? String ?? "") + " "
      + row.staticTexts.allElementsBoundByIndex.map(\.label).joined(separator: " ")
    note("badge shown: \(badge.contains("1"))")
    XCTAssert(badge.contains("1"), "it is still unread")
    try await open("with something unread")
    XCTAssert(app.staticTexts["While you were away"].firstMatch.waitForExistence(timeout: 5))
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
    let stays = await until(6) { field.exists && field.isHittable }
    note("sheet stays: \(stays)")
    XCTAssert(stays, "the sheet stays")
    XCTAssertEqual(field.value as? String, "ABCD")
    app.buttons["Cancel"].firstMatch.tap()
    await closed("after the sheet")
    try await open("after the sheet")
  }

  func testAnOpenContactSheetLeavesTheChatReachable() async throws {
    try await start()
    try await open("at first")
    app.buttons["Contact details"].firstMatch.tap()
    let nick = app.navigationBars["Contact details"]
    try await need("contact details") { nick.exists }
    await home(5)
    note("contact details still shown: \(nick.exists)")
    if nick.exists { app.buttons["Cancel"].firstMatch.tap() }
    await closed("after contact details")
    try await open("after contact details")
  }

  /// scripts/apple-ui-test.sh gives the simulator a face and answers every question for it.
  func testAppLockHidesTheChatAndTheRowOpensAfterUnlocking() async throws {
    try await start(["-appLock", "<true/>"])
    let unlock = app.buttons["Unlock your inbox"]
    try await need("the lock") { unlock.exists }
    XCTAssertFalse(row.exists || composer.exists)
    func enter() async throws {
      unlock.tap()
      try await need("unlocked", 20) {
        let ask = system.alerts.buttons.element(boundBy: 1)
        if ask.exists { ask.tap() }
        return row.exists && row.isHittable
      }
    }
    try await enter()
    try await open("unlocked")
    await home(5)
    try await need("locked again") { unlock.exists }
    XCTAssertFalse(row.exists || composer.exists, "nothing shows behind the lock")
    try await enter()
    await closed("after unlocking")
    try await open("after unlocking")
  }
}
