package org.elixir_lang.heex.xml

import com.intellij.model.Symbol
import com.intellij.psi.PsiElement
import com.intellij.psi.xml.XmlAttribute
import com.intellij.psi.xml.XmlTag
import com.intellij.psi.xml.XmlTokenType
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.ElixirLanguage
import org.elixir_lang.declaration.ComponentAttribute
import org.elixir_lang.declaration.ComponentAttributes
import org.elixir_lang.declaration.ComponentPart
import org.elixir_lang.declaration.ComponentSlot
import org.elixir_lang.declaration.Declared
import org.elixir_lang.declaration.Feature
import org.elixir_lang.declaration.Found
import org.elixir_lang.declaration.Resolved
import org.elixir_lang.declaration.Use
import org.elixir_lang.expander.HeldAnswer
import org.elixir_lang.heex.TemplateBindings
import org.elixir_lang.heex.isInHeex
import org.elixir_lang.language_level.ElixirLanguageLevelResolver.languageLevelFor
import org.elixir_lang.lowering.identifierAtomName
import org.elixir_lang.model.psi.alias.AliasSymbol
import org.elixir_lang.model.psi.function.UseSymbols
import org.elixir_lang.model.psi.module.ModuleReference
import org.elixir_lang.psi.CallDefinitionClause
import org.elixir_lang.psi.call.Call
import java.util.Optional

/**
 * Resolves a `<.button>` / `<MyAppWeb.CoreComponents.button>` component tag to the `def`/`defp` it names, as a call of
 * one argument written where the tag is ([Use.Tag]) is resolved, for each feature by its own source and rule.
 */
object HeexComponentResolver {
    /** Go To Declaration target: the def's name identifier, like a regular Elixir call site, or where a macro placed it. */
    @RequiresReadLock
    fun resolveDeclaration(tag: XmlTag, feature: Feature): PsiElement? =
        resolve(tag, feature)?.let { found -> if (found.head.placed) found.element else source(found)?.let(::declarationTarget) }

    /** What is declared for [tag], a component's or a slot's; `null` where that isn't found, or [tag] is an HTML one. */
    @RequiresReadLock
    fun declared(tag: XmlTag, feature: Feature): ComponentAttributes? =
        when (ComponentTagName.parse(tag.name)) {
            is ComponentTagName.Component -> component(tag, feature)
            is ComponentTagName.Slot -> slot(tag, feature)?.declared
            null -> null
        }

    /** The attribute [name] is on [tag], a component's or a slot's, where one is declared. */
    @RequiresReadLock
    fun attribute(tag: XmlTag, name: String, feature: Feature): ComponentAttribute? =
        declared(tag, feature)?.attribute(name)?.takenBy(feature)

    /** The slot [tag] fills, where one is declared. */
    @RequiresReadLock
    fun slot(tag: XmlTag, feature: Feature): ComponentSlot? =
        (ComponentTagName.parse(tag.name) as? ComponentTagName.Slot)
            ?.let { name -> componentAround(tag, feature)?.slot(name.slotName)?.takenBy(feature) }

    /** The slots declared by the component [tag] is directly in; none where it is in anything else, as HEEx takes no slot there. */
    @RequiresReadLock
    fun slotsAt(tag: XmlTag, feature: Feature): List<ComponentSlot> =
        componentAround(tag, feature)?.slots.orEmpty()

    private fun componentAround(tag: XmlTag, feature: Feature): ComponentAttributes? =
        TemplateBindings.tagAround(tag)?.let { component(it, feature) }

    /** What the component [tag] names declares; `null` where that isn't found, or [tag] is no component's. */
    private fun component(tag: XmlTag, feature: Feature): ComponentAttributes? =
        resolve(tag, feature)?.let(::source)?.let(ComponentAttributes::of)

    /** The Symbols [tag] names. */
    @RequiresReadLock
    @Suppress("UnstableApiUsage")
    fun resolveSymbols(tag: XmlTag): List<Symbol> = UseSymbols.of(use(tag))

    /** The tag of a template whose name [leaf] writes, at either of its ends. */
    @RequiresReadLock
    fun tagNamedBy(leaf: PsiElement): XmlTag? =
        (leaf.parent as? XmlTag)?.takeIf { leaf.node.elementType == XmlTokenType.XML_NAME && it.isInHeex() }

