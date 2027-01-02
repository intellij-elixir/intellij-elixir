package org.elixir_lang.declaration

import com.ericsson.otp.erlang.OtpErlangAtom
import com.ericsson.otp.erlang.OtpErlangList
import com.ericsson.otp.erlang.OtpErlangObject
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.ResolveState
import com.intellij.psi.search.GlobalSearchScope
import com.intellij.psi.stubs.StubIndex
import com.intellij.psi.stubs.StubIndexKey
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.psi.xml.XmlTag
import com.intellij.util.Processor
import com.intellij.util.concurrency.ThreadingAssertions
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.Module as ElixirModule
import org.elixir_lang.NameArity
import org.elixir_lang.beam.CompiledIdentity
import org.elixir_lang.beam.FileType as BeamFileType
import org.elixir_lang.beam.chunk.from as keyword
import org.elixir_lang.beam.psi.Module as BeamModule
import org.elixir_lang.beam.psi.CallDefinition as BeamCallDefinition
import org.elixir_lang.expander.ModuleAttributes
import org.elixir_lang.expander.ModuleExports
import org.elixir_lang.expander.NameIndex
import org.elixir_lang.expander.ProjectModules
import org.elixir_lang.expander.WrittenHead
import org.elixir_lang.expander.implementedProtocol
import org.elixir_lang.lowering.ElixirAst
import org.elixir_lang.mix.TestFinder
import org.elixir_lang.model.psi.atom.mfaReferenceDecision
import org.elixir_lang.model.psi.atom.runsInModuleBody
import org.elixir_lang.model.psi.callback.BehaviourMembership
import org.elixir_lang.model.psi.function.UseSymbols
import org.elixir_lang.model.psi.module.ModuleReference
import org.elixir_lang.psi.ArityInterval
import org.elixir_lang.psi.arityInterval
import org.elixir_lang.psi.AtOperation
import org.elixir_lang.psi.AtUnqualifiedNoParenthesesCall
import org.elixir_lang.psi.CallDefinitionClause
import org.elixir_lang.psi.ElixirAtom
import org.elixir_lang.psi.Implementation
import org.elixir_lang.psi.Module as DefModule
import org.elixir_lang.psi.NamedElement
import org.elixir_lang.psi.QualifiableAlias
import org.elixir_lang.psi.QuoteMacro
import org.elixir_lang.psi.Unquote
import org.elixir_lang.psi.Using
import org.elixir_lang.psi.call.Call
import org.elixir_lang.psi.call.StubBased
import org.elixir_lang.psi.call.qualification.Qualified
import org.elixir_lang.psi.ex_unit.EX_UNIT_CASE
import org.elixir_lang.psi.impl.call.CanonicallyNamedImpl
import org.elixir_lang.psi.impl.call.confirms
import org.elixir_lang.psi.isModuleAttributeNameElement
import org.elixir_lang.psi.qualification.Qualified as QualifiedPsi
import org.elixir_lang.psi.impl.functionNameAtomValue
import org.elixir_lang.psi.impl.isRangeStep
import org.elixir_lang.psi.operation.Ternary
import org.elixir_lang.psi.impl.quotedAtomValue
import org.elixir_lang.psi.qualifier
import org.elixir_lang.psi.stub.index.ImplementedProtocolName
import org.elixir_lang.psi.stub.type.call.Stub
import org.elixir_lang.structure_view.element.CallDefinitionHead
import org.elixir_lang.structure_view.element.CallDefinitionSpecification

/** What a use can reach, and what is visible at a position: the one place features ask. */
interface CandidateSource {
    /**
     * Every candidate at [use], by declaring element in the order the source first found each, and each element's
     * candidates in the order found. [incompleteCode] says the use is being typed, so candidates otherwise dropped may
     * be returned.
     */
    @RequiresReadLock
    fun candidates(use: Use, incompleteCode: Boolean): List<Found>

    /** [candidates], and whether their lacking one Elixir reaches proves [use] reaches nothing. */
    @RequiresReadLock
    fun answer(use: Use, incompleteCode: Boolean): Answer = Answer(candidates(use, incompleteCode), absence = null)

    /** What completion offers at [position]. */
    @RequiresReadLock
    fun visible(position: CompletionPosition): List<Visible>

    /** The names the declaring [call] writes beyond a clause's own head word. */
    @RequiresReadLock
    fun writtenNames(call: Call): List<WrittenName>

    /** The form [call] declares with, or `null` where it declares nothing. */
    @RequiresReadLock
    fun declaredForm(call: Call): Form?

    /** The exports of the module [call] is qualified by, or `null` where this source can't say. */
    @RequiresReadLock
    fun qualifiedExports(call: Call): QualifiedExports? = null

    /**
     * The fields of the struct the alias [struct] names, as [DefinedStruct.fields]; `null` where this source can't say,
     * or it names no module whose struct can be read.
     */
    @RequiresReadLock
    fun structFields(struct: QualifiableAlias): List<StructField>? = null

    /** Whether the module [module], an atom such as `Elixir.URI`, defines a struct, as the code at [position] sees it. */
    @RequiresReadLock
    fun definedStruct(module: String, position: PsiElement): DefinedStruct = DefinedStruct.Unknown

    /** Whether the module the code at [position] is in, `__MODULE__` there, defines a struct. */
    @RequiresReadLock
    fun definedStruct(position: PsiElement): DefinedStruct = DefinedStruct.Unknown

    /**
     * Each `only:` key the `import` [importCall] names that its module doesn't let it import, once, as that import
     * reported them where it ran once; `null` where this source can't say.
     */
    @RequiresReadLock
    fun invalidImports(importCall: Call): List<InvalidImport>? = null

