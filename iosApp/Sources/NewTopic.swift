import SwiftUI
import MessagingCore

struct TopicDestination: Identifiable {
    let chat: Conversation
    var id: String { chat.id }
}

struct NewTopic: View {
    let chat: Conversation
    let send: (String, String) -> Bool
    @Environment(\.dismiss) private var dismiss
    @State private var title = ""
    @State private var message = ""
    @State private var invalid = false

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    LabeledContent("Send to") { Text(chat.name) }
                    if chat.owner != nil {
                        Text("Everyone in this group will see the topic and message.")
                            .foregroundStyle(.secondary)
                    }
                }
                Section {
                    TextField("Topic name", text: $title)
                    TextField("First message", text: $message, axis: .vertical)
                        .lineLimit(2...6)
                    if invalid {
                        Text("Choose a name other than Main (1–64 characters) and enter a message up to 16 KiB.")
                            .foregroundStyle(.red)
                    }
                }
            }
            .formStyle(.grouped)
            .navigationTitle("New topic")
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("Cancel") { dismiss() }
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button("Send") {
                        if send(title, message) { dismiss() } else { invalid = true }
                    }
                    .disabled(title.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty ||
                              message.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
                }
            }
        }
        #if os(macOS)
        .frame(minWidth: 420, minHeight: 360)
        #endif
    }
}
