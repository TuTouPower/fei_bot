package com.aifei.agent.bridge

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.aifei.agent.agent.AgentAction
import com.aifei.agent.agent.AgentFeedback
import com.aifei.agent.agent.AgentFrame
import com.aifei.agent.agent.AgentPackages
import com.aifei.agent.agent.AgentRunConfig
import com.aifei.agent.agent.AgentScopeMode
import com.aifei.agent.agent.AgentStopHub
import com.aifei.agent.agent.Decider
import com.aifei.agent.agent.Decision
import com.aifei.agent.agent.LocalAgentRuntime
import com.aifei.agent.agent.ObservationView
import com.aifei.agent.agent.PeripheralActuator
import com.aifei.agent.agent.StandaloneAgentHost
import com.aifei.agent.agent.launchAllowedTarget
import com.aifei.agent.voice.OfflineTtsEngine
import com.aifei.agent.voice.SpeechCoordinator
import com.aifei.agent.voice.VoiceFeedback
import com.aifei.agent.executor.AndroidBleAbsProbe
import com.aifei.agent.executor.PointerExecutor
import com.aifei.agent.executor.SharedPrefsBlePointerPreferenceStore
import com.aifei.agent.input.AccessibilityKeypadLocator
import com.aifei.agent.input.AccessibilityNodeTextWriter
import com.aifei.agent.input.AccessibilityPasteMenuLocator
import com.aifei.agent.input.AccessibilitySubmitActionLocator
import com.aifei.agent.input.AndroidClipboardWriter
import com.aifei.agent.input.MouseMenuClipboardPaster
import com.aifei.agent.input.NormalizedPoint
import com.aifei.agent.input.PointerExecutorTapper
import com.aifei.agent.input.TextInputRouter
import com.aifei.agent.input.TextInputTarget
import com.aifei.agent.service.AccessibilityUiObserver
import com.aifei.agent.service.AiFeiAccessibilityService
import com.aifei.agent.service.CaptureShotResult
import com.aifei.agent.service.HardStopReceiver
import com.aifei.agent.service.OnDemandFrameSource
import java.io.File
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit

/**
 * 只存在于 debug 变体：把 GATT 控制通道暴露给 ADB 广播，便于真机验收。
 * release 构建不包含本类和对应 receiver。
 */
class BleHidDebugReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION) return
        val commands = intent.getStringArrayExtra(EXTRA_COMMANDS) ?: return
        if (commands.size == 1 && handleStandaloneCommand(context.applicationContext, commands[0])) {
            return
        }
        Thread {
            val transport = BleGattTransport(context.applicationContext)
            runCatching {
                val tokenFile = File(context.filesDir, TOKEN_FILE)
                val token = try {
                    tokenFile.readText().trim()
                } finally {
                    tokenFile.delete()
                }
                check(token.isNotBlank()) { "缺少真机验收 token" }
                val discovery = BleDeviceDiscovery(context.applicationContext)
                val bonded = discovery.bondedCandidates()
                val session = BleBridgeSession(transport, discovery, token)
                if (bonded.isEmpty()) {
                    Log.i(TAG, "scanning")
                    val found = java.util.concurrent.CountDownLatch(1)
                    var device: android.bluetooth.BluetoothDevice? = null
                    discovery.startScan { candidate ->
                        device = candidate
                        found.countDown()
                    }
                    if (!found.await(BleControlGatt.SCAN_TIMEOUT_MS, java.util.concurrent.TimeUnit.MILLISECONDS)) {
                        Log.w(TAG, "scan_timeout")
                        return@runCatching
                    }
                    device?.let { candidate ->
                        if (candidate.bondState != android.bluetooth.BluetoothDevice.BOND_BONDED) {
                            candidate.createBond()
                            val deadline = System.currentTimeMillis() + 45_000L
                            while (candidate.bondState != android.bluetooth.BluetoothDevice.BOND_BONDED &&
                                System.currentTimeMillis() < deadline
                            ) Thread.sleep(200)
                            Log.i(TAG, "bondState=${candidate.bondState}")
                            Thread.sleep(1_500)
                        }
                    }
                    if (!session.connect(device!!)) {
                        Log.w(TAG, "connect_failed")
                        return@runCatching
                    }
                } else if (!session.connect()) {
                    Log.w(TAG, "connect_failed")
                    return@runCatching
                }
                Log.i(TAG, "connected")
                val prefs = SharedPrefsBlePointerPreferenceStore(context.applicationContext)
                val deviceKey = SharedPrefsBlePointerPreferenceStore.currentDeviceKey(
                    transport.peripheralIdentity()?.address
                )
                val probe = AndroidBleAbsProbe()
                val executor = PointerExecutor(
                    client = session.client,
                    preferenceStore = prefs,
                    deviceKey = deviceKey,
                    bleAbsProbe = probe,
                    screenSizeProvider = {
                        val metrics = context.applicationContext.resources.displayMetrics
                        metrics.widthPixels to metrics.heightPixels
                    },
                )
                val pointerTapper = PointerExecutorTapper(executor)
                val nodeWriter = AccessibilityNodeTextWriter(serviceProvider = { AiFeiAccessibilityService.instance })
                val pasteLocator = AccessibilityPasteMenuLocator(serviceProvider = { AiFeiAccessibilityService.instance })
                val keypadLocator = AccessibilityKeypadLocator(serviceProvider = { AiFeiAccessibilityService.instance })
                val submitLocator = AccessibilitySubmitActionLocator(serviceProvider = { AiFeiAccessibilityService.instance })
                val clipboardPaster = MouseMenuClipboardPaster(
                    clipboardWriter = AndroidClipboardWriter(context.applicationContext),
                    pointer = pointerTapper,
                    pasteMenuLocator = pasteLocator,
                    inputAnchorProvider = { nodeWriter.focusedInputCenter() },
                )
                val textRouter = TextInputRouter(
                    pointer = pointerTapper,
                    nodeWriter = nodeWriter,
                    clipboardPaster = clipboardPaster,
                    keypadLocator = keypadLocator,
                    submitLocator = submitLocator,
                )
                val pasteOnlyRouter = TextInputRouter(
                    pointer = pointerTapper,
                    nodeWriter = null,
                    clipboardPaster = clipboardPaster,
                    keypadLocator = keypadLocator,
                    submitLocator = submitLocator,
                )
                commands.forEach { command ->
                    runCatching {
                        when {
                            command == "exec:probe" -> {
                                val ok = probe.verifyBleAbs(session.client)
                                "probe=$ok policy=${prefs.loadPolicy().storageValue} stored=${prefs.loadDeviceProbe(deviceKey).storageValue}"
                            }
                            command.startsWith("exec:tap ") -> {
                                val parts = command.removePrefix("exec:tap ").trim().split(Regex("\\s+"))
                                executor.tap(parts[0].toInt(), parts[1].toInt())
                                "ok (policy=${prefs.loadPolicy().storageValue}, probe=${prefs.loadDeviceProbe(deviceKey).storageValue})"
                            }
                            command == "exec:hold_reset" -> {
                                val gesture = FutureTask {
                                    runCatching { executor.longPress(500, 313, 5_000) }
                                }
                                Thread(gesture).start()
                                Thread.sleep(250)
                                val started = System.nanoTime()
                                session.client.emergencyStop()
                                val elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started)
                                val error = gesture.get(2, TimeUnit.SECONDS).exceptionOrNull()
                                check(error?.message?.contains("err gesture interrupted") == true) {
                                    "急停未中断长按"
                                }
                                "interrupted after ${elapsedMs}ms"
                            }
                            command.startsWith("exec:hold ") -> {
                                val parts = command.removePrefix("exec:hold ").trim().split(Regex("\\s+"))
                                executor.longPress(parts[0].toInt(), parts[1].toInt(), parts[2].toInt())
                                "ok"
                            }
                            command.startsWith("exec:swipe ") -> {
                                val parts = command.removePrefix("exec:swipe ").trim().split(Regex("\\s+"))
                                executor.swipe(
                                    parts[0].toInt(),
                                    parts[1].toInt(),
                                    parts[2].toInt(),
                                    parts[3].toInt(),
                                    parts[4].toInt(),
                                )
                                "ok"
                            }
                            command.startsWith("exec:text ") -> {
                                val (target, text) = parseDebugTextCommand(command.removePrefix("exec:text "))
                                val route = textRouter.dispatch(text, target)
                                "route=${route.name}"
                            }
                            command.startsWith("exec:paste ") -> {
                                val (target, text) = parseDebugTextCommand(command.removePrefix("exec:paste "))
                                val route = pasteOnlyRouter.dispatch(text, target)
                                "route=${route.name}"
                            }
                            command == "exec:submit" -> {
                                val route = textRouter.submit()
                                "submit=${route.name}"
                            }
                            else -> session.client.send(command)
                        }
                    }
                        .onSuccess { Log.i(TAG, "reply $command => $it") }
                        .onFailure { Log.w(TAG, "reply $command => ERR ${it.message}") }
                }
            }.onFailure { Log.w(TAG, "failed: ${it.message}") }
            transport.close()
        }.apply { isDaemon = true }.start()
    }

    private fun handleStandaloneCommand(appContext: Context, command: String): Boolean {
        when (command) {
            "exec:standalone_status" -> {
                val st = AiFeiAccessibilityService.state.value
                val periph = StandaloneAgentHost.peripheralState.value
                Log.i(
                    TAG,
                    "standalone-status connected=${st.connected} sharing=${st.sharing} mode=${st.standbyMode} " +
                        "captures=${st.onDemandCaptures} periph=${periph.connected} wake=${periph.activeWakeWord} words=${periph.wakeWords.size}"
                )
                return true
            }
            "exec:standalone_standby" -> {
                AiFeiAccessibilityService.instance?.startStandaloneStandby()
                val st = AiFeiAccessibilityService.state.value
                Log.i(TAG, "standalone-standby mode=${st.standbyMode} captures=${st.onDemandCaptures}")
                return true
            }
            "exec:standalone_demo" -> {
                Thread {
                    runCatching {
                        val tokenFile = File(appContext.filesDir, TOKEN_FILE)
                        val token = try {
                            tokenFile.readText().trim()
                        } finally {
                            tokenFile.delete()
                        }
                        val snap = StandaloneAgentHost.connectPeripheral(appContext, token)
                        Log.i(TAG, "standalone-connect connected=${snap.connected} summary=${snap.linkSummary} wake=${snap.activeWakeWord} words=${snap.wakeWords.size}")
                        check(snap.connected) { "外设连接失败: ${snap.lastError}" }

                        val stop = AgentStopHub.controller()
                        stop.reset()
                        val frames = OnDemandFrameSource(
                            captureOneShot = {
                                AiFeiAccessibilityService.instance?.captureOnDemandShot()
                                    ?: CaptureShotResult.Failed("service_null")
                            },
                            canCapture = { AiFeiAccessibilityService.instance?.canCaptureNow() == true },
                            stop = stop,
                        )
                        val observer = AccessibilityUiObserver(
                            serviceProvider = { AiFeiAccessibilityService.instance },
                            secureFrameProvider = { frames.lastFrameSecure },
                            packageAllowed = { pkg -> AgentPackages.isPackageAllowed(pkg, AgentScopeMode.DEV_TEST) },
                        )
                        val actuator = PeripheralActuator(
                            clientProvider = { StandaloneAgentHost.activeClient() },
                            pointerProvider = { StandaloneAgentHost.activePointer() },
                            textRouterProvider = { StandaloneAgentHost.activeTextRouter() },
                            launcher = { pkg -> launchAllowedTarget(appContext, pkg, AgentScopeMode.DEV_TEST) },
                            stop = stop,
                        )
                        val steps = ArrayDeque(
                            listOf(
                                AgentAction.Launch(AgentPackages.TEST_APP),
                                AgentAction.Wait(600),
                                AgentAction.Tap(500, 273),
                                AgentAction.Wait(500),
                                AgentAction.Tap(500, 115),
                                AgentAction.Type("你好，独立助手"),
                                AgentAction.Swipe(500, 620, 500, 420, 280),
                                AgentAction.Finish,
                            )
                        )
                        val decider = object : Decider {
                            override fun decide(
                                goal: String,
                                frame: AgentFrame,
                                observation: ObservationView,
                                memory: List<String>,
                                step: Int,
                            ): Decision {
                                val action = steps.removeFirstOrNull() ?: AgentAction.Finish
                                return Decision(action = action, reply = "多步中文任务完成", frameSeq = frame.seq)
                            }
                        }
                        val runtime = LocalAgentRuntime(
                            config = AgentRunConfig(maxSteps = 10, stuckThreshold = 5, frameTimeoutMs = 4_000L),
                            frames = frames,
                            observer = observer,
                            decider = decider,
                            actuator = actuator,
                            feedback = object : AgentFeedback {
                                override fun notify(message: String) {
                                    Log.i(TAG, "standalone-feedback $message")
                                }
                            },
                            stop = stop,
                        )
                        val result = runtime.run("在表单中输入中文并滑动")
                        Log.i(
                            TAG,
                            "standalone-demo status=${result.status} steps=${result.stepsExecuted} " +
                                "frames=${frames.captureCount} svcCaptures=${AiFeiAccessibilityService.state.value.onDemandCaptures} reason=${result.blockedReason}"
                        )
                        // 验证通知栏急停可立即中止长按并释放按键
                        stop.reset()
                        val holdExecutor = checkNotNull(StandaloneAgentHost.activePointer())
                        val holdFuture = FutureTask {
                            runCatching { holdExecutor.longPress(500, 500, 5_000) }
                        }
                        Thread(holdFuture).start()
                        Thread.sleep(250)
                        val t0 = System.nanoTime()
                        HardStopReceiver().onReceive(appContext, Intent())
                        val elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - t0)
                        val holdErr = holdFuture.get(2, TimeUnit.SECONDS).exceptionOrNull()
                        Log.i(
                            TAG,
                            "standalone-hardstop elapsedMs=$elapsedMs stopped=${stop.isStopped()} err=${holdErr?.message}"
                        )
                    }.onFailure { Log.w(TAG, "standalone-demo failed: ${it.message}") }
                    StandaloneAgentHost.disconnectPeripheral()
                }.apply { isDaemon = true }.start()
                return true
            }
            "exec:voice_scope_probe" -> {
                Thread {
                    runCatching {
                        val tokenFile = File(appContext.filesDir, TOKEN_FILE)
                        val token = try { tokenFile.readText().trim() } finally { tokenFile.delete() }
                        val snap = StandaloneAgentHost.connectPeripheral(appContext, token)
                        val transport = checkNotNull(StandaloneAgentHost.activeTransport()) { "transport_null" }
                        val tts = OfflineTtsEngine(appContext)
                        try {
                            Thread.sleep(600)
                            val events = mutableListOf<String>()
                            val done = java.util.concurrent.CountDownLatch(1)
                            val speech = SpeechCoordinator(
                                engine = tts,
                                mute = object : com.aifei.agent.voice.MuteControl {
                                    override fun setMuted(muted: Boolean): Boolean {
                                        val ok = transport.writeVoiceControl(if (muted) BleVoiceGatt.CMD_MUTE else BleVoiceGatt.CMD_UNMUTE)
                                        events += "${if (muted) "m" else "u"}=$ok"
                                        return ok
                                    }
                                },
                                feedback = object : VoiceFeedback { override fun notify(message: String) = Unit },
                                tailGuardMs = SpeechCoordinator.DEFAULT_TAIL_GUARD_MS,
                            )
                            val started = speech.speak("请问您要继续哪一步？") { ok ->
                                val listenOk = if (ok) transport.writeVoiceControl(BleVoiceGatt.CMD_LISTEN) else false
                                events += "l=$listenOk"
                                done.countDown()
                            }
                            done.await(8, TimeUnit.SECONDS)
                            val dailyThird = AgentPackages.isPackageAllowed("com.tencent.mm", AgentScopeMode.DAILY)
                            val devThird = AgentPackages.isPackageAllowed("com.tencent.mm", AgentScopeMode.DEV_TEST)
                            Log.i(TAG, "voice-scope-probe conn=${snap.connected} hasVoice=${transport.hasVoiceControl()} ttsAvail=${tts.chineseOfflineAvailable()} started=$started events=$events dailyThird=$dailyThird devThird=$devThird")
                        } finally {
                            tts.shutdown()
                        }
                    }.onFailure { Log.w(TAG, "voice-scope-probe failed: ${it.message}") }
                    StandaloneAgentHost.disconnectPeripheral()
                }.apply { isDaemon = true }.start()
                return true
            }
            else -> return false
        }
    }

    private fun parseDebugTextCommand(payload: String): Pair<TextInputTarget, String> {
        val parts = payload.split(" ", limit = 3)
        val nx = parts.getOrNull(0)?.toIntOrNull()
        val ny = parts.getOrNull(1)?.toIntOrNull()
        return if (parts.size == 3 && nx != null && ny != null && nx in 0..1000 && ny in 0..1000) {
            TextInputTarget(NormalizedPoint(nx, ny)) to parts[2]
        } else {
            TextInputTarget() to payload
        }
    }

    private companion object {
        const val TAG = "BleHidDebug"
        const val ACTION = "com.aifei.agent.action.BLE_HID_COMMAND"
        const val TOKEN_FILE = "ble_hid_debug_token"
        const val EXTRA_COMMANDS = "commands"
    }
}
