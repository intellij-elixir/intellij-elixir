package org.elixir_lang.expander

import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.util.TextRange
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.ResolveState
import com.intellij.psi.SyntaxTraverser
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.util.concurrency.annotations.RequiresReadLock
import com.intellij.util.containers.JBIterable
import org.elixir_lang.Module
import org.elixir_lang.NameArity
import org.elixir_lang.declaration.ArityKnowledge
import org.elixir_lang.declaration.Capabilities
import org.elixir_lang.declaration.Form
import org.elixir_lang.declaration.MacroRole
import org.elixir_lang.declaration.admits
import org.elixir_lang.language_level.ElixirLanguageLevel
import org.elixir_lang.lowering.ElixirAst
import org.elixir_lang.lowering.Meta
import org.elixir_lang.module.RegisterAttribute
import org.elixir_lang.psi.Alias
import org.elixir_lang.psi.AtUnqualifiedNoParenthesesCall
import org.elixir_lang.psi.CallDefinitionClause
import org.elixir_lang.psi.ElixirAtom
import org.elixir_lang.psi.ElixirFile
import org.elixir_lang.psi.ModuleAttributeNameable
import org.elixir_lang.psi.QualifiableAlias
import org.elixir_lang.psi.UnqualifiedNoArgumentsCall
import org.elixir_lang.psi.DotCall
import org.elixir_lang.psi.call.Call
import org.elixir_lang.psi.call.name.Function.ALIAS
import org.elixir_lang.psi.call.name.Function.DESTRUCTURE
import org.elixir_lang.psi.call.name.Function.IMPORT
import org.elixir_lang.psi.call.name.Function.REQUIRE
import org.elixir_lang.psi.call.name.Function.USE
import org.elixir_lang.psi.call.qualification.Qualified
import org.elixir_lang.psi.impl.ElixirPsiImplUtil
import org.elixir_lang.psi.impl.call.finalArguments
import org.elixir_lang.psi.impl.call.stabBodyChildExpressions
import org.elixir_lang.psi.impl.siblingExpressions
import org.elixir_lang.psi.impl.stripAccessExpressionAndParentheses
import org.elixir_lang.psi.isCalled
import org.elixir_lang.psi.isModuleAttributeNameElement
import org.elixir_lang.psi.operation.Match
import org.elixir_lang.psi.qualification.Unqualified
import org.elixir_lang.psi.scope.call_definition_clause.Declarations
import org.elixir_lang.psi.scope.call_definition_clause.DeclaringForm
import org.elixir_lang.psi.stub.type.call.Stub
import org.elixir_lang.structure_view.element.CallDefinitionHead
import java.util.IdentityHashMap

/**
 * A module's last run that no raise ended, [result], in [file], with where its text wrote what the run held, so that the
 * module as its file writes it now, whose run a raise ends, still answers what both texts hold ([foundIn]).
 */
internal class LastComplete private constructor(private val file: VirtualFile, private val result: ExpansionResult, body: Body) {
    private val definitions = body.definitions
    private val writes = HashMap<Pair<TextRange, NameArity>, NthHead>()
    private val calls = HashMap<TextRange, WrittenCall>()

    /** Where the module's text writes each attribute, by name, in order: not what a callback writes, whose place is the module. */
    private val attributeWrites: List<Pair<TextRange, String>> =
        result.attributes.effects
            .mapNotNull { write -> (write.effect as? Effect.Write)?.let { write.at.meta.origin to it.name } }
            .filter { (at) -> at != result.origin }

    /** The call that recorded the struct: the `defstruct`, or the one whose output held it. */
    private val structCall: TextRange? =
        result.struct?.let { result.table.entries.entries.firstOrNull { buildsStruct(it.key) } }?.value?.heads?.first()
            ?.let { (it.injected?.call ?: it.at).meta.origin }

    /** What the module wrote a definition of itself, whatever injected one as well. */
    private val ownToo: Set<NameArity> = result.table.entries.keys.filterTo(HashSet(), body::writes)

    /** The heads of its callbacks and types. */
    private val typespecHeads: List<TypespecHead>
        get() = result.attributes.run { listOf(callbacks.orEmpty(), macrocallbacks.orEmpty(), types).flatten() }

    /** What a `@before_compile` callback's output was made from, `null` where the module has none. */
    private val outline: Outline? =
        if ((result.table.entries.values.flatMap { it.heads }.map { it.injected } + typespecHeads.map { it.injected }).any(::isCallbacks)) body.outline else null

