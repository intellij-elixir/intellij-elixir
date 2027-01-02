package org.elixir_lang.expander

import com.ericsson.otp.erlang.OtpErlangObject
import com.intellij.openapi.progress.ProgressManager
import org.elixir_lang.NameArity
import org.elixir_lang.expander.DefinitionTable.Injected
import org.elixir_lang.expander.ExpansionResult.Ended
import org.elixir_lang.expander.ExpansionResult.Owner
import org.elixir_lang.expander.interpreter.Binding
import org.elixir_lang.expander.interpreter.Closure
import org.elixir_lang.expander.interpreter.Declined
import org.elixir_lang.expander.interpreter.Evaluated
import org.elixir_lang.expander.interpreter.Given
import org.elixir_lang.expander.interpreter.Interpreter
import org.elixir_lang.expander.interpreter.Origin
import org.elixir_lang.expander.interpreter.PartsOutcome
import org.elixir_lang.expander.interpreter.Passing
import org.elixir_lang.expander.interpreter.Raise
import org.elixir_lang.expander.interpreter.Thrown
import org.elixir_lang.expander.interpreter.Unknown
import org.elixir_lang.expander.interpreter.ValueUse
import org.elixir_lang.expander.interpreter.anyHeld
import org.elixir_lang.expander.interpreter.atom
import org.elixir_lang.expander.interpreter.integer
import org.elixir_lang.expander.interpreter.list
import org.elixir_lang.expander.interpreter.part
import org.elixir_lang.expander.interpreter.partsOf
import org.elixir_lang.expander.interpreter.tuple
import org.elixir_lang.expander.interpreter.unknownOf
import org.elixir_lang.language_level.ElixirLanguageFeature.BOOLEAN_AND_NIL_MODULES_RESERVED
import org.elixir_lang.language_level.ElixirLanguageFeature.MODULE_NAME_REJECTS_SLASHES
import org.elixir_lang.language_level.ElixirLanguageFeature.POST_MODULE_LOCAL_CHECKS_TYPED
import org.elixir_lang.language_level.ElixirLanguageLevel
import org.elixir_lang.lowering.ElixirAst
import org.elixir_lang.lowering.Meta
import org.elixir_lang.psi.Import.Term
import java.util.Collections
import java.util.IdentityHashMap

/**
 * A module whose body or definitions are being expanded: what it has defined so far, its local calls, and its
 * attributes.
 */
internal class Compiling(
    body: ElixirAst,
    level: ElixirLanguageLevel,
    /**
     * Whether Elixir runs the body where the expander does: its `defmodule` is a statement that runs once in the body
     * around it ([BodyValues.runsOnce]).
     */
    known: Boolean = true,
    /** Whether its `defmodule`, and each one around it, is placed where Elixir runs it ([BodyValues.placed]). */
    placed: Boolean = true,
    /** Whether Elixir reaches its `defmodule` with no assumption the expander made ([BodyValues.reached]). */
    reached: Boolean = true,
    /** The module's name, as [ExpansionResult.module] is. */
    val name: String? = null,
) {
    val table = DefinitionTable(level)

    /** Each definition's local calls, in expansion order. */
    val calls = LinkedHashMap<NameArity, MutableList<LocalCall<ElixirAst>>>()

    /** Each definition's clauses, in the order they were stored. */
    val clauses = LinkedHashMap<NameArity, MutableList<ModuleClauses.Clause>>()

    /** Each `quote` the definitions' bodies hold. */
    val quotes = Quotes()

    /** What each call and bitstring segment of the definitions' bodies expanded as. */
    val dispatches = ModuleClauses.Dispatches<ModuleClauses.Dispatched>()

    /** Where each tuple of the definitions' clauses, quotes and dispatch records was written. */
    val places = ModuleClauses.Places()

    /** What the evaluator reads beside [clauses]. */
    val records = ModuleClauses.Records()

    /** The tree of a definition's clauses, once they have expanded. */
    fun expandedTree(run: Run) = ExpandedTree(dispatches, quotes, places, records, run)

    /**
     * The calls a hidden definition's body brought back under the name it was made overridable as, which stay when that
     * name is made overridable again where its checks visit the hidden definition's own body, and go otherwise.
     */
    val hiddenCalls: MutableSet<LocalCall<ElixirAst>> =
        Collections.newSetFromMap(IdentityHashMap())

    /** Whether a hidden definition's body is checked as the definition it was stored as. */
    val checksHiddenBodies = POST_MODULE_LOCAL_CHECKS_TYPED.isSufficient(level)

    /** The private macros dispatched as local macros, in the order they were first dispatched. */
    val usedPrivate = LinkedHashSet<NameArity>()

    /** Each name and arity a function body dispatched through an import of another module, to that module. */
    val imports = LinkedHashMap<NameArity, String>()

    /** `Module.make_overridable/2`'s records, by the definition made overridable. */
    val overridable = LinkedHashMap<NameArity, Overridable>()

    /** The attributes at the point the module body has run to. */
    val attributes = AttributeTable(level)

    val effects = mutableListOf<AttributeLog.Logged>()

    val reads = mutableListOf<AttributeLog.Read>()

    /** The reads of the definition being stored, which take its owner once it is. */
    private val definitionReads = mutableListOf<Pair<String, Pair<ElixirAst, AttributeValue>>>()

    /**
     * The file other than the run's that the definition being expanded is in, as `retrieve_location/2` gives it where it
     * took `@file` or has a `keep:` location, while it is stored; `null` where it stays in the run's.
     */
    var definitionMovedTo: MovedTo? = null

    /** The struct `defstruct` recorded, if it has run. */
    var struct: ModuleStruct? = null

    /** How the module ends, once something has ended it: the first stop or raise, as the walk goes on after a stop. */
    var ended: Ended? = null
        private set

    /** [structRecorded] where the module ended. */
    private var structRecordedAtEnd = true

    /** A `defstruct` recorded [struct], or nothing that ran is code the expander doesn't know that may have given one. */
    private val structRecordedNow: Boolean
        get() = struct != null || written == null && !bodyUnknown

    /**
     * Whether [struct] is the module's wherever what Elixir ran of it up to where it [ended] may have given it one
     * ([structRecordedNow]). What the walk goes on to after a stop doesn't change it.
     */
    val structRecorded: Boolean
        get() = if (ended == null) structRecordedNow else structRecordedAtEnd

    /** [ended] becomes [by], from where the module had [structRecorded] if nothing had ended it. */
    fun end(by: Ended?, structRecorded: Boolean = this.structRecorded) {
        structRecordedAtEnd = structRecorded
        ended = by
    }

    /**
     * The body's own expansion [ended] the module, before any of the body ran, so [structRecorded] is taken again now that
     * the walk has run what comes before that end.
     */
    fun walkedToEnd() {
        structRecordedAtEnd = structRecordedNow
    }

    /**
     * [ended] where a unit stepped in order made it: one Elixir may have run where the walk didn't follow it is only
     * reported, so the walk goes on and the tables stay what it has ([Run.compilingKnown]).
     */
    var endedInOrder: Ended? = null

    /** [ended] and [endedInOrder] as they were, [before] and [beforeInOrder], before a raise ended the module's run. */
    inner class Mark(private val before: Ended?, private val beforeInOrder: Ended?) {
        /** [ended] and [endedInOrder] put back to what they were before the raise. */
        fun rewind() {
            end(before)
            endedInOrder = beforeInOrder
        }

        /**
         * [after], code Elixir runs while the raise passes, run as code before that raise: its units run, and its own
         * raise passes in place of the one passing, where a `rescue` around may take it. Past a stop in it, the module
         * may have raised either.
         */
        fun passing(after: () -> Unit) {
            val raised = ended
            val raisedInOrder = endedInOrder
            var replaced = false

            rewind()
            try {
                after()
            } catch (raise: Thrown) {
                replaced = true
                throw raise
            } finally {
                if (!replaced && endedInOrder?.endsRun != true) {
                    end(ended.takeIf { it !== before }.asMayRaise() ?: raised)
                    endedInOrder = endedInOrder.takeIf { it !== beforeInOrder }.asMayRaise() ?: raisedInOrder
                }
            }
        }
    }

    val definitions = LinkedHashMap<NameArity, AttributeLog.DefinitionAttributes>()

    val unnamed = mutableListOf<AttributeLog.DefinitionAttributes>()

    val statements = Statements(level).apply { add(body) }

    /** What the module body's statements bound so far, and how far what ran is Elixir's. */
    val values = BodyValues(statements, name, known, placed, reached, ::site)

    /**
     * Where code the expander doesn't follow first may have written the module ([mayHaveWritten]), or `null`: past it,
     * its tables are read as unknown, and what it defines isn't known.
     */
    var written: Written? = null

    /**
     * Whether a module nested in it stopped ([Run.stopped]), or a callback that stop alone made possible may have run
     * ([Run.calledBack]): what Elixir ran after the stop isn't followed, so its tables are read as unknown and what it
     * defines isn't known, while a raise it computes from its tables still counts ([tablesCertain]).
     */
    var stoppedWithin = false

    /** Whether a definition's body holds code whose value isn't known ([Unquoted.bodyUnknown]), so a macro in it wasn't run. */
    var bodyUnknown = false

    /**
     * Whether the module raised in a check Elixir makes once `fetch_definitions` has stored every definition: all but
     * the bodiless heads', which raise while it stores them.
     */
    var raisedWithEveryDefinition = false

    /**
     * Whether Elixir may or may not have drawn one of the module's counters where the expander didn't
     * (`elixir_module:next_counter/1`), so its count isn't Elixir's.
     */
    var counterLost = false

    /** Whether a definition's clauses read an attribute that an effect that may not run may have changed. */
    var readChanged = false

    /**
     * Whether the module's tables hold what Elixir's do, for an error computed from them and for what other files read:
     * no definition or effect on the definitions ran where Elixir may not run it, no definition holds code the port
     * can't read or reads an attribute that may have changed ([readChanged]), and no write the expander doesn't follow.
     * An effect that may not run that writes only attributes leaves unknown only what reads them.
     */
    fun tablesCertain(): Boolean = values.ordered && !values.unread && !readChanged && written == null

    /** Each node of the code an `@` built to where it is in the source: the `@`, or the node of its value it copies. */
    private val built = IdentityHashMap<ElixirAst, ElixirAst>()

    /** Whether [node] is a statement of the module body, or of a block that is one. */
    fun isStatement(node: ElixirAst): Boolean = statements.contains(node)

    fun rewrote(call: ElixirAst, rewrite: ElixirAst) = statements.rewrote(call, rewrite)

    /** [call], in the code an `@` built, is [at] in the source: the `@`, or the node of its value [call] copies. */
    fun built(call: ElixirAst, at: ElixirAst) {
        built[call] = at
    }

    /** Where [call] is in the source: what it is in the code an `@` built ([built]), or itself. */
    fun site(call: ElixirAst): ElixirAst = built[call] ?: call

    /** Each `@` of the module body that reads its attribute through the `Module.__get_attribute__` it built, by name. */
    private val bodyReads = IdentityHashMap<ElixirAst, String>()

    /** `@`[name] at [at], in the module body, reads [name] through the `Module.__get_attribute__` it built. */
    fun readsInBody(at: ElixirAst, name: String) {
        bodyReads[at] = name
    }

    /** [call] gave [value]: where it is the `Module.__get_attribute__` an `@` of [readsInBody] built, that `@` read it. */
    fun bodyRead(call: ElixirAst, value: OtpErlangObject) {
        val at = site(call)
        val name = bodyReads[at] ?: return

        reads += AttributeLog.Read(name, at, Owner.ModuleBody, AttributeValue.of(Term.Unexpanded, value))
    }

    /** `@name` at [at], in the definition being stored, read [value] from the table. */
    fun read(name: String, at: ElixirAst, value: AttributeValue) {
        definitionReads += name to (at to value)
    }

    /** The reads of the definition just stored, logged with its [owner]. */
    fun storedReads(owner: Owner) {
        definitionReads.mapTo(reads) { (name, read) -> AttributeLog.Read(name, read.first, owner, read.second) }
        definitionReads.clear()
    }

    val log: AttributeLog
        get() = AttributeLog(
            effects,
            reads,
            attributes.final,
            definitions,
            unnamed,
            attributes.accumulating,
            attributes.heads("callback"),
            attributes.heads("macrocallback"),
            attributes.types(),
            attributes.typesKnown(),
        )
}

/**
 * The values a module body's or the file's top-level statements bound so far, by version, which their code runs from
 * and binds into, and how far what ran is Elixir's: whether a raise is the body's for certain.
 *
 * Elixir expands a whole body before it runs any of it, so an error in expanding the body is the body's where Elixir
 * runs it at all ([known]). A raise while it runs is the body's where every statement before the raise ran with
 * Elixir's outcome ([certainAt]).
 */
