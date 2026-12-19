import Foundation
import SwiftUI
import UIKit
import AVFoundation
import CryptoKit

final class AppModel: ObservableObject {
    @Published var language: AppLanguage
    @Published var hapticsEnabled: Bool
    @Published var tab: AppTab = .recents
    @Published var pairStage: PairingStage
    @Published var connectionPhase: ConnectionPhase = .disconnected
    @Published var discovered: [DiscoveredDevice] = []
    @Published var selectedDevice: DiscoveredDevice?
    @Published var deviceStatus: DeviceStatus?
    @Published var recents: [CallRecord] = []
    @Published var messages: [SMSMessage] = []
    @Published var contacts: [Contact] = []
    @Published var syncing = false
    @Published var syncText = ""
    @Published var lastError: String?
    @Published var pinError: String?
    @Published var audioMode: AudioMode = .off
    @Published var audioDetail = ""
    @Published var audioTransport: AudioTransport = .gatt
    @Published var activeCall: ActiveCall?
    @Published var openConversation: String?
    @Published var isPaired: Bool
    @Published var pairedDeviceName: String?
    @Published var notificationAuthorized = false
    @Published var microphoneAuthorized = false
    @Published var callInProgressMessage: String?

    private let link = BluetoothLink()
    private let callCoordinator = CallCoordinator()
    private let audioBridge = AudioBridge()
    private let notifications = NotificationCoordinator()
    private var pendingAuth: PendingAuth?
    private var pairingSecret: Data?
    private var pairedPeripheralID: UUID?
    private var psm: UInt16 = 0
    private var hasPSM = false
    private var pendingSync: Set<String> = []
    private var callIDMap: [String: UUID] = [:]
    private var callKitAnswered = false
    private var startingAudio = false
    private var audioTimeout: DispatchWorkItem?
    private var started = false

    var t: (String) -> String {
        { [weak self] key in
            guard let self = self else { return key }
            return L10n.t(key, self.language)
        }
    }

    var connectedName: String {
        if let name = deviceStatus?.name, !name.isEmpty { return name }
        return pairedDeviceName ?? "Android tablet"
    }

    var unreadCount: Int {
        messages.filter { !$0.isOutgoing && !$0.read }.count
    }

    var conversations: [Conversation] {
        let grouped = Dictionary(grouping: messages, by: { $0.address })
        return grouped.map { address, items in
            let sorted = items.sorted { $0.date < $1.date }
            let name = sorted.compactMap { $0.name }.first(where: { !$0.isEmpty })
            return Conversation(address: address, name: name, messages: sorted)
        }
        .sorted { ($0.last?.date ?? .distantPast) > ($1.last?.date ?? .distantPast) }
    }

    init() {
        let snapshot = Persistence.load()
        if let stored = snapshot.language {
            language = stored
        } else if Locale.preferredLanguages.first?.hasPrefix("fa") == true {
            language = .fa
        } else {
            language = .en
        }
        hapticsEnabled = snapshot.haptics
        recents = snapshot.recents
        messages = snapshot.messages
        contacts = snapshot.contacts
        deviceStatus = snapshot.device
        pairedDeviceName = snapshot.pairedDeviceName
        if let id = snapshot.pairedPeripheralID.flatMap(UUID.init(uuidString:)) {
            pairedPeripheralID = id
            pairingSecret = KeychainStore.get(service: KeychainStore.pairingService, account: id.uuidString)
        }
        let paired = pairedPeripheralID != nil && pairingSecret != nil
        isPaired = paired
        pairStage = paired ? .paired : .idle
        configureLink()
    }

    func start() {
        guard !started else { return }
        started = true
        link.start()
        if let paired = pairedPeripheralID {
            link.setKnownPeripheral(paired)
        }
        audioBridge.onEncodedPacket = { [weak self] packet in
            self?.link.sendAudio(packet)
        }
        audioBridge.onStatus = { [weak self] message in
            guard let self = self else { return }
            let lower = message.lowercased()
            if lower.contains("failed") || lower.contains("not available") || lower.contains("could not") {
                self.lastError = L10n.t("audio_start_failed", self.language)
                self.audioMode = .limited
                self.audioDetail = L10n.t("limited_audio", self.language)
            }
        }
    }

