package no.hvl.cpn.lang.eval

import no.hvl.cpn.core.Multiset
import no.hvl.cpn.core.TimedMultiset
import no.hvl.cpn.lang.value.MlCon
import no.hvl.cpn.lang.value.MlReal
import no.hvl.cpn.lang.value.MlTuple
import no.hvl.cpn.lang.value.formatInt
import no.hvl.cpn.lang.value.formatReal
import no.hvl.cpn.lang.value.formatValue
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * The run-time side of the basis the type checker knows (types/TypeEnvironment.kt, `Basis`): the
 * SML Basis subset and the CPN ML library. Every name there has a value here; a test checks that.
 */
internal object Library {
    fun values(interpreter: Interpreter): Map<String, Any?> {
        val v = LinkedHashMap<String, Any?>()

        // -- Constructors and exceptions
        v["true"] = ConstantConstructor("true", true)
        v["false"] = ConstantConstructor("false", false)
        v["nil"] = ConstantConstructor("nil", emptyList<Any?>())
        v["::"] = ConsConstructor
        v["SOME"] = DataConstructor("SOME")
        v["NONE"] = ConstantConstructor("NONE", NONE)
        v["ref"] = RefConstructor
        v["Fail"] = DataConstructor("Fail")
        for (name in listOf("Empty", "Subscript", "Div", "Overflow", "Match", "Bind", "Option", "Size", "Domain", "Chr")) {
            v[name] = ConstantConstructor(name, MlCon(name))
        }

        // -- Overloaded arithmetic and comparison
        v["="] = fn2 { a, b -> valuesEqual(a, b) }
        v["<>"] = fn2 { a, b -> !valuesEqual(a, b) }
        v["+"] = fn2 { a, b -> arithmetic(a, b, Long::plus, Double::plus) }
        v["-"] = fn2 { a, b -> arithmetic(a, b, Long::minus, Double::minus) }
        v["*"] = fn2 { a, b -> arithmetic(a, b, Long::times, Double::times) }
        v["~"] = fn { negate(it) }
        v["abs"] = fn { if (isNegative(it)) negate(it) else it }
        v["/"] = fn2 { a, b -> MlReal(real(a) / real(b)) }
        v["div"] =
            fn2 { a, b ->
                if (isZero(b)) raise("Div")
                integer(a, b, (a as Number).toLong().floorDiv((b as Number).toLong()))
            }
        v["mod"] =
            fn2 { a, b ->
                if (isZero(b)) raise("Div")
                integer(a, b, (a as Number).toLong().mod((b as Number).toLong()))
            }
        v["<"] = fn2 { a, b -> compareValues(a, b) < 0 }
        v[">"] = fn2 { a, b -> compareValues(a, b) > 0 }
        v["<="] = fn2 { a, b -> compareValues(a, b) <= 0 }
        v[">="] = fn2 { a, b -> compareValues(a, b) >= 0 }

        // -- General
        v["^"] = fn2 { a, b -> (a as String) + (b as String) }
        // `@` is SML's list append, and in CPN ML also `x @ t`: the token x with the timestamp t, as in
        // the initial marking ``1`()@0``. The type checker accepts the second only with an int on the right.
        v["@"] =
            fn2 { a, b ->
                if (b is Number) toTimed(a).shifted(b.toLong() - interpreter.now) else list(a) + list(b)
            }

        // -- CPN Tools list functions (provisional semantics, to be checked against CPN Tools in T4.2)
        v["^^"] = fn2 { a, b -> list(a) + list(b) }
        v["mem"] = curried { l, x -> list(l).any { valuesEqual(it, x) } }
        v["rm"] = curried { x, l -> removeFirst(list(l), x) }
        v["rmall"] = curried { x, l -> list(l).filterNot { valuesEqual(it, x) } }
        v["ins"] = curried { l, x -> list(l) + listOf(x) }
        v["ins_new"] = curried { l, x -> if (list(l).any { valuesEqual(it, x) }) list(l) else list(l) + listOf(x) }
        v["union"] = curried { a, b -> list(a) + list(b) }
        v["listsub"] = curried { a, b -> list(b).fold(list(a)) { acc, x -> removeFirst(acc, x) } }
        v["intersect"] =
            curried { a, b ->
                var rest = list(b)
                list(a).filter { x -> rest.any { valuesEqual(it, x) }.also { if (it) rest = removeFirst(rest, x) } }
            }
        v["remdupl"] =
            fn { l -> list(l).fold(emptyList<Any?>()) { acc, x -> if (acc.any { valuesEqual(it, x) }) acc else acc + listOf(x) } }
        v["contains"] =
            curried { a, b ->
                var rest = list(a)
                list(b).all { x -> rest.any { valuesEqual(it, x) }.also { if (it) rest = removeFirst(rest, x) } }
            }
        v["contains_all"] = curried { a, b -> list(b).all { x -> list(a).any { valuesEqual(it, x) } } }
        v["not"] = fn { !(it as Boolean) }
        v["o"] = fn2 { f, g -> fn { x -> interpreter.call(f, interpreter.call(g, x)) } }
        v["before"] = fn2 { a, _ -> a }
        v["ignore"] = fn { Unit }
        v["!"] = fn { (it as MlRef).value }
        v[":="] =
            fn2 { r, value ->
                (r as MlRef).value = value
                Unit
            }
        v["print"] =
            fn {
                interpreter.output.append(it as String)
                Unit
            }

        // -- Lists
        val hd = fn { list(it).let { l -> if (l.isEmpty()) raise("Empty") else l.first() } }
        val tl = fn { list(it).let { l -> if (l.isEmpty()) raise("Empty") else l.subList(1, l.size) } }
        val nullFn = fn { list(it).isEmpty() }
        val length = fn { list(it).size }
        val rev = fn { list(it).reversed() }
        val map = curried { f, l -> list(l).map { interpreter.call(f, it) } }
        val app =
            curried { f, l ->
                list(l).forEach { interpreter.call(f, it) }
                Unit
            }
        val foldl = curried3 { f, init, l -> list(l).fold(init) { acc, x -> interpreter.call(f, pair(x, acc)) } }
        val foldr = curried3 { f, init, l -> list(l).foldRight(init) { x, acc -> interpreter.call(f, pair(x, acc)) } }
        v["hd"] = hd
        v["tl"] = tl
        v["null"] = nullFn
        v["length"] = length
        v["rev"] = rev
        v["map"] = map
        v["app"] = app
        v["foldl"] = foldl
        v["foldr"] = foldr
        v["List.map"] = map
        v["List.app"] = app
        v["List.foldl"] = foldl
        v["List.foldr"] = foldr
        v["List.length"] = length
        v["List.rev"] = rev
        v["List.null"] = nullFn
        v["List.hd"] = hd
        v["List.tl"] = tl
        v["List.filter"] = curried { p, l -> list(l).filter { interpreter.call(p, it) as Boolean } }
        v["List.exists"] = curried { p, l -> list(l).any { interpreter.call(p, it) as Boolean } }
        v["List.all"] = curried { p, l -> list(l).all { interpreter.call(p, it) as Boolean } }
        // Values are never null (unit is Unit), so null means "not found".
        v["List.find"] = curried { p, l -> list(l).firstOrNull { interpreter.call(p, it) as Boolean }?.let(::some) ?: NONE }
        v["List.partition"] =
            curried { p, l ->
                val (yes, no) = list(l).partition { interpreter.call(p, it) as Boolean }
                pair(yes, no)
            }
        v["List.last"] = fn { list(it).let { l -> if (l.isEmpty()) raise("Empty") else l.last() } }
        v["List.nth"] = fn2 { l, i -> list(l).let { if (i as Int !in it.indices) raise("Subscript") else it[i] } }
        v["List.take"] = fn2 { l, i -> list(l).let { if (i as Int !in 0..it.size) raise("Subscript") else it.subList(0, i) } }
        v["List.drop"] = fn2 { l, i -> list(l).let { if (i as Int !in 0..it.size) raise("Subscript") else it.subList(i, it.size) } }
        v["List.concat"] = fn { list(it).flatMap(::list) }
        v["List.tabulate"] = fn2 { n, f -> if ((n as Int) < 0) raise("Size") else (0 until n).map { interpreter.call(f, it) } }

        // -- Strings and characters
        val explode = fn { (it as String).toList() }
        val implode = fn { list(it).joinToString("") { c -> (c as Char).toString() } }
        val concat = fn { list(it).joinToString("") { s -> s as String } }
        val substring =
            fn3 { s, i, n ->
                val text = s as String
                val start = i as Int
                val count = n as Int
                if (start < 0 || count < 0 || start + count > text.length) raise("Subscript")
                text.substring(start, start + count)
            }
        val ord = fn { (it as Char).code }
        val chr = fn { if (it as Int !in 0..255) raise("Chr") else it.toChar() }
        v["explode"] = explode
        v["implode"] = implode
        v["concat"] = concat
        v["substring"] = substring
        v["str"] = fn { (it as Char).toString() }
        v["ord"] = ord
        v["chr"] = chr
        v["String.size"] = fn { (it as String).length }
        v["String.sub"] = fn2 { s, i -> (s as String).getOrElse(i as Int) { raise("Subscript") } }
        v["String.substring"] = substring
        v["String.concat"] = concat
        v["String.explode"] = explode
        v["String.implode"] = implode
        v["String.isPrefix"] = curried { prefix, s -> (s as String).startsWith(prefix as String) }
        v["String.isSuffix"] = curried { suffix, s -> (s as String).endsWith(suffix as String) }
        v["String.isSubstring"] = curried { part, s -> (part as String) in (s as String) }
        // D8: intinf is typed as int; its values are Longs, which these convert.
        v["IntInf.toInt"] =
            fn {
                val n = (it as Number).toLong()
                if (n !in Int.MIN_VALUE..Int.MAX_VALUE) raise("Overflow")
                n.toInt()
            }
        v["IntInf.fromInt"] = fn { (it as Number).toLong() }
        v["IntInf.toString"] = fn { (it as Number).toLong().let { n -> if (n < 0) "~${-n}" else n.toString() } }
        v["Char.ord"] = ord
        v["Char.chr"] = chr
        v["Char.toString"] = fn { (it as Char).toString() }
        v["Char.isDigit"] = fn { it as Char in '0'..'9' }
        v["Char.isAlpha"] = fn { it as Char in 'a'..'z' || it in 'A'..'Z' }

        // -- Numbers
        val toReal = fn { MlReal((it as Number).toDouble()) }
        val floor = fn { toInt(kotlin.math.floor(real(it))) }
        val round = fn { toInt(kotlin.math.round(real(it))) }
        v["real"] = toReal
        v["floor"] = floor
        v["ceil"] = fn { toInt(kotlin.math.ceil(real(it))) }
        v["round"] = round
        v["trunc"] = fn { toInt(kotlin.math.truncate(real(it))) }
        v["Int.toString"] = fn { formatInt((it as Number).toLong()) }
        v["Int.fromString"] = fn { parseInt(it as String) }
        v["Int.max"] = fn2 { a, b -> if (compareValues(a, b) >= 0) a else b }
        v["Int.min"] = fn2 { a, b -> if (compareValues(a, b) <= 0) a else b }
        v["Int.abs"] = fn { if (isNegative(it)) negate(it) else it }
        v["Real.toString"] = fn { formatReal(real(it)) }
        v["Real.fromInt"] = toReal
        v["Real.floor"] = floor
        v["Real.round"] = round
        v["Real.max"] = fn2 { a, b -> MlReal(maxOf(real(a), real(b))) }
        v["Real.min"] = fn2 { a, b -> MlReal(minOf(real(a), real(b))) }
        v["Math.sqrt"] = fn { MlReal(sqrt(real(it))) }
        v["Math.exp"] = fn { MlReal(exp(real(it))) }
        v["Math.ln"] = fn { MlReal(ln(real(it))) }
        v["Math.sin"] = fn { MlReal(sin(real(it))) }
        v["Math.cos"] = fn { MlReal(cos(real(it))) }
        v["Math.pow"] = fn2 { a, b -> MlReal(real(a).pow(real(b))) }
        v["Math.pi"] = MlReal(PI)
        v["Bool.toString"] = fn { (it as Boolean).toString() }

        // -- Options
        val valOf = fn { (it as MlCon).let { o -> if (o.name == "SOME") o.argument else raise("Option") } }
        val isSome = fn { (it as MlCon).name == "SOME" }
        val getOpt = fn2 { o, default -> (o as MlCon).let { if (it.name == "SOME") it.argument else default } }
        v["valOf"] = valOf
        v["isSome"] = isSome
        v["getOpt"] = getOpt
        v["Option.valOf"] = valOf
        v["Option.isSome"] = isSome
        v["Option.getOpt"] = getOpt
        v["Option.map"] = curried { f, o -> (o as MlCon).let { if (it.name == "SOME") some(interpreter.call(f, it.argument)) else NONE } }

        // -- Multisets (CPN ML)
        v["`"] =
            fn2 { n, colour ->
                val count = n as Int
                if (count < 0) raise("Fail", "negative coefficient $count in $count`${formatValue(colour)}")
                if (count == 0) Multiset.empty<Any?>() else Multiset.repeated(colour, count)
            }
        v["++"] =
            fn2 { a, b ->
                when {
                    a is TimedMultiset<*> || b is TimedMultiset<*> -> toTimed(a) + toTimed(b)
                    // A multiset is a list in CPN Tools, so two lists add up to one list: on a place of
                    // lists that is one token (`bl ++ [b]` grows a batch), elsewhere its elements.
                    a is List<*> && b is List<*> -> a + b
                    else -> toMultiset(a) + toMultiset(b)
                }
            }
        // `+++` is CPN Tools' sum of timed multisets; `++` already keeps timestamps.
        v["+++"] = v.getValue("++")
        v["--"] =
            fn2 { a, b ->
                val x = toMultiset(a)
                val y = toMultiset(b)
                if (!(y subsetOf x)) raise("Fail", "--: $y is not contained in $x")
                // On two lists the result is a list too (a multiset is a list in CPN Tools), so
                // `bl -- [b]` on a place of lists is one token: the list without one b.
                if (a is List<*> && b is List<*>) without(a, b) else x - y
            }
        v["**"] = fn2 { n, ms -> toMultiset(ms) * (n as Int) }
        v["=="] = fn2 { a, b -> toMultiset(a) == toMultiset(b) }
        v["<><>"] = fn2 { a, b -> toMultiset(a) != toMultiset(b) }
        v["<<="] = fn2 { a, b -> toMultiset(a) subsetOf toMultiset(b) }
        v[">>="] = fn2 { a, b -> toMultiset(b) subsetOf toMultiset(a) }
        v["<<"] = fn2 { a, b -> toMultiset(a).let { x -> toMultiset(b).let { y -> x subsetOf y && x != y } } }
        v[">>"] = fn2 { a, b -> toMultiset(a).let { x -> toMultiset(b).let { y -> y subsetOf x && x != y } } }
        v["empty"] = Multiset.empty<Any?>()
        v["size"] = fn { toMultiset(it).size }
        v["cf"] = fn2 { colour, ms -> toMultiset(ms).count(colour) }
        v["random"] =
            fn {
                val ms = toMultiset(it)
                if (ms.isEmpty()) raise("Fail", "random: the multiset is empty")
                var index = interpreter.random.nextLong(ms.size.toLong())
                var chosen: Any? = null
                for ((colour, n) in ms.entries()) {
                    if (index < n) {
                        chosen = colour
                        break
                    }
                    index -= n
                }
                chosen
            }
        // On a list these give a list, in order, for the same reason as `++` and `--`.
        v["filter"] =
            curried { p, ms ->
                if (ms is List<*>) {
                    ms.filter {
                        interpreter.call(
                            p,
                            it,
                        ) as Boolean
                    }
                } else {
                    toMultiset(ms).filter { interpreter.call(p, it) as Boolean }
                }
            }
        v["ext_col"] =
            curried { f, ms -> if (ms is List<*>) ms.map { interpreter.call(f, it) } else toMultiset(ms).map { interpreter.call(f, it) } }
        // Each colour's multiset f(c), counted as often as c occurs.
        v["ext_ms"] =
            curried { f, ms ->
                if (ms is List<*>) {
                    ms.flatMap { asList(interpreter.call(f, it)) }
                } else {
                    toMultiset(ms).entries().fold(Multiset.empty<Any?>()) { sum, (colour, n) ->
                        sum + toMultiset(interpreter.call(f, colour)) * n
                    }
                }
            }
        v["list_to_ms"] = fn { l -> list(l).fold(Multiset.empty<Any?>()) { ms, x -> ms + Multiset.repeated(x, 1) } }
        // Sorted by a "less than" function: as a list, which a multiset is in CPN Tools.
        v["sort_ms"] =
            curried { less, ms ->
                asList(ms).sortedWith { a, b ->
                    when {
                        interpreter.call(less, MlTuple(listOf(a, b))) as Boolean -> -1
                        interpreter.call(less, MlTuple(listOf(b, a))) as Boolean -> 1
                        else -> 0
                    }
                }
            }
        v["ms_to_list"] = fn { ms -> toMultiset(ms).entries().flatMap { (colour, n) -> List(n) { colour } } }
        v["ms_to_col"] =
            fn {
                val ms = toMultiset(it)
                if (ms.size != 1) raise("Fail", "ms_to_col: $ms does not have exactly one token")
                ms.distinct.single()
            }

        // -- Time (T3.2). `x @+ d` is the token x d time units after the occurrence: a TimedMultiset of
        // delays, which `++` keeps and untimed contexts drop (toMultiset).
        v["@+"] = fn2 { value, d -> toTimed(value).shifted((d as Number).toLong()) }
        v["time"] = fn { modelTime(interpreter) }
        v["intTime"] = fn { modelTime(interpreter) }

        // -- Random distributions
        val random = { interpreter.random }
        v["discrete"] =
            fn2 { a, b ->
                val low = a as Int
                val high = b as Int
                if (low > high) raise("Fail", "discrete: empty range $low..$high")
                (low + random().nextLong(high.toLong() - low + 1)).toInt()
            }
        v["uniform"] = fn2 { a, b -> MlReal(real(a) + (real(b) - real(a)) * random().nextDouble()) }
        v["normal"] =
            fn2 { mean, variance ->
                // Box-Muller; 1 - u keeps the logarithm finite.
                val u = 1.0 - random().nextDouble()
                val w = random().nextDouble()
                MlReal(real(mean) + sqrt(real(variance)) * sqrt(-2.0 * ln(u)) * cos(2.0 * PI * w))
            }
        v["exponential"] = fn { rate -> MlReal(-ln(1.0 - random().nextDouble()) / real(rate)) }
        v["bernoulli"] = fn { p -> if (random().nextDouble() < real(p)) 1 else 0 }
        v["erlang"] =
            fn2 { n, rate ->
                // The sum of n exponential draws with the given rate, as in CPN Tools: mean n / rate.
                val phases = n as Int
                if (phases < 1) raise("Fail", "erlang: needs at least one phase, got $phases")
                var sum = 0.0
                repeat(phases) { sum += -ln(1.0 - random().nextDouble()) / real(rate) }
                MlReal(sum)
            }
        // The rest of CPN Tools' distributions (cpntools.org, "Random distribution functions"), with
        // its argument checks. Each uses only the seeded source, so runs repeat on every platform.
        v["binomial"] =
            fn2 { n, p ->
                val trials = n as Int
                val chance = real(p)
                if (trials < 1 || chance !in 0.0..1.0) raise("Fail", "binomial: needs n >= 1 and 0.0 <= p <= 1.0")
                var k = 0
                repeat(trials) { if (random().nextDouble() < chance) k++ }
                k
            }
        v["chisq"] =
            fn { n ->
                val degrees = n as Int
                if (degrees < 1) raise("Fail", "chisq: needs n >= 1, got $degrees")
                MlReal(chiSquare(degrees, random()))
            }
        v["student"] =
            fn { n ->
                val degrees = n as Int
                if (degrees < 1) raise("Fail", "student: needs n >= 1, got $degrees")
                MlReal(standardNormal(random()) / sqrt(chiSquare(degrees, random()) / degrees))
            }
        v["gamma"] =
            fn2 { l, k ->
                // l is the rate and k the shape, as in CPN Tools: mean k / l.
                if (real(l) <= 0.0 || real(k) <= 0.0) raise("Fail", "gamma: needs l > 0.0 and k > 0.0")
                MlReal(standardGamma(real(k), random()) / real(l))
            }
        v["beta"] =
            fn2 { a, b ->
                if (real(a) <= 0.0 || real(b) <= 0.0) raise("Fail", "beta: needs a > 0.0 and b > 0.0")
                val x = standardGamma(real(a), random())
                MlReal(x / (x + standardGamma(real(b), random())))
            }
        v["rayleigh"] =
            fn { s ->
                if (real(s) <= 0.0) raise("Fail", "rayleigh: needs s > 0.0")
                MlReal(real(s) * sqrt(-2.0 * ln(1.0 - random().nextDouble())))
            }
        v["weibull"] =
            fn2 { lambda, k ->
                // lambda the scale and k the shape (the usual names; CPN Tools' page gives no formula).
                if (real(lambda) <= 0.0 || real(k) <= 0.0) raise("Fail", "weibull: needs lambda > 0.0 and k > 0.0")
                MlReal(real(lambda) * (-ln(1.0 - random().nextDouble())).pow(1.0 / real(k)))
            }
        v["poisson"] =
            fn { mean ->
                // Knuth's method; fine for the small means used in models.
                val limit = exp(-real(mean))
                var k = 0
                var product = random().nextDouble()
                while (product > limit) {
                    k++
                    product *= random().nextDouble()
                }
                k
            }
        return v
    }

