package org.elixir_lang.expander

import com.intellij.openapi.util.Key
import com.intellij.openapi.util.Ref
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.stubs.StubBuildCachedValuesManager
import com.intellij.psi.stubs.StubBuildCachedValuesManager.StubBuildCachedValue
import com.intellij.psi.util.CachedValue
import com.intellij.psi.util.CachedValueProvider
import com.intellij.psi.util.CachedValuesManager
import com.intellij.psi.util.parents
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.Module
import org.elixir_lang.language_level.ElixirLanguageFeature
import org.elixir_lang.language_level.ElixirLanguageFeature.DBG_MACRO
import org.elixir_lang.language_level.ElixirLanguageFeature.IS_NON_STRUCT_MAP_GUARD
import org.elixir_lang.language_level.ElixirLanguageFeature.NIL_SAFE_GET_IN
import org.elixir_lang.language_level.ElixirLanguageFeature.NULLARY_RANGE
import org.elixir_lang.language_level.ElixirLanguageFeature.STEP_OPERATOR
import org.elixir_lang.language_level.ElixirLanguageFeature.TAP_AND_THEN_MACROS
import org.elixir_lang.language_level.ElixirLanguageLevel
import org.elixir_lang.lowering.ElementLowering
import org.elixir_lang.lowering.ElixirAst
import org.elixir_lang.psi.Branches
import org.elixir_lang.psi.CallDefinitionClause
import org.elixir_lang.psi.ElixirEex
import org.elixir_lang.psi.ElixirStabBody
import org.elixir_lang.psi.Module as DefModule
import org.elixir_lang.psi.QuoteMacro
import org.elixir_lang.psi.Unquote
import org.elixir_lang.psi.__module__.isInBody
import org.elixir_lang.psi.call.Call
import org.elixir_lang.psi.call.StubBased
import org.elixir_lang.psi.call.SyntacticCall
import org.elixir_lang.psi.call.name.Function.IMPORT
import org.elixir_lang.psi.call.name.Function.REQUIRE
import org.elixir_lang.psi.call.name.Function.USE
import org.elixir_lang.psi.call.qualification.Qualified
import org.elixir_lang.psi.contextTracker
import org.elixir_lang.psi.impl.call.blockKeywordPairs
import org.elixir_lang.psi.impl.call.keywordArgument
import org.elixir_lang.psi.impl.declarations.UseScopeImpl.runsInOwnScope
import org.elixir_lang.psi.impl.siblingExpressions
import org.elixir_lang.psi.qualification.Unqualified
import java.util.concurrent.ConcurrentHashMap

/** What a call does to the aliases of the scope around it. */
enum class AliasStore {
    /**
     * The call stores an alias, as an `alias` or a `require` with `as:` does, or may: its module is read through the
     * aliases before it, or Elixir raises on it.
     */
    STORES,

    /**
     * The call removes the alias keyed by its module: an `alias` of a module to its own name, or before 1.16 a `require`
     * without `as:` or an `import`, where `expand_alias/5` stores the module under its own name.
     */
    REMOVES,

    /** The call stores the alias of its name's first segment: a `defmodule` or a `defprotocol`. */
    DEFINES,

    /** The call may store an alias, as a `use` may: what it stores is not read. */
    MAY_STORE,

    /** The call stores no alias in the scope around it. */
    NONE
}

/**
 * What [call], a statement in a scope, does to the aliases of that scope, as Elixir reads it from what the call resolves to
 * at [level]. It reads the statements written before [call] in the scopes that hold it, and no expander state.
 *
 * - An `alias`, `require` or `import` does what [directiveStore] says.
 * - A call to a macro of `Kernel.SpecialForms`, or of a module [Env.defaultRequires] holds, at an arity it is defined at
 *   does what [macroStore] says, a call with no qualifier reaching those of `Kernel.SpecialForms` and `Kernel`.
 * - Of those that store none or define, a `Kernel` macro called with no qualifier may store one after an
 *   `import Kernel` with `only:` or `except:` written before it in scope, which may bring another module's macro of
 *   its name in its place, and one that stores none also after a `use`. An `import` of another module alone doesn't, as
 *   the call would be ambiguous, and no `import` brings a special form.
 * - A call with no qualifier to anything else, a macro's name at an arity it isn't defined at included, stores none,
 *   unless a `use` or an `import` is written before it in scope, which may bring a macro of that name; then it may
 *   store one.
 * - A call to any other module is a function call and stores none, unless a `require`, `import` or `use` written before
 *   it names that module, when it may store one.
 * - A call these say stores none may store one where a call in its arguments that Elixir expands where it is written,
 *   as [argumentsStore] reads them, reaches a macro that stores one.
 *
 * Each call's answer is kept as [cached] says, so a call is read once however many calls after it read it.
 */
