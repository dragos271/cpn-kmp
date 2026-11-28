package no.hvl.cpn.io.python

/** A running process that reads and writes lines of text (F13: the Python process). */
public interface LineChannel {
    /**
     * Sends [line] and returns the line the process answers with, or null if it has ended.
     * @throws ProcessTimeoutException if no answer comes within [timeoutMillis]; the process is then stopped.
     */
    public fun exchange(
        line: String,
        timeoutMillis: Long,
    ): String?

    /** What the process wrote to standard error so far (for error messages). */
    public fun errors(): String

    public fun close()
}

/** Starts processes; only where the platform can (the JVM: the command line and the desktop app). */
public fun interface ProcessLauncher {
    /**
     * Starts [command] in [directory] (null: the current directory).
     * @throws ProcessStartException if it cannot be started, e.g. Python is not installed.
     */
    public fun start(
        command: List<String>,
        directory: String?,
    ): LineChannel

    /**
     * Runs [block] while no other thread runs a block of this launcher: exchanges with a shared
     * process must not interleave, or one caller would read another's answer.
     */
    public fun <T> locked(block: () -> T): T = block()
}

public class ProcessStartException(
    message: String,
) : RuntimeException(message)

public class ProcessTimeoutException(
    message: String,
) : RuntimeException(message)

/** This platform's launcher, or null where processes cannot be started (browser, Node, native for now). */
public expect fun platformLauncher(): ProcessLauncher?

/** The Python command: `CPN_PYTHON` if set, otherwise `python3` (`python` on Windows). */
internal expect fun pythonCommand(): String

/** How long a Python call may take: `CPN_PYTHON_TIMEOUT` seconds if set, otherwise 60 seconds. */
internal expect fun pythonTimeoutMillis(): Long
