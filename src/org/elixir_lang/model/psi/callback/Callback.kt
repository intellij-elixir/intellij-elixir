package org.elixir_lang.model.psi.callback

import com.intellij.find.usages.api.SearchTarget
import com.intellij.find.usages.api.UsageHandler
import com.intellij.icons.AllIcons
import com.intellij.model.Pointer
import com.intellij.openapi.util.TextRange
import com.intellij.platform.backend.navigation.NavigationRequest
import com.intellij.platform.backend.navigation.NavigationTarget
import com.intellij.platform.backend.presentation.TargetPresentation
import com.intellij.psi.PsiCompiledFile
import com.intellij.psi.PsiFile
import com.intellij.psi.ResolveState
import com.intellij.psi.createSmartPointer
import com.intellij.psi.search.SearchScope
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.Module
import org.elixir_lang.code.InspectAtom
import org.elixir_lang.model.psi.ElixirRenameTarget
import org.elixir_lang.model.psi.RenameClosure
import org.elixir_lang.model.psi.function.FunctionSymbol
import org.elixir_lang.model.psi.function.UseSymbols
import org.elixir_lang.beam.psi.Module as BeamModule
import org.elixir_lang.psi.AtUnqualifiedNoParenthesesCall
import java.util.*
import org.elixir_lang.declaration.Declaration
import org.elixir_lang.declaration.Form
import org.elixir_lang.declaration.indexName
import org.elixir_lang.psi.scope.call_definition_clause.Declarations
import org.elixir_lang.structure_view.element.Callback as CallbackElement
import org.elixir_lang.psi.impl.call.CanonicallyNamedImpl
import org.elixir_lang.psi.impl.call.OwnIdentity
import org.elixir_lang.model.psi.type.TypeSymbol
import org.elixir_lang.model.psi.anchoredPlace
import org.elixir_lang.model.psi.declarationRefusal
import org.elixir_lang.model.psi.placePointer

/**
 * Symbol for a single `@callback`/`@macrocallback` name/arity declared by a behaviour module.
 *
 * A behaviour contract (abstract-method-like). Its "usages" are the `def` implementations in
 * modules that `@behaviour` the declaring module (computed semantically).
 *
 * NOTE: this is intentionally a regular class, not a `data class` - [equals]/[hashCode] are by
 * semantic identity `(moduleName, name, arity, macro)` and must NOT include [file]/[range].
 */
