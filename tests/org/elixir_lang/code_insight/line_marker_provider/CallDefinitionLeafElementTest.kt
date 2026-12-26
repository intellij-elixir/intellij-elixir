package org.elixir_lang.code_insight.line_marker_provider

import com.intellij.codeInsight.daemon.DaemonCodeAnalyzerSettings
import com.intellij.codeInsight.daemon.LineMarkerInfo
import com.intellij.openapi.editor.impl.DocumentMarkupModel
import com.intellij.openapi.editor.markup.RangeHighlighter
import com.intellij.openapi.util.TextRange
import com.intellij.psi.PsiElement
import com.intellij.psi.impl.source.tree.LeafPsiElement
import org.elixir_lang.declaration.ExpanderSettingTestCase
import org.elixir_lang.model.psi.function.addEExSource

/**
 * Verifies that Elixir `CallDefinition` line markers are anchored to **leaf** elements and
 * that `CallDefinition.getLineMarkerInfo` returns `null` for composite elements.
 *
 * See: [the SDK documentation](https://plugins.jetbrains.com/docs/intellij/line-marker-provider.html)
 *
 * The fixture is extracted from Elixir 1.11.3 `kernel.ex` which contains multiple `@doc`, `@spec`,
 * and `def` blocks that trigger `CallDefinition`'s method-separator logic.
 *
 * These tests verify that the leaf-element dispatch inversion is correctly implemented.
 */
class CallDefinitionLeafElementTest : ExpanderSettingTestCase() {

    override fun getTestDataPath(): String =
        "testData/org/elixir_lang/code_insight/line_marker_provider/call_definition"

    override fun setUp() {
        super.setUp()
        // Method separators must be enabled for CallDefinition to produce any LineMarkerInfo
        DaemonCodeAnalyzerSettings.getInstance().SHOW_METHOD_SEPARATORS = true
    }

    override fun tearDown() {
        try {
            DaemonCodeAnalyzerSettings.getInstance().SHOW_METHOD_SEPARATORS = false
        } finally {
            super.tearDown()
        }
    }

    /**
     * Verifies that every line marker the daemon registers for `CallDefinition` is anchored to a leaf.
     *
     * The platform logs `Performance warning: LineMarker is supposed to be registered for leaf
     * elements only` when a non-leaf element is used. This test fails if any marker is anchored
     * to a composite element, whose range is wider than that of the leaf at its start.
     */
    fun testAllLineMarkersAnchoredToLeafElements() {
        myFixture.configureByFile("leaf_element_contract.ex")

        val markers = lineMarkers()

        // We expect at least some separators for the multiple def groups
        assertTrue(
            "Expected at least one method separator line marker, but got none. " +
                "Is SHOW_METHOD_SEPARATORS enabled?",
            markers.isNotEmpty()
        )

        val nonLeafMarkers = markers.filter { marker ->
            myFixture.file.findElementAt(marker.startOffset)?.textRange != TextRange(marker.startOffset, marker.endOffset)
        }

        assertTrue(
            "Found ${nonLeafMarkers.size} line marker(s) anchored to non-leaf elements. " +
                "Ranges: ${nonLeafMarkers.map { TextRange(it.startOffset, it.endOffset) }}. " +
                "All markers must be anchored to leaf (terminal) PSI elements per the " +
                "LineMarkerProvider contract.",
            nonLeafMarkers.isEmpty()
        )
    }

    /**
     * Verifies that [CallDefinition.getLineMarkerInfo] returns `null` when called with a
     * composite (non-leaf) element.
     *
     * The `LineMarkerProvider` contract states that the provider should only return marker info
     * when called with a leaf element. When the platform delivers a composite element, the
     * provider must return `null`.
     */
    fun testGetLineMarkerInfoReturnsNullForCompositeElements() {
        myFixture.configureByFile("leaf_element_contract.ex")

        val provider = CallDefinition()
        val psiFile = myFixture.file

        // Collect all composite (non-leaf) elements in the file
        val compositeElements = mutableListOf<PsiElement>()
        fun collect(element: PsiElement) {
            if (element.firstChild != null) { // composite
                compositeElements.add(element)
            }
            element.children.forEach(::collect)
        }
        collect(psiFile)

        assertTrue("Expected composite elements in fixture", compositeElements.isNotEmpty())

        val violating = compositeElements.filter { element ->
            provider.getLineMarkerInfo(element) != null
        }

        assertTrue(
            "CallDefinition.getLineMarkerInfo returned non-null for ${violating.size} composite " +
                "element(s): ${violating.take(5).map { formatElement(it) }}. " +
                "The provider must return null for non-leaf elements.",
            violating.isEmpty()
        )
    }

