package org.elixir_lang.mix

import com.ericsson.otp.erlang.OtpErlangAtom
import com.ericsson.otp.erlang.OtpErlangBinary
import com.ericsson.otp.erlang.OtpErlangLong
import com.ericsson.otp.erlang.OtpErlangObject
import com.ericsson.otp.erlang.OtpErlangTuple
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.progress.ProgressManager
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.ResolveState
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.psi.util.descendants
import com.intellij.psi.util.parents
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.Macro
import org.elixir_lang.NameArity
import org.elixir_lang.expander.specialForm
import org.elixir_lang.language_level.ElixirLanguageLevel
import org.elixir_lang.language_level.ElixirLanguageLevelResolver
import org.elixir_lang.lowering.AtomName
import org.elixir_lang.package_manager.DepGatherer
import org.elixir_lang.psi.*
import org.elixir_lang.psi.CallDefinitionClause.capabilities
import org.elixir_lang.psi.CallDefinitionClause.modularChildCalls
import org.elixir_lang.psi.CallDefinitionClause.nameArityInterval
import org.elixir_lang.psi.call.Call
import org.elixir_lang.psi.call.name.Function.FOR
import org.elixir_lang.psi.call.name.Function.WITH
import org.elixir_lang.psi.call.qualification.Qualified
import org.elixir_lang.psi.impl.call.body
import org.elixir_lang.psi.impl.call.finalArguments
import org.elixir_lang.psi.impl.declarations.UseScopeImpl.bodyIsOwnScope
import org.elixir_lang.psi.impl.declarations.UseScopeImpl.runsInOwnScope
import org.elixir_lang.psi.impl.elements
import org.elixir_lang.psi.impl.keywordAtom
import org.elixir_lang.psi.impl.selfOrEnclosingMacroCall
import org.elixir_lang.psi.impl.stripAccessExpressionAndParentheses
import org.elixir_lang.psi.operation.InMatch
import org.elixir_lang.psi.operation.Infix
import org.elixir_lang.psi.operation.Match
import org.elixir_lang.psi.operation.When
import org.elixir_lang.psi.scope.variable.BindingPattern
import org.elixir_lang.structure_view.element.CallDefinitionHead

/**
 * @param isDependency whether the `mix.exs` being visited belongs to a dependency; see [Dep.from].
 */
class DepGatherer(private val isDependency: Boolean = false) : DepGatherer() {
    /**
     * `Mix.Project.deps_path/1` reads `:deps_path` and expands it, and `Mix.Dep.in_dependency`
     * pushes the result down to every dependency already absolute, so there is one `deps` directory
     * per project tree and the top-level project owns it. `mix new --umbrella` therefore writes
     * `deps_path: "../../deps"` into each app. Taken verbatim here; the caller resolves it.
     */
    override var depsPath: String? = null
        private set

    override fun visitFile(file: PsiFile) {
        // Caller (Resolution.packagePsiFileToDepSet) already holds a read lock via runReadAction { ... }.
        // A nested runReadAction here is redundant. Protect from inadvertent calls with
        // assertion.
        assert(ApplicationManager.getApplication().isReadAccessAllowed) {
            "DepGatherer.visitFile must be called under a read lock"
        }
        if (file is ElixirFile) gather(file)
    }

    @RequiresReadLock
    private fun gather(mixExs: ElixirFile) {
        val written = ProjectKeywords.keyword(mixExs, "deps_path", ProjectKeywords.Reading.Absent) { value ->
            ProjectKeywords.literalText(value)?.let { ProjectKeywords.Reading.Written(it) }
        }
        when (written) {
            is ProjectKeywords.Reading.Written -> depsPath = written.value
            ProjectKeywords.Reading.Absent, ProjectKeywords.Reading.Unknown, is ProjectKeywords.Reading.Ambiguous -> Unit
        }

        // Each list `project/0` may return names its own `deps:`, and the watcher fetches what any of them declares.
        ProjectKeywords.keyword(mixExs, "deps", ProjectKeywords.Reading.Absent) { value -> depsTuples(value)?.let { ProjectKeywords.Reading.Written(it) } }
            .candidates
            .filterIsInstance<ProjectKeywords.Reading.Written<List<ElixirTuple?>>>()
            .forEach { (tuples) ->
                ProgressManager.checkCanceled()
                tuples.filterNotNull().mapNotNullTo(depSet) { Dep.from(it, isDependency) }
            }
    }

