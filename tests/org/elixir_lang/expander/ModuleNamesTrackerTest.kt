package org.elixir_lang.expander

import com.intellij.openapi.application.ReadAction
import com.intellij.openapi.application.WriteAction
import com.intellij.openapi.command.WriteCommandAction
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.progress.EmptyProgressIndicator
import com.intellij.openapi.progress.ProcessCanceledException
import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.util.ModificationTracker
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.PsiDocumentManager
import com.intellij.psi.PsiFile
import com.intellij.psi.util.CachedValueProvider
import com.intellij.psi.util.CachedValuesManager
import com.intellij.testFramework.DumbModeTestUtils
import com.intellij.util.concurrency.AppExecutorUtil
import org.elixir_lang.PlatformTestCase
import org.elixir_lang.junit.HANG_LIMIT
import org.elixir_lang.junit.hold
import org.elixir_lang.psi.ElixirFile
import java.util.Collections
import java.util.concurrent.Callable
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit.SECONDS
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

class ModuleNamesTrackerTest : PlatformTestCase() {
    fun testTypingInABodyDoesNotMove() {
        val file = myFixture.addFileToProject("a.ex", "defmodule A do\n  def f, do: 1\nend\n")
        val before = count()

        val body = "defmodule A do\n  def f, do: 1".length

        " + 2 * (3 - 4) |> Enum.map(fn x -> x * 2 end) |> g()".forEachIndexed { i, c -> type(file, body + i, "$c") }

        assertEquals(before, count())
    }

    fun testRenamingAModuleMoves() {
        val file = myFixture.addFileToProject("a.ex", "defmodule A do\nend\n")
        val before = count()

        type(file, "defmodule A".length, "B")

        assertTrue(count() > before)
    }

    fun testANestedModuleMoves() {
        val file = myFixture.addFileToProject("a.ex", "defmodule A do\nend\n")
        val before = count()

        type(file, "defmodule A do\n".length, "  defmodule N do\n  end\n")

        assertTrue(count() > before)
    }

    fun testAModuleInAFileWithNoneMoves() {
        val file = myFixture.addFileToProject("a.ex", "x = 1\n")
        val before = count()

        type(file, "x = 1\n".length, "defmodule M do\nend\n")

        assertTrue(count() > before)
    }

    fun testAProtocolAndAnImplementationMove() {
        val file = myFixture.addFileToProject("a.ex", "x = 1\n")
        val before = count()

        type(file, "x = 1\n".length, "defprotocol P do\nend\n")
        val afterProtocol = count()
        type(file, file.textLength, "defimpl P, for: Atom do\nend\n")

        assertTrue(afterProtocol > before)
        assertTrue(count() > afterProtocol)
    }

    fun testTypingAgainAfterAMoveDoesNotMove() {
        val file = myFixture.addFileToProject("a.ex", "defmodule A do\n  def f, do: 1\nend\n")

        type(file, "defmodule A".length, "B")
        val moved = count()
        type(file, "defmodule AB do\n  def f, do: 1".length, " + 1")

        assertEquals(moved, count())
    }

    fun testSavingAnEditDoesNotMove() {
        val file = myFixture.addFileToProject("a.ex", "defmodule A do\n  def f, do: 1\nend\n")
        type(file, "defmodule A do\n  def f, do: 1".length, " + 1")
        val before = count()

        saveAll()

        assertEquals(before, count())
    }

    /** A name coming or going in a root directory moves the root's listing. */
    fun testANameInARootMovesItsListing() {
        val listing = ModuleNamesTracker.getInstance(project).listing("/")
        val root = generateSequence(myFixture.tempDirFixture.getFile("")!!) { it.parent }.last()
        assertEquals("/", root.path)
        // As a wildcard's listing of the root reads it, so its children are known and a name created there is an event.
        root.children
        val before = listing.modificationCount
        val file = WriteAction.computeAndWait<VirtualFile, Throwable> { root.createChildData(this, "rooted.ex") }
        val created = listing.modificationCount

        WriteAction.runAndWait<Throwable> { file.delete(this) }

        assertTrue("created", created > before)
        assertTrue("deleted", listing.modificationCount > created)
    }

