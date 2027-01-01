package org.elixir_lang.expander

import com.intellij.codeInsight.daemon.DaemonCodeAnalyzer
import com.intellij.codeInsight.daemon.SyntheticPsiFileSupport
import com.intellij.openapi.application.WriteAction
import com.intellij.openapi.module.Module
import com.intellij.openapi.module.ModuleManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.projectRoots.Sdk
import com.intellij.openapi.roots.ModifiableRootModel
import com.intellij.openapi.roots.ModuleRootManager
import com.intellij.openapi.roots.ModuleRootModificationUtil
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.util.io.FileUtil
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VfsUtil
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiFileFactory
import com.intellij.psi.PsiManager
import com.intellij.testFramework.IndexingTestUtil
import com.intellij.testFramework.PlatformTestUtil
import com.intellij.testFramework.PsiTestUtil
import com.intellij.testFramework.TestApplicationManager
import com.intellij.testFramework.UsefulTestCase
import com.intellij.testFramework.builders.EmptyModuleFixtureBuilder
import com.intellij.testFramework.fixtures.CodeInsightTestFixture
import com.intellij.testFramework.fixtures.IdeaTestFixtureFactory
import com.intellij.testFramework.fixtures.impl.CodeInsightTestFixtureImpl
import com.intellij.testFramework.fixtures.impl.CodeInsightTestFixtureImpl.SelectionAndCaretMarkupApplyPolicy.UPDATE_DOCUMENT_AND_LEAVE_IT_DIRTY
import com.intellij.util.ThrowableRunnable
import org.elixir_lang.ElixirLanguage
import org.elixir_lang.code_insight.GtduNavigation
import org.elixir_lang.code_insight.gtduNavigationAtCaret
import org.elixir_lang.declaration.CandidateSource
import org.elixir_lang.declaration.Use
import org.elixir_lang.declaration.disableExpander
import org.elixir_lang.declaration.enableExpander
import org.elixir_lang.declaration.expanderSwitch
import org.elixir_lang.documentation.CompiledBuild
import org.elixir_lang.documentation.addCompiledLibrary
import org.elixir_lang.expander.ExpanderSourceRows.lineOf
import org.elixir_lang.expander.ExpanderSourceRows.read
import org.elixir_lang.expander.ExpanderSourceRows.render
import org.elixir_lang.jps.shared.ElixirModuleTypeId.ELIXIR_MODULE_TYPE_ID
import org.elixir_lang.junit.UnsavedTextOverwrites
import org.elixir_lang.junit.logs.UnexpectedLogs
import org.elixir_lang.mix.Project.MIX_EXS
import org.elixir_lang.mix.project.found.stopMakingModules
import org.elixir_lang.mix.project.mixExs
import org.elixir_lang.mix.sync.MixSyncTestHelpers
import org.elixir_lang.model.psi.config.caret
import org.elixir_lang.model.psi.config.disableMixDepsCheck
import java.io.File
import kotlin.time.Duration.Companion.seconds

/**
 * A test on disk, in a `CodeInsightTestFixture` whose files are real ones, with one module on the leg's SDK and the
 * features answered as no switch says, whatever a test before it set.
 */
abstract class LegSdkFixtureTestCase : UsefulTestCase() {
    protected lateinit var myFixture: CodeInsightTestFixture
    protected lateinit var module: Module
    protected val project: Project get() = myFixture.project

    /** The files [held] and [addPlaced] keep: an expansion, or a `.beam`'s mirror, goes with its file's PSI, which nothing else keeps. */
    private val heldFiles = mutableSetOf<PsiFile>()

    /** The value [ask] and [answered] read unless named: the computing one. */
    protected open val source: CandidateSource get() = ExpanderSource

    @Throws(Throwable::class)
    override fun runBare(testRunnable: ThrowableRunnable<Throwable>) {
        UnexpectedLogs.failOnUnexpectedLogs {
            TestApplicationManager.getInstance()
            super.runBare(testRunnable)
        }
    }

