package com.aifei.agent.service

import android.provider.Settings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32])
class AccessibilitySelfHealTest {
    private val component = "com.aifei.agent/.service.AiFeiAccessibilityService"

    @Test
    fun `bound service needs no heal`() {
        val decision = AccessibilitySelfHeal.decide(snapshot(bound = true), component)
        assertEquals(SelfHealAction.NONE, decision.action)
    }

    @Test
    fun `notifications disabled shows guidance before any rebind`() {
        val decision = AccessibilitySelfHeal.decide(
            snapshot(bound = false, notifications = false, writeSecure = true, registered = true),
            component
        )
        assertEquals(SelfHealAction.SHOW_GUIDANCE, decision.action)
    }

    @Test
    fun `write secure settings triggers rebind whether registered or not`() {
        val registered = AccessibilitySelfHeal.decide(
            snapshot(bound = false, writeSecure = true, registered = true), component
        )
        val unregistered = AccessibilitySelfHeal.decide(
            snapshot(bound = false, writeSecure = true, registered = false), component
        )
        assertEquals(SelfHealAction.REBIND, registered.action)
        assertEquals(SelfHealAction.REBIND, unregistered.action)
    }

    @Test
    fun `missing write secure settings shows guidance without looping`() {
        val registered = AccessibilitySelfHeal.decide(
            snapshot(bound = false, writeSecure = false, registered = true), component
        )
        val unregistered = AccessibilitySelfHeal.decide(
            snapshot(bound = false, writeSecure = false, registered = false), component
        )
        assertEquals(SelfHealAction.SHOW_GUIDANCE, registered.action)
        assertEquals(SelfHealAction.SHOW_GUIDANCE, unregistered.action)
    }

    @Test
    fun `registered detection matches exact component entries`() {
        assertTrue(AccessibilitySelfHeal.isRegistered("com.other/.Svc:$component", component))
        assertTrue(AccessibilitySelfHeal.isRegistered(component.uppercase(), component))
        assertFalse(AccessibilitySelfHeal.isRegistered("com.other/.Svc", component))
        assertFalse(AccessibilitySelfHeal.isRegistered(null, component))
    }

    @Test
    fun `apply rebind preserves other services and avoids duplicates`() {
        val context = RuntimeEnvironment.getApplication()
        val realComponent = AccessibilitySelfHeal.componentName(context)
        val key = Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        Settings.Secure.putString(context.contentResolver, key, "com.other/.Svc")
        AccessibilitySelfHeal.applyRebind(context, realComponent)
        AccessibilitySelfHeal.applyRebind(context, realComponent)
        val after = Settings.Secure.getString(context.contentResolver, key)
        assertTrue(after.contains("com.other/.Svc"))
        assertEquals(1, after.split(":").count { it.equals(realComponent, ignoreCase = true) })
    }

    @Test
    fun `retry policy stops looping then recovers after cooldown`() {
        assertTrue(SelfHealRetryPolicy.allow(0, 0L))
        assertTrue(SelfHealRetryPolicy.allow(SelfHealRetryPolicy.MAX_ATTEMPTS - 1, 0L))
        assertFalse(SelfHealRetryPolicy.allow(SelfHealRetryPolicy.MAX_ATTEMPTS, 0L))
        assertFalse(SelfHealRetryPolicy.allow(SelfHealRetryPolicy.MAX_ATTEMPTS, SelfHealRetryPolicy.COOLDOWN_MS - 1))
        assertTrue(SelfHealRetryPolicy.allow(SelfHealRetryPolicy.MAX_ATTEMPTS, SelfHealRetryPolicy.COOLDOWN_MS))
    }

    private fun snapshot(
        bound: Boolean = false,
        notifications: Boolean = true,
        writeSecure: Boolean = false,
        registered: Boolean = false
    ) = AccessibilitySnapshot(
        serviceBound = bound,
        enabledServices = if (registered) component else null,
        hasWriteSecureSettings = writeSecure,
        notificationsEnabled = notifications
    )
}
