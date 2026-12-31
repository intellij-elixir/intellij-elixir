package org.elixir_lang.exunit.configuration

import com.intellij.execution.actions.ConfigurationContext
import com.intellij.execution.actions.LazyRunConfigurationProducer
import com.intellij.execution.configurations.ConfigurationFactory
import com.intellij.ide.projectView.impl.ProjectRootsUtil
import com.intellij.openapi.module.ModuleUtilCore
import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.roots.ProjectRootManager
import com.intellij.openapi.util.Ref
import com.intellij.psi.*
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.declaration.ExUnitPart
import org.elixir_lang.declaration.Feature
import org.elixir_lang.declaration.sourceFor
import org.elixir_lang.exunit.Configuration
import org.elixir_lang.exunit.runPart
import org.elixir_lang.mix.MixExs
import org.elixir_lang.mix.Test
import org.elixir_lang.mix.TestFinder
import org.elixir_lang.psi.ElixirFile
import org.elixir_lang.psi.call.Call
import org.elixir_lang.run.ContextPath
import org.elixir_lang.sdk.elixir.ElixirSdkLookup
import org.elixir_lang.sdk.elixir.Type
import org.elixir_lang.sdk.elixir.sdk

internal class MixExUnitRunConfigurationProducer :
    LazyRunConfigurationProducer<Configuration>() {
    override fun getConfigurationFactory(): ConfigurationFactory = Factory

    override fun setupConfigurationFromContext(
        runConfig: Configuration,
        context: ConfigurationContext,
        ref: Ref<PsiElement>
    ): Boolean {
        val element = ref.get()?.takeIf { it.isValid } ?: return false

        if (!setupConfigurationFromContextImpl(runConfig, element)) return false

        ContextPath.nameModule(runConfig, element)

        return true
    }

    override fun isConfigurationFromContext(
        runConfig: Configuration,
        context: ConfigurationContext
    ): Boolean =
        context.psiLocation?.let {
            it.isValid && isConfigurationFromContextImpl(runConfig, it)
        } == true
}

private const val UNKNOWN_LINE = -1

private fun configurationName(
    file: PsiFileSystemItem,
    workingDirectory: String?,
    basePath: String?
): String = "Mix ExUnit " + ContextPath.nameSuffix(file.virtualFile, workingDirectory, basePath)

private fun configurationName(
    file: PsiFileSystemItem,
    lineNumber: Int,
    workingDirectory: String?,
    basePath: String?
): String =
    if (lineNumber == UNKNOWN_LINE) {
        configurationName(file, workingDirectory, basePath)
    } else {
        "${configurationName(file, workingDirectory, basePath)}:$lineNumber"
    }

private fun isConfigurationFromContextImpl(configuration: Configuration, psiElement: PsiElement): Boolean {
    val contextConfiguration = Configuration(configuration.name, configuration.project)

    return setupConfigurationFromContextImpl(contextConfiguration, psiElement) &&
            sameArguments(configuration.mixTestArgumentList, contextConfiguration) &&
            ContextPath.sameFolder(configuration.workingDirectory, contextConfiguration.workingDirectory)
}

/** Whether [saved] is [made]'s arguments: its test path in some spelling, then the `--only module:` pairs as written. */
private fun sameArguments(saved: List<String>, made: Configuration): Boolean {
    val arguments = made.mixTestArgumentList

    return saved.size == arguments.size &&
        saved.drop(1) == arguments.drop(1) &&
        ContextPath.sameTestPath(saved.first(), arguments.first(), made.workingDirectory)
}

private fun lineNumber(psiElement: PsiElement): Int {
    val containingFile = psiElement.containingFile
    val documentLineNumber = PsiDocumentManager
        .getInstance(containingFile.project)
        .getDocument(containingFile)
        ?.getLineNumber(psiElement.textOffset)
        ?: 0

    return if (documentLineNumber == 0) {
        UNKNOWN_LINE
    } else {
        documentLineNumber + 1
    }
}

/** The `mix test` argument that runs [item], or its line [lineNumber]. */
private fun testArgument(
    item: PsiFileSystemItem,
    lineNumber: Int,
    workingDirectory: String?
): String {
    val relativePath = ContextPath.relative(item.virtualFile.path, workingDirectory)

    return if (lineNumber != UNKNOWN_LINE) {
        "$relativePath:$lineNumber"
    } else {
        relativePath
    }
}