    private func configureLink() {
        link.onScanResults = { [weak self] devices in
            DispatchQueue.main.async {
                self?.discovered = devices
            }
        }
        link.onConnected = { [weak self] name in
            DispatchQueue.main.async {
                guard let self = self else { return }
                self.connectionPhase = .connected
                self.pairStage = self.isPaired ? .authenticating : .connecting
                if self.deviceStatus == nil {
                    self.deviceStatus = DeviceStatus(name: name)
                } else {
                    self.deviceStatus?.name = name
                }
                self.lastError = nil
            }
        }
        link.onReady = { [weak self] in
            DispatchQueue.main.async {
                self?.handleLinkReady()
            }
        }
        link.onDisconnected = { [weak self] in
            DispatchQueue.main.async {
                self?.handleLinkDisconnected()
            }
        }
        link.onPlain = { [weak self] json in
            DispatchQueue.main.async {
                self?.handlePlain(json)
            }
        }
        link.onEncrypted = { [weak self] json, channel in
            DispatchQueue.main.async {
                self?.handleEncrypted(json, channel: channel)
            }
        }
        link.onAudioPacket = { [weak self] packet in
            DispatchQueue.main.async {
                self?.audioBridge.receive(packet: packet)
            }
        }
        link.onPSM = { [weak self] value in
            DispatchQueue.main.async {
                guard let self = self else { return }
                self.psm = value
                self.hasPSM = value > 0
                if self.isPaired && self.connectionPhase == .connected && self.hasPSM {
                    self.link.openL2CAP(psm: value)
                }
            }
        }
        link.onL2CAPChange = { [weak self] ready in
            DispatchQueue.main.async {
                guard let self = self else { return }
                if ready {
                    self.audioTransport = .l2cap
                } else {
                    self.audioTransport = .gatt
                    if self.activeCall?.phase == "active" {
                        self.sendControl(["type": "set_audio_transport", "transport": "gatt"])
                    }
                }
            }
        }
        link.onError = { [weak self] message in
            DispatchQueue.main.async {
                guard let self = self else { return }
                self.lastError = self.localizedLinkError(message)
            }
        }

        callCoordinator.onStartCall = { _ in }
        callCoordinator.onAnswer = { [weak self] id in
            DispatchQueue.main.async { self?.handleCallKitAnswer(id) }
        }
        callCoordinator.onEnd = { [weak self] id in
            DispatchQueue.main.async { self?.handleCallKitEnd(id) }
        }
        callCoordinator.onHold = { [weak self] id, hold in
            DispatchQueue.main.async { self?.handleCallKitHold(id, hold: hold) }
        }
        callCoordinator.onMute = { [weak self] id, muted in
            DispatchQueue.main.async { self?.handleCallKitMute(id, muted: muted) }
        }
        callCoordinator.onDTMF = { [weak self] id, digits in
            DispatchQueue.main.async { self?.handleCallKitDTMF(id, digits: digits) }
        }
        callCoordinator.onAudioActivated = { [weak self] in
            DispatchQueue.main.async {
                guard let self = self else { return }
                if self.activeCall?.phase == "active" {
                    self.startAudioIfNeeded()
                }
            }
        }
        callCoordinator.onAudioDeactivated = { [weak self] in
            DispatchQueue.main.async {
                guard let self = self else { return }
                self.stopAudio()
            }
        }
        callCoordinator.onError = { [weak self] _ in
            DispatchQueue.main.async {
                guard let self = self else { return }
                self.lastError = L10n.t("call_failed", self.language)
            }
        }

        notifications.onTap = { [weak self] address in
            guard let self = self else { return }
            self.openConversation = address
            self.tab = .messages
            if let index = self.messages.firstIndex(where: { $0.address == address && !$0.isOutgoing }) {
                self.messages[index].read = true
                self.saveSnapshot()
            }
        }
        notifications.onAuthorization = { [weak self] granted in
            self?.notificationAuthorized = granted
        }
    }

