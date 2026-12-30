package org.elixir_lang.expander

import com.intellij.codeInsight.daemon.SyntheticPsiFileSupport
import com.intellij.openapi.application.WriteAction
import com.intellij.openapi.module.Module
import com.intellij.openapi.module.ModuleManager
import com.intellij.openapi.projectRoots.Sdk
import com.intellij.openapi.roots.ModifiableRootModel
import com.intellij.openapi.roots.ModuleOrderEntry
import com.intellij.openapi.roots.ModuleRootModificationUtil
import com.intellij.openapi.util.io.FileUtil
import com.intellij.openapi.vfs.VfsUtil
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.openapi.vfs.newvfs.impl.VfsRootAccess
import com.intellij.psi.PsiDocumentManager
import com.intellij.psi.PsiElementResolveResult
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiFileFactory
import com.intellij.psi.PsiFileSystemItem
import com.intellij.psi.PsiManager
import com.intellij.psi.ResolveResult
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.IndexingTestUtil
import org.elixir_lang.ElixirLanguage
import org.elixir_lang.NameArity
import org.elixir_lang.beam.BeamLibraryFixture
import org.elixir_lang.code_insight.completion.parameterTail
import org.elixir_lang.code_insight.completion.shownLookup
import org.elixir_lang.code_insight.completion.shownLookupStrings
import org.elixir_lang.code_insight.gotoDeclarationTargetsAtCaret
import org.elixir_lang.declaration.enableExpander
import org.elixir_lang.documentation.compiledModules
import org.elixir_lang.expander.ExpanderSourceRows.locationOf
import org.elixir_lang.expander.ExpanderSourceRows.read
import org.elixir_lang.jps.shared.ElixirModuleTypeId.ELIXIR_MODULE_TYPE_ID
import org.elixir_lang.junit.writtenFolder
import org.elixir_lang.mix.project.mixExsReturning
import org.elixir_lang.mix.sync.MixSyncTestHelpers
import org.elixir_lang.model.psi.config.caret
import org.elixir_lang.notification.setup_sdk.Provider
import org.elixir_lang.psi.call.Call
import org.elixir_lang.psi.isLoaded
import org.elixir_lang.psi.loads
import org.elixir_lang.reference.Resolver
import org.elixir_lang.reference.resolver.moduleOf
import org.elixir_lang.reference.resolver.narrowedScope
import org.elixir_lang.sdk.SdkFixtures
import org.elixir_lang.sdk.elixir.ElixirSdkLookup
import org.elixir_lang.sdk.elixir.sdk
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutorService
import java.util.concurrent.TimeUnit
import org.elixir_lang.mix.Project as MixProject
import org.elixir_lang.reference.resolver.Module as ModuleResolver

/** A dependency whose library's source folder is in a module's content, or in none. */
class DependencyInContentTest : LegSdkFixtureTestCase() {
    private lateinit var sdk: Sdk
    private lateinit var root: VirtualFile

    override fun setUp() {
        // The quoter's connection thread starts with the first compile; started before the fixture, it is no leak.
        SHARED_BEAM
        FOO_BEAM
        super.setUp()
    }

    override fun setUpSdk(sdk: Sdk) {
        this.sdk = sdk
    }

    /** `b`, the module made last, uses `shared`'s folder as a library, and its SDK is another. */
    fun testAFileInAModulesContentAsksAsThatModule() {
        val other = SdkFixtures.register(SdkFixtures.elixirSdk("other", sdk.homePath!!), myFixture.testRootDisposable)
        val modules = layOut(Layout.SOURCE)
        val b = modules.getValue("b")
        ModuleRootModificationUtil.setModuleSdk(b, other)
        settle()
        val source = psi("shared/lib/shared.ex")
        val user = psi("shared/lib/shared_user.ex")
        val diffCopy = diffCopyOf(source)

        read {
            val scope = narrowedScope(user, project)
            val beams = listOf("a", "b").map { vf("$it/_build/dev/lib/shared/ebin/Elixir.Shared.beam") }
            assertEquals("the builds in scope", emptyList<VirtualFile>(), beams.filter(scope::contains))
            assertEquals(
                "the copies that load",
                listOf(source.virtualFile),
                ModuleResolver.resolveLoadable(user, "Shared").loaded.map { it.element.containingFile.originalFile.virtualFile },
            )
            for ((name, item) in mapOf("a file" to user, "the source" to source, "a diff's copy" to diffCopy, "a folder" to source.parent)) {
                assertAsksAsShared(name, item!!)
            }
        }
        ModuleRootModificationUtil.setModuleSdk(b, null)
        assertNull("the source's banner", read { Provider().collectNotificationData(project, source.virtualFile) })
    }

