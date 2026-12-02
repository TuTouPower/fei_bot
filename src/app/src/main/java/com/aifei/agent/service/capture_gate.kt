package com.aifei.agent.service

internal object CaptureGate {
    fun shouldCapture(isInteractive: Boolean, isKeyguardLocked: Boolean): Boolean =
        isInteractive && !isKeyguardLocked
}
