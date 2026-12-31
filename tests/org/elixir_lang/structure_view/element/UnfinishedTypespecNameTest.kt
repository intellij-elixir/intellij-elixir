package org.elixir_lang.structure_view.element

import org.elixir_lang.PlatformTestCase
import org.elixir_lang.psi.ElixirFile
import org.elixir_lang.structure_view.structureViewElements

/** The Structure view names a callback or type by its head while its `::` isn't typed yet. */
class UnfinishedTypespecNameTest : PlatformTestCase() {
    fun testACallback() = assertEquals(listOf("fetch/1"), callbacks("@callback fetch(term)"))

    fun testAMacroCallback() = assertEquals(listOf("build/1"), callbacks("@macrocallback build(term)"))

    /** `@callback unquote(spec)` computes its head, so it has no name to show. */
    fun testAWhollyComputedCallback() = assertEquals(listOf("?/-1"), callbacks("@callback unquote(spec)"))

    fun testAnOpaqueType() = assertEquals(listOf("foo"), types("@opaque foo"))

    fun testAnOpaqueTypesBodyIsNotShown() = assertEquals(listOf("foo"), types("@opaque foo :: term"))

    fun testAType() = assertEquals(listOf("foo"), types("@type foo"))

    private fun callbacks(typespec: String): List<String?> =
        structureViewElements<Callback>(module(typespec)).map { it.presentation.presentableText }

    private fun types(typespec: String): List<String?> =
        structureViewElements<Type>(module(typespec)).map { it.presentation.presentableText }

    private fun module(typespec: String): ElixirFile =
        myFixture.configureByText("m.ex", "defmodule M do\n  $typespec\nend\n") as ElixirFile
}
