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
    @Environment(\.colorScheme) private var scheme
    @StateObject private var model = LocalModel()
    @State private var invalid = false
    @State private var compact: NavigationSplitViewColumn = .sidebar

    private var accent: Color {
        scheme == .dark ? Color(red: 1, green: 0.65, blue: 0.42) : Color(red: 0.63, green: 0.22, blue: 0.04)
    }
    private var received: Color {
        scheme == .dark ? Color(red: 0.20, green: 0.18, blue: 0.16) : Color(red: 0.94, green: 0.92, blue: 0.89)
    }
    private var sent: Color {
        scheme == .dark ? Color(red: 0.37, green: 0.24, blue: 0.17) : Color(red: 0.23, green: 0.18, blue: 0.15)
    }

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
                Text(chat.name).font(.system(.title3, design: .serif, weight: .medium))
                ScrollView {
                    LazyVStack(spacing: 10) {
                        ForEach(branch.entries, id: \.id) { entry in
                            let mine = entry.author == "you"
                            Text(entry.body)
                                .padding(12)
                                .foregroundStyle(mine ? Color.white : Color.primary)
                                .background(mine ? sent : received, in: RoundedRectangle(cornerRadius: 12))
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
        .tint(accent)
    }
}