    private func saveSnapshot() {
        let snapshot = Snapshot(
            recents: recents,
            messages: messages,
            contacts: contacts,
            device: deviceStatus,
            language: language,
            haptics: hapticsEnabled,
            pairedPeripheralID: pairedPeripheralID?.uuidString,
            pairedDeviceName: pairedDeviceName
        )
        Persistence.save(snapshot)
    }

    private func setScanning() {
        discovered.removeAll()
        pairStage = .scanning
        pairStage = .scanning
        selectedDevice = nil
        lastError = nil
        link.scan()
    }

    func beginScan() {
        guard !isPaired else { return }
        setScanning()
    }

    func select(_ device: DiscoveredDevice) {
        guard !isPaired else { return }
        selectedDevice = device
        pairStage = .connecting
        lastError = nil
        link.connect(identifier: device.id)
    }

    func pair(pin: String) {
        let cleaned = pin.filter { $0.isNumber }
        guard cleaned.count == 6 else {
            pinError = L10n.t("pin_wrong", language)
            return
        }
        guard link.isConnected else {
            pinError = L10n.t("bluetooth_connecting", language)
            return
        }
        pinError = nil
        startAuth(mode: "pin", pin: cleaned)
    }

    func cancelPairing() {
        if !isPaired {
            link.disconnect()
            pairStage = .idle
            selectedDevice = nil
            link.clearSession()
            pendingAuth = nil
            pinError = nil
            discovered.removeAll()
        }
    }

    func forgetDevice() {
        if let call = activeCall {
            sendControl(["type": "end", "callId": call.id.uuidString])
            callCoordinator.requestEnd(callID: call.id, notify: false)
            activeCall = nil
        }
        stopAudio()
        if let id = pairedPeripheralID {
            KeychainStore.delete(service: KeychainStore.pairingService, account: id.uuidString)
        }
        pairingSecret = nil
        pairedPeripheralID = nil
        pairedDeviceName = nil
        isPaired = false
        deviceStatus = nil
        recents = []
        messages = []
        contacts = []
        pendingAuth = nil
        pinError = nil
        pairStage = .idle
        connectionPhase = .disconnected
        psm = 0
        hasPSM = false
        link.clearSession()
        link.disconnect()
        Persistence.wipe()
        saveSnapshot()
        lastError = nil
    }

    private func handleLinkReady() {
        if let paired = pairedPeripheralID, pairingSecret != nil {
            startAuth(mode: "secret", pin: nil)
        } else {
            pairStage = .needsPIN
            pinError = nil
        }
    }

    private func handleLinkDisconnected() {
        connectionPhase = .disconnected
        pairStage = isPaired ? .paired : .idle
        stopAudio()
        activeCall = nil
        callKitAnswered = false
        callInProgressMessage = nil
        if isPaired {
            lastError = nil
        }
    }

    private func startAuth(mode: String, pin: String?) {
        link.clearSession()
        let keyPair = CryptoSession.makeKeyPair()
        pendingAuth = PendingAuth(
            privateKey: keyPair.privateKey,
            publicKeyData: keyPair.publicKeyData,
            mode: mode,
            pin: pin,
            deviceID: AppIdentity.deviceID
        )
        pairStage = .authenticating
        pinError = nil
        let json: JSON = [
            "type": "auth_init",
            "v": 1,
            "mode": mode,
            "deviceId": AppIdentity.deviceID,
            "name": AppIdentity.deviceName,
            "publicKey": keyPair.publicKeyData.base64EncodedString()
        ]
        link.sendPlain(json)
    }