    fun testAModuleWrittenOnDiskToAFileWithNoPsiMoves() {
        val file = myFixture.addFileToProject("a.ex", "defmodule A do\nend\n").virtualFile
        assertTrue("a.ex has no PSI", psiLetGo(project, file))
        val before = count()

        WriteAction.runAndWait<Throwable> {
            file.setBinaryContent("defmodule A do\nend\n\ndefmodule B do\nend\n".toByteArray())
        }

        assertTrue(count() > before)
    }

    /** The module a `use` or `@before_compile` names is not one the file defines. */
    fun testAnInjectingCallWrittenOnDiskToAFileWithNoPsiMovesNoNameItNames() {
        val file = myFixture.addFileToProject("a.ex", "defmodule A do\nend\n").virtualFile
        assertTrue("a.ex has no PSI", psiLetGo(project, file))
        val tracker = ModuleNamesTracker.getInstance(project)
        val a = tracker.name("Elixir.A")
        val foo = tracker.name("Elixir.Foo")
        val aBefore = count(a)
        val fooBefore = count(foo)

        WriteAction.runAndWait<Throwable> {
            file.setBinaryContent("defmodule A do\n  use Foo\n  @before_compile Foo\nend\n".toByteArray())
        }

        assertTrue("A moved", count(a) > aBefore)
        assertEquals(fooBefore, count(foo))
    }

    fun testAFileDeletedAfterAnEditIsNotRead() {
        val file = myFixture.addFileToProject("a.ex", "defmodule A do\nend\n")
        type(file, "defmodule A".length, "B")

        WriteAction.runAndWait<Throwable> { file.virtualFile.delete(this) }

        count()
    }

    fun testDeletedFileReleased() {
        val file = myFixture.addFileToProject("a.ex", "defmodule A do\nend\n")
        val nested = myFixture.addFileToProject("dir/b.ex", "defmodule B do\nend\n")
        val tracker = ModuleNamesTracker.getInstance(project)
        type(file, "defmodule A".length, "B")
        type(nested, "defmodule B".length, "C")
        count()
        assertEquals(setOf(file.virtualFile, nested.virtualFile), tracker.named)

        WriteAction.runAndWait<Throwable> { file.virtualFile.delete(this) }
        assertEquals("a deleted file", setOf(nested.virtualFile), tracker.named)

        WriteAction.runAndWait<Throwable> { nested.virtualFile.parent.delete(this) }
        assertEquals("a file in a deleted directory", emptySet<Any>(), tracker.named)
    }

    fun testTwoReadersNameAFileOnce() {
        val gate = Gate()
        val named = ConcurrentLinkedQueue<VirtualFile>()
        val tracker = tracker(naming = { named += it; gate.hold(); namesOf(it) })
        val a = myFixture.addFileToProject("a.ex", "").virtualFile

        readTwiceWhileHeld(tracker, gate)

        assertEquals(listOf(a), named.toList())
    }

    fun testAReaderFindingAFileClaimedReturnsWithoutWaiting() {
        val gate = Gate()
        val tracker = tracker(naming = { gate.hold(); namesOf(it) })
        myFixture.addFileToProject("a.ex", "")

        assertASecondReaderGoesOn(tracker, gate)
    }

    fun testTwoReadersNameAChangedFileOnce() {
        val gate = Gate()
        val named = ConcurrentLinkedQueue<VirtualFile>()
        val renamed = renamedAfterARead { named += it; gate.hold() }

        readTwiceWhileHeld(renamed.tracker, gate)

        assertEquals("moves of AB", renamed.before + 1, renamed.tracker.name("Elixir.AB").modificationCount)
        assertEquals(listOf(renamed.file), named.toList())
    }

    fun testAReaderFindingAChangedFileClaimedReturnsWithoutWaiting() {
        val gate = Gate()
        val renamed = renamedAfterARead { gate.hold() }

        assertASecondReaderGoesOn(renamed.tracker, gate)
    }