@RequiresReadLock
fun aliasStore(call: Call, level: ElixirLanguageLevel): AliasStore = aliasStore(call, ModuleNames(level))

/** [aliasStore], the module names it depends on read as [names] reads them. */
@RequiresReadLock
internal fun aliasStore(call: Call, names: ModuleNames): AliasStore =
    names.cached(call, ALIAS_STORES) {
        calleeStore(call, names).let { store ->
            if (store == AliasStore.NONE && argumentsStore(call, names)) {
                AliasStore.MAY_STORE
            } else {
                store
            }
        }
    }

/**
 * How the module names written in a file are read, at [level]: by [read], each once, or where that is `null` through the
 * aliases in scope at each, as [LexicalAliases.named] reads them.
 */
internal class ModuleNames(val level: ElixirLanguageLevel, private val read: ((PsiElement) -> LexicalAliases.Named?)? = null) {
    private val readings = ConcurrentHashMap<PsiElement, Ref<LexicalAliases.Named?>>()

    @RequiresReadLock
    fun named(name: PsiElement): LexicalAliases.Named? =
        if (read == null) LexicalAliases.named(name, level) else readings.getOrPut(name) { Ref.create(read(name)) }.get()

    /** [compute], kept under [cache] as [cached] says, but never where [read] reads the names: [cache] has one answer a level. */
    @RequiresReadLock
    fun <T : Any> cached(element: PsiElement, cache: LevelCache<T>, compute: () -> T): T =
        if (read == null) cached(element, cache, level, compute) else compute()
}

private val ALIAS_STORES = LevelCache<AliasStore>("org.elixir_lang.expander.aliasStore")

/**
 * The keys an answer for each language level is [cached] with an element under: [building] while stubs build, else
 * [held].
 */
internal class LevelCache<T : Any>(name: String) {
    val held = Key.create<CachedValue<ConcurrentHashMap<ElixirLanguageLevel, T>>>(name)
    val building = Key.create<StubBuildCachedValue<ConcurrentHashMap<ElixirLanguageLevel, T>>>("$name.stub.building")
}

/**
 * What [compute] gives for [element] at [level], kept with [element] under [cache] until the PSI changes, or in a
 * template file until the module that compiles it may have, or, while stubs build, which reads a stub-building file's
 * aliases, for that build.
 */
@RequiresReadLock
internal fun <T : Any> cached(
    element: PsiElement,
    cache: LevelCache<T>,
    level: ElixirLanguageLevel,
    compute: () -> T,
): T =
    if (StubBuildCachedValuesManager.isBuildingStubs) {
        StubBuildCachedValuesManager.getCachedValueIfBuildingStubs(element, cache.building, Unit) { ConcurrentHashMap() }
    } else {
        CachedValuesManager.getCachedValue(element, cache.held) {
            CachedValueProvider.Result.create(ConcurrentHashMap<ElixirLanguageLevel, T>(), contextTracker(element))
        }
    }.getOrPut(level, compute)

/** What [call] does to the aliases of its scope, read from what it calls alone. */
@RequiresReadLock
private fun calleeStore(call: Call, names: ModuleNames): AliasStore {
    val modules = macroModules(call, names) ?: return AliasStore.MAY_STORE

    if (callsAFunction(call, names)) return AliasStore.NONE
    if (call is Qualified && modules.isEmpty()) return AliasStore.MAY_STORE

    val (module, store) = reached(call, modules, names) ?: return unlisted(call, names)
    val byMacro = macroAliasStore(call, store, names) ?: return unlisted(call, names)

    return if (
        byMacro != AliasStore.MAY_STORE &&
        call is Unqualified &&
        module == KERNEL &&
        kernelShadowedBefore(call, names, byUse = byMacro != AliasStore.DEFINES)
    ) {
        AliasStore.MAY_STORE
    } else {
        byMacro
    }
}

