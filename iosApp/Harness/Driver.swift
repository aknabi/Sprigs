import Foundation

// Local test process only. The setup capability arrives over stdin. Never print keys or tokens.
@main
struct Driver {
    static func main() async {
        guard CommandLine.arguments.count == 2, let port = Int(CommandLine.arguments[1]),
              let setup = readLine(), let peer = try? RelayPeer(setupCode: setup, port: port) else { return }
        while let command = readLine() {
            let fields = command.components(separatedBy: " ")
            var status = "ok"
            do {
                switch fields[0] {
                case "sync": try await peer.sync()
                case "approve": try await peer.approve()
                case "send":
                    guard fields.count == 3 else { return }
                    try await peer.send(topic: decode(fields[1]), body: decode(fields[2]))
                default: return
                }
            } catch { status = "error" }
            let view = await peer.view()
            let last = view.messages.last
            let line = [status, view.fingerprint ?? "-", view.approved ? "1" : "0",
                        view.confirmed ? "1" : "0", view.pending ? "1" : "0",
                        String(view.messages.count), encode(last?.topic), encode(last?.body)]
                .joined(separator: "|")
            FileHandle.standardOutput.write(Data((line + "\n").utf8))
        }
    }

    private static func encode(_ text: String?) -> String {
        guard let text, !text.isEmpty else { return "-" }
        return Data(text.utf8).base64EncodedString()
    }

    private static func decode(_ text: String) -> String {
        String(decoding: Data(base64Encoded: text) ?? Data(), as: UTF8.self)
    }
}
