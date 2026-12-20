package org.elixir_lang.reference.module

import com.intellij.codeInsight.navigation.actions.GotoDeclarationAction
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiPolyVariantReference
import com.intellij.psi.PsiReference
import com.intellij.psi.search.GlobalSearchScope
import com.intellij.psi.stubs.StubIndex
import com.intellij.psi.util.PsiTreeUtil
import org.elixir_lang.code_insight.completionStringsAtCaret
import org.elixir_lang.code_insight.gotoDeclarationLinesAtCaret
import org.elixir_lang.declaration.ExpanderSettingBeamLibraryTestCase
import org.elixir_lang.psi.NamedElement
import org.elixir_lang.psi.QualifiableAlias
import org.elixir_lang.psi.QualifiedAlias
import org.elixir_lang.psi.__MODULE__
import org.elixir_lang.psi.call.Call
import org.elixir_lang.psi.call.SyntacticCall
import org.elixir_lang.psi.impl.call.maybeModularNameToModulars
import org.elixir_lang.psi.stub.index.ModularName
import org.elixir_lang.psi.stub.type.call.Stub

/**
 * Tests for qualified aliases whose qualifier is a `__MODULE__` call, e.g.
 * `__MODULE__.Endpoint.config_change(changed, removed)` inside `defmodule MyApp`.
 *
 * The `Module` reference for `__MODULE__.Endpoint` lives on the whole [QualifiedAlias] node, and
 * resolution starts from [QualifiedAlias.fullyQualifiedName].  `getName()` for a [QualifiedAlias]
 * is the raw source text, which for an Alias-only chain happens to equal the resolvable module
 * name - but for a call qualifier the text (`__MODULE__.Endpoint`) matches nothing in the module
 * name index.  The qualifier must be resolved to the enclosing module so the fully-qualified name
 * becomes `MyApp.Endpoint`.
 */
@Suppress("ClassName") // named for the `__MODULE__` special form, matching `org.elixir_lang.psi.__MODULE__`
class __MODULE__QualifierTest : ExpanderSettingBeamLibraryTestCase() {
    override val ebinDirectory = ERLANG_STDLIB_EBIN

    private fun qualifiedAliasWithText(text: String): QualifiedAlias =
        PsiTreeUtil.findChildrenOfType(myFixture.file, QualifiedAlias::class.java)
            .single { it.text == text }

    private fun callWithText(text: String = "__MODULE__"): Call =
        PsiTreeUtil.findChildrenOfType(myFixture.file, Call::class.java).single { it.text == text }

    private fun resolvedModulars(): List<Call> = resolvedCalls(__MODULE__.reference(callWithText()))

    private fun resolvedCalls(reference: PsiReference?): List<Call> =
        (reference as PsiPolyVariantReference).multiResolve(false).mapNotNull { it.element as? Call }

    private fun resolvedCallsAtCaret(): List<Call> = resolvedCalls(myFixture.file.findReferenceAt(myFixture.caretOffset))

    private fun resolvedModuleLinesAtCaret(): List<String> = firstLines(resolvedCallsAtCaret().filter { Stub.isModular(it) })

    private fun resolvedModularTexts(): List<String> = firstLines(resolvedModulars())

    private fun firstLines(elements: Iterable<PsiElement>): List<String> = elements.map { it.text.lineSequence().first() }

    private fun resolvedModularTexts(text: String): List<String> {
        myFixture.configureByText("outer.ex", text.trimIndent())

        return resolvedModularTexts()
    }

    /**
     * The stub names a module by expanding `__MODULE__` in its text; the reference resolves `__MODULE__` through PSI.
     * The module the reference resolves to must be the one the stub's canonical name for [written] expanded it to.
     */
    private fun assertStubNameAgreesWithReference(written: String) {
        val named = generateSequence(callWithText().parent) { it.parent }
            .filterIsInstance<Call>()
            .first { Stub.isModular(it) }
        val expanded = written.replace("__MODULE__", SyntacticCall.of(resolvedModulars().single()).canonicalName()!!)

        assertTrue(
            "the stub index does not name `${named.text.lineSequence().first()}` `$expanded`",
            StubIndex.getElements(
                ModularName.KEY,
                expanded,
                project,
                GlobalSearchScope.fileScope(myFixture.file),
                NamedElement::class.java
            ).any { it == named }
        )
    }

