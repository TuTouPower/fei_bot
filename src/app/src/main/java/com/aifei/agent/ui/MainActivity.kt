package com.aifei.agent.ui

import android.Manifest
import android.content.Context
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
import com.aifei.agent.agent.AndroidKeystoreSecretStore
import com.aifei.agent.agent.LocalAgentStore
import com.aifei.agent.agent.SecretStore
import com.aifei.agent.agent.StandaloneAgentHost
import com.aifei.agent.databinding.ActivityMainBinding
import com.aifei.agent.net.ReceiverPairing
import com.aifei.agent.service.AccessibilitySelfHeal
import com.aifei.agent.service.AiFeiAccessibilityService
import com.aifei.agent.service.SelfHealAction
import com.aifei.agent.service.SelfHealRetryPolicy
import com.aifei.agent.service.StandbyMode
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
    private val agentStore by lazy {
        val secrets = secretStoreFactory?.invoke(this) ?: AndroidKeystoreSecretStore(this)
        LocalAgentStore(this, secrets)
    }
    private var pairing: ReceiverPairing? = null
    private var localConfigReady = false
    private var localDataError: String? = null
    private var message: String? = null
    private var pendingAutoStandby = false
    private var pendingStandaloneStart = false
    private var pendingGoal: String? = null
    private var awaitingStandby = false

    private val bluetoothConnectPermission = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        val goal = pendingGoal.also { pendingGoal = null } ?: return@registerForActivityResult
        if (granted) {
            launchStandaloneGoal(goal)
        } else {
            showMessage("未授予蓝牙连接权限（附近设备），请在系统设置中授权后再执行需要外设的任务")
        }
    }

    private val importFile = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) importPairing(uri)
    }
    private val notificationPermission = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (!granted) {
            pendingAutoStandby = false
            pendingStandaloneStart = false
            showMessage("请允许通知，以便在任何界面暂停或停止待命。")
        } else if (pendingAutoStandby) {
            pendingAutoStandby = false
            autoStandby()
        } else if (pendingStandaloneStart) {
            pendingStandaloneStart = false
            startStandaloneStandby()
        } else {
            startSharing()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        StandaloneAgentHost.ensureInitialized()
        binding = ActivityMainBinding.inflate(layoutInflater)
        binding.root.applyEdgeToEdgeInsets()
        setContentView(binding.root)

        reloadLocalSettings()
        binding.btnImport.setOnClickListener { importFile.launch(arrayOf("*/*")) }
        binding.btnAgentSettings.setOnClickListener {
            startActivity(Intent(this, AgentSettingsActivity::class.java))
        }
        binding.btnAccessibility.setOnClickListener {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }
        binding.btnStandaloneStandby.setOnClickListener {
            val state = AiFeiAccessibilityService.state.value
            if (state.standbyMode == StandbyMode.STANDALONE) {
                StandaloneAgentHost.hardStop()
                AiFeiAccessibilityService.instance?.stopSharing("已停止独立待命")
            } else {
                startStandaloneStandby()
            }
        }
        binding.btnRunGoal.setOnClickListener {
            val goal = binding.etQuickGoal.text?.toString()?.trim().orEmpty()
            if (goal.isEmpty()) {
                showMessage("请输入要执行的任务内容")
                return@setOnClickListener
            }
            val cfg = runCatching { agentStore.loadConfig() }.getOrElse {
                showMessage("无法读取本机配置，请在设置中验证并恢复备份。")
                return@setOnClickListener
            }
            val needsBluetooth = cfg.hidToken.isNotBlank() && !StandaloneAgentHost.peripheralState.value.connected
            if (needsBluetooth && !hasBluetoothConnectPermission()) {
                pendingGoal = goal
                bluetoothConnectPermission.launch(Manifest.permission.BLUETOOTH_CONNECT)
                return@setOnClickListener
            }
            launchStandaloneGoal(goal)
        }
        binding.btnMainHardStop.setOnClickListener {
            StandaloneAgentHost.hardStop()
            showMessage("已触发急停并释放外设")
        }
        binding.btnShare.setOnClickListener {
            if (AiFeiAccessibilityService.state.value.standbyMode == StandbyMode.MAC_SHARE) {
                AiFeiAccessibilityService.instance?.stopSharing()
            } else {
                startSharing()
            }
        }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    AiFeiAccessibilityService.state.collect { state ->
                        render()
                        if (awaitingStandby && state.connected) {
                            awaitingStandby = false
                            autoStandby()
                        }
                    }
                }
                launch {
                    StandaloneAgentHost.peripheralState.collect { render() }
                }
            }
        }
        render()
        handleWakeIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        reloadLocalSettings()
        render()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        reloadLocalSettings()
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
        val localReady = localConfigReady
        val macPairing = pairing
        when {
            service == null -> {
                awaitingStandby = true
                showMessage("正在恢复无障碍服务绑定，就绪后自动进入待命…")
            }
            !localReady && macPairing == null ->
                showMessage("请先在「端侧 Agent 设置」完成本地模型配置（或导入开发调试配对文件）")
            !notificationGranted() -> {
                pendingAutoStandby = true
                notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
            !service.canShowControls() -> showMessage("请在系统通知设置中启用 AI 飞待命通知。")
            localReady -> {
                service.startStandaloneStandby()
                prefs.edit().putInt(SELF_HEAL_ATTEMPTS, 0).apply()
                showMessage(null)
                finish()
            }
            else -> {
                service.startSharing(macPairing!!)
                prefs.edit().putInt(SELF_HEAL_ATTEMPTS, 0).apply()
                showMessage(null)
                finish()
            }
        }
    }

    private fun startStandaloneStandby() {
        val service = AiFeiAccessibilityService.instance ?: run {
            showMessage("请先开启无障碍取屏权限")
            return
        }
        if (!localConfigReady) {
            showMessage("请先在「端侧 Agent 设置」填写多模态模型配置")
            return
        }
        if (!service.canShowControls()) {
            if (!notificationGranted()) {
                pendingStandaloneStart = true
                notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
            } else {
                showMessage("请在系统通知设置中启用 AI 飞待命通知。")
            }
            return
        }
        showMessage(null)
        service.startStandaloneStandby()
    }

    private fun reloadLocalSettings() {
        localDataError = null
        localConfigReady = runCatching { agentStore.loadConfig().isStandaloneReady() }.getOrElse {
            localDataError = "无法读取本机配置，请在设置中验证并恢复备份。"
            false
        }
        pairing = runCatching { agentStore.loadPairing()?.let(ReceiverPairing::fromJson) }.getOrElse {
            if (localDataError == null) localDataError = "无法读取调试配对，请重新导入有效配对文件。"
            null
        }
    }

    private fun notificationGranted(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    private fun importPairing(uri: Uri) {
        lifecycleScope.launch {
            try {
                val config = withContext(Dispatchers.IO) {
                    val content = contentResolver.openInputStream(uri)?.source()?.buffer()?.use {
                        require(!it.request(8193))
                        it.readUtf8()
                    } ?: error("无法读取配对文件")
                    agentStore.savePairing(content)
                }
                pairing = config
                localDataError = null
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
            if (!notificationGranted()) {
                notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
            } else {
                showMessage("请在系统通知设置中启用 AI 飞的画面共享通知。")
            }
            return
        }
        showMessage(null)
        service.startSharing(config)
    }

    private fun hasBluetoothConnectPermission(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
            checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED

    private fun launchStandaloneGoal(goal: String) {
        StandaloneAgentHost.startGoal(this, goal, agentStore) { statusMsg ->
            runOnUiThread { showMessage(statusMsg) }
        }
    }

    private fun showMessage(text: String?) {
        message = text
        render()
    }

    private fun render() {
        val state = AiFeiAccessibilityService.state.value
        val localReady = localConfigReady
        val peripheral = StandaloneAgentHost.peripheralState.value
        val receiver = pairing?.url

        binding.tvStandaloneSummary.text = buildString {
            append(if (localReady) "独立模式：本地模型已配置" else "独立模式：待配置本地模型")
            append(" ｜ ")
            append(peripheral.linkSummary)
            append(" ｜ 按需取屏次数：").append(state.onDemandCaptures)
        }
        binding.btnStandaloneStandby.isEnabled = state.connected && localReady
        binding.btnStandaloneStandby.text = if (state.standbyMode == StandbyMode.STANDALONE) {
            "停止独立待命"
        } else {
            getString(R.string.start_standalone_standby)
        }
        binding.btnRunGoal.isEnabled = state.connected && localReady
        binding.tvReceiver.text = if (receiver == null) "未导入电脑调试配对文件（日常独立模式不需要）" else
            "调试接收端 ${receiver.host}:${receiver.port}"
        binding.btnImport.isEnabled = !state.sharing
        binding.btnAccessibility.isEnabled = !state.connected
        binding.btnAccessibility.text = if (state.connected) "取屏权限已开启" else getString(R.string.enable_capture)
        binding.btnShare.isEnabled = state.connected && pairing != null
        binding.btnShare.text = if (state.standbyMode == StandbyMode.MAC_SHARE) "停止共享" else getString(R.string.start_sharing)
        binding.tvStatus.text = message ?: localDataError ?: state.message
        val detail = if (message == null) state.detail else null
        binding.tvDetail.text = detail
        binding.tvDetail.visibility = if (detail.isNullOrBlank()) View.GONE else View.VISIBLE
    }

    companion object {
        private const val SELF_HEAL_ATTEMPTS = "self_heal_attempts"
        private const val SELF_HEAL_LAST_MS = "self_heal_last_ms"
        internal var secretStoreFactory: ((Context) -> SecretStore)? = null
    }
}
