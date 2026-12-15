// This file is released under the MIT license.
// Copyright (c) 2016-2026, Mike Lischke, Federico Tomassetti
//
// See LICENSE file for more info.

package me.tomassetti.antlr4c3

import org.antlr.v4.runtime.*
import org.antlr.v4.runtime.atn.*
import org.antlr.v4.runtime.misc.IntervalSet
import java.util.concurrent.ConcurrentHashMap

typealias TokenKind = Int
typealias RuleIndex = Int
typealias TokenList = MutableList<TokenKind>
typealias RuleList = MutableList<RuleIndex>
typealias RuleKind = Int
typealias ParserStack = List<RuleKind>

/**
 * A candidate rule, with the token index at which it started and the call stack that led to it.
 */
data class CandidateRule(val startTokenIndex: Int, val ruleList: RuleList)

/**
 * Options for a single candidate collection run.
 *
 * @property timeout Maximum time in milliseconds the collection may take. Values <= 0 disable the timeout.
 * @property isCancelled Polled during collection; return true to abort the collection.
 */
data class CollectCandidatesOptions(
    val timeout: Long = 0,
    val isCancelled: () -> Boolean = { false },
)

// All the candidates which have been found. Tokens and rules are separated (both use a numeric value).
// Token entries include a list of tokens that directly follow them (see also the "following" member in the FollowSetWithPath class).
class CandidatesCollection {

    // The map keys are the lexer tokens
    // The list consists of further token ids which directly follow the given token in the grammar (if any)
    var tokens: MutableMap<TokenKind, TokenList> = HashMap()

    // The map keys are the rule indices
    // The value contains the start token index and the call stack at which the given rule was found during evaluation.
    // This allows to determine a context for rules that are used in different places.
    var rules: MutableMap<RuleIndex, CandidateRule> = HashMap()

    // The rule stack that was active when a candidate token was collected. Kept for backwards compatibility of this
    // port, since the original Kotlin API exposed it.
    var tokensContext: MutableMap<TokenKind, ParserStack> = HashMap()

    // True if the collection was cancelled or timed out. In that case the candidates may be incomplete.
    var isCancelled: Boolean = false

    override fun toString(): String {
        return "CandidatesCollection(tokens=$tokens, rules=$rules, tokensContext=$tokensContext, " +
            "isCancelled=$isCancelled)"
    }

    fun clear() {
        this.rules.clear()
        this.tokens.clear()
        this.tokensContext.clear()
    }

    fun show(ruleNames: Array<String>, vocabulary: Vocabulary) {
        println("\n\nCollected rules:\n")
        for ((key, value) in this.rules) {
            var path = ""
            for (token in value.ruleList) {
                path += ruleNames[token] + " "
            }
            println(ruleNames[key] + ", path: " + path)
        }

        val sortedTokens: MutableSet<String> = HashSet()
        for ((key, value1) in this.tokens) {
            var value: String = vocabulary.getDisplayName(key)
            for (following in value1) {
                value += " " + vocabulary.getDisplayName(following)
            }
            sortedTokens.add(value)
        }

        println("\n\nCollected tokens:\n")
        for (symbol in sortedTokens) {
            println(symbol)
        }
        println("\n\n")
    }

}

// A record for a follow set along with the path at which this set was found.
// If there is only a single symbol in the interval set then we also collect and store tokens which follow
// this symbol directly in its rule (i.e. there is no intermediate rule transition). Only single label transitions
// are considered. This is useful if you have a chain of tokens which can be suggested as a whole, because there is
// a fixed sequence in the grammar.
private class FollowSetWithPath(val intervals: IntervalSet) {
    var path: RuleList = ArrayList()
    var following: TokenList = ArrayList()

    override fun toString(): String {
        return "FollowSetWithPath(intervals=$intervals, path=$path, following=$following)"
    }
}

// A list of follow sets (for a given state number) + all of them combined for quick hit tests + whether they are
// exhaustive (false if subsequent yet-unprocessed rules could add further tokens to the follow set, true otherwise).
// This data is static in nature (because the used ATN states are part of a static struct: the ATN).
// Hence it can be shared between all C3 instances, however it depends on the actual parser class (type).
// Follow sets that depend on a semantic predicate must not be shared between collection runs, since the predicate
// can evaluate differently in a later run.
private class FollowSetsHolder(
    val sets: List<FollowSetWithPath>,
    val combined: IntervalSet,
    val isExhaustive: Boolean,
    val dependsOnPredicates: Boolean,
) {
    override fun toString(): String {
        return "FollowSetsHolder(sets=$sets, combined=$combined, isExhaustive=$isExhaustive, " +
            "dependsOnPredicates=$dependsOnPredicates)"
    }
}

// Token stream position info after a rule was processed.
private typealias RuleEndStatus = MutableSet<Int>

private class PipelineEntry(val state: ATNState, val tokenListIndex: Int)

private data class RuleWithStartToken(val startTokenIndex: Int, val ruleIndex: Int)

// The main class for doing the collection process.
class CodeCompletionCore(private val parser: Parser) {

