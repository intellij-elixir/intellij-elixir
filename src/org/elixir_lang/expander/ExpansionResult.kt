package org.elixir_lang.expander

import com.intellij.openapi.util.TextRange
import org.elixir_lang.declaration.NamedFunction
import org.elixir_lang.declaration.RouteArgument
import org.elixir_lang.lowering.ElixirAst

/**
 * Where code the expander doesn't follow may have written a module being compiled ([mayHaveWritten]): the node [at]
 * whose run it was, the text of what [declined] there, where anything did, and the [module] whose body ran it, `null`
 * at a file's top level.
 */
internal data class Written(val at: ElixirAst, val declined: String?, val module: String?)

/**
 * What compiling one module gives: what it defines, each body's expansion in the order Elixir expands them, the errors
 * Elixir reported, and how the module ended.
 *
 * @property module the module's name as atom text, or, where it isn't an atom, as `inspect/1` shows it
 * @property origin the origin of the node that defined the module
 * @property units the module body, then each definition's body in the order Elixir expands them
 * @property errors the errors reported in this module and by the checks once its body ran, in Elixir's order; a nested
 *   module's are its own
 * @property warnings the warnings reported in this module, in Elixir's order; a nested module's are its own
 * @property opaque each unit's [Expansion.Opaque]
 * @property consulted the modules whose exports the module's expansion read
 * @property attributes what the module body did to its attributes
 * @property struct the struct `defstruct` recorded in the module body, or `null` where nothing recorded one
 * @property certain whether what compiling the module did is Elixir's: Elixir runs the `defmodule` where the expander
 *   did, it compiled, every statement of its body ran with Elixir's outcome, and no `@after_compile` callback runs code
 *   the expander doesn't follow
 * @property definitionsKnown whether what the module defines is known, as other files read it where the project
 *   compiles: it compiled, its `defmodule` and each around it are placed where Elixir runs them ([BodyValues.placed]),
 *   its tables hold what Elixir's do ([Compiling.tablesCertain]), and no `@after_compile` callback runs code the
 *   expander doesn't follow
 * @property ownDefinitionsKnown whether what the module defines is known to its own code: its body ran to its end and
 *   Elixir stored every definition, whatever it reported or raised after, its `defmodule` and each around it are placed
 *   where Elixir runs them, and its tables hold what Elixir's do
 * @property structKnown whether what [struct] says of the module, that it has one or none, is known, as other files read
 *   it, whatever else the module defines is: it compiled, its `defmodule` and each around it are placed where Elixir
 *   runs them, every definition's name is known, no module nested in it stopped, and nothing that ran is code the
 *   expander doesn't know that may have given it a struct
 * @property structRecorded whether [struct] is the module's wherever what Elixir ran of it up to its first stop may have
 *   given it one ([Compiling.structRecorded])
 * @property assumed whether the run made an assumption ([Run.assumptions]) by the module body's end, which the body may
 *   have read, so what it defines may not be what a use elsewhere sees
 * @property assumedBeyondBuild whether it made one of anything but the default build's config ([Assumptions.anyBeyondBuild])
 * @property written where code the expander doesn't follow first may have written the module, or `null`
 */
