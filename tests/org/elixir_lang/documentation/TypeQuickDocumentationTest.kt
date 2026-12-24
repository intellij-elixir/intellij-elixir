package org.elixir_lang.documentation

/** Quick Documentation of a type shows the `@typedoc` Elixir gives it. */
class TypeQuickDocumentationTest : QuickDocumentationTestCase() {
    fun testATypedocDocumentsTheNextTypeAndNoLaterOne() {
        val module = "@typedoc \"First.\"\n  @type a :: 1\n  @type b :: 2"

        assertDocumented("First.", "a", module)
        assertUndocumented("First.", "b", module)
    }

    /** Elixir discards the `@typedoc` above a private type, so the type after it has none. */
    fun testATypedocAboveAPrivateTypeIsNotTheNextTypes() =
        assertUndocumented("Private.", "t", "@typedoc \"Private.\"\n  @typep p :: 1\n  @type t :: p")

    /** A keyword list sets metadata beside the text written before it. */
    fun testMetadataAfterATypedocDoesNotHideIt() =
        assertDocumented("Text.", "t", "@typedoc \"Text.\"\n  @typedoc since: \"1.0.0\"\n  @type t :: 1")

    /** `nil` replaces the text before it with none. */
    fun testANilTypedocDocumentsNothing() =
        assertUndocumented("Text.", "t", "@typedoc \"Text.\"\n  @typedoc nil\n  @type t :: 1")

    /** Only a type takes a `@typedoc`, so a function or a callback between the two leaves it standing. */
    fun testATypedocReachesItsTypePastAFunctionAndACallback() =
        assertDocumented("Text.", "t", "@typedoc \"Text.\"\n  def f, do: 1\n  @callback c() :: 1\n  @type t :: 1")

    private fun assertDocumented(typedoc: String, type: String, body: String) {
        val documentation = documentationOf(type, body)

        assertTrue("Expected $typedoc of $type, got: $documentation", typedoc in documentation)
    }

    private fun assertUndocumented(typedoc: String, type: String, body: String) {
        val documentation = documentationOf(type, body)

        assertFalse("Expected no $typedoc of $type, got: $documentation", typedoc in documentation)
    }

    /** What a link to [type] of a module of [body] opens. */
    private fun documentationOf(type: String, body: String): String {
        myFixture.configureByText(
            "typed.ex",
            "defmodule Typed do\n  @moduledoc \"Types.\"\n  $body\nend\n\ndefmodule User do\n  def f, do: Ty<caret>ped\nend\n"
        )

        return myFixture.followedLinkAtCaret(project, "psi_element://t:Typed.$type/0").orEmpty()
    }
}
