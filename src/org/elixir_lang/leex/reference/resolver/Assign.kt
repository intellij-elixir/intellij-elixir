package org.elixir_lang.leex.reference.resolver

import com.intellij.concurrency.ConcurrentCollectionFactory
import com.intellij.openapi.roots.impl.LibraryScopeCache
import com.intellij.psi.*
import com.intellij.psi.impl.source.resolve.ResolveCache
import com.intellij.psi.search.GlobalSearchScope
import com.intellij.psi.search.PsiSearchHelper
import com.intellij.psi.search.UsageSearchContext
import com.intellij.psi.stubs.StubIndex
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.declaration.Resolved
import org.elixir_lang.leex.reference.Assign
import org.elixir_lang.lowering.ElementLowering
import org.elixir_lang.lowering.ElixirAst
import org.elixir_lang.model.psi.function.definitionClause
import org.elixir_lang.model.psi.module.ModuleSymbol
import org.elixir_lang.psi.*
import org.elixir_lang.psi.Modular.callDefinitionClauseCallFoldWhile
import org.elixir_lang.psi.call.Call
import org.elixir_lang.psi.call.StubBased
import org.elixir_lang.psi.call.SyntacticCall
import org.elixir_lang.psi.call.name.Module.KERNEL
import org.elixir_lang.psi.impl.KeywordEntry
import org.elixir_lang.psi.impl.call.CallImpl
import org.elixir_lang.psi.impl.call.CallImpl.isPipe
import org.elixir_lang.psi.impl.call.confirms
import org.elixir_lang.psi.impl.call.finalArguments
import org.elixir_lang.psi.impl.call.keywordArgumentEntries
import org.elixir_lang.psi.impl.childExpressionsFoldWhile
import org.elixir_lang.psi.impl.isOutermostQualifiableAlias
import org.elixir_lang.psi.impl.keywordOptions
import org.elixir_lang.psi.impl.quotedAtomValue
import org.elixir_lang.psi.impl.stripAccessExpressionAndParentheses
import org.elixir_lang.psi.impl.withAccessExpressionAndParentheses
import org.elixir_lang.psi.operation.*
import org.elixir_lang.psi.stub.index.AllName
import org.elixir_lang.util.AccumulatorContinue
import org.elixir_lang.util.foldWhile
import org.elixir_lang.leex.reference.Assign as ReferenceAssign

object Assign : ResolveCache.PolyVariantResolver<ReferenceAssign> {
    override fun resolve(assign: Assign, incompleteCode: Boolean): Array<ResolveResult> {
        val containingFile = assign.element.containingFile

        val viewModule = containingFile.context as? Call

        val resolveResultList = if (viewModule != null) {
            val viewModuleResolveResultList = resolveInViewModule(assign, incompleteCode, viewModule)

            if (viewModuleResolveResultList.any(ResolveResult::isValidResult)) {
                viewModuleResolveResultList
            } else {
                val liveComponentCallResolveResultList = resolveInLiveComponentCalls(assign, viewModule)

                if (liveComponentCallResolveResultList.any(ResolveResult::isValidResult)) {
                    viewModuleResolveResultList + liveComponentCallResolveResultList
                } else {
                    val phoenixLiveViewAccumulatorContinue = resolveInPhoenixLiveView(assign, incompleteCode)

                    viewModuleResolveResultList + liveComponentCallResolveResultList + phoenixLiveViewAccumulatorContinue.accumulator
                }
            }
        } else if (containingFile.containingDirectory.name == "layout") {
            resolveInPhoenixLiveView(assign, incompleteCode).accumulator
        } else {
            emptyList()
        }

        return resolveResultList.toTypedArray()
    }

