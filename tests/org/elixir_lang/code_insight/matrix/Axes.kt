package org.elixir_lang.code_insight.matrix

/**
 * Where a definition lives, and so which decompiler clause source (if any) the plugin reads it through.
 *
 * [guardOnly] marks a backing that asks no behavioural question because it runs code another backing already
 * covers. It keeps a fixture so the reason can be pinned by a guard, and contributes no cells.
 */
enum class Backing(
    val id: String,
    val compiled: Boolean,
    val hasBodies: Boolean,
    val keepsEveryClause: Boolean,
    val guardOnly: Boolean = false,
) {
    SRC("src", compiled = false, hasBodies = true, keepsEveryClause = true),
    EX_DBGI("ex_dbgi", compiled = true, hasBodies = true, keepsEveryClause = true),
    EX_DOCS("ex_docs", compiled = true, hasBodies = false, keepsEveryClause = false),
    EX_GEN("ex_gen", compiled = true, hasBodies = false, keepsEveryClause = false),
    ERL_ABST("erl_abst", compiled = true, hasBodies = true, keepsEveryClause = true),

    /**
     * Stripped of its Docs chunk, nothing says the beam is Erlang, so the plugin falls back to the Elixir
     * decompiler and answers exactly as [EX_GEN] does - measured over 1,090 comparable cells with no
     * disagreement, which the code explains rather than coincidence.
     */
    ERL_GEN("erl_gen", compiled = true, hasBodies = false, keepsEveryClause = false, guardOnly = true),

    /** An Erlang beam with its Docs chunk embedded, as OTP 27 and later write it. */
    ERL_DOCS("erl_docs", compiled = true, hasBodies = true, keepsEveryClause = true),

    /** An Erlang beam whose Docs chunk is `<app>/doc/chunks/<module>.chunk` beside `ebin`, as OTP 24 to 26 ship it. */
    ERL_EXT_DOCS("erl_ext_docs", compiled = true, hasBodies = true, keepsEveryClause = true);

    companion object {
        fun of(scenario: Scenario): Backing = entries.single { it.id == scenario.backing }
    }
}

/**
 * A user-facing feature, named as it appears first in each cell's name. A group asks them in this order, so the
 * features that edit the project come after the ones that only read it, and Rename, the widest of those, last.
 */
enum class Feature(val testName: String, val edits: Boolean = false) {
    GO_TO_DECLARATION("goToDeclaration"),
    FIND_USAGES("findUsages"),
    HIGHLIGHT_USAGES_IN_FILE("highlightUsagesInFile"),
    LABEL("label"),
    DESCRIPTION("description"),
    QUICK_DOCUMENTATION("quickDocumentation"),
    DOCUMENTATION_LINK("documentationLink"),
    QUICK_DOCUMENTATION_NAME_START("quickDocumentationAtNameStart"),
    DOCUMENTATION_LINK_NAME_START("documentationLinkAtNameStart"),
    UNAVAILABLE_NOTICE("unavailableNotice"),
    PARAMETER_INFO("parameterInfo"),
    CTRL_CLICK("ctrlClick"),
    HIGHLIGHTING("highlighting"),
    DIAGNOSTIC("diagnostic"),
    STRUCTURE_VIEW("structureView"),
    BREADCRUMBS("breadcrumbs"),
    SHOW_USED("showUsed"),
    COMPLETION_OFFERED("completionOffered", edits = true),
    COMPLETION_INSERTED("completionInserted", edits = true),
    RENAME("rename", edits = true),
    INCOMPLETE_RESOLUTION("incompleteResolution"),
    GO_TO_RELATED("goToRelated"),
    COMPLETION_AT_QUOTE("completionAtQuote"),
    COMPLETION_OFFERED_BARE_CAPTURE("completionOfferedBareCapture", edits = true),
    COMPLETION_INSERTED_BARE_CAPTURE("completionInsertedBareCapture", edits = true),
    COMPLETION_OFFERED_OTHER_ARITY("completionOfferedOtherArity", edits = true),
}

/**
 * The one phrase the "this source cannot tell you" notice must carry, so a developer reading `_` where they
 * expected a parameter name learns that the dependency was shipped stripped rather than that the IDE is broken -
 * and knows to look for a build of it that was not.
 *
 * Matched case-insensitively as a substring: the sentence around it is the implementation's to write, and this is
 * the only part of it the matrix holds to, so improving the wording does not redden every cell.
 */
const val UNAVAILABLE_PHRASE = "compiled without debug info"

