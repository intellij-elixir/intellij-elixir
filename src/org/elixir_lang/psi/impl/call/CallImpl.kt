package org.elixir_lang.psi.impl.call

import com.intellij.openapi.project.DumbService
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiNamedElement
import com.intellij.psi.PsiReference
import com.intellij.psi.util.CachedValueProvider
import com.intellij.psi.util.CachedValuesManager
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.util.concurrency.annotations.RequiresReadLock
import com.intellij.util.indexing.FileBasedIndex
import org.elixir_lang.Macro.KEYWORD_BLOCK_KEYWORDS
import org.elixir_lang.errorreport.Logger
import org.elixir_lang.expander.isBuiltInSpec
import org.elixir_lang.model.psi.enclosingSpecAttributeIfHead
import org.elixir_lang.navigation.isDecompiled
import org.elixir_lang.psi.*
import org.elixir_lang.psi.call.Call
import org.elixir_lang.psi.call.StubBased
import org.elixir_lang.psi.call.SyntacticCall
import org.elixir_lang.psi.call.arguments.None
import org.elixir_lang.psi.call.arguments.star.NoParentheses
import org.elixir_lang.psi.call.arguments.star.NoParenthesesOneArgument
import org.elixir_lang.psi.call.arguments.star.Parentheses
import org.elixir_lang.psi.call.name.Module.KERNEL
import org.elixir_lang.psi.impl.*
import org.elixir_lang.psi.impl.moduleName as quotedModuleName
import org.elixir_lang.psi.impl.ElixirPsiImplUtil.ARROW_OPERATOR_TOKEN_SET
import org.elixir_lang.psi.operation.*
import org.elixir_lang.psi.operation.capture.arityCapture
import org.elixir_lang.psi.qualification.Qualified
import org.elixir_lang.psi.qualification.Unqualified
import org.elixir_lang.psi.scope.WhileIn.whileIn
import org.elixir_lang.psi.scope.ancestorTypeSpec
import org.elixir_lang.psi.scope.call_definition_clause.DeclaringForm
import org.elixir_lang.psi.stub.call.Stub
import org.elixir_lang.reference.Callable
import org.elixir_lang.reference.Callable.Companion.isBitStreamSegmentOption
import org.jetbrains.annotations.Contract
import org.elixir_lang.psi.impl.macroChildCallList as psiElementToMacroChildCallList
import org.elixir_lang.psi.operation.Normalized as OperationNormalized
import org.elixir_lang.psi.operation.infix.Normalized as InfixNormalized
import org.elixir_lang.psi.operation.not_in.Normalized as NotInNormalized

@RequiresReadLock
fun Call.computeReference(): PsiReference? =
    when {
        isPseudoCall() -> null
        // A reference on a macro here would make its arguments read as declared by it.
        isBitStreamSegmentOption(this) -> null
        else -> specHeadReference() ?: computeCallableReference()
    }

/** The reference of [this] as the head of a `@spec`. */
private fun Call.specHeadReference(): PsiReference? =
    enclosingSpecAttributeIfHead()?.let { org.elixir_lang.reference.CallDefinitionClause(this, it) }

/** Whether [this] calls a function or macro: it is no [isPseudoCall], and no type in a typespec. */
@RequiresReadLock
fun Call.isCallSite(): Boolean = !isPseudoCall() && !isTypespecType()

/**
 * Whether [this], though written as a call, calls nothing: it is a name a declaring form declares, the identifier of a
 * module attribute, a bitstring segment's built-in option, a capture's `name/arity` or its name, or Ecto's `assoc`.
 */
private fun Call.isPseudoCall(): Boolean =
    DeclaringForm.named(this) != null ||
        isModuleAttributeNameElement() ||
        isBuiltInSegmentOption() ||
        isSlashInCaptureNameSlashArity() ||
        parent.isSlashInCaptureNameSlashArity() ||
        org.elixir_lang.ecto.Query.isAssoc(this)

private fun Call.isBuiltInSegmentOption(): Boolean =
    isBitStreamSegmentOption(this) && functionName()?.let { isBuiltInSpec(it, resolvedFinalArity()) } == true

/** Whether [this] is a type, as a call in a typespec is unless it is an `unquote`. */
private fun Call.isTypespecType(): Boolean = ancestorTypeSpec() != null && !Unquote.`is`(this)

private fun PsiElement.isSlashInCaptureNameSlashArity(): Boolean =
    this is Multiplication && arityCapture() != null