    fun testFullyQualifiedNameExpandsModuleQualifier() {
        myFixture.configureByText(
            "my_app.ex",
            """
            defmodule MyApp do
              def config_change(changed, removed) do
                __MODULE__.Endpoint.config_change(changed, removed)
              end
            end
            """.trimIndent()
        )

        assertEquals(
            "MyApp.Endpoint",
            qualifiedAliasWithText("__MODULE__.Endpoint").fullyQualifiedName()
        )
    }

    /**
     * The qualifier expansion must recurse: in `__MODULE__.Foo.Bar` the outer qualified alias's
     * qualifier is itself a qualified alias (`__MODULE__.Foo`) whose own qualifier is the call.
     */
    fun testFullyQualifiedNameExpandsNestedModuleQualifier() {
        myFixture.configureByText(
            "my_app.ex",
            """
            defmodule MyApp do
              def child_spec(arg) do
                __MODULE__.Foo.Bar.child_spec(arg)
              end
            end
            """.trimIndent()
        )

        assertEquals(
            "MyApp.Foo.Bar",
            qualifiedAliasWithText("__MODULE__.Foo.Bar").fullyQualifiedName()
        )
    }

    fun testReferenceResolvesToModuleDefinition() {
        myFixture.addFileToProject(
            "endpoint.ex",
            """
            defmodule MyApp.Endpoint do
            end
            """.trimIndent()
        )
        myFixture.configureByText(
            "my_app.ex",
            """
            defmodule MyApp do
              def config_change(changed, removed) do
                __MODULE__.Endpoint.config_change(changed, removed)
              end
            end
            """.trimIndent()
        )

        val reference = qualifiedAliasWithText("__MODULE__.Endpoint").reference as PsiPolyVariantReference?
        assertNotNull("__MODULE__.Endpoint must have a Module reference", reference)

        val resolvedTexts = reference!!
            .multiResolve(false)
            .mapNotNull { it.element?.text }
        assertTrue(
            "__MODULE__.Endpoint inside defmodule MyApp must resolve to " +
                "`defmodule MyApp.Endpoint`. Resolved: $resolvedTexts",
            resolvedTexts.any { it.startsWith("defmodule MyApp.Endpoint") }
        )
    }

    /**
     * Inside `defmodule Outer`, Elixir evaluates `__MODULE__` in `defimpl __MODULE__.P, for: X` as
     * `Outer`: the `defimpl` call's own arguments are not inside its `do` block.
     */
    fun testDefimplProtocolArgumentModuleQualifierIsEnclosingModule() {
        myFixture.addFileToProject(
            "outer_p.ex",
            """
            defmodule Outer do
              defprotocol P do
                def f(t)
              end
            end
            """.trimIndent()
        )
        myFixture.configureByText(
            "outer.ex",
            """
            defmodule Outer do
              defimpl __MODULE__.<caret>P, for: X do
                def f(_), do: :ok
              end
            end
            """.trimIndent()
        )

        val targets = firstLines(GotoDeclarationAction.findAllTargetElements(project, myFixture.editor, myFixture.caretOffset).asList())

        assertEquals(
            "__MODULE__ resolves to; __MODULE__.P is; Go to Declaration on P reaches",
            listOf(listOf("defmodule Outer do"), "Outer.P", listOf("defprotocol P do")),
            listOf(
                resolvedModularTexts(),
                qualifiedAliasWithText("__MODULE__.P").fullyQualifiedName(),
                targets
            )
        )

        assertStubNameAgreesWithReference("__MODULE__.P.X")
    }

    /** `for: __MODULE__` in a `defimpl` inside `defmodule Outer` is `Outer`. */
    fun testDefimplForArgumentModuleIsEnclosingModule() {
        assertEquals(
            listOf("defmodule Outer do"),
            resolvedModularTexts(
                """
                defmodule Outer do
                  defprotocol P do
                    def f(t)
                  end

                  defimpl Outer.P, for: __MODULE__ do
                    def f(_), do: :ok
                  end
                end
                """
            )
        )

        assertStubNameAgreesWithReference("Outer.P.__MODULE__")
    }

    fun testDefimplKeywordBodyProtocolArgumentModuleIsEnclosingModule() {
        assertEquals(
            listOf("defmodule Outer do"),
            resolvedModularTexts(
                """
                defmodule Outer do
                  defimpl __MODULE__.P, for: X, do: (def f(_), do: :ok)
                end
                """
            )
        )

        assertStubNameAgreesWithReference("__MODULE__.P.X")
    }

