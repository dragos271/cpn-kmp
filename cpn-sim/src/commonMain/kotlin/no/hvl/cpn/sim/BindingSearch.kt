package no.hvl.cpn.sim

import no.hvl.cpn.core.Binding
import no.hvl.cpn.core.Guard
import no.hvl.cpn.core.Marking
import no.hvl.cpn.core.PatternInscription
import no.hvl.cpn.core.Place
import no.hvl.cpn.core.Transition
import no.hvl.cpn.core.Variable

/** A transition variable that neither an input-arc pattern nor a small colour set can bind. */
public class UnboundVariableException(
    message: String,
) : IllegalArgumentException(message)

/**
 * Finds the enabled bindings of transitions, in the style of the CPN Tools simulator:
 *
 * 1. variables on input-arc patterns ([PatternInscription]) are bound by matching the tokens on
 *    those places, backtracking over the choices;
 * 2. the remaining variables are enumerated over their colour sets, which must be finite and have at
 *    most [maxEnumeration] colours;
 * 3. each candidate is kept if the guard holds and the full enabling rule is satisfied.
 *
 * The guard is also checked during the search: each of its [Guard.conjuncts] as soon as its variables
 * are bound, in order, as long as they are pure. A transition that takes a batch `bl` and a block `b`
 * with guard `[length bl < 150]` is then rejected once per full batch, not once per waiting block.
 * Conjuncts are checked in their own order, and one that fails to evaluate is left to the final check,
 * so this finds the same bindings and raises the same errors as checking whole bindings only.
 *
 * Step 2 is decided once per transition, so a variable that can never be bound is reported when the
 * search is created, not in the middle of a simulation.
 *
 * @throws UnboundVariableException if some transition has such a variable.
 */