    fun testAFileInAModulesContentPrefersThatModulesCopy() {
        layOutTwoCopies()
        val user = psi("shared/lib/shared_user.ex")

        assertOnlyInSourceIsExported("Shared", user)
        assertEquals("the copy preferred", listOf(vf("shared/lib/shared.ex")), preferredCopies(user))
    }

    fun testADiffsCopyOfAModulesFilePrefersThatModulesCopy() {
        layOutTwoCopies()

        assertEquals(listOf(vf("shared/lib/shared.ex")), preferredCopies(diffCopyOf(psi("shared/lib/shared_user.ex"))))
    }

    /** The module `outer` holds `a`'s folder, so `a.ex` is under both modules' content and `outer.ex` under `outer`'s alone. */
    fun testCodeInALibrarysSourcePrefersTheModuleWithTheNearestContentRoot() {
        val a = layOut(Layout.INSIDE).getValue("a")
        ModuleRootModificationUtil.updateModel(a) { it.contentEntries.single().addExcludeFolder(vf("a/vendor/foo")) }
        newModule("outer") { it.addContentEntry(root) }
        WriteAction.runAndWait<Throwable> { root.createChildData(this, "outer.ex") }
        settle()

        read {
            val inLibrary = PsiTreeUtil.findChildOfType(psi("a/vendor/foo/lib/foo.ex"), Call::class.java)!!
            val candidates = listOf("outer.ex", CALLER_FILE).map { PsiElementResolveResult(psi(it)) }

            assertNull("the library's own module", moduleOf(inLibrary))
            assertEquals(listOf(vf(CALLER_FILE)), filesOf(Resolver.preferred(inLibrary, false, candidates)))
        }
    }

    /** [Layout.SOURCE], where the module `shared` depends on `other`, whose `Shared` has no `only_in_source/0`. */
    private fun layOutTwoCopies() {
        val shared = layOut(Layout.SOURCE).getValue("shared")
        val directory = FileUtil.createTempDirectory("other", null)
        VfsRootAccess.allowRootAccess(myFixture.testRootDisposable, directory.path)
        FileUtil.writeToFile(File(directory, "lib/shared.ex"), source("Shared"))
        val folder = writtenFolder(directory)
        ModuleRootModificationUtil.addDependency(shared, newModule("other") { MixProject.addFolders(it, folder) })
        settle()
    }

    /** The files of the copies of `Shared` preferred of the two [asker] loads. */
    private fun preferredCopies(asker: PsiFile): List<VirtualFile> = read {
        val loaded = ModuleResolver.resolveLoadable(asker, "Shared").loaded
        assertSize(2, loaded)

        filesOf(Resolver.preferred(asker, false, loaded))
    }

    private fun filesOf(results: List<ResolveResult>): List<VirtualFile> =
        results.map { it.element!!.containingFile.originalFile.virtualFile }

    private fun diffCopyOf(file: PsiFile): PsiFile = read {
        PsiFileFactory.getInstance(project).createFileFromText(file.name, ElixirLanguage, file.text, true, false)
            .also { SyntheticPsiFileSupport.markFileWithUrl(it.viewProvider.virtualFile, file.virtualFile.url) }
    }

    private fun assertAsksAsShared(name: String, item: PsiFileSystemItem) {
        val (module, resolution) = ElixirSdkLookup.resolveWithModule(item)

        assertEquals("$name's module and SDK", "shared" to sdk.name, module?.name to resolution.sdk?.name)
    }

    fun testAColdGoToLandsInAChosenSourceOutsideEveryModule() = assertAColdGoToLands("shared.ex:2", Layout.SOURCES_ONLY)
    fun testAColdGoToLandsInAChosenSourceInContent() = assertAColdGoToLands("shared.ex:2", Layout.CONTENT)
    fun testAColdGoToLandsInAChosenSourceInASourceRoot() = assertAColdGoToLands("shared.ex:2", Layout.SOURCE)
    fun testAColdGoToLandsInAChosenSourceInItsConsumersContent() = assertAColdGoToLands("foo.ex:2", Layout.INSIDE)

    fun testAColdGoToLandsInAChosenBuild() {
        layOut(Layout.BUILT)

        assertEquals(listOf("shared.ex"), coldGoTo("Shared.hel<caret>lo()").map { it.substringBefore(':') })
    }

