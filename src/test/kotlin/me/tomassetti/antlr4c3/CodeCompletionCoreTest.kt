// This file is released under the MIT license.
// Copyright (c) 2016-2026, Mike Lischke, Federico Tomassetti
//
// See LICENSE file for more info.

package me.tomassetti.antlr4c3

import org.antlr.v4.runtime.BaseErrorListener
import org.antlr.v4.runtime.CharStreams
import org.antlr.v4.runtime.CommonTokenStream
import org.antlr.v4.runtime.ParserRuleContext
import org.antlr.v4.runtime.RecognitionException
import org.antlr.v4.runtime.Recognizer
import org.antlr.v4.runtime.Token
import org.antlr.v4.runtime.UnbufferedTokenStream
import org.junit.jupiter.api.Timeout
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TestErrorListener : BaseErrorListener() {
    var errorCount = 0

    override fun syntaxError(recognizer: Recognizer<*, *>?, offendingSymbol: Any?, line: Int,
        charPositionInLine: Int, msg: String?, e: RecognitionException?) {
        ++errorCount
    }
}

class ExprCoreTest {
    private fun createParser(expression: String): ExprParser {
        val lexer = ExprLexer(CharStreams.fromString(expression))
        val tokens = CommonTokenStream(lexer)

        return ExprParser(tokens)
    }

    @Test
    fun worksWithUnbufferedTokenStream() {
        val lexer = ExprLexer(CharStreams.fromString("var c = a + b"))
        val parser = ExprParser(UnbufferedTokenStream<Token>(lexer))
        parser.removeErrorListeners()

        val candidates = CodeCompletionCore(parser).collectCandidates(3)

        assertFalse(candidates.isCancelled)
        val expected = CodeCompletionCore(createParser("var c = a + b")).collectCandidates(3)
        assertEquals(expected.tokens, candidates.tokens)
        assertEquals(expected.rules.keys, candidates.rules.keys)
    }

    @Test
    fun worksWithColdTokenStream() {
        val parser = createParser("var c = ")
        parser.removeErrorListeners()

        val core = CodeCompletionCore(parser)
        val candidates = core.collectCandidates(4)

        assertEquals(1, candidates.tokens.size)
        assertTrue(candidates.tokens.containsKey(ExprLexer.EQUAL))
    }

    @Test
    fun mostSimpleSetup() {
        val parser = createParser("var c = a + b()")
        parser.removeErrorListeners()
        val errorListener = TestErrorListener()
        parser.addErrorListener(errorListener)
        parser.expression()

        assertEquals(0, errorListener.errorCount)

        val core = CodeCompletionCore(parser)

        // 1) At the input start.
        var candidates = core.collectCandidates(0)
        assertEquals(3, candidates.tokens.size)
        assertTrue(candidates.tokens.containsKey(ExprLexer.VAR))
        assertTrue(candidates.tokens.containsKey(ExprLexer.LET))
        assertTrue(candidates.tokens.containsKey(ExprLexer.ID))

        assertEquals<List<Int>?>(listOf(ExprLexer.ID, ExprLexer.EQUAL), candidates.tokens[ExprLexer.VAR])
        assertEquals<List<Int>?>(listOf(ExprLexer.ID, ExprLexer.EQUAL), candidates.tokens[ExprLexer.LET])
        assertEquals<List<Int>?>(emptyList(), candidates.tokens[ExprLexer.ID])

        // 2) On the first whitespace.
        candidates = core.collectCandidates(1)
        assertEquals(1, candidates.tokens.size)
        assertTrue(candidates.tokens.containsKey(ExprLexer.ID))

        // 3) On the variable name ('c').
        candidates = core.collectCandidates(2)
        assertEquals(1, candidates.tokens.size)
        assertTrue(candidates.tokens.containsKey(ExprLexer.ID))

        // 4) On the equal sign.
        candidates = core.collectCandidates(4)
        assertEquals(1, candidates.tokens.size)
        assertTrue(candidates.tokens.containsKey(ExprLexer.EQUAL))

        // 5) On the variable reference 'a'.
        candidates = core.collectCandidates(6)
        assertEquals(1, candidates.tokens.size)
        assertTrue(candidates.tokens.containsKey(ExprLexer.ID))

        // 6) On the '+' operator.
        candidates = core.collectCandidates(8)
        assertEquals(5, candidates.tokens.size)
        assertTrue(candidates.tokens.containsKey(ExprLexer.PLUS))
        assertTrue(candidates.tokens.containsKey(ExprLexer.MINUS))
        assertTrue(candidates.tokens.containsKey(ExprLexer.MULTIPLY))
        assertTrue(candidates.tokens.containsKey(ExprLexer.DIVIDE))
        assertTrue(candidates.tokens.containsKey(ExprLexer.OPEN_PAR))
    }