/**
 * What [call], which reaches a macro [macroStore] says does [store], does by that alone: `null` for a `defmodule` or
 * `defprotocol` that isn't a defining clause.
 */
@RequiresReadLock
private fun macroAliasStore(call: Call, store: MacroStore, names: ModuleNames): AliasStore? =
    when (store) {
        MacroStore.STORES -> directiveStore(call, names.level)
        MacroStore.DEFINES -> if (isDefinition(call)) AliasStore.DEFINES else null
        MacroStore.MAY_STORE -> AliasStore.MAY_STORE
        MacroStore.NONE -> AliasStore.NONE
    }

/**
 * Whether a call of [call]'s [expandedArguments] reaches a macro that stores an alias, or may, as [reached] and
 * [macroAliasStore] read it. A macro an `import` or `use` may bring isn't read there.
 */
@RequiresReadLock
private fun argumentsStore(call: Call, names: ModuleNames): Boolean =
    expandedArguments(call, names).any { argument ->
        reached(argument, names)?.let { (_, store) -> macroAliasStore(argument, store, names) }
            .let { it != null && it != AliasStore.NONE }
    }

/**
 * Each call in [call]'s arguments, and in theirs, that Elixir expands where [call] is written: none in what
 * [exposedCalls] leaves out of [call], nor in its [macroCode] but what a `quote` unquotes there ([unquotedCalls]).
 */
@RequiresReadLock
private fun expandedArguments(call: Call, names: ModuleNames): Sequence<Call> {
    val code = macroCode(call, names)

    return (exposedCalls(call, code) + unquotedCalls(call, code))
        .flatMap { sequenceOf(it) + expandedArguments(it, names) }
}

/**
 * The calls of what [call], where it is a `quote` whose [code] is known, unquotes ([Unquote.unquotedArguments]), which
 * Elixir expands where the `quote` is written.
 */
@RequiresReadLock
private fun unquotedCalls(call: Call, code: List<PsiElement>): Sequence<Call> =
    if (code.isNotEmpty() && QuoteMacro.`is`(call)) {
        Unquote.unquotedArguments(call).flatMap { exposed(it, emptyList()) }
    } else {
        emptySequence()
    }

/**
 * What [call] is given as code where it is written: its [code] where it reaches a macro of a module it knows,
 * else nothing, so the calls in the code of a call whose modules aren't known count as expanded where it is.
 */
@RequiresReadLock
internal fun macroCode(call: Call, names: ModuleNames): List<PsiElement> =
    if (reached(call, names)?.first != null) code(call) else emptyList()

/**
 * Whether [call], reaching a macro of the modules [macroModules] gives it at [level] where it reaches one, is known to
 * call a function: it has a qualifier, and reaches none, to a module that isn't [Env.defaultRequires]'s only where no
 * `require`, `import` or `use` written before it names that module; `false` where [macroModules] gives none. A call
 * with no qualifier may reach a macro its own module defines, or one an `import` brings. Each call's is kept as
 * [cached] says.
 */
@RequiresReadLock
internal fun callsAFunction(call: Call, level: ElixirLanguageLevel): Boolean = callsAFunction(call, ModuleNames(level))

@RequiresReadLock
private fun callsAFunction(call: Call, names: ModuleNames): Boolean =
    call is Qualified &&
        names.cached(call, CALLS_A_FUNCTION) {
            macroModules(call, names)?.let { modules ->
                if (modules.isEmpty()) !isNamedBefore(call, names) else reached(call, modules, names) == null
            } == true
        }

private val CALLS_A_FUNCTION = LevelCache<Boolean>("org.elixir_lang.expander.callsAFunction")

/** The code a macro [call] is given: its `do` block, or its [blockKeywordPairs]. */
private fun code(call: Call): List<PsiElement> = call.doBlock?.let { listOf(it) } ?: call.blockKeywordPairs()

