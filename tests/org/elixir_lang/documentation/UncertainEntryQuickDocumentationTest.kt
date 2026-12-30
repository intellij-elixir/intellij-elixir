package org.elixir_lang.documentation

import com.intellij.openapi.util.text.StringUtil
import org.elixir_lang.code_insight.destinationLine
import org.elixir_lang.code_insight.gotoDeclarationTargetsAtCaret
import org.elixir_lang.code_insight.location
import org.elixir_lang.code_insight.renameTargetsAtCaret
import org.elixir_lang.code_insight.searchTargetsAtCaret

/**
 * With Run the expander on, Quick Documentation shows a definition the expander cannot confirm with one plain line
 * saying so, and each copy of a module defined more than once as its own entry.
 */
class UncertainEntryQuickDocumentationTest : QuickDocumentationTestCase() {
    /** Elixir doesn't compile `Bar`, whose `import` raises, so the index's `g/1` may not be what `g(1)` calls. */
    fun testAFindFromTheIndexCarriesThePlainLine() {
        val documentation = documentationOfG("import Foo, only: [Foo, g: 1]")

        assertTrue("Expected g's docs, got: $documentation", "Gs." in documentation)
        assertPlainLineOnce(documentation)
    }

    fun testAConfirmedFindCarriesNoLine() {
        val documentation = documentationOfG("import Foo, only: [g: 1]")

        assertTrue("Expected g's docs, got: $documentation", "Gs." in documentation)
        assertFalse("Expected no plain line, got: $documentation", PLAIN_LINE in documentation)
    }

    /** A local call in a `quote` runs in the module the quote's code is injected into, and no module injects it here. */
    fun testALocalCallInAQuoteNoModuleUsesIsNotDocumented() {
        val documentation = documentationInUsing(LOCAL_HELPER_QUOTE)

        assertEquals("Expected no docs, got: $documentation", "", documentation)
    }

    /** `A` uses `U`, so the call is `A`'s `helper/1`, not `U`'s. */
    fun testALocalCallInAQuoteIsTheUsingModulesDefinitionWithNoLine() {
        myFixture.addFileToProject("a.ex", USES_U)
        val documentation = documentationInUsing(LOCAL_HELPER_QUOTE)

        assertUsingModulesHelper(documentation)
    }

    /** A `quote` records the import a call in it reaches where it is written, so the call reaches it wherever it is injected. */
    fun testAnImportedCallInAQuoteCarriesNoLine() {
        myFixture.addFileToProject("foo.ex", "defmodule Foo do\n  @doc \"Gs.\"\n  def g(x), do: x\nend\n")
        val documentation = documentationInUsing("quote do\n      def f(y), do: <caret>g(y)\n    end", "import Foo")

        assertTrue("Expected g's docs, got: $documentation", "Gs." in documentation)
        assertFalse("Expected no plain line, got: $documentation", PLAIN_LINE in documentation)
    }

    /** What a `quote` unquotes runs in the macro, in the module the `quote` is written in. */
    fun testALocalCallAQuoteUnquotesCarriesNoLine() {
        val documentation = documentationInUsing("quote do\n      unquote(hel<caret>per(1))\n    end")

        assertTrue("Expected helper's docs, got: $documentation", "Helps." in documentation)
        assertFalse("Expected no plain line, got: $documentation", PLAIN_LINE in documentation)
    }

    /**
     * `unquote: false` keeps `unquote` as code, so the call in it runs in the module the code is injected into, and no
     * module injects it here.
     */
    fun testALocalCallInAnUnquoteAQuoteKeepsAsCodeIsNotDocumented() {
        val documentation = documentationInUsing("quote unquote: false do\n      unquote(hel<caret>per(1))\n    end")

        assertEquals("Expected no docs, got: $documentation", "", documentation)
    }

    /** The outer `quote` quotes a nested `quote`'s options as its own code, so it unquotes the call there. */
    fun testALocalCallANestedQuotesOptionsUnquoteCarriesNoLine() {
        val documentation = documentationInUsing("quote do\n      quote bind_quoted: [s: unquote(hel<caret>per(1))] do\n        s\n      end\n    end")

        assertTrue("Expected helper's docs, got: $documentation", "Helps." in documentation)
        assertFalse("Expected no plain line, got: $documentation", PLAIN_LINE in documentation)
    }

