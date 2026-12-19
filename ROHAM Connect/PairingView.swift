import SwiftUI
import UIKit

struct PairingView: View {
    @EnvironmentObject private var app: AppModel
    @State private var showPIN = false

    var body: some View {
        ZStack {
            Color(.systemGroupedBackground)
                .ignoresSafeArea()

            ScrollView {
                VStack(spacing: 18) {
                    header
                    statusContent
                    if let error = app.lastError {
                        InlineErrorBanner(message: error) {
                            app.clearError()
                        }
                    }
                    setupSteps
                    securityCard
                    footer
                }
                .padding(.horizontal, 20)
                .padding(.top, 20)
                .padding(.bottom, 36)
            }
        }
        .sheet(isPresented: $showPIN) {
            PINEntrySheet()
                .environmentObject(app)
        }
        .onAppear {
            if app.pairStage == .needsPIN {
                showPIN = true
            }
        }
        .onChange(of: app.pairStage) { _, newValue in
            if newValue == .needsPIN {
                showPIN = true
            }
            if newValue == .idle {
                showPIN = false
            }
        }
        .onChange(of: app.isPaired) { _, paired in
            if paired {
                showPIN = false
            }
        }
    }

    private var header: some View {
        VStack(spacing: 10) {
            ZStack {
                RoundedRectangle(cornerRadius: 22, style: .continuous)
                    .fill(Theme.accent.opacity(0.12))
                Image(systemName: "antenna.radiowaves.left.and.right")
                    .font(.system(size: 30, weight: .semibold))
                    .foregroundStyle(Theme.accent)
            }
            .frame(width: 78, height: 78)
            .accessibilityHidden(true)

            Text(app.t("app_name"))
                .font(.system(.largeTitle, design: .rounded).weight(.bold))
                .multilineTextAlignment(.center)

            Text(app.t("app_tagline"))
                .font(.subheadline)
                .foregroundStyle(.secondary)
                .multilineTextAlignment(.center)
                .fixedSize(horizontal: false, vertical: true)
        }
        .padding(.top, 8)
    }

    @ViewBuilder
    private var statusContent: some View {
        switch app.pairStage {
        case .scanning:
            scanningCard
        case .connecting, .authenticating:
            connectingCard
        case .idle, .needsPIN, .paired:
            startCard
        }
    }

    private var startCard: some View {
        VStack(spacing: 14) {
            Text(app.t("setup_title"))
                .font(.title3.weight(.semibold))
                .multilineTextAlignment(.center)
            Text(app.t("setup_subtitle"))
                .font(.subheadline)
                .foregroundStyle(.secondary)
                .multilineTextAlignment(.center)
                .fixedSize(horizontal: false, vertical: true)
            Button {
                app.beginScan()
            } label: {
                Label(app.t("start_scan"), systemImage: "magnifyingglass")
                    .frame(maxWidth: .infinity)
            }
            .buttonStyle(.borderedProminent)
            .controlSize(.large)
        }
        .padding(18)
        .frame(maxWidth: .infinity)
        .background(.ultraThinMaterial, in: RoundedRectangle(cornerRadius: 26, style: .continuous))
        .overlay(
            RoundedRectangle(cornerRadius: 26, style: .continuous)
                .strokeBorder(Color.primary.opacity(0.07), lineWidth: 0.5)
        )
    }

    private var scanningCard: some View {
        VStack(alignment: .leading, spacing: 14) {
            HStack(spacing: 12) {
                ProgressView()
                    .tint(Theme.accent)
                VStack(alignment: .leading, spacing: 2) {
                    Text(app.t("scanning"))
                        .font(.subheadline.weight(.semibold))
                    Text(app.t("need_android"))
                        .font(.caption)
                        .foregroundStyle(.secondary)
                }
                Spacer(minLength: 4)
            }

            if app.discovered.isEmpty {
                VStack(alignment: .leading, spacing: 8) {
                    Text(app.t("no_devices"))
                        .font(.headline)
                    Text(app.t("no_devices_detail"))
                        .font(.subheadline)
                        .foregroundStyle(.secondary)
                        .fixedSize(horizontal: false, vertical: true)
                }
                .padding(.top, 4)
            } else {
                VStack(alignment: .leading, spacing: 10) {
                    Text(app.t("choose_device"))
                        .font(.footnote.weight(.semibold))
                        .foregroundStyle(.secondary)
                    ForEach(app.discovered) { device in
                        Button {
                            app.select(device)
                        } label: {
                            HStack(spacing: 12) {
                                ZStack {
                                    RoundedRectangle(cornerRadius: 12, style: .continuous)
                                        .fill(Theme.accent.opacity(0.12))
                                    Image(systemName: "ipad")
                                        .font(.system(size: 18, weight: .semibold))
                                        .foregroundStyle(Theme.accent)
                                }
                                .frame(width: 42, height: 42)

                                VStack(alignment: .leading, spacing: 2) {
                                    Text(device.name)
                                        .font(.body.weight(.medium))
                                        .foregroundStyle(.primary)
                                    Text(app.t("pair_with_tablet"))
                                        .font(.caption)
                                        .foregroundStyle(.secondary)
                                }
                                Spacer(minLength: 6)
                                Image(systemName: "chevron.right")
                                    .font(.caption.weight(.semibold))
                                    .foregroundStyle(.tertiary)
                            }
                            .padding(10)
                            .background(Color.primary.opacity(0.035), in: RoundedRectangle(cornerRadius: 18, style: .continuous))
                            .contentShape(Rectangle())
                        }
                        .buttonStyle(.plain)
                    }
                }
            }

            HStack(spacing: 12) {
                Button {
                    app.beginScan()
                } label: {
                    Label(app.t("scan_again"), systemImage: "arrow.clockwise")
                }
                .buttonStyle(.bordered)
                Spacer()
            }
        }
        .padding(18)
        .frame(maxWidth: .infinity)
        .background(.ultraThinMaterial, in: RoundedRectangle(cornerRadius: 26, style: .continuous))
        .overlay(
            RoundedRectangle(cornerRadius: 26, style: .continuous)
                .strokeBorder(Color.primary.opacity(0.07), lineWidth: 0.5)
        )
    }

