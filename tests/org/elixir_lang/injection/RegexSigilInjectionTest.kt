package org.elixir_lang.injection

import com.intellij.codeInsight.daemon.impl.HighlightInfo
import com.intellij.codeInspection.LocalInspectionEP
import com.intellij.ide.impl.HeadlessDataManager
import com.intellij.lang.annotation.HighlightSeverity
import com.intellij.lang.injection.InjectedLanguageManager
import com.intellij.lang.injection.MultiHostInjector
import com.intellij.lang.injection.MultiHostRegistrar
import com.intellij.openapi.actionSystem.IdeActions
import com.intellij.openapi.command.WriteCommandAction
import com.intellij.psi.PsiDocumentManager
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiLanguageInjectionHost
import com.intellij.psi.util.PsiTreeUtil
import org.elixir_lang.code_insight.assertGotoDeclarationChosenAtCaret
import org.elixir_lang.code_insight.assertNoNavigationAtCaret
import org.elixir_lang.code_insight.completionStringsAtCaret
import org.elixir_lang.code_insight.gotoDeclarationDestinationAtCaret
import org.elixir_lang.code_insight.nonDeclarationUsageCountAtCaret
import org.elixir_lang.intellij_elixir.refactoring.InPlaceSymbolRenameTestCase
import org.elixir_lang.psi.SigilHeredocLiteral
import org.elixir_lang.psi.SigilLine
import org.intellij.lang.regexp.RegExpLanguage

/**
 * Tests for regex sigil injection to ensure interpolation doesn't cause false warnings
 */
class RegexSigilInjectionTest : InPlaceSymbolRenameTestCase() {
    override fun setUp() {
        super.setUp()
        HeadlessDataManager.fallbackToProductionDataManager(myFixture.testRootDisposable)
        ensureSigilInjectorRegistered()
    }

    /**
     * Test that interpolated regex sigils don't produce "Number expected" warnings
     * when using interpolation with curly braces.
     *
     * The issue: ElixirSigilInjector injects RegExpLanguage across the entire sigil body,
     * including interpolation tokens like #{...}. The regex parser treats { as a quantifier
     * start and expects a number, producing a false "Number expected" warning.
     */
    fun testInterpolatedRegexSigilNoFalseWarning() {
        assertNoProblemHighlights(
            """
                defmodule Test do
                  def test do
                    my_var = %{item: "value"}
                    my_regex = ~r/some text#{my_var.item}somemore text/
                  end
                end
            """.trimIndent()
        )
    }

    /**
     * Test with multiple interpolations in a regex sigil
     */
    fun testMultipleInterpolationsInRegexSigil() {
        assertNoProblemHighlights(
            """
                defmodule Test do
                  def test(params) do
                    regex = ~r|/text_values/#{params.param1}/more_text_values/#{params.param2}|
                  end
                end
            """.trimIndent()
        )
    }

    /**
     * A variable interpolated inside an injected regex sigil must be the *same* symbol as its
     * outer declaration: renaming it via the real Shift+F6 gesture (with the caret on the
     * interpolated usage) must rewrite both the declaration and the interpolated usage.
     */
    fun testInterpolatedRegexSigilVariableRenamesDeclarationAndUsage() {
        val file = myFixture.configureByText(
            "test.ex",
            """
                defmodule Test do
                  def test do
                    payload_type = "foo"
                    regex = ~r|/items/#{<caret>payload_type}|
                  end
                end
            """.trimIndent()
        )
        assertRegexInjectionPresent(file)

        inPlaceRenameAtCaret("resource_type")

        myFixture.checkResult(
            """
                defmodule Test do
                  def test do
                    resource_type = "foo"
                    regex = ~r|/items/#{resource_type}|
                  end
                end
            """.trimIndent()
        )
    }

    fun testInterpolatedRegexHeredocVariableRenamesDeclarationAndUsage() {
        val file = myFixture.configureByText(
            "test.ex",
            """
                defmodule Test do
                  def test do
                    payload_type = "foo"
                    regex = ~r'''
                    ^/items/#{<caret>payload_type}$
                    '''
                  end
                end
            """.trimIndent()
        )
        assertRegexInjectionPresent(file)

        inPlaceRenameAtCaret("resource_type")

        myFixture.checkResult(
            """
                defmodule Test do
                  def test do
                    resource_type = "foo"
                    regex = ~r'''
                    ^/items/#{resource_type}$
                    '''
                  end
                end
            """.trimIndent()
        )
    }

