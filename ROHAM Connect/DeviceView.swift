import SwiftUI
import UIKit

struct DeviceView: View {
    @EnvironmentObject private var app: AppModel
    @State private var showForgetConfirmation = false
    @State private var showCallAudioHelp = false

    var body: some View {
        NavigationStack {
            List {
                if let error = app.lastError {
                    Section {
                        InlineErrorBanner(message: error) {
                            app.clearError()
                        }
                        .listRowBackground(Color.clear)
                        .listRowInsets(EdgeInsets(top: 4, leading: 0, bottom: 4, trailing: 0))
                    }
                }

                Section {
                    connectionCard
                        .listRowBackground(Color.clear)
                        .listRowInsets(EdgeInsets(top: 6, leading: 16, bottom: 6, trailing: 16))
                }

                Section {
                    if let status = app.deviceStatus {
                        deviceCard(status)
                            .listRowBackground(Color.clear)
                            .listRowInsets(EdgeInsets(top: 6, leading: 16, bottom: 6, trailing: 16))
                    } else {
                        GlassCard {
                            HStack(spacing: 12) {
                                Image(systemName: "ipad")
                                    .font(.system(size: 24, weight: .medium))
                                    .foregroundStyle(.secondary)
                                VStack(alignment: .leading, spacing: 3) {
                                    Text(app.t("not_connected"))
                                        .font(.subheadline.weight(.semibold))
                                    Text(app.t("connection_lost_detail"))
                                        .font(.caption)
                                        .foregroundStyle(.secondary)
                                        .fixedSize(horizontal: false, vertical: true)
                                }
                            }
                        }
                        .listRowBackground(Color.clear)
                        .listRowInsets(EdgeInsets(top: 6, leading: 16, bottom: 6, trailing: 16))
                    }
                } header: {
                    Text(app.t("android_device"))
                }

                Section {
                    audioCard
                        .listRowBackground(Color.clear)
                        .listRowInsets(EdgeInsets(top: 6, leading: 16, bottom: 6, trailing: 16))
                } header: {
                    Text(app.t("audio_call"))
                }

                Section {
                    if app.syncing {
                        HStack(spacing: 10) {
                            ProgressView()
                                .tint(Theme.accent)
                            Text(app.syncText.isEmpty ? app.t("syncing") : app.syncText)
                                .font(.subheadline)
                                .foregroundStyle(.secondary)
                        }
                    }

                    syncButton(title: app.t("sync_all"), subtitle: nil, icon: "arrow.triangle.2.circlepath", what: "all")
                    syncButton(title: app.t("sync_contacts"), subtitle: app.t("sync_contacts_description"), icon: "person.2.fill", what: "contacts")
                    syncButton(title: app.t("sync_call_log"), subtitle: app.t("sync_history_description"), icon: "clock.arrow.circlepath", what: "call_log")
                    syncButton(title: app.t("sync_messages"), subtitle: app.t("sync_messages_description"), icon: "message.fill", what: "sms")
                } header: {
                    Text(app.t("sync"))
                } footer: {
                    Text(app.t("sync_failed"))
                        .font(.caption2)
                }

                Section {
                    Picker(selection: Binding(
                        get: { app.language },
                        set: { app.setLanguage($0) }
                    )) {
                        ForEach(AppLanguage.allCases) { language in
                            Text(language.title).tag(language)
                        }
                    } label: {
                        Label(app.t("language"), systemImage: "globe")
                    }

                    Toggle(isOn: Binding(
                        get: { app.hapticsEnabled },
                        set: { app.setHaptics($0) }
                    )) {
                        Label(app.t("haptics"), systemImage: "iphone.radiowaves.left.and.right")
                    }
                    .tint(Theme.accent)

                    Button {
                        openSettings()
                    } label: {
                        Label(app.t("open_settings"), systemImage: "gear")
                    }
                } header: {
                    Text(app.t("settings"))
                }

                Section {
                    GlassCard {
                        VStack(alignment: .leading, spacing: 10) {
                            HStack(spacing: 10) {
                                Image(systemName: "lock.shield.fill")
                                    .foregroundStyle(Theme.teal)
                                Text(app.t("security"))
                                    .font(.headline)
                            }
                            Text(app.t("security_detail"))
                                .font(.caption)
                                .foregroundStyle(.secondary)
                                .fixedSize(horizontal: false, vertical: true)
                            PillLabel(text: app.t("connection_secure"), color: Theme.teal, icon: "checkmark.shield.fill")
                        }
                    }
                    .listRowBackground(Color.clear)
                    .listRowInsets(EdgeInsets(top: 6, leading: 16, bottom: 6, trailing: 16))
                }

                Section {
                    GlassCard {
                        VStack(alignment: .leading, spacing: 10) {
                            HStack(spacing: 10) {
                                Image(systemName: "moon.stars.fill")
                                    .foregroundStyle(Theme.accent)
                                Text(app.t("background"))
                                    .font(.headline)
                            }
                            HStack(spacing: 8) {
                                StatusDot(isActive: app.connectionPhase == .connected)
                                Text(app.t("background_running"))
                                    .font(.subheadline)
                            }
                            Text(app.t("background_note"))
                                .font(.caption)
                                .foregroundStyle(.secondary)
                                .fixedSize(horizontal: false, vertical: true)
                            Text(app.t("low_power_note"))
                                .font(.caption)
                                .foregroundStyle(.secondary)
                                .fixedSize(horizontal: false, vertical: true)
                            PillLabel(text: app.t("low_power_mode"), color: Theme.orange, icon: "battery.25")
                        }
                    }
                    .listRowBackground(Color.clear)
                    .listRowInsets(EdgeInsets(top: 6, leading: 16, bottom: 6, trailing: 16))
                }

                Section {
                    if let pairedName = app.pairedDeviceName, !pairedName.isEmpty {
                        LabeledContent(app.t("connected_device")) {
                            Text(pairedName)
                                .foregroundStyle(.secondary)
                        }
                    }
                    Button(role: .destructive) {
                        showForgetConfirmation = true
                    } label: {
                        Label(app.t("forget_android"), systemImage: "trash")
                    }
                } header: {
                    Text(app.t("pairing_details"))
                }

                Section {
                    LabeledContent(app.t("version")) {
                        Text("1.0.0")
                            .foregroundStyle(.secondary)
                    }
                    LabeledContent(app.t("app_name")) {
                        Text("ROHAM")
                            .foregroundStyle(.secondary)
                    }
                } header: {
                    Text(app.t("about"))
                }
            }
            .listStyle(.insetGrouped)
            .navigationTitle(app.t("device"))
            .confirmationDialog(
                app.t("forget_device"),
                isPresented: $showForgetConfirmation,
                titleVisibility: .visible
            ) {
                Button(app.t("forget_device"), role: .destructive) {
                    app.forgetDevice()
                }
                Button(app.t("cancel"), role: .cancel) {}
            } message: {
                Text(app.t("forget_message"))
            }
            .sheet(isPresented: $showCallAudioHelp) {
                CallAudioHelpView()
                    .environmentObject(app)
            }
        }
    }

