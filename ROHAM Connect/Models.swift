import Foundation

typealias JSON = [String: Any]

enum AppTab: Hashable {
    case recents
    case keypad
    case messages
    case contacts
    case device
}

enum ConnectionPhase: Equatable {
    case disconnected
    case connecting
    case connected
}

enum PairingStage: Equatable {
    case idle
    case scanning
    case connecting
    case needsPIN
    case authenticating
    case paired
}

enum AudioTransport: String, Equatable {
    case gatt
    case l2cap
}

enum AudioMode: String, Equatable {
    case off
    case limited
    case full
}

struct DiscoveredDevice: Identifiable, Equatable {
    let id: UUID
    var name: String
    var rssi: Int
}

struct DeviceStatus: Codable, Equatable {
    var name: String = "Android tablet"
    var battery: Int = 0
    var charging: Bool = false
    var signal: Int = 0
    var carrier: String = ""
    var network: String = ""
    var simState: String = ""
    var audioMode: String = ""
    var audioDetail: String = ""
    var l2capReady: Bool = false
    var smsRole: Bool = false
    var dialerRole: Bool = false
    var contactsPermission: Bool = false
    var updatedAt: Date = Date()

    var hasSIM: Bool { !carrier.isEmpty || !simState.isEmpty }
    var batteryText: String { "\(battery)%" }
}

struct CallRecord: Identifiable, Codable, Hashable {
    let id: String
    var number: String
    var name: String?
    var type: String
    var date: Date
    var duration: Int
    var via: String?

    var displayName: String { (name?.isEmpty == false ? name! : number) }
    var isMissed: Bool { type == "missed" }
    var isOutgoing: Bool { type == "outgoing" }
}

struct SMSMessage: Identifiable, Codable, Hashable {
    let id: String
    var address: String
    var name: String?
    var body: String
    var date: Date
    var isOutgoing: Bool
    var status: String
    var read: Bool

    var displayName: String { (name?.isEmpty == false ? name! : address) }
}

struct Contact: Identifiable, Codable, Hashable {
    let id: String
    var name: String
    var numbers: [String]

    var primaryNumber: String { numbers.first ?? "" }
    var initials: String {
        let parts = name.split(whereSeparator: { $0 == " " || $0 == "\u{200c}" })
        let letters = parts.prefix(2).compactMap { $0.first }.map { String($0) }
        return letters.joined().uppercased()
    }
}

struct Conversation: Identifiable {
    let address: String
    var name: String?
    var messages: [SMSMessage]

    var id: String { address }
    var last: SMSMessage? { messages.last }
    var unread: Int { messages.filter { !$0.isOutgoing && !$0.read }.count }
    var displayName: String { (name?.isEmpty == false ? name! : address) }
}

struct ActiveCall: Equatable {
    let id: UUID
    var number: String
    var name: String?
    var outgoing: Bool
    var phase: String
    var startedAt: Date?

    var displayName: String { (name?.isEmpty == false ? name! : number) }
}

struct Snapshot: Codable {
    var recents: [CallRecord] = []
    var messages: [SMSMessage] = []
    var contacts: [Contact] = []
    var device: DeviceStatus?
    var language: AppLanguage?
    var haptics: Bool = true
    var pairedPeripheralID: String?
    var pairedDeviceName: String?
}

extension SMSMessage {
    static func formattedTime(_ date: Date, language: AppLanguage) -> String {
        let formatter = DateFormatter()
        formatter.locale = Locale(identifier: language.localeIdentifier)
        if Calendar.current.isDateInToday(date) {
            formatter.dateStyle = .none
            formatter.timeStyle = .short
        } else if Calendar.current.isDateInYesterday(date) {
            formatter.dateStyle = .medium
            formatter.timeStyle = .none
            return L10n.t("yesterday", language) + " " + formatter.string(from: date)
        } else {
            formatter.dateStyle = .short
            formatter.timeStyle = .none
        }
        return formatter.string(from: date)
    }
}

extension CallRecord {
    static func formattedDate(_ date: Date, language: AppLanguage) -> String {
        let formatter = DateFormatter()
        formatter.locale = Locale(identifier: language.localeIdentifier)
        formatter.dateStyle = .medium
        formatter.timeStyle = .short
        return formatter.string(from: date)
    }

    var durationText: String {
        guard duration > 0 else { return "" }
        let mins = duration / 60
        let secs = duration % 60
        if mins > 0 {
            return String(format: "%d:%02d", mins, secs)
        }
        return String(format: "%d:%02d", 0, secs)
    }
}

struct AuthPending {
    let privateKey: P256KeyPairPrivate
    let publicKeyData: Data
    let mode: String
    let pin: String?
    let deviceID: String
}

struct P256KeyPairPrivate {
    let raw: Any
}

struct PongPayload {
    let receivedAt: Date
}
