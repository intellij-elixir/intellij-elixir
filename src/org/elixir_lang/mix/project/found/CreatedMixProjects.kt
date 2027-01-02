package org.elixir_lang.mix.project.found

import com.intellij.openapi.application.readAction
import com.intellij.openapi.application.readActionBlocking
import com.intellij.openapi.components.Service
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.project.Project
import com.intellij.openapi.roots.ProjectRootManager
import com.intellij.openapi.vfs.VirtualFile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.elixir_lang.mix.Project.foldersScanned
import org.elixir_lang.mix.sync.HeldUntilPublished
import org.elixir_lang.validContentRoots
import org.jetbrains.annotations.TestOnly
import java.nio.file.Path
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicLong
import kotlin.io.path.invariantSeparatorsPathString
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource

/**
 * Gives each Mix project created, copied, moved or renamed in the open [project], or in a content root added to it, its
 * module once the changes settle ([SETTLE]), as [OpenScan] does for one added while it was closed.
 */
@Service(Service.Level.PROJECT)
class CreatedMixProjects(private val project: Project, private val scope: CoroutineScope) {
    private class Queued(val folder: VirtualFile, val change: FolderChange, val at: TimeMark = TimeSource.Monotonic.markNow())

    private val queue = ConcurrentLinkedQueue<Queued>()

    private val answers = ConcurrentLinkedQueue<OfferAnswer>()

    /** Whether [wake] was called since the queue was last read. */
    private val changed = Channel<Unit>(Channel.CONFLATED)

    /** How many times [wake] was called, and how many of those are dealt with, for [awaitIdle]. */
    private val told = AtomicLong()
    private val dealtWith = MutableStateFlow(-1L)

    private val unread = UnreadModules(project)

    /** The folders of the [holding] calls that are running, by system-independent path. */
    private val beingMade = CopyOnWriteArrayList<String>()

    /** What [onceStarted] keeps until [startAfter]. */
    private val held = HeldUntilPublished<() -> Unit>()

    /** Every content root scanned so far, so that one that goes and comes back isn't new. */
    private val seenRoots = HashSet<VirtualFile>()

    /**
     * Deals with the changes told of so far, and from now on, once [openScan] is done, so that no two scans make modules
     * at once. It gives the folders it made modules for.
     */
    internal suspend fun startAfter(openScan: suspend () -> List<VirtualFile>) {
        // In one read action, so that no change told of meanwhile goes before those held.
        readActionBlocking { held.take()?.forEach { act -> act() } }
        // Read before the scan, which can miss a folder attached while it runs, and by URL, as on a first open the VFS
        // may hold none of them yet.
        val urls = readAction { ProjectRootManager.getInstance(project).contentRootUrls.toSet() }
        unread.note()
        val made = openScan()
        seenRoots += made + contentRoots().filter { it.url in urls }
        scope.launch { serve() }
    }

    /**
     * Runs [act], which reads the project's settings or modules, now, or before the scan at open where that is still to
     * come: a listener hears of changes before the project can be read. Called inside the event's write action.
     */
    internal fun onceStarted(act: () -> Unit) {
        if (!held.hold(act)) act()
    }

    /** Tells of [change] to [folder]. */
    internal fun folderChanged(folder: VirtualFile, change: FolderChange) {
        if (!isOnDisk(folder.url)) return
        queue += Queued(folder, change)
        wake()
    }

    /** Tells that [project]'s content roots may have changed. */
    internal fun rootsChanged() = wake()

    /** Has [answer] done ([FoundProjects.answer]), before any change that waits to settle. */
    internal fun answer(answer: OfferAnswer) {
        answers += answer
        wake()
    }

    private fun wake() {
        told.incrementAndGet()
        changed.trySend(Unit)
    }

    /** Runs [act], which makes a Mix project at [location], and makes no module there until it ends. */
    internal suspend fun holding(location: Path, act: suspend () -> Unit) {
        val folder = location.invariantSeparatorsPathString
        beingMade += folder
        try {
            act()
        } finally {
            beingMade -= folder
            wake()
        }
    }

    /** Whether [folder] is in a Mix project that a [holding] call is making. */
    internal fun isBeingMade(folder: VirtualFile): Boolean = beingMade.any { Umbrellas.isAtOrUnder(folder.path, it) }