    /**
     * Verifies that `CallDefinition` still produces method separators when given leaf elements.
     * This guards against the fix breaking the separator functionality.
     */
    fun testMethodSeparatorsStillProducedFromLeafElements() {
        myFixture.configureByFile("leaf_element_contract.ex")

        val provider = CallDefinition()
        val psiFile = myFixture.file

        // Collect all leaf elements using firstChild/nextSibling traversal
        // (PsiElement.children may not include LeafPsiElement tokens)
        val leafElements = mutableListOf<PsiElement>()
        fun collect(element: PsiElement) {
            if (element.firstChild == null) { // leaf
                leafElements.add(element)
            } else {
                var child: PsiElement? = element.firstChild
                while (child != null) {
                    collect(child)
                    child = child.nextSibling
                }
            }
        }
        collect(psiFile)

        val markersFromLeaves = leafElements.mapNotNull { leaf ->
            provider.getLineMarkerInfo(leaf)
        }

        assertTrue(
            "Expected at least one method separator from leaf elements in the fixture, but got none. " +
                "The leaf-element dispatch must still find enclosing Call/AtUnqualifiedNoParenthesesCall " +
                "ancestors and produce separators.",
            markersFromLeaves.isNotEmpty()
        )

        // All markers produced should be anchored at leaves
        markersFromLeaves.forEach { marker ->
            val element = marker.element
            assertNotNull("LineMarkerInfo.element is null", element)
            assertTrue(
                "LineMarkerInfo anchored at non-leaf: ${formatElement(element!!)}",
                element is LeafPsiElement || element.firstChild == null
            )
        }
    }

    private fun formatElement(element: PsiElement): String =
        "${element.node.elementType} (${element.javaClass.simpleName}) text='${element.text.take(30)}'"

    /** `@ doc` and `@ spec` are the attributes `@doc` and `@spec`, so they group with their definition as those do. */
    fun testSpaceAfterAtGroupsDocAndSpecWithTheirDefinition() {
        val definitions = "def a, do: 1\n\n%s\n%s\ndef b, do: 2\n\n%s\ndef c, do: 3\n"

        val plain = markerLines(definitions.format("@doc \"b\"", "@spec b() :: integer", "@doc \"c\""))

        assertTrue("the unspaced definitions get no separator, so this test checks nothing", plain.isNotEmpty())
        assertEquals(plain, markerLines(definitions.format("@ doc \"b\"", "@ spec b() :: integer", "@ doc \"c\"")))
    }

    /** As `Base`'s `defp unquote(name)(..., acc)` clauses (Elixir v1.20.4 `base.ex:447-485`): one separator above them, as written. */
    fun testClausesOfAnUnquotedNameShareOneSeparator() {
        val lines = markerLines(
            "for base <- [:upper, :lower] do\n" +
                "  name = :\"encode16#{base}\"\n" +
                "\n" +
                "  defp unquote(name)(byte), do: byte\n" +
                "\n" +
                "  defp unquote(name)(<<c1, rest::binary>>, acc), do: unquote(name)(rest, <<acc::binary, c1>>)\n" +
                "\n" +
                "  defp unquote(name)(<<>>, acc), do: acc\n" +
                "end\n"
        )

        assertEquals(listOf(4, 6), lines)
    }

    /** A `@spec` of an unquoted name groups with its definition, as `IO.ANSI`'s `defsequence` (Elixir v1.20.4 `io/ansi.ex:114-115`). */
    fun testSpecOfAnUnquotedNameGroupsWithItsDefinition() {
        val lines = markerLines(
            "defsequence = fn name, code, terminator ->\n" +
                "  sequence = if terminator, do: \"\\e[#{code}#{terminator}\", else: code\n" +
                "\n" +
                "  @spec unquote(name)() :: String.t()\n" +
                "  def unquote(name)() do\n" +
                "    unquote(sequence)\n" +
                "  end\n" +
                "\n" +
                "  defp format_sequence(unquote(name)) do\n" +
                "    unquote(sequence)\n" +
                "  end\n" +
                "end\n"
        )

        assertEquals(listOf(4, 9), lines)
    }

