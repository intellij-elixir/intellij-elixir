package org.elixir_lang.facet

import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.ModalityState
import com.intellij.openapi.application.WriteAction
import com.intellij.openapi.application.WriteIntentReadAction
import com.intellij.openapi.components.Service
import com.intellij.openapi.options.ConfigurationException
import com.intellij.openapi.project.Project
import com.intellij.openapi.project.ProjectBundle
import com.intellij.openapi.project.ProjectManager
import com.intellij.openapi.projectRoots.ProjectJdkTable
import com.intellij.openapi.projectRoots.Sdk
import com.intellij.openapi.projectRoots.SdkModel
import com.intellij.openapi.projectRoots.impl.ProjectJdkImpl
import com.intellij.openapi.roots.OrderRootType
import com.intellij.openapi.roots.ui.configuration.projectRoot.ProjectSdksModel
import com.intellij.openapi.util.Disposer
import com.intellij.platform.eel.EelMachine
import com.intellij.platform.eel.provider.getEelDescriptor
import com.intellij.util.concurrency.annotations.RequiresEdt
import org.elixir_lang.sdk.SdkEnvironment
import org.elixir_lang.sdk.SdkTableChanges
import org.elixir_lang.sdk.SdkTableChanges.Kind
import org.elixir_lang.sdk.choice.addTableSdksOn
import org.elixir_lang.sdk.elixir.SdkPageInDialog
import org.elixir_lang.sdk.elixir.node
import org.elixir_lang.sdk.erlang.PairingRepairs
import org.elixir_lang.sdk.erlang.SdkPageEdits
import org.elixir_lang.sdk.erlang_dependent.ErlangSdkResolver
import org.elixir_lang.sdk.erlang_dependent.SdkAdditionalData
import org.jetbrains.annotations.TestOnly
import java.util.Collections
import java.util.IdentityHashMap
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

@Service
class SdksService : Disposable {
    // Read by root-set-changed listeners, which run inside whatever write action committed an SDK.
    @Volatile
    private var model: ProjectSdksModel? = null

    /** The service's own [model] is being applied to the table. */
    @Volatile
    private var applying = false

    /**
     * SDKs another writer added, removed, renamed or committed since the last [followTable]. The table's listeners run
     * inside its write action, maybe off the EDT, so they only record.
     */
    private val touched: MutableSet<Sdk> = ConcurrentHashMap.newKeySet()

    private val passScheduled = AtomicBoolean()

    private val pages = mutableSetOf<Page>()

    /** Readers of the model, such as a module's SDK list, that follow it with no [Page] of their own. */
    private val modelListeners = mutableSetOf<() -> Unit>()

    /** The model holds the table SDKs on these and on the machine of the project it was reset over. */
    @Suppress("UnstableApiUsage") // EelMachine is the platform's only name for a machine.
    private val takenIn = mutableSetOf<EelMachine>()

    /** An open SDKs page, which [followTable] asks what it has edited and tells what changed. */
    internal interface Page {
        /** The copies whose editors hold changes not yet applied to the table. */
        fun editedCopies(): Collection<Sdk>

        /** The copies this page added that the table doesn't hold yet. */
        fun unappliedAdds(): Collection<Sdk>

        /** [copy] left the model, so its editor closes and the page forgets what it recorded for it. */
        fun close(copy: Sdk)

        /** [clone] took [copy]'s place in the model: [copy]'s editor closes, and a removal of [copy] not yet applied is now [clone]'s. */
        fun replaced(copy: Sdk, clone: Sdk)

        /** The model is in line with the table again. */
        fun modelChanged()
    }

    init {
        // A page's Apply writes every copy, whatever its type.
        SdkTableChanges.follow(this, { true }, ::tableChanged)
    }

