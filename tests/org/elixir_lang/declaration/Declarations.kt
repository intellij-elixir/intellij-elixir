package org.elixir_lang.declaration

import com.intellij.openapi.util.TextRange
import com.intellij.testFramework.LightVirtualFile
import org.elixir_lang.call.Visibility

/** A function whose visibility is not decided yet. */
internal val UNDECIDED_FUNCTION = Definer.DEF.capabilities.copy(visibility = Visibility.UNDECIDED)

/** A macro whose visibility is not decided yet. */
internal val UNDECIDED_MACRO = Definer.DEFMACRO.capabilities.copy(visibility = Visibility.UNDECIDED)

/**
 * A source declaration in `m.ex`, at [offset] so that declarations otherwise alike are distinct, with [definer]'s
 * capabilities unless [capabilities] says otherwise.
 */
internal fun declaration(
    name: String,
    arity: ArityKnowledge,
    definer: Definer = Definer.DEF,
    offset: Int = 0,
    capabilities: Capabilities = definer.capabilities,
): Declaration =
    Declaration(
        name,
        arity,
        capabilities,
        Declared.Source(Form.CLAUSE, SourceOrigin(LightVirtualFile("m.ex"), 0, TextRange(offset, offset)))
    )