    @Test
    fun typicalSetup() {
        val parser = createParser("var c = a + b()")
        parser.removeErrorListeners()
        val errorListener = TestErrorListener()
        parser.addErrorListener(errorListener)
        parser.expression()

        assertEquals(0, errorListener.errorCount)

        val core = CodeCompletionCore(parser)
        core.ignoredTokens = mutableSetOf(ExprLexer.ID, ExprLexer.PLUS, ExprLexer.MINUS, ExprLexer.MULTIPLY,
            ExprLexer.DIVIDE, ExprLexer.EQUAL)
        core.preferredRules = mutableSetOf(ExprParser.RULE_functionRef, ExprParser.RULE_variableRef)

        // 1) At the input start.
        var candidates = core.collectCandidates(0)
        assertEquals(2, candidates.tokens.size)
        assertTrue(candidates.tokens.containsKey(ExprLexer.VAR))
        assertTrue(candidates.tokens.containsKey(ExprLexer.LET))
        assertEquals<List<Int>?>(emptyList(), candidates.tokens[ExprLexer.VAR])
        assertEquals<List<Int>?>(emptyList(), candidates.tokens[ExprLexer.LET])

        // 2) On the variable name ('c').
        candidates = core.collectCandidates(2)
        assertEquals(0, candidates.tokens.size)

        // 4) On the equal sign.
        candidates = core.collectCandidates(4)
        assertEquals(0, candidates.tokens.size)

        // 5) On the variable reference 'a'.
        candidates = core.collectCandidates(6)
        assertEquals(0, candidates.tokens.size)
        assertEquals(2, candidates.rules.size)
        assertEquals(6, candidates.rules[ExprParser.RULE_functionRef]?.startTokenIndex)
        assertEquals(6, candidates.rules[ExprParser.RULE_variableRef]?.startTokenIndex)

        // 6) On the whitespace just after the variable reference 'a' (but it could still be a function reference).
        candidates = core.collectCandidates(7)
        assertEquals(0, candidates.tokens.size)
        assertEquals(1, candidates.rules.size)
        assertEquals(6, candidates.rules[ExprParser.RULE_functionRef]?.startTokenIndex)
    }

    @Test
    fun recursivePreferredRule() {
        val parser = createParser("var c = a + b")
        parser.removeErrorListeners()
        val errorListener = TestErrorListener()
        parser.addErrorListener(errorListener)
        parser.expression()

        assertEquals(0, errorListener.errorCount)

        val core = CodeCompletionCore(parser)
        core.preferredRules = mutableSetOf(ExprParser.RULE_simpleExpression)

        // 1) On the variable reference 'a'.
        var candidates = core.collectCandidates(6)
        assertEquals(1, candidates.rules.size)
        assertEquals(6, candidates.rules[ExprParser.RULE_simpleExpression]?.startTokenIndex)

        // 2) On the variable reference 'b'.
        core.translateRulesTopDown = false
        candidates = core.collectCandidates(10)
        assertEquals(1, candidates.rules.size)
        assertEquals(6, candidates.rules[ExprParser.RULE_simpleExpression]?.startTokenIndex)

        // 3) On the variable reference 'b' with top-down preferred rules.
        core.translateRulesTopDown = true
        candidates = core.collectCandidates(10)
        assertEquals(1, candidates.rules.size)
        assertEquals(10, candidates.rules[ExprParser.RULE_simpleExpression]?.startTokenIndex)
    }