    /**
     * Whether the module [call]'s qualifier names is held where [call] is. For a qualifier that is an alias, it is
     * [module]'s answer.
     */
    @RequiresReadLock
    fun qualifiedModule(call: Qualified): QualifiedModule

    /**
     * Whether the module the whole of [alias] names is held where [alias] is, the one place an alias's module is
     * located. A member of `Foo.{A}` names the module `Foo` names, with `A` nested in it.
     */
    @RequiresReadLock
    fun module(alias: QualifiableAlias): QualifiedModule

    /**
     * What [node] is to each Phoenix route made of it, which routes made in a loop may differ in; empty where it made
     * none, and where this source can't say, as the default can't.
     */
    @RequiresReadLock
    fun routeArguments(node: PsiElement): Set<RouteArgument> = emptySet()

    /** The functions the expansion of [atom]'s file calls or applies by [atom]'s name: none where this source expands no file. */
    @RequiresReadLock
    fun calledByName(atom: ElixirAtom): List<NamedFunction> = emptyList()

    /**
     * The functions the expansion of [atom]'s file captures in a map that pairs their module with [atom], as a hook's
     * `{module, argument}` is held beside the function it calls: none where this source expands no file.
     */
    @RequiresReadLock
    fun capturedBeside(atom: ElixirAtom): List<NamedFunction> = emptyList()

    /**
     * The PSI of the module [held], this source's answer from [qualifiedModule] or [module], found: each `defmodule`
     * or `.beam` module. A [QualifiedModule.Held] from another source is an error.
     */
    @RequiresReadLock
    fun modulars(held: QualifiedModule.Held): Set<PsiElement>

    /**
     * The types [name] of the module [held] at each arity [arity] holds, this source's answer from [qualifiedModule] or
     * [module]. A [QualifiedModule.Held] from another source is an error.
     */
    @RequiresReadLock
    fun types(held: QualifiedModule.Held, name: String, arity: ArityInterval): ModuleTypes

    /** The types of [link]'s name and arity of the modules its entrance is asked about as. */
    @RequiresReadLock
    fun typesOf(link: Use.Link): ModuleTypes

    /**
     * The types [name] names where [at] is at each arity [arity] holds, with no module written: those of the module [at]
     * is in, one a `use` writes included, and a built-in type's in `:erlang` at an arity that module has none of. A type
     * variable is none of them.
     */
    @RequiresReadLock
    fun localTypes(at: PsiElement, name: String, arity: ArityInterval): ModuleTypes

    /**
     * The definitions of [name] that [modular], as [module], its index name where that is known, wrote and no longer
     * holds, because `defoverridable` took them and a later definition of their name and arity replaced them, in the
     * order it defined them: Elixir's docs row takes what each documents in turn (`Module.compile_doc`,
     * `module.ex:1880-1912`). `null` where the source can't answer, as the default does, and empty where it answered
     * and nothing was replaced.
     */
    @RequiresReadLock
    fun replaced(modular: PsiElement, module: String?, name: String): List<Found>? = null

    /** The value [read], an `@name` with no argument, takes, or `null` where the source can't say, as the default does. */
    @RequiresReadLock
    fun attributeValue(read: AtOperation): OtpErlangObject? = null

    /**
     * [found], one of [use]'s candidates, where it is written, as a feature that reads that sees it
     * ([Feature.readsLocation]). In [Location.DECOMPILED] a `.beam`'s definition is each clause of it the `.beam`'s
     * decompiled source writes; any other find is itself.
     */
    @RequiresReadLock
    fun located(use: Use, found: Found, place: Location): List<Found> =
        found.takeIf { place == Location.DECOMPILED }?.let(::decompiledClauses) ?: listOf(found)

    /**
     * Each `defimpl` that implements [protocol], a `defprotocol` or a protocol's `.beam` module, given to [consumer]
     * until it returns `false`: by default, each whose written protocol is [protocol]'s name.
     */
    @RequiresReadLock
    fun implementations(protocol: PsiElement, consumer: Processor<in PsiElement>) {
        val name = when (protocol) {
            is BeamModule -> indexName(protocol)
            is Call -> DefModule.name(protocol)
            else -> null
        } ?: return

        implementationsNamed(protocol.project, ImplementedProtocolName.KEY, name, consumer)
    }

    /**
     * Each protocol [defimpl] implements, a `defprotocol` or a protocol's `.beam` module, given to [consumer] until it
     * returns `false`; `false` where [consumer] stopped: by default, each the aliases in scope at [defimpl] give its
     * protocol as written.
     */
    @RequiresReadLock
    fun protocols(defimpl: Call, consumer: Processor<in PsiElement>): Boolean {
        val written = Implementation.protocolModuleName(defimpl) ?: return true

        return ModuleReference.declarations(defimpl, written).all { !it.isValidResult || consumer.process(it.element) }
    }

    /**
     * What [call] is to ExUnit: by default, read from its name, in a `defmodule` with a name that ends in `Test`.
     */
    @RequiresReadLock
    fun exUnitPart(call: Call): ExUnitPart =
        when (val name = call.functionName()?.takeIf { isWrittenNameFirst(call) }.orEmpty()) {
            in NAMED_TESTS -> inTestModule(call) { ifExUnits(call, name) { ExUnitPart.Test(startLine(call)) } }
            DESCRIBE -> inTestModule(call) { ifExUnits(call, name) { ExUnitPart.Describe(namedTestLines(call)) } }
            else ->
                if (DefModule.`is`(call)) {
                    inTestModule(call) { names -> testModule(namedTestLines(call), names.mapNotNull(ElixirModule::atom)) }
                } else {
                    ExUnitPart.None
                }
        }

