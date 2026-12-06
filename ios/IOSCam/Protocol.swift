import Foundation

// Заголовок пакета (20 байт, big-endian):
// magic u32 'IVM1' | type u8 | flags u8 | reserved u16 | length u32 | pts_us u64
enum PacketType: UInt8 {
    case config = 1   // JSON
    case video = 2    // Annex-B access unit; flags bit0 = keyframe
    case audio = 3    // PCM s16le, mono, 48 kHz
}

enum Packet {
    static let magic: UInt32 = 0x4956_4D31

    static func make(type: PacketType, flags: UInt8, pts: UInt64, payload: Data) -> Data {
        var d = Data(capacity: 20 + payload.count)
        d.appendBE(magic)
        d.append(type.rawValue)
        d.append(flags)
        d.appendBE(UInt16(0))
        d.appendBE(UInt32(payload.count))
        d.appendBE(pts)
        d.append(payload)
        return d
    }
}

extension Data {
    mutating func appendBE<T: FixedWidthInteger>(_ v: T) {
        var b = v.bigEndian
        Swift.withUnsafeBytes(of: &b) { append(contentsOf: $0) }
    }
}