/**
 * The outermost calls under [element] that Elixir expands where [element] is written: none in [code], nor in an
 * element that [runsInOwnScope].
 */
private fun exposedCalls(element: PsiElement, code: List<PsiElement>): Sequence<Call> =
    if (runsInOwnScope(element)) {
        emptySequence()
    } else {
        element.children.asSequence().flatMap { exposed(it, code) }
    }

private fun exposed(element: PsiElement, code: List<PsiElement>): Sequence<Call> =
    when (element) {
        in code -> emptySequence()
        is Call -> sequenceOf(element)
        else -> exposedCalls(element, code)
    }

/**
 * What the `alias`, `require` or `import` [call] does, read through [storedBy] from no aliases where that doesn't depend
 * on the aliases before it: a `require` or `import` without `as:`, and one of a module rooted at `Elixir.`, or an atom.
 * A `require` or `import` without `as:` of a module [storedBy] can't read, but which may name one as it expands, does
 * what [storedWithoutAs] says. Anywhere else, and where neither reads anything, it stores, the reading that hides no name.
 */
@RequiresReadLock
private fun directiveStore(call: Call, level: ElixirLanguageLevel): AliasStore {
    val directive = call.functionName()?.let(Directive::of) ?: return AliasStore.STORES
    val arguments = (ElementLowering.lower(call) as? ElixirAst.Call)?.arguments ?: return AliasStore.STORES
    val ref = arguments.firstOrNull() ?: return AliasStore.STORES
    val opts = arguments.getOrNull(1)
    val stored = when {
        directive != Directive.ALIAS && !hasAs(opts) ->
            storedBy(directive, arguments, AliasTable.EMPTY, level)
                ?: storedWithoutAs(directive, opts, level)?.takeIf { mayNameAModule(ref) }
        isRooted(ref) -> storedBy(directive, arguments, AliasTable.EMPTY, level)
        else -> return AliasStore.STORES
    }

    return when (stored) {
        is AliasStored.Stored -> if (stored.aliased) AliasStore.STORES else AliasStore.REMOVES
        AliasStored.Untouched -> AliasStore.NONE
        is AliasStored.Error, null -> AliasStore.STORES
    }
}

/**
 * Whether [ref] may name a module as it expands: an alias, a call or a variable. Elixir raises on any other ref of a
 * `require` or `import` (`expected_compile_time_module`).
 */
private fun mayNameAModule(ref: ElixirAst): Boolean = ref is ElixirAst.Alias || ref is ElixirAst.Call

/** Whether [ref] names its module whatever the aliases: an atom, or an alias whose head is `Elixir`. */
internal fun isRooted(ref: ElixirAst): Boolean =
    ref is ElixirAst.Literal.Atom || (ref is ElixirAst.Alias && ref.atomNames()?.first() == "Elixir")

/**
 * The modules of `Kernel.SpecialForms` and those [Env.defaultRequires] holds whose macros [call] may reach:
 * none for a call to any other module; `null` where its [qualifierModule] isn't known. A call's [qualifierModule] is
 * read only for a name one of them defines a macro of.
 */
@RequiresReadLock
private fun macroModules(call: Call, names: ModuleNames): List<String>? =
    if (call is Qualified) {
        // The name first: no alias makes a call of any other name reach a macro.
        val module =
            if (call.functionName() in MACRO_NAMES) qualifierModule(call, names) ?: return null else written(call)

        requiredModules(module, names.level)
    } else {
        UNQUALIFIED_MODULES
    }

/** [module], where its macros are reached through it without a `require`. */
private fun requiredModules(module: String?, level: ElixirLanguageLevel): List<String> =
    listOfNotNull(module.takeIf { it in Env.defaultRequires(level) })

/**
 * The module [call]'s qualifier names: an alias or an atom as [names] reads it, and any other as it is [written]; `null`
 * where the aliases it is read through aren't known.
 */
@RequiresReadLock
private fun qualifierModule(call: Qualified, names: ModuleNames): String? =
    when (val named = names.named(call.qualifier())) {
        null -> written(call)
        else -> named.module.takeIf { named.known }
    }