    /**
     * Another writer, such as "Configure from mise" through SdkRegistrar, changes the table under open pages. A model
     * being applied adds and removes its own SDKs in the table, holding an added one as a key and having already dropped
     * a removed one, and commits each SDK it holds.
     */
    private fun tableChanged(jdk: Sdk, kind: Kind) {
        val model = this.model ?: return
        val copy = model.projectSdks[jdk]
        // No copy to bring in line: the pass adds an SDK the table gained as the table then holds it.
        if (kind == Kind.ROOTS_COMMITTED && copy == null) return
        if (applying) {
            val ownChange = when (kind) {
                // `ProjectSdksModel.doApply` adds the key and copies the editable clone's state in on the next line,
                // so an SDK it has just added still carries the name it was cloned with.
                Kind.ADDED -> copy != null
                Kind.REMOVED -> copy == null
                Kind.RENAMED -> copy != null && copy.name == jdk.name
                Kind.ROOTS_COMMITTED -> true
            }
            if (ownChange) return
        }
        touched += jdk
        schedule()
    }

    private fun schedule() {
        if (!passScheduled.compareAndSet(false, true)) return
        PairingRepairs.getInstance().repairThen(ModalityState.nonModal()) {
            passScheduled.set(false)
            followTable()
        }.invokeOnCompletion { failure -> if (failure != null) passScheduled.set(false) }
    }

    /**
     * [followTable], once [PairingRepairs] has repaired what the commits left, so an edited path list is re-based onto the
     * repaired copy before an Apply writes it. A repair after the commit reconfigures the SDK, which drops a path the user
     * added.
     */
    @RequiresEdt
    private fun pass(all: Boolean = false) {
        PairingRepairs.getInstance().flush()
        followTable(all)
    }

    /** Runs a pending [pass] now, before a page judges its copies: a modal Settings dialog holds a queued one back. */
    @Suppress("UnstableApiUsage")
    @RequiresEdt
    internal fun followNow() = WriteIntentReadAction.run { pass() }

    /**
     * Brings the model in line with the table: an SDK the table lost leaves it, even when edited; one it gained enters
     * it; and a touched copy no open page has edited, or with [all] every such copy, is refreshed from the table.
     */
    @RequiresEdt
    private fun followTable(all: Boolean = false) {
        val sdks = touched.toList().also(touched::removeAll)
        val model = model ?: return
        if (!all && sdks.isEmpty()) return
        val copies = model.projectSdks
        val table = tableSdks()
        val gained = mutableListOf<Sdk>()
        for (sdk in sdks) {
            val copy = copies[sdk]
            val present = sdk in table
            if (copy != null && !present) {
                leave(model, copy)
            } else if (copy == null && present && !copies.containsValue(sdk)) {
                gained += sdk
            }
        }
        heldByAFreshModel(gained, table = table).forEach(model::addSdk)
        if (gained.isNotEmpty()) takenIn.forEach(model::addTableSdksOn)
        val edited = pages.flatMap(Page::editedCopies)
        val (kept, stale) = (if (all) copies.keys.toList() else sdks).filter { it in table }
            .mapNotNull { sdk -> copies[sdk]?.to(sdk) }
            .partition { (copy, _) -> edited.any { it === copy } }
        // Refreshed by a later pass or Apply, once no page has it edited: an edit undone leaves the copy stale.
        kept.forEach { (_, sdk) -> touched += sdk }
        // A commit with no additional data leaves the copy's (`SdkBridgeImpl.reloadAdditionalData`), so a copy given
        // data its SDK lacks is replaced.
        val (replaced, rewritten) = stale.partition { (copy, sdk) ->
            sdk.sdkAdditionalData == null && copy.sdkAdditionalData != null
        }
        replaced.forEach { (copy, sdk) -> replace(copies, copy, sdk) }
        if (rewritten.isNotEmpty()) WriteAction.run<Throwable> { rewritten.forEach { (copy, sdk) -> refresh(copy, sdk) } }
        modelChanged()
    }

