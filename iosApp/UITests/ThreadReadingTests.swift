import XCTest

final class ThreadReadingTests: XCTestCase {
  func testArrivalWhileReadingOlderMessages() {
    var position = ThreadReading()
    XCTAssertFalse(position.follows(previous: "first", outgoing: false, active: true))
    XCTAssertFalse(position.canRead("second", active: true))
    position.visibleEnd = "second"
    XCTAssertTrue(position.canRead("second", active: true))
    XCTAssertFalse(position.canRead("third", active: true))
    XCTAssertTrue(position.follows(previous: "second", outgoing: false, active: true))
  }

  func testSearchOrOverlayCannotReadOrPullAnIncomingMessageIntoView() {
    let position = ThreadReading(visibleEnd: "last")
    XCTAssertFalse(position.canRead("last", active: false))
    XCTAssertFalse(position.follows(previous: "last", outgoing: false, active: false))
    XCTAssertFalse(position.canRead(nil, active: true))
    XCTAssertTrue(ThreadReading().follows(previous: "earlier", outgoing: true, active: true))
  }

  func testSearchIncludesTranscriptsButExcludesRecalls() {
    XCTAssertTrue(ThreadReading.matches("file.png", words: nil, query: " FILE "))
    XCTAssertTrue(ThreadReading.matches("Voice.m4a", words: "Morning", query: "morning"))
    XCTAssertFalse(ThreadReading.matches("", words: "Morning", query: "Morning"))
    XCTAssertFalse(ThreadReading.matches("Hello", words: nil, query: "Goodbye"))
  }
}