internal class BodyValues(
    val statements: Statements,
    /** The module whose body it is, or `null` at the file's top level. */
    private val module: String?,
    /**
     * Whether Elixir runs the body where the expander does: the file's, and a module body's where its `defmodule` is a
     * statement that runs once in the body around it ([runsOnce]), until the body's own expansion stops ([expanded]).
     */
    known: Boolean = true,
    /**
     * Whether what Elixir defines in the body is what the walk finds: its `defmodule`, and each one around it, is a
     * statement, and neither the body nor any body around it, up to the `defmodule` in it, holds a definition the port
     * can't read ([unread]) or stopped expanding ([expanded]).
     */
    placed: Boolean = true,
    /**
     * Whether Elixir reaches the body's code with no assumption the expander made ([Run.assumptions]): the
     * `defmodule`'s, and until the body's own expansion makes one ([expanded]).
     */
    reached: Boolean = true,
    /** Where a node of the code an `@` built is in the source, where an attribute unit's outcome is kept. */
    private val site: (ElixirAst) -> ElixirAst = { it },
) {
    var known = known
        private set

    var placed = placed
        private set

    var reached = reached
        private set

    /** Whether a definition of the body holds code the port can't read. */
    var unread = false
        private set

    val bindings = HashMap<Binding, OtpErlangObject>()

    /**
     * Whether Elixir defines what the body has defined so far in the order the expander did: every definition, effect
     * on the table and check so far ran at a statement.
     */
    var ordered = true
        private set

    /** Each match and statement the walk ran as a unit, to what it gave where it didn't raise. */
    private val units = IdentityHashMap<ElixirAst, Evaluated>()

    /**
     * The site of each unit the walk ran, which a block holding it doesn't run again, to whether its outcome is
     * Elixir's: `false` where Elixir may have raised there.
     */
    private val outcomes = IdentityHashMap<ElixirAst, Boolean>()

    /**
     * Whether the evaluator declined code of the unit being run that no port built ([Run.isPorted]): Elixir may have
     * raised there.
     */
    private var declined = false

    /** The statements being run, outermost first, whose units the evaluator reaches as they run. */
    private val running = ArrayDeque<Running>()

    /**
     * A statement being run, and whether every unit the evaluator reached in it so far had Elixir's outcome ([certain]);
     * a unit reached after the evaluator went on past more declines than the [continuedDeclines] when the run started
     * may never run ([once]), and one reached after an assumption made since [assumed] may run where Elixir raised.
     */
    class Running(val site: ElixirAst, val continuedDeclines: Int, val assumed: Assumptions.Mark) {
        var certain = true
        var once = true
    }

    /**
     * [block], the run of the statement at [site], during which the units it reaches are [outcome]s of its own, started
     * after [continuedDeclines] declines the evaluator went on past, where the run's assumptions ([Run.assumptions])
     * stood at [assumed].
     */
    fun <T> running(site: ElixirAst, continuedDeclines: Int, assumed: Assumptions.Mark, block: (Running) -> T): T {
        val statement = Running(site, continuedDeclines, assumed)

        running.addLast(statement)

        try {
            return block(statement)
        } finally {
            running.removeLast()
        }
    }

    /**
     * The body's code expanded to [expansion] before any of it ran. Where the expansion stopped, whether Elixir runs the
     * body isn't known, nor is what it defines. Where a macro's output in it made an assumption ([assumed]), Elixir may
     * have done otherwise expanding it, so a raise in the body isn't the body's for certain; the body still runs, as what
     * later code sees assumes the project compiles.
     */
    fun expanded(expansion: Expansion, assumed: Boolean) {
        if (!expansion.runs) known = false
        if (assumed) reached = false
        if (!expansion.runs) placed = false
    }

    /**
     * The unit being run, [pending], made an assumption ([Run.assumptions]), in code it ran or a macro's output it
     * expanded: Elixir may have done otherwise there. A nested module's assumptions are its own.
     */
    fun assumed(pending: Pending) {
        if (pending !is Pending.Module) declined = true
    }

    /**
     * A definition of the body holds code the port can't read, escaped as it is with any `unquote` in it, whose
     * expression Elixir expands with the body before any of it runs. Whether Elixir runs the body isn't known.
     */
    fun unread() {
        known = false
        placed = false
        unread = true
    }

    /**
     * The walk ran the unit at [site], which gave [raw], classified once: its raise is the body's only where the body
     * is certain at it and the raise is [raiseKnown] to be Elixir's, which a definition's store's is before the
     * callbacks it runs. Elixir ran the unit where the expander did when it is [ordered], and its outcome is Elixir's
     * when it is [known] as well, it didn't stop, and the evaluator declined none of its code and made no
     * assumption in it ([Run.assumptions]).
     */
    fun outcome(site: ElixirAst, raw: Expansion?, ordered: Boolean, known: Boolean, raiseKnown: Boolean = known): Expansion? {
        val expansion = raw?.certain(certainAt(site) && raiseKnown, site)
        val certain = ordered && known && expansion.runs && !declined
        val within = running.lastOrNull()

        this.ordered = this.ordered && ordered
        declined = false
        // A unit the evaluator reached inside a statement has no place of its own among the statements: its outcome is
        // the statement's.
        if (within != null) within.certain = within.certain && certain else outcomes[site] = certain

        return expansion
    }

    /**
     * A unit was reached after the evaluator had gone on past [continuedDeclines] declines in all: where there are more
     * than when the statement running now started, the unit may never run, and where there are more, or an assumption was
     * made since, that statement's outcome isn't Elixir's for certain. The statement running now is marked, not the one
     * whose run registered the unit, which may have ended.
     */
    fun reachedAfter(continuedDeclines: Int) {
        running.lastOrNull()?.let {
            if (continuedDeclines > it.continuedDeclines) it.once = false
            if (continuedDeclines > it.continuedDeclines || it.assumed.anySince()) it.certain = false
        }
    }

    /**
     * Whether a raise at [site], a unit's node, is the body's for certain: every statement before it, and every unit
     * reached before it in the statement running it, ran with Elixir's outcome, and nothing declined or made an
     * assumption so far. `null` is the body's end.
     */
    fun certainAt(site: ElixirAst?): Boolean =
        reached && known && ordered && !declined && running.all { it.certain } &&
            statements.allBefore(running.firstOrNull()?.site ?: site) { outcomes[it] }

    /**
     * The site that stands for the code running now: the outermost statement running it, else the unit being stepped;
     * `null` where the walk runs none, as for a macro's code run as the body expands.
     */
    val runningSite: ElixirAst?
        get() = running.firstOrNull()?.site ?: stepping.lastOrNull()

    /**
     * Whether a raise in the code running now is the body's for certain: at its [runningSite] ([certainAt]); where the
     * walk runs none, the code is a macro's, run as the body expands, whose raise is the body's where the expansion's is
     * ([expansionCertain]).
     */
    fun certainNow(): Boolean = runningSite?.let(::certainAt) ?: expansionCertain

    /**
     * Whether the code running now runs once, where Elixir runs it, which depends on where it is, not on what ran
     * before it: Elixir runs the body, the code is on the statement path (its [runningSite] is a statement) and in no
     * unit stepped unordered ([unordered]), the unit running it declined none of its code so far, and nothing in the
     * statements running it was reached where it may never run. What earlier code may have written is for the module's
     * marks to decide.
     */
    val runsOnce: Boolean
        get() = known && !declined && unorderedSteps == 0 && running.all { it.once } &&
            runningSite?.let(statements::contains) != false

    /** The sites of the units the walk is running, innermost last. */
    private val stepping = ArrayDeque<ElixirAst>()

    // How many runs of units stepped unordered the code running now is in.
    private var unorderedSteps = 0

    /** [block], which steps units unordered in [run] ([Run.unordered]): Elixir may run each any number of times, or never. */
    fun <T> unordered(run: Run, block: () -> T): T {
        unorderedSteps++
        run.unordered++

        try {
            return block()
        } finally {
            unorderedSteps--
            run.unordered--
        }
    }

    /** [block], the run of the unit at [site], whose code the evaluator runs. */
    fun <T> stepping(site: ElixirAst, block: () -> T): T {
        stepping.addLast(site)

        try {
            return block()
        } finally {
            stepping.removeLast()
        }
    }

    /** Whether a raise expanding the body is the body's for certain: Elixir runs it and reaches it ([reached]). */
    val expansionCertain: Boolean
        get() = known && reached

    /**
     * Whether the code the evaluator runs now runs once, where Elixir runs it: the unit running it does
     * ([runsOnce]), or, where the walk runs none, it is a macro's body, which runs once as the body expands, where the
     * body's `defmodule`, and each around it, is a statement ([placed]).
     */
    fun certainHere(): Boolean = if (runningSite == null) placed else runsOnce

    /**
     * [node], code of the body, run where the body runs it, from [bindings], the body's unless a statement's run has its
     * own. Code that nests too deeply for the thread's stack declines, unless [node] is a [unit] the walk runs, a
     * statement or a match, which the walk stops at instead ([Run.stoppedIfTooDeep]). Code read where it isn't a unit
     * the walk runs gives what the walk gave where it ran it ([ranGave]), not a second run.
     */
    fun evaluate(
        node: ElixirAst,
        state: ExState,
        env: Env,
        run: Run,
        bindings: HashMap<Binding, OtpErlangObject> = this.bindings,
        unit: Boolean = false,
        use: ValueUse = ValueUse.READ,
    ): Evaluated =
        (if (unit) null else ranGave(node, run))
            ?: recorded(Interpreter.body(node, bindings, state, env, run, declinesTooDeep = !unit, use), node, run)

    /** [Interpreter.bindUncalled] of [patterns], of `fn`s in the body, into [bindings]. */
    fun bindUncalled(patterns: List<ElixirAst>, bindings: HashMap<Binding, OtpErlangObject>, run: Run) =
        Interpreter.bindUncalled(patterns, bindings, module, run)

    /**
     * The match [node], a statement of the body, run where the body runs it, binding into [bindings].
     */
    fun match(
        node: ElixirAst.Call,
        state: ExState,
        env: Env,
        run: Run,
        bindings: HashMap<Binding, OtpErlangObject> = this.bindings,
    ): Evaluated {
        val (pattern, right) = node.arguments!!
        val before = HashMap(bindings)
        val evaluated = when (val value = ran(right, state, env, run, bindings, useOf(node, run).ofPartsOf(node))) {
            is Evaluated.Value -> recorded(Interpreter.bind(pattern, value.value, node, bindings, state, env, run), pattern, run)
            is Evaluated.Declined -> value.also { Interpreter.bindDeclined(pattern, it.holds, bindings, env, run) }
            is Evaluated.Raised -> value
        }

        if (evaluated !is Evaluated.Raised) units[node] = evaluated
        bound[node] = bindings.filter { (binding, value) -> before[binding] !== value }.values.toList()

        return evaluated
    }

    // What each match's pattern bound where the body last ran it.
    private val bound = IdentityHashMap<ElixirAst, List<OtpErlangObject>>()

    /** The values the pattern of [node], a match, bound where the body last ran it: nothing for a `_` or a literal. */
    fun boundBy(node: ElixirAst): List<OtpErlangObject> = bound[node].orEmpty()

    // The units stepped unordered for an `fn` a statement kept, each once however many statements keep the `fn`.
    private val keptUnits: MutableSet<Pending> = Collections.newSetFromMap(IdentityHashMap())

    /** Whether [unit], held by an `fn` a statement kept, is stepped unordered now: only the first statement to keep it does. */
    fun keepsOnce(unit: Pending): Boolean = keptUnits.add(unit)

    // What a port's effect gave the code around it, by the node it stood in for, as of the body's latest run of it.
    private val given = IdentityHashMap<ElixirAst, OtpErlangObject>()

    /**
     * [node], a unit a port's effect stood in for, gave [value] where the body runs it: the code around it reads that,
     * as it reads what a unit the walk ran gave.
     */
    fun gave(node: ElixirAst, value: OtpErlangObject) {
        given[node] = value
    }

    /** What the effect that stood in for [node] gave where the body last ran it, or `null` where it gave nothing. */
    fun givenBy(node: ElixirAst): OtpErlangObject? = given[node]

    /** [node]'s entry: at [node], or, for code an `@` built, where it is in the source. */
    private fun <V> IdentityHashMap<ElixirAst, V>.at(node: ElixirAst): V? = this[node] ?: this[site(node)]

    /**
     * Whether [node] is a definition or effect the walk ran as a unit of its own, which gave no value: a block holding
     * it before its last expression takes nothing from it, so doesn't run it again. A unit the evaluator reaches inside
     * a statement, as in an `fn` a native calls, has no outcome of its own ([outcome]), so runs at each run.
     */
    fun ranWithoutValue(node: ElixirAst): Boolean =
        outcomes.at(node) != null && units.at(node) == null && given.at(node) == null

    /**
     * What [node] gave where the walk ran it, which the code around it takes in place of running it again: what the
     * effect that stood in for it gave, unless the run steps it where the evaluator reaches it, which gives its value
     * afresh; or the value or decline of a match or statement the walk ran as a unit of its own. `null` where the walk
     * didn't run it, or it raised, and for code of a body the walk follows, as an `fn`'s, which runs with each run's
     * bindings.
     */
    fun ranGave(node: ElixirAst, run: Run): Evaluated? {
        if (!statements.contains(node)) return null

        given.at(node)?.takeIf { node !in run.reached }?.let { return Evaluated.Value(it) }

        return units.at(node)?.takeIf { outcomes.at(node) != null }?.let(::taken)
    }

    /** What code around a unit the walk ran takes from its outcome [value]. */
    private fun taken(value: Evaluated): Evaluated =
        when (value) {
            is Evaluated.Value -> value
            // The unit counted what its calls were given as it ran.
            is Evaluated.Declined -> Evaluated.Declined(Given(), value.holds, value.declined?.keepingOrigin())
            is Evaluated.Raised -> Evaluated.Declined(Given())
        }

    /** [node], a statement of the body whose value nothing takes, run where the body runs it, from [bindings]. */
    fun statement(
        node: ElixirAst,
        state: ExState,
        env: Env,
        run: Run,
        bindings: HashMap<Binding, OtpErlangObject> = this.bindings,
    ): Evaluated =
        evaluate(node, state, env, run, bindings, unit = true, useOf(node, run)).also { if (it !is Evaluated.Raised) units[node] = it }

    /**
     * Whether the value of [node], a statement, is read: as the evaluator has it where it reaches a statement of a body
     * the walk follows, else as the body places it ([Statements.useOf]).
     */
    private fun useOf(node: ElixirAst, run: Run): ValueUse =
        if (statements.follows(node)) run.reachedAs?.use ?: ValueUse.UNKNOWN else statements.useOf(node)

    /**
     * [node]'s value, its statements run: a block's expressions are taken in turn ([partsOf]), and its value is its
     * last's; a proper list's is its elements'; a macro call's is its output's, unless the walk runs the call as a unit
     * where the evaluator reaches it; and a match or statement the walk ran gives what it gave. Code the walk ran as a
     * unit raised nowhere the unit didn't, so declining it declines only its value.
     */
    private fun ran(
        node: ElixirAst,
        state: ExState,
        env: Env,
        run: Run,
        bindings: HashMap<Binding, OtpErlangObject>,
        use: ValueUse,
    ): Evaluated {
        ProgressManager.checkCanceled()

        return when (node) {
            is ElixirAst.Block if node.expressions.isNotEmpty() -> {
                val last = node.expressions.last()
                val taken = node.expressions.filter { it === last || !ranWithoutValue(it) }

                built(partsOf(taken) { ran(it, state, env, run, bindings, use.ofExpression(it, last)).part() }) { it.last() }
            }
            is ElixirAst.ListNode if node.elements.none { isCall(it, "|", 2) } ->
                built(partsOf(node.elements) { ran(it, state, env, run, bindings, use.ofPartsOf(node)).part() }) { list(it) }
            else -> ranGave(node, run) ?: when {
                outcomes.at(node) != null -> taken(Interpreter.body(node, bindings, state, env, run, declinesTooDeep = false, use))
                else ->
                    (run.dispatchesAt(env)?.of(node) as? ModuleClauses.Dispatched.Macro)
                        ?.takeIf { run.statementsAt(env)?.isRewritten(node) == true && node !in run.reached }
                        ?.let { ran(it.output, state, env, run, bindings, use) }
                        ?: evaluate(node, state, env, run, bindings, unit = true, use)
            }
        }
    }

    /** What a value's parts gave ([outcome]), as running code gives: [value] of their values, or their decline or raise. */
    private fun built(outcome: PartsOutcome<Evaluated.Raised>, value: (List<OtpErlangObject>) -> OtpErlangObject): Evaluated =
        when (outcome) {
            is PartsOutcome.Values -> Evaluated.Value(value(outcome.values))
            is PartsOutcome.Declines -> Evaluated.Declined(outcome.declined)
            is PartsOutcome.Raises -> outcome.raise
        }

    /** `elixir_quote:[function]/n` of [args], which the escape of a definition at [node] calls. */
    fun quoteHelper(function: String, args: List<OtpErlangObject>, node: ElixirAst, state: ExState, env: Env, run: Run) =
        recorded(Interpreter.quoteHelper(function, args, node, state, env, run), node, run)

    /** [declined], which the walk's run of the unit at [node] threw outside the evaluator, recorded as the evaluator's is. */
    fun declinedAt(declined: Declined, node: ElixirAst, run: Run) {
        recorded(Evaluated.Declined(declined), node, run)
    }

    private fun recorded(evaluated: Evaluated, node: ElixirAst, run: Run): Evaluated =
        evaluated.also {
            if (it is Evaluated.Declined && !run.isPorted(node)) {
                // Inside a statement's run the decline is the statement's, whose outcome is read once its run ends.
                val within = running.lastOrNull()

                if (within != null) within.certain = false else declined = true
                mayHaveWritten(it.given.of(run.compiling)) { Written(node, it.declined?.described(), module) }
                run.config?.unitDeclined()
            }
        }
}