    companion object {
        /**
         * The names of the dependencies [mixExs] declares, read from its source alone, as an index must: each tuple an
         * element of the list `deps:` calls for may be ([tuples]) has a first atom, the app Mix loads whatever its
         * requirement or options say. [ProjectKeywords.Reading.Unknown] where any part of that can't be read: a `deps:`
         * that isn't a call of a function its module defines, a definer that may return something other than a list, or
         * an element that may be something other than a tuple whose first element is a literal atom. A `mix.exs` with no
         * `deps:` declares none. A definer declares each list it may return; each list `project/0` may return is a reading
         * of its own.
         */
        @RequiresReadLock
        fun declared(mixExs: ElixirFile): ProjectKeywords.Reading<Set<String>> =
            ProjectKeywords.keyword(mixExs, "deps", ProjectKeywords.Reading.Written(emptySet())) { value ->
                names(value)?.let { ProjectKeywords.Reading.Written(it) }
            }

        @RequiresReadLock
        private fun names(value: PsiElement): Set<String>? =
            depsTuples(value)?.mapTo(mutableSetOf()) { tuple -> tuple?.let(Dep::nameAtom)?.let(AtomName::of) ?: return null }
    }
}

/**
 * The tuples ([tuples]) the elements of each list a `deps:` [value] may give may be, each list one its [definers] may
 * return: `null` for an element that may be no tuple, and for a list that isn't a list as written. `null` where [value]
 * is no call of a function the module holding it defines.
 */
@RequiresReadLock
private fun depsTuples(value: PsiElement): List<ElixirTuple?>? =
    (value as? Call)?.let(::calledValues)?.flatMap { list -> (list as? ElixirList)?.elements()?.flatMap(::tuples) ?: listOf(null) }

/**
 * The tuples a deps-list [element] may be: a tuple is itself, and a call each value the clauses it reaches ([definers])
 * may return. `null` for any other value, and for a call that reaches no clause, as a remote call doesn't.
 */
@RequiresReadLock
private fun tuples(element: PsiElement): List<ElixirTuple?> =
    when (element) {
        is ElixirTuple -> listOf(element)
        is Call -> calledValues(element)?.map { it as? ElixirTuple }
        else -> null
    } ?: listOf(null)

/** The values [call] may give: each that the clauses it reaches ([definers]) may return, `null` where it reaches none. */
@RequiresReadLock
private fun calledValues(call: Call): List<PsiElement?>? = definers(call).ifEmpty { null }?.flatMap(ProjectKeywords::returnedValues)

/**
 * The clauses of the function [call] calls ([calledFunction]), in the innermost module that holds it, that it may run. A
 * head with no body, as default arguments need beside several clauses, runs none.
 */
@RequiresReadLock
private fun definers(call: Call): List<Call> {
    val nameArity = calledFunction(call) ?: return emptyList()

    return reached(
        Module.enclosing(call.parent)?.let(::modularChildCalls).orEmpty()
            .onEach { ProgressManager.checkCanceled() }
            .filter { isDefining(it, nameArity) && it.body() != null },
        call.finalArguments()?.singleOrNull(),
    )
}

/**
 * The [clauses] a call with [argument] may run, in order, as Elixir runs the first whose pattern matches. Where
 * [argument] is a literal, a clause whose pattern is a literal of another value or type is skipped, and one whose
 * pattern surely matches ends the search unless it has a guard. A guarded clause, or one whose pattern isn't read here,
 * may run, so it is kept and the search goes on. Any other argument keeps every clause.
 */
