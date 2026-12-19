import SwiftUI

enum Theme {
    static let accent = Color(red: 0.00, green: 0.47, blue: 0.96)
    static let teal = Color(red: 0.00, green: 0.78, blue: 0.72)
    static let green = Color(red: 0.16, green: 0.78, blue: 0.42)
    static let red = Color(red: 0.96, green: 0.26, blue: 0.28)
    static let orange = Color(red: 0.98, green: 0.58, blue: 0.18)
    static let blue = Color(red: 0.18, green: 0.52, blue: 0.98)
}

struct GlassCard<Content: View>: View {
    let content: Content

    init(@ViewBuilder content: () -> Content) {
        self.content = content()
    }

    var body: some View {
        content
            .padding(16)
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(.ultraThinMaterial, in: RoundedRectangle(cornerRadius: 24, style: .continuous))
            .overlay(
                RoundedRectangle(cornerRadius: 24, style: .continuous)
                    .strokeBorder(Color.primary.opacity(0.07), lineWidth: 0.5)
            )
    }
}

struct AvatarView: View {
    let title: String
    let size: CGFloat

    init(title: String, size: CGFloat = 46) {
        self.title = title
        self.size = size
    }

    private var isNumber: Bool {
        let trimmed = title.trimmingCharacters(in: .whitespacesAndNewlines)
        return trimmed.contains(where: { $0.isNumber }) &&
            !trimmed.contains(where: { $0.isLetter })
    }

    private var initials: String {
        let parts = title.split(whereSeparator: { $0 == " " || $0 == "\u{200c}" || $0 == "-" })
        let letters = parts.prefix(2).compactMap { $0.first }.map { String($0) }
        let value = letters.joined().uppercased()
        return value.isEmpty ? "?" : value
    }

    private var color: Color {
        let scalarTotal = title.unicodeScalars.reduce(0) { $0 + Int($1.value) }
        switch scalarTotal % 4 {
        case 0: return Theme.accent
        case 1: return Theme.teal
        case 2: return Theme.orange
        default: return Theme.blue
        }
    }

    var body: some View {
        ZStack {
            Circle()
                .fill(color.opacity(0.16))
            if isNumber {
                Image(systemName: "phone.fill")
                    .font(.system(size: size * 0.34, weight: .semibold))
                    .foregroundStyle(color)
            } else {
                Text(initials)
                    .font(.system(size: size * 0.34, weight: .semibold, design: .rounded))
                    .foregroundStyle(color)
            }
        }
        .frame(width: size, height: size)
        .accessibilityHidden(true)
    }
}

struct SignalBars: View {
    let level: Int
    var tint: Color = .primary

    var body: some View {
        HStack(alignment: .bottom, spacing: 2.5) {
            ForEach(0..<4, id: \.self) { index in
                RoundedRectangle(cornerRadius: 1.5, style: .continuous)
                    .fill(index < max(0, min(4, level)) ? tint : Color.secondary.opacity(0.25))
                    .frame(width: 3.5, height: CGFloat(5 + index * 3))
            }
        }
        .accessibilityLabel("Signal \(max(0, min(4, level))) of 4")
    }
}

struct BatteryBadge: View {
    let level: Int
    let charging: Bool

    private var symbolName: String {
        if charging { return "battery.100.bolt" }
        switch level {
        case 88...100: return "battery.100"
        case 63...87: return "battery.75"
        case 38...62: return "battery.50"
        case 13...37: return "battery.25"
        default: return "battery.0"
        }
    }

    private var tint: Color {
        if charging { return Theme.green }
        if level <= 20 { return Theme.red }
        return .primary
    }

    var body: some View {
        HStack(spacing: 5) {
            Image(systemName: symbolName)
                .font(.system(size: 17, weight: .medium))
                .foregroundStyle(tint)
            Text("\(max(0, min(100, level)))%")
                .font(.system(.subheadline, design: .rounded).weight(.medium))
                .monospacedDigit()
        }
        .accessibilityLabel("Battery \(max(0, min(100, level))) percent\(charging ? ", charging" : "")")
    }
}

struct StatusDot: View {
    let isActive: Bool
    var activeColor: Color = Theme.green

