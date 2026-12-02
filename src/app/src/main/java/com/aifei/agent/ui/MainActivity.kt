package com.aifei.agent.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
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
import com.aifei.agent.service.AccessibilitySelfHeal
import com.aifei.agent.service.AiFeiAccessibilityService
import com.aifei.agent.service.SelfHealAction
import com.aifei.agent.service.SelfHealRetryPolicy
import com.aifei.agent.service.WakeIntentRouter
import com.aifei.agent.service.WakeTrigger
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
    private var pendingAutoStandby = false
    private var awaitingStandby = false

    private val importFile = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) importPairing(uri)
    }
    private val notificationPermission = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (!granted) {
            pendingAutoStandby = false
            showMessage("请允许通知，以便在任何界面停止共享。")
        } else if (pendingAutoStandby) {
            pendingAutoStandby = false
            autoStandby()
        } else {
            startSharing()
        }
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
        findViewById<View>(R.id.btnAgentSettings).setOnClickListener {
            startActivity(Intent(this, AgentSettingsActivity::class.java))
        }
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
                AiFeiAccessibilityService.state.collect { state ->
                    render()
                    if (awaitingStandby && state.connected) {
                        awaitingStandby = false
                        autoStandby()
                    }
                }
            }
        }
        render()
        handleWakeIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleWakeIntent(intent)
    }

    private fun handleWakeIntent(intent: Intent?) {
        if (WakeIntentRouter.from(intent) == WakeTrigger.NONE) return
        val component = AccessibilitySelfHeal.componentName(this)
        val enabled = Settings.Secure.getString(
            contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        )
        val snapshot = AccessibilitySelfHeal.snapshot(this, enabled)
        val decision = AccessibilitySelfHeal.decide(snapshot, component)
        when (decision.action) {
            SelfHealAction.SHOW_GUIDANCE -> {
                showMessage(decision.reason)
                return
            }
            SelfHealAction.REBIND -> {
                val attempts = prefs.getInt(SELF_HEAL_ATTEMPTS, 0)
                val lastMs = prefs.getLong(SELF_HEAL_LAST_MS, 0L)
                val nowMs = SystemClock.elapsedRealtime()
                if (!SelfHealRetryPolicy.allow(attempts, nowMs - lastMs)) {
                    showMessage("无障碍自愈重试已达上限，请在系统设置中手动开启服务")
                    return
                }
                AccessibilitySelfHeal.applyRebind(this, component)
                prefs.edit()
                    .putInt(SELF_HEAL_ATTEMPTS, attempts + 1)
                    .putLong(SELF_HEAL_LAST_MS, nowMs)
                    .apply()
            }
            SelfHealAction.NONE -> Unit
        }
        autoStandby()
    }

    private fun autoStandby() {
        val service = AiFeiAccessibilityService.instance
        val config = pairing
        when {
            service == null -> {
                awaitingStandby = true
                showMessage("正在恢复无障碍服务绑定，就绪后自动进入待命…")
            }
            config == null -> showMessage("尚未配对 Mac，请先导入配对文件")
            !notificationGranted() -> {
                pendingAutoStandby = true
                notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
            !service.canShowControls() -> showMessage("请在系统通知设置中启用 AI 飞的画面共享通知。")
            else -> {
                service.startSharing(config)
                prefs.edit().putInt(SELF_HEAL_ATTEMPTS, 0).apply()
                showMessage(null)
                finish()
            }
        }
    }

    private fun notificationGranted(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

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

    private companion object {
        const val SELF_HEAL_ATTEMPTS = "self_heal_attempts"
        const val SELF_HEAL_LAST_MS = "self_heal_last_ms"
    }
}