    /** Elixir loads the build, which doesn't define it. */
    fun testAColdGoToFindsNothingOnlyAnUnloadedSourceDefines() {
        layOut(Layout.BUILT, "defmodule A do\n  use Missing\n  def call, do: Shared.only_in_source()\nend\n")

        assertEquals(emptyList<String>(), coldGoTo("Shared.only_in<caret>_source()"))
    }

    /** Its module is loaded from the build, yet a source open in the editor finds its own functions. */
    fun testAColdGoToInAnUnloadedSourceFindsItsOwnFunction() {
        val source = unloadedSource("  def only_in_source, do: 1\n  def again, do: only_in_source()\n")

        assertEquals(listOf("shared.ex:3"), coldGoTo("again, do: only_in<caret>_source()", source))
    }

    fun testAColdGoToInADiffsCopyOfAnUnloadedSourceFindsItsOwnFunction() {
        unloadedSource("  def only_in_source, do: 1\n  def again, do: only_in_source()\n")
        val diffCopy = diffCopyOf(psi("shared/lib/shared.ex")).viewProvider.virtualFile

        assertEquals(listOf("shared.ex:3"), coldGoTo("again, do: only_in<caret>_source()", diffCopy))
    }

    /** The build has `hello/0`, which the source writes with a default. */
    fun testCompletionInAnUnloadedSourceOffersItsOwnFunctionOnce() {
        val source = unloadedSource("  def hello(greeting \\\\ nil), do: greeting\n  def again, do: hel\n")
        enableExpander(testRootDisposable)
        myFixture.caret(source, "again, do: hel<caret>\n")

        val offered = myFixture.shownLookup().items.filter { it.lookupString == "hello" }
        assertEquals(listOf("(greeting \\\\ nil)"), offered.map(::parameterTail))
    }

    /** `shared.ex`, holding [definitions] past a `use` that isn't found, where Elixir loads the build made before it. */
    private fun unloadedSource(definitions: String): VirtualFile {
        layOut(Layout.BUILT)
        val source = vf("shared/lib/shared.ex")
        WriteAction.runAndWait<Throwable> { VfsUtil.saveText(source, "defmodule Shared do\n  use Missing\n${definitions}end\n") }
        settle()

        return source
    }

    fun testAColdGoToOfAnSdksFunctionLandsOnce() {
        layOut(Layout.SOURCE)
        attachSdkSources(module)

        // One clause in every Elixir version: each clause is a target.
        assertEquals(listOf("list.ex"), coldGoTo("List.flat<caret>ten([1])").map { it.substringBefore(':') })
    }

    fun testCompletionPastAnUnfoundUseOffersADependencysFunctionOutsideEveryModule() = assertCompletionOffersHello(Layout.SOURCES_ONLY)
    fun testCompletionPastAnUnfoundUseOffersADependencysFunctionInASourceRoot() = assertCompletionOffersHello(Layout.UNBUILT)

    fun testCompletionPastAnUnfoundUseOffersNothingOnlyAnUnloadedSourceDefines() =
        assertDoesntContain(offeredPastAnUnfoundUse(Layout.BUILT, "only_in"), "only_in_source")

    /** Loading its tree is most of what a completion over many dependencies would cost. */
    fun testCompletionPastAnUnfoundUseLoadsNoTreeOfAnUnloadedSource() {
        layOut(Layout.BUILT, "defmodule A do\n  use Missing\n  def call, do: only_in\nend\n")
        enableExpander(testRootDisposable)
        myFixture.caret(vf(CALLER_FILE), "do: only_in<caret>\n")
        // Writing the files leaves them for the expander's names tracker, which parses them at its next read.
        read { ModuleNamesTracker.getInstance(project).modificationCount }
        dropPsi(project)
        val source = vf("shared/lib/shared.ex")
        assertFalse("shared.ex is let go", isLoaded(project, source))

        val (_, loaded) = loads(project) { myFixture.shownLookupStrings() }

        assertDoesntContain(loaded, source)
    }

    fun testASourceInContentIsItsBeamsCopy() = assertASourceIsItsBeamsCopy(Layout.CONTENT)
    fun testASourceInASourceRootIsItsBeamsCopy() = assertASourceIsItsBeamsCopy(Layout.SOURCE)
    fun testASourceInItsConsumersContentIsItsBeamsCopy() = assertASourceIsItsBeamsCopy(Layout.INSIDE)

    /** Only the source defines `only_in_source/0`. */
    private fun assertASourceIsItsBeamsCopy(layout: Layout) {
        layOut(layout)

        assertOnlyInSourceIsExported(layout.alias, psi(CALLER_FILE))
    }