    companion object {
        // Follow sets are cached by parser class name. They are shared between all instances, and survive across
        // collection runs. Follow sets that depend on semantic predicates are not cached here.
        private val followSetsByATN =
            ConcurrentHashMap<String, ConcurrentHashMap<Int, FollowSetsHolder>>()

        // Memoization points for follow set collection depend only on the ATN, so they are computed once per parser
        // class and shared between all instances.
        private val followSetMemoStatesByATN = ConcurrentHashMap<String, BooleanArray>()

        private val atnStateTypeMap: List<String> = listOf(
            "invalid",
            "basic",
            "rule start",
            "block start",
            "plus block start",
            "star block start",
            "token start",
            "rule stop",
            "block end",
            "star loop back",
            "star loop entry",
            "plus loop back",
            "loop end",
        )

        @JvmStatic
        fun fromParser(parser: Parser): CodeCompletionCore {
            return CodeCompletionCore(parser)
        }
    }

    private val atn: ATN = parser.atn
    private val vocabulary: Vocabulary = parser.vocabulary
    private val ruleNames: Array<String> = parser.ruleNames

    // Debugging options. Print human readable ATN state and other info.
    var showResult = false                 // Not dependent on showDebugOutput. Prints the collected rules + tokens to terminal.
    var showDebugOutput = false            // Enables printing ATN state info to terminal.
    var debugOutputWithTransitions = false // Only relevant when showDebugOutput is true. Enables transition printing for a state.
    var showRuleStack = false              // Also depends on showDebugOutput. Enables call stack printing for each rule recursion.

    fun enableDebug() {
        showResult = true
        showDebugOutput = true
        debugOutputWithTransitions = true
        showRuleStack = true
    }

    // Tailoring of the result.
    var ignoredTokens: MutableSet<TokenKind> = HashSet()   // Tokens which should not appear in the candidates set.
    var preferredRules: MutableSet<RuleIndex> = HashSet()  // Rules which replace any candidate token they contain.
    // This allows to return descriptive rules (e.g. className, instead of ID/identifier).

    // Specify if preferred rules should be translated top-down (higher index rule returns first) or
    // bottom-up (lower index rule returns first).
    var translateRulesTopDown = false

    private var tokens: MutableList<Token> = ArrayList()
    private var precedenceStack: MutableList<Int> = ArrayList()
    private var statesProcessed = 0
    private var tokenStartIndex = 0

    private var timeout = 0L
    private var isCancelledCallback: (() -> Boolean)? = null
    private var timeoutStart = 0L
    private var cancelled = false

    // A mapping of rule index + token stream position to end token positions.
    // A rule which has been visited before with the same input position will always produce the same output positions.
    // Left-recursive rules also depend on the precedence level they were entered with, so for them the precedence is
    // part of the key. Non-left-recursive rules ignore the precedence level.
    private val shortcutMap: MutableMap<Int, MutableMap<Long, RuleEndStatus>> = HashMap()

    // Follow sets which depend on semantic predicates. They are only valid for the current collection run and are
    // cleared at the start of the next one.
    private val runFollowSets: MutableMap<Int, FollowSetsHolder> = HashMap()

    // Set while collecting follow sets if a semantic predicate was evaluated.
    private var followSetsUsePredicates = false

    private val candidates = CandidatesCollection()

    /**
     * This is the main entry point. The caret token index specifies the token stream index for the token which currently
     * covers the caret (or any other position you want to get code completion candidates for).
     * Optionally you can pass in a parser rule context which limits the ATN walk to only that or called rules. This can
     * significantly speed up the retrieval process but might miss some candidates (if they are outside of the given
     * context).
     *
     * @param caretTokenIndex The index of the token at the caret position.
     * @param context An optional parser rule context to limit the search space.
     * @param options Options to cancel the collection, either by a callback or after a timeout.
     * @return The collection of completion candidates. If the collection was cancelled or timed out, its
     *         [CandidatesCollection.isCancelled] flag is set and the candidates may be incomplete.
     */
    @JvmOverloads
    fun collectCandidates(caretTokenIndex: Int, context: ParserRuleContext? = null,
        options: CollectCandidatesOptions? = null): CandidatesCollection {
        resetCancellation(options)

        shortcutMap.clear()
        runFollowSets.clear()
        candidates.clear()
        statesProcessed = 0
        precedenceStack = ArrayList()

        tokenStartIndex = context?.start?.tokenIndex ?: 0
        val tokenStream = parser.tokenStream

        tokens = ArrayList()
        var positioned = false
        // Streams that do not buffer (e.g. UnbufferedTokenStream) only allow seeking within marked ranges, so keep the
        // tokens from the current position alive while they are collected. Only positions at or after the current
        // stream position can be revisited on such streams, so a start index before it is not supported there.
        val marker = tokenStream.mark()
        // Force lazy initialization of cold streams, so that the index to restore is well defined.
        tokenStream.LT(1)
        val savedIndex = tokenStream.index()
        try {
            if (!checkCancelled(true)) {
                tokenStream.seek(tokenStartIndex)
                positioned = true
                while (true) {
                    if (checkCancelled(true)) {
                        break
                    }

                    val token = tokenStream.LT(1)
                    if (token == null) {
                        break
                    }

                    if (tokenStream is UnbufferedTokenStream<*> && token.channel != Token.DEFAULT_CHANNEL) {
                        // Unlike CommonTokenStream, UnbufferedTokenStream does not filter by channel on its own.
                        tokenStream.consume()
                        continue
                    }

                    tokens.add(token)
                    if (token.tokenIndex >= caretTokenIndex || token.type == Token.EOF) {
                        break
                    }

                    tokenStream.consume()
                }
            }
        } finally {
            if (positioned) {
                tokenStream.seek(savedIndex)
            }
            tokenStream.release(marker)
        }

        if (!cancelled) {
            val callStack: MutableList<RuleWithStartToken> = ArrayList()
            val startRule = context?.ruleIndex ?: 0
            processRule(atn.ruleToStartState[startRule] as RuleStartState, 0, callStack, 0, 0)
        }

        // Follow lists are cached as part of the follow sets, so ignored tokens can only be removed when emitting the
        // result. Replace the lists instead of mutating them to keep the cached follow sets intact.
        for ((symbol, following) in candidates.tokens) {
            var hasIgnoredTokens = false
            for (token in following) {
                if (ignoredTokens.contains(token)) {
                    hasIgnoredTokens = true
                    break
                }
            }

            if (hasIgnoredTokens) {
                candidates.tokens[symbol] = following.filter { !ignoredTokens.contains(it) }.toMutableList()
            }
        }

        if (showResult) {
            if (candidates.isCancelled) {
                println("*** CANCELLED ***")
            }

            println("States processed: $statesProcessed")
            candidates.show(ruleNames, vocabulary)
        }

        // Time may have been spent computing follow sets, or the callback may have flipped during the walk.
        checkCancelled(true)

        // The core reuses its collection for the next call, so hand out a snapshot that stays stable.
        val result = CandidatesCollection()
        result.isCancelled = candidates.isCancelled
        for ((token, following) in candidates.tokens) {
            result.tokens[token] = following.toMutableList()
        }
        for ((ruleIndex, rule) in candidates.rules) {
            result.rules[ruleIndex] = CandidateRule(rule.startTokenIndex, rule.ruleList.toMutableList())
        }
        for ((token, stack) in candidates.tokensContext) {
            result.tokensContext[token] = stack.toList()
        }

        return result
    }

