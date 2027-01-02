package org.elixir_lang.psi.scope

import com.intellij.psi.PsiElement
import com.intellij.psi.ResolveState
import com.intellij.psi.scope.PsiScopeProcessor
import com.intellij.psi.search.GlobalSearchScope
import com.intellij.psi.stubs.StubIndex
import com.intellij.psi.util.isAncestor
import com.intellij.psi.util.parentsOfType
import org.elixir_lang.beam.psi.Module as BeamModule
import org.elixir_lang.beam.psi.TypeDefinition as BeamTypeDefinition
import org.elixir_lang.psi.*
import org.elixir_lang.psi.CallDefinitionClause.blockChildCalls
import org.elixir_lang.psi.CallDefinitionClause.modularChildCalls
import org.elixir_lang.psi.ModuleAttribute.isTypeSpecName
import org.elixir_lang.psi.call.Call
import org.elixir_lang.psi.impl.ElixirPsiImplUtil.ENTRANCE
import org.elixir_lang.psi.impl.call.CanonicallyNamedImpl
import org.elixir_lang.psi.impl.identifierName
import org.elixir_lang.psi.impl.withAccessExpressionAndParentheses
import org.elixir_lang.psi.operation.When
import org.elixir_lang.psi.scope.WhileIn.whileIn
import org.elixir_lang.psi.stub.index.ModularName
import org.elixir_lang.psi.stub.type.call.Stub.isModular

abstract class Type : PsiScopeProcessor {
    override fun execute(element: PsiElement, state: ResolveState): Boolean =
        when (TypeDescent.classify(element)) {
            TypeDescent.Bucket.AT_OPERATION -> execute(element as AtOperation, state)
            TypeDescent.Bucket.CALL -> execute(element as Call, state)
            TypeDescent.Bucket.BEAM_MODULE -> execute(element as BeamModule, state) && keepProcessing()
            TypeDescent.Bucket.BEAM_TYPE_DEFINITION -> execute(element as BeamTypeDefinition)
            TypeDescent.Bucket.BEAM_CALL_DEFINITION, TypeDescent.Bucket.PASS, TypeDescent.Bucket.LEAF -> true
        }


    protected abstract fun executeOnType(definition: AtUnqualifiedNoParenthesesCall<*>): Boolean

    /** [protocol], whose body and `.beam` have been walked: `defprotocol` defines `t/0` where the body doesn't. */
    protected abstract fun executeOnProtocol(protocol: Call): Boolean

    /** Whether to go on after a module, asked once all that defines its types has been walked. */
    protected abstract fun keepProcessing(): Boolean

    private fun execute(atNonNumericOperation: AtOperation, state: ResolveState): Boolean =
        execute(atNonNumericOperation.children.last(), state)

    private fun execute(call: Call, state: ResolveState): Boolean =
        when (call) {
            is AtUnqualifiedNoParenthesesCall<*> -> execute(call)
            else -> if (isModular(call) && call.isAncestor(state.get(ENTRANCE), false)) {
                val childCallsKeepProcessing = whileIn(modularChildCalls(call)) {
                    execute(it, state)
                }

                childCallsKeepProcessing &&
                        (!Protocol.`is`(call) || executeOnDecompiledProtocol(call) && executeOnProtocol(call)) &&
                        keepProcessing()
            } else if (Use.`is`(call)) {
                Use.treeWalkUp(call, state, ::executeInjected)
            } else {
                true
            }
        }

    /** [element], which a `use` writes in the module, then what a block of it, such as a `case`'s, writes there. */
    private fun executeInjected(element: PsiElement, state: ResolveState): Boolean =
        execute(element, state) &&
                whileIn((element as? Call)?.let { blockChildCalls(it) }.orEmpty()) { statement ->
                    statement !is AtUnqualifiedNoParenthesesCall<*> && !Use.`is`(statement) || execute(statement, state)
                }

    private fun execute(moduleImpl: BeamModule, state: ResolveState): Boolean =
        if (moduleImpl.isAncestor(state.get(ENTRANCE), false)) {
            whileIn(moduleImpl.typeDefinitions()) {
                execute(it)
            }
        } else {
            true
        }

