package com.aifei.agent.agent

import android.content.Context
import android.os.Looper
import android.util.Log
import com.aifei.agent.bridge.BleBridgeSession
import com.aifei.agent.bridge.BleDeviceDiscovery
import com.aifei.agent.bridge.BleGattTransport
import com.aifei.agent.bridge.BleHidClient
import com.aifei.agent.bridge.BleOtaClient
import com.aifei.agent.bridge.BleOtaGatt
import com.aifei.agent.bridge.HidLinkException
import com.aifei.agent.bridge.HidMode
import com.aifei.agent.bridge.OtaImageValidator
import com.aifei.agent.bridge.OtaPhase
import com.aifei.agent.bridge.OtaProtocolParser
import com.aifei.agent.bridge.OtaTransport
import com.aifei.agent.bridge.OtaUpgradeOutcome
import com.aifei.agent.bridge.ValidatedOtaImage
import com.aifei.agent.executor.AndroidBleAbsProbe
import com.aifei.agent.executor.PointerExecutor
import com.aifei.agent.executor.SharedPrefsBlePointerPreferenceStore
import com.aifei.agent.input.TextInputRouter
import com.aifei.agent.service.AccessibilityUiObserver
import com.aifei.agent.service.AiFeiAccessibilityService
import com.aifei.agent.service.CaptureShotResult
import com.aifei.agent.service.OnDemandFrameSource
import com.aifei.agent.voice.FilteredVoiceFeedback
import com.aifei.agent.voice.StandaloneVoiceRuntime
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

internal data class OtaUiState(
    val active: Boolean = false,
    val selectedImage: ValidatedOtaImage? = null,
    val selectedSummary: String = "未选择固件包",
    val phase: OtaPhase? = null,
    val progressPercent: Int = 0,
    val statusMessage: String = "",
    val errorMessage: String? = null,
)

