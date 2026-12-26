package org.elixir_lang.expander

import com.intellij.openapi.application.ReadAction
import com.intellij.openapi.application.WriteAction
import com.intellij.openapi.command.WriteCommandAction
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.FileViewProvider
import com.intellij.psi.PsiDocumentManager
import com.intellij.psi.PsiFile
import com.intellij.psi.impl.PsiManagerEx
import com.intellij.testFramework.LeakHunter
import com.intellij.util.system.OS
import org.elixir_lang.lowering.ElixirAst
import org.elixir_lang.psi.ElixirFile
import org.junit.Assert.assertNull
import java.util.concurrent.Callable
import java.util.concurrent.TimeUnit

/** The leg's inputs, which an ask of [ProjectModules] in the tests passes unless it names others. */
internal val legInputs: ProjectModules.Inputs by lazy { ProjectModules.Inputs(legLevel(), legKernel, OS.CURRENT) }

internal fun expansion(holder: ProjectModules, file: PsiFile, inputs: ProjectModules.Inputs = legInputs): FileExpansion =
    ReadAction.nonBlocking(Callable { holder.expansion(file as ElixirFile, inputs) }).executeSynchronously()

internal fun exports(
    holder: ProjectModules,
    asker: PsiFile,
    atom: String,
    inputs: ProjectModules.Inputs = legInputs,
): ModuleExports = ReadAction.nonBlocking(Callable { holder.exports(asker, atom, inputs) }).executeSynchronously()

internal fun locate(
    holder: ProjectModules,
    asker: PsiFile,
    atom: String,
    inputs: ProjectModules.Inputs = legInputs,
): ProjectModules.Located = ReadAction.nonBlocking(Callable { holder.locate(asker, atom, inputs) }).executeSynchronously()

internal fun clauses(
    holder: ProjectModules,
    asker: PsiFile,
    atom: String,
    inputs: ProjectModules.Inputs = legInputs,
): ModuleClauses? = ReadAction.nonBlocking(Callable { holder.clauses(asker, atom, inputs) }).executeSynchronously()

/**
 * Drops every file's PSI in [project], so the next holder starts on new PSI: a holder keeps a file's expansion on its
 * PSI under a key of its own, so PSI read again would still hold each earlier holder's.
 */
internal fun dropPsi(project: Project) {
    WriteAction.runAndWait<Throwable> { PsiManagerEx.getInstanceEx(project).fileManager.cleanupForNextTest() }
}

/**
 * Whether [file]'s PSI is gone once nothing holds it: after collecting, no view provider is cached for it. A thread
 * that has just finished with [file] can still hold it, so this collects for up to 10 s, and then fails with the chain
 * of references holding the view provider. It collects with `System.gc` only, as clearing soft references would drop
 * the warmed expansions a test reads next.
 */
internal fun psiLetGo(project: Project, file: VirtualFile): Boolean {
    val fileManager = PsiManagerEx.getInstanceEx(project).fileManager
    val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)

    do {
        System.gc()
        if (fileManager.findCachedViewProvider(file) == null) return true
        Thread.sleep(50)
    } while (System.nanoTime() < deadline)

    LeakHunter.checkLeak(LeakHunter.allRoots(), FileViewProvider::class.java) { it.virtualFile == file }
    println("LeakHunter finds nothing holding the view provider of ${file.path}")

    return false
}

/** [file]'s expansion from a holder that has cached nothing. */
internal fun freshExpansion(project: Project, file: PsiFile, inputs: ProjectModules.Inputs = legInputs): FileExpansion =
    expansion(ProjectModules(project), file, inputs)

/** [file]'s copy as completion makes it, which has no virtual file. */
internal fun completionCopy(file: PsiFile): PsiFile =
    ReadAction.nonBlocking(Callable { file.copy() as PsiFile }).executeSynchronously().also {
        assertNull("a copy has no virtual file", it.virtualFile)
    }

/** How the one module [file] defines ended, and the functions its table holds, as `compiled [f/0]`. */
internal fun defines(holder: ProjectModules, file: PsiFile): String = defined(expansion(holder, file).modules.single())

/** How the module [result] is of ended, and the functions its table holds, as `compiled [f/0]`. */
internal fun defined(result: ExpansionResult): String =
    "${result.ended::class.simpleName!!.lowercase()} ${result.table.entries.keys.map { "${it.name}/${it.arity}" }.sorted()}"

/** Each module [expansion] of [file] compiled, one per line: how it ended, the errors it reported, and its exports. */
internal fun render(file: PsiFile, expansion: FileExpansion): String {
    val text = file.text
    val source = { node: ElixirAst -> node.meta.origin.let { text.substring(it.startOffset, it.endOffset) }.lines().first() }
    val top = when (val top = expansion.top) {
        is Expansion.Expanded -> "expanded"
        is Expansion.Error -> "error ${top.kind} `${source(top.at)}`"
        is Expansion.Unported -> "unported `${source(top.at)}`"
        is Expansion.Opaque -> "opaque `${source(top.at)}`"
    }
    val modules = ProjectModules.results(expansion)
        .map { result ->
            val ended = when (val ended = result.ended) {
                ExpansionResult.Ended.Compiled -> "compiled"
                ExpansionResult.Ended.Tainted -> "tainted"
                is ExpansionResult.Ended.Raised -> "raised ${ended.error.kind} `${source(ended.error.at)}`"
                is ExpansionResult.Ended.Crashed -> "crashed ${ended.error.kind} ${ended.exception}"
                is ExpansionResult.Ended.Stopped -> "stopped `${source(ended.at)}` ${stop(result, ended.at)}"
            }
            val errors = result.errors.joinToString(",") { it.kind }

            "${result.module} $ended errors[$errors] loads ${LoadedModules.exports(result)}"
        }

    return (sequenceOf("top $top") + modules).joinToString("\n")
}

/**
 * What [result] stopped at: the macro an opaque call dispatches to, or the form of a node that isn't ported, since a node
 * a macro's output holds has the call's text.
 */
private fun stop(result: ExpansionResult, at: ElixirAst): String {
    val opaque = result.opaque.firstOrNull { it.at === at }
    if (opaque != null) return "opaque ${opaque.dispatch.receiver}.${opaque.dispatch.name}"

    val form = when (val callee = (at as? ElixirAst.Call)?.callee) {
        is ElixirAst.Literal.Atom -> callee.name
        null -> at::class.simpleName
        else -> callee::class.simpleName
    }

    return "unported $form"
}

/** Replaces [file]'s text, as typing would, and commits it. */
internal fun edit(project: Project, file: PsiFile, text: String) {
    val manager = PsiDocumentManager.getInstance(project)

    WriteCommandAction.runWriteCommandAction(project) {
        manager.getDocument(file)!!.setText(text)
        manager.commitAllDocuments()
    }
}