    /**
     * No module uses `U`, so nothing places the quote's code, yet the quote writes `k/1`: a local call of it is documented,
     * as the walk documents it, with the line.
     */
    fun testALocalCallOfAFunctionTheQuoteDefinesIsDocumentedWithTheLine() {
        val walked = documentationInUsing(QUOTE_DEFINING_K, expander = false)

        assertTrue("Expected k's docs, got: $walked", "Ks." in walked)

        val expanded = documentationInUsing(QUOTE_DEFINING_K)

        assertTrue("Expected k's docs, got: $expanded", "Ks." in expanded)
        assertPlainLineOnce(expanded)
    }

    /** Go To at a local call of a function the quote defines lands on it, and the call is no usage of it to rename or find. */
    fun testALocalCallOfAFunctionTheQuoteDefinesIsNavigableOnly() {
        val documentation = documentationInUsing(QUOTE_DEFINING_K)

        assertEquals(
            "go to [u.ex:10] | rename [] | find usages [] | could not confirm true",
            navigableOnly(documentation),
        )
    }

    /** Elixir raises at the `defimpl` of a protocol that doesn't exist, before its body is expanded. */
    fun testACallOnTheModuleOfAnImplementationOfAMissingProtocolIsDocumentedWithTheLine() {
        val documentation = documentationInMissingProtocolImplementation()

        assertTrue("Expected own_snoc's head, got: $documentation", "own_snoc(q, x)" in documentation)
        assertPlainLineOnce(documentation)
    }

    fun testACallOnTheModuleOfAnImplementationOfAMissingProtocolIsNavigableOnly() {
        val documentation = documentationInMissingProtocolImplementation()

        assertEquals(
            "go to [written.ex:2] | rename [] | find usages [] | could not confirm true",
            navigableOnly(documentation),
        )
    }

    /** `__MODULE__` in a `quote` is the module the code is injected into, and no module injects it here. */
    fun testACallOnTheQuotesModuleNoModuleUsesIsNotDocumented() {
        val documentation = documentationInUsing(MODULE_HELPER_QUOTE)

        assertEquals("Expected no docs, got: $documentation", "", documentation)
    }

    /** `A` uses `U`, so `__MODULE__.helper/1` in the quote is `A`'s. */
    fun testACallOnTheQuotesModuleIsTheUsingModulesDefinitionWithNoLine() {
        myFixture.addFileToProject("a.ex", USES_U)
        val documentation = documentationInUsing(MODULE_HELPER_QUOTE)

        assertUsingModulesHelper(documentation)
    }

    /** A module under `__MODULE__` in a `quote` is under the module the code is injected into, and none injects it here. */
    fun testACallOnAModuleUnderTheQuotesModuleNoModuleUsesIsNotDocumented() {
        myFixture.addFileToProject("sub.ex", "defmodule U.Sub do\n  @doc \"Subs.\"\n  def f(x), do: x\nend\n")
        val documentation = documentationInUsing("quote do\n      def g(y), do: __MODULE__.Sub.<caret>f(y)\n    end")

        assertEquals("Expected no docs, got: $documentation", "", documentation)
    }

    /** A half-typed name, an undefined variable, leaves a function of the same module documented at a call of it. */
    fun testAFunctionOfAModuleWithAnUndefinedVariableIsDocumented() =
        assertDocumentedBesideAnError("def go, do: s<caret>um(1, 2) + su")

    /** A module whose body raised after defining a function still documents it at a call of it. */
    fun testAFunctionOfAModuleWhoseBodyRaisedIsDocumented() =
        assertDocumentedBesideAnError("def go, do: s<caret>um(1, 2)\n  defoverridable nope: 0")