/**
 * What the editor complains of at a call, as a category rather than a sentence.
 *
 * The distinction is the whole point: a developer who typed an arity that does not exist has asked a question the
 * editor can answer - *these are the arities there are* - while one who named a function that does not exist has
 * not. Collapsing both into "does not resolve to anything" answers neither, and is what the compiler itself
 * refuses to do, naming `snoc/2` in its own message.
 */
enum class Complaint { ARITY_MISMATCH, UNRESOLVED, UNRESOLVED_MODULE }

/**
 * The plugin's current wordings, in the one place a better wording has to be changed: improving a message is an
 * edit here and reddens nothing. A description this does not recognise is reported as itself, so a new message is
 * a named failure rather than a silent absence.
 */
fun complaintOf(description: String): String =
    when {
        // Alone, or followed by the suggestions: `Does not resolve to anything. Did you mean: snoc/2, snoc/3?`
        description.startsWith("Does not resolve to anything") -> Complaint.UNRESOLVED.name
        // Alone, or followed by the arities: `Only resolves to invalid results; defined as snoc/2`
        description.startsWith("Only resolves to invalid results") -> Complaint.ARITY_MISMATCH.name
        // `Will not compile: snoc is not defined for 1 argument; defined as snoc/2`
        description.startsWith("Will not compile: ") && "; defined as " in description -> Complaint.ARITY_MISMATCH.name
        // An `import ... only:` key that names nothing importable, in the compiler's own words.
        description.startsWith("cannot import ") -> Complaint.UNRESOLVED.name
        description.startsWith("Module '") -> Complaint.UNRESOLVED_MODULE.name
        else -> description
    }

/** A `name/arity`, or a `name/arity+` for an arity with no upper bound, as a message writes one. */
private val NAME_ARITY = Regex("""[\p{L}\p{N}_\p{Mn}\p{Mc}]+[?!]?/\d+\+?""")

/** One entry of the compiler's `Did you mean:` list, which it writes as `    * name/arity` on a line of its own. */
private val SUGGESTION = Regex("""^\s*\* (\S+/\d+)\s*$""", RegexOption.MULTILINE)

/**
 * The `name/arity`s the compiler suggests in [message], sorted: empty where it suggests nothing, as for an
 * unqualified call, which it reports as `undefined function` with no list.
 */
fun suggestionsOf(message: String): List<String> =
    SUGGESTION.findAll(message).map { it.groupValues[1] }.distinct().sorted().toList()

/** The `name/arity`s [description] names, sorted; like [complaintOf], the one place a wording is read. */
fun namedArities(description: String): List<String> =
    NAME_ARITY.findAll(description).map { it.value }.distinct().sorted().toList()

/**
 * The atoms beside a function's module that do not name it: one built at run time, and the key of another call
 * nested in `apply`'s argument.
 */
private val NOT_FUNCTION_ATOMS = setOf("apply_interpolated", "mfa_interpolated", "apply_nested", "apply_nested_quoted")

/** The Erlang modules Elixir completes a written `:error` to, as `IEx.Autocomplete` lists them. */
private val MODULES_COMPLETING_ERROR = listOf("error_handler", "error_logger", "error_logger_file_h", "error_logger_tty_h")

/** The sites that name the function with an atom: `apply`'s argument and an MFA tuple's middle element. */
private val ATOM_NAMED =
    setOf("apply", "apply_quoted", "apply_module_quoted", "mfa_quoted", "mfa_module_quoted", "apply_1", "mfa_1") + NOT_FUNCTION_ATOMS

/** The sites whose line writes a quoted atom, as the module or the name. */
private val QUOTED_ATOM_ARGUMENT =
    setOf("apply_quoted", "apply_module_quoted", "mfa_quoted", "mfa_module_quoted", "apply_nested_quoted", "apply_interpolated", "mfa_interpolated")

/** The sites with no argument list of their own: a capture, `apply`'s atom and a non-call. */
/** `x_exception` writes each place once for each name it declares, as `exception_apply` and `message_apply`; the shape is what follows. */
private fun unprefixed(scenario: Scenario, id: String): String =
    if (scenario.world == "x_exception") id.removePrefix("exception_").removePrefix("message_") else id

private val NO_ARGUMENT_LIST = setOf("capture", "capture_local", "capture_quoted", "capture_macro_module", "capture_macro_module_call", "variable", "atom", "keyword", "capture_1") + ATOM_NAMED

/** The site written without an argument list, which is a different shape in the parser. */
const val NO_ARGUMENTS = "no_arguments"

/**
 * Whether [id] names a site written without an argument list.
 *
 * Matched as a suffix, not for equality: a world names such a site after what it calls, so `x_arity_absent` has both
 * `no_arguments` and `undeclared_no_arguments`. Comparing against the bare name missed the second, and the cells that
 * should have been not-applicable instead asked Parameter Info at a caret that had nowhere to go.
 */
