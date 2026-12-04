package org.elixir_lang.psi.impl.call

import com.intellij.psi.PsiFile
import com.intellij.psi.impl.source.PsiFileWithStubSupport
import com.intellij.psi.util.CachedValueProvider
import com.intellij.psi.util.CachedValuesManager
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.Module.NO_VALUE
import org.elixir_lang.psi.Module
import org.elixir_lang.psi.call.Call

/**
 * The identity of a module whose name has no value: [NO_VALUE], its file's path, and its place among the file's
 * `defmodule`s and `defprotocol`s, counted from the stub tree. An edit that adds no module above it keeps it, and a
 * reparse gives it again. The path's `%` and `.` are escaped, so it is one segment, which
 * [org.elixir_lang.Module.atom] reads as no atom.
 */
internal object OwnIdentity {
    @RequiresReadLock
    fun of(call: Call): String {
        val file = call.containingFile
        val path = (file.originalFile.virtualFile?.path ?: file.name).replace("%", "%25").replace(".", "%2E")

        return "$NO_VALUE$path#${modules(file).indexOf(call)}"
    }

    /**
     * What a pointer restores for a Symbol keyed by [key]: [captured], unless [key] has a segment with no value. Then it
     * is an own identity, which names its module by its place, so it is read again by [current] where the Symbol is
     * restored, and `null` when nothing is read there.
     */
    fun <T : Any> restored(key: String, captured: T, current: () -> T?): T? =
        if (org.elixir_lang.Module.hasValuelessSegment(key)) current() else captured

    /** [restored] for a Symbol whose captured value is [key] itself. */
    fun restored(key: String, current: () -> String?): String? = restored(key, key, current)

    /** [file]'s modules and protocols, in the order of its stub tree. */
    @RequiresReadLock
    private fun modules(file: PsiFile): List<Call> =
        CachedValuesManager.getCachedValue(file) {
            val spine = (file as PsiFileWithStubSupport).stubbedSpine
            val modules = (0 until spine.stubCount)
                .mapNotNull { spine.getStubPsi(it) as? Call }
                .filter { Module.isDeclaration(it) }

            CachedValueProvider.Result.create(modules, file)
        }
}