    init {
        for ((nameArity, entry) in result.table.entries) {
            (entry.heads + overridden(nameArity).map { it.head }).forEach { place(body, nameArity, it.at, it.injected) }
        }
        for (head in typespecHeads) {
            place(body, head.nameArity, head.at, head.injected)
        }
    }

    /**
     * What took its doc, `@impl` and `@deprecated` from the call that injected it: what a call takes from above it can
     * since be edited or another definition's.
     */
    private val documented: Set<NameArity> = result.table.entries.filter { (nameArity, entry) ->
        entry.heads.all { head ->
            // The doc of the one it replaced may be the one recorded.
            head.injected != null && !takesFromAbove(head.injected.call.meta.origin) &&
                (isCallbacks(head.injected) || result.table.taken(nameArity).isEmpty())
        }
    }.keys

    /** Whether one written above the [call] was still to be taken when it ran, no definition between them. */
    private fun takesFromAbove(call: TextRange): Boolean {
        ProgressManager.checkCanceled()

        val written = attributeWrites
            .lastOrNull { (at, name) -> name in DEFINITION_ATTRIBUTES && at.startOffset < call.startOffset }
            ?.first ?: return false

        return result.table.entries.values.none { entry -> entry.heads.any { it.at.meta.origin.startOffset in written.endOffset until call.startOffset } }
    }

    /** The heads the module wrote for [nameArity] that another, as one a `@before_compile` callback injected, replaced. */
    private fun overridden(nameArity: NameArity): List<DefinitionTable.Written> =
        result.table.taken(nameArity).filter { it.head.injected == null }

    /** Whether a `@before_compile` callback's output is what [injected] a head: its call is the module. */
    private fun isCallbacks(injected: DefinitionTable.Injected?): Boolean = injected?.call?.meta?.origin == result.origin

    private fun place(body: Body, nameArity: NameArity, at: ElixirAst, injected: DefinitionTable.Injected?) {
        ProgressManager.checkCanceled()

        val origin = at.meta.origin
        val write = if (injected == null) body.headAt(origin, nameArity) else null

        if (write != null) writes[origin to nameArity] = write else place(body, injected?.call?.meta?.origin ?: origin)
    }

    /** The call at [origin], `null` where the module's own body writes none there, as for a callback's, which is the module. */
    private fun place(body: Body, origin: TextRange): WrittenCall? {
        calls[origin]?.let { return it }
        val call = body.callAt(origin) ?: return null
        val statement = body.statement(call)
        // What the call's output reads, which its text doesn't say.
        val unwritten = result.attributes.reads.filter { it.at.meta.origin in statement.textRange }.mapTo(HashSet()) { "@${it.name}" }
        if (origin == structCall) unwritten += ENFORCE_KEYS
        val given = body.given(statement, unwritten)
        val writers = attributeWrites
            .filter { (at, name) -> at.startOffset < origin.startOffset && given.reads.attribute(name, at.startOffset) }
            .map { it.first }
            .distinct()

        return WrittenCall(
            body.nth(call),
            body.nthByArguments(call),
            body.textOf(statement),
            unwritten,
            given.texts,
            writers.map { place(body, it) },
        ).also { calls[origin] = it }
    }

