package org.elixir_lang.expander

import com.ericsson.otp.erlang.OtpErlangAtom
import com.ericsson.otp.erlang.OtpErlangExternalFun
import com.ericsson.otp.erlang.OtpErlangObject
import com.ericsson.otp.erlang.OtpErlangTuple
import com.intellij.openapi.util.TextRange
import org.elixir_lang.declaration.NamedFunction
import org.elixir_lang.lowering.ElixirAst
import org.elixir_lang.psi.Import.Term

/**
 * The functions a run called or applied by a name made from an atom its file writes, and those it captured beside such an
 * atom, by that atom's range.
 */
internal class NameTies {
    private val byAtom = HashMap<TextRange, MutableSet<NamedFunction>>()

    /** By the atom's name too: a name computed from an atom, as `Module.concat([:a])` is, is tied to it but isn't it. */
    private val besideAtom = HashMap<Pair<TextRange, String>, MutableSet<NamedFunction>>()

    /** The functions, in the order the run recorded them. */
    fun at(atom: TextRange): Set<NamedFunction> = byAtom[atom].orEmpty()

    /** The functions captured in a map that pairs their module with [atom], named [name], in the order the run recorded them. */
    fun beside(atom: TextRange, name: String): Set<NamedFunction> = besideAtom[atom to name].orEmpty()

    /**
     * A map the run evaluated holds [values]: a function captured in it is tied to each atom paired there with the
     * function's module, as Phoenix LiveView holds a hook's `{module, argument}` beside `&module.on_mount/4`. [marks] and
     * [origins] say which node made the atom.
     */
    fun held(values: List<OtpErlangObject>, marks: Marks, origins: Origins) {
        for (function in values.filterIsInstance<OtpErlangExternalFun>()) {
            for (pair in values.filterIsInstance<OtpErlangTuple>()) {
                if (pair.arity() != 2 || (pair.elementAt(0) as? OtpErlangAtom)?.atomValue() != function.module) continue

                val atom = pair.elementAt(1) as? OtpErlangAtom ?: continue
                val origin = marks.of(atom)?.takeUnless(origins::isExpanded) ?: continue

                besideAtom.getOrPut(origin to atom.atomValue()) { LinkedHashSet(1) } +=
                    NamedFunction(function.module, function.function, function.arity)
            }
        }
    }

    /**
     * [node] dispatches as a call of [function]. A call the file itself writes, no macro having made it or its name, has
     * no atom for a name.
     */
    fun dispatched(node: ElixirAst, function: NamedFunction, origins: Origins) {
        val callee = (node as? ElixirAst.Call)?.callee ?: return
        val name = callee as? ElixirAst.Literal.Atom ?: dotArguments(callee)?.getOrNull(1) ?: return

        if (name.meta.built || origins.isExpanded(node.meta.origin)) {
            named(name.meta.origin, node, function, origins)
        }
    }

    /** [node], an `apply/3` whose [arguments] expanded to these, calls what they say, as [dispatched] has a call. */
    fun applies(node: ElixirAst.Call, arguments: Term.List, origins: Origins) {
        val (module, _, list) = arguments.elements
        val name = node.arguments!![1] as? ElixirAst.Literal.Atom ?: return

        if (module !is Term.Atom) return

        val arity = properLength(list) ?: return

        if (name.meta.built || origins.isExpanded(node.meta.origin)) {
            named(name.meta.origin, node, NamedFunction(module.name, name.name, arity), origins)
        }
    }

    /**
     * [call] called [function] by a name made from the node at [atom]: none, where that is [call]'s own origin, or, as
     * [origins] have it, a macro's call.
     */
    fun named(atom: TextRange, call: ElixirAst, function: NamedFunction, origins: Origins) {
        if (!atom.isEmpty && atom != call.meta.origin && !origins.isExpanded(atom)) {
            byAtom.getOrPut(atom) { LinkedHashSet(1) } += function
        }
    }

    /** The length of [list], where it is known to be a proper list: `[a | [b]]` has two elements. */
    private fun properLength(list: Term): Int? {
        var length = 0
        var rest: Term? = list

        while (rest is Term.List) {
            length += rest.elements.size
            rest = rest.tail
        }

        return length.takeIf { rest == null }
    }
}