fun writtenWithoutArguments(id: String): Boolean = id == NO_ARGUMENTS || id.endsWith("_$NO_ARGUMENTS")

/**
 * The world putting `w3`'s lookalikes beside arities nothing defines, so the compiler's "Did you mean" has both a
 * wrong arity and a similar name to choose from. Only its rejected calls ask anything `w3` does not.
 */
const val LOOKALIKE_ABSENT = "x_lookalike_absent"

/**
 * The world whose sites are quoted atoms with interpolation. The plugin resolves each by matching a pattern against
 * every indexed name, so only Go To Declaration from the atoms asks anything.
 */
const val INTERPOLATED_ATOM = "x_interpolated_atom"

/**
 * The world whose sites are an ordinary `embed_text/2` called with the atom of a module. It is not an embed, so only
 * Go To Declaration from the atom asks anything: it must land on the module.
 */
const val LOOKALIKE_MODULE_ATOM = "x_lookalike_module_atom"

/** The form whose subject is a module attribute: `@name value` writes it and `@name` reads it. */
const val ATTRIBUTE_FORM = "attribute"

/** The form whose subject is a variable bound in a function body and read in a nested clause. */
const val VARIABLE_FORM = "variable"

/** The form whose subject is a protocol's or behaviour's function, its implementations and their calls. */
const val IMPL_FORM = "impl"

/** The form whose sites are names typed inside a literal. */
const val LITERAL_FORM = "literal"

/** Whether [id] is the name in a `@spec`, which `generate.exs` marks `spec_<arity>`. */
fun specName(id: String): Boolean = id.startsWith("spec_")

/** Whether [id] is the key of an `import`'s `only:`/`except:` list, which `generate.exs` marks `<owner>_key`. */
fun importKey(id: String): Boolean = id.endsWith("_key")

/** Whether [id] is the key of an `import` written in a `@moduledoc` or `@doc` code sample, which `generate.exs` marks `import_doc_sample_*_key`. */
fun importDocSample(id: String): Boolean = id.startsWith("import_doc_sample_")

/** The sites that are not calls of a definition at all. */
private val NOT_CALLS = setOf("variable", "atom", "keyword")

/** Forms whose calls a compiler expands away. */
val MACRO_FORMS = setOf("defmacro", "defmacrop", "defguard", "defguardp")

/** Where the caret is: on a clause head of the main module, or on a site the oracle marked. */
sealed interface Place {
    val id: String

    data class Head(val name: String, val arity: Int, val clause: Int) : Place {
        override val id: String get() = "declaration($name/$arity#$clause)"
    }

    data class Marked(override val id: String) : Place

    /** The name of [module] in its `defmodule`: the caret whose documentation is the module's own `@moduledoc`. */
    data class ModuleName(val module: String) : Place {
        override val id: String get() = "moduleName($module)"
    }
}

/** The world whose second module declares the subject's name too, and whose caller calls that module's. */
const val OTHER_MODULE = "x_other_module"

/** The call of the second module's function in [OTHER_MODULE]. */
const val OTHER_QUALIFIED = "other_qualified"

/** The worlds a documentation link is asked in: the plain one, and the one with a second module to write it from. */
val DOCUMENTATION_LINK_WORLDS = setOf("w1", OTHER_MODULE)

/** The call inside the declaring module; the only site not in the caller. */
const val LOCAL = "local"

/**
 * A call a private form's module makes only so the compiler does not call an arity unused, marked `uses_<n>`. It is a
 * use like any other, which Find Usages and rename must reach, but asks nothing [LOCAL] does not.
 */
fun privateUse(id: String): Boolean = id.startsWith("uses_")

/** A cell asking [feature] at [place]; a completionInserted cell with a [name] completes that name instead of the site's. */
data class Cell(val scenario: Scenario, val feature: Feature, val place: Place, val name: String? = null) {
    val testName: String
        get() = "${feature.testName}[${scenario.backing},${scenario.form},${scenario.world},${place.id}${name?.let { if (feature == Feature.DESCRIPTION) ",$it" else ",->$it" }.orEmpty()}]"
}

sealed interface Applicability {
    data object Applicable : Applicability
    data class NotApplicable(val reason: String) : Applicability
}

/** The features asked again with the caret on the name's first character, keyed to the one whose check they run. */
val AT_NAME_START = mapOf(
    Feature.QUICK_DOCUMENTATION_NAME_START to Feature.QUICK_DOCUMENTATION,
    Feature.DOCUMENTATION_LINK_NAME_START to Feature.DOCUMENTATION_LINK,
)

