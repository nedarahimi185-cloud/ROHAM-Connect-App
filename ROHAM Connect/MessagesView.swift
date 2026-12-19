import SwiftUI
import UIKit

struct MessagesView: View {
    @EnvironmentObject private var app: AppModel
    @State private var path: [String] = []
    @State private var search = ""
    @State private var showNewMessage = false

    private var filtered: [Conversation] {
        let query = search.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        guard !query.isEmpty else { return app.conversations }
        return app.conversations.filter { conversation in
            conversation.displayName.lowercased().contains(query) ||
                conversation.address.lowercased().contains(query) ||
                conversation.messages.contains(where: { $0.body.lowercased().contains(query) })
        }
    }

    var body: some View {
        NavigationStack(path: $path) {
            List {
                if filtered.isEmpty {
                    Section {
                        EmptyStateView(
                            icon: "message",
                            title: app.t("no_messages"),
                            message: app.t("no_messages_detail"),
                            actionTitle: app.t("new_message"),
                            action: { showNewMessage = true }
                        )
                        .listRowBackground(Color.clear)
                        .listRowInsets(EdgeInsets())
                    }
                } else {
                    Section {
                        ForEach(filtered) { conversation in
                            NavigationLink(value: conversation.address) {
                                conversationRow(conversation)
                            }
                        }
                    }
                }
            }
            .listStyle(.insetGrouped)
            .navigationTitle(app.t("messages"))
            .navigationDestination(for: String.self) { address in
                ConversationView(address: address)
            }
            .searchable(text: $search, prompt: app.t("search"))
            .refreshable {
                app.sync(what: "sms")
            }
            .toolbar {
                ToolbarItem(placement: .topBarTrailing) {
                    Button {
                        showNewMessage = true
                    } label: {
                        Image(systemName: "square.and.pencil")
                    }
                    .accessibilityLabel(app.t("new_message"))
                }
            }
            .sheet(isPresented: $showNewMessage) {
                NewMessageView()
                    .environmentObject(app)
            }
            .onChange(of: app.openConversation) { _, address in
                guard let address = address else { return }
                path = [address]
                app.openConversation = nil
            }
            .onAppear {
                if let address = app.openConversation {
                    path = [address]
                    app.openConversation = nil
                }
            }
        }
    }

    private func conversationRow(_ conversation: Conversation) -> some View {
        HStack(spacing: 12) {
            AvatarView(title: conversation.displayName, size: 46)

            VStack(alignment: .leading, spacing: 3) {
                HStack(spacing: 6) {
                    Text(conversation.displayName)
                        .font(.body.weight(.semibold))
                        .foregroundStyle(conversation.unread > 0 ? .primary : .primary)
                        .lineLimit(1)
                    Spacer(minLength: 4)
                    if let last = conversation.last {
                        Text(SMSMessage.formattedTime(last.date, language: app.language))
                            .font(.caption)
                            .foregroundStyle(.secondary)
                            .lineLimit(1)
                    }
                }

                HStack(spacing: 6) {
                    if let last = conversation.last {
                        if last.isOutgoing {
                            Text(app.t("you") + ":")
                                .font(.subheadline)
                                .foregroundStyle(.secondary)
                        }
                        Text(last.body)
                            .font(.subheadline)
                            .foregroundStyle(.secondary)
                            .lineLimit(1)
                    }
                    Spacer(minLength: 4)
                    if conversation.unread > 0 {
                        Text("\(conversation.unread)")
                            .font(.caption2.weight(.bold))
                            .foregroundStyle(.white)
                            .frame(minWidth: 20, minHeight: 20)
                            .padding(.horizontal, 5)
                            .background(Theme.accent, in: Capsule())
                    }
                }
            }
        }
        .padding(.vertical, 2)
    }
}

struct ConversationView: View {
    let address: String
    @EnvironmentObject private var app: AppModel
    @State private var draft = ""
    @FocusState private var composerFocused: Bool

    private var messages: [SMSMessage] {
        app.messages.filter { $0.address == address }.sorted { $0.date < $1.date }
    }