    private fun resolveInViewModule(assign: Assign, incompleteCode: Boolean, viewModule: Call): List<ResolveResult> =
        callDefinitionClauseCallFoldWhile(viewModule, emptyList<ResolveResult>()) { callDefinitionClauseCall, acc ->
            // Always continue because there is no way to determine which definition is called last if the view module has enough helper functions.
            resolveInCallDefinitionClause(assign, incompleteCode, callDefinitionClauseCall, acc)
        }.accumulator

    private fun resolveInCallDefinitionClause(
        assign: Assign,
        incompleteCode: Boolean,
        callDefinitionClause: Call,
        initial: List<ResolveResult>
    ): AccumulatorContinue<List<ResolveResult>> =
        resolveInCallDefinitionClause(
            assign,
            incompleteCode,
            callDefinitionClause,
            initial,
            ::resolveInCallDefinitionClauseExpression
        )

    private const val FLASH = "flash"
    private const val SOCKET = "socket"
    private const val LIVE_VIEW_HELPERS = "Phoenix.LiveView.Helpers"
    private const val PHOENIX_COMPONENT = "Phoenix.Component"
    private const val PHOENIX_LIVE_VIEW = "Phoenix.LiveView"

    /** Whether [call], named [name], is `Phoenix.Component`'s, or `Phoenix.LiveView`'s from before 0.18 moved it. */
    @RequiresReadLock
    private fun isComponents(call: Call, name: String): Boolean =
        confirms(call, PHOENIX_COMPONENT, name) || confirms(call, PHOENIX_LIVE_VIEW, name)

