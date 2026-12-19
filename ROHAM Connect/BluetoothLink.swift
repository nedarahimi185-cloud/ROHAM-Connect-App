import Foundation
import CoreBluetooth
import CryptoKit

enum RohamUUID {
    static let service = CBUUID(string: "8E6F2B7A-3D85-4D7B-9B8A-2F0D5E6A7C01")
    static let controlNotify = CBUUID(string: "8E6F2B7A-3D85-4D7B-9B8A-2F0D5E6A7C02")
    static let controlWrite = CBUUID(string: "8E6F2B7A-3D85-4D7B-9B8A-2F0D5E6A7C03")
    static let dataNotify = CBUUID(string: "8E6F2B7A-3D85-4D7B-9B8A-2F0D5E6A7C04")
    static let dataWrite = CBUUID(string: "8E6F2B7A-3D85-4D7B-9B8A-2F0D5E6A7C05")
    static let audioNotify = CBUUID(string: "8E6F2B7A-3D85-4D7B-9B8A-2F0D5E6A7C06")
    static let audioWrite = CBUUID(string: "8E6F2B7A-3D85-4D7B-9B8A-2F0D5E6A7C07")
    static let psm = CBUUID(string: "8E6F2B7A-3D85-4D7B-9B8A-2F0D5E6A7C08")
    static let all: [CBUUID] = [
        service, controlNotify, controlWrite, dataNotify, dataWrite, audioNotify, audioWrite, psm
    ]
}

final class BluetoothLink: NSObject {
    var onScanResults: (([DiscoveredDevice]) -> Void)?
    var onConnected: ((String) -> Void)?
    var onReady: (() -> Void)?
    var onDisconnected: (() -> Void)?
    var onPlain: ((JSON) -> Void)?
    var onEncrypted: ((JSON, CryptoSession.Channel) -> Void)?
    var onAudioPacket: ((Data) -> Void)?
    var onPSM: ((UInt16) -> Void)?
    var onL2CAPChange: ((Bool) -> Void)?
    var onError: ((String) -> Void)?

    private var central: CBCentralManager?
    private var peripheral: CBPeripheral?
    private var peripherals: [UUID: CBPeripheral] = [:]
    private var discovered: [DiscoveredDevice] = []
    private var characteristics: [CBUUID: CBCharacteristic] = [:]
    private var knownPeripheralID: UUID?
    private var selectedPeripheralID: UUID?
    private var scanWanted = false
    private var started = false
    private var manualDisconnect = false
    private var notifyPending: Set<CBUUID> = []
    private var readySignaled = false

    private let controlReassembler = Reassembler()
    private let dataReassembler = Reassembler()
    private let audioReassembler = Reassembler()
    private let controlFragmenter = Fragmenter()
    private let dataFragmenter = Fragmenter()
    private let audioFragmenter = Fragmenter()

    private struct WriteItem {
        let data: Data
        let characteristic: CBCharacteristic
        let type: CBCharacteristicWriteType
    }
    private var writeQueue: [WriteItem] = []
    private var writing = false

    private var session: CryptoSession?
    private var psmValue: UInt16 = 0
    private var l2capChannel: CBL2CAPChannel?
    private var l2capInput: InputStream?
    private var l2capOutput: OutputStream?
    private var l2capReady = false
    private var l2capClosing = false
    private let l2capReadQueue = DispatchQueue(label: "com.roham.connect.l2cap.read")
    private let l2capWriteQueue = DispatchQueue(label: "com.roham.connect.l2cap.write")

    var isConnected: Bool { peripheral?.state == .connected }
    var isL2CAPReady: Bool { l2capReady }
    var currentDeviceName: String { peripheral?.name ?? "Android tablet" }
    var currentPeripheralID: UUID? { peripheral?.identifier }

    func start() {
        guard !started else { return }
        started = true
        central = CBCentralManager(
            delegate: self,
            queue: .main,
            options: [CBCentralManagerOptionRestoreIdentifierKey: "com.roham.connect.central"]
        )
    }

