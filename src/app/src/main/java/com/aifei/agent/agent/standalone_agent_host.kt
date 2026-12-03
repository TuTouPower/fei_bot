package com.aifei.agent.agent

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Looper
import android.util.Log
import com.aifei.agent.bridge.BleBridgeSession
import com.aifei.agent.bridge.BleDeviceDiscovery
import com.aifei.agent.bridge.BleGattTransport
import com.aifei.agent.bridge.BleHidClient
import com.aifei.agent.bridge.HidLinkException
import com.aifei.agent.bridge.HidMode
import com.aifei.agent.bridge.WakeWordCatalog
import com.aifei.agent.executor.AndroidBleAbsProbe
import com.aifei.agent.executor.PointerExecutor
import com.aifei.agent.executor.SharedPrefsBlePointerPreferenceStore
import com.aifei.agent.input.AccessibilityKeypadLocator
import com.aifei.agent.input.AccessibilityNodeTextWriter
import com.aifei.agent.input.AccessibilityPasteMenuLocator
import com.aifei.agent.input.AccessibilitySubmitActionLocator
import com.aifei.agent.input.AndroidClipboardWriter
import com.aifei.agent.input.MouseMenuClipboardPaster
import com.aifei.agent.input.PointerExecutorTapper
import com.aifei.agent.input.TextInputRouter
import com.aifei.agent.service.AccessibilityUiObserver
import com.aifei.agent.service.AiFeiAccessibilityService
import com.aifei.agent.service.CaptureShotResult
import com.aifei.agent.service.OnDemandFrameSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/** 校验应用拉起目标：仅允许安全深链（aifei://）或受允许清单内的精确包名。 */
internal fun isLaunchTargetAllowed(
    target: String,
    packageAllowed: (String) -> Boolean = AgentPackages::isAllowed,
): Boolean {
    val trimmed = target.trim()
    if (trimmed.isEmpty()) return false
    return if (trimmed.contains("://")) {
        trimmed.startsWith("aifei://", ignoreCase = true)
    } else {
        packageAllowed(trimmed)
    }
}