    /**
     * Check if the predicate associated with the given transition evaluates to true.
     */
    private fun checkPredicate(transition: PredicateTransition): Boolean {
        return transition.predicate.eval(parser, ParserRuleContext.EMPTY)
    }

    /**
     * Checks whether the current run was cancelled by the caller or has timed out. Once a run is cancelled, the
     * check keeps returning true.
     */
    private fun checkCancelled(includeTimeout: Boolean): Boolean {
        if (cancelled) {
            return true
        }

        if (isCancelledCallback?.invoke() == true
            || (includeTimeout && timeout > 0 && System.nanoTime() - timeoutStart > timeout * 1_000_000.0)) {
            cancelled = true
            candidates.isCancelled = true
        }

        return cancelled
    }

    /**
     * Prepares the cancellation state for a new run.
     */
    private fun resetCancellation(options: CollectCandidatesOptions?) {
        timeout = options?.timeout ?: 0
        isCancelledCallback = options?.isCancelled
        timeoutStart = System.nanoTime()
        cancelled = false
        candidates.isCancelled = false
    }

    /**
     * Walks the rule chain upwards or downwards (depending on [translateRulesTopDown]) to see if that matches any of
     * the preferred rules. If found, that rule is added to the collection candidates and true is returned.
     */
    private fun translateStackToRuleIndex(ruleWithStartTokenList: List<RuleWithStartToken>): Boolean {
        if (preferredRules.isEmpty()) {
            return false
        }

        // Change the direction we iterate over the rule stack.
        if (translateRulesTopDown) {
            // Loop over the rule stack from lowest to highest rule level. This will prioritize a lower preferred rule
            // if it is a child of a higher one that is also a preferred rule.
            for (i in ruleWithStartTokenList.indices.reversed()) {
                if (translateToRuleIndex(i, ruleWithStartTokenList)) {
                    return true
                }
            }
        } else {
            // Loop over the rule stack from highest to lowest rule level. This will prioritize a higher preferred rule
            // if it contains a lower one that is also a preferred rule.
            for (i in ruleWithStartTokenList.indices) {
                if (translateToRuleIndex(i, ruleWithStartTokenList)) {
                    return true
                }
            }
        }

        return false
    }

    /**
     * Given the index of a rule from a rule chain, check if that matches any of the preferred rules. If it matches,
     * that rule is added to the collection candidates and true is returned.
     */
    private fun translateToRuleIndex(i: Int, ruleWithStartTokenList: List<RuleWithStartToken>): Boolean {
        val ruleWithStartToken = ruleWithStartTokenList[i]
        val ruleIndex = ruleWithStartToken.ruleIndex
        if (!preferredRules.contains(ruleIndex)) {
            return false
        }

        // Add the rule to our candidates list along with the current rule path,
        // but only if there isn't already an entry like that.
        val path = ruleWithStartTokenList.subList(0, i).map { it.ruleIndex }.toMutableList()
        var addNew = true
        for ((candidateRuleIndex, candidate) in candidates.rules) {
            if (candidateRuleIndex != ruleIndex || candidate.ruleList.size != path.size) {
                continue
            }

            // Found an entry for this rule. Same path? If so don't add a new (duplicate) entry.
            var samePath = true
            for (j in path.indices) {
                if (path[j] != candidate.ruleList[j]) {
                    samePath = false
                    break
                }
            }
            if (samePath) {
                addNew = false
                break
            }
        }

        if (addNew) {
            candidates.rules[ruleIndex] = CandidateRule(ruleWithStartToken.startTokenIndex, path)
            if (showDebugOutput) {
                println("=====> collected: ${ruleNames[ruleIndex]}")
            }
        }

        return true
    }

