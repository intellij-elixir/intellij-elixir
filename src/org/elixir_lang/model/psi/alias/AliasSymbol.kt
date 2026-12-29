package org.elixir_lang.model.psi.alias

import com.intellij.find.usages.api.SearchTarget
import com.intellij.find.usages.api.UsageHandler
import com.intellij.icons.AllIcons
import com.intellij.injected.editor.VirtualFileWindow
import com.intellij.model.Pointer
import com.intellij.openapi.util.TextRange
import com.intellij.platform.backend.navigation.NavigationRequest
import com.intellij.platform.backend.navigation.NavigationTarget
import com.intellij.platform.backend.presentation.TargetPresentation
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.ResolveResult
import com.intellij.psi.SmartPointerManager
import com.intellij.psi.search.GlobalSearchScope
import com.intellij.psi.search.LocalSearchScope
import com.intellij.psi.search.SearchScope
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.expander.LexicalAliases
import org.elixir_lang.expander.concat
import org.elixir_lang.expander.isSimpleAlias
import org.elixir_lang.model.psi.ElixirRenameTarget
import org.elixir_lang.model.psi.module.ModuleReference
import org.elixir_lang.model.psi.module.ModuleSymbol
import org.elixir_lang.model.psi.module.chainNodes
import org.elixir_lang.model.psi.fragmentPointer
import org.elixir_lang.psi.Alias
import org.elixir_lang.psi.ElixirAlias
import org.elixir_lang.psi.ElixirFile
import org.elixir_lang.psi.QualifiableAlias
import org.elixir_lang.psi.call.Call
import org.elixir_lang.psi.call.name.Module.ELIXIR_PREFIX
import org.elixir_lang.psi.impl.multipleAliasesMember
import org.elixir_lang.psi.impl.namesAModule
import org.elixir_lang.psi.impl.stripAccessExpression
import org.elixir_lang.reference.resolver.Module as ModuleResolver
import java.util.*

/** The name an `alias` or `require` gives a module with `as:`, `R` of `alias Foo.Bar, as: R`, declared where `as:` writes it. */
@Suppress("UnstableApiUsage")
class AliasSymbol(
    override val file: PsiFile,
    override val range: TextRange,
    val name: String,
) : ElixirRenameTarget, NavigationTarget, SearchTarget {
    override val searchText: String get() = name
    override val targetName: String get() = name

    /**
     * Elixir takes only an alias of one segment for `as:`, and a name with an `Elixir` head is the module it spells at a
     * use, so the atom Elixir makes of [newName] must be that one segment under `Elixir.`.
     */
    override fun newNameRefusal(newName: String): String? =
        if (concat(newName.split('.'))?.takeIf { it == "$ELIXIR_PREFIX$newName" }?.let(::isSimpleAlias) == true &&
            ModuleSymbol.isAlias(newName)
        ) {
            null
        } else {
            "$newName is not an alias of one segment"
        }

    override fun createPointer(): Pointer<out AliasSymbol> {
        fragmentPointer(file, range) { restoredFile, restoredRange ->
            directive(restoredFile, restoredRange.startOffset)?.let(::named)
        }?.let { return it }

        // A rename replaces the name's leaf, so the pointer holds the directive and reads its `as:` again.
        val directivePointer = directive(file, range.startOffset)?.let(SmartPointerManager::createPointer)

        return Pointer { directivePointer?.element?.let(::named) }
    }

    override fun computePresentation(): TargetPresentation = presentation()

    override fun presentation(): TargetPresentation =
        TargetPresentation.builder(name).icon(AllIcons.Nodes.Module).containerText("alias").presentation()

    override fun navigationRequest(): NavigationRequest? = NavigationRequest.sourceNavigationRequest(file, range)

    /**
     * An alias is lexical, so every use is in its file or in a template file compiled in it, and one written in an injected
     * fragment is used in that fragment alone.
     */
    override val maximalSearchScope: SearchScope
        get() =
            if (file.virtualFile is VirtualFileWindow) {
                LocalSearchScope(file)
            } else {
                GlobalSearchScope
                    .getScopeRestrictedByFileTypes(
                        GlobalSearchScope.projectScope(file.project),
                        *ElixirFile.TEMPLATE_TYPES.toTypedArray()
                    )
                    .uniteWith(GlobalSearchScope.fileScope(file))
            }

    override val usageHandler: UsageHandler get() = UsageHandler.createEmptyUsageHandler(name)

    override fun equals(other: Any?): Boolean =
        other is AliasSymbol && other.file.virtualFile == file.virtualFile && other.range == range

    override fun hashCode(): Int = Objects.hash(file.virtualFile, range)

    override fun toString(): String = "AliasSymbol($name, $range)"

    companion object {
        private fun directive(file: PsiFile, offset: Int): Call? =
            PsiTreeUtil.getParentOfType(file.findElementAt(offset), Call::class.java)

        /** The Symbol of [directive]'s `as:`. */
        @RequiresReadLock
        fun named(directive: Call): AliasSymbol? =
            Alias.asValue(directive)?.stripAccessExpression()?.let(::declaredBy)

        /** The Symbol [element] declares where it is the `as:` value of an `alias` or `require`, a one-segment alias. */
        @RequiresReadLock
        fun declaredBy(element: PsiElement): AliasSymbol? =
            (element as? ElixirAlias)
                ?.takeIf { Alias.asValueOf(it)?.stripAccessExpression() === it }
                ?.let { AliasSymbol(it.containingFile, it.textRange, it.text) }

        /** The head of [alias], the outermost node of a name, where it is a use of the name an `as:` binds, and that `as:`'s Symbol. */
        @RequiresReadLock
        fun usedAt(alias: QualifiableAlias): Pair<QualifiableAlias, AliasSymbol>? {
            // A member of `Base.{R.Sub}` is read under `Base`, not through the aliases in scope.
            if (!alias.namesAModule() || alias.multipleAliasesMember() != null) return null

            val head = chainNodes(alias).last()

            return LexicalAliases.asValueBinding(head)?.stripAccessExpression()?.let(::declaredBy)?.let { head to it }
        }

        /** The Symbol of the `as:` that binds [head], the head of a component tag's name in [template]. */
        @RequiresReadLock
        fun usedInTag(template: ElixirFile, head: String): AliasSymbol? =
            LexicalAliases.named(template, head)?.asValue?.stripAccessExpression()?.let(::declaredBy)

        /**
         * The declarations of the module the `alias` or `require` names whose `as:` value holds [element], read through
         * the aliases in scope at its first argument, or, where [LexicalAliases] doesn't know them, as that argument's
         * own reference resolves; `null` where [element] is in no `as:` value.
         */
        @RequiresReadLock
        fun modulesNamedAt(element: PsiElement): List<PsiElement>? {
            val firstArgument = (Alias.inAsValue(element) ?: return null).firstArgument ?: return emptyList()
            val declarations = LexicalAliases.moduleNamedBy(firstArgument)
                ?.let { ModuleReference.declarations(element, ModuleReference.moduleName(it)) }
                ?: (firstArgument as? QualifiableAlias)?.let { ModuleReference.declarations(it, ModuleResolver.writtenName(it)) }
                ?: return emptyList()

            return declarations
                .filter(ResolveResult::isValidResult)
                .mapNotNull(ResolveResult::getElement)
        }
    }
}
