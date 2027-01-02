package org.elixir_lang.expander

import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.util.Ref
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.psi.util.parents
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.Module
import org.elixir_lang.declaration.MacroKey
import org.elixir_lang.declaration.MacroRole
import org.elixir_lang.language_level.ElixirLanguageLevel
import org.elixir_lang.language_level.ElixirLanguageLevelResolver
import org.elixir_lang.lowering.ElementLowering
import org.elixir_lang.lowering.ElixirAst
import org.elixir_lang.psi.Alias
import org.elixir_lang.psi.Arguments
import org.elixir_lang.psi.ElixirAccessExpression
import org.elixir_lang.psi.ElixirBlockItem
import org.elixir_lang.psi.ElixirBlockList
import org.elixir_lang.psi.ElixirDoBlock
import org.elixir_lang.psi.ElixirParentheticalStab
import org.elixir_lang.psi.ElixirStab
import org.elixir_lang.psi.ElixirStabBody
import org.elixir_lang.psi.ElixirStabOperation
import org.elixir_lang.psi.Implementation
import org.elixir_lang.psi.QuoteMacro
import org.elixir_lang.psi.QualifiedMultipleAliases
import org.elixir_lang.psi.QuotableKeywordList
import org.elixir_lang.psi.QuotableKeywordPair
import org.elixir_lang.psi.Unquote
import org.elixir_lang.psi.__module__.CompiledBy
import org.elixir_lang.psi.__module__.compiledBy
import org.elixir_lang.psi.__module__.isInBody
import org.elixir_lang.psi.__module__.outermostQuote
import org.elixir_lang.psi.call.Call
import org.elixir_lang.psi.call.name.Function.__MODULE__
import org.elixir_lang.psi.impl.call.body
import org.elixir_lang.psi.impl.call.confirms
import org.elixir_lang.psi.impl.enclosingMultipleAliases
import org.elixir_lang.psi.impl.stripAccessExpressionAndParentheses
import org.elixir_lang.psi.impl.withAccessExpressionAndParentheses

/**
 * The aliases in lexical scope at a PSI element, read from the forms written before it as [aliasStore] classifies them,
 * and for a template from those of the code that compiles it ([compiledBy]).
 */
internal object LexicalAliases {
    /**
     * The [module] a name names, whether every form before it was [known], for a one-segment alias the [asValue] of the
     * `alias` or `require` whose `as:` bound it, whether it reads only the module a `defimpl` around it defines
     * ([implementing]), and whether a written alias in scope binds its head ([aliased]), which one before a form that may
     * store any alias still does.
     */
    class Named(
        val module: String,
        val known: Boolean,
        val asValue: PsiElement? = null,
        val implementing: Boolean = false,
        val aliased: Boolean = false,
    )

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
     * The module `__MODULE__` [name] names, as its hint shows it: [moduleNamedBy]'s, or in a `defimpl`'s body the module
     * [implementing] reads there, whether or not the forms before it are known.
     */
    @RequiresReadLock
    fun moduleShownBy(
        name: PsiElement,
        level: ElixirLanguageLevel = ElixirLanguageLevelResolver.languageLevelFor(name),
    ): String? = named(name, level)?.takeIf { it.known || it.implementing }?.module

    /**
     * The value of the `as:` that bound [name], a one-segment alias, through the aliases in scope at it, `R` of
     * `alias Foo.Bar, as: R`; `null` where no `as:` bound it, or a later form bound or unbound it. It is the `as:` of
     * the binding the aliases in scope hold, whether or not a form that may store any alias came between, as [named]'s
     * module is; [Named.known] alone says whether one did.
     */
    @RequiresReadLock
    fun asValueBinding(
        name: PsiElement,
        level: ElixirLanguageLevel = ElixirLanguageLevelResolver.languageLevelFor(name),
    ): PsiElement? = named(name, level)?.asValue

    /**
     * The module the `defimpl` [call] defines for each module its `for:` names, in order, read in the scope at [call]
     * whether or not the forms before it are known; `null` where its protocol can't be read, and an element `null` where
     * its module can't be. It is kept as [cached] says.
     */
    @RequiresReadLock
    fun implementations(
        call: Call,
        level: ElixirLanguageLevel = ElixirLanguageLevelResolver.languageLevelFor(call),
    ): List<String?>? =
        cached(call, IMPLEMENTATIONS, level) {
            Ref.create(implementations(call, at(call, level), level)?.map { it?.first })
        }.get()