    private func handlePlain(_ json: JSON) {
        let type = json["type"] as? String ?? ""
        switch type {
        case "hello":
            if let name = json["name"] as? String, !name.isEmpty {
                if deviceStatus == nil {
                    deviceStatus = DeviceStatus(name: name)
                } else {
                    deviceStatus?.name = name
                }
                pairedDeviceName = pairedDeviceName ?? name
            }
            if let l2cap = json["l2cap"] as? Bool, let value = json["psm"] as? Int, l2cap, value > 0 {
                hasPSM = true
                psm = UInt16(value)
            }
            if let required = json["pinRequired"] as? Bool, required, !isPaired {
                pairStage = .needsPIN
            }
        case "auth_response":
            guard let pending = pendingAuth else { return }
            guard let peerString = json["publicKey"] as? String,
                  let peerData = Data(base64Encoded: peerString) else {
                lastError = "Authentication data was invalid"
                return
            }
            do {
                let shared = try CryptoSession.sharedSecret(privateKey: pending.privateKey, peerPublicKeyData: peerData)
                let material = CryptoSession.keyMaterial(
                    pin: pending.pin,
                    secret: pending.mode == "secret" ? pairingSecret : nil
                )
                let keys = CryptoSession.deriveKeys(sharedSecret: shared, material: material)
                let session = CryptoSession(controlKey: keys.control, dataKey: keys.data, audioKey: keys.audio)
                link.installSession(session)
                link.sendEncrypted([
                    "type": "auth_proof",
                    "deviceId": pending.deviceID,
                    "name": AppIdentity.deviceName
                ], channel: .control)
            } catch {
                lastError = "Authentication failed"
                pairStage = .needsPIN
            }
        case "auth_fail":
            let reason = json["reason"] as? String ?? ""
            link.clearSession()
            pendingAuth = nil
            if reason == "pair_required" {
                if let id = pairedPeripheralID {
                    KeychainStore.delete(service: KeychainStore.pairingService, account: id.uuidString)
                }
                pairingSecret = nil
                pairedPeripheralID = nil
                pairedDeviceName = nil
                isPaired = false
                link.setKnownPeripheral(nil)
                stopAudio()
                pinError = L10n.t("pin_required", language)
                pairStage = .needsPIN
            } else if reason == "pin" {
                if isPaired {
                    if let id = pairedPeripheralID {
                        KeychainStore.delete(service: KeychainStore.pairingService, account: id.uuidString)
                    }
                    pairingSecret = nil
                    pairedPeripheralID = nil
                    pairedDeviceName = nil
                    isPaired = false
                    link.setKnownPeripheral(nil)
                    stopAudio()
                }
                pinError = L10n.t("pin_wrong", language)
                pairStage = .needsPIN
            } else {
                lastError = json["message"] as? String ?? L10n.t("pairing_failed", language)
                pairStage = isPaired ? .paired : .idle
            }
            saveSnapshot()
        default:
            break
        }
    }

    private func handleEncrypted(_ json: JSON, channel: CryptoSession.Channel) {
        let type = json["type"] as? String ?? ""
        switch type {
        case "auth_ok":
            handleAuthOK(json)
        case "device_status":
            updateDeviceStatus(json)
        case "incoming_call":
            handleIncomingCall(json)
        case "call_state":
            handleCallState(json)
        case "sms_received":
            handleSMSReceived(json)
        case "sms_status":
            handleSMSStatus(json)
        case "audio_transport":
            if let transport = json["transport"] as? String {
                audioTransport = transport == "l2cap" ? .l2cap : .gatt
            }
            startAudioIfNeeded()
        case "contacts":
            handleContacts(json)
        case "call_log":
            handleCallLog(json)
        case "sms_history":
            handleSMSHistory(json)
        case "error":
            lastError = json["message"] as? String ?? L10n.t("sync_failed", language)
        case "pong":
            break
        default:
            break
        }
    }

    private func handleAuthOK(_ json: JSON) {
        if let id = link.currentPeripheralID, let secretString = json["pairSecret"] as? String,
           let secret = Data(base64Encoded: secretString) {
            pairingSecret = secret
            pairedPeripheralID = id
            KeychainStore.set(secret, service: KeychainStore.pairingService, account: id.uuidString)
            link.setKnownPeripheral(id)
        }
        if let name = json["name"] as? String, !name.isEmpty {
            pairedDeviceName = name
            if deviceStatus == nil {
                deviceStatus = DeviceStatus(name: name)
            } else {
                deviceStatus?.name = name
            }
        }
        updateDeviceStatus(json)
        isPaired = pairedPeripheralID != nil && pairingSecret != nil
        if isPaired {
            pairStage = .paired
            pinError = nil
            pendingAuth = nil
            lastError = nil
            notifications.requestAuthorization()
            requestMicrophonePermission()
            requestSync(what: "all")
            if hasPSM && psm > 0 && link.isConnected {
                link.openL2CAP(psm: psm)
            }
            saveSnapshot()
        }
    }