    /** The slot or the attribute whose name [leaf] writes in a template's tag, where one is declared. */
    @RequiresReadLock
    fun partNamedBy(leaf: PsiElement, feature: Feature): ComponentPart? =
        when (val named = leaf.parent.takeIf { leaf.node.elementType == XmlTokenType.XML_NAME && leaf.isInHeex() }) {
            is XmlTag -> slot(named, feature)
            is XmlAttribute -> named.parent?.let { attribute(it, named.name, feature) }
            else -> null
        }

    /** The call the component's tag [leaf] writes the name of stands for. */
    @RequiresReadLock
    fun useAt(leaf: PsiElement): Use.Tag? = tagNamedBy(leaf)?.let(::use)

    /**
     * What [part] of the name of [tag] names: its function, as [resolveSymbols] gives it, else the module its alias names,
     * or, for the first segment, the `as:` that binds it.
     */
    @RequiresReadLock
    @Suppress("UnstableApiUsage")
    fun resolveSymbols(tag: XmlTag, part: ComponentTagName.Part): List<Symbol> {
        val alias = part.alias ?: return resolveSymbols(tag)
        val place = place(tag) ?: return emptyList()
        val bound = if (part.range.startOffset == 0) AliasSymbol.usedInTag(place, alias) else null

        return bound?.let(::listOf) ?: ModuleReference.resolve(place, alias)
    }

    /** Each `defmodule`, in source or a `.beam`'s mirror, of the modules [alias], as [tag] writes it, names. */
    @RequiresReadLock
    fun resolveModules(tag: XmlTag, alias: String): List<Call> =
        place(tag)
            ?.let { ModuleReference.declared(it, ModuleReference.writtenName(alias)) }
            .orEmpty()
            .mapNotNull(ModuleReference::declaration)

    /**
     * The template's Elixir where [tag] is written, whose scope its name is read in. `.originalFile` recovers the real,
     * on-disk file (with a real parent directory to search) when [tag] comes from completion's throwaway
     * dummy-identifier copy of the file; it is a no-op otherwise.
     */
    @RequiresReadLock
    fun place(tag: XmlTag): PsiElement? =
        tag.containingFile.originalFile.viewProvider.let { provider ->
            provider.findElementAt(tag.textRange.startOffset, ElixirLanguage) ?: provider.getPsi(ElixirLanguage)
        }

    /** The call [tag] stands for; none for a slot, which the `slot` macro declares, not a def/defp. */
    private fun use(tag: XmlTag): Use.Tag? {
        val component = ComponentTagName.parse(tag.name) as? ComponentTagName.Component ?: return null
        val place = place(tag) ?: return null

        return Use.tag(tag, place, component.alias, identifierAtomName(component.functionName) { languageLevelFor(place) })
    }

    /**
     * What [feature] resolves [tag] to. The module the expander names for a template file may change with no PSI change, so
     * it is a [HeldAnswer].
     */
    private fun resolve(tag: XmlTag, feature: Feature): Found? =
        TARGETS.getValue(feature).of(tag) { Optional.ofNullable(use(tag)?.let { target(it, feature) }) }?.orElse(null)

    private val TARGETS =
        Feature.entries.associateWith { HeldAnswer<Optional<Found>>("org.elixir_lang.heex.xml.HeexComponentResolver.target.$it") }

    /** What [use] resolves to for [feature], as a call of one argument at the same place does. */
    private fun target(use: Use.Tag, feature: Feature): Found? {
        val projection = Resolved.projection(use, false, feature = feature)
        val target = Resolved.target(Resolved.results(projection)) ?: return null

        return projection.first { it.element == target }
    }

    /** The call that declares [found], which a compiled definition is not. */
    private fun source(found: Found): Call? =
        when (found.candidate.declaration.declared) {
            is Declared.Source -> found.element as? Call
            is Declared.Compiled -> null
        }

    private fun declarationTarget(call: Call): PsiElement =
        call
            .takeIf { CallDefinitionClause.capabilities(it)?.runtimeFunction == true }
            ?.let { CallDefinitionClause.nameIdentifier(it) }
            ?: call
}