    func setKnownPeripheral(_ identifier: UUID?) {
        knownPeripheralID = identifier
        if let identifier = identifier, let central = central, central.state == .poweredOn, !scanWanted {
            connect(identifier: identifier, isKnown: true)
        }
    }

    func scan() {
        scanWanted = true
        guard let central = central, central.state == .poweredOn else { return }
        discovered.removeAll()
        peripherals.removeAll()
        onScanResults?([])
        central.scanForPeripherals(
            withServices: [RohamUUID.service],
            options: [CBCentralManagerScanOptionAllowDuplicatesKey: true]
        )
    }

    func stopScan() {
        scanWanted = false
        central?.stopScan()
    }

    func connect(identifier: UUID) {
        connect(identifier: identifier, isKnown: false)
    }

    private func connect(identifier: UUID, isKnown: Bool) {
        guard let central = central, central.state == .poweredOn else {
            knownPeripheralID = isKnown ? identifier : knownPeripheralID
            return
        }
        scanWanted = false
        central.stopScan()
        selectedPeripheralID = identifier
        manualDisconnect = false
        let peripheral: CBPeripheral?
        if let found = peripherals[identifier] {
            peripheral = found
        } else {
            peripheral = central.retrievePeripherals(withIdentifiers: [identifier]).first
        }
        guard let peripheral = peripheral else {
            if isKnown { knownPeripheralID = identifier }
            return
        }
        self.peripheral = peripheral
        peripheral.delegate = self
        central.connect(peripheral, options: nil)
    }

    func disconnect() {
        manualDisconnect = true
        if let peripheral = peripheral, let central = central {
            central.cancelPeripheralConnection(peripheral)
        }
        closeL2CAP()
    }

    func reconnect() {
        manualDisconnect = false
        guard let known = knownPeripheralID else { return }
        guard let central = central, central.state == .poweredOn else { return }
        central.stopScan()
        scanWanted = false
        if let found = central.retrievePeripherals(withIdentifiers: [known]).first {
            peripheral = found
            found.delegate = self
            central.connect(found, options: nil)
        } else {
            scan()
        }
    }

    func installSession(_ session: CryptoSession) {
        self.session = session
    }

    func clearSession() {
        session = nil
        closeL2CAP()
    }

    func sendPlain(_ json: JSON) {
        guard let data = BluetoothLink.jsonData(json) else { return }
        var envelope = Data([0x00])
        envelope.append(data)
        sendControlEnvelope(envelope)
    }

    func sendEncrypted(_ json: JSON, channel: CryptoSession.Channel) {
        guard let session = session else { return }
        guard let data = BluetoothLink.jsonData(json) else { return }
        guard let sealed = session.seal(data, channel: channel) else {
            onError?("Encryption failed")
            return
        }
        var envelope = Data([0x01])
        envelope.append(sealed)
        if channel == .control {
            sendControlEnvelope(envelope)
        } else {
            sendDataEnvelope(envelope)
        }
    }

    func sendAudio(_ packet: Data) {
        guard let session = session else { return }
        guard let sealed = session.seal(packet, channel: .audio) else { return }
        if l2capReady {
            sendL2CAP(sealed)
        } else {
            var envelope = Data([0x02])
            envelope.append(sealed)
            sendAudioGATT(envelope)
        }
    }

    func openL2CAP(psm: UInt16) {
        psmValue = psm
        guard psm > 0, let peripheral = peripheral, peripheral.state == .connected else { return }
        peripheral.openL2CAPChannel(psm)
    }

    private func sendControlEnvelope(_ envelope: Data) {
        guard let char = characteristics[RohamUUID.controlWrite], let peripheral = peripheral else { return }
        let chunks = controlFragmenter.fragments(payload: envelope, chunkSize: writeChunkSize())
        for chunk in chunks {
            enqueueWrite(chunk, characteristic: char, type: .withResponse)
        }
        _ = peripheral
    }

