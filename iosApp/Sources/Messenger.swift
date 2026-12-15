import SwiftUI
import MessagingCore

@main
struct Messenger: App {
    #if os(iOS)
    @UIApplicationDelegateAdaptor(WakeDelegate.self) private var notifications
    #else
    @NSApplicationDelegateAdaptor(WakeDelegate.self) private var notifications
    #endif
    var body: some Scene {
        #if os(macOS)
        Window(Text(Bundle.main.object(forInfoDictionaryKey:"CFBundleDisplayName") as? String ?? "Sprigs"),id:"inbox"){PrivateInbox()}
        #else
        WindowGroup {PrivateInbox()}
        #endif
    }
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
    #if DEBUG && os(iOS)
    @StateObject private var lab = LabModel()
    @State private var showLab = false
    #endif
    @State private var invalid = false
    @State private var expanded = Set<String>()
    @State private var query = ""
    @State private var newTopic: TopicDestination?
    @State private var compact: NavigationSplitViewColumn = .sidebar
    @FocusState private var composerFocused: Bool

    private var accent: Color {
        scheme == .dark ? Color(red: 1, green: 0.65, blue: 0.42) : Color(red: 0.63, green: 0.22, blue: 0.04)
    }
    private var received: Color {
        scheme == .dark ? Color(red: 0.20, green: 0.18, blue: 0.16) : Color(red: 0.94, green: 0.92, blue: 0.89)
    }
    private var sent: Color {
        scheme == .dark ? Color(red: 0.37, green: 0.24, blue: 0.17) : Color(red: 0.23, green: 0.18, blue: 0.15)
    }

    private func openChat(_ id: String, branchID: String? = nil, unreadOnly: Bool = false) {
        model.update {
            if let branchID { $0.openBranch(chat: id, branch: branchID) }
            else if unreadOnly { $0.selectUnread(key: id) }
            else { $0.selectChat(key: id) }
        }
        query = ""
        expanded.insert(id)
        invalid = false
        compact = .detail
    }

    @ViewBuilder private func nameButtons(_ chat: Conversation) -> some View {
        Button {
            openChat(chat.id)
        } label: {
            HStack {
                Text(chat.name.split(separator: " ").prefix(2).map { String($0.prefix(1)) }.joined().uppercased())
                    .font(.system(.subheadline, design: .default, weight: .semibold))
                    .foregroundStyle(Color(red: 0.141, green: 0.098, blue: 0.055))
                    .frame(width: 34, height: 34)
                    .background(Color(red: 0.973, green: 0.471, blue: 0.196), in: Circle())
                    .accessibilityHidden(true)
                Text(chat.name)
                if chat.draftBranchId != nil { Image(systemName: "pencil").accessibilityHidden(true) }
            }
            .frame(maxWidth: .infinity, minHeight: 44, alignment: .leading)
            .contentShape(Rectangle())
        }
        .accessibilityHint(chat.draftBranchId != nil ? Text("Resume draft")
                            : chat.unread > 0 ? Text("Newest unread message") : Text("Open Main"))
        if chat.unread > 0 {
            Button {
                openChat(chat.id, unreadOnly: true)
            } label: {
                Text(String(chat.unread))
                    .font(.subheadline.bold())
                    .padding(.horizontal, 10).padding(.vertical, 4)
                    .background(accent.opacity(0.13), in: Capsule())
                    .frame(minWidth: 44, minHeight: 44)
                    .contentShape(Rectangle())
            }
            .accessibilityValue(Text(chat.name))
            .accessibilityHint("Newest unread message")
        }
    }

    @ViewBuilder private func section(_ title: LocalizedStringKey, matches: [ChatMatch]) -> some View {
        if !matches.isEmpty {
            Section(title) {
                ForEach(matches, id: \.chat.id) { result in
                    let contact = result.chat
                    HStack(spacing: 0) {
                        nameButtons(contact)
                        if query.isEmpty {
                            Button {
                                if expanded.contains(contact.id) { expanded.remove(contact.id) }
                                else { expanded.insert(contact.id) }
                            } label: {
                                Image(systemName: expanded.contains(contact.id) ? "chevron.down" : "chevron.forward")
                                    .frame(width: 44, height: 44)
                                    .contentShape(Rectangle())
                            }
                            .accessibilityLabel(expanded.contains(contact.id) ? Text("Hide topics") : Text("Show topics"))
                            .accessibilityValue(Text(contact.name))
                        }
                    }
                    .buttonStyle(.borderless)
                    if !query.isEmpty || expanded.contains(contact.id) {
                        ForEach(result.branches, id: \.id) { item in
                            Button {
                                openChat(contact.id, branchID: item.id)
                            } label: {
                                HStack {
                                    Text(item.id == "main" ? String(localized: "Main") : item.title)
                                    if item.draftOrder > 0 {
                                        Image(systemName: "pencil").accessibilityLabel("Draft")
                                    }
                                    if item.muted {
                                        Image(systemName: "bell.slash").accessibilityLabel("Muted")
                                    }
                                    Spacer()
                                    if item.unread > 0 { Text(String(item.unread)).font(.caption) }
                                    if model.core.chatId == contact.id && model.core.branchId == item.id {
                                        Image(systemName: "checkmark")
                                    }
                                }
                                .padding(.leading)
                            }
                        }
                    }
                }
            }
        }
    }