    /**
     * The behaviours whose callbacks [definition] may implement: by default, those the module or quote its code goes into
     * ([modularPlacedIn]) implements, and, inside a `__using__` quote, the behaviour that module defines and those the
     * quote injects. For a definition in a `.beam`, those the `.beam` records.
     */
    @RequiresReadLock
    fun behaviours(definition: PsiElement): List<Behaviour> {
        if (definition is BeamCallDefinition) return recordedBehaviours(definition)
        if (definition !is Call) return emptyList()
        val names = linkedSetOf<String>()

        val enclosing = modularPlacedIn(definition) ?: return emptyList()

        names += BehaviourMembership.namesImplementedBy(enclosing)
        enclosingUsingDefiner(definition)
            ?.takeIf { BehaviourMembership.injects(it, enclosing) }
            ?.let { definer ->
                CallDefinitionClause.enclosingModularMacroCall(definer)?.let { definingModule ->
                    names += BehaviourMembership.namesInjectedByDefiner(definer, definingModule)
                    CanonicallyNamedImpl.identityOrName(definingModule)?.let { names += it }
                }
            }

        return names.map { Behaviour(it, definition) }
    }
}

/** The behaviours the `.beam` that holds [definition] records its module implements, in the order written, but for a `defimpl`'s protocol. */
@RequiresReadLock
private fun recordedBehaviours(definition: BeamCallDefinition): List<Behaviour> {
    val beam = definition.containingFile.originalFile.virtualFile ?: return emptyList()
    val exports = ProjectModules.getInstance(definition.project).exports(beam) as? ModuleExports.Present
    val attributes = (exports?.attributes as? ModuleAttributes.Known)?.let { keyword(it.keyword) } ?: return emptyList()
    val protocol = implementedProtocol(attributes)

    return attributes.asSequence()
        // Erlang's compiler keeps the spelling a module writes.
        .filter { it.key.atomValue() == "behaviour" || it.key.atomValue() == "behavior" }
        .flatMap { (it.value as? OtpErlangList)?.elements().orEmpty().filterIsInstance<OtpErlangAtom>() }
        .map(OtpErlangAtom::atomValue)
        .filter { it != protocol }
        .map { Behaviour(ElixirModule.indexName(it), definition) }
        .toList()
}

/** The function [name]/[arity] of [module], an atom such as `Elixir.Plug.Conn`. */
data class NamedFunction(val module: String, val name: String, val arity: Int)

/**
 * A behaviour a definition may implement callbacks of.
 *
 * @property name its index name
 * @property from where [name] is looked up from: the definition, or the file of a module a `quote` injects it into, which
 *   may see modules the definition's own file doesn't
 */
data class Behaviour(val name: String, val from: PsiElement)

/**
 * Nearest `use` definer around [call] within its own module: a module nested in the quote implements only the
 * behaviours it declares itself.
 */
@RequiresReadLock
private fun enclosingUsingDefiner(call: Call): Call? =
    generateSequence(call.parent) { it.parent }
        .takeWhile { it !is PsiFile }
        .filterIsInstance<Call>()
        .takeWhile { !Stub.isModular(it) }
        .firstOrNull { Using.isDefiner(it) }

private const val DESCRIBE = "describe"

/** The module that defines each ExUnit macro a run marker is put on. */
private val EX_UNIT_MODULES = mapOf("test" to EX_UNIT_CASE, DESCRIBE to EX_UNIT_CASE, "doctest" to "ExUnit.DocTest")

private val NAMED_TESTS = setOf("test", "doctest")

/** Whether [call], named [name], one of [EX_UNIT_MODULES], is ExUnit's. */
@RequiresReadLock
private fun isExUnits(call: Call, name: String): Boolean = confirms(call, EX_UNIT_MODULES.getValue(name), name)

/** [part] where [call], named [name], is ExUnit's. */
@RequiresReadLock
private fun ifExUnits(call: Call, name: String, part: () -> ExUnitPart): ExUnitPart =
    if (isExUnits(call, name)) part() else ExUnitPart.None

/**
 * [part] of the index names of the modular call [call] is in, or is, where that is a `defmodule` with a name that ends
 * in `Test`.
 */
@RequiresReadLock
private fun inTestModule(call: Call, part: (names: Set<String>) -> ExUnitPart): ExUnitPart {
    val modular = TestFinder.sourceElement(call)?.takeIf { DefModule.`is`(it) }
    val names = (modular as? StubBased<*>)?.canonicalNameSet().orEmpty()

    return if (names.any { it.endsWith(TestFinder.TEST_SUFFIX) }) part(names) else ExUnitPart.None
}

@RequiresReadLock
private fun namedTestLines(call: Call): Set<Int> =
    PsiTreeUtil.findChildrenOfType(call, Call::class.java)
        .filter { test -> test.functionName()?.let { it in NAMED_TESTS && isExUnits(test, it) } == true }
        .mapTo(LinkedHashSet(), ::startLine)

/**
 * Each `defimpl` [index] keys by the protocol [name], given to [consumer] until it returns `false`; `false` where
 * [consumer] stopped.
 */
@RequiresReadLock
internal fun implementationsNamed(
    project: Project,
    index: StubIndexKey<String, NamedElement>,
    name: String,
    consumer: Processor<in PsiElement>,
): Boolean =
    StubIndex.getInstance().processElements(
        index,
        name,
        project,
        GlobalSearchScope.everythingScope(project),
        NamedElement::class.java,
        consumer
    )

/** The name the module index keys [module] under. */
internal fun indexName(module: BeamModule): String? = module.canonicalName()

