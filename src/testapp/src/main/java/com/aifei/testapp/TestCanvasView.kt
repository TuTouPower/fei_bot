package com.aifei.testapp

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PointF
import android.util.AttributeSet
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.ViewConfiguration

class TestCanvasView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#1B6EF3")
        style = Paint.Style.STROKE
        strokeWidth = 8f
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val paths = mutableListOf<Path>()
    private val touchSlopSquared = ViewConfiguration.get(context).scaledTouchSlop.let { it * it }
    private var current: Path? = null
    private var canStartStroke = false
    private var doubleTapStart: PointF? = null
    private var onGesture: (String) -> Unit = {}

    private val gestures = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(event: MotionEvent): Boolean = true

        override fun onSingleTapUp(event: MotionEvent): Boolean {
            onGesture("单击")
            return true
        }

        override fun onDoubleTapEvent(event: MotionEvent): Boolean {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> doubleTapStart = PointF(event.x, event.y)
                MotionEvent.ACTION_MOVE -> {
                    // GestureDetector skips onScroll while the second tap is in progress.
                    val start = doubleTapStart
                    if (canStartStroke && start != null) {
                        val dx = event.x - start.x
                        val dy = event.y - start.y
                        if (dx * dx + dy * dy > touchSlopSquared) startStroke(start.x, start.y)
                    }
                }
            }
            return true
        }

        override fun onLongPress(event: MotionEvent) {
            if (!canStartStroke) return
            resetTouch()
            onGesture("长按")
        }

        override fun onScroll(
            down: MotionEvent?,
            event: MotionEvent,
            distanceX: Float,
            distanceY: Float
        ): Boolean {
            if (canStartStroke && down != null) startStroke(down.x, down.y)
            return current != null
        }
    })

    private val scale = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(detector: ScaleGestureDetector): Boolean {
            onGesture("缩放 %.2f".format(detector.scaleFactor))
            return true
        }
    })

    fun setGestureListener(listener: (String) -> Unit) {
        onGesture = listener
    }

    fun clear() {
        paths.clear()
        resetTouch()
        invalidate()
    }

    fun undo() {
        if (paths.isNotEmpty()) paths.removeAt(paths.lastIndex)
        invalidate()
    }

    fun pathCount() = paths.size

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val action = event.actionMasked
        if (action == MotionEvent.ACTION_DOWN) {
            resetTouch()
            canStartStroke = true
        }
        gestures.onTouchEvent(event)
        scale.onTouchEvent(event)
        if (event.pointerCount > 1 || scale.isInProgress) {
            resetTouch()
            return true
        }
        when (action) {
            MotionEvent.ACTION_MOVE -> current?.let {
                it.lineTo(event.x, event.y)
                invalidate()
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                val finished = current
                val doubleTap = doubleTapStart != null
                resetTouch()
                if (action == MotionEvent.ACTION_UP) {
                    if (finished != null) {
                        paths.add(finished)
                        onGesture("画线")
                    } else if (doubleTap) {
                        onGesture("双击")
                    }
                }
            }
        }
        return true
    }

    private fun startStroke(x: Float, y: Float) {
        current = Path().apply { moveTo(x, y) }
        canStartStroke = false
        doubleTapStart = null
    }

    private fun resetTouch() {
        canStartStroke = false
        doubleTapStart = null
        if (current != null) {
            current = null
            invalidate()
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        paths.forEach { canvas.drawPath(it, paint) }
        current?.let { canvas.drawPath(it, paint) }
    }
}