    /**
     * The module as [modular] writes it now: each head of the last complete run at where [modular] now writes it, those
     * it no longer writes left out, and past those what the run a raise ended held, [ended], `null` where that run never
     * reached the module.
     */
    @RequiresReadLock
    fun foundIn(modular: Call, ended: ExpansionResult?, level: ElixirLanguageLevel): ExpansionResult {
        val held = ended ?: unreached(modular, level)
        val finder = Finder(Body(modular), structHeld = held.struct != null)
        val entries = LinkedHashMap<NameArity, DefinitionTable.Entry>()
        val declaring = LinkedHashMap<NameArity, DefinitionTable.Entry>()
        for ((nameArity, entry) in result.table.entries) {
            val found = finder.entry(nameArity, entry)
            val live = found ?: finder.overridden(nameArity, entry) ?: continue
            val heldEntry = held.table[nameArity]
            val beside = finder.beside(nameArity, live, heldEntry, held.table.taken(nameArity))
            entries[nameArity] = beside

            val declares = result.table.declaring(nameArity)!!
            val heldDeclares = held.table.declaring(nameArity)
            // The ended run's own entry is declared as that run declares it, and one both runs declare by itself, by
            // [beside].
            if (beside === heldEntry || declares === entry && heldDeclares === heldEntry) continue

            val declared = if (found == null || declares === entry) live else finder.entry(nameArity, declares)
            declaring[nameArity] = declared?.let { finder.beside(nameArity, it, heldDeclares, held.table.replaced(nameArity)) } ?: beside
        }
        val attributes = held.attributes

        return held.copy(
            table = held.table.under(entries, declaring),
            attributes = attributes.copy(
                definitions = result.attributes.definitions.filterKeys { it in entries && it in documented && finder.isWhole(it) } + attributes.definitions,
                callbacks = finder.typespecs(result.attributes.callbacks, attributes.callbacks),
                macrocallbacks = finder.typespecs(result.attributes.macrocallbacks, attributes.macrocallbacks),
                types = finder.typespecs(result.attributes.types, attributes.types).orEmpty(),
            ),
            struct = held.struct ?: result.struct.takeIf { entries.keys.any(::buildsStruct) },
            definitionsKnown = false,
            ownDefinitionsKnown = false,
            structKnown = false,
        )
    }

    /** What a run that never reached [modular] holds of it: nothing. */
    private fun unreached(modular: Call, level: ElixirLanguageLevel) =
        ExpansionResult(
            module = result.module,
            origin = modular.textRange,
            table = DefinitionTable(level),
            units = emptyList(),
            errors = emptyList(),
            warnings = emptyList(),
            ended = ExpansionResult.Ended.Compiled,
            opaque = emptyList(),
            consulted = emptySet(),
            nested = emptyList(),
            attributes = AttributeLog.EMPTY,
            struct = null,
            certain = false,
            definitionsKnown = false,
            ownDefinitionsKnown = false,
            structKnown = false,
            structRecorded = false,
            assumed = false,
            assumedBeyondBuild = false,
            written = null,
        )

