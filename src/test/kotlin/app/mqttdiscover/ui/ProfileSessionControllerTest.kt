package app.mqttdiscover.ui

import app.mqttdiscover.core.Qos
import app.mqttdiscover.core.SubscriptionSpec
import app.mqttdiscover.profiles.sampleProfile
import kotlin.test.Test
import kotlin.test.assertEquals

class ProfileSessionControllerTest {
    private val loads = mutableListOf<List<SubscriptionSpec>>()
    private val c = ProfileSessionController { loads += it }
    private val old = sampleProfile().copy(subscriptions = listOf(SubscriptionSpec("old/#", Qos.AT_LEAST_ONCE)))
    private val new = old.copy(subscriptions = listOf(SubscriptionSpec("new/#", Qos.AT_LEAST_ONCE)))

    @Test
    fun `defaults saved while connected apply at the next explicit connect`() {
        c.onSaved(old, new, idle = false)
        assertEquals(emptyList(), loads)
        c.beforeExplicitConnect(new)
        assertEquals(listOf(new.subscriptions), loads)
        c.beforeExplicitConnect(new)
        assertEquals(1, loads.size, "applied once")
    }

    @Test
    fun `defaults saved while idle apply at once`() {
        c.onSaved(old, new, idle = true)
        assertEquals(listOf(new.subscriptions), loads)
        c.beforeExplicitConnect(new)
        assertEquals(1, loads.size)
    }

    @Test
    fun `the last of several saves wins`() {
        val newer = new.copy(subscriptions = listOf(SubscriptionSpec("newer/#", Qos.AT_MOST_ONCE)))
        c.onSaved(old, new, idle = false)
        c.onSaved(new, newer, idle = false)
        c.beforeExplicitConnect(newer)
        assertEquals(listOf(newer.subscriptions), loads)
    }

    @Test
    fun `strip-only edits survive a reconnect when saved defaults did not change`() {
        c.onSaved(old, old.copy(host = "b.example"), idle = false)
        c.beforeExplicitConnect(old)
        assertEquals(emptyList(), loads)
    }

    @Test
    fun `switching profiles drops the pending defaults`() {
        c.onSaved(old, new, idle = false)
        c.onActiveProfileChanged("2")
        c.beforeExplicitConnect(new)
        assertEquals(emptyList(), loads)
    }

    @Test
    fun `pending defaults of one profile never load into another`() {
        c.onSaved(old, new, idle = false)
        c.beforeExplicitConnect(sampleProfile(id = "2", name = "staging"))
        assertEquals(emptyList(), loads)
    }

    @Test
    fun `deleting the active profile leaves nothing pending`() {
        c.onSaved(old, null, idle = false)
        c.beforeExplicitConnect(old)
        assertEquals(emptyList(), loads)
    }
}