    fun testDefmoduleNameArgumentModuleIsEnclosingModule() {
        assertEquals(
            listOf("defmodule Outer do"),
            resolvedModularTexts(
                """
                defmodule Outer do
                  defmodule __MODULE__.Inner do
                  end
                end
                """
            )
        )

        assertStubNameAgreesWithReference("__MODULE__.Inner")
    }

    fun testDefprotocolNameArgumentModuleIsEnclosingModule() {
        assertEquals(
            listOf("defmodule Outer do"),
            resolvedModularTexts(
                """
                defmodule Outer do
                  defprotocol __MODULE__.P do
                    def f(t)
                  end
                end
                """
            )
        )

        assertStubNameAgreesWithReference("__MODULE__.P")
    }

    fun testModuleCreateNameArgumentModuleIsEnclosingModule() {
        assertEquals(
            listOf("defmodule Outer do"),
            resolvedModularTexts(
                """
                defmodule Outer do
                  Module.create(__MODULE__.X, quote(do: nil), __ENV__)
                end
                """
            )
        )
    }

    fun testDefmoduleInACallsArgumentsNameArgumentModuleIsEnclosingModule() {
        assertEquals(
            listOf("defmodule Outer do"),
            resolvedModularTexts(
                """
                defmodule Outer do
                  IO.inspect(defmodule __MODULE__.Sub do
                  end)
                end
                """
            )
        )

        assertStubNameAgreesWithReference("__MODULE__.Sub")
    }

    fun testDefmoduleInModuleCreatesContentsNameArgumentModuleIsEnclosingModule() {
        assertEquals(
            listOf("defmodule Outer do"),
            resolvedModularTexts(
                """
                defmodule Outer do
                  Module.create(Inner, (defmodule __MODULE__.Child do
                  end; nil), __ENV__)
                end
                """
            )
        )

        assertStubNameAgreesWithReference("__MODULE__.Child")
    }

    fun testDefmoduleInAnUnquoteInAModuleInAQuoteNameArgumentModuleIsTheQuotesModule() {
        assertEquals(
            listOf("defmodule U do"),
            resolvedModularTexts(
                """
                defmodule U do
                  defmacro __using__(_) do
                    quote do
                      defmodule Inner do
                        unquote(defmodule __MODULE__.X do
                        end)
                      end
                    end
                  end
                end
                """
            )
        )

        assertStubNameAgreesWithReference("__MODULE__.X")
    }

    fun testDefmoduleInAModuleInAnUnquoteNameArgumentModuleIsThatModule() {
        assertEquals(
            listOf("defmodule Inner do"),
            resolvedModularTexts(
                """
                defmodule Outer do
                  quote(do: unquote((defmodule Inner do
                    defmodule __MODULE__.Y do
                    end
                  end; :ok)))
                end
                """
            )
        )

        assertStubNameAgreesWithReference("__MODULE__.Y")
    }

    fun testAsNameOfAModuleQualifiedAliasResolvesToTheModule() =
        assertEquals(
            listOf("defmodule Repro.Socket do"),
            resolvedAfterAliasIn("alias __MODULE__.Socket, as: Sock\n\n  def new, do: %<caret>Sock{}")
        )

    fun testAModuleQualifiedAliasResolvesToTheModule() =
        assertEquals(
            listOf("defmodule Repro.Socket do"),
            resolvedAfterAliasIn("alias __MODULE__.Socket\n\n  def new, do: %<caret>Socket{}")
        )

    fun testAnAliasOfAModuleQualifiedNameIsUnderTheModuleNotAnAliasOfItsName() =
        assertEquals(
            listOf("defmodule Repro.Missing.Leaf do"),
            resolvedAfterAliasingTheModulesNameIn("alias __MODULE__.Missing, as: M\n\n  def f, do: M.<caret>Leaf")
        )

    fun testAModuleQualifiedNameIsUnderTheModuleNotAnAliasOfItsName() =
        assertEquals(
            listOf("defmodule Repro.Missing.Leaf do"),
            resolvedAfterAliasingTheModulesNameIn("def f, do: __MODULE__.Missing.<caret>Leaf")
        )

    /** In `defmodule Inner` nested in `Outer`, `__MODULE__` is `Outer.Inner`, so `__MODULE__.Child` is `Outer.Inner.Child`. */
    fun testAModuleQualifiedNameInANestedModuleIsUnderItsFullName() {
        myFixture.addFileToProject("child.ex", "defmodule Outer.Inner.Child do\nend\n")
        myFixture.addFileToProject("other.ex", "defmodule Inner.Child do\nend\n")
        myFixture.configureByText(
            "outer.ex",
            "defmodule Outer do\n  defmodule Inner do\n    def f, do: __MODULE__.<caret>Child\n  end\nend\n"
        )

        assertEquals(listOf("defmodule Outer.Inner.Child do"), resolvedModuleLinesAtCaret())
    }