    /** Which function a `@spec` is of can't be told from its arity alone, as below `IO.ANSI.enabled?/0`. */
    fun testASpecWhoseNameIsUnquotedHasASeparatorBelowAnotherDefinition() =
        assertMarkerLines(
            "def enabled?, do: true\n\n@spec unquote(name)() :: String.t()\ndef unquote(name)(), do: \"\"\n" to listOf(1, 3),
            "def enabled?, do: true\n\n@spec unquote(spec)\ndef unquote(name)(), do: \"\"\n" to listOf(1, 3)
        )

    /** A `@spec` is the function's it names, so one of another function's isn't grouped with the clause beneath it. */
    fun testASpecOfAnotherFunctionIsNotGroupedWithTheClauseBeneathIt() {
        assertEquals(listOf(1, 2), markerLines("@spec g(integer) :: integer\ndef f(x), do: x\n"))
    }

    fun testASpecOfAnotherFunctionIsNotGroupedWithTheDocBeneathIt() {
        assertEquals(listOf(1, 2), markerLines("@spec g(integer) :: integer\n@doc \"F.\"\ndef f(x), do: x\n"))
    }

    /** `f/1` is an arity the bodiless head's default gives, which the clause beneath the `@spec` doesn't write. */
    fun testASpecAtAnArityAnotherClausesDefaultsGiveIsGroupedWithTheClauseBeneathIt() {
        assertEquals(listOf(1), markerLines("def f(a, b \\\\ 1)\n\n@spec f(integer) :: integer\ndef f(a, b), do: a + b\n"))
    }

    fun testASpecAtAnArityAnotherClausesDefaultsGiveIsGroupedWithTheDocBeneathIt() {
        assertEquals(listOf(1), markerLines("def f(a, b \\\\ 1)\n\n@spec f(integer) :: integer\n@doc \"F.\"\ndef f(a, b), do: a + b\n"))
    }

    /** Nothing says which function a computed name is, so a `@spec` directly above one is taken for its. */
    fun testASpecAboveAComputedNameIsGroupedWithIt() {
        assertEquals(listOf(2), markerLines("for name <- [:g] do\n  @spec g(integer) :: integer\n  def unquote(name)(x), do: x\nend\n"))
    }

    /** Whatever function a computed name is, a `@spec` at an arity it doesn't take isn't its. */
    fun testASpecAtAnotherArityAboveAComputedNameIsNotGroupedWithIt() {
        assertEquals(
            listOf(2, 3),
            markerLines("for name <- [:f] do\n  @spec f(integer, integer) :: integer\n  def unquote(name)(x), do: x\nend\n")
        )
    }

    fun testASpecAtAnotherArityAndADocAboveAComputedNameAreNotGrouped() {
        assertEquals(
            listOf(2, 3),
            markerLines("for name <- [:f] do\n  @spec f(integer, integer) :: integer\n  @doc \"F.\"\n  def unquote(name)(x), do: x\nend\n")
        )
    }

    fun testASpecAtAnotherArityAndADocAboveADelegationOfAComputedNameAreNotGrouped() {
        assertEquals(
            listOf(2, 3),
            markerLines("for name <- [:f] do\n  @spec f(integer, integer) :: integer\n  @doc \"F.\"\n  defdelegate unquote(name)(x), to: Other\nend\n")
        )
    }

    fun testASpecAboveAComputedNameWithDefaultsOrSplicedArgumentsIsGroupedWithIt() {
        assertEquals(listOf(2), markerLines("for name <- [:f] do\n  @spec f(integer, integer) :: integer\n  def unquote(name)(x, y \\\\ 1, z \\\\ 2), do: x + y + z\nend\n"))
        assertEquals(listOf(2), markerLines("for name <- [:f] do\n  @spec f(integer, integer) :: integer\n  def unquote(name)(unquote_splicing(args)), do: 1\nend\n"))
    }

    /** Whatever function a `@spec`'s computed name is, a definition that doesn't take its arity isn't it. */
    fun testASpecOfAComputedNameAtAnotherArityIsNotGroupedWithTheClauseBeneathIt() {
        val spec = "for name <- [:f] do\n  @spec unquote(name)(integer, integer) :: integer\n"

        assertEquals(listOf(2, 3), markerLines("$spec  def unquote(name)(x), do: x\nend\n"))
        assertEquals(listOf(2, 3), markerLines("$spec  def f(x), do: x\nend\n"))
    }

    fun testASpecOfAComputedNameAtAnotherArityIsNotGroupedWithTheDocBeneathIt() {
        assertEquals(
            listOf(2, 3),
            markerLines("for name <- [:f] do\n  @spec unquote(name)(integer, integer) :: integer\n  @doc \"F.\"\n  def unquote(name)(x), do: x\nend\n")
        )
    }

