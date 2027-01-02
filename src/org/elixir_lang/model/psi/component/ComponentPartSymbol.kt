package org.elixir_lang.model.psi.component

import com.intellij.find.usages.api.SearchTarget
import com.intellij.find.usages.api.UsageHandler
import com.intellij.icons.AllIcons
import com.intellij.model.Pointer
import com.intellij.model.Symbol
import com.intellij.model.psi.PsiSymbolDeclaration
import com.intellij.model.psi.PsiSymbolDeclarationProvider
import com.intellij.openapi.util.TextRange
import com.intellij.platform.backend.navigation.NavigationRequest
import com.intellij.platform.backend.navigation.NavigationTarget
import com.intellij.platform.backend.presentation.TargetPresentation
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.search.SearchScope
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.declaration.ComponentAttributes
import org.elixir_lang.declaration.ComponentPart
import org.elixir_lang.declaration.Feature
import org.elixir_lang.model.psi.ElixirSymbolWithUsages
import org.elixir_lang.model.psi.function.UseSymbols
import org.elixir_lang.model.psi.placePointer
import org.elixir_lang.psi.ElixirAtom
import org.elixir_lang.psi.call.Call
import java.util.Objects

/** An attribute or a slot of a function component, by the [name] its `attr` or `slot` writes at [range]. */
@Suppress("UnstableApiUsage")
class ComponentPartSymbol private constructor(
    override val file: PsiFile,
    override val range: TextRange,
    val name: String,
) : ElixirSymbolWithUsages, NavigationTarget, SearchTarget {
    override val searchText: String get() = name

    override fun createPointer(): Pointer<out ComponentPartSymbol> {
        val name = this.name

        return placePointer(file, range) { file, range -> ComponentPartSymbol(file, range, name) }
    }

    override fun computePresentation(): TargetPresentation = presentation()

    override fun navigationRequest(): NavigationRequest? = NavigationRequest.sourceNavigationRequest(file, range)

    override val maximalSearchScope: SearchScope? get() = null

    override val usageHandler: UsageHandler get() = UsageHandler.createEmptyUsageHandler(name)

    override fun presentation(): TargetPresentation =
        TargetPresentation.builder(name).icon(AllIcons.Nodes.Property).containerText(file.name).presentation()

    override fun equals(other: Any?): Boolean =
        other is ComponentPartSymbol && other.file.virtualFile == file.virtualFile && other.range == range

    override fun hashCode(): Int = Objects.hash(file.virtualFile, range)

    override fun toString(): String = "ComponentPartSymbol($name, $range)"

    companion object {
        @RequiresReadLock
        fun of(part: ComponentPart): ComponentPartSymbol =
            ComponentPartSymbol(
                part.nameElement.containingFile,
                UseSymbols.nameRange(part.nameElement),
                part.name
            )

        /** Where in [written], the name a tag or an attribute writes, [part]'s is: after a slot's `:`. */
        fun rangeInUse(part: ComponentPart, written: PsiElement): TextRange =
            TextRange(written.textLength - part.name.length, written.textLength)
    }
}

/** The name an `attr` or a `slot` writes. */
@Suppress("UnstableApiUsage")
internal class ComponentPartDeclarationProvider : PsiSymbolDeclarationProvider {
    @RequiresReadLock
    override fun getDeclarations(element: PsiElement, offsetInElement: Int): Collection<PsiSymbolDeclaration> {
        if (element !is ElixirAtom) return emptyList()
        val part = PsiTreeUtil.getParentOfType(element, Call::class.java)
            ?.let { ComponentAttributes.declaredBy(it, Feature.FIND_USAGES_AND_RENAME) }
            ?.takeIf { it.nameElement == element }
            ?: return emptyList()

        return UseSymbols.declarationRanges(element).map { range ->
            object : PsiSymbolDeclaration {
                override fun getDeclaringElement(): PsiElement = element
                override fun getRangeInDeclaringElement(): TextRange = range.shiftLeft(element.textRange.startOffset)
                override fun getSymbol(): Symbol = ComponentPartSymbol.of(part)
            }
        }
    }
}