/** Which cells ask a question the scenario can answer. */
object Crossing {
    fun applicability(scenario: Scenario, feature: Feature, place: Place): Applicability {
        val backing = Backing.of(scenario)
        if (feature == Feature.QUICK_DOCUMENTATION_NAME_START && place is Place.ModuleName) {
            return applicability(scenario, Feature.DOCUMENTATION_LINK, place)
        }
        AT_NAME_START[feature]?.let { base ->
            return if (followsWhitespace(scenario, place)) {
                applicability(scenario, base, place)
            } else {
                Applicability.NotApplicable("asked only where the name follows whitespace, so the offset before it names nothing else")
            }
        }

        return when {
            feature == Feature.COMPLETION_OFFERED_BARE_CAPTURE || feature == Feature.COMPLETION_INSERTED_BARE_CAPTURE ->
                if (place !is Place.Marked || unprefixed(scenario, place.id) != "capture_local") {
                    Applicability.NotApplicable("asked only where a local capture can be written without its arity")
                } else {
                    val withArity =
                        if (feature == Feature.COMPLETION_OFFERED_BARE_CAPTURE) Feature.COMPLETION_OFFERED else Feature.COMPLETION_INSERTED
                    applicability(scenario, withArity, place)
                }
            feature == Feature.COMPLETION_OFFERED_OTHER_ARITY ->
                if (place !is Place.Marked || unprefixed(scenario, place.id) !in setOf("capture", "capture_local", "capture_quoted")) {
                    Applicability.NotApplicable("asked only where a capture is written with an arity")
                } else {
                    applicability(scenario, Feature.COMPLETION_OFFERED, place)
                }
            scenario.form == "eex_function_from_computed_name" && place is Place.Head && !backing.compiled ->
                Applicability.NotApplicable("a computed name is written nowhere in the source, so the caret falls on the call that computes it, not on a name")
            feature == Feature.DOCUMENTATION_LINK -> documentationLinkApplicability(scenario, place)
            place is Place.ModuleName -> Applicability.NotApplicable("a module's name is a place only a documentation link is followed from")
            feature == Feature.HIGHLIGHT_USAGES_IN_FILE -> applicability(scenario, Feature.FIND_USAGES, place)
            scenario.attribute -> attributeApplicability(scenario, feature, place)
            scenario.variable -> variableApplicability(scenario, feature, place)
            scenario.impl -> implApplicability(scenario, feature, place)
            scenario.literal -> {
                val site = scenario.sites.single { it.id == place.id }
                val asked = when {
                    site.targets != null -> listOf(Feature.GO_TO_DECLARATION)
                    site.documented != null -> listOf(Feature.QUICK_DOCUMENTATION)
                    site.silent -> listOf(Feature.DIAGNOSTIC)
                site.refused -> listOf(Feature.FIND_USAGES, Feature.RENAME)
                    site.completions != null && site.completions.values.all { it.isEmpty() } -> listOf(Feature.COMPLETION_OFFERED)
                    site.completions != null -> listOf(Feature.COMPLETION_OFFERED, Feature.COMPLETION_INSERTED)
                    else -> listOf(Feature.COMPLETION_OFFERED)
                }
                if (feature in asked) Applicability.Applicable
                else Applicability.NotApplicable("a literal world site asks one thing of its text")
            }
            place is Place.Marked && namesModule(scenario, place) && feature != Feature.QUICK_DOCUMENTATION ->
                Applicability.NotApplicable("a moduledoc world asks only what Quick Documentation shows of the module")
            feature == Feature.COMPLETION_AT_QUOTE && !(place is Place.Marked && unprefixed(scenario, place.id) in QUOTED_ATOM_ARGUMENT) ->
                Applicability.NotApplicable("asked only where an argument is written as a quoted atom")
            feature == Feature.GO_TO_RELATED && !(place is Place.Head && backing in setOf(Backing.EX_DBGI, Backing.EX_DOCS, Backing.EX_GEN)) ->
                Applicability.NotApplicable("Go To Related goes from an Elixir source declaration to its compiled module's decompiled definition, so it asks only where both exist")
            feature == Feature.GO_TO_RELATED && scenario.injected ->
                Applicability.NotApplicable("an injected definition is written in the `__using__` quote, whose compiled module does not define it")
            feature == Feature.SHOW_USED && !(place is Place.Head && scenario.injected && !backing.compiled) ->
                Applicability.NotApplicable("Show Used lists, in a using module's source, the definitions its `use` injects, so it asks only at an injected declaration")
            feature == Feature.INCOMPLETE_RESOLUTION && !(place is Place.Marked && rejectedByName(scenario, place)) ->
                Applicability.NotApplicable("asked only where the compiler rejected the name itself, which no amount of typing makes valid")
            place is Place.Marked && privateUse(place.id) ->
                Applicability.NotApplicable("a call made only to keep an arity used; it is a use to find and rename, but asks nothing `local` does not")
            scenario.world == LOOKALIKE_ABSENT && !rejected(scenario, place) ->
                Applicability.NotApplicable("$LOOKALIKE_ABSENT asks only where the compiler rejected a call; everywhere else it is w3's question again")
            (scenario.world == INTERPOLATED_ATOM || scenario.world == LOOKALIKE_MODULE_ATOM) &&
                !(feature == Feature.GO_TO_DECLARATION && place is Place.Marked && scenario.sites.any { it.id == place.id && it.targets != null }) ->
                Applicability.NotApplicable("${scenario.world} asks only where Go To Declaration from an atom lands")
            place is Place.Marked && place.id == LOCAL && !backing.hasBodies ->
                Applicability.NotApplicable("the ${backing.id} mirror has no bodies, so no local call")
            place is Place.Marked && place.id == LOCAL && !hasLocalCall(scenario) ->
                Applicability.NotApplicable("a compiled body holds the macro's expansion, not a call to it")
            place is Place.Head && place.clause > 0 && !backing.keepsEveryClause ->
                Applicability.NotApplicable("the ${backing.id} mirror keeps only the first clause")
            feature == Feature.DESCRIPTION && place is Place.Marked && scenario.sites.single { it.id == place.id }.binding == null ->
                Applicability.NotApplicable("nothing resolves there, so there is no target to describe; that nothing does is asked by goToDeclaration")
            feature == Feature.GO_TO_DECLARATION && place is Place.Head ->
                Applicability.NotApplicable("Ctrl+Click on a declaration is Show Usages, asked separately")
            feature == Feature.CTRL_CLICK && place !is Place.Head ->
                Applicability.NotApplicable("a call's Ctrl+Click is Go To Declaration, asked separately")
            feature == Feature.PARAMETER_INFO && place is Place.Marked && unprefixed(scenario, place.id).let { it in ATOM_NAMED || it in NO_ARGUMENT_LIST } ->
                Applicability.NotApplicable("${place.id} is written where nothing calls the function, so there is no argument list to show hints for")
            feature == Feature.PARAMETER_INFO && (place is Place.Head || place.id in NO_ARGUMENT_LIST) ->
                Applicability.NotApplicable("${place.id} has no argument list to show hints for")
            feature == Feature.PARAMETER_INFO && writtenWithoutArguments(place.id) ->
                Applicability.NotApplicable("a call written without an argument list has nowhere to put a hint")
            feature == Feature.DIAGNOSTIC && place is Place.Head ->
                Applicability.NotApplicable("a diagnostic answers a call; what a declaration's own text is marked with is the declaring file's business")
            place is Place.Marked && importKey(place.id) &&
                feature in setOf(Feature.HIGHLIGHTING, Feature.PARAMETER_INFO, Feature.COMPLETION_OFFERED, Feature.COMPLETION_INSERTED) ->
                Applicability.NotApplicable("an `only:`/`except:` key names a function by name and arity; it is not a call")
            place is Place.Marked && importDocSample(place.id) &&
                feature !in setOf(Feature.GO_TO_DECLARATION, Feature.FIND_USAGES, Feature.DIAGNOSTIC, Feature.RENAME) ->
                Applicability.NotApplicable("a documentation sample is text the compiler never reads; only whether the IDE reads it as code is asked")
            place is Place.Marked && specName(place.id) &&
                feature in setOf(Feature.HIGHLIGHTING, Feature.PARAMETER_INFO, Feature.COMPLETION_OFFERED, Feature.COMPLETION_INSERTED) ->
                Applicability.NotApplicable("a `@spec` names a function in a type; it is not a call")
            feature == Feature.COMPLETION_INSERTED && place.id in NOT_FUNCTION_ATOMS ->
                Applicability.NotApplicable("${place.id} names no function, so no function's name is inserted there; that none is offered is asked by completionOffered")
            feature == Feature.COMPLETION_INSERTED && place is Place.Marked && undeclared(scenario, place) ->
                Applicability.NotApplicable("no module declares that name, so there is nothing completion could insert; that it offers nothing is asked by completionOffered")
            feature == Feature.COMPLETION_INSERTED && place is Place.Marked && importsNothing(scenario, place) ->
                Applicability.NotApplicable("the caller's directives bring no function in, so there is nothing completion could insert; that it offers nothing is asked by completionOffered")
            feature == Feature.COMPLETION_INSERTED && place is Place.Marked && invisible(scenario, place) ->
                Applicability.NotApplicable("no definition of that name is callable from the call, so there is nothing completion could insert; that it offers nothing is asked by completionOffered")
            feature == Feature.HIGHLIGHTING && place.id in ATOM_NAMED ->
                Applicability.NotApplicable("a function named by an atom is highlighted as an atom")
            (feature == Feature.STRUCTURE_VIEW || feature == Feature.BREADCRUMBS) && place !is Place.Head ->
                Applicability.NotApplicable("structure view and breadcrumbs describe declarations")
            feature == Feature.STRUCTURE_VIEW && place is Place.Head && place.clause > 0 ->
                Applicability.NotApplicable("a definition has one structure view entry, asked at its first clause")
            (feature == Feature.COMPLETION_OFFERED || feature == Feature.COMPLETION_INSERTED) && place is Place.Head ->
                Applicability.NotApplicable("nothing is typed at a declaration's name")
            (feature == Feature.COMPLETION_OFFERED || feature == Feature.COMPLETION_INSERTED) && place.id in NOT_CALLS ->
                Applicability.NotApplicable("${place.id} does not name a definition, so no definition's name is typed there")
            (feature == Feature.COMPLETION_OFFERED || feature == Feature.COMPLETION_INSERTED) && place.id == LOCAL && backing.compiled ->
                Applicability.NotApplicable("the ${backing.id} mirror is read-only")
            feature == Feature.RENAME && place.id in NOT_CALLS ->
                Applicability.NotApplicable("${place.id} is not a use of the function")
            else -> Applicability.Applicable
        }
    }

