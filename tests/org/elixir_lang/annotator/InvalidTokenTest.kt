package org.elixir_lang.annotator

import com.intellij.lang.injection.InjectedLanguageManager
import com.intellij.psi.PsiErrorElement
import com.intellij.psi.util.PsiTreeUtil
import org.elixir_lang.ElixirLanguage
import org.elixir_lang.junit.LightTestCase
import org.elixir_lang.language_level.ElixirLanguageLevel
import org.elixir_lang.language_level.ElixirLanguageLevelResolver
import org.elixir_lang.language_level.IDENTIFIER_LEGS
import org.elixir_lang.language_level.LEGS_BEFORE_1_14
import org.elixir_lang.language_level.LEGS_FROM_1_14
import org.elixir_lang.language_level.elixir
import org.elixir_lang.model.psi.config.withSigilInjection

/**
 * Expected messages were taken from `Code.string_to_quoted/1` on 1.11.4, 1.12.3, 1.13.4, 1.14.5 and 1.20.4. An error's
 * range is the word, or the number and what follows it, that Elixir rejects.
 */
class InvalidTokenTest : LightTestCase() {
    override fun tearDown() {
        try {
            ElixirLanguageLevelResolver.overrideLanguageLevel(project, null)
        } catch (e: Throwable) {
            addSuppressedException(e)
        } finally {
            super.tearDown()
        }
    }

    /** A word may start with a non-ASCII uppercase letter only as an atom or a keyword key; Elixir names its column. */
    fun testNonAsciiUppercaseLetterStartsOnlyAnAtomOrKeywordKey() {
        for (languageLevel in listOf(elixir("1.11.0"), elixir("1.13.0"), elixir("1.14.0"), elixir("1.20.0"))) {
            assertErrors(languageLevel, "\u00C9x = 1", "\u00C9" to unexpectedToken("\u00C9", 1, "00C9"))
            assertErrors(languageLevel, "\u00C9 = 1", "\u00C9" to unexpectedToken("\u00C9", 1, "00C9"))
            assertErrors(languageLevel, "a.\u00C9x", "\u00C9" to unexpectedToken("\u00C9", 3, "00C9"))
            assertErrors(languageLevel, "&\u00C9x/1", "\u00C9" to unexpectedToken("\u00C9", 2, "00C9"))
            assertErrors(languageLevel, "\t\u00C9x = 1", "\u00C9" to unexpectedToken("\u00C9", 2, "00C9"))
            assertErrors(languageLevel, "\u0394 = 1", "\u0394" to unexpectedToken("\u0394", 1, "0394"))
            assertErrors(languageLevel, "\u01C5x = 1", "\u01C5" to unexpectedToken("\u01C5", 1, "01C5"))
            assertNoErrors(languageLevel, ":\u00C9x")
            assertNoErrors(languageLevel, "[\u00C9x: 1]")
            assertNoErrors(languageLevel, "x\u00C9 = 1")
        }
    }

    /** Before 1.14 a restricted uppercase letter still starts an atom or keyword key; from 1.14 it starts nothing. */
    fun testRestrictedUppercaseLetterStartsNoWord() {
        for (languageLevel in listOf(elixir("1.11.0"), elixir("1.13.0"))) {
            assertErrors(
                languageLevel,
                "\uD835\uDCB3 = 1",
                "\uD835\uDCB3" to unexpectedToken("\uD835\uDCB3", 1, "****")
            )
            assertNoErrors(languageLevel, ":\uD835\uDCB3")
            assertNoErrors(languageLevel, "[\uD835\uDCB3: 1]")
        }

        for (languageLevel in listOf(elixir("1.14.0"), elixir("1.20.0"))) {
            assertErrors(
                languageLevel,
                "\uD835\uDCB3 = 1",
                "\uD835\uDCB3" to unexpectedToken("\uD835\uDCB3", 1, "****")
            )
        }
    }

    /** Elixir reads a word through `@` before it checks the first letter, unless the letter is restricted from 1.14. */
    fun testAtInAWordStartingWithALetterThatStartsOnlyAnAtom() {
        for (languageLevel in listOf(elixir("1.11.0"), elixir("1.13.0"), elixir("1.14.0"), elixir("1.20.0"))) {
            assertErrors(languageLevel, "\u00C9x@y = 1", "\u00C9" to invalidCharacter("@", "0040", "atom", "\u00C9x@y"))
            assertErrors(languageLevel, "x = \u00C9x", "\u00C9" to unexpectedToken("\u00C9", 5, "00C9"))
            assertErrors(languageLevel, "x = \u00C9x@y", "\u00C9" to invalidCharacter("@", "0040", "atom", "\u00C9x@y"))
        }

        for (languageLevel in listOf(elixir("1.11.0"), elixir("1.13.0"))) {
            assertErrors(languageLevel, "\u01C5x@y = 1", "\u01C5" to invalidCharacter("@", "0040", "atom", "\u01C5x@y"))
        }

        for (languageLevel in listOf(elixir("1.14.0"), elixir("1.20.0"))) {
            assertErrors(languageLevel, "\u01C5x@y = 1", "\u01C5" to unexpectedToken("\u01C5", 1, "01C5"))
        }
    }

    fun testNonAsciiCharacterInAnAlias() {
        val alias = "Fo\u00F3"

        assertErrors(elixir("1.13.0"), alias, alias to invalidCharacter("\u00F3", "00F3", "alias$ASCII_ONLY", alias))
        assertErrors(
            elixir("1.14.0"),
            alias,
            alias to invalidCharacter("\u00F3", "00F3", "alias$WITHOUT_PUNCTUATION", alias)
        )
    }

    /** From 1.14 Elixir puts an alias in NFC before checking it, so it names the composed character. */
    fun testAliasNamesItsCharacterInNfcFrom1_14() {
        for ((alias, composed, codePoint) in listOf(
            Triple("C\u0327", "\u00C7", "00C7"),
            Triple("E\u0301x", "\u00C9x", "00C9"),
        )) {
            assertErrors(
                elixir("1.14.0"),
                alias,
                alias to invalidCharacter(composed.substring(0, 1), codePoint, "alias$WITHOUT_PUNCTUATION", composed),
            )
        }

        // Without a composed form an alias is already in NFC, and its combining mark is the character named.
        val alias = "Fo\u0327o"
        assertErrors(elixir("1.13.0"), alias, alias to invalidCharacter("\u0327", "0327", "alias$ASCII_ONLY", alias))
        assertErrors(
            elixir("1.14.0"),
            alias,
            alias to invalidCharacter("\u0327", "0327", "alias$WITHOUT_PUNCTUATION", alias)
        )
    }

    fun testAliasEndingInPunctuation() {
        for ((alias, character, codePoint) in listOf(Triple("Ola?", "?", "003F"), Triple("Foo!", "!", "0021"))) {
            assertErrors(elixir("1.13.0"), alias, alias to invalidCharacter(character, codePoint, "alias", alias))
            assertErrors(
                elixir("1.14.0"),
                alias,
                alias to invalidCharacter(character, codePoint, "alias$WITHOUT_PUNCTUATION", alias)
            )
        }
    }

    fun testAliasNamesTheFirstCharacterBelowAFrom1_14() {
        assertErrors(elixir("1.13.0"), "Foo1?", "Foo1?" to invalidCharacter("?", "003F", "alias", "Foo1?"))
        assertErrors(
            elixir("1.14.0"),
            "Foo1?",
            "Foo1?" to invalidCharacter("1", "0031", "alias$WITHOUT_PUNCTUATION", "Foo1?")
        )

        val alias = "Fo1\u00F3"

        assertErrors(elixir("1.13.0"), alias, alias to invalidCharacter("\u00F3", "00F3", "alias$ASCII_ONLY", alias))
        assertErrors(
            elixir("1.14.0"),
            alias,
            alias to invalidCharacter("1", "0031", "alias$WITHOUT_PUNCTUATION", alias)
        )
    }

    /** Erlang's `~4.16.0B` fills a code point that needs more than four digits with stars. */
    fun testCodePointAboveFFFFInAnAlias() {
        val character = "\uD840\uDC00"
        val alias = "Foo$character"

        assertHasError(elixir("1.13.0"), alias, alias to invalidCharacter(character, "****", "alias$ASCII_ONLY", alias))
        assertHasError(
            elixir("1.17.0"),
            alias,
            alias to invalidCharacter(character, "****", "alias$WITHOUT_PUNCTUATION", alias)
        )
    }

    fun testInvalidAliasAfterADotOrInAStruct() {
        assertErrors(
            elixir("1.20.0"),
            "Foo.B\u00E1r",
            "B\u00E1r" to invalidCharacter("\u00E1", "00E1", "alias$WITHOUT_PUNCTUATION", "B\u00E1r")
        )
        assertErrors(
            elixir("1.20.0"),
            "foo.Bar?",
            "Bar?" to invalidCharacter("?", "003F", "alias$WITHOUT_PUNCTUATION", "Bar?")
        )
        assertErrors(
            elixir("1.20.0"),
            "%Foo?{}",
            "Foo?" to invalidCharacter("?", "003F", "alias$WITHOUT_PUNCTUATION", "Foo?")
        )
        assertErrors(
            elixir("1.20.0"),
            "alias Foo?, as: Bar",
            "Foo?" to invalidCharacter("?", "003F", "alias$WITHOUT_PUNCTUATION", "Foo?")
        )
    }

