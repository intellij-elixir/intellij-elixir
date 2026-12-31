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
import com.intellij.psi.ResolveState
import com.intellij.psi.search.LocalSearchScope
import com.intellij.psi.search.SearchScope
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.model.psi.ElixirRenameTarget
import org.elixir_lang.model.psi.anchoredPlace
import org.elixir_lang.model.psi.placePointer
import org.elixir_lang.module.PutAttribute
import org.elixir_lang.module.RegisterAttribute
import org.elixir_lang.psi.Alias
import org.elixir_lang.psi.AtUnqualifiedNoParenthesesCall
import org.elixir_lang.psi.CallDefinitionClause
import org.elixir_lang.psi.ElixirAtIdentifier
import org.elixir_lang.psi.ModuleAttribute
import org.elixir_lang.psi.QuoteMacro
import org.elixir_lang.psi.Use
import org.elixir_lang.psi.__MODULE__
import org.elixir_lang.psi.__module__.enclosingInFile
import org.elixir_lang.psi.__module__.innermostQuoteOrModular
import org.elixir_lang.psi.call.Call
import org.elixir_lang.psi.call.SyntacticCall
import org.elixir_lang.psi.impl.ElixirPsiImplUtil
import org.elixir_lang.psi.impl.ElixirPsiImplUtil.ENTRANCE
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
        return placePointer(file, range, anchored = { declarationPlace() }) { restoredFile, restoredRange ->
            restored(restoredFile, restoredRange, moduleName, shownModuleName, name)
        }
    }

    private fun declarationPlace(): Pointer<Pair<PsiFile, TextRange>>? {
        // Anchor to the declaring PSI element rather than a bare file range: an in-place (Shift+F6)
        // rename fully replaces the identifier's text, which collapses a plain range marker to an
        // empty range and corrupts the subsequent programmatic commit. A smart element pointer
        // re-anchors by PSI structure, so the identifier range is recomputed correctly on restore.
        val declaration = declaration(file, range) ?: return null

        return anchoredPlace(declaration, file) { it.atIdentifier.identifierTextRange() }
    }

    override fun computePresentation(): TargetPresentation = presentation()

    override fun navigationRequest(): NavigationRequest? =
        NavigationRequest.sourceNavigationRequest(file, range)

    override val maximalSearchScope: SearchScope?
        @RequiresReadLock get() = body()?.let { LocalSearchScope(it) }

    /** [Companion.body] of its declaration. */
    @RequiresReadLock
    internal fun body(): Call? = declaration(file, range)?.let { body(it, name) }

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
            val name = writtenName(call) ?: return null
            // An attribute declared inside a `quote` block is enclosed by the `quote` call, which is
            // not a modular and has no name, so walk outward until one that does name a module is
            // found. Without this the declaration resolves but no symbol is ever built for it.
            val (module, moduleName) = namingModule(call) ?: return null
            val shownModuleName = CanonicallyNamedImpl.shownName(module, moduleName)

            return ModuleAttributeSymbol(call.containingFile, call.atIdentifier.identifierTextRange(), moduleName, shownModuleName, name)
        }

        /** The name of the attribute [call] writes, `null` where it writes none a Symbol names, such as `@doc`. */
        @RequiresReadLock
        private fun writtenName(call: AtUnqualifiedNoParenthesesCall<*>): String? =
            call.atIdentifier
                .takeIf { ModuleAttribute.isDeclaration(call) && !ModuleAttribute.isNonReferencing(it) }
                ?.let { ElixirPsiImplUtil.moduleAttributeName(it).removePrefix("@") }

        /** The last of [bodies]: every use of one attribute has one body. */
        @RequiresReadLock
        internal fun body(at: PsiElement, name: String, write: PsiElement? = null): Call? = bodies(at, name, write).lastOrNull()

        /**
         * Each `quote` and module from [at], a write or a read of the attribute [name], out to the one that attribute
         * belongs to: the innermost that writes it or [sets] it by a call, no further out than the body of [write], the
         * write that reaches a read, or than the innermost module where that body is not around [at]. None for an
         * assign, `@name` in a template.
         */
        @RequiresReadLock
        internal fun bodies(at: PsiElement, name: String, write: PsiElement?): List<Call> {
            val around = generateSequence(enclosingInFile(at, SyntacticCall::of)) { innermostQuoteOrModular(it, SyntacticCall::of) }.toList()
            val written = write?.let { body(it, name) }
            val outermost = around.firstOrNull { it == written } ?: around.firstOrNull { !QuoteMacro.`is`(it) }

            return around.take(around.indexOfFirst { it == outermost || hasOwn(it, name) } + 1)
        }

        /** Whether [body], a `quote` or a module, writes the attribute [name], or [runs] a call that [sets] it. */
        @RequiresReadLock
        private fun hasOwn(body: Call, name: String): Boolean =
            writes(body, name).any() ||
                CallDefinitionClause.modularCalls(body).any { call -> runs(call, body) { sets(it, name) } }

        /** Whether [call], or where it is a `use` a call in what it injects, walked from [entrance], [matches]. */
        @RequiresReadLock
        internal fun runs(call: Call, entrance: PsiElement, matches: (Call) -> Boolean): Boolean {
            if (!Use.`is`(call)) return matches(call)

            // Not the walk's answer: an applied module's copies are all walked, and the last answers.
            var matched = false
            Use.treeWalkUp(call, ResolveState.initial().put(ENTRANCE, entrance)) { element, _ ->
                if (CallDefinitionClause.callsIn(element).any(matches)) matched = true
                !matched
            }

            return matched
        }

        /** The writes of the attribute [name] in [body], a `quote` or a module, and in no `quote` or module inside it. */
        @RequiresReadLock
        internal fun writes(body: Call, name: String): Sequence<AtUnqualifiedNoParenthesesCall<*>> =
            CallDefinitionClause.modularChildCalls(body)
                .asSequence()
                .filterIsInstance<AtUnqualifiedNoParenthesesCall<*>>()
                .filter { writtenName(it) == name }

        /** Whether [call] is a `Module.register_attribute/3` or `Module.put_attribute/3` of its own module's attribute [name]. */
        @RequiresReadLock
        internal fun sets(call: Call, name: String): Boolean =
            (RegisterAttribute.`is`(call) || PutAttribute.`is`(call)) &&
                RegisterAttribute.name(call) == "@$name" &&
                Alias.firstArgument(call)?.let(__MODULE__::isUse) == true

        /** The innermost module around [call] that has a [CanonicallyNamedImpl.identityOrName], and that name. */
        @RequiresReadLock
        private fun namingModule(call: Call): Pair<Call, String>? =
            generateSequence(CallDefinitionClause.enclosingModularMacroCall(call)) {
                CallDefinitionClause.enclosingModularMacroCall(it)
            }
                .firstNotNullOfOrNull { module -> CanonicallyNamedImpl.identityOrName(module)?.let { module to it } }

        /** The declaration whose name [range] of [file] is. */
        @RequiresReadLock
        internal fun declaration(file: PsiFile, range: TextRange): AtUnqualifiedNoParenthesesCall<*>? =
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