    private fun resolveInCallDefinitionClauseExpression(
        assign: Assign,
        incompleteCode: Boolean,
        element: PsiElement,
        initial: List<ResolveResult>
    ): AccumulatorContinue<List<ResolveResult>> =
        when (val expression = element.stripAccessExpressionAndParentheses()) {
            is ElixirStabBody, is ElixirTuple -> {
                expression.childExpressionsFoldWhile(
                    forward = false,
                    initial = initial
                ) { child, accumulator ->
                    resolveInCallDefinitionClauseExpression(assign, incompleteCode, child, accumulator)
                }
            }

            is Arrow -> {
                val leftAccumulatorContinue = expression.leftOperand()?.let { leftOperand ->
                    resolveInCallDefinitionClauseExpression(assign, incompleteCode, leftOperand, initial)
                } ?: AccumulatorContinue(initial, true)

                val rightOperand = expression.rightOperand()

                if (rightOperand != null) {
                    resolveInCallDefinitionClauseExpression(
                        assign,
                        incompleteCode,
                        rightOperand,
                        leftAccumulatorContinue.accumulator
                    )
                } else {
                    leftAccumulatorContinue
                }
            }

            is Match -> {
                val rightOperand = expression.rightOperand()

                if (rightOperand != null) {
                    resolveInCallDefinitionClauseExpression(assign, incompleteCode, rightOperand, initial)
                } else {
                    AccumulatorContinue(initial, true)
                }
            }

            is ElixirAtom, is ElixirAtomKeyword, is ElixirEndOfExpression, is ElixirList, is ElixirMapOperation,
            is ElixirStructOperation, is QualifiableAlias, is QuotableKeywordList, is Quote -> AccumulatorContinue(
                initial,
                true
            )
            // After `None` as `assign/2` and `assign/3` have options
            // After `Match` because it is a more specific `Call`
            is Call ->
                when (val name = expression.functionName()) {
                    "assign" if isComponents(expression, name) ->
                        when (expression.resolvedFinalArity()) {
                            2 -> resolveInAssignCall(assign, incompleteCode, expression, initial) { arguments, accumulator ->
                                accumulator + resolveInKeywordEntries(assign, assign2Entries(expression, arguments.last()))
                            }

                            3 -> resolveInAssign3Call(assign, incompleteCode, expression, initial)
                            else -> null
                        } ?: AccumulatorContinue(initial, true)

                    "assign_new" if isComponents(expression, name) ->
                        when (expression.resolvedFinalArity()) {
                            3 -> resolveInAssign3Call(assign, incompleteCode, expression, initial)
                            else -> null
                        } ?: AccumulatorContinue(initial, true)

                    "put_flash" if confirms(expression, PHOENIX_LIVE_VIEW, name) ->
                        resolved(initial, expression.takeIf { it.resolvedFinalArity() == 3 }?.let { nameResult(assign, FLASH, it) })

                    else -> {
                        val doBlock = expression.doBlock

                        if (doBlock != null) {
                            val stab = doBlock.stab

                            val stabAccumulatorContinue = if (stab != null) {
                                resolveInCallDefinitionClauseExpression(assign, incompleteCode, stab, initial)
                            } else {
                                AccumulatorContinue(initial, true)
                            }

                            if (stabAccumulatorContinue.`continue`) {
                                val blockList = doBlock.blockList

                                if (blockList != null) {
                                    resolveInCallDefinitionClauseExpression(
                                        assign,
                                        incompleteCode,
                                        blockList,
                                        stabAccumulatorContinue.accumulator
                                    )
                                } else {
                                    stabAccumulatorContinue
                                }
                            } else {
                                stabAccumulatorContinue
                            }
                        } else {
                            AccumulatorContinue(initial, true)
                        }
                    }
                }

            is ElixirStab -> {
                val stabBody = expression.stabBody

                if (stabBody != null) {
                    resolveInCallDefinitionClauseExpression(assign, incompleteCode, stabBody, initial)
                } else {
                    expression.stabOperationList.foldWhile(initial) { stabOperation, accumulator ->
                        resolveInCallDefinitionClauseExpression(
                            assign,
                            incompleteCode,
                            stabOperation,
                            accumulator
                        )
                    }
                }
            }

            is ElixirStabOperation -> {
                val rightOperand = expression.rightOperand()

                if (rightOperand != null) {
                    resolveInCallDefinitionClauseExpression(assign, incompleteCode, rightOperand, initial)
                } else {
                    AccumulatorContinue(initial, true)
                }
            }

            is ElixirBlockList ->
                expression.blockItemList.foldWhile(initial) { blockItem, accumulator ->
                    resolveInCallDefinitionClauseExpression(assign, incompleteCode, blockItem, accumulator)
                }

            is ElixirBlockItem -> {
                val stab = expression.stab

                if (stab != null) {
                    resolveInCallDefinitionClauseExpression(assign, incompleteCode, stab, initial)
                } else {
                    AccumulatorContinue(initial, true)
                }
            }

            // Anything else assigns nothing; keep looking
            else -> AccumulatorContinue(initial, true)
        }

    /**
     * An `assign` or `assign_new` call, its socket written first or piped in: the socket when [assign] may be
     * `@socket`, then the names [resolveInNames] reads from its arguments. `null` when it has no arguments.
     */
    private fun resolveInAssignCall(
        assign: Assign,
        incompleteCode: Boolean,
        call: Call,
        initial: List<ResolveResult>,
        resolveInNames: (arguments: Array<PsiElement>, initial: List<ResolveResult>) -> List<ResolveResult>
    ): AccumulatorContinue<List<ResolveResult>>? =
        call.finalArguments()?.let { arguments ->
            val socketAccumulatorContinue = if (SOCKET.startsWith(assign.name)) {
                SyntacticCall.firstPrimaryArgument(call)
                    ?.let { resolveSocket(assign, incompleteCode, it, initial) }
                    ?: AccumulatorContinue(initial, true)
            } else {
                AccumulatorContinue(initial, true)
            }

            if (socketAccumulatorContinue.`continue`) {
                AccumulatorContinue(resolveInNames(arguments, socketAccumulatorContinue.accumulator), true)
            } else {
                socketAccumulatorContinue
            }
        }