    /**
     * This method follows the given transition and collects all symbols within the same rule that directly follow it
     * without intermediate transitions to other rules and only if there is a single symbol for a transition.
     */
    private fun getFollowingTokens(transition: Transition): TokenList {
        val result: TokenList = ArrayList()

        val pipeline: MutableList<ATNState> = ArrayList()
        pipeline.add(transition.target)

        while (pipeline.isNotEmpty()) {
            val state = pipeline.removeAt(pipeline.size - 1)

            for (outgoing in state.transitions) {
                if (outgoing.serializationType == Transition.ATOM) {
                    val label = outgoing.label()
                    if (label != null && label.size() == 1) {
                        result.add(label.minElement)
                        pipeline.add(outgoing.target)
                    }
                }
            }
        }

        return result
    }

    /**
     * Entry point for the recursive follow set collection function.
     */
    private fun determineFollowSets(start: ATNState, stop: ATNState): FollowSetsHolder {
        followSetsUsePredicates = false
        val collector = FollowSetCollector(start.ruleIndex, stop)
        val isExhaustive = collector.collectFollowSets(start)
        val sets = collector.followSets()

        // Sets are split by path to allow translating them to preferred rules. But for quick hit tests
        // it is also useful to have a set with all symbols combined.
        val combined = IntervalSet()
        for (set in sets) {
            combined.addAll(set.intervals)
        }

        return FollowSetsHolder(sets, combined, isExhaustive, followSetsUsePredicates)
    }

    /**
     * For each ATN state (by state number) whether the result of a follow set collection starting there may be
     * memoized and reused within one follow set determination. See [FollowSetCollector] for the reasoning.
     */
    private val followSetMemoStates: BooleanArray by lazy {
        followSetMemoStatesByATN.computeIfAbsent(parser.javaClass.name) { determineFollowSetMemoStates() }
    }

    /**
     * A state is a memoization point if collection can reach it more than once (it is a rule start state or has
     * several predecessors) and it is not part of a cycle in its rule. Edges are the ones [FollowSetCollector] can
     * follow without leaving the current rule invocation: epsilon transitions, and from a rule transition to its
     * follow state. Cycles are found with an iterative version of Tarjan's strongly connected components algorithm.
     */
    private fun determineFollowSetMemoStates(): BooleanArray {
        val count = atn.states.size
        val successors = Array(count) { IntArray(0) }
        val predecessorCount = IntArray(count)
        for (state in atn.states) {
            if (state == null || state.stateType == ATNState.RULE_STOP) {
                continue
            }

            val targets = ArrayList<Int>()
            for (transition in state.transitions) {
                if (transition is RuleTransition) {
                    targets.add(transition.followState.stateNumber)
                } else if (transition.isEpsilon) {
                    targets.add(transition.target.stateNumber)
                }
            }
            successors[state.stateNumber] = targets.toIntArray()
            for (target in targets) {
                ++predecessorCount[target]
            }
        }

        val cyclic = BooleanArray(count)
        val index = IntArray(count) { -1 }
        val lowLink = IntArray(count)
        val onStack = BooleanArray(count)
        val componentStack = ArrayList<Int>()
        val callStack = ArrayList<IntArray>() // Pairs of state number and next successor position.
        var nextIndex = 0
        for (root in 0 until count) {
            if (index[root] >= 0) {
                continue
            }

            index[root] = nextIndex
            lowLink[root] = nextIndex++
            componentStack.add(root)
            onStack[root] = true
            callStack.add(intArrayOf(root, 0))
            while (callStack.isNotEmpty()) {
                val frame = callStack[callStack.size - 1]
                val state = frame[0]
                if (frame[1] < successors[state].size) {
                    val next = successors[state][frame[1]++]
                    if (next == state) {
                        cyclic[state] = true
                    }
                    if (index[next] < 0) {
                        index[next] = nextIndex
                        lowLink[next] = nextIndex++
                        componentStack.add(next)
                        onStack[next] = true
                        callStack.add(intArrayOf(next, 0))
                    } else if (onStack[next]) {
                        lowLink[state] = minOf(lowLink[state], index[next])
                    }
                    continue
                }

                callStack.removeAt(callStack.size - 1)
                if (callStack.isNotEmpty()) {
                    val parent = callStack[callStack.size - 1][0]
                    lowLink[parent] = minOf(lowLink[parent], lowLink[state])
                }
                if (lowLink[state] == index[state]) {
                    var member: Int
                    val componentStart = componentStack.lastIndexOf(state)
                    val isCycle = componentStack.size - componentStart > 1
                    do {
                        member = componentStack.removeAt(componentStack.size - 1)
                        onStack[member] = false
                        if (isCycle) {
                            cyclic[member] = true
                        }
                    } while (member != state)
                }
            }
        }

        return BooleanArray(count) {
            val state = atn.states[it]
            state != null && !cyclic[it] && state.stateType != ATNState.RULE_STOP
                && (state.stateType == ATNState.RULE_START || predecessorCount[it] > 1)
        }
    }

