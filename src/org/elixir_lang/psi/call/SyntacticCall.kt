package org.elixir_lang.psi.call

import com.intellij.psi.PsiElement
import com.intellij.psi.ResolveState
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.Module.NO_VALUE
import org.elixir_lang.expander.LexicalAliases
import org.elixir_lang.module.RegisterAttribute
import org.elixir_lang.psi.*
import org.elixir_lang.psi.__module__.enclosingQuote as enclosingQuoteOf
import org.elixir_lang.psi.__module__.enclosingQuoteOrModular as enclosingQuoteOrModularOf
import org.elixir_lang.psi.call.name.Function
import org.elixir_lang.psi.impl.ElixirPsiImplUtil
import org.elixir_lang.psi.impl.ModuleName
import org.elixir_lang.psi.impl.PsiNameIdentifierOwnerImpl
import org.elixir_lang.psi.impl.PsiNamedElementImpl
import org.elixir_lang.psi.impl.call.CallImpl
import org.elixir_lang.psi.impl.call.confirms
import org.elixir_lang.psi.impl.call.CanonicallyNamedImpl
import org.elixir_lang.psi.impl.call.blockCall
import org.elixir_lang.psi.impl.call.finalArity
import org.elixir_lang.psi.impl.call.oneLinerDoValue
import org.elixir_lang.psi.impl.elements
import org.elixir_lang.psi.impl.enclosingMacroCall
import org.elixir_lang.psi.impl.moduleName
import org.elixir_lang.psi.impl.stripAccessExpression
import org.elixir_lang.psi.impl.withAccessExpressionAndParentheses
import org.elixir_lang.psi.operation.Match
import org.elixir_lang.psi.operation.Operation
import org.elixir_lang.psi.operation.When
import org.elixir_lang.psi.stub.call.Stubbic
import org.elixir_lang.structure_view.element.CallDefinitionHead
import org.elixir_lang.structure_view.element.CallDefinitionSpecification
import org.elixir_lang.structure_view.element.Callback
import org.elixir_lang.structure_view.element.Delegation
import org.elixir_lang.structure_view.element.Type

/**
 * The view of a call that stub building gets: what the call's own text says, so no question asked through it
 * resolves a reference.
 */
interface SyntacticCall {
    enum class Shape { AT_UNQUALIFIED_NO_PARENTHESES, UNQUALIFIED_NO_ARGUMENTS, OTHER }

    val shape: Shape

    fun functionName(): String?
    fun resolvedModuleName(): String?
    fun resolvedFinalArity(): Int
    fun finalArity(): Int?
    fun hasDoBlockOrKeyword(): Boolean

    /** [CallDefinitionClause.isWrittenHead] as the call's stub keeps it; `null` without a stub, and while one is built. */
    fun stubbedWrittenHead(): Boolean?

    /** [Implementation.settledProtocol] as the call's stub keeps it; `null` without a stub, and while one is built. */
    fun stubbedSettledProtocol(): String?
    fun isCalling(resolvedModuleName: String, functionName: String): Boolean
    fun isCalling(resolvedModuleName: String, functionName: String, resolvedFinalArity: Int): Boolean
    fun isCallingMacro(resolvedModuleName: String, functionName: String): Boolean
    fun isCallingMacro(resolvedModuleName: String, functionName: String, resolvedFinalArity: Int): Boolean

    /** Whether the call dispatches to `resolvedModuleName.functionName`, true where the source has no answer. */
    fun confirms(resolvedModuleName: String, functionName: String, resolvedFinalArity: Int? = null): Boolean

    /** `@name` for `@name value`, and `null` for any other shape. */
    fun moduleAttributeName(): String?

    fun enclosingMacroCall(): SyntacticCall?

    /**
     * The innermost `quote` or modular whose body this call runs in, past the `quote` an `unquote` escapes; `null` at
     * the top level.
     */
    fun enclosingQuoteOrModular(): SyntacticCall?

    /** The `quote` whose body this call runs in, past any modular written in that body; `null` when none does. */
    fun enclosingQuote(): SyntacticCall?

    /** The call whose arguments hold this call directly. */
    fun argumentOf(): SyntacticCall?

