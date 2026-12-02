package com.aifei.agent.input

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class TextRouterTest {

    private class FakeNodeWriter(
        private val available: Boolean = true,
        private val succeeds: Boolean = true,
    ) : NodeTextWriter {
        val written = mutableListOf<String>()
        override fun available(): Boolean = available
        override fun write(text: String): Boolean {
            written.add(text)
            return succeeds
        }
    }

    private class FakeClipboardPaster(private val succeeds: Boolean = true) : ClipboardPaster {
        val pasted = mutableListOf<String>()
        override fun paste(text: String): Boolean {
            pasted.add(text)
            return succeeds
        }
    }

    @Test
    fun `pure ascii goes to hid keyboard`() {
        val sent = mutableListOf<String>()
        val router = TextInputRouter(hidSender = sent::add)
        assertEquals(InputRoute.ASCII_HID, router.dispatch("hello 42"))
        assertEquals(listOf("hello 42"), sent)
    }

    @Test
    fun `empty text is a no-op and newline is rejected`() {
        val router = TextInputRouter(hidSender = { })
        assertEquals(InputRoute.EMPTY, router.dispatch(""))
        try {
            router.dispatch("line1\nline2")
            fail("换行文本应被拒绝")
        } catch (e: TextInputException) {
            assertTrue(e.message!!.contains("换行"))
        }
    }

    @Test
    fun `chinese prefers accessibility node write`() {
        val sent = mutableListOf<String>()
        val node = FakeNodeWriter()
        val clipboard = FakeClipboardPaster()
        val router = TextInputRouter(sent::add, node, clipboard)
        assertEquals(InputRoute.NODE_SET_TEXT, router.dispatch("你好，测试"))
        assertEquals(listOf("你好，测试"), node.written)
        assertTrue(clipboard.pasted.isEmpty())
        assertTrue(sent.isEmpty())
    }

    @Test
    fun `node failure falls back to clipboard paste`() {
        val sent = mutableListOf<String>()
        val node = FakeNodeWriter(succeeds = false)
        val clipboard = FakeClipboardPaster()
        val router = TextInputRouter(sent::add, node, clipboard)
        assertEquals(InputRoute.CLIPBOARD_PASTE, router.dispatch("中文"))
        assertEquals(listOf("中文"), clipboard.pasted)
    }

    @Test
    fun `mixed text keeps ascii on hid and chinese on fallback`() {
        val sent = mutableListOf<String>()
        val node = FakeNodeWriter(available = false)
        val clipboard = FakeClipboardPaster()
        val router = TextInputRouter(sent::add, node, clipboard)
        assertEquals(InputRoute.CLIPBOARD_PASTE, router.dispatch("hi，你好"))
        assertEquals(listOf("hi"), sent)
        assertEquals(listOf("，你好"), clipboard.pasted)
    }

    @Test
    fun `mixed text keeps global order across hid and clipboard segments`() {
        val events = mutableListOf<String>()
        val clipboard = object : ClipboardPaster {
            override fun paste(text: String): Boolean {
                events.add("paste:$text")
                return true
            }
        }
        val router = TextInputRouter(
            hidSender = { events.add("hid:$it") },
            nodeWriter = FakeNodeWriter(available = false),
            clipboardPaster = clipboard,
        )
        assertEquals(InputRoute.CLIPBOARD_PASTE, router.dispatch("中a文"))
        assertEquals(listOf("paste:中", "hid:a", "paste:文"), events)
    }

    @Test
    fun `no available sink throws`() {
        val router = TextInputRouter(
            hidSender = { },
            nodeWriter = FakeNodeWriter(available = false),
            clipboardPaster = FakeClipboardPaster(succeeds = false),
        )
        try {
            router.dispatch("中文")
            fail("无可用路径应抛异常")
        } catch (e: TextInputException) {
            assertTrue(e.message!!.contains("无可用"))
        }
    }
}
