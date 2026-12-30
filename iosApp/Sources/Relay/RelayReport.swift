import Foundation

#if canImport(FoundationNetworking)
  import FoundationNetworking
#endif

// The selected origin is the only destination. Peers are display hints.
struct RelayReport: Decodable, Sendable {
  let directory, chat: String
  let peers, push: [String]
  /// Reusable contact invitations. Older relays omit this.
  let contacts: Bool?

  static func validDisplayOrigin(_ value: String) -> Bool {
    value.utf8.count <= 512 && value.utf8.allSatisfy { (33...126).contains($0) }
      && DeviceProfile.validOrigin(value)
  }

  static func check(_ origin: String) async throws -> RelayReport? {
    guard let data = try await read(origin) else { return nil }
    let report = try JSONDecoder().decode(Self.self, from: data)
    guard
      report.chat == "same-relay" || (report.directory == "shared" && report.chat == "federated"),
      ["off", "stale", "local", "shared"].contains(report.directory),
      report.directory == "shared" || report.peers.isEmpty, report.peers.count <= 63,
      report.peers.allSatisfy(validDisplayOrigin)
    else { throw DeviceError.invalid }
    return report
  }

  static func read(_ origin: String, grant: String? = nil) async throws -> Data? {
    let path = grant == nil ? "/v3/capabilities" : "/v3/push"
    guard DeviceProfile.validOrigin(origin), let url = URL(string: origin + path) else {
      throw DeviceError.invalid
    }
    let network = URLSession(configuration: .ephemeral, delegate: NoRedirect(), delegateQueue: nil)
    defer { network.invalidateAndCancel() }
    var request = URLRequest(url: url, timeoutInterval: 8)
    if let grant { request.setValue(grant, forHTTPHeaderField: "X-Device") }
    #if os(Linux)
      let (data, reply) = try await network.data(for: request)
    #else
      let (stream, reply) = try await network.bytes(for: request)
      var data = Data()
      for try await byte in stream {
        guard data.count < 65536 else { throw DeviceError.invalid }
        data.append(byte)
      }
    #endif
    guard let http = reply as? HTTPURLResponse, data.count <= 65536 else {
      throw DeviceError.invalid
    }
    // Older managed relays dispatch unknown GET routes to the POST-only control API.
    if http.statusCode == 404 || (grant == nil && http.statusCode == 400) { return nil }
    guard http.statusCode == 200 else { throw DeviceError.unavailable }
    return data
  }
}
