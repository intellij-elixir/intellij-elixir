package org.elixir_lang.mix.project

import com.intellij.openapi.application.WriteAction
import com.intellij.openapi.module.ModifiableModuleModel
import com.intellij.openapi.module.Module
import com.intellij.openapi.module.ModuleManager
import com.intellij.openapi.roots.ContentEntry
import com.intellij.openapi.roots.ModuleRootManager
import com.intellij.openapi.roots.ModuleRootModificationUtil
import com.intellij.openapi.roots.SourceFolder
import com.intellij.openapi.util.SystemInfoRt
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.testFramework.VfsTestUtil
import org.elixir_lang.junit.HeavyTestCase
import org.elixir_lang.mix.project.found.importTicked
import org.elixir_lang.mix.project.found.moduleNamed
import org.jetbrains.jps.model.java.JavaResourceRootType
import org.jetbrains.jps.model.java.JavaSourceRootType
import org.jetbrains.jps.model.java.JpsJavaExtensionService

/** What the modules around a Mix project mark in it, once it gets a module of its own. */
class EnclosingModuleFoldersHeavyTest : HeavyTestCase() {
    private lateinit var work: VirtualFile

    override fun setUp() {
        super.setUp()
        work = tempDir.createVirtualDir("work")
    }

    fun testAMadeModuleTakesItsFoldersOffTheModuleAround() {
        writeMixExs("web/elixir", "web_elixir")
        val web = moduleMarking("web", "src" to SOURCES, "elixir/lib" to SOURCES, "elixir/test" to TEST_SOURCES, "elixirs" to SOURCES)
        writeMixExs("hub", "hub", UMBRELLA_MIX_EXS)
        writeMixExs("hub/apps/alpha", "alpha")
        val hub = moduleMarking("hub", "lib" to SOURCES, "apps/alpha/lib" to SOURCES, "apps/beta/lib" to SOURCES)
        writeMixExs("box/outer", "outer")
        writeMixExs("box/outer/inner", "inner")
        val box = moduleMarking("box", "outer/gen" to SOURCES, "outer/inner/gen" to SOURCES)

        make("web/elixir", "hub/apps/alpha", "box/outer", "box/outer/inner")

        assertEquals("web's", mapOf("web/src" to SOURCES, "web/elixirs" to SOURCES), marks(web))
        assertEquals("web_elixir's", mapOf("web/elixir/lib" to SOURCES, "web/elixir/test" to TEST_SOURCES), sourceMarks("web_elixir"))
        assertEquals("hub's", mapOf("hub/lib" to SOURCES, "hub/apps/beta/lib" to SOURCES), marks(hub))
        assertEquals("alpha's", mapOf("hub/apps/alpha/lib" to SOURCES, "hub/apps/alpha/test" to TEST_SOURCES), sourceMarks("alpha"))
        assertEquals("box's", emptyMap<String, String>(), marks(box))
        assertEquals("outer's", SOURCES, sourceMarks("outer")["box/outer/gen"])
        assertEquals("inner's", SOURCES, sourceMarks("inner")["box/outer/inner/gen"])
    }

    fun testAFolderOnlyTheUserMarkedMovesWithItsTypeAndProperties() {
        writeMixExs("web/elixir", "web_elixir")
        val web = moduleMarking("web", "elixir/docs" to RESOURCES)
        val generated = JpsJavaExtensionService.getInstance().createSourceRootProperties("com.example", true)
        update(web) { it.addSourceFolder("${it.url}/elixir/gen", JavaSourceRootType.SOURCE, generated) }

        make("web/elixir")

        assertEquals("web's", emptyMap<String, String>(), marks(web))
        val marks = sourceMarks("web_elixir")
        assertEquals("docs", RESOURCES, marks["web/elixir/docs"])
        assertEquals("gen", "$SOURCES com.example generated", marks["web/elixir/gen"])
    }

    fun testAnExclusionMoves() {
        writeMixExs("web/elixir", "web_elixir")
        writeMixExs("web/api", "api")
        val web = moduleMarking("web", "out" to EXCLUDED, "elixir/out" to EXCLUDED, "elixir/_build" to EXCLUDED, "api" to EXCLUDED)

        make("web/elixir", "web/api")

        assertEquals("web's", mapOf("web/out" to EXCLUDED), marks(web))
        val marks = marks(moduleNamed(project, "web_elixir"))
        assertEquals("out", EXCLUDED, marks["web/elixir/out"])
        assertEquals("_build", EXCLUDED, marks["web/elixir/_build"])
        assertFalse("api's module excludes the whole of it", "web/api" in marks(moduleNamed(project, "api")))
    }

    fun testFoldersMarkedInAnotherCaseAreTakenWhereCaseFolds() {
        writeMixExs("web/elixir", "web_elixir")
        val web = moduleMarking("web", "Elixir/gen" to SOURCES, "Elixir" to EXCLUDED)
        val before = marks(web)

        make("web/elixir")

        val sensitive = SystemInfoRt.isFileSystemCaseSensitive
        assertEquals("web's", if (sensitive) before else emptyMap(), marks(web))
        val marks = marks(moduleNamed(project, "web_elixir")).mapKeys { (path, _) -> path.lowercase() }
        assertEquals("gen", if (sensitive) null else SOURCES, marks["web/elixir/gen"])
        assertFalse("the module excludes the whole of it", "web/elixir" in marks)
    }

