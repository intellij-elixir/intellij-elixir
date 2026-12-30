package org.elixir_lang.model.psi.module

import com.intellij.find.usages.api.SearchTarget
import com.intellij.find.usages.api.UsageHandler
import com.intellij.icons.AllIcons
import com.intellij.model.Pointer
import com.intellij.openapi.util.TextRange
import com.intellij.platform.backend.navigation.NavigationRequest
import com.intellij.platform.backend.navigation.NavigationTarget
import com.intellij.platform.backend.presentation.TargetPresentation
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.search.SearchScope
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.code.InspectAtom
import org.elixir_lang.expander.AliasTable
import org.elixir_lang.expander.DefmoduleAlias
import org.elixir_lang.expander.LexicalAliases
import org.elixir_lang.expander.aliasDefmodule
import org.elixir_lang.expander.defmoduleAliasHead
import org.elixir_lang.expander.implicitAlias
import org.elixir_lang.expander.isReservedModule
import org.elixir_lang.expander.moduleOf
import org.elixir_lang.language_level.ElixirLanguageLevel
import org.elixir_lang.language_level.ElixirLanguageLevelResolver
import org.elixir_lang.model.psi.ElixirRenameTarget
import org.elixir_lang.model.psi.anchoredPlace
import org.elixir_lang.model.psi.placePointer
import org.elixir_lang.psi.Module
import org.elixir_lang.psi.QualifiableAlias
import org.elixir_lang.psi.call.Call
import org.elixir_lang.psi.call.name.Module.ELIXIR_PREFIX
import org.elixir_lang.psi.impl.call.CanonicallyNamedImpl
import org.elixir_lang.psi.impl.call.OwnIdentity
import org.elixir_lang.structure_view.element.modular.Module as ModuleElement
import java.util.*

/**
 * Symbol representing a module declaration: see [Module.isDeclaration].
 */
