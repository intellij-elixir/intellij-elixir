package org.elixir_lang.psi.impl

import com.ericsson.otp.erlang.OtpErlangAtom
import com.ericsson.otp.erlang.OtpErlangObject
import com.ericsson.otp.erlang.OtpErlangTuple
import com.intellij.psi.PsiElement
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.Macro
import org.elixir_lang.Module.NO_VALUE
import org.elixir_lang.Module.concat
import org.elixir_lang.Module.split
import org.elixir_lang.lowering.AtomName
import org.elixir_lang.psi.AtOperation
import org.elixir_lang.psi.ElixirAtIdentifier
import org.elixir_lang.psi.ElixirAtom
import org.elixir_lang.psi.ElixirAtomKeyword
import org.elixir_lang.psi.ElixirIdentifier
import org.elixir_lang.psi.ElixirNullaryRangeOperation
import org.elixir_lang.psi.QualifiableAlias
import org.elixir_lang.psi.Quotable
import org.elixir_lang.psi.qualifier
import org.elixir_lang.psi.call.Call
import org.elixir_lang.psi.call.name.Function.UNQUOTE
import org.elixir_lang.psi.call.name.Function.__MODULE__
import org.elixir_lang.psi.impl.call.finalArguments
import org.elixir_lang.structure_view.element.CallDefinitionHead

/**
 * The value of the atom [quotable] quotes to; `null` when it quotes to something else, as an interpolated atom does.
 */
@RequiresReadLock
fun quotedAtomValue(quotable: Quotable): String? {
    return AtomName.of(quotable)
}

/**
 * The text [atom] is written as, its quotes kept. It is the name an atom that quotes to no value, as an interpolated one,
 * keeps in place of [quotedAtomValue].
 */
fun writtenAtomText(atom: ElixirAtom): String = writtenAtom(atom).text

/** The element [atom]'s name is written as, after its colon, its quotes kept. */
fun writtenAtom(atom: ElixirAtom): PsiElement = atom.node.lastChildNode.psi

/**
 * The module [element] names, read without expansion. An atom, or an alias headed by `Elixir`, names its module outright
 * ([ModuleName.absolute]) by its [org.elixir_lang.Module.indexName]. Any other alias joins its segments, with a
 * `__MODULE__` head kept for expansion and any other head that is not an alias as [NO_VALUE]. `null` when [element]
 * quotes to anything else. A member of `Foo.{A, B}` names its qualifier's module with its own name added, rooted where the
 * qualifier is, an atom's as `Module.concat/2` adds it: `Foo.{:"Elixir.A"}` is `Foo.A` (`elixir_expand.erl:623-624`).
 */
@RequiresReadLock
fun moduleName(element: PsiElement): ModuleName? {
    val member = multipleAliasesMember(element)

    if (member != null) {
        return moduleName(member.qualifier)?.let { qualifier ->
            val joined = concat(qualifier.name, member.name)

            // `Elixir.{Foo}` is rooted as `Elixir.Foo` is
            if (qualifier.absolute) qualifier.copy(name = joined) else aliasModuleName(split(joined))
        }
    }

    return writtenModuleName(element)
}

/** The qualifier and the own name of [element] as a member of `Foo.{A, :"Elixir.B"}`, or `null` where it is no member. */
@RequiresReadLock
internal fun multipleAliasesMember(element: PsiElement): MultipleAliasesMember? =
    when (element) {
        is QualifiableAlias -> element.multipleAliasesMember()
        is ElixirAtom -> element.multipleAliasesMember()
        else -> null
    }

/** The qualifier and the module name of this atom as a member of `Foo.{:"Elixir.A"}`, or `null` where it is no member. */
@RequiresReadLock
private fun ElixirAtom.multipleAliasesMember(): MultipleAliasesMember? =
    enclosingMultipleAliases()?.qualifier()?.let { qualifier ->
        writtenModuleName(this)?.let { MultipleAliasesMember(qualifier, it.name) }
    }

