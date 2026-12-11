package org.elixir_lang.reference.resolver

import com.intellij.openapi.application.ReadAction
import com.intellij.openapi.application.WriteAction
import com.intellij.openapi.module.EmptyModuleType
import com.intellij.openapi.roots.ModuleRootModificationUtil
import com.intellij.openapi.roots.ProjectRootManager
import com.intellij.openapi.vfs.VfsUtilCore
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.PsiManager
import com.intellij.psi.PsiPolyVariantReference
import org.elixir_lang.beam.SdkBeams
import org.elixir_lang.facet.FacetModelFixtures
import org.elixir_lang.facet.FacetModelFixtures.Companion.nameFacet
import org.elixir_lang.facet.SmallIdeFacetHeavyTestCase
import org.elixir_lang.junit.writtenFolder
import java.io.File

/**
 * On a small IDE the project has no SDK and each module inherits it, as a PyCharm project with no interpreter does, and a
 * module's Elixir facet names its own SDK Model. `Enum.map` in each module resolves into the `Elixir.Enum.beam` of that
 * SDK Model's home only, not the other module's.
 */
class NarrowedScopeWithoutProjectSdkTest : SmallIdeFacetHeavyTestCase() {
    fun testEachModuleResolvesEnumInItsOwnSdkOnly() {
        WriteAction.run<Throwable> { ProjectRootManager.getInstance(project).projectSdk = null }
        val first = models.roots("NarrowedFirst", testRootDisposable)
        val second = models.roots("NarrowedSecond", testRootDisposable)
        val enum = SdkBeams.named("ELIXIR_LANG_ELIXIR_PATH", "elixir", "Elixir.Enum.beam")
        val ebins = listOf(first, second).map { it.ebin }
        for (ebin in ebins) {
            enum.copyTo(File(ebin.path, enum.name))
            writtenFolder(File(ebin.path))
        }
        val one = moduleWithProof("one", models.register("Narrowed First", first).name)
        val two = moduleWithProof("two", models.register("Narrowed Second", second).name)
        FacetModelFixtures.settle(project)

        assertEquals("which of the two ebin folders one's Enum.map resolves into", listOf(true, false), resolvesInto(one, ebins))
        assertEquals("which of the two ebin folders two's Enum.map resolves into", listOf(false, true), resolvesInto(two, ebins))
    }

    /** A module of its own, inheriting the project's SDK, whose facet names [sdk], with a proof file; that file. */
    private fun moduleWithProof(name: String, sdk: String): VirtualFile {
        val directory = createTempDir("narrowed_$name")
        val proof = File(directory, "lib/sdk_proof.ex")
        proof.parentFile.mkdirs()
        proof.writeText("defmodule SdkProof.${name.replaceFirstChar(Char::uppercase)} do\n  def go(list), do: Enum.map(list, & &1)\nend\n")
        val folder = writtenFolder(directory)
        val module = doCreateRealModuleIn(name, project, EmptyModuleType.getInstance())
        ModuleRootModificationUtil.updateModel(module) {
            it.addContentEntry(folder)
            it.inheritSdk()
        }
        nameFacet(module, sdk)
        return folder.findFileByRelativePath("lib/sdk_proof.ex")!!
    }

    /** Whether `Enum.map` in [proof] resolves into each of [ebins], and the call resolves at all. */
    private fun resolvesInto(proof: VirtualFile, ebins: List<VirtualFile>): List<Boolean> = ReadAction.compute<List<Boolean>, Throwable> {
        val file = PsiManager.getInstance(project).findFile(proof)!!
        val reference = file.findReferenceAt(file.text.indexOf("Enum.map") + "Enum.".length) as PsiPolyVariantReference
        // A decompiled `.beam`'s mirror names the `.beam` as its original file.
        val landed = reference.multiResolve(false).mapNotNull { it.element?.containingFile?.originalFile?.virtualFile }
        assertTrue("Enum.map in ${proof.path} resolves to nothing", landed.isNotEmpty())
        ebins.map { ebin -> landed.any { VfsUtilCore.isAncestor(ebin, it, true) } }
    }
}