/**
 * The statements of a module body or of the file's top level, in the order the body runs them: what runs once, where
 * the body does. A match runs the statements of its right side before it binds, and a macro's output runs in place of
 * its call.
 */
internal class Statements(private val level: ElixirLanguageLevel) {
    /** The statements on the statement path. */
    private val contained: MutableSet<ElixirAst> = Collections.newSetFromMap(IdentityHashMap())

    /** The statements each match or rewritten call runs, in order. */
    private val children = IdentityHashMap<ElixirAst, MutableList<ElixirAst>>()

    /** Each statement whose value another takes, as a match takes its right side's, to that statement, in either tier. */
    private val takenBy = IdentityHashMap<ElixirAst, ElixirAst>()

    /** The statements at the top, in order. */
    private val top = mutableListOf<ElixirAst>()

    /** The statements whose value nothing takes, which only the walk's units run. */
    private val whole: MutableSet<ElixirAst> = Collections.newSetFromMap(IdentityHashMap())

    /** The calls a macro's output was expanded in place of. */
    private val rewritten: MutableSet<ElixirAst> = Collections.newSetFromMap(IdentityHashMap())

    /** The use of each statement's value where it isn't read, as the body places it ([ValueUse]). */
    private val uses: MutableMap<ElixirAst, ValueUse> = IdentityHashMap()

    /** The statements that raise nowhere: their value is known, or a port that ports its raises itself built them. */
    private val inert: MutableSet<ElixirAst> = Collections.newSetFromMap(IdentityHashMap())

    /**
     * The statements of the bodies the walk follows as a statement runs: those [followedBodies] gives, and those of an
     * `fn` a call is given or a match binds. Each runs where the body runs it, as many times as it does, so none is on
     * the statement path.
     */
    private val followed: MutableSet<ElixirAst> = Collections.newSetFromMap(IdentityHashMap())

    /** Each match that binds an `fn` to that `fn`, whose body runs only where a later statement calls it ([boundFn]). */
    private val boundFns = IdentityHashMap<ElixirAst, ElixirAst>()

    /** The `fn`s of [boundFns] ([bindsFn]). */
    private val bound: MutableSet<ElixirAst> = Collections.newSetFromMap(IdentityHashMap())

    /**
     * Each followed statement in the body of an `fn` to that `fn`, which runs it only where the `fn` is called, and each
     * such `fn` to the `fn` whose body holds it.
     */
    private val holders = IdentityHashMap<ElixirAst, ElixirAst>()

    /** The captures a function call is given. The `fn` one of them rewrites to is followed as a given `fn` is ([captured]). */
    private val givenCaptures: MutableSet<ElixirAst> = Collections.newSetFromMap(IdentityHashMap())

    /** Whether [node] is a statement of the body, on the statement path. */
    fun contains(node: ElixirAst): Boolean = node in contained

    /** Whether [node] is a statement of a body the walk follows as a statement runs. */
    fun follows(node: ElixirAst): Boolean = node in followed

    /** Whether [node] is a statement the walk runs where its body does: on the statement path or in a body it follows. */
    fun runs(node: ElixirAst): Boolean = contains(node) || follows(node)

    /** The `fn` whose body holds the followed statement [node], or `null` where a [followedBodies] body holds it. */
    fun holderOf(node: ElixirAst): ElixirAst? = holders[node]

    /** Whether one of [fns] holds the followed statement [node], in its body or an `fn`'s body in it. */
    fun heldBy(node: ElixirAst, fns: Set<ElixirAst>): Boolean {
        var holder = holders[node]

        while (holder != null) {
            ProgressManager.checkCanceled()

            if (holder in fns) return true
            holder = holders[holder]
        }

        return false
    }

    /** Whether an `fn` a match binds holds the followed statement [node], in its body or an `fn`'s body in it. */
    fun bindsFn(node: ElixirAst): Boolean = bound.isNotEmpty() && heldBy(node, bound)

    /** The `fn` the match [node] binds, or `null` where it binds none. */
    fun boundFn(node: ElixirAst): ElixirAst? = boundFns[node]

    /** [node], a statement, raises nowhere, so no unit need run it. */
    fun inert(node: ElixirAst) {
        inert += node
    }

    /** Whether [node] is a statement whose value nothing takes, as a match's right side's is taken. */
    fun isWhole(node: ElixirAst): Boolean = node in whole

    /** The use of [node]'s value, a statement's, as the body places it ([uses]). The body's own last is read. */
    fun useOf(node: ElixirAst): ValueUse = uses[node] ?: ValueUse.READ

    /**
     * Whether the value of [node], a statement, reaches code that may keep it: something takes it, other than a match
     * that discards it (`_ = ...`) or a rewritten call, whose value is its output's, however many of either are around
     * it.
     */
    fun keeps(node: ElixirAst): Boolean {
        var statement = node

        while (statement !in whole) {
            ProgressManager.checkCanceled()

            val taker = takenBy[statement] ?: return true

            if (taker !in rewritten && (!isCall(taker, "=", 2) || !isUnderscore((taker as ElixirAst.Call).arguments!![0]))) return true
            statement = taker
        }

        return false
    }

    /** Whether a macro's output was expanded in place of [node], whose statements are its own. */
    fun isRewritten(node: ElixirAst): Boolean = node in rewritten

    /** [rewrite], a macro's output in place of [call], whose statements are statements of [call]'s tier when it is one. */
    fun rewrote(call: ElixirAst, rewrite: ElixirAst) {
        when {
            contains(call) -> {
                rewritten += call
                add(rewrite, isWhole(call), call, use = useOf(call))
            }
            follows(call) -> {
                rewritten += call
                add(rewrite, isWhole(call), call, followed = true, holder = holders[call], use = useOf(call))
            }
        }
    }

    /**
     * [call], a statement, dispatched as a function, whose [arguments] run before it, where it does, as `expand_local/4`
     * and `expand_remote/8` expand them: each is a statement within it, except that the clause bodies of an `fn` it is
     * given, or of the `fn` a capture it is given becomes ([captured]), are [followed], in that `fn`, which runs them
     * only where it is called.
     */
    fun called(call: ElixirAst.Call, arguments: List<ElixirAst> = call.arguments.orEmpty()) {
        val followed = follows(call)

        if (!followed && !contains(call)) return

        val holder = holders[call]

        // An argument Elixir takes as it is raises nowhere, so it needs no unit.
        for (argument in arguments.filterNot(::isTakenAsIs)) {
            if (isNamedCall(argument, "fn")) {
                followFn(argument as ElixirAst.Call, holder)
            } else {
                add(argument, isWhole = false, within = call, followed = followed, holder = holder)

                if (isCall(argument, "&", 1)) givenCaptures += argument
            }
        }
    }

    /** [fn], what `capture_expr/6` rewrites [capture] to, whose clause bodies run as those of an `fn` a call is given do. */
    fun captured(capture: ElixirAst, fn: ElixirAst.Call) {
        if (capture in givenCaptures) followFn(fn, holders[capture])
    }

    /** [fn], held by [holder] where one holds it, runs its clause bodies only where it is called. */
    private fun followFn(fn: ElixirAst.Call, holder: ElixirAst?) {
        holder?.let { holders[fn] = it }
        clauseBodies(fn.arguments!!).forEach { add(it, followed = true, holder = fn) }
    }

    /**
     * A block's expressions are statements, as `expand_block/5` runs them: a `_ = for` before the last is its `for`, and
     * where the block's value is taken, as a match takes its right side's, only its last expression's is. So are the
     * elements of a statement that is a list, a tuple or a map, as `defimpl`'s output for a list of types is a list,
     * each where the statement would be ([elements]), and, within it, what a statement that is a match binds, the value
     * an `@` writes, a `case`'s subject, and the map and values of a map update, which may raise itself: each runs where
     * the statement does, as do the arguments of a function call ([called]). The bodies the statement runs where it
     * does, as many times as it does, are [followed] ([followedBodies]), each in the `fn` that [holder] names where one
     * holds it, and so are those of an `fn` a match binds, in that `fn` ([bound], [followFn]). [use] is the use of
     * [node]'s value.
     */
    fun add(
        node: ElixirAst,
        isWhole: Boolean = true,
        within: ElixirAst? = null,
        followed: Boolean = false,
        holder: ElixirAst? = null,
        use: ValueUse = ValueUse.READ,
    ) {
        ProgressManager.checkCanceled()

        when (node) {
            is ElixirAst.Block -> {
                val last = node.expressions.lastOrNull()

                for (expression in node.expressions) {
                    add(
                        (if (expression !== last) discardedFor(expression) else null) ?: expression,
                        isWhole || expression !== last,
                        within,
                        followed,
                        holder,
                        use.ofExpression(expression, last),
                    )
                }
            }
            else -> {
                elements(node)?.let { elements ->
                    // An element Elixir takes as it is raises nowhere, so it needs no unit.
                    elements.filterNot(::isTakenAsIs).forEach { add(it, isWhole, within, followed, holder, use.ofPartsOf(node)) }

                    return
                }

                within?.let { takenBy[node] = it }
                if (followed) {
                    this.followed += node
                    holder?.let { holders[node] = it }
                } else {
                    contained += node
                    (within?.let { children.getOrPut(it) { mutableListOf() } } ?: top) += node
                }
                if (isWhole) whole += node
                if (use != ValueUse.READ) uses[node] = use

                takenValues(node).forEach { add(it, isWhole = false, within = node, followed = followed, holder = holder, use = use.ofPart(node, it)) }
                followedBodies(node).forEach { add(it, followed = true, holder = holder) }
                if (isCall(node, "=", 2)) {
                    val fn = (node as ElixirAst.Call).arguments!![1]

                    if (isNamedCall(fn, "fn")) {
                        boundFns[node] = fn
                        bound += fn
                        followFn(fn as ElixirAst.Call, holder)
                    }
                }
            }
        }
    }

    /**
     * What [node] evaluates in turn where it is a list, a tuple or a map other than an update: its elements, the head
     * and tail of a `[h | t]`, and a map's keys and values; `null` where it is none of them.
     */
    private fun elements(node: ElixirAst): List<ElixirAst>? {
        val elements = when {
            node is ElixirAst.ListNode -> node.elements
            node is ElixirAst.Tuple -> node.elements
            isNamedCall(node, "{}") -> (node as ElixirAst.Call).arguments!!
            isMap(node) && mapUpdate(node as ElixirAst.Call) == null -> node.arguments!!.flatMap { (it as? ElixirAst.Tuple)?.elements ?: listOf(it) }
            else -> return null
        }

        return elements.flatMap { if (isCall(it, "|", 2)) (it as ElixirAst.Call).arguments!! else listOf(it) }
    }