    fun testASpecOfAComputedNameIsGroupedWithADefinitionThatTakesItsArity() {
        val spec = "for name <- [:f] do\n  @spec unquote(name)(integer, integer) :: integer\n"

        assertEquals(listOf(2), markerLines("$spec  def f(x, y), do: x + y\nend\n"))
        assertEquals(listOf(2), markerLines("$spec  def unquote(name)(x, y \\\\ 1), do: x + y\nend\n"))
        assertEquals(listOf(2), markerLines("$spec  def unquote(name)(unquote_splicing(args)), do: 1\nend\n"))
    }

    /** `unquote(head)` holds the parameters too, so the arity isn't known: Elixir takes no `def unquote(:f)`. */
    fun testASpecIsGroupedWithADefinitionWhoseWholeHeadIsComputed() {
        val definition = "def unquote(head), do: 1\n"

        assertEquals(listOf(1), markerLines("@spec f(integer) :: integer\n$definition"))
        assertEquals(listOf(1), markerLines("@doc \"F.\"\n@spec f(integer) :: integer\n$definition"))
        assertEquals(listOf(1), markerLines("@spec f(integer) :: integer\n@doc \"F.\"\n$definition"))
        assertEquals(listOf(1), markerLines("@doc \"F.\"\n@spec f(integer) :: integer\ndefdelegate unquote(head), to: T\n"))
    }

    /** As it is before its `::` is typed. */
    fun testASpecWithNoReturnTypeIsNotGroupedWithAnotherFunction() {
        assertEquals(listOf(1, 2), markerLines("@spec f(integer)\ndef g(x), do: x\n"))
        assertEquals(listOf(1), markerLines("@spec g(integer)\ndef g(x), do: x\n"))
        assertEquals(listOf(1, 2), markerLines("@spec f(integer)\n@spec g(integer) :: integer\ndef g(x), do: x\n"))
    }

    /** Whichever function a computed name is, both `@spec`s specify the one beneath them that takes their arity. */
    fun testTwoSpecsOneOfAComputedNameAreGroupedAboveTheFunctionBothSpecify() {
        val computed = "  @spec unquote(name)(integer) :: integer\n"
        val named = "  @spec f(atom) :: atom\n"

        for (specs in listOf(computed + named, named + computed, computed + computed)) {
            assertEquals(specs, listOf(2), markerLines("for name <- [:f] do\n$specs  def f(x), do: x\nend\n"))
        }
    }

    fun testTwoSpecsAreNotGroupedWhereOneIsOfAnotherFunction() {
        assertEquals(listOf(1, 2), markerLines("@spec f(integer) :: integer\n@spec g(integer) :: integer\ndef g(x), do: x\n"))
        assertEquals(
            listOf(2, 3),
            markerLines("for name <- [:f] do\n  @spec unquote(name)(atom, atom) :: atom\n  @spec f(atom) :: atom\n  def f(x), do: x\nend\n")
        )
    }

    fun testTwoSpecsAtAritiesTheDefinitionsDefaultsGiveAreGrouped() {
        assertEquals(listOf(1), markerLines("@spec f(integer) :: integer\n@spec f(integer, integer) :: integer\ndef f(a, b \\\\ 1), do: a + b\n"))
    }

    /** `f`'s defaults give both arities, whatever is defined between them, and wherever `f` is. */
    fun testTwoSpecsAtAritiesAFunctionsDefaultsGiveAreGroupedAwayFromIt() {
        val specs = "@spec f(integer) :: integer\n@spec f(integer, integer) :: integer\n"

        assertEquals(listOf(1, 3, 5), markerLines("${specs}def g(x), do: x\n\ndef f(a, b \\\\ 1), do: a + b\n"))
        assertEquals(listOf(1, 5), markerLines("def f(a, b \\\\ 1), do: a + b\n\n${specs}def g(x), do: x\n"))
    }

    fun testTwoSpecsOfDifferentNamesAreNotGroupedAboveAComputedName() {
        val specs = "@spec f(integer) :: integer\n@spec g(integer) :: integer\n"

        assertEquals(listOf(1, 2), markerLines("${specs}def unquote(name)(x), do: x\n"))
        assertEquals(listOf(1, 2, 4), markerLines("${specs}def unquote(name)(x), do: x\ndef g(x), do: x\n"))
    }

