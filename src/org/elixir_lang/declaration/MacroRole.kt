package org.elixir_lang.declaration

import com.intellij.openapi.progress.ProgressManager
import com.intellij.psi.PsiElement
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.psi.CallDefinitionClause
import org.elixir_lang.psi.ElixirParentheticalStab
import org.elixir_lang.psi.ElixirStab
import org.elixir_lang.psi.call.Call
import org.elixir_lang.psi.impl.call.blockKeywordPairs
import org.elixir_lang.psi.impl.childExpressions
import org.elixir_lang.psi.impl.keywordAtom

/**
 * How the plugin models a macro of `Kernel` or `Kernel.SpecialForms`, and what a `do` block given to it does to the
 * module around it.
 *
 * [block] is module accumulation only: whether a definition, attribute or `defstruct` written in the block belongs to
 * the enclosing module. It is not variable or directive scope: `if` is [Block.IN_PLACE], yet a variable bound or an
 * `alias` made in its block does not outlive the block.
 *
 * [value] is what a call's value can be. A `for` runs its block in place, as an `if` does, but gives its own value, not
 * its block's last expression.
 *
 * The table is keyed by name, and some names are a macro at one arity and a function at another (`get_in/1` and
 * `get_in/2`), so a role does not say that a call is a macro call.
 */
data class MacroRole(val modelling: Modelling, val block: Block, val value: Value = Value.ANY) {
    enum class Modelling {
        /** A form of `Kernel.SpecialForms`, which the expander implements itself. */
        SPECIAL_FORM,

        /** A macro whose effect the plugin writes down instead of expanding it. */
        SUMMARY,

        /** A macro whose expansion the expander follows. */
        EXPANDED,

        /** A macro the plugin does not model. */
        OPAQUE
    }

    enum class Block {
        /** The block runs as part of the enclosing module's body. */
        IN_PLACE,

        /** Nothing written in the block belongs to the enclosing module: a new module, a function body, or data. */
        BOUNDARY,

        /** Only the macro's expansion can say; the role of a macro the table does not list that is given a block. */
        EXPANSION_DEPENDENT,

        /** The macro takes no `do` block. */
        NOT_A_BLOCK
    }

    enum class Value {
        /** The last expression of one of the call's blocks. */
        BLOCK_TAIL,

        /** `if`'s and `unless`'s: the last expression of its `do` or `else` block, or, with no `else`, `nil`. */
        BLOCK_TAIL_OR_NIL,

        /**
         * `try`'s: the last expression of its body, or of each of its `else` clauses, which replace the body, or of a
         * `rescue` or `catch` clause. Its `after` gives no value.
         */
        TRY_TAIL,

        /**
         * `with`'s: the last expression of its `do` block or of one of its `else` clauses, or, with no `else`, the value a
         * clause failed to match.
         */
        BLOCK_TAIL_OR_UNMATCHED,

        /** Never a keyword list, so never a config file's config: a module, a list of modules or a `{:module, ...}` tuple. */
        NEVER_CONFIG,

        /** Any value the table doesn't narrow. */
        ANY
    }

    companion object {
        private val BY_NAME: Map<String, MacroRole> =
            listOf(
                MacroRole(Modelling.SPECIAL_FORM, Block.IN_PLACE, Value.BLOCK_TAIL) to listOf("case", "cond", "receive"),
                MacroRole(Modelling.SPECIAL_FORM, Block.IN_PLACE, Value.TRY_TAIL) to listOf("try"),
                MacroRole(Modelling.SPECIAL_FORM, Block.IN_PLACE, Value.BLOCK_TAIL_OR_UNMATCHED) to listOf("with"),
                MacroRole(Modelling.SPECIAL_FORM, Block.IN_PLACE) to listOf("for"),
                MacroRole(Modelling.SPECIAL_FORM, Block.BOUNDARY) to listOf("quote"),
                MacroRole(Modelling.SPECIAL_FORM, Block.NOT_A_BLOCK, Value.NEVER_CONFIG) to
                    listOf("alias", "import", "require"),
                MacroRole(Modelling.SPECIAL_FORM, Block.NOT_A_BLOCK) to
                    listOf(
                        "%", "%{}", "&", ".", "::", "<<>>", "=", "^", "{}", "__CALLER__", "__DIR__", "__ENV__",
                        "__MODULE__", "__STACKTRACE__", "__aliases__", "__block__", "__cursor__", "fn", "super",
                        "unquote", "unquote_splicing"
                    ),
                MacroRole(Modelling.EXPANDED, Block.NOT_A_BLOCK) to
                    listOf(
                        "get_and_update_in", "get_in", "is_exception", "is_nil", "is_non_struct_map", "is_struct",
                        "match?", "pop_in", "put_in", "reraise", "tap", "then", "to_char_list", "to_charlist", "update_in"
                    ),
                // Its expansion is whatever the `:dbg_callback` configured at compile time makes it.
                MacroRole(Modelling.OPAQUE, Block.NOT_A_BLOCK) to listOf("dbg")
            ).flatMap { (role, names) -> names.map { it to role } }.plus(summaries()).let { pairs ->
                pairs.toMap().also { check(it.size == pairs.size) { "a name is given two roles" } }
            }

        /** Each name [MacroKey] summarises in `Kernel`, once, with the block and value its keys share. */
        private fun summaries(): List<Pair<String, MacroRole>> =
            MacroKey.entries
                .filter { it.receiver == "Elixir.Kernel" }
                .groupBy { it.macroName }
                .map { (name, keys) ->
                    val block = keys.map { it.block }.distinct().single()
                    val value = keys.map { it.value }.distinct().single()

                    name to MacroRole(Modelling.SUMMARY, block, value)
                }

        /** The role of the `Kernel` or `Kernel.SpecialForms` macro [name], or `null` when the table does not list it. */
        fun listed(name: String): MacroRole? = BY_NAME[name]

        /** What [call]'s value can be, as the `Kernel` macro or special form it calls, unqualified or not, gives it. */
        @RequiresReadLock
        fun value(call: Call): Value = CallDefinitionClause.macroRole(call).value

        fun of(name: String, hasDoBlock: Boolean): MacroRole = listed(name) ?: unlisted(hasDoBlock)

        /** The role of a macro that is not one of `Kernel`'s or `Kernel.SpecialForms`'s. */
        fun unlisted(hasDoBlock: Boolean): MacroRole =
            MacroRole(Modelling.OPAQUE, if (hasDoBlock) Block.EXPANSION_DEPENDENT else Block.NOT_A_BLOCK)
    }
}