    fun testAnArrivedDirectoryIsWalkedOnceAndTheSecondReaderDoesNotWait() {
        val x = myFixture.addFileToProject("d/x.ex", "").virtualFile
        val d = x.parent
        val e = myFixture.tempDirFixture.findOrCreateDir("e")
        val gate = Gate()
        val walks = AtomicInteger()
        val named = ConcurrentLinkedQueue<VirtualFile>()
        val tracker = tracker(
            naming = { named += it; namesOf(it) },
            walk = { directory, found ->
                walks.incrementAndGet()
                gate.hold()
                ModuleNamesTracker.walkFiles(directory, found)
            },
        )
        WriteAction.runAndWait<Throwable> { d.move(this, e) }

        assertASecondReaderGoesOn(tracker, gate, "walks d", "walking d")
        count(tracker)

        assertEquals("walks of d", 1, walks.get())
        assertEquals(listOf(x), named.toList())
    }

    fun testACancelLeavesTheRestWaitingAndTheNextReadNamesThem() {
        val indicator = EmptyProgressIndicator()
        val named = Collections.synchronizedList(ArrayList<VirtualFile>())
        val tracker = tracker(naming = {
            named += it
            if (named.size == 2) {
                indicator.cancel()
                ProgressManager.checkCanceled()
            }
            namesOf(it)
        })
        val atoms = listOf("Elixir.A", "Elixir.B", "Elixir.C")
        val before = atoms.associateWith { tracker.name(it).modificationCount }
        val files = listOf("a", "b", "c").map { myFixture.addFileToProject("$it.ex", "").virtualFile }

        try {
            ProgressManager.getInstance().runProcess({ count(tracker) }, indicator)
            fail("the read is cancelled")
        } catch (_: ProcessCanceledException) {
        }
        val firstRead = named.toList()
        assertEquals("named before the cancel", 2, firstRead.size)

        count(tracker)

        assertEquals("named by the next read", (files - firstRead.first()).toSet(), named.drop(2).toSet())
        assertEquals("named by the next read, once each", 2, named.size - 2)
        assertEquals(
            "each name moved once",
            atoms.associateWith { before.getValue(it) + 1 },
            atoms.associateWith { tracker.name(it).modificationCount },
        )
    }

    fun testACancelInDumbModeLeavesNoNameUnmoved() {
        val named = ConcurrentLinkedQueue<VirtualFile>()
        val tracker = tracker(naming = { named += it; namesOf(it) })
        val atoms = listOf("Elixir.A", "Elixir.B")
        val before = atoms.associateWith { tracker.name(it).modificationCount }

        DumbModeTestUtils.runInDumbModeSynchronously(project) {
            listOf("a", "b").forEach { myFixture.addFileToProject("$it.ex", "") }
            // The second file's check, after the first is taken.
            assertCancelledIn(ModuleNamesTracker::class.java.name, "claiming", 2) { count(tracker) }
        }
        count(tracker)

        assertEquals("files left to the next read", 1, named.size)
        assertEquals(
            "names moved",
            atoms,
            atoms.filter { tracker.name(it).modificationCount != before.getValue(it) },
        )
    }

    fun testAnAskerPathHashingNegativeHoldsWhatIsHeldOnIt() {
        val directory = myFixture.tempDirFixture.findOrCreateDir("p").path
        // The fixture's directory changes the hash, so the name is found here.
        val name = generateSequence(0) { it + 1 }.map { "f$it.ex" }.first { "$directory/$it".hashCode() < 0 }
        val file = myFixture.addFileToProject("p/$name", "").virtualFile
        assertTrue("${file.path} hashes negative", file.path.hashCode() < 0)
        val askerPath = ModuleNamesTracker.getInstance(project).askerPath(file)

        assertTrue("askerPath's count is non-negative", askerPath.modificationCount >= 0)
        assertHolds(askerPath)
    }

    fun testAnAskerMovedToAPathOfTheSameHashMoves() {
        val file = myFixture.addFileToProject("Aa/x.ex", "").virtualFile
        val to = myFixture.tempDirFixture.findOrCreateDir("BB")
        assertEquals("the two paths hash alike", file.path.hashCode(), "${to.path}/x.ex".hashCode())
        val askerPath = ModuleNamesTracker.getInstance(project).askerPath(file)
        val before = askerPath.modificationCount

        WriteAction.runAndWait<Throwable> { file.move(this, to) }

        assertFalse("askerPath moved with the asker", askerPath.modificationCount == before)
    }

