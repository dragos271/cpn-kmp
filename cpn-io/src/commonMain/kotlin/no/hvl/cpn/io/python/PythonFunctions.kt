package no.hvl.cpn.io.python

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import no.hvl.cpn.lang.eval.ExternalFunction
import no.hvl.cpn.lang.eval.ExternalFunctionException
import no.hvl.cpn.lang.eval.ExternalFunctions
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

/**
 * `(* @python lab_delays.py delay_section *)` before `fun delaySection ...`: the CPN ML function
 * [name] is implemented by [function] in the Python file [file] (F13).
 */
public data class PythonBinding(
    val name: String,
    val file: String,
    val function: String,
)

/**
 * Python functions called from a model (F13). The annotation is an SML comment, so the model stays
 * valid CPN ML and opens in CPN Tools, which runs the function's own body instead.
 *
 * Python is started when it is first needed (a simulation starts, or a function is called) and one
 * process is shared by every model in this program, so recompiling a model while it is edited does
 * not start new processes. A file that changed on disk is loaded again when the next simulation
 * starts. Every simulation's seed is passed on, so random numbers drawn in Python (`random`, NumPy)
 * repeat for the same seed.
 *
 * Calls from several threads (a performance study while a simulation is stepped) wait for each
 * other, and each instance keeps its own random state in Python, so they do not change each other's
 * random numbers. A call that takes longer than [timeoutMillis] stops Python; the next call starts it again.
 *
 * @param directory where relative file names are looked up: the model file's folder.
 */
