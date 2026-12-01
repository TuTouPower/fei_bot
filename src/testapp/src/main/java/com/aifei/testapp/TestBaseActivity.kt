package com.aifei.testapp

import androidx.appcompat.app.AppCompatActivity
import java.lang.ref.WeakReference

abstract class TestBaseActivity : AppCompatActivity() {
    override fun onResume() {
        super.onResume()
        TestActivityTracker.current = WeakReference(this)
    }

    override fun onPause() {
        if (TestActivityTracker.current?.get() === this) {
            TestActivityTracker.current = null
        }
        super.onPause()
    }
}
