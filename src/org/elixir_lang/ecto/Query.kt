package org.elixir_lang.ecto

import com.intellij.openapi.util.Key
import com.intellij.psi.PsiElement
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.psi.ResolveState
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.Arity
import org.elixir_lang.errorreport.Logger
import org.elixir_lang.psi.*
import org.elixir_lang.psi.call.Call
import org.elixir_lang.psi.call.SyntacticCall
import org.elixir_lang.psi.impl.ElixirPsiImplUtil.ENTRANCE
import org.elixir_lang.psi.impl.call.CallImpl.isPipe
import org.elixir_lang.psi.impl.call.keywordArgument
import org.elixir_lang.psi.impl.call.keywordArgumentEntries
import org.elixir_lang.psi.impl.KeywordEntry
import org.elixir_lang.psi.impl.childExpressions
import org.elixir_lang.psi.impl.stripAccessExpressionAndParentheses
import org.elixir_lang.psi.impl.whileInChildExpressions
import org.elixir_lang.psi.impl.withAccessExpressionAndParentheses
import org.elixir_lang.psi.operation.Arrow
import org.elixir_lang.psi.operation.In
import org.elixir_lang.psi.operation.Normalized.operatorIndex
import org.elixir_lang.psi.operation.infix.Normalized.leftOperand
import org.elixir_lang.psi.operation.infix.Normalized.rightOperand
import org.elixir_lang.psi.scope.WhileIn.whileIn

private abstract class QueryBindingExpr(name: String) : NameArityRangeWalker(name, 2..3) {
    override fun walk(
        call: Call,
        arguments: Array<PsiElement>,
        resolvedFinalArity: Arity,
        state: ResolveState,
        keepProcessing: (element: PsiElement, state: ResolveState) -> Boolean
    ): Boolean =
        // ${name}(query, binding \\ [], expr)
        when (resolvedFinalArity) {
            // `${name}(query, expr)` or `|> ${name}(expr)`
            2 ->
                // Check for Ecto.Query.API when resolving calls
                Query.executeOnSelectExpression(
                    arguments[arguments.lastIndex],
                    state.put(Query.CALL, call),
                    keepProcessing
                )
            // `${name}(query, binding, expr)` or `|> ${name}t(binding, expr)`
            3 -> Query.executeOnBinding(arguments[arguments.lastIndex - 1], state, keepProcessing) &&
                    // Check for Ecto.Query.API when resolving calls
                    Query.executeOnSelectExpression(
                        arguments[arguments.lastIndex],
                        state.put(Query.CALL, call),
                        keepProcessing
                    )

            else -> true
        }
}

private object Distinct : QueryBindingExpr("distinct")

private object Dynamic : NameArityRangeWalker("dynamic", 1..2) {
    override fun walk(
        call: Call,
        arguments: Array<PsiElement>,
        resolvedFinalArity: Arity,
        state: ResolveState,
        keepProcessing: (element: PsiElement, state: ResolveState) -> Boolean
    ): Boolean =
        // dynamic(binding \\ [], expr)
        when (resolvedFinalArity) {
            // `dynamic(expr)` or `expr |> dynamic()`
            1 -> SyntacticCall.firstPrimaryArgument(call)
                ?.let { Query.executeOnSelectExpression(it, state.put(Query.CALL, call), keepProcessing) }
                ?: true
            // `dynamic(binding, expr)` or `binding |> dynamic(expr)`
            2 -> (SyntacticCall.firstPrimaryArgument(call)?.let { Query.executeOnBinding(it, state, keepProcessing) } ?: true) &&
                    Query.executeOnSelectExpression(
                        arguments[arguments.lastIndex],
                        state.put(Query.CALL, call),
                        keepProcessing
                    )

            else -> true
        }
}

private object From : NameArityRangeWalker("from", 1..2) {
    /** The `from/2` options whose value is a join. */
    val JOIN_KEYS = setOf(
        "cross_join", "full_join", "inner_join", "inner_lateral_join", "join", "left_join", "left_lateral_join",
        "right_join"
    )

    override fun walk(
        call: Call,
        arguments: Array<PsiElement>,
        resolvedFinalArity: Arity,
        state: ResolveState,
        keepProcessing: (element: PsiElement, state: ResolveState) -> Boolean
    ): Boolean =
        // `from(expr, kw \\ [])` or `expr |> from(kw \\ [])`
        (SyntacticCall.firstPrimaryArgument(call)?.let { Query.executeOnIn(it, state, keepProcessing) } ?: true) &&
                (resolvedFinalArity < 2 || executeOnFromKeywords(call, state.put(Query.CALL, call), keepProcessing))

