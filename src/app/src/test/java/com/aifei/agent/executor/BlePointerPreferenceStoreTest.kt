package com.aifei.agent.executor

import android.view.LayoutInflater
import android.widget.RadioGroup
import com.aifei.agent.R
import com.aifei.agent.ui.bindBlePointerPolicy
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32])
class BlePointerPreferenceStoreTest {

    @Test
    fun `policy and per-device probe results survive SharedPreferences reload`() {
        val context = RuntimeEnvironment.getApplication()
        val store = SharedPrefsBlePointerPreferenceStore(context)
        assertEquals(BlePointerPolicy.AUTO, store.loadPolicy())
        assertEquals(BleAbsProbeOutcome.UNKNOWN, store.loadDeviceProbe("dev-a"))

        store.savePolicy(BlePointerPolicy.FORCE_REL)
        store.saveDeviceProbe("dev-a", BleAbsProbeOutcome.UNSUPPORTED)
        store.saveDeviceProbe("dev-b", BleAbsProbeOutcome.SUPPORTED)

        val reloaded = SharedPrefsBlePointerPreferenceStore(context)
        assertEquals(BlePointerPolicy.FORCE_REL, reloaded.loadPolicy())
        assertEquals(BleAbsProbeOutcome.UNSUPPORTED, reloaded.loadDeviceProbe("dev-a"))
        assertEquals(BleAbsProbeOutcome.SUPPORTED, reloaded.loadDeviceProbe("dev-b"))

        reloaded.clearDeviceProbe("dev-a")
        assertEquals(BleAbsProbeOutcome.UNKNOWN, reloaded.loadDeviceProbe("dev-a"))
        assertEquals(BleAbsProbeOutcome.SUPPORTED, reloaded.loadDeviceProbe("dev-b"))
    }

    @Test
    fun `settings radio group persists manual bluetooth pointer policy and clears probe on auto`() {
        val context = RuntimeEnvironment.getApplication()
        context.setTheme(R.style.Theme_AiFei)
        val store = SharedPrefsBlePointerPreferenceStore(context)
        val deviceKey = SharedPrefsBlePointerPreferenceStore.currentDeviceKey()
        store.saveDeviceProbe(deviceKey, BleAbsProbeOutcome.UNSUPPORTED)

        val root = LayoutInflater.from(context).inflate(R.layout.activity_agent_settings, null)
        val group = root.findViewById<RadioGroup>(R.id.rgBlePointerPolicy)
        val observed = mutableListOf<BlePointerPolicy>()
        bindBlePointerPolicy(group, store, deviceKey) { observed.add(it) }
        assertEquals(R.id.rbBlePointerAuto, group.checkedRadioButtonId)

        group.check(R.id.rbBlePointerRel)
        assertEquals(BlePointerPolicy.FORCE_REL, store.loadPolicy())

        group.check(R.id.rbBlePointerAbs)
        assertEquals(BlePointerPolicy.FORCE_ABS, store.loadPolicy())

        group.check(R.id.rbBlePointerAuto)
        assertEquals(BlePointerPolicy.AUTO, store.loadPolicy())
        assertEquals(BleAbsProbeOutcome.UNKNOWN, store.loadDeviceProbe(deviceKey))
        assertEquals(
            listOf(BlePointerPolicy.FORCE_REL, BlePointerPolicy.FORCE_ABS, BlePointerPolicy.AUTO),
            observed,
        )
    }
}