    private var connectingCard: some View {
        VStack(spacing: 14) {
            HStack(spacing: 12) {
                ProgressView()
                    .tint(Theme.accent)
                VStack(alignment: .leading, spacing: 2) {
                    Text(app.pairStage == .authenticating ? app.t("authenticating") : app.t("bluetooth_connecting"))
                        .font(.subheadline.weight(.semibold))
                    if let device = app.selectedDevice {
                        Text(device.name)
                            .font(.caption)
                            .foregroundStyle(.secondary)
                    } else if let name = app.pairedDeviceName {
                        Text(name)
                            .font(.caption)
                            .foregroundStyle(.secondary)
                    }
                }
                Spacer()
            }

            if let error = app.pinError {
                Text(error)
                    .font(.footnote)
                    .foregroundStyle(Theme.red)
                    .frame(maxWidth: .infinity, alignment: .leading)
            }

            Button {
                app.cancelPairing()
            } label: {
                Text(app.t("cancel"))
                    .frame(maxWidth: .infinity)
            }
            .buttonStyle(.bordered)
        }
        .padding(18)
        .frame(maxWidth: .infinity)
        .background(.ultraThinMaterial, in: RoundedRectangle(cornerRadius: 26, style: .continuous))
        .overlay(
            RoundedRectangle(cornerRadius: 26, style: .continuous)
                .strokeBorder(Color.primary.opacity(0.07), lineWidth: 0.5)
        )
    }

    private var setupSteps: some View {
        GlassCard {
            VStack(alignment: .leading, spacing: 14) {
                HStack(spacing: 8) {
                    Image(systemName: "list.number")
                        .foregroundStyle(Theme.accent)
                    Text(app.t("setting_up"))
                        .font(.headline)
                }

                stepRow(number: "1", text: app.t("setup_step_1"), icon: "checkmark.shield")
                stepRow(number: "2", text: app.t("setup_step_2"), icon: "bluetooth")
                stepRow(number: "3", text: app.t("setup_step_3"), icon: "lock")
            }
        }
    }

    private func stepRow(number: String, text: String, icon: String) -> some View {
        HStack(alignment: .top, spacing: 12) {
            Text(number)
                .font(.caption.weight(.bold))
                .foregroundStyle(Theme.accent)
                .frame(width: 24, height: 24)
                .background(Theme.accent.opacity(0.12), in: Circle())
            VStack(alignment: .leading, spacing: 3) {
                Text(text)
                    .font(.subheadline)
                    .foregroundStyle(.primary)
                    .fixedSize(horizontal: false, vertical: true)
            }
            Spacer(minLength: 4)
            Image(systemName: icon)
                .font(.caption.weight(.semibold))
                .foregroundStyle(.secondary)
        }
    }

    private var securityCard: some View {
        GlassCard {
            HStack(alignment: .top, spacing: 12) {
                ZStack {
                    Circle()
                        .fill(Theme.teal.opacity(0.14))
                    Image(systemName: "lock.shield.fill")
                        .font(.system(size: 18, weight: .semibold))
                        .foregroundStyle(Theme.teal)
                }
                .frame(width: 42, height: 42)

                VStack(alignment: .leading, spacing: 4) {
                    Text(app.t("onboarding_security"))
                        .font(.subheadline.weight(.semibold))
                    Text(app.t("onboarding_security_detail"))
                        .font(.caption)
                        .foregroundStyle(.secondary)
                        .fixedSize(horizontal: false, vertical: true)
                }
                Spacer(minLength: 4)
            }
        }
    }

    private var footer: some View {
        VStack(spacing: 6) {
            Text("\(app.t("version")) 1.0.0")
                .font(.caption2)
                .foregroundStyle(.tertiary)
            Button {
                openSettings()
            } label: {
                Text(app.t("open_settings"))
                    .font(.caption.weight(.semibold))
            }
            .buttonStyle(.plain)
            .foregroundStyle(Theme.accent)
        }
        .padding(.top, 4)
    }