    private val NONE = MlCon("NONE")

    private fun some(value: Any?) = MlCon("SOME", value, hasArgument = true)

    private fun pair(
        a: Any?,
        b: Any?,
    ) = MlTuple(listOf(a, b))

    /** Lists, and multisets as lists (CPN Tools: `'a ms = 'a list`). */
    private fun list(value: Any?): List<Any?> = asList(value)

    /** `int` values are Ints (D8): the time as one while it fits. */
    private fun modelTime(interpreter: Interpreter): Any =
        interpreter.now.let {
            if (it in
                Int.MIN_VALUE..Int.MAX_VALUE
            ) {
                it.toInt()
            } else {
                it
            }
        }

    /** [l] without the first element equal to [x]; [l] itself if there is none. */
    private fun removeFirst(
        l: List<Any?>,
        x: Any?,
    ): List<Any?> {
        val i = l.indexOfFirst { valuesEqual(it, x) }
        return if (i < 0) l else l.subList(0, i) + l.subList(i + 1, l.size)
    }

    // -- Numbers. D8: int arithmetic on Ints checks for overflow (SML's Overflow); Longs (intinf, time) do not.

    private fun arithmetic(
        a: Any?,
        b: Any?,
        onLongs: (Long, Long) -> Long,
        onReals: (Double, Double) -> Double,
    ): Any =
        when {
            a is MlReal && b is MlReal -> MlReal(onReals(a.value, b.value))
            else -> integer(a, b, onLongs((a as Number).toLong(), (b as Number).toLong()))
        }

