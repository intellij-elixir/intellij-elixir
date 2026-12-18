package org.elixir_lang.sdk.elixir

import org.elixir_lang.junit.UnitTestCase

class ElixirAppVersionTest : UnitTestCase() {
    fun testSimpleVersion() = assertEquals("1.15.7", ElixirApp.vsn(app("1.15.7")))

    fun testPreReleaseVersion() = assertEquals("1.20.0-rc.0", ElixirApp.vsn(app("1.20.0-rc.0")))

    fun testDevVersion() = assertEquals("1.21.0-dev", ElixirApp.vsn(app("1.21.0-dev")))

    fun testWhitespaceAroundTheKeyAndValue() =
        assertEquals(
            "1.16.2",
            ElixirApp.vsn(
                """
                {application, elixir, [
                  { vsn ,  "1.16.2"  },
                  {modules, []}
                ]}.
                """.trimIndent(),
            ),
        )

    fun testNoVsn() =
        assertNull(
            ElixirApp.vsn(
                """
                {application, elixir, [
                  {description, "elixir"},
                  {modules, []}
                ]}.
                """.trimIndent(),
            ),
        )

    fun testEmptyFile() = assertNull(ElixirApp.vsn(""))

    private fun app(vsn: String): String =
        """
        {application, elixir, [
          {description, "elixir"},
          {vsn, "$vsn"},
          {modules, []},
          {registered, []},
          {applications, [kernel, stdlib]}
        ]}.
        """.trimIndent()
}