    /**
     * Finds in [now] what the last complete run held.
     *
     * @property structHeld whether the run a raise ended recorded a struct, which is then the module's
     */
    private inner class Finder(private val now: Body, private val structHeld: Boolean) {
        private val movedCalls = IdentityHashMap<ElixirAst.Call, ElixirAst.Call>()

        /** Whether each `@before_compile` callback, which can read the whole module, would inject what it did. */
        private val callbacksHold: Boolean by lazy(LazyThreadSafetyMode.NONE) {
            outline != null && definitions == now.definitions && now.outline?.let(outline::holdsIn) == true &&
                result.table.entries.all { (nameArity, entry) ->
                    entry.heads.all { isCallbacks(it.injected) || range(nameArity, it.at, it.injected, buildsStruct(nameArity)) != null }
                }
        }

        fun entry(nameArity: NameArity, entry: DefinitionTable.Entry): DefinitionTable.Entry? {
            // The module has since written its own, in place of one it hadn't.
            if (nameArity !in ownToo && now.writes(nameArity)) return null
            val heads = entry.heads.mapNotNull { head ->
                moved(nameArity, head.at, head.injected, buildsStruct(nameArity)) { at, injected -> head.copy(at = at, injected = injected) }
            }
            if (heads.isEmpty()) return null
            // The head that gave the defaults may be one that wasn't found.
            val defaults = heads.maxOf { now.writeAt(it.at.meta.origin, nameArity)?.defaults ?: entry.defaults }

            return entry.copy(heads = heads, defaults = minOf(entry.defaults, defaults))
        }

        /** [nameArity]'s [entry] as the module's own heads made it, before what replaced them, which wasn't found. */
        fun overridden(nameArity: NameArity, entry: DefinitionTable.Entry): DefinitionTable.Entry? {
            val written = overridden(nameArity).ifEmpty { return null }

            return entry(
                nameArity,
                entry.copy(kind = written.last().kind, heads = written.map { it.head }, defaults = written.maxOf { it.defaults }, default = false),
            )
        }

        /**
         * [nameArity]'s [found] entry with the heads of [held], the entry the run a raise ended has for it, that the
         * last complete run didn't have, as a clause typed since, and without those [gone] from it in that run.
         */
        fun beside(
            nameArity: NameArity,
            found: DefinitionTable.Entry,
            held: DefinitionTable.Entry?,
            gone: List<DefinitionTable.Written>,
        ): DefinitionTable.Entry {
            if (held == null) return found
            val replacedSince = gone.mapTo(HashSet()) { it.head.at.meta.origin } - held.heads.mapTo(HashSet()) { it.at.meta.origin }
            val kept = found.heads.filter { it.at.meta.origin !in replacedSince }.ifEmpty { return held }
            val replaced = result.table.taken(nameArity)
            val known = kept.mapTo(HashSet()) { it.at.meta.origin }
            replaced.mapNotNullTo(known) { range(nameArity, it.head.at, it.head.injected, buildsStruct(nameArity)) }
            // One a call injects may be what the last complete run replaced, its call since edited.
            val added = held.heads.filter { it.at.meta.origin !in known && (it.injected == null || replaced.isEmpty()) }

            val own = found.copy(heads = kept)
            if (added.isEmpty()) return own
            val both = own.with(held.copy(heads = added))

            return both.copy(heads = both.heads.sortedBy { it.at.meta.origin.startOffset })
        }

        /** Whether the calls that injected [nameArity] are found by their whole text, which can give its doc on any line. */
        fun isWhole(nameArity: NameArity): Boolean =
            result.table.entries.getValue(nameArity).heads.mapNotNull { it.injected }
                .all { if (isCallbacks(it)) callbacksHold else found(it.call.meta.origin, whole = true) != null }

        /** [kept]'s found, then those of [held] written elsewhere; `null` where neither is known. */
        fun typespecs(kept: List<TypespecHead>?, held: List<TypespecHead>?): List<TypespecHead>? {
            if (kept == null) return held
            val found = kept.mapNotNull { head ->
                moved(head.nameArity, head.at, head.injected, struct = false) { at, injected -> TypespecHead(head.nameArity, at, injected) }
            }

            val known = found.mapTo(HashSet()) { it.nameArity to it.at.meta.origin }

            return found + held.orEmpty().filter { it.nameArity to it.at.meta.origin !in known }
        }

        /**
         * What [head] makes of [nameArity]'s head [at] a call, [injected] by one or written, at where that call is now.
         * [struct] is whether it defines a function that builds the module's struct.
         */
        private fun <T> moved(
            nameArity: NameArity,
            at: ElixirAst,
            injected: DefinitionTable.Injected?,
            struct: Boolean,
            head: (ElixirAst, DefinitionTable.Injected?) -> T,
        ): T? {
            ProgressManager.checkCanceled()

            val range = when {
                isCallbacks(injected) -> now.modular.textRange.takeIf { callbacksHold }
                structHeld && struct -> null
                else -> range(nameArity, at, injected, struct)
            } ?: return null
            // A place in the file itself is where its older text had it.
            val place = injected?.place?.takeUnless { it is Place.Written && (it.file == null || it.file == file) }

            val moved = (at as? ElixirAst.Call)?.let { movedCall(it, range) } ?: return null

            return head(moved, injected?.run { DefinitionTable.Injected(movedCall(call, range), place) })
        }

        /** [call], a head or what injected one, at [range]: one call for every head that shared it, as in the run. */
        private fun movedCall(call: ElixirAst.Call, range: TextRange): ElixirAst.Call =
            movedCalls.getOrPut(call) { call.movedTo(range) }

        /** Where the call that wrote or [injected] [nameArity]'s head [at], a [struct]'s as in [moved], is now. */
        private fun range(nameArity: NameArity, at: ElixirAst, injected: DefinitionTable.Injected?, struct: Boolean): TextRange? {
            if (injected != null) return found(injected.call.meta.origin, whole = struct)
            val origin = at.meta.origin

            return writes[origin to nameArity]?.let(now::find) ?: found(origin, whole = true).takeIf { origin to nameArity !in writes }
        }

        /**
         * Where the call that was at [origin] is now, everything given to it as it was, and its text too: all of the
         * statement it is in where its [whole] text says what it defines or it is only part of one, else all but its `do`
         * block.
         */
        private fun found(origin: TextRange, whole: Boolean): TextRange? = calls[origin]?.let { now.find(it, whole) }
    }

    private sealed interface Definition

    /** The call, [text], that defines what its head doesn't say, as a `defdelegate`, a `defexception` or a `def unquote(name)()`. */
    private data class Generated(val text: String) : Definition

    /** What a head is found again by. */
    private sealed interface Head