    fun testValidAliasesAndTheirKeywordAndAtomForms() {
        for (source in listOf("Foo_bar1", "Foo.bar?", ":Foo?", "[Foo?: 1]", "[Fo\u00F3: 1]", ":Fo\u00F3")) {
            assertNoErrors(elixir("1.20.0"), source)
        }
    }

    fun testAtInAnIdentifierStartingWithALetterAboveFFFF() {
        for (languageLevel in listOf(elixir("1.11.0"), elixir("1.17.0"))) {
            for (word in listOf("\uD840\uDC00@y", "x\uD840\uDC00@y")) {
                assertHasError(languageLevel, word, word to invalidCharacter("@", "0040", "identifier", word))
            }
        }
    }

    fun testAtInAnIdentifier() {
        for (languageLevel in listOf(elixir("1.11.0"), elixir("1.20.0"))) {
            for ((source, word) in listOf(
                "foo@bar" to "foo@bar",
                "x.foo@bar" to "foo@bar",
                "@foo@bar" to "foo@bar",
                "foo@bar?" to "foo@bar?",
                "\"#{foo@bar}\"" to "foo@bar",
                "foo@@bar" to "foo@@bar",
                "foo@1" to "foo@1",
                "def foo@bar, do: 1" to "foo@bar",
            )) {
                assertErrors(languageLevel, source, word to invalidCharacter("@", "0040", "identifier", word))
            }
        }
    }

    fun testAtInAnAliasIsNamedAsSuch() {
        for (alias in listOf("Foo@bar", "Foo@bar?")) {
            assertHasError(elixir("1.20.0"), alias, alias to invalidCharacter("@", "0040", "alias", alias))
        }
    }

    fun testAtEndingAnIdentifier() {
        assertHasError(elixir("1.20.0"), "foo@ bar", "foo@" to invalidCharacter("@", "0040", "identifier", "foo@"))
    }

    fun testAtOutsideAWord() {
        for (source in listOf(
            ":foo@bar",
            "[foo@bar: 1]",
            "foo?@bar",
            "foo @bar",
            "foo @ bar",
            "...@foo",
            "@foo",
        )) {
            assertNoErrors(elixir("1.20.0"), source)
        }
    }

    fun testLetterAfterANumber() {
        for ((source, character, number, elixir11Token) in listOf(
            listOf("1var", "v", "1", "var"),
            listOf("123_456_foo", "_", "123_456", "'_foo'"),
            listOf("1e10", "e", "1", "e10"),
            listOf("1.5foo", "f", "1.5", "foo"),
            listOf("123Foo", "F", "123", "'Foo'"),
            listOf("1.0e10foo", "f", "1.0e10", "foo"),
            listOf("1_000a", "a", "1_000", "a"),
            listOf("1.0ex", "e", "1.0", "ex"),
            listOf("0o9", "o", "0", "o9"),
            listOf("0b2", "b", "0", "b2"),
        )) {
            assertErrors(elixir("1.11.0"), source, source to "syntax error before: $elixir11Token")
            assertErrors(elixir("1.12.0"), source, source to afterNumber1_12(character, number))
            assertErrors(elixir("1.13.0"), source, source to afterNumber1_12(character, number))
            assertErrors(elixir("1.14.0"), source, source to afterNumber(character, number))
            assertErrors(elixir("1.20.0"), source, source to afterNumber(character, number))
        }
    }

    /** Elixir casts a decimal float with `list_to_float`, which refuses one past a double's range, on every version. */
    fun testAFloatPastADoublesRange() {
        for (languageLevel in listOf(elixir("1.11.0"), elixir("1.20.0"))) {
            for (source in listOf("1.0e400", "1.0e+400", "2.0e308", "1_0.0e400")) {
                assertErrors(languageLevel, source, source to "invalid float number $source")
            }

            assertErrors(languageLevel, "x = 2.0e308 + 1", "2.0e308" to "invalid float number 2.0e308")
        }
    }

    fun testAFloatWithinADoublesRange() {
        for (source in listOf("1.0e-400", "1.7976931348623157e308", "1.0e300", "1.0")) {
            assertNoErrors(elixir("1.20.0"), source)
        }
    }

    fun testLetterAfterANumberInAWordEndingInPunctuation() {
        assertHasError(elixir("1.11.0"), "1var?", "1var?" to "syntax error before: 'var?'")
        assertHasError(elixir("1.20.0"), "1var?", "1var?" to afterNumber("v", "1"))
    }

    fun testWhatFollowsANumberInAnotherBase() {
        for (languageLevel in listOf(elixir("1.11.0"), elixir("1.20.0"))) {
            assertErrors(languageLevel, "0x1Fg", "0x1Fg" to "syntax error before: g")
            assertErrors(languageLevel, "0x1F_g", "0x1F_g" to "syntax error before: '_g'")
            assertErrors(languageLevel, "0b12", "0b12" to "syntax error before: \"2\"")
        }

        assertErrors(elixir("1.11.0"), "0b12a", "0b12a" to "syntax error before: \"2\"")
        assertErrors(elixir("1.20.0"), "0b12a", "0b12a" to afterNumber("a", "2"))
    }

    fun testRejectedWordAfterANumberReportsTheWordsOwnError() {
        assertHasError(
            elixir("1.11.0"),
            "1foo@bar",
            "1foo@bar" to invalidCharacter("@", "0040", "identifier", "foo@bar")
        )
        assertHasError(
            elixir("1.11.0"),
            "1foo:bar",
            "1foo:" to "keyword argument must be followed by space after: foo:"
        )
        assertHasError(elixir("1.11.0"), "1__block__", "1__block__" to "reserved token: __block__")
        assertHasError(elixir("1.11.0"), "1Foo?", "1Foo?" to invalidCharacter("?", "003F", "alias", "Foo?"))
        assertHasError(elixir("1.11.0"), "0b1Foo?", "0b1Foo?" to invalidCharacter("?", "003F", "alias", "Foo?"))
        assertHasError(
            elixir("1.20.0"),
            "0b1Foo?",
            "0b1Foo?" to invalidCharacter("?", "003F", "alias$WITHOUT_PUNCTUATION", "Foo?")
        )

        for (languageLevel in listOf(elixir("1.11.0"), elixir("1.20.0"))) {
            assertHasError(
                languageLevel,
                "0b1foo:bar",
                "0b1foo:" to "keyword argument must be followed by space after: foo:"
            )
            assertHasError(languageLevel, "0b1__block__", "0b1__block__" to "reserved token: __block__")
            assertHasError(
                languageLevel,
                "0x1Ffoo@bar",
                "0x1Ffoo@bar" to invalidCharacter("@", "0040", "identifier", "oo@bar")
            )
        }
    }

    fun testRejectedWordAfterDigitsFollowingABaseNumberBefore1_12() {
        assertHasError(
            elixir("1.11.0"),
            "0b12foo@bar",
            "0b12foo@bar" to invalidCharacter("@", "0040", "identifier", "foo@bar")
        )
        assertHasError(
            elixir("1.11.0"),
            "0b12foo:bar",
            "0b12foo:" to "keyword argument must be followed by space after: foo:"
        )
        assertHasError(elixir("1.11.0"), "0b12Foo?", "0b12Foo?" to invalidCharacter("?", "003F", "alias", "Foo?"))
        assertHasError(elixir("1.11.0"), "0b12__block__", "0b12__block__" to "reserved token: __block__")
        assertHasError(elixir("1.11.0"), "0b12if", "0b12if" to "syntax error before: \"2\"")
    }

    fun testLatin1WordAfterANumberIsNotQuoted() {
        assertHasError(elixir("1.11.0"), "1fo\u00E9", "1fo\u00E9" to "syntax error before: fo\u00E9")

        for (languageLevel in listOf(elixir("1.11.0"), elixir("1.20.0"))) {
            assertHasError(languageLevel, "0b1fo\u00E9", "0b1fo\u00E9" to "syntax error before: fo\u00E9")
            assertHasError(languageLevel, "0b1fo\u0141", "0b1fo\u0141" to "syntax error before: 'fo\u0141'")
        }
    }

    fun testKeywordWithASpaceAfterANumber() {
        assertHasError(elixir("1.11.0"), "1foo: 1", "1foo:" to "syntax error before: 'foo:'")

        for (languageLevel in listOf(elixir("1.11.0"), elixir("1.20.0"))) {
            assertHasError(languageLevel, "0b1foo: 1", "0b1foo:" to "syntax error before: 'foo:'")
            assertHasError(languageLevel, "0b1Foo: 1", "0b1Foo:" to "syntax error before: 'Foo:'")
            assertHasError(languageLevel, "0b1foo:\n1", "0b1foo:" to "syntax error before: 'foo:'")
            assertHasError(languageLevel, "0b1foo@bar: 1", "0b1foo@bar:" to "syntax error before: 'foo@bar:'")
        }
    }

