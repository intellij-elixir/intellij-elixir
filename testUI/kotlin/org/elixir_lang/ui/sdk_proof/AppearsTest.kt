package org.elixir_lang.ui.sdk_proof

import org.elixir_lang.ui.sdk_settings.appears
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/** What a wait on a read of the IDE makes of the read's failures, with no IDE. */
class AppearsTest {
    private companion object {
        val TICK = 10.milliseconds
        val WAIT = 100.milliseconds
    }

    @Test
    fun `a read that holds on a later poll holds`() {
        var polls = 0
        assertTrue(appears("a read", 5.seconds, TICK) { ++polls == 3 })
    }

    @Test
    fun `a read that throws and then holds holds`() {
        var polls = 0
        assertTrue(appears("a read", 5.seconds, TICK) { if (++polls == 1) error("not yet") else true })
    }

    @Test
    fun `a read that completes and never holds is an absence`() {
        assertFalse(appears("a read", WAIT, TICK) { false })
    }

    @Test
    fun `a read that throws until the wait ends fails with its failure instead of reporting an absence`() {
        val thrown = assertThrows(IllegalStateException::class.java) {
            appears("a read", WAIT, TICK) { error("the read failed") }
        }
        assertEquals("the read failed", thrown.message)
    }

    @Test
    fun `a read that threw and then completed without holding is an absence`() {
        var polls = 0
        assertFalse(appears("a read", WAIT, TICK) { if (++polls == 1) error("not yet") else false })
    }
}