    /** What a `def` or a callback is written as, whatever its arguments and body are. */
    private data class Write(val name: String, val arity: ArityKnowledge, val capabilities: Capabilities, val form: Form) : Definition, Head {
        val defaults: Int get() = (arity as? ArityKnowledge.Range)?.let { it.maximum - it.minimum } ?: 0
    }

    /** What a type is written as, whatever its parameters and body are. */
    private data class TypeWrite(val nameArity: NameArity) : Head

    /** The [index]th of its module's heads that [head] is. */
    private class NthHead(val head: Head, val index: Int)

    /** The [index]th of its module's calls that [text] writes. */
    private data class NthText(val text: String, val index: Int)

    /**
     * A call of a module's body.
     *
     * @property byArguments which of the module's calls with its text but for its `do` block it is, `null` for one without
     * @property statement the text of the body's statement it is in
     * @property unwritten the names it reads besides those its statement writes
     * @property given the texts of the statements that give its statement what it reads
     * @property writers the calls that wrote the attributes among those, `null` for one the module's text doesn't write,
     *   which can't be found in it again
     */
    private class WrittenCall(
        val written: NthText,
        val byArguments: NthText?,
        val statement: String,
        val unwritten: Set<String>,
        val given: List<String>,
        val writers: List<WrittenCall?>,
    )

    /** The [texts] of what gives a statement what it reads, nearest first, and what they and it read. */
    private class Given(val texts: List<String>, val reads: Reads)

    /** What some code reads, each with the last place it does. */
    private class Reads {
        private val last = HashMap<String, Int>()

        fun add(names: Set<String>, at: Int) = names.forEach { last.merge(it, at, ::maxOf) }

        operator fun contains(name: String): Boolean = name in last

        /** Whether [name] is read after [at]. */
        fun after(name: String, at: Int): Boolean = last.getOrDefault(name, -1) > at

        /** Whether the attribute [name], written [at] a place, can be read after it. */
        fun attribute(name: String, at: Int): Boolean = after("@$name", at) || name !in DOCS && after(ATTRIBUTES, at)
    }

    /**
     * What a module is written as but for its definitions.
     *
     * @property statements the text of each of its body's statements that defines nothing
     * @property attributes the text of each of those that writes an attribute
     * @property given the texts of the statements above the module that give it what it reads
     */
    private class Outline(private val statements: List<String>, private val attributes: List<String>, private val given: List<String>) {
        /** Whether [now] writes the statements this does, and beside them none that writes an attribute. */
        fun holdsIn(now: Outline): Boolean {
            val rest = now.statements.iterator()

            return attributes == now.attributes && given == now.given && statements.all { it in Sequence { rest } }
        }
    }

    /** A module as its file writes it: what [modular]'s own body holds, and no nested module's. */
    private class Body(val modular: Call) {
        private val text = modular.containingFile.text

        /**
         * Each call that declares, with the heads it writes a name for where its form alone says it defines them. Read
         * without resolving a name: a resolve can ask for the module being found.
         */
        private val declaring: List<Pair<Call, List<Write>>> =
            NameIndex.declaring(modular).map { (call, form) ->
                call to if (form == Form.CLAUSE || form == Form.CALLBACK || form == Form.DELEGATION) {
                    Declarations.of(form, call, ResolveState.initial())
                        .mapNotNull { spelled -> spelled.declaration?.let { Write(it.name, it.arity, it.capabilities, form) } }
                } else {
                    emptyList()
                }
            }
        private val written: List<Pair<Definition, TextRange>> =
            declaring.flatMap { (call, writes) ->
                // A `defdelegate`'s target, and the arity an `unquote_splicing` gives, are for the whole call to say.
                val spelled = writes.takeUnless { it.any { write -> write.form == Form.DELEGATION || write.arity is ArityKnowledge.Open } }.orEmpty()

                spelled.ifEmpty { listOf(Generated(call.text)) }.map { it to call.textRange }
            }
        private val heads = written.mapNotNull { (definition, range) -> (definition as? Write)?.let { it to range } }
        private val headsAt = heads.groupBy({ it.second }, { it.first })
        private val rangesOf: Map<Head, List<TextRange>> =
            (heads + NameIndex.types(modular).map { TypeWrite(it.nameArity) to it.call.textRange }).groupBy({ it.first }, { it.second })

        /** The definitions it writes, in order. */
        val definitions: List<Definition> get() = written.map { it.first }

