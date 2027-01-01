package org.elixir_lang.expander

import com.intellij.openapi.vfs.VirtualFile
import com.intellij.util.system.OS
import org.elixir_lang.expander.interpreter.Filename
import org.elixir_lang.expander.interpreter.atom
import org.elixir_lang.language_level.ElixirLanguageFeature
import org.elixir_lang.language_level.ElixirLanguageLevel
import org.elixir_lang.language_level.isElixirFrom
import java.io.File

/**
 * Code that gives a call a value not known, which the expander can't finish, in a config and in a module's body.
 *
 * The rows are the files of `testData/org/elixir_lang/expander/unfinished_call`, each row a header and an Elixir text:
 *
 * ```
 * #--- pair config module; writes module-late
 * ```
 *
 * A `pair` is run as a writer, whose write the text holds as `WRITE`, and as its harmless pair, with `:ok` there. The
 * writer leaves the read in doubt, and the pair doesn't. Of a `writes` row the pair isn't asked, as it may be in doubt
 * too. A `harmless` row leaves no doubt. After the kind come the places the text is run in, by [Place]. A line `#+++`
 * starts another file of the project, `#+++ w` the modules the text needs before it and `#+++ config` the config
 * beside a module. A name in capitals stands for a text of `fragments.exs`. A header that starts with `since:` or
 * `before:` and an [ElixirLanguageFeature], or an Elixir version, is run only on a leg with it, or without it.
 */
class UnfinishedCallConfigHeavyTest : ConfigHeavyTestCase() {
    fun testACallThatChangesNothing() = assertNotKnown(CALLS_THAT_CHANGE_NOTHING)

    fun testAFileThatIsOnlyRead() = assertNotKnown(FILE_READS)

    fun testACallThatChangesNothingInAModule() = assertEquals(
        CALLS_THAT_CHANGE_NOTHING.joinToString("\n") { "$it: unknown <root> nil" },
        CALLS_THAT_CHANGE_NOTHING.joinToString("\n") { call ->
            val value = inOwnRoot {
                val root = project(A to "${WALK}defmodule A do\n  @v $call\n  @c File.cwd!()\n  @s Module.get_attribute(__MODULE__, :g)\n  def f, do: {@v, @c, @s}\nend\n")
                val attributes = ProjectModules.results(expansion(holder, psi(root, A))).single { it.module == "Elixir.A" }.attributes.final

                listOf("v", "c", "s").joinToString(" ") { rendered(attributes[it]).replace("\"${rootPath(root)}\"", "<root>") }
            }

            "$call: $value"
        },
    )

    fun testAPrintInAConfig() = assertEquals("k=1", keys("IO.puts(\"x\")\nconfig :app, k: 1\n", "k"))

    /** Both modules need the project's folder, which a config that may have changed it leaves unknown. */
    fun testAModuleBesideAConfigThatCannotBeWorkedOut() {
        assertEquals("known compiled", besideAConfig("config :app, k: Base.decode64!($TEXT)\n"))
        assertEquals("in doubt stopped", besideAConfig("File.write!(\"out\", $TEXT)\n"))
    }

