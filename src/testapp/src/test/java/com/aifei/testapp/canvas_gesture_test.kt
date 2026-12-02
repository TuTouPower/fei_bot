package com.aifei.testapp

import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.widget.TextView
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32])
class CanvasGestureTest {
    private lateinit var controller: ActivityController<TestCanvasActivity>
    private lateinit var canvas: TestCanvasView
    private lateinit var status: TextView
    private var downTime = 0L

    @Before
    fun setUp() {
        controller = Robolectric.buildActivity(TestCanvasActivity::class.java).setup()
        canvas = controller.get().findViewById(R.id.canvasView)
        status = controller.get().findViewById(R.id.tvCanvasStatus)
    }

    @After
    fun tearDown() {
        controller.close()
    }

    @Test
    fun `single tap with slight motion leaves the canvas empty`() {
        send(MotionEvent.ACTION_DOWN, 40f to 40f)
        send(MotionEvent.ACTION_MOVE, 41f to 40f)
        send(MotionEvent.ACTION_UP, 41f to 40f)
        advance(ViewConfiguration.getDoubleTapTimeout().toLong())

        assertStatus("手势：单击 / 笔画：0", 0)
    }

    @Test
    fun `horizontal drag immediately after a tap still draws a stroke`() {
        tapBeforeSecondTouch()
        send(MotionEvent.ACTION_MOVE, 120f to 40f)
        send(MotionEvent.ACTION_UP, 120f to 40f)

        assertStatus("手势：画线 / 笔画：1", 1)
    }

    @Test
    fun `double tap and vertical drag still scales without drawing`() {
        tapBeforeSecondTouch()
        send(MotionEvent.ACTION_MOVE, 40f to 120f)
        send(MotionEvent.ACTION_MOVE, 40f to 180f)
        val scaleStatus = assertScaleFeedback()
        send(MotionEvent.ACTION_UP, 40f to 180f)

        assertStatus(scaleStatus, 0)
    }

    @Test
    fun `double tap feedback survives the second release`() {
        repeat(2) {
            send(MotionEvent.ACTION_DOWN, 40f to 40f)
            send(MotionEvent.ACTION_UP, 40f to 40f)
            advance(60)
        }

        assertStatus("手势：双击 / 笔画：0", 0)
    }

    @Test
    fun `long press with later motion is not a stroke`() {
        send(MotionEvent.ACTION_DOWN, 40f to 40f)
        advance(ViewConfiguration.getLongPressTimeout().toLong())
        assertStatus("手势：长按 / 笔画：0", 0)

        send(MotionEvent.ACTION_MOVE, 120f to 100f)
        send(MotionEvent.ACTION_UP, 120f to 100f)

        assertStatus("手势：长按 / 笔画：0", 0)
    }

    @Test
    fun `cancelling a preview leaves the committed stroke and its feedback`() {
        drawStroke()
        startStroke()
        send(MotionEvent.ACTION_CANCEL, 120f to 100f)
        advance(ViewConfiguration.getLongPressTimeout().toLong())

        assertStatus("手势：画线 / 笔画：1", 1)
        click(R.id.btnCanvasUndo)
        assertStatus("已撤销 / 笔画：0", 0)
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun `drawing commits once at release and the buttons update the count`() {
        val blankPixel = strokeMidpointPixel()
        startStroke()
        send(MotionEvent.ACTION_MOVE, 160f to 130f)
        assertStatus("等待手势", 0)
        send(MotionEvent.ACTION_UP, 160f to 130f)
        assertStatus("手势：画线 / 笔画：1", 1)
        assertNotEquals(blankPixel, strokeMidpointPixel())

        drawStroke()
        assertStatus("手势：画线 / 笔画：2", 2)
        click(R.id.btnCanvasUndo)
        assertStatus("已撤销 / 笔画：1", 1)
        click(R.id.btnCanvasClear)
        assertStatus("画板已清空", 0)
        assertEquals(blankPixel, strokeMidpointPixel())
        click(R.id.btnCanvasUndo)
        assertStatus("已撤销 / 笔画：0", 0)
    }

    @Test
    fun `pinch discards an active stroke and lifting one finger does not resume it`() {
        startStroke()
        val secondPointer = 1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT
        send(MotionEvent.ACTION_POINTER_DOWN or secondPointer, 120f to 100f, 200f to 100f)
        send(MotionEvent.ACTION_MOVE, 80f to 100f, 250f to 100f)
        send(MotionEvent.ACTION_MOVE, 40f to 100f, 280f to 100f)
        val scaleStatus = assertScaleFeedback()

        send(MotionEvent.ACTION_POINTER_UP or secondPointer, 40f to 100f, 280f to 100f)
        send(MotionEvent.ACTION_MOVE, 130f to 150f)
        send(MotionEvent.ACTION_UP, 130f to 150f)
        assertStatus(scaleStatus, 0)

        drawStroke()
        assertStatus("手势：画线 / 笔画：1", 1)
    }

    private fun startStroke() {
        send(MotionEvent.ACTION_DOWN, 40f to 40f)
        send(MotionEvent.ACTION_MOVE, 120f to 100f)
    }

    private fun tapBeforeSecondTouch() {
        send(MotionEvent.ACTION_DOWN, 40f to 40f)
        send(MotionEvent.ACTION_UP, 40f to 40f)
        advance(60)
        send(MotionEvent.ACTION_DOWN, 40f to 40f)
    }

    private fun drawStroke() {
        startStroke()
        send(MotionEvent.ACTION_UP, 120f to 100f)
    }

    private fun click(id: Int) {
        assertTrue(controller.get().findViewById<View>(id).performClick())
    }

    private fun assertStatus(text: String, count: Int) {
        assertEquals(text, status.text.toString())
        assertEquals(count, canvas.pathCount())
    }

    private fun assertScaleFeedback(): String {
        val feedback = status.text.toString()
        assertTrue(feedback, feedback.matches(Regex("手势：缩放 [0-9]+[.,][0-9]{2} / 笔画：0")))
        return feedback
    }

    private fun strokeMidpointPixel(): Int {
        val bitmap = Bitmap.createBitmap(200, 180, Bitmap.Config.ARGB_8888)
        return try {
            canvas.draw(Canvas(bitmap))
            bitmap.getPixel(80, 70)
        } finally {
            bitmap.recycle()
        }
    }

    private fun advance(millis: Long) {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(millis))
    }

    private fun send(action: Int, vararg points: Pair<Float, Float>) {
        advance(16)
        val now = SystemClock.uptimeMillis()
        if (action == MotionEvent.ACTION_DOWN) downTime = now
        val properties = Array(points.size) { index ->
            MotionEvent.PointerProperties().apply {
                id = index
                toolType = MotionEvent.TOOL_TYPE_FINGER
            }
        }
        val coordinates = Array(points.size) { index ->
            MotionEvent.PointerCoords().apply {
                x = points[index].first
                y = points[index].second
                pressure = 1f
                size = 1f
            }
        }
        val event = MotionEvent.obtain(
            downTime, now, action, points.size, properties, coordinates,
            0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0
        )
        try {
            assertTrue(canvas.dispatchTouchEvent(event))
        } finally {
            event.recycle()
        }
    }
}