    private var title: String {
        if let name = messages.compactMap({ $0.name }).first(where: { !$0.isEmpty }) {
            return name
        }
        if let contact = app.contacts.first(where: { $0.numbers.contains(address) }) {
            return contact.name
        }
        return address
    }

    var body: some View {
        ZStack {
            Color(.systemGroupedBackground)
                .ignoresSafeArea()

            ScrollViewReader { proxy in
                ScrollView {
                    if messages.isEmpty {
                        EmptyStateView(
                            icon: "message",
                            title: app.t("no_messages"),
                            message: app.t("start_conversation")
                        )
                        .padding(.top, 30)
                    } else {
                        LazyVStack(spacing: 8) {
                            ForEach(messages) { message in
                                messageBubble(message)
                                    .id(message.id)
                            }
                            Color.clear
                                .frame(height: 1)
                                .id("bottom")
                        }
                        .padding(.horizontal, 14)
                        .padding(.vertical, 12)
                    }
                }
                .scrollDismissesKeyboard(.interactively)
                .onAppear {
                    app.markConversationRead(address)
                    scrollToBottom(proxy: proxy, animated: false)
                }
                .onChange(of: messages.count) { _, _ in
                    app.markConversationRead(address)
                    scrollToBottom(proxy: proxy, animated: true)
                }
                .onChange(of: composerFocused) { _, focused in
                    if focused {
                        scrollToBottom(proxy: proxy, animated: true)
                    }
                }
            }
        }
        .safeAreaInset(edge: .bottom, spacing: 0) {
            composer
        }
        .navigationTitle(title)
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            ToolbarItem(placement: .topBarTrailing) {
                Button {
                    app.dial(number: address)
                } label: {
                    Image(systemName: "phone.fill")
                }
                .accessibilityLabel(app.t("call"))
            }
        }
    }

    private var composer: some View {
        HStack(alignment: .bottom, spacing: 8) {
            TextField(app.t("body_placeholder"), text: $draft, axis: .vertical)
                .lineLimit(1...4)
                .textFieldStyle(.plain)
                .padding(.horizontal, 14)
                .padding(.vertical, 10)
                .background(.ultraThinMaterial, in: RoundedRectangle(cornerRadius: 21, style: .continuous))
                .overlay(
                    RoundedRectangle(cornerRadius: 21, style: .continuous)
                        .strokeBorder(Color.primary.opacity(0.07), lineWidth: 0.5)
                )
                .focused($composerFocused)

            Button {
                send()
            } label: {
                Image(systemName: "arrow.up.circle.fill")
                    .font(.system(size: 32, weight: .regular))
                    .foregroundStyle(canSend ? Theme.accent : Color.secondary.opacity(0.45))
            }
            .buttonStyle(.plain)
            .disabled(!canSend)
            .accessibilityLabel(app.t("send"))
        }
        .padding(.horizontal, 12)
        .padding(.vertical, 8)
        .background(.bar)
    }

    private var canSend: Bool {
        !draft.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
    }

    private func send() {
        let text = draft.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !text.isEmpty else { return }
        app.sendSMS(to: address, body: text)
        draft = ""
        if app.hapticsEnabled {
            UIImpactFeedbackGenerator(style: .light).impactOccurred()
        }
    }

    private func messageBubble(_ message: SMSMessage) -> some View {
        HStack(alignment: .bottom, spacing: 0) {
            if message.isOutgoing {
                Spacer(minLength: 46)
            }

            VStack(alignment: message.isOutgoing ? .trailing : .leading, spacing: 3) {
                Text(message.body)
                    .font(.body)
                    .foregroundStyle(message.isOutgoing ? Color.white : Color.primary)
                    .multilineTextAlignment(message.isOutgoing ? .trailing : .leading)
                    .padding(.horizontal, 13)
                    .padding(.vertical, 9)
                    .background(
                        message.isOutgoing ? Theme.accent : Color(.secondarySystemBackground),
                        in: RoundedRectangle(cornerRadius: 19, style: .continuous)
                    )

                HStack(spacing: 4) {
                    Text(SMSMessage.formattedTime(message.date, language: app.language))
                        .font(.caption2)
                        .foregroundStyle(.secondary)
                    if message.isOutgoing {
                        statusView(message)
                    }
                }
                .padding(.horizontal, 4)
            }

            if !message.isOutgoing {
                Spacer(minLength: 46)
            }
        }
        .contextMenu {
            Button {
                UIPasteboard.general.string = message.body
            } label: {
                Label(app.t("copy"), systemImage: "doc.on.doc")
            }
        }
    }

    @ViewBuilder
    private func statusView(_ message: SMSMessage) -> some View {
        switch message.status {
        case "sending":
            Image(systemName: "clock")
                .font(.caption2)
                .foregroundStyle(.secondary)
                .accessibilityLabel(app.t("sending"))
        case "failed":
            Text(app.t("failed"))
                .font(.caption2.weight(.semibold))
                .foregroundStyle(Theme.red)
        case "delivered":
            Image(systemName: "checkmark.circle.fill")
                .font(.caption2)
                .foregroundStyle(Theme.green)
                .accessibilityLabel(app.t("delivered"))
        default:
            Image(systemName: "checkmark")
                .font(.caption2.weight(.semibold))
                .foregroundStyle(.secondary)
                .accessibilityLabel(app.t("sent"))
        }
    }

    private func scrollToBottom(proxy: ScrollViewProxy, animated: Bool) {
        DispatchQueue.main.asyncAfter(deadline: .now() + 0.05) {
            if animated {
                withAnimation(.easeOut(duration: 0.2)) {
                    proxy.scrollTo("bottom", anchor: .bottom)
                }
            } else {
                proxy.scrollTo("bottom", anchor: .bottom)
            }
        }
    }
}

