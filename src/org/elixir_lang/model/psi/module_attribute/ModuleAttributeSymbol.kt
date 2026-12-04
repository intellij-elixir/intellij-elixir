package org.elixir_lang.model.psi.module_attribute

import com.intellij.find.usages.api.SearchTarget
import com.intellij.find.usages.api.UsageHandler
import com.intellij.icons.AllIcons
import com.intellij.model.Pointer
import com.intellij.openapi.util.TextRange
import com.intellij.platform.backend.navigation.NavigationRequest
import com.intellij.platform.backend.navigation.NavigationTarget
import com.intellij.platform.backend.presentation.TargetPresentation
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.SmartPointerManager
import com.intellij.psi.search.SearchScope
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.model.psi.ElixirRenameTarget
import org.elixir_lang.psi.AtUnqualifiedNoParenthesesCall
import org.elixir_lang.psi.CallDefinitionClause
import org.elixir_lang.psi.ElixirAtIdentifier
import org.elixir_lang.psi.ModuleAttribute
import org.elixir_lang.psi.call.Call
import org.elixir_lang.psi.impl.declarations.UseScopeImpl
import org.elixir_lang.psi.impl.ElixirPsiImplUtil
import org.elixir_lang.psi.impl.identifierTextRange
import org.elixir_lang.psi.impl.call.CanonicallyNamedImpl
import org.elixir_lang.psi.impl.call.OwnIdentity
import java.util.*

@Suppress("UnstableApiUsage")
class ModuleAttributeSymbol(
    override val file: PsiFile,
    override val range: TextRange,
    /** The [CanonicallyNamedImpl.identityOrName] of the module it is declared in. */
    val moduleName: String,
    /** What [moduleName]'s module is shown as: [CanonicallyNamedImpl.shownName]. */
    val shownModuleName: String,
    val name: String
) : ElixirRenameTarget, NavigationTarget, SearchTarget {
    override val searchText: String get() = name
    override val targetName: String get() = name

    override fun createPointer(): Pointer<out ModuleAttributeSymbol> {
        val moduleName = this.moduleName
        val shownModuleName = this.shownModuleName
        val name = this.name
        // Anchor to the declaring PSI element rather than a bare file range: an in-place (Shift+F6)
        // rename fully replaces the identifier's text, which collapses a plain range marker to an
        // empty range and corrupts the subsequent programmatic commit. A smart element pointer
        // re-anchors by PSI structure, so the identifier range is recomputed correctly on restore.
        val declaration = declaration(file, range)
        if (declaration != null) {
            val declarationPointer =
                SmartPointerManager.getInstance(file.project).createSmartPsiElementPointer(declaration, file)
            return Pointer {
                val restoredDeclaration = declarationPointer.dereference() ?: return@Pointer null

                restored(restoredDeclaration.containingFile, restoredDeclaration.atIdentifier.identifierTextRange(), moduleName, shownModuleName, name)
            }
        }
        return Pointer.fileRangePointer(file, range) { restoredFile, restoredRange ->
            restored(restoredFile, restoredRange, moduleName, shownModuleName, name)
        }
    }

    override fun computePresentation(): TargetPresentation = presentation()

    override fun navigationRequest(): NavigationRequest? =
        NavigationRequest.sourceNavigationRequest(file, range)

    override val maximalSearchScope: SearchScope?
        @RequiresReadLock get() = declaration(file, range)?.let { UseScopeImpl.get(it) }

    override val usageHandler: UsageHandler
        get() = UsageHandler.createEmptyUsageHandler("@$name")

    override fun presentation(): TargetPresentation =
        TargetPresentation.builder("@$name")
            .icon(AllIcons.Nodes.Property)
            .containerText(shownModuleName)
            .presentation()

    override fun equals(other: Any?): Boolean =
        other is ModuleAttributeSymbol &&
            other.name == name &&
            other.moduleName == moduleName &&
            other.file.virtualFile == file.virtualFile &&
            other.range == range

    override fun hashCode(): Int = Objects.hash(name, moduleName, file.virtualFile, range)

    override fun toString(): String = "ModuleAttributeSymbol($moduleName.@$name, $range)"

    companion object {
        @RequiresReadLock
        fun fromDeclaration(call: AtUnqualifiedNoParenthesesCall<*>): ModuleAttributeSymbol? {
            if (!ModuleAttribute.isDeclaration(call)) return null
            val atIdentifier = call.atIdentifier
            if (ModuleAttribute.isNonReferencing(atIdentifier)) return null
            val name = ElixirPsiImplUtil.moduleAttributeName(atIdentifier).removePrefix("@")
            // An attribute declared inside a `quote` block is enclosed by the `quote` call, which is
            // not a modular and has no name, so walk outward until one that does name a module is
            // found. Without this the declaration resolves but no symbol is ever built for it.
            val (module, moduleName) = namingModule(call) ?: return null
            val shownModuleName = CanonicallyNamedImpl.shownName(module, moduleName)

            return ModuleAttributeSymbol(call.containingFile, atIdentifier.identifierTextRange(), moduleName, shownModuleName, name)
        }

        /** The innermost module around [call] that has a [CanonicallyNamedImpl.identityOrName], and that name. */
        @RequiresReadLock
        private fun namingModule(call: Call): Pair<Call, String>? =
            generateSequence(CallDefinitionClause.enclosingModularMacroCall(call)) {
                CallDefinitionClause.enclosingModularMacroCall(it)
            }
                .firstNotNullOfOrNull { module -> CanonicallyNamedImpl.identityOrName(module)?.let { module to it } }

        @RequiresReadLock
        private fun declaration(file: PsiFile, range: TextRange): AtUnqualifiedNoParenthesesCall<*>? =
            generateSequence(file.findElementAt(range.startOffset)) { it.parent }
                .filterIsInstance<AtUnqualifiedNoParenthesesCall<*>>()
                .firstOrNull { declaration ->
                    declaration.atIdentifier.identifierTextRange() == range
                }

        /** The Symbol a pointer restores at [range] in [file], its [moduleName] as [OwnIdentity.restored] gives it. */
        @RequiresReadLock
        private fun restored(file: PsiFile, range: TextRange, moduleName: String, shownModuleName: String, name: String): ModuleAttributeSymbol? =
            OwnIdentity.restored(moduleName) { declaration(file, range)?.let(::namingModule)?.second }
                ?.let { ModuleAttributeSymbol(file, range, it, shownModuleName, name) }

        @RequiresReadLock
        fun nameIdentifierElement(element: PsiElement): PsiElement? =
            when (element) {
                is AtUnqualifiedNoParenthesesCall<*> -> element.atIdentifier
                is ElixirAtIdentifier -> element
                is Call -> element.functionNameElement()
                else -> null
            }

        @RequiresReadLock
        fun isHead(element: PsiElement): Boolean {
            val declaration = when (element) {
                is AtUnqualifiedNoParenthesesCall<*> -> element
                else -> generateSequence(element) { it.parent }
                    .filterIsInstance<AtUnqualifiedNoParenthesesCall<*>>()
                    .firstOrNull()
            } ?: return false
            if (fromDeclaration(declaration) == null) return false
            return element == declaration || PsiTreeUtil.isAncestor(declaration.atIdentifier, element, false)
        }
    }
}