/** Whether [this], a head, declares the `.beam` entry [entry], a macro where [macro], by kind, name and arity. */
internal fun Declaration.declaresEntry(entry: NameArity, macro: Boolean): Boolean =
    capabilities.compileTime == macro && name == entry.name && arity.admits(entry.arity)

/**
 * Whether [this], a head, writes the `.beam` entry [entry], a macro where [macro], public where [public]: only a head of
 * its kind and visibility can, and a contract, as a `@callback` is, writes none.
 */
internal fun Declaration.writesEntry(entry: NameArity, macro: Boolean, public: Boolean): Boolean =
    capabilities.public == public && !isContract(this) && declaresEntry(entry, macro)

/**
 * [this], a head, as written where [held], the arities the `.beam` holds it at, holds every arity it admits; else at
 * [arity] alone, as a splice or a default in a branch that didn't run admits arities the `.beam` lacks.
 */
internal fun Declaration.atHeldArities(arity: Int, held: Set<Int>): Declaration {
    val listing = this.arity.listing()

    return if (listing.from == null && listing.arities.isNotEmpty() && held.containsAll(listing.arities)) {
        this
    } else {
        copy(arity = ArityKnowledge.Exact(arity))
    }
}

/** The arities [this], a `.beam`'s definitions, hold [name] at, as a [macro] or not and exported or not, as [public]. */
internal fun NameIndex<BeamCallDefinition>.heldArities(name: String, macro: Boolean, public: Boolean): Set<Int> =
    named(name)
        .filter { it.isExported == public && it.capabilities.compileTime == macro }
        .mapTo(HashSet()) { it.nameArityInterval.arityInterval.minimum }

/**
 * [this], a `.beam`'s definition, at each of [written], heads that write it, declared and headed as each declares
 * it, at the arities [atHeldArities] gives it.
 */
@RequiresReadLock
internal fun Found.atWritten(written: List<WrittenHead>): List<Found> {
    val definition = element as BeamCallDefinition
    val arity = definition.nameArityInterval.arityInterval.minimum
    val held = NameIndex.of(definition.parent)
        .heldArities(definition.nameArityInterval.name, definition.capabilities.compileTime, definition.isExported)

    return written.map {
        val declaration = it.declaration.atHeldArities(arity, held)

        copy(
            candidate = candidate.copy(declaration = declaration),
            element = it.call,
            head = Head(it.written, head.module, it.call, declaration.name, declaration.arity),
        )
    }
}

/** Each head of [index] that writes [this], a `.beam`'s definition, at its visibility; `null` where none does. */
internal fun Declaration.writtenBy(index: NameIndex<WrittenHead>): List<WrittenHead>? {
    val arities = arity.arityInterval() ?: return null

    return index.named(name)
        .filter { written ->
            arities.closed().any { written.declaration.writesEntry(NameArity(name, it), capabilities.compileTime, capabilities.public) }
        }
        .ifEmpty { null }
}

/**
 * [found], a `.beam`'s definition, at each clause of it the `.beam`'s decompiled source writes, declared as that
 * clause declares it; `null` where it is no `.beam`'s definition, or the decompiled source writes no clause of it.
 */
@RequiresReadLock
private fun decompiledClauses(found: Found): List<Found>? {
    val declaration = found.candidate.declaration
    if (declaration.declared !is Declared.Compiled) return null
    val modular = decompiledModule(found.element) ?: return null

    return declaration.writtenBy(NameIndex.of(modular))?.let(found::atWritten)
}

/**
 * Each clause of [definition], a `.beam`'s definition declared as [declaration], that the `.beam`'s
 * decompiled source writes, as [CandidateSource.located] places a find of it; `null` where [definition] is no `.beam`'s
 * definition, or that source writes no clause of it.
 */
@RequiresReadLock
internal fun decompiledHeads(definition: PsiElement, declaration: Declaration): List<WrittenHead>? =
    decompiledModule(definition)?.let { declaration.writtenBy(NameIndex.of(it)) }

/** The decompiled `defmodule` [definition], a `.beam`'s definition, is written in. */
@RequiresReadLock
private fun decompiledModule(definition: PsiElement): Call? =
    ((definition as? BeamCallDefinition)?.navigationElement as? Call)?.let(CallDefinitionClause::enclosingModularMacroCall)

/**
 * A name [element] a declaring call writes, how it presents, and why it may not be a name Elixir defines, [uncertain],
 * `null` where it is.
 */
data class WrittenName(val element: PsiElement, val presentation: Presentation, val uncertain: Uncertain?)

/** Where completion asks what is visible. */
sealed class CompletionPosition {
    /** The element completion runs at. */
    abstract val element: PsiElement

    /** The element that names the module whose functions are offered; `null` where none is named. */
    abstract val module: PsiElement?

    /** A [call], qualified or not, whose name is typed up to the caret as [prefix]; empty where none is known. */
    data class OfCall(val call: Call, val prefix: String = "") : CompletionPosition() {
        override val element: PsiElement get() = call
        override val module: PsiElement? get() = (call as? QualifiedPsi)?.qualifier()
    }

    /**
     * What the dot of `Mod.` ends in completion's copy of the file, where the dummy identifier follows it: the qualified
     * alias a bare dummy makes, or the qualified expression a dummy with a name typed before it makes.
     */
    data class AfterDot(val dotted: PsiElement) : CompletionPosition() {
        override val element: PsiElement get() = dotted
        override val module: PsiElement?
            get() = when (dotted) {
                is QualifiableAlias -> dotted.qualifier()
                is QualifiedPsi -> dotted.qualifier()
                else -> null
            }
    }

    /** The name of the qualified capture `&Mod.name/arity`, [name]. */
    data class Capture(val name: Call) : CompletionPosition() {
        override val element: PsiElement get() = name
        override val module: PsiElement? get() = (name as? QualifiedPsi)?.qualifier()
    }