        /** What each statement gives and reads, and its text, read once: every test of a test file can read what each before it gives. */
        private val givesOf = HashMap<PsiElement, Set<String>>()
        private val readsOf = HashMap<PsiElement, Set<String>>()
        private val statementTexts = HashMap<PsiElement, String>()
        private val givenTo = HashMap<Pair<Call, Set<String>>, Given>()

        /** Each search's one range, or none: a call can depend on every one before it. */
        private val foundAs = HashMap<Pair<WrittenCall, Boolean>, List<TextRange>>()

        /** `null` where it has no `do` block to read. */
        val outline: Outline? by lazy(LazyThreadSafetyMode.NONE) {
            modular.stabBodyChildExpressions()?.let { body ->
                val statements = body
                    .filterNot(::defines)
                    .toList()

                Outline(
                    statements.map(::textOf),
                    statements.filter { writesAttribute(it) }.map(::textOf),
                    given(modular, emptySet()).texts,
                )
            }
        }

        private val calls: List<Call> by lazy(LazyThreadSafetyMode.NONE) {
            SyntaxTraverser.psiTraverser(modular)
                .expand { it === modular || it !is Call || !Stub.isModular(it) }
                .filter(Call::class.java)
                .filter { ProgressManager.checkCanceled(); it !== modular }
                .unique { it.textRange }
                .toList()
        }
        private val byLength by lazy(LazyThreadSafetyMode.NONE) { calls.groupBy { it.textLength } }

        /** The outermost call at each offset, by its text without its `do` block. */
        private val byArguments by lazy(LazyThreadSafetyMode.NONE) {
            calls.distinctBy { it.textRange.startOffset }.groupBy(::withArguments)
        }

        /** [call]'s text without its `do` block, `null` where it has none, or is given nothing else. */
        private fun withArguments(call: Call): String? =
            call.doBlock?.takeIf { !call.finalArguments().isNullOrEmpty() }
                ?.let { text.substring(call.textRange.startOffset, it.textRange.startOffset) }

        fun writeAt(origin: TextRange, nameArity: NameArity): Write? {
            val at = headsAt[origin].orEmpty().filter { it.arity.admits(nameArity.arity) }

            // `super` keeps an overridden definition under a name of its own.
            return at.firstOrNull { it.name == nameArity.name } ?: at.singleOrNull()
        }

        /** The definition, callback or type of [nameArity] written at [origin]. */
        fun headAt(origin: TextRange, nameArity: NameArity): NthHead? {
            val head = writeAt(origin, nameArity) ?: TypeWrite(nameArity)

            return rangesOf[head]?.indexOf(origin)?.takeIf { it >= 0 }?.let { NthHead(head, it) }
        }

        /** Whether it writes a `def` or a `defdelegate` of [nameArity]. */
        fun writes(nameArity: NameArity): Boolean =
            declaring.any { (_, writes) ->
                writes.any { it.form != Form.CALLBACK && it.name == nameArity.name && it.arity.admits(nameArity.arity) }
            }

        fun find(written: NthHead): TextRange? = rangesOf[written.head]?.getOrNull(written.index)

        /** The call at [origin], `null` where the module's own body writes none there. */
        fun callAt(origin: TextRange): Call? = byLength[origin.length]?.firstOrNull { it.textRange == origin }

        fun nth(call: Call): NthText = NthText(call.text, written(call.text).indexOf(call))

        fun nthByArguments(call: Call): NthText? = withArguments(call)?.let { NthText(it, byArguments[it].orEmpty().indexOf(call)) }

        private fun written(text: String): List<Call> = byLength[text.length].orEmpty().filter { this.text.startsWith(text, it.textRange.startOffset) }

        /** Where [written] is, as [Finder.found] says. */
        fun find(written: WrittenCall, whole: Boolean): TextRange? = foundAs.getOrPut(written to whole) { listOfNotNull(search(written, whole)) }.firstOrNull()

        private fun search(written: WrittenCall, whole: Boolean): TextRange? {
            val call = written(written.written.text).getOrNull(written.written.index)
                ?: written.byArguments?.takeUnless { whole }?.let { byArguments[it.text]?.getOrNull(it.index) }
                ?: return null
            val statement = statement(call)
            val isWritten = textOf(statement) == written.statement || !whole && statement === call && written.statement == written.written.text

            return call.textRange.takeIf { isWritten && holds(written, statement) }
        }