    /** Which function `unquote(name)` defines isn't known, so `f`'s own definition decides, wherever it is. */
    fun testAComputedNameDoesNotSeparateTwoSpecsOfOneName() {
        val specs = "@spec f(integer) :: integer\n@spec f(integer, integer) :: integer\n"
        val computed = "def unquote(name)(x), do: x\n"
        val both = "def f(a, b \\\\ 1), do: a + b\n"

        assertEquals(listOf(1, 3, 4), markerLines(specs + computed + both))
        assertEquals(listOf(1, 4), markerLines(both + specs + computed))
        assertEquals(listOf(1, 3), markerLines(specs + computed))
        assertEquals(listOf(1, 2, 3, 4, 5), markerLines("$specs${computed}def f(a), do: f(a, 1)\ndef f(a, b), do: a + b\n"))
    }

    fun testTwoSpecsOfOneNameAreNotGroupedWhereEachIsOfItsOwnFunction() {
        val specs = "@spec f(integer) :: integer\n@spec f(integer, integer) :: integer\n"

        assertEquals(listOf(1, 2, 3, 5), markerLines("${specs}def f(a), do: f(a, 1)\n\ndef f(a, b), do: a + b\n"))
        assertEquals(listOf(1, 2, 3, 5, 7), markerLines("${specs}def g(x), do: x\n\ndef f(a), do: f(a, 1)\n\ndef f(a, b), do: a + b\n"))
    }

    /** A `defdelegate` may write a list of heads, each a function of its own. */
    fun testTwoSpecsOfOneNameAreGroupedWhereOneHeadOfADelegationTakesBothArities() {
        val specs = "@spec f(integer) :: integer\n@spec f(integer, integer) :: integer\n"

        for (beneath in listOf("", "def g(), do: :ok\n")) {
            val definition = if (beneath.isEmpty()) emptyList() else listOf(3)

            assertEquals(listOf(1, 2) + definition, markerLines("$specs${beneath}defdelegate [f(x), f(x, y)], to: T\n"))
            assertEquals(listOf(1) + definition, markerLines("$specs${beneath}defdelegate [f(x, y \\\\ 1), g(x)], to: T\n"))
        }
    }

    /** An `if` may define the function, with defaults that give both arities. */
    fun testTwoSpecsOfOneNameAboveAnIfAreGrouped() {
        assertEquals(
            listOf(1, 4),
            markerLines("@spec f(integer) :: integer\n@spec f(integer, integer) :: integer\nif true do\n  def f(x, y \\\\ nil), do: x + y\nend\n")
        )
    }

    fun testTwoSpecsOfOneNameAboveAnIfAreGroupedWithTheExpanderOn() = withTheExpanderOn(::testTwoSpecsOfOneNameAboveAnIfAreGrouped)

    fun testTwoSpecsOfDifferentNamesAboveAnIfAreNotGrouped() {
        assertEquals(
            listOf(1, 2, 4),
            markerLines("@spec f(integer) :: integer\n@spec g(integer) :: integer\nif true do\n  def f(x), do: x\nend\n")
        )
    }

    fun testTwoSpecsOfOneFunctionWithNoDefinitionBeneathThemAreGrouped() {
        assertEquals(listOf(1), markerLines("@spec f(integer) :: integer\n@spec f(atom) :: atom\n"))
        assertEquals(listOf(1), markerLines("@spec f(unquote_splicing(a)) :: integer\n@spec f(unquote_splicing(b)) :: atom\n"))
    }

    fun testASpecAndDocAboveAComputedNameAreGroupedWithIt() {
        assertEquals(
            listOf(2),
            markerLines("for name <- [:g] do\n  @spec g(integer) :: integer\n  @doc \"G.\"\n  def unquote(name)(x), do: x\nend\n")
        )
    }

    /** The definition beneath the `@doc` is the delegation, not the `def` after it. */
    fun testASpecAndDocAboveADelegationAreGrouped() {
        assertEquals(listOf(1, 5), markerLines("@spec f(integer) :: integer\n@doc \"F.\"\ndefdelegate f(x), to: N\n\ndef g(x), do: x\n"))
    }

    /** The definition beneath the `@doc` is the function EEx defines, not the `def` after it. */
    fun testASpecAndDocAboveAnEExFunctionAreGrouped() {
        myFixture.addEExSource()

        assertTheSpecAndDocOfAnEExFunctionAreGrouped()
    }

    /** With the SDK's EEx, whose macro defines the function. */
    fun testASpecAndDocAboveAnEExFunctionAreGroupedWithTheExpanderOn() =
        withTheExpanderOn(::assertTheSpecAndDocOfAnEExFunctionAreGrouped)

