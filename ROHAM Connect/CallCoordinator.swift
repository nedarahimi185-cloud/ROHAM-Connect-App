import Foundation
import CallKit
import AVFoundation

final class CallCoordinator: NSObject {
    var onStartCall: ((UUID) -> Void)?
    var onAnswer: ((UUID) -> Void)?
    var onEnd: ((UUID) -> Void)?
    var onHold: ((UUID, Bool) -> Void)?
    var onMute: ((UUID, Bool) -> Void)?
    var onDTMF: ((UUID, String) -> Void)?
    var onAudioActivated: (() -> Void)?
    var onAudioDeactivated: (() -> Void)?
    var onError: ((String) -> Void)?

    private let provider: CXProvider
    private let controller = CXCallController()
    private var suppressAnswer: Set<UUID> = []
    private var suppressEnd: Set<UUID> = []

    override init() {
        let configuration = CXProviderConfiguration(localizedName: "ROHAM Connect")
        configuration.supportsVideo = false
        configuration.maximumCallGroups = 1
        configuration.maximumCallsPerCallGroup = 1
        configuration.supportedHandleTypes = [.phoneNumber, .generic]
        configuration.includesCallsInRecents = false
        configuration.ringtoneSound = nil
        provider = CXProvider(configuration: configuration)
        super.init()
        provider.setDelegate(self, queue: nil)
    }

    func startOutgoing(callID: UUID, number: String, name: String?) {
        let handle = CXHandle(type: .phoneNumber, value: number)
        let action = CXStartCallAction(call: callID, handle: handle)
        action.isVideo = false
        if let name = name, !name.isEmpty {
            action.contactIdentifier = name
        }
        controller.request(CXTransaction(action: action)) { [weak self] error in
            if let error = error {
                self?.onError?("CallKit could not start the call: \(error.localizedDescription)")
            }
        }
    }

    func reportIncoming(callID: UUID, number: String, name: String?) {
        let update = CXCallUpdate()
        update.remoteHandle = CXHandle(type: .phoneNumber, value: number)
        update.localizedCallerName = (name?.isEmpty == false ? name : number)
        update.hasVideo = false
        update.supportsHolding = true
        update.supportsDTMF = true
        update.supportsGrouping = false
        update.supportsUngrouping = false
        provider.reportNewIncomingCall(with: callID, update: update) { [weak self] error in
            if let error = error {
                self?.onError?("CallKit could not show the incoming call: \(error.localizedDescription)")
            }
        }
    }

    func reportConnectedOutgoing(callID: UUID) {
        provider.reportOutgoingCall(with: callID, connectedAt: Date())
    }

    func requestAnswer(callID: UUID, notify: Bool = true) {
        if !notify {
            suppressAnswer.insert(callID)
        }
        let action = CXAnswerCallAction(call: callID)
        controller.request(CXTransaction(action: action)) { [weak self] error in
            if let error = error {
                self?.suppressAnswer.remove(callID)
                self?.onError?("CallKit could not answer: \(error.localizedDescription)")
            }
        }
    }

    func requestEnd(callID: UUID, notify: Bool = true) {
        if !notify {
            suppressEnd.insert(callID)
        }
        let action = CXEndCallAction(call: callID)
        controller.request(CXTransaction(action: action)) { [weak self] error in
            if let error = error {
                self?.suppressEnd.remove(callID)
                self?.onError?("CallKit could not end the call: \(error.localizedDescription)")
            }
        }
    }

    func requestHold(callID: UUID, hold: Bool) {
        let action = CXSetHeldCallAction(call: callID, onHold: hold)
        controller.request(CXTransaction(action: action)) { [weak self] error in
            if let error = error {
                self?.onError?("CallKit could not hold the call: \(error.localizedDescription)")
            }
        }
    }

    func requestMute(callID: UUID, muted: Bool) {
        let action = CXSetMutedCallAction(call: callID, muted: muted)
        controller.request(CXTransaction(action: action)) { [weak self] error in
            if let error = error {
                self?.onError?("CallKit could not change mute: \(error.localizedDescription)")
            }
        }
    }

    func requestDTMF(callID: UUID, digits: String) {
        let action = CXPlayDTMFCallAction(call: callID, digits: digits, type: .singleTone)
        controller.request(CXTransaction(action: action)) { [weak self] error in
            if let error = error {
                self?.onError?("CallKit could not send the keypad tone: \(error.localizedDescription)")
            }
        }
    }
}

extension CallCoordinator: CXProviderDelegate {
    func providerDidReset(_ provider: CXProvider) {
        suppressAnswer.removeAll()
        suppressEnd.removeAll()
        onAudioDeactivated?()
    }

    func provider(_ provider: CXProvider, perform action: CXStartCallAction) {
        action.fulfill()
        onStartCall?(action.callUUID)
    }

    func provider(_ provider: CXProvider, perform action: CXAnswerCallAction) {
        action.fulfill()
        if suppressAnswer.remove(action.callUUID) == nil {
            onAnswer?(action.callUUID)
        }
    }

    func provider(_ provider: CXProvider, perform action: CXEndCallAction) {
        action.fulfill()
        if suppressEnd.remove(action.callUUID) == nil {
            onEnd?(action.callUUID)
        }
    }

    func provider(_ provider: CXProvider, perform action: CXSetHeldCallAction) {
        action.fulfill()
        onHold?(action.callUUID, action.isOnHold)
    }

    func provider(_ provider: CXProvider, perform action: CXSetMutedCallAction) {
        action.fulfill()
        onMute?(action.callUUID, action.isMuted)
    }

    func provider(_ provider: CXProvider, perform action: CXPlayDTMFCallAction) {
        action.fulfill()
        onDTMF?(action.callUUID, action.digits)
    }

    func provider(_ provider: CXProvider, didActivate audioSession: AVAudioSession) {
        onAudioActivated?()
    }

    func provider(_ provider: CXProvider, didDeactivate audioSession: AVAudioSession) {
        onAudioDeactivated?()
    }

    func provider(_ provider: CXProvider, timedOutPerforming action: CXAction) {
        action.fail()
        onError?("The call action timed out")
    }
}
