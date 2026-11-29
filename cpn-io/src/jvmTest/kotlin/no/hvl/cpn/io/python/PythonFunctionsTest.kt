package no.hvl.cpn.io.python

import no.hvl.cpn.io.ModelFiles
import no.hvl.cpn.lang.eval.ExternalFunctionException
import no.hvl.cpn.sim.Simulator
import java.io.File
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Python functions in models (F13), with a real Python. JVM only: other platforms cannot start
 * processes and use the CPN ML bodies. Needs `python3` (or `CPN_PYTHON`); CI runners have it.
 */
class PythonFunctionsTest {
    private val directory: File = createTempDirectory("cpn-python").toFile()

    /** A one-place model: Draw puts the external function's results on Out, Count runs out after 5 draws. */
    private fun model(
        declarations: String,
        draw: String,
    ): String =
        """
        {
          "format": "cpn-document", "version": 1, "name": "Draws",
          "declarations": ${jsonString("colset INT = int; colset N = int with 0..5; var n : N;\n$declarations")},
          "pages": [{
            "id": "Page", "name": "Page",
            "places": [
              { "id": "Left", "name": "Left", "colset": "N", "init": "1`5", "x": 0, "y": 0 },
              { "id": "Out", "name": "Out", "colset": "INT", "init": "", "x": 200, "y": 0 }
            ],
            "transitions": [{ "id": "Draw", "name": "Draw", "guard": "n > 0", "x": 100, "y": 0 }],
            "arcs": [
              { "id": "a1", "place": "Left", "transition": "Draw", "direction": "in", "inscription": "n" },
              { "id": "a2", "place": "Left", "transition": "Draw", "direction": "out", "inscription": "n - 1" },
              { "id": "a3", "place": "Out", "transition": "Draw", "direction": "out", "inscription": ${jsonString(draw)} }
            ]
          }]
        }
        """.trimIndent()

