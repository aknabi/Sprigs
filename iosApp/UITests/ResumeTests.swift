import XCTest

/// Leaving the app and coming back, with the real app, a disposable relay on this machine and
/// made-up people. Ben is the app's own client in this process.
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
  private var row: XCUIElement { app.buttons.containing(.staticText, identifier: "Ben").firstMatch }
  private var composer: XCUIElement { app.textFields["Message"].firstMatch }

  private func note(_ text: String) { print("RESUME " + text) }
  private func pause(_ seconds: Double) async { try? await Task.sleep(for: .seconds(seconds)) }
  private func eventually(_ what: String, _ good: () async throws -> Bool) async throws {
    for _ in 0..<60 {
      if try await good() { return }
      await pause(0.5)
    }
    XCTFail(what)
    throw DeviceError.unavailable
  }

  /// Pairs once. Each test then starts the app afresh, with everything it had stored.
  private func start() async throws -> ConnectedModel {
    continueAfterFailure = true
    app.launch()
    if let ben = Self.ben {
      try await eventually("inbox") { app.buttons["Add"].exists || row.exists }
      return ben
    }
    let ben = ConnectedModel { Memory() }
    try await ben.create("Ben", "http://127.0.0.1:8789", "")
    try await ben.pair(nil)
    let code = try XCTUnwrap(ben.offers.first?.code)
    let name = app.textFields["Your name"]
    XCTAssert(name.waitForExistence(timeout: 30))
    name.tap()
    name.typeText("Ann")
    app.buttons["Create profile"].tap()
    let connect = app.buttons["Connect with someone"]
    if !connect.waitForExistence(timeout: 30) { note(app.debugDescription) }
    connect.tap()
    let field = app.textFields["Invitation code or link"]
    XCTAssert(field.waitForExistence(timeout: 10))
    field.tap()
    field.typeText(code)
    app.buttons["Request connection"].tap()
    let id = ben.ids[0]
    try await eventually("codes") {
      await ben.poll()
      return ben.views[id]?.identity != nil && app.buttons["Codes match · Accept"].exists
    }
    app.buttons["Codes match · Accept"].tap()
    try await ben.approve(id)
    try await eventually("connected") {
      await ben.poll()
      return ben.views[id]?.ready == true && composer.exists
    }
    Self.ben = ben
    app.terminate()
    app.launch()
    return ben
  }
  private func shown() -> String {
    [
      ("row", row.exists), ("row can be tapped", row.exists && row.isHittable),
      ("composer", composer.exists && composer.isHittable),
      ("no chat", app.staticTexts["Choose a conversation"].exists),
      ("add", app.buttons["Add"].exists),
    ].filter(\.1).map(\.0).joined(separator: ", ")
  }
  private func leave(_ seconds: Double = 5) async {
    XCUIDevice.shared.press(.home)
    await pause(seconds)
    app.activate()
    await pause(2)
  }

  func testChatOpensAgainAfterHome() async throws {
    _ = try await start()
    XCTAssert(row.waitForExistence(timeout: 20))
    row.tap()
    XCTAssert(composer.waitForExistence(timeout: 10), "opens at first")
    composer.tap()
    composer.typeText("Unsent")
    for round in 1...3 {
      await leave()
      note("round \(round) after return: " + shown())
      XCTAssert(row.exists, "the inbox is shown")
      row.tap()
      let opened = composer.waitForExistence(timeout: 5) && composer.isHittable
      note("round \(round) after tap: " + shown())
      XCTAssert(opened, "the same chat opens again, round \(round)")
      if !opened { return }
      XCTAssertEqual(composer.value as? String, "Unsent")
    }
  }
}
