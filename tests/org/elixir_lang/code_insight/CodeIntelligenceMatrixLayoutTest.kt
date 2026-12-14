package org.elixir_lang.code_insight

import com.intellij.codeInsight.lookup.LookupManager
import com.intellij.ide.impl.HeadlessDataManager
import com.intellij.openapi.Disposable
import com.intellij.openapi.command.WriteCommandAction
import com.intellij.openapi.module.Module
import com.intellij.openapi.module.ModuleManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.util.io.FileUtil
import com.intellij.openapi.vfs.VfsUtil
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.openapi.vfs.newvfs.impl.VfsRootAccess
import com.intellij.psi.PsiPolyVariantReference
import com.intellij.testFramework.IndexingTestUtil
import com.intellij.testFramework.PlatformTestUtil
import com.intellij.testFramework.fixtures.CodeInsightTestFixture
import com.intellij.testFramework.fixtures.IdeaTestFixtureFactory
import com.intellij.testFramework.fixtures.impl.TempDirTestFixtureImpl
import com.intellij.testFramework.junit5.TestApplication
import com.intellij.testFramework.runInEdtAndGet
import com.intellij.testFramework.runInEdtAndWait
import com.intellij.testFramework.utils.parameterInfo.MockCreateParameterInfoContext
import com.intellij.testFramework.utils.parameterInfo.MockParameterInfoUIContext
import com.intellij.ide.impl.ProjectUtil
import com.intellij.openapi.application.PathManager
import com.intellij.testFramework.createTestOpenProjectOptions
import com.intellij.testFramework.fixtures.IdeaProjectTestFixture
import kotlinx.coroutines.runBlocking
import org.elixir_lang.sdk.choice.RecordedChooser
import java.io.File
import java.nio.file.Files
import org.elixir_lang.documentation.quickDocumentationAtCaret
import org.elixir_lang.expander.LegSdk
import org.elixir_lang.junit.writtenFolder
import org.elixir_lang.mix.sync.MixSyncTestHelpers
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
    fun cells(): List<DynamicContainer> = Layout.entries.flatMap { layout ->
        Event.entries.filter { it.happensTo(layout) }.map { event -> cells(layout, event) }
    }

    private fun cells(layout: Layout, event: Event): DynamicContainer {
        val project = LayoutProject(layout, event)
        val cells = layout.targets.filter(event::moves).flatMap { target ->
            LayoutFeature.entries.map { feature -> feature to target }
        }
        var unchecked = cells.size

        return dynamicContainer(
            "layout,${layout.id},${event.id}",
            cells.map { (feature, target) ->
                dynamicTest("${feature.id}[layout,${layout.id},${target.id},${event.id}]") {
                    try {
                        // The open dispatches to the EDT, so it is waited for off it.
                        project.ensureOpen()
                        runInEdtAndWait { project.check(feature, target) }
                    } finally {
                        if (--unchecked == 0) project.close()
                    }
                }
            }
        )
    }
}

/** When the dependency's files arrive, relative to the open. */
private enum class Event(val id: String) {
    AT_OPEN("at_open"),
    DEPS_FETCHED("deps_fetched"),
    LEFTOVER_DELETED("leftover_deleted");

    fun happensTo(layout: Layout): Boolean = this != LEFTOVER_DELETED || layout.leftover