    private func updateDeviceStatus(_ json: JSON) {
        var status = deviceStatus ?? DeviceStatus()
        if let name = json["name"] as? String, !name.isEmpty { status.name = name }
        if let battery = json["battery"] as? Int { status.battery = battery }
        if let charging = json["charging"] as? Bool { status.charging = charging }
        if let signal = json["signal"] as? Int { status.signal = signal }
        if let carrier = json["carrier"] as? String { status.carrier = carrier }
        if let network = json["network"] as? String { status.network = network }
        if let simState = json["simState"] as? String { status.simState = simState }
        if let audioMode = json["audioMode"] as? String { status.audioMode = audioMode }
        if let audioDetail = json["audioDetail"] as? String { status.audioDetail = audioDetail }
        if let l2capReady = json["l2capReady"] as? Bool { status.l2capReady = l2capReady }
        if let smsRole = json["smsRole"] as? Bool { status.smsRole = smsRole }
        if let dialerRole = json["dialerRole"] as? Bool { status.dialerRole = dialerRole }
        if let contactsPermission = json["contactsPermission"] as? Bool { status.contactsPermission = contactsPermission }
        status.updatedAt = Date()
        deviceStatus = status
        if status.audioMode == "full" {
            audioMode = audioBridge.isRunning ? .full : audioMode
        }
        if let audioDetail = json["audioDetail"] as? String, !audioDetail.isEmpty {
            self.audioDetail = audioDetail
        }
    }

    private func requestSync(what: String) {
        guard isPaired, link.isConnected else { return }
        if what == "all" {
            pendingSync = ["contacts", "call_log", "sms"]
        } else {
            pendingSync.insert(what)
        }
        syncing = true
        syncText = L10n.t("sync_in_progress", language)
        sendControl(["type": "sync_request", "what": what])
        DispatchQueue.main.asyncAfter(deadline: .now() + 45) { [weak self] in
            guard let self = self, self.syncing, !self.pendingSync.isEmpty else { return }
            self.pendingSync.removeAll()
            self.syncing = false
            self.syncText = ""
            self.lastError = L10n.t("sync_failed", self.language)
        }
    }

    func sync(what: String) {
        requestSync(what: what)
    }

    private func finishSync(_ kind: String) {
        pendingSync.remove(kind)
        if pendingSync.isEmpty {
            syncing = false
            syncText = ""
        }
    }

    private func handleContacts(_ json: JSON) {
        let raw = json["contacts"] as? [JSON] ?? []
        contacts = raw.compactMap { item in
            guard let id = item["id"] as? String,
                  let name = item["name"] as? String else { return nil }
            let numbers = item["numbers"] as? [String] ?? []
            return Contact(id: id, name: name, numbers: numbers.filter { !$0.isEmpty })
        }
        .sorted { $0.name.localizedCaseInsensitiveCompare($1.name) == .orderedAscending }
        if let required = json["permissionRequired"] as? Bool {
            deviceStatus?.contactsPermission = !required
        }
        finishSync("contacts")
        saveSnapshot()
    }

    private func handleCallLog(_ json: JSON) {
        let raw = json["calls"] as? [JSON] ?? []
        recents = raw.compactMap { item in
            guard let id = item["id"] as? String,
                  let number = item["number"] as? String else { return nil }
            let ts = item["ts"] as? Double ?? 0
            return CallRecord(
                id: id,
                number: number,
                name: item["name"] as? String,
                type: item["type"] as? String ?? "outgoing",
                date: Date(timeIntervalSince1970: ts / 1000.0),
                duration: item["duration"] as? Int ?? 0,
                via: "SIM"
            )
        }
        .sorted { $0.date > $1.date }
        finishSync("call_log")
        saveSnapshot()
    }