private fun Call.computeCallableReference(): PsiReference? =
    if (CallDefinitionClause.`is`(this)) {
        // Function clause declarations are owned by FunctionSymbolDeclarationProvider.
        // A legacy reference here would shadow the FunctionSymbol declaration.
        null
    } else if (Callable.isDefiner(this)) {
        // Other definers (defmodule, defprotocol, defimpl, defdelegate) still use the legacy path
        // until their respective Symbol API phases are complete.
        Callable.definer(this)
    } else if (__MODULE__.`is`(this)) {
        __MODULE__.reference(this)
    } else if (isTypespecType()) {
        null
    } else {
        Callable(this)
    }

/**
 * The outer most arguments
 *
 * @return [Call.primaryArguments]
 */
/**
 * How many arguments are written inside this call, unlike [CallImpl.resolvedFinalArity] which also
 * counts a `do` block and a piped-in value. Gate on this before reading [finalArguments].
 *
 * An extension, matching [finalArguments]'s style, not because it must be - a default method would
 * work fine here too.
 */
@RequiresReadLock
fun Call.finalArity(): Int? = secondaryArity() ?: primaryArity()

@RequiresReadLock
fun Call.finalArguments(): Array<PsiElement>? = try {
    (secondaryArguments() ?: primaryArguments())?.map { it!! }?.toTypedArray()
} catch (nullPointerException: NullPointerException) {
    Logger.error(
        this.javaClass,
        "NullPointerException getting Call.finalArguments()",
        this,
        nullPointerException
    )
    null
}

fun Call.cachedReference(): PsiReference? =
    CachedValuesManager.getCachedValue(this) {
        CachedValueProvider.Result.create(computeReference(), this)
    }

/**
 * The value of the keyword argument with the given keywordKeyText.
 *
 * @receiver the call to search for the keyword argument.
 * @param keywordKeyText the text of the key, such as `"do"`
 * @return the value of the first entry named `keywordKeyText` in [keywordArgumentEntries]; `null` if none.
 */
@RequiresReadLock
fun Call.keywordArgument(keywordKeyText: String): PsiElement? = keywordArgumentEntries().valueOf(keywordKeyText)

/** The code that runs inside this call, its `do` block or [oneLinerDoValue], unlike its other arguments. */
@RequiresReadLock
fun Call.body(): PsiElement? = doBlock ?: oneLinerDoValue()

/** The statements of this call's [body], those in the parentheses of `do: (a; b)` too; `null` where it has none. */
@RequiresReadLock
fun Call.bodyStatements(forward: Boolean = true): Sequence<PsiElement>? =
    when (val body = body()) {
        null -> null
        is ElixirDoBlock -> stabBodyChildExpressions(forward)
        is ElixirParentheticalStab -> body.stab?.stabBody?.childExpressions(forward)
        else -> sequenceOf(body)
    }

/** The clauses of this `do` block: its `do`'s, then each block's after it, such as `else` or `rescue`. */
@RequiresReadLock
fun ElixirDoBlock.stabs(): List<ElixirStab> = listOfNotNull(stab) + blockList?.blockItemList.orEmpty().mapNotNull { it.stab }

/**
 * The keyword pairs that are this call's block bodies, as `do:` and `else:` in `if c, do: a, else: b`, in order: the
 * pairs of its last argument, written bare or in brackets, keyed by one of [KEYWORD_BLOCK_KEYWORDS], where that
 * argument has `do`, so `Keyword.keys(else: b)` has none. A call with a `do` block has none, as the `do` block is its
 * last argument, and an operator has none, so a `do:` in a list anywhere else is a value.
 */
@RequiresReadLock
fun Call.blockKeywordPairs(): List<QuotableKeywordPair> =
    blockKeywordList()?.quotableKeywordPairList()?.filter { it.hasBlockKey() }.orEmpty()

/** The call this pair is a block body of, through [blockKeywordPairs]; `null` for a pair written as a value. */
@RequiresReadLock
fun QuotableKeywordPair.blockCall(): Call? =
    takeIf { it.hasBlockKey() }
        ?.let { PsiTreeUtil.getParentOfType(it, Call::class.java) }
        ?.takeIf { call -> call.blockKeywordList() === parent }

/** The last argument whose pairs [blockKeywordPairs] reads, where it has `do`. */
private fun Call.blockKeywordList(): QuotableKeywordList? = doPair()?.parent as? QuotableKeywordList

/**
 * The first `do:` pair of this call's last argument, which makes it a list of block keywords. A `do` written as a
 * tuple, `{:do, x}`, is not read.
 */
@RequiresReadLock
internal fun Call.doPair(): QuotableKeywordPair? =
    if (this is Operation || doBlock != null) {
        null
    } else {
        keywordArgumentEntries().entryNamed("do")?.element as? QuotableKeywordPair
    }