    fun testWordsThatCannotFollowANumber() {
        for (languageLevel in listOf(elixir("1.11.0"), elixir("1.20.0"))) {
            for ((source, range, token) in listOf(
                Triple("0b1nil", "0b1nil", "nil"),
                Triple("0o7true", "0o7true", "true"),
                Triple("0b1false", "0b1false", "false"),
                Triple("0b1fn -> 1 end", "0b1fn", "fn"),
                Triple("0b1not x", "0b1not", "'not'"),
            )) {
                assertHasError(languageLevel, source, range to "syntax error before: $token")
            }
        }

        for ((source, range, token) in listOf(
            Triple("1true", "1true", "true"),
            Triple("1nil", "1nil", "nil"),
            Triple("1fn -> 1 end", "1fn", "fn"),
            Triple("1not x", "1not", "'not'"),
            Triple("1not\nin x", "1not", "'not'"),
            Triple("1not in? x", "1not", "'not'"),
        )) {
            assertHasError(elixir("1.11.0"), source, range to "syntax error before: $token")
        }

        for (languageLevel in listOf(elixir("1.11.0"), elixir("1.20.0"))) {
            for (source in listOf("0b1not in? x", "0b1not in: 1", "0b1not inx")) {
                assertHasError(languageLevel, source, "0b1not" to "syntax error before: 'not'")
            }
        }
    }

    /** Before 1.12 Elixir reads a reserved word followed by `::` as a keyword key, so `in::` makes no `not in`. */
    fun testNotInBeforeATypeOperatorFrom1_12() {
        assertHasError(elixir("1.11.0"), "0b1not in::x", "0b1not" to "syntax error before: 'not'")

        for (languageLevel in listOf(elixir("1.12.0"), elixir("1.20.0"))) {
            assertNoInvalidTokenErrors(languageLevel, "0b1not in::x")
        }
    }

    /**
     * A letter outside the Basic Multilingual Plane continues `in` where its release's classes hold it, so what follows
     * the `not` is no `not in`. 1.20's classes restrict it, so the word is `in` and the letter its own error.
     */
    fun testLetterOutsideTheBmpContinuesIn() {
        val source = "0b1not in\uD835\uDCB3"
        assertHasError(elixir("1.11.0"), source, "0b1not" to "syntax error before: 'not'")

        val errors = myFixture.highlightedErrors(elixir("1.20.0"), source)
        assertEquals("$errors", 1, errors.count { it == "\uD835\uDCB3" to NFC_HINT })
        assertTrue("$errors", errors.none { (_, description) -> description == "syntax error before: 'not'" })
    }

    fun testWordsThatCanFollowANumber() {
        for (languageLevel in listOf(elixir("1.11.0"), elixir("1.20.0"))) {
            for (source in listOf("0b1and 2", "0b1or 2", "0b1in x", "x = 0b1when true", "0b1not in x")) {
                assertNoInvalidTokenErrors(languageLevel, source)
            }
        }

        for (source in listOf("1or 2", "1in x", "x = 1when true", "1not in x", "1not  in x", "1not \\\nin x")) {
            assertNoInvalidTokenErrors(elixir("1.11.0"), source)
        }

        for (languageLevel in listOf(elixir("1.11.0"), elixir("1.20.0"))) {
            assertNoInvalidTokenErrors(languageLevel, "0b1not \\\nin x")
        }
    }

    fun testDoKeywordAfterANumber() {
        assertHasError(elixir("1.11.0"), "1do: 2", "1do:" to DO_KEYWORD)

        for (languageLevel in listOf(elixir("1.11.0"), elixir("1.20.0"))) {
            for (source in listOf("0b1do: 2", "0b1do:\t2", "0b1do:\n2")) {
                assertHasError(languageLevel, source, "0b1do:" to DO_KEYWORD)
            }
        }
    }

    fun testErlangReservedWordAfterANumberIsQuoted() {
        assertErrors(elixir("1.11.0"), "1if", "1if" to "syntax error before: 'if'")
        assertErrors(elixir("1.11.0"), "1.0case", "1.0case" to "syntax error before: 'case'")
        assertErrors(elixir("1.20.0"), "0b1if", "0b1if" to "syntax error before: 'if'")
    }

    /** The OTP running Elixir decides, not the Elixir release or the OTP its build targeted. */
    fun testMaybeIsQuotedFromOtp27() {
        assertErrors(elixir("1.11.4", otp = "24.3.4.6"), "0b1maybe", "0b1maybe" to "syntax error before: maybe")
        assertErrors(elixir("1.18.4", otp = "26.2.5.21"), "0b1maybe", "0b1maybe" to "syntax error before: maybe")
        assertErrors(elixir("1.18.4", otp = "27.3.4"), "0b1maybe", "0b1maybe" to "syntax error before: 'maybe'")
        assertErrors(elixir("1.20.0", otp = "27.0"), "0b1maybe", "0b1maybe" to "syntax error before: 'maybe'")
    }

    /** Before `/`, an operator is an identifier to Elixir's tokenizer, and the lexer reads it the same way. */
    fun testOperatorReferencedBeforeASlashIsNotAWord() {
        for (languageLevel in listOf(elixir("1.11.0"), elixir("1.20.0"))) {
            for (source in listOf("&@/1", "&@/2", "x = &@/1")) {
                assertNoInvalidTokenErrors(languageLevel, source)
            }
        }

        assertNoInvalidTokenErrors(elixir("1.20.0"), "@/1")
    }

    fun testKeywordAfterANumberFrom1_12() {
        assertNoErrors(elixir("1.11.0"), "1and 2")
        assertHasError(elixir("1.12.0"), "1and 2", "1and" to afterNumber1_12("a", "1"))
        assertHasError(elixir("1.20.0"), "1and 2", "1and" to afterNumber("a", "1"))
    }

    fun testValidNumbers() {
        for (languageLevel in listOf(elixir("1.11.0"), elixir("1.20.0"))) {
            for (source in listOf(
                "1_000",
                "1.0e10",
                "1.0E-5",
                "0x1F",
                "0b101",
                "0o17",
                "1..2",
                "1.Bar",
                "x1 = 1",
                "?a",
                "[1, 2]",
                "1 + 2",
            )) {
                assertNoErrors(languageLevel, source)
            }
        }
    }

    fun testReservedToken() {
        for (languageLevel in listOf(elixir("1.11.0"), elixir("1.20.0"))) {
            for ((source, word) in listOf(
                "__block__" to "__block__",
                "__aliases__(1)" to "__aliases__",
                "x.__block__" to "__block__",
                "def __block__, do: 1" to "__block__",
                "__block__ 1" to "__block__",
            )) {
                assertErrors(languageLevel, source, word to "reserved token: $word")
            }
        }
    }

    fun testReservedNamesInOtherForms() {
        for (source in listOf(":__block__", "[__block__: 1]", "__block__?", "__MODULE__", "__cursor__", "foo.\"__block__\"")) {
            assertNoErrors(elixir("1.20.0"), source)
        }
    }

    fun testKeywordWithoutSpaceAfterTheColon() {
        for (languageLevel in listOf(elixir("1.11.0"), elixir("1.20.0"))) {
            for ((source, keyword) in listOf(
                "foo:bar" to "foo:",
                "[foo:bar]" to "foo:",
                "f foo:bar" to "foo:",
                "foo?:bar" to "foo?:",
                "x.foo:bar" to "foo:",
                "@foo:bar" to "foo:",
                "foo:'bar'" to "foo:",
                "[foo:\"bar\"]" to "foo:",
                "__block__:x" to "__block__:",
            )) {
                assertErrors(
                    languageLevel,
                    source,
                    keyword to "keyword argument must be followed by space after: $keyword"
                )
            }
        }
    }

    fun testKeywordWithoutSpaceAfterAReservedWordOrAnAt() {
        for ((source, keyword) in listOf(
            "do:bar" to "do:",
            "if x, do:1" to "do:",
            "true:bar" to "true:",
            "and:1" to "and:",
            "foo@bar:1" to "foo@bar:",
            "Foo?:bar" to "Foo?:",
        )) {
            assertHasError(
                elixir("1.20.0"),
                source,
                keyword to "keyword argument must be followed by space after: $keyword"
            )
        }
    }

    fun testKeywordsAndColonsThatAreValid() {
        for (source in listOf(
            "foo::bar",
            "[foo:\n1]",
            "[foo:\t1]",
            "foo :bar",
            "[foo: 1]",
            "[\"foo\": 1]",
            "%{foo: 1}",
            "if x, do: 1",
        )) {
            assertNoErrors(elixir("1.20.0"), source)
        }
    }

    fun testQuotedTextAndCommentsAreNotWords() {
        for (source in listOf(
            "\"foo@bar 1var __block__ foo:bar Foo?\"",
            "# foo@bar 1var __block__ foo:bar Foo?",
            "~w(foo@bar 1var __block__ foo:bar Foo?)",
            "'Foo?'",
        )) {
            assertNoErrors(elixir("1.20.0"), source)
        }
    }