    private func handleSMSHistory(_ json: JSON) {
        let raw = json["messages"] as? [JSON] ?? []
        let history = raw.compactMap { item -> SMSMessage? in
            guard let id = item["id"] as? String,
                  let number = item["number"] as? String,
                  let body = item["body"] as? String else { return nil }
            let ts = item["ts"] as? Double ?? 0
            return SMSMessage(
                id: id,
                address: number,
                name: item["name"] as? String,
                body: body,
                date: Date(timeIntervalSince1970: ts / 1000.0),
                isOutgoing: item["outgoing"] as? Bool ?? false,
                status: "sent",
                read: item["read"] as? Bool ?? true
            )
        }
        var merged = Dictionary(uniqueKeysWithValues: history.map { ($0.id, $0) })
        for existing in messages where existing.status == "sending" || existing.status == "failed" {
            if merged[existing.id] == nil {
                merged[existing.id] = existing
            }
        }
        messages = merged.values.sorted { $0.date < $1.date }
        finishSync("sms")
        saveSnapshot()
    }

    private func handleIncomingCall(_ json: JSON) {
        let callString = json["callId"] as? String ?? UUID().uuidString
        let id = uuidForCallID(callString)
        let number = json["number"] as? String ?? ""
        let name = json["name"] as? String
        guard activeCall == nil else {
            notifications.postMissedCall(
                identifier: "roham.incoming.\(id.uuidString)",
                title: L10n.t("incoming_call_title", language),
                body: String(format: L10n.t("incoming_call_from", language), name?.isEmpty == false ? name! : number),
                number: number
            )
            return
        }
        activeCall = ActiveCall(id: id, number: number, name: name, outgoing: false, phase: "incoming", startedAt: nil)
        callKitAnswered = false
        callCoordinator.reportIncoming(callID: id, number: number, name: name)
        haptic()
    }

    private func handleCallState(_ json: JSON) {
        let callString = json["callId"] as? String ?? ""
        let state = json["state"] as? String ?? ""
        let number = json["number"] as? String ?? ""
        let name = json["name"] as? String
        if activeCall == nil, state == "incoming" {
            handleIncomingCall(json)
            return
        }
        guard var call = activeCall else { return }
        let incomingID = uuidForCallID(callString)
        if call.id != incomingID {
            if call.outgoing && !number.isEmpty && call.number == number {
                callIDMap[callString] = call.id
            } else {
                return
            }
        }
        call.number = number.isEmpty ? call.number : number
        call.name = name ?? call.name
        switch state {
        case "dialing":
            call.phase = "dialing"
            call.outgoing = true
            activeCall = call
        case "active":
            call.phase = "active"
            if call.startedAt == nil { call.startedAt = Date() }
            activeCall = call
            if call.outgoing {
                callCoordinator.reportConnectedOutgoing(callID: call.id)
            } else if !callKitAnswered {
                callKitAnswered = true
                callCoordinator.requestAnswer(callID: call.id, notify: false)
            }
            startAudioIfNeeded()
        case "held":
            call.phase = "held"
            activeCall = call
        case "ended", "missed":
            let wasIncoming = !call.outgoing && call.phase == "incoming"
            let wasActive = call.phase == "active"
            let wasHeld = call.phase == "held"
            stopAudio()
            callCoordinator.requestEnd(callID: call.id, notify: false)
            activeCall = nil
            callKitAnswered = false
            callIDMap.removeValue(forKey: callString)
            if state == "missed" && wasIncoming {
                notifications.postMissedCall(
                    identifier: "roham.missed.\(call.id.uuidString)",
                    title: L10n.t("missed_call_title", language),
                    body: String(format: L10n.t("missed_call_body", language), call.name?.isEmpty == false ? call.name! : call.number),
                    number: call.number
                )
            }
            if wasActive || wasHeld {
                DispatchQueue.main.asyncAfter(deadline: .now() + 1.2) { [weak self] in
                    self?.requestSync(what: "call_log")
                }
            }
        default:
            break
        }
    }

