package org.elixir_lang.code_insight

import com.intellij.codeInsight.lookup.LookupManager
import com.intellij.ide.impl.HeadlessDataManager
import com.intellij.ide.impl.ProjectUtil
import com.intellij.openapi.Disposable
import com.intellij.openapi.application.PathManager
import com.intellij.openapi.application.runReadActionBlocking
import com.intellij.openapi.application.runWriteAction
import com.intellij.openapi.command.WriteCommandAction
import com.intellij.openapi.components.serviceIfCreated
import com.intellij.openapi.module.Module
import com.intellij.openapi.module.ModuleManager
import com.intellij.openapi.module.ModuleUtilCore
import com.intellij.openapi.project.DumbService
import com.intellij.openapi.project.Project
import com.intellij.openapi.roots.ModuleRootEvent
import com.intellij.openapi.roots.ModuleRootListener
import com.intellij.openapi.roots.ModuleRootManager
import com.intellij.openapi.roots.ModuleRootModificationUtil
import com.intellij.openapi.roots.ProjectFileIndex
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.util.io.FileUtil
import com.intellij.openapi.vfs.VfsUtil
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.openapi.vfs.newvfs.impl.VfsRootAccess
import com.intellij.psi.PsiPolyVariantReference
import com.intellij.testFramework.IndexingTestUtil
import com.intellij.testFramework.PlatformTestUtil
import com.intellij.testFramework.createTestOpenProjectOptions
import com.intellij.testFramework.fixtures.CodeInsightTestFixture
import com.intellij.testFramework.fixtures.IdeaProjectTestFixture
import com.intellij.testFramework.fixtures.IdeaTestFixtureFactory
import com.intellij.testFramework.fixtures.impl.TempDirTestFixtureImpl
import com.intellij.testFramework.junit5.TestApplication
import com.intellij.testFramework.runInEdtAndGet
import com.intellij.testFramework.runInEdtAndWait
import com.intellij.testFramework.utils.parameterInfo.MockCreateParameterInfoContext
import com.intellij.testFramework.utils.parameterInfo.MockParameterInfoUIContext
import org.elixir_lang.documentation.quickDocumentationAtCaret
import org.elixir_lang.expander.LegSdk
import org.elixir_lang.junit.writtenFolder
import org.elixir_lang.mix.sync.MixDepsSyncService
import org.elixir_lang.mix.sync.MixSyncTestHelpers
import org.elixir_lang.psi.Arguments
import org.elixir_lang.sdk.choice.RecordedChooser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.jupiter.api.DynamicContainer
import org.junit.jupiter.api.DynamicContainer.dynamicContainer
import org.junit.jupiter.api.DynamicTest.dynamicTest
import org.junit.jupiter.api.TestFactory
import java.io.File
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicInteger
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.nanoseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.runBlocking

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
            LayoutFeature.entries
                .filter { event != Event.DEP_REMOVED || it != LayoutFeature.FIND_USAGES }
                .map { feature -> feature to target }
        }
        var unchecked = cells.size

        return dynamicContainer(
            "layout,${layout.id},${event.id}",
            cells.map { (feature, target) ->
                dynamicTest("${feature.id}[layout,${layout.id},${target.id},${event.id}]") {
                    try {
                        // The open dispatches to the EDT, so it is waited for off it.
                        project.ensureOpen()
                        project.ask(feature, target, "${feature.id}[layout,${layout.id},${target.id},${event.id}]")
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
    LEFTOVER_DELETED("leftover_deleted"),

    /** The caller's `mix.exs` stops declaring the dependency; its files stay where they are. */
    DEP_REMOVED("dep_removed");

    fun happensTo(layout: Layout): Boolean = when (this) {
        AT_OPEN -> true
        DEPS_FETCHED -> layout.fetched
        LEFTOVER_DELETED -> layout.leftover
        DEP_REMOVED -> layout == Layout.PLAIN || layout == Layout.UMBRELLA
    }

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
    /** The caller's folder outside an umbrella. */
    private val project: String = "",
    private val dependencyFolder: String? = null,
    private val declaration: String = """{:slicedep, "~> 1.0"}""",
    /** Whether the dependency is one `mix deps.get` writes after the open. */
    val fetched: Boolean = true,
    /** The caller's `deps_path` outside an umbrella. */
    private val ownDepsPath: String? = null,
    /** Another project in the folder, which fetches the same dependency from Hex. */
    private val peer: String? = null,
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
    ),

    /** Two projects side by side, one a `path:` dependency of the other. */
    PONCHO(
        "poncho",
        project = "caller_app/",
        dependencyFolder = "slicedep/",
        declaration = """{:slicedep, path: "../slicedep"}""",
        fetched = false,
    ),

    /** A `path:` dependency on a checkout inside the folder another project fetches into. */
    OTHERS_DEPS(
        "path_into_other_projects_deps",
        project = "caller_app/",
        dependencyFolder = "shared/slicedep/sd/",
        declaration = """{:slicedep, path: "../shared/slicedep/sd"}""",
        fetched = false,
    ),

    /** A `path:` dependency whose folder is not named for its app. */
    SUBDIR(
        "path_dependency_in_subdirectory",
        project = "caller_app/",
        dependencyFolder = "shared/checkout/sd/",
        declaration = """{:slicedep, path: "../shared/checkout/sd"}""",
        fetched = false,
    ),

    /** Two projects fetching into one folder, asked from each. */
    SHARED_DEPS("shared_deps_path_first", project = "caller_app/", ownDepsPath = "../deps", peer = "other/"),
    SHARED_DEPS_SECOND("shared_deps_path_second", project = "other/", ownDepsPath = "../deps", peer = "caller_app/"),

    /** A project nested in another takes a `path:` dependency on a checkout the outer one fetched. */
    NESTED_INTO_OUTER_DEPS(
        "nested_path_into_outer_deps",
        umbrellaFolder = "outer/",
        project = "outer/tools/",
        declaration = """{:slicedep, path: "../deps/slicedep"}""",
        peer = "outer/",
    ),

    /** The same from a project beside the one that fetched. */
    BESIDE_INTO_DEPS(
        "beside_path_into_other_deps",
        umbrellaFolder = "outer/",
        project = "tools/",
        declaration = """{:slicedep, path: "../outer/deps/slicedep"}""",
        peer = "outer/",
    );

    private val umbrella: Boolean get() = apps != null
    val targets: List<Target> get() = Target.entries.filter { umbrella || it != Target.SIBLING }
    val caller: String get() = apps?.let { "${it}caller_app/" } ?: project
    private val dependencyRoot: String get() = dependencyFolder ?: "${deps}slicedep/"
    val deps: String get() = "${umbrellaFolder}deps/"
    val leftoverDeps: String get() = "${caller}deps/"

    fun definition(target: Target): String = when (target) {
        Target.DEPENDENCY -> "${dependencyRoot}lib/slicedep.ex"
        Target.SIBLING -> "${apps}sibling_app/lib/sibling.ex"
        Target.OWN -> "${caller}lib/own.ex"
    }

    fun callerMixExs(declaresDependency: Boolean = callerDeclaresDependency): String {
        val dependencies = listOfNotNull(
            declaration.takeIf { declaresDependency },
            "{:sibling_app, in_umbrella: true}".takeIf { umbrella },
        ).joinToString()

        return mixExs(
            "Caller",
            """[app: :caller_app, version: "0.1.0", deps: deps()$depsPath]""",
            "  defp deps, do: [$dependencies]\n",
        )
    }

    private val depsPath: String
        get() = (if (umbrella) appDepsPath else ownDepsPath)?.let { """, deps_path: "$it"""" }.orEmpty()

    fun files(): Map<String, String> {
        val files = linkedMapOf<String, String>()
        if (umbrella) {
            files["${umbrellaFolder}mix.exs"] = mixExs("Root", """[apps_path: "$appsPath"]""", "")
            val siblingDependencies = if (callerDeclaresDependency) "" else declaration
            files["${apps}sibling_app/mix.exs"] = mixExs(
                "Sibling",
                """[app: :sibling_app, version: "0.1.0", deps: deps()$depsPath]""",
                "  defp deps, do: [$siblingDependencies]\n",
            )
        }
        files["${caller}mix.exs"] = callerMixExs()
        if (peer != null) {
            files["${peer}mix.exs"] = mixExs(
                "Peer",
                """[app: :peer, version: "0.1.0", deps: deps()$depsPath]""",
                "  defp deps, do: [{:slicedep, \"~> 1.0\"}]\n",
            )
        }
        if (this == OTHERS_DEPS) {
            val fetched = """{:slicedep, git: "https://example.invalid/slicedep.git", subdir: "sd"}"""
            files["other/mix.exs"] = mixExs(
                "Other",
                """[app: :other, version: "0.1.0", deps: deps(), deps_path: "../shared"]""",
                "  defp deps, do: [$fetched]\n",
            )
        }
        files["${dependencyRoot}mix.exs"] = mixExs("Dep", """[app: :slicedep, version: "1.0.0"]""", "")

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
            files["${leftoverDeps}slicedep/mix.exs"] = files.getValue("${dependencyRoot}mix.exs")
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
    private val rootsChanges = AtomicInteger()
    private var rootsChangesAtFirstCell = 0
    private lateinit var syncsAtFirstCell: String

    private val myFixture get() = fixture!!
    private val project: Project get() = myFixture.project

    fun ensureOpen() {
        broken?.let { throw it }
        if (fixture == null) {
            try {
                open()
            } catch (e: Throwable) {
                broken = e
                // Left alive, the disposable fails every later layout.
                Disposer.dispose(disposable)
                throw e
            }
        }
    }

    /**
     * A wrong answer is asked for again once syncs and indexes are waited for, so the report tells a short window from
     * an answer that stays wrong. `dep_removed` expects nothing, which a window would also give, so it asks once.
     */
    fun ask(feature: LayoutFeature, target: Target, cell: String) {
        val first = failureOf(feature, target) ?: return
        val firstState = answerState()
        if (event == Event.DEP_REMOVED) throw AssertionError("${first.message}; then: $firstState", first)

        val asked = System.nanoTime()
        var last: AssertionError
        do {
            Thread.sleep(100)
            MixSyncTestHelpers.awaitMixDepsSyncs(project)
            IndexingTestUtil.waitUntilIndexesAreReady(project)
            last = failureOf(feature, target) ?: run {
                val took = (System.nanoTime() - asked).nanoseconds
                println("$LATE_ANSWER $cell after $took; first: ${first.message}; then: $firstState")
                return
            }
        } while (System.nanoTime() - asked < ASK_AGAIN_TIMEOUT.inWholeNanoseconds)

        throw AssertionError(
            "${first.message}; then: $firstState; still wrong after $ASK_AGAIN_TIMEOUT: ${last.message}; " +
                "now: ${answerState()}",
            first,
        )
    }

    private fun failureOf(feature: LayoutFeature, target: Target): AssertionError? = runInEdtAndGet {
        try {
            check(feature, target)
            null
        } catch (e: AssertionError) {
            e
        }
    }

    private fun answerState(): String {
        val entries = runReadActionBlocking {
            ModuleRootManager.getInstance(callerModule(project)).orderEntries.map { it.presentableName }
        }
        return "the caller's order entries: $entries; ${state(project)}; " +
            "sync: ${syncCounts()}, at the first cell: $syncsAtFirstCell; " +
            "roots changes since the first cell: ${rootsChanges.get() - rootsChangesAtFirstCell}"
    }

    private fun syncCounts(): String = project.serviceIfCreated<MixDepsSyncService>()?.counts.toString()

    private fun check(feature: LayoutFeature, target: Target) {
        val where = "from ${layout.id} into ${target.id}"
        val definition = layout.definition(target)
        val declared = event != Event.DEP_REMOVED
        val definitions = if (declared) listOf(definition) else emptyList()

        when (feature) {
            LayoutFeature.RESOLVE -> {
                openCall(target)
                val reference = myFixture.file.findReferenceAt(myFixture.caretOffset)
                val resolved = (reference as? PsiPolyVariantReference)?.multiResolve(false)
                    ?.filter { it.isValidResult }?.mapNotNull { it.element }
                    ?: listOfNotNull(reference?.resolve())
                assertEquals("Resolve $where", definitions, resolved.map { path(it.containingFile.virtualFile) }.distinct())
            }
            LayoutFeature.GO_TO -> {
                openCall(target)
                val landed = myFixture.gotoDeclarationTargetsAtCaret().orEmpty()
                    .mapNotNull { it.destination?.containingFile?.virtualFile }.map(::path).distinct()
                assertEquals("Go To Declaration $where", definitions, landed)
            }
            LayoutFeature.COMPLETION -> {
                open("${layout.caller}lib/complete_${target.id}.ex", target.function.dropLast(2))
                val text = myFixture.editor.document.text
                try {
                    myFixture.completeBasic()
                    val offered = myFixture.lookupElementStrings
                    // A single match is inserted without a lookup.
                    val answered = offered?.contains(target.function) ?: myFixture.editor.document.text.contains(target.function)
                    assertEquals("Completion $where offered $offered", declared, answered)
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
                assertEquals(
                    "Quick Documentation $where: $html",
                    declared,
                    html?.contains("Slice documentation of ${target.id}.") == true,
                )
            }
            LayoutFeature.PARAMETER_INFO -> {
                open("${layout.caller}lib/call_${target.id}.ex", "${target.function}(")
                val signatures = parameterInfo()
                assertEquals("Parameter Info $where: $signatures", declared, signatures.any { it.contains("slice_argument") })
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

    /** Writes the layout and opens its folder as File > Open does, giving every module the leg's SDK as the user's pick does. */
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
        RecordedChooser(disposable) { state -> state.entries.single { it.sdk.name == sdk.name } }
        val path = directory.toPath()
        val project = runBlocking {
            ProjectUtil.openOrImportAsync(
                path,
                createTestOpenProjectOptions().copy(projectRootDir = path, runConfigurators = true),
            )
        } ?: error("$directory did not open")
        project.messageBus.connect(disposable).subscribe(
            ModuleRootListener.TOPIC,
            object : ModuleRootListener {
                override fun rootsChanged(event: ModuleRootEvent) {
                    rootsChanges.incrementAndGet()
                }
            },
        )
        val opened = state(project)
        IndexingTestUtil.waitUntilIndexesAreReady(project)
        // One write action: off it, the commit can overwrite roots a Mix sync has written since the model was taken.
        runInEdtAndWait {
            runWriteAction {
                ModuleManager.getInstance(project).modules.forEach { ModuleRootModificationUtil.setModuleSdk(it, sdk) }
            }
        }
        MixSyncTestHelpers.awaitMixDepsSyncs(project)
        IndexingTestUtil.waitUntilIndexesAreReady(project)
        if (event == Event.AT_OPEN || event == Event.DEP_REMOVED) awaitRoots(project, opened)

        if (later.isNotEmpty() || event == Event.LEFTOVER_DELETED || event == Event.DEP_REMOVED) {
            write(later)
            if (event == Event.DEP_REMOVED) {
                val mixExs = File(directory, "${layout.caller}mix.exs")
                FileUtil.writeToFile(mixExs, layout.callerMixExs(declaresDependency = false))
            }
            if (event == Event.LEFTOVER_DELETED) FileUtil.delete(File(directory, layout.leftoverDeps))
            runInEdtAndWait { VfsUtil.markDirtyAndRefresh(false, true, true, root) }
            MixSyncTestHelpers.awaitMixDepsSyncs(project)
            IndexingTestUtil.waitUntilIndexesAreReady(project)
        }
        if (event == Event.DEPS_FETCHED || event == Event.LEFTOVER_DELETED) awaitRoots(project, opened)

        val caller = callerModule(project)
        val projectFixture = OpenedProject(project, caller)
        fixture = IdeaTestFixtureFactory.getFixtureFactory()
            .createCodeInsightFixture(projectFixture, TempDirTestFixtureImpl())
            .also { it.setUp() }
        rootsChangesAtFirstCell = rootsChanges.get()
        syncsAtFirstCell = syncCounts()
    }

    private fun callerModule(project: Project): Module {
        val callerFile = root.findFileByRelativePath("${layout.caller}mix.exs") ?: error("no caller mix.exs")

        return ModuleUtilCore.findModuleForFile(callerFile, project)
            ?: error("${layout.caller} is in none of ${ModuleManager.getInstance(project).modules.map { it.name }}")
    }

    /**
     * A Mix deps sync not yet scheduled when [MixSyncTestHelpers.awaitMixDepsSyncs] looks is not waited for, so wait
     * until the caller reaches the other folders. Failing at the limit keeps `dep_removed` from passing on roots
     * that were never there.
     */
    private fun awaitRoots(project: Project, opened: String) {
        val wanted = layout.targets.filter { it != Target.OWN }.map(layout::definition)
        val deadline = System.nanoTime() + ROOTS_TIMEOUT.inWholeNanoseconds
        var missing: List<String>
        do {
            missing = runReadActionBlocking {
                val caller = callerModule(project)
                val index = ProjectFileIndex.getInstance(project)
                wanted.filter { relative ->
                    val file = root.findFileByRelativePath(relative)
                    file == null || index.getOrderEntriesForFile(file).none { it.ownerModule == caller }
                }
            }
            if (missing.isNotEmpty()) Thread.sleep(100)
        } while (missing.isNotEmpty() && System.nanoTime() < deadline)

        if (missing.isNotEmpty()) {
            val sync = project.serviceIfCreated<MixDepsSyncService>()?.counts
            val entries = runReadActionBlocking {
                ModuleRootManager.getInstance(callerModule(project)).orderEntries.map { it.presentableName }
            }
            fail(
                "matrix layout ${layout.id} ${event.id}: not reached after $ROOTS_TIMEOUT: $missing; " +
                    "sync: $sync; the caller's order entries: $entries; " +
                    "as opened, before the SDK was given: $opened; now: ${state(project)}"
            )
        }
        MixSyncTestHelpers.awaitMixDepsSyncs(project)
        IndexingTestUtil.waitUntilIndexesAreReady(project)
    }

    /** Each module's SDK and whether indexing is running. */
    private fun state(project: Project): String = runReadActionBlocking {
        val sdks = ModuleManager.getInstance(project).modules.associate {
            it.name to ModuleRootManager.getInstance(it).sdk?.name
        }
        "SDKs $sdks, dumb ${DumbService.isDumb(project)}"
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

private val ROOTS_TIMEOUT = 2.minutes
private val ASK_AGAIN_TIMEOUT = 10.seconds

/** Starts the line a cell prints when only a later ask was right. */
private const val LATE_ANSWER = "matrix layout late answer:"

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