@Suppress("UnstableApiUsage")
class ModuleSymbol(
    override val file: PsiFile,
    override val range: TextRange,
    /** The module's [CanonicallyNamedImpl.identity], which the Symbol is equal by. */
    val moduleName: String,
    /** What the module is shown as: [CanonicallyNamedImpl.shownName]. */
    val shownName: String,
    /**
     * The name as the declaration writes it, which a rename replaces: `Inner` for `A.Inner`. A declaration written
     * as an atom with an alias spelling seeds that spelling: `A.B` for `:"Elixir.A.B"`.
     */
    override val targetName: String,
    /**
     * The module the declaration's name is nested in, as [CanonicallyNamedImpl.nestingIdentity] gives it, read where the
     * Symbol is built, as [level] is: `null` where there is none, a name with no value where that module's name is unknown
     * or it is in a `quote`.
     */
    private val enclosing: String? = declaring(file, range)?.let(CanonicallyNamedImpl::nestingIdentity),
    /**
     * The text at [range]: `Elixir.Inner` for `defmodule Elixir.Inner`. A caller holding the name's PSI passes its text,
     * which reads no document.
     */
    declarationText: String = textOf(file, range)
) : ElixirRenameTarget, NavigationTarget, SearchTarget {
    /** The level [file] is written for, read here, where read access is held: the rename validator has none. */
    private val level: ElixirLanguageLevel = ElixirLanguageLevelResolver.languageLevelFor(file)

    override val searchText: String get() = moduleName.substringAfterLast('.')

    /**
     * The text a rename writes at the declaration, [textAt]'s: non-`null` where it is written from `Elixir.` or as an
     * atom, which a rename keeps rooted. Read where the Symbol is built, as [level] is.
     */
    override val declarationTextByName: ((String) -> String)? = textAt(declarationText)

    /** What the declaration leaves out of [shownName] before [targetName]: `Outer.` for `Inner` declared in `Outer`. */
    val declaredPrefix: String
        get() = if (shownName.endsWith(targetName)) shownName.removeSuffix(targetName) else ""

    override fun newNameRefusal(newName: String): String? {
        val accepted = when {
            isAlias(targetName) -> isAlias(newName)
            targetName.startsWith(":") -> isAlias(newName) || isAtomLiteral(newName)
            else -> true
        }
        val renamed = renamed(newName)?.full

        return when {
            !accepted -> "$newName is not a module name"
            renamed != null && isReservedModule(renamed, level) -> "$newName is reserved by Elixir"
            else -> null
        }
    }

    /**
     * What the declaration defines once a rename has written [newName] there, and the alias it then adds; `null` where the
     * name of the module around it is unknown, or a name is past an atom's length.
     */
    internal fun renamed(newName: String): DefmoduleAlias? = renamed(newName, enclosing, level)

    /**
     * What gives the module's name, as [shownName] gives it today, for a new name: [renamed]'s, else the new name as
     * typed. A usage keeps it, so it holds no PSI.
     */
    internal fun shownNameByNewName(): (String) -> String {
        val module = renamedByNewName()

        return { newName -> module(newName)?.let { org.elixir_lang.Module.indexName(it.full) } ?: newName }
    }

    /**
     * What gives the name an `alias` of the module binds, for a new name, or where it binds none, the one its own nested
     * `defmodule` does; `null` where neither does. A usage keeps it, as [shownNameByNewName]'s.
     */
    internal fun aliasByNewName(): (String) -> String? {
        val module = renamedByNewName()
        val level = this.level

        return { newName -> module(newName)?.let { implicitAlias(it.full, level) ?: it.alias }?.removePrefix(ELIXIR_PREFIX) }
    }

    /** [renamed], which holds no PSI. */
    private fun renamedByNewName(): (String) -> DefmoduleAlias? {
        val enclosing = this.enclosing
        val level = this.level

        return { newName -> renamed(newName, enclosing, level) }
    }

    override fun createPointer(): Pointer<out ModuleSymbol> {
        val moduleName = this.moduleName
        val shownName = this.shownName
        val targetName = this.targetName
        val enclosing = this.enclosing
        return placePointer(file, range, anchored = { declaringModularPlace() }) { restoredFile, restoredRange ->
            restored(restoredFile, restoredRange, moduleName, shownName, targetName, enclosing)
        }
    }

    private fun declaringModularPlace(): Pointer<Pair<PsiFile, TextRange>>? {
        // Anchor to the enclosing declaring call (a stable ancestor) rather than to the
        // name-identifier element or a bare file range: an in-place (Shift+F6) rename fully replaces
        // the identifier's text, which swaps out the identifier leaf (collapsing a pointer anchored to
        // it) and collapses a plain range marker to an empty range - either way the subsequent
        // programmatic commit edits the wrong range and applies nothing. The declaring call survives
        // the identifier replacement, so its name-element range is recomputed correctly on restore.
        val modular = declaring(file, range) ?: return null

        return anchoredPlace(modular, file) { moduleNameElement(it)?.textRange }
    }

    override fun computePresentation(): TargetPresentation = presentation()

    override fun navigationRequest(): NavigationRequest? = sourceNavigationRequest()

    /** Where the module navigates to, for the plugin to call: [navigationRequest] is the platform's. */
    fun sourceNavigationRequest(): NavigationRequest? = NavigationRequest.sourceNavigationRequest(file, range)

    override val maximalSearchScope: SearchScope? get() = null

    override val usageHandler: UsageHandler
        get() = UsageHandler.createEmptyUsageHandler(shownName)

    override fun presentation(): TargetPresentation =
        TargetPresentation.builder(shownName)
            .icon(AllIcons.Nodes.Module)
            .presentation()

    override fun equals(other: Any?): Boolean =
        other is ModuleSymbol && other.moduleName == moduleName

    override fun hashCode(): Int = Objects.hash(moduleName)

    override fun toString(): String = "ModuleSymbol($moduleName)"

    companion object {
        @RequiresReadLock
        fun fromModular(call: Call): ModuleSymbol? {
            if (!Module.isDeclaration(call)) return null
            val nameElement = moduleNameElement(call) ?: return null
            val written = moduleNameText(call) ?: return null
            val moduleName = CanonicallyNamedImpl.identity(call) ?: return null
            val shownName = CanonicallyNamedImpl.shownName(call, moduleName)
            val targetName = if (written.startsWith(":")) {
                org.elixir_lang.Module.inspect(shownName).takeIf(::isAlias) ?: written
            } else {
                written.removePrefix(ELIXIR_PREFIX)
            }

            // For a `defmodule` in a decompiled `.beam` mirror, containingFile is the in-memory mirror;
            // originalFile is the navigable compiled `.beam` whose editor shows the decompiled text at
            // the same offsets (same anchoring as TypeSymbol/FunctionSymbol). For source files,
            // originalFile is the file itself.
            val declarationFile = call.containingFile.originalFile

            return ModuleSymbol(
                declarationFile,
                nameElement.textRange,
                moduleName,
                shownName,
                targetName,
                CanonicallyNamedImpl.nestingIdentity(call),
                writtenName(nameElement)
            )
        }

        /** [ModuleSymbol.renamed] of a declaration whose name is nested in [enclosing]. */
        private fun renamed(newName: String, enclosing: String?, level: ElixirLanguageLevel): DefmoduleAlias? {
            val name = LexicalAliases.spelled(newName)
            val around = enclosing?.takeUnless { defmoduleAliasHead(name) == null }
                ?.let { org.elixir_lang.Module.atom(it) ?: return null }

            return moduleOf(name, AliasTable.EMPTY, level)?.let { aliasDefmodule(name, it, around) }
        }

        /** The declaring call whose name is [range] in [file]. */
        @RequiresReadLock
        private fun declaring(file: PsiFile, range: TextRange): Call? =
            generateSequence(file.findElementAt(range.startOffset)) { it.parent }
                .filterIsInstance<Call>()
                .firstOrNull { Module.isDeclaration(it) && moduleNameElement(it)?.textRange == range }

        /** The Symbol a pointer restores at [range] in [file], its [moduleName] as [OwnIdentity.restored] gives it. */
        @RequiresReadLock
        private fun restored(
            file: PsiFile,
            range: TextRange,
            moduleName: String,
            shownName: String,
            targetName: String,
            enclosing: String?
        ): ModuleSymbol? {
            val modular = declaring(file, range)
            val declarationText = modular?.let(::moduleNameElement)?.let(::writtenName) ?: textOf(file, range)

            return OwnIdentity.restored(moduleName) { modular?.let(CanonicallyNamedImpl::identity) }
                ?.let { ModuleSymbol(file, range, it, shownName, targetName, enclosing, declarationText) }
        }

        /** The text at [range] in [file], read through its view provider, which loads its document. */
        @RequiresReadLock
        private fun textOf(file: PsiFile, range: TextRange): String =
            file.viewProvider.contents.subSequence(range.startOffset, range.endOffset).toString()

        @RequiresReadLock
        fun moduleNameElement(call: Call): PsiElement? {
            val stripped = ModuleElement.nameIdentifier(call) ?: return null

            return when (stripped) {
                is QualifiableAlias -> stripped
                is Call -> stripped.functionNameElement() ?: stripped
                else -> stripped
            }
        }

        @RequiresReadLock
        fun moduleNameText(call: Call): String? {
            val stripped = ModuleElement.nameIdentifier(call) ?: return null

            return when (stripped) {
                is QualifiableAlias -> stripped.fullyQualifiedName()
                else -> stripped.text
            }
        }

        /** Whether `Elixir.` and [name] make an alias. */
        internal fun isAlias(name: String): Boolean = InspectAtom.classify("$ELIXIR_PREFIX$name") == InspectAtom.Class.ALIAS

        /** Whether [name] is `:` and an atom, written as `inspect` writes an atom that is not an alias. */
        private fun isAtomLiteral(name: String): Boolean =
            name.startsWith(":") && InspectAtom.literal(name.substring(1)) == name

        /** [name] with the one `Elixir.` head that makes an alias absolute. */
        private fun absolute(name: String): String = if (name.startsWith(ELIXIR_PREFIX)) name else "$ELIXIR_PREFIX$name"

        /** [textAt] of a declaration's name, [written], which is rooted where it says so. */
        fun textAt(written: String): ((String) -> String)? = textAt(written, written.startsWith(ELIXIR_PREFIX), null)

        /**
         * The text a rename writes, for a new name, at a place that writes this module's name as [written], or `null`
         * where the new name goes in as typed. [rooted] is whether [written] names the module from `Elixir.`. [current] is
         * what the usage query makes of the place relative to the qualifier around it, or `null`.
         *
         * A new name that starts with `Elixir.` is absolute, so it is written as typed wherever the whole name is
         * written. A place written absolutely stays absolute, and an atom declaration stays an atom: given an alias,
         * it is written as the atom of the alias's absolute form.
         */
        fun textAt(written: String, rooted: Boolean, current: ((String) -> String)?): ((String) -> String)? =
            when {
                written.startsWith(":") -> { newName ->
                    if (newName.startsWith(":")) newName else ":\"${InspectAtom.escape(absolute(newName))}\""
                }

                rooted -> { newName ->
                    if (newName.startsWith(ELIXIR_PREFIX)) newName else absolute(current?.invoke(newName) ?: newName)
                }

                current != null -> { newName -> if (newName.startsWith(ELIXIR_PREFIX)) newName else current(newName) }
                else -> null
            }
    }
}
