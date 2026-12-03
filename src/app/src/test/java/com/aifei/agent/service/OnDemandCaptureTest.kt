package com.aifei.agent.service

import android.accessibilityservice.AccessibilityService
import android.graphics.Rect
import android.os.Looper
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import com.aifei.agent.agent.Actuator
import com.aifei.agent.agent.AgentAction
import com.aifei.agent.agent.AgentFeedback
import com.aifei.agent.agent.AgentFrame
import com.aifei.agent.agent.AgentPackages
import com.aifei.agent.agent.AgentRunConfig
import com.aifei.agent.agent.Decider
import com.aifei.agent.agent.Decision
import com.aifei.agent.agent.ExecutionResult
import com.aifei.agent.agent.HardStopController
import com.aifei.agent.agent.LocalAgentRuntime
import com.aifei.agent.agent.ObservationView
import com.aifei.agent.agent.UiObserver
import com.aifei.agent.agent.UiSnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers
import java.util.concurrent.atomic.AtomicLong

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32])
class OnDemandCaptureTest {

    @Test
    fun `on-demand frame source captures zero frames while idle, paces shots, and returns to zero after stop`() {
        var shotCalls = 0
        val clock = AtomicLong(1_000L)
        val stop = HardStopController { clock.get() }
        val source = OnDemandFrameSource(
            captureOneShot = {
                shotCalls++
                CaptureShotResult.Success(
                    jpegBase64 = "ZmFrZQ==",
                    digest = "digest-$shotCalls",
                    capturedAtMs = clock.get(),
                )
            },
            canCapture = { true },
            stop = stop,
            clockMs = { clock.get() },
            sleeper = { ms -> clock.addAndGet(ms) },
            minIntervalMs = 360L,
        )

        clock.addAndGet(60_000L)
        assertEquals(0, shotCalls)
        assertEquals(0L, source.captureCount)

        val f1 = source.latest()
        assertNotNull(f1)
        assertEquals(1L, f1!!.seq)
        assertEquals(1, shotCalls)

        val beforeWait = clock.get()
        val f2 = source.waitNewerThan(f1.seq, 2_000L)
        assertNotNull(f2)
        assertEquals(2L, f2!!.seq)
        assertEquals(2, shotCalls)
        assertTrue("相邻按需取帧应遵守最小间隔 >=360ms", clock.get() - beforeWait >= 360L)

        stop.trigger()
        assertNull(source.latest())
        assertNull(source.waitNewerThan(f2.seq, 2_000L))
        assertEquals(2, shotCalls)
    }

    @Test
    fun `rate limited screenshot retries in interruptible slices and resets secure flag on subsequent success`() {
        val clock = AtomicLong(10_000L)
        val stop = HardStopController { clock.get() }
        val responses = ArrayDeque(
            listOf(
                CaptureShotResult.SecureBlocked,
                CaptureShotResult.RateLimited,
                CaptureShotResult.Success("b2s=", "d-ok", 10_800L),
            )
        )
        val sleepSlices = mutableListOf<Long>()
        val source = OnDemandFrameSource(
            captureOneShot = { responses.removeFirst() },
            canCapture = { true },
            stop = stop,
            clockMs = { clock.get() },
            sleeper = { ms ->
                sleepSlices.add(ms)
                clock.addAndGet(ms)
            },
            minIntervalMs = 360L,
            rateLimitBackoffMs = 400L,
        )

        assertNull(source.latest())
        assertTrue("FLAG_SECURE 应置位 lastFrameSecure", source.lastFrameSecure)

        val frame = source.latest()
        assertNotNull(frame)
        assertFalse("后续成功取帧应清除 lastFrameSecure 标志", source.lastFrameSecure)
        assertTrue("应实际发生退避分片睡眠", sleepSlices.isNotEmpty())
        assertTrue("退避睡眠应分片以便急停快速打断", sleepSlices.all { it <= 50L })
        assertEquals("d-ok", frame!!.digest)
    }

