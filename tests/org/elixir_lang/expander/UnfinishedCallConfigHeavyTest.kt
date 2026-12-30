package org.elixir_lang.expander

/** Code that gives a call a value not known, in a config. */
class UnfinishedCallConfigHeavyTest : ConfigHeavyTestCase() {
    fun testAFileThatIsOnlyRead() = assertNotKnown(FILE_READS)

    /** Each of [values], set in a config, isn't known, and the key beside it stays known. */
    private fun assertNotKnown(values: List<String>) = assertEquals(
        values.joinToString("\n") { "$it: k=Configured k1=1" },
        values.joinToString("\n") { "$it: ${keysInOwnRoot("config :app, k: $it, k1: 1\n", listOf("k", "k1"))}" },
    )

    private companion object {
        const val TEXT = "System.get_env(\"X\", \"a\")"

        val FILE_READS = listOf(
            "File.stat(\"mix.exs\")",
            "File.lstat($TEXT)",
            "File.read_link($TEXT)",
            "File.read($TEXT)",
        )
    }
}
