package org.elixir_lang.psi.scope.variable

import com.intellij.openapi.progress.ProgressManager
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.expander.isSpecialFormName
import org.elixir_lang.heex.TemplateBindings
import org.elixir_lang.psi.CallDefinitionClause
import org.elixir_lang.psi.ElixirAccessExpression
import org.elixir_lang.psi.ElixirAnonymousFunction
import org.elixir_lang.psi.ElixirBitString
import org.elixir_lang.psi.ElixirBlockItem
import org.elixir_lang.psi.ElixirDoBlock
import org.elixir_lang.psi.ElixirEexTag
import org.elixir_lang.psi.ElixirInterpolation
import org.elixir_lang.psi.ElixirMapArguments
import org.elixir_lang.psi.ElixirParentheticalStab
import org.elixir_lang.psi.ElixirStab
import org.elixir_lang.psi.ElixirStabBody
import org.elixir_lang.psi.ElixirStabNoParenthesesSignature
import org.elixir_lang.psi.ElixirStabOperation
import org.elixir_lang.psi.ElixirStabParenthesesSignature
import org.elixir_lang.psi.MapEntries
import org.elixir_lang.psi.QuotableKeywordPair
import org.elixir_lang.psi.QuoteMacro
import org.elixir_lang.psi.UnaryOperation
import org.elixir_lang.psi.Unquote
import org.elixir_lang.psi.call.Call
import org.elixir_lang.psi.call.name.Function
import org.elixir_lang.psi.call.name.Module
import org.elixir_lang.psi.impl.hasKeywordKey
import org.elixir_lang.psi.impl.operatorTokenNode
import org.elixir_lang.psi.impl.stripAccessExpressionAndParentheses
import org.elixir_lang.psi.impl.withAccessExpressionAndParentheses
import org.elixir_lang.psi.isDefaultArgument
import org.elixir_lang.psi.operation.InMatch
import org.elixir_lang.psi.operation.Match
import org.elixir_lang.psi.operation.Type
import org.elixir_lang.psi.operation.When

/**
 * A pattern binds every name written in it afresh: a clause signature, a definition head, the left of `<-`, a
 * bitstring that is a [generator], a tag's `:let`, a key of `quote`'s `bind_quoted:`, or a macro's argument that
 * doesn't assign ([ArgumentPattern]). What a pattern's `when` guard writes, what it pins with `^`, what an `unquote` in
 * it unquotes and what a string in it interpolates is read, not bound. Nor is what a map's braces read
 * ([MapEntries.reads]), what follows a `::`, nor `__MODULE__` or another special form.
 */
object BindingPattern {
    /** The pattern that binds [element] afresh, or `null` when [element] is a read or an assignment. */
    @RequiresReadLock
    fun of(element: PsiElement): PsiElement? {
        if (isSpecialFormName(element)) return null
        if (QuoteMacro.isBindQuotedKey(element)) return element

        for (ancestor in generateSequence(element.parent) { it.parent }) {
            ProgressManager.checkCanceled()
            if (isBody(ancestor)) return headlessFunction(ancestor)
            if (readsIn(ancestor, element)) return null
            when (ancestor) {
                is ElixirEexTag -> return TemplateBindings.letPattern(ancestor)
                is When -> if (ancestor.rightOperand().holds(element)) return null
                is UnaryOperation -> if (isPin(ancestor)) return null
                is ElixirStabNoParenthesesSignature, is ElixirStabParenthesesSignature ->
                    return ancestor.takeUnless { isReadClauseHead(it) }
                is ElixirAnonymousFunction -> return ancestor
                is InMatch -> {
                    val left = ancestor.leftOperand()?.takeIf { it.holds(element) } ?: return null
                    // a parameter with a default is one of its head's
                    return (if (ancestor.isDefaultArgument()) of(ancestor) else generatorOf(ancestor)) ?: left
                }
                is ElixirBitString -> if (generator(ancestor) != null) return ancestor
                is Call -> {
                    if (CallDefinitionClause.`is`(ancestor)) {
                        return CallDefinitionClause.head(ancestor)?.takeIf { it.holds(element) }
                    }
                    ArgumentPattern.holding(ancestor, element)?.let { argument ->
                        return argument.pattern.takeIf { !argument.isAssignment && argument.binds(element) }
                    }
                }
            }
        }

        return null
    }

    /** A [pattern] that assigns, and the match or the macro's call it assigns [by]. */
    class Assignment(val pattern: PsiElement, val by: PsiElement)

