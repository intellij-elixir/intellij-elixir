package org.elixir_lang.model.psi

import com.intellij.injected.editor.DocumentWindow
import com.intellij.lang.injection.InjectedLanguageManager
import com.intellij.model.Pointer
import com.intellij.openapi.util.TextRange
import com.intellij.psi.PsiDocumentManager
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.SmartPointerManager

/**
 * A pointer to what [restore] makes of [range] in [file]. Outside a fragment, [anchored] gives the pointer that finds the
 * place again, or null where a file range does.
 */
@Suppress("UnstableApiUsage")
internal fun <T : Any> placePointer(
    file: PsiFile,
    range: TextRange,
    anchored: () -> Pointer<Pair<PsiFile, TextRange>>? = { null },
    restore: (PsiFile, TextRange) -> T?,
): Pointer<out T> {
    fragmentPointer(file, range, restore)?.let { return it }

    val place = anchored() ?: return Pointer.fileRangePointer(file, range) { restoredFile, restoredRange ->
        restore(restoredFile, restoredRange)
    }

    return Pointer { place.dereference()?.let { (restoredFile, restoredRange) -> restore(restoredFile, restoredRange) } }
}

/** A pointer to the place [rangeOf] gives for [element] of [file], which it holds. */
@Suppress("UnstableApiUsage")
internal fun <E : PsiElement> anchoredPlace(
    element: E,
    file: PsiFile,
    rangeOf: (E) -> TextRange?,
): Pointer<Pair<PsiFile, TextRange>> {
    val held = SmartPointerManager.getInstance(file.project).createSmartPsiElementPointer(element, file)

    return Pointer {
        held.element?.let { restored -> rangeOf(restored)?.let { restored.containingFile to it } }
    }
}

/** A pointer to [range] of [file] by its offset in [ancestor], which it holds; null where [ancestor] does not span it. */
@Suppress("UnstableApiUsage")
internal fun placeInAncestor(ancestor: PsiElement, file: PsiFile, range: TextRange): Pointer<Pair<PsiFile, TextRange>>? {
    if (!ancestor.textRange.contains(range)) return null
    val rangeInAncestor = range.shiftLeft(ancestor.textRange.startOffset)

    return anchoredPlace(ancestor, file) { restored ->
        rangeInAncestor.shiftRight(restored.textRange.startOffset).takeIf { it.endOffset <= restored.textRange.endOffset }
    }
}

/**
 * A pointer to what [restore] makes of [range] in [file], or null where [file] is no injected fragment.
 *
 * A host can carry two injected languages, and a pointer into one fragment can restore into the other, so in a fragment
 * the place is held on the host file and [restore] reads the fragment that has text there.
 */
@Suppress("UnstableApiUsage")
internal fun <T : Any> fragmentPointer(
    file: PsiFile,
    range: TextRange,
    restore: (PsiFile, TextRange) -> T?,
): Pointer<out T>? {
    if (!InjectedLanguageManager.getInstance(file.project).isInjectedFragment(file)) return null

    val language = file.language
    val (topLevelFile, topLevelRange) = onHost(file, range)
    val held = Pointer.fileRangePointer(topLevelFile, topLevelRange) { host, hostRange -> host to hostRange }

    return Pointer {
        held.dereference()?.let { (host, hostRange) ->
            fragmentRange(host, hostRange)?.let { (fragment, fragmentRange) ->
                fragment.viewProvider.getPsi(language)?.let { restore(it, fragmentRange) }
            }
        }
    }
}

/** The fragment of [host] that has text at [hostRange], and where in the fragment that text is. */
internal fun fragmentRange(host: PsiFile, hostRange: TextRange): Pair<PsiFile, TextRange>? {
    val manager = InjectedLanguageManager.getInstance(host.project)
    val fragment = manager.findInjectedElementAt(host, hostRange.startOffset)?.containingFile ?: return null
    val window = PsiDocumentManager.getInstance(host.project).getDocument(fragment) as? DocumentWindow ?: return null
    val range = TextRange(window.hostToInjected(hostRange.startOffset), window.hostToInjected(hostRange.endOffset))

    return (fragment to range).takeIf { manager.injectedToHost(fragment, range) == hostRange }
}
