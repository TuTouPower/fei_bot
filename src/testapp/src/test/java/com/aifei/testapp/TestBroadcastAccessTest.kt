package com.aifei.testapp

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.widget.EditText
import java.io.File
import org.json.JSONArray
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows
import org.robolectric.android.controller.ActivityController

@RunWith(RobolectricTestRunner::class)
class TestBroadcastAccessTest {

    private lateinit var controller: ActivityController<TestFormActivity>
    private lateinit var field: EditText
    private lateinit var context: Context

    @Before
    fun setUp() {
        controller = Robolectric.buildActivity(TestFormActivity::class.java).setup()
        field = controller.get().findViewById(R.id.etName)
        field.requestFocus()
        Shadows.shadowOf(controller.get()).setCurrentFocus(field)
        context = RuntimeEnvironment.getApplication()
    }

    @After
    fun tearDown() {
        controller.close()
        TestActivityTracker.current = null
    }

    private fun debuggable(enabled: Boolean) {
        val info = context.applicationInfo
        info.flags = if (enabled) {
            info.flags or ApplicationInfo.FLAG_DEBUGGABLE
        } else {
            info.flags and ApplicationInfo.FLAG_DEBUGGABLE.inv()
        }
    }

    private fun setText(value: String, action: String = SET_TEXT_ACTION) {
        TestTextReceiver().onReceive(
            context,
            Intent(action).putExtra("text", value),
        )
    }

    private fun dump(action: String = DUMP_UI_ACTION) {
        TestUiDumpReceiver().onReceive(context, Intent(action))
    }

    @Test
    fun `release build ignores unauthorized text broadcast`() {
        debuggable(false)

        setText("injected")

        assertEquals("", field.text.toString())
    }

    @Test
    fun `debug build keeps the adb text channel`() {
        debuggable(true)

        setText("injected")

        assertEquals("injected", field.text.toString())
        assertEquals("injected".length, field.selectionStart)
    }

    @Test
    fun `debug build ignores broadcasts with a foreign action`() {
        debuggable(true)

        setText("injected", action = "com.example.OTHER")

        assertEquals("", field.text.toString())
    }

    @Test
    fun `debug build ignores ui dump broadcasts with a foreign action`() {
        debuggable(true)
        val file = File(context.filesDir, "ui.json")
        file.delete()

        dump(action = "com.example.OTHER")

        assertFalse(file.exists())
    }

    @Test
    fun `release build cannot trigger a ui dump`() {
        debuggable(false)
        val file = File(context.filesDir, "ui.json")
        file.delete()

        dump()

        assertFalse(file.exists())
    }

    @Test
    fun `debug build keeps the adb ui dump channel`() {
        debuggable(true)

        dump()

        val file = File(context.filesDir, "ui.json")
        assertTrue(file.exists())
        assertTrue(JSONArray(file.readText()).length() > 0)
    }

    private companion object {
        const val SET_TEXT_ACTION = "com.aifei.testapp.action.SET_TEXT"
        const val DUMP_UI_ACTION = "com.aifei.testapp.action.DUMP_UI"
    }
}
