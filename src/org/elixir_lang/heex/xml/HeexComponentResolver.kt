package org.elixir_lang.heex.xml

import com.intellij.psi.PsiElement
import com.intellij.psi.ResolveState
import com.intellij.psi.util.CachedValueProvider
import com.intellij.psi.util.CachedValuesManager
import com.intellij.psi.xml.XmlTag
import com.intellij.psi.xml.XmlTokenType
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.ElixirLanguage
import org.elixir_lang.declaration.Declared
import org.elixir_lang.declaration.Feature
import org.elixir_lang.declaration.Found
import org.elixir_lang.declaration.Resolved
import org.elixir_lang.declaration.Use
import org.elixir_lang.expander.ProjectModules
import org.elixir_lang.heex.isInHeex
import org.elixir_lang.language_level.ElixirLanguageLevelResolver.languageLevelFor
import org.elixir_lang.lowering.identifierAtomName
import org.elixir_lang.psi.CallDefinitionClause
import org.elixir_lang.psi.ElixirFile
import org.elixir_lang.psi.call.Call
import org.elixir_lang.model.psi.function.FunctionSymbol
import org.elixir_lang.reference.resolver.Module as ModuleResolver

/**
 * Resolves a `<.button>` / `<MyAppWeb.CoreComponents.button>` component tag to the `def`/`defp` it names, as a call of
 * one argument written where the tag is ([Use.Tag]) is resolved.
 */
object HeexComponentResolver {
    /** Go To Declaration target: the def's name identifier, like a regular Elixir call site. */
    fun resolveDeclaration(tag: XmlTag): PsiElement? = resolveCall(tag)?.let(::declarationTarget)

    /**
     * The resolved `def`/`defp` clause, for Find Usages, Rename and Quick Docs. The module the expander names for a
     * template file may change with no PSI change, so it is kept until [ProjectModules.heldAnswers] moves.
     */
    fun resolveCall(tag: XmlTag): Call? =
        CachedValuesManager.getCachedValue(tag) {
            CachedValueProvider.Result.create(use(tag)?.let(::target)?.let(::source), ProjectModules.getInstance(tag.project).heldAnswers)
        }

    /** The [FunctionSymbol]s of the resolved clause - one per arity a clause with defaults declares. */
    fun resolveFunctionSymbols(tag: XmlTag): List<FunctionSymbol> =
        resolveCall(tag)?.takeIf(CallDefinitionClause::`is`)?.let(FunctionSymbol::fromClause).orEmpty()

    /** The tag of a template whose name [leaf] writes, at either of its ends. */
    @RequiresReadLock
    fun tagNamedBy(leaf: PsiElement): XmlTag? =
        (leaf.parent as? XmlTag)?.takeIf { leaf.node.elementType == XmlTokenType.XML_NAME && it.isInHeex() }

    /** The modules [aliasChain], the remote component tag [tag]'s, names, `MyApp.Badge` of `<MyApp.Badge.show>`. */
    @RequiresReadLock
    fun resolveModules(tag: XmlTag, aliasChain: String): List<PsiElement> =
        place(tag)
            ?.let { ModuleResolver.resolve(it, aliasChain, false) }
            .orEmpty()
            .filter { it.isValidResult }
            .mapNotNull { it.element }

    /** The module's arity-1 call definitions, local-component candidates for tag-name completion. */
    @RequiresReadLock
    fun localComponentDefinitions(tag: XmlTag): List<Call> {
        val module = (place(tag)?.containingFile as? ElixirFile)?.viewModular() as? Call ?: return emptyList()

        return CallDefinitionClause.modularChildCalls(module)
            .filter { CallDefinitionClause.capabilities(it)?.runtimeFunction == true }
            .filter { call -> arity1(call) }
    }

    private fun arity1(call: Call): Boolean =
        CallDefinitionClause.nameArityInterval(call, ResolveState.initial())?.arityInterval?.let { 1 in it } == true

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
        val component = ComponentTagName.parse(tag.name) ?: return null
        val place = place(tag) ?: return null
        val name = { written: String -> identifierAtomName(written) { languageLevelFor(place) } }

        return when (component) {
            is ComponentTagName.Local -> Use.tag(tag, place, null, name(component.functionName))
            is ComponentTagName.Remote -> Use.tag(tag, place, component.aliasChain, name(component.functionName))
            is ComponentTagName.Slot -> null
        }
    }

    /** What [use] resolves to, as a call of one argument at the same place does. */
    private fun target(use: Use.Tag): Found? {
        val projection = Resolved.projection(use, false, feature = Feature.HEEX_COMPONENTS)
        val target = Resolved.target(Resolved.results(projection)) ?: return null

        return projection.first { it.element == target }
    }

    /** The call that declares [found], which a compiled definition is not. */
    private fun source(found: Found): Call? =
        when (found.candidate.declaration.declared) {
            is Declared.Source -> found.element as Call
            is Declared.Compiled -> null
        }

    private fun declarationTarget(element: PsiElement): PsiElement =
        (element as? Call)
            ?.takeIf { CallDefinitionClause.capabilities(it)?.runtimeFunction == true }
            ?.let { CallDefinitionClause.nameIdentifier(it) }
            ?: element
}