/** The module [call]'s qualifier names as written, as [Call.resolvedModuleName] reads it, through no alias. */
@RequiresReadLock
private fun written(call: Qualified): String = call.resolvedModuleName().let { Module.atom(it) ?: it }

/**
 * The module of [modules] whose macro [call] reaches, and what [macroStore] says it does; `null` where it reaches none, as
 * `unquote(f)(b)`, which calls what `f` names.
 */
@RequiresReadLock
private fun reached(call: Call, modules: List<String>, names: ModuleNames): Pair<String, MacroStore>? {
    val name = call.functionName() ?: return null
    // Asking a call with a stub for its argument lists would load its file.
    if ((call as? StubBased<*>)?.stub == null && call.secondaryArguments() != null) return null

    return reached(modules, name, call.resolvedFinalArity(), names.level)
}

/** The first module of [modules] that defines a macro [name]/[arity], and what [macroStore] says it does. */
private fun reached(modules: List<String>, name: String, arity: Int, level: ElixirLanguageLevel): Pair<String, MacroStore>? =
    modules.firstNotNullOfOrNull { module -> macroStore(module, name, arity, level)?.let { module to it } }

/**
 * [reached] over the modules [macroModules] gives for [call]; `null` where it reaches none. Where those modules aren't
 * known, a call of a macro's name may reach one that stores any alias: [MacroStore.MAY_STORE], under no module.
 */
@RequiresReadLock
private fun reached(call: Call, names: ModuleNames): Pair<String?, MacroStore>? =
    // The name first: reading a qualified call's module quotes its qualifier.
    if (call.functionName() in MACRO_NAMES) {
        when (val modules = macroModules(call, names)) {
            null -> null to MacroStore.MAY_STORE
            else -> reached(call, modules, names)
        }
    } else {
        null
    }

/** Whether [call], which reaches a macro that [MacroStore.DEFINES], is a defining clause: [AliasStore.DEFINES]. */
@RequiresReadLock
private fun isDefinition(call: Call): Boolean = DefModule.isDefiningClause(SyntacticCall.of(call))

/** Whether [call] reaches the macro of a directive, `import`, `require` or `use`, as [aliasStore] reads it. */
@RequiresReadLock
private fun reachesDirective(call: Call, names: ModuleNames): Boolean =
    isDirectiveName(call.functionName()) && reached(call, names) != null

/** Whether [name] is that of a directive [reachesDirective] reads, whatever a call of it reaches. */
internal fun isDirectiveName(name: String?): Boolean = name in DIRECTIVES

private val DIRECTIVES = setOf(IMPORT, REQUIRE, USE)

/** The directives that may bring a macro a call with no qualifier reaches. */
private val IMPORTING = setOf(IMPORT, USE)

/** Whether [call] reaches `import` or `use`, which may bring in functions and macros. */
@RequiresReadLock
internal fun importsNames(call: Call, names: ModuleNames): Boolean =
    call.functionName() in IMPORTING && reachesDirective(call, names)

/** Whether [call] reaches `use`, or holds a call that does in the arguments Elixir expands where [call] is written. */
@RequiresReadLock
internal fun holdsUse(call: Call, names: ModuleNames): Boolean =
    call.functionName() == USE && reachesDirective(call, names) ||
        directivesInArguments(call, names).any { it.functionName() == USE }

/** The calls among [call]'s [expandedArguments] that [reachesDirective]. Each call's are kept as [cached] says. */
@RequiresReadLock
private fun directivesInArguments(call: Call, names: ModuleNames): List<Call> =
    names.cached(call, DIRECTIVES_IN_ARGUMENTS) {
        expandedArguments(call, names).filter { reachesDirective(it, names) }.toList()
    }

private val DIRECTIVES_IN_ARGUMENTS = LevelCache<List<Call>>("org.elixir_lang.expander.directivesInArguments")

/** What [call], which reaches no macro [macroStore] holds, stores. */
@RequiresReadLock
private fun unlisted(call: Call, names: ModuleNames): AliasStore =
    if (call is Unqualified && mayImportSince(0, call, names)) {
        AliasStore.MAY_STORE
    } else {
        AliasStore.NONE
    }