public class PythonFunctions(
    public val bindings: List<PythonBinding>,
    directory: String?,
    private val launcher: ProcessLauncher,
    private val python: String = pythonCommand(),
    private val timeoutMillis: Long = pythonTimeoutMillis(),
) : ExternalFunctions {
    private val files = bindings.associate { it.name to resolve(it.file, directory) }
    private val byName = bindings.associateBy { it.name }

    /** This instance's random state in the shared Python process. */
    private val session = launcher.locked { ++sessions }

    override fun lookup(name: String): ExternalFunction? {
        val binding = byName[name] ?: return null
        return ExternalFunction { arguments -> call(binding, arguments) }
    }

    /**
     * Starts Python if needed and checks that every file loads and defines its function, so a
     * mistake is reported before a simulation rather than at the first call.
     * @throws ExternalFunctionException if Python cannot be started or a file or function is missing.
     */
    public fun check() {
        for (b in bindings) {
            request(
                buildJsonObject {
                    put("op", "load")
                    put("file", files.getValue(b.name))
                    put("function", b.function)
                },
                "loading ${b.file} for ${b.name}",
            )
        }
    }

    /**
     * Seeds Python's `random` (and NumPy's, if loaded) for a simulation with [seed]. If Python cannot
     * be started, nothing happens here: the first call reports why.
     */
    public fun seed(seed: Long) {
        runCatching {
            request(
                buildJsonObject {
                    put("op", "seed")
                    put("seed", seed)
                },
            )
        }
    }

    private fun call(
        binding: PythonBinding,
        arguments: List<Any?>,
    ): Any? =
        // Python loads the file at the first call, if check() has not already.
        fromJson(
            request(
                buildJsonObject {
                    put("op", "call")
                    put("file", files.getValue(binding.name))
                    put("function", binding.function)
                    put("args", JsonArray(arguments.map(::toJson)))
                },
                "${binding.function} in ${binding.file}",
            ),
        )

    private fun request(
        message: JsonObject,
        what: String = "Python",
    ): JsonElement? {
        val line = JsonObject(message + ("session" to JsonPrimitive(session))).toString()
        val answer =
            launcher.locked {
                val channel =
                    try {
                        shared(launcher, python)
                    } catch (e: ProcessStartException) {
                        throw ExternalFunctionException("Python is needed for ${bindings.joinToString { it.name }}, but ${e.message}")
                    }
                try {
                    channel.exchange(line, timeoutMillis)
                        ?: run {
                            processes.remove(python)
                            throw ExternalFunctionException("the Python process ended. ${channel.errors().trim()}".trim())
                        }
                } catch (e: ProcessTimeoutException) {
                    processes.remove(python)
                    throw ExternalFunctionException(
                        "$what did not answer within ${timeoutMillis / 1000.0} s, so Python was stopped " +
                            "(set CPN_PYTHON_TIMEOUT to the seconds a call may take)",
                    )
                }
            }
        val reply = Json.parseToJsonElement(answer).jsonObject
        reply["error"]?.let { throw ExternalFunctionException("$what raised ${(it as JsonPrimitive).content}") }
        return reply["ok"]
    }

    public companion object {
        private val ANNOTATION =
            Regex("""\(\*\s*@python\s+(\S+)\s+([A-Za-z_]\w*)\s*\*\)\s*fun\s+([A-Za-z][\w']*)""")

        /** Python processes by command, shared by all models; used under the launcher's lock. */
        private val processes = HashMap<String, LineChannel>()

        /** The last session number given to an instance; used under the launcher's lock. */
        private var sessions = 0L

        /** The `@python` annotations in [declarations], in order. */
        public fun annotations(declarations: String): List<PythonBinding> =
            ANNOTATION.findAll(declarations).map { PythonBinding(it.groupValues[3], it.groupValues[1], it.groupValues[2]) }.toList()

        private fun shared(
            launcher: ProcessLauncher,
            python: String,
        ): LineChannel = processes.getOrPut(python) { launcher.start(listOf(python, "-u", "-c", BOOTSTRAP), null) }

        /**
         * Runs [BRIDGE] from base64, so the command line has no quotes or spaces: Windows passes
         * arguments as one string, and the script's own double quotes would not survive it.
         */
        @OptIn(ExperimentalEncodingApi::class)
        private val BOOTSTRAP: String by lazy {
            "exec(__import__('base64').b64decode('${Base64.encode(BRIDGE.encodeToByteArray())}'))"
        }

        /** Stops the shared Python processes (they also stop when the program exits). */
        public fun shutdown() {
            processes.values.forEach { it.close() }
            processes.clear()
        }

        /** [file] relative to [directory], unless it is absolute. */
        internal fun resolve(
            file: String,
            directory: String?,
        ): String {
            val absolute = file.startsWith("/") || file.startsWith("\\") || Regex("^[A-Za-z]:[\\\\/]").containsMatchIn(file)
            return if (absolute || directory.isNullOrEmpty()) file else directory.trimEnd('/', '\\') + "/" + file
        }

        private fun toJson(value: Any?): JsonElement =
            when (value) {
                null -> JsonNull
                is Boolean -> JsonPrimitive(value)
                is Long -> JsonPrimitive(value)
                is Int -> JsonPrimitive(value)
                is Double -> JsonPrimitive(value)
                is String -> JsonPrimitive(value)
                is List<*> -> JsonArray(value.map(::toJson))
                is Map<*, *> -> JsonObject(value.entries.associate { (k, v) -> k.toString() to toJson(v) })
                else -> throw ExternalFunctionException("cannot send $value to Python")
            }

        private fun fromJson(json: JsonElement?): Any? =
            when (json) {
                null, JsonNull -> null
                is JsonPrimitive ->
                    when {
                        json.isString -> json.content
                        json.booleanOrNull != null -> json.booleanOrNull
                        json.longOrNull != null && '.' !in json.content && 'e' !in json.content.lowercase() -> json.longOrNull
                        else -> json.doubleOrNull
                    }
                is JsonArray -> json.map(::fromJson)
                is JsonObject -> json.mapValues { fromJson(it.value) }
            }

        /**
         * The Python side: reads one JSON request per line and answers with `{"ok": value}` or
         * `{"error": "..."}`. The model's functions print to standard error, so their output cannot
         * break the protocol.
         */
        private val BRIDGE =
            """
            import sys, json, os, random, importlib.util
            out = sys.stdout
            sys.stdout = sys.stderr
            modules = {}
            checked = {}
            def load(path):
                full = os.path.abspath(path)
                # A file is checked for changes once per simulation run (see "seed"), not on every call.
                if full in modules and full in checked:
                    return modules[full][0]
                checked[full] = True
                if not os.path.exists(full):
                    raise FileNotFoundError("no file " + full)
                changed = os.path.getmtime(full)
                if full not in modules or modules[full][1] != changed:
                    if os.path.dirname(full) not in sys.path:
                        sys.path.insert(0, os.path.dirname(full))
                    spec = importlib.util.spec_from_file_location("cpn_model_%d" % len(modules), full)
                    module = importlib.util.module_from_spec(spec)
                    spec.loader.exec_module(module)
                    modules[full] = (module, changed)
                    seed_numpy()
                return modules[full][0]
            # Each model instance (a "session") keeps its own random state, so simulations that call
            # Python in turn do not change each other's random numbers. NumPy is seeded when it is
            # loaded, if a model file imports it only after the simulation started.
            current = None
            states = {}
            numpy_seed = None
            def numpy_state():
                numpy = sys.modules.get("numpy")
                return numpy.random.get_state() if numpy is not None else None
            def switch(session):
                global current, numpy_seed
                if session == current:
                    return
                if current is not None:
                    states[current] = (random.getstate(), numpy_state(), numpy_seed)
                    while len(states) > 64:
                        states.pop(next(iter(states)))
                saved = states.pop(session, None)
                if saved is not None:
                    random.setstate(saved[0])
                    numpy = sys.modules.get("numpy")
                    if saved[1] is not None and numpy is not None:
                        numpy.random.set_state(saved[1])
                    numpy_seed = saved[2]
                current = session
            def seed_numpy():
                global numpy_seed
                numpy = sys.modules.get("numpy")
                if numpy_seed is not None and numpy is not None:
                    numpy.random.seed(numpy_seed % 4294967296)
                    numpy_seed = None
            functions = {}
            def function(path, name):
                module = load(path)
                cached = functions.get((path, name))
                if cached is not None and cached[0] is module:
                    return cached[1]
                f = getattr(module, name, None)
                if not callable(f):
                    raise AttributeError("%s defines no function %s" % (path, name))
                functions[(path, name)] = (module, f)
                return f
            def plain(o):
                # NumPy arrays and scalars (tolist() gives a list, or a Python number for a scalar).
                if hasattr(o, "tolist"):
                    return o.tolist()
                if hasattr(o, "item"):
                    return o.item()
                if isinstance(o, (tuple, set)):
                    return list(o)
                raise TypeError("cannot return %r to the model" % (o,))
            for line in sys.stdin:
                request = json.loads(line)
                try:
                    switch(request.get("session"))
                    op = request["op"]
                    if op == "call":
                        result = function(request["file"], request["function"])(*request["args"])
                    elif op == "load":
                        function(request["file"], request["function"])
                        result = None
                    elif op == "seed":
                        checked.clear()
                        random.seed(request["seed"])
                        numpy_seed = request["seed"]
                        seed_numpy()
                        result = None
                    # Converted here, so a value that cannot be sent back is an error, not a crash.
                    answer = json.dumps({"ok": result}, default=plain)
                except Exception as e:
                    answer = json.dumps({"error": "%s: %s" % (type(e).__name__, e)})
                out.write(answer + "\n")
                out.flush()
            """.trimIndent()
    }
}
