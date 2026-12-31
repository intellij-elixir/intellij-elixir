package org.elixir_lang.psi

import com.intellij.openapi.progress.ProgressManager
import com.intellij.psi.ElementDescriptionLocation
import com.intellij.psi.PsiCompiledFile
import com.intellij.psi.PsiElement
import com.intellij.psi.ResolveState
import com.intellij.psi.util.CachedValueProvider
import com.intellij.psi.util.CachedValuesManager
import com.intellij.usageView.UsageViewTypeLocation
import com.intellij.util.concurrency.ThreadingAssertions
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.NameArityInterval
import org.elixir_lang.declaration.Capabilities
import org.elixir_lang.declaration.Declaration
import org.elixir_lang.declaration.Declared
import org.elixir_lang.declaration.Definer
import org.elixir_lang.declaration.Form
import org.elixir_lang.declaration.MacroRole
import org.elixir_lang.declaration.SourceOrigin
import org.elixir_lang.psi.call.Call
import org.elixir_lang.psi.call.CanonicallyNamed
import org.elixir_lang.psi.call.SyntacticCall
import org.elixir_lang.psi.call.name.Module.KERNEL
import org.elixir_lang.psi.call.name.Module.KERNEL_SPECIAL_FORMS
import org.elixir_lang.psi.impl.call.blockCall
import org.elixir_lang.psi.scope.call_definition_clause.DeclaringForm
import org.elixir_lang.psi.scope.call_definition_clause.Declarations
import org.elixir_lang.structure_view.element.CallDefinitionHead

object CallDefinitionClause {
    /**
     * The enclosing macro call that acts as the modular scope of `call`: the nearest one whose `do` block is a
     * [MacroRole.Block.BOUNDARY], or a `Module.create/3`.
     *
     * A macro whose block depends on its expansion, such as ExUnit's `describe` or a library's DSL, is looked through
     * as if it ran its block in place. Outside every module the nearest such macro is the answer instead, since only
     * its expansion can define the module that a definition there needs.
     */
    @RequiresReadLock
    @JvmStatic
    fun enclosingModularMacroCall(call: Call): Call? =
        enclosingModularMacroCall(SyntacticCall.of(call))?.let(SyntacticCall::call)

    @RequiresReadLock
    @JvmStatic
    fun enclosingModularMacroCall(call: SyntacticCall): SyntacticCall? {
        ThreadingAssertions.assertReadAccess()

        var enclosedCall = call
        var expansionDependent: SyntacticCall? = null

        while (true) {
            ProgressManager.checkCanceled()
            val enclosingMacroCall = enclosedCall.enclosingMacroCall() ?: return expansionDependent
            val block = macroRole(enclosingMacroCall).block

            if (startsNewScope(enclosingMacroCall, block)) {
                return enclosingMacroCall
            }

            if (block == MacroRole.Block.EXPANSION_DEPENDENT && expansionDependent == null) {
                expansionDependent = enclosingMacroCall
            }

            enclosedCall = enclosingMacroCall
        }
    }

    /**
     * The statements whose [enclosingModularMacroCall] is [modular], in source order, so the walk down agrees with the
     * walk up by construction. An operand, such as a type in a `@spec`, is not one.
     */
    @RequiresReadLock
    @JvmStatic
    fun modularChildCalls(modular: Call): List<Call> {
        ThreadingAssertions.assertReadAccess()

        return CachedValuesManager.getCachedValue(modular) {
            val statements = modularCalls(modular).filter { isStatement(it) && enclosingModularMacroCall(it) == modular }

            CachedValueProvider.Result.create(statements, modular.containingFile)
        }
    }

    /**
     * Every call written in [modular] but in no block that starts a new scope, in source order: a statement or part of
     * one.
     */
    @RequiresReadLock
    fun modularCalls(modular: Call): List<Call> {
        ThreadingAssertions.assertReadAccess()

        return CachedValuesManager.getCachedValue(modular) {
            val calls = mutableListOf<Call>().also { collectCallsUnder(modular, it) }

            CachedValueProvider.Result.create(calls.toList(), modular.containingFile)
        }
    }