    // A memoized follow set collection result: whether it is exhaustive, and the follow sets it added, in the order of
    // their last occurrence.
    private class FollowSetMemo(val isExhaustive: Boolean, val sets: List<FollowSetWithPath>)

    // Identifies a follow set: the transition it was created for and the rule stack (context) it was found with.
    private data class FollowSetKey(val context: Int, val transition: Transition)

    /**
     * Collects the follow sets for one call of [determineFollowSets].
     *
     * Without memoization, the recursion only stops at states on the active path ([stateStack]), so subgraphs which
     * were already completely traversed are traversed again whenever they are reached on another path. With nested
     * nullable rules (e.g. `r0: r1 r1; r1: r2 r2; ...; rn: ;`) this takes exponential time and produces exponentially
     * many identical follow sets. Hence:
     *
     * - Each follow set is created once per transition and rule stack. Every time it is found again it is appended
     *   to [log] again, and [followSets] returns the distinct sets in the order of their last occurrence. The
     *   consumers of follow sets (candidate tokens, their contexts and following tokens, preferred rules) give the
     *   same result for this list as for the full list with duplicates, since later sets override earlier ones.
     *
     * - The result of a collection starting at a memoization point (see [determineFollowSetMemoStates]) is stored
     *   per state and rule stack, and replayed when the same state is reached with the same rule stack again.
     *
     * Replaying is only correct if a new collection would do exactly the same, i.e. if no state it visits is on
     * the active path below its start state, which would cut it short. Within one rule invocation such a state
     * would form a cycle with the start state, which memoization points are never part of. A state of another
     * rule invocation on the active path cannot be visited again, since a rule on the rule stack is never entered
     * again; the one exception is the start rule, which is not on the rule stack initially and can be entered once
     * more. Collections which visit the start rule in such a nested invocation ([tainted]), or which were cut short
     * by a state below their start state ([lowestHit]), are never memoized.
     *
     * Predicates are evaluated again only if their results are not memoized, which is fine since they cannot change
     * during one follow set determination ([followSetsUsePredicates] was set when they were first evaluated). The
     * memoized results are not kept beyond one determination.
     */
    private inner class FollowSetCollector(private val startRule: Int, private val stopState: ATNState) {
        private val stateStack = ArrayList<ATNState>()
        private val ruleStack = ArrayList<Int>()

        // The current rule stack as a number, assigned in order of first use. 0 is the empty rule stack.
        private var context = 0
        private val childContexts = HashMap<Long, Int>()

        private val log = ArrayList<FollowSetWithPath>()
        private val createdSets = HashMap<FollowSetKey, FollowSetWithPath>()
        private val memo = HashMap<Long, FollowSetMemo>()

        // The lowest position in the state stack where the current collection hit the active path.
        private var lowestHit = Int.MAX_VALUE

        // Set if the current collection visited the start rule in a nested invocation.
        private var tainted = false

        fun followSets(): List<FollowSetWithPath> = compactLog(0)

        /**
         * Collects possible tokens which could be matched following the given ATN state. This is essentially the
         * same algorithm as used in the LL1Analyzer class, but here we consider predicates also and use no parser
         * rule context.
         *
         * Returns true if the follow set is exhaustive, i.e. we terminated before the rule end was reached, so no
         * subsequent rules could add tokens.
         */
        fun collectFollowSets(s: ATNState): Boolean {
            val stackPosition = stateStack.indexOfFirst { it === s }
            if (stackPosition >= 0) {
                lowestHit = minOf(lowestHit, stackPosition)

                return true
            }

            if (s === stopState || s.stateType == ATNState.RULE_STOP) {
                return false
            }

            val memoKey = if (followSetMemoStates[s.stateNumber]) {
                (s.stateNumber.toLong() shl 32) or context.toLong()
            } else {
                -1L
            }
            if (memoKey >= 0) {
                val memoized = memo[memoKey]
                if (memoized != null) {
                    log.addAll(memoized.sets)

                    return memoized.isExhaustive
                }
            }

            val startPosition = stateStack.size
            val logStart = log.size
            val outerLowestHit = lowestHit
            val outerTainted = tainted
            lowestHit = Int.MAX_VALUE
            tainted = s.ruleIndex == startRule && context != 0
            stateStack.add(s)

            var isExhaustive = true
            for (transition in s.transitions) {
                if (transition is RuleTransition) {
                    if (ruleStack.contains(transition.target.ruleIndex)) {
                        continue
                    }

                    val outerContext = context
                    context = childContexts.getOrPut((outerContext.toLong() shl 32) or
                        transition.target.ruleIndex.toLong()) { childContexts.size + 1 }
                    ruleStack.add(transition.target.ruleIndex)
                    val ruleFollowSetsIsExhaustive = collectFollowSets(transition.target)
                    ruleStack.removeAt(ruleStack.size - 1)
                    context = outerContext

                    // If the subrule had an epsilon transition to the rule end, the tokens added to
                    // the follow set are non-exhaustive and we should continue processing subsequent transitions
                    // post-rule.
                    if (!ruleFollowSetsIsExhaustive) {
                        val nextStateFollowSetsIsExhaustive = collectFollowSets(transition.followState)
                        isExhaustive = isExhaustive && nextStateFollowSetsIsExhaustive
                    }
                } else if (transition is PredicateTransition) {
                    followSetsUsePredicates = true
                    if (checkPredicate(transition)) {
                        val nextStateFollowSetsIsExhaustive = collectFollowSets(transition.target)
                        isExhaustive = isExhaustive && nextStateFollowSetsIsExhaustive
                    }
                } else if (transition.isEpsilon) {
                    val nextStateFollowSetsIsExhaustive = collectFollowSets(transition.target)
                    isExhaustive = isExhaustive && nextStateFollowSetsIsExhaustive
                } else if (transition.serializationType == Transition.WILDCARD) {
                    addFollowSet(transition) {
                        FollowSetWithPath(IntervalSet.of(Token.MIN_USER_TOKEN_TYPE, atn.maxTokenType))
                    }
                } else {
                    val label = transition.label()
                    if (label != null && label.size() > 0) {
                        addFollowSet(transition) {
                            val intervals = if (transition.serializationType == Transition.NOT_SET) {
                                label.complement(Token.MIN_USER_TOKEN_TYPE, atn.maxTokenType)
                            } else {
                                label
                            }
                            FollowSetWithPath(intervals).also { it.following = getFollowingTokens(transition) }
                        }
                    }
                }
            }
            stateStack.removeAt(stateStack.size - 1)

            if (memoKey >= 0 && lowestHit >= startPosition && !tainted) {
                memo[memoKey] = FollowSetMemo(isExhaustive, compactLog(logStart))
            }
            lowestHit = minOf(outerLowestHit, lowestHit)
            tainted = outerTainted || tainted

            return isExhaustive
        }

        private fun addFollowSet(transition: Transition, create: () -> FollowSetWithPath) {
            log.add(createdSets.getOrPut(FollowSetKey(context, transition)) {
                create().also { it.path = ruleStack.toMutableList() }
            })
        }

        /**
         * Replaces the log entries from the given position on by the distinct entries in the order of their last
         * occurrence, which does not change the order of last occurrences in the whole log. Returns these entries.
         */
        private fun compactLog(from: Int): List<FollowSetWithPath> {
            val seen = HashSet<FollowSetWithPath>() // Identity based, these sets are unique per key.
            val result = ArrayList<FollowSetWithPath>()
            for (i in log.size - 1 downTo from) {
                if (seen.add(log[i])) {
                    result.add(log[i])
                }
            }
            result.reverse()
            log.subList(from, log.size).clear()
            log.addAll(result)

            return result
        }
    }