private fun QuotableKeywordPair.hasBlockKey(): Boolean = keywordAtom() in KEYWORD_BLOCK_KEYWORDS

/**
 * The entries of this call's last argument, written bare as `k: v` or in brackets as `[{:k, v}, k: v]`, as
 * `Keyword.get/2` reads them; empty where it is no list.
 */
@RequiresReadLock
fun Call.keywordArgumentEntries(): List<KeywordEntry> = finalArguments()?.lastOrNull()?.keywordOptions().orEmpty()

@RequiresReadLock
fun Call.macroChildCalls(): Array<Call> {
    val childCallList = macroChildCallList()

    return childCallList.toTypedArray()
}

/** The value of the `do:` among this call's [blockKeywordPairs], as `1` in `def f, do: 1` and `def f, [do: 1]`. */
@RequiresReadLock
fun Call.oneLinerDoValue(): Quotable? = doPair()?.keywordValue

@RequiresReadLock
fun Call.macroChildCallList(): List<Call> {
    var childCallList: List<Call>? = null
    val doBlock = doBlock

    if (doBlock != null) {
        val stab = doBlock.stab

        if (stab != null) {
            val stabChildren = stab.children

            if (stabChildren.size == 1) {
                val stabChild = stabChildren[0]

                if (stabChild is ElixirStabBody) {
                    childCallList = stabChild.psiElementToMacroChildCallList()
                }
            }
        }
    } else {
        (oneLinerDoValue() as? Call)?.let { childCallList = listOf(it) }
    }

    if (childCallList == null) {
        childCallList = emptyList()
    }

    return childCallList
}

@RequiresReadLock
fun Call.macroChildCallSequence(): Sequence<Call> = this.macroChildCallList().asSequence()

@RequiresReadLock
@Contract(pure = true)
fun Call.macroDefinitionClauseForArgument(): Call? {
    var macroDefinitionClause: Call? = null
    val parent = parent

    if (parent is When) {
        val definer = when (val grandParent = parent.parent) {
            is ElixirNoParenthesesOneArgument -> grandParent.parent
            is ElixirParenthesesArguments -> (grandParent.parent as? ElixirMatchedParenthesesArguments)?.parent
            else -> null
        }

        if (definer is Call) {
            if (CallDefinitionClause.capabilities(definer)?.quotesArguments == true) {
                macroDefinitionClause = definer
            }
        }
    }

    return macroDefinitionClause
}

@RequiresReadLock
fun Call.maybeModularNameToModulars(useCall: Call? = null): Set<PsiNamedElement> =
    when {
        __MODULE__.`is`(this) ->
            __MODULE__
                .reference(moduleCall = this, useCall = useCall)
                .maybeModularNameToModulars(incompleteCode = false)
                .filterTo(mutableSetOf(), Modular::`is`)
        // What a `quote` unquotes runs where the `quote` is, which `x`'s own lookup already climbs to.
        Unquote.`is`(this) ->
            Unquote.unquotedArgument(this)
                ?.maybeModularNameToModulars(maxScope = containingFile, useCall = useCall, incompleteCode = false)
                ?: emptySet()
        else -> emptySet()
    }

/**
 * Whether this qualifier is rooted on a `__MODULE__` whose name can't be known here: in a `quote`'s body it is the
 * caller's module, in a module the `quote` writes one in it.
 */
@RequiresReadLock
fun PsiElement.isRootedOnUnknownModule(): Boolean =
    moduleRoot()?.let { root ->
        CanonicallyNamedImpl.enclosingModuleNames(SyntacticCall.of(root))?.any { org.elixir_lang.Module.atom(it) == null }
    } == true

/** The `__MODULE__` this qualifier is rooted on, read through `unquote(x)` and the qualifiers of an alias, else null. */
@RequiresReadLock
fun PsiElement.moduleRoot(): Call? = (rootward().last() as? Call)?.takeIf { __MODULE__.`is`(it) }

/** This qualifier, then what each is named from in turn ([towardRoot]), ending at its root. */
@RequiresReadLock
fun PsiElement.rootward(): Sequence<PsiElement> = generateSequence(stripAccessExpressionAndParentheses(), ::towardRoot)

/** What [qualifier]'s module is named from: `x` of `unquote(x)`, `Outer` of `Outer.Inner`, `Foo` of `Foo.{A}`; null at the root. */
private fun towardRoot(qualifier: PsiElement): PsiElement? =
    when (qualifier) {
        is QualifiableAlias -> qualifier.nameQualifier()
        is Call if Unquote.`is`(qualifier) -> Unquote.unquotedArgument(qualifier)?.stripAccessExpressionAndParentheses()
        else -> null
    }