    /**
     * The outermost pattern around [element] that assigns: the left of a match, or the argument of a macro that binds
     * for the code after it. `null` when nothing around it does, up to a `quote` that returns [element] as code, or what
     * reads it ([readsIn]), as an `unquote` in a pattern does.
     */
    @RequiresReadLock
    fun assigned(element: PsiElement): Assignment? =
        generateSequence(element.parent) { it.parent }
            .onEach { ProgressManager.checkCanceled() }
            .takeWhile { it !is PsiFile && !(it is Call && (CallDefinitionClause.`is`(it) || returnsAsCode(it, element))) }
            .takeWhile { !readsIn(it, element) }
            .mapNotNull { ancestor ->
                when (ancestor) {
                    is Match -> ancestor.leftOperand()?.takeIf { it.holds(element) }
                    is Call -> ArgumentPattern.holding(ancestor, element)?.takeIf { it.isAssignment }?.pattern
                    else -> null
                }?.let { Assignment(it, ancestor) }
            }
            .lastOrNull()

    private fun returnsAsCode(call: Call, element: PsiElement): Boolean =
        QuoteMacro.`is`(call) && Unquote.isQuotedBy(call, element)

    /**
     * Whether [element] sits where writing a name binds it: in a pattern that binds afresh, or on the binding side
     * of a match, where a match inside a pattern binds both its sides. Elsewhere a name is read and only a match
     * inside binds. The resolver's state cannot tell: its declaring flag is on for both sides of a match, so an
     * unbound read on the right still files itself, and unset for a statement on its own. One walk, ending at the
     * statement's body, as the descent asks this of every container with parts to order.
     */
    @RequiresReadLock
    fun binds(element: PsiElement): Boolean {
        if (isSpecialFormName(element)) return false

        var child: PsiElement = element

        for (ancestor in generateSequence(element.parent) { it.parent }) {
            ProgressManager.checkCanceled()
            if (isBody(ancestor)) return headlessFunction(ancestor) != null
            if (readsIn(ancestor, element)) return false
            when (ancestor) {
                is ElixirEexTag -> return TemplateBindings.letPattern(ancestor) != null
                is When -> if (ancestor.rightOperand().holds(child)) return false
                is UnaryOperation -> if (isPin(ancestor)) return false
                // on the right of a match, an enclosing pattern still binds: `%{a: t = {x, x}} = map`
                is Match -> if (ancestor.leftOperand().holds(child)) return true
                is InMatch -> return ancestor.leftOperand().holds(child)
                is ElixirBitString -> if (generator(ancestor) != null) return true
                is ElixirStabNoParenthesesSignature, is ElixirStabParenthesesSignature ->
                    return !isReadClauseHead(ancestor)
                is ElixirAnonymousFunction -> return true
                is Call -> {
                    if (CallDefinitionClause.`is`(ancestor)) return CallDefinitionClause.head(ancestor).holds(element)
                    if (ArgumentPattern.holding(ancestor, element) != null) return true
                }
            }
            child = ancestor
        }

        return false
    }

    /**
     * The `<-` that makes [bitString] a generator, `<<r::8, g::8 <- pixels>>`, written in its last segment: all before it is
     * one pattern, with that segment's left side.
     */
    @RequiresReadLock
    fun generator(bitString: ElixirBitString): InMatch? =
        (bitString.children.lastOrNull()?.stripAccessExpressionAndParentheses() as? InMatch)
            ?.takeIf { it.operator().operatorTokenNode().text == "<-" }

    /** The bitstring that [arrow] makes a [generator]. */
    private fun generatorOf(arrow: InMatch): ElixirBitString? =
        (arrow.withAccessExpressionAndParentheses().parent as? ElixirBitString)?.takeIf { generator(it) === arrow }

    /**
     * What binds nothing yet for [read], where a `^` pins it: the whole pattern, or the whole match, around the pin. In
     * `{x, ^x} = value` the pinned `x` is the one bound before. A walk from `%^x{}` starts at the pin itself.
     */
    @RequiresReadLock
    fun pinnedIn(read: PsiElement): PsiElement? {
        val pin = pinOf(read) ?: return null

        val around = generateSequence(pin.parent) { it.parent }.takeWhile { !isBody(it) }
        val matches = around.filterIsInstance<Match>()

        return of(pin)
            // a pin in a key is read there, but the pattern is still the one around the map
            ?: around.filterIsInstance<ElixirMapArguments>().lastOrNull { MapEntries(it).reads(pin) }?.let(::of)
            ?: around.filterIsInstance<Call>().firstNotNullOfOrNull { ArgumentPattern.holding(it, pin) }?.pattern
            ?: matches.lastOrNull { it.leftOperand().holds(pin) }?.let { match ->
                generateSequence(match) { inner ->
                    matches.firstOrNull { it.rightOperand()?.stripAccessExpressionAndParentheses() === inner }
                }.last()
            }
    }

    /** The `^` that reads [element], or [element] itself where it is that `^`; a body under a `^` binds its own names. */
    @RequiresReadLock
    fun pinOf(element: PsiElement): PsiElement? =
        generateSequence(element) { it.parent }.takeWhile { !isBody(it) }.firstOrNull(::isPin)

