package org.elixir_lang.sdk.elixir

import com.intellij.testFramework.common.runAll
import com.intellij.util.xmlb.XmlSerializer
import org.elixir_lang.PlatformTestCase
import org.elixir_lang.sdk.SdkFixtures

/** The machine's record of Elixir SDK renames, which a reference to an old name is followed through. */
class SdkRenamesTest : PlatformTestCase() {
    private lateinit var table: SdkFixtures.TableSnapshot

    override fun setUp() {
        super.setUp()
        table = SdkFixtures.TableSnapshot()
        SdkFixtures.clearRenames()
    }

    override fun tearDown() = runAll(
        { table.restore() },
        { super.tearDown() },
    )

    fun testARenameIsRecordedOldToNew() {
        renames().record("Old Elixir", "New Elixir")

        assertEquals("New Elixir", renames().follow("Old Elixir"))
    }

    fun testALaterRenameOfTheSameNameReplacesTheEarlier() {
        renames().record("Reused Elixir", "First Elixir")
        renames().record("Reused Elixir", "Second Elixir")

        assertEquals("Second Elixir", renames().follow("Reused Elixir"))
    }

    fun testARenameIsFollowedToItsLastName() {
        renames().record("First name", "Second name")
        renames().record("Second name", "Third name")

        assertEquals("Third name", renames().follow("First name"))
    }

    /** [SdkRenames.record] makes no cycle, so only a saved record can hold one. */
    fun testACycleIsFollowedToNothing() {
        renames().loadState(SdkRenames.State().apply {
            renames.addAll(listOf(SdkRenames.Rename("One way", "Other way"), SdkRenames.Rename("Other way", "One way")))
        })

        assertNull(renames().follow("One way"))
        assertNull(renames().follow("Other way"))
    }

    fun testARenameBackIsFollowedFromTheNameRenamedAway() {
        renames().record("Back and", "Forth")
        renames().record("Forth", "Back and")

        assertEquals("Back and", renames().follow("Forth"))
    }

    fun testEveryNameOfARenameRoundIsFollowedToItsLastName() {
        renames().record("Round one", "Round two")
        renames().record("Round two", "Round three")
        renames().record("Round three", "Round one")

        assertEquals("Round one", renames().follow("Round two"))
        assertEquals("Round one", renames().follow("Round three"))
        assertNull(renames().follow("Round one"))
    }

    fun testANameARenameTakesAgainStillLeadsOnFromWhatReachedIt() {
        renames().record("Taken first", "Taken middle")
        renames().record("Taken middle", "Taken last")
        renames().record("Taken other", "Taken middle")

        assertEquals("Taken last", renames().follow("Taken first"))
        assertEquals("Taken middle", renames().follow("Taken other"))
        assertNull(renames().follow("Taken middle"))
    }

    fun testANameAnAddedSdkTakesAndRenamesStillLeadsOnFromWhatReachedIt() {
        renames().record("Added first", "Added middle")
        renames().record("Added middle", "Added last")
        renames().record("Added middle", "Added elsewhere")

        assertEquals("Added last", renames().follow("Added first"))
        assertEquals("Added elsewhere", renames().follow("Added middle"))
    }

    fun testADeletedSdksRenamesFollowNowhere() {
        renames().record("Deleted first", "Deleted middle")
        renames().record("Deleted middle", "Deleted last")
        renames().record("Kept old", "Kept new")

        renames().forget("Deleted last")

        assertNull(renames().follow("Deleted first"))
        assertNull(renames().follow("Deleted middle"))
        assertEquals("Kept new", renames().follow("Kept old"))
    }

    /** An SDK added under a name the record still forwards, then deleted. */
    fun testADeletedSdksOwnNameForwardsNowhere() {
        renames().record("Added over", "Renamed from it")

        renames().forget("Added over")

        assertNull(renames().follow("Added over"))
    }

    /** An SDK added under a name a renamed SDK passed through, then deleted. */
    fun testADeletedSdkLeavesTheRenamesThroughItsNameLeadingOn() {
        renames().record("Passed first", "Passed through")
        renames().record("Passed through", "Passed last")

        renames().forget("Passed through")

        assertEquals("Passed last", renames().follow("Passed first"))
        assertNull(renames().follow("Passed through"))
    }

    fun testANameNeverRenamedIsFollowedToNothing() {
        renames().record("Renamed Elixir", "Its new name")

        assertNull(renames().follow("Never renamed"))
    }

    fun testTheRecordSurvivesItsState() {
        renames().record("Saved old", "Saved new")

        val element = XmlSerializer.serialize(renames().state)
        val restored = SdkRenames().apply { loadState(XmlSerializer.deserialize(element, SdkRenames.State::class.java)) }

        assertEquals("Saved new", restored.follow("Saved old"))
    }

    fun testAnErlangSdkRenameIsNotRecorded() {
        SdkFixtures.register(SdkFixtures.erlangSdk("Listened Erlang", SdkFixtures.erlangHomeWithEbin("27", "27.3.4")))

        SdkFixtures.renameInTable("Listened Erlang", "Listened Erlang renamed")

        assertNull(renames().follow("Listened Erlang"))
    }

    private fun renames(): SdkRenames = SdkRenames.getInstance()
}
