package org.elixir_lang.language_level

import com.intellij.injected.editor.VirtualFileWindow
import com.intellij.openapi.project.Project
import com.intellij.openapi.roots.ProjectRootModificationTracker
import com.intellij.openapi.util.Key
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiManager
import com.intellij.psi.stubs.StubBuildCachedValuesManager
import com.intellij.psi.stubs.StubBuildCachedValuesManager.StubBuildCachedValue
import com.intellij.psi.util.CachedValue
import com.intellij.psi.util.CachedValueProvider
import com.intellij.psi.util.CachedValuesManager
import com.intellij.testFramework.LightVirtualFile
import com.intellij.util.concurrency.ThreadingAssertions
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.sdk.PushedVersions
import org.elixir_lang.sdk.SdkVersionsStore
import org.elixir_lang.sdk.elixir.ElixirSdkLookup
import org.elixir_lang.sdk.elixir.sdk
import org.elixir_lang.sdk.holdsPushedVersions
import org.jetbrains.annotations.TestOnly

/**
 * Resolves the [ElixirLanguageLevel] a given element is written for.
 *
 * Consumers lower arbitrary nodes rather than only a file root, so the language level has to be
 * derivable from any element on its own, which is what this resolves: element to containing file to module to Elixir
 * SDK to version.
 */
object ElixirLanguageLevelResolver {
    /**
     * Set by tests that must exercise a specific language level. See [overrideLanguageLevel] for why this exists
     * at all rather than the test reading the version the way production does.
     */
    private val OVERRIDE_KEY = Key.create<ElixirLanguageLevel>("ELIXIR_LANGUAGE_LEVEL_OVERRIDE")

    private val CACHE_KEY = Key.create<CachedValue<ElixirLanguageLevel>>("ELIXIR_LANGUAGE_LEVEL")

    private val STUB_BUILD_KEY = Key.create<StubBuildCachedValue<ElixirLanguageLevel>>("ELIXIR_LANGUAGE_LEVEL.stub.building")

    /**
     * The language level for [element], or [ElixirLanguageLevel.FALLBACK] when there is no element or its Elixir version
     * cannot be determined.
     */
    @RequiresReadLock
    @JvmStatic
    fun languageLevelFor(element: PsiElement?): ElixirLanguageLevel {
        if (element == null) return ElixirLanguageLevel.FALLBACK

        // Before the read-access assertion below, and before touching the module model: an override
        // needs neither, which is what lets the parser tests - light fixtures with a mock project
        // that has no module, no SDK and no ProjectFileIndex - resolve a language level at all.
        // A file knows its project; any other element walks up to its file to find it.
        val containingFile = element.containingFile
        (containingFile ?: element).project.getUserData(OVERRIDE_KEY)?.let { return it }

        val file = hostOf(containingFile ?: return ElixirLanguageLevel.FALLBACK)

        // Parsing for a stub build reads this, where the platform flags a plain cached value. The stub-build value is held
        // on the file itself: the platform's other overloads hold it on the file's node, which loads a stub-backed tree.
        if (StubBuildCachedValuesManager.isBuildingStubs) {
            return StubBuildCachedValuesManager.getCachedValueIfBuildingStubs(file, STUB_BUILD_KEY, file, ::resolve)
        }

        return CachedValuesManager.getCachedValue(file, CACHE_KEY) {
            // Invalidated on root changes, so pointing a module at a different Elixir SDK - or
            // changing that SDK's home - re-resolves rather than serving the old language level for the
            // rest of the session.
            CachedValueProvider.Result.create(
                resolve(file),
                ProjectRootModificationTracker.getInstance(file.project),
                SdkVersionsStore.getInstance(),
            )
        }
    }

    /** Whether [feature] applies at [element]'s language level. */
    @RequiresReadLock
    @JvmStatic
    fun isAvailable(feature: ElixirLanguageFeature, element: PsiElement): Boolean =
        feature.isSufficient(languageLevelFor(element))

    @RequiresReadLock
    private fun resolve(file: PsiFile): ElixirLanguageLevel {
        ThreadingAssertions.assertReadAccess()
        pushed(file)?.let { return it }
        val sdk = ElixirSdkLookup.resolve(file).sdk ?: return ElixirLanguageLevel.FALLBACK

        return PushedVersions.languageLevel(sdk) ?: ElixirLanguageLevel.FALLBACK
    }

    /**
     * An injected file is read as its host: it is parsed before the platform links it to the host, while it is invalid
     * and so in no module. Its level is held on the host too, which outlives the new file each injection is parsed
     * into.
     */
    private fun hostOf(file: PsiFile): PsiFile {
        val window = file.originalFile.viewProvider.virtualFile as? VirtualFileWindow ?: return file

        return PsiManager.getInstance(file.project).findFile(window.delegate) ?: file
    }

    /** Indexing parses a copy in a `LightVirtualFile`, which is in no directory, so its original's is read. */
    @Suppress("UnstableApiUsage")
    private fun pushed(file: PsiFile): ElixirLanguageLevel? {
        val virtualFile = file.originalFile.viewProvider.virtualFile
        val original = (virtualFile as? LightVirtualFile)?.originalFile ?: virtualFile
        val directory = original.parent ?: return null
        if (!holdsPushedVersions(file.project, directory)) return null

        return ElixirLanguageLevel.decode(PushedVersions.KEY.getPersistentValue(directory))
    }

    /**
     * Forces [languageLevel] for every element in [project], or clears the override when it is null.
     *
     * The parser tests run against light fixtures with no Elixir SDK, so production resolution would
     * always reach [ElixirLanguageLevel.FALLBACK] and every CI leg would test the same language level no matter
     * which Elixir it ran against. They set this instead, from the `ELIXIR_VERSION` the build
     * already exports to the test JVM.
     *
     * The env var stays on the test side of that seam on purpose: it is a build artefact, and a
     * production code path that read it would be a test-only backdoor in shipped code of exactly
     * the kind that later gets depended on.
     */
    @TestOnly
    @JvmStatic
    fun overrideLanguageLevel(project: Project, languageLevel: ElixirLanguageLevel?) {
        project.putUserData(OVERRIDE_KEY, languageLevel)
    }
}