    fun testElixirInDocumentationIsNotChecked() {
        val source = "defmodule Sample do\n  @moduledoc \"\"\"\n      foo@bar = 1var\n  \"\"\"\nend\n"

        assertNoErrors(elixir("1.20.0"), source)
        assertEquals(
            "no Elixir is injected into ${source}, so this test checks nothing",
            ElixirLanguage,
            InjectedLanguageManager.getInstance(project).findInjectedElementAt(myFixture.file, source.indexOf("foo@bar"))?.language
        )
    }

    fun testElixirInATemplateSigilIsChecked() = myFixture.withSigilInjection {
        assertErrors(
            elixir("1.20.0"),
            "defmodule Test do\n  def render(assigns) do\n    ~H'''\n    <div><%= foo@bar %></div>\n    '''\n  end\nend\n",
            "foo@bar" to invalidCharacter("@", "0040", "identifier", "foo@bar")
        )
    }

    private fun invalidCharacter(character: String, codePoint: String, kind: String, word: String): String =
        "invalid character \"$character\" (code point U+$codePoint) in $kind: $word"

    private fun afterNumber(character: String, number: String): String =
        "invalid character \"$character\" after number $number. If you intended to write a number, make sure to separate " +
            "the number from the character (using comma, space, etc). If you meant to write a function name or a variable, " +
            "note that identifiers in Elixir cannot start with numbers. Unexpected token: $character"

    private fun afterNumber1_12(character: String, number: String): String =
        "invalid character $character after number $number. If you intended to write a number, make sure to add the " +
            "proper punctuation character after the number (space, comma, etc). If you meant to write an identifier, note " +
            "that identifiers in Elixir cannot start with numbers. Unexpected token: $character"

    /** A word continues with every code point its release's classes accept, through `@`. */
    fun testAtInAWordOfIdentifierClassesThatAreNoLetters() {
        for (languageLevel in listOf(elixir("1.11.4"), elixir("1.13.4"), elixir("1.17.3"), elixir("1.20.4"))) {
            assertErrors(languageLevel, "a@b·c = 1", "a@b·c" to invalidCharacter("@", "0040", "identifier", "a@b·c"))
        }

        for (languageLevel in listOf(elixir("1.11.4"), elixir("1.13.4"), elixir("1.17.3"))) {
            assertErrors(languageLevel, "a@b〇 = 1", "a@b〇" to invalidCharacter("@", "0040", "identifier", "a@b〇"))
        }
    }

    /** `〇` is no letter, but every release's start class holds it. */
    fun testAtInAWordWithAStartCodePointThatIsNoLetter() {
        for (languageLevel in listOf(elixir("1.11.4"), elixir("1.13.4"), elixir("1.17.3"))) {
            assertErrors(languageLevel, "〇@a = 1", "〇@a" to invalidCharacter("@", "0040", "identifier", "〇@a"))
        }

        for (languageLevel in listOf(elixir("1.18.4"), elixir("1.20.4"))) {
            assertErrors(languageLevel, "〇@a = 1", "〇@a" to mixedScript("〇@a", "U+0061 a is Latin; the rest is Han"))
            assertErrors(languageLevel, "a@b〇 = 1", "a@b〇" to mixedScript("a@b〇", "U+3007 〇 is $HAN; the rest is Latin"))
        }
    }

    /** From 1.14 Elixir checks a word's scripts through `@` before it reports the `@`. */
    fun testAtInAMixedScriptWord() {
        val rows = listOf(
            Triple("a@bя = 1", "a@bя", "U+044F я is Cyrillic; the rest is Latin"),
            Triple("я@a = 1", "я@a", "U+0061 a is Latin; the rest is Cyrillic"),
            Triple("aя@b = 1", "aя@b", "U+044F я is Cyrillic; the rest is Latin"),
            Triple("я@a(1)", "я@a", "U+0061 a is Latin; the rest is Cyrillic"),
        )

        for (languageLevel in listOf(elixir("1.11.4"), elixir("1.13.4"))) {
            for ((source, word, _) in rows) {
                assertErrors(languageLevel, source, word to invalidCharacter("@", "0040", "identifier", word))
            }
            assertHasError(languageLevel, "A@bя = 1", "A@bя" to invalidCharacter("@", "0040", "alias", "A@bя"))
        }

        for (languageLevel in listOf(elixir("1.14.5"), elixir("1.15.8"), elixir("1.18.4"), elixir("1.20.4"))) {
            for ((source, word, culprits) in rows) {
                assertErrors(languageLevel, source, word to mixedScript(word, culprits))
            }
            assertHasError(languageLevel, "A@bя = 1", "A@bя" to mixedScript("A@bя", "U+044F я is Cyrillic; the rest is Latin"))
        }

        for (languageLevel in IDENTIFIER_LEGS) {
            assertErrors(languageLevel, "я@я = 1", "я@я" to invalidCharacter("@", "0040", "identifier", "я@я"))
            assertErrors(languageLevel, "a@b = 1", "a@b" to invalidCharacter("@", "0040", "identifier", "a@b"))
        }
    }

    /** A keyword key and an atom are checked on their own path; these rows guard it. */
    fun testKeywordKeysAndAtomsThroughAnAt() {
        for (languageLevel in listOf(elixir("1.11.4"), elixir("1.13.4"))) {
            for (source in listOf("[я@a: 1]", "[a@bя: 1]", ":я@a", "[a@b𝒳: 1]")) {
                assertNoErrors(languageLevel, source)
            }
        }

        for (languageLevel in listOf(elixir("1.14.5"), elixir("1.20.4"))) {
            assertErrors(languageLevel, "[я@a: 1]", "я@a" to mixedScript("я@a", "U+0061 a is Latin; the rest is Cyrillic"))
            assertErrors(languageLevel, "[a@bя: 1]", "a@bя" to mixedScript("a@bя", "U+044F я is Cyrillic; the rest is Latin"))
            assertErrors(languageLevel, ":я@a", "я@a" to mixedScript("я@a", "U+0061 a is Latin; the rest is Cyrillic"))
            assertErrors(languageLevel, "[a@b𝒳: 1]", "𝒳" to NFC_HINT)
        }
    }

    /** From 1.14 an alias's scripts and code points are checked before it is checked for being ASCII. */
    fun testIdentifierCheckBeforeTheAliasCheck() {
        for (languageLevel in listOf(elixir("1.11.4"), elixir("1.13.4"))) {
            assertErrors(languageLevel, "Aя = 1", "Aя" to invalidCharacter("я", "044F", "alias$ASCII_ONLY", "Aя"))
            assertErrors(
                languageLevel,
                "A𝒳 = 1",
                "A𝒳" to invalidCharacter("𝒳", hexadecimal("𝒳"), "alias$ASCII_ONLY", "A𝒳")
            )
            assertNoErrors(languageLevel, "doя = 1")
        }

        for (languageLevel in listOf(elixir("1.14.5"), elixir("1.15.8"), elixir("1.18.4"), elixir("1.20.4"))) {
            assertErrors(languageLevel, "Aя = 1", "Aя" to mixedScript("Aя", "U+044F я is Cyrillic; the rest is Latin"))
            assertErrors(languageLevel, "A𝒳 = 1", "𝒳" to NFC_HINT)
            assertErrors(languageLevel, "doя = 1", "doя" to mixedScript("doя", "U+044F я is Cyrillic; the rest is Latin"))
        }
    }

    /** From 1.14 a code point after an `@` is checked before the `@`. */
    fun testCodePointAfterAnAt() {
        val letter = NEW_LETTER

        for (languageLevel in listOf(elixir("1.11.4"), elixir("1.13.4"))) {
            assertHasError(languageLevel, "a@b𝒳 = 1", "a@b𝒳" to invalidCharacter("@", "0040", "identifier", "a@b𝒳"))
            assertHasError(languageLevel, "a@bⸯ = 1", "a@b" to invalidCharacter("@", "0040", "identifier", "a@b"))
            assertHasError(languageLevel, "a@b$letter = 1", "a@b" to invalidCharacter("@", "0040", "identifier", "a@b"))
        }

        for (languageLevel in listOf(elixir("1.14.5"), elixir("1.15.8"), elixir("1.18.4"), elixir("1.20.4"))) {
            assertHasError(languageLevel, "a@b𝒳 = 1", "𝒳" to NFC_HINT)
            assertHasError(languageLevel, "a@bⸯ = 1", "ⸯ" to unexpectedToken("ⸯ", 4, "2E2F"))
        }

        assertHasError(elixir("1.14.5"), "a@b$letter = 1", letter to unexpectedToken(letter, 4))
        assertHasError(elixir("1.15.8"), "a@b$letter = 1", "a@b$letter" to invalidCharacter("@", "0040", "identifier", "a@b$letter"))
        assertHasError(elixir("1.18.4"), "a@b$letter = 1", "a@b$letter" to mixedScript("a@b$letter", "U+31350 $letter is $HAN; the rest is Latin"))
        assertHasError(elixir("1.20.4"), "a@b$letter = 1", letter to unexpectedToken(letter, 4))
    }

