package org.elixir_lang.model.psi

import com.intellij.find.usages.api.PsiUsage
import com.intellij.model.Pointer
import com.intellij.openapi.util.TextRange
import com.intellij.psi.PsiFile
import com.intellij.refactoring.rename.api.FileOperation
import com.intellij.refactoring.rename.api.ModifiableRenameUsage
import com.intellij.refactoring.rename.api.PsiModifiableRenameUsage
import com.intellij.refactoring.rename.api.RenameUsage
import com.intellij.refactoring.rename.api.RenameUsageSearchParameters
import com.intellij.refactoring.rename.api.RenameUsageSearcher
import com.intellij.refactoring.rename.api.fileRangeUpdater
import com.intellij.usages.impl.rules.UsageType
import com.intellij.util.Query
import com.intellij.util.concurrency.annotations.RequiresReadLock
import com.intellij.util.text.StringOperation
import org.elixir_lang.code.InspectAtom
import org.elixir_lang.model.psi.module.ModuleRenameUsage
import org.elixir_lang.model.psi.module.ModuleSymbol
import org.elixir_lang.model.psi.module.RenamedModulesByFile
import org.elixir_lang.model.psi.module.codeAt
import org.elixir_lang.structure_view.element.Delegation
import org.elixir_lang.Module as ModuleName

/**
 * Shared [RenameUsageSearcher] for Elixir [ElixirSymbolWithUsages] targets.
 */
@Suppress("UnstableApiUsage")
internal class ElixirRenameUsageSearcher : RenameUsageSearcher {
    // Explicit no-op overrides of Searcher's @ApiStatus.OverrideOnly hooks; see
    // ElixirSymbolUsageSearcher for the full rationale - same trick, same reason.
    override fun collectSearchRequest(parameters: RenameUsageSearchParameters): Query<out RenameUsage>? = null

    override fun collectImmediateResults(parameters: RenameUsageSearchParameters): Collection<RenameUsage> =
        emptyList()

    override fun collectSearchRequests(parameters: RenameUsageSearchParameters): Collection<Query<out RenameUsage>> {
        val target = parameters.target as? ElixirSymbolWithUsages ?: return emptyList()
        val closure = (target as? ElixirRenameTarget)?.renameClosure() ?: RenameClosure(emptyList(), null, emptyList())
        val headings = HashMap<String, UsageType>()
        val asInsertions = (listOfNotNull(closure.gainsAs) + closure.gainingAs)
            .mapNotNull { asInsertion(it, headings) }
            .map(::ElixirDirectUsageQuery)

        val module = (target as? ModuleSymbol)?.let(RenamedModule::of)
        val namesUnder = module?.let { (symbol, pointer, modules) ->
            ElixirUsageQueries.namesUnderQuery(parameters.project, symbol, modules, parameters.searchScope).mapping { name ->
                val written = AdjustedTextRenameUsage(name.usage, name.textByName)

                ModuleRenameUsage(written, pointer, name.textByName, name.modules, name.written.module, name.written.moves)
            }
        }

        return ElixirUsageQueries.searchRequests(parameters.project, target, closure.members, parameters.searchScope)
            .map { query ->
                query.filtering { (it as? ElixirPsiUsage)?.keptByRename != true }.mapping { usage ->
                    val psiUsage = usage as? PsiUsage
                        ?: error("ElixirUsageQueries produced a non-PsiUsage: ${usage::class.java.name}")
                    val textByName = (psiUsage as? ElixirPsiUsage)?.usageTextByName
                    val written = if (textByName == null) {
                        PsiModifiableRenameUsage.defaultPsiModifiableRenameUsage(psiUsage)
                    } else {
                        AdjustedTextRenameUsage(psiUsage, textByName)
                    }

                    module?.let { (_, pointer, modules) ->
                        codeAt(written.file, written.range)?.first?.let(modules::at)
                            ?.let { ModuleRenameUsage(written, pointer, textByName, it) }
                    } ?: written
                }
            } + listOfNotNull(namesUnder) + asInsertions
    }