    @Test
    fun `real accessibility service captureOnDemandShot updates counter, classifies errors 3 and 6, and handles timeout`() {
        val controller = Robolectric.buildService(AiFeiAccessibilityService::class.java).create()
        val service = controller.get()
        try {
            ReflectionHelpers.callInstanceMethod<Void>(service, "onServiceConnected")
            shadowOf(Looper.getMainLooper()).idle()

            // 空闲独立待命期零截图
            service.startStandaloneStandby()
            assertEquals(StandbyMode.STANDALONE, AiFeiAccessibilityService.state.value.standbyMode)
            assertEquals(0L, AiFeiAccessibilityService.state.value.onDemandCaptures)

            // 错误码分类：3 -> RateLimited，6 -> SecureBlocked
            assertEquals(CaptureShotResult.RateLimited, service.classifyScreenshotError(3))
            assertEquals(CaptureShotResult.SecureBlocked, service.classifyScreenshotError(6))
            assertTrue(service.classifyScreenshotError(1) is CaptureShotResult.Failed)

            // 单次按需截图成功：计数递增
            service.onDemandShotHook = { cb ->
                cb(CaptureShotResult.Success("ZmFrZQ==", "hash-1", 123L, width = 1440, height = 3120))
            }
            val ok = service.captureOnDemandShot(timeoutMs = 500L)
            assertTrue(ok is CaptureShotResult.Success)
            val okShot = ok as CaptureShotResult.Success
            assertEquals(1440, okShot.width)
            assertEquals(3120, okShot.height)
            assertEquals(1L, service.onDemandCaptureCount())
            assertEquals(1L, AiFeiAccessibilityService.state.value.onDemandCaptures)

            // OnDemandFrameSource 将真实截图宽高透传到 AgentFrame
            val source = OnDemandFrameSource(
                captureOneShot = { CaptureShotResult.Success("ZmFrZQ==", "hash-2", 456L, width = 1440, height = 3120) },
                canCapture = { true },
                stop = HardStopController(),
                minIntervalMs = 0L,
            )
            val frame = source.latest()
            assertNotNull(frame)
            assertEquals(1440, frame!!.width)
            assertEquals(3120, frame.height)

            // 超时路径返回 Failed 且不递增计数
            service.onDemandShotHook = { _ -> /* 不回调模拟超时 */ }
            val timedOut = service.captureOnDemandShot(timeoutMs = 30L)
            assertTrue(timedOut is CaptureShotResult.Failed)
            assertEquals(1L, service.onDemandCaptureCount())
        } finally {
            service.onDemandShotHook = null
            service.stopSharing()
            controller.destroy()
            shadowOf(Looper.getMainLooper()).idle()
        }
    }