    /** An `assign/3` or `assign_new/3` call, whose name is its argument before last. */
    private fun resolveInAssign3Call(
        assign: Assign,
        incompleteCode: Boolean,
        call: Call,
        initial: List<ResolveResult>
    ): AccumulatorContinue<List<ResolveResult>>? =
        resolveInAssignCall(assign, incompleteCode, call, initial) { arguments, accumulator ->
            resolveInAtomArgument(assign, arguments[arguments.size - 2], accumulator)
        }

    /** The entries `assign/2` names in [assigns]: a map's keyword keys, or else [call]'s keyword options. */
    private fun assign2Entries(call: Call, assigns: PsiElement): List<KeywordEntry> =
        (assigns.stripAccessExpressionAndParentheses() as? ElixirMapOperation)
            ?.let { MapEntries(it.mapArguments) }
            ?.takeUnless { it.isUpdate }
            ?.values
            ?.filterIsInstance<ElixirKeywords>()
            ?.flatMap { it.keywordOptions() }
            ?: call.keywordArgumentEntries()

    private fun resolveInAtomArgument(
        assign: Assign,
        argument: PsiElement,
        initial: List<ResolveResult>
    ): List<ResolveResult> =
        when (val expression = argument.stripAccessExpressionAndParentheses()) {
            is ElixirAtom -> initial + listOfNotNull(nameResult(assign, quotedAtomValue(expression), expression))

            // A key that is not an atom names no assign
            else -> initial
        }

    private fun resolveInLiveComponentCalls(
        assign: Assign,
        viewModule: Call
    ): List<ResolveResult> {
        val symbol = ModuleSymbol.fromModular(viewModule) ?: return emptyList()
        val project = assign.element.project
        val searchScope = GlobalSearchScope.projectScope(project)
            .let { GlobalSearchScope.getScopeRestrictedByFileTypes(it, org.elixir_lang.leex.file.Type.INSTANCE) }
        val calls = ConcurrentCollectionFactory.createConcurrentSet<Call>()

        // Not `ReferencesSearch`: it looks for the whole name, where a qualified alias's reference covers only its last segment.
        PsiSearchHelper.getInstance(project).processElementsWithWord(
            { element, _ ->
                // The start of a longer alias refers to its own module, but the call names the longer one.
                if (element is QualifiableAlias && element.isOutermostQualifiableAlias() && element.reference?.isReferenceTo(viewModule) == true) {
                    liveComponentCall(element.withAccessExpressionAndParentheses().parent)?.let(calls::add)
                }

                true
            },
            searchScope,
            symbol.searchText,
            UsageSearchContext.IN_CODE,
            true
        )

        return calls
            .sortedWith(compareBy({ it.containingFile.virtualFile.path }, { it.textOffset }))
            .flatMap { resolveInKeywordEntries(assign, it.keywordArgumentEntries()) }
    }

    private tailrec fun liveComponentCall(element: PsiElement): Call? =
        when (element) {
            is Arguments, is ElixirMatchedParenthesesArguments -> liveComponentCall(element.parent)
            is Call -> element.takeIf(::isLiveComponentCall)
            else -> null
        }

    /**
     * Whether [call] renders a live component: LiveView's `live_component/3`, or a `live_modal/3` of the project's own,
     * which the `mix phx.gen.live` generator writes to call it. A call that resolves to nothing counts, as the dependency
     * that declares it may not be indexed.
     */
    private fun isLiveComponentCall(call: Call): Boolean {
        val owns: (ModuleSymbol) -> Boolean = when (val name = call.functionName()) {
            "live_component" if call.resolvedFinalArity() == 3 && confirms(call, LIVE_VIEW_HELPERS, name, 3) ->
                { owner -> owner.moduleName == LIVE_VIEW_HELPERS }
            "live_modal" if call.resolvedFinalArity() == 3 -> { owner -> !owner.declaredInLibrary }
            else -> return false
        }

        val target = (call.reference as? PsiPolyVariantReference)?.let(Resolved::target) ?: return true

        return definitionClause(target)
            ?.let { CallDefinitionClause.enclosingModularMacroCall(it) }
            ?.let { ModuleSymbol.fromModular(it) }
            ?.let(owns) == true
    }