    /**
     * A link to the subject function, followed from the documentation of a declaration of its own module and, where a
     * second module declares the same name, from the documentation of a call of that module's: the link is
     * navigation, so it opens the declaration it names whatever the visibility and wherever it is written.
     */
    private fun documentationLinkApplicability(scenario: Scenario, place: Place): Applicability =
        when {
            scenario.attribute || scenario.variable || scenario.impl || scenario.literal ->
                Applicability.NotApplicable("a link names a function, and the subject is not one")
            scenario.world !in DOCUMENTATION_LINK_WORLDS ->
                Applicability.NotApplicable("a documentation link is asked of $DOCUMENTATION_LINK_WORLDS only, where the one definition is the subject")
            place is Place.ModuleName && scenario.backing == "erl_abst" && scenario.form == "def" ->
                Applicability.NotApplicable("a decompiled Erlang module has no documentation to hold a link")
            place is Place.ModuleName -> Applicability.Applicable
            place is Place.Head && place.clause == 0 -> Applicability.Applicable
            scenario.world == OTHER_MODULE && place is Place.Marked && place.id == OTHER_QUALIFIED -> Applicability.Applicable
            else -> Applicability.NotApplicable("a link is followed from a definition's own documentation, or from the other module's call")
        }

    /**
     * A module attribute is asked what the compiler's `Kernel.@/1` answers: which writes a read's value came from, which
     * reads and writes share its name in the module, what is set where it is read, and whether a read is undefined.
     */
    private fun attributeApplicability(scenario: Scenario, feature: Feature, place: Place): Applicability {
        val site = scenario.sites.single { it.id == place.id }
        val attribute = site.attribute!!

        return when {
            feature !in ATTRIBUTE_FEATURES ->
                Applicability.NotApplicable("a module attribute has no function's heads, docs or arguments, and the compiler says nothing else about one")
            (feature == Feature.COMPLETION_OFFERED || feature == Feature.COMPLETION_INSERTED) && attribute.write ->
                Applicability.NotApplicable("a write names the attribute it sets; completion is asked where a read is typed")
            feature == Feature.COMPLETION_INSERTED && site.name !in attribute.visible.orEmpty() ->
                Applicability.NotApplicable("nothing sets the attribute before the read, so there is nothing completion could insert; that it offers nothing is asked by completionOffered")
            feature == Feature.DIAGNOSTIC && site.diagnostic == null ->
                Applicability.NotApplicable("asked only where the compiler reports the read as undefined")
            else -> Applicability.Applicable
        }
    }