    /**
     * What [node] takes the values of as it runs: a match's right side, the value an `@` writes, a `case`'s subject, or
     * the map a `%{map | pairs}` updates and its pairs.
     */
    private fun takenValues(node: ElixirAst): List<ElixirAst> =
        when {
            isCall(node, "=", 2) -> listOf((node as ElixirAst.Call).arguments!![1])
            isCall(node, "@", 1) -> listOfNotNull(((node as ElixirAst.Call).arguments!![0] as? ElixirAst.Call)?.arguments?.singleOrNull())
            isCall(node, "case", 2) -> listOf((node as ElixirAst.Call).arguments!![0])
            isMap(node) -> mapUpdate(node as ElixirAst.Call)?.arguments.orEmpty()
            else -> emptyList()
        }

    /**
     * The bodies of [node] the walk follows as [node] runs, which [add] enters: a `for`'s `do`, or each clause's body
     * where the `do` has clauses; each clause's body of a `case`, which `if` and `unless` expand to, and of a `cond`;
     * a `with`'s `do` and each of its `else` clauses' bodies; a `try`'s `do`, each `rescue`, `catch` and `else` clause's
     * body and its `after`; and each clause's body of a `receive`'s `do` and `after`. An `fn`'s are followed where a
     * match binds it ([add]) or a function call is given it ([called]). A `def`'s body runs where it is called, so it
     * isn't entered.
     */
    private fun followedBodies(node: ElixirAst): List<ElixirAst> {
        if (node !is ElixirAst.Call) return emptyList()

        val arguments = node.arguments.orEmpty()
        // An option that isn't a pair is left to the expansion, which rejects it.
        fun options() = splitOptions(arguments, false).second.filter { keyOf(it) != null }

        return when {
            isFor(node) -> doBodies(forOptions(arguments).second)
            isCall(node, "case", 2) || isCall(node, "cond", 1) -> doBodies(options())
            isNamedCall(node, "with") ->
                withOptions(arguments, level).second.let { doBodies(it) + arrowBodies(optionValue(it, "else")) }
            isCall(node, "try", 1) ->
                options().flatMap {
                    when (keyOf(it)) {
                        "do", "after" -> listOf(valueOf(it))
                        else -> arrowBodies(valueOf(it))
                    }
                }
            isCall(node, "receive", 1) -> options().flatMap { arrowBodies(valueOf(it)) }
            else -> emptyList()
        }
    }

    /** The value [options] pairs with [key]. */
    private fun optionValue(options: List<ElixirAst>, key: String): ElixirAst? =
        options.firstOrNull { keyOf(it) == key }?.let(::valueOf)

    /** The body of each `->` of [clauses], a list of them. */
    private fun arrowBodies(clauses: ElixirAst?): List<ElixirAst> =
        (clauses as? ElixirAst.ListNode)?.elements?.let(::clauseBodies).orEmpty()

    /** The bodies the `do:` of [options] runs: each clause's where it is a list of clauses, else the one body. */
    private fun doBodies(options: List<ElixirAst>): List<ElixirAst> {
        val body = optionValue(options, "do") ?: return emptyList()

        return arrowBodies(body).ifEmpty { listOf(body) }
    }

    /** The body of each `->` of [arrows], where every one is a `->`. */
    private fun clauseBodies(arrows: List<ElixirAst>): List<ElixirAst> =
        if (arrows.all { isCall(it, "->", 2) }) arrows.map { (it as ElixirAst.Call).arguments!![1] } else emptyList()

    /**
     * Whether every statement the body runs before [site], a unit's node, or the statement that runs it, has an
     * [outcome] or is [inert], where a statement a unit ran has an outcome and a match's or a rewritten call's covers
     * the statements it runs that no unit did. `null` is the body's end. `false` where [site] isn't a statement.
     */
    fun allBefore(site: ElixirAst?, outcome: (ElixirAst) -> Boolean?): Boolean =
        (site == null || contains(site)) && allBefore(top, site, false, outcome) != false

    /**
     * `true` where every statement of [nodes] before [site], and within those, has an [outcome] or is [covered] by the
     * statement running it, and none has `false`; `false` where one doesn't; `null` once [site] is reached.
     */
    private fun allBefore(
        nodes: List<ElixirAst>,
        site: ElixirAst?,
        covered: Boolean,
        outcome: (ElixirAst) -> Boolean?,
    ): Boolean? {
        for (node in nodes) {
            ProgressManager.checkCanceled()

            val own = outcome(node)

            if (own == false) return false

            if (node === site) return if (allBefore(children[node].orEmpty(), null, true, outcome) == false) false else null

            when (allBefore(children[node].orEmpty(), site, covered || own == true, outcome)) {
                null -> return null
                false -> return false
                true -> Unit
            }

            if (own == null && !covered && node !in rewritten && node !in inert) return false
        }

        return true
    }
}

/** What a body defines, which Elixir evaluates once the body is expanded. */
internal sealed interface Pending {
    /**
     * A `def*` call, whose unquote fragments the walk evaluates when it stores the definition.
     *
     * @property node the `def*` call
     * @property head the call and guard being defined
     * @property body the options, or `null` for a bodiless head
     * @property fragments what the escape of [head] and [body] evaluates, or `null` where neither is escaped
     * @property env the env at [node]
     * @property statement whether [node] is a statement of the module body
     * @property checksClauses whether Elixir checks the definition for clauses: it has no unquotes, and its head
     *   wasn't quoted
     * @property delegatesTo what the head calls, when a `defdelegate` defined it
     * @property followed whether [node] is in a body the walk follows, which stores it once per run of the body
     */
    class Definition(
        val kind: DefinitionTable.Kind,
        val node: ElixirAst.Call,
        val head: ElixirAst,
        val body: ElixirAst?,
        val fragments: Fragments?,
        val env: Env,
        val statement: Boolean,
        val checksClauses: Boolean,
        val delegatesTo: DefinitionTable.Delegation? = null,
        val injectedBy: ElixirAst.Call?,
        val followed: Boolean = false,
    ) : Pending {
        /** Where [node] is in the module body: at a statement, or in code the expander didn't run. */
        val position: DefinitionTable.Position
            get() = if (statement) DefinitionTable.Position.STATEMENT else DefinitionTable.Position.UNCHOSEN
    }

    /**
     * What a macro does to its module's table when the body runs, at [node]'s place among the definitions.
     *
     * @property ordered whether [node] is a statement of the module body
     * @property queued what runs after the effect, which depends on what it did
     * @property apply does it, given [ordered], and gives `null`, or the error the body raises there, or the
     *   [Expansion.Unported] where the effect can't be followed
     */
    class Effect(
        val node: ElixirAst,
        val ordered: Boolean,
        val queued: () -> List<Pending> = { emptyList() },
        val apply: (Compiling, Boolean, HashMap<Binding, OtpErlangObject>) -> Expansion?,
    ) : Pending

    /**
     * A module.
     *
     * @property node the `defmodule` call
     * @property name the module's name as atom text, or, where it isn't an atom, as `inspect/1` shows it
     * @property isAtom whether the name is an atom
     * @property env the env its body starts from
     * @property state the state its body starts from
     * @property applied the `@before_compile` callbacks, by module and function, that the macro that made the module
     *   applies itself, because it knows what they do
     * @property injectedBy the call whose evaluated output wrote the `defmodule`, which injects what its body defines
     * @property outer each version [state] reads a variable at, to the version the body the module is in reads it at
     * @property placed whether the body the module is in was [BodyValues.placed] where its expansion reached [node]:
     *   what that expansion did after it can't change what the module defines
     * @property statement whether [node] is on the statement path of the body it is in, rather than in a body the walk
     *   follows
     */
    class Module(
        val node: ElixirAst.Call,
        val name: String,
        val isAtom: Boolean,
        val body: ElixirAst,
        val env: Env,
        val state: ExState,
        val applied: Set<Pair<String, String>> = emptySet(),
        val injectedBy: ElixirAst.Call? = null,
        val outer: Map<Int, Int> = emptyMap(),
        val placed: Boolean = true,
        val statement: Boolean = true,
    ) : Pending

    /**
     * What a call in the module body does to the module's attributes.
     *
     * @property at the `@` that built the call, or the call
     * @property statement whether [at] is a statement of the module body
     * @property resolve the effect from the attributes as they are where the walk reaches it, where [effect] depends on
     *   them; [effect] is what the call leaves when they aren't known
     * @property raises the error the call's arguments raise where the walk reaches it, if they do
     * @property injectedBy the call whose evaluated output wrote [at]
     */
    class Attribute(
        val effect: org.elixir_lang.expander.Effect,
        val at: ElixirAst,
        val statement: Boolean,
        val raises: ((HashMap<Binding, OtpErlangObject>) -> Expansion?)? = null,
        val injectedBy: ElixirAst.Call? = null,
        val resolve: ((AttributeTable, HashMap<Binding, OtpErlangObject>) -> org.elixir_lang.expander.Effect)? = null,
    ) : Pending

    /**
     * A check that reads no table, run where the walk reaches [node], in a module body or the file's top level.
     *
     * @property ordered whether [node] is a statement of the body or the file
     * @property check gives `null`, or how the body ends there: the error it raises, or where it stops
     */
    class Check(val node: ElixirAst, val ordered: Boolean, val check: () -> Expansion?) : Pending

    /**
     * `=`, a statement of a module body or of the file's top level, which the walk runs, binding what it matches.
     *
     * @property statement whether [node] is on the statement path, rather than in a body the walk follows
     * @property inner the units [node]'s code holds, each run where the evaluator reaches it as [node] runs, with the
     *   bindings it has there
     */
    class Match(
        val node: ElixirAst,
        val state: ExState,
        val env: Env,
        val statement: Boolean = true,
        val inner: List<Pending> = emptyList(),
    ) : Pending

    /**
     * A statement of a module body or of the file's top level that no other unit runs and whose value isn't known, which
     * a port didn't build: the evaluator runs it where the body does. Where it declines, Elixir may have raised there,
     * so no later raise is the body's for certain.
     *
     * @property statement whether [node] is on the statement path, rather than in a body the walk follows
     * @property inner the units [node]'s code holds, each run where the evaluator reaches it as [node] runs, with the
     *   bindings it has there
     * @property readsVariable whether [node] is a variable
     */
    class Statement(
        val node: ElixirAst,
        val state: ExState,
        val env: Env,
        val statement: Boolean = true,
        val inner: List<Pending> = emptyList(),
        val readsVariable: Boolean = false,
    ) : Pending
}

/** Whether the unit only reads a variable. */
private val Pending.readsVariable: Boolean get() = this is Pending.Statement && readsVariable

/** The units the entry runs as it does, where the evaluator reaches them. */
internal val Pending.inner: List<Pending>
    get() = when (this) {
        is Pending.Match -> inner
        is Pending.Statement -> inner
        else -> emptyList()
    }

/** Whether the entry's node is a statement of the body, a module's or the file's. */
internal val Pending.isStatement: Boolean
    get() = when (this) {
        is Pending.Definition -> statement
        is Pending.Effect -> ordered
        is Pending.Check -> ordered
        is Pending.Attribute -> statement
        is Pending.Module -> statement
        is Pending.Match -> statement
        is Pending.Statement -> statement
    }

/** Whether the entry writes what the run holds, but for what code it runs writes. */
internal val Pending.writes: Boolean
    get() = when (this) {
        is Pending.Definition, is Pending.Effect, is Pending.Attribute, is Pending.Module -> true
        is Pending.Check, is Pending.Match, is Pending.Statement -> false
    }

/** The node the entry runs where the body is. */
internal val Pending.site: ElixirAst
    get() = when (this) {
        is Pending.Definition -> node
        is Pending.Effect -> node
        is Pending.Module -> node
        is Pending.Attribute -> at
        is Pending.Check -> node
        is Pending.Match -> node
        is Pending.Statement -> node
    }

/**
 * These entries with each statement that isn't a match replaced by the units it holds: what a port's output queued, as
 * the port that runs the loop or branch itself reads it.
 */
internal fun List<Pending>.unnested(): List<Pending> =
    flatMap { if (it is Pending.Match) listOf(it) else it.inner.ifEmpty { listOf(it) } }

/** The entry as it is when its node is a statement of the module body. */
internal fun Pending.asStatement(): Pending =
    when (this) {
        is Pending.Definition ->
            Pending.Definition(kind, node, head, body, fragments, env, true, checksClauses, delegatesTo, injectedBy, followed)
        is Pending.Effect -> Pending.Effect(node, true, queued, apply)
        is Pending.Attribute -> Pending.Attribute(effect, at, true, raises, injectedBy, resolve)
        is Pending.Check -> Pending.Check(node, true, check)
        is Pending.Match -> Pending.Match(node, state, env, true, inner)
        is Pending.Statement -> Pending.Statement(node, state, env, true, inner, readsVariable)
        is Pending.Module -> Pending.Module(node, name, isAtom, body, env, state, applied, injectedBy, outer, placed, true)
    }

/** [replacement] in place of what [Run.pending] gained since it had [from] entries, which a macro's own output queued. */
internal fun Run.replacePending(from: Int, replacement: List<Pending>) {
    pending.subList(from, pending.size).clear()
    pending += replacement
}

/**
 * A port's output, what [Run.pending] gained since it had [from] entries, as one [Pending.Effect] at the call [node],
 * which runs [queued] after [apply]: code that takes the call's value runs all of it there.
 */
internal fun Run.queueOutput(
    from: Int,
    node: ElixirAst,
    ordered: Boolean,
    queued: () -> List<Pending>,
    apply: (Compiling, Boolean, HashMap<Binding, OtpErlangObject>) -> Expansion? = { _, _, _ -> null },
) = replacePending(from, listOf(Pending.Effect(node, ordered, queued, apply)))