    /**
     * Walks the ATN for a single rule only. It returns the token stream position for each path that could be matched
     * in this rule.
     * The result can be empty in case we hit only non-epsilon transitions that didn't match the current input or if we
     * hit the caret position.
     *
     * @param startState The start state.
     * @param tokenListIndex The token index we are currently at.
     * @param callStack The stack that indicates where in the ATN we are currently.
     * @param precedence The current precedence level.
     * @param indentation A value to determine the current indentation when doing debug prints.
     * @return The set of token stream indexes (which depend on the ways that had to be taken).
     */
    private fun processRule(startState: RuleStartState, tokenListIndex: Int,
        callStack: MutableList<RuleWithStartToken>, precedence: Int, indentation: Int): RuleEndStatus {

        // Cancelled by the caller or timed out?
        if (checkCancelled(true)) {
            return HashSet()
        }

        // Start with rule specific handling before going into the ATN walk.

        val tokenStride = tokens.size.toLong()

        // Check first if we've taken this path with the same input before. Left-recursive rules depend on the
        // precedence level they were entered with, so it is part of their cache key.
        val cacheKey = if (startState.isLeftRecursiveRule) {
            tokenListIndex.toLong() + precedence.toLong() * tokenStride
        } else {
            tokenListIndex.toLong()
        }
        var positionMap = shortcutMap[startState.ruleIndex]
        if (positionMap == null) {
            positionMap = HashMap()
            shortcutMap[startState.ruleIndex] = positionMap
        } else {
            if (positionMap.containsKey(cacheKey)) {
                if (showDebugOutput) {
                    println("=====> shortcut")
                }

                return positionMap.getValue(cacheKey)
            }
        }

        val result: RuleEndStatus = HashSet()

        // For rule start states we determine and cache the follow set, which gives us 3 advantages:
        // 1) We can quickly check if a symbol would be matched when we follow that rule. We can so check in advance
        //    and can save us all the intermediate steps if there is no match.
        // 2) We'll have all symbols that are collectable already together when we are at the caret when entering a rule.
        // 3) We get this lookup for free with any 2nd or further visit of the same rule, which often happens
        //    in non trivial grammars, especially with (recursive) expressions and of course when invoking code completion
        //    multiple times.
        val setsPerState = followSetsByATN.computeIfAbsent(parser.javaClass.name) {
            ConcurrentHashMap<Int, FollowSetsHolder>()
        }

        val followSets = setsPerState[startState.stateNumber]
            ?: runFollowSets[startState.stateNumber]
            ?: determineFollowSets(startState, atn.ruleToStopState[startState.ruleIndex]).also {
                if (it.dependsOnPredicates) {
                    runFollowSets[startState.stateNumber] = it
                } else {
                    setsPerState[startState.stateNumber] = it
                }
            }

        // Get the token index where our rule starts from our (possibly filtered) token list.
        val startTokenIndex = tokens[tokenListIndex].tokenIndex
        callStack.add(RuleWithStartToken(startTokenIndex, startState.ruleIndex))

        if (tokenListIndex >= tokens.size - 1) { // At caret?
            if (preferredRules.contains(startState.ruleIndex)) {
                // No need to go deeper when collecting entries and we reach a rule that we want to collect anyway.
                translateStackToRuleIndex(callStack)
            } else {
                // Convert all follow sets to either single symbols or their associated preferred rule and add
                // the result to our candidates list.
                for (set in followSets.sets) {
                    val fullPath = callStack.toMutableList()

                    // Rules derived from our follow set will always start at the same token as our current rule.
                    val followSetPath = set.path.map { RuleWithStartToken(startTokenIndex, it) }
                    fullPath.addAll(followSetPath)

                    if (!translateStackToRuleIndex(fullPath)) {
                        val context = fullPath.map { it.ruleIndex }
                        for (symbol in set.intervals.toList()) {
                            if (!ignoredTokens.contains(symbol)) {
                                if (showDebugOutput) {
                                    println("=====> collected: ${vocabulary.getDisplayName(symbol)}")
                                }
                                val following = candidates.tokens[symbol]
                                if (following == null) {
                                    candidates.tokens[symbol] = set.following
                                } else if (following !== set.following) {
                                    candidates.tokens[symbol] = longestCommonPrefix(following, set.following)
                                }
                                candidates.tokensContext[symbol] = context
                            }
                        }
                    }
                }
            }

            if (!followSets.isExhaustive) {
                // If we're at the caret but the follow sets is non-exhaustive (empty or all tokens are optional),
                // we should continue to collect tokens following this rule.
                result.add(tokenListIndex)
            }

            callStack.removeAt(callStack.size - 1)

            return result
        } else {
            // Process the rule if we either could pass it without consuming anything (epsilon transition)
            // or if the current input symbol will be matched somewhere after this entry point.
            // Otherwise stop here.
            val currentSymbol = tokens[tokenListIndex].type
            if (followSets.isExhaustive && !followSets.combined.contains(currentSymbol)) {
                callStack.removeAt(callStack.size - 1)

                return result
            }
        }

        if (startState.isLeftRecursiveRule) {
            precedenceStack.add(precedence)
        }

        // The current state execution pipeline contains all yet-to-be-processed ATN states in this rule.
        // For each such state we store the token index + a list of rules that lead to it.
        val statePipeline = ArrayDeque<PipelineEntry>()
        val visitedStates = HashSet<Long>()

        // Bootstrap the pipeline.
        statePipeline.addLast(PipelineEntry(startState, tokenListIndex))

        while (statePipeline.isNotEmpty()) {
            // Check the clock in batches of 128 states to keep it out of the per-state path.
            if (checkCancelled(timeout > 0 && (statesProcessed and 0x7f) == 0)) {
                return HashSet()
            }

            val currentEntry = statePipeline.removeLast()

            // Different ATN paths can reach the same state at the same token index (for example in nested loops),
            // and all of them would continue identically. Process each such pair only once to avoid exponential
            // walks on ambiguous loops.
            val stateKey = currentEntry.state.stateNumber.toLong() * tokenStride + currentEntry.tokenListIndex
            if (visitedStates.contains(stateKey)) {
                continue
            }
            visitedStates.add(stateKey)

            ++statesProcessed

            val currentSymbol = tokens[currentEntry.tokenListIndex].type
            val atCaret = currentEntry.tokenListIndex >= tokens.size - 1
            if (showDebugOutput) {
                printDescription(indentation, currentEntry.state, generateBaseDescription(currentEntry.state),
                    currentEntry.tokenListIndex)
                if (showRuleStack) {
                    printRuleState(callStack)
                }
            }

            if (currentEntry.state.stateType == ATNState.RULE_STOP) {
                // Record the token index we are at, to report it to the caller.
                result.add(currentEntry.tokenListIndex)
                continue
            }

            // We simulate here the same precedence handling as the parser does, which uses hard coded values.
            // For rules that are not left recursive this value is ignored (since there is no precedence transition).
            for (transition in currentEntry.state.transitions) {
                if (transition is RuleTransition) {
                    val target = transition.target
                    if (target !is RuleStartState) {
                        throw IllegalStateException("Rule transition target is not a rule start state.")
                    }
                    val endStatus = processRule(target, currentEntry.tokenListIndex, callStack,
                        transition.precedence, indentation + 1)
                    if (cancelled) {
                        return HashSet()
                    }

                    for (position in endStatus) {
                        statePipeline.addLast(PipelineEntry(transition.followState, position))
                    }
                } else if (transition is PredicateTransition) {
                    if (checkPredicate(transition)) {
                        statePipeline.addLast(PipelineEntry(transition.target, currentEntry.tokenListIndex))
                    }
                } else if (transition is PrecedencePredicateTransition) {
                    if (transition.precedence >= precedenceStack[precedenceStack.size - 1]) {
                        statePipeline.addLast(PipelineEntry(transition.target, currentEntry.tokenListIndex))
                    }
                } else if (transition.serializationType == Transition.WILDCARD) {
                    if (atCaret) {
                        if (!translateStackToRuleIndex(callStack)) {
                            val context = callStack.map { it.ruleIndex }
                            for (token in IntervalSet.of(Token.MIN_USER_TOKEN_TYPE, atn.maxTokenType).toList()) {
                                if (!ignoredTokens.contains(token)) {
                                    candidates.tokens[token] = ArrayList()
                                    candidates.tokensContext[token] = context
                                }
                            }
                        }
                    } else {
                        statePipeline.addLast(PipelineEntry(transition.target, currentEntry.tokenListIndex + 1))
                    }
                } else {
                    if (transition.isEpsilon) {
                        // Jump over simple states with a single outgoing epsilon transition.
                        statePipeline.addLast(PipelineEntry(transition.target, currentEntry.tokenListIndex))
                        continue
                    }

                    var set = transition.label()
                    if (set != null && set.size() > 0) {
                        if (transition.serializationType == Transition.NOT_SET) {
                            set = set.complement(Token.MIN_USER_TOKEN_TYPE, atn.maxTokenType)
                        }

                        if (atCaret) {
                            if (!translateStackToRuleIndex(callStack)) {
                                val list = set.toList()
                                val hasTokenSequence = list.size == 1
                                val context = callStack.map { it.ruleIndex }
                                for (symbol in list) {
                                    if (!ignoredTokens.contains(symbol)) {
                                        if (showDebugOutput) {
                                            println("=====> collected: ${vocabulary.getDisplayName(symbol)}")
                                        }

                                        val followingTokens = if (hasTokenSequence) {
                                            getFollowingTokens(transition)
                                        } else {
                                            ArrayList()
                                        }
                                        if (!candidates.tokens.containsKey(symbol)) {
                                            candidates.tokens[symbol] = followingTokens
                                        } else {
                                            candidates.tokens[symbol] = longestCommonPrefix(followingTokens,
                                                candidates.tokens.getValue(symbol))
                                        }
                                        candidates.tokensContext[symbol] = context
                                    }
                                }
                            }
                        } else if (set.contains(currentSymbol)) {
                            if (showDebugOutput) {
                                println("=====> consumed: ${vocabulary.getDisplayName(currentSymbol)}")
                            }

                            statePipeline.addLast(PipelineEntry(transition.target, currentEntry.tokenListIndex + 1))
                        }
                    }
                }
            }
        }

        callStack.removeAt(callStack.size - 1)
        if (startState.isLeftRecursiveRule) {
            precedenceStack.removeAt(precedenceStack.size - 1)
        }

        // Cache the result, for later lookup to avoid duplicate walks.
        positionMap[cacheKey] = result

        return result
    }

