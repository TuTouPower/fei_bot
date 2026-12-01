package com.aifei.testapp

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.util.AttributeSet
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View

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
    private var current: Path? = null
    private var onGesture: (String) -> Unit = {}

    private val gestures = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(event: MotionEvent): Boolean = true

        override fun onSingleTapUp(event: MotionEvent): Boolean {
            onGesture("单击")
            return true
        }

        override fun onDoubleTap(event: MotionEvent): Boolean {
            onGesture("双击")
            return true
        }

        override fun onLongPress(event: MotionEvent) {
            onGesture("长按")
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
        current = null
        invalidate()
    }

    fun undo() {
        if (paths.isNotEmpty()) paths.removeAt(paths.lastIndex)
        invalidate()
    }

    fun pathCount() = paths.size

    override fun onTouchEvent(event: MotionEvent): Boolean {
        gestures.onTouchEvent(event)
        scale.onTouchEvent(event)
        if (event.pointerCount > 1 || scale.isInProgress) {
            current = null
            return true
        }
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                current = Path().apply { moveTo(event.x, event.y) }
                invalidate()
            }
            MotionEvent.ACTION_MOVE -> {
                current?.lineTo(event.x, event.y)
                invalidate()
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                current?.let {
                    paths.add(it)
                    onGesture("画线")
                }
                current = null
                invalidate()
            }
        }
        return true
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        paths.forEach { canvas.drawPath(it, paint) }
        current?.let { canvas.drawPath(it, paint) }
    }
}