    private fun executeOnFromKeywords(
        call: Call,
        state: ResolveState,
        keepProcessing: (element: PsiElement, state: ResolveState) -> Boolean
    ): Boolean =
        // A pinned or unquoted option list, or an argument still being typed, has no entries and declares no binding
        call.keywordArgumentEntries().let { entries ->
            whileIn(entries) { executeOnFromKeyword(it, entries, state, keepProcessing) }
        }

    private fun executeOnFromKeyword(
        fromKeyword: KeywordEntry,
        fromKeywords: List<KeywordEntry>,
        state: ResolveState,
        keepProcessing: (element: PsiElement, state: ResolveState) -> Boolean
    ): Boolean =
        when (fromKeyword.name) {
            in JOIN_KEYS -> Query.executeOnIn(fromKeyword.value, state, keepProcessing)
            // Can call Ecto.Query.API
            "select", "select_merge", "order_by" ->
                Query.executeOnSelectExpression(fromKeyword.value, state, keepProcessing)
            // Can call Ecto.Query.API
            "having", "or_having", "or_where", "where", "on" ->
                Query.executeOnHavingOrOnOrWhere(fromKeyword.value, state, keepProcessing)
            // Cannot declare a reference variable
            "as", "distinct", "except", "except_all", "hints", "group_by", "intersect", "intersect_all",
            "limit", "lock", "offset", "prefix", "preload", "union", "union_all", "update",
            "windows" -> true

            // Ecto's `from/2` keywords are a finite, documented set and a new one may declare
            // bindings, so an unlisted key is reported rather than passed over.
            else -> {
                // https://github.com/intellij-elixir/intellij-elixir/issues/3171
                // Missing list around preload arguments
                if (fromKeywords.takeWhile { it !== fromKeyword }.none { it.name == "preload" }) {
                    Logger.error(
                        logger,
                        "Don't know how to find reference variables for keyword key ${fromKeyword.key.text}",
                        fromKeyword.element
                    )
                }

                true
            }
        }
}

private object GroupBy : QueryBindingExpr("group_by")
private object Having : QueryBindingExpr("having")

private object Join : NameArityRangeWalker("join", 3..5) {
    override fun walk(
        call: Call,
        arguments: Array<PsiElement>,
        resolvedFinalArity: Arity,
        state: ResolveState,
        keepProcessing: (element: PsiElement, state: ResolveState) -> Boolean
    ): Boolean =
        // `join(query, qual, binding \\ [], expr, opts \\ [])`
        when (resolvedFinalArity) {
            // `join(query, qual, expr)` or `|> join(qual, expr)`
            3 -> Query.executeOnIn(arguments[arguments.lastIndex], state.put(Query.CALL, call), keepProcessing)
            // `join(query, qual, binding, expr)` or `|> join(qual, binding, expr)`
            4 -> Query.executeOnBinding(arguments[arguments.lastIndex - 1], state, keepProcessing) &&
                    Query.executeOnIn(arguments[arguments.lastIndex], state.put(Query.CALL, call), keepProcessing)
            // `join(query, qual, binding, expr, opts)` or `|> join(qual, binding, expr, opts)`
            5 -> Query.executeOnBinding(arguments[arguments.lastIndex - 2], state, keepProcessing) &&
                    state.put(Query.CALL, call).let { callState ->
                        Query.executeOnIn(arguments[arguments.lastIndex - 1], callState, keepProcessing) &&
                                executeOnJoinOptions(call, callState, keepProcessing)
                    }

            else -> true
        }

    private fun executeOnJoinOptions(
        call: Call,
        state: ResolveState,
        keepProcessing: (element: PsiElement, state: ResolveState) -> Boolean
    ): Boolean =
        whileIn(call.keywordArgumentEntries()) {
            it.name != "on" || Query.executeOnHavingOrOnOrWhere(it.value, state, keepProcessing)
        }
}

private object Lock : QueryBindingExpr("lock")
private object OrderBy : QueryBindingExpr("order_by")
private object Preload : QueryBindingExpr("preload")
private object Select : QueryBindingExpr("select")
private object SelectMerge : QueryBindingExpr("select_merge")
private object Update : QueryBindingExpr("update")
private object Where : QueryBindingExpr("where")
private object Windows : QueryBindingExpr("windows")

