import SwiftUI

struct ContentView: View {
    @EnvironmentObject private var app: AppModel

    var body: some View {
        Group {
            if app.isPaired {
                MainTabView()
            } else {
                PairingView()
            }
        }
        .environment(\.layoutDirection, app.language.layoutDirection)
        .environment(\.locale, Locale(identifier: app.language.localeIdentifier))
        .tint(Theme.accent)
        .onAppear {
            app.start()
        }
    }
}

struct MainTabView: View {
    @EnvironmentObject private var app: AppModel

    var body: some View {
        TabView(selection: $app.tab) {
            RecentsView()
                .tabItem {
                    Label(app.t("recents"), systemImage: "clock.arrow.circlepath")
                }
                .tag(AppTab.recents)

            KeypadView()
                .tabItem {
                    Label(app.t("keypad"), systemImage: "circle.grid.3x3.fill")
                }
                .tag(AppTab.keypad)

            MessagesView()
                .tabItem {
                    Label(app.t("messages"), systemImage: "message.fill")
                }
                .badge(app.unreadCount)
                .tag(AppTab.messages)

            ContactsView()
                .tabItem {
                    Label(app.t("contacts"), systemImage: "person.crop.circle.fill")
                }
                .tag(AppTab.contacts)

            DeviceView()
                .tabItem {
                    Label(app.t("device"), systemImage: "antenna.radiowaves.left.and.right")
                }
                .tag(AppTab.device)
        }
        .safeAreaInset(edge: .top, spacing: 0) {
            if app.connectionPhase != .connected {
                ConnectionBanner()
            }
        }
        .alert(
            app.t("permission_needed"),
            isPresented: Binding(
                get: { app.lastError != nil && app.connectionPhase == .connected },
                set: { if !$0 { app.clearError() } }
            )
        ) {
            Button(app.t("ok")) {
                app.clearError()
            }
        } message: {
            Text(app.lastError ?? "")
        }
    }
}

struct ConnectionBanner: View {
    @EnvironmentObject private var app: AppModel

    var body: some View {
        HStack(spacing: 12) {
            if app.connectionPhase == .connecting {
                ProgressView()
                    .tint(Theme.accent)
            } else {
                Image(systemName: "bluetooth")
                    .font(.system(size: 17, weight: .semibold))
                    .foregroundStyle(Theme.orange)
            }

            VStack(alignment: .leading, spacing: 2) {
                Text(app.connectionPhase == .connecting ? app.t("reconnecting") : app.t("connection_lost"))
                    .font(.subheadline.weight(.semibold))
                if app.connectionPhase == .disconnected {
                    Text(app.t("connection_lost_detail"))
                        .font(.caption)
                        .foregroundStyle(.secondary)
                        .lineLimit(2)
                }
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
        .padding(.horizontal, 16)
        .padding(.vertical, 10)
        .background(.ultraThinMaterial)
        .overlay(
            Rectangle()
                .fill(Color.primary.opacity(0.06))
                .frame(height: 0.5),
            alignment: .bottom
        )
    }
}

#Preview {
    ContentView()
        .environmentObject(AppModel())
}