    @Test
    fun candidateRulesWithDifferentStartTokens() {
        val parser = createParser("var c = a + b")
        parser.removeErrorListeners()
        val errorListener = TestErrorListener()
        parser.addErrorListener(errorListener)
        parser.expression()

        assertEquals(0, errorListener.errorCount)

        val core = CodeCompletionCore(parser)
        core.preferredRules = mutableSetOf(ExprParser.RULE_assignment, ExprParser.RULE_variableRef)
        core.translateRulesTopDown = true

        // 1) On the token 'var'.
        var candidates = core.collectCandidates(0)
        assertEquals(2, candidates.rules.size)
        assertEquals(0, candidates.rules[ExprParser.RULE_assignment]?.startTokenIndex)
        assertEquals(0, candidates.rules[ExprParser.RULE_variableRef]?.startTokenIndex)

        // 2) On the variable reference 'a'.
        candidates = core.collectCandidates(6)
        assertEquals(2, candidates.rules.size)
        assertEquals(0, candidates.rules[ExprParser.RULE_assignment]?.startTokenIndex)
        assertEquals(6, candidates.rules[ExprParser.RULE_variableRef]?.startTokenIndex)
    }
}

class WhiteboxCoreTest {
    private fun createParser(input: String): WhiteboxParser {
        val lexer = WhiteboxLexer(CharStreams.fromString(input))
        val tokenStream = CommonTokenStream(lexer)

        return WhiteboxParser(tokenStream)
    }

    @Test
    fun caretAtTransitionToRuleWithNonExhaustiveFollowSet() {
        val parser = createParser("LOREM ")
        val errorListener = TestErrorListener()
        parser.removeErrorListeners()
        parser.addErrorListener(errorListener)
        val ctx = parser.test1()

        assertEquals(1, errorListener.errorCount)

        val core = CodeCompletionCore(parser)
        val candidates = core.collectCandidates(1, ctx)

        assertEquals(5, candidates.tokens.size)
        assertTrue(candidates.tokens.containsKey(WhiteboxLexer.IPSUM))
        assertTrue(candidates.tokens.containsKey(WhiteboxLexer.DOLOR))
        assertTrue(candidates.tokens.containsKey(WhiteboxLexer.SIT))
        assertTrue(candidates.tokens.containsKey(WhiteboxLexer.AMET))
        assertTrue(candidates.tokens.containsKey(WhiteboxLexer.CONSECTETUR))
    }

    @Test
    fun returnsSnapshotThatSurvivesNextCollection() {
        val parser = createParser("LOREM ")
        parser.removeErrorListeners()
        val ctx = parser.test1()

        val core = CodeCompletionCore(parser)
        val first = core.collectCandidates(1, ctx)
        assertEquals(5, first.tokens.size)

        core.ignoredTokens = mutableSetOf(WhiteboxLexer.IPSUM, WhiteboxLexer.DOLOR)
        val second = core.collectCandidates(1, ctx)

        assertEquals(3, second.tokens.size)
        assertEquals(5, first.tokens.size)
        assertTrue(first.tokens.containsKey(WhiteboxLexer.IPSUM))
    }

    @Test
    fun abortsCollectionWhenCancelled() {
        val parser = createParser("LOREM ")
        parser.removeErrorListeners()
        val ctx = parser.test1()

        val core = CodeCompletionCore(parser)
        val cancelled = core.collectCandidates(1, ctx, CollectCandidatesOptions(isCancelled = { true }))
        assertTrue(cancelled.isCancelled)
        assertEquals(0, cancelled.tokens.size)

        val complete = core.collectCandidates(1, ctx)
        assertFalse(complete.isCancelled)
        assertEquals(5, complete.tokens.size)
    }

    @Test
    fun pollsCancellationWhileCollectingTokensBeforeWalk() {
        val lexer = WhiteboxLexer(CharStreams.fromString("LOREM ".repeat(2000)))
        val tokenStream = CommonTokenStream(lexer)
        val parser = WhiteboxParser(tokenStream)
        parser.removeErrorListeners()

        val core = CodeCompletionCore(parser)
        val candidates = core.collectCandidates(
            2000, options = CollectCandidatesOptions(isCancelled = { true }))

        assertTrue(candidates.isCancelled)
        assertTrue(tokenStream.size() < 10)
    }