    override fun setUp() {
        expanderSwitch(false, testRootDisposable)
        super.setUp()
        UnsavedTextOverwrites.failUntil(testRootDisposable)

        val factory = IdeaTestFixtureFactory.getFixtureFactory()
        val builder = factory.createFixtureBuilder("${javaClass.name}.$name")
        myFixture = factory.createCodeInsightFixture(builder.fixture)
        val moduleBuilder = builder.addModule(EmptyModuleFixtureBuilder::class.java)
        myFixture.setUp()
        module = moduleBuilder.fixture.module
        stopMakingModules(project, myFixture.testRootDisposable)
        // After the stop, which would otherwise wait out the quiet period a new content root starts.
        PsiTestUtil.addSourceContentToRoots(module, LocalFileSystem.getInstance().refreshAndFindFileByPath(myFixture.tempDirPath)!!)
        // The fixture's own disposable, which goes before the fixture's check for leaked SDKs.
        disableMixDepsCheck(myFixture.testRootDisposable)
        setUpSdk(LegSdk.setUp(module, myFixture.testRootDisposable))
        // A lookup or a rename's template turns the daemon on as it ends unless a counted disable holds, and the
        // fixture's own switch isn't counted. After the SDK's setup, whose modal progress turns the daemon on as it ends.
        DaemonCodeAnalyzer.getInstance(project).disableUpdateByTimer(myFixture.testRootDisposable)
    }

    /** What a test adds once the module has the leg's [sdk]. */
    protected open fun setUpSdk(sdk: Sdk) {}

    /** [element]'s file, relative to the project, or from `elixir/` for the SDK's, and its 1-based line. */
    protected fun place(element: PsiElement): String {
        val file = element.containingFile.originalFile
        val path = FileUtil.toSystemIndependentName(file.virtualFile.path)
        val relative = FileUtil.getRelativePath(FileUtil.toSystemIndependentName(myFixture.tempDirPath), path, '/')
            ?.takeUnless { it.startsWith("..") }
            ?: path.substringAfterLast("/lib/elixir/", "").takeIf { it.isNotEmpty() }?.let { "elixir/$it" }
            ?: path

        return "$relative:${lineOf(element)}"
    }

    /** [text], its indent trimmed, as the project's [path], [CALLER] unless named, indexed. */
    protected fun caller(text: String, path: String = CALLER): PsiFile {
        val file = myFixture.addFileToProject(path, text.trimIndent() + "\n")
        IndexingTestUtil.waitUntilIndexesAreReady(project)

        return file
    }

    /** An Elixir module named [name] on the fixture module's SDK, with what [roots] adds. */
    protected fun newModule(name: String, roots: (ModifiableRootModel) -> Unit): Module {
        val iml = File(FileUtil.createTempDirectory("imls", null), "$name.iml").toPath()
        val added = WriteAction.computeAndWait<Module, Throwable> { ModuleManager.getInstance(project).newModule(iml, ELIXIR_MODULE_TYPE_ID) }
        ModuleRootModificationUtil.updateModel(added) { model ->
            roots(model)
            model.sdk = ModuleRootManager.getInstance(module).sdk
        }

        return added
    }

    /** The copy of [file] a diff shows. */
    protected fun diffCopyOf(file: PsiFile): PsiFile = read {
        PsiFileFactory.getInstance(project).createFileFromText(file.name, ElixirLanguage, file.text, true, false)
            .also { SyntheticPsiFileSupport.markFileWithUrl(it.viewProvider.virtualFile, file.virtualFile.url) }
    }

    /**
     * A template at [path] holding [text], under a `mix.exs` as a project's are: the run of the module that embeds it
     * reads it from the directory the project compiles in. A file opened at a caret is then left as it is on disk, where
     * that run read it: the fixture would otherwise write it back, and the write moves what the run read.
     */
    protected fun addTemplate(path: String, text: String) {
        (myFixture as CodeInsightTestFixtureImpl).setSelectionAndCaretMarkupApplyPolicy(UPDATE_DOCUMENT_AND_LEAVE_IT_DIRTY)
        addMixExs("templates")
        caller(text, path)
    }

    /**
     * The `mix.exs` of [app], where there is none: a run then knows the directory its files compile in, which before
     * Elixir 1.14.4 a `quote location: :keep` needs.
     */
    protected fun addMixExs(app: String) {
        if (myFixture.tempDirFixture.getFile(MIX_EXS) == null) myFixture.addFileToProject(MIX_EXS, mixExs(app))
        // It starts a sync of the project's dependencies, whose write would cancel a resolve under way.
        MixSyncTestHelpers.awaitMixDepsSyncs(project)
    }

