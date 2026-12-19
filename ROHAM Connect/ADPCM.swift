import Foundation

struct ADPCMState: Equatable {
    var predictor: Int16 = 0
    var stepIndex: Int = 0
}

enum ADPCM {
    static let indexTable: [Int] = [-1, -1, -1, -1, 2, 4, 6, 8]
    static let stepTable: [Int] = [
        7, 8, 9, 10, 11, 12, 13, 14, 16, 17, 19, 21, 23, 25, 28, 31,
        34, 37, 41, 45, 50, 55, 60, 66, 73, 80, 88, 97, 107, 118, 130, 143,
        157, 173, 190, 209, 230, 253, 279, 307, 337, 371, 408, 449, 494, 544, 598, 658,
        724, 796, 876, 963, 1060, 1166, 1282, 1411, 1552, 1707, 1878, 2066, 2272, 2499, 2749, 3024,
        3327, 3660, 4026, 4428, 4871, 5358, 5894, 6484, 7132, 7845, 8630, 9493, 10442, 11487, 12635, 13899,
        15289, 16818, 18500, 20350, 22385, 24623, 27086, 29794, 32767
    ]

    static let version: UInt8 = 0xA1
    static let codecIMA: UInt8 = 0x01

    static func encode(samples: [Int16],
                       rateCode: UInt8,
                       state: inout ADPCMState,
                       sequence: UInt16,
                       timestamp: UInt32) -> Data {
        var packet = Data()
        packet.reserveCapacity(13 + (samples.count + 1) / 2)
        packet.append(version)
        packet.append(codecIMA)
        packet.append(rateCode)
        packet.appendUInt16BE(sequence)
        packet.appendUInt32BE(timestamp)
        packet.appendUInt16BE(UInt16(bitPattern: state.predictor))
        packet.appendUInt16BE(UInt16(state.stepIndex))

        var accumulator: UInt8 = 0
        var waitingForHigh = false

        for sample in samples {
            let step = stepTable[min(max(state.stepIndex, 0), stepTable.count - 1)]
            let original = Int(sample)
            var diff = original - Int(state.predictor)
            let negative = diff < 0
            if negative { diff = -diff }
            var delta = step >> 3
            var code = 0
            if diff >= step {
                code |= 4
                diff -= step
                delta += step
            }
            if diff >= (step >> 1) {
                code |= 2
                diff -= step >> 1
                delta += step >> 1
            }
            if diff >= (step >> 2) {
                code |= 1
                diff -= step >> 2
                delta += step >> 2
            }
            if negative {
                code |= 8
                state.predictor = Int16(clamping: Int(state.predictor) - delta)
            } else {
                state.predictor = Int16(clamping: Int(state.predictor) + delta)
            }
            state.stepIndex = min(max(state.stepIndex + indexTable[code & 7], 0), stepTable.count - 1)

            if !waitingForHigh {
                accumulator = UInt8(code & 0x0F)
                waitingForHigh = true
            } else {
                accumulator |= UInt8((code & 0x0F) << 4)
                packet.append(accumulator)
                accumulator = 0
                waitingForHigh = false
            }
        }
        if waitingForHigh {
            packet.append(accumulator)
        }
        return packet
    }

    static func decode(packet: Data) -> (samples: [Int16], rateCode: UInt8, sequence: UInt16, timestamp: UInt32, state: ADPCMState)? {
        guard packet.count >= 13,
              packet[0] == version,
              packet[1] == codecIMA else { return nil }
        let rateCode = packet[2]
        guard let sequence = packet.uint16BE(at: 3),
              let timestamp = packet.uint32BE(at: 5),
              let predictorBits = packet.uint16BE(at: 9),
              let indexValue = packet.uint16BE(at: 11) else { return nil }
        var state = ADPCMState(
            predictor: Int16(bitPattern: predictorBits),
            stepIndex: min(Int(indexValue), stepTable.count - 1)
        )
        var samples: [Int16] = []
        samples.reserveCapacity(max(0, (packet.count - 13) * 2))
        for byteIndex in 13..<packet.count {
            let byte = packet[byteIndex]
            samples.append(decodeCode(byte & 0x0F, state: &state))
            samples.append(decodeCode((byte >> 4) & 0x0F, state: &state))
        }
        return (samples, rateCode, sequence, timestamp, state)
    }

    private static func decodeCode(_ code: UInt8, state: inout ADPCMState) -> Int16 {
        let step = stepTable[min(max(state.stepIndex, 0), stepTable.count - 1)]
        var delta = step >> 3
        if (code & 4) != 0 { delta += step }
        if (code & 2) != 0 { delta += step >> 2 }
        if (code & 1) != 0 { delta += step >> 4 }
        let signed = Int(state.predictor) + ((code & 8) != 0 ? -delta : delta)
        state.predictor = Int16(clamping: signed)
        state.stepIndex = min(max(state.stepIndex + indexTable[Int(code & 7)], 0), stepTable.count - 1)
        let result = Int16(clamping: signed)
        return result
    }

    static func silencePacket(sampleCount: Int,
                               rateCode: UInt8,
                               state: inout ADPCMState,
                               sequence: UInt16,
                               timestamp: UInt32) -> Data {
        encode(samples: [Int16](repeating: 0, count: sampleCount), rateCode: rateCode, state: &state, sequence: sequence, timestamp: timestamp)
    }

    static func resample(_ samples: [Int16], from sourceRate: Int, to targetRate: Int) -> [Int16] {
        guard sourceRate > 0, targetRate > 0, sourceRate != targetRate, !samples.isEmpty else { return samples }
        let ratio = Double(targetRate) / Double(sourceRate)
        let outputCount = max(1, Int(Double(samples.count) * ratio))
        var output = [Int16](repeating: 0, count: outputCount)
        for index in 0..<outputCount {
            let position = Double(index) / ratio
            let lower = Int(position)
            let upper = min(lower + 1, samples.count - 1)
            let fraction = position - Double(lower)
            let value = Double(samples[lower]) * (1 - fraction) + Double(samples[upper]) * fraction
            output[index] = Int16(clamping: Int(value.rounded()))
        }
        return output
    }
}
