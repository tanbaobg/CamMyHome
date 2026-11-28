package com.yooseelite.app

import android.Manifest
import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.Bundle
import android.view.MotionEvent
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import com.yooseelite.app.databinding.ActivityMainBinding
import org.videolan.libvlc.LibVLC
import org.videolan.libvlc.Media
import org.videolan.libvlc.MediaPlayer
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.Executors

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var config: CameraConfig
    private val intercom = YooseeIntercomClient()
    private val ptzClient = OnvifPtzClient()

    private var libVlc: LibVLC? = null
    private var mediaPlayer: MediaPlayer? = null
    private var isMuted = false
    private var isSirenOn = false
    private var isLightOn = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        config = CameraConfig(this)
        initVlc()
        setupControls()
        renderPresets()

        if (config.isConfigured()) {
            playStream()
        } else {
            binding.progressLoading.visibility = View.GONE
            binding.tvStatus.text = "Chưa cấu hình"
            showSettingsDialog()
        }
    }

    private fun initVlc() {
        val args = arrayListOf(
            "--rtsp-udp",
            "--network-caching=300",
            "--live-caching=300",
            "--no-drop-late-frames",
            "--no-skip-frames"
        )
        libVlc = LibVLC(this, args)
        mediaPlayer = MediaPlayer(libVlc).apply {
            attachViews(binding.vlcVideoLayout, null, false, false)
            setEventListener { event ->
                runOnUiThread {
                    when (event.type) {
                        MediaPlayer.Event.Playing -> {
                            binding.progressLoading.visibility = View.GONE
                            binding.tvStatus.text = "Đang phát"
                            binding.tvStatus.setTextColor(getColor(R.color.accent_green))
                        }
                        MediaPlayer.Event.Buffering -> {
                            if (event.buffering >= 100f) {
                                binding.progressLoading.visibility = View.GONE
                            }
                        }
                        MediaPlayer.Event.EncounteredError -> {
                            binding.progressLoading.visibility = View.GONE
                            binding.tvStatus.text = "Lỗi kết nối"
                            binding.tvStatus.setTextColor(getColor(R.color.accent_red))
                        }
                    }
                }
            }
        }
    }

    private fun playStream() {
        if (!config.isConfigured()) {
            showSettingsDialog()
            return
        }
        val player = mediaPlayer ?: return
        binding.progressLoading.visibility = View.VISIBLE
        binding.tvStatus.text = "Đang kết nối..."
        binding.tvStatus.setTextColor(getColor(R.color.accent_amber))
        binding.btnQuality.text = if (config.isHd) "HD" else "SD"

        val media = Media(libVlc, Uri.parse(config.getRtspUrl())).apply {
            setHWDecoderEnabled(true, false)
            addOption(":network-caching=300")
            addOption(":clock-jitter=0")
        }
        player.media = media
        media.release()
        player.play()
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun setupControls() {
        binding.btnSettings.setOnClickListener { showSettingsDialog() }
        binding.btnSettings.setOnLongClickListener {
            shareConfigCode()
            true
        }

        binding.btnQuality.setOnClickListener {
            config.isHd = !config.isHd
            playStream()
        }

        binding.btnMute.setOnClickListener {
            isMuted = !isMuted
            mediaPlayer?.volume = if (isMuted) 0 else 100
            binding.btnMute.text = if (isMuted) "🔇" else "🔊"
        }

        binding.btnLensAll.setOnClickListener { selectLens(0) }
        binding.btnLens1.setOnClickListener { selectLens(1) }
        binding.btnLens2.setOnClickListener { selectLens(2) }
        binding.btnLens3.setOnClickListener { selectLens(3) }

        setupPtzHold(binding.btnPtzUp, 0f, 0.5f)
        setupPtzHold(binding.btnPtzDown, 0f, -0.5f)
        setupPtzHold(binding.btnPtzLeft, -0.5f, 0f)
        setupPtzHold(binding.btnPtzRight, 0.5f, 0f)
        binding.btnPtzStop.setOnClickListener {
            ptzClient.stop(config.ip, config.onvifPort, config.username, config.password) { ok, msg ->
                if (!ok) runOnUiThread { toast(msg) }
            }
        }

        binding.btnTalk.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    if (!config.isConfigured()) {
                        toast("Chưa cấu hình camera")
                        return@setOnTouchListener true
                    }
                    if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)
                        != PackageManager.PERMISSION_GRANTED
                    ) {
                        ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.RECORD_AUDIO), 101)
                        return@setOnTouchListener true
                    }
                    if (isSirenOn) {
                        isSirenOn = false
                        binding.btnSiren.text = "🚨 Còi hú"
                    }
                    binding.btnTalk.text = "🔴 ĐANG NÓI..."
                    intercom.startMicTalk(config.ip, config.rtspPort) { msg ->
                        runOnUiThread { binding.tvStatus.text = msg }
                    }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    intercom.stop()
                    binding.btnTalk.text = "🎙️ GIỮ ĐỂ NÓI"
                    binding.tvStatus.text = "Đang phát"
                    true
                }
                else -> false
            }
        }

        binding.btnSiren.setOnClickListener {
            if (!config.isConfigured()) {
                toast("Chưa cấu hình camera")
                return@setOnClickListener
            }
            isSirenOn = !isSirenOn
            if (isSirenOn) {
                binding.btnSiren.text = "🔇 Tắt còi"
                intercom.startSiren(config.ip, config.rtspPort) { msg ->
                    runOnUiThread { binding.tvStatus.text = msg }
                }
            } else {
                intercom.stop()
                binding.btnSiren.text = "🚨 Còi hú"
                binding.tvStatus.text = "Đang phát"
            }
        }

        binding.btnLight.setOnClickListener {
            isLightOn = !isLightOn
            val cmd = if (isLightOn) "tt:Wiper|On" else "tt:Wiper|Off"
            binding.btnLight.text = if (isLightOn) "💡 Đèn: BẬT" else "💡 Đèn"
            ptzClient.sendAuxCommand(config.ip, config.onvifPort, config.username, config.password, cmd) { ok, msg ->
                if (!ok) runOnUiThread { toast(msg) }
            }
        }

        binding.btnAddPreset.setOnClickListener { showAddPresetDialog() }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun setupPtzHold(btn: Button, x: Float, y: Float) {
        btn.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    ptzClient.move(config.ip, config.onvifPort, config.username, config.password, x, y) { ok, msg ->
                        if (!ok) runOnUiThread { toast(msg) }
                    }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    ptzClient.stop(config.ip, config.onvifPort, config.username, config.password) { _, _ -> }
                    true
                }
                else -> false
            }
        }
    }

    private fun selectLens(lens: Int) {
        val active = getColor(R.color.accent_blue)
        val idle = 0xFF334155.toInt()
        binding.btnLensAll.setBackgroundColor(if (lens == 0) active else idle)
        binding.btnLens1.setBackgroundColor(if (lens == 1) active else idle)
        binding.btnLens2.setBackgroundColor(if (lens == 2) active else idle)
        binding.btnLens3.setBackgroundColor(if (lens == 3) active else idle)

        val v = binding.vlcVideoLayout
        v.post {
            if (lens == 0) {
                v.scaleX = 1f
                v.scaleY = 1f
                v.translationY = 0f
            } else {
                val h = binding.videoContainer.height.toFloat()
                v.scaleX = 3f
                v.scaleY = 3f
                v.translationY = when (lens) {
                    1 -> h
                    2 -> 0f
                    else -> -h
                }
            }
        }
    }

    private fun renderPresets() {
        binding.presetContainer.removeAllViews()
        val presets = config.getPresets()
        presets.forEachIndexed { idx, preset ->
            val btn = Button(this).apply {
                text = "📍 ${preset.name}"
                textSize = 12f
                setTextColor(getColor(R.color.text_primary))
                setBackgroundColor(0xFF334155.toInt())
                val lp = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    resources.displayMetrics.density.times(36).toInt()
                )
                lp.marginEnd = 12
                layoutParams = lp
                setOnClickListener {
                    ptzClient.gotoPreset(config.ip, config.onvifPort, config.username, config.password, preset.id) { ok, msg ->
                        runOnUiThread {
                            toast(if (ok) "Đang xoay tới: ${preset.name}" else msg)
                        }
                    }
                }
                setOnLongClickListener {
                    val list = config.getPresets()
                    list.removeAt(idx)
                    config.savePresets(list)
                    renderPresets()
                    toast("Đã xóa góc: ${preset.name}")
                    true
                }
            }
            binding.presetContainer.addView(btn)
        }
    }

    private fun showAddPresetDialog() {
        val input = EditText(this).apply { hint = "VD: Cổng nhà, Sân trước" }
        AlertDialog.Builder(this)
            .setTitle("Lưu vị trí góc hiện tại")
            .setView(input)
            .setPositiveButton("Lưu") { _, _ ->
                val name = input.text.toString().trim()
                if (name.isNotEmpty()) {
                    val list = config.getPresets()
                    val nextId = ((list.mapNotNull { it.id.toIntOrNull() }.maxOrNull() ?: 0) + 1).toString()
                    list.add(CameraPreset(nextId, name))
                    config.savePresets(list)
                    renderPresets()
                    ptzClient.setPreset(config.ip, config.onvifPort, config.username, config.password, nextId, name) { ok, msg ->
                        runOnUiThread {
                            toast(if (ok) "Đã lưu góc: $name" else "Đã lưu vào máy ($msg)")
                        }
                    }
                }
            }
            .setNegativeButton("Hủy", null)
            .show()
    }

    private fun shareConfigCode() {
        if (!config.isConfigured()) {
            toast("Hãy cấu hình camera trước khi chia sẻ")
            return
        }
        val code = config.exportShareCode()
        val cb = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cb.setPrimaryClip(ClipData.newPlainText("CamShare", code))
        AlertDialog.Builder(this)
            .setTitle("Đã sao chép mã chia sẻ")
            .setMessage("Gửi mã này cho máy phụ (qua Zalo/Tin nhắn). Trên máy phụ mở Yoosee Lite -> Nhập mã chia sẻ -> Dán vào là xem được ngay.")
            .setPositiveButton("Đóng", null)
            .show()
    }

    private fun showSettingsDialog() {
        val view = layoutInflater.inflate(R.layout.dialog_settings, null)
        val etIp = view.findViewById<EditText>(R.id.etIp)
        val etUser = view.findViewById<EditText>(R.id.etUser)
        val etPass = view.findViewById<EditText>(R.id.etPass)
        val etRtsp = view.findViewById<EditText>(R.id.etRtspPort)
        val etOnvif = view.findViewById<EditText>(R.id.etOnvifPort)
        val btnScan = view.findViewById<Button>(R.id.btnScanLan)
        val btnImport = view.findViewById<Button>(R.id.btnImportShare)
        val tvScan = view.findViewById<TextView>(R.id.tvScanResult)

        etIp.setText(config.ip)
        etUser.setText(config.username)
        etPass.setText(config.password)
        etRtsp.setText(config.rtspPort.toString())
        etOnvif.setText(config.onvifPort.toString())

        btnScan.setOnClickListener {
            tvScan.visibility = View.VISIBLE
            tvScan.text = "Đang quét camera trong mạng Wi-Fi..."
            scanLanForCamera(config.rtspPort) { foundIp ->
                runOnUiThread {
                    if (foundIp != null) {
                        etIp.setText(foundIp)
                        tvScan.text = "Tìm thấy camera: $foundIp"
                    } else {
                        tvScan.text = "Không tìm thấy camera mở cổng RTSP trong Wi-Fi này"
                    }
                }
            }
        }

        val dialog = AlertDialog.Builder(this)
            .setTitle("Cấu hình Camera")
            .setView(view)
            .setPositiveButton("Kết nối", null)
            .setNeutralButton("📤 Chia sẻ", null)
            .setNegativeButton("Đóng", null)
            .create()

        btnImport.setOnClickListener {
            val input = EditText(this).apply { hint = "Dán mã CAMSHARE://... vào đây" }
            AlertDialog.Builder(this)
                .setTitle("Nhận chia sẻ từ máy chính")
                .setView(input)
                .setPositiveButton("Áp dụng") { _, _ ->
                    if (config.importShareCode(input.text.toString())) {
                        dialog.dismiss()
                        renderPresets()
                        playStream()
                        toast("Đã nhận cấu hình chia sẻ thành công!")
                    } else {
                        toast("Mã chia sẻ không hợp lệ")
                    }
                }
                .setNegativeButton("Hủy", null)
                .show()
        }

        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                config.ip = etIp.text.toString()
                config.username = etUser.text.toString()
                config.password = etPass.text.toString()
                config.rtspPort = etRtsp.text.toString().toIntOrNull() ?: 554
                config.onvifPort = etOnvif.text.toString().toIntOrNull() ?: 5000
                if (!config.isConfigured()) {
                    toast("Vui lòng nhập IP và Mật khẩu NVR/RTSP")
                } else {
                    dialog.dismiss()
                    playStream()
                }
            }
            dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
                shareConfigCode()
            }
        }
        dialog.show()
    }

    @Suppress("DEPRECATION")
    private fun scanLanForCamera(port: Int, callback: (String?) -> Unit) {
        Thread {
            try {
                val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
                val ipInt = wm.connectionInfo.ipAddress
                val prefix = "${ipInt and 0xff}.${ipInt shr 8 and 0xff}.${ipInt shr 16 and 0xff}."
                val pool = Executors.newFixedThreadPool(48)
                var found: String? = null
                val futures = (1..254).map { i ->
                    pool.submit {
                        if (found != null) return@submit
                        val target = "$prefix$i"
                        try {
                            Socket().use { s ->
                                s.connect(InetSocketAddress(target, port), 250)
                                found = target
                            }
                        } catch (_: Exception) {}
                    }
                }
                futures.forEach { try { it.get() } catch (_: Exception) {} }
                pool.shutdownNow()
                callback(found)
            } catch (_: Exception) {
                callback(null)
            }
        }.start()
    }

    private fun toast(msg: String) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
    }

    override fun onDestroy() {
        super.onDestroy()
        intercom.stop()
        mediaPlayer?.stop()
        mediaPlayer?.detachViews()
        mediaPlayer?.release()
        libVlc?.release()
    }
}