    /** [result] as an Int if both operands were Ints (raising Overflow if it does not fit), else as a Long. */
    private fun integer(
        a: Any?,
        b: Any?,
        result: Long,
    ): Any =
        if (a is Int && b is Int) {
            if (result !in Int.MIN_VALUE..Int.MAX_VALUE) raise("Overflow")
            result.toInt()
        } else {
            result
        }

    private fun negate(value: Any?): Any =
        when (value) {
            is Int -> if (value == Int.MIN_VALUE) raise("Overflow") else -value
            is Long -> -value
            else -> MlReal(-real(value))
        }

    private fun isNegative(value: Any?): Boolean = if (value is MlReal) value.value < 0 else (value as Number).toLong() < 0

    private fun real(value: Any?): Double = (value as MlReal).value

    /** [list] with the first occurrence of each element of [removed] taken out. */
    private fun without(
        list: List<*>,
        removed: List<*>,
    ): List<Any?> {
        val result = list.toMutableList<Any?>()
        for (r in removed) {
            val i = result.indexOfFirst { valuesEqual(it, r) }
            if (i >= 0) result.removeAt(i)
        }
        return result
    }

    /** A standard normal draw (Box-Muller), from the seeded source. */
    private fun standardNormal(random: RandomSource): Double {
        val u = 1.0 - random.nextDouble()
        val w = random.nextDouble()
        return sqrt(-2.0 * ln(u)) * cos(2.0 * PI * w)
    }