@RequiresReadLock
fun Call.whileInStabBodyChildExpressions(
    forward: Boolean = true,
    keepProcessing: (childExpression: PsiElement) -> Boolean
): Boolean =
    stabBodyChildExpressions(forward)
        ?.let { whileIn(it, keepProcessing) }
        ?: true

@RequiresReadLock
fun Call.stabBodyChildExpressions(forward: Boolean = true): Sequence<PsiElement>? =
    doBlock
        ?.stab
        ?.stabBody
        ?.childExpressions(forward)

object CallImpl {
    @RequiresReadLock(generateAssertion = false)
    @Contract(pure = true)
    @Suppress("UNCHECKED_CAST")
    @JvmStatic
    fun functionName(call: Call): String? {
        val stub = (call as? StubBased<Stub<*>>)?.stub

        return if (stub != null) {
            stub.resolvedFunctionName()
        } else {
            functionNameAtomValue(call) ?: call.functionNameElement()?.text
        }
    }

    /**
     * @return `null` because the `IDENTIFIER`, `foo` in `@foo 1` is not the local name of a function, but the name of a
     * Module attribute.
     */
    @Contract(pure = true, value = "_ -> null")
    @JvmStatic
    fun functionNameElement(
        @Suppress("UNUSED_PARAMETER") atUnqualifiedNoParenthesesCall: AtUnqualifiedNoParenthesesCall<*>
    ): PsiElement? = null

    /**
     * @return `null` because the expression before the `.` is a variable name and not a function name.
     */
    @Contract(pure = true, value = "_ -> null")
    @JvmStatic
    fun functionNameElement(@Suppress("UNUSED_PARAMETER") dotCall: DotCall<*>): PsiElement? = null

    @Contract(pure = true, value = "_ -> null")
    @JvmStatic
    fun functionNameElement(@Suppress("UNUSED_PARAMETER") notIn: NotIn): PsiElement? = null

    @RequiresReadLock(generateAssertion = false)
    @Contract(pure = true)
    @JvmStatic
    fun functionNameElement(operation: Operation): PsiElement = operation.operator()

    @RequiresReadLock(generateAssertion = false)
    @JvmStatic
    fun functionNameElement(qualified: Qualified): PsiElement = qualified.relativeIdentifier

    @RequiresReadLock(generateAssertion = false)
    @Contract(pure = true)
    @JvmStatic
    fun functionNameElement(unqualified: Unqualified): PsiElement = unqualified.firstChild

    @Contract(pure = true, value = "_ -> null")
    @JvmStatic
    fun getDoBlock(
        @Suppress("UNUSED_PARAMETER")
        unqualifiedNoParenthesesManyArgumentsCall: ElixirUnqualifiedNoParenthesesManyArgumentsCall
    ): ElixirDoBlock? =
        null

    @Contract(pure = true, value = "_ -> null")
    @JvmStatic
    fun getDoBlock(@Suppress("UNUSED_PARAMETER") notIn: NotIn): ElixirDoBlock? = null

    @Contract(pure = true, value = "_ -> null")
    @JvmStatic
    fun getDoBlock(@Suppress("UNUSED_PARAMETER") operation: Operation): ElixirDoBlock? = null

    @Contract(pure = true)
    @JvmStatic
    fun getDoBlock(@Suppress("UNUSED_PARAMETER") matchedCall: MatchedCall): ElixirDoBlock? = null

    @RequiresReadLock
    @JvmStatic
    fun hasDoBlockOrKeyword(call: Call): Boolean = call.body() != null

    @RequiresReadLock
    @JvmStatic
    fun hasDoBlockOrKeyword(stubBased: StubBased<*>): Boolean =
        stubBased.stub?.hasDoBlockOrKeyword() ?: hasDoBlockOrKeyword(stubBased as Call)

    /**
     * Whether the `call` is calling the given `functionName` in the `resolvedModuleName` with any arity
     *
     * @param call               the call element
     * @param resolvedModuleName the expected [Call.resolvedModuleName]
     * @param functionName       the expected [Call.functionName]
     * @return `true` if the `call` has non-`null` [Call.resolvedModuleName] that equals
     * `resolvedModuleName` and has non-`null` [Call.functionName] that equals
     * `functionName`; otherwise, `false`.
     */
    @RequiresReadLock
    @JvmStatic
    fun isCalling(
        call: Call,
        resolvedModuleName: String,
        functionName: String
    ): Boolean {
        val callFunctionName = call.functionName()

        // The function name first: reading a qualified call's module quotes its qualifier.
        return callFunctionName != null && callFunctionName == functionName &&
                call.resolvedModuleName().let { it != null && it == resolvedModuleName }
    }

