package org.elixir_lang.declaration

import com.intellij.psi.PsiElement
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.psi.call.Call
import org.elixir_lang.psi.call.SyntacticCall
import org.elixir_lang.psi.call.name.Module.ELIXIR_PREFIX
import org.elixir_lang.psi.call.qualification.Qualified

/** What a call is to ExUnit: the tests it runs, by their lines, 1-based as ExUnit's `line` tag is. */
sealed interface ExUnitPart {
    /** The test, or tests, registered at [line]. */
    data class Test(val line: Int) : ExUnitPart

    /** A call holding tests, registered at [lines]. */
    sealed interface Group : ExUnitPart {
        val lines: Set<Int>
    }

    /** A `describe` block, whose tests are registered at [lines]. */
    data class Describe(override val lines: Set<Int>) : Group

    /**
     * A test module call, whose tests are registered at [lines]. [modules] holds each module it defines, as atom text
     * without a leading `Elixir.`.
     */
    data class TestModule(override val lines: Set<Int>, val modules: Set<String>) : Group

    data object None : ExUnitPart
}

/** The [ExUnitPart.TestModule] of a call whose tests are at [lines] and which defines the modules [atoms]. */
internal fun testModule(lines: Set<Int>, atoms: List<String>): ExUnitPart.TestModule =
    ExUnitPart.TestModule(lines, atoms.mapTo(LinkedHashSet()) { it.removePrefix(ELIXIR_PREFIX) })

/** Whether [call] is written with its name first. */
@RequiresReadLock
internal fun isWrittenNameFirst(call: Call): Boolean = call.firstChild == call.functionNameElement()

/**
 * Whether the run gutter asks about [call]: it is written with its name first, or after a qualifier, as an infix
 * operator isn't, and it isn't a side of a match.
 */
@RequiresReadLock
internal fun canHaveRunMarker(call: Call): Boolean =
    !SyntacticCall.of(call).isMatchOperand() && (isWrittenNameFirst(call) || call is Qualified)

/** The line [element] starts on, as ExUnit counts lines. */
@RequiresReadLock
internal fun startLine(element: PsiElement): Int =
    element.containingFile.fileDocument.getLineNumber(element.textRange.startOffset) + 1
