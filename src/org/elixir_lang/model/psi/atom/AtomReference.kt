package org.elixir_lang.model.psi.atom

import com.intellij.model.Symbol
import com.intellij.model.psi.PsiSymbolReference
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.util.TextRange
import com.intellij.psi.*
import com.intellij.psi.impl.source.resolve.ResolveCache
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.code_insight.completion.qualifiedLookupElements
import org.elixir_lang.code_insight.completion.insert_handler.QualifiedName
import org.elixir_lang.declaration.CompletionPosition
import org.elixir_lang.declaration.Resolved
import org.elixir_lang.declaration.Use
import org.elixir_lang.model.psi.function.UseSymbols
import org.elixir_lang.psi.ElixirAtom
import org.elixir_lang.psi.ElixirLine
import org.elixir_lang.psi.impl.quotedAtomValue
import org.elixir_lang.psi.impl.writtenAtom

@Suppress("UnstableApiUsage")
class AtomReference(
    atom: ElixirAtom,
    /**
     * The module element from the MFA tuple or apply/3:
     * - a [org.elixir_lang.psi.QualifiableAlias] for Elixir-style modules (`Enum`, `MyApp.Worker`)
     * - an [ElixirAtom] (`:lists`, `:"Elixir.Enum"`)
     * - a `__MODULE__` call
     */
    private val moduleElement: PsiElement,
    private val rangeInElement: TextRange = contentTextRange(atom)
) : PsiReferenceBase<ElixirAtom>(atom, contentTextRange(atom)), PsiPolyVariantReference, PsiSymbolReference {
    private val functionName: String?
        get() = quotedAtomValue(myElement)

    override fun getVariants(): Array<Any> {
        if (functionName == null) return emptyArray()

        return qualifiedLookupElements(CompletionPosition.Mfa(myElement, moduleElement), QualifiedName.forAtom(myElement)).toTypedArray()
    }

    override fun getAbsoluteRange(): TextRange =
        rangeInElement.shiftRight(myElement.textRange.startOffset)

    override fun multiResolve(incompleteCode: Boolean): Array<ResolveResult> {
        ApplicationManager.getApplication().assertReadAccessAllowed()

        return ResolveCache
            .getInstance(myElement.project)
            .resolveWithCaching(this, Resolver, false, incompleteCode)
    }

    override fun resolve(): PsiElement? = Resolved.target(this)

    override fun isSoft(): Boolean = true

    @RequiresReadLock
    override fun resolveReference(): Collection<Symbol> = UseSymbols.of(Use.mfa(myElement))

    private object Resolver : ResolveCache.PolyVariantResolver<AtomReference> {
        override fun resolve(reference: AtomReference, incompleteCode: Boolean): Array<ResolveResult> =
            Use.mfa(reference.myElement)
                ?.let { Resolved.results(Resolved.projection(it, incompleteCode)).toTypedArray() }
                ?: ResolveResult.EMPTY_ARRAY
    }
}

/** The part of [element], an atom, a keyword key or a call's name, that is its name, without its `:` or quotes. */
internal fun contentElement(element: PsiElement): PsiElement {
    val written = (element as? ElixirAtom)?.let(::writtenAtom)
        ?: PsiTreeUtil.getChildOfType(element, ElixirLine::class.java)
        ?: element

    return (written as? ElixirLine)?.body ?: written
}

internal fun contentTextRange(atom: ElixirAtom): TextRange =
    contentElement(atom).textRange.shiftLeft(atom.textRange.startOffset)