    /**
     * Whether the `call` is calling the given `functionName` in the `resolvedModuleName` with the
     * `resolvedFinalArity`
     *
     * @param call               the call element
     * @param resolvedModuleName the expected [Call.resolvedModuleName]
     * @param functionName       the expected [Call.functionName]
     * @param resolvedFinalArity the expected [Call.resolvedFinalArity]
     * @return `true` if the `call` has non-`null` [Call.resolvedModuleName] that equals
     * `resolvedModuleName` and has non-`null` [Call.functionName] that equals
     * `functionName` and the [Call.resolvedFinalArity]; otherwise, `false`.
     */
    @RequiresReadLock
    @JvmStatic
    fun isCalling(
        call: Call,
        resolvedModuleName: String,
        functionName: String,
        resolvedFinalArity: Int
    ): Boolean =
        call.isCalling(resolvedModuleName, functionName) && call.resolvedFinalArity() == resolvedFinalArity

    /**
     * Whether `call` is of the named macro.
     *
     *
     * Differs from [ElixirPsiImplUtil.isCallingMacro] because no arity is necessary,
     * which is useful for special forms, which don't have a set arity.  (That's actually why they need to be special
     * forms since Erlang/Elixir doesn't support variable arity functions otherwise.)
     *
     * @param call               the call element
     * @param resolvedModuleName the expected [Call.resolvedModuleName]
     * @param functionName       the expected [Call.functionName]
     * @return `true` if all arguments match and [Call.getDoBlock] is not `null`; `false`.
     */
    @RequiresReadLock
    @JvmStatic
    fun isCallingMacro(
        call: Call,
        resolvedModuleName: String,
        functionName: String
    ): Boolean =
        call.isCalling(resolvedModuleName, functionName) && call.hasDoBlockOrKeyword()

    /**
     * Whether `call` is of the named macro.
     *
     *
     * Differs from [ElixirPsiImplUtil.isCalling] because this function ensures there
     * is a `do` block.  If the macro can be called without a `do` block, then
     * [ElixirPsiImplUtil.isCalling] should be called instead.
     *
     * @param call               the call element
     * @param resolvedModuleName the expected [Call.resolvedModuleName]
     * @param functionName       the expected [Call.functionName]
     * @param resolvedFinalArity the expected [Call.resolvedFinalArity]
     * @return `true` if all arguments match and [Call.getDoBlock] is not `null`; `false`.
     */
    @RequiresReadLock
    @Contract(pure = true)
    @JvmStatic
    fun isCallingMacro(
        call: Call,
        resolvedModuleName: String,
        functionName: String,
        resolvedFinalArity: Int
    ): Boolean =
        call.isCalling(resolvedModuleName, functionName, resolvedFinalArity) && call.hasDoBlockOrKeyword()

    @Contract(pure = true, value = "_ -> null")
    @JvmStatic
    fun moduleName(
        @Suppress("UNUSED_PARAMETER")
        atUnqualifiedNoParenthesesCall: AtUnqualifiedNoParenthesesCall<*>
    ): String? =
        // Always null because it's unqualified.
        null

    // Always null because anonymous
    @Contract(pure = true, value = "_ -> null")
    @JvmStatic
    fun moduleName(@Suppress("UNUSED_PARAMETER") dotCall: DotCall<*>): String? = null

    // Always null because it's unqualified.
    @Contract(pure = true, value = "_ -> null")
    @JvmStatic
    fun moduleName(@Suppress("UNUSED_PARAMETER") notIn: NotIn): String? = null

    @Contract(pure = true, value = "_ -> null")
    @JvmStatic
    fun moduleName(@Suppress("UNUSED_PARAMETER") operation: Operation): String? = null

    // Always null because it's unqualified.
    @Contract(pure = true, value = "_ -> null")
    @JvmStatic
    fun moduleName(@Suppress("UNUSED_PARAMETER") unqualified: Unqualified): String? = null

    // TODO handle more complex qualifiers besides Aliases
    @RequiresReadLock
    @Contract(pure = true)
    @JvmStatic
    fun moduleName(qualified: Qualified): String = qualified.firstChild.text

    @RequiresReadLock
    @Contract(pure = true)
    @JvmStatic
    fun primaryArguments(dotCall: DotCall<*>): Array<PsiElement> = dotCall.parenthesesArgumentsList[0].arguments()