    private fun jsonString(s: String) = "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n") + "\""

    private fun open(
        declarations: String,
        draw: String,
    ) = ModelFiles.open(model(declarations, draw), "Draws", directory.path)

    private fun outAfterRun(
        declarations: String,
        draw: String,
        seed: Long,
    ): String {
        val model = open(declarations, draw)
        val simulator = Simulator(assertNotNull(model.net), seed)
        val result = simulator.run(10)
        val out =
            simulator.flatNet.net.pages
                .single()
                .places
                .single { it.name.contains("Out") }
        return result.marking.tokensOf(out)
    }

    @Test
    fun annotationsAreFoundBeforeFunctions() {
        val text =
            """
            (* @python lab.py delay_section *)
            fun delaySection (s : INT) : int = 30;
            (* an ordinary comment *) fun other x = x;
            (*@python   /abs/path/x.py   f2*)fun g' () : int = 1;
            """.trimIndent()
        assertEquals(
            listOf(PythonBinding("delaySection", "lab.py", "delay_section"), PythonBinding("g'", "/abs/path/x.py", "f2")),
            PythonFunctions.annotations(text),
        )
    }

    @Test
    fun filesAreFoundNextToTheModel() {
        assertEquals("/models/lab.py", PythonFunctions.resolve("lab.py", "/models"))
        assertEquals("/data/lab.py", PythonFunctions.resolve("/data/lab.py", "/models"))
        assertEquals("C:\\data\\lab.py", PythonFunctions.resolve("C:\\data\\lab.py", "C:\\models"))
        assertEquals("lab.py", PythonFunctions.resolve("lab.py", null))
        assertEquals("/models", ModelFiles.directoryOf("/models/lab.cpn"))
        assertEquals(null, ModelFiles.directoryOf("lab.cpn"))
    }

    @Test
    fun pythonComputesTheValuesAndRepeatsThemForTheSameSeed() {
        File(directory, "draws.py").writeText(
            """
            import random
            def draw(n, scale):
                return n * scale + random.randint(0, 1000)
            """.trimIndent(),
        )
        val declarations = "(* @python draws.py draw *)\nfun draw (n : INT, scale : INT) : int = 0;"
        val a = outAfterRun(declarations, "draw (n, 10000)", seed = 1)
        assertEquals(a, outAfterRun(declarations, "draw (n, 10000)", seed = 1), "same seed, same draws")
        assertNotEquals(a, outAfterRun(declarations, "draw (n, 10000)", seed = 2), "another seed, other draws")
        // n * 10000 shows Python got both arguments: one draw for each n from 1 to 5.
        val values = a.split("++").map { it.substringAfter('`').trim().toInt() }
        assertEquals((1..5).toList(), values.map { it / 10000 }.sorted(), a)
    }

    @Test
    fun aChangedFileIsLoadedAgain() {
        val file = File(directory, "value.py")
        file.writeText("def value():\n    return 1\n")
        val declarations = "(* @python value.py value *)\nfun value () : int = 0;"
        assertEquals("5`1", outAfterRun(declarations, "value ()", 1))
        file.writeText("def value():\n    return 2\n")
        file.setLastModified(file.lastModified() + 2000)
        assertEquals("5`2", outAfterRun(declarations, "value ()", 1))
    }

    @Test
    fun mistakesAreReportedBeforeTheRun() {
        val missingFile = open("(* @python nowhere.py f *)\nfun f () : int = 0;", "f ()")
        val e1 = assertFailsWith<ExternalFunctionException> { missingFile.python!!.check() }
        assertTrue("FileNotFoundError" in e1.message!! && "nowhere.py" in e1.message!!, e1.message)

        File(directory, "empty.py").writeText("x = 1\n")
        val missingFunction = open("(* @python empty.py f *)\nfun f () : int = 0;", "f ()")
        val e2 = assertFailsWith<ExternalFunctionException> { missingFunction.python!!.check() }
        assertTrue("defines no function f" in e2.message!!, e2.message)
    }

    @Test
    fun aValueThatCannotBeSentBackIsAnErrorAndPythonKeepsRunning() {
        File(directory, "odd.py").writeText("def odd():\n    return object()\ndef fine():\n    return 4\n")
        val python =
            PythonFunctions(
                listOf(PythonBinding("odd", "odd.py", "odd"), PythonBinding("fine", "odd.py", "fine")),
                directory.path,
                assertNotNull(platformLauncher()),
            )
        val e = assertFailsWith<ExternalFunctionException> { python.lookup("odd")!!.call(emptyList()) }
        assertTrue("odd in odd.py raised TypeError: cannot return" in e.message!!, e.message)
        assertEquals(4L, python.lookup("fine")!!.call(emptyList()))
    }

    @Test
    fun printingInPythonDoesNotDisturbTheModel() {
        File(directory, "chatty.py").writeText("def chatty():\n    print('hello from Python')\n    return 3\n")
        assertEquals("5`3", outAfterRun("(* @python chatty.py chatty *)\nfun chatty () : int = 0;", "chatty ()", 1))
    }

    private fun writeDraws() =
        File(directory, "draws.py").writeText(
            """
            import random
            def draw(n, scale):
                return n * scale + random.randint(0, 1000)
            """.trimIndent(),
        )

    private val draws = "(* @python draws.py draw *)\nfun draw (n : INT, scale : INT) : int = 0;"

    @Test
    fun simulationsCallingPythonInTurnKeepTheirOwnRandomNumbers() {
        writeDraws()
        val alone = outAfterRun(draws, "draw (n, 10000)", seed = 1)
        // Two models (two sessions in the one Python process) step in turn: A's draws must not change.
        val a = Simulator(assertNotNull(open(draws, "draw (n, 10000)").net), 1)
        val b = Simulator(assertNotNull(open(draws, "draw (n, 10000)").net), 2)
        repeat(10) {
            a.step()
            b.step()
        }
        val out =
            a.flatNet.net.pages
                .single()
                .places
                .single { it.name.contains("Out") }
        assertEquals(alone, a.marking.tokensOf(out))
    }

    @Test
    fun simulationsOnTwoThreadsGetTheSameResultsAsOneAfterTheOther() {
        writeDraws()
        val expected = listOf(1L, 2L).associateWith { outAfterRun(draws, "draw (n, 10000)", it) }
        val results = java.util.concurrent.ConcurrentHashMap<Long, MutableList<String>>()
        val threads =
            listOf(1L, 2L).map { seed ->
                Thread {
                    repeat(20) {
                        results.getOrPut(seed) { java.util.Collections.synchronizedList(mutableListOf()) } +=
                            outAfterRun(draws, "draw (n, 10000)", seed)
                    }
                }.apply { start() }
            }
        threads.forEach { it.join() }
        for (seed in listOf(1L, 2L)) assertEquals(List(20) { expected.getValue(seed) }, results.getValue(seed), "seed $seed")
    }

    @Test
    fun aCallThatTakesTooLongStopsPythonAndTheNextCallStartsItAgain() {
        File(directory, "slow.py").writeText("import time\ndef slow():\n    time.sleep(30)\n    return 1\ndef fast():\n    return 7\n")
        val python =
            PythonFunctions(
                listOf(PythonBinding("slow", "slow.py", "slow"), PythonBinding("fast", "slow.py", "fast")),
                directory.path,
                assertNotNull(platformLauncher()),
                timeoutMillis = 1000,
            )
        val started = System.nanoTime()
        val e = assertFailsWith<ExternalFunctionException> { python.lookup("slow")!!.call(emptyList()) }
        assertTrue("slow in slow.py did not answer within 1.0 s" in e.message!!, e.message)
        assertTrue(System.nanoTime() - started < 10_000_000_000, "stopped well before the 30 s sleep ends")
        assertEquals(7L, python.lookup("fast")!!.call(emptyList()))
    }

    private val hasNumpy: Boolean by lazy {
        runCatching { ProcessBuilder(pythonCommand(), "-c", "import numpy").start().waitFor() == 0 }.getOrDefault(false)
    }

    @Test
    fun numpyValuesAreConvertedAndItsRandomNumbersFollowTheSeed() {
        if (!hasNumpy) {
            // CI installs NumPy, so there a missing NumPy is a failure rather than a silent skip.
            assertTrue(System.getenv("CI") == null, "NumPy is not installed for ${pythonCommand()}")
            println("NumPy is not installed for ${pythonCommand()}: skipped")
            return
        }
        File(directory, "np_draws.py").writeText(
            """
            import numpy as np
            def draw(n, scale):
                return n * scale + np.random.randint(0, 1000)
            def vector():
                return np.arange(3)
            def mean():
                return np.mean([1.0, 2.0])
            """.trimIndent(),
        )
        val declarations = "(* @python np_draws.py draw *)\nfun draw (n : INT, scale : INT) : int = 0;"
        val a = outAfterRun(declarations, "draw (n, 10000)", seed = 1)
        assertEquals(a, outAfterRun(declarations, "draw (n, 10000)", seed = 1), "same seed, same NumPy draws")
        assertNotEquals(a, outAfterRun(declarations, "draw (n, 10000)", seed = 2), "another seed, other NumPy draws")
        val python =
            PythonFunctions(
                listOf(PythonBinding("vector", "np_draws.py", "vector"), PythonBinding("mean", "np_draws.py", "mean")),
                directory.path,
                assertNotNull(platformLauncher()),
            )
        assertEquals(listOf(0L, 1L, 2L), python.lookup("vector")!!.call(emptyList()), "an array becomes a list")
        assertEquals(1.5, python.lookup("mean")!!.call(emptyList()), "numpy.float64 becomes a real")
    }
}
