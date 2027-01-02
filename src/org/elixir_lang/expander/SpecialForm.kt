package org.elixir_lang.expander

import com.intellij.psi.PsiElement
import org.elixir_lang.declaration.ArityKnowledge
import org.elixir_lang.declaration.admits
import org.elixir_lang.language_level.ElixirLanguageFeature.CURSOR_RAISES
import org.elixir_lang.language_level.ElixirLanguageLevel
import org.elixir_lang.psi.ArityInterval
import org.elixir_lang.psi.UnqualifiedNoArgumentsCall
import org.elixir_lang.psi.arityInterval

/** `elixir_import:special_form/2`: whether [name]/[arity] is a special form, which an `import` can't bring in. */
internal fun specialForm(name: String, arity: Int, level: ElixirLanguageLevel): Boolean =
    specialFormArity(name) { level }?.admits(arity) == true

/** Whether a call of [name] is a special form at every count of arguments [arity] holds. */
internal fun specialForm(name: String, arity: ArityInterval, level: ElixirLanguageLevel): Boolean =
    specialFormCallArity(name) { level }?.arityInterval()?.intersect(arity) == arity

/**
 * The arities at which a call of [name] is a special form, `null` where none is: those of [specialFormArity], but for
 * `for` and `with` given none, which are calls of a function, though an `import` brings neither in.
 */
internal fun specialFormCallArity(name: String, level: () -> ElixirLanguageLevel): ArityKnowledge? =
    if (name == "for" || name == "with") ArityKnowledge.Open(1) else specialFormArity(name, level)

/**
 * Whether [name] with nothing given to it is a special form, as `__MODULE__` is, and so no variable. `for`, `with` and
 * `super` are variables there.
 */
internal fun isSpecialFormName(name: String?): Boolean = SPECIFIC_ARITY[name]?.admits(0) == true

/** Whether [element] is a call written as such a name. The `__MODULE__` of `%__MODULE__{}` is no call. */
internal fun isSpecialFormName(element: PsiElement): Boolean =
    element is UnqualifiedNoArgumentsCall<*> && isSpecialFormName(element.functionName())

/**
 * The arities `elixir_import:special_form/2` takes [name] at, `null` where it is no special form. [level] is asked only for
 * a name that is one at some levels.
 */
internal fun specialFormArity(name: String, level: () -> ElixirLanguageLevel): ArityKnowledge? =
    when (name) {
        "__cursor__" -> ArityKnowledge.Open(0).takeIf { CURSOR_RAISES.isSufficient(level()) }
        in ANY_ARITY -> ArityKnowledge.Open(0)
        else -> SPECIFIC_ARITY[name]
    }

private val ANY_ARITY = setOf("__aliases__", "__block__", "->", "<<>>", "{}", "%{}", "fn", "super", "for", "with")

private val SPECIFIC_ARITY: Map<String, ArityKnowledge> = mapOf(
    "&" to ArityKnowledge.Exact(1),
    "^" to ArityKnowledge.Exact(1),
    "=" to ArityKnowledge.Exact(2),
    "%" to ArityKnowledge.Exact(2),
    "|" to ArityKnowledge.Exact(2),
    "." to ArityKnowledge.Exact(2),
    "::" to ArityKnowledge.Exact(2),
    "alias" to ArityKnowledge.Range(1, 2),
    "require" to ArityKnowledge.Range(1, 2),
    "import" to ArityKnowledge.Range(1, 2),
    "__ENV__" to ArityKnowledge.Exact(0),
    "__CALLER__" to ArityKnowledge.Exact(0),
    "__STACKTRACE__" to ArityKnowledge.Exact(0),
    "__MODULE__" to ArityKnowledge.Exact(0),
    "__DIR__" to ArityKnowledge.Exact(0),
    "quote" to ArityKnowledge.Range(1, 2),
    "unquote" to ArityKnowledge.Exact(1),
    "unquote_splicing" to ArityKnowledge.Exact(1),
    "cond" to ArityKnowledge.Exact(1),
    "case" to ArityKnowledge.Exact(2),
    "try" to ArityKnowledge.Exact(1),
    "receive" to ArityKnowledge.Exact(1),
)
