package org.elixir_lang.model.psi.module

import com.intellij.lang.html.HTMLLanguage
import com.intellij.model.Pointer
import com.intellij.openapi.application.ReadAction
import com.intellij.openapi.util.TextRange
import com.intellij.openapi.util.ThrowableComputable
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.refactoring.rename.api.ModifiableRenameUsage
import com.intellij.refactoring.rename.api.PsiModifiableRenameUsage
import com.intellij.refactoring.rename.api.RenameConflict
import com.intellij.usages.impl.rules.UsageType
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.ElixirLanguage
import org.elixir_lang.code.InspectAtom
import org.elixir_lang.expander.AliasStore
import org.elixir_lang.expander.LexicalAliases
import org.elixir_lang.expander.aliasStore
import org.elixir_lang.expander.implicitAlias
import org.elixir_lang.heex.xml.HeexComponentResolver
import org.elixir_lang.language_level.ElixirLanguageLevelResolver
import org.elixir_lang.model.psi.alias.AliasSymbol
import org.elixir_lang.model.psi.route.isRoutedElsewhere
import org.elixir_lang.model.psi.route.routePrefix
import org.elixir_lang.psi.Alias
import org.elixir_lang.psi.Module
import org.elixir_lang.psi.QualifiableAlias
import org.elixir_lang.psi.call.Call
import org.elixir_lang.psi.impl.call.CanonicallyNamedImpl
import org.elixir_lang.psi.impl.enclosingMultipleAliases
import org.elixir_lang.psi.impl.isOutermostQualifiableAlias
import org.elixir_lang.Module as ModuleName

/**
 * A [usage] that a rename of the module [target] writes, as [textByName] makes it of the new name, or the new name itself: of
 * [module], [target]'s or one [modules] has, which is renamed too where it [moves]. It warns where the text it writes would
 * name another module, and where another name would then name the renamed one.
 */
