package org.elixir_lang.psi

import com.intellij.psi.PsiElement
import com.intellij.psi.PsiNamedElement
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.Module.partial
import org.elixir_lang.Module.split
import org.elixir_lang.psi.call.Call
import org.elixir_lang.psi.call.name.Function.ALIAS
import org.elixir_lang.psi.call.name.Module.KERNEL
import org.elixir_lang.psi.impl.call.finalArguments
import org.elixir_lang.psi.impl.call.keywordArgument
import org.elixir_lang.psi.impl.maybeModularNameToModulars
import org.elixir_lang.psi.impl.moduleName
import org.elixir_lang.psi.impl.stripAccessExpressions
import org.elixir_lang.psi.impl.stripAccessExpressionAndParentheses
import org.elixir_lang.psi.impl.quotedAtomValue
import org.elixir_lang.reference.module.UnaliasedName

object Alias {
    @JvmStatic
    fun `is`(call: Call): Boolean =
            call.isCalling(KERNEL, ALIAS)

    /**
     * The first argument of [call], read through its parentheses: the module a directive or a definition names, such as
     * `Foo.Bar` in `alias (Foo.Bar), as: B`.
     */
    @RequiresReadLock
    fun firstArgument(call: Call): PsiElement? =
            call.finalArguments()?.firstOrNull()?.stripAccessExpressionAndParentheses()

    /**
     * The name an `alias` or `require` call's `as:` gives, read through its parentheses as [firstArgument] is, since
     * Elixir quotes `(B)` as `B`.
     */
    @RequiresReadLock
    fun asValue(call: Call): PsiElement? = call.keywordArgument("as")?.stripAccessExpressionAndParentheses()

    /**
     * The value of the `as:` of the `alias` or `require` call closest around [element] when [element] is in it, else
     * `null`: the name such a call gives a module, which declares none.
     */
    @RequiresReadLock
    fun asValueOf(element: PsiElement): PsiElement? =
        (positionIn(element) { `is`(it) || Require.`is`(it) } as? Position.InAsValue)?.asValue

    /** Which part of an enclosing `alias` call an element is in. */
    sealed interface Position {
        /** [firstArgument] is the element or holds it. */
        class InFirstArgument(val firstArgument: PsiElement) : Position

        /** [asValue] is the element or holds it. */
        class InAsValue(val asValue: PsiElement, val firstArgument: PsiElement?) : Position

        /** In the call, but in neither: a later argument, or an option that is not the `as:` that counts. */
        data object Elsewhere : Position
    }

    /**
     * Where [element] is in the `alias` call that encloses it, or `null` when the closest call around it is not an
     * `alias` call. This is the one climb from an alias to its call, which reads the call's parts as [firstArgument] and
     * [asValue] do.
     */
    @RequiresReadLock
    fun position(element: PsiElement): Position? = positionIn(element, ::`is`)

    /** [position] for the closest call around [element] when [isDirective] holds of it, such as `alias!/1`. */
    @RequiresReadLock
    internal fun positionIn(element: PsiElement, isDirective: (Call) -> Boolean): Position? =
        PsiTreeUtil.getParentOfType(element, Call::class.java)?.takeIf(isDirective)?.let { call ->
            val firstArgument = firstArgument(call)

            firstArgument?.takeIf { it.holds(element) }?.let { Position.InFirstArgument(it) }
                ?: asValue(call)?.takeIf { it.holds(element) }?.let { Position.InAsValue(it, firstArgument) }
                ?: Position.Elsewhere
        }

    private fun PsiElement.holds(element: PsiElement): Boolean = PsiTreeUtil.isAncestor(this, element, false)

    /**
     * Returns the fully-qualified module name from the first argument of an `alias` or `require` call,
     * e.g. `"IcWeb.Router.Helpers"` for `alias IcWeb.Router.Helpers` and for `alias Elixir.IcWeb.Router.Helpers`.
     */
    @RequiresReadLock
    fun aliasTargetName(aliasCall: Call): String? =
        firstArgument(aliasCall)?.let(UnaliasedName::firstArgumentName)

    /**
     * Returns the short name introduced by an alias call -- either the explicit
     * `as:` name or the last segment of the target module.
     */
    @RequiresReadLock
    fun aliasNameIntroducedBy(aliasCall: Call): String? {
        val asValue = asValue(aliasCall)
        if (asValue != null) {
            return moduleName(asValue)?.name
        }

        return aliasTargetName(aliasCall)
            ?.split(".")
            ?.lastOrNull()
    }

    /**
     * Every short name an `alias` or `require` call introduces: [aliasNameIntroducedBy]'s one, or the [memberName] of
     * each member of a group, which that function leaves `null`. `null` when one can't be read, as with
     * `alias unquote(module)` or a member that is neither an alias nor an atom.
     */
    @RequiresReadLock
    fun aliasNamesIntroducedBy(aliasCall: Call): List<String>? =
        when (val module = firstArgument(aliasCall)) {
            is QualifiedMultipleAliases -> members(module)?.map { memberName(it) ?: return null }
            else -> aliasNameIntroducedBy(aliasCall)?.let(::listOf)
        }

    /**
     * The short name an `alias` of `Foo.{A, B.C, :"Elixir.D.E", :F}` gives the member [member]: `A`, `C`, `E` and `F`,
     * the last segment of the member as `Module.concat/2` adds it, whatever module the group's base is
     * (`elixir_expand.erl:614-628`); `null` for any other element.
     */
    @RequiresReadLock
    fun memberName(member: PsiElement): String? =
        when (member) {
            is ElixirAtom -> quotedAtomValue(member)?.let(::partial)?.let(::split)?.last()
            else -> aliasedName(member)
        }

    /**
     * The elements naming the modules a directive names: each member of `Foo.{A, B.C}`, which Elixir expands alike for
     * `alias`, `require`, `import` and `use`, else its first argument; `null` when it has none.
     */
    @RequiresReadLock
    fun moduleNamesIn(directive: Call): List<PsiElement>? =
        when (val module = firstArgument(directive)) {
            is QualifiedMultipleAliases -> members(module)
            else -> module?.let(::listOf)
        }

    /**
     * The modules [moduleNamesIn] gives, read without expansion as [moduleName] reads them: `Foo.A` and `Foo.B.C` of
     * `Foo.{A, B.C}`, and `Kernel` of `:"Elixir.Kernel"`. A name [moduleName] can't read is its text.
     */
    @RequiresReadLock
    fun modulesNamedBy(directive: Call): List<String> =
        moduleNamesIn(directive).orEmpty().map { name -> moduleName(name)?.name ?: name.text }

    /** The `defmodule`, `defimpl` or `defprotocol` of each module [moduleNamesIn] gives for [directive]. */
    @RequiresReadLock
    fun modularsNamedBy(directive: Call): Set<PsiNamedElement> =
        moduleNamesIn(directive).orEmpty().flatMapTo(LinkedHashSet()) { name ->
            name.maybeModularNameToModulars(maxScope = directive.parent, useCall = null, incompleteCode = false)
        }

    /** The members of `Foo.{A, B.C}`, `A` and `B.C`. */
    internal fun members(module: QualifiedMultipleAliases): List<PsiElement>? =
        (module.unqualified() as? ElixirMultipleAliases)?.children?.stripAccessExpressions()
}
