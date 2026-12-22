package com.example.androidcam

import android.content.Context

data class StreamSettings(
    var cameraId: String = "",
    var width: Int = 1920,
    var height: Int = 1080,
    var fps: Int = 30,
    var bitrateMbps: Int = 8,
    var hevc: Boolean = false,
    var hdr: Boolean = false,
    var audio: Boolean = true,
    var port: Int = 5005
) {
    fun save(ctx: Context) {
        ctx.getSharedPreferences("cfg", Context.MODE_PRIVATE).edit()
            .putString("cam", cameraId)
            .putInt("w", width).putInt("h", height).putInt("fps", fps)
            .putInt("br", bitrateMbps)
            .putBoolean("hevc", hevc).putBoolean("hdr", hdr).putBoolean("audio", audio)
            .putInt("port", port)
            .apply()
    }

    companion object {
        fun load(ctx: Context): StreamSettings {
            val p = ctx.getSharedPreferences("cfg", Context.MODE_PRIVATE)
            return StreamSettings(
                cameraId = p.getString("cam", "") ?: "",
                width = p.getInt("w", 1920),
                height = p.getInt("h", 1080),
                fps = p.getInt("fps", 30),
                bitrateMbps = p.getInt("br", 8),
                hevc = p.getBoolean("hevc", false),
                hdr = p.getBoolean("hdr", false),
                audio = p.getBoolean("audio", true),
                port = p.getInt("port", 5005)
            )
        }
    }
}
