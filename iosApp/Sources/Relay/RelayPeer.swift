import Foundation
#if canImport(FoundationNetworking)
import FoundationNetworking
#endif
#if canImport(CryptoKit)
import CryptoKit
#else
import Crypto
#endif

// The SwiftUI debug client and the host harness both compile this file.
struct PeerText: Sendable {
    let outgoing: Bool
    let topic: String
    let body: String
}

struct PeerView: Sendable {
    var fingerprint: String?
    var approved = false
    var confirmed = false
    var pending = false
    var messages: [PeerText] = []
    var ready: Bool { approved && confirmed }
}

private enum PeerError: Error { case invalid, unavailable, busy }

private func check(_ condition: Bool) throws {
    if !condition { throw PeerError.invalid }
}

private func validID(_ value: String) -> Bool {
    value.utf8.count == 32 && value.utf8.allSatisfy { (48...57).contains($0) || (97...102).contains($0) }
}

private func hex(_ bytes: Data) -> String {
    bytes.map { String(format: "%02x", $0) }.joined()
}

private struct Packet: Sendable {
    let id: String
    let bytes: Data
}

private struct Upload {
    let packet: Packet
    var text: PeerText?
    var approval = false
}

private final class NoRedirect: NSObject, URLSessionTaskDelegate {
    func urlSession(_ session: URLSession, task: URLSessionTask,
                    willPerformHTTPRedirection response: HTTPURLResponse,
                    newRequest request: URLRequest,
                    completionHandler: @escaping (URLRequest?) -> Void) {
        completionHandler(nil)
    }
}

private struct Mailboxes: Sendable {
    let mine: String
    let theirs: String
    private let reader: String
    private let writer: String
    private let base: URL
    private static let transport: URLSession = {
        let config = URLSessionConfiguration.ephemeral
        config.urlCache = nil
        config.httpCookieStorage = nil
        config.urlCredentialStorage = nil
        config.timeoutIntervalForRequest = 5
        config.timeoutIntervalForResource = 10
        config.connectionProxyDictionary = [:]
        return URLSession(configuration: config, delegate: NoRedirect(), delegateQueue: nil)
    }()

    init(_ code: String, port: Int) throws {
        let fields = code.trimmingCharacters(in: .whitespacesAndNewlines)
            .components(separatedBy: ".")
        try check(fields.count == 5 && fields[0] == "spr1" && (1...65535).contains(port))
        mine = fields[1]
        reader = fields[2]
        theirs = fields[3]
        writer = fields[4]
        try check(validID(mine) && validID(theirs) && mine != theirs && reader != writer)
        for token in [reader, writer] {
            try check(token.utf8.count == 43 && token.utf8.allSatisfy {
                (65...90).contains($0) || (97...122).contains($0) || (48...57).contains($0) || $0 == 45 || $0 == 95
            })
        }
        guard let origin = URL(string: "http://127.0.0.1:\(port)/v1/") else { throw PeerError.invalid }
        base = origin
    }

    @discardableResult
    func request(_ method: String, _ path: String, packet: Packet? = nil) async throws -> Packet? {
        var request = URLRequest(url: base.appendingPathComponent(path))
        let put = method == "PUT"
        request.httpMethod = method
        request.setValue("identity", forHTTPHeaderField: "Accept-Encoding")
        request.setValue("Bearer " + (put ? writer : reader), forHTTPHeaderField: "Authorization")
        request.setValue(put ? theirs : mine, forHTTPHeaderField: "X-Slot")
        if put {
            request.httpBody = packet?.bytes
            request.setValue("application/octet-stream", forHTTPHeaderField: "Content-Type")
        } else if method == "POST" {
            request.setValue(packet?.id, forHTTPHeaderField: "X-Envelope-ID")
        }
        let (data, reply) = try await Self.transport.data(for: request)
        guard let http = reply as? HTTPURLResponse else { throw PeerError.unavailable }
        if http.statusCode == 204 || (put && http.statusCode == 201) { return nil }
        guard method == "GET", http.statusCode == 200,
              let id = http.value(forHTTPHeaderField: "X-Envelope-ID"), validID(id),
              (1...65536).contains(data.count) else { throw PeerError.unavailable }
        return Packet(id: id, bytes: data)
    }
}