    fun testModuleFromExistingSourcesTakesThemToo() {
        writeMixExs("web/elixir", "web_elixir")
        val web = moduleMarking("web", "src" to SOURCES, "elixir/lib" to SOURCES, "elixir/gen" to SOURCES)

        importTicked(project, folder("web/elixir"), "web_elixir")

        assertEquals("web's", mapOf("web/src" to SOURCES), marks(web))
        assertEquals("gen", SOURCES, sourceMarks("web_elixir")["web/elixir/gen"])
    }

    fun testAnotherModulesFoldersBelowStay() {
        writeMixExs("web/elixir", "web_elixir")
        moduleMarking("web/elixir/tools")
        val web = moduleMarking("web", "elixir/tools" to SOURCES, "elixir/tools/gen" to TEST_SOURCES, "elixir/lib" to SOURCES)

        make("web/elixir")

        assertEquals("web's", mapOf("web/elixir/tools" to SOURCES, "web/elixir/tools/gen" to TEST_SOURCES), marks(web))
    }

    fun testAReusedModuleTakesNothing() {
        writeMixExs("web/elixir", "web_elixir")
        val own = moduleAt("web_elixir", folder("web/elixir"))
        val web = moduleMarking("web", "elixir/lib" to SOURCES, "elixir/gen" to SOURCES)

        assertSame(own, make("web/elixir").single())

        assertEquals("web's", mapOf("web/elixir/lib" to SOURCES, "web/elixir/gen" to SOURCES), marks(web))
    }

    fun testAHandedModelLeavesThem() {
        writeMixExs("web/elixir", "web_elixir")
        val web = moduleMarking("web", "elixir/lib" to SOURCES)
        val model = ModuleManager.getInstance(project).getModifiableModel()

        make("web/elixir", model = model)
        WriteAction.run<Throwable> { model.commit() }

        assertEquals("web's", mapOf("web/elixir/lib" to SOURCES), marks(web))
    }

    private fun make(vararg folders: String, model: ModifiableModuleModel? = null): List<Module> =
        org.elixir_lang.mix.Project.createModulesForOtpApps(
            project, folders.map { OtpApp(folder(it), folder(it).findChild("mix.exs")!!) }, model, work,
        )

    private fun writeMixExs(path: String, app: String, mixExs: String = mixExs(app)) {
        VfsTestUtil.createFile(work, "$path/mix.exs", mixExs)
    }

    /** A Java module at [path], with the [marks] in its content root. */
    private fun moduleMarking(path: String, vararg marks: Pair<String, String>): Module {
        val module = moduleAt(path.replace('/', '-'), work.findFileByRelativePath(path) ?: VfsTestUtil.createDir(work, path), JAVA_MODULE)
        update(module) { entry ->
            for ((folder, mark) in marks) {
                val url = "${entry.url}/$folder"
                when (mark) {
                    SOURCES -> entry.addSourceFolder(url, false)
                    TEST_SOURCES -> entry.addSourceFolder(url, true)
                    RESOURCES -> entry.addSourceFolder(url, JavaResourceRootType.RESOURCE)
                    else -> entry.addExcludeFolder(url)
                }
            }
        }
        return module
    }

    private fun update(module: Module, change: (ContentEntry) -> Unit) =
        ModuleRootModificationUtil.updateModel(module) { model -> change(model.contentEntries.single()) }

    /** Each folder [module] marks, by its path from [work]. */
    private fun marks(module: Module): Map<String, String> {
        val entry = ModuleRootManager.getInstance(module).contentEntries.single()
        val sources = entry.sourceFolders.associate { it.url to described(it) }
        return (sources + entry.excludeFolderUrls.associateWith { EXCLUDED }).mapKeys { (url, _) -> url.removePrefix("${work.url}/") }
    }

    private fun sourceMarks(module: String): Map<String, String> = marks(moduleNamed(project, module)).filterValues { it != EXCLUDED }

    private fun described(folder: SourceFolder): String {
        val kind = when (folder.rootType) {
            is JavaResourceRootType -> RESOURCES
            else -> if (folder.isTestSource) TEST_SOURCES else SOURCES
        }
        val isGenerated = folder.jpsElement.getProperties(JavaSourceRootType.SOURCE)?.isForGeneratedSources == true
        return listOfNotNull(kind, folder.packagePrefix.ifEmpty { null }, "generated".takeIf { isGenerated }).joinToString(" ")
    }

    private fun folder(path: String): VirtualFile = work.findFileByRelativePath(path)!!

    private companion object {
        const val SOURCES = "sources"
        const val TEST_SOURCES = "test sources"
        const val RESOURCES = "resources"
        const val EXCLUDED = "excluded"
    }
}