    /** An [element] that is not a call, such as a sigil's `~` or an operator's left operand: what its env sees. */
    data class At(override val element: PsiElement) : CompletionPosition() {
        override val module: PsiElement? get() = null
    }

    /**
     * The name of a component's tag, written at [element] in its template's Elixir and typed up to the caret as [prefix]:
     * a local one, or, after [alias] as the tag writes it, one of the module that names.
     */
    data class Component(override val element: PsiElement, val alias: String?, val prefix: String = "") : CompletionPosition() {
        override val module: PsiElement? get() = null
    }

    /**
     * The name of the `def`, `defp`, `defmacro` or `defmacrop` [call] being written: the module's own definitions of
     * that form, and the callbacks of its `@behaviour`s a clause written in it may define.
     */
    data class DefinitionHead(val call: Call) : CompletionPosition() {
        override val element: PsiElement get() = call
        override val module: PsiElement? get() = null
    }

    /** The function [atom] of an MFA, whose module [module] names. */
    data class Mfa(val atom: ElixirAtom, override val module: PsiElement) : CompletionPosition() {
        override val element: PsiElement get() = atom
    }

    /**
     * An entry of a list of `name: arity`, [element] its key's pair or its name alone: what an `import` of the
     * module [module] names brings in, or, where that is `null`, every definition of the module or `quote` the list is in.
     */
    data class ListEntry(override val element: PsiElement, override val module: PsiElement?) : CompletionPosition()
}

/**
 * A [candidate] at a use, the PSI [element] that declares it, [via], the `import` and `use` calls and then the
 * `defdelegate` calls it was reached through, the [head] that declares it, and for a delegation target the head of the
 * delegation the use reached it through, [delegatedThrough], as that delegation's own [head] is, why it may not be
 * what Elixir reaches, [uncertain], `null` where it is, and the arities of it the `import` it was reached through
 * brings in, [imported], where its source records them; `null` where it records none, and the `import` calls in [via]
 * say, the doc Elixir keeps for it, [recordedDoc], where an expansion defined it and recorded one, and, where a macro's
 * output injected it, each head Elixir stored for a clause of it at [element], [stored].
 */
data class Found(
    val candidate: Candidate,
    val element: PsiElement,
    val via: List<Call>,
    val head: Head,
    val delegatedThrough: Head?,
    val uncertain: Uncertain? = null,
    val imported: Set<Int>? = null,
    val recordedDoc: RecordedDoc? = null,
    val stored: List<StoredHead> = emptyList(),
) {
    val certain: Boolean get() = uncertain == null

    /**
     * The definition a find is one of: its [identity] in the [module] that declares it, else, where its identity is not
     * known, the find [alone], which groups with no other.
     */
    data class Definition(val identity: NameArity?, val module: String?, val alone: Found?)
}

/**
 * The doc Elixir keeps for a function an expansion defined, as `Module.compile_doc` took it from the `@doc` pending
 * where the definition was compiled.
 */
sealed interface RecordedDoc {
    /** A doc written as [markdown]. */
    data class Text(val markdown: String) : RecordedDoc

    /** `@doc false`. */
    data object Hidden : RecordedDoc

    /** No doc for a function an `@impl` marks a callback, which hides it. */
    data object HiddenByImpl : RecordedDoc

    /**
     * No doc for a function whose name starts with an underscore, which hides it. [implFalse] is whether an `@impl false`
     * says it implements no callback.
     */
    data class HiddenByName(val implFalse: Boolean) : RecordedDoc
}

/** The [head] Elixir stored for a clause a macro's output injected, and the call that injected it, as [Head.placedBy] is. */
data class StoredHead(val head: ElixirAst.Call, val placedBy: Call?)

/**
 * One head of a definition: the PSI [written] that writes it, the [module] that declares it, as the source that found
 * it knows it, the call [placedBy] that places it in [module], and its [name] and [arity]. [written] is a clause's or a
 * delegation's head, one of a list of `defdelegate` heads, the call of a form that writes no head, or a compiled
 * definition; it is `null` where nothing written declares the head, as where debug info places it at the macro clause
 * that injected it. [placedBy] is the clause itself where it is written in [module]'s own body, else the call in
 * [module]'s file whose output injected it; it is `null` for a compiled definition, or where no such call is found.
 * [storedArity] is the parameters of the head Elixir stored for one a macro's output injected, each default counted.
 * [namedBy] is the atom of [placedBy]'s arguments that gives it its name, as in `pipeline :browser`, for Go To, which
 * opens it; `null` where [placedBy] is itself what writes the head, as an EEx function's call is.
 */
data class Head(
    val written: PsiElement?,
    val module: String?,
    val placedBy: Call?,
    val name: String,
    val arity: ArityKnowledge,
    val storedArity: Int? = null,
    val namedBy: ElixirAtom? = null,
) {
    /**
     * Whether nothing written is its head, as where a macro's output places it: its element is the macro's clause, the
     * call that injected it, or a clause written with its name unquoted. It may still be [namedBy] an atom.
     */
    val placed: Boolean get() = written == null
}

/** The modular holding the call that places [element] in its module, [placedBy] being its [Head.placedBy]. */
@RequiresReadLock
fun placedIn(placedBy: Call?, element: PsiElement): Call? =
    (if (element is Call) placingCall(placedBy, element) else placedBy)?.let(::modularPlacedIn)

/**
 * The call that places [definition] in its module, [placedBy] being its [Head.placedBy]: the `use` for what a `use`
 * injects, else [definition] itself. A module that quoted code writes holds what its own body writes, wherever the call
 * that injects the code is.
 */