/**
 * What [compilePending] gives: how the file's top level ends, if it does, where it first stopped or raised; and whether
 * the run [endsRun] at an error from certain inputs, after which Elixir compiles nothing. Each module compiled is in
 * [Run.compiledInto].
 */
internal class Walked(val ended: Expansion?, val endsRun: Boolean)

/**
 * Each module [run]'s expansion so far defined, compiled in turn, and each `=` and check of the file's top level run in
 * its place, until one raises or reaches a raise from certain inputs, after which none is defined.
 */
internal fun compilePending(run: Run): Walked {
    val values = run.fileValues
    var stopped: Expansion? = null
    // How the file's run ended, where a unit ended it: where it first stopped, or at that unit's own stop or error.
    var endedAt: Expansion? = null

    /**
     * [pending] run from [bindings], the file's or those the evaluator has where it reaches the unit inside a statement.
     * A stop in a unit Elixir may have run where the walk didn't follow it is the file's at [stopsAt].
     */
    fun step(pending: Pending, bindings: HashMap<Binding, OtpErlangObject>, stopsAt: ElixirAst?): Stepped {
        ProgressManager.checkCanceled()

        val statement = pending.isStatement
        var ordered = true
        val stepping = Stepping(run.level)
        val (raw, assumed) = run.assuming { when (pending) {
            is Pending.Module -> {
                val result = compileModule(pending, run, values, bindings)

                run.compiledInto += result

                // The file's run ends where it first stopped, or at the module's own stop or raise where nothing stopped
                // before.
                if (result.ended.endsRunAt(statement)) {
                    stepping.ends = true
                    endedAt = stopped ?: result.ended.seenAt(pending.node)
                }

                stepping.compiled(result)
                null
            }
            is Pending.Match -> run.stoppedIfTooDeep(pending.node, null) {
                stepping.reached(reaching(pending, values, run, bindings, ::step, stopsAt) { matched(pending, values, run, bindings) }, pending.node)
            }
            is Pending.Check -> {
                ordered = pending.ordered

                pending.check()
            }
            is Pending.Statement -> run.stoppedIfTooDeep(pending.node, null) {
                stepping.reached(reaching(pending, values, run, bindings, ::step, stopsAt) { ran(pending, values, run, bindings) }, pending.node)
            }
            // The file has no table, so an effect here only holds what a macro's output queued, which runs in turn.
            is Pending.Effect -> {
                stepping.ends = pending.queued().any { step(it, bindings, stopsAt).ends }
                null
            }
            is Pending.Definition, is Pending.Attribute -> null
        } }

        if (assumed) values.assumed(pending)

        val ended = values.outcome(pending.site, raw, ordered, stepping.known).stoppingAt(stopsAt)

        // Nothing after a raise at a statement runs, whether or not Elixir raised where the file stopped before it.
        if (raw?.raised == true && statement) {
            endedAt = stopped ?: ended

            return stepping.ended(raw)
        }
        if (ended?.stopWithoutRaise == true) stopped = stopped ?: ended

        return stepping.stepped()
    }

    for (pending in run.pending) {
        if (step(pending, values.bindings, null).ends) return Walked(endedAt, true)
    }

    return Walked(stopped, false)
}

/**
 * The unit at [site] of the body whose values are [values] raised: the run of that body ends there, once the code
 * Elixir runs as the raise passes has run, as code before the raise where a module's ending was [mark] before it.
 */
private class RunEnded(val values: BodyValues, private val site: ElixirAst, stepped: Stepped) : Passing(stepped.raise) {
    private val mark = stepped.mark

    /** Records what the `after`s run as the raise passed may have written, where the run it ends stops it. */
    fun recordDeclined(run: Run) {
        declined?.let { values.declinedAt(it, site, run) }
    }

    override fun aside(after: () -> Unit) {
        if (mark == null) after() else mark.passing(after)
    }

    override fun caught() {
        mark?.rewind()
    }
}

/**
 * What running a unit gives: whether the body's run [ends] there, the [value] its code gives the code around it,
 * whether that code [declined], the [origin] of its decline, the decline that code after it in the unit raised after
 * ([Declined.ended]), which ends whatever holds the unit, how the module ended before the raise that ended the run,
 * where a module is compiling ([mark]), and that [raise]. A unit the walk didn't follow the run of, which [passes] a
 * raise, ends no run, but a `try` around it may catch the raise.
 */
private data class Stepped(
    val ends: Boolean,
    val value: OtpErlangObject,
    val endedDecline: Declined?,
    val declined: Boolean,
    val origin: Origin?,
    val raise: Raise,
    val mark: Compiling.Mark? = null,
    val passes: Boolean = false,
)

/**
 * What stepping a unit records as it runs: whether Elixir's outcome there is [known], whether a unit the statement
 * reached [ends] the body's run, the [value] the unit's code gives the code around it, and the decline code after a
 * reached unit raised ([endedDecline], [Declined.ended]).
 */
private class Stepping(private val level: ElixirLanguageLevel) {
    var known = true
    var ends = false
    var value: OtpErlangObject = Unknown
    var endedDecline: Declined? = null
    var declined = false
    var origin: Origin? = null

    /** The raise that [ends] the run. */
    private var raise = Raise()

    /** [reached], what running the statement at [node] gave, recorded: its error, where it raised. */
    fun reached(reached: Reached, node: ElixirAst): Expansion? {
        known = known && reached.certain
        ends = reached.ended
        raise = reached.raise
        value = reached.produced()
        endedDecline = reached.endedDecline
        declined = reached.declined
        origin = reached.origin

        return reached.error(node)
    }

    /**
     * [result], a nested module's compilation, recorded. Where its outcome isn't known, Elixir may have raised in it, so
     * the unit [declined], as a statement that declined does.
     */
    fun compiled(result: ExpansionResult) {
        known = result.certain || result.ended.endsRun
        declined = !result.certain
        origin = null
        raise = Raise((result.ended as? Ended.Raised)?.error?.thrown)
    }

    fun stepped(ends: Boolean = this.ends) = Stepped(ends, value, endedDecline, declined, origin, raise)

    /**
     * The run ends at the unit, whose own result is [raw]: by its raise where the evaluator ran it, else by the one
     * [raise], else by the exception Elixir at [level] raises for its error, or else by the one a unit it reached gave.
     * Where the run of the unit wasn't followed, the raise ends no run but [passes].
     */
    fun ended(raw: Expansion?, passes: Boolean = false): Stepped {
        val error = raw as? Expansion.Error
        val raise = if (error == null) raise else Raise(error.thrown ?: raise.thrown, Expansion.Error.exception(error.kind, level))

        return Stepped(!passes, value, null, declined, origin, raise, passes = passes)
    }
}

/**
 * What running a statement gave, or `null` where a unit it reached ended the body's run, whether every unit it
 * reached ran with Elixir's outcome, and the [raise] that ended the run.
 */
private class Reached(private val evaluated: Evaluated?, val certain: Boolean, val raise: Raise = Raise()) {
    /** Whether a unit the statement reached ended the body's run. */
    val ended: Boolean get() = evaluated == null

    /** The statement's decline where code after it raised ([Declined.ended]): a loop around the statement ends there. */
    val endedDecline: Declined? get() = (evaluated as? Evaluated.Declined)?.declined?.takeIf { it.ended }

    /** Whether the statement's code declined. */
    val declined: Boolean get() = evaluated is Evaluated.Declined

    /** The [Declined.origin] of the statement's decline. */
    val origin: Origin? get() = (evaluated as? Evaluated.Declined)?.declined?.origin

    fun produced(): OtpErlangObject = evaluated?.produced() ?: Unknown

    fun error(node: ElixirAst): Expansion? = evaluated?.error(node)
}

/**
 * [pending], a statement, [evaluate]d from [bindings] with each of its [Pending.inner] units registered for the
 * evaluator to [step] where it reaches the unit's node, from the bindings it has there: as a statement where [pending]
 * is one, else as it is, and a stop in one is at [stopsAt] where that is given, the statement whose run the walk didn't
 * follow. A unit the evaluator didn't reach is dropped where the statement gave a value or raised: Elixir never ran it,
 * unless an `fn` the evaluator never called holds it, which Elixir may call later, so the unit is stepped unordered
 * from the statement's bindings ([uncalled]). A unit reached after the evaluator declined an iteration of a loop it
 * went on with may never run: the statement's outcome isn't Elixir's for certain.
 */
private fun reaching(
    pending: Pending,
    values: BodyValues,
    run: Run,
    bindings: HashMap<Binding, OtpErlangObject>,
    step: (Pending, HashMap<Binding, OtpErlangObject>, ElixirAst?) -> Stepped,
    stopsAt: ElixirAst?,
    evaluate: () -> Evaluated,
): Reached {
    val inner = pending.inner
    val statement = pending.isStatement
    val reached: MutableSet<Pending> = Collections.newSetFromMap(IdentityHashMap())
    val callbacks = IdentityHashMap<Pending, (HashMap<Binding, OtpErlangObject>) -> OtpErlangObject>()
    val outerEntered = run.entered
    // The `fn`s running when this run starts were entered for it; each it enters was entered for the runs around it.
    val entered: MutableSet<ElixirAst> = Collections.newSetFromMap<ElixirAst>(IdentityHashMap()).apply { addAll(run.running) }

    // The `try`s that catch, running when this run starts, aren't this statement's.
    val outerCatching = run.catching
    // The units reached inside a `try` that catches and began in this run.
    val caught: MutableSet<Pending> = Collections.newSetFromMap(IdentityHashMap())

    run.entered = entered
    run.reaching++

    for (unit in inner) {
        val site = unit.site

        callbacks[unit] = { unitBindings ->
            // In a config read compiling no module, a unit runs: the read joins the config it writes. One that only
            // reads a variable writes nothing, so it runs in any code.
            if (!unit.readsVariable && (run.config == null || run.compiling.isNotEmpty())) run.unjoined("a unit")
            reached += unit
            if (unit.writes) run.unfinished.changing()
            val inOwnTry = run.catching > outerCatching
            if (inOwnTry) caught += unit
            values.reachedAfter(run.continuedDeclines)
            // The unit's own node is evaluated inside its run, not reached again.
            run.reached.remove(site)

            try {
                val stepped = step(if (statement) unit.asStatement() else unit, unitBindings, stopsAt)

                // In code that may not run, the unit ends the code holding it ([Run.unjoined]), not the body's run.
                if (stepped.ends) {
                    // Under a `try` that catches, the raise is that `try`'s, which the arms around the unit join; one known
                    // only by its exception passes to that `try`, which puts back what it ended.
                    if (run.mayNotRun && run.catching > 0 && stepped.raise.known) throw stepped.raise.thrown ?: RunEnded(values, site, stepped)
                    run.unjoined("a raise", ends = true)
                    throw RunEnded(values, site, stepped)
                }
                // A raise a unit passes inside a `try`'s `do` ends the body's run too: the unit is never run outside that
                // `try`, which may catch its raise.
                if (stepped.passes && inOwnTry) throw RunEnded(values, site, stepped)
                // The evaluator ends the loop or block holding the unit, as it does where it ran the raise itself.
                stepped.endedDecline?.let { throw it }
                // A match on the statement path whose value code takes declines that code, as one the walk ran before it
                // does. A statement nothing takes, such as a block's before its last, leaves only what it binds unknown.
                val takesItsValue = unit is Pending.Match &&
                    !values.statements.isWhole(site) &&
                    !values.statements.follows(site)

                if (stepped.declined && takesItsValue) {
                    throw Declined("code the walk ran").from(stepped.origin).apply { holds += stepped.value }
                }
                stepped.value
            } finally {
                run.reached[site] = callbacks.getValue(unit)
            }
        }
        run.reached[site] = callbacks.getValue(unit)
    }

    var certain = true
    var raise = Raise()
    val evaluated = try {
        values.running(pending.site, run.continuedDeclines, run.assumptions.mark()) { running ->
            try {
                evaluate()
            } finally {
                certain = running.certain
            }
        }
    } catch (ended: RunEnded) {
        // A unit of the module around this one, reached inside it, ends that module's run, not this one's.
        if (ended.values !== values) throw ended
        ended.recordDeclined(run)
        raise = ended.raise
        null
    } finally {
        run.entered = outerEntered
        run.reaching--
        // A closure the statement gave may be called by a statement around it still running, which reaches a unit's
        // node there, so the units' callbacks stay until the outermost run ends, and a deferred unit's until its body's.
        if (run.reaching == 0) {
            run.reached.clear()
            run.deferred.forEach { (site, deferred) -> run.reached[site] = deferred.callback }
        }
    }

    outerEntered += entered

    // An `fn` whose closure the statement keeps, in what a match binds or in its value where the code around it may
    // keep that, may be called after the statement, where the walk doesn't follow it.
    val keptIn = if (evaluated is Evaluated.Value) {
        (if (pending is Pending.Match) values.boundBy(pending.node) else emptyList()) +
            (if (values.statements.keeps(pending.site)) listOf(evaluated.value) else emptyList())
    } else {
        emptyList()
    }
    val kept = keptFns(keptIn)

    // The units of an `fn` a match binds run where a later statement calls it, which the match that binds it defers
    // while it keeps the `fn`; no other statement steps them.
    if (evaluated is Evaluated.Value && pending is Pending.Match) values.statements.boundFn(pending.node)?.let { fn ->
        val bound = setOf(fn)

        // A unit nested in one of these runs where that one's run reaches it.
        for (unit in inner) {
            if (!values.statements.heldBy(unit.site, bound)) continue

            run.reached.remove(unit.site)
            if (fn in kept && !unit.runsOnlyWhereReached) {
                val callback = callbacks.getValue(unit)

                run.deferred[unit.site] = Deferred(values, unit, callback)
                run.reached[unit.site] = callback
            }
        }
    }

    val unrun = when (evaluated) {
        // A unit on the statement path that the evaluator reached ran once. So may a deferred one, called by the
        // statement's code.
        is Evaluated.Declined -> inner.filter { it !in reached || values.statements.follows(it.site) } +
            run.deferred.values.filter { it.values === values && values.keepsOnce(it.unit) }.map { it.unit }
        is Evaluated.Value -> {
            // An `fn` the statement never called holds units Elixir may run later.
            val unentered = inner.filter { unit ->
                values.statements.holderOf(unit.site)?.let { unit !in reached && it !in entered } == true &&
                    !values.statements.bindsFn(unit.site)
            }
            // So does a kept `fn`, however deep in the statement the unit is.
            val held = if (kept.isEmpty()) {
                emptyList()
            } else {
                inner.nested().filter { unit ->
                    values.statements.heldBy(unit.site, kept) && !values.statements.bindsFn(unit.site) && values.keepsOnce(unit)
                }
            }

            (unentered + held).distinct()
        }
        is Evaluated.Raised, null -> emptyList()
    }

    val ended = values.unordered(run) {
        unrun.any { unit ->
            // Where the statement declined, a unit it reached inside a `try` that catches and began in its run may not
            // run again: the decline may be the raise that `try` took.
            val pastRaise = evaluated is Evaluated.Declined && unit in caught
            val outerPast = run.pastRaise

            if (pastRaise) run.pastRaise = true
            try {
                !unit.runsOnlyWhereReached && step(unit, uncalled(unit, unrun, bindings, values, run), stopsAt ?: pending.site).ends
            } catch (declined: Declined) {
                // A unit the walk runs outside the evaluator, as a module is, declines there itself.
                if (!pastRaise) throw declined
                values.declinedAt(declined, unit.site, run)
                false
            } finally {
                run.pastRaise = outerPast
            }
        }
    }

    return if (ended) Reached(null, false) else Reached(evaluated, certain, raise)
}

