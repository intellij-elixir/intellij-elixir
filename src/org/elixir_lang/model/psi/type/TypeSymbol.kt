package org.elixir_lang.model.psi.type

import com.intellij.find.usages.api.SearchTarget
import com.intellij.find.usages.api.UsageHandler
import com.intellij.icons.AllIcons
import com.intellij.model.Pointer
import com.intellij.openapi.util.TextRange
import com.intellij.platform.backend.navigation.NavigationRequest
import com.intellij.platform.backend.navigation.NavigationTarget
import com.intellij.platform.backend.presentation.TargetPresentation
import com.intellij.psi.PsiFile
import com.intellij.psi.search.SearchScope
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.Module
import org.elixir_lang.code.InspectAtom
import org.elixir_lang.model.psi.ElixirRenameTarget
import org.elixir_lang.model.psi.function.UseSymbols
import org.elixir_lang.model.psi.anchoredPlace
import org.elixir_lang.model.psi.placePointer
import org.elixir_lang.psi.AtUnqualifiedNoParenthesesCall
import org.elixir_lang.psi.CallDefinitionClause
import org.elixir_lang.psi.Protocol
import org.elixir_lang.psi.call.Call
import org.elixir_lang.psi.impl.call.CanonicallyNamedImpl
import org.elixir_lang.psi.impl.call.OwnIdentity
import org.elixir_lang.structure_view.element.Type as TypeElement
import java.util.*

