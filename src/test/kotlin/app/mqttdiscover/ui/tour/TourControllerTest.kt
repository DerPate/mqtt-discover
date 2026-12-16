package app.mqttdiscover.ui.tour

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TourControllerTest {
    private val ends = mutableListOf<Pair<TourOrigin, TourEnd>>()
    private val tour = TourController { origin, end -> ends += origin to end }

    @Test
    fun `walks eight stops in order and ends with done`() {
        tour.start(TourOrigin.ABOUT)
        assertTrue(tour.running)
        assertEquals(TourStop.WORKSPACES, tour.step)
        assertEquals(0, tour.index)
        repeat(7) { tour.next() }
        assertEquals(TourStop.STATUS, tour.step)
        tour.next()
        assertEquals(TourStop.STATUS, tour.step, "Next on the last stop does nothing")
        tour.done()
        assertEquals(listOf(TourOrigin.ABOUT to TourEnd.DONE), ends)
        assertFalse(tour.running)
        assertNull(tour.step)
        assertNull(tour.origin)
    }

    @Test
    fun `back on the first stop does nothing`() {
        tour.start(TourOrigin.ABOUT)
        tour.back()
        assertEquals(TourStop.WORKSPACES, tour.step)
        tour.next()
        tour.back()
        assertEquals(TourStop.WORKSPACES, tour.step)
    }

    @Test
    fun `skip ends from any stop`() {
        tour.start(TourOrigin.WELCOME)
        tour.next()
        tour.skip()
        assertEquals(listOf(TourOrigin.WELCOME to TourEnd.SKIPPED), ends)
        assertFalse(tour.running)
    }

    @Test
    fun `create profile is offered only from the welcome card`() {
        tour.start(TourOrigin.ABOUT)
        repeat(7) { tour.next() }
        tour.createProfile()
        assertTrue(ends.isEmpty())
        assertTrue(tour.running)
        tour.done()
        ends.clear()

        tour.start(TourOrigin.WELCOME)
        tour.createProfile()
        assertTrue(ends.isEmpty(), "only on the last stop")
        repeat(7) { tour.next() }
        tour.createProfile()
        assertEquals(listOf(TourOrigin.WELCOME to TourEnd.CREATE_PROFILE), ends)
    }

    @Test
    fun `start while running restarts at the first stop`() {
        tour.start(TourOrigin.WELCOME)
        tour.next()
        tour.start(TourOrigin.ABOUT)
        assertEquals(TourStop.WORKSPACES, tour.step)
        assertEquals(TourOrigin.ABOUT, tour.origin)
        assertTrue(ends.isEmpty())
    }

    @Test
    fun `ending twice reports once`() {
        tour.start(TourOrigin.ABOUT)
        tour.skip()
        tour.skip()
        tour.done()
        assertEquals(1, ends.size)
    }
}