// One volatile session per pair of disposable mailboxes. Never serialize the private key.
actor RelayPeer {
    private let boxes: Mailboxes
    private let key: P256.KeyAgreement.PrivateKey
    private var shared: SharedSecret?
    private var salt = Data()
    private var pending: Upload?
    private var accepted: [String: Data] = [:]
    private var state = PeerView()
    private var busy = false

    init(setupCode: String, port: Int = 8787) throws {
        boxes = try Mailboxes(setupCode, port: port)
        key = P256.KeyAgreement.PrivateKey(compactRepresentable: false)
        let hello = Data([1]) + key.publicKey.x963Representation
        pending = Upload(packet: Packet(id: Self.newID(), bytes: hello))
        state.pending = true
    }

    func view() -> PeerView { state }

    private static func newID() -> String {
        SymmetricKey(size: .bits128).withUnsafeBytes { hex(Data($0)) }
    }

    private func establish(_ peer: Data) throws {
        let local = key.publicKey.x963Representation
        try check(shared == nil && peer.count == 65 && peer.first == 4 && peer != local)
        let other = try P256.KeyAgreement.PublicKey(x963Representation: peer)
        let a = Data(boxes.mine.utf8) + local
        let b = Data(boxes.theirs.utf8) + peer
        let transcript = Data("Sprigs/pair/v1".utf8) + (boxes.mine < boxes.theirs ? a + b : b + a)
        shared = try key.sharedSecretFromKeyAgreement(with: other)
        salt = Data(SHA256.hash(data: transcript))
        state.fingerprint = stride(from: 0, to: 16, by: 2)
            .map { hex(salt[$0..<$0+2]) }.joined(separator: " ")
    }

    private func material(id: String, sending: Bool) throws -> (SymmetricKey, Data) {
        guard let secret = shared else { throw PeerError.invalid }
        let route = sending ? "\(boxes.mine)/\(boxes.theirs)" : "\(boxes.theirs)/\(boxes.mine)"
        let aad = Data("Sprigs/envelope/v1/\(route)/\(id)".utf8)
        return (secret.hkdfDerivedSymmetricKey(using: SHA256.self, salt: salt, sharedInfo: aad,
                                               outputByteCount: 32), aad)
    }

    private func seal(_ data: Data) throws -> Packet {
        let id = Self.newID()
        let (key, aad) = try material(id: id, sending: true)
        let box = try AES.GCM.seal(data, using: key, authenticating: aad)
        guard let combined = box.combined else { throw PeerError.invalid }
        return Packet(id: id, bytes: Data([2]) + combined)
    }

    private func flush() async throws {
        guard let upload = pending else { return }
        let packet = upload.packet
        try await boxes.request("PUT", "envelopes/" + packet.id, packet: packet)
        if upload.approval { state.approved = true }
        if let message = upload.text { state.messages.append(message) }
        pending = nil
        state.pending = false
    }

    func approve() async throws {
        guard !busy else { throw PeerError.busy }
        busy = true
        defer { busy = false }
        try check(!state.approved && pending == nil && state.fingerprint != nil)
        pending = Upload(packet: try seal(Data([1])), approval: true)
        state.pending = true
        try await flush()
    }

    func send(topic: String, body: String) async throws {
        guard !busy else { throw PeerError.busy }
        busy = true
        defer { busy = false }
        try check(state.ready && pending == nil)
        try check(topic.utf8.count <= 128 && (1...16384).contains(body.utf8.count))
        try check(!body.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
        let payload = Data([2, UInt8(topic.utf8.count)]) + Data(topic.utf8) + Data(body.utf8)
        pending = Upload(packet: try seal(payload), text: PeerText(outgoing: true, topic: topic, body: body))
        state.pending = true
        try await flush()
    }

    private func receive(_ packet: Packet) throws {
        let wire = packet.bytes
        let digest = Data(SHA256.hash(data: wire))
        if let previous = accepted[packet.id] {
            try check(previous == digest)
            return
        }
        try check(accepted.count < 256)
        switch wire.first {
        case 1:
            try establish(Data(wire.dropFirst()))
        case 2:
            try check((30...16543).contains(wire.count))
            let (key, aad) = try material(id: packet.id, sending: false)
            let box = try AES.GCM.SealedBox(combined: Data(wire.dropFirst()))
            let data = try AES.GCM.open(box, using: key, authenticating: aad)
            if data == Data([1]) {
                try check(!state.confirmed)
                state.confirmed = true
            } else {
                try check(state.ready && data.count >= 3 && data[0] == 2)
                let split = 2 + Int(data[1])
                try check(split <= 130 && (1...16384).contains(data.count - split))
                guard let topic = String(data: data[2..<split], encoding: .utf8),
                      let text = String(data: data[split...], encoding: .utf8),
                      !text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else { throw PeerError.invalid }
                state.messages.append(PeerText(outgoing: false, topic: topic, body: text))
            }
        default: throw PeerError.invalid
        }
        accepted[packet.id] = digest
    }

    func sync() async throws {
        guard !busy else { throw PeerError.busy }
        busy = true
        defer { busy = false }
        try await flush()
        for _ in 0..<32 {
            guard let packet = try await boxes.request("GET", "envelopes") else { break }
            try receive(packet)
            try await boxes.request("POST", "ack", packet: packet)
        }
    }
}
