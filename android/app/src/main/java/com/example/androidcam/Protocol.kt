package com.example.androidcam

import java.nio.ByteBuffer

/**
 * Тот же протокол, что и у iOS-версии (big-endian, заголовок 20 байт):
 * magic u32 'IVM1' | type u8 | flags u8 | reserved u16 | length u32 | pts_us u64
 */
object Packet {
    const val MAGIC = 0x49564D31
    const val CONFIG: Byte = 1
    const val VIDEO: Byte = 2   // Annex-B access unit; flags bit0 = keyframe
    const val AUDIO: Byte = 3   // PCM s16le, mono, 48 kHz

    fun make(type: Byte, flags: Int, ptsUs: Long, payload: ByteArray): ByteArray {
        val b = ByteBuffer.allocate(20 + payload.size)
        b.putInt(MAGIC)
        b.put(type)
        b.put(flags.toByte())
        b.putShort(0)
        b.putInt(payload.size)
        b.putLong(ptsUs)
        b.put(payload)
        return b.array()
    }
}
