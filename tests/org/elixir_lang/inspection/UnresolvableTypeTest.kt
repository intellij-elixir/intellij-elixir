package org.elixir_lang.inspection

import com.intellij.psi.MultiplePsiFilesPerDocumentFileViewProvider
import com.intellij.testFramework.fixtures.InjectionTestFixture
import org.elixir_lang.ElixirLanguage
import org.elixir_lang.beam.BeamLibraryTestCase
import org.elixir_lang.declaration.disableExpander
import org.elixir_lang.declaration.eachExpanderSetting
import org.elixir_lang.declaration.enableExpander
import org.elixir_lang.expander.TypeQualifierShapes.using
import org.elixir_lang.injection.checkHighlightingAfterInjecting
import org.elixir_lang.injection.expectedHighlighting
import org.elixir_lang.model.psi.config.withSigilInjection

class UnresolvableTypeTest : BeamLibraryTestCase() {
    override fun setUp() {
        super.setUp()
        myFixture.enableInspections(UnresolvableType::class.java)
    }

    fun testMissingTypeOnResolvedModuleFlagged() {
        // The walk's answer: with Run the expander on and no SDK, the module isn't known.
        disableExpander(myFixture.testRootDisposable)
        myFixture.configureByFiles("missing_type_on_resolved_module_flagged.ex", "other.ex")
        myFixture.checkHighlighting()
    }

    /** The type's name is written as Elixir writes it after its module, quoted where it is no identifier. */
    fun testMissingTypeWithAQuotedNameIsWrittenInQuotes() {
        // The walk's answer: with Run the expander on and no SDK, the module isn't known.
        disableExpander(myFixture.testRootDisposable)
        myFixture.configureByFiles("quoted_missing_type_on_resolved_module_flagged.ex", "other.ex")
        myFixture.checkHighlighting()
    }

    fun testResolvedTypeNotFlagged() {
        myFixture.configureByFiles("resolved_type_not_flagged.ex", "other.ex")
        myFixture.checkHighlighting()
    }

    fun testMissingLocalTypeFlagged() {
        myFixture.configureByFiles("missing_local_type_flagged.ex")
        myFixture.checkHighlighting()
    }

    fun testTypeVariableNotFlagged() {
        myFixture.configureByFiles("type_variable_not_flagged.ex")
        myFixture.checkHighlighting()
    }

    fun testSpecBareMissingTypeFlagged() {
        myFixture.configureByFiles("spec_bare_missing_type_flagged.ex")
        myFixture.checkHighlighting()
    }

    fun testTypeBodyUnboundVariableFlagged() {
        myFixture.configureByFiles("type_body_unbound_variable_flagged.ex")
        myFixture.checkHighlighting()
    }

    fun testSpecWhenBoundVariableNotFlagged() {
        myFixture.configureByFiles("spec_when_bound_variable_not_flagged.ex")
        myFixture.checkHighlighting()
    }

    fun testLocalTypeInReturnNotFlagged() {
        myFixture.configureByFiles("local_type_in_return_not_flagged.ex")
        myFixture.checkHighlighting()
    }

    fun testBuiltinTypeNotFlagged() {
        myFixture.configureByFiles("builtin_type_not_flagged.ex")
        myFixture.checkHighlighting()
    }

    fun testUnresolvableModuleNotFlaggedByTypeInspection() {
        myFixture.configureByFiles("unresolvable_module_not_flagged_by_type.ex")
        myFixture.checkHighlighting()
    }

    fun testNamedTypeLabelNotFlagged() {
        myFixture.configureByFiles("named_type_label_not_flagged.ex")
        myFixture.checkHighlighting()
    }

    /**
     * A named spec argument whose label happens to match the type it annotates, e.g. `my_id :: my_id()`, must still
     * resolve the `my_id()` on the right to the `@type my_id`. The label on the left must not shadow the type.
     */
    fun testSpecNamedArgLabelSameNameAsTypeNotFlagged() {
        myFixture.configureByFiles("spec_named_arg_label_same_name_as_type_not_flagged.ex")
        myFixture.checkHighlighting()
    }

