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
import com.intellij.psi.SmartPointerManager
import com.intellij.psi.search.SearchScope
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.code.InspectAtom
import org.elixir_lang.expander.concat
import org.elixir_lang.expander.isReservedModule
import org.elixir_lang.expander.isRootedDefmodule
import org.elixir_lang.expander.nestedDefmodule
import org.elixir_lang.language_level.ElixirLanguageLevel
import org.elixir_lang.language_level.ElixirLanguageLevelResolver
import org.elixir_lang.model.psi.ElixirRenameTarget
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
     * The module the declaration is in, as [CanonicallyNamedImpl.enclosingIdentity] gives it, read where the Symbol is
     * built, as [level] is: `null` at the top level, a name with no value where that module's name is unknown or it is
     * in a `quote`.
     */
    private val enclosing: String? = declaring(file, range)?.let(CanonicallyNamedImpl::enclosingIdentity),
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
    override val declarationTextByName: ((String) -> String)? = textAt(declarationText, null)

    /** What the declaration leaves out of [shownName] before [targetName]: `Outer.` for `Inner` declared in `Outer`. */
    val declaredPrefix: String
        get() = if (shownName.endsWith(targetName)) shownName.removeSuffix(targetName) else ""

    override fun newNameRefusal(newName: String): String? {
        val accepted = when {
            isAlias(targetName) -> isAlias(newName)
            targetName.startsWith(":") -> isAlias(newName) || isAtomLiteral(newName)
            else -> true
        }
        val segments = newName.split('.')
        val renamed = if (enclosing == null || declarationTextByName != null || isRootedDefmodule(segments.first(), segments.size)) {
            concat(segments)
        } else {
            org.elixir_lang.Module.atom(enclosing)?.let { nestedDefmodule(it, segments.first(), segments.drop(1))?.full }
        }

        return when {
            !accepted -> "$newName is not a module name"
            renamed != null && isReservedModule(renamed, level) -> "$newName is reserved by Elixir"
            else -> null
        }
    }

    override fun createPointer(): Pointer<out ModuleSymbol> {
        val moduleName = this.moduleName
        val shownName = this.shownName
        val targetName = this.targetName
        val enclosing = this.enclosing
        // Anchor to the enclosing declaring call (a stable ancestor) rather than to the
        // name-identifier element or a bare file range: an in-place (Shift+F6) rename fully replaces
        // the identifier's text, which swaps out the identifier leaf (collapsing a pointer anchored to
        // it) and collapses a plain range marker to an empty range - either way the subsequent
        // programmatic commit edits the wrong range and applies nothing. The declaring call survives
        // the identifier replacement, so its name-element range is recomputed correctly on restore.
        val modular = declaring(file, range)
        if (modular != null) {
            val modularPointer = SmartPointerManager.getInstance(file.project)
                .createSmartPsiElementPointer(modular, file)
            return Pointer {
                val restoredModular = modularPointer.dereference() ?: return@Pointer null
                val restoredName = moduleNameElement(restoredModular) ?: return@Pointer null

                restored(
                    restoredModular.containingFile,
                    restoredName.textRange,
                    moduleName,
                    shownName,
                    targetName,
                    enclosing,
                    restoredName.text
                )
            }
        }
        return Pointer.fileRangePointer(file, range) { restoredFile, restoredRange ->
            val declarationText = textOf(restoredFile, restoredRange)

            restored(restoredFile, restoredRange, moduleName, shownName, targetName, enclosing, declarationText)
        }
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
                CanonicallyNamedImpl.enclosingIdentity(call),
                nameElement.text
            )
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
            enclosing: String?,
            declarationText: String
        ): ModuleSymbol? =
            OwnIdentity.restored(moduleName) { declaring(file, range)?.let(CanonicallyNamedImpl::identity) }
                ?.let { ModuleSymbol(file, range, it, shownName, targetName, enclosing, declarationText) }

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

        /**
         * The text a rename writes, for a new name, at a place that writes this module's name as [written], or `null`
         * where the new name goes in as typed. [current] is what the usage query makes of the place relative to the
         * qualifier around it, or `null`.
         *
         * A new name that starts with `Elixir.` is absolute, so it is written as typed wherever the whole name is
         * written. A place written absolutely stays absolute, and an atom declaration stays an atom: given an alias,
         * it is written as the atom of the alias's absolute form.
         */
        fun textAt(written: String, current: ((String) -> String)?): ((String) -> String)? =
            when {
                written.startsWith(":") -> { newName ->
                    if (newName.startsWith(":")) newName else ":\"${InspectAtom.escape(absolute(newName))}\""
                }

                written.startsWith(ELIXIR_PREFIX) -> { newName ->
                    if (newName.startsWith(ELIXIR_PREFIX)) newName else absolute(current?.invoke(newName) ?: newName)
                }

                current != null -> { newName -> if (newName.startsWith(ELIXIR_PREFIX)) newName else current(newName) }
                else -> null
            }
    }
}