    internal fun isPin(element: PsiElement): Boolean =
        element is UnaryOperation && element.operator().operatorTokenNode().text == "^"

    /** Whether [container], which holds [element], reads it whatever is around them, as `%S{s | a: v}` in `%S{s | a: v} = x`. */
    private fun readsIn(container: PsiElement, element: PsiElement): Boolean = when (container) {
        is ElixirInterpolation -> true
        is ElixirMapArguments -> MapEntries(container).reads(element)
        is Type -> container.rightOperand().holds(element)
        is Call -> Unquote.isInUnquotedArgument(container, element)
        else -> false
    }

    internal fun isBody(element: PsiElement): Boolean =
        element is PsiFile || element is ElixirDoBlock || element is ElixirStabBody && !isGrouping(element)

    /** Whether [body] is all that a pair of parentheses holds, as in `^(x)`, which Elixir reads as `^x`. */
    private fun isGrouping(body: ElixirStabBody): Boolean =
        body.parent?.parent.let { it is ElixirParentheticalStab && it.stripAccessExpressionAndParentheses() !== it }

    /**
     * Whether [element] is a value, and so a read: something around it reads it ([readsIn], [ArgumentPattern.binds]), or
     * it is on the right of the nearest match where that match is not itself inside a pattern, where both sides bind:
     * `%{a: [_ | _] = x} = map` binds `x`.
     */
    @RequiresReadLock
    fun isMatchRead(element: PsiElement): Boolean {
        if (QuoteMacro.isBindQuotedKey(element)) return false

        var child: PsiElement = element
        var onRight = false

        for (ancestor in generateSequence(element.parent) { it.parent }) {
            ProgressManager.checkCanceled()
            if (readsIn(ancestor, element)) return true
            when (ancestor) {
                is PsiFile -> return onRight
                is ElixirEexTag -> if (TemplateBindings.letPattern(ancestor) != null) return false
                // a body inside a match's value reads: `f = fn -> x end`
                is Match -> if (ancestor.leftOperand().holds(child)) return false else onRight = true
                is InMatch -> return !ancestor.leftOperand().holds(child)
                is ElixirBitString -> if (generator(ancestor) != null) return false
                // a clause pattern binds both sides of a match inside it
                is ElixirStabNoParenthesesSignature, is ElixirStabParenthesesSignature ->
                    return isReadClauseHead(ancestor)
                // a definition binds in its head and reads in its body, whatever match the definition sits in
                is Call -> {
                    if (CallDefinitionClause.`is`(ancestor)) return !CallDefinitionClause.head(ancestor).holds(element)
                    ArgumentPattern.holding(ancestor, element)?.let { return !it.binds(element) }
                }
            }
            child = ancestor
        }

        return onRight
    }

    /** Whether [element] sits in a pattern's `when` guard, where a name is read. */
    fun isGuardRead(element: PsiElement): Boolean =
        generateSequence(element.parent) { it.parent }
            .takeWhile { !isBody(it) }
            .filterIsInstance<When>()
            .any { it.rightOperand().holds(element) }

    private fun PsiElement?.holds(element: PsiElement): Boolean =
        this != null && PsiTreeUtil.isAncestor(this, element, false)

    /** The `fn` whose parameters [body] is: one still missing its `->` parses them as a body with no signature. */
    private fun headlessFunction(body: PsiElement): ElixirAnonymousFunction? =
        (body.parent as? ElixirStab)?.parent as? ElixirAnonymousFunction

    /**
     * Whether the head [signature] is read like any expression: a `cond` clause's condition, or the timeout of an
     * `after` clause, `after` written as a block or as a keyword.
     */
    @RequiresReadLock
    fun isReadClauseHead(signature: PsiElement): Boolean = isAfterClauseHead(signature) || isCondClauseHead(signature)

    private fun isAfterClauseHead(signature: PsiElement): Boolean {
        val clauses = (signature.parent as? ElixirStabOperation)?.parent as? ElixirStab ?: return false

        return when (val holder = clauses.parent) {
            is ElixirBlockItem -> holder.blockIdentifier.text == "after"
            is ElixirParentheticalStab ->
                (holder.parent.let { if (it is ElixirAccessExpression) it.parent else it } as? QuotableKeywordPair)
                    ?.hasKeywordKey("after") == true
            else -> false
        }
    }

    /** The clause's own call is the first one above its stab; a stab in a body or an `fn` belongs to no call. */
    private fun isCondClauseHead(signature: PsiElement): Boolean =
        generateSequence(signature.parent) { it.parent }
            .takeWhile { it !is PsiFile && it !is ElixirStabBody && it !is ElixirAnonymousFunction }
            .filterIsInstance<Call>()
            .firstOrNull()
            ?.isCallingMacro(Module.KERNEL, Function.COND) == true
}
