import Foundation

#if canImport(Glibc)
  import Glibc
#else
  import Darwin
#endif

/// A loopback hop before the test relay that loses uploads of messages or their answers.
final class FaultyRoute: @unchecked Sendable {
  /// `away` answers nothing at all, whatever is asked. The others concern only messages.
  enum Fault { case none, refuse, loseAnswer, away }
  private let lock = NSLock()
  private var now = Fault.none
  private var seen = 0
  private var calls = 0
  var requests: Int { lock.withLock { calls } }
  private var hangs = false
  let origin: String
  private let listener: Int32
  private let target: UInt16

  var fault: Fault {
    get { lock.withLock { now } }
    set { lock.withLock { now = newValue } }
  }
  /// Ends the connection without a word. Foundation on Linux can take seconds to notice, so most
  /// faults answer with an error of a gateway, which tells the client as little.
  var silent: Bool {
    get { lock.withLock { hangs } }
    set { lock.withLock { hangs = newValue } }
  }
  /// Message uploads that reached this hop.
  var uploads: Int { lock.withLock { seen } }

  private static func address(_ port: UInt16) -> sockaddr_in {
    var a = sockaddr_in()
    a.sin_family = sa_family_t(AF_INET)
    a.sin_port = port.bigEndian
    a.sin_addr.s_addr = inet_addr("127.0.0.1")
    return a
  }
  private static func socket() -> Int32 {
    #if canImport(Glibc)
      return Glibc.socket(AF_INET, Int32(SOCK_STREAM.rawValue), 0)
    #else
      return Darwin.socket(AF_INET, SOCK_STREAM, 0)
    #endif
  }
  init(_ origin: String) throws {
    guard let url = URL(string: origin), let port = url.port else { throw DeviceError.invalid }
    target = UInt16(port)
    let open = Self.socket()
    listener = open
    var a = Self.address(0)
    let size = socklen_t(MemoryLayout<sockaddr_in>.size)
    let bound = withUnsafePointer(to: &a) {
      $0.withMemoryRebound(to: sockaddr.self, capacity: 1) { bind(open, $0, size) }
    }
    guard bound == 0, listen(open, 16) == 0 else { throw DeviceError.unavailable }
    var length = size
    _ = withUnsafeMutablePointer(to: &a) {
      $0.withMemoryRebound(to: sockaddr.self, capacity: 1) { getsockname(open, $0, &length) }
    }
    self.origin = "http://127.0.0.1:\(UInt16(bigEndian: a.sin_port))"
    signal(SIGPIPE, SIG_IGN)
    Thread.detachNewThread { [self] in
      while true {
        let client = accept(listener, nil, nil)
        if client < 0 { return }
        Thread.detachNewThread { self.serve(client) }
      }
    }
  }
  deinit { close(listener) }

  // One request after another, each read whole. Enough for this relay and its clients.
  private func message(_ from: Int32, _ rest: inout Data, bodyless: Bool) -> Data? {
    let end = Data("\r\n\r\n".utf8)
    func more() -> Bool {
      var buffer = [UInt8](repeating: 0, count: 65536)
      let n = read(from, &buffer, buffer.count)
      if n <= 0 { return false }
      rest.append(contentsOf: buffer[0..<n])
      return true
    }
    while rest.range(of: end) == nil { if !more() { return nil } }
    guard let head = rest.range(of: end) else { return nil }
    let lines = String(decoding: rest[rest.startIndex..<head.lowerBound], as: UTF8.self)
      .lowercased().components(separatedBy: "\r\n")
    let empty = bodyless || lines[0].contains(" 204 ")
    var size = 0
    if !empty {
      if let line = lines.first(where: { $0.hasPrefix("content-length:") }) {
        size = Int(line.dropFirst(15).trimmingCharacters(in: .whitespaces)) ?? 0
      } else if lines.contains(where: { $0.hasPrefix("transfer-encoding:") }) {
        let last = Data("0\r\n\r\n".utf8)
        while rest[head.upperBound...].range(of: last) == nil { if !more() { return nil } }
        size = rest.distance(
          from: head.upperBound, to: rest[head.upperBound...].range(of: last)!.upperBound)
      }
    }
    let total = rest.distance(from: rest.startIndex, to: head.upperBound) + size
    while rest.count < total { if !more() { return nil } }
    let whole = Data(rest.prefix(total))
    rest = Data(rest.dropFirst(total))
    return whole
  }
  private func write(_ data: Data, _ to: Int32) -> Bool {
    data.withUnsafeBytes { bytes in
      var sent = 0
      while sent < bytes.count {
        let n = send(to, bytes.baseAddress! + sent, bytes.count - sent, 0)
        if n <= 0 { return false }
        sent += n
      }
      return true
    }
  }
  private func serve(_ client: Int32) {
    lock.withLock { calls += 1 }
    let server = Self.socket()
    defer {
      close(client)
      close(server)
    }
    var a = Self.address(target)
    let joined = withUnsafePointer(to: &a) {
      $0.withMemoryRebound(to: sockaddr.self, capacity: 1) {
        connect(server, $0, socklen_t(MemoryLayout<sockaddr_in>.size))
      }
    }
    guard joined == 0 else { return }
    var asked = Data()
    var answered = Data()
    while let request = message(client, &asked, bodyless: false) {
      let upload =
        request.starts(with: Data("PUT /v1/envelopes/".utf8))
        || request.starts(with: Data("POST /v4/group".utf8))
          && request.range(of: Data("\"action\":\"send\"".utf8)) != nil
      let wanted = self.fault
      let fault = upload || wanted == .away ? wanted : .none
      if upload { lock.withLock { seen += 1 } }
      if fault != .refuse && fault != .away {
        guard write(request, server), let answer = message(server, &answered, bodyless: false)
        else { return }
        if fault == .none {
          guard write(answer, client) else { return }
          continue
        }
      }
      let bad = Data("HTTP/1.1 502 Bad Gateway\r\nContent-Length: 0\r\n\r\n".utf8)
      guard !silent, write(bad, client) else { return }
    }
  }
}
