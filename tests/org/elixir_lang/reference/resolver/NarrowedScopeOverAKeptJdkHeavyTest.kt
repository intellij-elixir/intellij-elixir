package org.elixir_lang.reference.resolver

import com.intellij.openapi.application.ReadAction
import com.intellij.openapi.application.WriteAction
import com.intellij.openapi.module.Module
import com.intellij.openapi.module.ModuleManager
import com.intellij.openapi.module.ModuleTypeManager
import com.intellij.openapi.projectRoots.JavaSdk
import com.intellij.openapi.projectRoots.Sdk
import com.intellij.openapi.roots.ModuleRootManager
import com.intellij.openapi.roots.ModuleRootModificationUtil
import com.intellij.openapi.vfs.VfsUtilCore
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.openapi.vfs.newvfs.impl.VfsRootAccess
import com.intellij.psi.PsiManager
import com.intellij.psi.PsiPolyVariantReference
import com.intellij.testFramework.IndexingTestUtil
import com.intellij.testFramework.common.runAll
import org.elixir_lang.expander.ExpanderSourceRows.withExpanderSwitch
import org.elixir_lang.expander.ExpanderSourceRows.withoutExpanderSwitch
import org.elixir_lang.expander.appEbins
import org.elixir_lang.expander.legBeam
import org.elixir_lang.facet.FacetModelFixtures
import org.elixir_lang.junit.HeavyTestCase
import org.elixir_lang.junit.writtenFolder
import org.elixir_lang.sdk.SdkFixtures
import org.elixir_lang.sdk.elixir.ElixirSdkAssignment
import java.io.File

/**
 * On IntelliJ IDEA an Elixir SDK picked for a Java module with the Elixir facet becomes the project SDK, and the JDK it
 * replaces stays the module's own. `Enum.map` in that module resolves into the picked SDK.
 */
class NarrowedScopeOverAKeptJdkHeavyTest : HeavyTestCase() {
    private val models = FacetModelFixtures()

    override fun tearDown() = runAll(
        { models.removeAll() },
        { super.tearDown() },
    )

    fun testEnumResolvesInThePickedSdk() = assertEnumMapResolvesInto(rootsWithEnumBeam()) { it.ebin }

    fun testEnumResolvesIntoThePickedSdksSource() =
        withoutExpanderSwitch { assertEnumMapResolvesInto(rootsWithEnumSource()) { it.lib } }

    fun testEnumResolvesIntoThePickedSdksSourceWithTheExpanderOn() =
        withExpanderSwitch { assertEnumMapResolvesInto(rootsWithEnumSource(), appEbins("ELIXIR_LANG_ELIXIR_PATH")) { it.lib } }

    /** The other module, on the same JDK, has no Elixir facet. */
    fun testAModuleWithNoElixirFacetIsNotGivenThePickedSdk() {
        val roots = rootsWithEnumBeam()
        assertEnumMapResolvesInto(roots) { it.ebin }
        val proof = proofInAJavaModule("plain")
        ModuleRootModificationUtil.setModuleSdk(module("plain"), jdkOf(module("kept")))
        IndexingTestUtil.waitUntilIndexesAreReady(project)

        assertEquals("the folders Enum.map resolves into", emptyList<VirtualFile>(), resolvedFolders(proof))
    }

    private fun rootsWithEnumBeam(): FacetModelFixtures.Roots = models.roots("KeptJdkPick", testRootDisposable).also {
        val enum = checkNotNull(legBeam("Elixir.Enum"))
        enum.copyTo(File(it.ebin.path, enum.name))
        writtenFolder(File(it.ebin.path))
    }

    private fun rootsWithEnumSource(): FacetModelFixtures.Roots = rootsWithEnumBeam().also {
        File(it.lib.path, "enum.ex").writeText("defmodule Enum do\n  def map(enumerable, fun), do: {enumerable, fun}\nend\n")
        writtenFolder(File(it.lib.path))
    }

    /** `Enum.map` in a module that keeps its JDK beside the picked SDK on [roots] resolves into [folder] alone. */
    private fun assertEnumMapResolvesInto(
        roots: FacetModelFixtures.Roots,
        ebins: List<File> = emptyList(),
        folder: (FacetModelFixtures.Roots) -> VirtualFile,
    ) {
        SdkFixtures.projectJdk(project, "Kept JDK", testRootDisposable)
        ebins.forEach { VfsRootAccess.allowRootAccess(testRootDisposable, it.path) }
        val classes = if (ebins.isEmpty()) listOf(roots.ebin) else ebins.map(::writtenFolder)
        val picked = models.register("Picked Elixir", classes, listOf(roots.lib))
        val proof = proofInAJavaModule("kept")
        val kept = module("kept")
        FacetModelFixtures.facet(kept)

        WriteAction.run<Throwable> { ElixirSdkAssignment.assign(kept, picked) }
        IndexingTestUtil.waitUntilIndexesAreReady(project)

        assertSame("precondition: the module keeps the JDK", JavaSdk.getInstance(), jdkOf(kept)?.sdkType)
        assertEquals(
            "precondition: no module's SDK is the picked one",
            emptyList<Module>(),
            ModuleManager.getInstance(project).modules.filter { ModuleRootManager.getInstance(it).sdk == picked },
        )
        assertEquals("the folders Enum.map resolves into", listOf(folder(roots)), resolvedFolders(proof))
    }

    private fun module(name: String): Module = ModuleManager.getInstance(project).findModuleByName(name)!!

    private fun jdkOf(module: Module): Sdk? = ModuleRootManager.getInstance(module).takeUnless { it.isSdkInherited }?.sdk

    /** `lib/proof.ex`, which calls `Enum.map`, in a new Java module [name] on the project SDK. */
    private fun proofInAJavaModule(name: String): VirtualFile {
        val directory = createTempDir(name)
        File(directory, "lib").mkdirs()
        File(directory, "lib/proof.ex").writeText("defmodule Proof do\n  def go(list), do: Enum.map(list, & &1)\nend\n")
        val content = writtenFolder(directory)
        ModuleRootModificationUtil.updateModel(
            doCreateRealModuleIn(name, project, ModuleTypeManager.getInstance().findByID("JAVA_MODULE")),
        ) {
            it.addContentEntry(content)
            it.inheritSdk()
        }

        return content.findFileByRelativePath("lib/proof.ex")!!
    }

    private fun resolvedFolders(proof: VirtualFile): List<VirtualFile> = ReadAction.computeBlocking<List<VirtualFile>, Throwable> {
        val file = PsiManager.getInstance(project).findFile(proof)!!
        val reference = file.findReferenceAt(VfsUtilCore.loadText(proof).indexOf("Enum.map") + "Enum.".length) as PsiPolyVariantReference
        // A decompiled `.beam`'s mirror names the `.beam` as its original file.
        reference.multiResolve(false).mapNotNull { it.element?.containingFile?.originalFile?.virtualFile?.parent }.distinct()
    }
}