@RequiresReadLock
internal fun placingCall(placedBy: Call?, definition: Call): Call {
    if (placedBy == null || placedBy === definition) return definition
    val written = CallDefinitionClause.enclosingModularMacroCall(definition)

    return if (written != null && !QuoteMacro.`is`(written) && QuoteMacro.encloses(written)) definition else placedBy
}

/**
 * The modular whose code [placedBy]'s output is: the one it is written in, or itself where it is a module's own call,
 * which injects what the module's `@before_compile` callbacks write.
 */
@RequiresReadLock
internal fun modularPlacedIn(placedBy: Call): Call? =
    placedBy.takeIf { Stub.isModular(it) } ?: CallDefinitionClause.enclosingModularMacroCall(placedBy)

/**
 * What tells the copy of its module that [element], a definition found under [head], is in from the others: the
 * modular that the call placing it is written in, which may inject the whole module, else its file.
 */
@RequiresReadLock
internal fun moduleCopyOf(element: PsiElement, head: Head?): PsiElement? =
    (head?.placedBy ?: element as? Call)?.let(::modularPlacedIn) ?: element.containingFile

/** The [moduleCopyOf] [this]. */
@RequiresReadLock
internal fun Found.moduleCopy(): PsiElement? = moduleCopyOf(element, head)

/** Whether one module declares [this] and [other], in one copy of it. */
@RequiresReadLock
internal fun Found.inCopyOf(other: Found): Boolean =
    declaringModuleName() == other.declaringModuleName() && moduleCopy() == other.moduleCopy()

/**
 * A use's [found], and why their holding nothing Elixir reaches may not prove the use reaches nothing, [absence],
 * `null` where it does.
 */
data class Answer(val found: List<Found>, val absence: Uncertain?)

/** The name of the module that declares [this], so two copies of one module are one. */
fun Found.declaringModuleName(): String? = head.module

/**
 * Where a clause is defined in its module, as Elixir defines the module's clauses in order: [offset] in the module's
 * file, of the clause or of the call that injects it, then [within], the head's offset in its own file, which orders
 * the heads one call writes or injects.
 */
data class ClauseOrder(val offset: Int, val within: Int) : Comparable<ClauseOrder> {
    override fun compareTo(other: ClauseOrder): Int = compareValuesBy(this, other, ClauseOrder::offset, ClauseOrder::within)

    companion object {
        /** A clause whose [head] is written in its own module. */
        fun at(head: PsiElement): ClauseOrder = ClauseOrder(head.textOffset, head.textOffset)
    }
}

/**
 * Where [this]'s clause is defined in the module that declares it: at [placedBy], the call that places its head there, then
 * at its head, or at its element where nothing writes the head. `null` where no call places it.
 */
@RequiresReadLock
fun Found.clauseOrder(placedBy: Call? = head.placedBy): ClauseOrder? = placedBy?.let {
    // `@before_compile` callbacks run once the module's body has.
    val offset = if (it !== element && Stub.isModular(it)) it.textRange.endOffset else it.textOffset

    ClauseOrder(offset, (head.written ?: element).textOffset)
}

/** The `.beam` whose decompiled mirror [this] is written in; `null` for a declaration written in source, or compiled. */
internal fun Declaration.mirroredIn(): VirtualFile? =
    (declared as? Declared.Source)?.origin?.file?.takeIf { it.fileType is BeamFileType }

/** The `.beam` that defines [this], read from it or from its decompiled mirror; `null` for a declaration written in source. */
internal fun Declaration.compiledIn(): VirtualFile? =
    (declared as? Declared.Compiled)?.origin?.file ?: mirroredIn()

/** The function [this] is one definition of, as Elixir keys it: its head's [Head.identity]. */
@RequiresReadLock
fun Found.identity(): NameArity? = head.identity(candidate.declaration, element)

/**
 * The function [this], a head of [declaration] found at [element], is one definition of, as Elixir keys it:
 * [Declaration.identity], unless the head written for it declares a larger full arity, as a head with defaults does
 * where its find is one of the arities they add, or a call of it may have any number of arguments, as one of the special
 * form `for` may. One a macro's output injected is at its [Head.storedArity]. A head written in a `.beam`'s decompiled
 * mirror is its [keyedIdentity], where it has one. A placed head is read from [element] where that is a clause whose
 * name is unquoted ([nameUnquotedHead]); another placed head, or a compiled find, keeps [Declaration.identity].
 */
@RequiresReadLock
fun Head.identity(declaration: Declaration, element: PsiElement): NameArity? {
    val identity = declaration.identity()
    val declared = declaration.declared as? Declared.Source ?: return identity
    val full = storedArity ?: run {
        val written = written ?: nameUnquotedHead(element) ?: return identity
        if (declaration.mirroredIn() != null) declaration.keyedIdentity()?.let { return it }
        // Only these forms write a head of their own; another's written element is the call of its form.
        if (declared.form != Form.CLAUSE && declared.form != Form.DELEGATION) return identity
        fullArity(written) ?: return identity
    }

    return if (identity == null || full > identity.arity) NameArity(declaration.name, full) else identity
}

/**
 * The function [this] is one definition of, as Elixir keys it: [Declaration.identity], read as compiled where [this] is
 * written in a `.beam`'s decompiled mirror, which writes each arity a default generates as a head of its own.
 */
internal fun Declaration.keyedIdentity(): NameArity? {
    val identity = identity() ?: return null

    return mirroredIn()?.let { CompiledIdentity.of(it, identity.name, identity.arity) } ?: identity
}

/** The full arity [head], a written head, declares, each default counted; `null` where its arity is not known. */
@RequiresReadLock
internal fun fullArity(head: PsiElement): Int? =
    CallDefinitionHead.nameArityInterval(head, ResolveState.initial())?.arityInterval?.maximum

