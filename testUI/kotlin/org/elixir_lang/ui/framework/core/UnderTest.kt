package org.elixir_lang.ui.framework.core

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** What counts as under a home, with no IDE. */
class UnderTest {
    @Test
    fun `a file URL under the home is under it`() {
        assertTrue(under("file:///sdk/elixir/lib/elixir/ebin/Elixir.Enum.beam", "/sdk/elixir"))
    }

    @Test
    fun `a jar URL's root under the home is under it`() {
        assertTrue(under("jar:///sdk/erlang/lib/stdlib-6/ebin/lists.beam!/", "/sdk/erlang"))
    }

    @Test
    fun `a home with a trailing separator is the same home`() {
        assertTrue(under("file:///sdk/elixir/lib/a.beam", "/sdk/elixir/"))
    }

    @Test
    fun `a sibling home is not under it`() {
        assertFalse(under("file:///sdk/elixir-old/lib/a.beam", "/sdk/elixir"))
    }

    @Test
    fun `a home spelled with backslashes, as Windows prints a path, holds a path the file system spells with slashes`() {
        assertTrue(under("file://C:/sdk/elixir/lib/elixir/ebin/Elixir.Enum.beam", "C:\\sdk\\elixir"))
    }

    @Test
    fun `a sibling of a home spelled with backslashes is not under it`() {
        assertFalse(under("file://C:/sdk/elixir-old/lib/a.beam", "C:\\sdk\\elixir"))
    }
}