    protected abstract fun execute(typeDefinition: BeamTypeDefinition): Boolean

    private fun execute(atUnqualifiedNoParenthesesCall: AtUnqualifiedNoParenthesesCall<*>): Boolean {
        val identifierName = atUnqualifiedNoParenthesesCall.atIdentifier.identifierName()

        return if (isTypeSpecName(identifierName)) {
            executeOnType(atUnqualifiedNoParenthesesCall)
        } else {
            true
        }
    }

    private fun executeOnDecompiledProtocol(call: Call): Boolean {
        val project = call.project

        return CanonicallyNamedImpl.identity(call)?.let { name ->
            StubIndex.getInstance().processElements(
                ModularName.KEY,
                name,
                project,
                GlobalSearchScope.allScope(project),
                NamedElement::class.java
            ) { modular ->
                // use `BeamModule` to only use decompiled
                if (modular is BeamModule) {
                    // reset the resolve state as only `defmodule` that is an ancestor of entrance will be walked
                    execute(modular, ResolveState.initial().put(ENTRANCE, modular))
                } else {
                    true
                }
            }
        } ?: true
    }
}

internal fun PsiElement.ancestorTypeSpec(): AtUnqualifiedNoParenthesesCall<*>? =
    typeSpecAbove()?.takeUnless { spec ->
        // What an `unquote` unquotes is code, not a type.
        parentsOfType<Call>(withSelf = true)
            .takeWhile { it != spec }
            .any { Unquote.isInUnquotedArgument(it, this) }
    }

private tailrec fun PsiElement.typeSpecAbove(): AtUnqualifiedNoParenthesesCall<*>? =
    when (TypeAscent.classify(this)) {
        TypeAscent.Bucket.SPEC ->
            (this as AtUnqualifiedNoParenthesesCall<*>).takeIf(::isTypeSpec)
        // a detached element has no spec above it
        TypeAscent.Bucket.PARENT -> (parent ?: return null).typeSpecAbove()
        TypeAscent.Bucket.NONE, TypeAscent.Bucket.LEAF -> null
    }

/** Whether [call] is a typespec's attribute, as `@spec` or `@type` is. */
internal fun isTypeSpec(call: Call): Boolean =
    call is AtUnqualifiedNoParenthesesCall<*> && isTypeSpecName(call.atIdentifier.identifierName())

private val OPTIONALITIES = arrayOf("optional", "required")

fun Call.isTypeSpecPseudoFunction(): Boolean =
    hasMapFieldOptionalityName() || hasListRepetitionName() || isAnyArity() || isNoTypeRestriction()

private fun Call.hasMapFieldOptionalityName(): Boolean =
    withAccessExpressionAndParentheses().parent is ElixirContainerAssociationOperation && functionName() in OPTIONALITIES && resolvedFinalArity() == 1

private fun Call.hasListRepetitionName(): Boolean =
    withAccessExpressionAndParentheses().parent is ElixirList && functionName() == "..."

/** Whether this is the `...` of `(... -> term)`, a function of any arity. */
private fun Call.isAnyArity(): Boolean {
    if (functionName() != "...") return false

    val argument = withAccessExpressionAndParentheses()

    return when (val arguments = argument.parent) {
        is ElixirNoParenthesesOneArgument -> arguments.parent?.parent is ElixirStabNoParenthesesSignature
        is ElixirParenthesesArguments ->
            arguments.parent is ElixirStabParenthesesSignature && arguments.arguments().singleOrNull() === argument
        else -> false
    }
}

private fun Call.isNoTypeRestriction(): Boolean =
    functionName() == "var" && withAccessExpressionAndParentheses().parent.isTypeRestriction()

fun PsiElement.isTypeRestriction(): Boolean =
    this is QuotableKeywordPair && parent.isTypeRestrictions()

/** Whether this is the keyword list on the right of a typespec's `when`, in brackets or not. */
private fun PsiElement.isTypeRestrictions(): Boolean =
    this is QuotableKeywordList && parent.let { around ->
        around.isTypeGuard() || around is ElixirList && around.withAccessExpressionAndParentheses().parent.isTypeGuard()
    }

private fun PsiElement.isTypeGuard(): Boolean =
    this is When