/**
 * The head of [element] where it is a `def`-family clause whose name is unquoted, as a macro's `quote` or an unquote
 * fragment writes it; `null` for any other. A name unquoted from an atom is known, not computed: the decompiler writes
 * so a compiled macro's name that is no identifier, and that clause, where debug info places a head its quote writes,
 * is the macro's own.
 */
@RequiresReadLock
internal fun nameUnquotedHead(element: PsiElement): PsiElement? {
    val clause = (element as? Call)?.takeIf { CallDefinitionClause.`is`(it) } ?: return null
    val head = CallDefinitionClause.head(clause) ?: return null

    return head.takeIf {
        (CallDefinitionHead.strip(it) as? Call)?.let(Unquote::`is`) == true &&
            CallDefinitionClause.nameArityInterval(clause, ResolveState.initial()) == null
    }
}

/** The definition [this] is one of, as Elixir keys it: its [identity] in the module that declares it, else [this] alone. */
@RequiresReadLock
fun Found.definition(): Found.Definition =
    identity().let { identity -> Found.Definition(identity, declaringModuleName(), takeIf { identity == null }) }

/**
 * Those of [found] a macro only placed whose definition another of [found] writes a head of, in the same copy of its
 * module, which stands for them.
 */
@RequiresReadLock
internal fun placedBesideWritten(found: List<Found>): Set<Found> {
    val (placed, written) = found.partition { it.head.placed }
    if (placed.isEmpty() || written.isEmpty()) return emptySet()
    val byDefinition = written.groupBy { it.definition() }

    return placed.filterTo(HashSet()) { byDefinition[it.definition()].orEmpty().any(it::inCopyOf) }
}

/**
 * What completion offers as [lookupName] at a position. [name] and [declaration] are `null` exactly when the name has
 * no atom value. [importedArities] are the arities of [declaration]'s closed interval that the `import` it was reached
 * through brings in, `null` when no `import` reached it, that `import` brings in every arity of the interval, or the
 * interval is not closed; [declaration]'s arity stays the whole interval. [head] is the head that declares it, where the
 * source gives one. [uncertain] is why it may not be what Elixir defines, `null` where it is: the walk marks nothing.
 * [indexOnly] is set where only the name index gives the name, from a module other than the use's own; where it is
 * [IndexOnly.SEVERAL_MODULES], [declaration] and [element] are one of those modules'. [stored] are the heads Elixir
 * stored for it, as [Found.stored]'s are.
 */
data class Visible(
    val lookupName: String,
    val name: String?,
    val declaration: Declaration?,
    val element: PsiElement,
    val importedArities: Set<Int>?,
    val head: Head? = null,
    val uncertain: Uncertain? = null,
    val indexOnly: IndexOnly? = null,
    val stored: List<StoredHead> = emptyList(),
)

/** How many modules, other than the use's own, define a name that only the name index gives. */
enum class IndexOnly { ONE_MODULE, SEVERAL_MODULES }

/** A use of a callable. */
sealed class Use {
    /** The arities it may name. */
    abstract val arity: ArityInterval

    /** A call, used at [arity]: a capture's name is used at the capture's arity. */
    sealed class OfCall : Use() {
        abstract val entrance: Call
        abstract val kind: Kind

        /** How the use calls: Elixir requires a module differently for a call and a capture. */
        enum class Kind { CALL, CAPTURE }
    }

    /** A use that names [name], an atom value. */
    @ConsistentCopyVisibility
    data class Named internal constructor(
        override val entrance: Call,
        val name: String,
        override val arity: ArityInterval,
        override val kind: Kind,
    ) : OfCall()

    /** A qualified `unquote`, which names no declaration but can reach any in the qualifier's module. */
    @ConsistentCopyVisibility
    data class AnyName internal constructor(
        override val entrance: Call,
        override val arity: ArityInterval,
        override val kind: Kind,
    ) : OfCall()

    /** A `@spec` [head], which names only what its own [modular] declares. */
    @ConsistentCopyVisibility
    data class Specified internal constructor(
        val head: Call,
        val modular: Call,
        val name: String,
        override val arity: ArityInterval,
    ) : Use()

    /**
     * An MFA [atom] naming [name] in the modules [module] names, from outside them. Elixir checks only a literal arity.
     */
    @ConsistentCopyVisibility
    data class Remote internal constructor(
        val atom: ElixirAtom,
        val module: PsiElement,
        val name: String,
        override val arity: ArityInterval
    ) : Use()

    /**
     * A HEEx component [tag] named [name], used as a call of one argument written at [place] in its template's Elixir: a
     * local call, or a remote one of the module [alias], as written in the tag, names.
     */
    @ConsistentCopyVisibility
    data class Tag internal constructor(
        val tag: XmlTag,
        val place: PsiElement,
        val alias: String?,
        val name: String,
    ) : Use() {
        override val arity: ArityInterval get() = ArityInterval.exactly(1)
    }

    /**
     * A link in [context] to [name], an atom value, used as a call of [count] arguments from [entrance]: the module the
     * link names, or the one it is written in. [module] is that module's index name where the asker knows it, as
     * [Head.module] is: a `defmodule` in a `quote` is a module for each one that injects it. [entrance] is `null` where
     * nothing declares [module] by its name, as where a macro names it. [applied] is whether the function is applied at run
     * time, as Phoenix applies a route's action and LiveView a hook.
     */
    @ConsistentCopyVisibility
    data class Link internal constructor(
        val context: PsiElement,
        val entrance: PsiElement?,
        val name: String,
        val count: Int,
        val module: String?,
        val applied: Boolean = false,
    ) : Use() {
        override val arity: ArityInterval get() = ArityInterval.exactly(count)
    }

