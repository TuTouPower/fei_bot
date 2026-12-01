package com.aifei.agent.ui

import android.content.Intent
import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import com.aifei.agent.config.PermissionHealHelper
import com.aifei.agent.service.FloatingOverlayService

/**
 * Triggered when tapping an NTAG215 NFC sticker containing URI: aifei://wake
 */
class NfcTriggerActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (PermissionHealHelper.hasOverlayPermission(this)) {
            FloatingOverlayService.start(this)
        }
        val mainIntent = Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        startActivity(mainIntent)
        finish()
    }
}