    private func sendDataEnvelope(_ envelope: Data) {
        guard let char = characteristics[RohamUUID.dataWrite] else { return }
        let chunks = dataFragmenter.fragments(payload: envelope, chunkSize: writeChunkSize())
        for chunk in chunks {
            enqueueWrite(chunk, characteristic: char, type: .withResponse)
        }
    }

    private func sendAudioGATT(_ envelope: Data) {
        guard let char = characteristics[RohamUUID.audioWrite], let peripheral = peripheral else { return }
        let chunks = audioFragmenter.fragments(payload: envelope, chunkSize: writeChunkSize())
        if chunks.count == 1 {
            if peripheral.canSendWriteWithoutResponse {
                peripheral.writeValue(chunks[0], for: char, type: .withoutResponse)
            } else {
                enqueueWrite(chunks[0], characteristic: char, type: .withResponse)
            }
        } else {
            for chunk in chunks {
                enqueueWrite(chunk, characteristic: char, type: .withResponse)
            }
        }
    }

    private func writeChunkSize() -> Int {
        guard let peripheral = peripheral else { return 16 }
        let maximum = Int(peripheral.maximumWriteValueLength(for: .withResponse))
        let safe = maximum > 0 ? maximum : 20
        return max(8, min(120, safe - 4))
    }

    private func enqueueWrite(_ data: Data, characteristic: CBCharacteristic, type: CBCharacteristicWriteType) {
        writeQueue.append(WriteItem(data: data, characteristic: characteristic, type: type))
        writeNext()
    }

    private func writeNext() {
        guard !writing, let peripheral = peripheral, peripheral.state == .connected else { return }
        guard !writeQueue.isEmpty else { return }
        let item = writeQueue.removeFirst()
        writing = true
        peripheral.writeValue(item.data, for: item.characteristic, type: item.type)
    }

    private func handleEnvelope(_ data: Data, channel: CryptoSession.Channel) {
        guard let first = data.first else { return }
        if first == 0x00 {
            let body = data.dropFirst()
            if let object = try? JSONSerialization.jsonObject(with: Data(body)) as? JSON {
                onPlain?(object)
            }
        } else if first == 0x01 {
            guard let session = session else { return }
            let sealed = Data(data.dropFirst())
            guard let clear = session.open(sealed, channel: channel) else { return }
            if let object = try? JSONSerialization.jsonObject(with: clear) as? JSON {
                onEncrypted?(object, channel)
            }
        } else if first == 0x02 {
            guard let session = session else { return }
            let sealed = Data(data.dropFirst())
            guard let packet = session.open(sealed, channel: .audio) else { return }
            onAudioPacket?(packet)
        }
    }

    private func handleCharacteristicValue(_ characteristic: CBCharacteristic) {
        guard let value = characteristic.value else { return }
        switch characteristic.uuid {
        case RohamUUID.controlNotify:
            if let complete = controlReassembler.add(value) {
                handleEnvelope(complete, channel: .control)
            }
        case RohamUUID.dataNotify:
            if let complete = dataReassembler.add(value) {
                handleEnvelope(complete, channel: .data)
            }
        case RohamUUID.audioNotify:
            if let complete = audioReassembler.add(value) {
                handleEnvelope(complete, channel: .audio)
            }
        case RohamUUID.psm:
            if value.count >= 2 {
                let psm = UInt16(value[0]) | (UInt16(value[1]) << 8)
                psmValue = psm
                onPSM?(psm)
            }
        default:
            break
        }
    }

    private func sendL2CAP(_ packet: Data) {
        l2capWriteQueue.async { [weak self] in
            guard let self = self, let output = self.l2capOutput else { return }
            var header = Data()
            header.appendUInt32BE(UInt32(packet.count))
            self.writeAll(header, to: output)
            self.writeAll(packet, to: output)
        }
    }

    private func writeAll(_ data: Data, to output: OutputStream) {
        data.withUnsafeBytes { raw in
            guard let base = raw.bindMemory(to: UInt8.self).baseAddress else { return }
            var offset = 0
            while offset < data.count {
                let written = output.write(base.advanced(by: offset), maxLength: data.count - offset)
                if written <= 0 { break }
                offset += written
            }
        }
    }