    @Test
    fun `runtime with real on-demand source blocks as risk on FLAG_SECURE and stops capturing after finish`() {
        val clock = AtomicLong(1_000L)
        val stop = HardStopController { clock.get() }
        val shots = ArrayDeque(
            listOf(
                CaptureShotResult.Success("f1", "d1", 1_000L),
                CaptureShotResult.Success("f2", "d2", 1_500L),
                CaptureShotResult.Success("f3", "d3", 2_000L),
            )
        )
        val source = OnDemandFrameSource(
            captureOneShot = { shots.removeFirst() },
            canCapture = { true },
            stop = stop,
            clockMs = { clock.get() },
            sleeper = { clock.addAndGet(it) },
            minIntervalMs = 360L,
        )
        val observer = object : com.aifei.agent.agent.UiObserver {
            override fun snapshot() = com.aifei.agent.agent.UiSnapshot(
                foregroundPackage = AgentPackages.TEST_APP,
                secureFrame = source.lastFrameSecure,
                allowedPackage = true,
            )

            override fun elements(): List<String> = listOf("提交")
        }
        val actions = ArrayDeque(listOf(AgentAction.Tap(500, 300), AgentAction.Finish))
        val feedback = mutableListOf<String>()
        val runtime = LocalAgentRuntime(
            config = AgentRunConfig(maxSteps = 4, stuckThreshold = 3, frameTimeoutMs = 1_000L),
            frames = source,
            observer = observer,
            decider = object : Decider {
                override fun decide(
                    goal: String,
                    frame: AgentFrame,
                    observation: ObservationView,
                    memory: List<String>,
                    step: Int,
                ): Decision = Decision(action = actions.removeFirst(), reply = "完成", frameSeq = frame.seq)
            },
            actuator = object : Actuator {
                override fun execute(action: AgentAction) = ExecutionResult(true)
                override fun releaseAll() = Unit
            },
            feedback = object : AgentFeedback {
                override fun notify(message: String) { feedback.add(message) }
            },
            stop = stop,
        )

        assertEquals(0L, source.captureCount)
        val result = runtime.run("完成测试任务")
        assertEquals(LocalAgentRuntime.STATUS_FINISHED, result.status)
        assertEquals(3L, source.captureCount)
        // 任务结束后不再发生截图
        clock.addAndGet(60_000L)
        assertEquals(3L, source.captureCount)

        // FLAG_SECURE 场景：必须以 STATUS_BLOCKED_RISK 停止并播报提醒，而非静默 stale
        val secureSource = OnDemandFrameSource(
            captureOneShot = { CaptureShotResult.SecureBlocked },
            canCapture = { true },
            stop = HardStopController { clock.get() },
            clockMs = { clock.get() },
            sleeper = { clock.addAndGet(it) },
        )
        val secureFeedback = mutableListOf<String>()
        val secureRuntime = LocalAgentRuntime(
            config = AgentRunConfig(maxSteps = 2, stuckThreshold = 2, frameTimeoutMs = 500L),
            frames = secureSource,
            observer = object : com.aifei.agent.agent.UiObserver {
                override fun snapshot() = com.aifei.agent.agent.UiSnapshot(
                    foregroundPackage = AgentPackages.TEST_APP,
                    secureFrame = secureSource.lastFrameSecure,
                    allowedPackage = true,
                )

                override fun elements(): List<String> = emptyList()
            },
            decider = object : Decider {
                override fun decide(
                    goal: String,
                    frame: AgentFrame,
                    observation: ObservationView,
                    memory: List<String>,
                    step: Int,
                ) = Decision(action = AgentAction.Finish)
            },
            actuator = object : Actuator {
                override fun execute(action: AgentAction) = ExecutionResult(true)
                override fun releaseAll() = Unit
            },
            feedback = object : AgentFeedback {
                override fun notify(message: String) { secureFeedback.add(message) }
            },
            stop = HardStopController(),
        )
        val blocked = secureRuntime.run("查看受保护页")
        assertEquals(LocalAgentRuntime.STATUS_BLOCKED_RISK, blocked.status)
        assertTrue(blocked.blockedReason.contains("FLAG_SECURE"))
        assertTrue(secureFeedback.any { it.contains("请本人操作") })

        // 取帧期间触发急停返回 null 时，runtime 必须识别为 STATUS_STOPPED 而非 blocked_stale
        val stopForNull = HardStopController()
        val stoppingSource = OnDemandFrameSource(
            captureOneShot = {
                stopForNull.trigger()
                CaptureShotResult.Failed("stopped_during_capture")
            },
            canCapture = { true },
            stop = stopForNull,
        )
        val stoppedRun = LocalAgentRuntime(
            config = AgentRunConfig(maxSteps = 3, stuckThreshold = 2),
            frames = stoppingSource,
            observer = object : UiObserver {
                override fun snapshot(): UiSnapshot = UiSnapshot(AgentPackages.TEST_APP, allowedPackage = true)
                override fun elements(): List<String> = emptyList()
            },
            decider = object : Decider {
                override fun decide(
                    goal: String,
                    frame: AgentFrame,
                    observation: ObservationView,
                    memory: List<String>,
                    step: Int,
                ): Decision = Decision(action = AgentAction.Finish)
            },
            actuator = object : Actuator {
                override fun execute(action: AgentAction): ExecutionResult = ExecutionResult(true)
                override fun releaseAll() = Unit
            },
            feedback = object : AgentFeedback {
                override fun notify(message: String) = Unit
            },
            stop = stopForNull,
        ).run("急停测试")
        assertEquals(LocalAgentRuntime.STATUS_STOPPED, stoppedRun.status)
    }