    @Test
    fun doesNotTokenizeEntireStreamForCaretAtStart() {
        val lexer = WhiteboxLexer(CharStreams.fromString("LOREM ".repeat(2000)))
        val tokenStream = CommonTokenStream(lexer)
        val parser = WhiteboxParser(tokenStream)
        parser.removeErrorListeners()

        val core = CodeCompletionCore(parser)
        core.collectCandidates(0)

        assertTrue(tokenStream.size() < 10)
    }

    @Test
    fun preservesTokenStreamPosition() {
        val lexer = WhiteboxLexer(CharStreams.fromString("LOREM IPSUM "))
        val tokenStream = CommonTokenStream(lexer)
        val parser = WhiteboxParser(tokenStream)
        parser.removeErrorListeners()
        parser.test4()
        val savedIndex = tokenStream.index()

        val core = CodeCompletionCore(parser)
        core.collectCandidates(2)

        assertEquals(savedIndex, tokenStream.index())
    }

    @Test
    fun caretAtTransitionToRuleWithEmptyFollowSet() {
        val parser = createParser("LOREM ")
        val errorListener = TestErrorListener()
        parser.removeErrorListeners()
        parser.addErrorListener(errorListener)
        val ctx = parser.test2()

        assertEquals(1, errorListener.errorCount)

        val core = CodeCompletionCore(parser)
        val candidates = core.collectCandidates(1, ctx)

        assertEquals(5, candidates.tokens.size)
        assertTrue(candidates.tokens.containsKey(WhiteboxLexer.IPSUM))
        assertTrue(candidates.tokens.containsKey(WhiteboxLexer.DOLOR))
        assertTrue(candidates.tokens.containsKey(WhiteboxLexer.SIT))
        assertTrue(candidates.tokens.containsKey(WhiteboxLexer.AMET))
        assertTrue(candidates.tokens.containsKey(WhiteboxLexer.CONSECTETUR))
    }

    @Test
    fun caretAtOptionalToken() {
        val parser = createParser("LOREM ")
        val errorListener = TestErrorListener()
        parser.removeErrorListeners()
        parser.addErrorListener(errorListener)
        val ctx = parser.test3()

        assertEquals(1, errorListener.errorCount)

        val core = CodeCompletionCore(parser)
        val candidates = core.collectCandidates(1, ctx)

        assertEquals(4, candidates.tokens.size)
        assertTrue(candidates.tokens.containsKey(WhiteboxLexer.IPSUM))
        assertTrue(candidates.tokens.containsKey(WhiteboxLexer.DOLOR))
        assertTrue(candidates.tokens.containsKey(WhiteboxLexer.SIT))
        assertTrue(candidates.tokens.containsKey(WhiteboxLexer.AMET))
    }

    @Test
    fun caretAtOneOfMultiplePossibleStates() {
        for (testIndex in 4..7) {
            val parser = createParser("LOREM IPSUM ")
            parser.removeErrorListeners()
            val ctx: ParserRuleContext = when (testIndex) {
                4 -> parser.test4()
                5 -> parser.test5()
                6 -> parser.test6()
                else -> parser.test7()
            }

            val core = CodeCompletionCore(parser)
            val candidates = core.collectCandidates(2, ctx)

            assertEquals(setOf(WhiteboxLexer.DOLOR), candidates.tokens.keys)
            assertTrue(candidates.tokens.getValue(WhiteboxLexer.DOLOR).isEmpty())
        }
    }

    @Test
    fun caretAtOneOfMultiplePossibleStatesWithCommonFollowList() {
        val parser = createParser("LOREM IPSUM ")
        parser.removeErrorListeners()
        val ctx = parser.test8()

        val core = CodeCompletionCore(parser)
        val candidates = core.collectCandidates(2, ctx)

        assertEquals(1, candidates.tokens.size)
        assertTrue(candidates.tokens.containsKey(WhiteboxLexer.DOLOR))
        assertEquals<List<Int>?>(listOf(WhiteboxLexer.SIT), candidates.tokens[WhiteboxLexer.DOLOR])
    }

    @Test
    fun mergesIdenticalFollowSetsFromSeparateRules() {
        val parser = createParser("")
        parser.removeErrorListeners()
        val ctx = parser.test12()

        val core = CodeCompletionCore(parser)
        val candidates = core.collectCandidates(0, ctx)

        assertEquals(setOf(WhiteboxLexer.LOREM), candidates.tokens.keys)
        assertEquals<List<Int>?>(listOf(WhiteboxLexer.IPSUM), candidates.tokens[WhiteboxLexer.LOREM])
    }

