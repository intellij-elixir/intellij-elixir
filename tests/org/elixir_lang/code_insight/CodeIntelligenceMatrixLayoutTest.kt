package org.elixir_lang.code_insight

import com.intellij.codeInsight.lookup.LookupManager
import com.intellij.ide.impl.HeadlessDataManager
import com.intellij.openapi.application.WriteAction
import com.intellij.openapi.command.WriteCommandAction
import com.intellij.openapi.components.service
import com.intellij.openapi.module.Module
import com.intellij.openapi.module.ModuleManager
import com.intellij.openapi.module.ModuleTypeManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.project.getProjectDataPath
import com.intellij.openapi.projectRoots.Sdk
import com.intellij.openapi.roots.ModuleRootModificationUtil
import com.intellij.openapi.roots.ProjectRootManager
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.util.io.FileUtil
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.openapi.vfs.newvfs.impl.VfsRootAccess
import com.intellij.psi.PsiPolyVariantReference
import com.intellij.testFramework.IndexingTestUtil
import com.intellij.testFramework.fixtures.CodeInsightTestFixture
import com.intellij.testFramework.fixtures.IdeaTestFixtureFactory
import com.intellij.testFramework.fixtures.impl.TempDirTestFixtureImpl
import com.intellij.testFramework.junit5.TestApplication
import com.intellij.testFramework.runInEdtAndWait
import com.intellij.testFramework.utils.parameterInfo.MockCreateParameterInfoContext
import com.intellij.testFramework.utils.parameterInfo.MockParameterInfoUIContext
import java.io.File
import org.elixir_lang.documentation.quickDocumentationAtCaret
import org.elixir_lang.expander.LegSdk
import org.elixir_lang.jps.shared.ElixirModuleTypeId.ELIXIR_MODULE_TYPE_ID
import org.elixir_lang.junit.writtenFolder
import org.elixir_lang.mix.Project.createModulesForOtpApps
import org.elixir_lang.mix.Project.findOtpApps
import org.elixir_lang.mix.Project.addFolders
import org.elixir_lang.mix.Project.addSourceDirToContent
import org.elixir_lang.mix.Project.excludeDirFromContent
import org.elixir_lang.mix.project.CANONICAL_FOLDER_MARKS
import org.elixir_lang.mix.project.FolderMark
import org.elixir_lang.mix.sync.MixDepsSyncService
import org.elixir_lang.mix.sync.MixSyncTestHelpers
import org.elixir_lang.mix.sync.SyncRequest
import org.elixir_lang.psi.Arguments
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.jupiter.api.DynamicContainer
import org.junit.jupiter.api.DynamicContainer.dynamicContainer
import org.junit.jupiter.api.DynamicTest.dynamicTest
import org.junit.jupiter.api.TestFactory

/**
 * The same features asked of projects whose folders and modules differ: a call from one app into a dependency, into
 * an `in_umbrella` sibling and into its own app. Cells are `feature[layout,<layout>,<target>,<event>]`.
 */
@TestApplication
class CodeIntelligenceMatrixLayoutTest {
    @TestFactory
    fun cells(): List<DynamicContainer> = Layout.entries.map { layout ->
        val project = LayoutProject(layout)
        val cells = layout.targets.flatMap { target ->
            LayoutFeature.entries.map { feature -> feature to target }
        }
        var unchecked = cells.size
        dynamicContainer(
            "layout,${layout.id}",
            cells.map { (feature, target) ->
                dynamicTest("${feature.id}[layout,${layout.id},${target.id},at_open]") {
                    try {
                        runInEdtAndWait { project.check(feature, target) }
                    } finally {
                        if (--unchecked == 0) runInEdtAndWait { project.close() }
                    }
                }
            }
        )
    }
}

private enum class Target(val id: String, val module: String, val function: String) {
    DEPENDENCY("dependency", "Matrix.SliceDep", "dep_value"),
    SIBLING("sibling", "Matrix.SliceSibling", "sibling_value"),
    OWN("own_app", "Matrix.SliceOwn", "own_value"),
}

private enum class LayoutFeature(val id: String) {
    RESOLVE("resolve"),
    GO_TO("goToDeclaration"),
    COMPLETION("completionOffered"),
    QUICK_DOCUMENTATION("quickDocumentation"),
    PARAMETER_INFO("parameterInfo"),
    FIND_USAGES("findUsages"),
}

private enum class Layout(val id: String, val umbrella: Boolean) {
    PLAIN("plain", false),
    UMBRELLA_ONE_MODULE("umbrella_one_module", true),
    UMBRELLA_MODULE_PER_APP("umbrella_module_per_app", true);

    val targets: List<Target> get() = Target.entries.filter { umbrella || it != Target.SIBLING }
    val caller: String get() = if (umbrella) "apps/caller_app/" else ""

    fun definition(target: Target): String = when (target) {
        Target.DEPENDENCY -> "deps/slicedep/lib/slicedep.ex"
        Target.SIBLING -> "apps/sibling_app/lib/sibling.ex"
        Target.OWN -> "${caller}lib/own.ex"
    }