    @Test
    fun `real AccessibilityUiObserver handles null service, transition retries and window snapshot extraction`() {
        val nullObserver = AccessibilityUiObserver(serviceProvider = { null })
        val nullSnap = nullObserver.snapshot()
        assertEquals("", nullSnap.foregroundPackage)
        assertFalse(nullSnap.allowedPackage)
        assertTrue(nullObserver.elements().isEmpty())

        val controller = Robolectric.buildService(AiFeiAccessibilityService::class.java).create()
        val service = controller.get()
        try {
            val sleepCalls = mutableListOf<Long>()
            val observer = AccessibilityUiObserver(
                serviceProvider = { service },
                secureFrameProvider = { true },
                transitionRetries = 2,
                transitionRetryDelayMs = 10L,
                sleeper = { sleepCalls.add(it) },
            )
            val snap = observer.snapshot()
            assertTrue(snap.secureFrame)
            assertEquals("过渡空窗应触发有限次重试", listOf(10L, 10L), sleepCalls)

            // 通过 Robolectric ShadowAccessibilityService 注入真实 AccessibilityNodeInfo 树验证 readWindowFromRoot()/elements()
            fun installTestWindow() {
                val root = AccessibilityNodeInfo.obtain().apply {
                    packageName = AgentPackages.TEST_APP
                    text = "提交表单"
                    isClickable = true
                    setBoundsInScreen(Rect(20, 40, 200, 120))
                }
                val pwdChild = AccessibilityNodeInfo.obtain().apply {
                    packageName = AgentPackages.TEST_APP
                    text = "secret-pwd"
                    isEditable = true
                    isPassword = true
                    setBoundsInScreen(Rect(20, 140, 200, 220))
                }
                shadowOf(root).addChild(pwdChild)
                val win = AccessibilityWindowInfo.obtain()
                shadowOf(win).apply {
                    setType(AccessibilityWindowInfo.TYPE_APPLICATION)
                    setActive(true)
                    setRoot(root)
                }
                shadowOf(service).setWindows(listOf(win))
            }
            installTestWindow()
            val treeObserver = AccessibilityUiObserver(serviceProvider = { service })
            val treeSnap = treeObserver.snapshot()
            assertEquals(AgentPackages.TEST_APP, treeSnap.foregroundPackage)
            assertTrue(treeSnap.allowedPackage)
            assertTrue(treeSnap.passwordField)
            installTestWindow()
            val treeElements = treeObserver.elements()
            assertTrue("elements() 应读取真实节点树标签: $treeElements", treeElements.any { it.contains("提交表单") })
            assertTrue("密码框文本必须脱敏为 ***: $treeElements", treeElements.any { it.contains("密码框:***") } && treeElements.none { it.contains("secret-pwd") })
        } finally {
            controller.destroy()
        }

        val windows = listOf(
            ObservedWindow(
                type = AccessibilityWindowInfo.TYPE_SYSTEM,
                isActive = false,
                packageName = "com.android.systemui",
                nodes = emptyList(),
            ),
            ObservedWindow(
                type = AccessibilityWindowInfo.TYPE_APPLICATION,
                isActive = true,
                packageName = AgentPackages.TEST_APP,
                nodes = listOf(
                    ObservedNode("提交表单", Rect(68, 674, 1012, 809), clickable = true, editable = false, password = false),
                    ObservedNode("密码", Rect(68, 215, 1012, 339), clickable = true, editable = true, password = true),
                ),
            ),
        )
        val snapshot = buildUiSnapshot(windows = windows, locked = false, secureFrame = false)
        assertEquals(AgentPackages.TEST_APP, snapshot.foregroundPackage)
        assertTrue(snapshot.passwordField)
        assertTrue(snapshot.allowedPackage)

        val summary = summarizeWindowElements(windows, 1080, 2400)
        assertTrue(summary.any { it.contains("提交表单") })
        assertTrue(summary.none { it.contains("com.android.systemui") })
    }
}