    @Test
    fun filtersIgnoredTokensFromCachedFollowListsPerInstance() {
        val parser = createParser("LOREM IPSUM ")
        parser.removeErrorListeners()
        val ctx = parser.test8()

        val ignoringCore = CodeCompletionCore(parser)
        ignoringCore.ignoredTokens = mutableSetOf(WhiteboxLexer.SIT)
        var candidates = ignoringCore.collectCandidates(2, ctx)

        assertTrue(candidates.tokens.containsKey(WhiteboxLexer.DOLOR))
        assertEquals<List<Int>?>(emptyList(), candidates.tokens[WhiteboxLexer.DOLOR])

        // The cached follow set must keep the ignored token for instances that do not ignore it.
        val core = CodeCompletionCore(parser)
        candidates = core.collectCandidates(2, ctx)

        assertTrue(candidates.tokens.containsKey(WhiteboxLexer.DOLOR))
        assertEquals<List<Int>?>(listOf(WhiteboxLexer.SIT), candidates.tokens[WhiteboxLexer.DOLOR])
    }

    @Test
    fun caretAfterTokenFollowedByChainOfNullableRules() {
        val parser = createParser("LOREM ")
        parser.removeErrorListeners()
        val ctx = parser.test9()

        val core = CodeCompletionCore(parser)
        val candidates = core.collectCandidates(1, ctx)

        assertEquals(5, candidates.tokens.size)
        assertTrue(candidates.tokens.containsKey(WhiteboxLexer.DOLOR))
        assertTrue(candidates.tokens.containsKey(WhiteboxLexer.SIT))
        assertTrue(candidates.tokens.containsKey(WhiteboxLexer.AMET))
        assertTrue(candidates.tokens.containsKey(WhiteboxLexer.CONSECTETUR))
        assertTrue(candidates.tokens.containsKey(WhiteboxLexer.ADIPISCING))
    }

    @Test
    fun caretAfterOptionalTokenInNullableRules() {
        val parser = createParser("LOREM DOLOR IPSUM ")
        parser.removeErrorListeners()
        val ctx = parser.test9()

        val core = CodeCompletionCore(parser)
        val candidates = core.collectCandidates(2, ctx)

        assertEquals(4, candidates.tokens.size)
        assertTrue(candidates.tokens.containsKey(WhiteboxLexer.SIT))
        assertTrue(candidates.tokens.containsKey(WhiteboxLexer.AMET))
        assertTrue(candidates.tokens.containsKey(WhiteboxLexer.CONSECTETUR))
        assertTrue(candidates.tokens.containsKey(WhiteboxLexer.ADIPISCING))
    }

    @Test
    fun caretInsideRepeatedRuleWithOptionalTail() {
        val parser = createParser("LOREM ")
        parser.removeErrorListeners()
        val ctx = parser.test10()

        val core = CodeCompletionCore(parser)
        val candidates = core.collectCandidates(1, ctx)

        assertEquals(3, candidates.tokens.size)
        assertTrue(candidates.tokens.containsKey(WhiteboxLexer.DOLOR))
        assertTrue(candidates.tokens.containsKey(WhiteboxLexer.LOREM))
        assertTrue(candidates.tokens.containsKey(WhiteboxLexer.AMET))
    }

    @Test
    fun caretAtRuleEndReturnsTokensOfEnclosingRules() {
        val parser = createParser("LOREM SIT ")
        parser.removeErrorListeners()
        val ctx = parser.test11()

        val core = CodeCompletionCore(parser)
        val candidates = core.collectCandidates(2, ctx)

        assertEquals(5, candidates.tokens.size)
        assertTrue(candidates.tokens.containsKey(WhiteboxLexer.DOLOR))
        assertTrue(candidates.tokens.containsKey(WhiteboxLexer.CONSECTETUR))
        assertTrue(candidates.tokens.containsKey(WhiteboxLexer.SIT))
        assertTrue(candidates.tokens.containsKey(WhiteboxLexer.IPSUM))
        assertTrue(candidates.tokens.containsKey(WhiteboxLexer.AMET))
    }
}