    // ---- Navigation (Ctrl+Click / Go To Declaration) ----

    /**
     * Ctrl+Click on a variable interpolated inside an injected regex sigil must navigate to its
     * outer declaration (`GTDUOutcome.GTD`), exactly as Ctrl+Click does anywhere else.
     */
    fun testCtrlClickOnInterpolatedRegexSigilVariableChoosesGotoDeclaration() {
        myFixture.configureByText(
            "test.ex",
            """
                defmodule Test do
                  def test do
                    payload_type = "foo"
                    regex = ~r|/items/#{<caret>payload_type}|
                  end
                end
            """.trimIndent()
        )
        assertGotoDeclarationAtCaret()
    }

    fun testCtrlClickOnInterpolatedRegexHeredocVariableChoosesGotoDeclaration() {
        myFixture.configureByText(
            "test.ex",
            """
                defmodule Test do
                  def test do
                    payload_type = "foo"
                    regex = ~r'''
                    ^/items/#{<caret>payload_type}$
                    '''
                  end
                end
            """.trimIndent()
        )
        assertGotoDeclarationAtCaret()
    }

    // ---- Completion ----

    /**
     * Completion at a caret inside an interpolation within an injected regex sigil must offer the
     * in-scope variables (the interpolation is host Elixir, excluded from the RegExp injection).
     */
    fun testCompletionInsideInterpolatedRegexSigilOffersInScopeVariables() {
        myFixture.configureByText(
            "test.ex",
            """
                defmodule Test do
                  def test do
                    payload_type = "foo"
                    payload_name = "bar"
                    regex = ~r|/items/#{payload<caret>}|
                  end
                end
            """.trimIndent()
        )
        assertInterpolationCompletionOffersInScopeVariables()
    }

    fun testCompletionInsideInterpolatedRegexHeredocOffersInScopeVariables() {
        myFixture.configureByText(
            "test.ex",
            """
                defmodule Test do
                  def test do
                    payload_type = "foo"
                    payload_name = "bar"
                    regex = ~r'''
                    ^/items/#{payload<caret>}$
                    '''
                  end
                end
            """.trimIndent()
        )
        assertInterpolationCompletionOffersInScopeVariables()
    }

    // ---- Find Usages ----

    /**
     * Find Usages from the declaration must include the read that lives inside the interpolation of
     * an injected regex sigil.
     */
    fun testFindUsagesFromDeclarationIncludesInterpolatedRegexSigilUsage() {
        myFixture.configureByText(
            "test.ex",
            """
                defmodule Test do
                  def test do
                    <caret>payload_type = "foo"
                    regex = ~r|/items/#{payload_type}|
                  end
                end
            """.trimIndent()
        )
        assertEquals(1, myFixture.nonDeclarationUsageCountAtCaret(project))
    }

    fun testFindUsagesFromDeclarationIncludesInterpolatedRegexHeredocUsage() {
        myFixture.configureByText(
            "test.ex",
            """
                defmodule Test do
                  def test do
                    <caret>payload_type = "foo"
                    regex = ~r'''
                    ^/items/#{payload_type}$
                    '''
                  end
                end
            """.trimIndent()
        )
        assertEquals(1, myFixture.nonDeclarationUsageCountAtCaret(project))
    }

    // ---- Negative: non-interpolating sigil (~R) treats #{...} as literal text ----

    /**
     * Uppercase sigils (e.g. `~R`) do **not** interpolate: `#{payload_type}` is literal text, not a
     * variable read. None of navigation, completion, or find-usages may treat it as a reference.
     */
    fun testCtrlClickInsideNonInterpolatingSigilFindsNoDeclaration() {
        myFixture.configureByText(
            "test.ex",
            """
                defmodule Test do
                  def test do
                    payload_type = "foo"
                    literal = ~R|/items/#{<caret>payload_type}|
                  end
                end
            """.trimIndent()
        )
        myFixture.assertNoNavigationAtCaret(
            "Literal text inside a non-interpolating sigil must not navigate to a declaration"
        )
    }

    fun testCompletionInsideNonInterpolatingSigilDoesNotOfferVariables() {
        myFixture.configureByText(
            "test.ex",
            """
                defmodule Test do
                  def test do
                    payload_type = "foo"
                    payload_name = "bar"
                    literal = ~R|/items/#{payload<caret>}|
                  end
                end
            """.trimIndent()
        )
        val strings = myFixture.completionStringsAtCaret()
        assertTrue(
            "Non-interpolating sigil text must not offer in-scope variables, got: $strings",
            strings == null || (!strings.contains("payload_type") && !strings.contains("payload_name"))
        )
    }

