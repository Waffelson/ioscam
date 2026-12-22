package com.example.androidcam

import android.content.Context
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.hardware.camera2.params.DynamicRangeProfiles
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.os.Build
import android.util.Range
import android.util.Size
import kotlin.math.hypot
import kotlin.math.roundToInt

data class CamInfo(val id: String, val label: String)

object CameraUtil {
    private fun mgr(ctx: Context) = ctx.getSystemService(Context.CAMERA_SERVICE) as CameraManager

    fun list(ctx: Context): List<CamInfo> {
        val m = mgr(ctx)
        return m.cameraIdList.mapNotNull { id ->
            val c = m.getCameraCharacteristics(id)
            val caps = c.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES)
            if (caps != null &&
                !caps.contains(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_BACKWARD_COMPATIBLE)
            ) return@mapNotNull null
            val facing = when (c.get(CameraCharacteristics.LENS_FACING)) {
                CameraCharacteristics.LENS_FACING_FRONT -> "Front"
                CameraCharacteristics.LENS_FACING_BACK -> "Back"
                else -> "External"
            }
            val f = c.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.firstOrNull()
            val sensor = c.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE)
            val eq = if (f != null && sensor != null) {
                (f * 43.27f / hypot(sensor.width.toDouble(), sensor.height.toDouble()).toFloat()).roundToInt()
            } else null
            CamInfo(id, "$facing #$id" + (if (eq != null) " (~${eq}mm)" else ""))
        }
    }

    fun sizes(ctx: Context, id: String): List<Size> {
        val map = mgr(ctx).getCameraCharacteristics(id)
            .get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP) ?: return emptyList()
        val arr = map.getOutputSizes(MediaCodec::class.java)
            ?: map.getOutputSizes(SurfaceTexture::class.java)
            ?: return emptyList()
        return arr.filter { it.width >= 640 && it.width >= it.height && it.width * it.height <= 3840 * 2160 }
            .sortedByDescending { it.width * it.height }
            .distinct()
    }

    fun fpsOptions(ctx: Context, id: String): List<Int> {
        val rs = mgr(ctx).getCameraCharacteristics(id)
            .get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES) ?: return listOf(30)
        val r = listOf(24, 30, 60).filter { f -> rs.any { it.lower <= f && it.upper >= f } }
        return if (r.isEmpty()) listOf(30) else r
    }

    fun fpsRange(c: CameraCharacteristics, fps: Int): Range<Int> {
        val rs = c.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES)
            ?: return Range(fps, fps)
        return rs.firstOrNull { it.lower == fps && it.upper == fps }
            ?: rs.filter { it.upper == fps }.maxByOrNull { it.lower }
            ?: rs.filter { it.upper >= fps && it.lower <= fps }.minByOrNull { it.upper }
            ?: rs.first()
    }

    private fun hevcMain10Encoder(): Boolean =
        MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.any { ci ->
            ci.isEncoder && ci.supportedTypes.any { it.equals("video/hevc", true) } &&
                ci.getCapabilitiesForType("video/hevc").profileLevels
                    .any { it.profile == MediaCodecInfo.CodecProfileLevel.HEVCProfileMain10 }
        }

    /** HDR = камера умеет HLG10 (Android 13+) и есть HEVC Main10 кодировщик. */
    fun hdrSupported(ctx: Context, id: String): Boolean {
        if (Build.VERSION.SDK_INT < 33) return false
        val p = mgr(ctx).getCameraCharacteristics(id)
            .get(CameraCharacteristics.REQUEST_AVAILABLE_DYNAMIC_RANGE_PROFILES) ?: return false
        return p.supportedProfiles.contains(DynamicRangeProfiles.HLG10) && hevcMain10Encoder()
    }
}