    private fun assertTheSpecAndDocOfAnEExFunctionAreGrouped() =
        assertEquals(listOf(3, 7), markerLines(aboveAnEExFunction("@spec render(map) :: binary", "@doc \"Renders.\"")))

    /** The `@doc` is the callback's, so the `@spec` of the function after it isn't grouped with it. */
    fun testASpecIsNotGroupedWithTheDocOfACallback() {
        assertEquals(
            listOf(1, 2, 4),
            markerLines("@spec f(integer) :: integer\n@doc \"C.\"\n@callback c() :: term\ndef f(x), do: x\n")
        )
    }

    fun testASpecIsNotGroupedWithTheDocOfACallbackWithTheExpanderOn() =
        withTheExpanderOn(::testASpecIsNotGroupedWithTheDocOfACallback)

    // The same pairs with the `@doc` written first

    fun testADocIsNotGroupedWithTheSpecOfAnotherFunctionBeneathIt() {
        assertEquals(listOf(1, 2, 3), markerLines("@doc \"F.\"\n@spec g(integer) :: integer\ndef f(x), do: x\n"))
    }

    fun testADocIsNotGroupedWithTheSpecOfAnotherFunctionBeneathItWithTheExpanderOn() =
        withTheExpanderOn(::testADocIsNotGroupedWithTheSpecOfAnotherFunctionBeneathIt)

    fun testTheDocOfACallbackIsNotGroupedWithASpec() {
        assertEquals(
            listOf(1, 2, 4),
            markerLines("@doc \"C.\"\n@spec f(integer) :: integer\n@callback c() :: term\ndef f(x), do: x\n")
        )
    }

    fun testTheDocOfACallbackIsNotGroupedWithASpecWithTheExpanderOn() =
        withTheExpanderOn(::testTheDocOfACallbackIsNotGroupedWithASpec)

    fun testADocAndSpecAtAnArityAnotherClausesDefaultsGiveAreGrouped() {
        assertEquals(listOf(1, 3), markerLines("def f(a, b \\\\ 1)\n\n@doc \"F.\"\n@spec f(integer) :: integer\ndef f(a, b), do: a + b\n"))
    }

    fun testADocAndSpecAboveAComputedNameAreGroupedWithIt() {
        assertEquals(
            listOf(2),
            markerLines("for name <- [:g] do\n  @doc \"G.\"\n  @spec g(integer) :: integer\n  def unquote(name)(x), do: x\nend\n")
        )
    }

    fun testADocAndSpecAboveADelegationAreGrouped() {
        assertEquals(listOf(1, 5), markerLines("@doc \"F.\"\n@spec f(integer) :: integer\ndefdelegate f(x), to: N\n\ndef g(x), do: x\n"))
    }

    fun testADocAndSpecAboveAnEExFunctionAreGrouped() {
        myFixture.addEExSource()

        assertEquals(listOf(3, 7), markerLines(aboveAnEExFunction("@doc \"Renders.\"", "@spec render(map) :: binary")))
    }

    fun testADocAndSpecAboveAnEExFunctionAreGroupedWithTheExpanderOn() = withTheExpanderOn {
        assertEquals(listOf(3, 7), markerLines(aboveAnEExFunction("@doc \"Renders.\"", "@spec render(map) :: binary")))
    }

    /** As while the function is still to be typed. */
    fun testADocAndSpecWithNoDefinitionBeneathThemAreGrouped() {
        assertEquals(listOf(1), markerLines("@doc \"F.\"\n@spec f(integer) :: integer\n"))
    }

    /** What `defparser` defines isn't known, as in `combine`'s `parsers/base.ex`, so the `@doc` isn't taken for the next `def`'s. */
    fun testADocAndSpecAboveAnUnknownDefinerAreGrouped() {
        assertEquals(
            listOf(1, 5),
            markerLines("@doc \"Parses.\"\n@spec letter(parser) :: parser\ndefparser letter(state), do: state\n\ndefp letter_impl(state), do: state\n")
        )
    }

    fun testADocAndSpecAboveAnUnknownDefinerAreGroupedWithTheExpanderOn() =
        withTheExpanderOn(::testADocAndSpecAboveAnUnknownDefinerAreGrouped)

    fun testADocAndSpecAboveAnIfAreGrouped() {
        assertEquals(
            listOf(1, 4, 7),
            markerLines("@doc \"F.\"\n@spec f(integer) :: integer\nif true do\n  def f(x), do: x\nend\n\ndef g(x), do: x\n")
        )
    }