    fun files(): Map<String, String> {
        val files = linkedMapOf<String, String>()
        val dependencies = listOfNotNull(
            """{:slicedep, "~> 1.0"}""",
            "{:sibling_app, in_umbrella: true}".takeIf { umbrella },
        ).joinToString()

        if (umbrella) {
            files["mix.exs"] = mixExs("Root", """[apps_path: "apps"]""", "")
            files["apps/sibling_app/mix.exs"] = mixExs("Sibling", """[app: :sibling_app, version: "0.1.0"]""", "")
        }
        files["${caller}mix.exs"] =
            mixExs("Caller", """[app: :caller_app, version: "0.1.0", deps: deps()]""", "  defp deps, do: [$dependencies]\n")
        files["deps/slicedep/mix.exs"] = mixExs("Dep", """[app: :slicedep, version: "1.0.0"]""", "")

        for (target in targets) {
            files[definition(target)] =
                "defmodule ${target.module} do\n" +
                    "  @doc \"Slice documentation of ${target.id}.\"\n" +
                    "  def ${target.function}(slice_argument), do: slice_argument\n" +
                    "end\n"
            files["${caller}lib/call_${target.id}.ex"] = caller(target, "${target.function}(1)")
            files["${caller}lib/complete_${target.id}.ex"] = caller(target, target.function.dropLast(2))
        }

        return files
    }

    private fun caller(target: Target, call: String): String {
        val kind = if (call.endsWith(")")) "Call" else "Complete"

        return "defmodule Matrix.Slice$kind${target.name} do\n  def run do\n    ${target.module}.$call\n  end\nend\n"
    }

    private fun mixExs(name: String, project: String, rest: String): String =
        "defmodule Matrix.Slice$name.MixProject do\n  use Mix.Project\n\n  def project do\n    $project\n  end\n$rest" +
            "end\n"
}

/** One heavy project per layout, opened for its first cell and closed after its last. */
private class LayoutProject(private val layout: Layout) {
    private var fixture: CodeInsightTestFixture? = null
    private lateinit var root: VirtualFile
    private lateinit var directory: File
    private val disposable = Disposer.newDisposable("matrix layout ${layout.id}")
    private var broken: Throwable? = null

    private val myFixture get() = fixture!!
    private val project: Project get() = myFixture.project

    fun check(feature: LayoutFeature, target: Target) {
        broken?.let { throw it }
        if (fixture == null) {
            try {
                open()
            } catch (e: Throwable) {
                broken = e
                throw e
            }
        }
        val where = "from ${layout.id} into ${target.id}"
        val definition = layout.definition(target)

        when (feature) {
            LayoutFeature.RESOLVE -> {
                openCall(target)
                val reference = myFixture.file.findReferenceAt(myFixture.caretOffset)
                val resolved = (reference as? PsiPolyVariantReference)?.multiResolve(false)
                    ?.filter { it.isValidResult }?.mapNotNull { it.element }
                    ?: listOfNotNull(reference?.resolve())
                assertEquals("Resolve $where", listOf(definition), resolved.map { path(it.containingFile.virtualFile) }.distinct())
            }
            LayoutFeature.GO_TO -> {
                openCall(target)
                val landed = myFixture.gotoDeclarationTargetsAtCaret().orEmpty()
                    .mapNotNull { it.destination?.containingFile?.virtualFile }.map(::path).distinct()
                assertEquals("Go To Declaration $where", listOf(definition), landed)
            }
            LayoutFeature.COMPLETION -> {
                open("${layout.caller}lib/complete_${target.id}.ex", target.function.dropLast(2))
                val text = myFixture.editor.document.text
                try {
                    myFixture.completeBasic()
                    val offered = myFixture.lookupElementStrings
                    // A single match is inserted without a lookup.
                    val answered = offered?.contains(target.function) ?: myFixture.editor.document.text.contains(target.function)
                    assertTrue("Completion $where offered $offered", answered)
                } finally {
                    LookupManager.hideActiveLookup(project)
                    WriteCommandAction.runWriteCommandAction(project) {
                        myFixture.editor.document.setText(text)
                    }
                }
            }
            LayoutFeature.QUICK_DOCUMENTATION -> {
                openCall(target)
                val html = myFixture.quickDocumentationAtCaret(project)
                assertTrue("Quick Documentation $where: $html", html?.contains("Slice documentation of ${target.id}.") == true)
            }
            LayoutFeature.PARAMETER_INFO -> {
                open("${layout.caller}lib/call_${target.id}.ex", "${target.function}(")
                val signatures = parameterInfo()
                assertTrue("Parameter Info $where: $signatures", signatures.any { it.contains("slice_argument") })
            }
            LayoutFeature.FIND_USAGES -> {
                open(definition, "def ${target.function.dropLast(2)}")
                val found = myFixture.everyTargetPsiUsagesAtCaret(project).filterNot { it.declaration }
                    .map { path(it.file.virtualFile) }.distinct()
                assertTrue("Find Usages $where: $found", "${layout.caller}lib/call_${target.id}.ex" in found)
            }
        }
    }

