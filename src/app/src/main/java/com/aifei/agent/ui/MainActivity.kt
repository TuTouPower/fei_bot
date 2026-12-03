package com.aifei.agent.ui

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.provider.Settings
import android.view.View
import android.widget.ScrollView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.aifei.agent.R
import com.aifei.agent.agent.AgentConfig
import com.aifei.agent.agent.AndroidKeystoreSecretStore
import com.aifei.agent.agent.LocalAgentStore
import com.aifei.agent.agent.PeripheralStatusSnapshot
import com.aifei.agent.agent.SecretStore
import com.aifei.agent.agent.StandaloneAgentHost
import com.aifei.agent.agent.TaskRecord
import com.aifei.agent.agent.TaskSummaryFormatter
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
    private var loadedConfig: AgentConfig? = null
    private var latestTaskRecord: TaskRecord? = null
    private var localConfigReady = false
    private var localDataError: String? = null
    private var message: String? = null
    private var pendingAutoStandby = false
    private var pendingStandaloneStart = false
    private var pendingNotificationCheck = false
    private var pendingBluetoothReconnect = false
    private var pendingGoal: String? = null
    private var awaitingStandby = false
    private var checkupExpanded = false
    private var highlightedCheckupId: String? = null
    private var ttsProbe: TtsHealthProbe? = null
    private var activityDestroyed = false

    private val bluetoothConnectPermission = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (activityDestroyed || isDestroyed) return@registerForActivityResult
        val goal = pendingGoal.also { pendingGoal = null }
        val reconnect = pendingBluetoothReconnect.also { pendingBluetoothReconnect = false }
        if (granted) {
            if (highlightedCheckupId == "bluetooth_permission") highlightedCheckupId = null
            when {
                goal != null -> launchStandaloneGoal(goal)
                reconnect -> reconnectPeripheralAsync()
                else -> showMessage("已授予蓝牙附近设备权限")
            }
        } else {
            spotlightItem("bluetooth_permission")
            val permanentlyDenied = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                !shouldShowRequestPermissionRationale(Manifest.permission.BLUETOOTH_CONNECT)
            if (permanentlyDenied) {
                showMessage("蓝牙附近设备权限已被永久拒绝，正打开应用权限设置…")
                launchSettingsWithFallback(
                    ReadinessNavigator.buildBluetoothPermissionSettingsIntents(packageName),
                    "无法直达应用权限设置，请在系统设置 → 应用 → AI 飞 中授予附近设备权限。",
                )
            } else {
                showMessage("未授予蓝牙连接权限（附近设备），请在系统设置中授权后再执行需要外设的任务")
            }
        }
    }

    private val importFile = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) importPairing(uri)
    }
    private val notificationPermission = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (activityDestroyed || isDestroyed) return@registerForActivityResult
        val onlyCheck = pendingNotificationCheck.also { pendingNotificationCheck = false }
        if (!granted) {
            pendingAutoStandby = false
            pendingStandaloneStart = false
            spotlightItem("notifications")
            val permanentlyDenied = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                !shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS)
            if (permanentlyDenied) {
                showMessage("通知权限已被永久拒绝，正打开通知设置…")
                launchSettingsWithFallback(
                    ReadinessNavigator.buildNotificationSettingsIntents(packageName),
                    "无法直达通知设置，已打开应用或系统设置。",
                )
            } else {
                showMessage("请允许通知，以便在任何界面暂停或停止待命。")
            }
        } else if (onlyCheck) {
            if (highlightedCheckupId == "notifications") highlightedCheckupId = null
            showMessage("已允许待命控制通知权限")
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
        ttsProbe = (ttsProbeFactory ?: { ctx, cb -> AndroidTtsHealthProbe(ctx, cb) })(
            this
        ) { render() }

        reloadLocalSettings()
        binding.btnRunCheckup.setOnClickListener { runOneTapCheckup() }
        binding.btnImport.setOnClickListener { importFile.launch(arrayOf("*/*")) }
        binding.btnAgentSettings.setOnClickListener {
            startActivity(Intent(this, AgentSettingsActivity::class.java))
        }
        binding.btnAccessibility.setOnClickListener {
            launchSettingsWithFallback(
                ReadinessNavigator.buildAccessibilitySettingsIntents(packageName),
                "未找到无障碍设置页面，已改为打开系统设置。",
            )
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
        binding.btnRunGoal.setOnClickListener { handleRunGoalClick() }
        binding.btnMainHardStop.setOnClickListener {
            StandaloneAgentHost.hardStop()
            showMessage("已触发急停并释放外设")
        }
        binding.btnCopyLatestTask.setOnClickListener { copyLatestTaskToClipboard() }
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
                launch {
                    StandaloneAgentHost.recordVersion.collect {
                        reloadLocalSettings()
                        render()
                    }
                }
            }
        }
        render()
        handleWakeIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        reloadLocalSettings()
        val report = evaluateCurrentReport()
        val resolvedHighlight = highlightedCheckupId?.let { id ->
            report.items.firstOrNull { it.id == id }?.ready == true
        } == true
        if (resolvedHighlight) {
            highlightedCheckupId = null
            message = null
        } else if (message != null && report.allReady) {
            message = null
        }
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
                if (!attemptAccessibilityRebind(
                        component = component,
                        launchSettingsOnFailure = false,
                        limitMessage = "无障碍自愈重试已达上限，请在系统设置中手动开启服务",
                    )
                ) {
                    return
                }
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

    override fun onDestroy() {
        activityDestroyed = true
        ttsProbe?.shutdown()
        ttsProbe = null
        super.onDestroy()
    }

    private fun startStandaloneStandby() {
        val blocker = evaluateCurrentReport().firstBlockerForLaunch(requireBluetoothForGoal = false)
        if (blocker != null) {
            if (blocker.id == "notifications" &&
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                !notificationGranted()
            ) {
                spotlightItem(blocker.id)
                pendingStandaloneStart = true
                notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
                return
            }
            guideBlockedLaunch("待命", blocker)
            return
        }
        val service = AiFeiAccessibilityService.instance ?: run {
            spotlightItem("accessibility")
            showMessage("请先开启无障碍取屏权限")
            return
        }
        highlightedCheckupId = null
        showMessage(null)
        service.startStandaloneStandby()
    }

    private fun handleRunGoalClick() {
        val goal = binding.etQuickGoal.text?.toString()?.trim().orEmpty()
        if (goal.isEmpty()) {
            showMessage("请输入要执行的任务内容")
            return
        }
        reloadLocalSettings()
        val requireBt = loadedConfig?.hidToken?.isNotBlank() == true &&
            !StandaloneAgentHost.peripheralState.value.connected
        val blocker = evaluateCurrentReport().firstBlockerForLaunch(requireBluetoothForGoal = requireBt)
        if (blocker != null) {
            if (blocker.id == "bluetooth_permission" && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                spotlightItem(blocker.id)
                pendingGoal = goal
                bluetoothConnectPermission.launch(Manifest.permission.BLUETOOTH_CONNECT)
                return
            }
            guideBlockedLaunch("任务", blocker)
            return
        }
        launchStandaloneGoal(goal)
    }

    private fun reloadLocalSettings() {
        localDataError = null
        val snapshotResult = runCatching { agentStore.loadSnapshot() }
        val snapshot = snapshotResult.getOrNull()
        loadedConfig = snapshot?.config
        localConfigReady = snapshot?.config?.isStandaloneReady() == true
        if (snapshotResult.isFailure) {
            localDataError = "无法读取本机配置，请在设置中验证并恢复备份。"
            pairing = null
            latestTaskRecord = null
            return
        }
        pairing = runCatching { snapshot?.pairing?.let(ReceiverPairing::fromJson) }.getOrElse {
            localDataError = "无法读取调试配对，请重新导入有效配对文件。"
            null
        }
        latestTaskRecord = snapshot?.records?.maxByOrNull { it.createdAtMs }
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
        highlightedCheckupId = null
        showMessage(null)
        StandaloneAgentHost.startGoal(this, goal, agentStore) { statusMsg ->
            runOnUiThread { showMessage(statusMsg) }
        }
    }

    private fun showMessage(text: String?) {
        if (activityDestroyed || isDestroyed) return
        message = text
        render()
    }

    private fun render() {
        if (activityDestroyed || isDestroyed) return
        val state = AiFeiAccessibilityService.state.value
        val localReady = localConfigReady
        val peripheral = StandaloneAgentHost.peripheralState.value
        val receiver = pairing?.url
        val report = evaluateCurrentReport(state, peripheral)

        binding.tvReadinessHeader.text = report.overallSummary
        renderFourLights(report)

        val showCheckup = checkupExpanded || !report.allReady || highlightedCheckupId != null
        binding.cardCheckupList.visibility = if (showCheckup) View.VISIBLE else View.GONE
        if (showCheckup) {
            binding.tvCheckupSubheader.text = if (report.allReady) {
                "全部核心就绪项目已确认（可直接试播离线中文语音）"
            } else {
                "以下异常项已自动置顶，点击右侧按钮直接修复："
            }
            ReadinessRenderer.renderCheckupItems(
                context = this,
                container = binding.llCheckupItems,
                items = report.items,
                highlightedItemId = highlightedCheckupId,
                onFixClick = ::executeQuickFix,
            )
        }

        binding.tvStandaloneSummary.text = buildString {
            append(if (localReady) "独立模式：本地模型已配置" else "独立模式：待配置本地模型")
            append(" ｜ ")
            append(peripheral.linkSummary)
            append(" ｜ 按需取屏次数：").append(state.onDemandCaptures)
        }
        binding.btnStandaloneStandby.isEnabled = true
        binding.btnStandaloneStandby.text = if (state.standbyMode == StandbyMode.STANDALONE) {
            "停止独立待命"
        } else {
            getString(R.string.start_standalone_standby)
        }
        binding.btnRunGoal.isEnabled = true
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
        renderLatestTask(latestTaskRecord)
    }

    private fun renderLatestTask(record: TaskRecord?) {
        if (record == null) {
            binding.cardLatestTask.visibility = View.GONE
            return
        }
        binding.cardLatestTask.visibility = View.VISIBLE
        binding.tvLatestTaskMeta.text = TaskSummaryFormatter.formatMeta(record)
        binding.tvLatestTaskReply.text = TaskSummaryFormatter.formatReply(record)
        binding.tvLatestTaskNotes.text = TaskSummaryFormatter.formatNotesSection(record)
    }

    private fun copyLatestTaskToClipboard() {
        val record = latestTaskRecord ?: return
        val copied = runCatching {
            val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                ?: error("剪贴板服务不可用")
            clipboard.setPrimaryClip(
                ClipData.newPlainText("aifei_task_summary", TaskSummaryFormatter.formatForCopy(record))
            )
        }
        if (copied.isSuccess) {
            showMessage("已复制最近任务结果与小账本摘录")
        } else {
            showMessage("复制失败：无法写入系统剪贴板")
        }
    }

    private fun evaluateCurrentReport(
        serviceState: com.aifei.agent.service.SharingState = AiFeiAccessibilityService.state.value,
        peripheral: com.aifei.agent.agent.PeripheralStatusSnapshot = StandaloneAgentHost.peripheralState.value,
    ): CheckupReport {
        val probe = ttsProbe ?: DisabledTtsHealthProbe
        val input = ReadinessCollector.collect(
            context = this,
            serviceState = serviceState,
            peripheral = peripheral,
            config = loadedConfig,
            localDataError = localDataError,
            ttsProbe = probe,
        )
        return ReadinessDiagnostics.evaluate(input)
    }

    private fun renderFourLights(report: CheckupReport) {
        val tiles = listOf(
            Triple(ReadinessLightId.SCREEN_AND_NOTIFICATION, binding.cardLightScreen,
                Triple(binding.tvLightScreenTitle, binding.tvLightScreenBadge, binding.tvLightScreenDetail)),
            Triple(ReadinessLightId.BLUETOOTH_PERIPHERAL, binding.cardLightPeripheral,
                Triple(binding.tvLightPeripheralTitle, binding.tvLightPeripheralBadge, binding.tvLightPeripheralDetail)),
            Triple(ReadinessLightId.VOICE_WAKE_AND_TTS, binding.cardLightVoice,
                Triple(binding.tvLightVoiceTitle, binding.tvLightVoiceBadge, binding.tvLightVoiceDetail)),
            Triple(ReadinessLightId.MODEL_API, binding.cardLightModel,
                Triple(binding.tvLightModelTitle, binding.tvLightModelBadge, binding.tvLightModelDetail)),
        )
        val highlightedLight = report.items.firstOrNull { it.id == highlightedCheckupId }?.light
        for ((id, card, views) in tiles) {
            val lightState = report.light(id)
            ReadinessRenderer.bindLightTile(
                context = this,
                card = card,
                titleView = views.first,
                badgeView = views.second,
                detailView = views.third,
                state = lightState,
                highlighted = id == highlightedLight,
                onClick = { spotlightItem(lightState.focusItemId) },
            )
        }
    }

    private fun runOneTapCheckup() {
        reloadLocalSettings()
        checkupExpanded = true
        val report = evaluateCurrentReport()
        highlightedCheckupId = report.items.firstOrNull { !it.ready }?.id
        showMessage(report.overallSummary)
        focusCheckupCard()
    }

    private fun guideBlockedLaunch(actionName: String, blocker: CheckupItem) {
        spotlightItem(blocker.id)
        val suffix = if (blocker.fixLabel.isNotBlank()) "，请点击上方「${blocker.fixLabel}」" else ""
        showMessage("${actionName}受阻【${blocker.light.title}】：${blocker.reason}$suffix")
    }

    private fun spotlightItem(itemId: String?) {
        checkupExpanded = true
        highlightedCheckupId = itemId
        render()
        focusCheckupCard()
    }

    private fun focusCheckupCard() {
        val scroll = binding.root as? ScrollView ?: return
        binding.cardCheckupList.post {
            if (!activityDestroyed && !isDestroyed) {
                scroll.requestChildFocus(binding.cardCheckupList, binding.cardCheckupList)
            }
        }
    }

    private fun executeQuickFix(item: CheckupItem) {
        when (item.fixAction) {
            QuickFixAction.NONE -> Unit
            QuickFixAction.SELF_HEAL_ACCESSIBILITY -> selfHealAccessibility()
            QuickFixAction.OPEN_ACCESSIBILITY_SETTINGS -> launchSettingsWithFallback(
                ReadinessNavigator.buildAccessibilitySettingsIntents(packageName),
                "无法直达无障碍页面，已打开系统设置。",
            )
            QuickFixAction.REQUEST_NOTIFICATION_PERMISSION -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !notificationGranted()) {
                    pendingNotificationCheck = true
                    notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
                } else {
                    launchSettingsWithFallback(
                        ReadinessNavigator.buildNotificationSettingsIntents(packageName),
                        "无法直达通知设置，已打开应用或系统设置。",
                    )
                }
            }
            QuickFixAction.OPEN_NOTIFICATION_SETTINGS -> launchSettingsWithFallback(
                ReadinessNavigator.buildNotificationSettingsIntents(packageName),
                "无法直达通知设置，已打开应用或系统设置。",
            )
            QuickFixAction.REQUEST_BLUETOOTH_PERMISSION -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !hasBluetoothConnectPermission()) {
                    pendingBluetoothReconnect = true
                    bluetoothConnectPermission.launch(Manifest.permission.BLUETOOTH_CONNECT)
                } else {
                    reconnectPeripheralAsync()
                }
            }
            QuickFixAction.RECONNECT_PERIPHERAL -> reconnectPeripheralAsync()
            QuickFixAction.OPEN_BLUETOOTH_SETTINGS -> launchSettingsWithFallback(
                ReadinessNavigator.buildBluetoothSettingsIntents(packageName),
                "无法直达蓝牙设置，已打开系统设置，请配对 AI Fei Bluetooth HID。",
            )
            QuickFixAction.TEST_OFFLINE_TTS -> {
                showMessage("正在试播离线中文语音…")
                ttsProbe?.speakTestPhrase(
                    text = "离线中文语音播报正常",
                    onDone = { showMessage("离线中文语音试播完成") },
                    onError = { err -> showMessage("离线语音试播失败：$err") },
                )
            }
            QuickFixAction.OPEN_TTS_SETTINGS -> launchSettingsWithFallback(
                ReadinessNavigator.buildTtsSettingsIntents(packageName),
                "当前系统未提供独立语音设置页，请在系统设置中搜索「文字转语音」。",
            )
            QuickFixAction.OPEN_AGENT_SETTINGS,
            QuickFixAction.RESTORE_BACKUP_IN_SETTINGS -> {
                startActivity(
                    Intent(this, AgentSettingsActivity::class.java).apply {
                        item.focusSection?.let { putExtra(AgentSettingsActivity.EXTRA_FOCUS_SECTION, it) }
                    }
                )
            }
        }
    }

    private fun selfHealAccessibility() {
        val component = AccessibilitySelfHeal.componentName(this)
        if (attemptAccessibilityRebind(
                component = component,
                launchSettingsOnFailure = true,
                limitMessage = "无障碍自愈重试已达上限，正引导前往系统设置手动开启",
            )
        ) {
            showMessage("已触发无障碍服务重绑自愈，等待系统重新连接…")
        }
    }

    private fun attemptAccessibilityRebind(
        component: String,
        launchSettingsOnFailure: Boolean,
        limitMessage: String,
    ): Boolean {
        val attempts = prefs.getInt(SELF_HEAL_ATTEMPTS, 0)
        val lastMs = prefs.getLong(SELF_HEAL_LAST_MS, 0L)
        val nowMs = SystemClock.elapsedRealtime()
        if (!SelfHealRetryPolicy.allow(attempts, nowMs - lastMs)) {
            showMessage(limitMessage)
            if (launchSettingsOnFailure) {
                launchSettingsWithFallback(
                    ReadinessNavigator.buildAccessibilitySettingsIntents(packageName),
                    "无法直达无障碍页面，已打开系统设置。",
                )
            }
            return false
        }
        val rebound = runCatching {
            (accessibilityRebindRunner ?: AccessibilitySelfHeal::applyRebind)(this, component)
        }
        if (rebound.isFailure) {
            showMessage("无障碍一键自愈受系统限制，正引导前往无障碍设置手动开启")
            if (launchSettingsOnFailure) {
                launchSettingsWithFallback(
                    ReadinessNavigator.buildAccessibilitySettingsIntents(packageName),
                    "无法直达无障碍页面，已打开系统设置。",
                )
            }
            return false
        }
        prefs.edit()
            .putInt(SELF_HEAL_ATTEMPTS, attempts + 1)
            .putLong(SELF_HEAL_LAST_MS, nowMs)
            .apply()
        return true
    }

    private fun reconnectPeripheralAsync() {
        reloadLocalSettings()
        val token = loadedConfig?.hidToken?.trim().orEmpty()
        if (token.isEmpty()) {
            spotlightItem("peripheral_link")
            showMessage("尚未填写外设鉴权口令，请先到设置页填写 HID Token")
            return
        }
        showMessage("正在连接外设并核对配对状态…")
        lifecycleScope.launch {
            val reconnect = peripheralReconnectRunner
                ?: { ctx, tok -> StandaloneAgentHost.connectPeripheral(ctx, tok) }
            val snap = withContext(Dispatchers.IO) {
                reconnect(applicationContext, token)
            }
            showMessage(snap.lastError ?: snap.linkSummary)
        }
    }

    private fun launchSettingsWithFallback(candidates: List<Intent>, fallbackHint: String) {
        val hint = ReadinessNavigator.launchWithFallback(this, candidates, fallbackHint)
        if (hint != null) showMessage(hint)
    }

    internal fun highlightedCheckupItemId(): String? = highlightedCheckupId

    companion object {
        private const val SELF_HEAL_ATTEMPTS = "self_heal_attempts"
        private const val SELF_HEAL_LAST_MS = "self_heal_last_ms"
        internal var secretStoreFactory: ((Context) -> SecretStore)? = null
        internal var ttsProbeFactory: ((Context, () -> Unit) -> TtsHealthProbe)? = null
        internal var accessibilityRebindRunner: ((Context, String) -> Unit)? = null
        internal var peripheralReconnectRunner: (suspend (Context, String) -> PeripheralStatusSnapshot)? = null
    }
}