    /** The Phoenix project [compiled]'s files and dependencies as the module's; `null` on a leg other than its lock's. */
    internal fun phoenixDemo(
        compiled: Result<PhoenixRouterFixture.Compiled?> = PhoenixRouterFixture.demo,
    ): PhoenixRouterFixture.Compiled? =
        compiled.getOrThrow()?.also { openMixProject(it.project) }

    /** The files and dependencies of the compiled Mix project at [dir] as the module's. */
    internal fun openMixProject(dir: File): PhoenixCorpus {
        val corpus = PhoenixCorpus(project, myFixture.testRootDisposable, dir)
        corpus.setUp(module)
        // The project's `mix.exs` starts a sync of its dependencies, whose write would cancel a resolve under way.
        MixSyncTestHelpers.awaitMixDepsSyncs(project)
        IndexingTestUtil.waitUntilIndexesAreReady(project)

        return corpus
    }

    /**
     * [phoenixDemo] with `routers/` a source root too and named in its `mix.exs`'s `elixirc_paths` until the test ends, as
     * the oracle compiles it, so its routers are found from source, and the expander on or off as [expander] says; `null`
     * on a leg other than its lock's.
     */
    internal fun demoWithRouters(expander: Boolean = true): PhoenixRouterFixture.Compiled? {
        val compiled = phoenixDemo() ?: return null
        val routers = LocalFileSystem.getInstance().refreshAndFindFileByIoFile(File(compiled.project, "routers"))!!
        PsiTestUtil.addSourceRoot(module, routers)
        compileRouters(compiled.project)
        if (expander) enableExpander(myFixture.testRootDisposable) else disableExpander(myFixture.testRootDisposable)

        return compiled
    }

    /** [root]'s `mix.exs` naming `routers` beside `lib` until the test ends, written back as it was after. */
    private fun compileRouters(root: File) {
        val mixExs = LocalFileSystem.getInstance().refreshAndFindFileByIoFile(File(root, MIX_EXS))!!
        val written = VfsUtil.loadText(mixExs)
        val lib = "defp elixirc_paths(_), do: [\"lib\"]"
        check(lib in written) { "${mixExs.path} no longer names `lib` alone" }
        WriteAction.runAndWait<Throwable> { VfsUtil.saveText(mixExs, written.replace(lib, "defp elixirc_paths(_), do: [\"lib\", \"routers\"]")) }
        Disposer.register(myFixture.testRootDisposable) { WriteAction.runAndWait<Throwable> { VfsUtil.saveText(mixExs, written) } }
        // The edit starts a sync of the project's dependencies, whose write would cancel a resolve under way.
        MixSyncTestHelpers.awaitMixDepsSyncs(project)
    }

    protected fun demoRoot(): VirtualFile = LocalFileSystem.getInstance().findFileByIoFile(PhoenixRouterFixture.demo.getOrThrow()!!.project)!!

    /**
     * [text], its indent trimmed, as the demo's file at [path] until the test ends, indexed. A template's owners are the
     * demo's, as an app's are its router's project's: a project reaches only the modules of the projects it depends on.
     */
    protected fun demoFile(path: String, text: String): PsiFile {
        val root = demoRoot()
        val created = generateSequence(File(root.path, path)) { it.parentFile }.takeWhile { !it.exists() }.lastOrNull()
            ?: error("the demo already has $path")
        val file = WriteAction.computeAndWait<VirtualFile, Throwable> {
            val directory = VfsUtil.createDirectoryIfMissing(root, path.substringBeforeLast('/'))!!
            directory.createChildData(this, path.substringAfterLast('/')).also { VfsUtil.saveText(it, text.trimIndent() + "\n") }
        }
        Disposer.register(myFixture.testRootDisposable) {
            WriteAction.runAndWait<Throwable> { LocalFileSystem.getInstance().findFileByIoFile(created)?.delete(this) }
        }
        IndexingTestUtil.waitUntilIndexesAreReady(project)

        return PsiManager.getInstance(project).findFile(file)!!
    }

    /** A template at the demo's [path] holding [text], opened at a caret as it is on disk, where its owner's run read it. */
    protected fun demoTemplate(path: String, text: String) {
        (myFixture as CodeInsightTestFixtureImpl).setSelectionAndCaretMarkupApplyPolicy(UPDATE_DOCUMENT_AND_LEAVE_IT_DIRTY)
        demoFile(path, text)
    }

