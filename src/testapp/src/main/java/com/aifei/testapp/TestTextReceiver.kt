package com.aifei.testapp

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.widget.EditText

class TestTextReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (!BroadcastAuthorization.isAuthorized(context, intent, ACTION_SET_TEXT)) return
        val text = intent.getStringExtra("text").orEmpty()
        val activity = TestActivityTracker.current?.get() ?: return
        val field = activity.currentFocus as? EditText ?: return
        field.setText(text)
        field.setSelection(text.length)
    }

    companion object {
        const val ACTION_SET_TEXT = "com.aifei.testapp.action.SET_TEXT"
    }
}