    fun testSelfQualifiedTypeNotFlagged() {
        myFixture.configureByFiles("self_qualified_type_not_flagged.ex")
        myFixture.checkHighlighting()
    }

    fun testSpecHeadTypeReferenceNotFlagged() {
        myFixture.configureByFiles("spec_head_type_reference_not_flagged.ex")
        myFixture.checkHighlighting()
    }

    /**
     * `required(...)` and `optional(...)` are map-field optionality markers in a map type, not type usages
     * (they wrap the key type of a `%{... => ...}` association), so they must not be flagged as undefined types.
     */
    fun testMapFieldOptionalityNotFlagged() {
        myFixture.configureByFiles("map_field_optionality_not_flagged.ex")
        myFixture.checkHighlighting()
    }

    /**
     * A qualified type from a decompiled BEAM module (`:queue.queue()` from the Erlang stdlib) resolves to a
     * [org.elixir_lang.beam.psi.impl.TypeDefinitionImpl] built from the beam's type data, not to a source
     * `@type` [org.elixir_lang.psi.call.Call].
     */
    fun testBeamQualifiedTypeNotFlagged() {
        myFixture.configureByFiles("beam_qualified_type_not_flagged.ex")
        myFixture.checkHighlighting()
    }

    /** `queue.beam`'s types are read from its Erlang abstract code, so one it doesn't define is reported. */
    fun testBeamQualifiedMissingTypeFlagged() {
        // The walk's answer: with Run the expander on and no SDK, the module isn't known.
        disableExpander(myFixture.testRootDisposable)
        myFixture.configureByFiles("beam_qualified_missing_type_flagged.ex")
        myFixture.checkHighlighting()
    }

    /** `no_debug_info.beam` was compiled without `debug_info`, so its types aren't known: none is reported. */
    fun testBeamWithoutDebugInfoTypeNotFlagged() {
        myFixture.configureByFiles("beam_without_debug_info_type_not_flagged.ex")
        myFixture.checkHighlighting()
    }

    /** `from_core.beam` was compiled from Core Erlang, so its abstract code has no forms: none of its types is reported. */
    fun testBeamFromCoreErlangTypeNotFlagged() {
        myFixture.configureByFiles("beam_from_core_erlang_type_not_flagged.ex")
        myFixture.checkHighlighting()
    }

    /** With Run the expander on and no SDK, nothing places the alias, so its module isn't known: none is reported. */
    fun testAliasedModuleTypeNotFlaggedWithTheExpanderOnAndNoSdk() {
        enableExpander(myFixture.testRootDisposable)
        myFixture.configureByFiles("aliased_type_without_sdk_not_flagged.ex")
        myFixture.checkHighlighting()
    }

    fun testTemplateMissingTypeOnResolvedModuleFlagged() {
        // The walk's answer: with Run the expander on and no SDK, the module isn't known.
        disableExpander(myFixture.testRootDisposable)
        myFixture.withSigilInjection {
            myFixture.configureByFiles("template_missing_type_on_resolved_module_flagged.ex", "other.ex")
            myFixture.checkHighlightingAfterInjecting()
        }
    }

    fun testTemplateMissingTypeFlaggedWhenItsFragmentLostItsElixirRoot() {
        disableExpander(myFixture.testRootDisposable)
        myFixture.withSigilInjection {
            myFixture.configureByFiles("template_missing_type_on_resolved_module_flagged.ex", "other.ex")
            val expected = myFixture.expectedHighlighting()
            removeElixirRoots()
            myFixture.checkHighlightingAfterInjecting(expected)
        }
    }

    /** The name a typespec declares or specifies is no type it uses, whether or not its `::` is typed yet. */
    fun testAnUnfinishedTypespecsNameNotFlagged() {
        assertEquals(emptyMap<String, List<String>>(), UNFINISHED_TYPESPECS.associateWith(::reports).filterValues { it.isNotEmpty() })
    }

    fun testAFinishedTypespecsNameNotFlagged() {
        assertEmpty(reports("@spec add(integer, integer) :: integer"))
        assertEmpty(reports("@type pair(a) :: {a, a}"))
    }