        /** Whether [written], in [statement] now, is given what it was. */
        private fun holds(written: WrittenCall, statement: Call): Boolean =
            given(statement, written.unwritten).texts == written.given && written.writers.all { it != null && find(it, whole = true) != null }

        fun textOf(statement: PsiElement): String = statementTexts.getOrPut(statement) { statement.text }

        /** The statement of the module's body that [call] is, or is in. */
        fun statement(call: Call): Call =
            generateSequence<PsiElement>(call) { it.parent }.takeWhile { it !== modular }.filterIsInstance<Call>().last()

        /**
         * What gives [statement] what it reads, the [unwritten] besides, and what gives that what it reads: the statements
         * before it, in its own scope or one around it, and what each call around its module is given, as a `for`'s list.
         */
        fun given(statement: Call, unwritten: Set<String>): Given =
            givenTo.getOrPut(statement to unwritten) {
                val reads = Reads().apply { add(reads(statement) + unwritten, statement.textRange.startOffset) }
                val scopes = generateSequence<PsiElement>(statement) { it.parent }.takeWhile { it !is PsiFile }.toList()
                val around = scopes.associateWith { scope ->
                    (scope as? Call)?.takeUnless { it === statement || Stub.isModular(it) }?.finalArguments().orEmpty().asList()
                }
                val earlier = scopes.flatMap { around.getValue(it) + it.siblingExpressions(forward = false, withSelf = false) }
                val giving = around.values.flatten().toHashSet()
                giving.forEach { reads.add(reads(it), it.textRange.startOffset) }
                // A module can call one written after it.
                do {
                    val more = earlier.filter { one ->
                        ProgressManager.checkCanceled()
                        one !in giving && gives(one).any { given(it, reads, one.textRange.startOffset) }
                    }
                    more.forEach { reads.add(reads(it), it.textRange.startOffset) }
                } while (giving.addAll(more))

                Given(earlier.filter(giving::contains).map(::textOf), reads)
            }

        /** Whether what is [given] [at] a place is what [reads] can read. */
        private fun given(given: String, reads: Reads, at: Int): Boolean =
            when {
                given == ANYTHING -> true
                given == ALIASES -> reads.after(ALIASES, at)
                given.startsWith('@') -> reads.attribute(given.drop(1), at)
                else -> given in reads
            }

        /**
         * What [statement] can give what is after it a value or a meaning for: each attribute, as `@name`, each module by a
         * name in its own, [ALIASES], or [ANYTHING].
         */
        private fun gives(statement: PsiElement): Set<String> =
            givesOf.getOrPut(statement) {
                when (statement) {
                    is Call if Stub.isModular(statement) -> modularNames(statement)
                    is Call if defines(statement) -> emptySet()
                    else -> elements(statement).flatMapTo(HashSet()) { element ->
                        when (element) {
                            is Call if Stub.isModular(element) -> modularNames(element)
                            is Match -> setOf(ANYTHING)
                            is Call if element.functionName().let { it == IMPORT || it == USE || it == DESTRUCTURE } -> setOf(ANYTHING)
                            is Call if element.functionName().let { it == ALIAS || it == REQUIRE } -> setOf(ALIASES)
                            else -> attributes(element)
                        }
                    }
                }
            }

        /** Whether [statement] only defines: a `@callback` writes an attribute too. */
        private fun defines(statement: PsiElement): Boolean =
            statement is Call && statement !is AtUnqualifiedNoParenthesesCall<*> && DeclaringForm.shapedForm(statement) != null

        /** Whether [statement] may write an attribute. */
        private fun writesAttribute(statement: PsiElement): Boolean = elements(statement).any { attributes(it).isNotEmpty() }

        /**
         * The last segment of each name of the module [modular] writes, and inside another every segment as written, whose
         * first it aliases; [ANYTHING] where it writes none.
         */
        private fun modularNames(modular: Call): Set<String> {
            val names = ExpanderSource.indexNames(modular).mapTo(HashSet()) { it.substringAfterLast('.') }
            if (CallDefinitionClause.enclosingModularMacroCall(modular) != null) {
                names += Alias.firstArgument(modular)?.text.orEmpty().split('.').filter(String::isNotBlank)
            }

            return names.ifEmpty { setOf(ANYTHING) }
        }

        /** The names of the modules the file writes. */
        private val modules: Set<String> by lazy(LazyThreadSafetyMode.NONE) {
            SyntaxTraverser.psiTraverser(modular.containingFile)
                .filter(Call::class.java)
                .filter { ProgressManager.checkCanceled(); Stub.isModular(it) }
                .flatMapTo(HashSet(), ::modularNames)
        }