@RequiresReadLock
private fun reached(clauses: List<Call>, argument: PsiElement?): List<Call> {
    val literal = argument?.let(::literal) ?: return clauses
    val reached = mutableListOf<Call>()

    for (clause in clauses) {
        ProgressManager.checkCanceled()
        val head = CallDefinitionClause.head(clause)?.stripAccessExpressionAndParentheses()
        val matched = head?.let { matches(it, literal) }

        if (matched != false) reached += clause
        if (matched == true && head !is When) break
    }

    return reached
}

/** Whether the one pattern of [head] matches [literal]: `null` where that depends on what the pattern is bound to. */
@RequiresReadLock
private fun matches(head: PsiElement, literal: OtpErlangObject): Boolean? {
    val pattern = parameters(head).singleOrNull()?.let(::quoted) ?: return null

    return when {
        isLiteral(pattern) -> pattern == literal
        isVariable(pattern, ElixirLanguageLevelResolver.languageLevelFor(head)) -> true
        else -> null
    }
}

/** The patterns of the parameters of a definition's [head], its guard and any default value (`env \\ :prod`) aside. */
@RequiresReadLock
private fun parameters(head: PsiElement?): List<PsiElement> =
    (head?.let(CallDefinitionHead::strip) as? Call)?.let(CallDefinitionHead::parameters).orEmpty()
        .map { if (it.isDefaultArgument()) (it as InMatch).leftOperand() ?: it else it }

/** `_` and any other variable, but not `__MODULE__` or another special form written so, which is replaced by its value. */
private fun isVariable(quoted: OtpErlangObject, level: ElixirLanguageLevel): Boolean =
    Macro.isVariable(quoted) && !specialForm(((quoted as OtpErlangTuple).elementAt(0) as OtpErlangAtom).atomValue(), 0, level)

/** [element] quoted, where it is a literal this compares by value: an atom, an integer or a string. */
@RequiresReadLock
private fun literal(element: PsiElement): OtpErlangObject? = quoted(element)?.takeIf(::isLiteral)

/** A charlist quotes as a list, so it isn't one. */
private fun isLiteral(quoted: OtpErlangObject): Boolean =
    quoted is OtpErlangAtom || quoted is OtpErlangLong || quoted is OtpErlangBinary

@RequiresReadLock
private fun quoted(element: PsiElement): OtpErlangObject? = (element.stripAccessExpressionAndParentheses() as? Quotable)?.quote()

private fun isDefining(call: Call, nameArity: NameArity): Boolean =
    capabilities(call)?.runtimeFunction == true &&
        nameArityInterval(call, ResolveState.initial())?.let { (name, arityInterval) ->
            name == nameArity.name && arityInterval.contains(nameArity.arity)
        } == true

/**
 * The function of its own module [call] calls: `null` for a remote call, which names another module's, and for a bare
 * name its definition binds first, which is a variable, as in Elixir, whose value is never read.
 */
@RequiresReadLock
private fun calledFunction(call: Call): NameArity? =
    call.takeUnless { it is Qualified || it is UnqualifiedNoArgumentsCall<*> && isBoundBefore(it) }?.nameArity()

/**
 * Whether the bare [name], in the function definition that holds it, is bound before it: by the definition's
 * parameters, by the head of a clause that holds it, as `else deps -> [deps: deps]` binds it, or by a match that every
 * clause or scope holding it also holds ([isClauseOrScope]), a `with` or `for` clause's `<-` binding as a match does,
 * and never in the `else` of a `with` whose clauses hold it ([withOfElse]) or in another element of a list
 * ([isInOneList]). A pattern binds at any depth (`{deps, _} = ...`, `a = deps = ...`). In a clause head or a match, a
 * name read, as a `cond` clause's condition, a guard or a `^` pin reads it, binds nothing ([BindingPattern.binds]);
 * [parameters] are patterns only, and they are all the head binds in the body: Elixir expands a parameter's default
 * value apart from it.
 */