@Suppress("UnstableApiUsage")
internal class ModuleRenameUsage(
    private val usage: PsiModifiableRenameUsage,
    private val target: Pointer<out ModuleSymbol>,
    private val textByName: ((String) -> String)?,
    private val modules: RenamedModules,
    private val module: String = modules.renamed,
    private val moves: Boolean = true,
) : PsiModifiableRenameUsage {
    override val file: PsiFile get() = usage.file
    override val range: TextRange get() = usage.range
    override val declaration: Boolean get() = usage.declaration
    override val usageType: UsageType? get() = usage.usageType
    override val fileUpdater: ModifiableRenameUsage.FileUpdater get() = usage.fileUpdater

    override fun createPointer(): Pointer<out PsiModifiableRenameUsage> {
        val target = this.target
        val textByName = this.textByName
        val modules = this.modules
        val module = this.module
        val moves = this.moves
        return Pointer.delegatingPointer(usage.createPointer()) {
            ModuleRenameUsage(it, target, textByName, modules, module, moves)
        }
    }

    /** The preview's tooltip asks with no read action held. */
    override fun conflicts(newName: String): List<RenameConflict> =
        ReadAction.computeBlocking(ThrowableComputable<List<String>, RuntimeException> { descriptions(newName) })
            .map(RenameConflict::fromText)

    @RequiresReadLock
    private fun descriptions(newName: String): List<String> {
        val symbol = target.dereference() ?: return emptyList()
        val name = nameAt(file, range) ?: return emptyList()
        val rename = LexicalAliases.Rename(modules.renamed, symbol.renamed(newName) ?: return emptyList(), modules.moving)
        val misnamed = misnamed(name, textByName?.invoke(newName) ?: newName, rename)

        return listOfNotNull(misnamed) + if (module == rename.old && moves) takenOver(name, rename) else emptyList()
    }

    /** What is wrong where [name], written as [written], would not name the module it is of. */
    @RequiresReadLock
    private fun misnamed(name: Name, written: String, rename: LexicalAliases.Rename): String? {
        val named = when (name) {
            is Name.Code -> if (name.element.isReadThroughAliases()) LexicalAliases.namedAfter(rename, name.element, written) else return null
            is Name.Tag -> LexicalAliases.namedInTagAfter(rename, name.place, written)
        }

        val alias = (name as? Name.Code)?.element as? QualifiableAlias
        val prefix = if (alias == null) "" else routePrefix(alias) ?: return null
        val meant = if (moves) rename.moved(module) else prefixed(prefix, module)
        val reached = named.module?.let { prefixed(prefix, it) }

        return when {
            reached == null || reached == meant -> null
            named.boundBy != null -> "`$written` names ${shown(reached)} here, through `${shown(named.boundBy)}`"
            named.known -> "`$written` doesn't name ${shown(meant)} here"
            else -> null
        }
    }

    /**
     * The names of the file the rename leaves, one for each text, that name another module once the form [name] is the
     * module of binds the renamed module's new name.
     */
    @RequiresReadLock
    private fun takenOver(name: Name, rename: LexicalAliases.Rename): List<String> {
        val alias = (name as? Name.Code)?.element ?: return emptyList()
        val level = ElixirLanguageLevelResolver.languageLevelFor(alias)
        // a call that stores no alias takes no name over, and the search below reads the whole file for each usage
        val form = (Alias.positionIn(alias) { true } as? Alias.Position.InFirstArgument)?.call
            ?.takeIf { aliasStore(it, level) != AliasStore.NONE } ?: return emptyList()
        val heads = listOfNotNull(implicitAlias(rename.new.full, level), rename.new.alias)

        return PsiTreeUtil.collectElementsOfType(alias.containingFile, QualifiableAlias::class.java)
            .asSequence()
            .filter { it.isOutermostQualifiableAlias() && "Elixir.${chainNodes(it).last().text}" in heads }
            .filter { AliasSymbol.declaredBy(it) == null && it.isReadThroughAliases() && modules.written(it) == null }
            .mapNotNull { other ->
                val today = LexicalAliases.named(other)?.module ?: return@mapNotNull null
                val stays = RenamedModules.concerns(rename.old, today) && isRoutedElsewhere(other, ModuleName.indexName(today))
                if (today == rename.old && !stays) return@mapNotNull null

                val written = writtenName(other)
                val named = LexicalAliases.namedAfter(rename, other, written).takeIf { it.boundBy === form }

                named?.module?.takeIf { it != if (stays) today else rename.after(today) }
                    ?.let { "`$written` below would name ${shown(prefixed(routePrefix(other).orEmpty(), it))}" }
            }
            .distinct()
            .toList()
    }

    /** A module's name, in code or as a component tag at [Tag.place] writes it. */
    private sealed interface Name {
        class Code(val element: PsiElement) : Name
        class Tag(val place: PsiElement) : Name
    }

    private companion object {
        /** The name at [range] of [host], which an injected fragment may write. */
        @RequiresReadLock
        fun nameAt(host: PsiFile, range: TextRange): Name? {
            val (code, place) = codeAt(host, range) ?: return null
            val name = code.viewProvider.findElementAt(place.startOffset, ElixirLanguage)?.let(::moduleNameAt)

            return name?.let(Name::Code)
                ?: code.viewProvider.findElementAt(place.startOffset, HTMLLanguage.INSTANCE)
                    ?.let(HeexComponentResolver::tagNamedBy)
                    ?.let(HeexComponentResolver::place)
                    ?.let(Name::Tag)
        }

        /**
         * Whether the aliases in scope apply to the name [this]: a member of a group is read under the group's base, and a
         * nested `defmodule` nests the name it is given.
         */
        @RequiresReadLock
        fun PsiElement.isReadThroughAliases(): Boolean {
            if (enclosingMultipleAliases() != null) return false
            val call = PsiTreeUtil.getParentOfType(this, Call::class.java)
                ?.takeIf(Module::isDeclaration)
                ?: return true

            return ModuleSymbol.moduleNameElement(call) !== this || CanonicallyNamedImpl.nestingIdentity(call) == null
        }

        /** [module], an atom, once Phoenix has put a [routePrefix] in front of it. */
        fun prefixed(prefix: String, module: String): String =
            if (prefix.isEmpty()) {
                module
            } else {
                ModuleName.atom(ModuleName.concat(prefix.removeSuffix("."), ModuleName.indexName(module))) ?: module
            }

        /** [module], an atom, as Elixir writes it. */
        fun shown(module: String): String = InspectAtom.literal(module)

        /** [form] as it is written, or a `defmodule` or `defprotocol` without its body. */
        @RequiresReadLock
        fun shown(form: Call): String =
            if (Module.isDeclaration(form)) {
                "${form.functionName()} ${Alias.firstArgument(form)?.text}"
            } else {
                form.text
            }
    }
}