    private fun chiSquare(
        degrees: Int,
        random: RandomSource,
    ): Double {
        var sum = 0.0
        repeat(degrees) { standardNormal(random).let { z -> sum += z * z } }
        return sum
    }

    /** A gamma draw with the given shape and rate 1 (Marsaglia and Tsang; shape < 1 boosted). */
    private fun standardGamma(
        shape: Double,
        random: RandomSource,
    ): Double {
        if (shape < 1.0) return standardGamma(shape + 1.0, random) * (1.0 - random.nextDouble()).pow(1.0 / shape)
        val d = shape - 1.0 / 3.0
        val c = 1.0 / sqrt(9.0 * d)
        while (true) {
            val x = standardNormal(random)
            val v = (1.0 + c * x).let { it * it * it }
            if (v <= 0.0) continue
            val u = 1.0 - random.nextDouble()
            if (ln(u) < 0.5 * x * x + d - d * v + d * ln(v)) return d * v
        }
    }

    private fun isZero(value: Any?): Boolean = (value as Number).toLong() == 0L

    private fun toInt(value: Double): Int {
        if (value.isNaN()) raise("Domain")
        if (value < Int.MIN_VALUE.toDouble() || value > Int.MAX_VALUE.toDouble()) raise("Overflow")
        return value.toInt()
    }