/** 生产入口总装：管理蓝牙执行桥、按需取屏画面源、窗口观察器、端侧控制器与全局急停。 */
internal object StandaloneAgentHost {
    private const val TAG = "AiFeiStandalone"
    private val lock = Any()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val emergencyExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "aifei-hard-stop").apply { isDaemon = true }
    }
    private val taskRunning = AtomicBoolean(false)
    private val peripheralFlow = MutableStateFlow(PeripheralStatusSnapshot())

    val peripheralState: StateFlow<PeripheralStatusSnapshot> = peripheralFlow.asStateFlow()

    @Volatile private var session: BleBridgeSession? = null
    @Volatile private var clientOverride: BleHidClient? = null
    @Volatile private var pointerExecutor: PointerExecutor? = null
    @Volatile private var textRouter: TextInputRouter? = null

    fun ensureInitialized() {
        synchronized(lock) {
            if (AgentStopHub.isDefaultHid()) {
                AgentStopHub.installHid(object : HidControl {
                    override fun releaseAll() {
                        releasePeripheral()
                    }
                })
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
            bindConnectedSessionLocked(appContext, newSession)
        }
    }

    fun selectWakeWord(store: LocalAgentStore, wordId: String): Boolean {
        val client = activeClient() ?: return false
        val ok = runCatching { client.wakeSet(wordId) }.getOrDefault(false)
        if (ok) {
            val current = store.loadConfig()
            store.saveConfig(current.copy(wakeWord = wordId))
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
        ensureInitialized()
        val config = store.loadConfig()
        val configError = config.validationError()
        if (configError != null) {
            publishTaskStatus(configError, onStatus)
            return
        }
        if (!taskRunning.compareAndSet(false, true)) {
            publishTaskStatus("已有本地任务在执行，请先急停或等待结束", onStatus)
            return
        }
        val stop = AgentStopHub.controller()
        stop.reset()
        scope.launch {
            try {
                if (activeClient()?.connected != true && config.hidToken.isNotBlank()) {
                    connectPeripheral(appContext, config.hidToken)
                }
                val result = executeConfiguredGoal(appContext, goal, store, config, stop, onStatus)
                when {
                    result.status == LocalAgentRuntime.STATUS_FINISHED || result.status == LocalAgentRuntime.STATUS_ASK_USER -> Unit
                    result.status == LocalAgentRuntime.STATUS_STOPPED -> publishTaskStatus("任务已急停中止", onStatus)
                    result.blockedReason.isNotBlank() -> publishTaskStatus("任务中止（${result.status}）：${result.blockedReason}", onStatus)
                    else -> publishTaskStatus("任务中止（${result.status}）", onStatus)
                }
            } catch (e: Exception) {
                Log.w(TAG, "startGoal failed: ${e.message}")
                publishTaskStatus("任务异常：${e.message ?: e.javaClass.simpleName}", onStatus)
            } finally {
                taskRunning.set(false)
            }
        }
    }

    fun hardStop(): Long {
        ensureInitialized()
        return AgentStopHub.hardStop()
    }

    fun disconnectPeripheral() {
        synchronized(lock) {
            closeSessionLocked()
            updatePeripheral { it.copy(connected = false, linkSummary = "外设已断开") }
        }
    }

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

    internal fun resetForTest() {
        synchronized(lock) {
            closeSessionLocked()
            taskRunning.set(false)
            peripheralFlow.value = PeripheralStatusSnapshot()
            AgentStopHub.installHid(NoOpHidControl)
            AgentStopHub.controller().reset()
        }
    }

    private fun executeConfiguredGoal(
        appContext: Context,
        goal: String,
        store: LocalAgentStore,
        config: AgentConfig,
        stop: HardStopController,
        onStatus: (String) -> Unit,
    ): RunResult {
        val frameSource = OnDemandFrameSource(
            captureOneShot = {
                AiFeiAccessibilityService.instance?.captureOnDemandShot()
                    ?: CaptureShotResult.Failed("无障碍服务未就绪")
            },
            canCapture = { AiFeiAccessibilityService.instance?.canCaptureNow() == true },
            stop = stop,
        )
        val observer = AccessibilityUiObserver(
            serviceProvider = { AiFeiAccessibilityService.instance },
            secureFrameProvider = { frameSource.lastFrameSecure },
        )
        val actuator = PeripheralActuator(
            clientProvider = { activeClient() },
            pointerProvider = { pointerExecutor },
            textRouterProvider = { textRouter },
            launcher = { target -> launchTarget(appContext, target) },
            stop = stop,
        )
        val feedback = object : AgentFeedback {
            override fun notify(message: String) = publishTaskStatus(message, onStatus)
        }
        publishTaskStatus("执行中：$goal", onStatus)
        val controller = LocalAgentController(
            store = store,
            config = config,
            frames = frameSource,
            observer = observer,
            actuator = actuator,
            feedback = feedback,
            scope = scope,
        )
        return controller.runGoalBlocking(goal)
    }

    private fun publishTaskStatus(message: String, onStatus: (String) -> Unit) {
        onStatus(message)
    }

    private fun handleLinkTransition(origin: BleBridgeSession, state: String) {
        synchronized(lock) {
            if (session !== origin) return
            when (state) {
                "disconnected", "reconnect_failed" -> updatePeripheral {
                    it.copy(connected = false, linkSummary = "外设已断开（$state）")
                }
                "reconnected" -> updatePeripheral {
                    it.copy(connected = true, linkSummary = "外设已自动重连", lastError = null)
                }
                else -> Unit
            }
        }
    }

    private fun bindConnectedSessionLocked(
        appContext: Context,
        newSession: BleBridgeSession,
    ): PeripheralStatusSnapshot {
        session = newSession
        val prefs = SharedPrefsBlePointerPreferenceStore(appContext)
        val deviceKey = SharedPrefsBlePointerPreferenceStore.currentDeviceKey()
        val executor = PointerExecutor(
            client = newSession.client,
            preferenceStore = prefs,
            deviceKey = deviceKey,
            bleAbsProbe = AndroidBleAbsProbe(),
        )
        pointerExecutor = executor
        textRouter = buildTextRouter(appContext, executor)

        val status = runCatching { newSession.client.statusInfo() }.getOrNull()
        val catalog = runCatching { newSession.client.wakeList() }.getOrNull()
        val words = catalog?.words?.takeIf { it.isNotEmpty() }
            ?: PeripheralStatusSnapshot.DEFAULT_WAKE_WORDS
        val active = catalog?.active ?: words.first()
        return updatePeripheral {
            PeripheralStatusSnapshot(
                connected = true,
                linkSummary = "外设已连接（模式：${status?.mode?.name?.lowercase() ?: "unknown"}）",
                mode = status?.mode ?: HidMode.UNKNOWN,
                wakeWords = words,
                activeWakeWord = active,
                lastError = null,
            )
        }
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

    private fun buildTextRouter(context: Context, executor: PointerExecutor): TextInputRouter {
        val tapper = PointerExecutorTapper(executor)
        val nodeWriter = AccessibilityNodeTextWriter(serviceProvider = { AiFeiAccessibilityService.instance })
        val clipboardPaster = MouseMenuClipboardPaster(
            clipboardWriter = AndroidClipboardWriter(context),
            pointer = tapper,
            pasteMenuLocator = AccessibilityPasteMenuLocator(serviceProvider = { AiFeiAccessibilityService.instance }),
            inputAnchorProvider = { nodeWriter.focusedInputCenter() },
        )
        return TextInputRouter(
            pointer = tapper,
            nodeWriter = nodeWriter,
            clipboardPaster = clipboardPaster,
            keypadLocator = AccessibilityKeypadLocator(serviceProvider = { AiFeiAccessibilityService.instance }),
            submitLocator = AccessibilitySubmitActionLocator(serviceProvider = { AiFeiAccessibilityService.instance }),
        )
    }

    private fun launchTarget(context: Context, target: String): Boolean {
        val clean = target.trim()
        if (!isLaunchTargetAllowed(clean)) return false
        return runCatching {
            val intent = if (clean.contains("://")) {
                Intent(Intent.ACTION_VIEW, Uri.parse(clean))
            } else {
                context.packageManager.getLaunchIntentForPackage(clean) ?: return false
            }
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
            true
        }.getOrDefault(false)
    }

    private fun closeSessionLocked() {
        session?.close()
        session = null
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