    /** A variable is asked which binding each read is of, which reads share that binding and, where its world asks, rename. */
    private fun variableApplicability(scenario: Scenario, feature: Feature, place: Place): Applicability {
        val site = scenario.sites.single { it.id == place.id }

        return when {
            feature == Feature.RENAME && !site.variable!!.rename ->
                Applicability.NotApplicable("this variable world does not ask rename")
            feature != Feature.GO_TO_DECLARATION && feature != Feature.FIND_USAGES && feature != Feature.RENAME ->
                Applicability.NotApplicable("a variable is asked only which binding a read is of, which reads share it, and rename")
            feature == Feature.GO_TO_DECLARATION && site.variable!!.binding ->
                Applicability.NotApplicable("Ctrl+Click on a binding is Show Usages, asked as findUsages")
            else -> Applicability.Applicable
        }
    }

    /** An implementation is asked where a call lands, which calls share its family and, from any name of it, rename. */
    private fun implApplicability(scenario: Scenario, feature: Feature, place: Place): Applicability {
        val site = scenario.sites.single { it.id == place.id }

        return when {
            feature == Feature.COMPLETION_OFFERED && site.impl!!.offeredNames != null -> Applicability.Applicable
            scenario.world == "impl_overridable" ->
                if (site.impl!!.role == "call" && (feature == Feature.GO_TO_DECLARATION || feature == Feature.PARAMETER_INFO)) Applicability.Applicable
                else Applicability.NotApplicable("an overridden arity is asked only where a call lands and the signature it shows")
            scenario.world == "impl_visibility" ->
                if (site.impl!!.role == "call" && feature == Feature.QUICK_DOCUMENTATION) Applicability.Applicable
                else Applicability.NotApplicable("an arity of mixed visibility is asked only where Quick Documentation at a call lists the arities")
            scenario.world == "impl_kernel_reimport" ->
                if (feature == Feature.GO_TO_DECLARATION || feature == Feature.COMPLETION_OFFERED) Applicability.Applicable
                else Applicability.NotApplicable("a Kernel name the caller's import drops is asked where it lands and whether it is offered")
            scenario.world == "impl_quote_alias" ->
                if (feature == Feature.DIAGNOSTIC && site.impl!!.role == "call") Applicability.Applicable
                else Applicability.NotApplicable("a qualifier rooted in `__MODULE__` is asked only that nothing is said of its call")
            scenario.world == "impl_module_quote" -> when {
                site.impl!!.role != "call" && feature != Feature.FIND_USAGES && feature != Feature.RENAME ->
                    Applicability.NotApplicable("a name is asked where a call lands, the calls of its family, rename, and that nothing is said of a call")
                site.impl.family.startsWith("unbound.") && feature != Feature.GO_TO_DECLARATION ->
                    Applicability.NotApplicable("a call the compiler never sees binds to nothing, so only where it lands is asked")
                feature in setOf(Feature.GO_TO_DECLARATION, Feature.FIND_USAGES, Feature.RENAME) ->
                    if (feature == Feature.GO_TO_DECLARATION && site.impl.role != "call") Applicability.NotApplicable("Ctrl+Click on a declaration is Show Usages, asked as findUsages")
                    else Applicability.Applicable
                feature == Feature.DIAGNOSTIC && site.impl.role == "call" -> Applicability.Applicable
                else -> Applicability.NotApplicable("a name is asked where a call lands, the calls of its family, rename, and that nothing is said of a call")
            }
            feature != Feature.GO_TO_DECLARATION && feature != Feature.FIND_USAGES && feature != Feature.RENAME ->
                Applicability.NotApplicable("a protocol or behaviour function is asked only where a call lands, which calls share its family, and rename")
            feature == Feature.GO_TO_DECLARATION && site.impl!!.role != "call" ->
                Applicability.NotApplicable("Ctrl+Click on a declaration is Show Usages, asked as findUsages")
            else -> Applicability.Applicable
        }
    }