    /** Before 1.14 a word ends before a code point outside its release's classes, where Elixir's next token fails. */
    fun testCodePointOutsideTheClassesAfterAWord() {
        val letter = NEW_LETTER

        for (languageLevel in listOf(elixir("1.11.4"), elixir("1.13.4"), elixir("1.14.5"), elixir("1.20.4"))) {
            assertErrors(languageLevel, "a$letter = 1", letter to unexpectedToken(letter, 2))
            assertErrors(languageLevel, "a${letter}b = 1", letter to unexpectedToken(letter, 2))
        }
        assertNoErrors(elixir("1.15.8"), "a${letter}b = 1")
        assertErrors(elixir("1.18.4"), "a$letter = 1", "a$letter" to mixedScript("a$letter", "U+31350 $letter is $HAN; the rest is Latin"))

        for (languageLevel in listOf(elixir("1.11.4"), elixir("1.13.4"), elixir("1.14.5"), elixir("1.20.4"))) {
            assertErrors(languageLevel, "A$letter = 1", letter to unexpectedToken(letter, 2))
        }
        assertErrors(
            elixir("1.15.8"),
            "A$letter = 1",
            "A$letter" to invalidCharacter(letter, hexadecimal(letter), "alias$WITHOUT_PUNCTUATION", "A$letter")
        )
        assertErrors(elixir("1.18.4"), "A$letter = 1", "A$letter" to mixedScript("A$letter", "U+31350 $letter is $HAN; the rest is Latin"))

        assertErrors(elixir("1.11.4"), "aࢾ = 1", "ࢾ" to unexpectedToken("ࢾ", 2, "08BE"))
        assertNoErrors(elixir("1.13.4"), "aࢾ = 1")
        assertErrors(elixir("1.14.5"), "aࢾ = 1", "aࢾ" to mixedScript("aࢾ", "U+08BE ࢾ is Arabic; the rest is Latin"))
    }

    /** Elixir reads no code point in no class as a letter; the parser's own error at it is hidden. */
    fun testCodePointInNoClassAfterAWordOrANumber() {
        for (languageLevel in IDENTIFIER_LEGS) {
            assertErrors(languageLevel, "aⸯ = 1", "ⸯ" to unexpectedToken("ⸯ", 2, "2E2F"))
            assertErrors(languageLevel, "1ⸯ", "1ⸯ" to unexpectedToken("ⸯ", 2, "2E2F"))
            assertHasError(languageLevel, "f(1ⸯ)", "1ⸯ" to unexpectedToken("ⸯ", 4, "2E2F"))
            assertErrors(languageLevel, "fooµⸯ = 1", "ⸯ" to unexpectedToken("ⸯ", 5, "2E2F"))
        }

        // A word ends at a letter its release has no class for, so the code point after it starts one of its own.
        val letter = NEW_LETTER
        val noClass = "ⸯ" to unexpectedToken("ⸯ", 2, "2E2F")
        for (languageLevel in listOf(elixir("1.11.4"), elixir("1.13.4"), elixir("1.14.5"), elixir("1.20.4"))) {
            assertErrors(languageLevel, "${letter}ⸯ = 1", letter to unexpectedToken(letter, 1), noClass)
        }
        for (languageLevel in listOf(elixir("1.15.8"), elixir("1.18.4"))) {
            assertErrors(languageLevel, "${letter}ⸯ = 1", noClass)
        }
    }

    /**
     * A code point in no class after an atom's name gets Elixir's unexpected token, whose column Elixir counts from
     * the atom's colon from 1.14.
     */
    fun testCodePointInNoClassAfterAnAtomName() {
        for (languageLevel in listOf(elixir("1.11.4"), elixir("1.13.4"))) {
            assertErrors(languageLevel, ":aⸯ", "ⸯ" to unexpectedToken("ⸯ", 3, "2E2F"))
            assertErrors(languageLevel, "x = :aⸯ", "ⸯ" to unexpectedToken("ⸯ", 7, "2E2F"))
            assertErrors(languageLevel, ":a@ⸯ", "ⸯ" to unexpectedToken("ⸯ", 4, "2E2F"))
            assertErrors(languageLevel, "x = :a@bⸯ", "ⸯ" to unexpectedToken("ⸯ", 9, "2E2F"))
        }
        for (languageLevel in listOf(elixir("1.14.5"), elixir("1.18.4"), elixir("1.20.4"))) {
            assertErrors(languageLevel, ":aⸯ", "ⸯ" to unexpectedToken("ⸯ", 2, "2E2F"))
            assertErrors(languageLevel, "x = :aⸯ", "ⸯ" to unexpectedToken("ⸯ", 6, "2E2F"))
            assertErrors(languageLevel, ":a@ⸯ", "ⸯ" to unexpectedToken("ⸯ", 3, "2E2F"))
            assertErrors(languageLevel, "x = :a@bⸯ", "ⸯ" to unexpectedToken("ⸯ", 8, "2E2F"))
        }
        for (languageLevel in IDENTIFIER_LEGS) {
            assertHasError(languageLevel, "[aⸯ: 1]", "ⸯ" to unexpectedToken("ⸯ", 3, "2E2F"))
        }
    }

    /**
     * A letter that starts only an atom starts Elixir's word even before a code point in no class: Elixir reports the
     * letter before 1.14, and from 1.14 the first code point of the word outside its classes.
     */
    fun testCodePointInNoClassInAWordStartingAtALetterThatStartsOnlyAnAtom() {
        for (languageLevel in BEFORE_1_14) {
            assertErrors(languageLevel, "Óⸯ", "Ó" to unexpectedToken("Ó", 1, "00D3"))
            assertErrors(languageLevel, "Óⸯ = 1", "Ó" to unexpectedToken("Ó", 1, "00D3"))
            assertErrors(languageLevel, "x = Óⸯ", "Ó" to unexpectedToken("Ó", 5, "00D3"))
            assertHasError(languageLevel, "f(Óⸯ)", "Ó" to unexpectedToken("Ó", 3, "00D3"))
            assertErrors(languageLevel, "Óxⸯ = 1", "Ó" to unexpectedToken("Ó", 1, "00D3"))
            assertErrors(languageLevel, "Ó@ⸯ = 1", "Ó" to invalidCharacter("@", "0040", "atom", "Ó@"))
            assertErrors(languageLevel, "Óⸯ@a = 1", "Ó" to unexpectedToken("Ó", 1, "00D3"))
        }
        for (languageLevel in FROM_1_14) {
            assertErrors(languageLevel, "Óⸯ", "ⸯ" to unexpectedToken("ⸯ", 2, "2E2F"))
            assertErrors(languageLevel, "Óⸯ = 1", "ⸯ" to unexpectedToken("ⸯ", 2, "2E2F"))
            assertErrors(languageLevel, "x = Óⸯ", "ⸯ" to unexpectedToken("ⸯ", 6, "2E2F"))
            assertHasError(languageLevel, "f(Óⸯ)", "ⸯ" to unexpectedToken("ⸯ", 4, "2E2F"))
            assertErrors(languageLevel, "Óxⸯ = 1", "ⸯ" to unexpectedToken("ⸯ", 3, "2E2F"))
            assertErrors(languageLevel, "Ó@ⸯ = 1", "ⸯ" to unexpectedToken("ⸯ", 3, "2E2F"))
            assertErrors(languageLevel, "Óⸯ@a = 1", "ⸯ" to unexpectedToken("ⸯ", 2, "2E2F"))
        }
        // The union has `𱍐`, so the word's problem from 1.14 lies at a later word leaf, not a bad character.
        val letter = NEW_LETTER
        for (languageLevel in listOf(elixir("1.14.5"), elixir("1.19.5"), elixir("1.20.4"))) {
            assertErrors(languageLevel, "Óx$letter = 1", letter to unexpectedToken(letter, 3))
        }
        for (languageLevel in BEFORE_1_14 + listOf(elixir("1.15.8"), elixir("1.16.3"), elixir("1.17.3"))) {
            assertErrors(languageLevel, "Óx$letter = 1", "Ó" to unexpectedToken("Ó", 1, "00D3"))
        }
        assertErrors(elixir("1.18.4"), "Óx$letter = 1", "Óx$letter" to mixedScript("Óx$letter", "U+31350 $letter is $HAN; the rest is Latin"))
        for (languageLevel in BEFORE_1_14) {
            assertErrors(languageLevel, "Ĳⸯ = 1", "Ĳ" to unexpectedToken("Ĳ", 1, "0132"))
        }
        for (languageLevel in FROM_1_14) {
            assertHasError(languageLevel, "Ĳⸯ = 1", "Ĳ" to unexpectedToken("Ĳ", 1, "0132"))
        }
    }

    /** A bad character that opens a sigil or a heredoc, or follows a name that is no word, gets no word's error. */
    fun testBadCharacterAfterANameThatIsNoWord() {
        val sources = listOf(
            "~aⸯ", "x = ~aⸯ", "\"\"\"aⸯ", "~MÁT()", "x = ~MÁT()", "~r Á", "~Á", "x = ~Á",
            "\"\"\"Á\n\"\"\"", "\"\"\" Á\n\"\"\"", "\"\"\"aÁ\n\"\"\"",
        )
        val withUnexpectedToken = IDENTIFIER_LEGS.flatMap { languageLevel ->
            sources.mapNotNull { source ->
                val errors = myFixture.highlightedErrors(languageLevel, source)

                "${escaped(source)} on $languageLevel: $errors".takeIf {
                    errors.any { (_, description) -> description.orEmpty().startsWith("unexpected token") }
                }
            }
        }

        assertTrue(
            "an unexpected token among the errors in\n${withUnexpectedToken.joinToString("\n")}",
            withUnexpectedToken.isEmpty(),
        )
    }

