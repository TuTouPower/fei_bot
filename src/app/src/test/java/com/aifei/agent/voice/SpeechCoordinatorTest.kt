package com.aifei.agent.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SpeechCoordinatorTest {
    @Test
    fun `mute is applied before speech and released on completion`() {
        val engine = FakeTtsEngine()
        val mute = FakeMute()
        val coordinator = SpeechCoordinator(engine, mute, FakeFeedback())
        assertTrue(coordinator.speak("你好"))
        assertEquals(listOf("你好"), engine.spoken)
        engine.complete()
        assertEquals(listOf(true, false), mute.states)
    }

    @Test
    fun `error, cancel and exception all release mute exactly once`() {
        val engine = FakeTtsEngine()
        val mute = FakeMute()
        val coordinator = SpeechCoordinator(engine, mute, FakeFeedback())
        coordinator.speak("一")
        engine.fail("引擎错误")
        assertEquals(listOf(true, false), mute.states)

        coordinator.speak("二")
        coordinator.cancel()
        assertEquals(listOf(true, false, true, false), mute.states)

        engine.throwOnSpeak = true
        coordinator.speak("三")
        assertEquals(listOf(true, false, true, false, true, false), mute.states)
    }

    @Test
    fun `missing offline chinese voice skips mute and notifies user`() {
        val engine = FakeTtsEngine().apply { chineseAvailable = false }
        val mute = FakeMute()
        val feedback = FakeFeedback()
        val coordinator = SpeechCoordinator(engine, mute, feedback)
        assertFalse(coordinator.speak("你好"))
        assertTrue(mute.states.isEmpty())
        assertTrue(feedback.messages.any { it.contains("离线中文语音包") })
    }

    @Test
    fun `blank text is rejected without touching mute`() {
        val engine = FakeTtsEngine()
        val mute = FakeMute()
        val feedback = FakeFeedback()
        assertFalse(SpeechCoordinator(engine, mute, feedback).speak("  "))
        assertTrue(mute.states.isEmpty())
        assertTrue(feedback.messages.isNotEmpty())
    }

    private class FakeTtsEngine : TtsEngine {
        var chineseAvailable = true
        var throwOnSpeak = false
        val spoken = mutableListOf<String>()
        private var done: (() -> Unit)? = null
        private var error: ((String) -> Unit)? = null

        override fun speak(text: String, onDone: () -> Unit, onError: (String) -> Unit) {
            if (throwOnSpeak) throw IllegalStateException("boom")
            spoken += text
            done = onDone
            error = onError
        }

        override fun stop() = Unit

        override fun chineseOfflineAvailable(): Boolean = chineseAvailable

        fun complete() = done?.invoke()
        fun fail(message: String) = error?.invoke(message)
    }

    private class FakeMute : MuteControl {
        val states = mutableListOf<Boolean>()
        override fun setMuted(muted: Boolean) {
            states += muted
        }
    }

    private class FakeFeedback : VoiceFeedback {
        val messages = mutableListOf<String>()
        override fun notify(message: String) {
            messages += message
        }
    }
}