    fun isMatchOperand(): Boolean

    /** The `when` whose left operand is this call, as `name(a) when is_atom(a)` guards a head. */
    fun guardOf(): SyntacticCall?

    /**
     * The call reached through parenthesised argument lists and no-arguments calls, or whose `do:` holds this call, as
     * `quote` reaches the `x` of `quote(do: x)`, `quote do: x` and `quote([do: x])`.
     */
    fun bareArgumentOf(): SyntacticCall?

    /** The call whose arguments hold this call or a list of it, as `defdelegate` holds its heads. */
    fun headListOf(): SyntacticCall?

    /** Whether this call is one of the heads that [delegation], a `defdelegate`, defines. */
    fun isHeadOf(delegation: SyntacticCall): Boolean

    fun firstPrimaryArgumentText(): String?

    /** The module the first argument names, read without expansion, and [NO_VALUE] for an atom with no value. */
    fun firstPrimaryArgumentModuleName(): ModuleName?

    /**
     * The modules the first argument names, read without expansion: an alias's or atom's and each member's of
     * `Foo.{A, B}`, a bare `__MODULE__` kept as one; none for anything else, members of `__MODULE__.{A, B}` included.
     */
    fun firstPrimaryArgumentModuleNames(): List<ModuleName>

    /**
     * The module an attribute's first argument names: a `{module, function}` tuple's module, else the argument's own,
     * each read as [firstPrimaryArgumentModuleNames] reads one.
     */
    fun firstPrimaryArgumentAttributeModuleName(): ModuleName?

    /** The first argument when it is an `unquote` its `quote` runs; `null` for any other argument. */
    fun firstPrimaryArgumentUnquote(): Unquoted?

    /** An `unquote` whose expression names the module [name], read without expansion, and runs in [runsIn]. */
    data class Unquoted(val runsIn: SyntacticCall?, val name: String?)

    /** The module the first argument names, read without expansion, with a `__MODULE__` head as written. */
    fun protocolModuleName(): ModuleName?

    /** The modules in the `for:` option, each as written, `null` without one. */
    fun forModuleNames(): Collection<ModuleName>?

    fun nameIdentifierName(): String?

    /** The atom naming the attribute in `Module.register_attribute(module, name, options)` or `put_attribute`. */
    fun attributeAtomName(): String?

    fun name(): String?
    fun canonicalName(): String?
    fun canonicalNameSet(): Set<String>
    fun implementedProtocolName(): String?

    /** [LexicalAliases.protocolSettledBy], which reads only the call's file. */
    fun protocolSettledByText(): String?

    companion object {
        @JvmStatic
        fun of(call: Call): SyntacticCall = PsiBacked(call)

        /** Stub build's view of [call], which every call reached through it shares: its `confirms` is the name pass. */
        @JvmStatic
        fun stubBuild(call: Call): SyntacticCall = StubBuildView(call)

        /**
         * The call behind [syntacticCall], only for a `Call` overload handing back a call its implementation found.
         * Stub code must never use it: it reopens every question the view leaves out.
         */
        @JvmStatic
        fun call(syntacticCall: SyntacticCall): Call = (syntacticCall as PsiBacked).call

        /** [call]'s first argument: a value piped in, as `Outer |> defmodule do ... end` defines `Outer`, else its first primary one. */
        @RequiresReadLock
        @JvmStatic
        fun firstPrimaryArgument(call: Call): PsiElement? =
            if (CallImpl.hasPrimaryPipe(call)) CallImpl.valuePipedInto(call) else call.primaryArguments()?.firstOrNull()
    }
}

private open class PsiBacked(val call: Call) : SyntacticCall {
    /** The view of a call this view reached. */
    protected open fun wrap(found: Call): PsiBacked = PsiBacked(found)

    override val shape: SyntacticCall.Shape
        get() = when (call) {
            is AtUnqualifiedNoParenthesesCall<*> -> SyntacticCall.Shape.AT_UNQUALIFIED_NO_PARENTHESES
            is UnqualifiedNoArgumentsCall<*> -> SyntacticCall.Shape.UNQUALIFIED_NO_ARGUMENTS
            else -> SyntacticCall.Shape.OTHER
        }

