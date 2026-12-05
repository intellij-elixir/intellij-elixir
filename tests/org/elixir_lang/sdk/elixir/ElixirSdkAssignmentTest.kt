package org.elixir_lang.sdk.elixir

import com.intellij.facet.FacetManager
import com.intellij.openapi.application.ReadAction
import com.intellij.openapi.application.WriteAction
import com.intellij.openapi.module.Module
import com.intellij.openapi.projectRoots.Sdk
import com.intellij.openapi.projectRoots.impl.ProjectJdkImpl
import com.intellij.openapi.roots.JdkOrderEntry
import com.intellij.openapi.roots.ModuleJdkOrderEntry
import com.intellij.openapi.roots.ModuleRootManager
import com.intellij.openapi.roots.ModuleRootModificationUtil
import com.intellij.openapi.roots.ProjectRootManager
import com.intellij.openapi.roots.ui.configuration.projectRoot.ProjectSdksModel
import org.elixir_lang.Facet
import org.elixir_lang.facet.FacetModelFixtures
import org.elixir_lang.facet.SmallIdeFacetHeavyTestCase
import org.elixir_lang.junit.HeavyTestCase
import org.elixir_lang.sdk.SdkFixtures
import org.elixir_lang.sdk.SdkFixtures.fakeHome

private fun jdkEntries(module: Module): List<JdkOrderEntry> =
    ModuleRootManager.getInstance(module).orderEntries.filterIsInstance<JdkOrderEntry>()

private fun copyRoot(app: Module, root: Module) =
    WriteAction.runAndWait<Throwable> { ElixirSdkAssignment.copyRoot(app, ElixirSdkAssignment.entry(root)) }

private fun entry(module: Module): ElixirSdkAssignment.Entry =
    ReadAction.computeBlocking<ElixirSdkAssignment.Entry, Throwable> { ElixirSdkAssignment.entry(module) }

private fun splitFrom(app: Module, root: Module): ElixirSdkAssignment.Entry? =
    ReadAction.computeBlocking<ElixirSdkAssignment.Entry?, Throwable> { ElixirSdkAssignment.splitFrom(app, root) }

/** IntelliJ IDEA: an `ELIXIR_MODULE` gets the pick as its module SDK, any other module as the project SDK. */
class ElixirSdkAssignmentTest : HeavyTestCase() {
    private fun sdk(name: String): Sdk =
        SdkFixtures.register(SdkFixtures.elixirSdk(name, fakeHome("elixir/$name")), testRootDisposable)

    private fun jdk(name: String): Sdk = SdkFixtures.jdk(name, testRootDisposable)

    private fun assign(module: Module, sdk: Sdk) = WriteAction.runAndWait<Throwable> { ElixirSdkAssignment.assign(module, sdk) }

    private val projectSdk: Sdk? get() = ProjectRootManager.getInstance(project).projectSdk

    /** [pick] is the project SDK, and [module] inherits it. */
    private fun assertProjectSdkInherited(pick: Sdk) {
        assertSame(pick, projectSdk)
        assertTrue(ModuleRootManager.getInstance(module).isSdkInherited)
    }

    private fun projectJdk(): Sdk = SdkFixtures.projectJdk(project, "JDK 21", testRootDisposable)

    private fun ownEntry(module: Module): ModuleJdkOrderEntry? =
        ModuleRootManager.getInstance(module).orderEntries.filterIsInstance<ModuleJdkOrderEntry>().singleOrNull()

    fun testAnElixirModuleGetsThePickAsItsModuleSdk() {
        val module = elixirModule("elixir")
        val pick = sdk("pick")

        assign(module, pick)

        assertSame(pick, ownEntry(module)?.jdk)
        assertNull(projectSdk)
    }

    fun testAnInheritingModuleGetsThePickAsTheProjectSdk() {
        val pick = sdk("pick")
        ModuleRootModificationUtil.setSdkInherited(module)

        assign(module, pick)

        assertProjectSdkInherited(pick)
    }

    fun testAModuleWithNoSdkEntryGetsThePickAsTheProjectSdkAndNoEntry() {
        val pick = sdk("pick")

        assign(module, pick)

        assertSame(pick, projectSdk)
        assertEmpty(jdkEntries(module))
    }

    fun testAnotherModulesOwnElixirSdkGoesToInherit() {
        val before = sdk("before")
        val pick = sdk("pick")
        ModuleRootModificationUtil.setModuleSdk(module, before)

        assign(module, pick)

        assertProjectSdkInherited(pick)
    }

    fun testAnotherModulesDanglingElixirEntryGoesToInherit() {
        val pick = sdk("pick")
        ModuleRootModificationUtil.updateModel(module) { it.setInvalidSdk("deleted", Type.instance.name) }

        assign(module, pick)

        assertProjectSdkInherited(pick)
    }

