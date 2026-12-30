package org.elixir_lang.util

import org.elixir_lang.junit.LightTestCase
import org.elixir_lang.junit.onPooledThread
import java.io.IOException

class ReadActionsTest : LightTestCase() {
    fun testAPooledThreadGetsTheCheckedExceptionTheActionThrew() {
        val thrown = IOException("thrown inside the read action")

        val failure = onPooledThread { runCatching { ReadActions.compute { throw thrown } }.exceptionOrNull() }

        assertSame(thrown, failure)
    }
}