    private val ATTRIBUTE_FEATURES = setOf(
        Feature.GO_TO_DECLARATION,
        Feature.FIND_USAGES,
        Feature.HIGHLIGHTING,
        Feature.DIAGNOSTIC,
        Feature.COMPLETION_OFFERED,
        Feature.COMPLETION_INSERTED,
        Feature.RENAME,
    )

    /**
     * Whether the scenario's declaring file holds a call of its own definition at all.
     *
     * Two ways it does not: a mirror decompiled without bodies has nowhere to put one, and a compiled macro's body
     * holds the expansion rather than a call to the macro. The [LOCAL] place and the expected usages of a definition
     * both turn on this, so it is asked in one place - they were separate predicates that had to be kept in step by
     * hand.
     */
    fun hasLocalCall(scenario: Scenario): Boolean {
        val backing = Backing.of(scenario)

        return backing.hasBodies && !(backing.compiled && scenario.form in MACRO_FORMS)
    }

    private fun namesModule(scenario: Scenario, place: Place.Marked): Boolean =
        scenario.sites.firstOrNull { it.id == place.id }?.binding?.namesModule == true

    /** A call the compiler rejected, which is where it says what it thinks was meant. */
    private fun rejected(scenario: Scenario, place: Place): Boolean =
        place is Place.Marked && scenario.sites.firstOrNull { it.id == place.id }?.diagnostic != null