    fun testAnotherModulesJdkStays() {
        val jdk = jdk("jdk")
        val pick = sdk("pick")
        ModuleRootModificationUtil.setModuleSdk(module, jdk)

        assign(module, pick)

        assertSame(pick, projectSdk)
        assertSame(jdk, ownEntry(module)?.jdk)
    }

    fun testFacetModuleGivenElixirKeepsItsJdk() {
        val jdk = projectJdk()
        val pick = sdk("pick")
        SdkFixtures.inheritingFacetModule(module)

        assign(module, pick)

        assertSame(pick, projectSdk)
        assertSame(jdk, ownEntry(module)?.jdk)
        assertSame(pick, ReadAction.computeBlocking<Sdk?, Throwable> { ElixirSdkLookup.resolve(module).sdk })
    }

    fun testOtherFacetModulesKeepTheirJdk() {
        val jdk = projectJdk()
        SdkFixtures.inheritingFacetModule(module)
        val other = SdkFixtures.inheritingFacetModule(createModule("other facet module"))

        assign(module, sdk("pick"))

        assertSame(jdk, ownEntry(other)?.jdk)
    }

    /** The table finds an SDK by name before type, so this entry's SDK is the JDK, and the entry is not Elixir's. */
    fun testAnEntryStoredAsElixirsThatNowFindsAJdkIsLeft() {
        val jdk = jdk("shared name")
        val pick = sdk("pick")
        ModuleRootModificationUtil.updateModel(module) { it.setInvalidSdk(jdk.name, Type.instance.name) }

        assign(module, pick)

        assertSame(pick, projectSdk)
        assertSame(jdk, ownEntry(module)?.jdk)
    }

    fun testAModelCopyIsWrittenAsTheTableSdksModuleSdk() {
        val module = elixirModule("elixir")
        val pick = sdk("pick")

        assign(module, copyOf(pick))

        assertSame(pick, ownEntry(module)?.jdk)
    }

    fun testAModelCopyIsWrittenAsTheTableSdkAsProjectSdk() {
        val pick = sdk("pick")

        assign(module, copyOf(pick))

        assertSame(pick, projectSdk)
    }

    fun testInheritSetsInherit() {
        val module = elixirModule("elixir")
        ModuleRootModificationUtil.setModuleSdk(module, sdk("own"))

        WriteAction.runAndWait<Throwable> { ElixirSdkAssignment.inherit(module) }

        assertTrue(ModuleRootManager.getInstance(module).isSdkInherited)
    }

    fun testAssignProjectSdkKeepsJdkForInheritors() {
        val jdk = projectJdk()
        val pick = sdk("pick")
        ModuleRootModificationUtil.setSdkInherited(module)
        val facetModule = SdkFixtures.inheritingFacetModule(createModule("facet module"))

        WriteAction.runAndWait<Throwable> { ElixirSdkAssignment.assignProjectSdk(project, copyOf(pick)) }

        assertSame(pick, projectSdk)
        assertSame(jdk, ownEntry(module)?.jdk)
        assertSame(jdk, ownEntry(facetModule)?.jdk)
    }

    fun testAssignOnProjectSdkTargetUsesAssignProjectSdk() {
        val jdk = projectJdk()
        val other = createModule("other module").also { ModuleRootModificationUtil.setSdkInherited(it) }
        val pick = sdk("pick")
        ModuleRootModificationUtil.setModuleSdk(module, sdk("before"))

        assign(module, pick)

        assertProjectSdkInherited(pick)
        assertSame(jdk, ownEntry(other)?.jdk)
    }

    private fun inheriting(name: String): Module = elixirModule(name).also { ModuleRootModificationUtil.setSdkInherited(it) }

    private fun owning(name: String, sdk: Sdk): Module = elixirModule(name).also { ModuleRootModificationUtil.setModuleSdk(it, sdk) }

    /** An `ELIXIR_MODULE` "hub" whose own entry names the Elixir SDK "deleted", which the table doesn't have. */
    private fun namingDeleted(): Module =
        elixirModule("hub").also { module -> ModuleRootModificationUtil.updateModel(module) { it.setInvalidSdk("deleted", Type.instance.name) } }

    /** An app owning an SDK of its own inherits once given [root]'s entry. */
    private fun assertAppInheritsFrom(root: Module) {
        val app = owning("alpha", sdk("own"))

        copyRoot(app, root)

        assertTrue(ModuleRootManager.getInstance(app).isSdkInherited)
    }

    fun testCopyRootInherit() = assertAppInheritsFrom(inheriting("hub"))