    private fun assertOnlyInSourceIsExported(alias: String, asker: PsiFile) {
        val inputs = inputs(asker)

        val exports = read { ProjectModules.getInstance(project).exports(asker, "Elixir.$alias", inputs) }

        assertTrue("$exports", exports is ModuleExports.Present)
        assertContainsElements((exports as ModuleExports.Present).functions, NameArity("only_in_source", 0))
    }

    private fun assertAColdGoToLands(expected: String, layout: Layout) {
        layOut(layout)

        assertEquals(listOf(expected), coldGoTo("${layout.alias}.hel<caret>lo()"))
    }

    /** What the `use` brings in isn't known, so any module's function may be one it imports. */
    private fun assertCompletionOffersHello(layout: Layout) {
        assertContainsElements(offeredPastAnUnfoundUse(layout, "hel"), "hello")
    }

    private fun offeredPastAnUnfoundUse(layout: Layout, typed: String): List<String> {
        layOut(layout, "defmodule A do\n  use Missing\n  def call, do: $typed\nend\n")
        enableExpander(testRootDisposable)
        myFixture.caret(vf(CALLER_FILE), "do: $typed<caret>\n")

        return myFixture.shownLookupStrings()
    }

    /** The targets of the first Go to Declaration at [marked] in [file], each as `file:line`. */
    private fun coldGoTo(marked: String, file: VirtualFile = vf(CALLER_FILE)): List<String> {
        enableExpander(testRootDisposable)
        myFixture.caret(file, marked)

        return beforeAnyWarmUp { myFixture.gotoDeclarationTargetsAtCaret() }.orEmpty().map { target -> read { locationOf(target.destination!!) } }
    }

    /** [ask]'s answer with the warm-ups it starts held back until it returns, so that it reads nothing one of them expanded. */
    private fun <T> beforeAnyWarmUp(ask: () -> T): T {
        val warmUp = ExpanderWarmUp.getInstance(project)
        val executor = ExpanderWarmUp::class.java.getDeclaredField("executor").apply { isAccessible = true }.get(warmUp) as ExecutorService
        val gate = CountDownLatch(1)
        executor.submit { gate.await(60, TimeUnit.SECONDS) }

        return withWarmUpsInTheBackground {
            try {
                ask()
            } finally {
                gate.countDown()
            }
        }
    }

    // The layouts

    /**
     * Where the dependency's folder is, and what its libraries hold: `../shared` of the projects `a` and `b`, or, [INSIDE],
     * `vendor/foo` of `a`.
     */
    private enum class Layout(val shared: Shared, val built: Boolean) {
        BUILT(Shared.NO_MODULE, built = true),
        SOURCES_ONLY(Shared.NO_MODULE, built = false),
        CONTENT(Shared.CONTENT, built = true),
        SOURCE(Shared.SOURCE_ROOT, built = true),
        UNBUILT(Shared.SOURCE_ROOT, built = false),
        INSIDE(Shared.NO_MODULE, built = true);

        val dep get() = if (this == INSIDE) "foo" else "shared"
        val alias get() = if (this == INSIDE) "Foo" else "Shared"
        val folder get() = if (this == INSIDE) "a/vendor/foo" else "shared"
        val consumers get() = if (this == INSIDE) listOf("a") else listOf("a", "b")
    }

    /** What of the module `shared` the dependency's folder is. */
    private enum class Shared { NO_MODULE, CONTENT, SOURCE_ROOT }

    /** [layout] on disk and as modules, by name, each consumer with a library of its own; `a`'s file is [caller]. */
    private fun layOut(layout: Layout, caller: String = calling(layout, "A")): Map<String, Module> {
        val directory = FileUtil.createTempDirectory("dependency", null)
        VfsRootAccess.allowRootAccess(myFixture.testRootDisposable, directory.path)
        fun write(path: String, text: String) = FileUtil.writeToFile(File(directory, path), text)
        write("${layout.folder}/mix.exs", mixExsReturning("[app: :${layout.dep}, version: \"0.1.0\"]"))
        write("${layout.folder}/lib/${layout.dep}.ex", source(layout.alias, "  def only_in_source, do: 1\n"))
        if (layout.shared != Shared.NO_MODULE) write("shared/lib/shared_user.ex", calling(layout, "SharedUser"))
        for (consumer in layout.consumers) {
            val path = layout.folder.removePrefix("$consumer/").let { if (it == layout.folder) "../$it" else it }
            write("$consumer/mix.exs", mixExsReturning("[app: :$consumer, version: \"0.1.0\", deps: [{:${layout.dep}, path: \"$path\"}]]"))
            write("$consumer/lib/$consumer.ex", if (consumer == "a") caller else calling(layout, consumer.uppercase()))
            if (layout.built) {
                FileUtil.writeToFile(
                    File(directory, "${ebin(layout, consumer)}/Elixir.${layout.alias}.beam"),
                    if (layout == Layout.INSIDE) FOO_BEAM else SHARED_BEAM,
                )
            }
        }
        root = writtenFolder(directory)

        val modules = modules(layout)
        settle()
        removeWhatTheSyncMade(modules.values)
        for (consumer in layout.consumers) {
            BeamLibraryFixture.addLibrary(
                project,
                modules.getValue(consumer),
                "${layout.dep} [$consumer]",
                if (layout.built) listOf(vf(ebin(layout, consumer))) else emptyList(),
                listOf(vf("${layout.folder}/lib")),
            )
        }
        settle()

        return modules
    }

