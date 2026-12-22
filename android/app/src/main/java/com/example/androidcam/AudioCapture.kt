package com.example.androidcam

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder

/** Микрофон: PCM s16le, mono, 48 kHz, пакеты по 20 мс. */
class AudioCapture(private val onChunk: (ByteArray, Long) -> Unit) {
    private var rec: AudioRecord? = null
    private var thr: Thread? = null
    @Volatile private var running = false

    @SuppressLint("MissingPermission")
    fun start() {
        val rate = 48000
        val chunk = rate / 50 * 2 // 20 мс, 2 байта на сэмпл
        val minBuf = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val r = AudioRecord(
            MediaRecorder.AudioSource.MIC, rate, AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT, maxOf(minBuf, chunk * 4)
        )
        if (r.state != AudioRecord.STATE_INITIALIZED) {
            r.release()
            return
        }
        rec = r
        running = true
        r.startRecording()
        thr = Thread {
            val buf = ByteArray(chunk)
            while (running) {
                val n = r.read(buf, 0, chunk)
                if (n > 0) {
                    val durUs = (n / 2).toLong() * 1_000_000L / rate
                    onChunk(buf.copyOf(n), System.nanoTime() / 1000 - durUs)
                } else if (n < 0) {
                    break
                }
            }
        }.also { it.start() }
    }

    fun stop() {
        running = false
        try { thr?.join(500) } catch (_: Exception) {}
        try { rec?.stop() } catch (_: Exception) {}
        try { rec?.release() } catch (_: Exception) {}
        rec = null
        thr = null
    }
}
