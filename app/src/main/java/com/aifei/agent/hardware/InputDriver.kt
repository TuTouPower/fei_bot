package com.aifei.agent.hardware

import com.aifei.agent.model.ScreenSnapshot

/**
 * Unified physical input driver abstraction.
 * Phase 1 uses AccessibilityInputDriver; Phase 2 will switch/fallback to Esp32BleStub (BLE HID).
 */
interface InputDriver {
    val name: String
    suspend fun isReady(): Boolean
    suspend fun captureScreen(): ScreenSnapshot?
    suspend fun tap(nx: Int, ny: Int): Boolean
    suspend fun longPress(nx: Int, ny: Int): Boolean
    suspend fun swipe(nx1: Int, ny1: Int, nx2: Int, ny2: Int, durationMs: Long): Boolean
    suspend fun inputText(nx: Int, ny: Int, text: String): Boolean
    suspend fun pressBack(): Boolean
    suspend fun pressHome(): Boolean
    suspend fun pressRecents(): Boolean
    suspend fun openApp(appQuery: String): Boolean
}