class PredicateCoreTest {
    @Test
    fun recomputesFollowSetsThatDependOnSemanticPredicates() {
        val lexer = PredicateLexer(CharStreams.fromString(""))
        val tokenStream = CommonTokenStream(lexer)
        val parser = PredicateParser(tokenStream)
        parser.removeErrorListeners()
        parser.allowLorem = true
        val ctx = parser.rule36()

        val core = CodeCompletionCore(parser)
        var candidates = core.collectCandidates(0, ctx)
        assertEquals(2, candidates.tokens.size)
        assertTrue(candidates.tokens.containsKey(PredicateLexer.LOREM))
        assertTrue(candidates.tokens.containsKey(PredicateLexer.IPSUM))

        // The follow set of the rule must not be reused from the previous run, since the predicate changed.
        parser.allowLorem = false
        candidates = core.collectCandidates(0, ctx)
        assertEquals(1, candidates.tokens.size)
        assertFalse(candidates.tokens.containsKey(PredicateLexer.LOREM))
        assertTrue(candidates.tokens.containsKey(PredicateLexer.IPSUM))
    }

    @Test
    fun checksTimeoutWhileWalkingRuleWithoutNestedRules() {
        val lexer = PredicateLexer(CharStreams.fromString("LOREM "))
        val tokenStream = CommonTokenStream(lexer)
        val parser = PredicateParser(tokenStream)
        parser.removeErrorListeners()
        val ctx = parser.timeoutRule()
        parser.walkDelay = true

        val core = CodeCompletionCore(parser)
        val candidates = core.collectCandidates(1, ctx, CollectCandidatesOptions(timeout = 100))

        assertTrue(candidates.isCancelled)
    }

    @Test
    fun reportsTimeoutSpentComputingFollowSets() {
        val parser = PredicateParser(CommonTokenStream(PredicateLexer(CharStreams.fromString("LOREM "))))
        parser.removeErrorListeners()
        val ctx = parser.timeoutRule()
        parser.walkDelay = true

        val candidates = CodeCompletionCore(parser).collectCandidates(0, ctx, CollectCandidatesOptions(timeout = 100))

        assertTrue(candidates.isCancelled)
    }

    @Test
    fun reportsCancellationCallbackThatFlipsDuringTraversal() {
        val parser = PredicateParser(CommonTokenStream(PredicateLexer(CharStreams.fromString("LOREM "))))
        parser.removeErrorListeners()
        val ctx = parser.timeoutRule()
        parser.walkDelay = true

        val start = System.nanoTime()
        val candidates = CodeCompletionCore(parser).collectCandidates(0, ctx,
            CollectCandidatesOptions(isCancelled = { System.nanoTime() - start > 50_000_000L }))

        assertTrue(candidates.isCancelled)
    }
}

class RecursionCoreTest {
    @Test
    fun avoidsExponentialWalksInRecursiveLoops() {
        val input = "cpptext { " + List(20) { "foo" }.joinToString(" ") + " }"
        val lexer = RecursionLexer(CharStreams.fromString(input))
        val tokenStream = CommonTokenStream(lexer)
        val parser = RecursionParser(tokenStream)
        parser.removeErrorListeners()
        val ctx = parser.cppText()

        val core = CodeCompletionCore(parser)
        val candidates = core.collectCandidates(21, ctx, CollectCandidatesOptions(timeout = 100))

        assertFalse(candidates.isCancelled)
        assertEquals(5, candidates.tokens.size)
        assertTrue(candidates.tokens.containsKey(RecursionLexer.ID))
        assertTrue(candidates.tokens.containsKey(RecursionLexer.OPEN_BRACE))
        assertTrue(candidates.tokens.containsKey(RecursionLexer.CLOSE_BRACE))
    }
}

class PrecedenceCoreTest {
    @Test
    fun keepsShortcutResultsForDifferentPrecedenceLevelsApart() {
        val lexer = PrecedenceLexer(CharStreams.fromString("a+a+a"))
        val tokenStream = CommonTokenStream(lexer)
        val parser = PrecedenceParser(tokenStream)
        parser.removeErrorListeners()
        val ctx = parser.start()

        val core = CodeCompletionCore(parser)
        val candidates = core.collectCandidates(5, ctx)

        assertEquals(setOf(PrecedenceLexer.PLUS, PrecedenceLexer.B, PrecedenceLexer.C),
            candidates.tokens.keys)
    }
}