    override fun functionName(): String? = call.functionName()
    override fun resolvedModuleName(): String? = call.resolvedModuleName()
    override fun resolvedFinalArity(): Int = call.resolvedFinalArity()
    override fun finalArity(): Int? = call.finalArity()
    override fun hasDoBlockOrKeyword(): Boolean = call.hasDoBlockOrKeyword()
    override fun stubbedWrittenHead(): Boolean? = ((call as? StubBased<*>)?.stub as? Stubbic)?.isWrittenHead
    override fun stubbedSettledProtocol(): String? = ((call as? StubBased<*>)?.stub as? Stubbic)?.settledProtocol

    override fun isCalling(resolvedModuleName: String, functionName: String): Boolean =
        call.isCalling(resolvedModuleName, functionName)

    override fun isCalling(resolvedModuleName: String, functionName: String, resolvedFinalArity: Int): Boolean =
        call.isCalling(resolvedModuleName, functionName, resolvedFinalArity)

    override fun isCallingMacro(resolvedModuleName: String, functionName: String): Boolean =
        call.isCallingMacro(resolvedModuleName, functionName)

    override fun isCallingMacro(resolvedModuleName: String, functionName: String, resolvedFinalArity: Int): Boolean =
        call.isCallingMacro(resolvedModuleName, functionName, resolvedFinalArity)

    override fun confirms(resolvedModuleName: String, functionName: String, resolvedFinalArity: Int?): Boolean =
        confirms(call, resolvedModuleName, functionName, resolvedFinalArity)

    override fun moduleAttributeName(): String? =
        (call as? AtUnqualifiedNoParenthesesCall<*>)?.let { ElixirPsiImplUtil.moduleAttributeName(it) }

    override fun enclosingMacroCall(): SyntacticCall? = call.enclosingMacroCall()?.let(::wrap)

    override fun enclosingQuoteOrModular(): SyntacticCall? = enclosingQuoteOrModularOf(call, ::wrap)?.let(::wrap)

    override fun enclosingQuote(): SyntacticCall? = enclosingQuoteOf(call, ::wrap)?.let(::wrap)

    override fun argumentOf(): SyntacticCall? = callOfArguments(call.withAccessExpressionAndParentheses().parent)

    private fun callOfArguments(arguments: PsiElement?): SyntacticCall? =
        (arguments as? Arguments)?.parent
            ?.let { if (it is ElixirMatchedParenthesesArguments) it.parent else it }
            ?.let { it as? Call }
            ?.let(::wrap)

    override fun isMatchOperand(): Boolean = call.withAccessExpressionAndParentheses().parent is Match

    override fun guardOf(): SyntacticCall? {
        val written = call.withAccessExpressionAndParentheses()

        return (written.parent as? When)?.takeIf { it.leftOperand() === written }?.let(::wrap)
    }

    override fun bareArgumentOf(): SyntacticCall? {
        var element: PsiElement? = call.withAccessExpressionAndParentheses().parent

        while (true) {
            element = when (element) {
                is UnqualifiedNoArgumentsCall<*>,
                is ElixirParenthesesArguments,
                is ElixirMatchedParenthesesArguments -> element.parent
                is QuotableKeywordPair ->
                    return element.blockCall()
                        ?.takeIf { it.oneLinerDoValue() === element.keywordValue }
                        ?.let(::wrap)
                is Call -> return wrap(element)
                else -> return null
            }
        }
    }

    override fun headListOf(): SyntacticCall? {
        val parent = call.withAccessExpressionAndParentheses().parent

        return callOfArguments(if (parent is ElixirList) parent.withAccessExpressionAndParentheses().parent else parent)
    }

    override fun isHeadOf(delegation: SyntacticCall): Boolean = call in Delegation.heads((delegation as PsiBacked).call)

    override fun firstPrimaryArgumentText(): String? = SyntacticCall.firstPrimaryArgument(call)?.text