    /** The test's file at [path], else the demo's. */
    protected fun file(path: String): VirtualFile = myFixture.tempDirFixture.getFile(path) ?: demoRoot().findFileByRelativePath(path)!!

    /** Where Go to Declaration at [marked] in the [CALLER] lands: each target as [render] writes it, sorted. */
    protected fun destinations(marked: String, render: (PsiElement) -> String = this::place): String {
        myFixture.caret(CALLER, marked)

        return destinationsAtCaret(render)
    }

    /** Where [navigation], Go to Declaration at the caret, lands: each target as [render] writes it, sorted. */
    protected fun destinationsAtCaret(
        render: (PsiElement) -> String,
        navigation: GtduNavigation = myFixture.gtduNavigationAtCaret(),
    ): String =
        when (navigation) {
            is GtduNavigation.GotoDeclaration ->
                navigation.targets.map { target -> read { render(target.destination!!) } }.sorted().joinToString("\n")
            GtduNavigation.None -> "none"
            is GtduNavigation.ShowUsages -> "show usages"
        }

    /**
     * [block]'s value with each warm-up it starts left to the background, as in the IDE; that warm-up, if any, has run,
     * and the re-read it queued.
     */
    protected fun <T> withWarmUpsInTheBackground(block: () -> T): T {
        val warmUp = ExpanderWarmUp.getInstance(project)
        val answer = warmUp.asynchronous(block)
        warmed()

        return answer
    }

    /** Once the last warm-up started, and each queued before it, on the EDT too, has run. */
    protected fun warmed() {
        PlatformTestUtil.dispatchAllInvocationEventsInIdeEventQueue()
        val warmUp = ExpanderWarmUp.getInstance(project)
        warmUp.pending?.let(PlatformTestUtil::waitForPromise)
        PlatformTestUtil.waitForFuture(warmUp.drained(), 30.seconds.inWholeMilliseconds)
    }

    /** [file]'s expansion, held until the test ends or calls [letGo], so an ask in it reads it and runs nothing of its own. */
    protected fun held(file: PsiFile) {
        heldFiles += file
        expansion(ProjectModules.getInstance(project), file, inputs(file))
    }

    /** Whether the PSI of [file], [held] before, is gone once the test holds it no longer. */
    protected fun letGo(file: VirtualFile): Boolean {
        heldFiles.removeIf { it.virtualFile == file }

        return psiLetGo(project, file)
    }

    /** [file]'s inputs, which its SDK must give. */
    internal fun inputs(file: PsiFile): ProjectModules.Inputs = (SdkInputs.getInstance(project).inputsFor(file) as SdkInputs.Answer.Ready).inputs

    /**
     * `Elixir.Placed.beam`, in a library compiled for this test so that nothing has built its mirror, whose `__using__`
     * quotes `def f, do: 1`.
     */
    protected fun addPlaced(): VirtualFile {
        val library = myFixture.addCompiledLibrary(
            "defmodule Placed do\n  defmacro __using__(_) do\n    quote do\n      def f, do: 1\n    end\n  end\nend\n",
            CompiledBuild("Placed"),
        )
        IndexingTestUtil.waitUntilIndexesAreReady(project)

        return library.findChild("Elixir.Placed.beam")!!.also { heldFiles += read { PsiManager.getInstance(project).findFile(it)!! } }
    }

    /** [source]'s answer to [use]: its finds, one a line, then why it may be missing what [use] reaches. */
    protected fun ask(use: Use, source: CandidateSource = this.source): String = read { answered(use, source) }

    /** [ask]'s rendering of [source]'s answer to [use], under the read access the caller holds. */
    protected fun answered(use: Use, source: CandidateSource = this.source): String {
        val answer = source.answer(use, false)
        val found = render(answer.found)

        return (if (found.isEmpty()) "" else "$found\n") + "absence ${answer.absence?.name ?: "certain"}"
    }

    override fun tearDown() {
        try {
            heldFiles.clear()
            LegSdk.tearDown(module)
            myFixture.tearDown()
        } finally {
            super.tearDown()
        }
    }

    protected companion object {
        const val CALLER = "lib/caller.ex"

        /** `A`, whose `g` calls `f/0`, the head `use Placed` ([addPlaced]) injects. */
        const val CALLS_PLACED = "defmodule A do\n  use Placed\n  def g, do: f()\nend\n"
    }
}
