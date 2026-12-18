package org.elixir_lang.ui.smoke

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class ShownLinesTest {
    @Test
    fun `a value running over lines at the end of the environment is not shown`() {
        val console = "cd /quoter\nexport A=1\nexport B=first\nsecond\n/bin/erl -s elixir\nErlang/OTP 29\n\niex(1)>"

        assertEquals("/bin/erl -s elixir\nErlang/OTP 29\niex(1)>", shownLines(console, "/bin/erl -s elixir"))
    }

    @Test
    fun `an environment with no command line after it is not shown`() {
        assertEquals("an environment with no command line after it", shownLines("cd /quoter\nexport A=first\nsecond", "/bin/erl"))
    }

    @Test
    fun `a console that starts with no environment is shown whole`() {
        assertEquals("/bin/elixir hello.exs\nhello", shownLines("/bin/elixir hello.exs\n\n  hello  ", "/bin/elixir hello.exs"))
    }
}