/**
 * Whether an `import Kernel` with `only:` or `except:` is written before [call] in scope, or, where [byUse], a `use`,
 * which may import `Kernel` without one of its macros and another module's in its place.
 */
@RequiresReadLock
private fun kernelShadowedBefore(call: Call, names: ModuleNames, byUse: Boolean): Boolean =
    directivesBefore(call, names).any { directive ->
        when (directive.functionName()) {
            USE -> byUse
            IMPORT ->
                (directive.keywordArgument("only") != null || directive.keywordArgument("except") != null) &&
                    mayName(directive, Module.partial(KERNEL), names)
            else -> false
        }
    }

/**
 * Whether a `require`, `import` or `use` written before [call] in scope may name [call]'s module, as [mayName] reads it.
 * [call]'s module is its [qualifierModule], or, where that isn't known, the qualifier as written, as [macroModules]
 * reads a call of a name no default require has a macro of.
 */
@RequiresReadLock
private fun isNamedBefore(call: Qualified, names: ModuleNames): Boolean {
    val module by lazy(LazyThreadSafetyMode.NONE) { Module.partial(qualifierModule(call, names) ?: written(call)) }

    return directivesBefore(call, names).any { mayName(it, module, names) }
}

/**
 * Whether [directive] may name [module], or one of its group's members may, each read as [names] reads it. A
 * module name that can't be read, or whose aliases aren't known, may be any, as may a directive whose module names can't
 * be read.
 */
@RequiresReadLock
private fun mayName(directive: Call, module: String, names: ModuleNames): Boolean =
    LexicalAliases.namesModule(directive, names::named) { Module.partial(it) == module } != false

/**
 * The calls written before [element] in the scopes that hold it, below [until] or else its file, the nearest first:
 * each one that is a call, and the [exposedCalls] of a statement that isn't, such as a list, whose elements Elixir
 * expands where it is written, or a template's tag. Another branch of an `if` or `case`, or a function's head, is no
 * statement.
 */
internal fun earlierInScope(element: PsiElement, until: PsiElement? = null): Sequence<Call> =
    scopes(element, withSelf = true, until)
        .flatMap { it.siblingExpressions(forward = false, withSelf = false) }
        .flatMap(::callsOf)

/** [written], where it is a call, or the [exposedCalls] of a statement that isn't, as [earlierInScope] reads them. */
private fun callsOf(written: PsiElement): Sequence<Call> =
    when {
        written is Call && CallDefinitionClause.isWrittenHead(SyntacticCall.of(written)) -> emptySequence()
        written is Call -> sequenceOf(written)
        written.parent.let { it is PsiFile || it is ElixirStabBody || it is ElixirEex } -> exposedCalls(written, emptyList())
        else -> emptySequence()
    }

/**
 * The calls that [reachesDirective] among those [earlierInScope] than [element] and their [expandedArguments]: they reach
 * [element], as `required = require Foo` requires `Foo` for what follows it. The calls [earlierInScope] come first, so a
 * directive written as a statement is found before any statement's arguments are walked.
 */
@RequiresReadLock
private fun directivesBefore(element: PsiElement, names: ModuleNames): Sequence<Call> =
    earlierInScope(element).filter { reachesDirective(it, names) } +
        earlierInScope(element).flatMap { directivesInArguments(it, names) }

/** Whether an `import` or `use` that reaches [element], written at [from] or after it, may bring in functions and macros. */
@RequiresReadLock
internal fun mayImportSince(from: Int, element: PsiElement, names: ModuleNames): Boolean =
    directivesBefore(element, names).any { it.functionName() in IMPORTING && it.textRange.startOffset >= from }

/**
 * The calls, below [until] or else its file, whose aliases reach [element]: [enclosingDefinitions], then the calls
 * [earlierInScope].
 */
@RequiresReadLock
internal fun aliasingForms(element: PsiElement, level: ElixirLanguageLevel, until: PsiElement? = null): Sequence<Call> =
    enclosingDefinitions(element, level, until) + earlierInScope(element, until)