    /**
     * Tells the open pages and the model's listeners the model is in line with the table again. A copy's home, and so its
     * machine, can change under them with no [SdkModel.Listener] event: a page's Apply writes it, and [followTable]
     * refreshes it from the table or replaces the copy.
     */
    private fun modelChanged() {
        pages.forEach(Page::modelChanged)
        modelListeners.forEach { it() }
    }

    /**
     * A fresh clone of [original] takes [copy]'s place in [copies], the model's own map, so the model holds it as its
     * reset would: no model event fires and nothing is queued for removal. Each open page closes [copy]'s editor, and a
     * page that removed [copy] has removed the clone instead.
     */
    private fun replace(copies: MutableMap<Sdk, Sdk>, copy: Sdk, original: Sdk) {
        val clone = original.clone()
        pages.forEach { it.replaced(copy, clone) }
        copies[original] = clone
        Disposer.dispose(copy as Disposable)
    }

    /**
     * Those of [sdks] a model of [project] reset now would hold, such as only those on the project's machine, of those in
     * [table].
     */
    internal fun heldByAFreshModel(
        sdks: Collection<Sdk>,
        project: Project? = firstOpenProject(),
        table: Set<Sdk> = tableSdks(),
    ): List<Sdk> {
        if (sdks.isEmpty()) return emptyList()
        val inTable = sdks.filter { it in table }
        if (inTable.isEmpty()) return inTable
        val fresh = freshModel(project)
        try {
            val held = fresh.projectSdks.keys
            return inTable.filter { sdk -> held.any { it === sdk } }
        } finally {
            // Each clone is a Disposable registered under the VirtualFilePointerManager.
            fresh.disposeUIResources()
        }
    }

    /** [copy] leaves [model], and its editor closes on every open page. */
    private fun leave(model: ProjectSdksModel, copy: Sdk) {
        pages.forEach { it.close(copy) }
        model.removeSdk(copy)
    }

    /** [copies], which the table never held, leave the model, and the open pages are told. */
    @RequiresEdt
    internal fun takeOut(copies: Collection<Sdk>) {
        if (copies.isEmpty()) return
        val model = model ?: return
        copies.forEach { leave(model, it) }
        modelChanged()
    }

    /**
     * Whether [edit], the SDK dialog opened at [sdk], saved. The copies in [dialogSdks], an open Project Structure's, of
     * [sdk] and of each SDK it changed that had nothing unapplied there, then take what the table holds: that dialog's OK
     * writes each copy over the table's.
     */
    @RequiresEdt
    internal fun takingSaved(dialogSdks: ProjectSdksModel, sdk: Sdk, edit: () -> Boolean): Boolean {
        fun asSaved(copy: Sdk) = SdkAdditionalData.unchangedSavedCopy(copy, dialogSdks)
        val untouched = dialogSdks.projectSdks.filterValues { asSaved(it) && !unappliedOnPage(it, dialogSdks) }
        if (!edit()) return false
        for ((other, copy) in untouched) if (other !== sdk && inTable(other) && !asSaved(copy)) takeSaved(dialogSdks, other)
        // Last: its open page then finds the Erlang SDK it names as saved.
        takeSaved(dialogSdks, sdk)
        return true
    }

    private fun takeSaved(dialogSdks: ProjectSdksModel, sdk: Sdk) {
        val copy = dialogSdks.projectSdks[sdk] ?: return
        val previousName = copy.name
        val list = SdkPageInDialog.getInstance().sdkListOf(dialogSdks, null, copy)
        val shown = list?.nameOf(copy)
        val nameTyped = shown != null && (SdkPageEdits.of(dialogSdks, copy)?.typed(shown) ?: (shown != previousName))
        WriteAction.run<Throwable> { refresh(copy, sdk) }
        dialogSdks.multicaster.sdkChanged(copy, previousName)
        if (!nameTyped) list?.rename(copy, copy.name)
        // A rename alone leaves the page what it last read, which its Apply would write back.
        list?.resetEditor(copy)
    }