    /** Elixir reads a head in parentheses as the head alone, and parentheses inside the types hide no type variable. */
    fun testATypespecWithParenthesesNotFlagged() {
        val typespecs = listOf(
            "@spec (add(integer)) :: integer",
            "@spec (add(a)) :: a when a: term",
            "@spec (+value) :: value when value: number",
            "@spec (add(a) :: a) when a: term",
            "@callback (fetch(term)) :: term",
            "@type (pair(a)) :: {a, a}",
            "@type (id) :: atom\n  @spec find(id()) :: id()",
            "@type t(a) :: {(atom | nil), a}",
            "@type t(a) :: (atom -> term) | a"
        )

        eachExpanderSetting(testRootDisposable) { setting ->
            assertEquals(setting, emptyMap<String, List<String>>(), typespecs.associateWith(::reports).filterValues { it.isNotEmpty() })
            assertEquals(setting, listOf("nope: Type 'nope/0' is not defined"), reports("@spec (add(nope)) :: integer"))
        }
    }

    fun testAnUndefinedTypeInAnUnfinishedTypespecFlagged() {
        assertEquals(listOf("nope: Type 'nope/0' is not defined"), reports("@spec add(nope)"))
        assertEquals(listOf("nope: Type 'nope/0' is not defined"), reports("@type foo = nope"))
    }

    fun testAVariableOfAnUnfinishedTypeNotFlagged() {
        assertEmpty(reports("@type pair(a) = {a, a}"))
        assertEmpty(reports("@type pair(a) = {a, b} when b: term"))
        assertEmpty(reports("@type pair(a) = a | nil"))
    }

    /** An unfinished `@type`'s variables are its own. */
    fun testAnotherTypesUseOfAnUnfinishedTypesVariableFlagged() {
        listOf("pair(a)", "pair(a) = {a, a}").forEach { unfinished ->
            assertEquals(unfinished, listOf("a: Type 'a/0' is not defined"), reports("@type other :: a\n  @type $unfinished"))
            assertEquals(unfinished, listOf("a: Type 'a/0' is not defined"), reports("@type $unfinished\n  @type other :: a"))
        }
    }

    /** A `@type`'s parameters are its own, as in Elixir. */
    fun testAnotherTypesParameterFlagged() {
        disableExpander(testRootDisposable)

        ANOTHER_TYPES_PARAMETER.forEach { (typespecs, reports) -> assertEquals(typespecs, reports, reports(typespecs)) }
    }

    /** `t()` is the type, as in Elixir, beside a variable `t` too. */
    fun testAnUndefinedTypeNamedLikeATypeVariableFlagged() {
        disableExpander(testRootDisposable)

        TYPES_NAMED_LIKE_A_VARIABLE.forEach { (typespecs, reports) -> assertEquals(typespecs, reports, reports(typespecs)) }
    }

    fun testATypeVariableRestrictedInAListNotFlagged() = eachExpanderSetting(testRootDisposable) { setting ->
        listOf("term", "var").forEach { type -> assertEmpty(setting, reports("@spec f(a) :: a when [a: $type]")) }
    }

    fun testAnUndefinedTypeBesideAVariableRestrictedInAListFlagged() {
        disableExpander(testRootDisposable)

        assertEquals(listOf("nope: Type 'nope/0' is not defined"), reports("@spec f(a) :: nope when [a: term]"))
    }

    fun testATypeNamedLikeAnotherTypesParameterNotFlagged() {
        myFixture.addFileToProject("t.ex", "defmodule T do\n  @type box(t) :: t\n  @type t :: term\nend\n")

        eachExpanderSetting(testRootDisposable) { setting -> assertEmpty(setting, reports("@type a :: T.t()")) }
    }

    /** A bare name in a `quote` is a variable, and hides no type. */
    fun testATypeOfAUseAfterAVariableOfItsNameNotFlagged() {
        myFixture.addFileToProject("q.ex", using("Q", "t = 1\n      t\n      @type t :: term"))

        assertUsedTypeNotFlagged()
    }