struct NewMessageView: View {
    @EnvironmentObject private var app: AppModel
    @Environment(\.dismiss) private var dismiss
    @State private var to: String
    @State private var bodyText = ""
    @State private var contactSearch = ""
    @FocusState private var toFocused: Bool

    init(initialTo: String = "") {
        _to = State(initialValue: initialTo)
    }

    private var filteredContacts: [Contact] {
        let query = contactSearch.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        let available = app.contacts.filter { !$0.primaryNumber.isEmpty }
        guard !query.isEmpty else { return Array(available.prefix(40)) }
        return available.filter {
            $0.name.lowercased().contains(query) ||
                $0.numbers.contains(where: { $0.lowercased().contains(query) })
        }
    }

    private var canSend: Bool {
        !to.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty &&
            !bodyText.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
    }

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    TextField(app.t("to"), text: $to)
                        .keyboardType(.phonePad)
                        .textContentType(.telephoneNumber)
                        .focused($toFocused)
                } header: {
                    Text(app.t("to"))
                }

                Section {
                    TextField(app.t("body_placeholder"), text: $bodyText, axis: .vertical)
                        .lineLimit(4...12)
                } header: {
                    Text(app.t("message"))
                }

                if to.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty && !filteredContacts.isEmpty {
                    Section {
                        ForEach(filteredContacts) { contact in
                            Button {
                                to = contact.primaryNumber
                                toFocused = false
                            } label: {
                                HStack(spacing: 12) {
                                    AvatarView(title: contact.name, size: 38)
                                    VStack(alignment: .leading, spacing: 2) {
                                        Text(contact.name)
                                            .foregroundStyle(.primary)
                                        Text(contact.primaryNumber)
                                            .font(.caption)
                                            .foregroundStyle(.secondary)
                                    }
                                    Spacer(minLength: 0)
                                }
                            }
                            .buttonStyle(.plain)
                        }
                    } header: {
                        Text(app.t("contacts_title"))
                    }
                }
            }
            .searchable(text: $contactSearch, prompt: app.t("search_contacts"))
            .navigationTitle(app.t("new_message"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button(app.t("cancel")) {
                        dismiss()
                    }
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button(app.t("send")) {
                        app.sendSMS(to: to, body: bodyText)
                        dismiss()
                    }
                    .disabled(!canSend)
                }
            }
            .onAppear {
                if to.isEmpty {
                    toFocused = true
                }
            }
        }
    }
}

#Preview {
    MessagesView()
        .environmentObject(AppModel())
}
