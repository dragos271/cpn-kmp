package no.hvl.cpn.io.python

import no.hvl.cpn.io.ModelFiles
import no.hvl.cpn.io.model.compile
import no.hvl.cpn.sim.perf.Monitor
import no.hvl.cpn.sim.perf.Performance
import no.hvl.cpn.sim.perf.RunLimits
import java.io.File
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * examples/python/mm1-python.cpnd: an M/M/1 queue whose service times come from Python. Its
 * performance report must agree with queueing theory, as the CPN ML version does (PerformanceTest),
 * which checks the whole path: Python's random numbers, their seeding, and the values returned.
 */
class PythonQueueTest {
    private val folder =
        generateSequence(File("").absoluteFile) { it.parentFile }
            .map { File(it, "examples/python") }
            .first { File(it, "mm1-python.cpnd").isFile }

    @Test
    fun theQueueWithPythonServiceTimesMatchesQueueingTheory() {
        // λ = 0.01, μ = 0.02, ρ = 0.5: utilisation 0.5, L = ρ/(1-ρ) = 1, W = 1/(μ-λ) = 100, throughput λ.
        val compiled =
            ModelFiles
                .open(File(folder, "mm1-python.cpnd").readText(), "mm1-python", folder.path)
                .document
                .compile(directory = folder.path)
        val net = assertNotNull(compiled.net, compiled.problems.joinToString())
        assertNotNull(compiled.python, "the service times come from Python").check()
        val waited = compiled.expression("intTime() - c")
        val monitors =
            listOf(
                Monitor.MarkingSize("L", listOf("Queue", "Busy")),
                Monitor.MarkingSize("Utilisation", listOf("Busy")),
                Monitor.Occurrences("Throughput", "Depart"),
                Monitor.Observe("W", "Depart") { b, t -> (waited(b, t) as Number).toDouble() },
            )
        val report = Performance.replicate(net, monitors, RunLimits(untilTime = 100_000, warmup = 5_000), replications = 20, seed = 1)
        val expected = mapOf("Utilisation" to 0.5, "L" to 1.0, "W" to 100.0, "Throughput" to 0.01)
        for (s in report.summaries) {
            val value = expected.getValue(s.monitor)
            assertTrue(value in s.low..s.high, "${s.monitor}: $value should lie in the 95 % interval ${s.low}..${s.high}")
            assertTrue(abs(s.mean - value) / value < 0.05, "${s.monitor}: ${s.mean} within 5 % of $value")
        }
    }
}