    private func handleSMSReceived(_ json: JSON) {
        guard let id = json["id"] as? String,
              let number = json["number"] as? String,
              let body = json["body"] as? String else { return }
        if messages.contains(where: { $0.id == id }) { return }
        let ts = json["ts"] as? Double ?? (Date().timeIntervalSince1970 * 1000)
        let name = json["name"] as? String
        let message = SMSMessage(
            id: id,
            address: number,
            name: name,
            body: body,
            date: Date(timeIntervalSince1970: ts / 1000.0),
            isOutgoing: false,
            status: "delivered",
            read: false
        )
        messages.append(message)
        messages.sort { $0.date < $1.date }
        let sender = name?.isEmpty == false ? name! : number
        notifications.postSMS(
            identifier: "roham.sms.\(id)",
            title: L10n.t("new_message_title", language),
            body: String(format: L10n.t("new_message_body", language), sender, body),
            address: number
        )
        haptic()
        saveSnapshot()
    }

    private func handleSMSStatus(_ json: JSON) {
        guard let requestID = json["requestId"] as? String,
              let status = json["status"] as? String else { return }
        if let index = messages.firstIndex(where: { $0.id == requestID }) {
            messages[index].status = status
            messages[index].date = Date()
            if status == "failed" {
                lastError = L10n.t("failed", language)
            }
            saveSnapshot()
        }
    }

    func sendSMS(to address: String, body: String) {
        let number = address.trimmingCharacters(in: .whitespacesAndNewlines)
        let text = body.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !number.isEmpty, !text.isEmpty else { return }
        guard isPaired, link.isConnected else {
            lastError = L10n.t("cannot_call", language)
            return
        }
        let id = UUID().uuidString
        let name = contacts.first(where: { $0.numbers.contains(number) })?.name
        let message = SMSMessage(
            id: id,
            address: number,
            name: name,
            body: text,
            date: Date(),
            isOutgoing: true,
            status: "sending",
            read: true
        )
        messages.append(message)
        messages.sort { $0.date < $1.date }
        sendControl([
            "type": "send_sms",
            "requestId": id,
            "number": number,
            "body": text
        ])
        haptic()
        saveSnapshot()
    }

    func dial(number: String) {
        let cleaned = number.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !cleaned.isEmpty else { return }
        guard isPaired, link.isConnected else {
            lastError = L10n.t("cannot_call", language)
            return
        }
        guard activeCall == nil else {
            callInProgressMessage = L10n.t("call_already_active", language)
            return
        }
        let id = UUID()
        callIDMap[id.uuidString] = id
        let name = contacts.first(where: { $0.numbers.contains(cleaned) })?.name
        activeCall = ActiveCall(id: id, number: cleaned, name: name, outgoing: true, phase: "dialing", startedAt: nil)
        callKitAnswered = true
        callCoordinator.startOutgoing(callID: id, number: cleaned, name: name)
        sendControl([
            "type": "dial",
            "callId": id.uuidString,
            "number": cleaned
        ])
        haptic()
    }

    private func handleCallKitAnswer(_ id: UUID) {
        guard var call = activeCall, call.id == id else { return }
        callKitAnswered = true
        call.phase = "active"
        if call.startedAt == nil { call.startedAt = Date() }
        activeCall = call
        sendControl(["type": "answer", "callId": id.uuidString])
        startAudioIfNeeded()
    }

    private func handleCallKitEnd(_ id: UUID) {
        guard let call = activeCall, call.id == id else { return }
        if call.phase == "incoming" {
            sendControl(["type": "reject", "callId": id.uuidString])
        } else {
            sendControl(["type": "end", "callId": id.uuidString])
        }
        stopAudio()
        activeCall = nil
        callKitAnswered = false
    }

    private func handleCallKitHold(_ id: UUID, hold: Bool) {
        guard var call = activeCall, call.id == id else { return }
        call.phase = hold ? "held" : "active"
        activeCall = call
        sendControl(["type": "hold", "callId": id.uuidString, "hold": hold])
    }

    private func handleCallKitMute(_ id: UUID, muted: Bool) {
        audioBridge.setMuted(muted)
        sendControl(["type": "mute", "muted": muted])
    }

