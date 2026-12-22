package com.example.androidcam

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.os.Bundle
import android.util.Size
import android.view.View
import android.view.WindowManager
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Spinner
import android.widget.Switch
import android.widget.TextView
import java.net.Inet4Address
import java.net.NetworkInterface

class MainActivity : Activity() {
    private lateinit var s: StreamSettings
    private var cams: List<CamInfo> = emptyList()
    private var sizes: List<Size> = emptyList()
    private var fpsList: List<Int> = emptyList()
    private var ctrl: StreamController? = null
    private var running = false
    private var updating = false

    private lateinit var camSpin: Spinner
    private lateinit var resSpin: Spinner
    private lateinit var fpsSpin: Spinner
    private lateinit var codecSpin: Spinner
    private lateinit var hdrSwitch: Switch
    private lateinit var bitrateBar: SeekBar
    private lateinit var bitrateText: TextView
    private lateinit var audioSwitch: Switch
    private lateinit var portEdit: EditText
    private lateinit var statusText: TextView
    private lateinit var startBtn: Button

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun Spinner.onSelect(f: (Int) -> Unit) {
        onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) {
                if (!updating) f(pos)
            }
            override fun onNothingSelected(p: AdapterView<*>?) {}
        }
    }

    private fun setItems(sp: Spinner, items: List<String>, sel: Int) {
        sp.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, items)
        if (items.isNotEmpty()) sp.setSelection(sel.coerceIn(0, items.size - 1))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        s = StreamSettings.load(this)
        cams = try { CameraUtil.list(this) } catch (e: Exception) { emptyList() }
        if (cams.none { it.id == s.cameraId }) {
            s.cameraId = (cams.firstOrNull { it.label.startsWith("Back") } ?: cams.firstOrNull())?.id ?: ""
        }
        buildUi()
        refreshModes()
    }

    private fun buildUi() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(16))
        }
        fun title(t: String) {
            root.addView(TextView(this).apply {
                text = t
                textSize = 13f
                setPadding(0, dp(12), 0, dp(2))
            })
        }

        title("Камера")
        camSpin = Spinner(this)
        root.addView(camSpin)
        setItems(camSpin, cams.map { it.label }, cams.indexOfFirst { it.id == s.cameraId })
        camSpin.onSelect { pos ->
            s.cameraId = cams[pos].id
            refreshModes()
        }

        title("Разрешение")
        resSpin = Spinner(this)
        root.addView(resSpin)
        resSpin.onSelect { pos ->
            if (pos in sizes.indices) {
                s.width = sizes[pos].width
                s.height = sizes[pos].height
            }
        }

        title("Частота кадров")
        fpsSpin = Spinner(this)
        root.addView(fpsSpin)
        fpsSpin.onSelect { pos -> if (pos in fpsList.indices) s.fps = fpsList[pos] }

        title("Кодек")
        codecSpin = Spinner(this)
        root.addView(codecSpin)
        setItems(codecSpin, listOf("H.264", "HEVC (H.265)"), if (s.hevc) 1 else 0)
        codecSpin.onSelect { pos -> s.hevc = pos == 1 }

        hdrSwitch = Switch(this).apply { text = "HDR (HLG, HEVC 10-bit)" }
        root.addView(hdrSwitch)
        hdrSwitch.setOnCheckedChangeListener { _, checked ->
            if (updating) return@setOnCheckedChangeListener
            s.hdr = checked
            if (checked) {
                s.hevc = true
                codecSpin.setSelection(1)
            }
            codecSpin.isEnabled = !checked && !running
        }

        bitrateText = TextView(this).apply { setPadding(0, dp(12), 0, 0) }
        root.addView(bitrateText)
        bitrateBar = SeekBar(this).apply { max = 59 }
        root.addView(bitrateBar)
        bitrateBar.progress = (s.bitrateMbps - 1).coerceIn(0, 59)
        bitrateText.text = "Битрейт: ${s.bitrateMbps} Мбит/с"
        bitrateBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                s.bitrateMbps = p + 1
                bitrateText.text = "Битрейт: ${s.bitrateMbps} Мбит/с"
            }
            override fun onStartTrackingTouch(sb: SeekBar?) {}
            override fun onStopTrackingTouch(sb: SeekBar?) {}
        })

        audioSwitch = Switch(this).apply {
            text = "Передавать микрофон"
            isChecked = s.audio
            setPadding(0, dp(12), 0, 0)
        }
        root.addView(audioSwitch)
        audioSwitch.setOnCheckedChangeListener { _, c -> s.audio = c }

        title("Порт")
        portEdit = EditText(this).apply {
            setText(s.port.toString())
            inputType = android.text.InputType.TYPE_CLASS_NUMBER
        }
        root.addView(portEdit)

        root.addView(TextView(this).apply {
            val ips = localAddresses()
            text = (if (ips.isEmpty()) "Wi-Fi: нет сети" else ips.joinToString("\n") { "Wi-Fi: $it" }) +
                "\nUSB: на ПК выполните  adb forward tcp:5005 tcp:5005  и в плагине OBS выберите Wi-Fi, IP 127.0.0.1"
            textSize = 12f
            setPadding(0, dp(12), 0, 0)
        })

        statusText = TextView(this).apply {
            text = "Остановлено"
            textSize = 15f
            setPadding(0, dp(16), 0, dp(8))
        }
        root.addView(statusText)

        startBtn = Button(this).apply { text = "Запустить" }
        root.addView(startBtn)
        startBtn.setOnClickListener {
            if (running) stopStreaming() else ensurePermissionsThenStart()
        }

        setContentView(ScrollView(this).apply { addView(root) })
    }

    private fun refreshModes() {
        if (s.cameraId.isEmpty()) return
        updating = true
        try {
            sizes = try { CameraUtil.sizes(this, s.cameraId) } catch (e: Exception) { emptyList() }
            var idx = sizes.indexOfFirst { it.width == s.width && it.height == s.height }
            if (idx < 0) idx = sizes.indexOfFirst { it.width <= 1920 }.coerceAtLeast(0)
            if (sizes.isNotEmpty()) {
                s.width = sizes[idx].width
                s.height = sizes[idx].height
            }
            setItems(resSpin, sizes.map { "${it.width}×${it.height}" }, idx)

            fpsList = try { CameraUtil.fpsOptions(this, s.cameraId) } catch (e: Exception) { listOf(30) }
            if (s.fps !in fpsList) s.fps = if (30 in fpsList) 30 else fpsList.first()
            setItems(fpsSpin, fpsList.map { "$it fps" }, fpsList.indexOf(s.fps))

            val hdrOk = try { CameraUtil.hdrSupported(this, s.cameraId) } catch (e: Exception) { false }
            if (!hdrOk) s.hdr = false
            hdrSwitch.isEnabled = hdrOk && !running
            hdrSwitch.isChecked = s.hdr
            if (s.hdr) s.hevc = true
            codecSpin.setSelection(if (s.hevc) 1 else 0)
            codecSpin.isEnabled = !s.hdr && !running
        } finally {
            updating = false
        }
    }

    private fun setControlsEnabled(on: Boolean) {
        camSpin.isEnabled = on
        resSpin.isEnabled = on
        fpsSpin.isEnabled = on
        codecSpin.isEnabled = on && !s.hdr
        hdrSwitch.isEnabled = on && (try { CameraUtil.hdrSupported(this, s.cameraId) } catch (e: Exception) { false })
        bitrateBar.isEnabled = on
        audioSwitch.isEnabled = on
        portEdit.isEnabled = on
    }

    private fun ensurePermissionsThenStart() {
        val need = mutableListOf<String>()
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            need.add(Manifest.permission.CAMERA)
        }
        if (s.audio && checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            need.add(Manifest.permission.RECORD_AUDIO)
        }
        if (need.isEmpty()) startStreaming() else requestPermissions(need.toTypedArray(), 1)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            statusText.text = "Нет доступа к камере"
            return
        }
        if (s.audio && checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            s.audio = false
            audioSwitch.isChecked = false
        }
        startStreaming()
    }

    private fun startStreaming() {
        s.port = portEdit.text.toString().toIntOrNull() ?: 5005
        s.save(this)
        statusText.text = "Запуск…"
        startBtn.isEnabled = false
        val settings = s.copy()
        Thread {
            val c = StreamController(applicationContext)
            try {
                c.start(
                    settings,
                    fail = { msg -> runOnUiThread { failStreaming(msg) } },
                    onClient = { connected ->
                        runOnUiThread {
                            if (running) {
                                statusText.text = if (connected) "Клиент подключён, идёт трансляция" else "Ожидание подключения…"
                            }
                        }
                    }
                )
                runOnUiThread {
                    ctrl = c
                    running = true
                    startBtn.text = "Остановить"
                    startBtn.isEnabled = true
                    statusText.text = "Ожидание подключения…"
                    setControlsEnabled(false)
                    window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                }
            } catch (e: Exception) {
                try { c.stop() } catch (_: Exception) {}
                runOnUiThread {
                    statusText.text = "Ошибка: ${e.message}"
                    startBtn.isEnabled = true
                }
            }
        }.start()
    }

    private fun failStreaming(msg: String) {
        stopStreaming()
        statusText.text = msg
    }

    private fun stopStreaming() {
        val c = ctrl
        ctrl = null
        running = false
        Thread { try { c?.stop() } catch (_: Exception) {} }.start()
        startBtn.text = "Запустить"
        startBtn.isEnabled = true
        statusText.text = "Остановлено"
        setControlsEnabled(true)
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    // Камера в фоне закрывается системой, поэтому останавливаем трансляцию, когда приложение уходит с экрана.
    override fun onStop() {
        super.onStop()
        if (running) stopStreaming()
    }

    private fun localAddresses(): List<String> = try {
        NetworkInterface.getNetworkInterfaces().toList()
            .filter { it.isUp && !it.isLoopback }
            .flatMap { it.inetAddresses.toList() }
            .filterIsInstance<Inet4Address>()
            .map { it.hostAddress ?: "" }
            .filter { it.isNotEmpty() }
    } catch (e: Exception) {
        emptyList()
    }
}