    private func startL2CAPReadLoop() {
        l2capReadQueue.async { [weak self] in
            guard let self = self, let input = self.l2capInput else { return }
            while self.l2capReady && !self.l2capClosing {
                guard let header = self.readExactly(input, count: 4),
                      let length = header.uint32BE(at: 0),
                      length > 0, length < 65536 else {
                    break
                }
                guard let sealed = self.readExactly(input, count: Int(length)) else { break }
                guard let session = self.session,
                      let packet = session.open(sealed, channel: .audio) else { continue }
                DispatchQueue.main.async {
                    self.onAudioPacket?(packet)
                }
            }
            DispatchQueue.main.async {
                self.closeL2CAP()
                if self.isConnected {
                    self.onL2CAPChange?(false)
                }
            }
        }
    }

    private func readExactly(_ input: InputStream, count: Int) -> Data? {
        var result = Data()
        result.reserveCapacity(count)
        var buffer = [UInt8](repeating: 0, count: 4096)
        while result.count < count {
            let remaining = count - result.count
            let toRead = min(remaining, buffer.count)
            let read = input.read(&buffer, maxLength: toRead)
            if read <= 0 { return nil }
            result.append(buffer, count: read)
        }
        return result
    }

    private func closeL2CAP() {
        l2capClosing = true
        l2capReady = false
        l2capInput?.close()
        l2capOutput?.close()
        l2capInput = nil
        l2capOutput = nil
        l2capChannel = nil
        l2capClosing = false
    }

    private static func jsonData(_ json: JSON) -> Data? {
        try? JSONSerialization.data(withJSONObject: json, options: [])
    }
}

extension BluetoothLink: CBCentralManagerDelegate {
    func centralManagerDidUpdateState(_ central: CBCentralManager) {
        switch central.state {
        case .poweredOn:
            if let known = knownPeripheralID, !scanWanted {
                connect(identifier: known, isKnown: true)
            } else if scanWanted {
                scan()
            }
        case .poweredOff:
            onDisconnected?()
            onError?("Bluetooth is off")
        case .unauthorized:
            onError?("Bluetooth permission is off")
        case .unsupported:
            onError?("Bluetooth is not available")
        default:
            break
        }
    }

    func centralManager(_ central: CBCentralManager,
                        didDiscover peripheral: CBPeripheral,
                        advertisementData: [String: Any],
                        rssi RSSI: NSNumber) {
        let identifier = peripheral.identifier
        peripherals[identifier] = peripheral
        let name = advertisementData[CBAdvertisementDataLocalNameKey] as? String
            ?? peripheral.name
            ?? "ROHAM Tablet"
        let item = DiscoveredDevice(id: identifier, name: name, rssi: RSSI.intValue)
        if let index = discovered.firstIndex(where: { $0.id == identifier }) {
            discovered[index] = item
        } else {
            discovered.append(item)
        }
        discovered.sort { $0.rssi > $1.rssi }
        onScanResults?(discovered)
    }

    func centralManager(_ central: CBCentralManager, didConnect peripheral: CBPeripheral) {
        self.peripheral = peripheral
        peripheral.delegate = self
        controlReassembler.reset()
        dataReassembler.reset()
        audioReassembler.reset()
        characteristics.removeAll()
        notifyPending.removeAll()
        readySignaled = false
        onConnected?(peripheral.name ?? "Android tablet")
        peripheral.discoverServices([RohamUUID.service])
    }

    func centralManager(_ central: CBCentralManager,
                        didFailToConnect peripheral: CBPeripheral,
                        error: Error?) {
        onError?(error?.localizedDescription ?? "Could not connect")
        if knownPeripheralID != nil {
            scheduleReconnect()
        }
    }

    func centralManager(_ central: CBCentralManager,
                        didDisconnectPeripheral peripheral: CBPeripheral,
                        error: Error?) {
        let wasKnown = knownPeripheralID != nil
        closeL2CAP()
        self.peripheral = nil
        characteristics.removeAll()
        notifyPending.removeAll()
        readySignaled = false
        onDisconnected?()
        if wasKnown && !manualDisconnect {
            scheduleReconnect()
        }
    }