    /**
     * The protocol the `defimpl` [call] implements, where the text of its file alone settles it. Elixir reaches a macro
     * other than its own only through a `use`, `import` or `require` run before it, so where none is written before
     * [call], [moduleNamedBy] has read every form that stores an alias there. That holds where [call] is a statement of
     * the file, a `do` section or a `->` clause, each call around it takes it as code and none [hidesMacros], and
     * every `alias`, `defmodule` and `defprotocol` written before it is an earlier statement of such a block around it.
     *
     * It is stricter than [moduleNamedBy] because a stub keeps it, and nothing after the stub corrects it. Without a stub it
     * is kept as [cached] says.
     */
    @RequiresReadLock
    fun protocolSettledBy(call: Call): String? {
        val level = ElixirLanguageLevelResolver.languageLevelFor(call)

        return cached(call, SETTLED_PROTOCOLS, level) {
            val names = ModuleNames(level)
            val isSettled = isInCode(call, names) && !mayAliasBefore(call, names)

            Ref.create(if (isSettled) Implementation.protocolNameElement(call)?.let { moduleNamedBy(it, level) } else null)
        }.get()
    }

    private val SETTLED_PROTOCOLS =
        LevelCache<Ref<String?>>("org.elixir_lang.expander.LexicalAliases.protocolSettledBy")

    /** Whether the code around [call] is statements, and calls that take them as code and hide no macro from them. */
    @RequiresReadLock
    private fun isInCode(call: Call, names: ModuleNames): Boolean {
        var below: PsiElement = call

        for (around in call.parents(false).takeWhile { it !is PsiFile }) {
            ProgressManager.checkCanceled()

            val isCode = when (around) {
                is Call ->
                    around.functionName().let { !hidesMacros(it) && !isDirectiveName(it) } &&
                        macroCode(around, names).any { PsiTreeUtil.isAncestor(it, call, true) }
                is ElixirStabOperation -> below is ElixirStabBody
                is ElixirParentheticalStab ->
                    around.stripAccessExpressionAndParentheses() !== around ||
                        around.withAccessExpressionAndParentheses().parent is QuotableKeywordPair
                is ElixirStab, is ElixirStabBody, is ElixirDoBlock, is ElixirBlockList, is ElixirBlockItem,
                is ElixirAccessExpression, is QuotableKeywordPair, is QuotableKeywordList, is Arguments -> true
                else -> false
            }
            if (!isCode) return false
            below = around
        }

        return true
    }

    /**
     * Whether something written before [call], or in the other arguments of a call around it, may alias its protocol in a
     * way [moduleNamedBy] doesn't read.
     */
    @RequiresReadLock
    private fun mayAliasBefore(call: Call, names: ModuleNames): Boolean {
        var path: PsiElement = call

        for (around in call.parents(false)) {
            var before = true

            for (child in around.children) {
                if (child == path) {
                    before = false
                } else if (before || isOtherArgument(child, around, names)) {
                    val statement = before && (around is PsiFile || around is ElixirStabBody)

                    if (mayAlias(child.stripAccessExpressionAndParentheses(), statement, true, emptyList(), names)) return true
                }
            }
            if (around is PsiFile) break
            path = around
        }

        return false
    }

    /** Whether [element], in [around], is in the arguments of the call nearest around it and not in the code it is given. */
    @RequiresReadLock
    private fun isOtherArgument(element: PsiElement, around: PsiElement, names: ModuleNames): Boolean =
        around.parents(true).takeWhile { it !is PsiFile }.firstNotNullOfOrNull { it as? Call }
            ?.let { call -> macroCode(call, names).none { PsiTreeUtil.isAncestor(it, element, false) } } == true

