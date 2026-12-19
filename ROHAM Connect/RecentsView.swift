import SwiftUI
import UIKit

private enum RecentsFilter: String, CaseIterable {
    case all
    case missed
}

struct RecentsView: View {
    @EnvironmentObject private var app: AppModel
    @State private var filter: RecentsFilter = .all

    private var filtered: [CallRecord] {
        let sorted = app.recents.sorted { $0.date > $1.date }
        if filter == .missed {
            return sorted.filter { $0.isMissed }
        }
        return sorted
    }

    var body: some View {
        NavigationStack {
            List {
                Section {
                    Picker("", selection: $filter) {
                        Text(app.t("recents_all")).tag(RecentsFilter.all)
                        Text(app.t("recents_missed")).tag(RecentsFilter.missed)
                    }
                    .pickerStyle(.segmented)
                }
                .listRowInsets(EdgeInsets(top: 8, leading: 0, bottom: 8, trailing: 0))
                .listRowBackground(Color.clear)

                if filtered.isEmpty {
                    Section {
                        EmptyStateView(
                            icon: "clock.arrow.circlepath",
                            title: app.t("no_recents"),
                            message: app.t("no_recents_detail")
                        )
                        .listRowBackground(Color.clear)
                        .listRowInsets(EdgeInsets())
                    }
                } else {
                    Section {
                        ForEach(filtered) { record in
                            Button {
                                app.dial(number: record.number)
                            } label: {
                                callRow(record)
                            }
                            .buttonStyle(.plain)
                            .contextMenu {
                                Button {
                                    app.dial(number: record.number)
                                } label: {
                                    Label(app.t("call_back"), systemImage: "phone.fill")
                                }
                                Button {
                                    UIPasteboard.general.string = record.number
                                } label: {
                                    Label(app.t("copy_number"), systemImage: "doc.on.doc")
                                }
                            }
                        }
                    }
                }
            }
            .listStyle(.insetGrouped)
            .navigationTitle(app.t("recents"))
            .refreshable {
                app.sync(what: "call_log")
            }
        }
    }

    private func callRow(_ record: CallRecord) -> some View {
        let tint = record.isMissed ? Theme.red : (record.isOutgoing ? Theme.accent : Theme.green)
        let icon = record.isMissed ? "phone.arrow.down.left" : (record.isOutgoing ? "phone.arrow.up.right" : "phone.arrow.down.left")
        let typeTitle = record.isMissed ? app.t("missed_call") : (record.isOutgoing ? app.t("outgoing_call") : app.t("incoming_call"))

        return HStack(spacing: 12) {
            AvatarView(title: record.displayName, size: 44)

            VStack(alignment: .leading, spacing: 3) {
                Text(record.displayName)
                    .font(.body.weight(.medium))
                    .foregroundStyle(record.isMissed ? Theme.red : .primary)
                    .lineLimit(1)
                HStack(spacing: 5) {
                    Image(systemName: icon)
                        .font(.caption2.weight(.semibold))
                        .foregroundStyle(tint)
                    Text(typeTitle)
                        .font(.caption)
                        .foregroundStyle(.secondary)
                    Text("·")
                        .font(.caption)
                        .foregroundStyle(.tertiary)
                    Text(CallRecord.formattedDate(record.date, language: app.language))
                        .font(.caption)
                        .foregroundStyle(.secondary)
                        .lineLimit(1)
                }
            }

            Spacer(minLength: 6)

            VStack(alignment: .trailing, spacing: 4) {
                if record.duration > 0 && !record.isMissed {
                    Text(record.durationText)
                        .font(.caption)
                        .foregroundStyle(.secondary)
                        .monospacedDigit()
                }
                Image(systemName: "phone.fill")
                    .font(.system(size: 15, weight: .semibold))
                    .foregroundStyle(Theme.green)
                    .frame(width: 30, height: 30)
                    .background(Theme.green.opacity(0.12), in: Circle())
            }
        }
        .contentShape(Rectangle())
        .padding(.vertical, 2)
    }
}

#Preview {
    RecentsView()
        .environmentObject(AppModel())
}