    fun testADocAndSpecAboveAnIfAreGroupedWithTheExpanderOn() = withTheExpanderOn(::testADocAndSpecAboveAnIfAreGrouped)

    fun testASpecAndDocWithNoDefinitionBeneathThemAreGrouped() {
        assertEquals(listOf(1), markerLines("@spec f(integer) :: integer\n@doc \"F.\"\n"))
    }

    fun testASpecAndDocAboveAnUnknownDefinerAreGrouped() {
        assertEquals(
            listOf(1, 5),
            markerLines("@spec letter(parser) :: parser\n@doc \"Parses.\"\ndefparser letter(state), do: state\n\ndefp letter_impl(state), do: state\n")
        )
    }

    fun testASpecAndDocAboveAnUnknownDefinerAreGroupedWithTheExpanderOn() =
        withTheExpanderOn(::testASpecAndDocAboveAnUnknownDefinerAreGrouped)

    fun testASpecAndDocAboveAnIfAreGrouped() {
        assertEquals(
            listOf(1, 4, 7),
            markerLines("@spec f(integer) :: integer\n@doc \"F.\"\nif true do\n  def f(x), do: x\nend\n\ndef g(x), do: x\n")
        )
    }

    fun testASpecAndDocAboveAnIfAreGroupedWithTheExpanderOn() = withTheExpanderOn(::testASpecAndDocAboveAnIfAreGrouped)

    fun testASpecAndDocWithACallBeforeTheirFunctionAreGrouped() {
        assertEquals(
            listOf(1, 4),
            markerLines("@spec f(integer) :: integer\n@doc \"F.\"\nrequire Logger\ndef f(x), do: x\n")
        )
    }

    fun testASpecAndDocWithACallBeforeTheirFunctionAreGroupedWithTheExpanderOn() =
        withTheExpanderOn(::testASpecAndDocWithACallBeforeTheirFunctionAreGrouped)

    fun testAHeadWithDefaultsAndItsClausesShareOneSeparator() {
        val clauses = "def foo(x, nil), do: x\n\ndef foo(x, y), do: {x, y}\n"

        assertMarkerLines(
            "def foo(x, y \\\\ nil)\n\n$clauses" to listOf(1),
            "@doc \"Foo.\"\n@spec foo(term, term) :: term\ndef foo(x, y \\\\ nil)\n\n$clauses" to listOf(1),
            "def foo(x, y \\\\ nil) when is_atom(x), do: y\n\n$clauses" to listOf(1),
            "for name <- [:c, :d] do\n  def unquote(name)(x, y \\\\ nil)\n\n  def unquote(name)(x, y), do: {x, y}\nend\n" to listOf(2),
            "def foo(x, y \\\\ nil)\n\n@spec foo(term, term) :: term\ndef foo(x, y), do: {x, y}\n" to listOf(1)
        )
    }

    fun testTwoAritiesOfOneNameHaveASeparatorEach() =
        assertMarkerLines(
            "def foo(x), do: x\n\ndef foo(x, y), do: {x, y}\n" to listOf(1, 3),
            "def foo(x, y \\\\ nil)\ndef foo(x, y), do: {x, y}\n\ndef foo(x, y, z), do: {x, y, z}\n" to listOf(1, 4)
        )

    fun testAnOverrideHasASeparatorOfItsOwn() =
        assertMarkerLines(
            "def f(x, y \\\\ nil), do: {x, y}\ndefoverridable f: 2\n\ndef f(x, y), do: super(x, y)\n" to listOf(1, 4),
            "def f(x), do: x\ndefoverridable f: 1\n\n@spec f(integer) :: integer\ndef f(x), do: super(x)\n" to listOf(1, 4),
            "if true do\n  def f(x), do: x\nend\ndefoverridable f: 1\n\n@spec f(integer) :: integer\ndef f(x), do: super(x)\n" to listOf(2, 6),
            "def f(x), do: x\ndefoverridable f: 1\n\n@impl true\ndef f(x), do: super(x)\n" to listOf(1, 4),
            "def f(x, y \\\\ nil)\ndefoverridable f: 1\n\ndef f(x, y), do: {x, y}\n" to listOf(1)
        )