    private fun generateBaseDescription(state: ATNState): String {
        val stateValue = if (state.stateNumber == ATNState.INVALID_STATE_NUMBER) {
            "Invalid"
        } else {
            state.stateNumber.toString()
        }
        val typeName = atnStateTypeMap[state.stateType]

        return "[$stateValue $typeName] in ${ruleNames[state.ruleIndex]}"
    }

    private fun printDescription(indentation: Int, state: ATNState, baseDescription: String, tokenIndex: Int) {
        val indent = "  ".repeat(indentation)
        var output = indent

        var transitionDescription = ""
        if (debugOutputWithTransitions) {
            for (transition in state.transitions) {
                var labels = ""
                val symbols: List<Int> = transition.label()?.toList() ?: emptyList()
                if (symbols.size > 2) {
                    // Only print start and end symbols to avoid large lists in debug output.
                    labels = vocabulary.getDisplayName(symbols[0]) + " .. " +
                        vocabulary.getDisplayName(symbols[symbols.size - 1])
                } else {
                    for (symbol in symbols) {
                        if (labels.isNotEmpty()) {
                            labels += ", "
                        }
                        labels += vocabulary.getDisplayName(symbol)
                    }
                }
                if (labels.isEmpty()) {
                    labels = "ε"
                }
                transitionDescription += "\n$indent\t($labels) [${transition.target.stateNumber} " +
                    "${atnStateTypeMap[transition.target.stateType]}] in ${ruleNames[transition.target.ruleIndex]}"
            }
        }

        if (tokenIndex >= tokens.size - 1) {
            output += "<<${tokenStartIndex + tokenIndex}>> "
        } else {
            output += "<${tokenStartIndex + tokenIndex}> "
        }
        println(output + "Current state: " + baseDescription + transitionDescription)
    }

    private fun printRuleState(stack: List<RuleWithStartToken>) {
        if (stack.isEmpty()) {
            println("<empty stack>")

            return
        }

        for (rule in stack) {
            println(ruleNames[rule.ruleIndex])
        }
    }

}

//
// Utils
//

private fun longestCommonPrefix(a: List<Int>, b: List<Int>): TokenList {
    val result: TokenList = ArrayList()
    val minLength = minOf(a.size, b.size)

    for (i in 0 until minLength) {
        if (a[i] != b[i]) {
            break
        }
        result.add(a[i])
    }

    return result
}