/** The calls, in their file, whose aliases reach code written after the last statement of [modular]'s [body]. */
@RequiresReadLock
internal fun aliasingFormsAtEnd(modular: Call, body: PsiElement, level: ElixirLanguageLevel): Sequence<Call> =
    aliasingForms(body, level) + Branches(modular).primaryChildExpressions.flatMap(::callsOf)

/**
 * The calls whose body holds [element], below [until] or else its file, that store an alias where they are written, as
 * [aliasStore] says at [level]: the `defmodule` and `defprotocol` calls, and one through a qualifier whose module isn't
 * known, which may be either, the nearest first. Elixir expands a call's qualifier and its other arguments, such as a
 * `defmodule`'s name, where the call is written, so the call's alias doesn't reach them. An `alias` or `require` holding
 * [element] stores nothing [element] reads.
 */
@RequiresReadLock
private fun enclosingDefinitions(element: PsiElement, level: ElixirLanguageLevel, until: PsiElement?): Sequence<Call> =
    scopes(element, withSelf = false, until)
        .filterIsInstance<Call>()
        .filter { call ->
            isInBody(call, element) &&
                isDefinition(call) &&
                reached(call, ModuleNames(level))?.let { (module, store) -> store == MacroStore.DEFINES || module == null } == true
        }

/** The elements holding [element], and it [withSelf], below [until] or else its file. */
private fun scopes(element: PsiElement, withSelf: Boolean, until: PsiElement?): Sequence<PsiElement> =
    element.parents(withSelf).takeWhile { it !is PsiFile && it !== until }

/** What a call to a macro does to the aliases of the scope around it. */
internal enum class MacroStore {
    /** It goes through the store rule, [storeAlias], as `alias`, `require` and `import` do. */
    STORES,

    /** It stores the alias of its name's first segment, as `defmodule/2` and `defprotocol/2` do. */
    DEFINES,

    /** It may store any alias, as `use` may. */
    MAY_STORE,

    /**
     * It stores none around it: a form that opens a scope of its own, `defimpl`, whose module's name is computed, and
     * any macro that only reads or builds code.
     */
    NONE,
}

internal const val SPECIAL_FORMS = "Elixir.Kernel.SpecialForms"

/** The modules a call with no qualifier reaches a function or macro of without an `import`. */
internal val UNQUALIFIED_MODULES = listOf(SPECIAL_FORMS, KERNEL)

/**
 * What a call of [module]'s macro [name]/[arity] does, the one place a macro is classified as storing an alias or not;
 * `null` where [module] defines no such macro. A special form takes the arities [specialFormArity] gives at [level], and
 * a macro of a module [Env.defaultRequires] may hold those [MACROS] gives, from the level that adds it where [ADDED]
 * names one.
 */
internal fun macroStore(module: String, name: String, arity: Int, level: ElixirLanguageLevel): MacroStore? =
    if (module == SPECIAL_FORMS) {
        SPECIAL_FORM_STORES[name]?.takeIf { specialForm(name, arity, level) }
    } else {
        MACROS[module]?.get(name)
            ?.takeIf { arity in it.arities && ADDED[module]?.get(name to arity)?.isSufficient(level) != false }
            ?.store
    }

/** [macroStore] of the macro that [node], or the call a pipe makes of it, reaches in [env]; `null` where it reaches none. */
internal fun macroStore(node: ElixirAst, env: Env, level: ElixirLanguageLevel): MacroStore? {
    val call = pipedCall(node, level) ?: node as? ElixirAst.Call ?: return null
    val arity = call.arguments?.size ?: return null
    val dot = dotArguments(call.callee)
    val name = (if (dot == null) call.callee else dot.getOrNull(1)) as? ElixirAst.Literal.Atom ?: return null
    val modules = if (dot == null) {
        UNQUALIFIED_MODULES
    } else {
        requiredModules(moduleOf(dot[0], env.aliasTable, level, env.module), level)
    }

    return reached(modules, name.name, arity, level)?.second
}

/** What a call of a macro does, and the arities its module defines it at on some supported level. */
private class Macro(val store: MacroStore, vararg arities: Int) {
    val arities: Set<Int> = arities.toSet()
}

