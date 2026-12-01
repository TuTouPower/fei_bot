package com.aifei.agent.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.usb.UsbManager
import android.net.Uri
import android.nfc.NfcAdapter
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.View
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.aifei.agent.R
import com.aifei.agent.databinding.ActivityMainBinding
import com.aifei.agent.net.ReceiverPairing
import com.aifei.agent.service.AiFeiAccessibilityService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okio.buffer
import okio.source

class MainActivity : AppCompatActivity() {
    private lateinit var binding: ActivityMainBinding
    private val prefs by lazy { getSharedPreferences("screen_receiver", MODE_PRIVATE) }
    private var pairing: ReceiverPairing? = null
    private var message: String? = null
    private var autoSharePending = false

    private val importFile = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) importPairing(uri)
    }
    private val notificationPermission = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) startSharing() else showMessage("请允许通知，以便在任何界面停止共享。")
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        binding.root.applyEdgeToEdgeInsets()
        setContentView(binding.root)

        pairing = prefs.getString("pairing", null)?.let { saved ->
            runCatching { ReceiverPairing.fromJson(saved) }.getOrNull()
        }
        binding.btnImport.setOnClickListener { importFile.launch(arrayOf("*/*")) }
        binding.btnAccessibility.setOnClickListener {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }
        binding.btnShare.setOnClickListener {
            if (AiFeiAccessibilityService.state.value.sharing) {
                AiFeiAccessibilityService.instance?.stopSharing()
            } else {
                startSharing()
            }
        }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                AiFeiAccessibilityService.state.collect {
                    maybeStartAutoShare()
                    render()
                }
            }
        }
        if (savedInstanceState == null) handleLaunchIntent(intent)
        render()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleLaunchIntent(intent)
    }

    private fun handleLaunchIntent(intent: Intent?) {
        val uri = intent?.data
        val accessory = when (intent?.action) {
            NfcAdapter.ACTION_NDEF_DISCOVERED, Intent.ACTION_VIEW ->
                uri?.scheme == "aifei" && uri.host == "wake"
            UsbManager.ACTION_USB_DEVICE_ATTACHED -> true
            else -> false
        }
        if (accessory) {
            autoSharePending = true
            maybeStartAutoShare()
        }
    }

    private fun maybeStartAutoShare() {
        if (!autoSharePending) return
        val state = AiFeiAccessibilityService.state.value
        if (state.sharing) {
            autoSharePending = false
            return
        }
        if (AiFeiAccessibilityService.instance == null) {
            showMessage("等待取屏权限连接后自动开始共享")
            return
        }
        if (pairing == null) {
            showMessage("请先导入 Mac 接收端生成的配对文件")
            return
        }
        autoSharePending = false
        startSharing()
    }

    private fun importPairing(uri: Uri) {
        lifecycleScope.launch {
            try {
                val (json, config) = withContext(Dispatchers.IO) {
                    val content = contentResolver.openInputStream(uri)?.source()?.buffer()?.use {
                        require(!it.request(8193))
                        it.readUtf8()
                    } ?: error("无法读取配对文件")
                    content to ReceiverPairing.fromJson(content)
                }
                prefs.edit().putString("pairing", json).apply()
                pairing = config
                showMessage(null)
                maybeStartAutoShare()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                showMessage("无法导入。请选择 Mac 接收端生成的有效配对文件。")
            }
        }
    }

    private fun startSharing() {
        val service = AiFeiAccessibilityService.instance ?: return
        val config = pairing ?: return
        if (!service.canShowControls()) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
            ) {
                notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
            } else {
                showMessage("请在系统通知设置中启用 AI 飞的画面共享通知。")
            }
            return
        }
        showMessage(null)
        service.startSharing(config)
    }

    private fun showMessage(text: String?) {
        message = text
        render()
    }

    private fun render() {
        val state = AiFeiAccessibilityService.state.value
        val receiver = pairing?.url
        binding.tvReceiver.text = if (receiver == null) "尚未配对 Mac" else
            "接收端 ${receiver.host}:${receiver.port}"
        binding.btnImport.isEnabled = !state.sharing
        binding.btnAccessibility.isEnabled = !state.connected
        binding.btnAccessibility.text = if (state.connected) "取屏权限已开启" else getString(R.string.enable_capture)
        binding.btnShare.isEnabled = state.connected && pairing != null
        binding.btnShare.text = if (state.sharing) "停止共享" else getString(R.string.start_sharing)
        binding.tvStatus.text = message ?: state.message
        val detail = if (message == null) state.detail else null
        binding.tvDetail.text = detail
        binding.tvDetail.visibility = if (detail.isNullOrBlank()) View.GONE else View.VISIBLE
    }
}