    /** The targets whose files the event touches, or all of them. */
    fun moves(target: Target): Boolean = this == AT_OPEN || target == Target.DEPENDENCY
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

/**
 * Folders are relative to the written directory, which is the one the IDE opens: [umbrellaFolder] holds the umbrella's
 * `mix.exs` and `deps`, [apps] its apps. [appsPath] and [appDepsPath] are what the `mix.exs` files say.
 */
private enum class Layout(
    val id: String,
    private val umbrellaFolder: String = "",
    private val apps: String? = null,
    private val appsPath: String = "",
    private val appDepsPath: String = "../../deps",
    private val callerDeclaresDependency: Boolean = true,
    /** The caller app keeps a `deps` copy of the dependency from before it joined the umbrella. */
    val leftover: Boolean = false,
) {
    PLAIN("plain"),
    UMBRELLA("umbrella", apps = "apps/", appsPath = "apps"),
    PACKAGES("umbrella_apps_path_packages", apps = "packages/", appsPath = "packages"),
    THROUGH_SIBLING(
        "umbrella_dependency_of_sibling",
        apps = "packages/",
        appsPath = "packages",
        callerDeclaresDependency = false,
    ),
    LEFTOVER("umbrella_leftover_app_deps", apps = "apps/", appsPath = "apps", leftover = true),
    BESIDE(
        "umbrella_apps_beside",
        umbrellaFolder = "umbrella/",
        apps = "apps/",
        appsPath = "../apps",
        appDepsPath = "../../umbrella/deps",
    );

    private val umbrella: Boolean get() = apps != null
    val targets: List<Target> get() = Target.entries.filter { umbrella || it != Target.SIBLING }
    val caller: String get() = apps?.let { "${it}caller_app/" } ?: ""
    val deps: String get() = "${umbrellaFolder}deps/"
    val leftoverDeps: String get() = "${caller}deps/"

    fun definition(target: Target): String = when (target) {
        Target.DEPENDENCY -> "${deps}slicedep/lib/slicedep.ex"
        Target.SIBLING -> "${apps}sibling_app/lib/sibling.ex"
        Target.OWN -> "${caller}lib/own.ex"
    }

    fun files(): Map<String, String> {
        val files = linkedMapOf<String, String>()
        val dependency = """{:slicedep, "~> 1.0"}"""
        val dependencies = listOfNotNull(
            dependency.takeIf { callerDeclaresDependency },
            "{:sibling_app, in_umbrella: true}".takeIf { umbrella },
        ).joinToString()
        val depsPath = if (umbrella) """, deps_path: "$appDepsPath"""" else ""

        if (umbrella) {
            files["${umbrellaFolder}mix.exs"] = mixExs("Root", """[apps_path: "$appsPath"]""", "")
            val siblingDependencies = if (callerDeclaresDependency) "" else dependency
            files["${apps}sibling_app/mix.exs"] = mixExs(
                "Sibling",
                """[app: :sibling_app, version: "0.1.0", deps: deps()$depsPath]""",
                "  defp deps, do: [$siblingDependencies]\n",
            )
        }
        files["${caller}mix.exs"] = mixExs(
            "Caller",
            """[app: :caller_app, version: "0.1.0", deps: deps()$depsPath]""",
            "  defp deps, do: [$dependencies]\n",
        )
        files["${deps}slicedep/mix.exs"] = mixExs("Dep", """[app: :slicedep, version: "1.0.0"]""", "")

        for (target in targets) {
            files[definition(target)] =
                "defmodule ${target.module} do\n" +
                    "  @doc \"Slice documentation of ${target.id}.\"\n" +
                    "  def ${target.function}(slice_argument), do: slice_argument\n" +
                    "end\n"
            files["${caller}lib/call_${target.id}.ex"] = caller(target, "${target.function}(1)")
            files["${caller}lib/complete_${target.id}.ex"] = caller(target, target.function.dropLast(2))
        }

        if (leftover) {
            files["${leftoverDeps}slicedep/mix.exs"] = files.getValue("${deps}slicedep/mix.exs")
            files["${leftoverDeps}slicedep/lib/slicedep.ex"] =
                "defmodule ${Target.DEPENDENCY.module} do\n  def $LEFTOVER_FUNCTION(), do: :old\nend\n"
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
private class LayoutProject(private val layout: Layout, private val event: Event) {
    private var fixture: CodeInsightTestFixture? = null
    private lateinit var root: VirtualFile
    private lateinit var directory: File
    private val disposable = Disposer.newDisposable("matrix layout ${layout.id} ${event.id}")
    private var broken: Throwable? = null

    private val myFixture get() = fixture!!
    private val project: Project get() = myFixture.project

    fun ensureOpen() {
        broken?.let { throw it }
        if (fixture == null) {
            try {
                open()
            } catch (e: Throwable) {
                broken = e
                throw e
            }
        }
    }

    fun check(feature: LayoutFeature, target: Target) {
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
                    assertTrue("Completion $where offered $offered", LEFTOVER_FUNCTION !in offered.orEmpty())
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

    /** Writes the layout and opens its folder as File > Open does, picking the leg's SDK when the chooser asks. */
    private fun open() {
        directory = Files.createTempDirectory("matrix_layout_${layout.id}").toFile()
        val (later, first) = layout.files().entries.partition { (relative, _) ->
            event == Event.DEPS_FETCHED && relative.startsWith(layout.deps)
        }
        write(first)
        VfsRootAccess.allowRootAccess(disposable, directory.canonicalPath, PathManager.getSystemPath())
        root = writtenFolder(directory)
        HeadlessDataManager.fallbackToProductionDataManager(disposable)

        val sdk = runInEdtAndGet { LegSdk.register(disposable) }
        val chooser = RecordedChooser(disposable) { state -> state.entries.single { it.sdk.name == sdk.name } }
        val path = directory.toPath()
        val project = runBlocking {
            ProjectUtil.openOrImportAsync(
                path,
                createTestOpenProjectOptions().copy(projectRootDir = path, runConfigurators = true),
            )
        } ?: error("$directory did not open")
        IndexingTestUtil.waitUntilIndexesAreReady(project)
        chooser.awaitAsk()
        MixSyncTestHelpers.awaitMixDepsSyncs(project)
        IndexingTestUtil.waitUntilIndexesAreReady(project)

        if (later.isNotEmpty() || event == Event.LEFTOVER_DELETED) {
            write(later)
            if (event == Event.LEFTOVER_DELETED) FileUtil.delete(File(directory, layout.leftoverDeps))
            runInEdtAndWait { VfsUtil.markDirtyAndRefresh(false, true, true, root) }
            MixSyncTestHelpers.awaitMixDepsSyncs(project)
            IndexingTestUtil.waitUntilIndexesAreReady(project)
        }

        val modules = ModuleManager.getInstance(project).modules
        val caller = modules.singleOrNull() ?: modules.single { it.name == "caller_app" }
        val projectFixture = OpenedProject(project, caller)
        fixture = IdeaTestFixtureFactory.getFixtureFactory()
            .createCodeInsightFixture(projectFixture, TempDirTestFixtureImpl())
            .also { it.setUp() }
    }

    private fun write(files: List<Map.Entry<String, String>>) {
        for ((relative, text) in files) {
            FileUtil.writeToFile(File(directory, relative), text)
        }
    }

    fun close() {
        val opened = fixture ?: return
        fixture = null
        try {
            ModuleManager.getInstance(opened.project).modules.forEach(LegSdk::tearDown)
            opened.tearDown()
        } finally {
            try {
                Disposer.dispose(disposable)
            } finally {
                FileUtil.delete(directory)
            }
        }
    }
}

/** Shares the prefix completion is asked with. */
private const val LEFTOVER_FUNCTION = "dep_valid"

/** A project the plugin's own open has already made, closed with the fixture. */
private class OpenedProject(private val opened: Project, private val callerModule: Module) : IdeaProjectTestFixture {
    private val disposable = Disposer.newDisposable("opened ${opened.name}")

    override fun getProject(): Project = opened

    override fun getModule(): Module = callerModule

    override fun getTestRootDisposable(): Disposable = disposable

    override fun setUp() = Unit

    override fun tearDown() {
        Disposer.dispose(disposable)
        // The fixture tears down on the EDT, which closeProjectAsync would wait for from the EDT itself.
        PlatformTestUtil.forceCloseProjectWithoutSaving(opened)
    }
}