    private func handleCallKitDTMF(_ id: UUID, digits: String) {
        sendControl(["type": "dtmf", "callId": id.uuidString, "digits": digits])
    }

    private func startAudioIfNeeded() {
        guard let call = activeCall, call.phase == "active", link.isConnected else { return }
        if audioBridge.isRunning || startingAudio { return }
        startingAudio = true
        audioTimeout?.cancel()
        let desired: AudioTransport = link.isL2CAPReady ? .l2cap : .gatt
        audioTransport = desired
        sendControl(["type": "set_audio_transport", "transport": desired.rawValue])
        let work = DispatchWorkItem { [weak self] in
            guard let self = self else { return }
            guard self.activeCall?.phase == "active", !self.audioBridge.isRunning else {
                self.startingAudio = false
                return
            }
            self.audioTransport = .gatt
            self.startAudioBridge(highQuality: false)
        }
        audioTimeout = work
        DispatchQueue.main.asyncAfter(deadline: .now() + 0.45, execute: work)
    }

    private func startAudioBridge(highQuality: Bool) {
        startingAudio = false
        audioTimeout?.cancel()
        let useHighQuality = highQuality && link.isL2CAPReady
        audioBridge.start(highQuality: useHighQuality)
        audioMode = useHighQuality ? .full : .limited
        audioDetail = useHighQuality ? L10n.t("high_quality", language) : L10n.t("standard_quality", language)
    }

    private func stopAudio() {
        startingAudio = false
        audioTimeout?.cancel()
        audioTimeout = nil
        audioBridge.stop()
        audioMode = .off
        audioDetail = ""
    }

    private func localizedLinkError(_ message: String) -> String {
        let lower = message.lowercased()
        if lower.contains("bluetooth is off") {
            return L10n.t("bluetooth_off", language)
        }
        if lower.contains("permission") {
            return L10n.t("bluetooth_denied", language)
        }
        if lower.contains("not available") || lower.contains("not supported") {
            return L10n.t("not_available", language)
        }
        if lower.contains("connect") {
            return L10n.t("connection_lost", language)
        }
        return message
    }

    private func sendControl(_ json: JSON) {
        guard isPaired || json["type"] as? String == "auth_proof" else { return }
        link.sendEncrypted(json, channel: .control)
    }

    private func uuidForCallID(_ string: String) -> UUID {
        if let existing = callIDMap[string] { return existing }
        if let uuid = UUID(uuidString: string) {
            callIDMap[string] = uuid
            return uuid
        }
        let generated = UUID()
        callIDMap[string] = generated
        return generated
    }

    private func requestMicrophonePermission() {
        let session = AVAudioSession.sharedInstance()
        switch session.recordPermission {
        case .granted:
            microphoneAuthorized = true
        case .denied:
            microphoneAuthorized = false
            lastError = L10n.t("microphone_denied", language)
        case .undetermined:
            session.requestRecordPermission { [weak self] granted in
                DispatchQueue.main.async {
                    self?.microphoneAuthorized = granted
                    if !granted {
                        self?.lastError = L10n.t("microphone_denied", self?.language ?? .en)
                    }
                }
            }
        @unknown default:
            break
        }
    }

    func setLanguage(_ language: AppLanguage) {
        self.language = language
        saveSnapshot()
    }

    func reconnect() {
        guard isPaired else { return }
        lastError = nil
        connectionPhase = .connecting
        link.reconnect()
    }

    func setHaptics(_ enabled: Bool) {
        hapticsEnabled = enabled
        saveSnapshot()
    }

    func clearError() {
        lastError = nil
        callInProgressMessage = nil
    }

    func markConversationRead(_ address: String) {
        var changed = false
        for index in messages.indices where messages[index].address == address && !messages[index].isOutgoing && !messages[index].read {
            messages[index].read = true
            changed = true
        }
        if changed {
            notifications.clearSMSNotifications(address: address)
            saveSnapshot()
        }
    }

    private func haptic() {
        guard hapticsEnabled else { return }
        let generator = UIImpactFeedbackGenerator(style: .light)
        generator.impactOccurred()
    }
}