/** The module [element] names as written, read from its own quote alone: a member of `Foo.{A, B}` under no qualifier. */
@RequiresReadLock
internal fun writtenModuleName(element: PsiElement): ModuleName? {
    return when (val quoted = (element as? Quotable)?.quote()) {
        is OtpErlangAtom -> ModuleName(org.elixir_lang.Module.indexName(quoted.atomValue()), absolute = true)
        is OtpErlangTuple ->
            if (Macro.isAliases(quoted)) aliasesModuleName(Macro.callArguments(quoted).elements()) else null
        else -> null
    }
}

data class ModuleName(val name: String, val absolute: Boolean)

private fun aliasesModuleName(segments: Array<OtpErlangObject>): ModuleName? {
    val head = segments.firstOrNull() ?: return null
    val tail = segments.drop(1).map { (it as? OtpErlangAtom)?.atomValue() ?: return null }

    val headName = when {
        head is OtpErlangAtom -> head.atomValue()
        isModuleVariable(head) -> __MODULE__
        else -> NO_VALUE
    }

    return aliasModuleName(listOf(headName) + tail)
}

/** The module the alias [segments] name: outright where an `Elixir` head has a tail, otherwise joined. */
private fun aliasModuleName(segments: List<String>): ModuleName {
    val name = segments.joinToString(".")

    return if (segments.first() == ELIXIR && segments.size > 1) {
        ModuleName(org.elixir_lang.Module.indexName(name), absolute = true)
    } else {
        ModuleName(name, absolute = false)
    }
}

private const val ELIXIR = "Elixir"

private fun isModuleVariable(quoted: OtpErlangObject): Boolean =
    quoted is OtpErlangTuple && quoted.arity() == 3 && (quoted.elementAt(0) as? OtpErlangAtom)?.atomValue() == __MODULE__

/**
 * The attribute name [atOperation] reads or sets, without its `@`: the name of its [moduleAttributeCall]. `null` when
 * it applies to anything else.
 */
@RequiresReadLock
fun moduleAttributeAtom(atOperation: AtOperation): String? {
    return moduleAttributeCall(atOperation)?.functionNameElement()?.let { AtomName.of(it) }
}

/** The attribute name [atIdentifier] declares, without its `@`. */
@RequiresReadLock
fun moduleAttributeAtom(atIdentifier: ElixirAtIdentifier): String? {
    return AtomName.of(atIdentifier)
}

/** The call [atOperation] applies to, through parentheses around one expression, when an identifier names it. */
@RequiresReadLock
fun moduleAttributeCall(atOperation: AtOperation): Call? =
    (atOperation.operand()?.stripAccessExpressionAndParentheses() as? Call)
        ?.takeIf { it.functionNameElement() is ElixirIdentifier }

/** The [moduleAttributeCall] of [atOperation] where it reads the attribute: `@limit(3)`, with an argument, sets it. */
@RequiresReadLock
fun moduleAttributeRead(atOperation: AtOperation): Call? =
    moduleAttributeCall(atOperation)?.takeIf { it.finalArguments().isNullOrEmpty() }

/** The atom value of the name [call] uses. */
@RequiresReadLock
fun functionNameAtomValue(call: Call): String? {
    return (call.functionNameElement() as? Quotable)?.let(::quotedAtomValue)
}

/**
 * The atom value a definition [head] names: its name, or for an `unquote(atom)` head, that atom. A `(..)` head is the
 * whole name `..`.
 */
@RequiresReadLock
fun headAtomValue(head: PsiElement): String? {
    return headAtomQuotable(head)?.let(::quotedAtomValue)
        ?: (CallDefinitionHead.strip(head) as? ElixirNullaryRangeOperation)?.text
}

/** The element [headAtomValue] reads for [head]. */
@RequiresReadLock
internal fun headAtomQuotable(head: PsiElement): Quotable? {
    val stripped = CallDefinitionHead.strip(head)

    return if (stripped is Call && stripped.functionName() == UNQUOTE) {
        stripped.primaryArguments()?.singleOrNull()?.stripAccessExpression()
            ?.takeIf { it is ElixirAtom || it is ElixirAtomKeyword }
    } else {
        CallDefinitionHead.nameIdentifier(head)
    } as? Quotable
}
