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
  /// Compact only. In a wide window there is nothing to go back from.
  private func back() async {
    XCTAssertFalse(wide)
    app.navigationBars.buttons.element(boundBy: 0).tap()
    await closed("after Back")
  }
  /// Behind what is there already.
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
    let told = [row.label, row.value as? String ?? ""] + row.staticTexts.allElementsBoundByIndex.map(\.label)
    return told.flatMap { $0.components(separatedBy: CharacterSet(charactersIn: ", ")) }
      .first { !$0.isEmpty && $0.allSatisfy(\.isNumber) }
  }
  /// The draft is there, and this composer is alive.
  private func edit(_ when: String) async {
    XCTAssert(draft.contains("Unsent"), "the draft stays " + when)
    let before = draft.count
    type("x")
    let edited = await until(5) { draft.count == before + 1 }
    XCTAssert(edited, "the draft can be edited " + when)
  }
  private func empty() {
    type(String(repeating: XCUIKeyboardKey.delete.rawValue, count: 24))
  }

  // First, because everything else matters less.
  func test1TheOpenChatOpensAgainAfterHome() async throws {
    try await start()
    try await open("at first")
    type("Unsent")
    for (round, seconds) in [5.0, 1.0, 5.0].enumerated() {
      await home(seconds)
      await closed("after Home, round \(round + 1)")
      try await open("after Home, round \(round + 1)")
      await edit("after Home, round \(round + 1)")
    }
    if !wide {
      await back()
      try await open("after a normal Back")
      await edit("after a normal Back")
    }
    empty()
  }

  /// The app covers itself while it isn't active. That cover, and not the gesture, is the proof
  /// that something lay over it. Without it this says nothing, and says so.
  func testControlCenterKeepsTheChatOpen() async throws {
    try await start()
    try await open("at first")
    type("Unsent")
    let corner = system.coordinate(withNormalizedOffset: CGVector(dx: 0.93, dy: 0.005))
    corner.press(
      forDuration: 0.1,
      thenDragTo: system.coordinate(withNormalizedOffset: CGVector(dx: 0.93, dy: 0.7)))
    let covered = await until(5) { app.state == .runningForeground && !chatOpen }
    note("Control Center made the app inactive: \(covered)")
    guard covered else {
      empty()
      throw XCTSkip("Control Center did not open in this simulator. Check it on a device.")
    }
    system.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.995))
      .press(
        forDuration: 0.1,
        thenDragTo: system.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.4)))
    let back = await until(8) { chatOpen }
    note("the chat is still open: \(back), app state \(app.state.rawValue)")
    XCTAssert(back, "the chat was never closed")
    await edit("after Control Center")
    if !wide {
      await self.back()
      try await open("after Control Center and Back")
      await edit("after Control Center and Back")
    }
    empty()
  }

  func testWhatArrivesWhileAwayStaysUnread() async throws {
    let ben = try await start()
    try await open("at first")
    if !wide {
      await back()
      XCTAssertNil(badge, "nothing is unread before")
      try await open("again")
    } else {
      XCTAssertNil(badge, "nothing is unread before")
    }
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

  // DIAGNOSTIC, never to be merged. Prints one line for each variant and way of leaving.
  private var probe: String { let p = named("probe"); return p.exists ? p.label : "no probe" }
  private func gesture(_ x: Double, _ from: Double, _ to: Double) {
    system.coordinate(withNormalizedOffset: CGVector(dx: x, dy: from)).press(
      forDuration: 0.1, thenDragTo: system.coordinate(withNormalizedOffset: CGVector(dx: x, dy: to)))
  }
  private func overlay() async -> Bool {
    gesture(0.93, 0.005, 0.7)
    let covered = await until(5) { !(add.exists && add.isHittable) && !chatOpen }
    await pause(1)
    gesture(0.5, 0.995, 0.4)
    _ = await until(6) { chatOpen || (add.exists && add.isHittable) }
    await pause(1)
    return covered
  }
  private func leave(_ seconds: Double) async {
    XCUIDevice.shared.press(.home)
    await pause(seconds)
    app.activate()
    _ = app.wait(for: .runningForeground, timeout: 10)
    await pause(1.5)
  }
  private func sheet(_ away: Bool) async {
    add.tap()
    let field = app.textFields["Invitation code or link"]
    _ = await until(6) { field.exists }
    if away { await leave(3) }
    app.buttons["Cancel"].firstMatch.tap()
    await pause(1.5)
  }
  func testDiagnostic() async throws {
    try await start()
    for nav in [0, 1, 2, 3, 4, 5, 6] {
      for way in ["home", "control", "sheet+home", "sheet", "idle control", "idle home"] {
        app.terminate()
        app.launchArguments = ["-nav", String(nav)]
        app.launch()
        guard await until(20, { row.exists && row.isHittable }) else { note("\(nav) \(way): no inbox"); continue }
        await pause(1)
        var seen = ""
        switch way {
        case "home", "control":
          row.tap()
          guard await until(6, { chatOpen }) else { note("\(nav) \(way): never opened"); continue }
          if way == "home" { await leave(3) } else {
            seen = "covered=\(await overlay()) stayed=\(chatOpen) "
            if chatOpen { app.navigationBars.buttons.element(boundBy: 0).tap(); await pause(1.5) }
          }
        case "sheet+home": await sheet(true)
        case "sheet": await sheet(false)
        case "idle control": seen = "covered=\(await overlay()) "
        default: await leave(3)
        }
        let before = probe
        guard row.exists, row.isHittable else { note("\(nav) \(way): \(seen)row out of reach, \(before)"); continue }
        row.tap()
        let first = await until(4) { chatOpen }
        var end = ""
        if !first {
          end = " after=[\(probe)]"
          row.tap()
          end += " second=\(await until(3) { chatOpen })"
          if !chatOpen { row.press(forDuration: 0.15); end += " press=\(await until(3) { chatOpen })" }
          if !chatOpen {
            add.tap()
            let cancel = app.buttons["Cancel"].firstMatch
            end += " plus=\(await until(4) { cancel.exists })"
            if cancel.exists { cancel.tap(); await pause(1.5) }
            row.tap()
            end += " third=\(await until(3) { chatOpen })"
          }
        }
        note("nav=\(nav) \(way): \(first ? "OPENED" : "DEAD") \(seen)before=[\(before)]\(end)")
      }
    }
    // Made-up words of this test only.
    app.terminate()
    app.launchArguments = []
    app.launch()
    if await until(20, { row.exists && row.isHittable }) {
      note("row before: \(row.label) value=\(String(describing: row.value))")
      row.tap()
      _ = await until(6) { chatOpen }
      note("draft at first=\(draft)")
      type("Unsent")
      note("draft typed=\(draft)")
      for round in 1...4 {
        await leave(2)
        note("draft \(round) row=\(row.label)")
        row.tap()
        _ = await until(6) { chatOpen }
        note("draft \(round) kept=\(draft)")
        type("x")
        await pause(1)
        note("draft \(round) edited=\(draft)")
      }
      empty()
      await pause(1)
      note("draft emptied=\(draft)")
      await leave(1)
      XCUIDevice.shared.press(.home)
      if let ben = Self.ben {
        do { try await ben.send(ben.ids[0], "main", "", "Away words") } catch { note("send failed: \(error)") }
        await ben.poll()
        note("ben has \(ben.lines(ben.ids[0]).count) lines, failed=\(ben.failed)")
      }
      await pause(3)
      app.activate()
      for _ in 0..<4 { await pause(4); note("arrival row=\(row.label) value=\(String(describing: row.value)) badge=\(badge ?? "none")") }
    }
    // What the unlock screen really shows. Fixed system words only.
    app.terminate()
    app.launchArguments = ["-appLock", "<true/>"]
    app.launch()
    let unlock = app.buttons["Unlock your inbox"]
    _ = await until(10) { unlock.exists }
    unlock.tap()
    for _ in 0..<4 {
      await pause(2)
      note("lock: app=\(app.buttons.allElementsBoundByIndex.map(\.label)) alerts=\(app.alerts.allElementsBoundByIndex.map(\.label)) system=\(system.alerts.allElementsBoundByIndex.map(\.label)) \(system.alerts.buttons.allElementsBoundByIndex.map(\.label)) fields=\(system.secureTextFields.count) row=\(row.exists)")
    }
  }
}