@Suppress("UnstableApiUsage")
class TypeSymbol(
    override val file: PsiFile,
    override val range: TextRange,
    /** The [CanonicallyNamedImpl.identityOrName] of the module it is declared in, which the Symbol is equal by. */
    val moduleName: String,
    /** What [moduleName]'s module is shown as: [CanonicallyNamedImpl.shownName]. */
    val shownModuleName: String,
    val name: String,
    val arity: Int
) : ElixirRenameTarget, NavigationTarget, SearchTarget {
    override val searchText: String get() = name
    override val targetName: String get() = name

    override fun createPointer(): Pointer<out TypeSymbol> {
        val moduleName = this.moduleName
        val shownModuleName = this.shownModuleName
        val name = this.name
        val arity = this.arity
        return placePointer(file, range, anchored = { attributePlace() }) { restoredFile, restoredRange ->
            restored(restoredFile, restoredRange, moduleName, shownModuleName, name, arity)
        }
    }

    private fun attributePlace(): Pointer<Pair<PsiFile, TextRange>>? {
        // Anchor to the enclosing `@type`/`@typep`/`@opaque` module attribute (a stable ancestor)
        // rather than to the name-identifier element or a bare file range: an in-place (Shift+F6)
        // rename fully replaces the identifier's text, which swaps out the identifier leaf (collapsing
        // a pointer anchored to it) and collapses a plain range marker to an empty range - either way
        // the subsequent programmatic commit edits the wrong range and applies nothing. The attribute
        // survives the identifier replacement, so its name-identifier range is recomputed on restore.
        val attribute = attribute() ?: return null

        return anchoredPlace(attribute, file) { nameRange(it) }
    }

    /** The `@type` that writes this type's name, `null` where another macro's call declares it. */
    private fun attribute(): AtUnqualifiedNoParenthesesCall<*>? =
        generateSequence(file.findElementAt(range.startOffset)) { it.parent }
            .filterIsInstance<AtUnqualifiedNoParenthesesCall<*>>()
            .firstOrNull { TypeElement.`is`(it) && nameRange(it) == range }

    @get:RequiresReadLock
    override val declaringMacro: String?
        get() =
            if (attribute() != null) null
            else PsiTreeUtil.getParentOfType(file.findElementAt(range.startOffset), Call::class.java)?.functionName()

    override fun computePresentation(): TargetPresentation = presentation()

    override fun navigationRequest(): NavigationRequest? =
        NavigationRequest.sourceNavigationRequest(file, range)

    override val maximalSearchScope: SearchScope? get() = null

    override val usageHandler: UsageHandler
        get() = UsageHandler.createEmptyUsageHandler("$name/$arity")

    override fun presentation(): TargetPresentation =
        TargetPresentation.builder(InspectAtom.functionName(shownModuleName, name, arity))
            .icon(AllIcons.Nodes.Type)
            .presentation()

    override fun equals(other: Any?): Boolean =
        other is TypeSymbol &&
            other.moduleName == moduleName &&
            other.name == name &&
            other.arity == arity

    override fun hashCode(): Int = Objects.hash(moduleName, name, arity)

    override fun toString(): String = "TypeSymbol($moduleName.$name/$arity)"

    companion object {
        @RequiresReadLock
        fun fromTypeAttribute(typeAttribute: Call): List<TypeSymbol> {
            val typeAttributeCall = typeAttribute as? AtUnqualifiedNoParenthesesCall<*> ?: return emptyList()
            val (name, arity) = TypeElement.nameArity(typeAttributeCall) ?: return emptyList()
            val range = nameRange(typeAttributeCall) ?: return emptyList()
            val enclosingModular = CallDefinitionClause.enclosingModularMacroCall(typeAttributeCall) ?: return emptyList()
            val moduleName = CanonicallyNamedImpl.identityOrName(enclosingModular) ?: return emptyList()
            val shownModuleName = CanonicallyNamedImpl.shownName(enclosingModular, moduleName, Module::inspect)

            // For a decompiled BEAM type, this `@type` Call lives in an in-memory mirror file built from the
            // `.beam`'s decompiled text; its `originalFile` is the navigable compiled file whose virtual file opens
            // the decompiled editor at the very offsets used here (mirror text == decompiled document text). For a
            // source type `originalFile` is the file itself, so this is a no-op there.
            val declarationFile = typeAttributeCall.containingFile.originalFile

            return listOf(TypeSymbol(declarationFile, range, moduleName, shownModuleName, name, arity))
        }

        /** The Symbol of the type that [call], a `@type`, `@typep`, `@opaque` or `defprotocol`, declares; `null` for any other call. */
        @RequiresReadLock
        fun fromDeclaration(call: Call): TypeSymbol? = fromTypeAttribute(call).firstOrNull() ?: fromProtocol(call)

        /** The Symbol of the `t/0` that [protocol], a `defprotocol`, defines, at its name; `null` for any other call. */
        @RequiresReadLock
        private fun fromProtocol(protocol: Call): TypeSymbol? {
            if (!Protocol.`is`(protocol)) return null
            val range = protocol.functionNameElement()?.textRange ?: return null
            val moduleName = CanonicallyNamedImpl.identityOrName(protocol) ?: return null
            val shownModuleName = CanonicallyNamedImpl.shownName(protocol, moduleName, Module::inspect)

            val (name, arity) = Protocol.DEFAULT_TYPE

            return TypeSymbol(protocol.containingFile.originalFile, range, moduleName, shownModuleName, name, arity)
        }

        /** The Symbol a pointer restores at [range] in [file], its [moduleName] as [OwnIdentity.restored] gives it. */
        @RequiresReadLock
        private fun restored(file: PsiFile, range: TextRange, moduleName: String, shownModuleName: String, name: String, arity: Int): TypeSymbol? =
            OwnIdentity.restored(moduleName) { moduleNameAt(file, range) }?.let { TypeSymbol(file, range, it, shownModuleName, name, arity) }

        /**
         * The [CanonicallyNamedImpl.identityOrName] of the module around the attribute whose name is at [range] in [file],
         * or of the `defprotocol` there.
         */
        @RequiresReadLock
        internal fun moduleNameAt(file: PsiFile, range: TextRange): String? {
            val name = file.findElementAt(range.startOffset)
            val modular = PsiTreeUtil.getParentOfType(name, AtUnqualifiedNoParenthesesCall::class.java)
                ?.let(CallDefinitionClause::enclosingModularMacroCall)
                ?: PsiTreeUtil.getParentOfType(name, Call::class.java)?.takeIf(Protocol::`is`)

            return modular?.let(CanonicallyNamedImpl::identityOrName)
        }

        /** The text a rename of the type [typeAttribute] declares replaces, read from its head as a definition's is. */
        @RequiresReadLock
        private fun nameRange(typeAttribute: AtUnqualifiedNoParenthesesCall<*>): TextRange? =
            TypeElement.nameIdentifier(typeAttribute)?.let(UseSymbols::nameRange)
    }
}