    /**
     * Whether [copy]'s page in the dialog over [dialogSdks] holds an edit [copy] doesn't have. The platform's `isModified` also
     * says so of a home that Apply saved or [takeSaved] wrote, so it is asked only for an SDK whose page isn't the plugin's.
     */
    private fun unappliedOnPage(copy: Sdk, dialogSdks: ProjectSdksModel): Boolean {
        SdkPageEdits.of(dialogSdks, copy)?.let { return it.unapplied }
        val page = SdkPageInDialog.getInstance().treeOf(dialogSdks)?.let { node(it, copy) }?.configurable ?: return false
        return page.displayName != copy.name || page.isModified
    }

    /** Runs inside a write action. */
    private fun refresh(copy: Sdk, original: Sdk) {
        val modificator = copy.sdkModificator
        modificator.name = original.name
        modificator.homePath = original.homePath
        modificator.versionString = original.versionString
        modificator.sdkAdditionalData = original.sdkAdditionalData
        modificator.removeAllRoots()
        for (type in OrderRootType.getAllTypes()) {
            original.rootProvider.getUrls(type).forEach { modificator.addRoot(it, type) }
        }
        modificator.commitChanges()
    }

    @RequiresEdt
    internal fun addPage(page: Page) {
        pages += page
    }

    /** [listener] runs each time the open pages are told the model changed, until it is removed. */
    @RequiresEdt
    internal fun addModelListener(listener: () -> Unit) {
        modelListeners += listener
    }

    @RequiresEdt
    internal fun removeModelListener(listener: () -> Unit) {
        modelListeners -= listener
    }

    /**
     * [page] closed; when [unapplied] changes were written to copies, a pass refreshes them now, as a modal dialog left
     * open, such as the chooser, holds a queued one back. Otherwise the next pass refreshes the copies an earlier pass
     * left stale because [page] had them edited. What [page] added and never applied leaves the model.
     *
     * Another page's open editor looks its Erlang SDK up again, which needs the lock a closing Settings tab does not hold.
     */
    @Suppress("UnstableApiUsage")
    @RequiresEdt
    internal fun removePage(page: Page, unapplied: Boolean) = WriteIntentReadAction.run {
        pages -= page
        if (unapplied) pass(all = true) else schedule()
        takeOut(page.unappliedAdds())
    }

    override fun dispose() {}

    companion object {
        fun getInstance(): SdksService? = ApplicationManager.getApplication().getService(SdksService::class.java)
    }

    /**
     * Discards the cached model so the next [getModel] rebuilds it from the current JDK table.
     * The model is an application-level singleton that lives for the whole test JVM; teardown that
     * mutates the JDK table directly (bypassing the model) would otherwise leak SDK clones into the
     * next test. Not used in production - the model follows the table.
     */
    @TestOnly
    fun resetForTests() {
        model?.let(PairingRepairs.getInstance()::release)
        model?.disposeUIResources()
        model = null
        touched.clear()
        takenIn.clear()
    }