    func centralManager(_ central: CBCentralManager, willRestoreState dict: [String: Any]) {
        if let restored = dict[CBCentralManagerRestoredStatePeripheralsKey] as? [CBPeripheral],
           let first = restored.first {
            self.peripheral = first
            peripheral?.delegate = self
            knownPeripheralID = first.identifier
            central.connect(first, options: nil)
        }
    }

    private func scheduleReconnect() {
        DispatchQueue.main.asyncAfter(deadline: .now() + 1.0) { [weak self] in
            guard let self = self, let known = self.knownPeripheralID else { return }
            guard let central = self.central, central.state == .poweredOn else { return }
            if let peripheral = central.retrievePeripherals(withIdentifiers: [known]).first {
                self.peripheral = peripheral
                peripheral.delegate = self
                central.connect(peripheral, options: nil)
            } else {
                self.scan()
            }
        }
    }
}

extension BluetoothLink: CBPeripheralDelegate {
    func peripheral(_ peripheral: CBPeripheral, didDiscoverServices error: Error?) {
        if let error = error {
            onError?(error.localizedDescription)
            return
        }
        guard let service = peripheral.services?.first(where: { $0.uuid == RohamUUID.service }) else {
            onError?("ROHAM service was not found")
            return
        }
        peripheral.discoverCharacteristics(RohamUUID.all, for: service)
    }

    func peripheral(_ peripheral: CBPeripheral,
                    didDiscoverCharacteristicsFor service: CBService,
                    error: Error?) {
        if let error = error {
            onError?(error.localizedDescription)
            return
        }
        for characteristic in service.characteristics ?? [] {
            characteristics[characteristic.uuid] = characteristic
            switch characteristic.uuid {
            case RohamUUID.controlNotify, RohamUUID.dataNotify, RohamUUID.audioNotify:
                notifyPending.insert(characteristic.uuid)
                peripheral.setNotifyValue(true, for: characteristic)
            case RohamUUID.psm:
                peripheral.readValue(for: characteristic)
            default:
                break
            }
        }
        if notifyPending.isEmpty {
            signalReady()
        }
    }

    private func signalReady() {
        guard !readySignaled else { return }
        readySignaled = true
        onReady?()
    }

    func peripheral(_ peripheral: CBPeripheral,
                    didUpdateNotificationStateFor characteristic: CBCharacteristic,
                    error: Error?) {
        if let error = error {
            onError?(error.localizedDescription)
        }
        notifyPending.remove(characteristic.uuid)
        if notifyPending.isEmpty {
            signalReady()
        }
    }

    func peripheral(_ peripheral: CBPeripheral,
                    didUpdateValueFor characteristic: CBCharacteristic,
                    error: Error?) {
        if let error = error {
            onError?(error.localizedDescription)
            return
        }
        handleCharacteristicValue(characteristic)
    }

    func peripheral(_ peripheral: CBPeripheral,
                    didWriteValueFor characteristic: CBCharacteristic,
                    error: Error?) {
        if let error = error {
            onError?(error.localizedDescription)
        }
        writing = false
        writeNext()
    }

    func peripheral(_ peripheral: CBPeripheral,
                    didOpen channel: CBL2CAPChannel?,
                    error: Error?) {
        if let error = error {
            onError?("High quality audio link failed: \(error.localizedDescription)")
            closeL2CAP()
            onL2CAPChange?(false)
            return
        }
        guard let channel = channel else {
            closeL2CAP()
            onL2CAPChange?(false)
            return
        }
        l2capChannel = channel
        l2capInput = channel.inputStream
        l2capOutput = channel.outputStream
        l2capInput?.open()
        l2capOutput?.open()
        l2capReady = true
        onL2CAPChange?(true)
        startL2CAPReadLoop()
    }

    func peripheralIsReady(toSendWriteWithoutResponse peripheral: CBPeripheral) {
        writeNext()
    }
}