    /** At the top level `__MODULE__` is `nil`, which Elixir drops, so `__MODULE__.Child` is `Child`. */
    fun testAModuleQualifiedNameAtTheTopLevelIsTheNameAlone() {
        myFixture.addFileToProject("child.ex", "defmodule Child do\nend\n")
        myFixture.configureByText("top.ex", "__MODULE__.<caret>Child\n")

        assertEquals(listOf("defmodule Child do"), resolvedModuleLinesAtCaret())
    }

    /** An alias names the protocol, so in `defimpl P, for: T` under `alias X.P` `__MODULE__` is `X.P.T`, as Elixir names it. */
    fun testAModuleQualifiedNameInADefimplOfAnAliasedProtocolIsUnderElixirsName() {
        myFixture.addFileToProject("children.ex", "defmodule X.P.T.Child do\nend\n\ndefmodule P.T.Child do\nend\n")
        myFixture.configureByText("impl.ex", "alias X.P\n\ndefimpl P, for: T do\n  def f(_), do: __MODULE__.<caret>Child\nend\n")

        assertEquals(listOf("defmodule X.P.T.Child do"), myFixture.gotoDeclarationLinesAtCaret())
    }

    /** A `defimpl` for a list defines a module for each type, so its `__MODULE__` names no one module. */
    fun testAModuleQualifiedNameInADefimplForAListNamesNoOneModule() {
        myFixture.addFileToProject("a_child.ex", "defmodule P.A.Child do\nend\n")
        myFixture.addFileToProject("b_child.ex", "defmodule P.B.Child do\nend\n")
        myFixture.configureByText("impl.ex", "defimpl P, for: [A, B] do\n  def f(_), do: __MODULE__.<caret>Child\nend\n")

        assertEquals(emptyList<String>(), resolvedModuleLinesAtCaret())
    }

    /** In a `quote`, `__MODULE__` is the module the code is injected into, not the module that quotes it. */
    fun testAModuleQualifiedNameInAUsingQuoteIsNotUnderTheQuotingModule() {
        myFixture.addFileToProject("child.ex", "defmodule Lib.Child do\nend\n")
        myFixture.configureByText(
            "lib.ex",
            "defmodule Lib do\n  defmacro __using__(_) do\n    quote do\n      def f, do: __MODULE__.<caret>Child\n    end\n  end\nend\n"
        )

        assertEquals(emptyList<String>(), resolvedModuleLinesAtCaret())
    }

    /**
     * `unquote(__MODULE__)` in a `quote` in `defmodule Inner` nested in `Outer` is `Outer.Inner`, so an `alias` of it
     * `as: Self` makes `Self.Child` `Outer.Inner.Child`.
     */
    fun testAnAliasOfAnUnquotedModuleInANestedModuleIsUnderItsFullName() {
        myFixture.addFileToProject("child.ex", "defmodule Outer.Inner.Child do\nend\n")
        myFixture.addFileToProject("other.ex", "defmodule Inner.Child do\nend\n")
        myFixture.configureByText("outer.ex", nestedUsing("alias unquote(__MODULE__), as: Self\n        def f, do: Self.<caret>Child"))

        assertEquals(listOf("defmodule Outer.Inner.Child do"), resolvedModuleLinesAtCaret())
    }

    /** The `as:` value of an `alias` of `unquote(__MODULE__)` in `defmodule Inner` nested in `Outer` names `Outer.Inner`. */
    fun testTheAsValueOfAnAliasOfAnUnquotedModuleInANestedModuleNamesItsFullName() {
        myFixture.configureByText("outer.ex", nestedUsing("alias unquote(__MODULE__), as: Self"))
        val self = PsiTreeUtil.findChildrenOfType(myFixture.file, QualifiableAlias::class.java).single { it.text == "Self" }

        assertEquals("Outer.Inner", UnaliasedName.unaliasedName(self))
    }

    /** `unquote(__MODULE__)` in a `quote` is the quoting module, so `unquote(__MODULE__).Child` is the module under it. */
    fun testAModuleQualifiedNameUnderAnUnquotedModuleInAQuoteIsUnderTheQuotingModule() {
        myFixture.addFileToProject("child.ex", "defmodule Lib.Child do\nend\n")
        myFixture.configureByText(
            "lib.ex",
            "defmodule Lib do\n  defmacro m do\n    quote do\n      unquote(__MODULE__).<caret>Child\n    end\n  end\nend\n"
        )

        assertEquals(listOf("defmodule Lib.Child do"), resolvedModuleLinesAtCaret())
    }

