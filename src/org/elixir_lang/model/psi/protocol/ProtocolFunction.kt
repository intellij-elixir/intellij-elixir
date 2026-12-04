package org.elixir_lang.model.psi.protocol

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
import com.intellij.psi.ResolveState
import com.intellij.psi.SmartPointerManager
import com.intellij.psi.search.SearchScope
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.model.psi.ElixirRenameTarget
import org.elixir_lang.model.psi.RenameClosure
import org.elixir_lang.model.psi.function.FunctionSymbol
import org.elixir_lang.model.psi.function.UseSymbols
import org.elixir_lang.psi.CallDefinitionClause
import org.elixir_lang.psi.Protocol
import org.elixir_lang.psi.call.Call
import java.util.*
import org.elixir_lang.declaration.Form
import org.elixir_lang.psi.scope.call_definition_clause.Declarations

/**
 * Symbol representing a single `def`/`defmacro` clause declared inside a `defprotocol`.
 *
 * "Usages" are the **call sites** that dispatch to it (`Protocol.function(args)` of matching
 * name/arity) plus the implementing `def`/`defmacro` clauses inside each `defimpl`, computed by
 * `ElixirSymbolUsageSearcher`. Rename updates the implementations so the protocol member and its
 * implementations stay in sync; for Find Usages/navigation the implementations are also reachable
 * via "Go To Implementation" (`Ctrl+Alt+B`) / the gutter marker.
 *
 * NOTE: this is intentionally a regular class, not a `data class` - [equals]/[hashCode] are by
 * semantic identity `(protocolName, name, arity, macro)` and must NOT include [file]/[range] or [shownProtocolName].
 */
@Suppress("UnstableApiUsage")
class ProtocolFunction(
    override val file: PsiFile,
    override val range: TextRange,
    /** The protocol it is declared in, by its [FunctionSymbol.owner]. */
    val owner: FunctionSymbol.Owner,
    val name: String,
    val arity: Int,
    val macro: Boolean
) : ElixirRenameTarget, NavigationTarget, SearchTarget {
    /** The protocol's [FunctionSymbol.Owner.moduleName], which the Symbol is equal by. */
    val protocolName: String get() = owner.moduleName

    /** What the protocol is shown as: [FunctionSymbol.Owner.shownName]. */
    val shownProtocolName: String get() = owner.shownName

    override val searchText: String get() = name
    override val targetName: String get() = name

    override val declarationTextByName: ((String) -> String)?
        get() = UseSymbols.nameTextAt(file, range)

    override fun createPointer(): Pointer<out ProtocolFunction> {
        val owner = this.owner
        val name = this.name
        val arity = this.arity
        val macro = this.macro
        // Anchor to the enclosing call-definition clause (a stable ancestor) rather than to the
        // name-identifier element or a bare file range: an in-place (Shift+F6) rename fully replaces
        // the identifier's text, which swaps out the identifier leaf (collapsing a pointer anchored to
        // it) and collapses a plain range marker to an empty range - either way the subsequent
        // programmatic commit edits the wrong range and applies nothing. The clause survives the
        // identifier replacement, so its name-identifier range is recomputed correctly on restore.
        val clause = generateSequence(file.findElementAt(range.startOffset)) { it.parent }
            .filterIsInstance<Call>()
            .firstOrNull { CallDefinitionClause.`is`(it) && CallDefinitionClause.nameIdentifier(it)?.let(UseSymbols::nameRange) == range }
        if (clause != null) {
            val clausePointer = SmartPointerManager.getInstance(file.project)
                .createSmartPsiElementPointer(clause, file)
            return Pointer {
                val restoredClause = clausePointer.dereference() ?: return@Pointer null
                val restoredRange = CallDefinitionClause.nameIdentifier(restoredClause)?.let(UseSymbols::nameRange)
                    ?: return@Pointer null

                restored(owner, restoredClause.containingFile, restoredRange, name, arity, macro)
            }
        }
        return Pointer.fileRangePointer(file, range) { restoredFile, restoredRange ->
            restored(owner, restoredFile, restoredRange, name, arity, macro)
        }
    }

    // --- NavigationTarget ---
    override fun computePresentation(): TargetPresentation = presentation()

    override fun navigationRequest(): NavigationRequest? =
        NavigationRequest.sourceNavigationRequest(file, range)

    // --- SearchTarget ---
    override val maximalSearchScope: SearchScope? get() = null

    override val usageHandler: UsageHandler
        get() = UsageHandler.createEmptyUsageHandler("$name/$arity")

    override fun presentation(): TargetPresentation =
        TargetPresentation.builder("$shownProtocolName.$name/$arity")
            .icon(AllIcons.Nodes.AbstractMethod)
            .presentation()

    /** Whether [definition] declares this protocol function at its arity. */
    @RequiresReadLock
    fun matches(definition: PsiElement): Boolean = this in UseSymbols.symbols(definition, name, arity)

    override fun newNameRefusal(newName: String): String? = FunctionSymbol.nameRefusal(newName)

    @RequiresReadLock
    override fun renameClosure(): RenameClosure = FunctionSymbol.renameClosure(this)

    override fun equals(other: Any?): Boolean =
        other is ProtocolFunction &&
            other.protocolName == protocolName &&
            other.name == name &&
            other.arity == arity &&
            other.macro == macro

    override fun hashCode(): Int = Objects.hash(protocolName, name, arity, macro)

    override fun toString(): String = "ProtocolFunction($protocolName.$name/$arity, macro=$macro)"

    companion object {
        /**
         * Build the [ProtocolFunction] symbol(s) for a `def`/`defmacro` clause directly inside
         * a `defprotocol`. Returns empty list if the clause is not inside a `defprotocol`, or if
         * name/arity/protocol cannot be determined.
         */
        @RequiresReadLock
        fun fromClause(clause: Call): List<ProtocolFunction> {
            if (!CallDefinitionClause.`is`(clause)) return emptyList()
            val defprotocol = CallDefinitionClause.enclosingModularMacroCall(clause) ?: return emptyList()
            if (!Protocol.`is`(defprotocol)) return emptyList()
            // The walk's declaration, which a head with no atom value, such as `unquote(name)`, does not have.
            if (Declarations.of(Form.CLAUSE, clause, ResolveState.initial()).none { it.declaration != null }) return emptyList()
            val protocol = FunctionSymbol.owner(defprotocol) ?: return emptyList()
            val nameArity = CallDefinitionClause.nameArityInterval(clause, ResolveState.initial()) ?: return emptyList()
            val nameRange = CallDefinitionClause.nameIdentifier(clause)?.let(UseSymbols::nameRange) ?: return emptyList()
            val macro = CallDefinitionClause.capabilities(clause)?.let(FunctionSymbol::isMacro) == true
            return nameArity.arityInterval.closed().map { arity ->
                ProtocolFunction(clause.containingFile, nameRange, protocol, nameArity.name, arity, macro)
            }
        }

        @RequiresReadLock
        private fun restored(owner: FunctionSymbol.Owner, file: PsiFile, range: TextRange, name: String, arity: Int, macro: Boolean): ProtocolFunction? =
            FunctionSymbol.restoredOwner(owner, file, range)?.let { ProtocolFunction(file, range, it, name, arity, macro) }
    }
}