@Suppress("UnstableApiUsage")
class Callback private constructor(
    override val file: PsiFile,
    /** Where [file] writes its name; `null` in a `.beam`, whose decompiled text says. */
    private val written: TextRange?,
    /** The [CanonicallyNamedImpl.identityOrName] of the behaviour it is declared in. */
    val moduleName: String,
    val name: String,
    val arity: Int,
    val macro: Boolean,
    /** Whether a definition that implements it gave it, which a rename that it refuses then names. */
    private val implemented: Boolean = false
) : ElixirRenameTarget, NavigationTarget, SearchTarget {

    override val range: TextRange by lazy(LazyThreadSafetyMode.PUBLICATION) {
        written ?: attribute()?.let(::nameRange) ?: TextRange.EMPTY_RANGE
    }

    override val searchText: String get() = name
    override val targetName: String get() = name

    override fun createPointer(): Pointer<out Callback> {
        val moduleName = this.moduleName
        val name = this.name
        val arity = this.arity
        val macro = this.macro
        val implemented = this.implemented
        if (written == null) {
            val compiled = file.createSmartPointer()

            return Pointer { compiled.element?.let { Callback(it, null, moduleName, name, arity, macro, implemented) } }
        }

        return placePointer(file, written, anchored = { attributePlace(written) }) { restoredFile, restoredRange ->
            restored(restoredFile, restoredRange, moduleName, name, arity, macro, implemented)
        }
    }

    /** This callback, as a definition that implements it gives it. */
    internal fun implemented(): Callback = Callback(file, written, moduleName, name, arity, macro, implemented = true)

    /** What a definition that implements it does, where this can't be renamed with it; `null` where it can. */
    @RequiresReadLock
    internal fun implementationRefusal(): String? =
        if (implemented && declarationRefusal(this) != null) {
            "implements ${InspectAtom.functionName(Module.inspect(moduleName), name, arity)}, which is declared in a library"
        } else {
            null
        }

    override fun useRefusal(): String? = implementationRefusal()?.let { "it $it" }

    private fun attributePlace(written: TextRange): Pointer<Pair<PsiFile, TextRange>>? {
        // Anchor to the enclosing `@callback`/`@macrocallback` module attribute (a stable ancestor)
        // rather than to the name-identifier element or a bare file range: an in-place (Shift+F6)
        // rename fully replaces the identifier's text, which swaps out the identifier leaf (collapsing
        // a pointer anchored to it) and collapses a plain range marker to an empty range - either way
        // the subsequent programmatic commit edits the wrong range and applies nothing. The attribute
        // survives the identifier replacement, so its name-identifier range is recomputed on restore.
        val attribute = attributeAt(written) ?: return null

        return anchoredPlace(attribute, file, ::nameRange)
    }

    private fun attributeAt(written: TextRange): AtUnqualifiedNoParenthesesCall<*>? =
        generateSequence(file.findElementAt(written.startOffset)) { it.parent }
            .filterIsInstance<AtUnqualifiedNoParenthesesCall<*>>()
            .firstOrNull { CallbackElement.`is`(it) && nameRange(it) == written }

    /** The `@callback` or `@macrocallback` that declares it, in the decompiled text where [file] is a `.beam`. */
    @RequiresReadLock
    internal fun attribute(): AtUnqualifiedNoParenthesesCall<*>? =
        if (written == null) compiledFile?.let { BehaviourCallbacks.decompiled(it, this) } else attributeAt(written)

    // --- NavigationTarget ---
    override fun computePresentation(): TargetPresentation = presentation()

    override fun navigationRequest(): NavigationRequest? =
        NavigationRequest.sourceNavigationRequest(file, range)

    // --- SearchTarget ---
    override val maximalSearchScope: SearchScope? get() = null

    override val usageHandler: UsageHandler
        get() = UsageHandler.createEmptyUsageHandler("$name/$arity")

    override fun presentation(): TargetPresentation =
        TargetPresentation.builder("$name/$arity")
            .icon(AllIcons.Nodes.AbstractMethod)
            .presentation()

    override fun newNameRefusal(newName: String): String? = FunctionSymbol.nameRefusal(newName)

    @RequiresReadLock
    override fun renameClosure(): RenameClosure = FunctionSymbol.renameClosure(this)

    override fun equals(other: Any?): Boolean =
        other is Callback &&
                other.moduleName == moduleName &&
                other.name == name &&
                other.arity == arity &&
                other.macro == macro

    override fun hashCode(): Int = Objects.hash(moduleName, name, arity, macro)

    override fun toString(): String = "Callback($moduleName.$name/$arity, macro=$macro)"

    companion object {
        /**
         * Build the [Callback] symbol(s) declared by a `@callback foo(...) :: ...` module attribute.
         *
         * Returns a LIST: a head with default arguments declares several arities
         * (`@callback foo(a, b \\ 1)` -> `foo/1` AND `foo/2`), so one [Callback] is emitted per arity.
         */
        @RequiresReadLock
        fun fromModuleAttribute(attr: AtUnqualifiedNoParenthesesCall<*>): List<Callback> {
            if (!CallbackElement.`is`(attr)) return emptyList()

            return Declarations.first(Form.CALLBACK, attr, ResolveState.initial())?.let { fromModuleAttribute(attr, it) }.orEmpty()
        }

        /** As [fromModuleAttribute], for [attr], a `@callback` or `@macrocallback`, whose [declaration] is in hand. */
        @RequiresReadLock
        internal fun fromModuleAttribute(attr: AtUnqualifiedNoParenthesesCall<*>, declaration: Declaration): List<Callback> {
            val nameArity = declaration.nameArityInterval() ?: return emptyList()
            val nameRange = nameRange(attr) ?: return emptyList()
            val modular = org.elixir_lang.psi.CallDefinitionClause.enclosingModularMacroCall(attr) ?: return emptyList()
            val moduleName = CanonicallyNamedImpl.identityOrName(modular) ?: return emptyList()

            val file = attr.containingFile
            // A `.beam`'s is the same callback whether its decompiled text or its list gives it.
            val compiled = file.originalFile as? PsiCompiledFile

            return nameArity.arityInterval.closed().map { arity ->
                Callback(
                    compiled ?: file,
                    nameRange.takeIf { compiled == null },
                    moduleName,
                    nameArity.name,
                    arity,
                    declaration.capabilities.compileTime
                )
            }
        }

        /** The callback that [module], in a `.beam`, lists as [declaration]. */
        @RequiresReadLock
        internal fun listed(module: BeamModule, declaration: Declaration): Callback? {
            val (name, arity) = declaration.identity() ?: return null
            val moduleName = indexName(module) ?: return null

            return Callback(module.containingFile.originalFile, null, moduleName, name, arity, declaration.capabilities.compileTime)
        }

        private fun nameRange(attribute: AtUnqualifiedNoParenthesesCall<*>): TextRange? =
            CallbackElement.nameIdentifier(attribute)?.let(UseSymbols::nameRange)

        /** The Symbol a pointer restores at [range] in [file], its [moduleName] as [OwnIdentity.restored] gives it. */
        @RequiresReadLock
        private fun restored(
            file: PsiFile,
            range: TextRange,
            moduleName: String,
            name: String,
            arity: Int,
            macro: Boolean,
            implemented: Boolean
        ): Callback? =
            OwnIdentity.restored(moduleName) { TypeSymbol.moduleNameAt(file, range) }
                ?.let { Callback(file, range, it, name, arity, macro, implemented) }
    }
}