    /** The module a rename renames, and what that does in each file. */
    private data class RenamedModule(
        val symbol: ModuleSymbol,
        val pointer: Pointer<out ModuleSymbol>,
        val modules: RenamedModulesByFile
    ) {
        companion object {
            /** [symbol]'s module, or `null` where its name is no atom. */
            fun of(symbol: ModuleSymbol): RenamedModule? =
                ModuleName.atom(symbol.moduleName)
                    ?.let { RenamedModule(symbol, symbol.createPointer(), RenamedModulesByFile(it)) }
        }
    }

    /**
     * The `as:` that keeps [gaining]'s delegation calling its targets by the name a rename takes from its head, under
     * the heading that says why. The preview groups by the [UsageType] instance, so [headings] holds one per text.
     */
    @RequiresReadLock
    private fun asInsertion(gaining: GainingAs, headings: MutableMap<String, UsageType>): RenameUsage? {
        val delegation = gaining.delegation
        val offset = delegation.delegation()?.let(Delegation::asOffset) ?: return null
        val option = "as: ${InspectAtom.literal(delegation.name)}"
        val heading = heading(option, delegation.owner.functionName(delegation.name, delegation.arity), gaining.reason)

        val (file, range) = onHost(delegation.file, TextRange(offset, offset))

        return AsInsertionRenameUsage(
            file,
            range,
            ", $option",
            headings.getOrPut(heading) { UsageType { heading } }
        )
    }

    private fun heading(option: String, delegation: String, reason: AsReason): String =
        "`$option` added to `$delegation`, so it still calls " + when (reason) {
            AsReason.TargetNotFound -> "its target, which isn't found"
            is AsReason.TargetRefused -> "`${reason.target}`, which keeps its name: it is ${reason.refusal}"
            is AsReason.RenamedWithTargetRefused ->
                "`${reason.target}`, which keeps its name: a function renamed with it is ${reason.refusal}"
        }
}

/**
 * An `as:` a rename adds to a delegation, which a Find Usages never lists. Its updater is not a range updater, so an
 * in-place rename leaves it out of the live template and applies it once the rename commits.
 */
@Suppress("UnstableApiUsage")
private class AsInsertionRenameUsage(
    override val file: PsiFile,
    override val range: TextRange,
    private val text: String,
    override val usageType: UsageType
) : PsiModifiableRenameUsage {
    override val declaration: Boolean get() = false

    override val fileUpdater: ModifiableRenameUsage.FileUpdater = object : ModifiableRenameUsage.FileUpdater {
        override fun prepareFileUpdate(usage: ModifiableRenameUsage, newName: String): Collection<FileOperation> =
            (usage as AsInsertionRenameUsage).let {
                listOf(FileOperation.modifyFile(it.file, StringOperation.insert(it.range.startOffset, it.text)))
            }
    }

    override fun createPointer(): Pointer<out PsiModifiableRenameUsage> {
        val text = this.text
        val usageType = this.usageType
        return Pointer.fileRangePointer(file, range) { restoredFile, restoredRange ->
            AsInsertionRenameUsage(restoredFile, restoredRange, text, usageType)
        }
    }
}

/**
 * A rename usage whose written text is a transformation of the target's new name - e.g. a
 * multi-alias group member gets the new name relative to the group qualifier, and a bare aliased
 * reference gets only the last segment (see [ElixirPsiUsage.usageTextByName]). Built on the
 * platform's [fileRangeUpdater], which exists for exactly this "usage text differs from target
 * name" case.
 */
@Suppress("UnstableApiUsage")
private class AdjustedTextRenameUsage(
    private val usage: ElixirPsiUsage,
    private val usageTextByName: (String) -> String
) : PsiModifiableRenameUsage {
    override val file: PsiFile get() = usage.file
    override val range: TextRange get() = usage.range
    override val declaration: Boolean get() = usage.declaration
    override val usageType: UsageType? get() = usage.usageType
    override val fileUpdater: ModifiableRenameUsage.FileUpdater = fileRangeUpdater(usageTextByName)

    override fun createPointer(): Pointer<out PsiModifiableRenameUsage> {
        val usageTextByName = this.usageTextByName
        return Pointer.delegatingPointer(usage.createPointer()) { AdjustedTextRenameUsage(it, usageTextByName) }
    }
}