    fun testFindUsagesFromDeclarationExcludesNonInterpolatingSigilText() {
        myFixture.configureByText(
            "test.ex",
            """
                defmodule Test do
                  def test do
                    <caret>payload_type = "foo"
                    literal = ~R|/items/#{payload_type}|
                  end
                end
            """.trimIndent()
        )
        assertEquals(0, myFixture.nonDeclarationUsageCountAtCaret(project))
    }


    /**
     * Test that literal regex sigils (uppercase ~R) work correctly without interpolation
     */
    fun testLiteralRegexSigilWithBraces() {
        assertNoProblemHighlights(
            """
                defmodule Test do
                  def test do
                    # Literal sigil with actual regex quantifier - should be valid
                    regex = ~R/a{2,3}/
                  end
                end
            """.trimIndent(),
            expectInjection = false
        )
    }

    /**
     * Test interpolation with nested braces
     */
    fun testInterpolatedRegexWithNestedBraces() {
        assertNoProblemHighlights(
            """
                defmodule Test do
                  def test do
                    pattern = "test"
                    regex = ~r/prefix #{pattern <> "{suffix}"} end/
                  end
                end
            """.trimIndent()
        )
    }

    /**
     * Test interpolated regex heredoc sigils
     */
    fun testInterpolatedRegexHeredoc() {
        assertNoProblemHighlights(
            """
                defmodule Test do
                  def test(params) do
                    regex = ~r'''
                    ^/devices/#{params.device_id}$
                    '''
                  end
                end
            """.trimIndent()
        )
    }

    /**
     * Test interpolated regex heredoc sigils with multiple lines
     */
    fun testInterpolatedRegexHeredocMultipleLines() {
        assertNoProblemHighlights(
            """
                defmodule Test do
                  def test(params) do
                    regex = ~r'''
                    ^/events/#{params.event_id}/devices/#{params.device_id}$
                    ^/events/#{params.event_id}/users/#{params.user_id}$
                    '''
                  end
                end
            """.trimIndent()
        )
    }

    /**
     * Test interpolated regex heredoc sigils with multi-line interpolation
     */
    fun testInterpolatedRegexHeredocMultilineInterpolation() {
        assertNoProblemHighlights(
            """
                defmodule Test do
                  def test(params) do
                    regex = ~r'''
                    ^/items/#{
                      params.item_id
                    }$
                    '''
                  end
                end
            """.trimIndent()
        )
    }

    /** An interpolation inside an interpolation's string lies inside the outer one, so only the outer one is cut. */
    fun testNestedInterpolationInRegexSigilIsCutWhereItIs() {
        myFixture.configureByText(
            "test.ex",
            "defmodule Test do\n  def test(c), do: ~r/aaaa#{\"b#{c}\"}d/\nend\n"
        )

        assertEquals("aaaainterpolation0d", injectedRegExpText())
    }

    fun testNestedInterpolationInRegexHeredocIsCutWhereItIs() {
        myFixture.configureByText(
            "test.ex",
            "defmodule Test do\n  def test(c) do\n~r\"\"\"\naaaa#{\"b#{c}\"}d\n\"\"\"\n  end\nend\n"
        )

        assertEquals("aaaainterpolation0d\n", injectedRegExpText())
    }

