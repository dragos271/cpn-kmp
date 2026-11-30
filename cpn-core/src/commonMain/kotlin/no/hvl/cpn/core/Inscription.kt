package no.hvl.cpn.core

/** A CPN variable (CPN ML `var n : INT`). Names are unique within a net. */
public class Variable<T>(
    public val name: String,
    public val colourSet: ColourSet<T>,
) {
    override fun toString(): String = name
}

/**
 * An assignment of colours to variables, i.e. the binding of a transition occurrence.
 *
 * A transition has a handful of variables, and the binding search extends a binding once per token it
 * tries, so a binding is two small arrays searched linearly rather than a hash map copied each time.
 */
public class Binding private constructor(
    private val keys: Array<Variable<*>>,
    private val values: Array<Any?>,
) {
    public val variables: Set<Variable<*>> get() = keys.toSet()

    /** The number of bound variables. */
    public val size: Int get() = keys.size

    private fun indexOf(variable: Variable<*>): Int {
        for (i in keys.indices) if (keys[i] === variable) return i
        return -1
    }

    @Suppress("UNCHECKED_CAST")
    public operator fun <T> get(variable: Variable<T>): T {
        val index = indexOf(variable)
        require(index >= 0) { "Variable ${variable.name} is not bound in $this" }
        return values[index] as T
    }

    public fun isBound(variable: Variable<*>): Boolean = indexOf(variable) >= 0

    public fun <T> with(
        variable: Variable<T>,
        value: T,
    ): Binding {
        require(value in variable.colourSet) { "$value is not a colour of ${variable.colourSet} (variable ${variable.name})" }
        return put(variable, value)
    }

    /** [with] for a value already known to be in the variable's colour set. */
    internal fun <T> put(
        variable: Variable<T>,
        value: T,
    ): Binding {
        val index = indexOf(variable)
        if (index >= 0) return Binding(keys, values.copyOf().also { it[index] = value })
        return Binding(keys + variable, values + value)
    }

    /** Equal if they bind the same variables to equal values, in any order. */
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is Binding || other.keys.size != keys.size) return false
        for (i in keys.indices) {
            val j = other.indexOf(keys[i])
            if (j < 0 || other.values[j] != values[i]) return false
        }
        return true
    }

    /** As for a map: the sum over the variables of the key's hash xor the value's, so order does not matter. */
    override fun hashCode(): Int {
        var hash = 0
        for (i in keys.indices) hash += keys[i].hashCode() xor values[i].hashCode()
        return hash
    }

    /** CPN Tools style, e.g. `<n=1,p="x">`, sorted by variable name. */
    override fun toString(): String =
        keys.indices
            .sortedBy { keys[it].name }
            .joinToString(",", "<", ">") { "${keys[it].name}=${formatColour(keys[it], values[it])}" }

    public companion object {
        public val EMPTY: Binding = Binding(emptyArray(), emptyArray())

        public fun of(vararg pairs: Pair<Variable<*>, Any?>): Binding =
            pairs.fold(EMPTY) { binding, (variable, value) ->
                @Suppress("UNCHECKED_CAST")
                binding.with(variable as Variable<Any?>, value)
            }
    }
}

@Suppress("UNCHECKED_CAST")
private fun formatColour(
    variable: Variable<*>,
    value: Any?,
): String = (variable.colourSet as ColourSet<Any?>).format(value)

/**
 * An arc inscription: evaluates to the multiset of tokens an arc moves under a binding.
 *
 * The built-in kinds ([Constant], [VariableTerm], [PairPattern], [Function]) cover nets written in
 * Kotlin. `cpn-lang` adds its own implementation for parsed CPN ML expressions. Inscriptions that are
 * also a [PatternInscription] let the binding search bind variables from the tokens on input places.
 */
public interface ArcInscription<T> {
    /** Free variables of the inscription. */
    public val variables: Set<Variable<*>>

    public fun evaluate(binding: Binding): Multiset<T>

    /**
     * The tokens with their delays (`expr @+ d`), as timestamps relative to the firing. Only used for
     * timed places; inscriptions without delays need not override it.
     */
    public fun evaluateTimed(binding: Binding): TimedMultiset<T> = TimedMultiset.at(evaluate(binding), 0)

    /** A closed multiset, e.g. ``1`()``. */
    public class Constant<T>(
        public val value: Multiset<T>,
    ) : ArcInscription<T> {
        override val variables: Set<Variable<*>> = emptySet()

        override fun evaluate(binding: Binding): Multiset<T> = value

        override fun toString(): String = value.toString()
    }

