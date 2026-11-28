package no.hvl.cpn.io.python

import java.io.BufferedWriter
import java.io.File
import java.io.IOException
import java.io.OutputStreamWriter
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

public actual fun platformLauncher(): ProcessLauncher? = JvmLauncher

internal actual fun pythonCommand(): String =
    System.getenv("CPN_PYTHON")?.takeIf { it.isNotBlank() }
        ?: if (System.getProperty("os.name").orEmpty().startsWith("Windows")) "python" else "python3"

internal actual fun pythonTimeoutMillis(): Long =
    System
        .getenv("CPN_PYTHON_TIMEOUT")
        ?.toDoubleOrNull()
        ?.takeIf { it > 0 }
        ?.let { (it * 1000).toLong() } ?: 60_000

private object JvmLauncher : ProcessLauncher {
    override fun start(
        command: List<String>,
        directory: String?,
    ): LineChannel {
        val process =
            try {
                ProcessBuilder(command)
                    .directory(directory?.let(::File))
                    .start()
            } catch (e: IOException) {
                throw ProcessStartException("cannot start ${command.first()}: ${e.message}")
            }
        return JvmChannel(process)
    }

    override fun <T> locked(block: () -> T): T = synchronized(this) { block() }
}

private class JvmChannel(
    private val process: Process,
) : LineChannel {
    private val writer = BufferedWriter(OutputStreamWriter(process.outputStream, Charsets.UTF_8))
    private val stderr = StringBuffer()
    private val hook = Thread { process.destroyForcibly() }

    /** Lines from standard output, read on their own thread so an answer can be waited for with a timeout. */
    private val lines = LinkedBlockingQueue<Line>()

    private sealed interface Line {
        data class Text(
            val text: String,
        ) : Line

        data object End : Line
    }

    init {
        daemon {
            try {
                process.inputStream.bufferedReader(Charsets.UTF_8).forEachLine { lines.put(Line.Text(it)) }
            } finally {
                lines.put(Line.End)
            }
        }
        // Standard error is read on its own thread, so a chatty script cannot block on a full pipe.
        daemon { process.errorStream.bufferedReader().forEachLine { stderr.append(it).append('\n') } }
        Runtime.getRuntime().addShutdownHook(hook)
    }

    private fun daemon(body: () -> Unit) {
        Thread {
            try {
                body()
            } catch (e: IOException) {
                // The process was stopped.
            }
        }.apply {
            isDaemon = true
            start()
        }
    }

    override fun exchange(
        line: String,
        timeoutMillis: Long,
    ): String? {
        try {
            writer.write(line)
            writer.newLine()
            writer.flush()
        } catch (e: IOException) {
            // The process ended; the answer below is End, and the caller reports standard error.
        }
        return when (val answer = lines.poll(timeoutMillis, TimeUnit.MILLISECONDS)) {
            is Line.Text -> answer.text
            Line.End -> {
                lines.put(Line.End)
                null
            }
            null -> {
                close()
                throw ProcessTimeoutException("no answer within ${timeoutMillis / 1000.0} s")
            }
        }
    }

    override fun errors(): String = stderr.toString()

    override fun close() {
        runCatching { writer.close() }
        if (!process.waitFor(1, TimeUnit.SECONDS)) process.destroyForcibly()
        runCatching { Runtime.getRuntime().removeShutdownHook(hook) }
    }
}