    var body: some View {
        Circle()
            .fill(isActive ? activeColor : Color.secondary.opacity(0.45))
            .frame(width: 9, height: 9)
            .overlay(
                Circle()
                    .strokeBorder(isActive ? activeColor.opacity(0.25) : Color.clear, lineWidth: 4)
            )
            .accessibilityHidden(true)
    }
}

struct PillLabel: View {
    let text: String
    let color: Color
    let icon: String?

    var body: some View {
        HStack(spacing: 6) {
            if let icon = icon {
                Image(systemName: icon)
                    .font(.caption.weight(.semibold))
            }
            Text(text)
                .font(.caption.weight(.semibold))
        }
        .foregroundStyle(color)
        .padding(.horizontal, 10)
        .padding(.vertical, 6)
        .background(color.opacity(0.12), in: Capsule())
    }
}

struct ActionRowButton: View {
    let title: String
    let subtitle: String?
    let icon: String
    let tint: Color
    let action: () -> Void

    init(title: String, subtitle: String? = nil, icon: String, tint: Color = Theme.accent, action: @escaping () -> Void) {
        self.title = title
        self.subtitle = subtitle
        self.icon = icon
        self.tint = tint
        self.action = action
    }

    var body: some View {
        Button(action: action) {
            HStack(spacing: 14) {
                ZStack {
                    RoundedRectangle(cornerRadius: 12, style: .continuous)
                        .fill(tint.opacity(0.14))
                    Image(systemName: icon)
                        .font(.system(size: 17, weight: .semibold))
                        .foregroundStyle(tint)
                }
                .frame(width: 38, height: 38)

                VStack(alignment: .leading, spacing: 2) {
                    Text(title)
                        .font(.body.weight(.medium))
                        .foregroundStyle(.primary)
                    if let subtitle = subtitle, !subtitle.isEmpty {
                        Text(subtitle)
                            .font(.caption)
                            .foregroundStyle(.secondary)
                            .lineLimit(2)
                    }
                }
                Spacer(minLength: 8)
                Image(systemName: "chevron.right")
                    .font(.caption.weight(.semibold))
                    .foregroundStyle(.tertiary)
            }
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
    }
}

struct EmptyStateView: View {
    let icon: String
    let title: String
    let message: String
    let actionTitle: String?
    let action: (() -> Void)?

    init(icon: String, title: String, message: String, actionTitle: String? = nil, action: (() -> Void)? = nil) {
        self.icon = icon
        self.title = title
        self.message = message
        self.actionTitle = actionTitle
        self.action = action
    }

    var body: some View {
        VStack(spacing: 14) {
            ZStack {
                Circle()
                    .fill(Theme.accent.opacity(0.10))
                Image(systemName: icon)
                    .font(.system(size: 28, weight: .medium))
                    .foregroundStyle(Theme.accent)
            }
            .frame(width: 68, height: 68)

            Text(title)
                .font(.headline)
                .multilineTextAlignment(.center)
            Text(message)
                .font(.subheadline)
                .foregroundStyle(.secondary)
                .multilineTextAlignment(.center)
                .fixedSize(horizontal: false, vertical: true)
            if let actionTitle = actionTitle, let action = action {
                Button(actionTitle, action: action)
                    .buttonStyle(.borderedProminent)
                    .padding(.top, 4)
            }
        }
        .padding(.horizontal, 32)
        .padding(.vertical, 28)
        .frame(maxWidth: .infinity)
    }
}

struct InlineErrorBanner: View {
    let message: String
    let dismiss: () -> Void

    var body: some View {
        HStack(alignment: .top, spacing: 10) {
            Image(systemName: "exclamationmark.triangle.fill")
                .foregroundStyle(Theme.orange)
                .font(.subheadline)
            Text(message)
                .font(.footnote)
                .foregroundStyle(.primary)
                .fixedSize(horizontal: false, vertical: true)
            Spacer(minLength: 4)
            Button(action: dismiss) {
                Image(systemName: "xmark")
                    .font(.caption.weight(.bold))
                    .foregroundStyle(.secondary)
            }
            .buttonStyle(.plain)
        }
        .padding(12)
        .background(.ultraThinMaterial, in: RoundedRectangle(cornerRadius: 16, style: .continuous))
        .overlay(
            RoundedRectangle(cornerRadius: 16, style: .continuous)
                .strokeBorder(Theme.orange.opacity(0.25), lineWidth: 0.5)
        )
        .padding(.horizontal, 16)
        .padding(.top, 6)
    }
}