    /**
     * Runs a pending [pass] first, so nothing stale is applied, and then [applyEditors], which write a page's edits to
     * their copies. [names] gives the name each copy will be applied under, which a page's Name field may hold before
     * [applyEditors] writes it, and [homes] the home it will be applied with, which a page's home field may hold before
     * then.
     *
     * Validating the model reads the SDK table. A modal Settings dialog's Apply holds write-intent, a Settings tab's
     * Save Changes holds no lock, so the lock is taken here.
     *
     * [removed] are the copies one page removed. They leave the table only once the rest applies, so they are taken
     * out of the model's map and left unvalidated while it does, and put back whatever happens: `removeSdk` would
     * queue them for every later Apply, from any page.
     *
     * The table SDKs whose copies another open page has edited, and [from] has not, are taken out of each commit too:
     * their copies carry only part of that page's edit, and that page applies its edit whole. So are the SDKs another
     * page added and hasn't applied, which that page applies or cancels whole, unless [from] has edited or removed one,
     * or a committed copy's pairing resolves to it. That pairing is known only once [applyEditors] has written it, so
     * such an add's name is checked then.
     *
     * Once applied, [PairingRepairs] repairs what the commit left, and then the open pages are told, as after a pass: an
     * editor reset first would show a copy whose Erlang SDK moved unrepaired, and add the new home's code paths itself.
     */
    @Suppress("UnstableApiUsage")
    @Throws(ConfigurationException::class)
    internal fun apply(
        from: Page? = null,
        removed: Collection<Sdk> = emptyList(),
        names: (Sdk) -> String = Sdk::getName,
        homes: (Sdk) -> String = { it.homePath.orEmpty() },
        applyEditors: () -> Unit = {},
    ) = WriteIntentReadAction.run {
        pass()
        val model = getModel()
        val sdks = model.projectSdks
        val table = tableSdks()
        val removedEntries = sdks.filterValues { copy -> removed.any { it === copy } }
        val editedHere = from?.editedCopies().orEmpty()
        fun untouchedHere(copy: Sdk) = editedHere.none { it === copy } && removed.none { it === copy }
        val others = pages.filter { it !== from }
        val editedElsewhere = others.flatMap(Page::editedCopies)
        val heldEntries = sdks.filter { (key, copy) ->
            editedElsewhere.any { it === copy } && untouchedHere(copy) && key in table
        }
        val addedElsewhere = others.flatMap(Page::unappliedAdds)
        val heldAdds = sdks.filterValues { copy -> addedElsewhere.any { it === copy } && untouchedHere(copy) }
        val heldKeys = heldEntries.keys + heldAdds.keys
        refuseNameClash(table, sdks - heldKeys, removedEntries.keys, names)
        val committedEntries = sdks - heldKeys - removedEntries.keys
        refuseMoveAcrossMachines(committedEntries, names, homes)
        applyEditors()
        val committed = committedEntries.values
        val resolver = ErlangSdkResolver.getInstance()
        val released = heldAdds.filterValues { add -> committed.any { resolver.resolveErlangSdk(it, model) === add } }
        refuseNameClash(table, released, removedEntries.keys, names)
        val held = heldEntries + (heldAdds - released.keys)
        applyModel(model, held + removedEntries)
        if (removedEntries.isNotEmpty()) {
            removedEntries.values.forEach { leave(model, it) }
            applyModel(model, held)
        }
        PairingRepairs.getInstance().flush()
        modelChanged()
    }

    /** [sdkModel] is this service's model; asking builds none. */
    internal fun holds(sdkModel: SdkModel): Boolean = model === sdkModel

    /** [sdk] is a table SDK itself, not a copy that shares its name. [table] lets a caller asking of many read it once. */
    internal fun inTable(sdk: Sdk, table: Set<Sdk> = tableSdks()): Boolean = sdk in table

    /** The table's SDKs themselves, by identity: a copy may share a table SDK's name. */
    internal fun tableSdks(): Set<Sdk> =
        Collections.newSetFromMap(IdentityHashMap<Sdk, Boolean>()).apply { addAll(ProjectJdkTable.getInstance().allJdks) }

