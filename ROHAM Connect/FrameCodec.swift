import Foundation

final class Fragmenter {
    private var transferID: UInt16 = 0

    func fragments(payload: Data, chunkSize: Int) -> [Data] {
        let size = max(1, chunkSize)
        let total = max(1, Int(ceil(Double(payload.count) / Double(size))))
        var result: [Data] = []
        result.reserveCapacity(total)
        transferID = transferID &+ 1
        var offset = 0
        var index = 0
        while offset < payload.count || (payload.isEmpty && index == 0) {
            let end = min(payload.count, offset + size)
            var chunk = Data()
            chunk.reserveCapacity(4 + (end - offset))
            chunk.append(0xA7)
            var flags: UInt8 = 0
            if index == 0 { flags |= 0x01 }
            if index == total - 1 { flags |= 0x02 }
            chunk.append(flags)
            chunk.append(UInt8(transferID >> 8))
            chunk.append(UInt8(transferID & 0xFF))
            if end > offset {
                chunk.append(payload.subdata(in: offset..<end))
            }
            result.append(chunk)
            offset = end
            index += 1
            if payload.isEmpty { break }
        }
        return result
    }
}

final class Reassembler {
    private var buffer = Data()
    private var transferID: UInt16?
    private var active = false

    func reset() {
        buffer.removeAll(keepingCapacity: false)
        transferID = nil
        active = false
    }

    func add(_ chunk: Data) -> Data? {
        guard chunk.count >= 4, chunk[0] == 0xA7 else { return nil }
        let flags = chunk[1]
        let identifier = UInt16(chunk[2]) << 8 | UInt16(chunk[3])
        let payload = chunk.count > 4 ? chunk.subdata(in: 4..<chunk.count) : Data()
        let first = (flags & 0x01) != 0
        let last = (flags & 0x02) != 0

        if first {
            buffer = Data()
            transferID = identifier
            active = true
            buffer.append(payload)
        } else {
            guard active, transferID == identifier else { return nil }
            buffer.append(payload)
        }

        if last {
            let completed = buffer
            buffer = Data()
            transferID = nil
            active = false
            return completed
        }
        return nil
    }
}

extension Data {
    mutating func appendUInt16BE(_ value: UInt16) {
        append(UInt8((value >> 8) & 0xFF))
        append(UInt8(value & 0xFF))
    }

    mutating func appendUInt32BE(_ value: UInt32) {
        append(UInt8((value >> 24) & 0xFF))
        append(UInt8((value >> 16) & 0xFF))
        append(UInt8((value >> 8) & 0xFF))
        append(UInt8(value & 0xFF))
    }

    func uint16BE(at offset: Int) -> UInt16? {
        guard offset + 2 <= count else { return nil }
        return UInt16(self[offset]) << 8 | UInt16(self[offset + 1])
    }

    func uint32BE(at offset: Int) -> UInt32? {
        guard offset + 4 <= count else { return nil }
        return UInt32(self[offset]) << 24 |
            UInt32(self[offset + 1]) << 16 |
            UInt32(self[offset + 2]) << 8 |
            UInt32(self[offset + 3])
    }
}
