package org.elixir_lang.expander

import com.intellij.lang.injection.InjectedLanguageManager
import com.intellij.openapi.project.DumbService
import com.intellij.psi.PsiFile
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.model.psi.config.CallModule
import org.elixir_lang.model.psi.config.KeyAtom
import org.elixir_lang.psi.ElixirFile
import org.elixir_lang.psi.Sigil
import org.elixir_lang.psi.call.Call
import org.elixir_lang.psi.impl.call.finalArguments
import org.elixir_lang.psi.impl.stripAccessExpressionAndParentheses

/** What Phoenix checks a `~p` path against. */
internal object VerifiedRoutes {
    /**
     * The path of each route of the router Phoenix checks [sigil], a `~p`, against, newest first: the router its `path/3`
     * or `url/3` is given, else the one its module names in `@router`. A [sigil] injected into a template sigil such as
     * `~H` is the template sigil's module's, as Phoenix expands it there. `null` where they aren't known, as while the
     * router's expansion isn't held yet, which this starts. [original] is the file completion copied.
     */
    @RequiresReadLock
    fun paths(sigil: Sigil, original: PsiFile): List<String>? {
        val project = sigil.project
        if (DumbService.isDumb(project)) return null
        // The file a fragment is injected into, which is on disk, not the fragment's window onto it.
        val asker = InjectedLanguageManager.getInstance(project).getTopLevelFile(original)
        val module = moduleOf(sigil, asker) ?: return null
        val router = when (val given = givenRouter(sigil)) {
            null -> module.router
            is KeyAtom.Named.Module -> given.name
            KeyAtom.Named.Unknown -> null
        } ?: return null
        val located = ExpanderWarmUp.getInstance(project).locateHeld(asker, router, module.inputs, ExpanderWarmUp.askedIn(asker))

        return (located as? ProjectModules.Located.Source)?.result?.routes?.map { it.path ?: return null }
    }

    /** What the module a `~p` is in names in `@router`, `null` where it names none or isn't known. */
    private class Module(val router: String?, val inputs: ProjectModules.Inputs)

    private fun moduleOf(sigil: Sigil, asker: PsiFile): Module? {
        val project = sigil.project
        val host = KeyAtom.injectedSigil(sigil)
        if (host != null) {
            if (InjectedLanguageManager.getInstance(project).getInjectionHost(host) != null) return null

            return TemplateRun.of(host)?.let { run -> Module(run.result?.let(::routerOf), run.inputs) }
        }
        val file = sigil.containingFile as? ElixirFile ?: return null
        val warmUp = ExpanderWarmUp.getInstance(project)

        return when (val answer = SdkInputs.getInstance(project).inputsFor(file)) {
            is SdkInputs.Answer.Ready ->
                warmUp.indexed(file, answer.inputs)?.let { Module(it.resultAt(sigil.textRange)?.let(::routerOf), answer.inputs) }
            SdkInputs.Answer.Template ->
                (warmUp.ownerHeld(asker) as? ProjectModules.TemplateOwner.Module)?.let { Module(it.router, it.inputs) }
            else -> null
        }
    }

    /** The router the `path/3` or `url/3` that [sigil] is the last argument of is given, `null` where it is in neither. */
    private fun givenRouter(sigil: Sigil): KeyAtom.Named? {
        val call = PsiTreeUtil.getParentOfType(sigil, Call::class.java) ?: return null
        val called = CallModule.of(call)?.takeIf { it.arity == 3 && it.name in setOf("path", "url") } ?: return null
        val (router, path) = call.finalArguments()?.takeLast(2)?.takeIf { it.size == 2 } ?: return null
        if (path.stripAccessExpressionAndParentheses() != sigil) return null
        val host = KeyAtom.injectedSigil(sigil)

        return when (called.reaches(call, PHOENIX, macro = true, sigil = host)) {
            CallModule.Answer.ELSEWHERE -> null
            CallModule.Answer.UNDECIDED -> KeyAtom.Named.Unknown
            CallModule.Answer.REACHES ->
                KeyAtom.place(router, host)?.let { KeyAtom.receiver(router, it) } ?: KeyAtom.Named.Unknown
        }
    }

    private val PHOENIX = setOf("Elixir.Phoenix.VerifiedRoutes")
}