    private var connectionCard: some View {
        GlassCard {
            HStack(alignment: .top, spacing: 12) {
                ZStack {
                    Circle()
                        .fill((app.connectionPhase == .connected ? Theme.green : (app.connectionPhase == .connecting ? Theme.accent : Theme.orange)).opacity(0.14))
                    Image(systemName: app.connectionPhase == .connected ? "checkmark.circle.fill" : (app.connectionPhase == .connecting ? "arrow.triangle.2.circlepath" : "exclamationmark.circle.fill"))
                        .font(.system(size: 22, weight: .semibold))
                        .foregroundStyle(app.connectionPhase == .connected ? Theme.green : (app.connectionPhase == .connecting ? Theme.accent : Theme.orange))
                }
                .frame(width: 46, height: 46)

                VStack(alignment: .leading, spacing: 4) {
                    Text(connectionTitle)
                        .font(.headline)
                    Text(connectionSubtitle)
                        .font(.caption)
                        .foregroundStyle(.secondary)
                        .fixedSize(horizontal: false, vertical: true)
                }

                Spacer(minLength: 6)

                if app.connectionPhase == .disconnected {
                    Button(app.t("reconnect")) {
                        app.reconnect()
                    }
                    .font(.caption.weight(.semibold))
                    .buttonStyle(.bordered)
                }
            }
        }
    }

    private var connectionTitle: String {
        switch app.connectionPhase {
        case .connected: return String(format: app.t("connected_to"), app.connectedName)
        case .connecting: return app.t("reconnecting")
        case .disconnected: return app.t("not_connected")
        }
    }

    private var connectionSubtitle: String {
        switch app.connectionPhase {
        case .connected: return app.t("connection_secure")
        case .connecting: return app.t("connection_waiting")
        case .disconnected: return app.t("connection_lost_detail")
        }
    }