    private fun ebin(layout: Layout, consumer: String) = "$consumer/_build/dev/lib/${layout.dep}/ebin"

    private fun calling(layout: Layout, module: String) = "defmodule $module do\n  def call, do: ${layout.alias}.hello()\n  def sdk, do: List.flatten([1])\nend\n"

    /** The fixture's module as `a`, then `shared` where it is one, then `b`. */
    private fun modules(layout: Layout): Map<String, Module> {
        val a = module
        WriteAction.runAndWait<Throwable> {
            ModuleManager.getInstance(project).getModifiableModel().apply {
                renameModule(a, "a")
                commit()
            }
        }
        ModuleRootModificationUtil.updateModel(a) { model ->
            model.contentEntries.forEach(model::removeContentEntry)
            addProject(model, layout, "a")
        }

        return buildMap {
            put("a", a)
            when (layout.shared) {
                Shared.NO_MODULE -> {}
                Shared.CONTENT -> put("shared", newModule("shared") { it.addContentEntry(vf("shared")) })
                Shared.SOURCE_ROOT -> put("shared", newModule("shared") { MixProject.addFolders(it, vf("shared")) })
            }
            if ("b" in layout.consumers) put("b", newModule("b") { addProject(it, layout, "b") })
        }
    }

    /** The project [consumer]'s folder as [model]'s content, its build of the dependency excluded as a sync excludes it. */
    private fun addProject(model: ModifiableRootModel, layout: Layout, consumer: String) {
        MixProject.addFolders(model, vf(consumer))
        if (layout.built) model.contentEntries.single().addExcludeFolder(vf("$consumer/_build/dev/lib/${layout.dep}"))
    }

    private fun newModule(name: String, roots: (ModifiableRootModel) -> Unit): Module {
        val iml = File(FileUtil.createTempDirectory("imls", null), "$name.iml").toPath()
        val module = WriteAction.computeAndWait<Module, Throwable> { ModuleManager.getInstance(project).newModule(iml, ELIXIR_MODULE_TYPE_ID) }
        ModuleRootModificationUtil.updateModel(module) { model ->
            roots(model)
            model.sdk = sdk
        }

        return module
    }

    /** The libraries, and entries for `shared`, that a sync of the new modules made. */
    private fun removeWhatTheSyncMade(modules: Collection<Module>) {
        MixSyncTestHelpers.removeAllLibraries(project)
        for (module in modules) {
            ModuleRootModificationUtil.updateModel(module) { model ->
                model.orderEntries.filterIsInstance<ModuleOrderEntry>().forEach(model::removeOrderEntry)
            }
        }
    }

    private fun settle() {
        PsiDocumentManager.getInstance(project).commitAllDocuments()
        MixSyncTestHelpers.awaitMixDepsSyncs(project)
        IndexingTestUtil.waitUntilIndexesAreReady(project)
    }

    private fun vf(path: String): VirtualFile = root.findFileByRelativePath(path) ?: error("no $path")

    private fun psi(path: String): PsiFile = read { PsiManager.getInstance(project).findFile(vf(path))!! }

    private companion object {
        const val CALLER_FILE = "a/lib/a.ex"
        val SHARED_BEAM: ByteArray by lazy { compiled("Shared") }
        val FOO_BEAM: ByteArray by lazy { compiled("Foo") }

        /** The module [name], whose `hello` is on line 2, with [more] after it. */
        fun source(name: String, more: String = "") = "defmodule $name do\n  def hello, do: :world\n${more}end\n"

        /** The `.beam` of [source]'s module [name], compiled on the leg. */
        fun compiled(name: String): ByteArray = compiledModules(source(name)).values.single()
    }
}
