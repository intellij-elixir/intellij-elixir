package org.elixir_lang.ui.smoke

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class WhileOnTest {
    private val set = mutableListOf<Boolean>()

    @Test
    fun `a read gives its value and the box is unticked after`() {
        assertEquals("read", whileOn({ set += it }) { "read" })
        assertEquals(listOf(true, false), set)
    }

    @Test
    fun `a read that fails is the failure and the box is unticked after`() {
        val failure = assertThrows<IllegalStateException> { whileOn({ set += it }) { error("no reading") } }
        assertEquals("no reading", failure.message)
        assertEquals(listOf(true, false), set)
    }

    @Test
    fun `a box applied before its dialog fails to close is unticked after`() {
        val failure = assertThrows<IllegalStateException> {
            whileOn({ ticked ->
                set += ticked
                check(!ticked) { "the dialog didn't close" }
            }) {}
        }
        assertEquals("the dialog didn't close", failure.message)
        assertEquals(listOf(true, false), set)
    }
}
