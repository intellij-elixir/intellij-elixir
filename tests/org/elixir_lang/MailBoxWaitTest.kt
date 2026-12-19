package org.elixir_lang

import com.ericsson.otp.erlang.OtpErlangAtom
import com.ericsson.otp.erlang.OtpErlangExit
import org.elixir_lang.mail_box.WaitingMatcher
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test

class MailBoxWaitTest {
    @Test
    fun timedWaitUnwrapsExecutionException() {
        val waitingMatcher = WaitingMatcher { null }
        val exit = OtpErlangExit("noconnection")
        waitingMatcher.completeExceptionally(exit)

        val thrown = assertThrows(OtpErlangExit::class.java) {
            awaitWaitingMatcher(waitingMatcher, 100)
        }

        assertSame(exit, thrown)
    }

    @Test
    fun timedWaitConvertsTimeout() {
        val waitingMatcher = WaitingMatcher { null }

        val thrown = assertThrows(OtpErlangExit::class.java) {
            awaitWaitingMatcher(waitingMatcher, 0)
        }

        assertEquals(OtpErlangAtom("timeout"), thrown.reason())
    }
}