/**
 * What [unit] reads where no call runs the `fn` that holds it: [bindings], and a value not known for each parameter of
 * its `fn`s, and for each variable a match binds that is another of [units] and runs only where a call reaches it.
 */
private fun uncalled(
    unit: Pending,
    units: List<Pending>,
    bindings: HashMap<Binding, OtpErlangObject>,
    values: BodyValues,
    run: Run,
): HashMap<Binding, OtpErlangObject> {
    val fns = generateSequence(values.statements.holderOf(unit.site), values.statements::holderOf).toList()

    if (fns.isEmpty()) return bindings

    val own = unit.inner.nested()
    val matches = units.filter { it is Pending.Match && it.runsOnlyWhereReached && it !in own }.map { (it.site as ElixirAst.Call).arguments!![0] }
    val parameters = fns.flatMap { fn -> (fn as ElixirAst.Call).arguments!!.map { (it as ElixirAst.Call).arguments!![0] } }

    return HashMap(bindings).also { values.bindUncalled(parameters + matches, it, run) }
}

/** Whether the unit is a statement of a body the walk follows that holds no unit: it runs only where the evaluator reaches it. */
private val Pending.runsOnlyWhereReached: Boolean
    get() = inner.isEmpty() && !isStatement && (this is Pending.Match || this is Pending.Statement)

/** A unit of an `fn` a match bound and kept, of the body [values] are of, run by [callback] where a later statement reaches it. */
internal class Deferred(
    val values: BodyValues,
    val unit: Pending,
    val callback: (HashMap<Binding, OtpErlangObject>) -> OtpErlangObject,
)

/** The `fn`s whose closures [values] hold, by their nodes. */
private fun keptFns(values: List<OtpErlangObject>): MutableSet<ElixirAst> {
    val fns: MutableSet<ElixirAst> = Collections.newSetFromMap(IdentityHashMap())

    anyHeld(values) { term ->
        (term as? Closure)?.fn?.let(fns::add)
        false
    }

    return fns
}

/** These units and the units of each, however deep. */
private fun List<Pending>.nested(): List<Pending> {
    val units = mutableListOf<Pending>()
    val pending = ArrayDeque(this)

    while (pending.isNotEmpty()) {
        ProgressManager.checkCanceled()

        val unit = pending.removeFirst()

        units += unit
        pending.addAll(unit.inner)
    }

    return units
}

/**
 * This outcome, but a stop where Elixir may not raise is at [stopsAt] where that is given: the statement whose run the
 * walk didn't follow, where the expander lost Elixir's path.
 */
private fun Expansion?.stoppingAt(stopsAt: ElixirAst?): Expansion? =
    if (stopsAt != null && this is Expansion.Unported && !raised) Expansion.Unported(stopsAt) else this

/** This ending, where it is a stop, as one past which the module may have raised; `null` for any other. */
private fun Ended?.asMayRaise(): Ended.Stopped? = (this as? Ended.Stopped)?.copy(mayRaise = true)

/** The value the unit's code gives the code around it: a value it declined to produce isn't known. */
private fun Evaluated.produced(): OtpErlangObject =
    when (this) {
        is Evaluated.Value -> value
        is Evaluated.Declined -> unknownOf(holds)
        is Evaluated.Raised -> Unknown
    }

/** How the unit at [node] that gave this ends the body, if it does: the error it raised, or a stop a call it declined made. */
internal fun Evaluated.error(node: ElixirAst): Expansion? =
    when (this) {
        is Evaluated.Raised -> Expansion.Error(exception, node).also { it.thrown = thrown }
        is Evaluated.Declined -> declined?.takeIf { it.stops }?.let { Expansion.Unported(node, it.described()) }
        is Evaluated.Value -> null
    }

/** `store_definition/3`'s value: the name and arity the definition stored, where a named one was. */
private fun Owner.defined(): OtpErlangObject =
    (this as? Owner.Definition)?.let { owner -> owner.name?.let { tuple(atom(it), integer(owner.arity.toLong())) } } ?: Unknown

/** Whether a unit that ended as [this] ran as Elixir does: a stop hides what Elixir did there. */
private val Expansion?.runs: Boolean
    get() = this == null || !stopWithoutRaise

/**
 * `elixir_module:compile`: [module]'s name checked, its body expanded, then each definition and nested module it
 * defines in the order Elixir evaluates the body, then the checks of its local calls. A module a call's output wrote
 * compiles after that output, so the call is restored as the one injecting what it defines. Its body reads the
 * variables it is given from [enclosing], the values the body it is in has bound, and whether Elixir runs it where the
 * expander does: at a statement that runs once in [enclosing], and whether it reaches it with no raise taken not to
 * happen ([reached], at its `defmodule` unless given).
 */
internal fun compileModule(
    module: Pending.Module,
    run: Run,
    enclosing: BodyValues,
    bindings: HashMap<Binding, OtpErlangObject> = enclosing.bindings,
    reached: Boolean = enclosing.certainAt(module.node),
): ExpansionResult =
    module.injectedBy?.let { call -> run.expandInjected(call) { compile(module, run, enclosing, bindings, reached) } }
        ?: compile(module, run, enclosing, bindings, reached)

/**
 * `elixir_module:compile/6` from inside an evaluation, for `Module.create/3`: [name] compiled now from [body] in [env]
 * with no variables, at the call [at], where the code running it is reached ([BodyValues.certainNow]). Its node is new,
 * as each run of the call compiles again. A module that raised defines nothing, so it is left out of what the run
 * compiled, but the modules its body compiled before the raise are kept.
 */
internal fun createdModule(name: String, body: ElixirAst, env: Env, at: ElixirAst.Call, run: Run, enclosing: BodyValues): ExpansionResult {
    val node = ElixirAst.Call(at.meta, ElixirAst.Literal.Atom(at.meta, "create"), listOf(body))
    val module = Pending.Module(
        node, name, true, body, env.copy(module = name), ExState.empty(run.level),
        injectedBy = at,
        placed = enclosing.placed,
        statement = true,
    )

    return compileModule(module, run, enclosing, HashMap(), enclosing.certainNow())
        .also { run.compiledInto += if (it.ended.raises) it.nested else listOf(it) }
}

/**
 * [match] run from [bindings], which it binds into. A value the evaluator can't produce leaves what the match binds
 * unbound.
 */
private fun matched(match: Pending.Match, values: BodyValues, run: Run, bindings: HashMap<Binding, OtpErlangObject>): Evaluated =
    values.match(match.node as ElixirAst.Call, match.state, match.env, run, bindings)

private fun ran(statement: Pending.Statement, values: BodyValues, run: Run, bindings: HashMap<Binding, OtpErlangObject>): Evaluated =
    values.statement(statement.node, statement.state, statement.env, run, bindings)

/** The elements from [index] on, taken out of the list. */
private fun <T> MutableList<T>.removedFrom(index: Int): List<T> = subList(index, size).let { taken -> taken.toList().also { taken.clear() } }

/**
 * [module] compiled where the body around it reached it, reading the variables it is given from [bindings]: the body's
 * where the `defmodule` is a statement, or those the evaluator has where it reaches the `defmodule` inside one.
 */