    private func deviceCard(_ status: DeviceStatus) -> some View {
        GlassCard {
            VStack(alignment: .leading, spacing: 14) {
                HStack(alignment: .top, spacing: 12) {
                    ZStack {
                        RoundedRectangle(cornerRadius: 14, style: .continuous)
                            .fill(Theme.accent.opacity(0.12))
                        Image(systemName: "ipad")
                            .font(.system(size: 22, weight: .semibold))
                            .foregroundStyle(Theme.accent)
                    }
                    .frame(width: 48, height: 48)

                    VStack(alignment: .leading, spacing: 3) {
                        Text(status.name)
                            .font(.headline)
                            .lineLimit(1)
                        HStack(spacing: 6) {
                            SignalBars(level: status.signal)
                            Text(status.carrier.isEmpty ? app.t("no_carrier") : status.carrier)
                                .font(.caption)
                                .foregroundStyle(.secondary)
                                .lineLimit(1)
                        }
                    }
                    Spacer(minLength: 6)
                    PillLabel(text: status.simState.isEmpty ? app.t("sim_label") : status.simState, color: status.simState.uppercased().contains("READY") ? Theme.green : Theme.orange, icon: "simcard.fill")
                }

                Divider()

                HStack(spacing: 12) {
                    DeviceMetric(title: app.t("battery"), icon: "battery.100", value: BatteryBadge(level: status.battery, charging: status.charging))
                    Divider()
                        .frame(height: 34)
                    DeviceMetric(title: app.t("signal"), icon: "antenna.radiowaves.left.and.right", value: SignalBars(level: status.signal, tint: Theme.green))
                }

                HStack(spacing: 12) {
                    DeviceMetricText(title: app.t("carrier"), value: status.carrier.isEmpty ? app.t("unknown") : status.carrier)
                    Divider()
                        .frame(height: 34)
                    DeviceMetricText(title: app.t("network"), value: status.network.isEmpty ? app.t("unknown") : status.network)
                }

                if !status.smsRole {
                    Text(app.t("SMS_default_required"))
                        .font(.caption)
                        .foregroundStyle(.secondary)
                        .fixedSize(horizontal: false, vertical: true)
                }
            }
        }
    }

    private var audioCard: some View {
        GlassCard {
            VStack(alignment: .leading, spacing: 12) {
                HStack(alignment: .top, spacing: 12) {
                    ZStack {
                        RoundedRectangle(cornerRadius: 14, style: .continuous)
                            .fill(Theme.teal.opacity(0.14))
                        Image(systemName: "waveform")
                            .font(.system(size: 22, weight: .semibold))
                            .foregroundStyle(Theme.teal)
                    }
                    .frame(width: 48, height: 48)

                    VStack(alignment: .leading, spacing: 3) {
                        Text(audioTitle)
                            .font(.headline)
                        Text(audioSubtitle)
                            .font(.caption)
                            .foregroundStyle(.secondary)
                            .fixedSize(horizontal: false, vertical: true)
                    }
                    Spacer(minLength: 6)
                    PillLabel(text: app.audioTransport == .l2cap ? app.t("high_quality") : app.t("standard_quality"), color: app.audioMode == .full ? Theme.green : (app.audioMode == .limited ? Theme.orange : Color.secondary), icon: "waveform")
                }

                Divider()

                HStack(spacing: 10) {
                    Image(systemName: audioModeIcon)
                        .foregroundStyle(audioModeColor)
                    Text(audioDetailText)
                        .font(.caption)
                        .foregroundStyle(.secondary)
                        .fixedSize(horizontal: false, vertical: true)
                }

                Button {
                    showCallAudioHelp = true
                } label: {
                    Label(app.t("enable_call_audio"), systemImage: "lock.open.fill")
                        .frame(maxWidth: .infinity)
                }
                .buttonStyle(.bordered)
            }
        }
    }

    private var audioTitle: String {
        switch app.audioMode {
        case .full: return app.t("android_audio_full")
        case .limited: return app.t("android_audio_limited")
        case .off: return app.t("audio_off")
        }
    }

    private var audioSubtitle: String {
        if let mode = app.deviceStatus?.audioMode, !mode.isEmpty {
            return mode == "full" ? app.t("full_audio_ok") : app.t("call_audio_note")
        }
        return app.t("call_audio_note")
    }

    private var audioModeIcon: String {
        switch app.audioMode {
        case .full: return "checkmark.circle.fill"
        case .limited: return "exclamationmark.circle.fill"
        case .off: return "info.circle.fill"
        }
    }

    private var audioModeColor: Color {
        switch app.audioMode {
        case .full: return Theme.green
        case .limited: return Theme.orange
        case .off: return .secondary
        }
    }