    /**
     * `unquote(__MODULE__)` in a `quote` in a `defimpl` for a list is the `defimpl`'s `__MODULE__`, which names no one
     * module, so the `as:` value of an `alias` of it names none.
     */
    fun testTheAsValueOfAnAliasOfAnUnquotedModuleInADefimplForAListNamesNoModule() {
        myFixture.configureByText(
            "impl.ex",
            "defimpl P, for: [A, B] do\n  defmacro m do\n    quote do\n      alias unquote(__MODULE__), as: Self\n    end\n  end\nend\n"
        )
        val self = PsiTreeUtil.findChildrenOfType(myFixture.file, QualifiableAlias::class.java).single { it.text == "Self" }

        assertNull(UnaliasedName.unaliasedName(self))
    }

    /** `defmodule Outer` holding `defmodule Inner`, whose `__using__` quotes [body]. */
    private fun nestedUsing(body: String): String =
        "defmodule Outer do\n  defmodule Inner do\n    defmacro __using__(_) do\n      quote do\n        $body\n      end\n    end\n  end\nend\n"

    /**
     * The modules the caret's reference resolves to in `defmodule Repro`, whose body is `alias Other, as: Repro` and then
     * [body], with `Repro.Missing.Leaf` and `Other.Missing.Leaf` each in its own file. `__MODULE__` is `Repro` itself,
     * which no alias rewrites.
     */
    private fun resolvedAfterAliasingTheModulesNameIn(body: String): List<String> {
        myFixture.addFileToProject("leaf.ex", "defmodule Repro.Missing.Leaf do\nend\n")
        myFixture.addFileToProject("other.ex", "defmodule Other.Missing.Leaf do\nend\n")
        myFixture.configureByText("repro.ex", "defmodule Repro do\n  alias Other, as: Repro\n  $body\nend\n")

        return resolvedModuleLinesAtCaret()
    }

    /** The modules the caret's reference resolves to in `defmodule Repro`, whose body is [body], with `Repro.Socket` in its own file. */
    private fun resolvedAfterAliasIn(body: String): List<String> {
        myFixture.addFileToProject("socket.ex", "defmodule Repro.Socket do\n  defstruct []\nend\n")
        myFixture.configureByText("repro.ex", "defmodule Repro do\n  $body\nend\n")

        return resolvedModuleLinesAtCaret()
    }

    fun testQuoteArgumentModuleIsEnclosingModule() {
        assertEquals(
            listOf("defmodule Outer do"),
            resolvedModularTexts(
                """
                defmodule Outer do
                  defmacro __using__(_) do
                    quote bind_quoted: [module: __MODULE__] do
                      def f, do: module
                    end
                  end
                end
                """
            )
        )
    }

    fun testDefimplDoBlockModuleIsImplementation() {
        assertEquals(
            listOf("defimpl P, for: X do"),
            resolvedModularTexts(
                """
                defmodule Outer do
                  defimpl P, for: X do
                    def f(_), do: __MODULE__
                  end
                end
                """
            )
        )
    }

    fun testDefimplDoKeywordModuleIsImplementation() {
        assertEquals(
            listOf("defimpl P, for: X, do: (def f(_), do: __MODULE__)"),
            resolvedModularTexts(
                """
                defmodule Outer do
                  defimpl P, for: X, do: (def f(_), do: __MODULE__)
                end
                """
            )
        )
    }

    fun testABareModuleInAQuoteWithNoUseNamesNoModule() =
        assertEquals(
            emptyList<String>(),
            lookupTexts(
                """
                defmodule L do
                  defmacro m do
                    quote do
                      def run, do: __MODULE__
                    end
                  end
                end
                """,
                "__MODULE__"
            )
        )

    fun testAnUnquotedModuleInAQuoteNamesTheQuotingModule() =
        assertEquals(
            listOf("defmodule L do"),
            lookupTexts(
                """
                defmodule L do
                  def helper(x), do: x

                  defmacro m do
                    quote do
                      def run, do: unquote(__MODULE__).helper(1)
                    end
                  end
                end
                """,
                "unquote(__MODULE__)"
            )
        )