/** 生产入口总装：管理蓝牙执行桥、按需取屏画面源、语音交互、无线固件升级与全局急停。 */
internal object StandaloneAgentHost {
    private const val TAG = "AiFeiStandalone"
    private val lock = Any()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val emergencyExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "aifei-hard-stop").apply { isDaemon = true }
    }
    private val taskRunning = AtomicBoolean(false)
    private val otaRunning = AtomicBoolean(false)
    private val executionLock = Any()
    private val otaCancelled = AtomicBoolean(false)
    private val peripheralFlow = MutableStateFlow(PeripheralStatusSnapshot())
    private val otaFlow = MutableStateFlow(OtaUiState())
    private val recordVersionFlow = MutableStateFlow(0L)
    private val vlmHttpClient: OkHttpClient = VlmClient.defaultHttpClient()

    val peripheralState: StateFlow<PeripheralStatusSnapshot> = peripheralFlow.asStateFlow()
    val otaState: StateFlow<OtaUiState> = otaFlow.asStateFlow()
    val recordVersion: StateFlow<Long> = recordVersionFlow.asStateFlow()

    @Volatile private var otaTransportFactory: ((Context, String) -> OtaTransport)? = null

    @Volatile private var session: BleBridgeSession? = null
    @Volatile private var transport: BleGattTransport? = null
    @Volatile private var clientOverride: BleHidClient? = null
    @Volatile private var pointerExecutor: PointerExecutor? = null
    @Volatile private var textRouter: TextInputRouter? = null
    @Volatile private var voiceRuntime: StandaloneVoiceRuntime? = null
    @Volatile private var voiceStatusListener: ((String) -> Unit)? = null
    @Volatile internal var testVlmHttpClient: OkHttpClient? = null
    @Volatile private var connectedHidToken: String = ""

    internal fun activeHidToken(): String = connectedHidToken

    fun ensureInitialized() {
        synchronized(lock) {
            if (AgentStopHub.isDefaultHid()) {
                AgentStopHub.installHid(object : HidControl {
                    override fun releaseAll() {
                        releasePeripheral()
                    }
                })
            }
            AgentStopHub.installStopListener {
                voiceRuntime?.cancelAll()
            }
        }
    }

    fun connectPeripheral(context: Context, token: String): PeripheralStatusSnapshot {
        val appContext = context.applicationContext
        ensureInitialized()
        val trimmed = token.trim()
        if (trimmed.isEmpty()) {
            return updatePeripheral {
                it.copy(
                    connected = false,
                    linkSummary = "缺少外设鉴权口令",
                    lastError = "请在设置页填写外设鉴权口令（HID Token）",
                )
            }
        }
        return synchronized(lock) {
            closeSessionLocked()
            val newTransport = BleGattTransport(appContext)
            newTransport.onAudioPacket = { packet ->
                voiceRuntime?.onBleAudioPacket(packet)
            }
            val discovery = BleDeviceDiscovery(appContext)
            var created: BleBridgeSession? = null
            val newSession = BleBridgeSession(newTransport, discovery, trimmed) { state ->
                created?.let { handleLinkTransition(it, state) }
            }
            created = newSession
            val connectOutcome = try {
                if (newSession.connect()) null else "请先在系统蓝牙中配对 AI Fei Bluetooth HID 并确保外设上电"
            } catch (e: SecurityException) {
                Log.w(TAG, "connectPeripheral missing bluetooth permission: ${e.message}")
                "缺少蓝牙连接权限，请在系统设置授予附近设备权限"
            } catch (e: HidLinkException) {
                Log.w(TAG, "connectPeripheral link error: ${e.message}")
                "外设鉴权或通信失败：${e.message}"
            } catch (e: Exception) {
                Log.w(TAG, "connectPeripheral failed: ${e.message}")
                "外设连接失败：${e.message}"
            }
            if (connectOutcome != null) {
                newSession.close()
                return@synchronized updatePeripheral {
                    it.copy(
                        connected = false,
                        linkSummary = "未连接到外设",
                        lastError = connectOutcome,
                    )
                }
            }
            connectedHidToken = trimmed
            bindConnectedSessionLocked(appContext, newSession, newTransport)
        }
    }

    fun selectWakeWord(wordId: String): Boolean {
        val client = activeClient() ?: return false
        val ok = runCatching { client.wakeSet(wordId) }.getOrDefault(false)
        if (ok) {
            updatePeripheral { it.copy(activeWakeWord = wordId, lastError = null) }
        } else {
            updatePeripheral { it.copy(lastError = "切换唤醒词失败：$wordId") }
        }
        return ok
    }

    fun startGoal(
        context: Context,
        goal: String,
        store: LocalAgentStore,
        onStatus: (String) -> Unit = {},
    ) {
        val appContext = context.applicationContext
        scope.launch {
            runManagedGoal(
                appContext = appContext,
                goal = goal,
                store = store,
                onStatus = onStatus,
                notifyVoiceFollowUp = true,
                reportTerminalOnStatus = true,
            )
        }
    }

    fun hardStop(): Long {
        ensureInitialized()
        otaCancelled.set(true)
        return AgentStopHub.hardStop()
    }

    fun selectOtaFirmware(fileName: String, input: java.io.InputStream): Result<ValidatedOtaImage> {
        if (otaRunning.get()) {
            return Result.failure(IllegalStateException("无线升级正在进行中，无法更换固件包"))
        }
        return runCatching {
            OtaImageValidator.validate(fileName, input)
        }.onSuccess { image ->
            val verLabel = image.embeddedVersion?.let { "版本 $it ｜ " } ?: ""
            val shaShort = image.sha256Hex.take(12)
            otaFlow.value = OtaUiState(
                active = false,
                selectedImage = image,
                selectedSummary = "已校验：${image.fileName} ｜ ${verLabel}${image.sizeBytes / 1024} KB ｜ SHA-256: $shaShort…",
                statusMessage = "固件镜像校验通过，可开始无线升级。",
                errorMessage = null,
            )
        }.onFailure { err ->
            val msg = err.message ?: "固件校验失败"
            otaFlow.update {
                it.copy(
                    active = false,
                    selectedImage = null,
                    selectedSummary = "校验未通过：$msg",
                    statusMessage = "",
                    errorMessage = msg,
                )
            }
        }
    }

    fun reportOtaSelectionError(reason: String) {
        if (otaRunning.get()) return
        otaFlow.update {
            it.copy(
                active = false,
                selectedImage = null,
                selectedSummary = "校验未通过：$reason",
                statusMessage = "",
                errorMessage = reason,
            )
        }
    }

    fun abortOtaUpgrade() {
        otaCancelled.set(true)
        otaFlow.update { it.copy(statusMessage = "正在中止无线升级…") }
    }

    fun startOtaUpgrade(
        context: Context,
        token: String,
        windowBytes: Int = BleOtaGatt.DEFAULT_WINDOW_BYTES,
        useWriteWithoutResponse: Boolean = true,
    ) {
        val image = otaFlow.value.selectedImage ?: run {
            otaFlow.update { it.copy(errorMessage = "请先选择并校验有效的 ESP32-S3 固件包") }
            return
        }
        val rejection = synchronized(executionLock) {
            when {
                taskRunning.get() -> "当前有任务正在执行，请先停止后再升级固件"
                otaRunning.get() -> ""
                else -> {
                    otaRunning.set(true)
                    null
                }
            }
        }
        if (rejection != null) {
            if (rejection.isNotEmpty()) {
                otaFlow.update { it.copy(errorMessage = rejection) }
            }
            return
        }
        val appContext = context.applicationContext
        val trimmedToken = token.trim().ifEmpty { connectedHidToken }
        otaCancelled.set(false)
        otaFlow.update {
            it.copy(
                active = true,
                phase = OtaPhase.PREPARING,
                progressPercent = 0,
                statusMessage = "准备无线升级…",
                errorMessage = null,
            )
        }
        scope.launch {
            runOtaUpgradeBlocking(
                appContext = appContext,
                token = trimmedToken,
                image = image,
                windowBytes = windowBytes,
                useWriteWithoutResponse = useWriteWithoutResponse,
            )
        }
    }

    internal fun runOtaUpgradeBlocking(
        appContext: Context,
        token: String,
        image: ValidatedOtaImage,
        windowBytes: Int = BleOtaGatt.DEFAULT_WINDOW_BYTES,
        useWriteWithoutResponse: Boolean = true,
    ): OtaUpgradeOutcome {
        return try {
            val startedAtMs = android.os.SystemClock.elapsedRealtime()
            var transferLogged = false
            Log.i(
                TAG,
                "OTA start ver=${image.embeddedVersion ?: "?"} size=${image.sizeBytes} window=$windowBytes writeNoResp=$useWriteWithoutResponse",
            )
            val otaTransport = otaTransportFactory?.invoke(appContext, token)
                ?: createLiveOtaTransport(appContext, token)
            val outcome = BleOtaClient(otaTransport).upgrade(
                image = image,
                windowBytes = windowBytes,
                useWriteWithoutResponse = useWriteWithoutResponse,
                onProgress = { progress ->
                    if (!transferLogged && progress.phase == OtaPhase.REBOOTING) {
                        transferLogged = true
                        val transferMs = android.os.SystemClock.elapsedRealtime() - startedAtMs
                        Log.i(TAG, "OTA transfer+flash complete in ${transferMs}ms")
                    }
                    val pct = if (progress.totalBytes > 0) {
                        (progress.sentBytes * 100L / progress.totalBytes).toInt().coerceIn(0, 100)
                    } else 0
                    otaFlow.update {
                        it.copy(
                            active = true,
                            phase = progress.phase,
                            progressPercent = pct,
                            statusMessage = progress.message,
                            errorMessage = null,
                        )
                    }
                },
                isCancelled = { otaCancelled.get() },
            )
            val elapsedMs = android.os.SystemClock.elapsedRealtime() - startedAtMs
            Log.i(TAG, "OTA finished in ${elapsedMs}ms: $outcome")
            applyOtaOutcome(outcome)
            outcome
        } catch (err: Exception) {
            val reason = err.message ?: err.javaClass.simpleName
            Log.w(TAG, "OTA failed: $reason")
            val outcome = OtaUpgradeOutcome.Failed(reason)
            applyOtaOutcome(outcome)
            outcome
        } finally {
            otaCancelled.set(false)
            synchronized(executionLock) {
                otaRunning.set(false)
            }
        }
    }

    private fun applyOtaOutcome(outcome: OtaUpgradeOutcome) {
        when (outcome) {
            is OtaUpgradeOutcome.Succeeded -> {
                updatePeripheral {
                    it.copy(
                        fwVersion = outcome.after.version,
                        otaSlot = outcome.after.slot,
                        otaState = outcome.after.state,
                        otaRollbackDetected = outcome.after.rollbackDetected,
                        otaLastInvalidSlot = outcome.after.lastInvalidSlot,
                    )
                }
                otaFlow.update {
                    it.copy(
                        active = false,
                        phase = OtaPhase.COMPLETED,
                        progressPercent = 100,
                        statusMessage = "升级成功：已切换至 ${outcome.after.slot}（版本 ${outcome.after.version}）并完成自检。",
                        errorMessage = null,
                    )
                }
            }
            is OtaUpgradeOutcome.RolledBack -> {
                updatePeripheral {
                    it.copy(
                        fwVersion = outcome.after.version,
                        otaSlot = outcome.after.slot,
                        otaState = outcome.after.state,
                        otaRollbackDetected = outcome.after.rollbackDetected,
                        otaLastInvalidSlot = outcome.after.lastInvalidSlot,
                    )
                }
                otaFlow.update {
                    it.copy(
                        active = false,
                        phase = OtaPhase.ROLLED_BACK,
                        progressPercent = 0,
                        statusMessage = outcome.reason,
                        errorMessage = outcome.reason,
                    )
                }
            }
            is OtaUpgradeOutcome.Cancelled -> otaFlow.update {
                it.copy(
                    active = false,
                    phase = OtaPhase.CANCELLED,
                    progressPercent = 0,
                    statusMessage = "已取消无线升级，原分区保持不变。",
                    errorMessage = null,
                )
            }
            is OtaUpgradeOutcome.Failed -> otaFlow.update {
                it.copy(
                    active = false,
                    phase = OtaPhase.FAILED,
                    statusMessage = "升级失败：${outcome.reason}",
                    errorMessage = outcome.reason,
                )
            }
        }
    }

    private fun ensureLivePeripheralControl(appContext: Context, token: String) {
        val current = activeClient()
        if (current != null && current.connected) {
            if (runCatching { current.connect() }.isSuccess) {
                return
            }
        }
        if (token.isNotBlank()) {
            connectPeripheral(appContext, token)
        }
    }

    private fun createLiveOtaTransport(appContext: Context, token: String): OtaTransport {
        ensureLivePeripheralControl(appContext, token)
        return object : OtaTransport {
            override fun isConnected(): Boolean = activeClient()?.connected == true

            override fun maxChunkPayloadBytes(): Int =
                transport?.otaMaxPayloadBytes() ?: BleOtaGatt.MAX_CHUNK_PAYLOAD

            override fun sendControl(command: String): String {
                val client = activeClient() ?: throw HidLinkException("外设未连接")
                if (command.startsWith("ota_begin ")) {
                    transport?.drainOtaNotifications()
                }
                if (command == "ota_end") {
                    val currentSession = session
                    val prevAutoReconnect = currentSession?.autoReconnectEnabled ?: true
                    currentSession?.autoReconnectEnabled = false
                    return try {
                        client.send(command)
                    } catch (error: Exception) {
                        currentSession?.autoReconnectEnabled = prevAutoReconnect
                        throw error
                    }
                }
                return client.send(command)
            }

            override fun writeDataChunk(packet: ByteArray, withResponse: Boolean) {
                val tx = transport ?: throw HidLinkException("GATT 链路未连接")
                tx.writeOtaChunk(packet, withResponse)
            }

            override fun flushAck(
                expectedTotal: Int,
                windowAckExpected: Boolean,
                timeoutMs: Long,
            ): String {
                val tx = transport ?: throw HidLinkException("GATT 链路未连接")
                return tx.pollOtaNotify(timeoutMs)
            }

            override fun waitRebootAndReconnect(timeoutMs: Long): Boolean {
                val deadline = android.os.SystemClock.elapsedRealtime() + timeoutMs
                Thread.sleep(350L)
                synchronized(lock) { closeSessionLocked() }
                Thread.sleep(1500L)
                while (android.os.SystemClock.elapsedRealtime() < deadline) {
                    if (otaCancelled.get()) return false
                    val snap = connectPeripheral(appContext, token)
                    if (snap.connected && activeClient()?.connected == true) {
                        return true
                    }
                    Thread.sleep(1000L)
                }
                return false
            }
        }
    }

    internal fun installTestOtaTransport(factory: ((Context, String) -> OtaTransport)?) {
        otaTransportFactory = factory
    }

    fun disconnectPeripheral() {
        voiceRuntime?.cancelAll()
        synchronized(lock) {
            connectedHidToken = ""
            closeSessionLocked()
            updatePeripheral {
                PeripheralStatusSnapshot(
                    connected = false,
                    linkSummary = "外设已断开",
                )
            }
        }
    }

    fun unpairPeripheral(): Boolean {
        val client = activeClient() ?: return false
        val ok = try {
            client.unpair()
        } catch (e: Exception) {
            Log.w(TAG, "unpairPeripheral failed: ${e.message}")
            updatePeripheral {
                it.copy(lastError = "解除绑定失败：${e.message ?: e.javaClass.simpleName}")
            }
            return false
        }
        if (!ok) {
            updatePeripheral { it.copy(lastError = "外设拒绝解除绑定") }
            return false
        }
        voiceRuntime?.cancelAll()
        synchronized(lock) {
            closeSessionLocked()
            updatePeripheral {
                PeripheralStatusSnapshot(
                    connected = false,
                    linkSummary = "已解除绑定，外设已重开 3 分钟配对窗",
                    blePaired = false,
                    pairingWindowOpen = true,
                    pairingWindowRemainingSec = 180,
                )
            }
        }
        return true
    }

    internal fun activeTransport(): BleGattTransport? = transport
    internal fun activeClient(): BleHidClient? = clientOverride ?: session?.client
    internal fun activePointer(): PointerExecutor? = pointerExecutor
    internal fun activeTextRouter(): TextInputRouter? = textRouter

    internal fun installTestPeripheral(
        client: BleHidClient,
        pointer: PointerExecutor? = null,
        router: TextInputRouter? = null,
        snapshot: PeripheralStatusSnapshot? = null,
    ) {
        synchronized(lock) {
            closeSessionLocked()
            clientOverride = client
            pointerExecutor = pointer
            textRouter = router
            if (snapshot != null) {
                peripheralFlow.value = snapshot
            }
        }
    }

    internal fun installTestVoiceRuntime(runtime: StandaloneVoiceRuntime) {
        synchronized(lock) {
            voiceRuntime?.shutdown()
            voiceRuntime = runtime
        }
    }

    internal fun resetForTest() {
        synchronized(lock) {
            voiceRuntime?.shutdown()
            voiceRuntime = null
            voiceStatusListener = null
            connectedHidToken = ""
            closeSessionLocked()
            taskRunning.set(false)
            otaRunning.set(false)
            otaCancelled.set(false)
            otaTransportFactory = null
            otaFlow.value = OtaUiState()
            peripheralFlow.value = PeripheralStatusSnapshot()
            recordVersionFlow.value = 0L
            AgentStopHub.installStopListener(null)
            AgentStopHub.installHid(NoOpHidControl)
            AgentStopHub.controller().reset()
            testVlmHttpClient = null
        }
    }

    internal fun ensureVoiceRuntime(
        appContext: Context,
        store: LocalAgentStore,
        onStatus: ((String) -> Unit)? = null,
    ): StandaloneVoiceRuntime = synchronized(lock) {
        if (onStatus != null) voiceStatusListener = onStatus
        voiceRuntime ?: StandaloneVoiceRuntime(
            context = appContext,
            transportProvider = { transport },
            configProvider = { store.loadConfig() },
            runGoal = { spokenGoal -> runSpokenGoal(appContext, spokenGoal, store) },
            onHardStop = { hardStop() },
            onStatus = { msg -> voiceStatusListener?.invoke(msg) },
        ).also { voiceRuntime = it }
    }

    private fun runSpokenGoal(appContext: Context, spokenGoal: String, store: LocalAgentStore): RunResult {
        val statusCb: (String) -> Unit = { msg -> voiceStatusListener?.invoke(msg) }
        return runManagedGoal(
            appContext = appContext,
            goal = spokenGoal,
            store = store,
            onStatus = statusCb,
            notifyVoiceFollowUp = false,
        )
    }

    internal fun runManagedGoal(
        appContext: Context,
        goal: String,
        store: LocalAgentStore,
        onStatus: (String) -> Unit,
        notifyVoiceFollowUp: Boolean,
        reportTerminalOnStatus: Boolean = false,
        connectIfNeeded: (Context, String) -> PeripheralStatusSnapshot = ::connectPeripheral,
        runner: (Context, String, LocalAgentStore, AgentConfig, HardStopController, (String) -> Unit, Boolean) -> RunResult = ::executeConfiguredGoal,
    ): RunResult {
        ensureInitialized()
        val config = store.loadConfig()
        config.validationError()?.let { err ->
            onStatus(err)
            return RunResult(LocalAgentRuntime.STATUS_BLOCKED_EXECUTION, 0, blockedReason = err)
        }
        val blockedReason = synchronized(executionLock) {
            when {
                otaRunning.get() -> "外设正在无线升级固件，请等待完成或中止后再启动任务"
                taskRunning.get() -> "已有本地任务在执行，请先急停或等待结束"
                else -> {
                    taskRunning.set(true)
                    null
                }
            }
        }
        if (blockedReason != null) {
            onStatus(blockedReason)
            return RunResult(LocalAgentRuntime.STATUS_BLOCKED_EXECUTION, 0, blockedReason = blockedReason)
        }
        val stop = AgentStopHub.controller().apply { reset() }
        return try {
            if (activeClient()?.connected != true && config.hidToken.isNotBlank()) {
                connectIfNeeded(appContext, config.hidToken)
            }
            if (stop.isStopped()) {
                if (reportTerminalOnStatus) onStatus("任务已急停中止")
                return RunResult(LocalAgentRuntime.STATUS_STOPPED, 0)
            }
            val result = runner(appContext, goal, store, config, stop, onStatus, notifyVoiceFollowUp)
            recordVersionFlow.value = recordVersionFlow.value + 1
            if (reportTerminalOnStatus) {
                when {
                    result.status == LocalAgentRuntime.STATUS_FINISHED || result.status == LocalAgentRuntime.STATUS_ASK_USER -> Unit
                    result.status == LocalAgentRuntime.STATUS_STOPPED -> onStatus("任务已急停中止")
                    result.blockedReason.isNotBlank() -> onStatus("任务中止（${result.status}）：${result.blockedReason}")
                    else -> onStatus("任务中止（${result.status}）")
                }
            }
            result
        } catch (e: Exception) {
            Log.w(TAG, "runManagedGoal failed: ${e.message}")
            val reason = e.message ?: e.javaClass.simpleName
            onStatus("任务异常：$reason")
            RunResult(LocalAgentRuntime.STATUS_BLOCKED_EXECUTION, 0, blockedReason = reason)
        } finally {
            synchronized(executionLock) {
                taskRunning.set(false)
            }
        }
    }

    private fun executeConfiguredGoal(
        appContext: Context,
        goal: String,
        store: LocalAgentStore,
        config: AgentConfig,
        stop: HardStopController,
        onStatus: (String) -> Unit,
        notifyVoiceFollowUp: Boolean,
    ): RunResult {
        val voice = ensureVoiceRuntime(appContext, store, onStatus)
        val frameSource = OnDemandFrameSource(
            captureOneShot = {
                AiFeiAccessibilityService.instance?.captureOnDemandShot(
                    maxShortSidePx = config.captureMaxShortSide,
                ) ?: CaptureShotResult.Failed("无障碍服务未就绪")
            },
            canCapture = { AiFeiAccessibilityService.instance?.canCaptureNow() == true },
            stop = stop,
        )
        val observer = AccessibilityUiObserver(
            serviceProvider = { AiFeiAccessibilityService.instance },
            secureFrameProvider = { frameSource.lastFrameSecure },
            packageAllowed = { pkg -> AgentPackages.isPackageAllowed(pkg, config.scopeMode) },
        )
        val actuator = PeripheralActuator(
            clientProvider = { activeClient() },
            pointerProvider = { pointerExecutor },
            textRouterProvider = { textRouter },
            launcher = { target -> launchAllowedTarget(appContext, target, config.scopeMode) },
            stop = stop,
            uiSignatureProvider = { observer.contentSignature() },
        )
        val feedback = FilteredVoiceFeedback(
            announceSteps = { store.loadConfig().announceSteps },
            speech = voice.speech,
            onUiMessage = onStatus,
            speakAskUser = false,
        )
        onStatus("执行中：$goal")
        val controller = LocalAgentController(
            store = store,
            config = config,
            frames = frameSource,
            observer = observer,
            actuator = actuator,
            feedback = feedback,
            httpClient = testVlmHttpClient ?: vlmHttpClient,
            stop = stop,
        )
        val result = controller.runGoalBlocking(goal)
        if (notifyVoiceFollowUp) voice.onGoalFinished(goal, result)
        return result
    }

    internal fun handleLinkTransition(origin: BleBridgeSession, state: String) {
        var shouldCancelVoice = false
        synchronized(lock) {
            if (session !== origin) return
            when (state) {
                "disconnected", "reconnect_failed" -> {
                    shouldCancelVoice = true
                    updatePeripheral {
                        it.copy(connected = false, linkSummary = "外设已断开（$state）")
                    }
                }
                "reconnected" -> updatePeripheral {
                    it.copy(connected = true, linkSummary = "外设已自动重连", lastError = null)
                }
                else -> Unit
            }
        }
        if (shouldCancelVoice) {
            voiceRuntime?.cancelAll()
        }
    }

    private fun bindConnectedSessionLocked(
        appContext: Context,
        newSession: BleBridgeSession,
        newTransport: BleGattTransport,
    ): PeripheralStatusSnapshot {
        session = newSession
        transport = newTransport
        ensureVoiceRuntime(appContext, LocalAgentStore(appContext, AndroidKeystoreSecretStore(appContext)))
        val prefs = SharedPrefsBlePointerPreferenceStore(appContext)
        val deviceKey = SharedPrefsBlePointerPreferenceStore.currentDeviceKey(
            newTransport.peripheralIdentity()?.address
        )
        val executor = PointerExecutor(
            client = newSession.client,
            preferenceStore = prefs,
            deviceKey = deviceKey,
            bleAbsProbe = AndroidBleAbsProbe(),
            screenSizeProvider = {
                val metrics = appContext.resources.displayMetrics
                metrics.widthPixels to metrics.heightPixels
            },
        )
        pointerExecutor = executor
        textRouter = buildStandaloneTextRouter(appContext, executor)

        return updatePeripheral {
            buildConnectedPeripheralSnapshot(newSession.client)
        }
    }

    internal fun buildConnectedPeripheralSnapshot(client: BleHidClient): PeripheralStatusSnapshot {
        val statusResult = runCatching { client.statusInfo() }
        val status = statusResult.getOrNull()
        val catalogResult = runCatching { client.wakeList() }
        val (words, active, wakeError) = catalogResult.fold(
            onSuccess = { catalog ->
                if (catalog.words.isEmpty()) {
                    Triple(emptyList<String>(), "", "外设未烧录唤醒词模型（空词表）")
                } else {
                    val activeWord = catalog.active?.takeIf { it in catalog.words }.orEmpty()
                    Triple(catalog.words, activeWord, null)
                }
            },
            onFailure = { err ->
                Triple(emptyList(), "", "读取板载唤醒词失败：${err.message ?: err.javaClass.simpleName}")
            },
        )
        val statusError = statusResult.exceptionOrNull()?.let {
            "读取外设状态失败：${it.message ?: it.javaClass.simpleName}"
        }
        val otaInfo = runCatching { OtaProtocolParser.parseInfo(client.send("ota_info")) }.getOrNull()
        val rollbackWarning = if (otaInfo?.rollbackDetected == true) {
            "检测到最近一次升级已回滚（无效槽位：${otaInfo.lastInvalidSlot ?: "未知"}）"
        } else null
        return PeripheralStatusSnapshot(
            connected = true,
            linkSummary = "外设已连接（模式：${status?.mode?.name?.lowercase() ?: "unknown"}）",
            mode = status?.mode ?: HidMode.UNKNOWN,
            wakeWords = words,
            activeWakeWord = active,
            wakeCatalogError = wakeError,
            lastError = statusError ?: wakeError ?: rollbackWarning,
            blePaired = status?.blePaired,
            pairingWindowOpen = status?.pairingWindowOpen,
            pairingWindowRemainingSec = status?.pairingWindowRemainingSec,
            fwVersion = otaInfo?.version.orEmpty(),
            otaSlot = otaInfo?.slot.orEmpty(),
            otaState = otaInfo?.state.orEmpty(),
            otaRollbackDetected = otaInfo?.rollbackDetected ?: false,
            otaLastInvalidSlot = otaInfo?.lastInvalidSlot,
        )
    }

    private fun releasePeripheral() {
        val activeClient = activeClient() ?: return
        val onMain = runCatching { Looper.myLooper() == Looper.getMainLooper() }.getOrDefault(false)
        val releaseAction = {
            runCatching { activeClient.emergencyStop() }
                .onFailure { Log.w(TAG, "emergencyStop failed: ${it.message}") }
        }
        if (onMain) {
            emergencyExecutor.execute { releaseAction() }
        } else {
            releaseAction()
        }
    }

    private fun closeSessionLocked() {
        transport?.onAudioPacket = null
        session?.close()
        session = null
        transport = null
        clientOverride = null
        pointerExecutor = null
        textRouter = null
    }

    private fun updatePeripheral(
        transform: (PeripheralStatusSnapshot) -> PeripheralStatusSnapshot,
    ): PeripheralStatusSnapshot {
        peripheralFlow.update(transform)
        return peripheralFlow.value
    }
}
