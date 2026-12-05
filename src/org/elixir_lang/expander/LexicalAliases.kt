package org.elixir_lang.expander

import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.util.Key
import com.intellij.openapi.util.Ref
import com.intellij.psi.PsiElement
import com.intellij.psi.util.CachedValue
import com.intellij.psi.util.parents
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.Module
import org.elixir_lang.declaration.MacroKey
import org.elixir_lang.language_level.ElixirLanguageLevel
import org.elixir_lang.language_level.ElixirLanguageLevelResolver
import org.elixir_lang.lowering.ElementLowering
import org.elixir_lang.lowering.ElixirAst
import org.elixir_lang.psi.Alias
import org.elixir_lang.psi.Implementation
import org.elixir_lang.psi.QualifiedMultipleAliases
import org.elixir_lang.psi.Unquote
import org.elixir_lang.psi.__module__.outermostQuote
import org.elixir_lang.psi.call.Call
import org.elixir_lang.psi.impl.call.confirms
import org.elixir_lang.psi.impl.enclosingMultipleAliases
import org.elixir_lang.psi.impl.stripAccessExpression
import java.util.concurrent.ConcurrentHashMap

/**
 * The aliases in lexical scope at a PSI element, read from the forms written before it as [aliasStore] classifies them,
 * without an index or the expander.
 */
internal object LexicalAliases {
    /** The [module] a name names, and whether every form before it was [known]. */
    class Named(val module: String, val known: Boolean)

    /**
     * The module [name], an alias or an atom, names through the aliases in scope at it; `null` where it names none, or
     * where those aliases aren't known.
     */
    @RequiresReadLock
    fun moduleNamedBy(
        name: PsiElement,
        level: ElixirLanguageLevel = ElixirLanguageLevelResolver.languageLevelFor(name),
    ): String? = named(name, level)?.takeIf(Named::known)?.module

    /**
     * Whether [directive] names a module [isModule] holds for, each member of its group included, each read as
     * [moduleNamedBy] reads it: `true` where one does, else `null` where a name, or the directive's names, can't be
     * read, else `false`.
     */
    @RequiresReadLock
    fun namesModule(
        directive: Call,
        level: ElixirLanguageLevel = ElixirLanguageLevelResolver.languageLevelFor(directive),
        isModule: (String) -> Boolean,
    ): Boolean? {
        var unknown = false

        for (name in Alias.moduleNamesIn(directive) ?: return null) {
            ProgressManager.checkCanceled()

            when (val module = moduleNamedBy(name, level)) {
                null -> unknown = true
                else -> if (isModule(module)) return true
            }
        }

        return if (unknown) null else false
    }

    /**
     * The module [name], an alias, an atom or a member of a multi-alias, names through the aliases in scope at it, read
     * as [at] folds them where a form before it isn't known, and `__MODULE__` as the module around it; `null` where it
     * names none, a member whose group can't be read included. A name rooted at `Elixir.`, or an atom, is known whatever
     * the forms before it, as is a name headed by an alias [Scope.certain] holds, and a member of a multi-alias whose
     * base is. A name a `quote` quotes is read where the `quote` is, where the aliases there bind its head ([quoted]).
     * Each name's reading is kept until the PSI changes, as [aliasStore]'s is.
     */
    @RequiresReadLock
    fun named(name: PsiElement, level: ElixirLanguageLevel = ElixirLanguageLevelResolver.languageLevelFor(name)): Named? =
        cached(name, NAMED, level) { Ref.create(read(name, level)) }.get()

    private val NAMED =
        Key.create<CachedValue<ConcurrentHashMap<ElixirLanguageLevel, Ref<Named?>>>>(
            "org.elixir_lang.expander.LexicalAliases.named"
        )

    /** [named], read anew. */
    @RequiresReadLock
    private fun read(name: PsiElement, level: ElixirLanguageLevel): Named? {
        val member = memberOf(name)
        // a member is read with its group
        val root = ElementLowering.lower(member?.multi ?: name)
        val scope = at(name, level, quoted(name, baseOf(root), level))
        val module = when (member) {
            null -> moduleOf(root, scope.table, level, scope.module)
            else -> member.module(root, scope, level)
        } ?: return null

        return Named(module, scope.known || isCertain(root, scope.certain))
    }

    /**
     * Whether [ref] names one module whatever the forms before it: it is rooted, or its head is an alias in [certain]. A
     * multi-alias is read through its base.
     */
    private fun isCertain(ref: ElixirAst, certain: Set<String>): Boolean {
        val base = baseOf(ref)

        return isRooted(base) || head(base)?.let { "Elixir.$it" in certain } == true
    }