    override fun firstPrimaryArgumentModuleName(): ModuleName? =
        SyntacticCall.firstPrimaryArgument(call)?.let { argument ->
            moduleName(argument) ?: ModuleName(NO_VALUE, absolute = true).takeIf { argument.stripAccessExpression() is ElixirAtom }
        }

    override fun firstPrimaryArgumentModuleNames(): List<ModuleName> =
        Alias.moduleNamesIn(call).orEmpty().mapNotNull(::moduleNameOrModuleVariable)

    override fun firstPrimaryArgumentAttributeModuleName(): ModuleName? =
        when (val argument = Alias.firstArgument(call)) {
            is ElixirTuple -> argument.elements().firstOrNull()
            else -> argument
        }?.let(::moduleNameOrModuleVariable)

    private fun moduleNameOrModuleVariable(element: PsiElement): ModuleName? =
        moduleName(element)
            ?: MODULE_VARIABLE.takeIf { (element.stripAccessExpression() as? Call)?.let(__MODULE__::`is`) == true }

    override fun firstPrimaryArgumentUnquote(): SyntacticCall.Unquoted? {
        val unquote = SyntacticCall.firstPrimaryArgument(call)?.stripAccessExpression() as? Call ?: return null
        val unquoted = unquote.takeIf { Unquote.`is`(it) }?.let { Unquote.unquotedArgument(it) } ?: return null
        val quote = Unquote.escaped(unquoted, ::wrap) ?: return null

        return SyntacticCall.Unquoted(wrap(quote).enclosingQuoteOrModular(), moduleName(unquoted)?.name)
    }

    override fun protocolModuleName(): ModuleName? = Implementation.protocolNameElement(call)?.let { moduleName(it) }

    override fun forModuleNames(): Collection<ModuleName>? =
        Implementation.forNameElement(call)?.let { Implementation.forModuleNameCollection(it, ::wrap) }

    override fun nameIdentifierName(): String? =
        when {
            CallDefinitionClause.`is`(this) -> CallDefinitionClause.writtenNameArityInterval(call, ResolveState.initial())?.name
            CallDefinitionSpecification.`is`(this) ->
                (call as? AtUnqualifiedNoParenthesesCall<*>)
                    ?.let(CallDefinitionSpecification::specification)
                    ?.let(CallDefinitionSpecification::specificationType)
                    ?.let(::headName)
            Callback.`is`(this) -> Callback.head(call)?.let(::headName)
            Delegation.`is`(this) -> Delegation.head(call)?.let(::headName)
            Type.`is`(call) -> Type.head(call)?.let(::headName)
            CallDefinitionHead.enclosingDelegationCall(this) != null -> headName(call)
            else ->
                if (call is Named && call !is Operation) {
                    PsiNameIdentifierOwnerImpl.nameIdentifier(this, call)
                } else {
                    (call as? NamedElement)?.nameIdentifier
                }
                    ?.let { nameIdentifier ->
                        PsiNamedElementImpl.unquoteName(call, PsiNamedElementImpl.identifierAtom(nameIdentifier))
                    }
        }

    private fun headName(head: PsiElement): String? = CallDefinitionHead.nameArityInterval(head, ResolveState.initial())?.name

    override fun attributeAtomName(): String? = (RegisterAttribute.nameIdentifier(call) as? ElixirAtom)?.name

    override fun name(): String? = PsiNamedElementImpl.name(this)
    override fun canonicalName(): String? = CanonicallyNamedImpl.canonicalName(this)
    override fun canonicalNameSet(): Set<String> = CanonicallyNamedImpl.canonicalNameSet(this)
    override fun implementedProtocolName(): String? = Implementation.implementedProtocolName(this)
    override fun protocolSettledByText(): String? = LexicalAliases.protocolSettledBy(call)
}

private class StubBuildView(call: Call) : PsiBacked(call) {
    override fun wrap(found: Call): PsiBacked = StubBuildView(found)

    override fun stubbedWrittenHead(): Boolean? = null
    override fun stubbedSettledProtocol(): String? = null

    override fun confirms(resolvedModuleName: String, functionName: String, resolvedFinalArity: Int?): Boolean = true
}

private val MODULE_VARIABLE = ModuleName(Function.__MODULE__, absolute = false)