    fun testCopyRootOwn() {
        val hubSdk = sdk("hub's")
        val root = owning("hub", hubSdk)
        val app = inheriting("alpha")

        copyRoot(app, root)

        assertSame(hubSdk, ownEntry(app)?.jdk)
    }

    fun testCopyRootUnresolvedName() {
        val root = namingDeleted()
        val app = owning("alpha", sdk("own"))

        copyRoot(app, root)

        val entry = ownEntry(app)!!
        assertNull(entry.jdk)
        assertEquals("deleted", entry.jdkName)
        assertEquals(Type.instance.name, entry.jdkTypeName)
    }

    /** A root with no SDK entry reads the project SDK, so its app inherits. */
    fun testCopyRootOfNoSdkInherits() = assertAppInheritsFrom(elixirModule("hub"))

    /** A root whose own entry is a JDK reads the project SDK, as [ElixirSdkLookup.resolve] reads it, so its app inherits. */
    fun testCopyRootOfAJdkInherits() = assertAppInheritsFrom(owning("hub", jdk("JDK 21")))

    fun testEntryOfAnUnresolvedElixirNameIsItsName() =
        assertEquals(ElixirSdkAssignment.Entry.Named("deleted"), entry(namingDeleted()))

    fun testEntryOfAJdkIsInherited() =
        assertEquals(ElixirSdkAssignment.Entry.Inherited, entry(owning("hub", jdk("JDK 21"))))

    fun testAnAppNamingAnotherSdkIsSplit() =
        assertEquals(ElixirSdkAssignment.Entry.Named("own"), splitFrom(owning("alpha", sdk("own")), inheriting("hub")))

    /** A root whose own entry is a JDK reads the project SDK, as its inheriting app does. */
    fun testAnInheritingAppOfAJdkRootIsNotSplit() = assertNull(splitFrom(inheriting("alpha"), owning("hub", jdk("JDK 21"))))

    /** Only the project SDK reaches a module that isn't an `ELIXIR_MODULE`, so it takes no umbrella root's entry. */
    fun testOnlyAnElixirModuleTakesItsRootsEntry() {
        assertTrue(ElixirSdkAssignment.takesRootEntry(elixirModule("alpha")))
        assertFalse(ElixirSdkAssignment.takesRootEntry(module))
    }

    private fun copyOf(sdk: Sdk): Sdk {
        val model = ProjectSdksModel().apply { reset(project) }
        val copy = model.findSdk(sdk.name)!!
        assertNotSame(sdk, copy)
        return copy
    }
}

/** A small IDE: the module's Elixir facet names the pick. */
class ElixirSdkAssignmentSmallIdeTest : SmallIdeFacetHeavyTestCase() {
    private fun assign(sdk: Sdk) = WriteAction.runAndWait<Throwable> { ElixirSdkAssignment.assign(module, sdk) }

    fun testAModuleWithoutAFacetIsGivenOneNamingThePick() {
        val pick = models.register("pick")

        assign(pick)

        assertEquals("Elixir facet", FacetManager.getInstance(module).getFacetByType(Facet.ID)?.name)
        assertEquals("pick", FacetModelFixtures.storedName(module))
    }

    fun testAnExistingFacetNamesThePick() {
        val before = models.register("before")
        val pick = models.register("pick")
        FacetModelFixtures.assign(module, before)

        assign(pick)

        assertEquals(1, FacetManager.getInstance(module).getFacetsByType(Facet.ID).size)
        assertEquals("pick", FacetModelFixtures.storedName(module))
    }

    fun testAPickNotYetInTheTableIsNamed() {
        assign(ProjectJdkImpl("not yet applied", Type.instance))

        assertEquals("not yet applied", FacetModelFixtures.storedName(module))
    }

    fun testCopyRootFacet() {
        FacetModelFixtures.assign(module, models.register("hub's"))
        val app = createModule("alpha")

        copyRoot(app, module)

        assertEquals("hub's", FacetModelFixtures.storedName(app))
    }

    fun testCopyRootFacetUnresolvedName() {
        FacetModelFixtures.nameFacet(module, "deleted")
        val app = createModule("alpha").also { FacetModelFixtures.assign(it, models.register("own")) }

        copyRoot(app, module)

        assertEquals("deleted", FacetModelFixtures.storedName(app))
    }

    /** A facet naming no SDK names none, as [ElixirSdkLookup.ownSdk] reads it. */
    fun testEntryOfAnEmptyFacetNameIsNone() {
        FacetModelFixtures.nameFacet(module, "")

        assertEquals(ElixirSdkAssignment.Entry.None, entry(module))
    }

    fun testNoModuleOrProjectSdkIsWritten() {
        val pick = models.register("pick")

        assign(pick)

        assertNull(ProjectRootManager.getInstance(project).projectSdk)
        assertEmpty(jdkEntries(module))
    }
}