    fun testTwoNamesDifferingInCaseUnderAWslPathStayTwo() {
        val tracker = ModuleNamesTracker.getInstance(project)

        // A WSL distro's file system is case-sensitive even where the host's isn't.
        assertNotSame(tracker.path("//wsl.localhost/Ubuntu/p/lib/Foo.ex"), tracker.path("//wsl.localhost/Ubuntu/p/lib/foo.ex"))
    }

    fun testALightAskerHoldsWhatIsHeldOnIt() {
        assertHolds(ModuleNamesTracker.getInstance(project).askerPath(null))
    }

    fun testADirectoryMovedOrRenamedOutsideTheProjectIsNotWalked() {
        val walks = AtomicInteger()
        val tracker = tracker(naming = ::namesOf, walk = { directory, found -> walks.incrementAndGet(); ModuleNamesTracker.walkFiles(directory, found) })
        outside("elsewhere") { outside ->
            val (d, e) = WriteAction.computeAndWait<Pair<VirtualFile, VirtualFile>, Throwable> {
                outside.createChildDirectory(this, "d").also { it.createChildData(this, "x.ex") } to outside.createChildDirectory(this, "e")
            }
            count(tracker)
            WriteAction.runAndWait<Throwable> { d.move(this, e) }
            WriteAction.runAndWait<Throwable> { e.rename(this, "f") }
            count(tracker)

            assertEquals("walks", 0, walks.get())
        }
    }

    fun testADirectoryMovedOutOfTheProjectIsWalked() {
        val named = ConcurrentLinkedQueue<VirtualFile>()
        val tracker = tracker(naming = { named += it; namesOf(it) })
        val x = myFixture.addFileToProject("d/x.ex", "").virtualFile
        outside("elsewhere") { outside ->
            count(tracker)
            named.clear()
            WriteAction.runAndWait<Throwable> { x.parent.move(this, outside) }
            count(tracker)

            assertEquals(listOf(x), named.toList())
        }
    }

    fun testAFileWrittenOutsideTheProjectIsNotNamed() {
        val named = ConcurrentLinkedQueue<VirtualFile>()
        val tracker = tracker(naming = { named += it; namesOf(it) })
        outside("outside") { outside ->
            val a = WriteAction.computeAndWait<VirtualFile, Throwable> { outside.createChildData(this, "a.ex") }
            count(tracker)
            WriteAction.runAndWait<Throwable> { a.setBinaryContent("defmodule A do\nend\n".toByteArray()) }
            count(tracker)

            assertEquals(emptyList<VirtualFile>(), named.toList())
        }
    }

    /** Holds the thread calling [hold] until [open] is counted down, after counting down [entered]. */
    private class Gate {
        val entered = CountDownLatch(1)
        val open = CountDownLatch(1)

        fun hold() {
            entered.countDown()
            check(open.hold()) { "the gate never opened" }
        }
    }

    /** [file] and [tracker] after [file]'s module was renamed; [before] is the new name's count before that. */
    private class Renamed(val tracker: ModuleNamesTracker, val file: VirtualFile, val before: Long)

    /** Renames `a.ex`'s module from `A` to `AB` after a tracker has read it; [onNaming] runs on each PSI naming after that. */
    private fun renamedAfterARead(onNaming: (VirtualFile) -> Unit): Renamed {
        // The edit itself names the PSI, on this thread.
        val armed = AtomicBoolean()
        val tracker = tracker(
            naming = ::namesOf,
            psiNaming = {
                if (armed.get()) onNaming(it.virtualFile)
                ModuleNamesTracker.psiNames(it)
            },
        )
        val file = myFixture.addFileToProject("a.ex", "defmodule A do\nend\n")
        count(tracker)
        val before = tracker.name("Elixir.AB").modificationCount

        type(file, "defmodule A".length, "B")
        armed.set(true)

        return Renamed(tracker, file.virtualFile, before)
    }

