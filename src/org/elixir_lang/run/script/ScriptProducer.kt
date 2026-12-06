package org.elixir_lang.run.script

import com.intellij.execution.actions.ConfigurationContext
import com.intellij.execution.actions.LazyRunConfigurationProducer
import com.intellij.openapi.util.Ref
import com.intellij.openapi.util.io.FileUtil
import com.intellij.psi.PsiElement
import org.elixir_lang.run.Configuration
import org.elixir_lang.run.ContextPath

/**
 * Makes the run configuration of one kind of script [Entry] for the script holding the context, as [entries] gives it.
 * It reads no entry's answer for itself and leaves the source element as it is, so no producer of another type is
 * pruned.
 */
internal abstract class ScriptProducer<C : Configuration>(private val kinds: Set<Entry.Kind>) :
    LazyRunConfigurationProducer<C>() {
    /** Sets [configuration], a new one, up to run [entry]'s script, beside its name and working directory. */
    protected abstract fun setUp(configuration: C, entry: Entry)

    /**
     * The arguments of [configuration] that [entry]'s kind runs as a script, as written there: the operand of `run`,
     * of `--dot-iex`, or the first one `elixir` takes. For telling a saved configuration that runs the script. What else
     * it holds, such as the template's options or arguments the user added, is no part of it.
     */
    protected abstract fun scriptOperands(configuration: C, entry: Entry): List<String>

    override fun setupConfigurationFromContext(
        runConfig: C,
        context: ConfigurationContext,
        ref: Ref<PsiElement>
    ): Boolean {
        val element = ref.get()
        val entry = entry(element) ?: return false

        runConfig.name = entry.name
        runConfig.workingDirectory = entry.workingDirectory
        ContextPath.nameModule(runConfig, element)
        setUp(runConfig, entry)
        // A script runs as it is, and the IDE's Build step fails on a Mix module.
        runConfig.beforeRunTasks = runConfig.beforeRunTasks.filterNot { it.providerId.toString() == BUILD_STEP }

        return true
    }

    override fun isConfigurationFromContext(runConfig: C, context: ConfigurationContext): Boolean {
        val entry = entry(context.psiLocation) ?: return false
        if (!ContextPath.sameFolder(runConfig.workingDirectory, entry.workingDirectory)) return false

        val workingDirectory = runConfig.workingDirectory
        val script = ContextPath.resolve(entry.path, workingDirectory)

        return scriptOperands(runConfig, entry).any {
            FileUtil.pathsEqual(ContextPath.resolve(it, workingDirectory), script)
        }
    }

    private fun entry(element: PsiElement?): Entry? =
        element?.takeIf { it.isValid }?.containingFile?.let(::entries)?.firstOrNull { it.kind in kinds }
}

/**
 * The argument of [arguments] straight after [task], the Mix task they run, which is their first. A later one is an
 * argument the first task's script gets.
 */
internal fun taskOperand(task: String, arguments: List<String>): List<String> =
    if (arguments.firstOrNull() == task) listOfNotNull(arguments.getOrNull(1)) else emptyList()

/**
 * The argument of [arguments] straight after [option], when they hold it once. Only one of two takes effect, and a
 * miss is allowed where a false match is not, so neither is taken.
 */
internal fun optionOperand(option: String, arguments: List<String>): List<String> =
    if (arguments.count { it == option } == 1) listOfNotNull(arguments.getOrNull(arguments.indexOf(option) + 1)) else emptyList()

/** The name of `CompileStepBeforeRun.ID`, the provider of the IDE's Build step, whose Java module is optional. */
private const val BUILD_STEP = "Make"
