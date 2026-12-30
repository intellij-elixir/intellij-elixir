package org.elixir_lang.model.psi.module

import com.intellij.openapi.fileEditor.FileDocumentManager
import org.elixir_lang.PlatformTestCase
import org.elixir_lang.code_insight.renameTargetAtCaret
import org.elixir_lang.declaration.eachExpander

/** A test that renames a module from its declaration, with "Run the expander" off, then on. */
abstract class ModuleRenameTestCase : PlatformTestCase() {
    /**
     * A file that names the module [old] `defmodule`, `defprotocol` or `Module.create/3` declares, there or in [declaring],
     * another file, and what a rename of it to [new] writes in place of each text of [written], every time it is there.
     */
    protected class Source(
        val text: String,
        val old: String,
        val new: String,
        vararg val written: Pair<String, String>,
        val declaring: String? = null,
    ) {
        val renamed: String
            get() = written.fold(declared(text)) { renamed, (from, to) ->
                check(from in renamed) { "no `$from` in $renamed" }
                renamed.replace(from, to)
            }

        val declaringRenamed: String? get() = declaring?.let(::declared)

        /** [text] with [old]'s name in its declaration as [new]. */
        private fun declared(text: String): String =
            FORMS.fold(text) { declared, (before, after) -> declared.replace("$before$old$after", "$before$new$after") }

        /** [text] with the caret in the name [old] is declared by, or as it is where it isn't declared there. */
        fun atDeclaration(text: String): String =
            FORMS.fold(text) { marked, (before, after) ->
                marked.replaceFirst("$before$old$after", "$before${old.dropLast(1)}<caret>${old.last()}$after")
            }

        private companion object {
            /** What is around the name in each form that declares a module. */
            val FORMS = listOf("defmodule " to " do", "defprotocol " to " do", "Module.create(" to ", ")
        }
    }

    /** The answers of [ask] with the caret at the declaration [source] renames, with the setting off, then on. */
    protected fun <T> offAndOn(source: Source, ask: () -> T): List<T> {
        val answers = mutableListOf<T>()
        eachExpander(module, testRootDisposable) {
            myFixture.configureByText(USAGES, source.atDeclaration(source.text))
            source.declaring?.let { myFixture.configureByText(DECLARING, source.atDeclaration(it)) }
            answers += ask()
        }

        return answers
    }

    /** The files of [source] once a rename has written them. */
    protected fun renamed(source: Source): String {
        myFixture.renameTargetAtCaret(source.new)

        return listOfNotNull(USAGES, DECLARING.takeIf { source.declaring != null }).joinToString(BETWEEN) { path ->
            FileDocumentManager.getInstance().getDocument(myFixture.findFileInTempDir(path))!!.text
        }
    }

    /** The files of [source] as its rename should write them. */
    protected fun expected(source: Source): String = listOfNotNull(source.renamed, source.declaringRenamed).joinToString(BETWEEN)

    protected companion object {
        const val USAGES = "usages.ex"
        private const val DECLARING = "declaring.ex"
        private const val BETWEEN = "\n"

        /** The text of each of [names], a module whose `name/0` gives its name. */
        fun modules(vararg names: String): String = names.joinToString("") { module(it, "def name, do: __MODULE__") }

        /** The text of the module [name] with the lines of [body], and a blank line. */
        fun module(name: String, vararg body: String): String =
            "defmodule $name do\n${body.joinToString("\n") { it.removeSuffix("\n") }.trimEnd().prependIndent("  ")}\nend\n\n"
    }
}