    fun testAnUnquotedModuleInAModuleAQuoteWritesNamesTheQuotingModule() =
        assertEquals(
            listOf("defmodule L do"),
            lookupTexts(
                """
                defmodule L do
                  def helper(x), do: x

                  defmacro w do
                    quote do
                      defmodule Inner do
                        def run, do: unquote(__MODULE__).helper(1)
                      end
                    end
                  end
                end
                """,
                "unquote(__MODULE__)"
            )
        )

    fun testAnAliasAfterAliasingModuleInAQuoteResolves() =
        assertEquals(listOf("defmodule L do"), resolvedAfterAliasingModuleInAQuote("m"))

    fun testAnAliasAfterAliasingModuleInAUsingQuoteResolves() =
        assertEquals(
            listOf("defmodule L do"),
            resolvedAfterAliasingModuleInAQuote("__using__(_)", caller = "\n\ndefmodule U do\n  use L\nend")
        )

    /** What `L.f()` after `alias __MODULE__` in `defmacro [macroHead]`'s `quote` resolves to, then [caller]. */
    private fun resolvedAfterAliasingModuleInAQuote(macroHead: String, caller: String = ""): List<String> =
        resolvedAtCaretWithSpecialForms(
            """
            defmodule L do
              def f, do: 1

              defmacro $macroHead do
                quote do
                  alias __MODULE__
                  def run, do: <caret>L.f()
                end
              end
            end
            """.trimIndent() + caller
        )

    fun testAnAliasAfterAliasingModuleInAnAtomNamedModuleResolves() =
        assertEquals(
            listOf("defmodule Bar do"),
            resolvedAtCaretWithSpecialForms(
                """
                defmodule Bar do
                  def x, do: 1
                end

                defmodule :foo do
                  alias __MODULE__
                  def run, do: <caret>Bar.x()
                end
                """
            )
        )

    fun testAnAliasAfterAliasingModuleInAModuleNamedByUnquoteResolves() =
        assertEquals(
            listOf("defmodule Bar do"),
            resolvedAtCaretWithSpecialForms(
                """
                defmodule Bar do
                  def x, do: 1
                end

                defmodule W do
                  defmacro w(name) do
                    quote do
                      defmodule unquote(name) do
                        alias __MODULE__
                        def run, do: <caret>Bar.x()
                      end
                    end
                  end
                end
                """
            )
        )

    fun testCompletionAfterAnUnquotedModuleInAQuoteOffersTheQuotingModulesFunctions() {
        configureUnquotedModuleInAQuote()
        assertEquals(listOf("f", "helper", "m"), completion())
    }

    fun testCompletionAfterAnUnquotedModuleInAQuoteOffersTheQuotingModulesFunctionsWithTheExpanderOn() = withTheExpanderOn {
        configureUnquotedModuleInAQuote()
        assertEquals(listOf("f", "helper", "m"), completion())
    }

    private fun configureUnquotedModuleInAQuote() =
        configureWithSpecialForms(
            """
            defmodule L do
              def f, do: 1
              def helper(x), do: x

              defmacro m do
                quote do
                  def run, do: unquote(__MODULE__).<caret>
                end
              end
            end
            """
        )

    fun testCompletionAfterAnUnquotedErlangModuleOffersWhatTheModuleItselfOffers() {
        val quoted = "defmodule L do\n  defmacro m do\n    quote(do: %s)\n  end\nend\n"
        configureWithSpecialForms(quoted.format(":math.<caret>"))
        val direct = completion()

        myFixture.configureByText("unquoted.ex", quoted.format("unquote(:math).<caret>"))

        assertTrue("`:math.` offers `pi`: $direct", direct.orEmpty().contains("pi"))
        assertEquals(direct, completion())
    }

    private fun completion(): List<String>? = myFixture.completionStringsAtCaret()?.sorted()

    /** What the call written [lookup] in [text] names as a module, with `Kernel.SpecialForms.__MODULE__/0` in source. */
    private fun lookupTexts(text: String, lookup: String): List<String> {
        configureWithSpecialForms(text)

        return firstLines(callWithText(lookup).maybeModularNameToModulars())
    }

    private fun resolvedAtCaretWithSpecialForms(text: String): List<String> {
        configureWithSpecialForms(text)

        return firstLines(resolvedCallsAtCaret())
    }

    private fun configureWithSpecialForms(text: String) {
        myFixture.addFileToProject("special_forms.ex", "defmodule Kernel.SpecialForms do\n  defmacro __MODULE__, do: nil\nend\n")
        myFixture.configureByText("lib.ex", text.trimIndent())
    }
}
