import SwiftUI

struct ContactsView: View {
    @EnvironmentObject private var app: AppModel
    @State private var search = ""

    private var filtered: [Contact] {
        let query = search.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        let sorted = app.contacts.sorted { $0.name.localizedCaseInsensitiveCompare($1.name) == .orderedAscending }
        guard !query.isEmpty else { return sorted }
        return sorted.filter {
            $0.name.lowercased().contains(query) ||
                $0.numbers.contains(where: { $0.lowercased().contains(query) })
        }
    }

    var body: some View {
        NavigationStack {
            List {
                if filtered.isEmpty {
                    Section {
                        EmptyStateView(
                            icon: "person.crop.circle",
                            title: app.t("no_contacts"),
                            message: app.deviceStatus?.contactsPermission == false ? app.t("contacts_permission") : app.t("no_contacts_detail"),
                            actionTitle: app.t("sync_contacts_now"),
                            action: { app.sync(what: "contacts") }
                        )
                        .listRowBackground(Color.clear)
                        .listRowInsets(EdgeInsets())
                    }
                } else {
                    Section {
                        ForEach(filtered) { contact in
                            NavigationLink(value: contact) {
                                contactRow(contact)
                            }
                        }
                    }
                }
            }
            .listStyle(.insetGrouped)
            .navigationTitle(app.t("contacts"))
            .navigationDestination(for: Contact.self) { contact in
                ContactDetailView(contact: contact)
            }
            .searchable(text: $search, prompt: app.t("search_contacts"))
            .refreshable {
                app.sync(what: "contacts")
            }
            .toolbar {
                ToolbarItem(placement: .topBarTrailing) {
                    Button {
                        app.sync(what: "contacts")
                    } label: {
                        Image(systemName: "arrow.triangle.2.circlepath")
                    }
                    .accessibilityLabel(app.t("sync_contacts"))
                }
            }
        }
    }

    private func contactRow(_ contact: Contact) -> some View {
        HStack(spacing: 12) {
            AvatarView(title: contact.name, size: 44)
            VStack(alignment: .leading, spacing: 2) {
                Text(contact.name)
                    .font(.body.weight(.medium))
                    .lineLimit(1)
                if let number = contact.numbers.first {
                    Text(number)
                        .font(.caption)
                        .foregroundStyle(.secondary)
                        .lineLimit(1)
                        .environment(\.layoutDirection, .leftToRight)
                }
            }
        }
        .padding(.vertical, 2)
    }
}

struct ContactDetailView: View {
    let contact: Contact
    @EnvironmentObject private var app: AppModel
    @State private var messageNumber: String?
    @State private var showMessage = false

    var body: some View {
        List {
            Section {
                VStack(spacing: 10) {
                    AvatarView(title: contact.name, size: 86)
                    Text(contact.name)
                        .font(.title2.weight(.semibold))
                        .multilineTextAlignment(.center)
                    if let first = contact.numbers.first {
                        Text(first)
                            .font(.subheadline)
                            .foregroundStyle(.secondary)
                            .environment(\.layoutDirection, .leftToRight)
                    }
                }
                .frame(maxWidth: .infinity)
                .padding(.vertical, 8)
            }
            .listRowBackground(Color.clear)

            Section {
                if contact.numbers.isEmpty {
                    Text(app.t("no_phone_number"))
                        .foregroundStyle(.secondary)
                } else {
                    ForEach(contact.numbers, id: \.self) { number in
                        numberRow(number)
                    }
                }
            } header: {
                Text(app.t("phone_number"))
            }

            Section {
                Button {
                    if let number = contact.numbers.first {
                        app.dial(number: number)
                    }
                } label: {
                    Label(app.t("call_contact"), systemImage: "phone.fill")
                        .frame(maxWidth: .infinity, alignment: .leading)
                }
                .disabled(contact.numbers.isEmpty)

                Button {
                    if let number = contact.numbers.first {
                        messageNumber = number
                        showMessage = true
                    }
                } label: {
                    Label(app.t("message_contact"), systemImage: "message.fill")
                        .frame(maxWidth: .infinity, alignment: .leading)
                }
                .disabled(contact.numbers.isEmpty)
            }
        }
        .listStyle(.insetGrouped)
        .navigationTitle(contact.name)
        .navigationBarTitleDisplayMode(.inline)
        .sheet(isPresented: $showMessage) {
            NewMessageView(initialTo: messageNumber ?? "")
                .environmentObject(app)
        }
    }

    private func numberRow(_ number: String) -> some View {
        HStack(spacing: 10) {
            Text(number)
                .font(.body.monospacedDigit())
                .textSelection(.enabled)
                .environment(\.layoutDirection, .leftToRight)
            Spacer(minLength: 8)
            Button {
                app.dial(number: number)
            } label: {
                Image(systemName: "phone.fill")
                    .foregroundStyle(Theme.green)
                    .frame(width: 32, height: 32)
                    .background(Theme.green.opacity(0.12), in: Circle())
            }
            .buttonStyle(.plain)
            .accessibilityLabel(app.t("call_contact"))

            Button {
                messageNumber = number
                showMessage = true
            } label: {
                Image(systemName: "message.fill")
                    .foregroundStyle(Theme.accent)
                    .frame(width: 32, height: 32)
                    .background(Theme.accent.opacity(0.12), in: Circle())
            }
            .buttonStyle(.plain)
            .accessibilityLabel(app.t("message_contact"))
        }
        .padding(.vertical, 2)
    }
}

#Preview {
    ContactsView()
        .environmentObject(AppModel())
}
