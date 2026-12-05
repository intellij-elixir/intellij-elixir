package org.elixir_lang.language_level

/** The language level of an Elixir release running on [otp], for tests that pin one. */
fun elixir(version: String, otp: String? = null): ElixirLanguageLevel = ElixirLanguageLevel.of(version, otp)

fun isElixirFrom(level: ElixirLanguageLevel, from: ElixirLanguageLevel): Boolean = level.elixir >= from.elixir

/** Every leg of the CI matrix before 1.14, and from it. */
val LEGS_BEFORE_1_14: List<String> = listOf("1.11.4", "1.12.3", "1.13.4")
val LEGS_FROM_1_14: List<String> = listOf("1.14.5", "1.15.8", "1.16.3", "1.17.3", "1.18.4", "1.19.5", "1.20.4")

/** The releases Elixir's identifier rows were run on. */
val IDENTIFIER_LEGS: List<ElixirLanguageLevel> =
    (LEGS_BEFORE_1_14 + listOf("1.14.5", "1.15.8", "1.18.4", "1.20.4")).map { elixir(it) }