    /** The keys of [entries] that name [assign]. */
    private fun resolveInKeywordEntries(assign: Assign, entries: List<KeywordEntry>): List<ResolveResult> =
        entries.mapNotNull { nameResult(assign, it.name, it.key) }

    /** A result at [element] when [name] starts [assign]'s name, valid when it is the whole name. */
    private fun nameResult(assign: Assign, name: String?, element: PsiElement): ResolveResult? =
        name?.takeIf { it.startsWith(assign.name) }?.let { PsiElementResolveResult(element, it == assign.name) }

    /** [initial] with [result] added, and the walk stopping when it is valid; unchanged where there is none. */
    private fun resolved(initial: List<ResolveResult>, result: ResolveResult?): AccumulatorContinue<List<ResolveResult>> =
        result?.let { AccumulatorContinue(initial + it, !it.isValidResult) } ?: AccumulatorContinue(initial, true)

    private tailrec fun resolveSocket(
        assign: Assign,
        incompleteCode: Boolean,
        element: PsiElement,
        initial: List<ResolveResult>
    ): AccumulatorContinue<List<ResolveResult>> {
        val expression = element.stripAccessExpressionAndParentheses()
        val piped = (expression as? Call)?.let(CallImpl::valuePipedInto)
        if (piped != null) return resolveSocket(assign, incompleteCode, piped, initial)

        return when (expression) {
            // Only `|>` pipes: any other arrow is a call
            is Arrow if expression.isPipe() -> {
                val leftOperand = expression.leftOperand()

                if (leftOperand != null) {
                    resolveSocket(assign, incompleteCode, leftOperand, initial)
                } else {
                    AccumulatorContinue(initial, true)
                }
            }

            is UnqualifiedNoArgumentsCall<*> -> if (!expression.isCalled()) {
                // resolve as a variable
                expression.reference?.let { reference ->
                    if (reference is PsiPolyVariantReference) {
                        val referenceResolveResults = reference.multiResolve(incompleteCode)
                        val validResult = referenceResolveResults.any(ResolveResult::isValidResult)
                        val accumulator = initial + referenceResolveResults
                        val `continue` = incompleteCode || !validResult

                        AccumulatorContinue(accumulator, `continue`)
                    } else {
                        reference.resolve()?.let { resolved ->
                            resolveSocketAsOtherNamedElement(assign, incompleteCode, resolved, initial)
                        }
                    }
                } ?: AccumulatorContinue(initial, true)
            } else {
                // function calls are the source of the socket, don't resolve through the function call
                resolveSocketAsOtherNamedElement(assign, incompleteCode, expression, initial)
            }
            // function calls are the source of the socket, don't resolve through the function call
            is Call -> resolveSocketAsOtherNamedElement(assign, incompleteCode, expression, initial)
            // Anything else is not a socket; keep looking
            else -> AccumulatorContinue(initial, true)
        }
    }

    private fun resolveSocketAsOtherNamedElement(
        assign: Assign,
        incompleteCode: Boolean,
        element: PsiElement,
        initial: List<ResolveResult>
    ): AccumulatorContinue<List<ResolveResult>> {
        // the name of the element doesn't matter as the assign is always `@socket` regardless of the variable name in
        // the function in the view module.
        val validResult = assign.name == SOCKET

        val accumulator = initial + listOf(PsiElementResolveResult(element, validResult))
        val `continue` = incompleteCode || !validResult

        return AccumulatorContinue(accumulator, `continue`)
    }

