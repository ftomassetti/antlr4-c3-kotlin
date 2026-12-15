# ANTLR4-C3-Kotlin

[![Check](https://github.com/ftomassetti/antlr4-c3-kotlin/actions/workflows/check.yml/badge.svg?branch=master)](https://github.com/ftomassetti/antlr4-c3-kotlin/actions/workflows/check.yml) [![Maven Central](https://img.shields.io/maven-central/v/me.tomassetti.antlr4c3/antlr4-c3-kotlin.svg)](http://search.maven.org/#search%7Cgav%7C1%7Cg%3A%22me.tomassetti.antlr4c3%22%20AND%20a%3A%22antlr4-c3-kotlin%22)

_The original version of this project has been created by translating to Kotlin [antlr4-c3](https://github.com/mike-lischke/antlr4-c3), a project by Mike Lischke._

This library provides a grammar agnostic code completion engine for ANTLR4 based parsers, written in Kotlin. The c3 engine is able to provide code completion candidates useful for editors with ANTLR generated parsers, independent of the actual language/grammar used for the generation.

The engine tracks the current [antlr4-c3](https://github.com/mike-lischke/antlr4-c3) implementation and works with the Java ANTLR4 runtime.

## API

The high level API can be used very simply by specifying the lexer class, the parser class and the code to be completed. It will return the set of token types that are expected:

```kotlin
val expectedTokenTypes = completions("var a = 1 +", SandyLexer::class.java, SandyParser::class.java)
```

In this case the result will be a set of token types representing:

* a left parenthesis
* the minus sign
* an ID
* an integer literal
* a decimal literal

For full control over the result use `CodeCompletionCore` directly with a parser instance:

```kotlin
val core = CodeCompletionCore(parser)
core.ignoredTokens = mutableSetOf(/* token types */)
core.preferredRules = mutableSetOf(/* rule indices */)
val candidates = core.collectCandidates(caretTokenIndex, context)
```

`CandidatesCollection` contains the candidate `tokens` (together with the tokens directly following each candidate) and the candidate `rules` (with their start token index and call stack).

## Building

Run `./gradlew check` to generate the test parsers and run the test suite. The library targets Java 11 and uses Kotlin 2.5, Gradle 9.9 and ANTLR 4.13.2. Plugin and dependency versions, and the JVM target, are defined in `gradle/libs.versions.toml`.

## License

This code is released under the MIT License