        /**
         * What [statement] reads that something before it can give: each attribute, as `@name`, or [ATTRIBUTES] where what it
         * calls can read them, [ALIASES] where it writes one, and each of [modules] whose name its text holds.
         */
        private fun reads(statement: PsiElement): Set<String> =
            readsOf.getOrPut(statement) {
                val heads = (statement as? Call)
                    ?.let { call -> DeclaringForm.shapedForm(call)?.let { DeclaringForm.heads(call, it) } }
                    .orEmpty().map(CallDefinitionHead::stripGuard)
                val reads = modules.filterTo(HashSet()) { it in textOf(statement) }
                for (element in elements(statement)) {
                    reads += attributes(element)
                    if (element is QualifiableAlias) reads += ALIASES
                    if (element !is Call || element in heads || element is UnqualifiedNoArgumentsCall<*> && !element.isCalled()) continue
                    if (element.isModuleAttributeNameElement()) continue
                    val listed = element is Unqualified && element.functionName()?.let(MacroRole::listed) != null
                    if (element is Qualified || element is DotCall<*> || element.functionName() == USE || element is Unqualified && !listed) reads += ATTRIBUTES
                }

                reads
            }

        /** The attributes [element] itself may write or read. */
        private fun attributes(element: PsiElement): Set<String> =
            when (element) {
                is AtUnqualifiedNoParenthesesCall<*> -> setOf(ElixirPsiImplUtil.moduleAttributeName(element))
                is ModuleAttributeNameable -> setOfNotNull(element.moduleAttributeName())
                // `Module.put_attribute(__MODULE__, :name, value)`, whatever `Module` is called there
                is Call if element.functionName()?.contains("_attribute") == true -> {
                    val names = PsiTreeUtil.findChildrenOfType(element, ElixirAtom::class.java).mapTo(HashSet()) { "@${it.name}" }
                    val name = if (element.resolvedFinalArity() == 3) {
                        RegisterAttribute.nameIdentifier(element)
                    } else {
                        element.finalArguments()?.getOrNull(1)?.stripAccessExpressionAndParentheses()
                    }
                    if ((name as? ElixirAtom)?.name == null) names += ANYTHING

                    names
                }
                else -> emptySet()
            }

        /** The elements of [statement], each alias whole. */
        private fun elements(statement: PsiElement): JBIterable<PsiElement> =
            SyntaxTraverser.psiTraverser(statement)
                .expand { it !is QualifiableAlias }
                .filter { ProgressManager.checkCanceled(); true }
                .traverse()
    }

    companion object {
        /** `defstruct` reads it unwritten. */
        private const val ENFORCE_KEYS = "@enforce_keys"

        /** What an `import`, a `use` or a match gives: a name anything after it may read. */
        private const val ANYTHING = "anything()"

        /** What an `alias` gives, whatever its names are: the meaning of any alias after it. */
        private const val ALIASES = "aliases()"

        /** Every attribute but the docs, which a macro's output, or a function given the module, can read by any name. */
        private const val ATTRIBUTES = "attributes()"

        /** [result], which the run of [virtualFile] compiled from [file]'s text; `null` where no modular there writes its module. */
        @RequiresReadLock
        fun of(file: ElixirFile, virtualFile: VirtualFile, result: ExpansionResult): LastComplete? =
            ExpanderSource.enclosing(file, result.origin)
                .firstOrNull { it.textRange == result.origin && Stub.isModular(it) }
                ?.let { LastComplete(virtualFile, result, Body(it)) }

        /** The one modular, nested ones included, that writes the module [atom] in [file]; `null` where none or several do. */
        @RequiresReadLock
        fun modular(file: ElixirFile, atom: String): Call? {
            val name = Module.indexName(atom)

            return SyntaxTraverser.psiTraverser(file)
                .filter(Call::class.java)
                .filter { ProgressManager.checkCanceled(); name in ExpanderSource.indexNames(it) }
                .toList()
                .singleOrNull()
        }

        /** This call with [origin] as its own. */
        private fun ElixirAst.Call.movedTo(origin: TextRange): ElixirAst.Call =
            ElixirAst.Call(Meta(origin, meta.start, meta.end, meta.keys, meta.built), callee, arguments, context)
    }
}