    /**
     * An SDK applied under a name another table SDK still holds is refused, even when that SDK is renamed away or
     * removed in the same Apply: the removal runs second. An empty name, or one two copies would be applied
     * under, is refused too.
     */
    private fun refuseNameClash(
        table: Set<Sdk>,
        sdks: Map<Sdk, Sdk>,
        removedKeys: Collection<Sdk>,
        names: (Sdk) -> String,
    ) {
        val applied = mutableListOf<String>()
        for ((key, copy) in sdks) {
            if (removedKeys.any { it === key }) continue
            val name = names(copy)
            if (name.isEmpty()) throw ConfigurationException(ProjectBundle.message("sdk.list.name.required.error"))
            applied += name
            if (name == key.name && key in table) continue
            // SDKs of two types may share a name, so each holder counts, not the first found.
            val holders = table.filter { it.name == name }
            if (holders.isEmpty()) continue
            if (holders.all { holder -> removedKeys.any { it === holder } }) {
                throw ConfigurationException("Apply the removal first")
            }
            throw ConfigurationException("\"$name\" is still another SDK's name: rename that SDK and apply it first")
        }
        // Checked once every copy is, so a name a table SDK still holds is refused as that, whichever copy comes first.
        if (applied.size != applied.toSet().size) {
            throw ConfigurationException(ProjectBundle.message("sdk.list.unique.name.required.error"))
        }
    }

    /** Refused before the commit: the platform's throw comes part-way through it, after an add is already committed. */
    private fun refuseMoveAcrossMachines(sdks: Map<Sdk, Sdk>, names: (Sdk) -> String, homes: (Sdk) -> String) {
        for ((key, copy) in sdks) {
            val home = homes(copy)
            if (!SdkEnvironment.moveCrossesModels(key.homePath.orEmpty(), home)) continue
            val machine = SdkEnvironment.machineName(home)
            throw ConfigurationException("Can't move \"${names(copy)}\" to a home on $machine. Add a new SDK on $machine instead.")
        }
    }

    /** Commits [model] with [held] out of its map for the commit alone, so the model's listeners never see it without them. */
    private fun applyModel(model: ProjectSdksModel, held: Map<Sdk, Sdk>) {
        val sdks = model.projectSdks
        held.keys.forEach(sdks::remove)
        applying = true
        try {
            model.apply()
        } finally {
            applying = false
            sdks.putAll(held)
        }
    }

    fun <T> projectJdkImplList(clazz: Class<T>) =
        getModel().sdks.filter { clazz.isInstance(it.sdkType) }.map { it as ProjectJdkImpl }

    /**
     * The shared model, also holding the table SDKs on [sdk]'s machine, which its `reset` over the first open project, or
     * over none, leaves out. It adds them and never resets, so the copies open pages hold stay valid, and [followTable]
     * takes in what the table gains on that machine later.
     */
    @RequiresEdt
    fun modelHolding(sdk: Sdk): ProjectSdksModel = modelTakingIn(SdkEnvironment.machineOf(sdk))

    /** The shared model, also holding the table SDKs on [project]'s machine, as [modelHolding] does for an SDK's. */
    @RequiresEdt
    @Suppress("UnstableApiUsage")
    fun modelFor(project: Project): ProjectSdksModel = modelTakingIn(SdkEnvironment.machineOf(project.getEelDescriptor()))

    @Suppress("UnstableApiUsage") // EelMachine is the platform's only name for a machine.
    private fun modelTakingIn(machine: EelMachine?): ProjectSdksModel = getModel().also { model ->
        machine?.let {
            takenIn += it
            model.addTableSdksOn(it)
        }
    }

    fun getModel(): ProjectSdksModel {
        return model ?: freshModel(firstOpenProject()).also {
            model = it
            // `reset` gives it the first open project's, which every page's SDK field would offer as "Project SDK".
            it.projectSdk = null
            // The pages build an Elixir SDK's editor only once they show it.
            PairingRepairs.getInstance().open(it)
        }
    }

    private fun firstOpenProject(): Project? = ProjectManager.getInstance().openProjects.firstOrNull()

    private fun freshModel(project: Project?): ProjectSdksModel {
        // `reset` keeps the table SDKs on the project's machine. The cached model must NOT be reset again per view
        // (re-cloning would invalidate SDK references other open views hold and break removal - see ProjectSdksModel).
        var model: ProjectSdksModel?

        do {
            model = try {
                ProjectSdksModel().apply { reset(project) }
            } catch (_: AssertionError) {
                null
            }
        } while (model == null)

        return model
    }
}