    /**
     * A call the compiler rejected for its name rather than its arity: a name nothing declares, or one the call cannot
     * see at any arity - private from outside, or not brought in by the caller's directives.
     */
    private fun rejectedByName(scenario: Scenario, place: Place.Marked): Boolean =
        rejected(scenario, place) && (undeclared(scenario, place) || importsNothing(scenario, place))

    /** A bare call under directives that bring nothing of the declaring module in: a `require`, or a transitive import. */
    private fun importsNothing(scenario: Scenario, place: Place.Marked): Boolean =
        scenario.sites.firstOrNull { it.id == place.id }?.visible?.isEmpty() == true

    /** A site whose name is declared, but not callable from it: private from outside, or left out by the caller's directives. */
    private fun invisible(scenario: Scenario, place: Place.Marked): Boolean {
        val site = scenario.sites.firstOrNull { it.id == place.id } ?: return false

        return scenario.module(site.binding?.module ?: scenario.main.module).definitions
            .none { it.name == site.name && site.sees(it) }
    }

    /** A compiled module's places are in its mirror, where each name follows `def `, `defmodule ` or a line's indent. */
    private fun followsWhitespace(scenario: Scenario, place: Place): Boolean =
        when (place) {
            is Place.ModuleName -> true
            is Place.Head -> scenario.main.compiled ||
                scenario.main.declarations.filter { it.name == place.name && it.arity == place.arity }.getOrNull(place.clause)
                    ?.let { whitespaceBefore(it.file ?: scenario.main.source, it.line, it.column) } == true
            is Place.Marked -> (place.id == LOCAL && scenario.main.compiled) ||
                scenario.sites.single { it.id == place.id }.let { whitespaceBefore(it.file, it.line, it.column) }
        }

    private fun whitespaceBefore(file: String, line: Int, column: Int): Boolean =
        Fixtures.file(file).useLines { it.elementAt(line - 1) }.getOrNull(column - 2)?.isWhitespace() ?: true

    /** An atom at [site] that no call takes as a function name, so completing it offers no function. */
    fun namesNoFunction(site: Site): Boolean = site.id in NOT_FUNCTION_ATOMS

    /** What a user types at [site] to complete toward its name: three letters past the scenario's own prefix. */
    fun prefix(scenario: Scenario, site: Site): String =
        // One letter in the impl world, so that the other names offered there are asked too.
        if (site.impl?.offeredNames != null) site.name.take(1)
        else site.name.take(if (scenario.attribute) 3 else "${scenario.backing}_${scenario.form}_${scenario.world}_".length + 3)

    /**
     * The names completion should offer at [site] after its [prefix], raw: the reachable ones, less those its position
     * cannot spell, as a bare call cannot name an atom that is not an NFC identifier.
     */
    fun offered(scenario: Scenario, site: Site): List<String> {
        val prefix = prefix(scenario, site)
        site.impl?.offeredNames?.let { offered -> return offered.filter { it.startsWith(prefix) }.sorted() }
        site.attribute?.let { attribute -> return attribute.visible.orEmpty().filter { it.startsWith(prefix) }.distinct().sorted() }
        if (namesNoFunction(site)) return emptyList()
        if (site.id == "lookalike_qualified_atom") return MODULES_COMPLETING_ERROR
        val position = written(site).position

        return scenario.module(site.binding?.module ?: scenario.main.module).definitions
            .filter(site::sees)
            .map { it.name }
            .filter { it.startsWith(prefix) && Spelling.of(it, position) != null }
            .distinct()
            .sorted()
    }

    /** A site naming a function no module in the scenario declares at any arity - the control for "no such name". */
    private fun undeclared(scenario: Scenario, place: Place.Marked): Boolean {
        val site = scenario.sites.firstOrNull { it.id == place.id } ?: return false

        return scenario.modules.none { module -> module.definitions.any { it.name == site.name } }
    }

    /** The names of the modules a documentation link is followed from in [scenario]: each one's own documentation. */
    private fun moduleNames(scenario: Scenario): List<Place> =
        if (scenario.world in DOCUMENTATION_LINK_WORLDS) scenario.modules.map { Place.ModuleName(it.module) } else emptyList()

    fun places(scenario: Scenario): List<Place> {
        val asks = scenario.asks ?: return scenario.main.definitions.flatMap { definition ->
            (0 until definition.clauses).map { Place.Head(definition.name, definition.maxArity, it) }
        } + scenario.sites.map { Place.Marked(it.id) } + moduleNames(scenario)

        return scenario.sites.filter { it.id in asks }.map { Place.Marked(it.id) }
    }
}