    private func openSettings() {
        if let url = URL(string: UIApplication.openSettingsURLString) {
            UIApplication.shared.open(url)
        }
    }
}

struct PINEntrySheet: View {
    @EnvironmentObject private var app: AppModel
    @Environment(\.dismiss) private var dismiss
    @State private var pin = ""
    @FocusState private var focused: Bool

    private var canPair: Bool {
        pin.count == 6 && app.pairStage != .authenticating
    }

    var body: some View {
        NavigationStack {
            VStack(spacing: 22) {
                VStack(spacing: 8) {
                    ZStack {
                        Circle()
                            .fill(Theme.accent.opacity(0.12))
                        Image(systemName: "lock.fill")
                            .font(.system(size: 24, weight: .semibold))
                            .foregroundStyle(Theme.accent)
                    }
                    .frame(width: 64, height: 64)

                    Text(app.t("pair_title"))
                        .font(.title3.weight(.semibold))
                        .multilineTextAlignment(.center)
                    Text(app.t("pair_subtitle"))
                        .font(.subheadline)
                        .foregroundStyle(.secondary)
                        .multilineTextAlignment(.center)
                        .fixedSize(horizontal: false, vertical: true)
                }
                .padding(.top, 10)

                ZStack {
                    TextField("", text: $pin)
                        .keyboardType(.numberPad)
                        .textContentType(.oneTimeCode)
                        .focused($focused)
                        .opacity(0.001)
                        .frame(width: 1, height: 1)
                        .onChange(of: pin) { _, newValue in
                            let digits = String(newValue.filter { $0.isNumber }.prefix(6))
                            if digits != newValue {
                                pin = digits
                            }
                        }

                    HStack(spacing: 10) {
                        ForEach(0..<6, id: \.self) { index in
                            pinBox(at: index)
                        }
                    }
                    .contentShape(Rectangle())
                    .onTapGesture {
                        focused = true
                    }
                }

                if let error = app.pinError {
                    HStack(spacing: 8) {
                        Image(systemName: "exclamationmark.circle.fill")
                            .foregroundStyle(Theme.red)
                        Text(error)
                            .font(.footnote)
                            .foregroundStyle(Theme.red)
                            .multilineTextAlignment(.leading)
                        Spacer(minLength: 0)
                    }
                    .padding(12)
                    .background(Theme.red.opacity(0.08), in: RoundedRectangle(cornerRadius: 14, style: .continuous))
                }

                Spacer(minLength: 0)

                Button {
                    focused = false
                    app.pair(pin: pin)
                } label: {
                    HStack(spacing: 8) {
                        if app.pairStage == .authenticating {
                            ProgressView()
                                .tint(.white)
                        }
                        Text(app.pairStage == .authenticating ? app.t("authenticating") : app.t("pair_button"))
                            .font(.body.weight(.semibold))
                    }
                    .frame(maxWidth: .infinity)
                }
                .buttonStyle(.borderedProminent)
                .controlSize(.large)
                .disabled(!canPair)

                Text(app.t("pin_hint_tablet"))
                    .font(.caption)
                    .foregroundStyle(.secondary)
            }
            .padding(.horizontal, 24)
            .padding(.bottom, 20)
            .background(Color(.systemGroupedBackground))
            .navigationTitle(app.t("pair_title"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button(app.t("cancel")) {
                        dismiss()
                        app.cancelPairing()
                    }
                    .disabled(app.pairStage == .authenticating)
                }
            }
        }
        .interactiveDismissDisabled(app.pairStage == .authenticating)
        .presentationDetents([.large])
        .onAppear {
            focused = true
        }
        .onChange(of: app.pairStage) { _, newValue in
            if newValue == .paired {
                dismiss()
            }
        }
        .onChange(of: app.isPaired) { _, paired in
            if paired {
                dismiss()
            }
        }
        .onChange(of: app.pinError) { _, error in
            if error != nil {
                pin = ""
                focused = true
            }
        }
    }

    private func pinBox(at index: Int) -> some View {
        let digits = Array(pin)
        let hasDigit = index < digits.count
        let value = hasDigit ? String(digits[index]) : ""
        let isActive = focused && index == pin.count

        return ZStack {
            RoundedRectangle(cornerRadius: 14, style: .continuous)
                .fill(hasDigit ? Theme.accent.opacity(0.10) : Color.primary.opacity(0.035))
            RoundedRectangle(cornerRadius: 14, style: .continuous)
                .strokeBorder(isActive ? Theme.accent : Color.primary.opacity(0.08), lineWidth: isActive ? 1.5 : 0.5)
            Text(value)
                .font(.system(.title2, design: .rounded).weight(.semibold))
                .monospacedDigit()
                .foregroundStyle(.primary)
        }
        .frame(width: 44, height: 56)
    }
}

#Preview {
    PairingView()
        .environmentObject(AppModel())
}