    private fun path(file: VirtualFile): String = file.path.removePrefix("${root.path}/")

    /** The caret on the called function's name. */
    private fun openCall(target: Target) =
        open("${layout.caller}lib/call_${target.id}.ex", "${target.module}.${target.function.dropLast(2)}")

    /** Opens [relative] with the caret just after [before]. */
    private fun open(relative: String, before: String) {
        val file = root.findFileByRelativePath(relative) ?: error("no $relative")
        myFixture.configureFromExistingVirtualFile(file)
        val start = myFixture.editor.document.text.indexOf(before)
        check(start >= 0) { "$relative does not hold $before" }
        myFixture.editor.caretModel.moveToOffset(start + before.length)
    }

    private fun parameterInfo(): List<String> {
        val handler = ParameterInfo()
        val context = MockCreateParameterInfoContext(myFixture.editor, myFixture.file)
        val arguments = handler.findElementForParameterInfo(context) ?: return emptyList()
        handler.showParameterInfo(arguments, context)

        return context.itemsToShow.orEmpty().map { item ->
            val uiContext = MockParameterInfoUIContext<Arguments>(arguments)
            uiContext.currentParameterIndex = 0
            handler.updateUI(item as Signature, uiContext)
            uiContext.text
        }
    }

    private fun open() {
        val factory = IdeaTestFixtureFactory.getFixtureFactory()
        val projectFixture = factory.createFixtureBuilder("matrix_layout_${layout.id}").fixture
        val opened = factory.createCodeInsightFixture(projectFixture, TempDirTestFixtureImpl())
        opened.setUp()
        fixture = opened
        VfsRootAccess.allowRootAccess(disposable, project.getProjectDataPath("").parent.toString())

        directory = FileUtil.createTempDirectory("matrix_layout_${layout.id}", null)
        for ((relative, text) in layout.files()) {
            FileUtil.writeToFile(File(directory, relative), text)
        }
        VfsRootAccess.allowRootAccess(disposable, directory.canonicalPath)
        root = writtenFolder(directory)
        HeadlessDataManager.fallbackToProductionDataManager(disposable)

        val modules = createModules()
        val sdk: Sdk = LegSdk.setUp(modules.first(), disposable)
        modules.drop(1).forEach { ModuleRootModificationUtil.setModuleSdk(it, sdk) }
        WriteAction.runAndWait<Throwable> { ProjectRootManager.getInstance(project).projectSdk = sdk }

        val sync = project.service<MixDepsSyncService>()
        sync.enqueue(SyncRequest.All)
        MixSyncTestHelpers.drainDirectly(sync)
        MixSyncTestHelpers.awaitMixDepsSyncs(project)
        IndexingTestUtil.waitUntilIndexesAreReady(project)
    }

    /** As the plugin's import makes modules, except where the layout is the one-module umbrella. */
    private fun createModules(): List<Module> {
        if (layout == Layout.UMBRELLA_ONE_MODULE) {
            val module = WriteAction.computeAndWait<Module, Throwable> {
                ModuleManager.getInstance(project).newModule(
                    File(directory, "umbrella.iml").toPath(),
                    ModuleTypeManager.getInstance().findByID(ELIXIR_MODULE_TYPE_ID).id,
                )
            }
            // The folder marks the module setup check asks for: the root's and each app's.
            ModuleRootModificationUtil.updateModel(module) { model ->
                addFolders(model, root)
                val content = model.contentEntries.single()
                for (app in root.findChild("apps")!!.children) {
                    for ((relativePath, folderMark) in CANONICAL_FOLDER_MARKS) {
                        val folder = "apps/${app.name}/$relativePath"
                        when (folderMark) {
                            FolderMark.SOURCES -> addSourceDirToContent(content, root, folder, false)
                            FolderMark.TEST_SOURCES -> addSourceDirToContent(content, root, folder, true)
                            FolderMark.EXCLUDED -> excludeDirFromContent(content, root, folder)
                        }
                    }
                }
            }

            return listOf(module)
        }

        val apps = MixSyncTestHelpers.runSuspendOnPooledThread(timeoutMillis = 30_000L) { findOtpApps(root) }

        return createModulesForOtpApps(project, apps, null, root)
    }

    fun close() {
        val opened = fixture ?: return
        fixture = null
        try {
            ModuleManager.getInstance(opened.project).modules.forEach(LegSdk::tearDown)
            WriteAction.runAndWait<Throwable> { ProjectRootManager.getInstance(opened.project).projectSdk = null }
            MixSyncTestHelpers.removeAllLibraries(opened.project)
        } finally {
            try {
                // Removes the SDKs, which the fixture's tear-down refuses to find still registered.
                Disposer.dispose(disposable)
                opened.tearDown()
            } finally {
                FileUtil.delete(directory)
            }
        }
    }
}