    /** [statement] and the calls inside it, where it is one, but for those in a block that starts a new scope. */
    @RequiresReadLock
    fun callsIn(statement: PsiElement): List<Call> {
        ThreadingAssertions.assertReadAccess()

        return mutableListOf<Call>().also { collectCalls(statement, it) }
    }

    /**
     * The calls of [childCalls] for [call]'s module that are written inside [call], in source order: none inside a
     * block that is not part of the module's body.
     */
    @RequiresReadLock
    @JvmStatic
    fun blockChildCalls(call: Call, childCalls: (Call) -> List<Call> = ::modularChildCalls): List<Call> {
        ThreadingAssertions.assertReadAccess()

        val modular = enclosingModularMacroCall(call) ?: return emptyList()
        val calls = childCalls(modular)
        val range = call.textRange
        // Source order is start-offset order, so the calls inside are the run starting after [call] and before its end.
        val first = -calls.binarySearch { if (it.textRange.startOffset <= range.startOffset) -1 else 1 } - 1

        return calls.subList(first, calls.size).takeWhile { it.textRange.startOffset < range.endOffset }
    }

    private fun collectCallsUnder(element: PsiElement, accumulator: MutableList<Call>) {
        for (child in element.children) {
            ProgressManager.checkCanceled()
            collectCalls(child, accumulator)
        }
    }

    /** No call under one that starts a new scope is of the module around it, so those are not descended. */
    private fun collectCalls(element: PsiElement, accumulator: MutableList<Call>) {
        if (element is Call) accumulator.add(element)
        if (element !is Call || !startsNewScope(SyntacticCall.of(element))) collectCallsUnder(element, accumulator)
    }

    /** Written as one of a block's expressions, or as an element of a list that is one. */
    private fun isStatement(element: PsiElement): Boolean {
        var parent = element.parent

        while (parent is ElixirAccessExpression) {
            parent = parent.parent
        }

        return when (parent) {
            is ElixirStabBody -> true
            is ElixirList -> isStatement(parent)
            // Whether the call is the module's own, not another call's, is the caller's `enclosingModularMacroCall` test.
            is QuotableKeywordPair -> parent.blockCall() != null
            else -> false
        }
    }

    /** Whether nothing written in [call]'s block belongs to the module [call] is in. */
    @RequiresReadLock
    @JvmStatic
    fun startsNewScope(call: Call): Boolean {
        ThreadingAssertions.assertReadAccess()

        return startsNewScope(SyntacticCall.of(call))
    }

    private fun startsNewScope(call: SyntacticCall, block: MacroRole.Block = macroRole(call).block): Boolean =
        block == MacroRole.Block.BOUNDARY || Module.`is`(call)

    /** The [MacroRole] of [call], or that of a macro the table does not list when [call] is not `Kernel`'s. */
    @RequiresReadLock
    @JvmStatic
    fun macroRole(call: Call): MacroRole {
        ThreadingAssertions.assertReadAccess()

        return macroRole(SyntacticCall.of(call))
    }

    private fun macroRole(call: SyntacticCall): MacroRole {
        val listed = call.functionName()
            ?.takeIf { call.resolvedModuleName() in KERNEL_MODULES }
            ?.let { name -> MacroRole.listed(name)?.takeIf { isKernels(call, name, it) } }

        return listed ?: MacroRole.unlisted(call.hasDoBlockOrKeyword())
    }

    /** Whether [call], named [name] and listed as [role], is `Kernel`'s; a special form is taken as written. */
    private fun isKernels(call: SyntacticCall, name: String, role: MacroRole): Boolean =
        role.modelling == MacroRole.Modelling.SPECIAL_FORM || call.confirms(KERNEL, name)