private fun compile(
    module: Pending.Module,
    run: Run,
    enclosing: BodyValues,
    bindings: HashMap<Binding, OtpErlangObject>,
    reached: Boolean,
): ExpansionResult {
    run.unjoined("a module defined")

    val name = module.name
    val statement = module.isStatement
    val placed = statement && module.placed
    val compiling = Compiling(module.body, run.level, statement && enclosing.runsOnce, placed, reached, name)
    val values = compiling.values

    for ((version, outer) in module.outer) {
        bindings[Binding(outer)]?.let { values.bindings[Binding(version)] = it }
    }

    /** Whether a raise once the body has run is the module's for certain. */
    fun sure() = values.certainAt(null)

    nameError(name, module.isAtom, run)?.let { kind ->
        return ExpansionResult(
            name, module.node.meta.origin, compiling.table, emptyList(), emptyList(), emptyList(),
            ended(Expansion.Error(kind, module.node), values.expansionCertain, compiling, run)!!,
            emptyList(), emptySet(), emptyList(), AttributeLog.EMPTY, null, certain = false,
            definitionsKnown = false,
            ownDefinitionsKnown = false,
            structKnown = false,
            structRecorded = false,
            assumed = false,
            assumedBeyondBuild = false,
            written = compiling.written,
        )
    }

    run.startedCompiling(module)
    val enclosing = run.compiling.put(name, compiling)
    val enclosingBody = run.body.also { run.body = ProjectModules.CompiledIn(run.virtualFile, name) }
    val enclosingPending = run.pending
    val consultedFrom = run.consulted.size
    val errorsFrom = run.errors.size
    val warningsFrom = run.warnings.size
    val units = mutableListOf<ExpansionResult.Unit>()
    val nested = mutableListOf<ExpansionResult>()
    val enclosingCompiled = run.compiledInto.also { run.compiledInto = nested }

    run.pending = mutableListOf()
    run.counters.start(name)

    // Elixir expands the whole body before it runs any of it, so an error expanding it is the module's wherever Elixir
    // runs the `defmodule`.
    val (expanded, assumed) = run.assuming {
        run.unlessTooDeepToRun(module.node, name, { Expansion.Unported(module.body, NESTS_TOO_DEEPLY) }) {
            Expander.expand(module.body, module.state, module.env, run)
        }
    }
    values.expanded(expanded, assumed)

    val body = expanded.certain(values.expansionCertain)

    compiling.end(ended(expanded, values.expansionCertain, compiling, run).skipping())
    compiling.endedInOrder = compiling.ended
    val bodyEnded = compiling.ended != null
    units += ExpansionResult.Unit(Owner.ModuleBody, module.body, true, body)

    // A body or callback that raised, or reached a raise that may be Elixir's, keeps the definitions it queued before
    // that, and the attributes they read, as one that stopped does. Elixir evaluates none of it, so no clause is
    // expanded and nothing else it queued runs.
    fun runEnded() = compiling.endedInOrder?.endsRun == true

    /**
     * [pending] run from [bindings], the body's or those the evaluator has where it reaches the unit inside a statement,
     * queueing what it queues onto [queue]: whether the module's run ends there, and the value the unit's code gives the
     * code around it. A unit Elixir may have run where the walk didn't follow it, which [stopsAt] is given for, may run
     * any number of times, so nothing it does ends the module's run or hides its tables: the module is only reported
     * stopped there.
     */
    fun step(pending: Pending, queue: ArrayDeque<Pending>, bindings: HashMap<Binding, OtpErlangObject>, stopsAt: ElixirAst?): Stepped {
        ProgressManager.checkCanceled()

        /**
         * [unit], reached as a statement runs, and what it queues, from the [bindings] the evaluator has there. Where it
         * ends the module's run, the code Elixir runs as its raise passes runs as code before it ([Compiling.Mark.passing]).
         */
        fun reach(unit: Pending, bindings: HashMap<Binding, OtpErlangObject>, stopsAt: ElixirAst?): Stepped {
            val before = compiling.ended
            val beforeInOrder = compiling.endedInOrder
            val queued = ArrayDeque<Pending>()
            val stepped = step(unit, queued, bindings, stopsAt)
            var last = stepped

            while (!last.ends && !last.passes && queued.isNotEmpty()) last = step(queued.removeFirst(), queued, bindings, stopsAt)

            return last.copy(
                value = stepped.value,
                endedDecline = stepped.endedDecline,
                declined = stepped.declined,
                origin = stepped.origin,
                mark = if (last.ends || last.passes) compiling.Mark(before, beforeInOrder) else null,
            )
        }

        // Whether Elixir ran the unit where the expander did, and whether what it did there is known: code the unit
        // runs that the expander doesn't follow, a callback's or a nested module's, hides whether Elixir raised.
        var ordered = true
        val statement = pending.isStatement
        val stepping = Stepping(run.level)
        // Elixir runs the `@on_definition` callbacks after the definition's body, so they give code in the body no struct.
        var structRecordedByStore: Boolean? = null

        // The unit's record, given its expansion once classified.
        var unit: ((Expansion) -> ExpansionResult.Unit)? = null

        // An error computed from the tables, where code Elixir may have run otherwise changed them, is assumed not to
        // happen: the walk goes on.
        fun inputsCertain() =
            pending !is Pending.Definition && pending !is Pending.Effect && pending !is Pending.Check ||
                compiling.tablesCertain()

        val (raw, assumed) = values.stepping(pending.site) { run.assuming { when (pending) {
            is Pending.Module if runEnded() -> null
            is Pending.Effect if runEnded() -> null
            is Pending.Check if runEnded() -> null
            is Pending.Definition -> run.stoppedIfTooDeep(pending.node, name) {
                val unquoted = unquoted(pending, compiling, run, evaluates = !runEnded(), bindings = bindings)

                ordered = statement && unquoted.unnamedAt == null

                val (owner, stored, called) = try {
                    val (owner, stored) = storeDefinition(pending, unquoted, compiling, run, expand = !runEnded())

                    compiling.storedReads(owner)
                    if (stored !is Expansion.Expanded) structRecordedByStore = compiling.structRecorded

                    val called = (owner as? Owner.Definition)
                        ?.takeIf { stored is Expansion.Expanded && !runEnded() }
                        ?.let { onDefinition(pending, unquoted, it, compiling, run) }

                    Triple(owner, stored, called)
                } finally {
                    // `run_with_location_change/3` moves the file only for the store and its callbacks.
                    compiling.definitionMovedTo = null
                }

                stepping.known = called?.let { it !is Evaluated.Declined } ?: !compiling.attributes.callsBack("on_definition")
                // A store that raises runs no callback; the callbacks run before the definition takes its attributes.
                if (!stepping.known && !(stored.raised && inputsCertain()) && !runEnded()) {
                    run.calledBack(compiling, "on_definition") {
                        Written(pending.node, (called as? Evaluated.Declined)?.declined?.described(), name)
                    }
                }

                if (!stored.raised) {
                    takeDefinitionAttributes(pending, unquoted.head, owner as Owner.Definition, compiling)
                }

                if (runEnded()) {
                    null
                } else {
                    val isOrdered = values.ordered && ordered

                    unit = { ExpansionResult.Unit(owner, pending.node, isOrdered, it) }
                    if (stored is Expansion.Expanded) stepping.value = owner.defined()
                    called?.error(pending.node) ?: stored
                }
            }
            is Pending.Attribute -> run.stoppedIfTooDeep(pending.at, name) {
                // A write Elixir may run any number of times, with values that aren't known, isn't evaluated.
                val raises = pending.raises?.takeIf { pending.statement && !runEnded() }?.invoke(bindings)

                if (raises != null) {
                    raises
                } else {
                    val effect =
                        pending.resolve?.takeIf { pending.statement }?.invoke(compiling.attributes, bindings) ?: pending.effect

                    val injected = pending.injectedBy?.let { Injected(it, run.placedAt[pending.at]) }

                    when (val outcome = compiling.write(effect, pending.at, pending.statement, run, injected)) {
                        is EffectOutcome.Raises -> Expansion.Error(outcome.kind, pending.at)
                        // Whether Elixir raises there isn't known, so nothing after it can be compared.
                        EffectOutcome.Unchecked -> Expansion.Unported(pending.at)
                        EffectOutcome.Stored -> null
                    }
                }
            }
            is Pending.Match -> if (runEnded()) {
                null
            } else {
                run.stoppedIfTooDeep(pending.node, name) {
                    stepping.reached(reaching(pending, values, run, bindings, ::reach, stopsAt) { matched(pending, values, run, bindings) }, pending.node)
                }
            }
            is Pending.Check -> {
                ordered = pending.ordered

                pending.check()
            }
            is Pending.Statement -> if (runEnded()) {
                null
            } else {
                run.stoppedIfTooDeep(pending.node, name) {
                    stepping.reached(reaching(pending, values, run, bindings, ::reach, stopsAt) { ran(pending, values, run, bindings) }, pending.node)
                }
            }
            is Pending.Effect -> run.stoppedIfTooDeep(pending.node, name) {
                ordered = pending.ordered

                val applied = pending.apply(compiling, pending.ordered, bindings)

                queue.addAll(0, pending.queued())
                values.givenBy(pending.node)?.let { stepping.value = it }
                applied
            }
            is Pending.Module -> {
                val result = compileModule(pending, run, values, bindings)

                nested += result
                stepping.compiled(result)
                stepping.ends = result.ended.endsRunAt(statement)
                result.ended.seenAt(pending.node)
            }
        } } }

        if (assumed) values.assumed(pending)

        // A raise from certain inputs: Elixir raised there or before it.
        val raised = raw?.raised == true && inputsCertain()
        // A definition's store raises before it runs the `@on_definition` callbacks (`run_on_definition_callbacks`).
        val raiseKnown = stepping.known || pending is Pending.Definition
        val expansion = values.outcome(pending.site, raw, ordered, stepping.known, raiseKnown).stoppingAt(stopsAt)
        // Where the walk didn't follow the unit's run, a `try` that catches, running around it, may take its raise.
        val unitEnded = expansion?.let { ended(it, stopsAt == null || run.catching == 0, compiling, run) }

        unit?.let { units += it(expansion!!) }
        if (compiling.ended == null) compiling.end(unitEnded, structRecordedByStore ?: compiling.structRecorded)
        if (stopsAt == null) compiling.endedInOrder = compiling.endedInOrder ?: unitEnded

        // A raise at a statement from certain inputs ends the module body's run, even after an earlier unit stopped:
        // Elixir raised there or before it, so a module that stopped may raise.
        if (statement && raised || stepping.ends) {
            compiling.end(compiling.ended.asMayRaise() ?: compiling.ended)

            if (stopsAt == null) {
                compiling.endedInOrder = compiling.endedInOrder.asMayRaise() ?: compiling.endedInOrder

                return stepping.ended(raw)
            }
        }
        // Where the walk didn't follow the unit's run, its raise ends no run, but a `try` around it may catch it.
        if (stopsAt != null && (raised || stepping.ends)) return stepping.ended(raw, passes = true)

        return stepping.stepped(ends = false)
    }

    /** Each of [queued] in the order the body runs them, until one raises. */
    fun walk(queued: List<Pending>) {
        val queue = ArrayDeque(queued)

        while (queue.isNotEmpty()) {
            if (step(queue.removeFirst(), queue, values.bindings, null).ends) return
        }
    }

    /** The module's compilation is over: the run compiles what was around it again. */
    fun leave() {
        run.pending = enclosingPending
        run.compiledInto = enclosingCompiled

        // An `fn` the body kept and that is called after it runs no unit of the body.
        for (site in run.deferred.entries.filter { it.value.values === values }.map { it.key }) {
            run.deferred.remove(site)
            run.reached.remove(site)
        }

        if (enclosing == null) run.compiling.remove(name) else run.compiling[name] = enclosing
        run.body = enclosingBody
    }

    try {
        walk(run.pending)
    } catch (ended: RunEnded) {
        // A unit of this module's body raised where no run of the body was on the stack, called from a nested module or
        // a definition's fragment while a run around the module kept its callback: the body's run ends at the raise. A
        // unit of the file or of a module around this one raised while a statement of this one ran it: Elixir raised
        // there, while compiling this module, so neither is defined.
        if (ended.values !== values) {
            leave()
            throw ended
        }
        ended.recordDeclined(run)
    }
    if (bodyEnded) compiling.walkedToEnd()

    storeNotOverridden(compiling, checked = compiling.ended == null)?.let { compiling.end(ended(it, sure(), compiling, run, compiling.tablesCertain())) }

    compiling.end(
        when (val ended = compiling.ended) {
            null -> beforeCompile(module, compiling, (body as Expansion.Expanded).env, run, ::walk)
            // Elixir runs the callbacks of a module that compiles past the stop.
            else -> if (callbacks(compiling)?.isEmpty() == true) ended else ended.skipping()
        },
    )

    // `eval_form/7` stores them again after the callbacks, which may have defined the other kind.
    storeNotOverridden(compiling, checked = compiling.ended == null)?.let { compiling.end(ended(it, sure(), compiling, run, compiling.tablesCertain())) }

    if (compiling.ended == null) {
        compiling.end(
            postModule(module, compiling, tainted = run.errors.size > errorsFrom, run) { ended(it, sure(), compiling, run, compiling.tablesCertain()) },
        )
    }

    // They are the module's own, taken from the run's, so the code that compiled it doesn't read them as its own.
    val errors = run.errors.removedFrom(errorsFrom)
    val warnings = run.warnings.removedFrom(warningsFrom)

    leave()

    // The errors Elixir reported raise once the module's checks have run, unless its code raised before that, or may
    // have at a stop.
    val ended = compiling.ended ?: when {
        errors.isEmpty() -> Ended.Compiled
        sure() -> Ended.Tainted
        else -> run.stopped(compiling, errors.first().at, mayRaise = compiling.tablesCertain())
    }

    // `compile/6`'s `@after_compile` entries are code the expander doesn't follow.
    if (!ended.raises && compiling.attributes.callsBack("after_compile")) {
        run.calledBack(compiling, "after_compile") { Written(module.node, declined = null, name) }
    }

    val afterCompile = compiling.attributes.callsBack("after_compile")
    val tablesKnown = values.placed && compiling.tablesCertain() && !compiling.stoppedWithin
    // Code Elixir ran that wasn't followed may have given the module a struct, or overridden the one it has. An override
    // in a body whose code isn't known is missed: each Ecto schema has such a body, and would lose its struct.
    val structKnown = ended == Ended.Compiled && values.placed && compiling.written == null && !compiling.stoppedWithin &&
        compiling.table.everyNameKnown && compiling.structRecorded

    val result = ExpansionResult(
        name,
        module.node.meta.origin,
        compiling.table,
        units,
        errors,
        warnings,
        ended,
        units.mapNotNull { it.expansion as? Expansion.Opaque },
        run.consulted.subList(consultedFrom, run.consulted.size).toSet(),
        nested,
        compiling.log,
        compiling.struct,
        // `compile/6` runs each `@after_compile` entry before it returns, and it may raise. The `@after_verify` entries
        // run once the whole file has compiled.
        certain = ended == Ended.Compiled && sure() && !afterCompile,
        definitionsKnown = ended == Ended.Compiled && tablesKnown && !afterCompile,
        ownDefinitionsKnown =
            (ended == Ended.Compiled || ended == Ended.Tainted || compiling.raisedWithEveryDefinition) && tablesKnown,
        structKnown = structKnown,
        structRecorded = compiling.structRecorded,
        assumed = run.assumptions.any(),
        assumedBeyondBuild = run.assumptions.anyBeyondBuild(),
        written = compiling.written,
    )

    run.load(result, placed) { ModuleClauses.of(result.module, compiling, run.virtualFile) }

    return result
}

/**
 * `elixir_module`'s `validate_module_name/1`, `check_module_availability/3`, then the code server's refusal of a module
 * being defined: the error [name] raises before the body runs, if any.
 */
private fun nameError(name: String, isAtom: Boolean, run: Run): String? {
    val level = run.level

    return when {
        !isAtom || name == "nil" || name == "true" || name == "false" -> "invalid_module_name"
        MODULE_NAME_REJECTS_SLASHES.isSufficient(level) && ('/' in name || '\\' in name) -> "invalid_module_name"
        isReservedModule(name, level) -> "module_reserved"
        name in run.compiling -> "module_in_definition"
        else -> null
    }
}

/**
 * [effect], of a call at [at] in this module's body that is a [statement] or not, logged and [applied]: a call the walk
 * runs as its own unit, or one the evaluator reaches in code the body runs. [injected] is how a macro's output injected
 * [at], when one did.
 */
internal fun Compiling.write(effect: Effect, at: ElixirAst, statement: Boolean, run: Run, injected: Injected? = null): EffectOutcome {
    effects += AttributeLog.Logged(effect, at, statement, (effect as? Effect.Write)?.held?.let { tie(at, it, run, values.runningSite) })

    return applied(effect, statement, at, injected, this, run)
}

/**
 * [effect], of a call in [compiling]'s body that is a [statement] or not, applied to [compiling]'s attributes and to
 * those of each other module being compiled that it changes, where it is a statement only if Elixir runs [compiling]'s
 * body wherever the expander does: the first outcome that isn't [EffectOutcome.Stored], if any is. A named module not
 * being compiled here may be compiling in another file's process, or not at all, where Elixir raises.
 */
private fun applied(effect: Effect, statement: Boolean, at: ElixirAst, injected: Injected?, compiling: Compiling, run: Run): EffectOutcome {
    val own = compiling.attributes.apply(effect, statement, at, injected)
    val other = effect as? Effect.OtherModule ?: return own
    val others = run.compilingNamed(other.module).filter { it !== compiling }
    val outcomes = listOf(own) + others.map { module ->
        module?.attributes?.apply(other.effect, statement && compiling.values.known, at, injected) ?: EffectOutcome.Unchecked
    }

    // Which module a write names isn't known, so neither is whether Elixir refuses it.
    if (other.module == null) return EffectOutcome.Unchecked

    return outcomes.firstOrNull { it != EffectOutcome.Stored } ?: EffectOutcome.Stored
}

/**
 * The expansion, but a raise is the body's only where it [isCertain] there; otherwise it stops at [node], the raise's
 * own by default.
 */
internal fun Expansion.certain(isCertain: Boolean, node: ElixirAst? = null): Expansion =
    if (!isCertain && this is Expansion.Stop && raised) Expansion.Unported(node ?: at) else this

