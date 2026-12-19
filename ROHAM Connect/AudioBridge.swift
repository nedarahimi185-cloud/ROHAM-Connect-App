import Foundation
import AVFoundation

final class AudioBridge {
    var onEncodedPacket: ((Data) -> Void)?
    var onStatus: ((String) -> Void)?

    private let engine = AVAudioEngine()
    private let player = AVAudioPlayerNode()
    private let queue = DispatchQueue(label: "com.roham.connect.audio")
    private let targetFormat = AVAudioFormat(
        commonFormat: .pcmFormatFloat32,
        sampleRate: 16000,
        channels: 1,
        interleaved: false
    )!

    private var running = false
    private var highQuality = true
    private var rateCode: UInt8 = 2
    private var inputConverter: AVAudioConverter?
    private var sourceFormat: AVAudioFormat?
    private var tapInstalled = false
    private var playerAttached = false
    private var accumulatedSamples: [Int16] = []
    private var encoderState = ADPCMState()
    private var sequence: UInt16 = 0
    private var muted = false
    private var startedAt = Date()

    var isRunning: Bool { running }
    var isMuted: Bool { muted }

    func start(highQuality: Bool) {
        queue.async { [weak self] in
            self?.startLocked(highQuality: highQuality)
        }
    }

    private func startLocked(highQuality: Bool) {
        if running { return }
        self.highQuality = highQuality
        self.rateCode = highQuality ? 2 : 1
        accumulatedSamples.removeAll(keepingCapacity: true)
        encoderState = ADPCMState()
        sequence = 0
        startedAt = Date()
        muted = false

        do {
            let session = AVAudioSession.sharedInstance()
            try session.setCategory(.playAndRecord, mode: .voiceChat, options: [.allowBluetooth])
            try session.setPreferredSampleRate(16000)
            try session.setPreferredIOBufferDuration(0.02)
            try session.setActive(true)
        } catch {
            report("Call audio session failed: \(error.localizedDescription)")
            return
        }

        let input = engine.inputNode
        if #available(iOS 13.0, *) {
            try? input.setVoiceProcessingEnabled(true)
        }
        let format = input.outputFormat(forBus: 0)
        guard format.sampleRate > 0, format.channelCount > 0 else {
            report("The iPhone audio input is not available")
            return
        }
        guard let converter = AVAudioConverter(from: format, to: targetFormat) else {
            report("The iPhone audio format could not be converted")
            return
        }
        sourceFormat = format
        inputConverter = converter

        if !playerAttached {
            engine.attach(player)
            playerAttached = true
        }
        engine.connect(player, to: engine.mainMixerNode, format: targetFormat)
        engine.prepare()

        do {
            try engine.start()
        } catch {
            report("The call audio engine could not start: \(error.localizedDescription)")
            engine.reset()
            return
        }

        if tapInstalled {
            input.removeTap(onBus: 0)
        }
        input.installTap(onBus: 0, bufferSize: 1024, format: format) { [weak self] buffer, _ in
            self?.processInput(buffer: buffer)
        }
        tapInstalled = true
        player.play()
        running = true
        report("Call audio is running on iPhone")
    }

    private func processInput(buffer: AVAudioPCMBuffer) {
        guard running, let converter = inputConverter, let sourceFormat = sourceFormat else { return }
        let ratio = targetFormat.sampleRate / sourceFormat.sampleRate
        let capacity = AVAudioFrameCount(max(1, Double(buffer.frameLength) * ratio + 32))
        guard let output = AVAudioPCMBuffer(pcmFormat: targetFormat, frameCapacity: capacity) else { return }
        var conversionError: NSError?
        var supplied = false
        let status = converter.convert(to: output, error: &conversionError) { _, outStatus in
            if supplied {
                outStatus.pointee = .endOfStream
                return nil
            }
            supplied = true
            outStatus.pointee = .haveData
            return buffer
        }
        if status == .error || output.frameLength == 0 {
            return
        }
        guard let channel = output.floatChannelData?[0] else { return }
        let count = Int(output.frameLength)
        var samples = [Int16](repeating: 0, count: count)
        if muted {
            samples = [Int16](repeating: 0, count: count)
        } else {
            for index in 0..<count {
                let value = max(-1.0, min(1.0, Double(channel[index])))
                samples[index] = Int16(clamping: Int((value * 32767.0).rounded()))
            }
        }
        queue.async { [weak self] in
            self?.append(samples: samples)
        }
    }

    private func append(samples: [Int16]) {
        guard running else { return }
        accumulatedSamples.append(contentsOf: samples)
        let frameLength = 480 // 30 ms at 16 kHz
        while accumulatedSamples.count >= frameLength {
            let block = Array(accumulatedSamples.prefix(frameLength))
            accumulatedSamples.removeFirst(frameLength)
            let encodedSamples: [Int16]
            let packetRate: UInt8
            if highQuality {
                encodedSamples = block
                packetRate = 2
            } else {
                encodedSamples = ADPCM.resample(block, from: 16000, to: 8000)
                packetRate = 1
            }
            let timestamp = UInt32(truncatingIfNeeded: UInt64(Date().timeIntervalSince1970 * 1000))
            let packet = ADPCM.encode(
                samples: encodedSamples,
                rateCode: packetRate,
                state: &encoderState,
                sequence: sequence,
                timestamp: timestamp
            )
            sequence = sequence &+ 1
            DispatchQueue.main.async { [weak self] in
                self?.onEncodedPacket?(packet)
            }
        }
    }

    func receive(packet: Data) {
        queue.async { [weak self] in
            self?.receiveLocked(packet: packet)
        }
    }

    private func receiveLocked(packet: Data) {
        guard running, let decoded = ADPCM.decode(packet: packet) else { return }
        var samples = decoded.samples
        if decoded.rateCode == 1 {
            samples = ADPCM.resample(samples, from: 8000, to: 16000)
        }
        guard !samples.isEmpty,
              let buffer = AVAudioPCMBuffer(pcmFormat: targetFormat, frameCapacity: AVAudioFrameCount(samples.count)) else { return }
        buffer.frameLength = AVAudioFrameCount(samples.count)
        guard let channel = buffer.floatChannelData?[0] else { return }
        for index in 0..<samples.count {
            channel[index] = Float(samples[index]) / 32768.0
        }
        player.scheduleBuffer(buffer, at: nil, options: [], completionHandler: nil)
        if !player.isPlaying {
            player.play()
        }
    }

    func setMuted(_ muted: Bool) {
        queue.async { [weak self] in
            self?.muted = muted
        }
    }

    func stop() {
        queue.async { [weak self] in
            self?.stopLocked()
        }
    }

    private func stopLocked() {
        guard running else { return }
        running = false
        muted = false
        if tapInstalled {
            engine.inputNode.removeTap(onBus: 0)
            tapInstalled = false
        }
        player.stop()
        engine.stop()
        if playerAttached {
            engine.detach(player)
            playerAttached = false
        }
        engine.reset()
        inputConverter = nil
        sourceFormat = nil
        accumulatedSamples.removeAll(keepingCapacity: false)
        do {
            try AVAudioSession.sharedInstance().setActive(false, options: .notifyOthersOnDeactivation)
        } catch {
            // The call may already have deactivated the session.
        }
        report("Call audio stopped")
    }

    private func report(_ message: String) {
        DispatchQueue.main.async { [weak self] in
            self?.onStatus?(message)
        }
    }
}