    /**
     * Whether something in [element], but for what is in [skipped], may alias a name after it in a way [moduleNamedBy]
     * doesn't read. [statement] is whether [element] is one of a block around that name, and [closed] whether what a
     * module's body stores ends with it, as it does but in code read elsewhere.
     */
    @RequiresReadLock
    private fun mayAlias(
        element: PsiElement,
        statement: Boolean,
        closed: Boolean,
        skipped: List<PsiElement>,
        names: ModuleNames,
    ): Boolean {
        ProgressManager.checkCanceled()
        if (element in skipped) return false
        val name = (element as? Call)?.functionName()

        if (isDirectiveName(name) || !statement && isStoringName(name)) return true

        val body = if (closed && isModuleDefiningName(name)) macroCode(element as Call, names) else skipped
        val within = closed && !isReadElsewhere(name)

        return element.children.any { mayAlias(it, false, within, body, names) }
    }

    /** Whether a call of a macro named [name] takes code read somewhere other than where it is written. */
    private fun isReadElsewhere(name: String?): Boolean =
        name != null && !isModuleDefiningName(name) && MacroRole.listed(name)?.block == MacroRole.Block.BOUNDARY

    /** Whether the code a call named [name] takes may reach a macro no directive before it names. */
    private fun hidesMacros(name: String?): Boolean = name == "defimpl" || isReadElsewhere(name)

    private val IMPLEMENTATIONS =
        LevelCache<Ref<List<String?>?>>("org.elixir_lang.expander.LexicalAliases.implementations")