    /** What is known of the folder in a module beside a config that imports [dev], and how one that logs ended. */
    private fun besideAConfig(dev: String): String = inOwnRoot {
        val root = project(
            CONFIG to "import Config\nimport_config \"dev.exs\"\n",
            DEV to "import Config\n$dev",
            A to "defmodule A do\n  @t File.cwd!()\n  def t, do: @t\nend\n",
            "lib/logs.ex" to "defmodule Logs do\n  require Logger\n  def f, do: Logger.info(\"x\")\nend\n",
        )
        val folder = ProjectModules.results(expansion(holder, psi(root, A))).single().attributes.final["t"]
        val ended = ProjectModules.results(expansion(holder, psi(root, "lib/logs.ex"))).single().ended

        "${if (rendered(folder) == "\"${rootPath(root)}\"") KNOWN else IN_DOUBT} ${if (ended == ExpansionResult.Ended.Compiled) "compiled" else "stopped"}"
    }

    /** The run's paths have a Windows drive lowercased. */
    private fun rootPath(root: VirtualFile): String = Filename.lowercaseDrive(root.path, OS.CURRENT)

    /** Each of [values], set in a config, isn't known, and the key beside it stays known. */
    private fun assertNotKnown(values: List<String>) = assertEquals(
        values.joinToString("\n") { "$it: k=Configured k1=1" },
        values.joinToString("\n") { "$it: ${keysInOwnRoot("${WALK}config :app, k: $it, k1: 1\n", listOf("k", "k1"))}" },
    )

    fun testACallThatMayWrite() = assertRows { it.isConfig }

    fun testACallThatMayWriteInAModule() = assertRows { !it.isConfig }

    private fun assertRows(takes: (Place) -> Boolean) {
        val runs = rows().flatMap { row -> row.runs.filter { takes(it.place) }.map { row to it } }
        val expected = StringBuilder()
        val actual = StringBuilder()

        for ((row, run) in runs) {
            val writers = when (run.kind) {
                "pair" -> listOf(true, false)
                "writes" -> listOf(true)
                else -> listOf(false)
            }

            for (writes in writers) {
                val name = "${row.name} ${run.place} ${if (writes) "writer" else "harmless"}"
                val answer = runCatching { inOwnRoot { run.place.answer(row, writes) } }.getOrElse { "threw $it" }
                expected.appendLine("$name: ${if (writes) IN_DOUBT else KNOWN}")
                actual.appendLine("$name: $answer")
            }
        }

        assertEquals(expected.toString(), actual.toString())
    }

    /** Where a row's text is run: a name, then what the header adds to it by `-`. */
    private inner class Place(private val header: String) {
        private val name = header.substringBefore('-')
        private val additions = header.split('-').drop(1)
        val isConfig get() = name == "config"

        override fun toString() = header

        fun answer(row: Row, writes: Boolean): String {
            val files = row.files.toMutableMap()
            val needed = files.remove("w").orEmpty()
            val body = body(row.body)
            val config = files.remove("config")

            if (isConfig) {
                val text = when {
                    "alone" in additions -> body
                    "last" in additions -> "import Config\n$needed$body"
                    "body" in additions -> "import Config\ndefmodule Cfg do\n${body}end\n$ZZ"
                    else -> "import Config\n$needed$body$ZZ"
                }

                return config(sources(files + (CONFIG to text), writes))
            }

            val module = when (name) {
                "attribute" -> "Module.get_attribute(__MODULE__, :g)"
                "exists" -> "File.exists?(\"written\")"
                else -> "File.cwd!()"
            }.let { "defmodule A do\n$body@t $it\ndef t, do: @t\nend\n" }

            files += when {
                "other" in additions -> listOf("lib/w.ex" to needed, A to module)
                else -> listOf(A to needed + module)
            }
            files += CONFIG to (config ?: "import Config\n")

            val sources = sources(files, writes)

            return if ("dependency" in additions) module(inADependency(sources), DEPENDENCY) else module(sources, "")
        }

        /** [sources] with those in `lib` a dependency's, built in two envs, so which of them its config was read in isn't known. */
        private fun inADependency(sources: Array<Pair<String, String>>): Array<Pair<String, String>> {
            val builds = listOf("dev", "test").map { env ->
                "_build/$env/lib/dep/ebin/dep.app" to "{application, dep, [{vsn, \"0.1.0\"}, {modules, []}]}.\n"
            }

            return arrayOf(
                "mix.exs" to mixExs("deps: [{:dep, \"~> 0.1\"}]"),
                "${DEPENDENCY}mix.exs" to MIX_EXS.replace("App", "Dep").replace(":app", ":dep"),
                *builds.toTypedArray(),
                *sources.map { (path, text) -> (if (path.startsWith("lib/")) DEPENDENCY + path else path) to text }.toTypedArray(),
            )
        }

        /** [text] with the ending and the decode where the place has them. */
        private fun body(text: String): String {
            val ending = additions.singleOrNull { it == "atom" || it == "try" }?.let { "ENDING_${it.uppercase()}" }

            return text.lines().joinToString("") { line ->
                when (line.trim()) {
                    "ENDING" -> "$ending\n"
                    "EARLY", "MIDDLE", "LATE" -> if (line.lowercase() in additions) "_ = DECODE\n" else ""
                    else -> "$line\n"
                }
            }
        }

        private fun sources(files: Map<String, String>, writes: Boolean): Array<Pair<String, String>> =
            files.map { (path, text) ->
                val write = if (path.startsWith("lib/")) "File.cd!(\"lib\")" else "File.write!(\"written\", \"x\")"

                path to expand(text, mapOf("WRITE" to if (writes) write else ":ok", "PUT" to if (writes) "Module.put_attribute(m, n, 1)" else "{m, n}"))
            }.toTypedArray()

        private fun config(sources: Array<Pair<String, String>>): String {
            val root = project(*sources)
            val table = table(root.findFileByRelativePath("lib/reader.ex")!!) ?: return "no table"

            return when {
                table.declined -> IN_DOUBT
                table.unknown -> "raised"
                ZZ !in sources.single { it.first == CONFIG }.second -> KNOWN
                table.of("app", atom("zz")) is AppEnvValue.Declared -> KNOWN
                else -> "zz not known"
            }
        }

        /** What is known in `lib/a.ex` of the project in [folder]. */
        private fun module(sources: Array<Pair<String, String>>, folder: String): String {
            val root = project(*sources)
            val read = ProjectModules.results(expansion(holder, psi(root, folder + A))).singleOrNull { it.module == "Elixir.A" } ?: return "no module"

            return when (val value = rendered(read.attributes.final["t"])) {
                "unknown", "no-attribute" -> IN_DOUBT
                "nil", "\"${"${rootPath(root)}/$folder".trimEnd('/')}\"" -> KNOWN
                else -> value
            }
        }
    }

    private class Run(val kind: String, val place: Place)

    /** The row at [name], a file and a line: what is run of its [body], and the other [files], by path. */
    private class Row(val name: String, val runs: List<Run>, val body: String, val files: Map<String, String>)

    private fun rows(): List<Row> =
        DIRECTORY.listFiles()!!.sorted().filterNot { it.name == FRAGMENTS }.flatMap { file ->
            blocks(file).mapNotNull { (line, header, text) ->
                val (conditions, kinds) = header.split(' ').partition { ':' in it }
                if (!conditions.all(::isOnLeg)) return@mapNotNull null

                val runs = kinds.joinToString(" ").split("; ").flatMap { part ->
                    val words = part.split(' ')

                    words.drop(1).map { Run(words.first(), Place(it)) }
                }
                val parts = text.split(FILE_HEADER)
                val paths = FILE_HEADER.findAll(text).map { it.groupValues[1] }.toList()

                Row("${file.name}:$line", runs, parts.first().trimEnd('\n'), paths.zip(parts.drop(1).map { it.trimEnd('\n') + "\n" }).toMap())
            }
        }

    private fun isOnLeg(condition: String): Boolean {
        val (word, what) = condition.split(':')
        val isSince =
            if (what.first().isDigit()) isElixirFrom(legLevel(), ElixirLanguageLevel.of(what))
            else ElixirLanguageFeature.valueOf(what).isSufficient(legLevel())

        return isSince == (word == "since")
    }

    private companion object {
        val DIRECTORY = File("testData/org/elixir_lang/expander/unfinished_call")
        const val FRAGMENTS = "fragments.exs"
        val FILE_HEADER = Regex("^#\\+\\+\\+ (\\S+)\n", RegexOption.MULTILINE)
        const val ROW_HEADER = "#--- "

        const val A = "lib/a.ex"
        const val DEPENDENCY = "deps/dep/"
        const val ZZ = "config :app, zz: 1\n"
        const val TEXT = "System.get_env(\"X\", \"a\")"
        const val DECODE = "d = Base.decode64!($TEXT)"
        const val B = "b = System.get_env(\"K\") == \"b\""

        /** `W.go/2` walks a text a byte at a time and gives its bytes. */
        const val WALK = "defmodule W do\n  def go(<<c, r::binary>>, acc), do: go(r, [c | acc])\n  def go(<<>>, acc), do: for(c <- acc, do: c)\nend\n\n"

        val CALLS_THAT_CHANGE_NOTHING = listOf(
            "Base.decode64!($TEXT)",
            "Base.decode16!($TEXT, case: :mixed)",
            "Base.url_decode64!($TEXT, padding: false)",
            "Base.encode64($TEXT)",
            "String.upcase($TEXT)",
            "String.trim($TEXT)",
            "String.slice($TEXT, 0, 20)",
            "String.length($TEXT)",
            "Enum.map(String.split($TEXT, \",\"), &String.trim/1)",
            "Enum.map(String.split($TEXT, \",\"), fn x -> String.trim(x) end)",
            "Enum.reject(String.split($TEXT, \",\"), &(&1 == \"\"))",
            "Enum.join(String.split($TEXT, \",\"), \"-\")",
            "Macro.underscore($TEXT)",
            "Float.parse($TEXT)",
            "URI.encode_www_form($TEXT)",
            "W.go($TEXT, [])",
            "($DECODE; if d == \"b\", do: d, else: $TEXT)",
            "($DECODE; $B; case b do true -> d; false -> $TEXT end)",
            "($DECODE; $B; case d do x when b -> x; _ -> $TEXT end)",
            "(ds = for(_ <- 1..100, do: Base.decode64!($TEXT)); $B; case b do true -> ds; false -> $TEXT end)",
            "(try do Base.decode64!($TEXT) rescue _ -> :error end)",
            "(try do Base.decode64!($TEXT) rescue x -> x.message end)",
        )

        val FILE_READS = listOf(
            "File.ls($TEXT)",
            "File.ls!(\"lib\")",
            "File.stat(\"mix.exs\")",
            "File.lstat($TEXT)",
            "File.read_link($TEXT)",
            "File.read($TEXT)",
        )

        const val IN_DOUBT = "in doubt"
        const val KNOWN = "known"

        val FRAGMENT_TEXTS = blocks(File(DIRECTORY, FRAGMENTS)).associate { (_, name, text) -> name to text.trimEnd('\n') }
        val NAME = Regex("\\b([A-Z]+_FOR)_([A-Z]\\w*)|\\b[A-Z][A-Z0-9_]*[A-Z0-9]\\b")

        /** [text] with each name in capitals that stands for a text, in [own] or the fragments, replaced by it. */
        fun expand(text: String, own: Map<String, String>): String =
            NAME.replace(text) { match ->
                val (generic, type) = match.destructured
                val fragment = if (type.isEmpty()) own[match.value] ?: FRAGMENT_TEXTS[match.value] else FRAGMENT_TEXTS.getValue(generic).replace("TYPE", type)

                fragment?.let { expand(it, own) } ?: match.value
            }

        /** Each block of [file]: its header's line, the header and the text up to the next. */
        fun blocks(file: File): List<Triple<Int, String, String>> {
            val lines = file.readLines()
            val headers = lines.indices.filter { lines[it].startsWith(ROW_HEADER) }

            return headers.mapIndexed { index, line ->
                val end = headers.getOrElse(index + 1) { lines.size }

                Triple(line + 1, lines[line].removePrefix(ROW_HEADER), lines.subList(line + 1, end).joinToString("") { "$it\n" })
            }
        }
    }
}