    /** Starts a second read of [tracker] while a first is held at [gate] naming a.ex, then lets both finish. */
    private fun readTwiceWhileHeld(tracker: ModuleNamesTracker, gate: Gate) {
        lateinit var second: Future<Long>
        whileAReadIsHeld(tracker, gate, "names a.ex") {
            second = read(tracker)
            // Long enough for the second to name a.ex too, if it would.
            try {
                second.get(5, SECONDS)
            } catch (_: TimeoutException) {
            }
        }
        second.get(HANG_LIMIT.inWholeSeconds, SECONDS)
        count(tracker)
    }

    /** While a first read of [tracker] is held at [gate], [doing], a second read returns: it goes on without the first's work. */
    private fun assertASecondReaderGoesOn(
        tracker: ModuleNamesTracker,
        gate: Gate,
        doing: String = "names a.ex",
        stillDoing: String = "naming a.ex",
    ) {
        whileAReadIsHeld(tracker, gate, doing) { first ->
            read(tracker).get(HANG_LIMIT.inWholeSeconds, SECONDS)
            assertFalse("the first reader is still $stillDoing", first.isDone)
        }
    }

    /** Runs [body] while a first read of [tracker] is held at [gate], [doing], then lets that read finish. */
    private fun whileAReadIsHeld(
        tracker: ModuleNamesTracker,
        gate: Gate,
        doing: String,
        body: (first: Future<Long>) -> Unit,
    ) {
        val first = read(tracker)
        try {
            assertTrue("the first reader $doing", gate.entered.await(HANG_LIMIT.inWholeSeconds, SECONDS))
            body(first)
        } finally {
            gate.open.countDown()
        }
        first.get(HANG_LIMIT.inWholeSeconds, SECONDS)
    }

    /** A tracker naming each file by [naming], its PSI by [psiNaming], and walking each arrived directory by [walk]. */
    private fun tracker(
        naming: (VirtualFile) -> Set<String>,
        walk: (VirtualFile, (VirtualFile) -> Unit) -> Unit = ModuleNamesTracker.Companion::walkFiles,
        psiNaming: (ElixirFile) -> Set<String> = ModuleNamesTracker.Companion::psiNames,
    ): ModuleNamesTracker =
        ModuleNamesTracker(project, naming, walk, psiNaming).also { Disposer.register(testRootDisposable, it) }

    /** Runs [body] on a directory named [name] beside the project's, deleted after. */
    private fun outside(name: String, body: (VirtualFile) -> Unit) {
        val directory = WriteAction.computeAndWait<VirtualFile, Throwable> {
            myFixture.tempDirFixture.getFile("")!!.parent.createChildDirectory(this, name)
        }
        try {
            body(directory)
        } finally {
            WriteAction.runAndWait<Throwable> { directory.delete(this) }
        }
    }

    /** A value held on [tracker] is the same at two reads. */
    private fun assertHolds(tracker: ModificationTracker) {
        val held = CachedValuesManager.getManager(project).createCachedValue { CachedValueProvider.Result.create(Any(), tracker) }

        assertSame(held.value, held.value)
    }

    /** `a.ex` defines `A`. */
    private fun namesOf(file: VirtualFile): Set<String> = setOf(file.nameWithoutExtension.uppercase())

    private fun read(tracker: ModuleNamesTracker): Future<Long> =
        AppExecutorUtil.getAppExecutorService().submit(Callable { count(tracker) })

    private fun count(tracker: ModificationTracker): Long =
        ReadAction.computeBlocking<Long, Throwable> { tracker.modificationCount }

    private fun count(): Long = count(ModuleNamesTracker.getInstance(project))

    private fun saveAll() {
        WriteAction.runAndWait<Throwable> { FileDocumentManager.getInstance().saveAllDocuments() }
    }

    private fun type(file: PsiFile, offset: Int, text: String) {
        val manager = PsiDocumentManager.getInstance(project)
        val document = manager.getDocument(file)!!

        WriteCommandAction.runWriteCommandAction(project) {
            document.insertString(offset, text)
            manager.commitDocument(document)
        }
    }
}