    /**
     * Whether [directive] names a module [isModule] holds for, each member of its group included, each as [read] reads
     * it: `true` where one does, else `null` where a name isn't [known][Named.known], or the directive's names can't be
     * read, else `false`.
     */
    @RequiresReadLock
    fun namesModule(
        directive: Call,
        read: (PsiElement) -> Named? = { named(it) },
        isModule: (String) -> Boolean,
    ): Boolean? {
        var unknown = false

        for (name in Alias.moduleNamesIn(directive) ?: return null) {
            ProgressManager.checkCanceled()

            when (val module = read(name)?.takeIf(Named::known)?.module) {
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
     * Each name's reading is kept as [cached] says.
     */
    @RequiresReadLock
    fun named(name: PsiElement, level: ElixirLanguageLevel = ElixirLanguageLevelResolver.languageLevelFor(name)): Named? =
        cached(name, NAMED, level) { Ref.create(read(name, level)) }.get()

    private val NAMED = LevelCache<Ref<Named?>>("org.elixir_lang.expander.LexicalAliases.named")

    /**
     * [named] of the alias spelled [name] in a template's markup at [place], which no element of its Elixir writes: it is
     * read through the aliases in scope at [place], which are kept as [cached] says.
     */
    @RequiresReadLock
    fun named(
        place: PsiElement,
        name: String,
        level: ElixirLanguageLevel = ElixirLanguageLevelResolver.languageLevelFor(place),
    ): Named? = named(cached(place, AT, level) { at(place, level) }, spelled(name), null, level)

    private val AT = LevelCache<Scope>("org.elixir_lang.expander.LexicalAliases.at")

    /** [named] of [name] through the aliases and module of [env], in place of those in scope at it. */
    @RequiresReadLock
    fun named(name: PsiElement, env: Env, level: ElixirLanguageLevel): Named? {
        val member = memberOf(name)

        return moduleOf(ElementLowering.lower(member?.multi ?: name), member, env.aliasTable, level, env.module)
            ?.let { Named(it, known = true) }
    }

    /**
     * [env], which holds what is written before [from] in [at]'s file, with the aliases the forms written from there to
     * [at] store, and the module they put it in, for [name], written at [at] or in the template there; `null` where a form
     * may change what [name] names. The expansion ended at [stop], and the form holding it changes only what can be read
     * of it. Of the rest, one that may store any alias is read as storing none, unless it [holdsUse].
     */
    @RequiresReadLock
    fun foldedOnto(env: Env, from: Int, stop: Int?, name: PsiElement, at: PsiElement, level: ElixirLanguageLevel): Env? {
        val member = memberOf(name)
        val root = ElementLowering.lower(member?.multi ?: name)
        val scope = at(at, level, quoted(at, baseOf(root), level), onto = Onto(env, from, stop))
        if (!knows(scope, root, member, level)) return null

        return env.copy(
            aliases = scope.table.aliases,
            macroAliases = scope.table.macroAliases,
            module = scope.module ?: scope.injected,
        )
    }

    /** The [env] a fold starts in, in place of its file's start, for the forms written from [from] on. */
    private class Onto(env: Env, val from: Int, private val stop: Int?) {
        val scope = Scope(
            env.aliasTable,
            known = true,
            certain = emptySet(),
            module = env.module,
            moduleRead = true,
            moduleKnown = true,
            injected = null,
            asValues = emptyMap(),
            implementing = false,
            renamed = null,
        )

        /** Whether [form], whose aliases can't be read and which [aliasStore] says does [store], leaves none known. */
        @RequiresReadLock
        fun isClearedBy(form: Call, store: AliasStore, level: ElixirLanguageLevel): Boolean =
            (stop == null || !form.textRange.contains(stop)) &&
                (store != AliasStore.MAY_STORE || holdsUse(form, ModuleNames(level)))
    }

    /**
     * A rename of the module [old] by the text of its declaration, which then defines [new], and of the modules [moving],
     * each named under it: what [namedAfter] reads the aliases in scope under.
     */
    class Rename(val old: String, val new: DefmoduleAlias, private val moving: Set<String>) {
        /** The module [module] is once renamed. */
        fun after(module: String): String = if (module == old || module in moving) moved(module) else module

        /** [module], [old] or named under it, by the new name. */
        fun moved(module: String): String = moved(module, old, new.full)

        companion object {
            /** What [module], [old] or named under it, is called once [old] is called [new]. */
            fun moved(module: String, old: String, new: String): String = new + module.removePrefix(old)
        }
    }

    /**
     * The [module] a name names once a [Rename] is written, `null` where it names none, whether every form before it was
     * [known], and the form whose alias binds its head, `null` where none does.
     */
    class NamedAfter(val module: String?, val known: Boolean, val boundBy: Call?)

    /** What the name [written] names where [name] is written, once [rename] is. No reading of a [rename]'s is kept. */
    @RequiresReadLock
    fun namedAfter(rename: Rename, name: PsiElement, written: String): NamedAfter {
        val level = ElixirLanguageLevelResolver.languageLevelFor(name)
        val root = spelled(written)

        return namedAfter(at(name, level, quoted(name, root, level), rename), rename, root, level)
    }

    /** [namedAfter] of the name [written] in a template's markup at [place], as [named] reads one there. */
    @RequiresReadLock
    fun namedInTagAfter(rename: Rename, place: PsiElement, written: String): NamedAfter {
        val level = ElixirLanguageLevelResolver.languageLevelFor(place)

        return namedAfter(at(place, level, rename = rename), rename, spelled(written), level)
    }

    private fun namedAfter(scope: Scope, rename: Rename, root: ElixirAst, level: ElixirLanguageLevel): NamedAfter =
        NamedAfter(
            moduleOf(root, scope.read, level, scope.module?.let(rename::after)),
            scope.known,
            if (bindsHead(root, scope.read, level)) scope.renamed?.boundBy?.get("Elixir.${head(root)}") else null,
        )

    /** The name of a module spelled [name]: an atom, as `:foo` is, or an alias, which `__MODULE__` may lead. */
    fun spelled(name: String): ElixirAst {
        Module.nonElixirAtom(name)?.let { return ElixirAst.Literal.Atom(LIST_META, it) }
        val segments = name.split('.').map {
            val atom = ElixirAst.Literal.Atom(LIST_META, it)

            if (it == __MODULE__) ElixirAst.Call(LIST_META, atom, null) else atom
        }

        return ElixirAst.Alias(LIST_META, segments)
    }

    /** [named], read anew. */
    @RequiresReadLock
    private fun read(name: PsiElement, level: ElixirLanguageLevel): Named? {
        val member = memberOf(name)
        // a member is read with its group
        val root = ElementLowering.lower(member?.multi ?: name)

        return named(at(name, level, quoted(name, baseOf(root), level)), root, member, level)
    }

    /** [named] of [root], or [member] of it, in [scope]. */
    private fun named(scope: Scope, root: ElixirAst, member: Member?, level: ElixirLanguageLevel): Named? {
        val through = { enclosing: String? -> moduleOf(root, member, scope.table, level, enclosing) }

        through(scope.module)?.let { module ->
            val asValue = (root as? ElixirAst.Alias)?.takeIf { member == null }?.atomNames()?.singleOrNull()
                ?.let { scope.asValues["Elixir.$it"] }

            val implementing = scope.implementing && readsOnlyTheModule(root, member, scope.table, level)

            return Named(
                module,
                knows(scope, root, member, level),
                asValue,
                implementing,
                aliased = bindsHead(baseOf(root), scope.table, level),
            )
        }

        return scope.injected?.let(through)?.let { Named(it, false) }
    }

    /**
     * Whether [name], or [member] of it, names one module in [scope] whatever the forms before it: every form was known,
     * it [isCertain], or it [readsOnlyTheModule] where that module is known.
     */
    private fun knows(scope: Scope, name: ElixirAst, member: Member?, level: ElixirLanguageLevel): Boolean =
        scope.known || isCertain(name, scope.certain) ||
            scope.moduleKnown && readsOnlyTheModule(name, member, scope.table, level)

    /** The module [name], or [member] of it, names in the module [enclosing]. */
    private fun moduleOf(
        name: ElixirAst,
        member: Member?,
        table: AliasTable,
        level: ElixirLanguageLevel,
        enclosing: String?,
    ): String? = when (member) {
        null -> moduleOf(name, table, level, enclosing)
        else -> member.module(name, table, level, enclosing)
    }

    /**
     * Whether [name], or [member] of it, reads only the module around it and no alias, as through `__MODULE__`: it
     * names no module outside one, so it is known wherever that module is.
     */
    private fun readsOnlyTheModule(name: ElixirAst, member: Member?, table: AliasTable, level: ElixirLanguageLevel) =
        moduleOf(name, member, table, level, null) == null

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
        fun binds(scope: Scope): Boolean = bindsHead(base, scope.read, level)
    }

    /** Whether an alias of [table] binds the head of the name [base]. */
    private fun bindsHead(base: ElixirAst, table: AliasTable, level: ElixirLanguageLevel): Boolean =
        base is ElixirAst.Alias && aliasExpansion(base, table, level) is AliasExpansion.Aliased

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
         * The module the member names: its group's base, then the member as written, read from [lowered], its group
         * lowered; `null` where its group can't be read.
         */
        @RequiresReadLock
        fun module(lowered: ElixirAst, table: AliasTable, level: ElixirLanguageLevel, enclosing: String?): String? =
            (lowered as? ElixirAst.Call)?.let { multiAliased(it, table, level, enclosing)?.getOrNull(index) }
    }

    /** [name] as a member of a multi-alias; `null` for any other name. */
    private fun memberOf(name: PsiElement): Member? {
        val multi = name.enclosingMultipleAliases() ?: return null
        val members = Alias.members(multi) ?: return null

        return Member(multi, members.indexOf(name.stripAccessExpressionAndParentheses()))
    }

    /**
     * The aliases in scope at an element, whether every form before it was [known], the aliases a form after the last
     * one not known bound [certain]ly, and the [module] `__MODULE__` names there, `null` where it isn't read
     * ([moduleRead]) or there is none. In a `quote`'s body, [injected] is the module around the `quote`, which a name
     * through `__MODULE__` is read as there. [moduleKnown] is whether [module] names one module whatever the forms before
     * it: a nested name, or one that [readsOnlyTheModule], where the module around it does, and any other where every form
     * before its `defmodule` was known or its name [isCertain]. [asValues] holds, under each name an `alias` or `require`
     * bound with `as:`, that `as:`'s value. [implementing] is whether [module] is the one a `defimpl` around it defines.
     * [renamed] is the aliases there once a [Rename] is written, where one is asked about.
     */
    private class Scope(
        val table: AliasTable,
        val known: Boolean,
        val certain: Set<String>,
        val module: String?,
        val moduleRead: Boolean,
        val moduleKnown: Boolean,
        val injected: String?,
        val asValues: Map<String, PsiElement>,
        val implementing: Boolean,
        val renamed: Renamed?,
    ) {
        /** The aliases a name written in the scope is read through. */
        val read: AliasTable get() = renamed?.table ?: table
    }

    /** The aliases in scope once [rename] is written, and the form that bound each. */
    private class Renamed(val rename: Rename, val table: AliasTable, val boundBy: Map<String, Call>)

    /** The scope at the top of a file, where every form before it is [known] or none is. */
    private fun outermost(known: Boolean, rename: Rename?): Scope =
        Scope(
            AliasTable.EMPTY,
            known,
            certain = emptySet(),
            module = null,
            moduleRead = true,
            moduleKnown = true,
            injected = null,
            asValues = emptyMap(),
            implementing = false,
            renamed = rename?.let { Renamed(it, AliasTable.EMPTY, emptyMap()) },
        )

    /**
     * The scope the first form of [element]'s file is read in: the one where [compiledBy] says a template is compiled,
     * kept with the file as [named]'s reading is, with nothing known where that isn't found, and [outermost] in any other
     * file. One read under a [rename] isn't kept.
     */
    @RequiresReadLock
    private fun start(element: PsiElement, level: ElixirLanguageLevel, rename: Rename? = null): Scope {
        val compiledBy = compiledBy(element) ?: return outermost(known = true, rename)
        val read = {
            when (compiledBy) {
                is CompiledBy.Sigil -> at(compiledBy.sigil, level, rename = rename)
                is CompiledBy.Modular -> atEnd(compiledBy.modular, level, rename)
                CompiledBy.Unfound -> outermost(known = false, rename)
            }
        }

        return if (rename == null) cached(element.containingFile, START, level, read) else read()
    }

    private val START = LevelCache<Scope>("org.elixir_lang.expander.LexicalAliases.start")

    /** The aliases in scope after the last statement of [modular]'s body, as [at] reads them. */
    @RequiresReadLock
    private fun atEnd(modular: Call, level: ElixirLanguageLevel, rename: Rename?): Scope {
        val body = modular.body() ?: return outermost(known = false, rename)

        return fold(body, aliasingFormsAtEnd(modular, body, level), null, level, rename)
    }

    /**
     * The aliases in scope at [element]: those its file [start]s with, then the forms written before it in its file and
     * in each scope holding it, folded through [storeAlias], with the alias each enclosing `defmodule` stores
     * where it is written. A form that may store any alias, or stores one that can't be read, is read as storing none, and
     * the aliases aren't known. An alias a later form binds or unbinds through a module that [isCertain] is certain,
     * whatever the forms before it did. In a `defimpl`'s body `__MODULE__` is the module it defines ([implementing]).
     * Inside a module whose name isn't read, such as a `defimpl` for several modules, and in a `quote`'s body, where it
     * is the module the code is injected into, `__MODULE__` isn't read, until a module written there whose name isn't
     * nested, as `defmodule Elixir.Generated`'s, which is read ([defining]). Code an `unquote` escapes is read where its
     * `quote` is ([Unquote.escaped]). Where [quoted] is given, and the aliases at its `quote` bind its head, they are the
     * scope instead. Where [rename] is given, the scope holds the aliases there once it is written ([Scope.renamed]) too.
     * Where [onto] is given, the forms are folded onto it ([foldedOnto]).
     */
    @RequiresReadLock
    private fun at(
        element: PsiElement,
        level: ElixirLanguageLevel,
        quoted: QuotedName? = null,
        rename: Rename? = null,
        onto: Onto? = null,
    ): Scope {
        val runs = Unquote.escaped(element) ?: element
        // The forms before the `quote` are those the fold meets first, unless it or [element] is read elsewhere.
        var quote = quoted
        if (
            quote != null &&
            (runs !== element || Unquote.escaped(quote.quote) != null ||
                quote.quote.containingFile != element.containingFile)
        ) {
            at(quote.quote, level, rename = rename, onto = onto).takeIf(quote::binds)?.let { return it }
            quote = null
        }

        return fold(runs, aliasingForms(runs, level), quote, level, rename, onto)
    }

    /**
     * [at] for the code at [runs], whose file's forms before it are [formsBefore], read where [quoted]'s `quote` is
     * written.
     */
    @RequiresReadLock
    private fun fold(
        runs: PsiElement,
        formsBefore: Sequence<Call>,
        quoted: QuotedName?,
        level: ElixirLanguageLevel,
        rename: Rename?,
        onto: Onto? = null,
    ): Scope {
        var quote = quoted
        val from = onto?.from ?: 0
        val holders = runs.parents(false).toSet()
        val quotes = holders.asSequence()
            .filterIsInstance<Call>()
            .filter { QuoteMacro.`is`(it) && isInBody(it, runs) }
            .map { it.textRange.startOffset }
            .filter { it >= from }
            .sorted()
            .toCollection(ArrayDeque())
        val implementations = holders.filterIsInstance<Call>().filter { Implementation.`is`(it) && isInBody(it, runs) }
        // Source order: an enclosing module starts after the forms written before it and before those inside it.
        val forms = (formsBefore + implementations)
            .map { it to it.textRange.startOffset }
            .filter { (_, start) -> start >= from }
            .sortedBy { (_, start) -> start }
        val quoteStart = quote?.quote?.textRange?.startOffset ?: Int.MAX_VALUE
        val start = onto?.scope ?: start(runs, level, rename)
        var table = start.table
        // The module `__MODULE__` names, `null` outside one, and whether it is read.
        var module = start.module
        var moduleRead = start.moduleRead
        var moduleKnown = start.moduleKnown
        var moduleImplementing = start.implementing
        var injected = start.injected
        var known = start.known
        var certain = start.certain
        var asValues = start.asValues
        var renamed = start.renamed
        val scope = {
            Scope(table, known, certain, module, moduleRead, moduleKnown, injected, asValues, moduleImplementing, renamed)
        }
        // Each `quote` around [runs] reads `__MODULE__` no more from where it starts, and keeps the module around it.
        val enterQuotesBefore = { offset: Int ->
            while (quotes.firstOrNull()?.let { it < offset } == true) {
                quotes.removeFirst()
                injected = module ?: injected
                module = null
                moduleRead = false
                moduleImplementing = false
            }
        }

        for ((form, offset) in forms) {
            ProgressManager.checkCanceled()

            if (quote != null && offset >= quoteStart) {
                scope().takeIf(quote::binds)?.let { return it }
                quote = null
            }
            enterQuotesBefore(offset)

            val store = aliasStore(form, level)
            val defined = if (store == AliasStore.DEFINES) defining(form, table, module, moduleRead, level) else null
            val implemented = if (form in implementations) {
                implementing(form, scope(), level)
            } else {
                null
            }
            // Read before the form's own directive, as its name is.
            val definedKnown = defined?.takeIf { form in holders }?.let { (nesting) ->
                // A nested name is the module around it and its own head, whatever the aliases ([aliasDefmodule]).
                if (nesting.alias != null) {
                    moduleKnown
                } else {
                    Alias.firstArgument(form)?.let(ElementLowering::lower)?.let { name ->
                        knows(scope(), name, null, level)
                    }
                }
            } == true
            val after = when (store) {
                AliasStore.NONE -> unchanged(table)
                AliasStore.MAY_STORE -> null
                AliasStore.DEFINES -> defined?.second
                AliasStore.STORES, AliasStore.REMOVES ->
                    (ElementLowering.lower(form) as? ElixirAst.Call)?.let { directive(it, table, level, module) }
            }

            if (after == null) {
                if (onto == null || onto.isClearedBy(form, store, level)) {
                    known = false
                    certain = emptySet()
                }
            } else {
                if (!known) certain = certainAfter(form, after, certain, level)
                if (after.keys.isNotEmpty()) {
                    renamed = renamed?.let { renamedAfter(form, defined?.first, it, table, module, level) }
                }
                table = after.table
                asValues = asValuesAfter(form, store, after, asValues)
            }
            if (form in holders) {
                moduleKnown = implemented?.second ?: definedKnown
                module = implemented?.first ?: defined?.first?.full
                moduleRead = implemented != null || defined != null
                moduleImplementing = implemented != null
                injected = null
            }
        }
        enterQuotesBefore(Int.MAX_VALUE)

        return scope()
    }

    /**
     * [renamed] after [form], which binds or unbinds a name, read through [table] in the module [enclosing], and defines
     * [defined]. It stores each module it names under the name that has once the rename is written; the renamed module's
     * own `defmodule` adds the alias its new name gives it.
     */
    @RequiresReadLock
    private fun renamedAfter(
        form: Call,
        defined: DefmoduleAlias?,
        renamed: Renamed,
        table: AliasTable,
        enclosing: String?,
        level: ElixirLanguageLevel,
    ): Renamed {
        val rename = renamed.rename
        val directives = if (defined == null) {
            val lowered = ElementLowering.lower(form) as? ElixirAst.Call ?: return renamed
            val name = lowered.arguments?.firstOrNull() ?: return renamed

            modulesNamed(name, table, level, enclosing).orEmpty().map { module ->
                val atom = ElixirAst.Literal.Atom(name.meta, rename.after(module))

                ElixirAst.Call(lowered.meta, lowered.callee, listOf(atom) + lowered.arguments.drop(1))
            }
        } else {
            // The name alone, as lowering the form lowers its body.
            val name = ElementLowering.lower(Alias.firstArgument(form) ?: return renamed)
            val after = if (defined.full == rename.old) {
                rename.new
            } else {
                aliasDefmodule(name, defined.full, enclosing?.let(rename::after)) ?: defined
            }

            listOf(definingDirective(name, after, enclosing, level))
        }

        return directives.fold(renamed) { before, directive ->
            directive(directive, before.table, level, null)
                ?.let { Renamed(rename, it.table, before.boundBy + it.keys.associateWith { form }) }
                ?: before
        }
    }

    /** The one module the `defimpl` [call] defines in [scope], as [implementations] reads it; `null` for a list of others. */
    @RequiresReadLock
    private fun implementing(call: Call, scope: Scope, level: ElixirLanguageLevel): Pair<String, Boolean>? =
        implementations(call, scope, level)?.singleOrNull()

    /**
     * The module the `defimpl` [call] defines in [scope], the scope at it, for each module its `for:` names, as
     * `Protocol.__impl__` names them, and whether each is known: its protocol and each `for:` read through the aliases
     * there, without `for:` the module around it, joined by [implementationName]; `null` where the protocol can't be
     * read, and an element `null` where its module can't be.
     */
    @RequiresReadLock
    private fun implementations(call: Call, scope: Scope, level: ElixirLanguageLevel): List<Pair<String, Boolean>?>? {
        val protocolName = Implementation.protocolNameElement(call)?.let(ElementLowering::lower) ?: return null
        val protocol = moduleOf(protocolName, scope.table, level, scope.module) ?: return null
        val protocolKnown = knows(scope, protocolName, null, level)
        val written = Implementation.forNameElement(call)?.let(ElementLowering::lower)
        // `Protocol.__impl__` defines one module for each module a list names.
        val forNames = if (written is ElixirAst.ListNode) written.elements else listOf(written)

        return forNames.map { forName ->
            val (forModule, forKnown) = when (forName) {
                null -> (scope.module ?: return@map null) to scope.moduleKnown
                else -> (moduleOf(forName, scope.table, level, scope.module) ?: return@map null) to
                    knows(scope, forName, null, level)
            }

            implementationName(level, protocol, forModule)?.let { it to (forKnown && protocolKnown) }
        }
    }

    /**
     * [asValues] after [form] gives [after]: each name it binds or unbinds loses the `as:` that bound it, and an `alias`
     * or `require` that aliases a name with `as:` binds it to that `as:`'s value.
     */
    @RequiresReadLock
    private fun asValuesAfter(
        form: Call,
        store: AliasStore,
        after: AliasStored.Stored,
        asValues: Map<String, PsiElement>,
    ): Map<String, PsiElement> {
        if (after.keys.isEmpty()) return asValues

        val asValue = if (store == AliasStore.STORES && after.aliased) Alias.asValue(form) else null

        return asValues - after.keys + after.keys.mapNotNull { key -> asValue?.let { key to it } }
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
     * The module the `defmodule` or `defprotocol` [call] defines inside the module [enclosing], as [aliasDefmodule] nests
     * it, and what the directive it expands where it is written does to [table]; `null` where its name can't be read. A
     * name through `__MODULE__` is read as [enclosing], as [moduleOf] reads it. Where the module around it isn't [read],
     * only a name `alias_defmodule` doesn't nest ([defmoduleAliasHead]), `Elixir.`-rooted or an atom, is read.
     */
    private fun defining(
        call: Call,
        table: AliasTable,
        enclosing: String?,
        read: Boolean,
        level: ElixirLanguageLevel,
    ): Pair<DefmoduleAlias, AliasStored.Stored>? {
        val name = ElementLowering.lower(Alias.firstArgument(call) ?: return null)
        if (!read && defmoduleAliasHead(name) != null) return null
        val expanded = moduleOf(name, table, level, enclosing) ?: return null
        val defined = aliasDefmodule(name, expanded, enclosing) ?: return null

        return directive(definingDirective(name, defined, enclosing, level), table, level, enclosing)
            ?.let { defined to it }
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