private fun setupConfigurationFromContextImpl(
    configuration: Configuration,
    psiElement: PsiElement
): Boolean =
    when (psiElement) {
        is PsiDirectory -> {
            val module = ModuleUtilCore.findModuleForPsiElement(psiElement)
            val sdk = if (module != null) {
                ElixirSdkLookup.resolve(module).sdk
            } else {
                val projectRootManager = ProjectRootManager.getInstance(psiElement.project)
                projectRootManager.projectSdk
            }
            val sdkTypeId = sdk?.sdkType

            if ((sdkTypeId == null || sdkTypeId == Type.instance) &&
                ProjectRootsUtil.isInTestSource(psiElement.virtualFile, psiElement.project) &&
                Test.containsTestFile(psiElement)
            ) {
                val basePath = psiElement.project.basePath
                val workingDirectory = MixExs.folder(psiElement, basePath)

                configuration.workingDirectory = workingDirectory
                configuration.name = configurationName(psiElement, workingDirectory, basePath)
                configuration.mixTestArgumentList =
                    mutableListOf(testArgument(psiElement, UNKNOWN_LINE, workingDirectory))

                true
            } else {
                false
            }
        }
        is ElixirFile -> {
            if (Test.isTestFile(psiElement)) {
                val basePath = psiElement.project.basePath
                val workingDirectory = MixExs.folder(psiElement, basePath)
                val lineNumber = lineNumber(psiElement)

                configuration.workingDirectory = workingDirectory
                configuration.name = configurationName(psiElement, lineNumber, workingDirectory, basePath)
                configuration.mixTestArgumentList =
                    mutableListOf(testArgument(psiElement, lineNumber, workingDirectory))

                true
            } else {
                false
            }
        }
        else -> {
            val containingFile = psiElement.containingFile

            if (containingFile is ElixirFile && Test.isTestFile(containingFile)) {
                val basePath = psiElement.project.basePath
                val workingDirectory = MixExs.folder(psiElement, basePath)
                val modules = modulesToRun(psiElement, containingFile)
                val lineNumber = if (modules == null) lineNumber(psiElement) else UNKNOWN_LINE
                val name = configurationName(containingFile, lineNumber, workingDirectory, basePath)

                configuration.workingDirectory = workingDirectory
                configuration.name = if (modules.isNullOrEmpty()) name else "$name ${modules.joinToString(", ")}"
                configuration.mixTestArgumentList =
                    mutableListOf(testArgument(containingFile, lineNumber, workingDirectory))
                        .apply { modules?.forEach { addAll(listOf("--only", "module:$it")) } }

                true
            } else {
                false
            }
        }
    }

/**
 * The modules the run marker on [leaf], in [file], runs by name, sorted: none where it runs the whole file, and `null`
 * where [leaf] runs as its line.
 */
@RequiresReadLock
private fun modulesToRun(leaf: PsiElement, file: PsiFile): List<String>? {
    val (call, part) = runPart(leaf) ?: return null

    return when {
        part !is ExUnitPart.TestModule -> null
        otherTestModules(file, call).none { it.lines.isNotEmpty() } || onlyWrapsTestModules(call, part) -> emptyList()
        // ExUnit filters each module on its own, so a line would run a test of each module above it.
        else -> part.modules.sorted().ifEmpty { null }
    }
}

/** Whether a test module is nested in [call], and each line of [part], [call]'s, is one of such a module's. */
@RequiresReadLock
private fun onlyWrapsTestModules(call: Call, part: ExUnitPart.TestModule): Boolean {
    val nested = otherTestModules(call, call).toList()

    return nested.isNotEmpty() && nested.flatMapTo(HashSet()) { it.lines }.containsAll(part.lines)
}

/** The test modules that the modular calls in [root], other than [call], are. */
@RequiresReadLock
private fun otherTestModules(root: PsiElement, call: Call): Sequence<ExUnitPart.TestModule> {
    val source = sourceFor(Feature.EX_UNIT_TESTS)

    return SyntaxTraverser.psiTraverser(root).filter(Call::class.java).asSequence().mapNotNull { other ->
        ProgressManager.checkCanceled()

        if (other != call && TestFinder.isModular(other)) {
            source.exUnitPart(other) as? ExUnitPart.TestModule
        } else {
            null
        }
    }
}
