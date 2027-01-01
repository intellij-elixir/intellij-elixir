package org.elixir_lang.psi.scope.call_definition_clause

import com.intellij.openapi.progress.ProgressManager
import com.intellij.psi.PsiElement
import com.intellij.psi.ResolveState
import com.intellij.util.concurrency.ThreadingAssertions
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.call.Visibility
import org.elixir_lang.code_insight.attributeValue
import org.elixir_lang.declaration.ArityKnowledge
import org.elixir_lang.declaration.Capabilities
import org.elixir_lang.declaration.Declaration
import org.elixir_lang.declaration.Declared
import org.elixir_lang.declaration.Form
import org.elixir_lang.psi.AtUnqualifiedNoParenthesesCall
import org.elixir_lang.psi.CallDefinitionClause
import org.elixir_lang.psi.ElixirAtom
import org.elixir_lang.psi.ElixirList
import org.elixir_lang.psi.Exception
import org.elixir_lang.psi.arityKnowledge
import org.elixir_lang.psi.call.Call
import org.elixir_lang.psi.impl.call.finalArguments
import org.elixir_lang.psi.impl.headAtomValue
import org.elixir_lang.psi.impl.quotedAtomValue
import org.elixir_lang.psi.impl.stripAccessExpression
import org.elixir_lang.psi.impl.stripAccessExpressionAndParentheses
import org.elixir_lang.psi.impl.written
import org.elixir_lang.psi.impl.writtenAtomText
import org.elixir_lang.structure_view.element.CallDefinitionHead
import org.elixir_lang.structure_view.element.Callback
import org.elixir_lang.structure_view.element.Delegation

/** The declarations a declaring call makes, with the arities the walk gives them. */
object Declarations {
    /**
     * A declaration beside [text], the walk's spelling of its name, which it matches the use and keys completion by.
     * [declaration] is `null` when the name has no atom value; otherwise [text] is that atom. [arity] is
     * given either way, unknown where the head doesn't write it.
     */
    data class Spelled(val text: String, val declaration: Declaration?, val arity: ArityKnowledge)

    private val PUBLIC_RUNTIME = runtime(Visibility.PUBLIC)
    private val PRIVATE_RUNTIME = runtime(Visibility.PRIVATE)

    @RequiresReadLock
    fun of(form: Form, call: Call, state: ResolveState): List<Spelled> {
        ThreadingAssertions.assertReadAccess()

        return when (form) {
            Form.CLAUSE -> clause(call, state)
            Form.CALLBACK -> callback(call, state)
            Form.DELEGATION -> delegation(call, state)
            Form.EXCEPTION -> exception(call)
            Form.EEX_FUNCTION_FROM -> eexFunctionFrom(call)
            Form.GENERATOR_EMBED -> generatorEmbed(call)
        }
    }

    /**
     * The declaration [call] makes that the walk spells [name], when that name has an atom value. No form gives two
     * declarations one name.
     */
    @RequiresReadLock
    fun named(form: Form, call: Call, name: String, state: ResolveState = ResolveState.initial()): Declaration? =
        of(form, call, state).firstOrNull { it.text == name }?.declaration

    /** The first declaration [call] makes whose name has an atom value; `null` where it makes none. */
    @RequiresReadLock
    fun first(form: Form, call: Call, state: ResolveState): Declaration? =
        of(form, call, state).firstNotNullOfOrNull { it.declaration }

    /** The name of each declaration of [of] whose name has an atom value, without reading an EEx function's bindings. */
    @RequiresReadLock
    fun names(form: Form, call: Call, state: ResolveState): List<String> =
        if (form == Form.EEX_FUNCTION_FROM) {
            listOfNotNull(eexName(call)?.let(::quotedAtomValue))
        } else {
            of(form, call, state).mapNotNull { it.declaration?.name }
        }

    private fun clause(call: Call, state: ResolveState): List<Spelled> {
        val declaration = CallDefinitionClause.declaration(call, state) ?: return emptyList()

        return listOf(written(declaration, CallDefinitionClause.head(call)))
    }

    private fun callback(call: Call, state: ResolveState): List<Spelled> {
        val head = Callback.headCall(call as AtUnqualifiedNoParenthesesCall<*>) ?: return emptyList()
        val (name, arityInterval) = CallDefinitionHead.nameArityInterval(head, state) ?: return emptyList()
        val macro = Callback.Kind.of(call) == Callback.Kind.MACROCALLBACK

        return listOf(
            spelled(
                call,
                name,
                headAtomValue(head) != null,
                arityInterval.arityKnowledge(),
                Capabilities(quotesArguments = macro, compileTime = macro, usableInGuards = false, Visibility.PUBLIC),
                Form.CALLBACK
            )
        )
    }

    /** One declaration for each head, a list of heads included. */
    private fun delegation(call: Call, state: ResolveState): List<Spelled> =
        DeclaringForm.heads(call, Form.DELEGATION).mapNotNull { head ->
            Delegation.declaration(call, head, state)?.let { written(it, head) }
        }

    /** [declaration], which [head] writes. */
    private fun written(declaration: Declaration, head: PsiElement?): Spelled =
        Spelled(
            declaration.name,
            declaration.takeIf { head?.let(::headAtomValue) != null },
            if (head == null || CallDefinitionHead.writesArity(head)) declaration.arity else ArityKnowledge.Unknown
        )