    private fun assertDocumentedBesideAnError(after: String) {
        expanderOn()
        myFixture.configureByText("sums.ex", "defmodule Sums do\n  @doc \"Sums.\"\n  def sum(a, b), do: a + b\n  $after\nend\n")

        val documentation = quickDocumentationAtCaret().orEmpty()

        assertTrue("Expected sum's docs, got: $documentation", "Sums." in documentation)
        assertTrue("Expected sum's head, got: $documentation", "sum(a, b)" in documentation)
    }

    fun testEachCopyOfAModuleIsItsOwnEntry() {
        expanderOn()
        configureTwice()

        val documentation = documentationAtTwiceG()

        assertTrue("Expected the first copy, got: $documentation", "First copy." in documentation)
        assertTrue("Expected the second copy, got: $documentation", "Second copy." in documentation)
        assertFalse("Expected no plain line, got: $documentation", PLAIN_LINE in documentation)
    }

    /** Only one copy of the module defines `g/1`, so only the line says that which copy loads is unknown. */
    fun testALoneCopyOfAModuleCarriesThePlainLine() {
        expanderOn()
        myFixture.addFileToProject("first.ex", "defmodule Twice do\n  @doc \"First copy.\"\n  def g(a), do: a\nend\n")
        myFixture.addFileToProject("second.ex", "defmodule Twice do\n  def h(a), do: a\nend\n")

        val documentation = documentationAtTwiceG()

        assertTrue("Expected the first copy, got: $documentation", "First copy." in documentation)
        assertPlainLineOnce(documentation)
    }

    /** Each copy delegates to its own target, so each copy's entry is what its delegation documents. */
    fun testEachCopyOfAModuleDocumentsWhatItsOwnDelegationReaches() {
        expanderOn()
        myFixture.addFileToProject(
            "first.ex",
            "defmodule A do\n  @doc \"A's.\"\n  def g(a), do: a\nend\n\ndefmodule Twice do\n  defdelegate g(a), to: A\nend\n"
        )
        myFixture.addFileToProject(
            "second.ex",
            "defmodule B do\n  @doc \"B's.\"\n  def g(a), do: a\nend\n\ndefmodule Twice do\n  defdelegate g(a), to: B\nend\n"
        )

        val documentation = documentationAtTwiceG()

        assertTrue("Expected the first copy's target, got: $documentation", "A's." in documentation)
        assertTrue("Expected the second copy's target, got: $documentation", "B's." in documentation)
        assertFalse("Expected no plain line, got: $documentation", PLAIN_LINE in documentation)
    }

    /** Both copies `use` one `quote`, which writes `g/1` once, so only what the other copy has besides is another entry. */
    fun testAFunctionBothCopiesInjectIsListedOnceWhereTheFirstDefinesAnotherArity() =
        assertInjectedOnce(first = OTHER_ARITY, second = "")

    fun testAFunctionBothCopiesInjectIsListedOnceWhereTheSecondDefinesAnotherArity() =
        assertInjectedOnce(first = "", second = OTHER_ARITY)

    fun testATargetBothCopiesDelegateToIsListedOnce() {
        expanderOn()
        myFixture.addFileToProject("a.ex", "defmodule A do\n  @doc \"A's.\"\n  def g(a), do: a\nend\n")
        myFixture.addFileToProject("first.ex", "defmodule Twice do\n  defdelegate g(a), to: A\nend\n")
        myFixture.addFileToProject("second.ex", "defmodule Twice do\n  def h(a), do: a\n  defdelegate g(a), to: A\nend\n")

        val documentation = documentationAtTwiceG()

        assertEquals("Expected the target once, got: $documentation", 1, StringUtil.getOccurrenceCount(documentation, "A's."))
        assertFalse("Expected no plain line, got: $documentation", PLAIN_LINE in documentation)
    }

    /** Each copy writes its own `g/1`, so each is an entry, though they are written alike. */
    fun testCopiesWrittenAlikeAreEachAnEntry() {
        expanderOn()
        val copy = "defmodule Twice do\n  @doc \"Alike.\"\n  def g(a), do: a\nend\n"
        myFixture.addFileToProject("first.ex", copy)
        myFixture.addFileToProject("second.ex", copy)

        val documentation = documentationAtTwiceG()

        assertEquals("Expected both copies, got: $documentation", 2, StringUtil.getOccurrenceCount(documentation, "Alike."))
    }

