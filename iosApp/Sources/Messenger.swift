import SwiftUI
import MessagingCore

@main
struct Messenger: App {
    var body: some Scene { WindowGroup { InboxScreen() } }
}

@MainActor
final class LocalModel: ObservableObject {
    let core = MobileSession()
    func update(_ change: (MobileSession) -> Void) {
        objectWillChange.send()
        change(core)
    }
}

struct InboxScreen: View {
    @StateObject private var model = LocalModel()
    @State private var invalid = false
    @State private var compact: NavigationSplitViewColumn = .sidebar

    var body: some View {
        let session = model.core
        let chat = session.current()
        let branch = session.timeline()
        NavigationSplitView(preferredCompactColumn: $compact) {
            List {
                Picker("Inbox", selection: Binding(get: { session.profile }, set: { value in
                    model.update { $0.switchProfile(key: value) }
                })) {
                    Text("Personal").tag("personal")
                    Text("Work").tag("work")
                }.pickerStyle(.segmented)
                Section("Sample data only") {
                    ForEach(session.conversations(), id: \.id) { contact in
                        DisclosureGroup(contact.name) {
                            ForEach(contact.branches, id: \.id) { item in
                                Button {
                                    model.update {
                                        $0.selectChat(key: contact.id)
                                        $0.selectBranch(key: item.id)
                                    }
                                    compact = .detail
                                } label: {
                                    HStack {
                                        Text(item.id == "main" ? String(localized: "Main") : item.title)
                                        Spacer()
                                        if chat.id == contact.id && item.id == branch.id {
                                            Image(systemName: "checkmark")
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }.navigationTitle(session.productName)
        } detail: {
            VStack {
                Text(chat.name).font(.headline)
                ScrollView {
                    LazyVStack(spacing: 10) {
                        ForEach(branch.entries, id: \.id) { entry in
                            let mine = entry.author == "you"
                            Text(entry.body)
                                .padding(12)
                                .background(mine ? Color.mint.opacity(0.25) : Color.gray.opacity(0.12),
                                            in: RoundedRectangle(cornerRadius: 16))
                                .frame(maxWidth: .infinity, alignment: mine ? .trailing : .leading)
                        }
                    }
                }.defaultScrollAnchor(.bottom)
                if invalid { Text("Check message length").foregroundStyle(.red) }
                HStack {
                    TextField("Message", text: Binding(get: { session.timeline().draft }, set: { text in
                        model.update { $0.edit(text: text) }
                    }), axis: .vertical).textFieldStyle(.roundedBorder)
                    Button("Send") {
                        model.update { invalid = !$0.submit(stamp: Date.now.formatted(date: .omitted, time: .shortened)) }
                    }.disabled(branch.draft.isEmpty)
                }
            }
            .padding()
            .id(chat.id + "/" + branch.id)
            .navigationTitle(branch.id == "main" ? String(localized: "Main") : branch.title)
            .navigationBarTitleDisplayMode(.inline)
            .onAppear { model.update { $0.read() } }
        }
    }
}
