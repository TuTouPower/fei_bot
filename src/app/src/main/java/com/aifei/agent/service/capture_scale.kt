package com.aifei.agent.service

import android.graphics.Bitmap
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import kotlin.math.roundToInt

internal data class JpegFrame(val jpeg: ByteArray, val screenWidth: Int, val screenHeight: Int)

/** 端侧模型按需截图与开发期共享推流的分辨率缩放与 JPEG 编码策略（只缩不放，保持原始屏幕宽高元数据）。 */
internal object ScreenshotScalePolicy {
    private const val JPEG_QUALITY = 75

    fun scaleByShortSide(width: Int, height: Int, maxShortSidePx: Int): Pair<Int, Int> =
        scaleByReferenceEdge(width, height, minOf(width, height), maxShortSidePx)

    fun scaleByLongSide(width: Int, height: Int, maxLongSidePx: Int): Pair<Int, Int> =
        scaleByReferenceEdge(width, height, maxOf(width, height), maxLongSidePx)

    fun encodeByShortSide(bitmap: Bitmap, maxShortSidePx: Int): JpegFrame? {
        val (targetWidth, targetHeight) = scaleByShortSide(bitmap.width, bitmap.height, maxShortSidePx)
        return encodeWithTargetSize(bitmap, targetWidth, targetHeight)
    }

    fun encodeByLongSide(bitmap: Bitmap, maxLongSidePx: Int): JpegFrame? {
        val (targetWidth, targetHeight) = scaleByLongSide(bitmap.width, bitmap.height, maxLongSidePx)
        return encodeWithTargetSize(bitmap, targetWidth, targetHeight)
    }

    fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString("") { "%02x".format(it) }

    private fun encodeWithTargetSize(bitmap: Bitmap, targetWidth: Int, targetHeight: Int): JpegFrame? {
        val scaled = if (targetWidth != bitmap.width || targetHeight != bitmap.height) {
            Bitmap.createScaledBitmap(bitmap, targetWidth, targetHeight, true)
        } else {
            bitmap
        }
        return try {
            val jpeg = ByteArrayOutputStream()
            if (!scaled.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, jpeg)) return null
            JpegFrame(jpeg.toByteArray(), bitmap.width, bitmap.height)
        } finally {
            if (scaled !== bitmap) scaled.recycle()
        }
    }

    private fun scaleByReferenceEdge(
        width: Int,
        height: Int,
        referenceEdge: Int,
        maxEdgePx: Int,
    ): Pair<Int, Int> {
        if (width <= 0 || height <= 0 || maxEdgePx <= 0 || referenceEdge <= maxEdgePx) {
            return width to height
        }
        val ratio = maxEdgePx.toFloat() / referenceEdge.toFloat()
        val scaledWidth = (width * ratio).roundToInt().coerceAtLeast(1)
        val scaledHeight = (height * ratio).roundToInt().coerceAtLeast(1)
        return scaledWidth to scaledHeight
    }
}