    /** A function of no module in a doc is its own module's, so each copy's target links `h/1` to its own `h/1`. */
    fun testEachCopysEntryLinksAFunctionOfNoModuleToItsOwnModule() {
        expanderOn()
        myFixture.addFileToProject(
            "first.ex",
            "defmodule A do\n  @doc \"A's `h/1`.\"\n  def g(a), do: a\n  def h(a), do: a\nend\n\ndefmodule Twice do\n  defdelegate g(a), to: A\nend\n"
        )
        myFixture.addFileToProject(
            "second.ex",
            "defmodule B do\n  @doc \"B's `h/1`.\"\n  def g(a), do: a\n  def h(a), do: a\nend\n\ndefmodule Twice do\n  defdelegate g(a), to: B\nend\n"
        )

        val documentation = documentationAtTwiceG()
        val second = documentation.substringAfter("B's ", missingDelimiterValue = "")

        assertTrue("Expected the second copy's link to B.h/1, got: $documentation", "href=\"psi_element://B.h/1\"" in second.substringBefore("</p>"))
    }

    /** A followed link shows what a call of its name shows: each copy of the module as its own entry. */
    fun testALinkShowsEachCopyOfAModuleAsItsOwnEntry() {
        expanderOn()
        configureTwice()
        myFixture.configureByText("caller.ex", "defmodule Cal<caret>ler do\n  @moduledoc \"See `Twice.g/1`.\"\nend\n")

        val documentation = myFixture.followedLinkAtCaret(project, "psi_element://Twice.g/1").orEmpty()

        assertTrue("Expected the first copy, got: $documentation", "First copy." in documentation)
        assertTrue("Expected the second copy, got: $documentation", "Second copy." in documentation)
        assertFalse("Expected no plain line, got: $documentation", PLAIN_LINE in documentation)
    }

    /** Each copy makes `g` with `EEx`, from bindings in an attribute, which the expander reads to know its arity. */
    fun testEachCopyOfAModuleMadeWithEExIsItsOwnEntry() {
        expanderOn()
        myFixture.addFileToProject("first.ex", eexTwice("First copy."))
        myFixture.addFileToProject("second.ex", eexTwice("Second copy."))

        val documentation = documentationAtTwiceG()

        assertTrue("Expected the first copy, got: $documentation", "First copy." in documentation)
        assertTrue("Expected the second copy, got: $documentation", "Second copy." in documentation)
        assertFalse("Expected no plain line, got: $documentation", PLAIN_LINE in documentation)
    }

    /** `Twice`'s two copies `use` one module, which injects `g/1`, and hold [first] and [second] besides. */
    private fun assertInjectedOnce(first: String, second: String) {
        expanderOn()
        myFixture.addFileToProject(
            "inserting.ex",
            "defmodule Inserting do\n  defmacro __using__(_) do\n    quote do\n      @doc \"Injected.\"\n      def g(a), do: a\n    end\n  end\nend\n"
        )
        myFixture.addFileToProject("first.ex", "defmodule Twice do\n  use Inserting\n${first}end\n")
        myFixture.addFileToProject("second.ex", "defmodule Twice do\n  use Inserting\n${second}end\n")

        val documentation = documentationAtTwiceG()

        assertEquals("Expected the injected function once, got: $documentation", 1, StringUtil.getOccurrenceCount(documentation, "Injected."))
        assertTrue("Expected the other arity, got: $documentation", "g(a, b)" in documentation)
        assertFalse("Expected no plain line, got: $documentation", PLAIN_LINE in documentation)
    }

    private fun assertPlainLineOnce(documentation: String) =
        assertEquals("Expected the plain line once, got: $documentation", 1, StringUtil.getOccurrenceCount(documentation, PLAIN_LINE))

    /** [documentation] is [USES_U]'s `helper/1`'s, not `U`'s, with no plain line. */
    private fun assertUsingModulesHelper(documentation: String) {
        assertTrue("Expected A's helper docs, got: $documentation", "A helps." in documentation)
        assertFalse("Expected no docs of U's helper, got: $documentation", "Helps." in documentation)
        assertFalse("Expected no plain line, got: $documentation", PLAIN_LINE in documentation)
    }