    /** `assigns[:inner_content]` however it is written, which lowers to `Access.get(assigns, :inner_content)`. */
    @RequiresReadLock
    private fun isInnerContentAccess(path: PsiElement): Boolean {
        val access = ElementLowering.lower(path) as? ElixirAst.Call ?: return false
        val get = access.callee as? ElixirAst.Call ?: return false
        val (container, key) = access.arguments?.takeIf { it.size == 2 } ?: return false

        return atomName(get.callee) == "." &&
            get.arguments?.map(::atomName) == listOf("Elixir.Access", "get") &&
            container is ElixirAst.Call && container.arguments == null && atomName(container.callee) == "assigns" &&
            atomName(key) == INNER_CONTENT
    }

    private fun atomName(ast: ElixirAst): String? = (ast as? ElixirAst.Literal.Atom)?.name

    private const val INNER_CONTENT = "inner_content"
    private const val LIVE_ACTION = "live_action"
    private const val MYSELF = "myself"

    private fun resolveInPhoenixLiveView(
        assign: Assign,
        incompleteCode: Boolean
    ): AccumulatorContinue<List<ResolveResult>> {
        val assignName = assign.name

        return when {
            INNER_CONTENT.startsWith(assignName) -> resolveInnerContent(assign, incompleteCode)
            LIVE_ACTION.startsWith(assignName) -> resolveLiveAction(assign, incompleteCode)
            MYSELF.startsWith(assignName) -> resolveMyself(assign, incompleteCode)
            else -> AccumulatorContinue(emptyList(), true)
        }
    }

    private fun resolveInnerContent(assign: Assign, incompleteCode: Boolean): AccumulatorContinue<List<ResolveResult>> {
        val element = assign.element
        val globalSearchScope = globalSearchScope(element)
        val resolveResultList = mutableListOf<ResolveResult>()

        val `continue` = StubIndex.getInstance().processElements(
            AllName.KEY,
            "to_rendered",
            element.project,
            globalSearchScope,
            NamedElement::class.java
        ) { namedElement ->
            // use `StubBased<*>` to ignore decompiled
            if (namedElement is StubBased<*>) {
                val accumulatorContinue = resolveInToRendered(assign, incompleteCode, namedElement, emptyList())
                resolveResultList.addAll(accumulatorContinue.accumulator)

                accumulatorContinue.`continue`
            } else {
                true
            }
        }

        return AccumulatorContinue(resolveResultList, `continue`)
    }

    private fun resolveInToRendered(
        assign: Assign,
        incompleteCode: Boolean,
        element: PsiElement,
        initial: List<ResolveResult>
    ): AccumulatorContinue<List<ResolveResult>> =
        when (val expression = element.stripAccessExpressionAndParentheses()) {
            is ElixirStabBody -> {
                expression.childExpressionsFoldWhile(forward = false, initial = initial) { child, accumulator ->
                    resolveInToRendered(assign, incompleteCode, child, accumulator)
                }
            }

            is Match -> {
                val rightOperand = expression.rightOperand()

                if (rightOperand != null) {
                    resolveInToRendered(assign, incompleteCode, rightOperand, initial)
                } else {
                    AccumulatorContinue(initial, true)
                }
            }

            is Call -> when (val name = expression.functionName()) {
                "put_in" if confirms(expression, KERNEL, name) -> when (expression.resolvedFinalArity()) {
                    2 -> {
                        expression.finalArguments()?.let { arguments ->
                            val path = arguments[0]

                            if (isInnerContentAccess(path)) {
                                resolved(initial, nameResult(assign, INNER_CONTENT, path))
                            } else {
                                null
                            }
                        }
                    }

                    else -> null
                } ?: AccumulatorContinue(initial, true)

                else -> {
                    val arguments = expression.finalArguments()

                    val argumentsAccumulatorContinue = arguments?.foldWhile(initial) { argument, accumulator ->
                        resolveInToRendered(assign, incompleteCode, argument, accumulator)
                    } ?: AccumulatorContinue(initial, true)

                    if (argumentsAccumulatorContinue.`continue`) {
                        val stab = expression.doBlock?.stab

                        if (stab != null) {
                            resolveInToRendered(assign, incompleteCode, stab, argumentsAccumulatorContinue.accumulator)
                        } else {
                            argumentsAccumulatorContinue
                        }
                    } else {
                        argumentsAccumulatorContinue
                    }
                }
            }

            is ElixirStab -> {
                val stabBody = expression.stabBody

                if (stabBody != null) {
                    resolveInToRendered(assign, incompleteCode, stabBody, initial)
                } else {
                    expression.stabOperationList.foldWhile(initial) { stabOperation, accumulator ->
                        resolveInToRendered(assign, incompleteCode, stabOperation, accumulator)
                    }
                }
            }

            is ElixirStabOperation -> {
                val rightOperand = expression.rightOperand()

                if (rightOperand != null) {
                    resolveInToRendered(assign, incompleteCode, rightOperand, initial)
                } else {
                    AccumulatorContinue(initial, true)
                }
            }

            is ElixirEndOfExpression -> AccumulatorContinue(initial, true)
            // Anything else assigns nothing; keep looking
            else -> AccumulatorContinue(initial, true)
        }

