package com.example.androidcam

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import android.view.Surface

/** Аппаратный H.264/HEVC кодировщик (вход — Surface от камеры), выдаёт Annex-B. */
class VideoEncoder(private val hevc: Boolean, private val hdr: Boolean) {
    private var codec: MediaCodec? = null
    @Volatile private var csd: ByteArray? = null
    private val thread = HandlerThread("encoder").also { it.start() }
    var onFrame: ((ByteArray, Boolean, Long) -> Unit)? = null
    lateinit var surface: Surface
        private set

    fun start(w: Int, h: Int, fps: Int, bitrate: Int) {
        try {
            startInternal(w, h, fps, bitrate, true)
        } catch (e: Exception) {
            Log.w("enc", "CBR failed, retry with VBR: $e")
            try { codec?.release() } catch (_: Exception) {}
            codec = null
            startInternal(w, h, fps, bitrate, false)
        }
    }

    private fun startInternal(w: Int, h: Int, fps: Int, bitrate: Int, cbr: Boolean) {
        val mime = if (hevc) MediaFormat.MIMETYPE_VIDEO_HEVC else MediaFormat.MIMETYPE_VIDEO_AVC
        val f = MediaFormat.createVideoFormat(mime, w, h)
        f.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
        f.setInteger(MediaFormat.KEY_BIT_RATE, bitrate)
        f.setInteger(MediaFormat.KEY_FRAME_RATE, fps)
        f.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 2)
        f.setInteger(
            MediaFormat.KEY_BITRATE_MODE,
            if (cbr) MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CBR
            else MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_VBR
        )
        f.setInteger(MediaFormat.KEY_PRIORITY, 0)
        if (Build.VERSION.SDK_INT >= 29) f.setInteger(MediaFormat.KEY_MAX_B_FRAMES, 0)
        if (Build.VERSION.SDK_INT >= 30) f.setInteger(MediaFormat.KEY_LOW_LATENCY, 1)
        f.setInteger(MediaFormat.KEY_COLOR_RANGE, MediaFormat.COLOR_RANGE_LIMITED)
        if (hdr) {
            f.setInteger(MediaFormat.KEY_PROFILE, MediaCodecInfo.CodecProfileLevel.HEVCProfileMain10)
            f.setInteger(MediaFormat.KEY_COLOR_STANDARD, MediaFormat.COLOR_STANDARD_BT2020)
            f.setInteger(MediaFormat.KEY_COLOR_TRANSFER, MediaFormat.COLOR_TRANSFER_HLG)
        } else {
            f.setInteger(MediaFormat.KEY_COLOR_STANDARD, MediaFormat.COLOR_STANDARD_BT709)
            f.setInteger(MediaFormat.KEY_COLOR_TRANSFER, MediaFormat.COLOR_TRANSFER_SDR_VIDEO)
        }

        val c = MediaCodec.createEncoderByType(mime)
        codec = c
        c.setCallback(object : MediaCodec.Callback() {
            override fun onInputBufferAvailable(mc: MediaCodec, index: Int) {}
            override fun onOutputBufferAvailable(mc: MediaCodec, index: Int, info: MediaCodec.BufferInfo) {
                handle(mc, index, info)
            }
            override fun onError(mc: MediaCodec, e: MediaCodec.CodecException) {
                Log.e("enc", "codec error", e)
            }
            override fun onOutputFormatChanged(mc: MediaCodec, format: MediaFormat) {}
        }, Handler(thread.looper))
        c.configure(f, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        surface = c.createInputSurface()
        c.start()
    }

    private fun handle(mc: MediaCodec, index: Int, info: MediaCodec.BufferInfo) {
        try {
            val buf = mc.getOutputBuffer(index)
            if (buf != null && info.size > 0) {
                buf.position(info.offset)
                buf.limit(info.offset + info.size)
                val data = ByteArray(info.size)
                buf.get(data)
                if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) {
                    csd = data
                } else {
                    val key = info.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME != 0
                    val header = csd
                    val out = if (key && header != null) header + data else data
                    onFrame?.invoke(out, key, info.presentationTimeUs)
                }
            }
        } finally {
            try { mc.releaseOutputBuffer(index, false) } catch (_: Exception) {}
        }
    }

    fun requestKeyframe() {
        try {
            codec?.setParameters(Bundle().apply { putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0) })
        } catch (_: Exception) {}
    }

    fun stop() {
        try { codec?.stop() } catch (_: Exception) {}
        try { codec?.release() } catch (_: Exception) {}
        codec = null
        try { surface.release() } catch (_: Exception) {}
        thread.quitSafely()
    }
}