    /** Elixir's next token starts at a code point above 127 right after a number's literal. */
    fun testCodePointAbove127RightAfterANumber() {
        val italic = "𝑥"
        val letter = NEW_LETTER

        for ((source, column) in listOf("1$italic" to 2, "1.0$italic" to 4, "0x1$italic" to 4)) {
            assertNoInvalidTokenErrors(elixir("1.13.4"), source)

            for (languageLevel in listOf(elixir("1.14.5"), elixir("1.15.8"), elixir("1.18.4"), elixir("1.20.4"))) {
                assertHasError(languageLevel, source, source to unexpectedToken(italic, column))
            }
        }

        for (languageLevel in listOf(elixir("1.13.4"), elixir("1.14.5"), elixir("1.20.4"))) {
            assertHasError(languageLevel, "1$letter", "1$letter" to unexpectedToken(letter, 2))
        }
        for (languageLevel in listOf(elixir("1.15.8"), elixir("1.18.4"))) {
            assertNoInvalidTokenErrors(languageLevel, "1$letter")
        }

        assertHasError(elixir("1.13.4"), "1я@a", "1я@a" to invalidCharacter("@", "0040", "identifier", "я@a"))
        for (languageLevel in listOf(elixir("1.14.5"), elixir("1.20.4"))) {
            assertHasError(languageLevel, "1я@a", "1я@a" to mixedScript("я@a", "U+0061 a is Latin; the rest is Cyrillic"))
        }

        assertHasError(elixir("1.11.4"), "0b12$letter", "0b12$letter" to unexpectedToken(letter, 5))
    }

    /** A letter that starts only an atom, right after a number's literal, is Elixir's next token. */
    fun testLetterThatStartsOnlyAnAtomRightAfterANumber() {
        for (languageLevel in IDENTIFIER_LEGS) {
            for ((source, column) in listOf("1Ó" to 2, "1Óa" to 2, "1.0Ó" to 4, "0x1Ó" to 4, "0b12Ó" to 5)) {
                assertErrors(languageLevel, source, source to unexpectedToken("Ó", column, "00D3"))
            }
            assertErrors(languageLevel, "1ǅ", "1ǅ" to unexpectedToken("ǅ", 2, "01C5"))
            assertHasError(languageLevel, "f(1Ó)", "1Ó" to unexpectedToken("Ó", 4, "00D3"))
            assertErrors(languageLevel, "1Ó@a", "1Ó@a" to invalidCharacter("@", "0040", "atom", "Ó@a"))
        }

        for (languageLevel in listOf(elixir("1.11.4"), elixir("1.13.4"))) {
            assertErrors(languageLevel, "1ǅ@a", "1ǅ@a" to invalidCharacter("@", "0040", "atom", "ǅ@a"))
        }
        for (languageLevel in listOf(elixir("1.14.5"), elixir("1.20.4"))) {
            assertErrors(languageLevel, "1ǅ@a", "1ǅ" to unexpectedToken("ǅ", 2, "01C5"))
        }
    }

    /** A word ends after its `?` or `!`, so the code point after it starts a word read once, as its own. */
    fun testWordAfterAQuestionOrExclamationMark() {
        val letter = NEW_LETTER

        for (languageLevel in IDENTIFIER_LEGS) {
            assertHasError(languageLevel, "a?Ĳ = 1", "Ĳ" to unexpectedToken("Ĳ", 3, "0132"))
            assertHasError(languageLevel, "a!Ĳ = 1", "Ĳ" to unexpectedToken("Ĳ", 3, "0132"))
            assertHasError(languageLevel, "x?é@b = 1", "é@b" to invalidCharacter("@", "0040", "identifier", "é@b"))
            assertErrors(languageLevel, ":foo?Ó", "Ó" to unexpectedToken("Ó", 6, "00D3"))
            assertErrors(languageLevel, ":foo!Ó", "Ó" to unexpectedToken("Ó", 6, "00D3"))
            assertErrors(languageLevel, "x = :foo?Ó", "Ó" to unexpectedToken("Ó", 10, "00D3"))
        }

        for (languageLevel in listOf(elixir("1.11.4"), elixir("1.13.4"), elixir("1.14.5"), elixir("1.20.4"))) {
            assertHasError(languageLevel, "a?$letter = 1", letter to unexpectedToken(letter, 3))
        }
        for (languageLevel in listOf(elixir("1.15.8"), elixir("1.18.4"))) {
            assertNoInvalidTokenErrors(languageLevel, "a?$letter = 1")
        }
    }

    /** From 1.14 a word starting with a letter that starts only an atom fails Elixir's Unicode check first. */
    fun testWordStartingWithALetterThatStartsOnlyAnAtom() {
        val mixed = "U+044F я is Cyrillic; the rest is Latin"

        for (languageLevel in IDENTIFIER_LEGS) {
            assertErrors(languageLevel, "Óa = 1", "Ó" to unexpectedToken("Ó", 1, "00D3"))
            assertErrors(languageLevel, "ǅя = 1", "ǅ" to unexpectedToken("ǅ", 1, "01C5"))
        }

        for (languageLevel in listOf(elixir("1.11.4"), elixir("1.13.4"))) {
            assertErrors(languageLevel, "Óя = 1", "Ó" to unexpectedToken("Ó", 1, "00D3"))
            assertErrors(languageLevel, "x = Óя", "Ó" to unexpectedToken("Ó", 5, "00D3"))
            assertErrors(languageLevel, "1Óя", "1Óя" to unexpectedToken("Ó", 2, "00D3"))
            assertErrors(languageLevel, "Ó@я = 1", "Ó" to invalidCharacter("@", "0040", "atom", "Ó@я"))
        }
        for (languageLevel in listOf(elixir("1.14.5"), elixir("1.18.4"), elixir("1.20.4"))) {
            assertErrors(languageLevel, "Óя = 1", "Óя" to mixedScript("Óя", mixed))
            assertErrors(languageLevel, "x = Óя", "Óя" to mixedScript("Óя", mixed))
            assertErrors(languageLevel, "1Óя", "1Óя" to mixedScript("Óя", mixed))
            assertErrors(languageLevel, "Ó@я = 1", "Ó@я" to mixedScript("Ó@я", mixed))
        }
    }

    /** A word after a number's letter is read by its release's classes, and checked before the letter is. */
    fun testWordAfterANumbersLetterByItsReleasesClasses() {
        val letter = NEW_LETTER

        assertHasError(elixir("1.11.4"), "1a$letter", "1a$letter" to unexpectedToken(letter, 3))
        assertHasError(elixir("1.13.4"), "1a$letter", "1a" to afterNumber1_12("a", "1"))
        assertHasError(elixir("1.20.4"), "1a$letter", "1a" to afterNumber("a", "1"))

        assertHasError(elixir("1.11.4"), "1a·b", "1a·b" to "syntax error before: 'a·b'")
        assertHasError(elixir("1.13.4"), "1a·b", "1a·b" to afterNumber1_12("a", "1"))

        assertHasError(elixir("1.11.4"), "1aя", "1aя" to "syntax error before: 'aя'")
        assertHasError(elixir("1.11.4"), "1a𝒳", "1a𝒳" to "syntax error before: 'a𝒳'")

        for (languageLevel in listOf(elixir("1.11.4"), elixir("1.13.4"))) {
            assertHasError(languageLevel, "0b1aя", "0b1aя" to "syntax error before: 'aя'")
            assertHasError(languageLevel, "0b1a𝒳", "0b1a𝒳" to "syntax error before: 'a𝒳'")
            assertHasError(languageLevel, "0b1a@я", "0b1a@я" to invalidCharacter("@", "0040", "identifier", "a@я"))
        }

        for (languageLevel in listOf(elixir("1.14.5"), elixir("1.20.4"))) {
            assertHasError(languageLevel, "0b1aя", "0b1aя" to mixedScript("aя", "U+044F я is Cyrillic; the rest is Latin"))
            assertHasError(languageLevel, "0b1a𝒳", "0b1a𝒳" to NFC_HINT)
            assertHasError(languageLevel, "0b1a@я", "0b1a@я" to mixedScript("a@я", "U+044F я is Cyrillic; the rest is Latin"))
        }
    }