    private val KERNEL_MODULES = setOf(KERNEL, KERNEL_SPECIAL_FORMS)

    private const val MEMOIZE = "Memoize"

    /**
     * Description of element used in find-usages and element-description presentation.
     *
     * @param call a [Call] that has already been checked with [.is]
     * @param location where the description will be used
     * @return
     */
    @RequiresReadLock
    fun elementDescription(call: Call, location: ElementDescriptionLocation): String? =
            capabilities(call)?.let {
                if (it.compileTime) macroElementDescription(location) else functionElementDescription(call, location)
            }

    /**
     * The head of the call definition.
     *
     * @param call a call that [.is].
     * @return element for `name(arg, ...) when ...` in `def* name(arg, ...) when ...`
     */
    @RequiresReadLock
    @JvmStatic
    fun head(call: Call): PsiElement? = SyntacticCall.firstPrimaryArgument(call)

    @RequiresReadLock
    @JvmStatic
    fun `is`(call: Call): Boolean = `is`(SyntacticCall.of(call))

    @RequiresReadLock
    @JvmStatic
    fun `is`(call: SyntacticCall): Boolean = definer(call) != null

    /** The `def*` [call] is written with, `null` when it is no clause. */
    @RequiresReadLock
    @JvmStatic
    fun definer(call: Call): Definer? = definer(SyntacticCall.of(call))

    @RequiresReadLock
    @JvmStatic
    fun definer(call: SyntacticCall): Definer? =
        call.functionName()?.let { Definer.of(it) }?.takeIf { isCallingKernelMacroOrHead(call, it) && !isWrittenHead(call) }

    /**
     * Whether [call] is a head a clause or delegation writes, which declares nothing even when named like a definer, as
     * Kernel's `defmacro defguard(guard)` and `defmacro defdelegate(funs, opts)`.
     */
    @RequiresReadLock
    @JvmStatic
    fun isWrittenHead(call: SyntacticCall): Boolean =
        call.stubbedWrittenHead() ?: listOfNotNull(call, call.guardOf()).any { head ->
            head.argumentOf()?.let(::`is`) == true || DeclaringForm.delegationOf(head) != null
        }

    @RequiresReadLock
    @JvmStatic
    fun capabilities(call: Call): Capabilities? = capabilities(SyntacticCall.of(call))

    @RequiresReadLock
    @JvmStatic
    fun capabilities(call: SyntacticCall): Capabilities? = definer(call)?.capabilities

    @RequiresReadLock
    fun declaration(call: Call, state: ResolveState): Declaration? {
        val capabilities = capabilities(call) ?: return null
        val (name, arityInterval) = writtenNameArityInterval(call, state)
            ?.adjusted(call) { (enclosingModularMacroCall(call) as? CanonicallyNamed)?.canonicalName() }
            ?: return null

        return Declaration(name, arityInterval.arityKnowledge(), capabilities, Declared.Source(Form.CLAUSE, sourceOrigin(call)))
    }

    /** Where [call] declares, in the compiled file when it is in that file's decompiled text. */
    @RequiresReadLock
    fun sourceOrigin(call: Call): SourceOrigin {
        ThreadingAssertions.assertReadAccess()

        val file = call.containingFile
        val viewProvider =
            (file.originalFile as? PsiCompiledFile)?.takeIf { it.decompiledPsiFile == file }?.viewProvider
                ?: file.viewProvider

        return SourceOrigin(viewProvider.virtualFile, viewProvider.modificationStamp, call.textRange)
    }

    /** Used to suppress reference providers that must not fire on declaration names. */
    @RequiresReadLock
    fun isHead(element: PsiElement): Boolean = namedAt(element) != null

    /**
     * The call-definition clause whose head's name [element] is at or within, or which [element] is; `null` where it is
     * in none.
     */
    @RequiresReadLock
    fun namedAt(element: PsiElement): Call? =
        DeclaringForm.named(element)?.takeIf { it.form == Form.CLAUSE }?.call
            ?: (element as? Call)?.takeIf { clause ->
                `is`(clause) && head(clause)?.let { CallDefinitionHead.isOnName(it, clause) } == true
            }

