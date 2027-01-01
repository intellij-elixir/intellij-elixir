package org.elixir_lang.model.psi.generic_server

import com.intellij.icons.AllIcons
import com.intellij.model.Pointer
import com.intellij.model.Symbol
import com.intellij.openapi.util.TextRange
import com.intellij.platform.backend.navigation.NavigationRequest
import com.intellij.platform.backend.navigation.NavigationTarget
import com.intellij.platform.backend.presentation.TargetPresentation
import com.intellij.psi.PsiFile
import org.elixir_lang.model.psi.function.FunctionSymbol
import org.elixir_lang.model.psi.placePointer
import java.util.Objects

/**
 * One clause of a function that an atom selects, as `handle_call(:pop, _from, state)` is for `GenServer.call(pid, :pop)`,
 * or the atom where a comparison or a pattern selects by it; or the call that writes the route a `~p` path reaches.
 *
 * Neither a `SearchTarget` nor a `RenameTarget`, so Ctrl+Click reaches it without Find Usages or Rename.
 * Equal by `(file, range)`, so a clause found twice is one target.
 */
@Suppress("UnstableApiUsage")
class ClauseTarget(
    internal val file: PsiFile,
    internal val range: TextRange,
    private val presentationText: String
) : Symbol, NavigationTarget {

    override fun createPointer(): Pointer<out ClauseTarget> {
        val presentationText = this.presentationText
        return placePointer(file, range, anchored = { FunctionSymbol.declaringCallPlace(file, range) }) { restoredFile, restoredRange ->
            ClauseTarget(restoredFile, restoredRange, presentationText)
        }
    }

    override fun computePresentation(): TargetPresentation =
        TargetPresentation.builder(presentationText).icon(AllIcons.Nodes.Method).presentation()

    override fun navigationRequest(): NavigationRequest? =
        NavigationRequest.sourceNavigationRequest(file, range)

    override fun equals(other: Any?): Boolean =
        other is ClauseTarget && other.file == file && other.range == range

    override fun hashCode(): Int = Objects.hash(file, range)

    override fun toString(): String = "ClauseTarget($presentationText)"
}
