package com.example.androidcam

import android.annotation.SuppressLint
import android.content.Context
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.params.DynamicRangeProfiles
import android.hardware.camera2.params.OutputConfiguration
import android.hardware.camera2.params.SessionConfiguration
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.view.Surface
import java.util.concurrent.Executor

/** Camera2: камера -> Surface кодировщика (без превью, чтобы экономить ресурсы). */
class CameraSession(ctx: Context) {
    private val mgr = ctx.getSystemService(Context.CAMERA_SERVICE) as CameraManager
    private val thread = HandlerThread("camera").also { it.start() }
    private val handler = Handler(thread.looper)
    private val executor = Executor { r -> handler.post(r) }
    private var device: CameraDevice? = null
    private var session: CameraCaptureSession? = null

    @SuppressLint("MissingPermission")
    fun start(s: StreamSettings, surface: Surface, fail: (String) -> Unit) {
        mgr.openCamera(s.cameraId, object : CameraDevice.StateCallback() {
            override fun onOpened(cam: CameraDevice) {
                device = cam
                try {
                    createSession(cam, s, surface, fail)
                } catch (e: Exception) {
                    fail("Ошибка камеры: ${e.message}")
                }
            }
            override fun onDisconnected(cam: CameraDevice) {
                cam.close()
                fail("Камера отключена")
            }
            override fun onError(cam: CameraDevice, error: Int) {
                cam.close()
                fail("Ошибка камеры (код $error)")
            }
        }, handler)
    }

    private fun createSession(cam: CameraDevice, s: StreamSettings, surface: Surface, fail: (String) -> Unit) {
        val chars = mgr.getCameraCharacteristics(s.cameraId)
        val out = OutputConfiguration(surface)
        if (s.hdr && Build.VERSION.SDK_INT >= 33) {
            out.setDynamicRangeProfile(DynamicRangeProfiles.HLG10)
        }
        val req = cam.createCaptureRequest(CameraDevice.TEMPLATE_RECORD).apply {
            addTarget(surface)
            set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, CameraUtil.fpsRange(chars, s.fps))
        }.build()

        val cfg = SessionConfiguration(
            SessionConfiguration.SESSION_REGULAR, listOf(out), executor,
            object : CameraCaptureSession.StateCallback() {
                override fun onConfigured(sess: CameraCaptureSession) {
                    session = sess
                    try {
                        sess.setRepeatingRequest(req, null, handler)
                    } catch (e: Exception) {
                        fail("Не удалось запустить камеру: ${e.message}")
                    }
                }
                override fun onConfigureFailed(sess: CameraCaptureSession) {
                    fail("Камера не поддерживает выбранный режим (разрешение / fps / HDR)")
                }
            }
        )
        cam.createCaptureSession(cfg)
    }

    fun stop() {
        try { session?.close() } catch (_: Exception) {}
        try { device?.close() } catch (_: Exception) {}
        session = null
        device = null
    }
}