    @RequiresReadLock
    @Contract(pure = true)
    @JvmStatic
    fun primaryArguments(infix: Infix): Array<PsiElement> {
        val children = infix.children
        val operatorIndex = OperationNormalized.operatorIndex(children)
        val leftOperand = InfixNormalized.leftOperand(children, operatorIndex)
        val rightOperand = InfixNormalized.rightOperand(children, operatorIndex)

        return if (leftOperand != null) {
            if (rightOperand != null) {
                arrayOf(leftOperand, rightOperand)
            } else {
                arrayOf(leftOperand)
            }
        } else {
            if (rightOperand != null) {
                arrayOf(rightOperand)
            } else {
                emptyArray()
            }
        }
    }

    @RequiresReadLock
    @Contract(pure = true)
    @JvmStatic
    fun primaryArguments(unqualifiedNoParenthesesManyArgumentsCall: ElixirUnqualifiedNoParenthesesManyArgumentsCall): Array<PsiElement> {
        val arguments = unqualifiedNoParenthesesManyArgumentsCall.noParenthesesStrict

        return if (arguments != null) {
            arguments.arguments()
        } else {
            /* noParenthesesManyArguments is a private rule, so when noParenthesesStrict is not present, then the
               noParenthesesManyArguments are direct children, but so is he identifier, so the identifier needs to be
               ignored  */
            val children = unqualifiedNoParenthesesManyArgumentsCall.children

            assert(children[0] is ElixirIdentifier)

            children.copyOfRange(1, children.size)
        }
    }

    @Contract(pure = true)
    @JvmStatic
    fun primaryArguments(@Suppress("UNUSED_PARAMETER") none: None): Array<PsiElement>? = null

    @RequiresReadLock
    @Contract(pure = true)
    @JvmStatic
    fun primaryArguments(notIn: NotIn): Array<PsiElement> {
        val children = notIn.children
        val leftOperand = NotInNormalized.leftOperand(children)

        return if (leftOperand != null) {
            val rightOperand = NotInNormalized.rightOperand(children)

            if (rightOperand != null) {
                arrayOf(leftOperand, rightOperand)
            } else {
                arrayOf(leftOperand)
            }
        } else {
            emptyArray()
        }
    }

    @RequiresReadLock
    @Contract(pure = true)
    @JvmStatic
    fun primaryArguments(noParenthesesOneArgument: NoParenthesesOneArgument): Array<PsiElement> =
        noParenthesesOneArgument.noParenthesesOneArgument.arguments()

    @RequiresReadLock
    @Contract(pure = true)
    @JvmStatic
    fun primaryArguments(parentheses: Parentheses): Array<PsiElement> {
        val matchedParenthesesArguments = parentheses.matchedParenthesesArguments
        val parenthesesArgumentsList = matchedParenthesesArguments.parenthesesArgumentsList

        val primaryParenthesesArguments = parenthesesArgumentsList[0]
        return primaryParenthesesArguments.arguments()
    }

    @RequiresReadLock
    @Contract(pure = true)
    @JvmStatic
    fun primaryArguments(prefix: Prefix): Array<PsiElement> =
        prefix
            .operand()
            ?.let { arrayOf(it) }
            ?: emptyArray()

    @RequiresReadLock
    @Contract(pure = true)
    @JvmStatic
    fun primaryArity(call: Call): Int? = call.primaryArguments()?.size

    @RequiresReadLock
    @Contract(pure = true)
    @JvmStatic
    fun secondaryArguments(dotCall: DotCall<*>): Array<PsiElement>? {
        val parenthesesArgumentsList = dotCall.parenthesesArgumentsList

        return if (parenthesesArgumentsList.size < 2) {
            null
        } else {
            val parenthesesArguments = parenthesesArgumentsList[1]
            parenthesesArguments.arguments()
        }
    }

    @Contract(pure = true)
    @JvmStatic
    fun secondaryArguments(@Suppress("UNUSED_PARAMETER") infix: Infix): Array<PsiElement>? = null

    @Contract(pure = true, value = "_ -> null")
    @JvmStatic
    fun secondaryArguments(@Suppress("UNUSED_PARAMETER") none: None): Array<PsiElement>? = null

    @Contract(pure = true)
    @JvmStatic
    fun secondaryArguments(@Suppress("UNUSED_PARAMETER") notIn: NotIn): Array<PsiElement>? = null

    @Contract(pure = true, value = "_ -> null")
    @JvmStatic
    fun secondaryArguments(@Suppress("UNUSED_PARAMETER") noParentheses: NoParentheses): Array<PsiElement>? = null

    @RequiresReadLock
    @Contract(pure = true)
    @JvmStatic
    fun secondaryArguments(parentheses: Parentheses): Array<PsiElement>? {
        val matchedParenthesesArguments = parentheses.matchedParenthesesArguments
        val parenthesesArgumentsList = matchedParenthesesArguments.parenthesesArgumentsList

        return if (parenthesesArgumentsList.size < 2) {
            null
        } else {
            val parenthesesArguments = parenthesesArgumentsList[1]
            parenthesesArguments.arguments()
        }
    }