    /** ``count`variable``; with `count = 1` this is just the variable, as CPN ML allows. */
    public class VariableTerm<T>(
        public val variable: Variable<T>,
        override val count: Int = 1,
    ) : PatternInscription<T> {
        init {
            require(count > 0) { "Count must be positive, was $count" }
        }

        override val variables: Set<Variable<*>> = setOf(variable)

        override fun evaluate(binding: Binding): Multiset<T> = Multiset.repeated(binding[variable], count)

        override fun match(
            token: T,
            binding: Binding,
        ): Binding? = binding.matching(variable, token)

        override fun toString(): String = if (count == 1) variable.name else "$count`${variable.name}"
    }

    /** ``count`(first,second)`` over tokens of a [ColourSets.product]. */
    public class PairPattern<A, B>(
        public val first: Variable<A>,
        public val second: Variable<B>,
        override val count: Int = 1,
    ) : PatternInscription<Pair<A, B>> {
        init {
            require(count > 0) { "Count must be positive, was $count" }
        }

        override val variables: Set<Variable<*>> = setOf(first, second)

        override fun evaluate(binding: Binding): Multiset<Pair<A, B>> = Multiset.repeated(binding[first] to binding[second], count)

        override fun match(
            token: Pair<A, B>,
            binding: Binding,
        ): Binding? = binding.matching(first, token.first)?.matching(second, token.second)

        override fun toString(): String = (if (count == 1) "" else "$count`") + "(${first.name},${second.name})"
    }

    /** Arbitrary Kotlin code over the listed [variables]; [source] is used for display only. */
    public class Function<T>(
        override val variables: Set<Variable<*>>,
        private val source: String = "<fn>",
        private val body: (Binding) -> Multiset<T>,
    ) : ArcInscription<T> {
        override fun evaluate(binding: Binding): Multiset<T> = body(binding)

        override fun toString(): String = source
    }
}

/**
 * An arc inscription that is a pattern: it always evaluates to [count] copies of one token, and given
 * a token it can find the variable values that produce it. The binding search uses this to bind
 * variables from input places instead of enumerating their colour sets.
 */
public interface PatternInscription<T> : ArcInscription<T> {
    /** How many copies of the matched token the pattern denotes. */
    public val count: Int

    /** Extends [binding] so that this pattern evaluates to `count` copies of [token], or returns null if impossible. */
    public fun match(
        token: T,
        binding: Binding,
    ): Binding?
}

/** Binds [variable] to [value], or checks an existing value; null if they conflict or [value] is outside its colour set. */
public fun <T> Binding.matching(
    variable: Variable<T>,
    value: T,
): Binding? =
    when {
        isBound(variable) -> if (this[variable] == value) this else null
        value !in variable.colourSet -> null
        else -> put(variable, value)
    }

/**
 * [matching] for a [value] the caller has already found in the variable's colour set, which saves
 * checking it again: for a list colour set that means checking every element.
 */
public fun <T> Binding.matchingMember(
    variable: Variable<T>,
    value: T,
): Binding? =
    when {
        isBound(variable) -> if (this[variable] == value) this else null
        else -> put(variable, value)
    }

/** A transition's delay (CPN Tools' time region, `@+expr`): how far in the future its output tokens are. */
public interface Delay {
    public val variables: Set<Variable<*>>

    public fun evaluate(binding: Binding): Long

    public companion object {
        public val NONE: Delay = constant(0)

        public fun constant(delay: Long): Delay =
            object : Delay {
                override val variables: Set<Variable<*>> = emptySet()

                override fun evaluate(binding: Binding): Long = delay

                override fun toString(): String = "@+$delay"
            }
    }
}

/** A transition guard: a boolean condition over a binding. */
public interface Guard {
    public val variables: Set<Variable<*>>

    public fun evaluate(binding: Binding): Boolean

    /**
     * The conditions that must all hold, in the order they are evaluated: the elements of a CPN ML
     * guard list `[a, b]` and the operands of `andalso`. Each is a guard over its own variables, so
     * the binding search can check it as soon as those are bound, before binding the rest.
     */
    public val conjuncts: List<Guard> get() = listOf(this)

    /**
     * True if evaluating the guard has no effect and depends on the binding alone: no random draws,
     * no model time. Only then may the binding search evaluate it early or more than once per
     * binding. False unless an implementation knows better.
     */
    public val isPure: Boolean get() = false

    public companion object {
        /** The empty guard, always satisfied. */
        public val TRUE: Guard =
            object : Guard {
                override val variables: Set<Variable<*>> = emptySet()

                override fun evaluate(binding: Binding): Boolean = true

                override val conjuncts: List<Guard> = emptyList()

                override val isPure: Boolean = true

                override fun toString(): String = "true"
            }

        public fun of(
            vararg variables: Variable<*>,
            source: String = "<guard>",
            condition: (Binding) -> Boolean,
        ): Guard =
            object : Guard {
                override val variables: Set<Variable<*>> = variables.toSet()

                override fun evaluate(binding: Binding): Boolean = condition(binding)

                override fun toString(): String = source
            }
    }
}
