// This file is released under the MIT license.
// Copyright (c) 2016-2026, Mike Lischke, Federico Tomassetti
//
// See LICENSE file for more info.

package me.tomassetti.antlr4c3.api

import me.tomassetti.antlr4c3.CandidatesCollection
import me.tomassetti.antlr4c3.CodeCompletionCore
import me.tomassetti.antlr4c3.TokenKind
import org.antlr.v4.runtime.*

private fun <T> instantiate(clazz: Class<T>, argumentType: Class<*>, argument: Any): T {
    val constructor = clazz.constructors.firstOrNull {
        it.parameterCount == 1 && it.parameterTypes[0] == argumentType
    } ?: throw IllegalArgumentException(
        "Cannot find a constructor taking a single ${argumentType.name} parameter in ${clazz.name}")

    return clazz.cast(constructor.newInstance(argument))
}

private fun <L : Lexer, P : Parser> createParser(code: String, lexerClass: Class<L>, parserClass: Class<P>): Parser {
    val lexer = instantiate(lexerClass, CharStream::class.java, CharStreams.fromString(code))
    val tokenStream = CommonTokenStream(lexer)

    return instantiate(parserClass, TokenStream::class.java, tokenStream)
}

private fun <L : Lexer, P : Parser> collectAtEndOfInput(code: String, lexerClass: Class<L>,
    parserClass: Class<P>): CandidatesCollection {
    val parser = createParser(code, lexerClass, parserClass)
    val tokenStream = parser.tokenStream as CommonTokenStream
    tokenStream.fill()

    val core = CodeCompletionCore(parser)

    // The caret is at the end of the input, which is the last token in the stream (the EOF token).
    return core.collectCandidates(tokenStream.size() - 1)
}

fun <L : Lexer, P : Parser> completionsWithContext(code: String, lexerClass: Class<L>,
    parserClass: Class<P>): CandidatesCollection {
    return collectAtEndOfInput(code, lexerClass, parserClass)
}

fun <L : Lexer, P : Parser> completions(code: String, lexerClass: Class<L>,
    parserClass: Class<P>): Set<TokenKind> {
    return completionsWithContext(code, lexerClass, parserClass).tokens.keys.toSet()
}