    fun testPcreIsNotReported() = assertProblems(
        expected = false,
        listOf(
            """~r"%{(\w+)}"""" , "~r/a{/", "~r/a{,3}/", "~r/expected {name, value}/", """~r"invalid quoted expression: {1, 2, 3}"""",
            "~r/should be an atom or an {atom, 0} tuple/", "~r/\\101/", "~r/\\0/", "~r/[[:space:]]/u", "~r/[[:^space:]]/", "~r/[[:word:]]/",
            "~r/\\p{^L}/u", "~r/\\x9/", "~r/(a)\\g{1}/", "~r/(a)\\g{-1}/", "~r/(a)\\g1/", "~r/(a)(?1)/", "~r/(a)(?-1)/",
            "~r/(?(DEFINE)(?<d>a))(?&d)/", "~r/[a[b]/", "~r/\\12/", "~r/[\\1\\2]/", "~r/(a)\\1/",
        )
    )

    fun testASigilThatIsOnlyAnInterpolationIsNotInjected() {
        enableRegExpInspections()
        val wrong = listOf("~r/#{Regex.escape(\"(\")}/", "~r/#{y}/x").mapIndexedNotNull { index, sigil ->
            myFixture.configureByText("n$index.ex", "x = $sigil\n")
            val injected = injectedTexts()
            val shown = problems()
            if (injected.isEmpty() && shown.isEmpty()) null else "$sigil is filled with $injected and shows $shown"
        }

        assertTrue("Expected nothing injected:\n${wrong.joinToString("\n")}", wrong.isEmpty())
    }

    fun testASigilWithTextIsInjected() {
        val wrong = listOf("~r/a#{y}/" to "ainterpolation0", "~L\"<p></p>\"" to "<p></p>").mapIndexedNotNull { index, (sigil, text) ->
            myFixture.configureByText("w$index.ex", "x = $sigil\n")
            val injected = injectedTexts()
            if (injected == listOf(text)) null else "$sigil is filled with $injected"
        }

        assertTrue("Expected the sigil's text:\n${wrong.joinToString("\n")}", wrong.isEmpty())
    }

    fun testWhatPcreRefusesIsReported() = assertProblems(expected = true, REFUSED)

    fun testExtendedModifier() = assertProblems(
        expected = false,
        listOf("~r/a  b # c (/x", "~r/a  b/ix", "~r/a[ ]b/x", "~r\"\"\"\na  b # c (\nd\n\"\"\"x", "~r/%{(\\w+)}  a/x", "~r/#{y}  a # (/x")
    )

    fun testWhatPcreRefusesIsReportedWithTheExtendedModifier() =
        assertProblems(expected = true, listOf("~r/a # b\n (/x") + REFUSED.map { it + "x" })

    fun testWithoutTheExtendedModifier() = assertProblems(expected = true, listOf("~r/a  b/", "~r/a  b/i", "~r\"\"\"\na  b # c (\nd\n\"\"\""))

    fun testTypingAndDeletingTheExtendedModifier() {
        enableRegExpInspections()
        val wrong = listOf("~r/a  b # c (/", "~r/a  b # c (/i", "~r/#{y}  a # (/", "~r\"\"\"\na  b # c (\nd\n\"\"\"").mapIndexedNotNull { index, sigil ->
            myFixture.configureByText("t$index.ex", "y = 1\nx = $sigil<caret>\n")
            val shown = mutableListOf(problems())
            repeat(2) {
                myFixture.type('x')
                shown += problems()
                myFixture.performEditorAction(IdeActions.ACTION_EDITOR_BACKSPACE)
                shown += problems()
            }
            if (shown.map { it.isNotEmpty() } == listOf(true, false, true, false, true)) null else "$sigil shows $shown"
        }

        assertTrue("Opened, then `x` typed and deleted twice:\n${wrong.joinToString("\n")}", wrong.isEmpty())
    }

    /** `\"""` is three quotes in the regex, each at its own place in the source. */
    fun testAnEscapedTerminatorInAHeredocClass() {
        enableRegExpInspections()
        val source = "x = ~r\"\"\"\n[\\\"\"\"]\n\"\"\"\n"
        myFixture.configureByText("t.ex", source)

        val duplicates = myFixture.doHighlighting(HighlightSeverity.WARNING)
            .filter { it.description.startsWith("Duplicate character") }
            .map { it.startOffset }

        val quotes = source.indexOf('[') + 2
        assertEquals("the second and third quotes", listOf(quotes + 1, quotes + 2), duplicates.sorted())

        // Outside a class they are three quotes like any other
        assertProblems(expected = false, listOf("~r\"\"\"\na\\\"\"\"b\n\"\"\""))
    }

    fun testARegexWithNoInterpolationKeepsItsErrors() {
        val failures = listOf("~r/[a/", "~r/a(/", "~r/a{3,2}/", "~r\"\"\"\n[^a\n\"\"\"").mapIndexedNotNull { index, sigil ->
            myFixture.configureByText("k$index.ex", "x = $sigil\n")

            "$sigil shows no error".takeIf { errors().isEmpty() }
        }

        assertEmpty(failures.joinToString("\n"), failures)
    }

    /**
     * No error shows that the regex may not have: the platform reads a word for each interpolation, and where one can't
     * stand for it the errors are hidden. No warning shows either: inspections don't run on such a regex.
     */
    fun testNoProblemBesideAnInterpolation() {
        val regexes = listOf(
            "foo #{x} bar", "(?:a|#{x})", "(?:#{x})", "(?:#{x})?", "(#{x})", "a|b#{x}", "#{x}|a", "#{x}|#{y}", "foo#{x}|foo#{y}",
            "(a|#{x})", "(a#{x}|a)", "[#{x}]", "[^#{x}]", "[#{x}]+", "[.#{x}]", "[a\\-#{x}]", "[#{x}a]", "[#{x}#{y}]", "[a-#{x}]",
            "[#{x}-a]", "[#{x}-z]", "[#{x}-#{y}]", "[a#{x}-z]", "[#{a}-#{b}#{c}-#{d}#{e}-#{f}#{g}-#{h}#{i}-z]", "[\\w#{x}a]#{x}",
            "[\\\\#{x}]", "[[a]#{x}]", "[a[#{x}]]", "[#{x}\\s]", "[]#{x}]", "[^]#{x}]", "a{1,#{n}}", "a{#{n}}", "a{#{n},}",
            "a{#{n},#{m}}", "a{#{n},5}", "a{#{n},1}", "a{0,#{n}}", "a{1,#{n}}b", ".{#{n}}", "[ab]{#{n}}", "(ab){#{n}}", "a\\{#{n}}",
            "a{ #{n}}", "{#{x}}", "a|{#{x}}", "^{#{x}}", "({#{x}})", "(?:{#{x}})", "%{#{x}}", "(#{x})*", "(#{x})+", "^#{a}$", "(#{a})\\1", "#{a}\\1", "((a)#{x})", "#{x}+",
            "#{x}*", "#{x}?", "#{x}{2}", "^[#{x}]+\\z", "\\x#{n}", "\\x{#{n}}", "\\p{#{c}}", "\\P{#{c}}", "\\p#{c}",
            "\\\\#{m}", "\\\\x#{n}", "\\k<#{n}>", "\\k'#{n}'", "\\g{#{n}}", "(?<#{n}>a)", "(?'#{n}'a)",
            "(?<#{n}>a)|(?<#{m}>b)", "(?P<#{n}>a)", "(?<n>a)\\k<#{n}>", "(?#{flags})a", "(?#{flags}:a)", "(?i)#{x}", "(?=#{x})",
            "(?!#{x}).", "(?<=#{x})a", ".*#{x}.*", "#{x}.*?#{y}", "\\b#{x}\\b", "\\s+#{x}\\s+", "\\/#{x}\\/#{y}", "a|a#{x}",
            "a#{x}|a#{x}", "#{x}{#{n}}", "^(#{a}|#{b})$", "(#{a}|b|#{c})",
            // What the grammar wants inside a class, braces, an escape or a verb, only the running code knows
            "[a-#{x}-z]", "[a-#{x}-]", "[\\x{4E00}-\\x{#{hi}}]", "[a-\\x{#{hi}}]", "[\\x{#{lo}}-9]", "[[:#{class}:]]",
            "[[:^#{c}:]]", "a{1000,#{n}}", "\\x{4#{d}}", "\\p{L#{c}}", "\\u#{h}", "\\N{U+#{h}}", "\\o{#{n}}",
            "(a)\\g#{n}", "(a)\\g{-#{n}}", "(a)\\g-#{n}", "(?(#{n})a|b)", "(?&#{name})", "(?P>#{name})", "(*#{verb})a",
            "\\Q#{x}\\E",
            // A `[` in a class opens none
            "[[](?<#{n}>a)", "[^[](?<#{n}>a)", "[^[](?#{flags})a",
            // The platform would warn about each of these
            "foo  bar#{x}", "(foo  bar)#{x}", "(?:a|b)#{x}", "(a|b)#{x}", "(?:ab)#{x}", "[a#{x}a]", "[a]#{x}",
            "a{0,1}#{n}", "a#{x}{0,1}", "foo\\-bar#{x}", "foo\\.bar#{x}\\-", "(foo\\-bar  z)#{x}", "^#{a}^b",
            // and, where an element that starts on a placeholder holds the warning, would log an internal error
            "x#{a}b  c", "(#{a}b  c)", "a|#{a}  c", "#{a}b#{c}d  e",
        )
        val sigils = regexes.map { "~r/$it/" } +
            listOf("(?: #{x} | b )", "a  b # c #{x}", "  #{x}  # comment", "[#{x}]  # \\w", "a  #{x}", "a # [\n(?<#{n}>b)").map { "~r/$it/x" } +
            // The sigil's `\]` is a `]` in the regex, which ends the class
            listOf("~r[[a\\](?<#{n}>b)]") +
            listOf("[#{x}]+", "a #{a}\nb  c", "a #{a} d\nb  c", "a #{a}\nb #{d}\ne  c").map { "~r\"\"\"\n$it\n\"\"\"" }

        assertProblems(expected = false, sigils)
    }

    fun testATrueErrorBesideAnInterpolationShows() {
        val wrong = listOf(
            "~r/#{a}\\1[/", "~r/#{a}(b/", "~r/#{a}\\1[z-a]/", "~r/#{a}{3,2}/", "~r/\\1\\p{Nope}#{a}/",
            // After these an interpolation is a part of its own
            "~r/\\b#{x}(/", "~r/\\d#{x}(/", "~r/[a]#{x}(/", "~r/[{]#{x}(/", "~r/[^{]+#{x}(/", "~r/[(*]#{x}(/",
            "~r\"\"\"\n(a)\\1\n#{x}(\n\"\"\"",
        ).mapIndexedNotNull { index, sigil ->
            myFixture.configureByText("t$index.ex", "x = $sigil\n")
            val shown = errors()

            "$sigil shows $shown".takeIf { shown.size != 1 || "reference" in shown.single() }
        }

        assertTrue("One error, on no reference:\n${wrong.joinToString("\n")}", wrong.isEmpty())
    }

    /** The regex annotator's warnings are no inspection's. This one is true whatever the value. */
    fun testAnAnnotatorWarningBesideAnInterpolation() {
        myFixture.configureByText("t.ex", "x = ~r/((#{x}))/\n")

        assertEquals(listOf("Redundant group nesting", "Redundant group nesting"), problems())
    }

    /** Whether the inspections run is asked anew, as the platform updates the injected file it has. */
    fun testWarningsFollowAnInterpolationThatIsTypedAndDeleted() {
        enableRegExpInspections()
        val plain = "x = ~r/a  b/\n"
        val interpolated = "x = ~r/a  b#{y}/\n"
        fun problemsAfter(text: String): Int {
            WriteCommandAction.runWriteCommandAction(project) { myFixture.editor.document.setText(text) }
            PsiDocumentManager.getInstance(project).commitAllDocuments()

            return problems().size
        }

        val shown = listOf(plain to interpolated, interpolated to plain).mapIndexed { index, (first, second) ->
            myFixture.configureByText("i$index.ex", first)
            listOf(problems().size, problemsAfter(second), problemsAfter(first))
        }

        assertEquals("plain first, then interpolated first", listOf(listOf(1, 0, 1), listOf(0, 1, 0)), shown)
    }

    fun testErrorsReturnWhenTheInterpolationIsDeleted() {
        myFixture.configureByText("t.ex", "x = ~r/\\1#{x}<caret>/\n")
        assertEmpty("With the interpolation", errors())

        repeat("#{x}".length) { myFixture.type('\b') }

        assertNotEmpty(errors())
    }

    /** A documentation code block's host is a sigil under `~S`. */
    fun testADocumentationCodeBlockKeepsItsErrors() {
        val failures = listOf("", "~S").mapIndexedNotNull { index, sigil ->
            myFixture.configureByText(
                "d$index.ex",
                "defmodule D$index do\n  @doc $sigil\"\"\"\n      @type t :: \"a\"\n  \"\"\"\n  def a, do: 1\nend\n",
            )
            val shown = errors()

            "@doc $sigil\"\"\" shows $shown".takeIf { "Char Lists and Strings aren't allowed in types" !in shown }
        }

        assertEmpty(failures.joinToString("\n"), failures)
    }

    fun testPcreForms() {
        val forms = listOf(
            "\\p{Latin}", "\\p{Greek}+", "\\P{Latin}", "\\p{old italic}", "\\p{XID_Start}\\p{XID_Continue}*",
            "\\p{Script=Latin}", "\\p{sc:Latn}", "\\p{bc=L}", "\\p{Xan}", "\\p{Any}", "\\p{Alphabetic}", "\\p{L&}", "\\p{^L&}",
            "[[:alpha:]\\p{L&}]",
        ).map { "~r/$it/u" } + listOf(
            "(*ANYCRLF)a", "(*UTF)a|b", "(*UTF)(*UCP)(*CRLF)a", "(*LIMIT_MATCH=10)a",
            "a(*SKIP)(*FAIL)|b", "\\((*FAIL)", "a(*F)", "(*ACCEPT)a", "a(*ACCEPT)?", "a(*COMMIT:x)b", "a(*MARK:x)b", "a(*:x)b",
            "((*FAIL))", "(?<=(*FAIL))a", " (*FAIL) | b",
            "\\N", "(?#x)\\N", "\\N{2}", "\\N+\\N{2,3}", "a|\\N", "$\\N", "(?<=\\N)a",
            "(a)\\g-1", "(?<n>a)\\g{n}", "(?<n>a)\\k{n}",
            "a(?R)?b", "a(?0)?b", "((?R))|a",
            "[(*FAIL)]", "\\\\p{Nope}", "\\Q\\N(?R)(*FAIL)\\E",
        ).map { "~r/$it/" }

        assertNoErrors(forms + forms.map { it + "x" })
    }

    /** `\1` ahead of its group and a property in a class raise no error. */
    fun testAForwardReferenceAndAPropertyInAClass() =
        assertNoErrors(listOf("~r/\\1(a)/", "~r/\\1(a)/x", "~r/[\\p{L&}]/", "~r/[\\p{L&}]/x"))

    fun testPropertyNames() {
        fun read(file: String) = checkNotNull(javaClass.getResource("/org/elixir_lang/injection/$file"))
            .readText()
            .lines()
            .filter { it.isNotEmpty() }
        val scripts = read("pcre-script-names.txt")
        val names = scripts + read("pcre-property-names.txt")
        assertEquals(510, names.size)
        val properties = names + scripts.map { "sc=$it" } + scripts.map { "scx:$it" }
        val sigils = properties.map { "~r/\\p{$it}/u" }.let { plain -> plain + plain.map { it + "x" } }
        myFixture.configureByText("names.ex", sigils.withIndex().joinToString("") { (index, sigil) -> "x$index = $sigil\n" })

        val wrong = myFixture.doHighlighting(HighlightSeverity.ERROR)
            .map { sigils[myFixture.editor.document.getLineNumber(it.startOffset)] to it.description }

        assertEmpty(wrong.joinToString("\n"), wrong)
    }

    private fun assertNoErrors(sigils: List<String>) {
        enableRegExpInspections()
        val wrong = sigils.mapIndexedNotNull { index, sigil ->
            myFixture.configureByText("e$index.ex", "x = $sigil\n")
            val shown = errors()

            "$sigil shows $shown".takeIf { shown.isNotEmpty() }
        }

        assertEmpty(wrong.joinToString("\n"), wrong)
    }

    private fun errors(): List<String> = myFixture.doHighlighting(HighlightSeverity.ERROR).map { it.description }

    fun testRegExpInjectedByHand() {
        InjectedLanguageManager.getInstance(project).registerMultiHostInjector(object : MultiHostInjector {
            override fun getLanguagesToInject(registrar: MultiHostRegistrar, context: PsiElement) {
                val body = (context as? SigilLine)?.takeIf { it.sigilName() == "s" }?.body ?: return
                registrar.startInjecting(RegExpLanguage.INSTANCE)
                    .addPlace(null, null, context as PsiLanguageInjectionHost, body.textRangeInParent).doneInjecting()
            }

            override fun elementsToInjectIn() = listOf(SigilLine::class.java)
        }, testRootDisposable)

        assertProblems(expected = false, listOf("~s/%{(a+)}/"))
        assertProblems(expected = true, listOf("~s/a(/"))
    }

    private fun assertProblems(expected: Boolean, sigils: List<String>) {
        enableRegExpInspections()
        val wrong = sigils.mapIndexedNotNull { index, sigil ->
            myFixture.configureByText("s$index.ex", "x = $sigil\n")
            val shown = problems()
            if (shown.isNotEmpty() == expected) null else "$sigil shows $shown"
        }

        assertTrue("Expected ${if (expected) "a" else "no"} problem:\n${wrong.joinToString("\n")}", wrong.isEmpty())
    }

    private fun enableRegExpInspections() {
        val tools = LocalInspectionEP.LOCAL_INSPECTION.extensionList
            .filter { it.enabledByDefault && it.language == "RegExp" }
            .map { it.instantiateTool() }
        myFixture.enableInspections(*tools.toTypedArray())
    }

    private fun problems(): List<String> = problemHighlights().mapNotNull { it.description }

    private fun injectedTexts(): List<String> =
        InjectedLanguageManager.getInstance(project)
            .getInjectedPsiFiles(sigilHost(myFixture.file))
            .orEmpty()
            .map { it.first.text }
            .distinct()

    private fun injectedRegExpText(): String {
        return InjectedLanguageManager.getInstance(project)
            .getInjectedPsiFiles(sigilHost(myFixture.file))
            .orEmpty()
            .map { it.first }
            .distinct()
            .filter { it.language.isKindOf(RegExpLanguage.INSTANCE) }
            .joinToString("") { it.text }
    }

    private fun assertNoProblemHighlights(text: String, expectInjection: Boolean = true) {
        val file = myFixture.configureByText("test.ex", text)
        if (expectInjection) {
            assertRegexInjectionPresent(file)
        }
        val problemHighlights = problemHighlights()
        assertTrue(
            "Unexpected highlights: ${formatHighlights(problemHighlights)}",
            problemHighlights.isEmpty()
        )
    }

    private fun assertGotoDeclarationAtCaret() {
        // Ctrl+Click chooses "go to declaration" (a single unambiguous target), not "show usages".
        myFixture.assertGotoDeclarationChosenAtCaret()

        // Perform the real navigation and assert WHERE it landed: the payload_type *declaration*
        // (the first occurrence in the file), not merely that some target existed.
        val destination = myFixture.gotoDeclarationDestinationAtCaret()
        assertNotNull("Go To Declaration produced no destination element", destination)
        assertEquals("payload_type", destination!!.text)
        assertEquals(
            "Go To Declaration must land on the payload_type declaration",
            myFixture.file.text.indexOf("payload_type"),
            destination.textRange.startOffset
        )
    }

    private fun assertInterpolationCompletionOffersInScopeVariables() {
        val strings = myFixture.completionStringsAtCaret()
        assertNotNull("Completion not shown inside interpolation", strings)
        assertTrue("Expected 'payload_type' offered inside interpolation, got: $strings", strings!!.contains("payload_type"))
        assertTrue("Expected 'payload_name' offered inside interpolation, got: $strings", strings.contains("payload_name"))
    }

    private fun assertRegexInjectionPresent(file: PsiFile) {
        val injected = InjectedLanguageManager.getInstance(project).getInjectedPsiFiles(sigilHost(file)).orEmpty()
        assertTrue(
            "Expected RegExp injection in sigil",
            injected.any { it.first.language.isKindOf(RegExpLanguage.INSTANCE) }
        )
    }

    private fun sigilHost(file: PsiFile): PsiElement =
        checkNotNull(
            PsiTreeUtil.findChildOfType(file, SigilLine::class.java)
                ?: PsiTreeUtil.findChildOfType(file, SigilHeredocLiteral::class.java)
        ) { "Sigil host not found in test file" }

    private fun problemHighlights(): List<HighlightInfo> {
        val minimumSeverity = HighlightSeverity.WEAK_WARNING.myVal
        return myFixture.doHighlighting().filter { info ->
            info.severity.myVal >= minimumSeverity
        }
    }

    private fun formatHighlights(highlights: List<HighlightInfo>): String {
        return highlights.joinToString { info ->
            val description = info.description ?: info.severity.name
            "$description @ ${info.startOffset}-${info.endOffset}"
        }
    }

    private fun ensureSigilInjectorRegistered() {
        InjectedLanguageManager
            .getInstance(project)
            .registerMultiHostInjector(ElixirSigilInjector(), testRootDisposable)
    }

    private companion object {
        val REFUSED = listOf(
            "~r/a(/", "~r/[a-\\d]/", "~r/a{3,2}/", "~r/[]/", "~r/\\p{Foo}/u", "~r/[[:foo:]]/", "~r/a\\1/", "~r/(?:a)\\1/",
            "~r/\\p{Nope}/u", "~r/\\p{^^L}/u", "~r/(*NOPE)a/", "~r/(*F)(*NOPE)/", "~r/(*anycrlf)a/", "~r/a(*UTF)/", "~r/a(*MARK)b/",
            "~r/[\\N]/", "~r/\\2(a)/", "~r/(a)\\g-0/", "~r/(a)(b)\\g-2\\g-3/", "~r/\\g{nope}/", "~r/\\k{nope}/",
            "~r/\\p{Alnum}/u", "~r/\\p{IsLatin}/u", "~r/\\p{javaLowerCase}/u",
            "~r/\\p{sc=Lu}/u", "~r/\\p{sc:Lu}/u", "~r/\\p{Script=L}/u", "~r/\\p{scx=Alphabetic}/u", "~r/\\p{sc=Any}/u",
        )
    }
}