@RequiresReadLock
private fun isBoundBefore(name: Call): Boolean {
    val definition = name.parents(withSelf = false).filterIsInstance<Call>().firstOrNull { CallDefinitionClause.`is`(it) } ?: return false
    val variable = name.functionName()
    val named = { element: PsiElement? ->
        PsiTreeUtil.collectElementsOfType(element, UnqualifiedNoArgumentsCall::class.java).filter { it.functionName() == variable }
    }
    val binds = { element: PsiElement? -> named(element).any(BindingPattern::binds) }
    val enclosing = { element: PsiElement -> element.parents(withSelf = false).takeWhile { it !== definition } }
    val level = ElixirLanguageLevelResolver.languageLevelFor(definition)
    val holdingName = enclosing(name).toSet()
    val nameOffset = name.textOffset
    val head = CallDefinitionClause.head(definition)

    return parameters(head).any { named(it).isNotEmpty() } ||
        holdingName.filterIsInstance<ElixirStabOperation>().any { binds(it.leftOperand()) } ||
        definition.descendants { it !== head }
            .filter { it is Match || it is InMatch }
            .takeWhile { it.textOffset < nameOffset }
            .any { match -> binds((match as Infix).leftOperand()) && reaches(enclosing(match).toSet(), holdingName, level) }
}

/**
 * Whether a match held by [holdingMatch] binds a name held by [holdingName]: no clause or scope holds the match but not
 * the name ([isClauseOrScope]), no `else` of a `with` holding the match holds the name ([withOfElse]), and the two
 * aren't in one list ([isInOneList]).
 */
private fun reaches(holdingMatch: Set<PsiElement>, holdingName: Set<PsiElement>, level: ElixirLanguageLevel): Boolean {
    val common = holdingName.firstOrNull { it in holdingMatch }

    return holdingMatch.takeWhile { it !== common }.none { isClauseOrScope(it, level) } &&
        holdingName.takeWhile { it !== common }.none { withOfElse(it)?.let(holdingMatch::contains) == true } &&
        common?.let(::isInOneList) != true
}

/**
 * Whether [common], the innermost element holding a match and a name, is in a list, with no call or block between them.
 * Elixir expands each element of a list from the variables before the list, so no element's match binds another's
 * name (`[{:b, a_dep = "~> 1.0"}, a_dep]`).
 */
private fun isInOneList(common: PsiElement): Boolean =
    PsiTreeUtil.getParentOfType(common, ElixirList::class.java, false, Call::class.java, ElixirStabBody::class.java) != null

/**
 * The `with` whose `else` [element] is. Elixir runs that `else` where one of the `with`'s clauses failed to match, so
 * none of them binds there.
 */
private fun withOfElse(element: PsiElement): Call? =
    when (element) {
        is ElixirBlockItem -> element.blockIdentifier.text
        is QuotableKeywordPair -> element.keywordAtom()
        else -> null
    }
        ?.takeIf { it == "else" }
        ?.let { element.selfOrEnclosingMacroCall() }
        ?.takeIf { it !is Qualified && it.functionName() == WITH }

/**
 * Whether variables bound under [element] stay there: an element that [runsInOwnScope], a `with` or `for` clause, or a
 * block keyword, or the body or a block after it, of a call whose body is its own scope at [level] ([bodyIsOwnScope]),
 * as a definition's is. A match in the arguments of a call that opens a body, as in `case deps = x do`, binds outside
 * it, as does one in the `do` block or `do:` of a call known to call a function, which it is given as values.
 */
private fun isClauseOrScope(element: PsiElement, level: ElixirLanguageLevel): Boolean =
    runsInOwnScope(element) || when (element) {
        is QuotableKeywordPair -> opensClauses(element, level)
        is ElixirStab -> (element.parent is ElixirDoBlock || element.parent is ElixirBlockItem) && opensClauses(element, level)
        is Call -> element !is Qualified && element.functionName() in CLAUSE_SCOPES
        else -> false
    }

/** Whether the call whose block holds [element] has a body that is its own scope at [level]. */
private fun opensClauses(element: PsiElement, level: ElixirLanguageLevel): Boolean =
    element.selfOrEnclosingMacroCall()?.let { call -> bodyIsOwnScope(call, level) } == true

private val CLAUSE_SCOPES = setOf(WITH, FOR)

/** The name and arity this call calls. */
private fun Call.nameArity(): NameArity? = functionName()?.let { NameArity(it, resolvedFinalArity()) }
