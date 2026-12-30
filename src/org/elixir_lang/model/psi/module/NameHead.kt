package org.elixir_lang.model.psi.module

import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.model.psi.alias.AliasSymbol
import org.elixir_lang.psi.ElixirFile
import org.elixir_lang.psi.QualifiableAlias
import org.elixir_lang.psi.QualifiedAlias
import org.elixir_lang.psi.__MODULE__
import org.elixir_lang.psi.call.name.Module.ELIXIR_PREFIX
import org.elixir_lang.psi.impl.moduleName
import org.elixir_lang.psi.impl.multipleAliasesMember
import org.elixir_lang.psi.qualifier

/**
 * The [text] the name of a module starts with, and the [module] it stands for there, by which the rest of the name is
 * read: `Inner` of `Inner.Sub` after `alias A.Inner`, which stands for `A.Inner`. Both are empty where the name is
 * written in full from `Elixir.`; [text] alone is where the name leaves out what it is read under, as `Sub` of
 * `A.{Sub}` does.
 */
internal class NameHead private constructor(
    private val written: String,
    private val rooted: Boolean,
    val text: String,
    val module: String,
    private val binding: Binding
) {
    enum class Binding {
        /** An alias of the module binds the module's last segment. */
        LAST_SEGMENT,

        /** An `as:` name or `__MODULE__`, which stays when the module is renamed. */
        KEPT,

        /** No form says what the text is, so it stands for the same module once another is renamed. */
        NONE,
    }

    /** Whether a form binds the head to [module], and so to what a rename makes of it. */
    fun isBoundTo(module: String): Boolean = binding != Binding.NONE && this.module == module

    /** Whether a name that starts with the head stays as written where [module] is renamed. */
    val isKept: Boolean get() = binding == Binding.KEPT || text.isEmpty()

    /** What stands for [module], the head's own, once it is renamed, when an alias of it binds [alias]. */
    fun textFor(alias: String): String = if (binding == Binding.LAST_SEGMENT) alias else text

    /** [ModuleSymbol.textAt] of the whole name, for [current]. */
    fun textAt(current: ((String) -> String)?): ((String) -> String)? = ModuleSymbol.textAt(written, rooted, current)

    companion object {
        /**
         * The head of [alias], a name of [module], which a written alias in scope binds where it is [aliased]; `null` where a
         * call other than `__MODULE__` qualifies the name.
         */
        @RequiresReadLock
        fun of(alias: QualifiableAlias, module: String, aliased: Boolean): NameHead? {
            val written = writtenName(alias)
            // A member of a group, `Sub` in `Inner.{Sub}`, has no head of its own, and `Elixir.Sub` there is `Inner.Elixir.Sub`.
            if (alias.multipleAliasesMember() != null) return of(written, written, module, Binding.NONE)
            if (moduleName(alias)?.absolute == true) return rooted(written)

            val first = chainNodes(alias).last()
            val qualifier = (first as? QualifiedAlias)?.qualifier()

            return when {
                qualifier != null -> if (__MODULE__.isUse(qualifier)) of(written, qualifier.text, module, Binding.KEPT) else null
                AliasSymbol.usedAt(alias) != null -> of(written, first.text, module, Binding.KEPT)
                else -> of(written, first.text, module, if (aliased) Binding.LAST_SEGMENT else Binding.NONE)
            }
        }

        /**
         * The head of [alias], a use of the module a rename names, as [of] gives it, but for a `__MODULE__`: that is one head
         * with the segment after it, so a rename of `Outer.Sub` writes `__MODULE__.Sub` in full.
         */
        @RequiresReadLock
        fun ofUse(alias: QualifiableAlias, module: String, aliased: Boolean): NameHead {
            val first = chainNodes(alias).last()

            return of(alias, module, aliased)?.takeUnless { first is QualifiedAlias }
                ?: of(writtenName(alias), writtenName(first), module, Binding.NONE)
        }

        /** The head of [chain], a name of [module] in the markup of [template], as an alias's is given. */
        @RequiresReadLock
        fun of(template: ElixirFile, chain: String, module: String, aliased: Boolean): NameHead {
            if (chain.startsWith(ELIXIR_PREFIX)) return rooted(chain)
            val head = chain.substringBefore('.')

            return of(
                chain,
                head,
                module,
                when {
                    AliasSymbol.usedInTag(template, head) != null -> Binding.KEPT
                    aliased -> Binding.LAST_SEGMENT
                    else -> Binding.NONE
                },
            )
        }

        /** The head of [written], a name written in full from `Elixir.`. */
        private fun rooted(written: String): NameHead = NameHead(written, true, "", "", Binding.NONE)

        /** The head [text] of [written], a name of [module] that isn't written from `Elixir.`, as [binding] binds it. */
        fun of(written: String, text: String, module: String, binding: Binding): NameHead {
            val tail = written.removePrefix(text)

            return if (binding == Binding.NONE && tail.isEmpty()) {
                NameHead(written, false, "", if (module.endsWith(".$written")) module.removeSuffix(".$written") else "", binding)
            } else {
                NameHead(written, false, text, module.removeSuffix(tail), binding)
            }
        }
    }
}