    var body: some View {
        let session = model.core
        let chat = session.current()
        let branch = session.timeline()
        let matches = session.search(query: query, mainLabel: String(localized: "Main"))
        NavigationSplitView(preferredCompactColumn: $compact) {
            List {
                Picker("Inbox", selection: Binding(get: { session.profile }, set: { value in
                    expanded.removeAll()
                    query = ""
                    invalid = false
                    model.update { $0.switchProfile(key: value) }
                })) {
                    Text("Personal").tag("personal")
                    Text("Work").tag("work")
                }.pickerStyle(.segmented)
                Text("Sample data only").font(.caption).foregroundStyle(.secondary)
                #if DEBUG && os(iOS)
                Button("Relay test") { showLab = true }
                #endif
                section("People", matches: matches.filter { $0.chat.owner == nil })
                section("Groups", matches: matches.filter { $0.chat.owner != nil })
                if matches.isEmpty { Text("No matches") }
            }
            .navigationTitle(session.productName)
            .searchable(text: $query, prompt: "Search chats and topics")
        } detail: {
            VStack {
                HStack { nameButtons(chat) }
                    .font(.system(.title3, design: .serif, weight: .medium))
                ScrollViewReader { reader in
                    ScrollView {
                        LazyVStack(spacing: 10) {
                            ForEach(branch.entries, id: \.id) { entry in
                                let mine = entry.author == "you"
                                VStack(alignment: .leading, spacing: 4) {
                                    if chat.owner != nil && !mine {
                                        Text(session.authorName(key: entry.author)).font(.caption.bold())
                                    }
                                    Text(entry.body)
                                    Text(entry.stamp).font(.caption2)
                                }
                                    .padding(12)
                                    .foregroundStyle(mine ? Color.white : Color.primary)
                                    .background(mine ? sent : received, in: RoundedRectangle(cornerRadius: 12))
                                    .overlay {
                                        if entry.id == session.entryToReveal {
                                            RoundedRectangle(cornerRadius: 12).stroke(accent, lineWidth: 2)
                                        }
                                    }
                                    .frame(maxWidth: .infinity, alignment: mine ? .trailing : .leading)
                                    .id(entry.id)
                            }
                        }
                    }
                    .defaultScrollAnchor(.bottom)
                    .task(id: session.navigationId) {
                        composerFocused = session.resumeDraft
                        if let target = session.entryToReveal { reader.scrollTo(target, anchor: .center) }
                    }
                }
                if invalid { Text("Check message length").foregroundStyle(.red) }
                HStack {
                    TextField("Message", text: Binding(get: { session.timeline().draft }, set: { text in
                        model.update { $0.edit(text: text) }
                    }), axis: .vertical).textFieldStyle(.roundedBorder).focused($composerFocused)
                    Button("Send") {
                        model.update { invalid = !$0.submit(stamp: Date.now.formatted(date: .omitted, time: .shortened)) }
                    }.disabled(branch.draft.isEmpty)
                }
            }
            .padding()
            .id(chat.id + "/" + branch.id)
            .navigationTitle(branch.id == "main" ? String(localized: "Main") : branch.title)
            #if os(iOS)
            .navigationBarTitleDisplayMode(.inline)
            #endif
            .toolbar {
                ToolbarItem {
                    Button {
                        model.update { $0.toggleMute() }
                    } label: {
                        Label(branch.muted ? String(localized: "Unmute") : String(localized: "Mute"),
                              systemImage: branch.muted ? "bell.slash" : "bell")
                    }
                }
                ToolbarItem {
                    Button {
                        newTopic = TopicDestination(chat: chat)
                    } label: {
                        Label("New topic", systemImage: "square.and.pencil")
                    }
                }
            }
            .onAppear { model.update { $0.read() } }
        }
        .tint(accent)
        #if DEBUG && os(iOS)
        .sheet(isPresented: $showLab) { RelayLab(lab: lab) }
        #endif
        .sheet(item: $newTopic) { target in
            NewTopic(chat: target.chat) { title, message in
                var created = false
                model.update {
                    created = $0.createTopic(expectedChat: target.id, title: title,
                        mainLabel: String(localized: "Main"), message: message,
                        stamp: Date.now.formatted(date: .omitted, time: .shortened))
                }
                if created {
                    expanded.insert(target.id)
                    query = ""
                    invalid = false
                    compact = .detail
                }
                return created
            }
        }
    }
}
