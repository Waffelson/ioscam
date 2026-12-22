package com.example.androidcam

import android.content.Context

class StreamController(ctx: Context) {
    private val server = StreamServer()
    private val camera = CameraSession(ctx)
    private var encoder: VideoEncoder? = null
    private var audio: AudioCapture? = null

    /** Бросает исключение при ошибке (например, порт занят). Вызывать из фонового потока. */
    fun start(s: StreamSettings, fail: (String) -> Unit, onClient: (Boolean) -> Unit) {
        val useHevc = s.hevc || s.hdr
        // Формат важен для плагина OBS: ищутся подстроки "hevc", "hdr":true, "sampleRate": и т.д.
        val hello = ("{\"v\":1,\"codec\":\"" + (if (useHevc) "hevc" else "h264") +
            "\",\"hdr\":" + s.hdr + ",\"audio\":" + s.audio +
            ",\"sampleRate\":48000,\"channels\":1}").toByteArray()

        server.onClient = onClient
        server.onRequestKeyframe = { encoder?.requestKeyframe() }
        server.start(s.port, hello)

        val enc = VideoEncoder(useHevc, s.hdr)
        enc.onFrame = { data, key, pts ->
            if (server.hasClient) {
                server.send(Packet.make(Packet.VIDEO, if (key) 1 else 0, pts, data), true, key)
            }
        }
        enc.start(s.width, s.height, s.fps, s.bitrateMbps * 1_000_000)
        encoder = enc

        camera.start(s, enc.surface, fail)

        if (s.audio) {
            audio = AudioCapture { buf, pts ->
                if (server.hasClient) server.send(Packet.make(Packet.AUDIO, 0, pts, buf), false, false)
            }.also { it.start() }
        }
    }

    fun stop() {
        audio?.stop(); audio = null
        camera.stop()
        encoder?.stop(); encoder = null
        server.stop()
    }
}
