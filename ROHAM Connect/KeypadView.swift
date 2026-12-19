import SwiftUI
import UIKit

private enum PhoneFormatter {
    static func digits(_ value: String) -> String {
        value.filter { $0.isNumber }
    }

    static func display(_ value: String) -> String {
        let cleaned = value.trimmingCharacters(in: .whitespacesAndNewlines)
        guard cleaned.count > 7 else { return cleaned }
        let prefixLength = cleaned.count - 7
        let prefix = cleaned.prefix(prefixLength)
        let rest = cleaned.suffix(7)
        let middle = rest.prefix(3)
        let last = rest.suffix(4)
        return "\(prefix) \(middle) \(last)"
    }
}

struct KeypadView: View {
    @EnvironmentObject private var app: AppModel
    @State private var number = ""

    private let keys: [[KeypadKey]] = [
        [KeypadKey("1", ""), KeypadKey("2", "ABC"), KeypadKey("3", "DEF")],
        [KeypadKey("4", "GHI"), KeypadKey("5", "JKL"), KeypadKey("6", "MNO")],
        [KeypadKey("7", "PQRS"), KeypadKey("8", "TUV"), KeypadKey("9", "WXYZ")],
        [KeypadKey("*", ""), KeypadKey("0", "+"), KeypadKey("#", "")]
    ]

    private var contactName: String? {
        let normalized = PhoneFormatter.digits(number)
        guard !normalized.isEmpty else { return nil }
        return app.contacts.first(where: { contact in
            contact.numbers.contains(where: { PhoneFormatter.digits($0) == normalized })
        })?.name
    }

    private var displayText: String {
        if number.isEmpty {
            return app.t("keypad_hint")
        }
        return PhoneFormatter.display(number)
    }

    var body: some View {
        NavigationStack {
            ZStack {
                Color(.systemGroupedBackground)
                    .ignoresSafeArea()

                VStack(spacing: 0) {
                    Spacer(minLength: 10)

                    VStack(spacing: 6) {
                        if let name = contactName {
                            Text(name)
                                .font(.subheadline.weight(.medium))
                                .foregroundStyle(.secondary)
                                .lineLimit(1)
                        }
                        Text(displayText)
                            .font(.system(size: number.isEmpty ? 22 : 40, weight: number.isEmpty ? .regular : .light, design: .rounded))
                            .foregroundStyle(number.isEmpty ? .secondary : .primary)
                            .lineLimit(1)
                            .minimumScaleFactor(0.45)
                            .monospacedDigit()
                            .environment(\.layoutDirection, .leftToRight)
                            .animation(.snappy(duration: 0.18), value: number)
                    }
                    .padding(.horizontal, 8)
                    .frame(maxWidth: .infinity)
                    .frame(height: 72)

                    HStack {
                        Spacer()
                        Button {
                            pasteNumber()
                        } label: {
                            Label(app.t("paste"), systemImage: "doc.on.clipboard")
                                .font(.caption.weight(.semibold))
                        }
                        .buttonStyle(.plain)
                        .foregroundStyle(number.isEmpty ? .secondary : Theme.accent)
                        .padding(.horizontal, 8)
                        .padding(.vertical, 8)
                    }

                    LazyVGrid(columns: Array(repeating: GridItem(.flexible(), spacing: 18), count: 3), spacing: 12) {
                        ForEach(Array(keys.enumerated()), id: \.offset) { _, row in
                            ForEach(row, id: \.digit) { key in
                                KeypadKeyButton(key: key) {
                                    append(key.digit)
                                }
                            }
                        }
                    }
                    .padding(.horizontal, 34)
                    .padding(.top, 4)

                    Spacer(minLength: 8)

                    Button {
                        call()
                    } label: {
                        Image(systemName: "phone.fill")
                            .font(.system(size: 27, weight: .semibold))
                            .foregroundStyle(.white)
                            .frame(width: 74, height: 74)
                            .background(Theme.green, in: Circle())
                            .shadow(color: Theme.green.opacity(0.24), radius: 8, y: 4)
                    }
                    .buttonStyle(.plain)
                    .disabled(number.isEmpty)
                    .opacity(number.isEmpty ? 0.45 : 1)
                    .accessibilityLabel(app.t("call"))

                    Text(app.t("via_android"))
                        .font(.caption)
                        .foregroundStyle(.secondary)
                        .padding(.top, 10)
                        .padding(.bottom, 8)
                }
                .padding(.horizontal, 16)
            }
            .navigationTitle(app.t("keypad"))
            .navigationBarTitleDisplayMode(.inline)
            .alert(
                app.t("call"),
                isPresented: Binding(
                    get: { app.callInProgressMessage != nil },
                    set: { if !$0 { app.clearError() } }
                )
            ) {
                Button(app.t("ok")) {
                    app.clearError()
                }
            } message: {
                Text(app.callInProgressMessage ?? "")
            }
        }
    }

    private func append(_ digit: String) {
        guard number.count < 32 else { return }
        number.append(digit)
        haptic()
    }

    private func pasteNumber() {
        guard let pasted = UIPasteboard.general.string else {
            app.lastError = app.t("clipboard_empty")
            return
        }
        let filtered = pasted.filter { $0.isNumber || $0 == "+" || $0 == "*" || $0 == "#" }
        guard !filtered.isEmpty else {
            app.lastError = app.t("clipboard_empty")
            return
        }
        number = String(filtered.prefix(32))
        haptic()
    }

    private func call() {
        guard !number.isEmpty else { return }
        haptic()
        app.dial(number: number)
    }

    private func haptic() {
        guard app.hapticsEnabled else { return }
        UIImpactFeedbackGenerator(style: .light).impactOccurred()
    }
}

private struct KeypadKey: Hashable {
    let digit: String
    let letters: String

    init(_ digit: String, _ letters: String) {
        self.digit = digit
        self.letters = letters
    }
}

private struct KeypadKeyButton: View {
    let key: KeypadKey
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            VStack(spacing: 1) {
                Text(key.digit)
                    .font(.system(size: 30, weight: .regular, design: .rounded))
                    .foregroundStyle(.primary)
                    .monospacedDigit()
                if !key.letters.isEmpty {
                    Text(key.letters)
                        .font(.system(size: 9, weight: .semibold))
                        .tracking(1.1)
                        .foregroundStyle(.secondary)
                }
            }
            .frame(maxWidth: .infinity)
            .frame(height: 78)
            .background(.ultraThinMaterial, in: Circle())
            .overlay(
                Circle()
                    .strokeBorder(Color.primary.opacity(0.06), lineWidth: 0.5)
            )
            .contentShape(Circle())
        }
        .buttonStyle(.plain)
        .accessibilityLabel(key.digit)
    }
}

#Preview {
    KeypadView()
        .environmentObject(AppModel())
}