    private fun resolveLiveAction(assign: Assign, incompleteCode: Boolean): AccumulatorContinue<List<ResolveResult>> {
        val element = assign.element
        val globalSearchScope = globalSearchScope(element)
        val resolveResultList = mutableListOf<ResolveResult>()

        val `continue` = StubIndex.getInstance().processElements(
            AllName.KEY,
            "assign_action",
            element.project,
            globalSearchScope,
            NamedElement::class.java
        ) { namedElement ->
            // use `StubBased<*>` to ignore decompiled
            if (namedElement is StubBased<*>) {
                val accumulatorContinue =
                    resolveInCallDefinitionClause(assign, incompleteCode, namedElement, emptyList())
                resolveResultList.addAll(accumulatorContinue.accumulator)

                accumulatorContinue.`continue`
            } else {
                true
            }
        }

        return AccumulatorContinue(resolveResultList, `continue`)
    }

    private fun resolveMyself(assign: Assign, incompleteCode: Boolean): AccumulatorContinue<List<ResolveResult>> {
        val element = assign.element
        val globalSearchScope = globalSearchScope(element)
        val resolveResultList = mutableListOf<ResolveResult>()

        val `continue` = StubIndex.getInstance().processElements(
            AllName.KEY,
            "render_pending_components",
            element.project,
            globalSearchScope,
            NamedElement::class.java
        ) { namedElement ->
            // use `StubBased<*>` to ignore decompiled
            if (namedElement is StubBased<*>) {
                val accumulatorContinue =
                    resolveInRenderPendingComponentsClause(assign, incompleteCode, namedElement, emptyList())
                resolveResultList.addAll(accumulatorContinue.accumulator)

                accumulatorContinue.`continue`
            } else {
                true
            }
        }

        return AccumulatorContinue(resolveResultList, `continue`)
    }

    private fun resolveInRenderPendingComponentsClause(
        assign: Assign,
        incompleteCode: Boolean,
        callDefinitionClause: Call,
        initial: List<ResolveResult>
    ): AccumulatorContinue<List<ResolveResult>> =
        resolveInCallDefinitionClause(assign, incompleteCode, callDefinitionClause, initial, ::resolveMyself)

