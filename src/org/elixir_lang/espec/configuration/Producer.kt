package org.elixir_lang.espec.configuration

import com.intellij.execution.actions.ConfigurationContext
import com.intellij.execution.actions.LazyRunConfigurationProducer
import com.intellij.execution.configurations.ConfigurationFactory
import com.intellij.ide.projectView.impl.ProjectRootsUtil
import com.intellij.openapi.module.ModuleUtilCore
import com.intellij.openapi.roots.ProjectRootManager
import com.intellij.openapi.util.Ref
import com.intellij.psi.*
import org.elixir_lang.espec.Configuration
import org.elixir_lang.espec.Gatherer
import org.elixir_lang.espec.Spec
import org.elixir_lang.mix.MixExs
import org.elixir_lang.psi.ElixirFile
import org.elixir_lang.run.ContextPath
import org.elixir_lang.sdk.elixir.ElixirSdkLookup
import org.elixir_lang.sdk.elixir.Type
import org.elixir_lang.sdk.elixir.sdk

internal class MixESpecRunConfigurationProducer :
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
): String = "Mix ESpec " + ContextPath.nameSuffix(file.virtualFile, workingDirectory, basePath)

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
            sameArguments(configuration.mixESpecArgumentList, contextConfiguration) &&
            ContextPath.sameFolder(configuration.workingDirectory, contextConfiguration.workingDirectory)
}

/** Whether [saved] is [made]'s arguments, each spec path in some spelling. */
private fun sameArguments(saved: List<String>, made: Configuration): Boolean {
    val arguments = made.mixESpecArgumentList

    return saved.size == arguments.size &&
        saved.zip(arguments).all { (savedPath, madePath) -> ContextPath.sameTestPath(savedPath, madePath, made.workingDirectory) }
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

/** The `mix espec` arguments that run [directory]: each of its spec files. */
private fun testArguments(directory: PsiDirectory, workingDirectory: String?): MutableList<String> =
    Gatherer(workingDirectory).also { directory.processChildren(it) }.relativePaths

/** The `mix espec` argument that runs [file], or its line [lineNumber]. */
private fun testArgument(file: PsiFile, lineNumber: Int, workingDirectory: String?): String {
    val relativePath = ContextPath.relative(file.virtualFile.path, workingDirectory)

    return if (lineNumber != UNKNOWN_LINE) "$relativePath:$lineNumber" else relativePath
}

private fun setupConfigurationFromContextImpl(
    configuration: Configuration,
    psiElement: PsiElement
): Boolean =
    when (psiElement) {
        is PsiDirectory -> {
            val module = ModuleUtilCore.findModuleForPsiElement(psiElement)
            val sdk = if (module != null) {
                ElixirSdkLookup.resolve(module).sdk            } else {
                val projectRootManager = ProjectRootManager.getInstance(psiElement.project)
                projectRootManager.projectSdk
            }
            val sdkTypeId = sdk?.sdkType

            if ((sdkTypeId == null || sdkTypeId == Type.instance) &&
                ProjectRootsUtil.isInTestSource(psiElement.virtualFile, psiElement.project) &&
                Spec.containsSpecFile(psiElement)
            ) {
                val basePath = psiElement.project.basePath
                val workingDirectory = MixExs.folder(psiElement, basePath)

                configuration.workingDirectory = workingDirectory
                configuration.name = configurationName(psiElement, workingDirectory, basePath)
                configuration.mixESpecArgumentList = testArguments(psiElement, workingDirectory)

                true
            } else {
                false
            }
        }
        is ElixirFile -> {
            if (Spec.isSpecFile(psiElement)) {
                val basePath = psiElement.project.basePath
                val workingDirectory = MixExs.folder(psiElement, basePath)
                val lineNumber = lineNumber(psiElement)

                configuration.workingDirectory = workingDirectory
                configuration.name = configurationName(psiElement, lineNumber, workingDirectory, basePath)
                configuration.mixESpecArgumentList =
                    mutableListOf(testArgument(psiElement, lineNumber, workingDirectory))

                true
            } else {
                false
            }
        }
        else -> {
            val containingFile = psiElement.containingFile

            if (containingFile != null && Spec.isSpecFile(containingFile)) {
                val basePath = psiElement.project.basePath
                val workingDirectory = MixExs.folder(psiElement, basePath)
                val lineNumber = lineNumber(psiElement)

                configuration.workingDirectory = workingDirectory
                configuration.name = configurationName(containingFile, lineNumber, workingDirectory, basePath)
                configuration.mixESpecArgumentList =
                    mutableListOf(testArgument(containingFile, lineNumber, workingDirectory))

                true
            } else {
                false
            }
        }
    }