    companion object {
        /** What Phoenix applies a route's action to: the `conn` and its params. */
        private const val ACTION_ARITY = 2

        /** The use of the component a HEEx [tag], written at [place], names: [name], after [alias] where it writes one. */
        @RequiresReadLock
        fun tag(tag: XmlTag, place: PsiElement, alias: String?, name: String): Tag = Tag(tag, place, alias, name)

        /**
         * The use of the function a link in [context] names, from [entrance], the one named [module] where that is
         * known.
         */
        @RequiresReadLock
        fun link(context: PsiElement, entrance: PsiElement?, name: String, arity: Int, module: String? = null): Link =
            Link(context, entrance, name, arity, module)

        /**
         * `null` when [call] names nothing, as when its name has no atom value, or is the name `@` reads, the `x` of
         * `@x`, which Elixir compiles as no call. `first..last//step` is one call of `..//`, as Elixir parses it.
         */
        @RequiresReadLock
        fun of(call: Call): OfCall? {
            if (call.isModuleAttributeNameElement()) return null

            val arity = if (call is Ternary && call.isRangeStep()) ArityInterval.exactly(MacroKey.STEP_RANGE.arity) else Unquote.arity(call)

            return of(call, arity, OfCall.Kind.CALL)
        }

        /** The use of a capture's [name], `f` or `Mod.f` in `&f/2` or `&Mod.f/2`, at the capture's [arity]. */
        @RequiresReadLock
        fun capture(name: Call, arity: Int): OfCall? = of(name, ArityInterval.exactly(arity), OfCall.Kind.CAPTURE)

        /** The use of the function a `@spec` [head] specifies, `f(t)` in `@spec f(t) :: t`. */
        @RequiresReadLock
        fun specification(head: Call, moduleAttribute: AtUnqualifiedNoParenthesesCall<*>): Specified? {
            ThreadingAssertions.assertReadAccess()

            val modular = CallDefinitionClause.enclosingModularMacroCall(moduleAttribute) ?: return null
            val (name, arity) = CallDefinitionSpecification.typeNameArity(head) ?: return null

            return Specified(head, modular, name, ArityInterval.exactly(arity))
        }

        /** The use of the function an MFA [atom] names, `:f` in `{M, :f, 1}` or `apply(M, :f, [a])`. */
        @RequiresReadLock
        fun mfa(atom: ElixirAtom): Remote? {
            ThreadingAssertions.assertReadAccess()

            val context = atom.mfaReferenceDecision().context ?: return null
            val name = quotedAtomValue(atom) ?: return null

            return Remote(atom, context.moduleElement, name, context.arity)
        }

        /**
         * The uses [atom] writes, read from [feature]'s source: an MFA's, else a link to each function a macro calls by
         * its name, then to each that Phoenix applies as the action of a controller's route. A `live` route's action names
         * no function.
         */
        @RequiresReadLock
        fun atom(atom: ElixirAtom, feature: Feature): List<Use> =
            mfa(atom)?.let { listOf(it) }
                ?: (links(atom, feature, applied = false, CandidateSource::calledByName) + actions(atom, feature))

        /** A link to each function Phoenix applies as the action [atom] is of a controller's route. */
        @RequiresReadLock
        private fun actions(atom: ElixirAtom, feature: Feature): List<Link> {
            if (!runsInModuleBody(atom)) return emptyList()

            return sourceFor(feature).routeArguments(atom).filterNot(RouteArgument::live).mapNotNull { (module, action) ->
                action?.let {
                    Link(atom, declarations(atom, module).firstOrNull(), it, ACTION_ARITY, ElixirModule.indexName(module), applied = true)
                }
            }
        }

        /**
         * A link to each function a macro captures beside [atom], read from [feature]'s source: [atom] is an argument of
         * it, not a use.
         */
        @RequiresReadLock
        fun besideAtom(atom: ElixirAtom, feature: Feature): List<Link> =
            links(atom, feature, applied = true, CandidateSource::capturedBeside)

        /**
         * A link to each of the [functions] the expansion ties [atom] to. A module written twice is linked once, as a link
         * reaches each copy: at the one around [atom], which alone reaches its private functions.
         */
        @RequiresReadLock
        private fun links(
            atom: ElixirAtom,
            feature: Feature,
            applied: Boolean,
            functions: CandidateSource.(ElixirAtom) -> List<NamedFunction>,
        ): List<Link> {
            val call = PsiTreeUtil.getParentOfType(atom, Call::class.java)?.takeIf { runsInModuleBody(atom) } ?: return emptyList()

            return sourceFor(feature).functions(atom).map { (module, name, arity) ->
                val modules = declarations(atom, module)
                val around = UseSymbols.linkModule(call)

                Link(call, modules.firstOrNull { it == around } ?: modules.firstOrNull(), name, arity, ElixirModule.indexName(module), applied)
            }
        }

        /** Where [module], an atom, is declared, as seen from [atom]. */
        @RequiresReadLock
        private fun declarations(atom: ElixirAtom, module: String): List<PsiElement> =
            ModuleReference.declarations(atom, ModuleReference.moduleName(module)).mapNotNull { it.element }

        private fun of(call: Call, arity: ArityInterval, kind: OfCall.Kind): OfCall? {
            ThreadingAssertions.assertReadAccess()

            val functionName = call.functionName() ?: return null

            return if (call is Qualified && Unquote.isQualified(call, functionName)) {
                AnyName(call, arity, kind)
            } else {
                functionNameAtomValue(call)?.let { Named(call, it, arity, kind) }
            }
        }
    }
}