private object WithCTE : NameArityRangeWalker("with_cte", 3..3) {
    override fun walk(
        call: Call,
        arguments: Array<PsiElement>,
        resolvedFinalArity: Arity,
        state: ResolveState,
        keepProcessing: (element: PsiElement, state: ResolveState) -> Boolean
    ): Boolean =
        call.keywordArgument("as")?.let { keepProcessing(it, state.put(Query.CALL, call)) } ?: true
}

object Query : ModuleWalker(
    "Ecto.Query",
    Distinct,
    Dynamic,
    From,
    GroupBy,
    Having,
    Join,
    Lock,
    OrderBy,
    Preload,
    Select,
    SelectMerge,
    Update,
    Where,
    Windows,
    WithCTE
) {
    val CALL: Key<Call> = Key.create("Ecto.Query")
    private val BINDS: Key<Boolean> = Key.create("Ecto.Query.BINDS")

    /** The names [call], one of this module's macros, binds. */
    @RequiresReadLock
    fun bindings(call: Call, state: ResolveState): List<PsiElement> = buildList {
        walkChild(call, state) { element, elementState ->
            if (elementState.get(BINDS) == true) add(element)
            true
        }
    }

    internal fun executeOnIn(
        fromIn: PsiElement,
        state: ResolveState,
        keepProcessing: (element: PsiElement, state: ResolveState) -> Boolean
    ): Boolean =
    //  If the query needs a reference to the data source in any other part of the expression, then an in must be
        //  used to create a reference variable.
        (fromIn.stripAccessExpressionAndParentheses() as? In)?.let { operation ->
            val children = operation.children
            val operatorIndex = operatorIndex(children)

            (leftOperand(children, operatorIndex)?.let { executeOnInReference(it, state, keepProcessing) } == true) &&
                    (rightOperand(children, operatorIndex)?.let { keepProcessing(it, state) } == true)
        } ?: true

    private fun executeOnInReference(
        inReference: PsiElement,
        state: ResolveState,
        keepProcessing: (element: PsiElement, state: ResolveState) -> Boolean
    ): Boolean =
        when (val expression = inReference.stripAccessExpressionAndParentheses()) {
            is ElixirList -> whileIn(expression.childExpressions()) {
                executeOnInReference(it, state, keepProcessing)
            }

            is QuotableKeywordList -> whileIn(expression.quotableKeywordPairList()) { keywordPair ->
                executeOnInReference(keywordPair.keywordValue, state, keepProcessing)
            }

            is UnqualifiedNoArgumentsCall<*> ->
                expression.resolvedFinalArity() != 0 || keepProcessing(expression, state.put(BINDS, true))

            // A pinned source or a left operand still being typed declares no binding
            else -> true
        }

    internal fun executeOnBinding(
        element: PsiElement,
        state: ResolveState,
        keepProcessing: (element: PsiElement, state: ResolveState) -> Boolean
    ): Boolean =
        when (val expression = element.stripAccessExpressionAndParentheses()) {
            // Invalid binding test `:foo`
            // test "plan: raises on invalid binding index in join" do
            //   query =
            //     from(p in Post, as: :posts)
            //     |> join(:left, [{p, :foo}], assoc(p, :comments))
            //
            //   assert_raise ArgumentError, ~r/invalid binding index/, fn ->
            //     plan(query)
            //   end
            // end
            is ElixirAtom,
                // `{p, 1}`
            is ElixirDecimalWholeNumber -> true

            is ElixirList -> {
                expression.whileInChildExpressions(forward = false) {
                    executeOnBinding(it, state, keepProcessing)
                }
            }
            // `left in right` like `left in subquery(...)`
            is In -> {
                val leftOperand = expression.leftOperand()

                if (leftOperand != null) {
                    executeOnBinding(leftOperand, state, keepProcessing)
                } else {
                    true
                }
            }

            is QuotableKeywordList -> {
                val keywordValues = expression.quotableKeywordPairList().mapNotNull(QuotableKeywordPair::getKeywordValue)

                whileIn(keywordValues) {
                    executeOnBinding(it, state, keepProcessing)
                }
            }
            // `{^assoc, a}` inside of `[{^assoc, a}]`
            is ElixirTuple -> {
                val elements = expression.children

                if (elements.size == 2) {
                    // `src` in `{src, counter}`
                    executeOnBinding(elements[0], state, keepProcessing)
                            // `a` in `{^assoc, a}`
                            && executeOnBinding(elements[1], state, keepProcessing)
                } else {
                    // Ecto rejects any other tuple, and one is typed part-way through; it binds nothing
                    true
                }
            }

            is UnqualifiedNoArgumentsCall<*> ->
                expression.resolvedFinalArity() != 0 || keepProcessing(expression, state.put(BINDS, true))
            // A pinned variable is a use, not a binding, and no other prefix operator binds either
            is ElixirUnmatchedUnaryOperation -> true
            // Anything else in a binding position binds nothing
            else -> true
        }


    internal fun executeOnSelectExpression(
        element: PsiElement,
        state: ResolveState,
        keepProcessing: (element: PsiElement, state: ResolveState) -> Boolean
    ): Boolean =
        when (val expression = element.stripAccessExpressionAndParentheses()) {
            is ElixirList, is ElixirTuple -> expression.whileInChildExpressions { childExpression ->
                executeOnSelectExpression(childExpression, state, keepProcessing)
            }

            is ElixirMapOperation -> executeOnSelectExpression(expression.mapArguments, state, keepProcessing)
            is ElixirStructOperation ->
                expression.mapArguments?.let { executeOnSelectExpression(it, state, keepProcessing) } ?: true

            is ElixirMapArguments -> whileIn(MapEntries(expression).values) {
                executeOnSelectExpression(it, state, keepProcessing)
            }

            // Both sides of a `=>` pair: the arrow is a leaf, so the child expressions are the operands
            is ElixirContainerAssociationOperation -> expression.whileInChildExpressions {
                executeOnSelectExpression(it, state, keepProcessing)
            }

            is QuotableKeywordList -> whileIn(expression.quotableKeywordPairList()) {
                executeOnSelectExpression(it, state, keepProcessing)
            }

            is ElixirKeywordPair -> executeOnSelectExpression(expression.keywordValue, state, keepProcessing)
            is Arrow -> {
                val children = expression.children
                val operatorIndex = operatorIndex(children)

                if (expression.isPipe()) {
                    (leftOperand(children, operatorIndex)?.let { leftOperand ->
                        executeOnSelectExpression(leftOperand, state, keepProcessing)
                    } ?: true)
                            &&
                            (rightOperand(children, operatorIndex)?.let { rightOperand ->
                                executeOnSelectExpression(rightOperand, state, keepProcessing)
                            } ?: true)
                } else {
                    keepProcessing(expression, state)
                }
            }

            is Call -> keepProcessing(expression, state)
            else -> true
        }

    internal fun executeOnHavingOrOnOrWhere(
        element: PsiElement,
        state: ResolveState,
        keepProcessing: (element: PsiElement, state: ResolveState) -> Boolean
    ): Boolean =
        when (val expression = element.stripAccessExpressionAndParentheses()) {
            is Call -> keepProcessing(expression, state)
            else -> true
        }

    /**
     * Whether `call` is an `assoc/2` call inside of a `join` statement, with `in` or without
     */
    fun isAssoc(call: Call): Boolean =
        call is UnqualifiedParenthesesCall<*> && call.functionName() == "assoc" && call.resolvedFinalArity() == 2 &&
                call.withAccessExpressionAndParentheses()
                    .let { source -> (source.parent as? In)?.withAccessExpressionAndParentheses() ?: source }
                    .parent
                    ?.let { isJoin(it, ResolveState().put(ENTRANCE, call).putInitialVisitedElement(call)) } == true

    /**
     * Whether the `parent` is a `join(...)` macro call or `join: ...` keyword in a from
     */
    private tailrec fun isJoin(ancestor: PsiElement, state: ResolveState): Boolean =
        when (ancestor) {
            is QuotableKeywordPair, is ElixirTuple ->
                PsiTreeUtil.getParentOfType(ancestor, Call::class.java)
                    ?.takeIf { hasNameArity(From, it) }
                    ?.keywordArgumentEntries()
                    ?.firstOrNull { it.element === ancestor }
                    ?.name in From.JOIN_KEYS

            is ElixirParenthesesArguments,
            is ElixirMatchedParenthesesArguments,
            is ElixirNoParenthesesOneArgument -> isJoin(ancestor.parent, state)

            is Call -> isJoin(ancestor, state)
            else -> false
        }

    /**
     * Whether the `call` is a `join(...)` macro call
     */
    private fun isJoin(call: Call, state: ResolveState): Boolean = hasNameArity(Join, call) && resolvesTo(call, state)
}