    /** The name [ref] is read through: a multi-alias's base, else [ref]. */
    private fun baseOf(ref: ElixirAst): ElixirAst = multiAliasCall(ref)?.let(::multiAliasBase) ?: ref

    /** The first segment of the alias [base], a name's [baseOf]; `null` for any other name. */
    private fun head(base: ElixirAst): String? = (base as? ElixirAst.Alias)?.atomNames()?.first()

    /**
     * The [outermostQuote] of [name], read through [base], its [baseOf]; `null` where [base] has no [head], no `quote`
     * quotes it, or an `alias!` is given it. A `quote` expands an alias it quotes through the aliases where it is
     * written, and leaves only one they don't bind to the aliases the code it returns stores
     * (`elixir_quote.erl:357-365`). `alias!` drops what the `quote` stored, so the name is expanded where the code is
     * (`kernel.ex:4914-4918`).
     */
    @RequiresReadLock
    private fun quoted(name: PsiElement, base: ElixirAst, level: ElixirLanguageLevel): QuotedName? {
        val alias = (base as? ElixirAst.Alias)?.takeIf { head(it) != null } ?: return null

        return if (isGivenToAliasBang(name)) null else outermostQuote(name)?.let { QuotedName(it, alias, level) }
    }

    /** The `quote` that quotes a name read through the alias [base]. */
    private class QuotedName(val quote: Call, val base: ElixirAst.Alias, val level: ElixirLanguageLevel) {
        /**
         * Whether the aliases of [scope], the scope at [quote], bind [base]'s head, as [aliasExpansion] reads them, so
         * the name is read there.
         */
        fun binds(scope: Scope): Boolean = aliasExpansion(base, scope.table, level) is AliasExpansion.Aliased
    }

    /** Whether [name] is the argument of the call nearest around it, and that call is `alias!/1`. */
    private fun isGivenToAliasBang(name: PsiElement): Boolean =
        Alias.positionIn(name) { call ->
            MacroKey.ALIAS_BANG.let {
                val module = Module.partial(it.receiver)

                call.isCalling(module, it.macroName, it.arity) && confirms(call, module, it.macroName, it.arity)
            }
        } is Alias.Position.InFirstArgument

    /** The member at [index] of the multi-alias [multi], `Sub` in `Inner.{Sub}`. */
    private class Member(val multi: QualifiedMultipleAliases, val index: Int) {
        /**
         * The module the member names: its group's base through [scope], then the member as written, read from [lowered],
         * its group lowered; `null` where its group can't be read.
         */
        @RequiresReadLock
        fun module(lowered: ElixirAst, scope: Scope, level: ElixirLanguageLevel): String? =
            (lowered as? ElixirAst.Call)?.let { multiAliased(it, scope.table, level, scope.module)?.getOrNull(index) }
    }

    /** [name] as a member of a multi-alias; `null` for any other name. */
    private fun memberOf(name: PsiElement): Member? {
        val multi = name.enclosingMultipleAliases() ?: return null
        val members = Alias.members(multi) ?: return null

        return Member(multi, members.indexOf(name.stripAccessExpression()))
    }

    /**
     * The aliases in scope at an element, whether every form before it was [known], the aliases a form after the last
     * one not known bound [certain]ly, and the [module] `__MODULE__` names there, `null` where it isn't read.
     */
    private class Scope(val table: AliasTable, val known: Boolean, val certain: Set<String>, val module: String?)