    /**
     * The name and arities of the function this clause belongs to.  Multiple arities occur when default arguments are
     * used, which produces an arity for each default argument that is turned on and off.  None where the name is known
     * only when the code runs, as in `def unquote(name)(x)`.
     */
    @RequiresReadLock
    @JvmStatic
    fun nameArityInterval(call: Call, state: ResolveState): NameArityInterval? =
            Declarations.first(Form.CLAUSE, call, state)?.nameArityInterval()

    /** The name and arity range as written, an `unquote(name)` name included. */
    @RequiresReadLock
    fun writtenNameArityInterval(call: Call, state: ResolveState): NameArityInterval? =
            head(call)?.let { CallDefinitionHead.nameArityInterval(it, state) }

    /** [writtenNameArityInterval], but none where [nameArityInterval] has none: a name known only when the code runs. */
    @RequiresReadLock
    fun knownWrittenNameArityInterval(call: Call): NameArityInterval? =
            nameArityInterval(call, ResolveState.initial())?.let { writtenNameArityInterval(call, ResolveState.initial()) }

    /** A [putNameArityInterval] `write` policy that keeps the first clause seen for a repeated `(name, arity)`. */
    val firstWins: (byArity: MutableMap<Int, Call>, arity: Int, call: Call) -> Unit =
            { byArity, arity, call -> byArity.putIfAbsent(arity, call) }

    /**
     * Adds [call] to [byArityByName] under its name, once per arity in its arity interval, via [write] - so a
     * caller building a name/arity lookup across many clauses picks once whether a repeated (name, arity) keeps
     * the first clause seen or the last, instead of every call site reimplementing this walk.
     */
    @RequiresReadLock
    fun putNameArityInterval(
            call: Call,
            state: ResolveState,
            byArityByName: MutableMap<String, MutableMap<Int, Call>>,
            write: (byArity: MutableMap<Int, Call>, arity: Int, call: Call) -> Unit
    ) {
        writtenNameArityInterval(call, state)?.let { nameArityInterval ->
            val byArity = byArityByName.getOrPut(nameArityInterval.name) { mutableMapOf() }
            nameArityInterval.arityInterval.closed().forEach { arity ->
                ProgressManager.checkCanceled()
                write(byArity, arity, call)
            }
        }
    }

    /** The element [call]'s name is written as: in `def unquote(:name)(...)`, the atom. */
    @RequiresReadLock
    fun nameIdentifier(call: Call): PsiElement? = head(call)?.let(CallDefinitionHead::nameElement)

    private fun functionElementDescription(
            @Suppress("UNUSED_PARAMETER") call: Call,
            location: ElementDescriptionLocation
    ): String? =
            if (location === UsageViewTypeLocation.INSTANCE) {
                "function"
            } else {
                null
            }

    private fun macroElementDescription(location: ElementDescriptionLocation): String? =
            if (location === UsageViewTypeLocation.INSTANCE) {
                "macro"
            } else {
                null
            }

    private fun isCallingKernelMacroOrHead(call: SyntacticCall, definer: Definer): Boolean {
        val name = definer.keyword
        val module = definedIn(definer)

        return (call.isCallingMacro(KERNEL, name, 2) && call.confirms(module, name, 2)) ||
                (call.isCalling(KERNEL, name, 1) && call.confirms(module, name, 1))
    }

    /** The module Elixir, or the library, defines [definer] in. */
    private fun definedIn(definer: Definer): String =
            when (definer) {
                Definer.DEFMEMO, Definer.DEFMEMOP -> MEMOIZE
                Definer.DEF, Definer.DEFP, Definer.DEFMACRO, Definer.DEFMACROP, Definer.DEFGUARD, Definer.DEFGUARDP -> KERNEL
            }
}
