package org.elixir_lang.local_quick_fix

import com.intellij.codeInspection.ProblemDescriptor
import com.intellij.modcommand.ModCommand
import com.intellij.modcommand.ModCommandQuickFix
import com.intellij.modcommand.ModUpdateFileText
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.PsiManager
import com.intellij.psi.util.elementType
import com.intellij.psi.util.siblings
import com.intellij.util.concurrency.annotations.RequiresBackgroundThread
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.code.InspectAtom
import org.elixir_lang.language_level.ElixirLanguageLevelResolver
import org.elixir_lang.mix.CompiledFiles
import org.elixir_lang.mix.DepGatherer
import org.elixir_lang.mix.ProjectKeywords
import org.elixir_lang.mix.ProjectKeywords.Reading
import org.elixir_lang.mix.lists
import org.elixir_lang.psi.ElixirFile
import org.elixir_lang.psi.ElixirList
import org.elixir_lang.psi.ElixirTypes

/** Adds [dependency], the tuple of the umbrella app of the `mix.exs` [app], to the `deps` of [mixExs]. */
class AddUmbrellaDependency private constructor(
    private val mixExs: VirtualFile,
    private val app: VirtualFile,
    private val dependency: String,
) : ModCommandQuickFix() {
    override fun getFamilyName(): String = "Add the umbrella app to deps"

    override fun getName(): String = "Add '$dependency' to the deps of '${mixExs.parent.name}'"

    /** Each `mix.exs` is read again, as another fix or the user may have changed it since the problem was reported. */
    override fun perform(project: Project, descriptor: ProblemDescriptor): ModCommand {
        val file = PsiManager.getInstance(project).findFile(mixExs) as? ElixirFile ?: return ModCommand.nop()
        val declared = (DepGatherer.declared(file) as? Reading.Written)?.value
        val deps = deps(file, app)
        if (declared == null || app.parent.name in declared || deps == null) return ModCommand.nop()

        return ModUpdateFileText(mixExs, file.text, added(file.text, deps), emptyList())
    }

    /** [text], the text of the file [deps] is in, with [dependency] as the last of [deps]. */
    private fun added(text: String, deps: ElixirList): String {
        val close = deps.textRange.endOffset - 1
        val last = deps.children.lastOrNull() ?: return addedToEmpty(text, deps.textRange.startOffset + 1, close)
        val comma = last.siblings(withSelf = false).firstOrNull { it.elementType == ElixirTypes.COMMA }
        val end = last.textRange.endOffset
        val afterComma = comma?.textRange?.endOffset ?: end
        val lineEnd = text.indexOf('\n', afterComma)
        val between = if (comma == null) "," else ""

        return if (lineEnd in afterComma until close) {
            val indent = indent(text, last.textRange.startOffset)

            text.substring(0, end) + between + text.substring(end, lineEnd) + "\n$indent$dependency" + text.substring(lineEnd)
        } else {
            text.substring(0, afterComma) + "$between $dependency" + text.substring(afterComma)
        }
    }

    /** [text] with [dependency] between the brackets, [open] to [close], of a list with no element. */
    private fun addedToEmpty(text: String, open: Int, close: Int): String {
        val line = text.lastIndexOf('\n', close) + 1

        return if (line > open) {
            text.substring(0, line) + "${indent(text, close)}  $dependency\n" + text.substring(line)
        } else {
            text.substring(0, open) + dependency + text.substring(close)
        }
    }

    /** The whitespace that starts the line of [text] holding [offset]. */
    private fun indent(text: String, offset: Int): String =
        text.substring(text.lastIndexOf('\n', offset - 1) + 1).takeWhile { it == ' ' || it == '\t' }

    companion object {
        /**
         * The fix that adds the umbrella app of the `mix.exs` [app] to [mixExs]; `null` where that app reaches [mixExs]'s,
         * or may, or [mixExs]'s `deps:` isn't one list written out.
         */
        @RequiresReadLock
        @RequiresBackgroundThread(generateAssertion = false)
        fun to(mixExs: ElixirFile, app: VirtualFile): AddUmbrellaDependency? {
            if (deps(mixExs, app) == null) return null
            val name = InspectAtom.spelling(app.parent.name, InspectAtom.Form.LITERAL, ElixirLanguageLevelResolver.languageLevelFor(mixExs))

            return AddUmbrellaDependency(mixExs.virtualFile, app, "{$name, in_umbrella: true}")
        }

        /**
         * The one list `deps:` of [mixExs] is or calls for in every env, `null` where it is made of several or is no list,
         * and where the app of the `mix.exs` [app] reaches [mixExs]'s, or may, as Mix refuses a cycle.
         */
        @RequiresReadLock
        @RequiresBackgroundThread(generateAssertion = false)
        private fun deps(mixExs: ElixirFile, app: VirtualFile): ElixirList? {
            val reached = CompiledFiles.reached(app, mixExs.project).folders
            if (reached == null || mixExs.virtualFile.parent in reached) return null
            val deps = ProjectKeywords.keyword(mixExs, "deps", Reading.Absent) { value ->
                lists(value)?.singleOrNull()?.takeUnless { it.testOnly }?.written?.let { Reading.Written(it) }
            }

            return (deps as? Reading.Written)?.value
        }
    }
}