    /** SML `Int.fromString`: optional whitespace and sign (`~`, `-` or `+`), then digits; the rest is ignored. */
    private fun parseInt(text: String): MlCon {
        val s = text.trimStart()
        var i = 0
        val negative = s.isNotEmpty() && (s[0] == '~' || s[0] == '-')
        if (s.isNotEmpty() && (s[0] == '~' || s[0] == '-' || s[0] == '+')) i++
        val digits = s.drop(i).takeWhile { it in '0'..'9' }
        if (digits.isEmpty()) return NONE
        val magnitude = digits.toLongOrNull() ?: raise("Overflow")
        val value = if (negative) -magnitude else magnitude
        if (value !in Int.MIN_VALUE..Int.MAX_VALUE) raise("Overflow")
        return some(value.toInt())
    }

    // -- Function values

    private fun fn(body: (Any?) -> Any?): MlFunction =
        object : MlFunction {
            override fun apply(argument: Any?): Any? = body(argument)
        }

    private fun fn2(body: (Any?, Any?) -> Any?): MlFunction2 =
        object : MlFunction2 {
            override fun apply2(
                left: Any?,
                right: Any?,
            ): Any? = body(left, right)
        }

    private fun fn3(body: (Any?, Any?, Any?) -> Any?): MlFunction =
        fn { argument ->
            val (a, b, c) = (argument as MlTuple).elements
            body(a, b, c)
        }

    private fun curried(body: (Any?, Any?) -> Any?): MlFunction = fn { a -> fn { b -> body(a, b) } }

    private fun curried3(body: (Any?, Any?, Any?) -> Any?): MlFunction = fn { a -> fn { b -> fn { c -> body(a, b, c) } } }
}