    private var audioDetailText: String {
        if let detail = app.deviceStatus?.audioDetail, !detail.isEmpty {
            return detail
        }
        switch app.audioMode {
        case .full: return app.t("full_audio_ok")
        case .limited: return app.t("limited_audio")
        case .off: return app.t("call_audio_note")
        }
    }

    private func syncButton(title: String, subtitle: String?, icon: String, what: String) -> some View {
        Button {
            app.sync(what: what)
        } label: {
            HStack(spacing: 12) {
                Image(systemName: icon)
                    .font(.system(size: 16, weight: .semibold))
                    .foregroundStyle(Theme.accent)
                    .frame(width: 30, height: 30)
                    .background(Theme.accent.opacity(0.12), in: RoundedRectangle(cornerRadius: 9, style: .continuous))
                VStack(alignment: .leading, spacing: 2) {
                    Text(title)
                        .foregroundStyle(.primary)
                    if let subtitle = subtitle, !subtitle.isEmpty {
                        Text(subtitle)
                            .font(.caption)
                            .foregroundStyle(.secondary)
                    }
                }
                Spacer(minLength: 0)
            }
        }
        .disabled(app.syncing || app.connectionPhase != .connected)
    }

    private func openSettings() {
        if let url = URL(string: UIApplication.openSettingsURLString) {
            UIApplication.shared.open(url)
        }
    }
}

private struct DeviceMetric<Value: View>: View {
    let title: String
    let icon: String
    let value: Value

    var body: some View {
        VStack(alignment: .leading, spacing: 5) {
            HStack(spacing: 5) {
                Image(systemName: icon)
                    .font(.caption)
                Text(title)
                    .font(.caption)
            }
            .foregroundStyle(.secondary)
            value
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }
}

private struct DeviceMetricText: View {
    let title: String
    let value: String

    var body: some View {
        VStack(alignment: .leading, spacing: 4) {
            Text(title)
                .font(.caption)
                .foregroundStyle(.secondary)
            Text(value)
                .font(.subheadline.weight(.medium))
                .lineLimit(1)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }
}

struct CallAudioHelpView: View {
    @EnvironmentObject private var app: AppModel
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 16) {
                    GlassCard {
                        VStack(alignment: .leading, spacing: 10) {
                            HStack(spacing: 10) {
                                Image(systemName: "waveform.badge.mic")
                                    .foregroundStyle(Theme.teal)
                                Text(app.t("enable_call_audio"))
                                    .font(.headline)
                            }
                            Text(app.t("call_audio_help"))
                                .font(.subheadline)
                                .foregroundStyle(.secondary)
                                .fixedSize(horizontal: false, vertical: true)
                        }
                    }

                    GlassCard {
                        VStack(alignment: .leading, spacing: 14) {
                            helpStep(number: "1", title: app.t("install_shizuku"), icon: "arrow.down.circle.fill")
                            Divider()
                            helpStep(number: "2", title: app.t("open_shizuku"), icon: "lock.open.fill")
                            Divider()
                            helpStep(number: "3", title: app.t("grant_shizuku"), icon: "checkmark.shield.fill")
                        }
                    }

                    Text(app.t("call_audio_note"))
                        .font(.footnote)
                        .foregroundStyle(.secondary)
                        .fixedSize(horizontal: false, vertical: true)
                        .padding(.horizontal, 4)

                    if let mode = app.deviceStatus?.audioMode, !mode.isEmpty {
                        HStack(spacing: 10) {
                            StatusDot(isActive: mode == "full")
                            Text(mode == "full" ? app.t("full_audio_ok") : app.t("limited_audio"))
                                .font(.footnote)
                                .foregroundStyle(.secondary)
                        }
                        .padding(.horizontal, 4)
                    }
                }
                .padding(20)
            }
            .background(Color(.systemGroupedBackground))
            .navigationTitle(app.t("audio_engine"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button(app.t("done")) {
                        dismiss()
                    }
                }
            }
        }
    }

    private func helpStep(number: String, title: String, icon: String) -> some View {
        HStack(spacing: 12) {
            Text(number)
                .font(.caption.weight(.bold))
                .foregroundStyle(Theme.accent)
                .frame(width: 24, height: 24)
                .background(Theme.accent.opacity(0.12), in: Circle())
            Text(title)
                .font(.subheadline)
            Spacer(minLength: 4)
            Image(systemName: icon)
                .foregroundStyle(.secondary)
        }
    }
}

#Preview {
    DeviceView()
        .environmentObject(AppModel())
}