    private suspend fun serve() {
        val waiting = HashMap<VirtualFile, FolderChange>()
        var waitsFor: String? = null
        var last: TimeMark = TimeSource.Monotonic.markNow()

        while (true) {
            val target = told.get()
            unread.note()
            val queued = generateSequence(queue::poll).toList()
            val scanned = foldersScanned(project, queued.mapTo(HashSet(), Queued::folder))
            val kept = queued.filter { it.folder in scanned } +
                contentRoots().filter(seenRoots::add).map { Queued(it, FolderChange.CREATED) }
            // Only what a scan goes into holds up the pass: a compile can go on writing below `_build`.
            for (change in kept) {
                waiting.merge(change.folder, change.change, ::minOf)
                last = change.at
            }

            val isAnswered = answers.isNotEmpty()
            val left = SETTLE - last.elapsedNow()
            when {
                (waiting.isEmpty() || beingMade.isNotEmpty()) && !isAnswered -> {
                    dealtWith.value = target
                    changed.receive()
                }
                left.isPositive() && !isAnswered -> withTimeoutOrNull(left) { changed.receive() }
                else -> {
                    val file = unread.first()
                    when {
                        file != null -> {
                            if (file != waitsFor) LOG.info("New Mix projects wait for the module in $file, which modules.xml lists, to load")
                            dealtWith.value = target
                            changed.receive()
                        }
                        isAnswered -> seenRoots += FoundProjects(project).answer(answers.remove())
                        else -> {
                            seenRoots += FoundProjects(project).makeNew(FolderChanges(waiting.toMap()))
                            waiting.clear()
                        }
                    }
                    waitsFor = file
                }
            }
        }
    }

    private suspend fun contentRoots(): List<VirtualFile> =
        readAction { project.validContentRoots() }.filter { isOnDisk(it.url) }

    /**
     * Returns once the scan at open is done, and every change or answer told of before the call is dealt with,
     * or waits for a module to load or for [holding] to end.
     */
    @TestOnly
    internal suspend fun awaitIdle() {
        val target = told.get()
        dealtWith.first { it >= target }
    }

    private companion object {
        val LOG = logger<CreatedMixProjects>()

        val SETTLE = 500.milliseconds
    }
}

/** What happened to a folder. Where one had several of these happen, the first here says what is new. */
internal enum class FolderChange {
    /** Made, copied, or moved in from outside every content root with none in it; or it became a content root. */
    CREATED,

    /** Renamed, or moved in any other way. */
    MOVED,

    /** It got its `mix.exs`. */
    GAINED_MIX_EXS,

    /** It has a `mix.exs`, and got one of the files or folders that tell a Mix project from a fixture. */
    GAINED_PROJECTS_FILE,
}

/** The [changes] of one pass, by folder. */
internal class FolderChanges(private val changes: Map<VirtualFile, FolderChange>) {
    val folders: Set<VirtualFile> get() = changes.keys

    val created: Set<VirtualFile> get() = changes.filterValues { it == FolderChange.CREATED }.keys

    /**
     * Whether they make the Mix project in [folder] new. The nearest folder created or moved decides for those below it:
     * a move makes them new only where the list of seen projects says which were left out, so in a project it was
     * [seeded] for. What an umbrella gains makes its apps new too, as some are found only once it is: [umbrellas] are those
     * [folder] is an app of. An [offered] project is never new by a file it or its umbrella gains beside its `mix.exs`.
     */
    fun makeNew(folder: VirtualFile, umbrellas: Set<VirtualFile>, offered: Collection<VirtualFile>, seeded: Boolean): Boolean {
        val own = changes[folder]
        if (own != null && own != FolderChange.GAINED_PROJECTS_FILE) return true

        val above = generateSequence(folder.parent, VirtualFile::getParent).mapNotNull(changes::get)
            .firstOrNull { it < FolderChange.GAINED_MIX_EXS }
        if (above == FolderChange.CREATED || above == FolderChange.MOVED && seeded) return true

        return folder !in offered && (own != null || umbrellas.any { umbrella ->
            val gained = changes[umbrella]
            gained == FolderChange.GAINED_MIX_EXS || gained == FolderChange.GAINED_PROJECTS_FILE && umbrella !in offered
        })
    }
}
