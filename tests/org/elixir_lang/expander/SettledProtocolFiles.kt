package org.elixir_lang.expander

import com.intellij.psi.PsiFile
import com.intellij.psi.util.PsiTreeUtil
import org.elixir_lang.elixir_surface.LegManifest
import org.elixir_lang.psi.call.Call
import java.io.File

/** The files [LexicalAliases.protocolSettledBy] is asked about: a file for each row of `rows.txt`, and Elixir's own. */
internal object SettledProtocolFiles {
    private val DIRECTORY = File("testData/org/elixir_lang/expander/settled_protocol")

    /** The protocol each row's `defimpl` implements, by the row's name, as `rows.exs` had Elixir compile it. */
    val elixir: Map<String, String> by lazy {
        DIRECTORY.resolve("elixir-1.20.4.tsv").readLines().associate { it.split('\t').let { (name, module) -> name to module } }
    }

    /** A row: its file's [text], and whether the text may leave the protocol unsettled. */
    class Row(val name: String, val mayBeUnsettled: Boolean, val text: String)

    fun rows(): List<Row> {
        val preamble = DIRECTORY.resolve("preamble.ex").readText()

        return DIRECTORY.resolve("rows.txt").readText().split(Regex("^### ", RegexOption.MULTILINE)).filter { it.isNotEmpty() }
            .map { row ->
                val (name, code) = row.split("\n", limit = 2)

                Row(name.removeSuffix(" ?"), name.endsWith(" ?"), preamble + code)
            }
    }

    /** The text of each file of the leg's Elixir that has a `defimpl`, by its path. */
    fun elixirsOwn(): Map<String, String> {
        val lib = LegManifest.ebin().parentFile.parentFile

        return lib.walkTopDown().filter { it.extension == "ex" }.sorted()
            .associate { it.relativeTo(lib).invariantSeparatorsPath to it.readText().replace("\r\n", "\n") }
            .filterValues { "defimpl" in it }
    }

    fun defimpls(file: PsiFile): List<Call> =
        PsiTreeUtil.findChildrenOfType(file, Call::class.java).filter { it.functionName() == "defimpl" && it.doBlock != null }

    /** The `defimpl` of a row's [file] that the row is about. */
    fun rowsDefimpl(file: PsiFile): Call =
        PsiTreeUtil.findChildrenOfType(file, Call::class.java)
            .filter { it.functionName() == "defimpl" && ("for: Here" in it.text || "for:" !in it.text) && "Q.P, unquote" !in it.text }
            .minBy { it.textLength }
}