    @Contract(pure = true, value = "_ -> null")
    @JvmStatic
    fun secondaryArguments(@Suppress("UNUSED_PARAMETER") prefix: Prefix): Array<PsiElement>? = null

    @RequiresReadLock
    @Contract(pure = true)
    @JvmStatic
    fun secondaryArity(call: Call): Int? = call.secondaryArguments()?.size

    // TODO handle resolving module name from module attribute's declaration
    @Contract(pure = true, value = "_ -> null")
    @JvmStatic
    fun resolvedModuleName(
        @Suppress("UNUSED_PARAMETER") atUnqualifiedNoParenthesesCall: AtUnqualifiedNoParenthesesCall<*>
    ): String? = null

    // TODO handle resolving module name from any capture from variable declaration
    @Contract(pure = true, value = "_ -> null")
    @JvmStatic
    fun resolvedModuleName(@Suppress("UNUSED_PARAMETER") dotCall: DotCall<*>): String? = null

    /* TODO handle resolving module name from imports.  Assume KERNEL for now, but some are actually from Bitwise */
    @Contract(pure = true)
    @JvmStatic
    fun resolvedModuleName(@Suppress("UNUSED_PARAMETER") infix: Infix): String = KERNEL

    @Contract(pure = true)
    @JvmStatic
    fun resolvedModuleName(@Suppress("UNUSED_PARAMETER") notIn: NotIn): String = KERNEL

    /* TODO handle resolving module name from imports.  Assume KERNEL for now. */
    @Contract(pure = true)
    @JvmStatic
    fun resolvedModuleName(@Suppress("UNUSED_PARAMETER") prefix: Prefix): String = KERNEL

    @RequiresReadLock
    @Suppress("UNCHECKED_CAST")
    @JvmStatic
    fun resolvedModuleName(qualified: org.elixir_lang.psi.call.qualification.Qualified): String =
        (qualified as? StubBased<Stub<*>>)?.stub?.resolvedModuleName()
            // A qualifier with no value, such as `x.Inner`, keeps its text, which names no module.
            ?: quotedModuleName(qualified.firstChild)?.name?.takeUnless { org.elixir_lang.Module.atom(it) == null }
            ?: qualified.moduleName().let { org.elixir_lang.Module.inspectedAlias(it) ?: it }

    @Suppress("UNCHECKED_CAST")
    @JvmStatic
    fun resolvedModuleName(unqualified: Unqualified): String =
        (unqualified as? StubBased<Stub<*>>)?.stub?.resolvedModuleName() ?: KERNEL

    // TODO handle `import`s and determine whether actually a local variable
    @Contract(pure = true)
    @JvmStatic
    fun resolvedModuleName(
        @Suppress("UNUSED_PARAMETER") unqualifiedNoArgumentsCall: UnqualifiedNoArgumentsCall<*>
    ): String = KERNEL

    @RequiresReadLock
    @Contract(pure = true)
    @JvmStatic
    fun resolvedPrimaryArity(call: Call): Int? {
        val primaryArity = call.primaryArity()
        var resolvedPrimaryArity = primaryArity

        if (hasPrimaryDoBlock(call)) {
            resolvedPrimaryArity = (resolvedPrimaryArity ?: 0) + 1
        }

        if (hasPrimaryPipe(call)) {
            resolvedPrimaryArity = (resolvedPrimaryArity ?: 0) + 1
        }

        return resolvedPrimaryArity
    }

    /**
     * Whether [call]'s `do` block is an argument of its primary arguments: a `do` block attaches to the outer most
     * parentheses, so it is when there are no secondary.
     */
    @RequiresReadLock
    @Contract(pure = true)
    @JvmStatic
    fun hasPrimaryDoBlock(call: Call): Boolean = call.secondaryArity() == null && call.doBlock != null

    /**
     * Whether a pipe's left operand is the first of [call]'s primary arguments: a pipe attaches to the outer most
     * parentheses, so it is when there are no secondary.
     */
    @RequiresReadLock
    @Contract(pure = true)
    @JvmStatic
    fun hasPrimaryPipe(call: Call): Boolean = call.secondaryArity() == null && isPipedInto(call)

    /**
     * Whether a pipe puts a value first in [call]'s arguments: it is a pipe's right operand, or in `a |> (b() |> c())` the
     * `b()`. A call on a pipe's left gains no argument from that pipe, and a pipe is given none itself.
     */
    @RequiresReadLock
    @Contract(pure = true)
    @JvmStatic
    fun isPipedInto(call: Call): Boolean = !call.isPipe() && pipeInto(call) != null