    /**
     * The aliases in scope at [element]: the forms written before it in its file and in each scope holding it, folded
     * through [storeAlias], with the alias each enclosing `defmodule` stores where it is written. A form that may store
     * any alias, or stores one that can't be read, is read as storing none, and the aliases aren't known. An alias a
     * later form binds or unbinds through a module that [isCertain] is certain, whatever the forms before it did. Inside
     * a module whose name isn't read, such as a `defimpl`'s, `__MODULE__` isn't known. Code an `unquote` escapes is read
     * where its `quote` is ([Unquote.escaped]). Where [quoted] is given, and the aliases at its `quote` bind its head,
     * they are the scope instead.
     */
    @RequiresReadLock
    private fun at(element: PsiElement, level: ElixirLanguageLevel, quoted: QuotedName? = null): Scope {
        val runs = Unquote.escaped(element) ?: element
        // The forms before the `quote` are those the fold meets first, unless it or [element] is read elsewhere.
        var quote = quoted
        if (
            quote != null &&
            (runs !== element || Unquote.escaped(quote.quote) != null ||
                quote.quote.containingFile != element.containingFile)
        ) {
            at(quote.quote, level).takeIf(quote::binds)?.let { return it }
            quote = null
        }
        val holders = runs.parents(false).toSet()
        val implementations = holders.filterIsInstance<Call>().filter(Implementation::`is`)
        // Source order: an enclosing module starts after the forms written before it and before those inside it.
        val forms = (aliasingForms(runs, level) + implementations)
            .map { it to it.textRange.startOffset }
            .sortedBy { (_, start) -> start }
        val quoteStart = quote?.quote?.textRange?.startOffset ?: Int.MAX_VALUE
        var table = AliasTable.EMPTY
        // The module `__MODULE__` names, `null` at the top of the file, and whether it is read.
        var module: String? = null
        var moduleRead = true
        var known = true
        var certain = emptySet<String>()

        for ((form, start) in forms) {
            ProgressManager.checkCanceled()

            if (quote != null && start >= quoteStart) {
                Scope(table, known, certain, module).takeIf(quote::binds)?.let { return it }
                quote = null
            }

            val store = aliasStore(form, level)
            val defined = if (store == AliasStore.DEFINES && moduleRead) defining(form, table, module, level) else null
            val after = when (store) {
                AliasStore.NONE -> unchanged(table)
                AliasStore.MAY_STORE -> null
                AliasStore.DEFINES -> defined?.second
                AliasStore.STORES, AliasStore.REMOVES ->
                    (ElementLowering.lower(form) as? ElixirAst.Call)?.let { directive(it, table, level, module) }
            }

            if (after == null) {
                known = false
                certain = emptySet()
            } else {
                if (!known) certain = certainAfter(form, after, certain, level)
                table = after.table
            }
            if (form in holders) {
                module = defined?.first
                moduleRead = defined != null
            }
        }

        return Scope(table, known, certain, module)
    }

    /**
     * [certain] after [form] gives [after]: each name it binds or unbinds ([AliasStored.Stored.keys]) is certain where the
     * module it names [isCertain], and not otherwise. A name bound to a module that [expandsAgain] isn't certain, as
     * another alias may be keyed by that module.
     */
    @RequiresReadLock
    private fun certainAfter(
        form: Call,
        after: AliasStored.Stored,
        certain: Set<String>,
        level: ElixirLanguageLevel,
    ): Set<String> {
        if (after.keys.isEmpty()) return certain

        val ref = Alias.firstArgument(form)?.let(ElementLowering::lower)
        val sure = if (ref != null && isCertain(ref, certain)) {
            after.keys.filter { key -> after.table.aliases.none { it.alias == key && expandsAgain(it.module, level) } }
        } else {
            emptyList()
        }

        return buildSet {
            addAll(certain)
            removeAll(after.keys)
            addAll(sure)
        }
    }

    /**
     * The module the `defmodule` or `defprotocol` [call] defines inside the module [enclosing], and what the directive it
     * expands where it is written does to [table]; `null` where its name can't be read. A name through `__MODULE__` is
     * read as [enclosing], as [moduleOf] reads it.
     */
    private fun defining(
        call: Call,
        table: AliasTable,
        enclosing: String?,
        level: ElixirLanguageLevel,
    ): Pair<String, AliasStored.Stored>? {
        val name = ElementLowering.lower(Alias.firstArgument(call) ?: return null)
        val expanded = moduleOf(name, table, level, enclosing) ?: return null
        val defined = aliasDefmodule(name, expanded, enclosing) ?: return null

        return directive(definingDirective(name, defined, enclosing, level), table, level, enclosing)
            ?.let { defined.full to it }
    }

    /**
     * What the `alias`, `require` or `import` [call] in the module [enclosing] does to [table], as [storedBy] reads it,
     * storing nothing where it is [AliasStored.Untouched]; `null` where it reads none.
     */
    private fun directive(
        call: ElixirAst.Call,
        table: AliasTable,
        level: ElixirLanguageLevel,
        enclosing: String?,
    ): AliasStored.Stored? {
        val directive = (call.callee as? ElixirAst.Literal.Atom)?.name?.let(Directive::of) ?: return null

        return when (val stored = storedBy(directive, call.arguments ?: return null, table, level, enclosing)) {
            is AliasStored.Stored -> stored
            AliasStored.Untouched -> unchanged(table)
            is AliasStored.Error, null -> null
        }
    }

    /** [table] as a form that binds and unbinds nothing leaves it. */
    private fun unchanged(table: AliasTable): AliasStored.Stored = AliasStored.Stored(table, false, emptySet())
}