    fun testAnAttributeInsideADefinitionsGroupHasNoSeparator() {
        val doc = "@doc \"F.\"\n"
        val spec = "@spec f(integer) :: integer\n"
        val definition = "def f(x), do: x\n"

        assertMarkerLines(
            *listOf("@impl true\n", "@deprecated \"Use g/1.\"\n", "@since \"1.2.0\"\n", "@compile {:inline, f: 1}\n")
                .flatMap { listOf(doc + it + definition, doc + it + spec + definition, spec + it + definition) }
                .map { it to listOf(1) }
                .toTypedArray(),
            "$doc@doc since: \"1.2.0\"\n$spec$definition" to listOf(1),
            "$doc@callback g(integer) :: integer\n$definition" to listOf(1, 3)
        )
    }

    fun testTheTopmostAttributeOfADefinitionHasItsSeparator() {
        val doc = "@doc \"F.\"\n"
        val definition = "def f(x), do: x\n"
        val impl = "@impl true\n"
        val deprecated = "@deprecated \"Use g/1.\"\n"

        assertMarkerLines(
            *listOf(impl + doc, deprecated + doc, impl + deprecated + doc, deprecated + impl + doc, impl)
                .map { it + definition to listOf(1) }
                .toTypedArray(),
            "def f(1), do: 1\n\n$impl$definition" to listOf(1),
            "@since \"1.2.0\"\n$doc$definition" to listOf(2),
            "@limit 1\n$doc$definition" to listOf(2)
        )
    }

    fun testAnAttributeAboveWhatHasNoSeparatorHasNone() {
        val impl = "@impl true\n"

        assertMarkerLines(
            "${impl}defdelegate f(x), to: G\n\n${impl}defdelegate g(x), to: G\n" to emptyList(),
            "${impl}if true do\n  def f(x), do: x\nend\n" to listOf(3)
        )
    }

    fun testASpecBelowACallbackOfItsNameHasASeparator() =
        assertMarkerLines(
            "@callback f(integer) :: integer\n\ndef g(x), do: x\n\n@spec f(integer) :: integer\ndef f(x), do: x\n" to listOf(3, 5)
        )

    fun testTheSpecsOfTwoFunctionsWhoseDefinitionsAreNotBesideThemShareOneSeparator() {
        val specs = "@spec f(integer) :: integer\n@spec f(integer, integer) :: integer\n"
        val definitions = "def f(x), do: x\ndef f(x, y), do: x + y\n"
        myFixture.addFileToProject(
            "p.ex",
            "defmodule P do\n  defmacro __using__(_) do\n    quote do\n" +
                definitions.prependIndent("      ") + "\n    end\n  end\nend\n"
        )

        assertMarkerLines(
            "${specs}if true do\n${definitions.prependIndent("  ")}\nend\n" to listOf(1, 4, 5),
            "if true do\n${specs.prependIndent("  ")}\nend\n$definitions" to listOf(2, 6, 7),
            "${specs}use P\n" to listOf(1)
        )
    }

    fun testTheSpecsOfTwoUnquotedNamesShareOneSeparator() =
        assertMarkerLines(
            "a = :f\nb = :g\n@spec unquote(a)(integer) :: integer\n@spec unquote(b)(integer) :: integer\n" +
                "def unquote(a)(x), do: x\ndef unquote(b)(x), do: x\n" to listOf(3, 6)
        )

    private fun assertMarkerLines(vararg lines: Pair<String, List<Int>>) =
        assertEquals(lines.joinToString("\n") { (body, at) -> "$body$at" }, lines.joinToString("\n") { (body) -> body + markerLines(body) })

    private fun aboveAnEExFunction(vararg attributes: String): String =
        "require EEx\n\n" + attributes.joinToString("") { "$it\n" } +
            "EEx.function_from_string(:def, :render, \"<%= @a %>\", [:assigns])\n\ndef other(x), do: x\n"

    /** The number of bodies [markerLines] has shown. */
    private var bodies = 0

    /** Each body has its own file: the platform moves quick fixes from one text of a file to the next, at stale offsets. */
    private fun markerLines(body: String): List<Int> {
        myFixture.configureByText("grouped${bodies++}.ex", "defmodule M do\n" + body.prependIndent("  ") + "end\n")

        val document = myFixture.editor.document

        return lineMarkers()
            .map { document.getLineNumber(it.startOffset) }
            .sorted()
    }

    /** The line markers the daemon registers on the configured file: its method separators and gutter icons. */
    private fun lineMarkers(): List<RangeHighlighter> {
        myFixture.doHighlighting()

        return DocumentMarkupModel.forDocument(myFixture.editor.document, myFixture.project, true)
            .allHighlighters
            .filter { it.lineSeparatorColor != null || it.gutterIconRenderer is LineMarkerInfo.LineMarkerGutterIconRenderer<*> }
    }
}
