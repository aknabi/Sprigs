#if DEBUG && os(iOS)
import SwiftUI

@MainActor
final class LabModel: ObservableObject {
    @Published var setup = ""
    @Published var topic = ""
    @Published var draft = ""
    @Published private(set) var busy = false
    @Published private(set) var failed = false
    @Published private(set) var state: PeerView?
    private var peer: RelayPeer?

    func connect() {
        guard peer == nil, !busy else { return }
        let code = setup
        setup = ""
        do {
            peer = try RelayPeer(setupCode: code)
            sync()
        } catch { failed = true }
    }

    func sync() { run { try await $0.sync() } }
    func approve() { run { try await $0.approve() } }
    func send() {
        let label = topic.trimmingCharacters(in: .whitespacesAndNewlines)
        let text = draft
        run { try await $0.send(topic: label, body: text) }
    }

    func reset() {
        guard !busy else { return }
        peer = nil
        state = nil
        setup = ""
        topic = ""
        draft = ""
        failed = false
    }

    private func run(_ operation: @escaping (RelayPeer) async throws -> Void) {
        guard let peer, !busy else { return }
        busy = true
        failed = false
        let initialDraft = draft
        let sent = state?.messages.filter { $0.outgoing }.count ?? 0
        Task {
            do { try await operation(peer) } catch { failed = true }
            let updated = await peer.view()
            if updated.messages.filter({ $0.outgoing }).count > sent && draft == initialDraft { draft = "" }
            state = updated
            busy = false
        }
    }
}

struct RelayLab: View {
    @ObservedObject var lab: LabModel
    @Environment(\.dismiss) private var dismiss
    @Environment(\.scenePhase) private var scene

    private func status(_ view: PeerView) -> LocalizedStringKey {
        if view.pending { return "Upload pending" }
        if view.ready { return "Encrypted test chat" }
        if view.fingerprint == nil { return "Waiting for the other device" }
        if view.approved { return "Waiting for approval" }
        return "Compare this code in person or on a trusted call. Stop if the codes differ."
    }

    var body: some View {
        NavigationStack {
            VStack(alignment: .leading, spacing: 12) {
                Text("Local test only. Use sample text. Ending the test or closing the process discards the keys and messages.")
                    .font(.footnote).foregroundStyle(.secondary)
                if lab.failed {
                    Text("Could not verify or deliver. Check the relay and setup code, then retry.")
                        .foregroundStyle(.red)
                }
                if let view = lab.state {
                    HStack {
                        Text(status(view))
                        Spacer()
                        Button("Sync", action: lab.sync).disabled(lab.busy)
                    }
                    if view.ready {
                        messages(view)
                    } else if let code = view.fingerprint {
                        Text(code).font(.system(.title3, design: .monospaced, weight: .semibold))
                        if !view.approved {
                            Button("Codes match · Approve", action: lab.approve)
                                .buttonStyle(.borderedProminent).disabled(lab.busy || view.pending)
                        }
                    }
                } else {
                    SecureField("Device setup code", text: $lab.setup)
                        .autocorrectionDisabled().textInputAutocapitalization(.never)
                    Button("Connect to relay", action: lab.connect)
                        .buttonStyle(.borderedProminent).disabled(lab.busy || lab.setup.isEmpty)
                }
                if lab.state?.ready != true { Spacer() }
            }
            .padding()
            .textFieldStyle(.roundedBorder)
            .navigationTitle("Relay test")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Chats") { dismiss() } }
                if lab.state != nil {
                    ToolbarItem(placement: .primaryAction) {
                        Button("End test", action: lab.reset).disabled(lab.busy)
                    }
                }
            }
        }
        .task {
            while !Task.isCancelled {
                do { try await Task.sleep(for: .milliseconds(2500)) } catch { return }
                if scene == .active && lab.state != nil && !lab.failed && !lab.busy { lab.sync() }
            }
        }
    }

    @ViewBuilder private func messages(_ view: PeerView) -> some View {
        ScrollViewReader { reader in
            ScrollView {
                LazyVStack(spacing: 10) {
                    ForEach(view.messages.indices, id: \.self) { i in
                        let message = view.messages[i]
                        VStack(alignment: .leading, spacing: 4) {
                            Text(message.topic.isEmpty ? String(localized: "Main") : message.topic)
                                .font(.caption.bold())
                            Text(message.body)
                        }
                        .padding(12)
                        .background(message.outgoing ? Color.orange.opacity(0.20) : Color.secondary.opacity(0.13),
                                    in: RoundedRectangle(cornerRadius: 12))
                        .frame(maxWidth: .infinity, alignment: message.outgoing ? .trailing : .leading)
                        .id(i)
                    }
                }
            }
            .defaultScrollAnchor(.bottom)
            .onChange(of: view.messages.count) { _, count in
                if count > 0 { reader.scrollTo(count - 1, anchor: .bottom) }
            }
        }
        TextField("Topic (blank for Main)", text: $lab.topic).disabled(view.pending)
        HStack {
            TextField("Message", text: $lab.draft, axis: .vertical)
                .lineLimit(1...4).disabled(view.pending)
            Button("Send", action: lab.send)
                .disabled(lab.busy || view.pending || lab.draft.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
        }
    }
}
#endif