    private fun exception(call: Call): List<Spelled> =
        Exception.NAME_ARITY_LIST.map { (name, arity) ->
            spelled(call, name, true, ArityKnowledge.Exact(arity), PUBLIC_RUNTIME, Form.EXCEPTION)
        }

    /**
     * The arity of the function an `EEx.function_from_*` call with [arguments] defines, as [eexBindings] reads
     * its bindings: unknown where that is `null`.
     */
    @RequiresReadLock
    fun eexArity(arguments: Array<PsiElement>): ArityKnowledge =
        eexBindings(arguments)
            ?.let { (bindings, open) -> if (open) ArityKnowledge.Open(bindings.size) else ArityKnowledge.Exact(bindings.size) }
            ?: ArityKnowledge.Unknown

    /**
     * The visibility of the function an `EEx.function_from_*` call with [arguments] defines. The kind is `bind_quoted`,
     * so any expression but `:def` or `:defp` leaves it undecided.
     */
    @RequiresReadLock
    fun eexVisibility(arguments: Array<PsiElement>): Visibility =
        when ((arguments[0].stripAccessExpression() as? ElixirAtom)?.let(::quotedAtomValue)) {
            "def" -> Visibility.PUBLIC
            "defp" -> Visibility.PRIVATE
            else -> Visibility.UNDECIDED
        }

    /**
     * The bindings of an `EEx.function_from_*` call with [arguments], and whether a tail leaves more to come after them:
     * none when there is no binding list, `null` for bindings that are neither a list nor an attribute
     * holding one.
     */
    @RequiresReadLock
    fun eexBindings(arguments: Array<PsiElement>): Pair<List<PsiElement>, Boolean>? =
        if (arguments.size >= 4) {
            literalList(arguments[3])?.let { bindings(it) }
        } else {
            emptyList<PsiElement>() to false
        }

    /** The list [element] is, or the list the attribute it reads holds. */
    private fun literalList(element: PsiElement): ElixirList? =
        (attributeValue(element) ?: element).stripAccessExpressionAndParentheses() as? ElixirList

    /**
     * The bindings of [list], an `EEx.function_from_*` call's binding list, read through a `|` tail that is a list or an
     * attribute holding one, as `[:a | [:b]]` is `[:a, :b]`, and whether any other tail leaves more to come after them,
     * following [before]. A tail that reads a list already in [read] is one of those others.
     */
    private tailrec fun bindings(
        list: ElixirList,
        before: List<PsiElement> = emptyList(),
        read: MutableSet<ElixirList> = mutableSetOf(list),
    ): Pair<List<PsiElement>, Boolean> {
        ProgressManager.checkCanceled()

        val (elements, cons) = list.written()
        val bindings = before + elements

        if (cons == null) return bindings to false

        return when (val rest = cons.rightOperand()?.let(::literalList)?.takeIf(read::add)) {
            null -> bindings to true
            else -> bindings(rest, bindings, read)
        }
    }

    /** The atom an `EEx.function_from_*` [call] names its function by. */
    private fun eexName(call: Call): ElixirAtom? =
        DeclaringForm.names(call, Form.EEX_FUNCTION_FROM).singleOrNull()?.stripAccessExpression() as? ElixirAtom

    private fun eexFunctionFrom(call: Call): List<Spelled> {
        val arguments = call.finalArguments() ?: return emptyList()
        val atom = eexName(call) ?: return emptyList()
        val arity = eexArity(arguments)
        val capabilities = runtime(eexVisibility(arguments))
        val name = quotedAtomValue(atom)

        return listOf(
            spelled(call, name ?: writtenAtomText(atom), name != null, arity, capabilities, Form.EEX_FUNCTION_FROM)
        )
    }

    /** The parameters of the function `Mix.Generator.embed_<suffix>` defines: `name_template(assigns)` or `name_text()`. */
    @RequiresReadLock
    fun embedParameters(call: Call): List<String>? =
        when (call.functionName()) {
            "embed_template" -> listOf("assigns")
            "embed_text" -> emptyList()
            else -> null
        }

    private fun generatorEmbed(call: Call): List<Spelled> {
        val atom = DeclaringForm.names(call, Form.GENERATOR_EMBED).singleOrNull()?.stripAccessExpression() as? ElixirAtom
            ?: return emptyList()
        val suffix = call.functionName()?.removePrefix("embed_") ?: return emptyList()
        val arity = embedParameters(call)?.let { ArityKnowledge.Exact(it.size) } ?: return emptyList()

        val name = quotedAtomValue(atom)

        return listOf(
            spelled(
                call,
                "${name ?: writtenAtomText(atom)}_$suffix",
                name != null,
                arity,
                PRIVATE_RUNTIME,
                Form.GENERATOR_EMBED
            )
        )
    }

    private fun runtime(visibility: Visibility): Capabilities =
        Capabilities(quotesArguments = false, compileTime = false, usableInGuards = false, visibility)

    private fun spelled(
        call: Call,
        text: String,
        atom: Boolean,
        arity: ArityKnowledge,
        capabilities: Capabilities,
        form: Form
    ): Spelled =
        Spelled(
            text,
            Declaration(text, arity, capabilities, Declared.Source(form, CallDefinitionClause.sourceOrigin(call)))
                .takeIf { atom },
            arity
        )
}