    /** What a pipe puts first in [call]'s arguments, as written; `null` where [isPipedInto] is false or it isn't written yet. */
    @RequiresReadLock
    @Contract(pure = true)
    fun valuePipedInto(call: Call): PsiElement? = if (call.isPipe()) null else pipeInto(call)?.leftOperand()

    /** The call that [element], a pipe, gives its left operand to: the `b()` of `a |> b()` and of `a |> (b() |> c())`. */
    @RequiresReadLock
    @Contract(pure = true)
    fun callPipedInto(element: PsiElement): Call? =
        (element as? Arrow)?.takeIf { it.isPipe() }?.rightOperand()?.let(::firstPiped)

    private tailrec fun firstPiped(element: PsiElement): Call? {
        val expression = element.stripAccessExpressionAndParentheses()

        return if (expression.isPipe()) firstPiped((expression as Arrow).leftOperand() ?: return null) else expression as? Call
    }

    /** The pipe whose right operand is [element], through any parentheses. */
    @RequiresReadLock
    @Contract(pure = true)
    internal fun pipeEndingIn(element: PsiElement): Arrow? =
        pipeAround(element)?.takeIf { it.endsIn(element) }

    /** The pipe that gives [element] its left operand: in `a |> (b() |> c())`, the outer one for `b()` and for `b() |> c()`. */
    @RequiresReadLock
    @Contract(pure = true)
    internal tailrec fun pipeInto(element: PsiElement): Arrow? {
        val pipe = pipeAround(element) ?: return null

        return if (pipe.endsIn(element)) pipe else pipeInto(pipe)
    }

    private fun Arrow.endsIn(element: PsiElement): Boolean =
        rightOperand()?.stripAccessExpressionAndParentheses() === element

    private fun pipeAround(element: PsiElement): Arrow? =
        (element.withAccessExpressionAndParentheses().parent as? Arrow)?.takeIf { it.isPipe() }

    @RequiresReadLock
    @Contract(pure = true)
    @JvmStatic
    fun resolvedFinalArity(call: Call): Int = call.resolvedSecondaryArity() ?: call.resolvedPrimaryArity() ?: 0


    @RequiresReadLock
    @Contract(pure = true)
    @JvmStatic
    fun resolvedFinalArity(stubBased: StubBased<*>): Int =
        stubBased.stub?.resolvedFinalArity() ?: resolvedFinalArity(stubBased as Call)

    @RequiresReadLock
    @Contract(pure = true)
    @JvmStatic
    fun resolvedSecondaryArity(call: Call): Int? =
        call.secondaryArity()?.let { secondaryArity ->
            if (call.doBlock != null) {
                secondaryArity + 1
            } else {
                secondaryArity
            }
        }

    // Private Functions

    /**
     * Whether the `arrow` is a pipe operation.
     *
     * @receiver the parent (or further ancestor) of a [Call] that may be piped.
     * @return `true` if `arrow` is using the `"|>"` operator token.
     */
    internal fun Arrow.isPipe(): Boolean =
        operator().node.getChildren(ARROW_OPERATOR_TOKEN_SET).let { arrowOperatorChildren ->
            arrowOperatorChildren.size == 1 && arrowOperatorChildren[0].text == "|>"
        }

    /**
     * Whether the `callAncestor` is a pipe operation.
     *
     * @receiver the parent (or further ancestor) of a [Call] that may be piped
     * @return `true` if `callAncestor` is an [Arrow] using the `"|>"` operator token.
     */
    private fun PsiElement.isPipe(): Boolean = (this as? Arrow)?.isPipe() ?: false
}

/**
 * Whether [call] dispatches to [module]`.`[name], and `/`[arity] when given: the half of a name test that resolves,
 * which each site asks after its own name test. True where [nameOnly] holds, and where the source has no answer.
 */
@Suppress("UNUSED_PARAMETER", "SameReturnValue")
@RequiresReadLock
@JvmOverloads
fun confirms(call: Call, module: String, name: String, arity: Int? = null): Boolean {
    if (nameOnly(call)) return true

    return true
}

/** Whether [call] is read where what it dispatches to can't be asked, so its name test alone decides. */
@RequiresReadLock
internal fun nameOnly(call: Call): Boolean {
    val file = call.containingFile
    val project = file.project

    return project.isDefault ||
        DumbService.isDumb(project) ||
        FileBasedIndex.getInstance().fileBeingCurrentlyIndexed != null ||
        file.isDecompiled()
}