    /** What follows a `not` is a `not in` only when the `in` ends where Elixir's word does. */
    fun testCodePointAfterNotIn() {
        val letter = NEW_LETTER

        for (languageLevel in IDENTIFIER_LEGS) {
            assertHasError(languageLevel, "0b1not inⸯ", "ⸯ" to unexpectedToken("ⸯ", 10, "2E2F"))
            assertHasError(languageLevel, "0b1not in·", "0b1not" to "syntax error before: 'not'")
        }

        for (languageLevel in listOf(elixir("1.11.4"), elixir("1.13.4"), elixir("1.14.5"), elixir("1.20.4"))) {
            assertHasError(languageLevel, "0b1not in$letter", letter to unexpectedToken(letter, 10))
        }
        assertHasError(elixir("1.15.8"), "0b1not in$letter", "0b1not" to "syntax error before: 'not'")
        assertHasError(elixir("1.18.4"), "0b1not in$letter", "in$letter" to mixedScript("in$letter", "U+31350 $letter is $HAN; the rest is Latin"))

        for (languageLevel in listOf(elixir("1.11.4"), elixir("1.13.4"))) {
            assertHasError(languageLevel, "0b1not inя", "0b1not" to "syntax error before: 'not'")
        }
        for (languageLevel in listOf(elixir("1.14.5"), elixir("1.15.8"), elixir("1.18.4"), elixir("1.20.4"))) {
            assertHasError(languageLevel, "0b1not inя", "inя" to mixedScript("inя", "U+044F я is Cyrillic; the rest is Latin"))
        }
    }

    /** `&name/arity` captures a word of the release's classes, which may be one no other release has. */
    fun testCaptureOfANameByItsReleasesClasses() {
        val letter = NEW_LETTER
        val italic = "𝑥"

        for (languageLevel in listOf(elixir("1.15.8"), elixir("1.18.4"))) {
            assertNoErrors(languageLevel, "&$letter/1")
        }
        for (languageLevel in listOf(elixir("1.11.4"), elixir("1.13.4"), elixir("1.14.5"), elixir("1.20.4"))) {
            assertErrors(languageLevel, "&$letter/1", letter to unexpectedToken(letter, 2))
        }

        for (languageLevel in listOf(elixir("1.11.4"), elixir("1.12.3"), elixir("1.13.4"))) {
            assertNoErrors(languageLevel, "&$italic/1")
        }
        for (languageLevel in listOf(elixir("1.14.5"), elixir("1.20.4"))) {
            assertErrors(languageLevel, "&$italic/1", italic to unexpectedToken(italic, 2))
        }
    }

    /** From 1.14 no table holds `µ`, which Elixir's tokenizer reads as `μ`, so it still continues a word. */
    fun testMicroSignContinuesAWord() {
        for (languageLevel in listOf(elixir("1.11.4"), elixir("1.13.4"), elixir("1.14.5"), elixir("1.20.4"))) {
            assertNoErrors(languageLevel, "aµb = 1")
        }

        for (languageLevel in listOf(elixir("1.12.3"), elixir("1.13.4"))) {
            assertHasError(languageLevel, "1aµb", "1aµb" to afterNumber1_12("a", "1"))
        }

        for (languageLevel in listOf(elixir("1.14.5"), elixir("1.15.8"), elixir("1.18.4"), elixir("1.20.4"))) {
            assertHasError(languageLevel, "1aµb", "1aµb" to afterNumber("a", "1"))
        }
    }

    /** From 1.14 an error names the word as Elixir's tokenizer read it: in NFC, with `µ` as `μ`. */
    fun testErrorNamesTheWordAsElixirsTokenizerReadIt() {
        val micro = "\u00B5"
        val decomposed = "e\u0301"

        for ((languageLevels, mu) in listOf(
            BEFORE_1_14 to micro,
            FROM_1_14 to "\u03BC",
        )) {
            for (languageLevel in languageLevels) {
                for (word in listOf("foo$micro@bar", "${micro}foo@bar")) {
                    val read = word.replace(micro, mu)
                    assertErrors(languageLevel, "$word = 1", word to invalidCharacter("@", "0040", "identifier", read))
                }
                assertErrors(languageLevel, "\u00C9x$micro@y = 1", "\u00C9" to invalidCharacter("@", "0040", "atom", "\u00C9x$mu@y"))
                assertHasError(languageLevel, "A$micro@b", "A$micro@b" to invalidCharacter("@", "0040", "alias", "A$mu@b"))
                for (source in listOf("foo$micro:bar", "x.foo$micro:bar")) {
                    assertErrors(
                        languageLevel,
                        source,
                        "foo$micro:" to "keyword argument must be followed by space after: foo$mu:"
                    )
                }
                assertHasError(languageLevel, "0b1a$micro = 1", "0b1a$micro" to "syntax error before: 'a$mu'")
                assertHasError(languageLevel, "0b1a$micro: 1", "0b1a$micro:" to "syntax error before: 'a$mu:'")
                assertHasError(languageLevel, "0x1g$micro = 1", "0x1g$micro" to "syntax error before: 'g$mu'")
            }
        }

        for (languageLevel in BEFORE_1_14) {
            assertErrors(languageLevel, "A${micro}b", "A${micro}b" to invalidCharacter(micro, "00B5", "alias$ASCII_ONLY", "A${micro}b"))
        }

        for (languageLevel in FROM_1_14) {
            assertErrors(
                languageLevel,
                "A${micro}b",
                "A${micro}b" to invalidCharacter("\u03BC", "03BC", "alias$WITHOUT_PUNCTUATION", "A\u03BCb")
            )
            assertErrors(
                languageLevel,
                "foo$decomposed@bar = 1",
                "foo$decomposed@bar" to invalidCharacter("@", "0040", "identifier", "foo\u00E9@bar")
            )
            assertErrors(
                languageLevel,
                "\u00C9x$decomposed@y = 1",
                "\u00C9" to invalidCharacter("@", "0040", "atom", "\u00C9x\u00E9@y")
            )
            assertHasError(
                languageLevel,
                "A$decomposed@b",
                "A$decomposed@b" to invalidCharacter("@", "0040", "alias", "A\u00E9@b")
            )
            assertErrors(
                languageLevel,
                "foo$decomposed:bar",
                "foo$decomposed:" to "keyword argument must be followed by space after: foo\u00E9:"
            )
            assertHasError(languageLevel, "0b1a$decomposed = 1", "0b1a$decomposed" to "syntax error before: a\u00E9")
            assertHasError(languageLevel, "0b1a$decomposed: 1", "0b1a$decomposed:" to "syntax error before: 'a\u00E9:'")
        }
    }

    fun testAWordNotInNfcHasOnlyTheNfcErrorBefore1_14() {
        val decomposed = "e\u0301"

        for (languageLevel in BEFORE_1_14) {
            assertErrors(languageLevel, "foo$decomposed@bar = 1", "foo$decomposed" to NOT_NFC)
            assertErrors(languageLevel, "foo$decomposed:bar", "foo$decomposed" to NOT_NFC)
            // The lexer splits a word at `@`, and Elixir's error is at the word's start.
            assertErrors(languageLevel, "foo@b$decomposed = 1", "foo" to NOT_NFC)
            assertErrors(languageLevel, "foo@@b$decomposed = 1", "foo" to NOT_NFC)
            assertNoInvalidTokenErrors(languageLevel, "A@b$decomposed", "A" to NOT_NFC)
            // The lexer starts no word at a letter that starts only an atom, so the parser's error there stands.
            assertNoInvalidTokenErrors(languageLevel, "\u00C9x$decomposed@y = 1", "x$decomposed" to NOT_NFC)
            assertHasError(languageLevel, "\u00C9@b$decomposed = 1", "b$decomposed" to NOT_NFC)
            // Nor at a keyword, so the word's next leaf answers for it.
            assertHasError(languageLevel, "nil@b$decomposed = 1", "b$decomposed" to NOT_NFC)
            assertNoInvalidTokenErrors(languageLevel, "A$decomposed@b", "A$decomposed" to NOT_NFC)
            // `:@` is an operator's atom, and Elixir's word starts after it.
            assertNoInvalidTokenErrors(languageLevel, ":@$decomposed", decomposed to NOT_NFC)
            assertNoInvalidTokenErrors(languageLevel, "x = :@$decomposed", decomposed to NOT_NFC)
        }
    }

