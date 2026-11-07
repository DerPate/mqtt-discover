package app.mqttdiscover.testing

/**
 * Wall-clock budgets in tests. The budgets are the ones measured on the development machine; a slower machine passes
 * a factor that multiplies all of them (`./gradlew test -PperfBudgetFactor=10`, as the OneDev jobs do), so CI still
 * catches large regressions without failing on a shared agent.
 */
class PerfBudget(val factor: Double) {
    fun ms(budget: Long): Long = (budget * factor).toLong()

    /** Text for a failed assertion: the scaled budget and, when scaled, the measured one it came from. */
    fun describe(budget: Long): String = if (factor == 1.0) "$budget ms" else "${ms(budget)} ms ($budget ms × $factor)"

    companion object {
        /** From the `perf.budgetFactor` system property; values below 1 or not numbers count as 1, never tightening a budget. */
        val current = PerfBudget(factorOf(System.getProperty("perf.budgetFactor")))

        fun factorOf(raw: String?): Double = raw?.toDoubleOrNull()?.takeIf { it >= 1.0 } ?: 1.0
    }
}