class ChannelCoreTest {
    @Test
    fun usesChannelConfiguredOnTokenStream() {
        val lexer = ChannelLexer(CharStreams.fromString("LOREM "))
        val tokenStream = CommonTokenStream(lexer, Token.HIDDEN_CHANNEL)
        val parser = ChannelParser(tokenStream)
        parser.removeErrorListeners()

        val core = CodeCompletionCore(parser)
        val candidates = core.collectCandidates(1)

        assertEquals(setOf(ChannelLexer.IPSUM), candidates.tokens.keys)
    }
}

class NullableCoreTest {
    // Without the fix each of these collections walks the nullable rules exponentially often. The rules are not
    // parsed: ANTLR's own adaptive prediction would walk the same chains. Instead a context is created by hand.
    private fun collect(ruleIndex: Int, preferredRules: Set<Int> = emptySet()): CandidatesCollection {
        val tokenStream = CommonTokenStream(NullableLexer(CharStreams.fromString("")))
        tokenStream.fill()
        val parser = NullableParser(tokenStream)
        parser.removeErrorListeners()
        val ctx = object : ParserRuleContext(null, -1) {
            override fun getRuleIndex() = ruleIndex
        }
        ctx.start = tokenStream.get(0)

        val core = CodeCompletionCore(parser)
        core.preferredRules = preferredRules.toMutableSet()
        val candidates = core.collectCandidates(0, ctx)
        assertFalse(candidates.isCancelled)

        return candidates
    }

    private fun rule(name: String) = NullableParser.ruleNames.indexOf(name)

    @Test
    @Timeout(value = 2, unit = TimeUnit.SECONDS)
    fun walksNullableDoublingChainOnlyOnce() {
        val candidates = collect(NullableParser.RULE_chain)

        assertEquals(setOf(NullableLexer.B), candidates.tokens.keys)
        assertEquals(listOf(NullableParser.RULE_chain), candidates.tokensContext[NullableLexer.B])
    }

    @Test
    @Timeout(value = 2, unit = TimeUnit.SECONDS)
    fun keepsTokenPathsThroughNullableDoublingChain() {
        val chainPath = listOf(NullableParser.RULE_predicatedChain) + (0 until 24).map { rule("predicatedChain$it") }

        var candidates = collect(NullableParser.RULE_predicatedChain)
        assertEquals(setOf(NullableLexer.A, NullableLexer.B), candidates.tokens.keys)
        assertEquals(chainPath + rule("predicatedChain24"), candidates.tokensContext[NullableLexer.A])
        assertEquals(listOf(NullableParser.RULE_predicatedChain), candidates.tokensContext[NullableLexer.B])
        assertTrue(candidates.rules.isEmpty())

        candidates = collect(NullableParser.RULE_predicatedChain, setOf(rule("predicatedChain24")))
        assertEquals(setOf(NullableLexer.B), candidates.tokens.keys)
        assertEquals(setOf(rule("predicatedChain24")), candidates.rules.keys)
        assertEquals(chainPath, candidates.rules[rule("predicatedChain24")]!!.ruleList)
    }

    @Test
    @Timeout(value = 2, unit = TimeUnit.SECONDS)
    fun walksRestOfRuleOnlyOnceAfterNullableAlternatives() {
        var candidates = collect(NullableParser.RULE_alternatives)
        assertEquals(setOf(NullableLexer.A, NullableLexer.C, NullableLexer.D), candidates.tokens.keys)
        assertEquals(listOf(NullableParser.RULE_alternatives, NullableParser.RULE_nullableA),
            candidates.tokensContext[NullableLexer.A])
        assertEquals(listOf(NullableParser.RULE_alternatives), candidates.tokensContext[NullableLexer.C])

        candidates = collect(NullableParser.RULE_alternatives, setOf(NullableParser.RULE_nullableA))
        assertEquals(setOf(NullableLexer.C, NullableLexer.D), candidates.tokens.keys)
        assertEquals(setOf(NullableParser.RULE_nullableA), candidates.rules.keys)
        assertEquals(listOf(NullableParser.RULE_alternatives), candidates.rules[NullableParser.RULE_nullableA]!!.ruleList)
    }
}