    fun testATypeOfAUseInNestedIfsNotFlagged() {
        myFixture.addFileToProject(
            "q.ex",
            using("Q", "if true do\n        unless false do\n          @type t :: term\n        end\n      end")
        )

        assertUsedTypeNotFlagged()
    }

    /** `t`, which `use Q` writes, isn't reported where its module names it, nor in the module that uses it. */
    private fun assertUsedTypeNotFlagged() {
        myFixture.addFileToProject("u.ex", "defmodule U do\n  use Q\nend\n")

        eachExpanderSetting(testRootDisposable) { setting ->
            assertEmpty(setting, reports("@type a :: U.t()"))
            assertEmpty(setting, reports("use Q\n  @type a :: t()"))
        }
    }

    fun testABuiltinTypeWithNoErlangModuleNotFlagged() = eachExpanderSetting(testRootDisposable) { setting ->
        assertEmpty(setting, reports("@spec f(integer()) :: term"))
    }

    fun testATypeBesideAnUnfinishedOneNotFlagged() = eachExpanderSetting(testRootDisposable) { setting ->
        assertEmpty(setting, reports("@type foo\n  @type bar :: term\n  @spec f(bar()) :: term"))
    }

    fun testATypeWrittenAboveItInAQuoteNotFlagged() = eachExpanderSetting(testRootDisposable) { setting ->
        assertEmpty(setting, reports("defmacro m do\n    quote do\n      @type t :: term\n      @type a :: t()\n    end\n  end"))
    }

    /** What `args` holds decides whether the type is `t/0`. */
    fun testATypeBesideOneOfItsNameWhoseArityIsNotKnownNotFlagged() {
        disableExpander(testRootDisposable)

        assertEmpty(reports("args = [{:a, [], nil}]\n  @type t(unquote_splicing(args)) :: term\n  @type a :: t()"))
    }

    /** An `unquote` in a typespec is code, not a type. */
    fun testAnUnquoteInATypeNotFlagged() = eachExpanderSetting(testRootDisposable) { setting ->
        assertEmpty(setting, reports("@type unquote(name) :: unquote(type)"))
        assertEmpty(setting, reports("@spec unquote(name)(unquote(type)) :: {unquote(type), term}"))
    }

    /** `_ =` before a `use` leaves the types it writes. */
    fun testATypeOfAUseWhoseValueIsMatchedNotFlagged() {
        myFixture.addFileToProject("q.ex", using("Q"))

        assertEmpty(reports("_ = use Q\n  @spec f(t()) :: t()"))
    }

    /** No value in an `if` a `use` writes hides the types written with it, nor makes an undefined one pass. */
    fun testATypeOfAUseWithAnIfNotFlagged() {
        val quotes = listOf(":ok", "1", "[1]", "{:ok, 1}", "\"s\"", "Foo", "%Foo{}").flatMap { value ->
            listOf(
                "if true do\n        $value\n      end\n      @type t :: term",
                "if true do\n        $value\n        @type t :: term\n      end"
            )
        }
        quotes.forEachIndexed { index, quoted -> myFixture.addFileToProject("q$index.ex", using("Q$index", quoted)) }

        val wrong = mutableMapOf<String, List<String>>()
        eachExpanderSetting(testRootDisposable) { setting ->
            quotes.forEachIndexed { index, quoted ->
                val reports = reports("use Q$index\n  @spec f(t(), M.t()) :: nope()")
                if (reports != listOf("nope: Type 'nope/0' is not defined")) wrong["$setting: $quoted"] = reports
            }
        }

        assertEquals(emptyMap<String, List<String>>(), wrong)
    }

    /** An unfinished `@type` defines no type, as in Elixir. */
    fun testAUseOfAnUnfinishedTypeFlagged() {
        assertEquals(listOf("foo: Type 'foo/0' is not defined"), reports("@type foo\n  @spec add(foo()) :: integer"))
    }