/** The special forms, by name. */
private val SPECIAL_FORM_STORES: Map<String, MacroStore> =
    listOf("alias", "require", "import").associateWith { MacroStore.STORES } +
        listOf(
            "%", "%{}", "&", ".", "::", "<<>>", "=", "^", "{}", "__aliases__", "__block__", "__CALLER__", "__cursor__",
            "__DIR__", "__ENV__", "__MODULE__", "__STACKTRACE__", "case", "cond", "fn", "for", "quote",
            "receive", "super", "try", "unquote", "unquote_splicing", "with",
        ).associateWith { MacroStore.NONE }

/** The macros of each module [Env.defaultRequires] may hold on a supported level, by module and name. */
private val MACROS: Map<String, Map<String, Macro>> =
    mapOf(
        KERNEL to
            mapOf(
                "defmodule" to Macro(MacroStore.DEFINES, 2),
                "defprotocol" to Macro(MacroStore.DEFINES, 2),
                "use" to Macro(MacroStore.MAY_STORE, 1, 2),
            ) +
            none(
                0 to listOf("binding", "dbg", ".."),
                1 to listOf(
                    "!", "@", "alias!", "binding", "dbg", "def", "defexception", "defguard", "defguardp", "defmacro",
                    "defmacrop", "defoverridable", "defp", "defstruct", "get_in", "is_exception", "is_nil",
                    "is_non_struct_map", "is_struct", "pop_in", "raise", "to_char_list", "to_charlist", "to_string",
                    "var!",
                ),
                2 to listOf(
                    "&&", "..", "<>", "|>", "||", "and", "dbg", "def", "defdelegate", "defimpl", "defmacro", "defmacrop",
                    "defp", "destructure", "get_and_update_in", "if", "in", "is_exception", "is_struct", "match?", "or",
                    "put_in", "raise", "reraise", "sigil_c", "sigil_C", "sigil_D", "sigil_N", "sigil_r", "sigil_R",
                    "sigil_s", "sigil_S", "sigil_T", "sigil_U", "sigil_w", "sigil_W", "tap", "then", "unless",
                    "update_in", "var!",
                ),
                3 to listOf("..//", "defimpl", "reraise"),
            ),
        APPLICATION to none(1 to listOf("__using__"), 2 to listOf("compile_env", "compile_env!"), 3 to listOf("compile_env")),
    )

/** The [MACROS] a supported level may lack, by module, then name and arity, with the feature that adds each. */
private val ADDED: Map<String, Map<Pair<String, Int>, ElixirLanguageFeature>> =
    mapOf(
        KERNEL to
            mapOf(
                (".." to 0) to NULLARY_RANGE,
                ("..//" to 3) to STEP_OPERATOR,
                ("dbg" to 0) to DBG_MACRO,
                ("dbg" to 1) to DBG_MACRO,
                ("dbg" to 2) to DBG_MACRO,
                ("get_in" to 1) to NIL_SAFE_GET_IN,
                ("is_non_struct_map" to 1) to IS_NON_STRUCT_MAP_GUARD,
                ("tap" to 2) to TAP_AND_THEN_MACROS,
                ("then" to 2) to TAP_AND_THEN_MACROS,
            ),
    )

/** The names [macroStore] classifies at some module and arity. */
private val MACRO_NAMES: Set<String> = SPECIAL_FORM_STORES.keys + MACROS.values.flatMap { it.keys }

/** Whether [name] is that of a macro [macroStore] says stores an alias, or may, whatever a call of it reaches. */
internal fun isStoringName(name: String?): Boolean = name in STORING_NAMES

private val STORING_NAMES: Set<String> =
    SPECIAL_FORM_STORES.filterValues { it != MacroStore.NONE }.keys +
        MACROS.values.flatMap { macros -> macros.filterValues { it.store != MacroStore.NONE }.keys }

/** The macros that store no alias, from each arity to the names defined at it. */
private fun none(vararg byArity: Pair<Int, List<String>>): Map<String, Macro> =
    byArity
        .flatMap { (arity, names) -> names.map { it to arity } }
        .groupBy({ it.first }, { it.second })
        .mapValues { (_, arities) -> Macro(MacroStore.NONE, *arities.toIntArray()) }
