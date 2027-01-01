package org.elixir_lang.expander

import com.intellij.util.system.OS
import org.elixir_lang.ElixirLexer
import org.elixir_lang.expander.interpreter.Filelib
import org.elixir_lang.expander.interpreter.Filename
import org.elixir_lang.psi.ElixirTypes

/** The strings the Elixir [text] writes, with each `#{}` in one as `*`, or as `.` where it is the file's own folder, `__DIR__`. */
internal fun writtenStrings(text: CharSequence): Set<String> {
    val strings = LinkedHashSet<String>()
    // The text so far of each string, and of each interpolation in one, whose own strings are apart from it.
    val open = ArrayDeque<StringBuilder>()
    val lexer = ElixirLexer()
    lexer.start(text)

    while (true) {
        when (lexer.tokenType ?: break) {
            ElixirTypes.LINE_PROMOTER, ElixirTypes.HEREDOC_PROMOTER -> open.addLast(StringBuilder())
            ElixirTypes.LINE_TERMINATOR, ElixirTypes.HEREDOC_TERMINATOR -> open.removeLastOrNull()?.let { strings += it.toString() }
            ElixirTypes.INTERPOLATION_START -> open.addLast(StringBuilder())
            ElixirTypes.INTERPOLATION_END -> {
                val code = open.removeLastOrNull()
                open.lastOrNull()?.append(if (code?.toString()?.trim() == "__DIR__") '.' else '*')
            }
            else -> open.lastOrNull()?.append(lexer.tokenText)
        }
        lexer.advance()
    }

    return strings
}

/** The names a string may give the template at [path]: with all its extensions, and with the last taken off in turn, to none. */
internal class TemplateNames(path: String, private val os: OS) {
    private val folder = Filename.lowercaseDrive(path.substringBeforeLast('/'), os)
    private val names = generateSequence(path.substringAfterLast('/')) { name ->
        name.lastIndexOf('.').takeIf { it > 0 }?.let { name.substring(0, it) }
    }.toList()

    /** Whether [written], read as a path or a wildcard from the directory [from], names the template. */
    fun isNamedBy(written: String, from: String): Boolean {
        if (written.isBlank() || '\n' in written) return false
        val absolute = { path: String -> Filename.absolute(path, os) { from } }

        return try {
            Filelib(os, absolute, ::list, ::entry) {}.wildcard(written) { from }.mapNotNull(absolute).any(::isTemplate)
        } catch (_: Filelib.BadPattern) {
            false
        } catch (_: Filelib.Unanswered) {
            false
        }
    }

    private fun isTemplate(path: String): Boolean {
        val resolved = Filename.resolved(path, os) { entry(it).physical }

        return resolved is Filename.Resolved.At && entry(resolved.path) == FileEntry.File
    }

    /** What is in [directory] of what leads to the template: nothing else can match it. */
    private fun list(directory: String): List<DirectoryListing.Entry>? =
        when {
            directory == folder -> names.map { DirectoryListing.Entry(it, isDirectory = false) }
            holdsFolder(directory) ->
                listOf(DirectoryListing.Entry(folder.removePrefix(directory).trimStart('/').substringBefore('/'), isDirectory = true))
            else -> null
        }

    private fun entry(path: String): FileEntry =
        when {
            path == folder || holdsFolder(path) -> FileEntry.Directory(path)
            path.substringBeforeLast('/') == folder && path.substringAfterLast('/') in names -> FileEntry.File
            else -> FileEntry.Missing
        }

    private fun holdsFolder(directory: String): Boolean = folder.startsWith(directory.removeSuffix("/") + "/")
}
