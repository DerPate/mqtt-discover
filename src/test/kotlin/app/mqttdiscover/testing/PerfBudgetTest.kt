package app.mqttdiscover.testing

import kotlin.test.Test
import kotlin.test.assertEquals

class PerfBudgetTest {
    @Test
    fun `without a factor the budget is the measured one`() {
        assertEquals(1.0, PerfBudget.factorOf(null))
        assertEquals(50, PerfBudget(1.0).ms(50))
    }

    @Test
    fun `a factor scales every budget`() {
        assertEquals(10.0, PerfBudget.factorOf("10"))
        assertEquals(500, PerfBudget(10.0).ms(50))
        assertEquals(30_000, PerfBudget(10.0).ms(3_000))
    }

    @Test
    fun `a factor below 1 or not a number never tightens the budget`() {
        assertEquals(1.0, PerfBudget.factorOf("0.5"))
        assertEquals(1.0, PerfBudget.factorOf("fast"))
    }
}
