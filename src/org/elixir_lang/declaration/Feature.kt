package org.elixir_lang.declaration

import com.intellij.openapi.application.ApplicationManager
import org.elixir_lang.expander.ExpanderSource
import org.elixir_lang.psi.scope.call_definition_clause.LegacyWalkSource
import org.elixir_lang.settings.ElixirExperimentalSettings

/** A feature that a [CandidateSource] answers. */
enum class Feature {
    SYMBOL_REFERENCES,
    DOCUMENTATION,
    PARAMETER_INFO,
    HIGHLIGHTING,
    REFERENCES_INSPECTION,

    /** Which `import ... only:` keys name nothing the module lets the `import` import. */
    IMPORT_INSPECTION,
    COMPLETION,
    FIND_USAGES_AND_RENAME,
    STRUCTURE_VIEW,

    /**
     * The pairing of a `defimpl` and its protocol, both ways: the `defimpl`s that implement a protocol, and the protocol a
     * `defimpl` implements.
     */
    IMPLEMENTATIONS,

    /** Which calls ExUnit registers tests at, for the run gutter and the test check. */
    EX_UNIT_TESTS,

    /** The behaviours whose callbacks a definition implements ([CandidateSource.behaviours]). */
    BEHAVIOURS,

    /** The value a module attribute's read shows, where it is no literal ([CandidateSource.attributeValue]). */
    INLAY_HINTS;

    /** Whether the feature's rule takes a definition that may not be Elixir's; one that states no rule takes none. */
    val takesUncertain: Boolean
        get() = when (this) {
            // A place to go, a colour, a documentation entry, a parameter hint or a name to write is a suggestion, so one is
            // worth more than none.
            SYMBOL_REFERENCES,
            IMPLEMENTATIONS,
            HIGHLIGHTING,
            DOCUMENTATION,
            PARAMETER_INFO,
            COMPLETION -> true
            REFERENCES_INSPECTION,
            IMPORT_INSPECTION,
            FIND_USAGES_AND_RENAME,
            STRUCTURE_VIEW,
            EX_UNIT_TESTS,
            BEHAVIOURS,
            INLAY_HINTS -> false
        }

    /** Where the feature reads a definition ([CandidateSource.located]). */
    val readsLocation: Location
        get() = when (this) {
            SYMBOL_REFERENCES,
            DOCUMENTATION -> Location.DECOMPILED
            IMPLEMENTATIONS,
            PARAMETER_INFO,
            HIGHLIGHTING,
            REFERENCES_INSPECTION,
            IMPORT_INSPECTION,
            COMPLETION,
            FIND_USAGES_AND_RENAME,
            STRUCTURE_VIEW,
            EX_UNIT_TESTS,
            BEHAVIOURS,
            INLAY_HINTS -> Location.NONE
        }
}

/** How far a definition is read where it is written. */
enum class Location {
    /** Not at all: it is read as the source gives it. */
    NONE,

    /** In source, a library's attached source included; a `.beam`'s with none stays the compiled definition. */
    SOURCE,

    /** In source or, for a `.beam`'s with none, at the clauses its decompiled text writes. */
    DECOMPILED
}

/** Set to [EXPANDER] only by the test harness, to put [ExpanderSource] behind every feature. */
internal const val SOURCE_PROPERTY = "org.elixir_lang.declaration.source"

internal const val EXPANDER = "expander"

/** Whether the test harness has put [ExpanderSource] behind every feature. */
internal fun expanderSwitchOn(): Boolean = System.getProperty(SOURCE_PROPERTY) == EXPANDER

/** Whether the Experimental setting that lets the plugin run the expander is on; the one reader of it. Off with no application. */
internal fun expanderFlagOn(): Boolean =
    ApplicationManager.getApplication()?.let { ElixirExperimentalSettings.instance.state.enableExpander } ?: false

/** Whether the expander may run: the harness's switch or the Experimental setting. */
internal fun expanderPathOn(): Boolean = expanderSwitchOn() || expanderFlagOn()

/** The source that answers [feature]. */
fun sourceFor(feature: Feature): CandidateSource =
    if (expanderSwitchOn()) {
        expanderFor(feature)
    } else {
        when (feature) {
            Feature.SYMBOL_REFERENCES,
            Feature.HIGHLIGHTING,
            Feature.DOCUMENTATION,
            Feature.PARAMETER_INFO,
            Feature.REFERENCES_INSPECTION,
            Feature.IMPORT_INSPECTION,
            Feature.IMPLEMENTATIONS,
            Feature.EX_UNIT_TESTS,
            Feature.BEHAVIOURS,
            Feature.COMPLETION,
            Feature.INLAY_HINTS -> if (expanderFlagOn()) expanderFor(feature) else LegacyWalkSource
            Feature.FIND_USAGES_AND_RENAME,
            Feature.STRUCTURE_VIEW -> LegacyWalkSource
        }
    }

/**
 * The expander's value that answers [feature]: navigation reads another module, and a `.beam`'s mirror, only where they
 * are held, so a gesture on the EDT runs no expansion of them; every other feature reads the computing value.
 */
private fun expanderFor(feature: Feature): CandidateSource =
    if (feature == Feature.SYMBOL_REFERENCES) ExpanderSource.Navigation else ExpanderSource