    fun testAFunctionTypesParameterNotFlagged() {
        val typespecs = listOf(
            "@type acc :: term\n  @type reducer :: (acc -> term)",
            "@type acc :: term\n  @type reducer :: (atom, acc -> acc)",
            "@type acc :: term\n  @type reducer :: ((acc) -> acc)",
            "@type reducer(acc) :: (acc -> acc)",
            "@spec map((a -> b)) :: b when a: term, b: term",
            "@type thunk :: (-> term)",
            "@type any_arity :: (... -> term)",
            "@type any_arity :: ((...) -> term)"
        )

        eachExpanderSetting(testRootDisposable) { setting ->
            assertEquals(setting, emptyMap<String, List<String>>(), typespecs.associateWith(::reports).filterValues { it.isNotEmpty() })
        }
    }

    fun testAnUndefinedTypeOfAFunctionTypesParameterFlagged() = eachExpanderSetting(testRootDisposable) { setting ->
        listOf("(nope -> term)", "((nope) -> term)").forEach { type ->
            assertEquals("$setting $type", listOf("nope: Type 'nope/0' is not defined"), reports("@type reducer :: $type"))
        }
    }

    /** The inspection's reports in a module of [typespec], each as `<reported text>: <message>`. */
    private fun reports(typespec: String): List<String> {
        myFixture.configureByText("m.ex", "defmodule M do\n  $typespec\nend\n")

        return myFixture.doHighlighting()
            .filter { it.inspectionToolId == "UnresolvableType" }
            .map { "${it.text}: ${it.description}" }
    }

    private fun removeElixirRoots() {
        val injected = InjectionTestFixture(myFixture).getAllInjections().map { (_, file) -> file }
        assertNotEmpty(injected)
        val roots = MultiplePsiFilesPerDocumentFileViewProvider::class.java.getDeclaredField("myRoots")
        roots.isAccessible = true

        for (file in injected) {
            val viewProvider = file.viewProvider as MultiplePsiFilesPerDocumentFileViewProvider
            (roots.get(viewProvider) as MutableMap<*, *>).remove(ElixirLanguage)
            assertFalse(viewProvider.allFiles.any { it.language == ElixirLanguage })
        }
    }

    fun testDocCodeBlockTypeNotFlagged() {
        myFixture.withSigilInjection {
            myFixture.configureByFiles("doc_code_block_type_not_flagged.ex", "other.ex")
            myFixture.checkHighlighting()
        }
    }

    override fun getTestDataPath(): String =
        "testData/org/elixir_lang/inspection/unresolvable_type"

    internal companion object {
        /** Typespecs that name another's parameter, and what is reported in them. */
        val ANOTHER_TYPES_PARAMETER: Map<String, List<String>> = mapOf(
            "@type box(a) :: a\n  @type other :: a" to listOf("a: Type 'a/0' is not defined"),
            "@type other :: a\n  @type box(a) :: a" to listOf("a: Type 'a/0' is not defined"),
            "@type box(a) :: a\n  @spec f(a) :: a" to List(2) { "a: Type 'a/0' is not defined" },
        )

        /** Typespecs that name a type as one of their variables is named, and what is reported in them. */
        val TYPES_NAMED_LIKE_A_VARIABLE: Map<String, List<String>> = mapOf(
            "@type box(t) :: {t(), t}" to listOf("t: Type 't/0' is not defined"),
            "@spec f(t) :: t when t: t()" to listOf("t: Type 't/0' is not defined"),
            "@type dest :: pid\n  @spec f(dest) :: dest when dest: dest()" to emptyList(),
            "@spec f(module) :: module when module: module()" to emptyList(),
        )

        /** Each typespec attribute with no `::`: its name alone, with arguments, with a `when`, and with a `=` for the `::`. */
        val UNFINISHED_TYPESPECS: List<String> =
            listOf("spec", "callback", "macrocallback", "type", "typep", "opaque").flatMap { attribute ->
                val withArguments = if (attribute in listOf("type", "typep", "opaque")) "pair(a, b)" else "add(integer, term)"

                listOf("foo", withArguments, "pair(a) when a: term", "foo = term", "foo = term | nil").map { "@$attribute $it" }
            }
    }
}