/** How a unit's [expansion] ends its module, [compiling], if it does. */
private fun ended(expansion: Expansion, compiling: Compiling, run: Run): Ended? =
    when (expansion) {
        is Expansion.Expanded -> null
        is Expansion.Error ->
            run.crash?.takeIf { it.error === expansion }?.let { Ended.Crashed(expansion, it.exception) }
                ?: Ended.Raised(expansion)
        is Expansion.Unported -> run.stopped(compiling, expansion.at, mayRaise = expansion.raised, raised = expansion.raised)
        is Expansion.Opaque -> run.stopped(compiling, expansion.at)
    }

/**
 * How [expansion], of the body or of a check on its statement path, ends its module, if it does: a raise is the
 * module's only where it [isCertain]; otherwise the module stops at it, and may raise there where it is computed from
 * certain inputs ([inputsCertain]).
 */
private fun ended(expansion: Expansion, isCertain: Boolean, compiling: Compiling, run: Run, inputsCertain: Boolean = true): Ended? =
    if (!isCertain && expansion is Expansion.Stop && expansion.raised) {
        run.stopped(compiling, expansion.at, mayRaise = inputsCertain)
    } else {
        ended(expansion, compiling, run)
    }

/** This ending, where it is a stop, as one that [skipped][Ended.Stopped.skipped] what Elixir runs after it. */
private fun Ended?.skipping(): Ended? = if (this is Ended.Stopped) copy(skipped = true) else this

/**
 * `run_on_definition_callbacks/8` (`elixir_def.erl:255–262`): each `@on_definition` entry of [compiling]'s
 * ([AttributeTable.callbacks]), newest first, run on [owner], which [definition] stored from [unquoted]. What they gave:
 * a value where each ran, else the first's raise, or a decline where the first isn't known, the evaluator declines it
 * or [unquoted]'s body is unknown, which the port doesn't have to give it, after which none runs.
 */
private fun onDefinition(
    definition: Pending.Definition,
    unquoted: Unquoted,
    owner: Owner.Definition,
    compiling: Compiling,
    run: Run,
): Evaluated {
    val name = owner.name ?: return Evaluated.Declined(Given())
    val env = definition.env.copy(function = NameArity(name, owner.arity))
    val (call, guards) = extractGuards(unquoted.head)
    val args = (call as? ElixirAst.Call)?.arguments.orEmpty()

    for (entry in compiling.attributes.callbacks("on_definition").asReversed()) {
        val pair = (entry as? AttributeValue.Known)?.term as? Term.Pair ?: return Evaluated.Declined(Given())
        val module = (pair.first as? Term.Atom)?.name ?: return Evaluated.Declined(Given())
        val function = (pair.second as? Term.Atom)?.name ?: return Evaluated.Declined(Given())
        if (unquoted.bodyUnknown) return Evaluated.Declined(Given())
        val ran = Interpreter.onDefinition(
            module, function, owner.kind.name.lowercase(), args, guards, unquoted.body, definition.node, env, run,
        )

        if (ran !is Evaluated.Value) return ran
    }

    return Evaluated.Value(Unknown)
}

/** The `@before_compile` entries [compiling] holds, oldest first, or `null` where they aren't known. */
private fun callbacks(compiling: Compiling): List<Term>? =
    when (val value = compiling.attributes.final["before_compile"]) {
        null -> emptyList()
        is AttributeValue.Known -> (value.term as? Term.List)?.elements?.asReversed()
        is AttributeValue.Held, AttributeValue.Unknown -> null
    }

/**
 * `eval_callbacks/5` for `@before_compile` (`Mo:495`, `:513–542`): once the body has run, each entry's `M.F(env)`,
 * oldest first, dispatched as a required call at the module's line, given [env], the env the body leaves, in the env
 * the callbacks before it left. Its output is a statement of the module body, evaluated with no bindings, and what it
 * queues is [walk]ed before the next runs, as the body's is, even where it stops or raises. An error is the module's
 * where the body is certain at the call, and where the output's expansion stops, whether Elixir runs the body isn't
 * known, as it isn't where the body's own does. A function entry, which Elixir applies, isn't modelled unless the
 * module's macro [applied][Pending.Module.applied] it; nor is a value the expander doesn't know, which stops at its
 * first write.
 */
private fun beforeCompile(
    module: Pending.Module,
    compiling: Compiling,
    env: Env,
    run: Run,
    walk: (List<Pending>) -> Unit,
): Ended? {
    val entries = callbacks(compiling)
    val write = { compiling.effects.firstOrNull { (it.effect as? Effect.Write)?.name == "before_compile" }?.at }
    val meta = module.node.meta.let {
        Meta(it.origin, it.start, it.end, it.keys.filterIsInstance<Meta.Key.Location>() + REQUIRED, built = true)
    }
    val atom = { name: String -> ElixirAst.Literal.Atom(meta, name) }
    var callbackEnv = env

    for ((index, entry) in (entries ?: return run.stopped(compiling, write() ?: module.node).skipping()).withIndex()) {
        val pair = entry as? Term.Pair
        val receiver = (pair?.first as? Term.Atom)?.name
        val name = (pair?.second as? Term.Atom)?.name

        if (receiver == null || name == null) return run.stopped(compiling, write() ?: module.node).skipping()

        if (receiver to name in module.applied) continue

        val given = ElixirAst.Call(meta, atom("__ENV__"), null)
        val call = ElixirAst.Call(meta, ElixirAst.Call(meta, atom("."), listOf(atom(receiver), atom(name))), listOf(given))

        run.givenEnvs[given] = env
        compiling.statements.add(call)
        // `elixir_module:expand_callback/6` evaluates the output with no binding.
        compiling.values.bindings.clear()
        run.pending = mutableListOf()

        val (expansion, assumed) = run.assuming {
            dispatchRequire(receiver, name, call, ExState.empty(run.level), callbackEnv, run) { _, _ -> Expansion.Unported(call) }
        }

        compiling.values.expanded(expansion, assumed)
        compiling.end(ended(expansion, compiling.values.certainAt(call), compiling, run).skipping())
        compiling.endedInOrder = compiling.ended
        walk(run.pending)
        // A stop in what the output queued leaves the callbacks after it unrun.
        compiling.ended?.let { return if (index < entries.lastIndex) it.skipping() else it }
        callbackEnv = (expansion as Expansion.Expanded).env
    }

    return null
}

/**
 * [module], being compiled, where its table and attributes are Elixir's at this point in its body, or `null` where they
 * may differ. They may for a module not being compiled, for which Elixir raises; after code the expander doesn't follow
 * may have written it ([Compiling.written]); after a module nested in it stopped ([Compiling.stoppedWithin]); and after
 * a stop of the module itself in a unit the walk followed, which may hide a change to them. A sibling's or an earlier
 * module's stop leaves them known: its body ran before this one's.
 */
internal fun Run.compilingKnown(module: String): Compiling? =
    compiling[module]?.takeUnless { it.written != null || it.stoppedWithin || it.endedInOrder != null }

/**
 * The modules being compiled that a call's module argument reaches: the one named [module], `null` for it where it isn't
 * being compiled, which Elixir raises for; every one where the argument isn't an atom ([module] `null`).
 */
internal fun Run.compilingNamed(module: String?): List<Compiling?> =
    if (module == null) compiling.values.toList() else listOf(compiling[module])

/**
 * Code the expander doesn't follow, a macro's expansion, a callback, or code whose expansion nests too deeply to follow,
 * may have written every module being compiled, [written] there: each encloses it, since a run compiles one file and a
 * module that finished compiling can't be written, and a module it was given is one of them.
 */
internal fun Run.unfollowed(written: () -> Written) {
    unfollowedCodeRan()
    mayHaveWritten(open(), written)
}

/** The modules being compiled, each enclosing the code running now, with [except] left out. */
private fun Run.open(except: Compiling? = null): List<Compiling> = compiling.values.filter { it !== except }

/**
 * Code a stop left unfollowed may have run while the modules being compiled, [except] one, were open: their tables are
 * read as unknown and what they define isn't known ([Compiling.stoppedWithin]), while a raise one computes from its
 * tables still counts.
 */
private fun Run.stoppedWithin(except: Compiling? = null) {
    unfollowedCodeRan()

    for (module in open(except = except)) {
        module.attributes.stopped()
        module.stoppedWithin = true
    }
}

/**
 * [compiling]'s callbacks through [name] ran, code the expander doesn't follow: where its body's own writes make an
 * entry possible, they may have written every module being compiled ([unfollowed]); where an entry is possible only
 * because a stop left the attributes unknown, they are that stop's unfollowed code ([stoppedWithin]).
 */
private fun Run.calledBack(compiling: Compiling, name: String, written: () -> Written) =
    if (compiling.attributes.callsBackByItsWrites(name)) unfollowed(written) else stoppedWithin()

/**
 * [block], code Elixir runs while it compiles at [at] in the body of [module] (`null` at the file's top level), or
 * [gaveUp] where that code nests too deeply for the thread's stack ([unlessTooDeep]): the code never run may have written
 * every module being compiled, marked there ([unfollowed]).
 */
internal inline fun <T> Run.unlessTooDeepToRun(at: ElixirAst, module: String?, gaveUp: () -> T, block: () -> T): T =
    unlessTooDeep({
        unfollowed { Written(at, NESTS_TOO_DEEPLY, module) }
        gaveUp()
    }, block)

/**
 * [unit], a unit of a module body ([module]) or of the file's top level (`null`), or a stop at [at] where a value it
 * converts, or code it runs, nests too deeply for the thread's stack ([unlessTooDeepToRun]). The stop is the unit's: a
 * unit nested in the unit descends to the same boundary where the walk steps it again, so a decline would repeat the
 * give-up once per level between the first and the boundary, each repeat redoing the work below it.
 */
internal inline fun Run.stoppedIfTooDeep(at: ElixirAst, module: String?, unit: () -> Expansion?): Expansion? =
    unlessTooDeepToRun(at, module, { Expansion.Unported(at, NESTS_TOO_DEEPLY) }, unit)

/**
 * A stop of [stopping] at [at], which [mayRaise] or for certain [raised] there: what Elixir runs after it in the module
 * isn't followed, so every module whose body encloses the module, the ones being compiled around it, is marked
 * ([stoppedWithin]); the module's own tables are unknown through the stop itself ([compilingKnown]).
 */
private fun Run.stopped(stopping: Compiling, at: ElixirAst, mayRaise: Boolean = false, raised: Boolean = false): Ended.Stopped =
    Ended.Stopped(at, mayRaise, raised = raised).also { stoppedWithin(except = stopping) }

/**
 * Code the expander doesn't follow may have written each of [modules], being compiled: none of their attributes or
 * definitions is read from the tables after it, and what each defines isn't known. The first such code of a module is
 * its [Compiling.written], [written], built once and only where a module has none.
 */
internal fun mayHaveWritten(modules: Collection<Compiling>, written: () -> Written) {
    val mark by lazy(LazyThreadSafetyMode.NONE, written)

    for (module in modules) {
        module.attributes.apply(Effect.UnknownEffect, statement = false)
        if (module.written == null) module.written = mark
    }
}

/**
 * `Module.defines?/2,3` of this module, being compiled, its table Elixir's at this point ([compilingKnown]): whether
 * its table holds [nameArity], of [kind] where one is given, or `null` where Elixir's table may differ. It may for an
 * entry that may be absent in Elixir, where none is because a `Module.make_overridable/2` Elixir may not run took it
 * out, and where none is beside a definition whose name isn't known.
 */
internal fun Compiling.defines(nameArity: NameArity, kind: DefinitionTable.Kind?): Boolean? {
    val entry = table[nameArity]

    return when {
        entry == null -> false.takeIf { table.everyNameKnown && overridable[nameArity]?.ordered != false }
        !entry.ordered -> null
        else -> kind == null || entry.kind == kind
    }
}

private val REQUIRED = Meta.Key.Entry("required", Meta.Value.Atom("true"))

/**
 * The checks once [module]'s body has run, each reported in the module's env, or a local call's in its calling
 * definition's: how the first that raises or stops ends the module, if one does, through [ending], which makes an
 * error a stop that may raise where the module's run isn't certain.
 */
private fun postModule(
    module: Pending.Module,
    compiling: Compiling,
    tainted: Boolean,
    run: Run,
    ending: (Expansion) -> Ended?,
): Ended? {
    val checks = postModuleChecks(
        run.level,
        module.name,
        module.node,
        compiling.table.entries.mapValues { (_, entry) ->
            Defined(entry.kind, entry.at, entry.clauses > 0, entry.checksClauses)
        },
        compiling.calls,
        compiling.usedPrivate.toList(),
        compiling.imports,
        compiling.attributes::values,
        tainted,
    )

    for (check in checks) {
        when (check) {
            is PostModuleCheck.Error -> {
                val env = module.env.copy(function = check.caller)

                val expansion = reportOrEnd(check.site, check.at, env, run) ?: continue
                val ended = ending(expansion)
                compiling.raisedWithEveryDefinition = ended is Ended.Raised && check.site != ErrorSite.FUNCTION_HEAD

                return ended
            }
            PostModuleCheck.Stop -> return run.stopped(compiling, module.node)
        }
    }

    return null
}

/** Whether `elixir_module`'s `check_module_availability/3` refuses to define the module [name] at [level]. */
internal fun isReservedModule(name: String, level: ElixirLanguageLevel): Boolean =
    name in RESERVED_MODULES || BOOLEAN_AND_NIL_MODULES_RESERVED.isSufficient(level) && name in BOOLEAN_AND_NIL_MODULES

/** The names `elixir_module` reserves on every release. */
private val RESERVED_MODULES =
    setOf("Elixir.Any", "Elixir.BitString", "Elixir.PID", "Elixir.Reference", "Elixir.Elixir", "Elixir")

/** The names `elixir_module` reserves from [BOOLEAN_AND_NIL_MODULES_RESERVED]. */
private val BOOLEAN_AND_NIL_MODULES = setOf("Elixir.True", "Elixir.False", "Elixir.Nil")
