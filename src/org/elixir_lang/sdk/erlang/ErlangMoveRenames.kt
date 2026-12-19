package org.elixir_lang.sdk.erlang

import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.ModalityState
import com.intellij.openapi.application.WriteAction
import com.intellij.openapi.projectRoots.ProjectJdkTable
import com.intellij.openapi.projectRoots.Sdk
import com.intellij.openapi.roots.ui.configuration.projectRoot.ProjectSdksModel
import com.intellij.openapi.util.Condition
import com.intellij.openapi.util.Disposer
import com.intellij.util.concurrency.annotations.RequiresEdt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.elixir_lang.sdk.SdkHomeHolds
import org.elixir_lang.sdk.SdkVersionsFiller
import org.elixir_lang.sdk.condition.SdkNotices
import org.elixir_lang.sdk.erlang.PairingRepairs.Pairing

/**
 * The rename at Apply: [PairingRepairs.flush] reads each move [before] its repair writes the pairings, while the Elixir
 * SDKs still store each Erlang SDK as it was, and [rename]s after.
 */
internal object ErlangMoveRenames {
    /**
     * [erlangSdk], a table SDK, moved from where it [was], the Elixir SDKs [ErlangMoveChoice] chose for the move, and the
     * [homes] their names read. No page: a deferred rename would keep it alive.
     */
    class Move(val erlangSdk: Sdk, val was: Pairing, val keys: List<Sdk>, val homes: List<String>)

    /** The Erlang SDK [erlangSdk], moved to [home], and each Elixir SDK it renamed in the table, old name to new. */
    class Moved(val erlangSdk: String, val home: String, val renames: List<Pair<String, String>>)

    fun before(changed: Map<Sdk, Pairing>, table: List<Sdk>, models: List<ProjectSdksModel>): List<Move> =
        changed.mapNotNull { (erlangSdk, was) ->
            if (table.none { it === erlangSdk } || !ErlangMoveChoice.isMove(was, erlangSdk.homePath)) return@mapNotNull null
            move(erlangSdk, was, choose(erlangSdk, was, table, models)).takeIf { it.keys.isNotEmpty() }
        }

    private fun move(erlangSdk: Sdk, was: Pairing, chosen: List<ErlangMoveChoice.Chosen>) =
        Move(erlangSdk, was, chosen.map { it.key }, ErlangMoveChoice.homes(chosen, erlangSdk.homePath))

    private fun choose(erlangSdk: Sdk, was: Pairing, table: List<Sdk>, models: List<ProjectSdksModel>) =
        ErlangMoveChoice.chosen(table, erlangSdk, was, erlangSdk.homePath, models)

    /** The SDKs [move] chose that it still chooses, against [table] and the pages as they are now. */
    private fun stillChosen(move: Move, table: List<Sdk>, models: List<ProjectSdksModel>) =
        choose(move.erlangSdk, move.was, table, models).filter { now -> move.keys.any { it === now.key } }

    /**
     * Now when every home the names read is read, else once they are, in the modality of the caller, each move asked again
     * then: a page may have taken another home meanwhile, which is read in turn. Each home is waited for once, so one that no
     * read can find, such as one uninstalled, is named as unread.
     */
    @RequiresEdt
    fun rename(moves: List<Move>, models: List<ProjectSdksModel>, scope: CoroutineScope, parent: Disposable) =
        rename(moves, models, scope, parent, waited = emptySet())

    private fun rename(
        moves: List<Move>,
        models: List<ProjectSdksModel>,
        scope: CoroutineScope,
        parent: Disposable,
        waited: Set<String>,
    ) {
        val homes = moves.flatMap { it.homes }.distinct()
        val unread = homes.filterNot { it in waited || SdkVersionsFiller.isRead(it, touches = false) }
        if (unread.isEmpty()) return renameNow(moves, models)

        val holder = Disposer.newCheckedDisposable(parent, "Elixir SDK renames for an Erlang SDK's move")
        SdkHomeHolds.getInstance().hold(holder, homes)
        val modality = ModalityState.current()
        scope.launch(Dispatchers.IO) {
            unread.forEach { SdkVersionsFiller.fillIfUnread(it) }
            ApplicationManager.getApplication().invokeLater(
                {
                    try {
                        rename(moves.map { again(it, models) }, models, scope, parent, waited + unread)
                    } finally {
                        Disposer.dispose(holder)
                    }
                },
                modality,
                Condition<Any?> { holder.isDisposed },
            )
        }.invokeOnCompletion { cause -> if (cause != null) Disposer.dispose(holder) }
    }

    /** [move] as the table and the pages have it now: the SDKs it chose that it still chooses, and their homes. */
    private fun again(move: Move, models: List<ProjectSdksModel>): Move =
        move(move.erlangSdk, move.was, stillChosen(move, ProjectJdkTable.getInstance().allJdks.asList(), models))

    /** Renames in the table, then tells the moves of intellij-erlang's type, whose pages don't show the renames. */
    private fun renameNow(moves: List<Move>, models: List<ProjectSdksModel>) {
        val renamedCopies = mutableListOf<Triple<ProjectSdksModel, Sdk, String>>()
        val told = mutableListOf<Moved>()
        val jdkTable = ProjectJdkTable.getInstance()
        for (move in moves) {
            val table = jdkTable.allJdks.asList()
            // Asked again, after the repair and whatever the user did on the pages while the versions were read.
            val chosen = stillChosen(move, table, models)
            val taken = ErlangMoveChoice.taken(table, chosen, models)
            // After the Apply: a page with edits still open applies later.
            val renames = ErlangMoveChoice.renames(chosen, move.was, move.erlangSdk.homePath, taken, pagesApplyLater = true)
            val (onPages, inTable) = renames.partition { (sdk, _) -> sdk.onPage }
            for ((sdk, name) in onPages) sdk.page!!.followTo(name)
            if (inTable.isEmpty()) continue

            val renamed = mutableListOf<Pair<String, String>>()
            WriteAction.run<Throwable> {
                for ((sdk, name) in inTable) {
                    val key = sdk.key
                    val old = key.name
                    // As a model's Apply writes it: a commit of the table SDK's own modificator fires `jdkNameChanged`
                    // while the SDK still reads its old name.
                    jdkTable.updateJdk(key, key.clone().also { commitOntoCopy(it) { this.name = name } })
                    renamed += old to name
                    for (model in models) {
                        val copy = model.projectSdks[key]?.takeIf { it.name == old } ?: continue
                        commitOntoCopy(copy) { this.name = name }
                        renamedCopies += Triple(model, copy, old)
                    }
                }
            }
            val home = move.erlangSdk.homePath
            if (move.erlangSdk.sdkType !is Type && home != null) told += Moved(move.erlangSdk.name, home, renamed)
        }
        for ((model, copy, old) in renamedCopies) model.multicaster.sdkChanged(copy, old)
        if (told.isNotEmpty()) SdkNotices.tellMoved(told)
    }
}