    /** `Twice`, making `g` with `EEx` from the bindings in `@args`, documented as [doc]. */
    private fun eexTwice(doc: String): String =
        "defmodule Twice do\n  require EEx\n  @args [:a]\n  @doc \"$doc\"\n  EEx.function_from_string(:def, :g, \"x\", @args)\nend\n"

    private fun configureTwice() {
        myFixture.addFileToProject("first.ex", "defmodule Twice do\n  @doc \"First copy.\"\n  def g(a), do: a\nend\n")
        myFixture.addFileToProject("second.ex", "defmodule Twice do\n  @doc \"Second copy.\"\n  def g(a), do: a\nend\n")
    }

    /**
     * Quick Documentation at the caret in [quote], which `U.__using__/1` returns, below [directive] in `U`, with the
     * expander on where [expander].
     */
    private fun documentationInUsing(quote: String, directive: String = "", expander: Boolean = true): String {
        if (expander) expanderOn()
        return quickDocumentationIn(
            "u.ex",
            "defmodule U do\n  $directive\n\n  @doc \"Helps.\"\n  def helper(x), do: x\n\n  defmacro __using__(_) do\n    $quote\n  end\nend\n"
        )
    }

    /** Quick Documentation at `__MODULE__.own_snoc(1, 2)` in a `defimpl` of `Proto`, which no module defines. */
    private fun documentationInMissingProtocolImplementation(): String {
        expanderOn()
        return quickDocumentationIn(
            "written.ex",
            "defimpl Proto, for: Written do\n  def own_snoc(q, x), do: {q, x}\n  def run, do: __MODULE__.own_<caret>snoc(1, 2)\nend\n"
        )
    }

    /** Go To's targets at the caret, rename's, Find Usages' and whether [documentation] carries the line, in one string. */
    private fun navigableOnly(documentation: String): String {
        val goTo = myFixture.gotoDeclarationTargetsAtCaret().orEmpty().map { it.destinationLine().location }.sorted()

        return "go to $goTo | rename ${myFixture.renameTargetsAtCaret()} | " +
            "find usages ${myFixture.searchTargetsAtCaret(project)} | could not confirm ${PLAIN_LINE in documentation}"
    }

    /** Quick Documentation at a call of `Twice.g(1)`. */
    private fun documentationAtTwiceG(): String =
        quickDocumentationIn("caller.ex", "defmodule Caller do\n  def f, do: Twice.g<caret>(1)\nend\n")

    /** Quick Documentation at `g(1)` in a module that imports `Foo` through [import]. */
    private fun documentationOfG(import: String): String {
        expanderOn()
        myFixture.addFileToProject("foo.ex", "defmodule Foo do\n  @doc \"Gs.\"\n  def g(x), do: x\nend\n")
        return quickDocumentationIn("bar.ex", "defmodule Bar do\n  $import\n  def h, do: <caret>g(1)\nend\n")
    }

    private companion object {
        /** `g/2`, for a copy of `Twice`. */
        const val OTHER_ARITY = "  def g(a, b), do: {a, b}\n"

        /** `A`, which uses `U` and defines its own `helper/1`. */
        const val USES_U = "defmodule A do\n  use U\n  @doc \"A helps.\"\n  def helper(x), do: x\nend\n"

        /** A `quote` whose `f/1` calls `helper/1` locally, the caret on it. */
        const val LOCAL_HELPER_QUOTE = "quote do\n      def f(y), do: hel<caret>per(y)\n    end"

        /** A `quote` that defines and documents `k/1`, and whose `f/1` calls it locally, the caret on the call. */
        const val QUOTE_DEFINING_K = "quote do\n      @doc \"Ks.\"\n      def k(x), do: x\n      def f(y), do: <caret>k(y)\n    end"

        /** A `quote` whose `f/1` calls `__MODULE__.helper/1`, the caret on it. */
        const val MODULE_HELPER_QUOTE = "quote do\n      def f(y), do: __MODULE__.hel<caret>per(y)\n    end"
    }
}