/**
 * The statements of each clause whose last value [element] may give. A parenthesis, `(a; b)`, runs its statements as one
 * clause. A call's are as its [MacroRole.value] reads them, where it branches, or, where it is a [definition], a function
 * definition, which with any block besides `do` is an implicit `try` ([MacroRole.Value.TRY_TAIL]). A missing `else`
 * gives `nil`, an empty clause, for [MacroRole.Value.BLOCK_TAIL_OR_NIL], and the unmatched value, `null`, for
 * [MacroRole.Value.BLOCK_TAIL_OR_UNMATCHED]. A `do` that isn't written is `null` too. `null` where [element] is neither a
 * parenthesis nor a call that branches.
 */
@RequiresReadLock
fun branchCandidates(element: PsiElement, definition: Boolean = false): List<List<PsiElement>?>? {
    if (element is ElixirParentheticalStab) return clauses(element.stab)
    val call = element as? Call ?: return null
    val value = if (definition) MacroRole.Value.TRY_TAIL else MacroRole.value(call)
    val withoutElse: List<List<PsiElement>?> = when (value) {
        MacroRole.Value.BLOCK_TAIL, MacroRole.Value.TRY_TAIL -> emptyList()
        MacroRole.Value.BLOCK_TAIL_OR_NIL -> listOf(emptyList())
        MacroRole.Value.BLOCK_TAIL_OR_UNMATCHED -> listOf(null)
        MacroRole.Value.NEVER_CONFIG, MacroRole.Value.ANY -> return null
    }
    val blocks = blocks(call, clausesOnly = value == MacroRole.Value.BLOCK_TAIL)
    val hasElse = blocks.any { (keyword, _) -> keyword == ELSE }
    val given = blocks
        .filterNot { (keyword, _) -> value == MacroRole.Value.TRY_TAIL && (keyword == AFTER || keyword == DO && hasElse) }
        .flatMap { (_, clauses) -> clauses }

    return if (hasElse) given else given + withoutElse
}

/**
 * Each block of [call], its `do` first, keyed by its keyword, with the statements of each of its clauses: one for a
 * body, one for each `->` clause, and a keyword's value as one statement. A `do` that isn't written is one clause of
 * `null`. Where [call]'s blocks hold only `->` clauses ([clausesOnly]), as a `case`'s, `cond`'s or `receive`'s do, an
 * empty block has none: a `receive` with only an `after` gives its `after`'s value.
 */
@RequiresReadLock
private fun blocks(call: Call, clausesOnly: Boolean): List<Pair<String, List<List<PsiElement>?>>> {
    val doBlock = call.doBlock ?: return call.blockKeywordPairs()
        .mapNotNull { pair -> pair.keywordAtom()?.let { keyword -> keyword to listOf(listOf(pair.keywordValue)) } }
        .ifEmpty { listOf(DO to listOf(null)) }

    return listOf(DO to clauses(doBlock.stab, clausesOnly)) +
        doBlock.blockList?.blockItemList.orEmpty().map { it.blockIdentifier.text to clauses(it.stab, clausesOnly) }
}

/**
 * The statements of [stab]'s body, or of each of its clauses' bodies. An empty body, `nil`, has none, and an empty
 * block of [clausesOnly] has no clause.
 */
@RequiresReadLock
private fun clauses(stab: ElixirStab?, clausesOnly: Boolean = false): List<List<PsiElement>> {
    ProgressManager.checkCanceled()

    return stab?.stabBody?.let { listOf(it.childExpressions().toList()) }
        ?: stab?.stabOperationList.orEmpty()
            .map { it.stabBody?.childExpressions()?.toList().orEmpty() }
            .ifEmpty { if (clausesOnly) emptyList() else listOf(emptyList()) }
}

private const val DO = "do"
private const val ELSE = "else"
private const val AFTER = "after"