public class BindingSearch(
    public val semantics: Semantics,
    public val maxEnumeration: Int = 100,
) {
    private class Plan(
        val transition: Transition,
        val patterns: List<Pair<Place<Any?>, PatternInscription<Any?>>>,
        val enumerated: List<Variable<Any?>>,
        /** The leading pure conjuncts of the guard: the ones the search may check early. */
        val early: List<Guard>,
        /** True if [early] is the whole guard, so a binding that passes it needs no second check. */
        val wholeGuard: Boolean,
        /**
         * True if every input arc is a pattern and no two take from the same place. A binding matched
         * from the tokens available now, whose guard has been checked, is then enabled now.
         */
        val matchedIsEnabled: Boolean,
    )

    private val plans: Map<Transition, Plan> = semantics.transitions.associateWith(::plan)

    /** All enabled bindings of [transition] in [marking], without duplicates. */
    public fun enabledBindings(
        transition: Transition,
        marking: Marking,
    ): List<BindingElement> {
        val plan = planOf(transition)
        // No duplicates to remove: a pattern evaluates to the token it matched, so different tokens
        // (or enumerated values) always give different bindings.
        val found = ArrayList<BindingElement>()
        search(plan, marking, now = true) { element, guardChecked ->
            if (enabledNow(plan, element, marking, guardChecked)) found += element
            false
        }
        return found
    }

    /**
     * True if [transition] has some enabled binding in [marking]. Stops at the first one, so it is
     * much cheaper than [enabledBindings] when a transition has many: a station with 300 machine
     * slots has 300 bindings per waiting specimen.
     */
    public fun isEnabled(
        transition: Transition,
        marking: Marking,
    ): Boolean {
        val plan = planOf(transition)
        return search(plan, marking, now = true) { element, guardChecked -> enabledNow(plan, element, marking, guardChecked) }
    }

    /** For a candidate from a search with `now`: is it enabled at the marking's time? */
    private fun enabledNow(
        plan: Plan,
        element: BindingElement,
        marking: Marking,
        guardChecked: Boolean,
    ): Boolean =
        (guardChecked && plan.matchedIsEnabled) ||
            semantics.enablingTime(listOf(element), marking, guardChecked)?.let { it <= marking.time } == true

    /**
     * The earliest model time after the marking's at which some binding element becomes enabled, or
     * null if none ever will without other transitions firing (timed nets, T3.2). The clock moves
     * there when nothing is enabled now.
     */
    public fun nextEnablingTime(marking: Marking): Long? {
        var earliest: Long? = null
        for (transition in semantics.transitions) {
            // A token whose earliest time stamp is not before the best time found so far cannot give an earlier one.
            search(plans.getValue(transition), marking, before = { earliest }) { element, guardChecked ->
                val time = semantics.enablingTime(listOf(element), marking, guardChecked)
                if (time != null && time > marking.time && (earliest == null || time < earliest!!)) earliest = time
                false
            }
        }
        return earliest
    }

    /** All enabled binding elements of all transitions in [marking]. */
    public fun enabledBindingElements(marking: Marking): List<BindingElement> =
        semantics.transitions.flatMap { enabledBindings(it, marking) }

    /** True if no transition is enabled in [marking], now or (for timed nets) at a later time. */
    public fun isDead(marking: Marking): Boolean =
        semantics.transitions.none { isEnabled(it, marking) } &&
            (!semantics.net.isTimed || nextEnablingTime(marking) == null)

    private fun planOf(transition: Transition): Plan =
        plans[transition]
            ?: throw IllegalArgumentException("Transition '${transition.name}' is not part of net '${semantics.net.name}'")

    /**
     * Calls [onCandidate] with each full binding the patterns and enumeration give whose early guard
     * conjuncts hold, and whether that is the whole guard; stops, returning true, as soon as it
     * returns true. See [matchPatterns] for [now] and [before].
     */
    private fun search(
        plan: Plan,
        marking: Marking,
        now: Boolean = false,
        before: (() -> Long?)? = null,
        onCandidate: (BindingElement, Boolean) -> Boolean,
    ): Boolean {
        // Places with fewer distinct tokens first: fewer branches near the root of the search.
        val patterns =
            plan.patterns.sortedBy { (place, _) -> if (place.timed) marking.timed(place).distinctCount else marking[place].distinct.size }
        val checked = advanceGuard(plan, Binding.EMPTY, 0)
        if (checked == FAILED) return false
        return matchPatterns(plan, patterns, 0, Binding.EMPTY, checked, marking, now, before) { partial, afterPatterns ->
            enumerate(plan, 0, partial, afterPatterns) { binding, conjuncts ->
                onCandidate(BindingElement(plan.transition, binding), plan.wholeGuard && conjuncts == plan.early.size)
            }
        }
    }

    /**
     * Checks the early guard conjuncts after the first [checked], in order, while their variables are
     * bound in [binding]. Returns how many have now held, [FAILED] if one is false, or [GAVE_UP] if one
     * failed to evaluate: the final check then evaluates the whole guard and reports the error, if that
     * binding is ever complete.
     */
    private fun advanceGuard(
        plan: Plan,
        binding: Binding,
        checked: Int,
    ): Int {
        if (checked == GAVE_UP) return GAVE_UP
        var count = checked
        while (count < plan.early.size) {
            val conjunct = plan.early[count]
            if (!conjunct.variables.all(binding::isBound)) break
            val holds =
                try {
                    conjunct.evaluate(binding)
                } catch (e: Exception) {
                    return GAVE_UP
                }
            if (!holds) return FAILED
            count++
        }
        return count
    }

    /**
     * Calls [onMatch] for each way to match the patterns; stops, returning true, as soon as it returns
     * true. With [now], only tokens available at the marking's time are matched: a binding that uses a
     * token with a later time stamp cannot be enabled now. This matters for timed places that hold many
     * tokens still in progress, such as specimens being processed overnight.
     */
    private fun matchPatterns(
        plan: Plan,
        patterns: List<Pair<Place<Any?>, PatternInscription<Any?>>>,
        index: Int,
        binding: Binding,
        checked: Int,
        marking: Marking,
        now: Boolean,
        before: (() -> Long?)?,
        onMatch: (Binding, Int) -> Boolean,
    ): Boolean {
        if (index == patterns.size) return onMatch(binding, checked)
        val (place, pattern) = patterns[index]
        val timed = if (place.timed) marking.timed(place) else null

        fun tryToken(
            token: Any?,
            count: Int,
        ): Boolean {
            if (count < pattern.count) return false
            if (timed != null && before != null) {
                val bound = before()
                // The pattern needs `count` tokens of this colour; the count-th earliest is when they all are there.
                if (bound != null && timed.timestamps(token)[pattern.count - 1] >= bound) return false
            }
            val extended = pattern.match(token, binding) ?: return false
            val nowChecked = advanceGuard(plan, extended, checked)
            if (nowChecked == FAILED) return false
            return matchPatterns(plan, patterns, index + 1, extended, nowChecked, marking, now, before, onMatch)
        }
        if (now && timed != null) return timed.anyAvailable(marking.time, ::tryToken)
        for ((token, count) in marking[place].entries()) {
            if (tryToken(token, count)) return true
        }
        return false
    }

    /** Calls [onBinding] for each value of the enumerated variables; stops, returning true, as soon as it returns true. */
    private fun enumerate(
        plan: Plan,
        index: Int,
        binding: Binding,
        checked: Int,
        onBinding: (Binding, Int) -> Boolean,
    ): Boolean {
        if (index == plan.enumerated.size) return onBinding(binding, checked)
        val variable = plan.enumerated[index]
        for (value in variable.colourSet.values!!) {
            val extended = binding.with(variable, value)
            val nowChecked = advanceGuard(plan, extended, checked)
            if (nowChecked == FAILED) continue
            if (enumerate(plan, index + 1, extended, nowChecked, onBinding)) return true
        }
        return false
    }

    private fun plan(transition: Transition): Plan {
        @Suppress("UNCHECKED_CAST")
        val patterns =
            semantics
                .inputArcs(transition)
                .mapNotNull { arc -> (arc.inscription as? PatternInscription<*>)?.let { arc.place to it } }
                as List<Pair<Place<Any?>, PatternInscription<Any?>>>
        val bound = patterns.flatMap { (_, pattern) -> pattern.variables }.toSet()

        @Suppress("UNCHECKED_CAST")
        val enumerated = (semantics.variablesOf(transition) - bound).toList() as List<Variable<Any?>>
        for (variable in enumerated) {
            val size = variable.colourSet.values?.size
            if (size == null || size > maxEnumeration) {
                val reason = if (size == null) "is infinite" else "has $size colours (limit $maxEnumeration)"
                throw UnboundVariableException(
                    "Variable '${variable.name}' of transition '${transition.name}' is not bound by an input-arc pattern, " +
                        "and its colour set ${variable.colourSet} $reason",
                )
            }
        }
        val conjuncts = transition.guard.conjuncts
        val early = conjuncts.takeWhile { it.isPure }
        val inputs = semantics.inputArcs(transition)
        val matchedIsEnabled = patterns.size == inputs.size && inputs.map { it.place }.toSet().size == inputs.size
        return Plan(transition, patterns, enumerated, early, wholeGuard = early.size == conjuncts.size, matchedIsEnabled)
    }

    private companion object {
        /** [advanceGuard]: a conjunct is false. */
        const val FAILED = -1

        /** [advanceGuard]: a conjunct could not be evaluated; stop checking early on this branch. */
        const val GAVE_UP = -2
    }
}