    private fun resolveMyself(
        assign: Assign,
        incompleteCode: Boolean,
        element: PsiElement,
        initial: List<ResolveResult>
    ): AccumulatorContinue<List<ResolveResult>> =
        when (val expression = element.stripAccessExpressionAndParentheses()) {
            is ElixirList, is ElixirStabBody, is ElixirTuple -> {
                expression.childExpressionsFoldWhile(forward = false, initial = initial) { child, accumulator ->
                    resolveMyself(assign, incompleteCode, child, accumulator)
                }
            }

            is ElixirAnonymousFunction -> resolveMyself(assign, incompleteCode, expression.stab, initial)
            is Match -> {
                val rightOperand = expression.rightOperand()

                if (rightOperand != null) {
                    resolveMyself(assign, incompleteCode, rightOperand, initial)
                } else {
                    AccumulatorContinue(initial, true)
                }
            }

            // No operation assigns
            is Operation -> AccumulatorContinue(initial, true)

            is Call -> {
                val arguments = expression.finalArguments()

                val argumentsAccumulatorContinue = arguments?.foldWhile(initial) { argument, accumulator ->
                    resolveMyself(assign, incompleteCode, argument, accumulator)
                } ?: AccumulatorContinue(initial, true)

                if (argumentsAccumulatorContinue.`continue`) {
                    val stab = expression.doBlock?.stab

                    if (stab != null) {
                        resolveMyself(assign, incompleteCode, stab, argumentsAccumulatorContinue.accumulator)
                    } else {
                        argumentsAccumulatorContinue
                    }
                } else {
                    argumentsAccumulatorContinue
                }
            }

            is ElixirMapOperation -> resolveMyself(assign, incompleteCode, expression.mapArguments, initial)
            is ElixirMapArguments ->
                MapEntries(expression)
                    .takeUnless { it.isUpdate }
                    ?.pairs
                    .orEmpty()
                    .foldWhile(initial) { pair, accumulator ->
                        val name = (pair.key as? EntryKey.Atom)?.name

                        resolved(accumulator, nameResult(assign, name, pair.keyElement))
                    }

            is ElixirStab -> {
                val stabBody = expression.stabBody

                if (stabBody != null) {
                    resolveMyself(assign, incompleteCode, stabBody, initial)
                } else {
                    expression.stabOperationList.foldWhile(initial) { stabOperation, accumulator ->
                        resolveMyself(assign, incompleteCode, stabOperation, accumulator)
                    }
                }
            }

            is ElixirStabOperation -> {
                val rightOperand = expression.rightOperand()

                if (rightOperand != null) {
                    resolveMyself(assign, incompleteCode, rightOperand, initial)
                } else {
                    AccumulatorContinue(initial, true)
                }
            }

            is QuotableKeywordList ->
                expression.quotableKeywordPairList().foldWhile(initial) { keywordPair, accumulator ->
                    resolveMyself(assign, incompleteCode, keywordPair, accumulator)
                }

            is QuotableKeywordPair -> resolveMyself(assign, incompleteCode, expression.keywordKey, initial)
            is ElixirKeywordKey -> resolved(initial, nameResult(assign, quotedAtomValue(expression), expression))

            // Anything else assigns nothing; keep looking
            else -> AccumulatorContinue(initial, true)
        }

    private fun resolveInCallDefinitionClause(
        assign: Assign,
        incompleteCode: Boolean,
        callDefinitionClause: Call,
        initial: List<ResolveResult>,
        resolveInExpression: (
            assign: Assign,
            incompleteCode: Boolean,
            expression: PsiElement,
            initial: List<ResolveResult>
        ) -> AccumulatorContinue<List<ResolveResult>>
    ): AccumulatorContinue<List<ResolveResult>> =
        callDefinitionClause
            .doBlock
            ?.stab
            ?.stabBody
            ?.let { resolveInExpression(assign, incompleteCode, it, initial) }
            ?: AccumulatorContinue(initial, true)

    private fun globalSearchScope(element: PsiElement): GlobalSearchScope {
        val project = element.project

        // MUST use `originalFile` to get the PsiFile with a VirtualFile for decompiled elements
        return element.containingFile.originalFile.virtualFile?.let { elementVirtualFile ->
            LibraryScopeCache.getInstance(project).getLibraryScope(elementVirtualFile)
        } ?: GlobalSearchScope.allScope(project)
    }
}