internal data class ExpansionResult(
    val module: String,
    val origin: TextRange,
    val table: DefinitionTable,
    val units: List<Unit>,
    val errors: List<Reported>,
    val warnings: List<Recorded>,
    val ended: Ended,
    val opaque: List<Expansion.Opaque>,
    val consulted: Set<String>,
    val nested: List<ExpansionResult>,
    val attributes: AttributeLog,
    val struct: ModuleStruct?,
    val certain: Boolean,
    val definitionsKnown: Boolean,
    val ownDefinitionsKnown: Boolean,
    val structKnown: Boolean,
    val structRecorded: Boolean,
    val assumed: Boolean,
    val assumedBeyondBuild: Boolean,
    val written: Written?,
) {
    /**
     * Whether the module's run ended before what it defines was known to its own code. One whose errors raised nothing
     * ([Ended.Tainted]) ran to its end.
     */
    val cutShort: Boolean get() = ended.endsRun && ended != Ended.Tainted && !ownDefinitionsKnown

    /** The tests the module's [EX_UNIT_TESTS_ATTRIBUTE] holds, kept once read; `null` where it is absent or unreadable. */
    val exUnitTests: List<RegisteredTest>? by lazy(LazyThreadSafetyMode.PUBLICATION) {
        attributes.final[EX_UNIT_TESTS_ATTRIBUTE]?.let(::registeredTests)
    }

    /** The routes the module's `@phoenix_routes` holds, kept once read; `null` where it is absent or unknown. */
    val routes: List<RouteReader.Route>? by lazy(LazyThreadSafetyMode.PUBLICATION) { RouteReader.routes(this) }

    /** What each node the [routes]' modules and actions were made from is to them, by its origin, kept once read. */
    val routeArguments: Map<TextRange, Set<RouteArgument>> by lazy(LazyThreadSafetyMode.PUBLICATION) {
        val arguments = HashMap<TextRange, MutableSet<RouteArgument>>()

        for (route in routes.orEmpty()) {
            val module = route.module ?: continue
            val name = module.name.atomValue()
            module.origin?.let { arguments.getOrPut(it, ::HashSet) += RouteArgument(name, action = null, route.live) }

            val action = route.action ?: continue
            val pathParams = if (route.live) route.pathParams else emptySet()
            action.origin?.let { arguments.getOrPut(it, ::HashSet) += RouteArgument(name, action.name.atomValue(), route.live, pathParams) }
        }

        arguments
    }

    /**
     * One body.
     *
     * @property node the module body, or the `def*` call that defined the body
     * @property ordered whether Elixir expands the body where the expander does: it and every body before it were
     *   defined at a statement of the module body
     * @property expansion the body's expansion
     */
    data class Unit(val owner: Owner, val node: ElixirAst, val ordered: Boolean, val expansion: Expansion)

    sealed interface Owner {
        data object ModuleBody : Owner

        /** @property name `null` where the name isn't known */
        data class Definition(val kind: DefinitionTable.Kind, val name: String?, val arity: Int) : Owner
    }

    sealed interface Ended {
        /** Whether compiling the module raised for certain, which ends the compile of the file or module around it. */
        val raises: Boolean get() = this is Tainted || this is Raised || this is Crashed || this is Stopped && this.raised

        /**
         * Whether compiling the module ended its run and the run of the file or module around it: it [raises], or it
         * reached a raise from certain inputs, where Elixir raised or raised before it if what the run assumed holds.
         */
        val endsRun: Boolean get() = raises || this is Stopped && this.mayRaise

        /**
         * Whether compiling the module ended the run of the file or module around it, where the module is one of its
         * units and a [statement] of it or not: a raise ends that run wherever the module is, since the module raised
         * only where Elixir ran it as the expander did; a raise that may be Elixir's ends it at a statement, where
         * Elixir ran nothing after the module if it ran it as the expander did.
         */
        fun endsRunAt(statement: Boolean): Boolean = raises || statement && endsRun

        /**
         * The ending as the code that compiled the module at [node] sees it: nothing where it compiled, a raise where it
         * raised, of the exception it raised, ending that code's run too, and a stop where it stopped, itself a raise
         * where the module [raises].
         */
        fun seenAt(node: ElixirAst): Expansion? =
            when (this) {
                Compiled -> null
                // `elixir_module:compile/6` raises once the module's checks have run.
                Tainted -> Expansion.Error("compile_error", node)
                is Raised -> error
                is Crashed -> Expansion.Error(exception, error.at)
                is Stopped -> Expansion.Unported(at, raised = raised)
            }

        /** No error was reported. */
        data object Compiled : Ended

        /** An error was reported and nothing raised, so Elixir raises once the checks have run. */
        data object Tainted : Ended

        /** [error] raised. */
        data class Raised(val error: Expansion.Error) : Ended

        /** Elixir's own code raised [exception] after [error] was reported. */
        data class Crashed(val error: Expansion.Error, val exception: String) : Ended

        /**
         * The first unit to reach a node that isn't ported, or a macro that isn't modelled, reached [at]. The module
         * [raised] where Elixir raises at that node for certain ([Expansion.raised]). It [mayRaise] there too, and where
         * that unit, or a later one on the statement path, reached a raise from certain inputs that isn't the module's
         * for certain, as Elixir may have raised at the stop before it: the module's run ends there as a raise ends it.
         * The stop [skipped] what Elixir runs after it where it is in an expansion Elixir finishes before it runs any
         * of it, the body's or a `@before_compile` callback's output's, so what Elixir would have queued after it was
         * never queued, and where it left `@before_compile` callbacks unrun.
         */
        data class Stopped(
            val at: ElixirAst,
            val mayRaise: Boolean = false,
            val skipped: Boolean = false,
            val raised: Boolean = false,
        ) : Ended
    }
}

/**
 * What expanding a file gives.
 *
 * @property top the expansion of the file's forms, whose env is the one after the last form
 * @property modules each module the file defines at its top, in the order Elixir compiles them
 * @property endsRun whether the file's run ended at an error from certain inputs: Elixir raised there or before it, so
 *   it compiled no module after it
 * @property unfollowedRan whether code the expander doesn't follow ran in the file's run, or may have, as the run is in
 *   doubt ([InPart.inDoubt]), which may have created modules with `Module.create/3` ([Run.unfollowedCodeRan])
 * @property assumed whether the file's run made an assumption ([Run.assumptions]), so what it defines may differ where
 *   it is compiled for another build
 */
internal data class FileExpansion(
    val top: Expansion,
    val modules: List<ExpansionResult>,
    val endsRun: Boolean,
    val unfollowedRan: Boolean,
    val assumed: Boolean,
    private val names: NameTies,
) {
    /** The functions each atom of a route's `pipe_through` names, by its origin, kept once read. */
    private val piped: Map<TextRange, Set<NamedFunction>> by lazy(LazyThreadSafetyMode.PUBLICATION) {
        ProjectModules.results(this)
            .flatMap { RouteReader.piped(it.routes.orEmpty(), names).entries }
            .groupingBy { it.key }
            .fold(emptySet()) { functions, (_, more) -> functions + more }
    }

    /** The functions the file's run called or applied by a name made from [atom], or from the atom Phoenix read in its place. */
    fun calledAt(atom: TextRange): Set<NamedFunction> = names.at(atom) + piped[atom].orEmpty()

    /** The functions the file's run captured beside [atom], named [name], paired there with their module. */
    fun capturedBeside(atom: TextRange, name: String): Set<NamedFunction> = names.beside(atom, name)

    /** The result of [module] whose module body holds [range], nested modules included. */
    fun resultAt(module: String, range: TextRange): ExpansionResult? =
        ProjectModules.results(this).firstOrNull { result ->
            result.module == module &&
                result.units.any { it.owner == ExpansionResult.Owner.ModuleBody && it.node.meta.origin.contains(range) }
        }
}
