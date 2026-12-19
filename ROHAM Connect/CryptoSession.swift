import Foundation
import CryptoKit
import Security

struct PendingAuth {
    let privateKey: P256.KeyAgreement.PrivateKey
    let publicKeyData: Data
    let mode: String
    let pin: String?
    let deviceID: String
}

enum CryptoSessionError: Error {
    case badPublicKey
    case sealFailed
    case openFailed
    case missingKeys
}

final class CryptoSession {
    enum Channel: String {
        case control
        case data
        case audio
    }

    let controlKey: SymmetricKey
    let dataKey: SymmetricKey
    let audioKey: SymmetricKey
    private let noncePrefix: Data
    private var counters: [String: UInt64] = [:]

    init(controlKey: SymmetricKey,
         dataKey: SymmetricKey,
         audioKey: SymmetricKey,
         noncePrefix: Data = CryptoSession.randomBytes(4)) {
        self.controlKey = controlKey
        self.dataKey = dataKey
        self.audioKey = audioKey
        self.noncePrefix = noncePrefix
    }

    private func key(for channel: Channel) -> SymmetricKey {
        switch channel {
        case .control: return controlKey
        case .data: return dataKey
        case .audio: return audioKey
        }
    }

    private func nextCounter(for channel: Channel) -> UInt64 {
        let current = counters[channel.rawValue] ?? 0
        counters[channel.rawValue] = current &+ 1
        return current
    }

    private func nonceData(for channel: Channel) -> Data {
        var counter = nextCounter(for: channel).bigEndian
        var data = noncePrefix
        withUnsafeBytes(of: &counter) { raw in
            data.append(contentsOf: raw)
        }
        return data
    }

    func seal(_ plaintext: Data, channel: Channel) -> Data? {
        do {
            let nonce = try AES.GCM.Nonce(data: nonceData(for: channel))
            let sealed = try AES.GCM.seal(plaintext, using: key(for: channel), nonce: nonce)
            return sealed.combined
        } catch {
            return nil
        }
    }

    func open(_ combined: Data, channel: Channel) -> Data? {
        do {
            let box = try AES.GCM.SealedBox(combined: combined)
            return try AES.GCM.open(box, using: key(for: channel))
        } catch {
            return nil
        }
    }

    static func randomBytes(_ count: Int) -> Data {
        var bytes = [UInt8](repeating: 0, count: count)
        if SecRandomCopyBytes(kSecRandomDefault, count, &bytes) != errSecSuccess {
            for index in 0..<count {
                bytes[index] = UInt8.random(in: 0...255)
            }
        }
        return Data(bytes)
    }

    static func makeKeyPair() -> (privateKey: P256.KeyAgreement.PrivateKey, publicKeyData: Data) {
        let privateKey = P256.KeyAgreement.PrivateKey()
        return (privateKey, privateKey.publicKey.x963Representation)
    }

    static func sharedSecret(privateKey: P256.KeyAgreement.PrivateKey,
                             peerPublicKeyData: Data) throws -> Data {
        do {
            let peer = try P256.KeyAgreement.PublicKey(x963Representation: peerPublicKeyData)
            let secret = try privateKey.sharedSecretFromKeyAgreement(with: peer)
            return secret.withUnsafeBytes { Data($0) }
        } catch {
            throw CryptoSessionError.badPublicKey
        }
    }

    static func keyMaterial(pin: String?, secret: Data?) -> Data {
        if let secret = secret, !secret.isEmpty { return secret }
        return Data((pin ?? "").utf8)
    }

    static func deriveKeys(sharedSecret: Data, material: Data) -> (control: SymmetricKey, data: SymmetricKey, audio: SymmetricKey) {
        var salt = Data("ROHAM-Connect-v1".utf8)
        salt.append(material)
        let input = SymmetricKey(data: sharedSecret)
        let control = HKDF<SHA256>.deriveKey(
            inputKeyMaterial: input,
            salt: salt,
            info: Data("ROHAM-Connect-v1:control".utf8),
            outputByteCount: 32
        )
        let dataKey = HKDF<SHA256>.deriveKey(
            inputKeyMaterial: input,
            salt: salt,
            info: Data("ROHAM-Connect-v1:data".utf8),
            outputByteCount: 32
        )
        let audioKey = HKDF<SHA256>.deriveKey(
            inputKeyMaterial: input,
            salt: salt,
            info: Data("ROHAM-Connect-v1:audio".utf8),
            outputByteCount: 32
        )
        return (control, dataKey, audioKey)
    }
}