    /** Before 1.14 Elixir checks a word's letters before NFC, and the NFC check reads only the word its release reads. */
    fun testNfcReadsOnlyTheWordItsReleaseReadsBefore1_14() {
        val decomposed = "e\u0301"
        // U+1CF2 continues a word in Unicode 12.1, which 1.11 reads, and starts one from 13.0.
        val continueOnly = "ᳲ"
        // U+08BE is in no class of Unicode 12.1.
        val unclassified = "ࢾ"

        assertErrors(elixir("1.11.4"), "$continueOnly$decomposed = 1", continueOnly to unexpectedToken(continueOnly, 1))
        assertErrors(elixir("1.11.4"), "$unclassified$decomposed = 1", unclassified to unexpectedToken(unclassified, 1))
        assertErrors(elixir("1.11.4"), ":$continueOnly$decomposed", ":" to unexpectedToken(":", 1))
        assertErrors(elixir("1.11.4"), "[$continueOnly$decomposed: 1]", continueOnly to unexpectedToken(continueOnly, 2))
        assertErrors(elixir("1.11.4"), "x = $continueOnly$decomposed", continueOnly to unexpectedToken(continueOnly, 5))
        for (languageLevel in listOf(elixir("1.12.3"), elixir("1.13.4"))) {
            assertErrors(languageLevel, "$continueOnly$decomposed = 1", "$continueOnly$decomposed" to NOT_NFC)
            assertErrors(languageLevel, "$unclassified$decomposed = 1", "$unclassified$decomposed" to NOT_NFC)
            assertErrors(languageLevel, ":$continueOnly$decomposed", "$continueOnly$decomposed" to NOT_NFC)
            assertErrors(languageLevel, "[$continueOnly$decomposed: 1]", "$continueOnly$decomposed" to NOT_NFC)
            assertErrors(languageLevel, "x = $continueOnly$decomposed", "$continueOnly$decomposed" to NOT_NFC)
        }

        for (languageLevel in BEFORE_1_14) {
            assertErrors(languageLevel, "a$NEW_LETTER$decomposed = 1", NEW_LETTER to unexpectedToken(NEW_LETTER, 2))
            assertErrors(languageLevel, ":a$NEW_LETTER$decomposed", NEW_LETTER to unexpectedToken(NEW_LETTER, 3))
            assertErrors(languageLevel, "[a$NEW_LETTER$decomposed: 1]", NEW_LETTER to unexpectedToken(NEW_LETTER, 3))
            assertErrors(languageLevel, "A$NEW_LETTER$decomposed = 1", NEW_LETTER to unexpectedToken(NEW_LETTER, 2))
            assertErrors(languageLevel, "a$decomposed$NEW_LETTER = 1", "a$decomposed" to NOT_NFC)
            assertErrors(languageLevel, "A$decomposed$NEW_LETTER = 1", "A$decomposed" to NOT_NFC)
        }

        // U+212B is not in NFC and starts only an atom, so the lexer starts no word at it. U+2C2F is a letter from
        // Unicode 14.0, which 1.13 reads. Where Elixir's word is U+212B alone, the parser's error at it stands.
        val angstrom = "\u212B"
        for (languageLevel in listOf(elixir("1.11.4"), elixir("1.12.3"))) {
            assertNoNfcErrors(languageLevel, "$angstrom\u2C2Fx = 1")
        }
        assertHasError(elixir("1.13.4"), "$angstrom\u2C2Fx = 1", "x" to NOT_NFC)
        // U+0898 continues a word from Unicode 14.0, so before 1.13 Elixir's word ends there.
        for (languageLevel in listOf(elixir("1.11.4"), elixir("1.12.3"))) {
            assertNoNfcErrors(languageLevel, "\u00C9\u0327\u0898@b = 1")
        }
        assertHasError(elixir("1.13.4"), "\u00C9\u0327\u0898@b = 1", "b" to NOT_NFC)
        for (languageLevel in BEFORE_1_14) {
            assertNoNfcErrors(languageLevel, "$angstrom$NEW_LETTER = 1")
        }
    }

    /** Elixir starts a new token after a character literal or a sigil's modifiers, and checks it as a word. */
    fun testWordAfterACharacterLiteralOrSigilModifiers() {
        // U+1CF2 continues a word in Unicode 12.1, which 1.11 reads, and from 1.14 is in no allowed class.
        val continueOnly = "ᳲ"
        for (languageLevel in listOf(elixir("1.11.4")) + FROM_1_14) {
            assertHasError(languageLevel, "?a$continueOnly", continueOnly to unexpectedToken(continueOnly, 3))
            assertHasError(languageLevel, "x = ?a$continueOnly", continueOnly to unexpectedToken(continueOnly, 7))
            assertHasError(languageLevel, "?_$continueOnly", continueOnly to unexpectedToken(continueOnly, 3))
            assertHasError(languageLevel, "?\\s$continueOnly", continueOnly to unexpectedToken(continueOnly, 4))
            assertHasError(languageLevel, "~r/a/i$continueOnly", continueOnly to unexpectedToken(continueOnly, 7))
        }
        for (languageLevel in IDENTIFIER_LEGS) {
            assertHasError(languageLevel, "?aÁ", "Á" to unexpectedToken("Á", 3, "00C1"))
            assertHasError(languageLevel, "(?aÁ)", "Á" to unexpectedToken("Á", 4, "00C1"))
            assertHasError(languageLevel, "~r/a/Á", "Á" to unexpectedToken("Á", 6, "00C1"))
        }
        for (languageLevel in BEFORE_1_14) {
            assertHasError(languageLevel, "?aяb@c", "яb@c" to invalidCharacter("@", "0040", "identifier", "яb@c"))
            assertHasError(languageLevel, "~r/a/iяb@c", "яb@c" to invalidCharacter("@", "0040", "identifier", "яb@c"))
        }
        for (languageLevel in FROM_1_14) {
            val mixed = mixedScript("яb@c", "U+044F я is Cyrillic; the rest is Latin")
            assertHasError(languageLevel, "?aяb@c", "яb@c" to mixed)
            assertHasError(languageLevel, "~r/a/iяb@c", "яb@c" to mixed)
        }
    }

    /** Before 1.14 Elixir reads the word through `@` before it checks its first letter. */
    fun testAtAfterALetterThatStartsOnlyAnAtomBefore1_14() {
        for (languageLevel in listOf(elixir("1.11.4"), elixir("1.13.4"))) {
            assertErrors(languageLevel, "Ĳ@a = 1", "Ĳ" to invalidCharacter("@", "0040", "atom", "Ĳ@a"))
        }
        for (languageLevel in listOf(elixir("1.14.5"), elixir("1.20.4"))) {
            assertErrors(languageLevel, "Ĳ@a = 1", "Ĳ" to unexpectedToken("Ĳ", 1, "0132"))
        }
    }

    /** As Elixir prints it: `~4.16.0B` overflows to `****` above U+FFFF. */
    private fun hexadecimal(character: String): String =
        character.codePointAt(0).let { if (it > 0xFFFF) "****" else "%04X".format(it) }

    private fun mixedScript(word: String, culprits: String): String =
        "invalid mixed-script identifier found: $word ($culprits)"

    private fun unexpectedToken(character: String, column: Int, codePoint: String = hexadecimal(character)): String =
        "unexpected token: \"$character\" (column $column, code point U+$codePoint)"

    private fun assertNoErrors(languageLevel: ElixirLanguageLevel, source: String) {
        assertEquals(
            "errors in ${escaped(source)} on $languageLevel",
            emptyList<Pair<String, String?>>(),
            myFixture.highlightedErrors(languageLevel, source)
        )
    }

    /** For source the plugin's parser still reports an error in, such as `0b1and 2`: no error but the parser's and [expected]. */
    private fun assertNoInvalidTokenErrors(
        languageLevel: ElixirLanguageLevel,
        source: String,
        vararg expected: Pair<String, String>
    ) {
        val errors = myFixture.highlightedErrors(languageLevel, source)
        val parserErrors = PsiTreeUtil.collectElementsOfType(myFixture.file, PsiErrorElement::class.java)
            .map { it.errorDescription }

        assertEquals(
            "errors in ${escaped(source)} on $languageLevel",
            expected.toList(),
            errors.filter { (_, description) -> description !in parserErrors }
        )
    }

    private fun assertNoNfcErrors(languageLevel: ElixirLanguageLevel, source: String) {
        assertEquals(
            "NFC errors in ${escaped(source)} on $languageLevel",
            emptyList<Pair<String, String?>>(),
            myFixture.highlightedErrors(languageLevel, source).filter { (_, description) -> description == NOT_NFC }
        )
    }

    private fun assertErrors(
        languageLevel: ElixirLanguageLevel,
        source: String,
        vararg expected: Pair<String, String>
    ) {
        assertEquals("errors in ${escaped(source)} on $languageLevel", expected.toList(), myFixture.highlightedErrors(languageLevel, source))
    }

    /** For source the parser already reports an error in, at a place Elixir does not name. */
    private fun assertHasError(languageLevel: ElixirLanguageLevel, source: String, expected: Pair<String, String>) {
        val errors = myFixture.highlightedErrors(languageLevel, source)

        assertEquals(
            "$expected, once, among the errors in ${escaped(source)} on $languageLevel: $errors",
            listOf(expected),
            errors.filter { (_, description) -> description == expected.second }
        )
    }

    private companion object {
        const val ASCII_ONLY = " (only ASCII characters are allowed)"

        /** U+31350, a letter Unicode 15.0 added. */
        const val NEW_LETTER = "\uD884\uDF50"
        const val HAN = "Han, Han with Bopomofo, Japanese or Korean"
        val BEFORE_1_14 = LEGS_BEFORE_1_14.map(::elixir)
        val FROM_1_14 = LEGS_FROM_1_14.map(::elixir)

        const val NOT_NFC = "Elixir expects unquoted Unicode atoms, variables, and calls to be in NFC form."
        const val NFC_HINT =
            "unexpected token: Elixir expects unquoted Unicode atoms, variables, and calls to use allowed codepoints and to be in NFC form."
        const val WITHOUT_PUNCTUATION = " (only ASCII characters, without punctuation, are allowed)"
        const val DO_KEYWORD =
            "unexpected keyword: do:. In case you wanted to write a \"do\" expression, you must either use do-blocks or " +
                "separate the keyword argument with comma."
    }
}
