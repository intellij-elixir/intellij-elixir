package org.elixir_lang.sdk.erlang_dependent

import com.intellij.icons.AllIcons
import com.intellij.openapi.application.WriteAction
import com.intellij.openapi.options.ConfigurationException
import com.intellij.openapi.options.ex.ConfigurableCardPanel
import com.intellij.openapi.projectRoots.ProjectJdkTable
import com.intellij.openapi.projectRoots.Sdk
import com.intellij.openapi.projectRoots.SdkModel
import com.intellij.openapi.projectRoots.SdkModificator
import com.intellij.openapi.roots.OrderRootType
import com.intellij.openapi.projectRoots.impl.ProjectJdkImpl
import com.intellij.openapi.roots.ui.configuration.ProjectJdksConfigurable
import com.intellij.openapi.roots.ui.configuration.ProjectStructureConfigurable
import com.intellij.openapi.roots.ui.configuration.SdkComboBox
import com.intellij.openapi.roots.ui.configuration.SdkListItem
import com.intellij.openapi.roots.ui.configuration.projectRoot.ProjectSdksModel
import com.intellij.openapi.ui.ComboBox
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.util.io.FileUtil
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.testFramework.common.runAll
import com.intellij.ui.components.JBCheckBox
import com.intellij.ui.navigation.History
import com.intellij.ui.navigation.Place
import com.intellij.util.ui.UIUtil
import org.elixir_lang.PlatformTestCase
import org.elixir_lang.facet.sdk.Editor
import org.elixir_lang.sdk.ProcessOutput
import org.elixir_lang.sdk.SdkFixtures
import org.elixir_lang.sdk.SdkFixtures.codePaths
import org.elixir_lang.sdk.SdkFixtures.codePathsUnder
import org.elixir_lang.sdk.SdkFixtures.paths
import org.elixir_lang.sdk.choice.dispatchForAWhile
import org.elixir_lang.sdk.elixir.ElixirSdkPathConfigurator
import org.elixir_lang.sdk.elixir.SdkList
import java.io.File
import javax.swing.JComponent
import javax.swing.JLabel
import org.elixir_lang.sdk.erlang.Type as ErlangSdkType
import org.elixir_lang.sdk.elixir.Type as ElixirSdkType

/** The Elixir SDK page's Erlang pairing combo, on both families' pages: it writes a pairing only after the user picks one. */
class AdditionalDataConfigurableTest : PlatformTestCase() {
    private val opened = mutableListOf<AdditionalDataConfigurable>()
    private lateinit var table: SdkFixtures.TableSnapshot

    override fun setUp() {
        super.setUp()
        table = SdkFixtures.TableSnapshot()
    }

    override fun tearDown() = runAll(
        { ProcessOutput.isSmallIdeOverride = null },
        { opened.forEach(AdditionalDataConfigurable::disposeUIResources) },
        { table.restore() },
        { super.tearDown() },
    )

    fun testAPairingResolvedByHomeIsNotModified() {
        val renamed = erlang("Combo renamed Erlang", "27", "27.3.4")
        val model = model(renamed, paired("Combo by home", "Combo old Erlang name", renamed.homePath!!))
        val page = open(model, "Combo by home")

        assertFalse("nothing was picked", page.configurable.isModified)
    }

    fun testApplyWithoutAPickWritesNothing() {
        val renamed = erlang("Combo unpicked Erlang", "27", "27.3.4")
        val model = model(renamed, paired("Combo unpicked", "Combo stored Erlang name", renamed.homePath!!))
        val page = open(model, "Combo unpicked")

        page.configurable.apply()

        assertEquals("Combo stored Erlang name", liveErlangName(page.elixirSdk))
    }

    fun testTheSuppressCheckboxAloneWritesOnlyTheFlag() {
        val renamed = erlang("Combo suppress Erlang", "27", "27.3.4")
        val model = model(renamed, paired("Combo suppress", "Combo suppress stored name", renamed.homePath!!))
        val page = open(model, "Combo suppress")

        page.suppress.isSelected = true
        page.configurable.apply()

        val data = page.elixirSdk.elixirAdditionalData!!
        assertTrue("the flag is written", data.isSuppressOtpMismatchWarning())
        assertEquals("the pairing is not", "Combo suppress stored name", data.getErlangSdkName())
    }

    fun testTheSuppressCheckboxIsWrittenWithNoAdditionalData() {
        val model = model(
            erlang("Combo no data suppress Erlang", "27", "27.3.4"),
            SdkFixtures.elixirSdk("Combo no data suppress", SdkFixtures.elixirHome("1.18.4")),
        )
        val page = open(model, "Combo no data suppress")

        page.suppress.isSelected = true
        page.configurable.apply()

        val data = page.elixirSdk.elixirAdditionalData!!
        assertTrue("the flag is written", data.isSuppressOtpMismatchWarning())
        assertNull("no Erlang is paired", data.getErlangSdkName())
    }

    fun testTheSuppressCheckboxModifiesThePageUntilApplied() {
        val erlang = erlang("Combo suppress cycle Erlang", "27", "27.3.4")
        val model = model(erlang, paired("Combo suppress cycle", erlang.name, erlang.homePath!!))
        val page = open(model, "Combo suppress cycle")

        page.suppress.isSelected = true
        assertTrue("a tick is a change to apply", page.configurable.isModified)
        page.configurable.apply()
        assertFalse("the tick is applied", page.configurable.isModified)

        page.suppress.isSelected = false
        assertTrue("an untick after the apply is a change to apply", page.configurable.isModified)
        page.configurable.apply()
        assertFalse(page.elixirSdk.elixirAdditionalData!!.isSuppressOtpMismatchWarning())
    }

    fun testAStoredSuppressionIsNotModified() {
        val erlang = erlang("Combo suppressed Erlang", "27", "27.3.4")
        val elixir = SdkFixtures.elixirSdk("Combo suppressed", SdkFixtures.elixirHome("1.18.4")).also { elixir ->
            val data = SdkFixtures.storedPairing(elixir, erlang.name, erlang.homePath)
            data.setSuppressOtpMismatchWarning(true)
            SdkFixtures.commit(elixir, data)
        }
        val page = open(model(erlang, elixir), "Combo suppressed")

        assertTrue("precondition: the checkbox shows the stored flag", page.suppress.isSelected)
        assertFalse(page.configurable.isModified)
    }

    fun testTickingAndUntickingTheSuppressCheckboxIsNotModified() {
        val erlang = erlang("Combo untick Erlang", "27", "27.3.4")
        val model = model(erlang, paired("Combo untick", erlang.name, erlang.homePath!!))
        val page = open(model, "Combo untick")

        page.suppress.isSelected = true
        page.suppress.isSelected = false

        assertFalse("the checkbox is back as it was", page.configurable.isModified)
    }

    fun testApplyAfterAPickWritesIt() {
        val first = erlang("Combo first Erlang", "27", "27.3.4")
        val second = erlang("Combo second Erlang", "26", "26.2.5")
        val model = model(first, second, paired("Combo picked", first.name, first.homePath!!))
        val page = open(model, "Combo picked")

        page.combo.selectedItem = model.findSdk(second.name)
        page.configurable.apply()

        assertEquals(second.name, liveErlangName(page.elixirSdk))
    }

    /**
     * A pick of the Erlang SDK the pairing names, when another Erlang SDK holds the stored home and so is shown: the pick
     * writes the named SDK's home, and the code paths follow it.
     */
    fun testPickingTheNamedErlangAtAnotherHomeMovesTheCodePaths() {
        val named = SdkFixtures.withCodePaths(erlang("Combo named Erlang", "27", "27.3.4"))
        val atStoredHome = SdkFixtures.withCodePaths(erlang("Combo stored home Erlang", "26", "26.2.5"))
        val elixir = paired("Combo named pick", named.name, atStoredHome.homePath!!)
        val model = model(named, atStoredHome, elixir)
        ElixirSdkPathConfigurator.configure(elixir, model)
        val page = open(model, elixir.name)
        assertEquals("precondition: the stored home's SDK is shown", atStoredHome.name, page.comboName)
        assertEquals("precondition: the stored home's code paths", codePaths(atStoredHome), codePathsUnder(elixir, atStoredHome.homePath!!))

        page.combo.selectedItem = model.findSdk(named.name)
        page.configurable.apply()

        assertEquals(named.homePath, page.elixirSdk.elixirAdditionalData?.getErlangSdkHomePath())
        assertEquals("the named SDK's code paths", codePaths(named), codePathsUnder(page.elixirSdk, named.homePath!!))
        assertEquals("the stored home's code paths", emptyList<String>(), codePathsUnder(page.elixirSdk, atStoredHome.homePath!!))
    }

    fun testApplyLeavesThePathsSetWhenItReturns() {
        val first = SdkFixtures.withCodePaths(erlang("Set at return first Erlang", "27", "27.3.4"))
        val second = SdkFixtures.withCodePaths(erlang("Set at return second Erlang", "26", "26.2.5"))
        val elixir = paired("Set at return", first.name, first.homePath!!)
        val model = model(first, second, elixir)
        ElixirSdkPathConfigurator.configure(elixir, model)
        val page = open(model, elixir.name)
        page.combo.selectedItem = model.findSdk(second.name)

        page.configurable.apply()

        SdkFixtures.assertCodePathsFollowed(page.elixirSdk, second, first.homePath!!)
    }

    fun testARootAddedBeforeARePairsApplyIsKept() {
        val named = SdkFixtures.withCodePaths(erlang("Re-pair added root Erlang", "27", "27.3.4"))
        val atStoredHome = SdkFixtures.withCodePaths(erlang("Re-pair added root stored Erlang", "26", "26.2.5"))
        val elixir = paired("Re-pair added root", named.name, atStoredHome.homePath!!)
        val model = model(named, atStoredHome, elixir)
        ElixirSdkPathConfigurator.configure(elixir, model)
        val page = open(model, elixir.name)
        val added = SdkFixtures.addedRoot()

        page.combo.selectedItem = model.findSdk(named.name)
        page.addRoot(added)
        page.commitListsAsOkDoes()
        page.configurable.apply()

        assertTrue("the added root", added in page.elixirSdk.rootProvider.getFiles(OrderRootType.CLASSES))
        assertEquals("the named SDK's code paths", codePaths(named), codePathsUnder(page.elixirSdk, named.homePath!!))
    }

    /** A pick at another home of an Erlang SDK only the dialog's model holds keeps the suppress flag applied with it. */
    fun testAPickOfAModelOnlyErlangAtAnotherHomeKeepsTheSuppressFlag() {
        val picked = erlang("Combo model-only Erlang", "27", "27.3.4")
        val stored = erlang("Combo model-only stored Erlang", "26", "26.2.5")
        val model = model(picked, stored, paired("Combo model-only pick", stored.name, stored.homePath!!))
        val page = open(model, "Combo model-only pick")

        page.suppress.isSelected = true
        page.combo.selectedItem = model.findSdk(picked.name)
        page.configurable.apply()

        val data = page.elixirSdk.elixirAdditionalData!!
        assertEquals("precondition: the pick is written", picked.homePath, data.getErlangSdkHomePath())
        assertTrue("the flag applied with the pick", data.isSuppressOtpMismatchWarning())
    }

    fun testTheSmallIdesEditorApplyWritesNoPairingUnasked() {
        val renamed = erlang("Combo editor Erlang", "27", "27.3.4")
        val model = model(renamed, paired("Combo editor", "Combo editor stored name", renamed.homePath!!))
        val elixirSdk = model.findSdk("Combo editor") as ProjectJdkImpl
        ProcessOutput.isSmallIdeOverride = true
        val editor = Editor(model, History(object : Place.Navigator {}), elixirSdk)
        ConfigurableCardPanel.createConfigurableComponent(editor)

        editor.apply()
        editor.disposeUIResources()

        assertEquals("Combo editor stored name", liveErlangName(elixirSdk))
    }

    fun testADeletedPairingsFirstErlangIsNotWritten() {
        // IDEA: the paired SDK removed from the dialog's model, whose Apply resets the page.
        val deleted = erlang("Combo deleted Erlang", "25", "25.3.2")
        val ideaModel = model(
            deleted,
            erlang("Combo IDEA first Erlang", "27", "27.3.4"),
            erlang("Combo IDEA second Erlang", "26", "26.2.5"),
            paired("Combo IDEA paired", deleted.name, deleted.homePath!!),
        )
        val ideaPage = open(ideaModel, "Combo IDEA paired")
        ideaModel.removeSdk(ideaModel.findSdk(deleted.name)!!)
        ideaPage.configurable.reset()

        assertNull("IDEA's combo shows nothing for a pairing that doesn't resolve", ideaPage.combo.selectedItem)
        ideaPage.configurable.apply()

        assertEquals("IDEA's page", deleted.name, liveErlangName(ideaPage.elixirSdk))

        // The small IDEs: the paired SDK left the table at the click, before the page is shown.
        val smallModel = model(
            erlang("Combo small first Erlang", "27", "27.3.4"),
            erlang("Combo small second Erlang", "26", "26.2.5"),
            paired("Combo small paired", deleted.name, deleted.homePath!!),
        )
        val smallPage = open(smallModel, "Combo small paired")

        assertNull("the combo shows nothing for a pairing that doesn't resolve", smallPage.combo.selectedItem)
        smallPage.configurable.apply()

        assertEquals("the small IDEs' page", deleted.name, liveErlangName(smallPage.elixirSdk))
    }

    fun testTheListNamesTheErlangSdksByNameIgnoringCase() {
        val upper = erlang("Combo order Erlang C", "27", "27.3.4")
        val lower = erlang("combo order erlang b", "26", "26.2.5")
        val model = model(upper, lower, paired("Combo order", upper.name, upper.homePath!!))
        val page = open(model, "Combo order")

        model.addSdk(erlang("combo order erlang a", "25", "25.3"))

        assertEquals(listOf("combo order erlang a", "combo order erlang b", "Combo order Erlang C"), page.listedNames())
    }

    fun testAnErlangSdkAddedAfterARenameGoesInNameOrderWithTheRenamedOneAndTheSelectionKept() {
        val renamed = erlang("Combo rename order Erlang A", "27", "27.3.4")
        val other = erlang("Combo rename order Erlang B", "26", "26.2.5")
        val model = model(renamed, other, paired("Combo rename order", renamed.name, renamed.homePath!!))
        val page = open(model, "Combo rename order")
        val copy = model.findSdk(renamed.name)!!
        page.combo.selectedItem = copy
        renameCopy(copy, "Combo rename order Erlang Z")

        model.addSdk(erlang("Combo rename order Erlang C", "25", "25.3"))

        assertEquals(
            listOf("Combo rename order Erlang B", "Combo rename order Erlang C", "Combo rename order Erlang Z"),
            page.listedNames(),
        )
        assertSame("the selection kept", copy, page.combo.selectedItem)
    }

    fun testADeletedErlangSdkLeavesTheList() {
        val kept = erlang("Combo kept Erlang", "27", "27.3.4")
        val removed = erlang("Combo removed Erlang", "26", "26.2.5")
        val model = model(kept, removed, paired("Combo removal", kept.name, kept.homePath!!))
        val page = open(model, "Combo removal")

        model.removeCopyOf(removed)

        assertEquals(listOf(kept.name), page.listedNames())
        assertEquals(kept.name, page.comboName)
        assertFalse(page.configurable.isModified)
    }

    fun testADeletedErlangSdkWhoseCopyWasRenamedLeavesTheList() {
        val kept = erlang("Combo renamed kept Erlang", "27", "27.3.4")
        val removed = erlang("Combo renamed removed Erlang", "26", "26.2.5")
        val model = model(kept, removed, paired("Combo renamed removal", kept.name, kept.homePath!!))
        val page = open(model, "Combo renamed removal")
        val copy = model.findSdk(removed.name)!!
        renameCopy(copy, "Combo renamed removed Erlang left by a refused Apply")

        model.removeSdk(copy)

        assertEquals(listOf(kept.name), page.listedNames())
    }

    fun testAPickWhoseCopyWasRenamedRemovedFromTheModelShowsTheStoredPairingAgain() {
        val stored = SdkFixtures.withCodePaths(erlang("Combo renamed pick stored Erlang", "27", "27.3.4"))
        val picked = SdkFixtures.withCodePaths(erlang("Combo renamed pick shown Erlang", "26", "26.2.5"))
        val model = model(stored, picked, paired("Combo renamed pick paths", stored.name, stored.homePath!!))
        val page = open(model, "Combo renamed pick paths")
        val copy = model.findSdk(picked.name)!!
        page.combo.selectedItem = copy
        renameCopy(copy, "Combo renamed pick shown Erlang left by a refused Apply")

        model.removeSdk(copy)

        assertEquals(stored.name, page.comboName)
        assertEquals("the removed pick's code paths", emptyList<String>(), page.codePathsUnder(picked.homePath!!))
    }

    fun testDeletingThePairedErlangSdkShowsNothingAndWritesNothing() {
        val deleted = erlang("Combo paired deleted Erlang", "27", "27.3.4")
        val neighbour = erlang("Combo neighbour Erlang", "26", "26.2.5")
        val model = model(neighbour, deleted, paired("Combo paired removal", deleted.name, deleted.homePath!!))
        val page = open(model, "Combo paired removal")

        model.removeCopyOf(deleted)

        assertEquals(listOf(neighbour.name), page.listedNames())
        assertNull("the combo shows nothing for a pairing that no longer resolves", page.combo.selectedItem)
        assertFalse(page.configurable.isModified)
        page.configurable.apply()
        assertEquals(deleted.name, liveErlangName(page.elixirSdk))
    }

    fun testAPickRemovedFromTheModelBeforeApplyWritesNothing() {
        val picked = erlang("Combo pick removed picked Erlang", "26", "26.2.5")
        val model = model(picked, paired("Combo pick removed", "Combo pick removed gone Erlang", "/gone/erlang"))
        val page = open(model, "Combo pick removed")

        page.combo.selectedItem = model.findSdk(picked.name)
        model.removeCopyOf(picked)
        page.configurable.apply()

        assertEquals("Combo pick removed gone Erlang", liveErlangName(page.elixirSdk))
    }

    fun testAPickRemovedFromTheModelShowsTheStoredPairingAgain() {
        val stored = SdkFixtures.withCodePaths(erlang("Combo pick removed stored Erlang", "27", "27.3.4"))
        val picked = SdkFixtures.withCodePaths(erlang("Combo pick removed shown Erlang", "26", "26.2.5"))
        val model = model(stored, picked, paired("Combo pick removed paths", stored.name, stored.homePath!!))
        val page = open(model, "Combo pick removed paths")
        assertEquals("precondition: the stored pairing's code paths", codePaths(stored), page.codePathsUnder(stored.homePath!!))

        page.combo.selectedItem = model.findSdk(picked.name)
        model.removeCopyOf(picked)

        assertEquals(stored.name, page.comboName)
        assertEquals("the stored pairing's code paths", codePaths(stored), page.codePathsUnder(stored.homePath!!))
        assertEquals("the removed pick's code paths", emptyList<String>(), page.codePathsUnder(picked.homePath!!))
        assertFalse(page.configurable.isModified)
    }

    fun testAnErlangAddedToTheModelIsNotWritten() {
        val gone = erlang("Combo gone Erlang", "25", "25.3.2")
        val model = model(paired("Combo empty combo", gone.name, gone.homePath!!))
        val page = open(model, "Combo empty combo")

        model.addSdk(erlang("Combo added Erlang", "27", "27.3.4"))
        page.configurable.apply()

        assertNull(page.combo.selectedItem)
        assertEquals(gone.name, liveErlangName(page.elixirSdk))
    }

    fun testNoAdditionalDataSelectsNothingAndWritesNothing() {
        val model = model(erlang("Combo only Erlang", "27", "27.3.4"), SdkFixtures.elixirSdk("Combo no data", SdkFixtures.elixirHome("1.18.4")))
        val page = open(model, "Combo no data")

        assertNull(page.combo.selectedItem)
        assertFalse(page.configurable.isModified)
        page.configurable.apply()

        assertNull(liveErlangName(page.elixirSdk))
    }

    fun testAHomeReselectedWritesNoPairing() {
        val first = erlang("Combo home first Erlang", "27", "27.3.4")
        val second = erlang("Combo home second Erlang", "26", "26.2.5")
        // Listed in order, so the first Erlang SDK in the model is not the paired one.
        val model = ListedSdkModel(first, second, paired("Combo home reselected", second.name, second.homePath!!))
        val page = open(model, "Combo home reselected")

        model.multicaster.sdkHomeSelected(first, first.homePath!!)

        assertFalse(page.configurable.isModified)
        page.configurable.apply()
        assertEquals(second.name, liveErlangName(page.elixirSdk))
    }

    fun testANewModelIsRefusedUntilAnErlangIsChosen() {
        onProjectStructure()
        val erlang = erlang("Field refused Erlang", "27", "27.3.4")
        val model = model(erlang, unpaired("Field refused"))
        val page = open(model, "Field refused")

        assertRefusedForNoErlang(model)

        page.pick(erlang)
        assertNull("a pick answers it", refusal(model))
    }

    fun testAPickIsOnTheDialogsCopyWhenMade() {
        onProjectStructure()
        val erlang = SdkFixtures.withCodePaths(erlang("Field live Erlang", "27", "27.3.4"))
        val model = model(erlang, unpaired("Field live"))
        val page = open(model, "Field live")

        page.pick(erlang)

        assertEquals(erlang.name, liveErlangName(page.elixirSdk))
        assertEquals(erlang.homePath, page.elixirSdk.elixirAdditionalData?.getErlangSdkHomePath())
        assertEquals("the page's paths with it", codePaths(erlang), page.codePathsUnder(erlang.homePath!!))
    }

    /** The model's check and its write run before any page applies. */
    fun testApplyAfterAPickNeedsNoPageApply() {
        onProjectStructure()
        val erlang = erlang("Field no page apply Erlang", "27", "27.3.4")
        val model = model(erlang, unpaired("Field no page apply"))
        val page = open(model, "Field no page apply")
        page.pick(erlang)

        model.apply()

        assertEquals(erlang.name, SdkFixtures.storedErlangName(ProjectJdkTable.getInstance().findJdk("Field no page apply")!!))
    }

    fun testTheTextAndTheOutlineShowUntilAnErlangIsChosen() {
        onProjectStructure()
        val erlang = erlang("Field message Erlang", "27", "27.3.4")
        val model = model(erlang, unpaired("Field message"))
        val page = open(model, "Field message")
        page.assertAsksForAnErlang()

        page.pick(erlang)

        page.assertDoesNotAskForAnErlang()
    }

    fun testTheSaveHintIsGone() {
        onProjectStructure()
        val erlang = erlang("Field hint Erlang", "27", "27.3.4")
        val model = model(erlang, unpaired("Field hint"))
        val page = open(model, "Field hint")

        page.pick(erlang)

        assertFalse("the pick is already on the Model", page.saveHint.isVisible)
    }

    fun testTheFieldListsOnlyErlangTypes() {
        onProjectStructure()
        val erlang = erlang("Field only Erlang", "27", "27.3.4")
        val model = model(erlang, unpaired("Field only"))
        val field = open(model, "Field only").field

        field.model.modelBuilder.reloadActions()

        val rows = field.model.listModel.items.flatMap { if (it is SdkListItem.GroupItem) it.subItems else listOf(it) }
        assertEquals(listOf(erlang.name), rows.filterIsInstance<SdkListItem.SdkItem>().map { it.sdk.name })
        val addRows = rows.filterIsInstance<SdkListItem.ActionItem>()
        assertNotEmpty(addRows)
        addRows.forEach { assertSame(it.toString(), ErlangSdkType.instance, it.action.sdkType) }
    }

    fun testTheFieldShowsTheStoredPairing() {
        onProjectStructure()
        val erlang = erlang("Field stored Erlang", "27", "27.3.4")
        val model = model(erlang, paired("Field stored", erlang.name, erlang.homePath!!))
        val page = open(model, "Field stored")

        assertSame("the model's copy", model.findSdk(erlang.name), (page.field.selectedItem as SdkListItem.SdkItem).sdk)
        assertFalse("showing it is no pick", page.configurable.isModified)
    }

    fun testARemovedHeldPickVoidsANewModel() {
        onProjectStructure()
        val model = model(unpaired("Field void held"))
        val page = open(model, "Field void held")
        val held = page.holdAndPick(model, erlang("Field void held Erlang", "27", "27.3.4"))

        model.removeSdk(held)

        page.assertVoided()
        assertRefusedForNoErlang(model)
    }

    /** The resolver still finds a removed registered Erlang in the table, so only the void stops the check passing. */
    fun testARemovedRegisteredPickVoidsANewModel() {
        onProjectStructure()
        val erlang = saved(erlang("Field void registered Erlang", "27", "27.3.4"))
        val model = model(erlang, unpaired("Field void registered"))
        val page = open(model, "Field void registered")
        page.pick(erlang)

        model.removeCopyOf(erlang)

        page.assertVoided()
        assertRefusedForNoErlang(model)
    }

    /** `-` on a saved SDK, then a new one under its name: a name lookup in the table takes the new one for saved. */
    fun testANewModelNamedAsOneRemovedInTheDialogIsRefused() {
        onProjectStructure()
        val model = model(saved(unpaired("Field reused name")))
        model.removeSdk(model.findSdk("Field reused name")!!)
        model.addSdk(unpaired("Field reused name"))

        open(model, "Field reused name")

        assertRefusedForNoErlang(model)
    }

    fun testAnotherPageListsAHeldErlangWithoutSelectingIt() {
        onProjectStructure()
        val model = model(unpaired("Field holding"), unpaired("Field other"))
        val holding = open(model, "Field holding")
        val other = open(model, "Field other")

        val held = holding.holdAndPick(model, erlang("Field shared held Erlang", "27", "27.3.4"))

        assertNotNull("listed", other.field.model.listModel.findSdkItem(held))
        assertNull("not selected", other.shown)
        assertNull("not written", liveErlangName(other.elixirSdk))
    }

    fun testPickingAnInstallLeavesTheTableAlone() {
        onProjectStructure()
        val model = model(unpaired("Field table alone"))
        val page = open(model, "Field table alone")
        val before = ProjectJdkTable.getInstance().allJdks.toSet()

        page.holdAndPick(model, erlang("Field table alone Erlang", "27", "27.3.4"))

        assertInstanceOf(page.combo, SdkComboBox::class.java)
        assertEquals("Apply writes both, Cancel neither", before, ProjectJdkTable.getInstance().allJdks.toSet())
    }

    fun testApplyWritesAHeldErlangAndPairsIt() {
        onProjectStructure()
        val model = model(unpaired("Field held apply"))
        val page = open(model, "Field held apply")
        val erlang = erlang("Field held apply Erlang", "27", "27.3.4")
        page.holdAndPick(model, erlang)

        model.apply()

        val table = ProjectJdkTable.getInstance()
        assertNotNull(table.findJdk(erlang.name))
        assertEquals(erlang.name, SdkFixtures.storedErlangName(table.findJdk("Field held apply")!!))
    }

    fun testAnEarlierHeldErlangStaysWhenReplaced() {
        onProjectStructure()
        val model = model(unpaired("Field replaced"))
        val page = open(model, "Field replaced")
        val first = erlang("Field replaced first Erlang", "27", "27.3.4")
        val second = erlang("Field replaced second Erlang", "26", "26.2.5")
        page.holdAndPick(model, first)
        page.holdAndPick(model, second)

        model.apply()

        val table = ProjectJdkTable.getInstance()
        assertNotNull("OK saves it, as the platform's other SDK fields do", table.findJdk(first.name))
        assertEquals(second.name, SdkFixtures.storedErlangName(table.findJdk("Field replaced")!!))
    }

    /** The platform's tree moves to the added SDK; the page whose row made it, and no other, moves the list back. */
    fun testOnlyThePageThatAddedAnErlangGetsTheListBack() {
        val selectedInList = onProjectStructure().selectedInList
        val model = model(unpaired("Field back"), unpaired("Field back other"))
        val holding = open(model, "Field back")
        open(model, "Field back other")

        holding.holdAndPick(model, erlang("Field back Erlang", "27", "27.3.4"))
        SdkFixtures.settle()

        assertEquals(listOf(holding.elixirSdk), selectedInList)
    }

    fun testTheOtpWarningFollowsThePick() {
        onProjectStructure()
        val matching = installed("Field OTP matching Erlang", "27", "27.3.4")
        val mismatching = installed("Field OTP mismatching Erlang", "26", "26.2.5")
        val model = model(matching, mismatching, SdkFixtures.elixirSdk("Field OTP", elixirInstall("1.18.4", "27")))
        val page = open(model, "Field OTP")

        page.pick(mismatching)
        SdkFixtures.waitUntil("the warning shows for the mismatching pick") { page.otpWarning.isVisible }

        page.pick(matching)
        SdkFixtures.waitUntil("the warning goes for the matching pick") { !page.otpWarning.isVisible }
    }

    fun testAPageHoldsTheHomesItReadUntilItIsDisposed() {
        onProjectStructure()
        val erlang = installed("Held page Erlang", "26", "26.2.5")
        val elixirHome = elixirInstall("1.18.4", "27")
        val model = model(erlang, SdkFixtures.elixirSdk("Held page", elixirHome))
        val page = open(model, "Held page")
        val homes = listOf(elixirHome, erlang.homePath!!)

        page.pick(erlang)

        SdkFixtures.awaitWatched("a page must hold the homes it read while it is open", *homes.toTypedArray())

        opened -= page.configurable
        page.configurable.disposeUIResources()

        SdkFixtures.awaitUnwatched("closing the page must release the homes only it read", *homes.toTypedArray())
    }

    fun testTheLastOfTwoPicksIsStored() {
        onProjectStructure()
        val first = erlang("Field two picks first Erlang", "27", "27.3.4")
        val second = erlang("Field two picks second Erlang", "26", "26.2.5")
        val model = model(first, second, unpaired("Field two picks"))
        val page = open(model, "Field two picks")

        page.pick(first)
        page.pick(second)
        page.configurable.apply()

        assertEquals(second.name, liveErlangName(page.elixirSdk))
    }

    fun testAPickThenCancelLeavesTheStoredPairing() {
        onProjectStructure()
        val stored = saved(erlang("Field cancel stored Erlang", "27", "27.3.4"))
        val picked = saved(erlang("Field cancel picked Erlang", "26", "26.2.5"))
        val elixir = saved(paired("Field cancel", stored.name, stored.homePath!!))
        val model = model(stored, picked, elixir)
        val page = open(model, "Field cancel")

        page.pick(picked)

        assertEquals(stored.name, SdkFixtures.storedErlangName(elixir))
    }

    fun testASavedModelWithNoDataAsksForAnErlang() {
        onProjectStructure()
        val erlang = saved(erlang("Field saved no data Erlang", "27", "27.3.4"))
        val model = model(erlang, saved(unpaired("Field saved no data")))
        val page = open(model, "Field saved no data")

        page.assertAsksForAnErlang()
        assertNull("viewing writes nothing", page.elixirSdk.sdkAdditionalData)
        assertFalse(page.configurable.isModified)
        assertNull("Apply is not refused", refusal(model))
    }

    fun testASavedModelWithNoDataStoresItsFirstPickOnApply() {
        onProjectStructure()
        val erlang = saved(erlang("Field first pick Erlang", "27", "27.3.4"))
        val elixir = saved(unpaired("Field first pick"))
        val model = model(erlang, elixir)
        val page = open(model, "Field first pick")

        page.pick(erlang)
        page.configurable.apply()
        assertNull("Apply is not refused", refusal(model))

        assertEquals(erlang.name, SdkFixtures.storedErlangName(elixir))
        assertFalse(page.configurable.isModified)
    }

    fun testAPickOnASavedModelWithNoDataStopsTheAsking() {
        onProjectStructure()
        val erlang = saved(erlang("Field no data pick Erlang", "27", "27.3.4"))
        val model = model(erlang, saved(unpaired("Field no data pick")))
        val page = open(model, "Field no data pick")

        page.pick(erlang)

        page.assertDoesNotAskForAnErlang()
    }

    fun testASavedModelWithAnEmptyPairingAsksForAnErlang() {
        onProjectStructure()
        val elixir = unpaired("Field saved empty").also { SdkFixtures.commit(it, SdkAdditionalData(it)) }
        val model = model(saved(erlang("Field saved empty Erlang", "27", "27.3.4")), saved(elixir))
        val page = open(model, "Field saved empty")

        page.assertAsksForAnErlang()
        assertNull("Apply is not refused", refusal(model))
    }

    fun testASavedModelWhoseErlangIsGoneAsksForAnErlang() {
        onProjectStructure()
        val model = model(saved(paired("Field saved gone", "Field gone Erlang", "/gone/erlang")))
        val page = open(model, "Field saved gone")

        assertNull(page.shown)
        page.assertAsksForAnErlang()
        assertFalse(page.configurable.isModified)
        assertEquals("viewing writes nothing", "Field gone Erlang", liveErlangName(page.elixirSdk))
        assertNull("Apply is not refused", refusal(model))
    }

    fun testARenamedSavedBrokenModelIsRefused() {
        onProjectStructure()
        val model = model(saved(paired("Field renamed gone", "Field renamed gone Erlang", "/gone/erlang")))
        val page = open(model, "Field renamed gone")

        renameCopy(page.elixirSdk, "Field renamed gone 2")

        val refusal = refusal(model)
        assertTrue(
            "refused with the check's text for an Erlang SDK that isn't there, not: $refusal",
            refusal?.endsWith("No Erlang SDK found. Please configure an Erlang SDK first.") == true ||
                refusal?.contains("No valid Erlang SDK configured. Available: ") == true,
        )
    }

    /** The model's check skips no data, so the page's Apply gives the edited copy empty data, which the next check refuses. */
    fun testASavedModelWithNoDataIsRefusedOnceEdited() {
        onProjectStructure()
        val erlang = saved(erlang("Field edited no data Erlang", "27", "27.3.4"))
        val model = model(erlang, saved(unpaired("Field edited no data")))
        val page = open(model, "Field edited no data")

        renameCopy(page.elixirSdk, "Field edited no data 2")
        page.configurable.apply()

        assertRefusedForNoErlang(model)
    }

    fun testAnEditUndoneOnASavedBrokenModelPasses() {
        onProjectStructure()
        val model = model(saved(paired("Field undone gone", "Field undone gone Erlang", "/gone/erlang")))
        val page = open(model, "Field undone gone")

        renameCopy(page.elixirSdk, "Field undone gone 2")
        renameCopy(page.elixirSdk, "Field undone gone")

        assertNull("Apply is not refused", refusal(model))
    }

    fun testASavedBrokenModelOffProjectStructureIsRefusedAsToday() {
        onASmallIde()
        val model = model(saved(paired("Field small gone", "Field small gone Erlang", "/gone/erlang")))
        open(model, "Field small gone")

        assertNotNull("refused unedited", refusal(model))
    }

    fun testAnErlangMovedToAnotherMachineRefusesTheUneditedSavedModelPairedWithIt() {
        onProjectStructure()
        val (erlang, elixir) = pairedInTable("Field moved away")
        val elsewhere = "/fake/erlang/elsewhere"

        assertEquals(
            movedAway(erlang.name),
            machineRefusal(elixir, elsewhere) { model -> SdkFixtures.commit(model.projectSdks[erlang]!!) { homePath = elsewhere } },
        )
    }

    fun testAnUneditedSavedModelPairedAcrossMachinesIsNotRefused() {
        onProjectStructure()
        val (erlang, elixir) = pairedInTable("Field saved across machines")

        // `ProjectSdksModel.reset` leaves out a table SDK on another machine than the project.
        assertNull(machineRefusal(elixir, elsewhere = erlang.homePath!!) { model -> model.projectSdks.remove(erlang) })
    }

    /** The resolver still finds it in the table, and the field has no row for it. */
    fun testAStoredErlangRemovedWithNoPickShowsNothing() {
        onProjectStructure()
        val stored = saved(erlang("Field stored removed Erlang", "27", "27.3.4"))
        val model = model(stored, saved(paired("Field stored removed", stored.name, stored.homePath!!)))
        val page = open(model, "Field stored removed")

        model.removeCopyOf(stored)

        assertNull(page.shown)
        assertFalse(page.configurable.isModified)
    }

    fun testARemovedHeldPickRestoresASavedModel() {
        onProjectStructure()
        val (stored, elixir) = pairedInTable("Field restore held")
        val model = model(stored, elixir)
        val page = open(model, "Field restore held")
        val held = SdkFixtures.withCodePaths(erlang("Field restore held Erlang", "26", "26.2.5"))

        model.removeSdk(page.holdAndPick(model, held))

        page.assertRestored(stored, gone = held)
    }

    fun testARemovedRegisteredPickRestoresASavedModel() {
        onProjectStructure()
        val (stored, elixir) = pairedInTable("Field restore registered")
        val picked = saved(SdkFixtures.withCodePaths(erlang("Field restore registered Erlang", "26", "26.2.5")))
        val model = model(stored, picked, elixir)
        val page = open(model, "Field restore registered")
        page.pick(picked)

        model.removeCopyOf(picked)

        page.assertRestored(stored, gone = picked)
    }

    fun testARemovedPickLeavesASavedModelWithNoDataAlone() {
        onProjectStructure()
        val erlang = saved(erlang("Field restore no data Erlang", "27", "27.3.4"))
        val model = model(erlang, saved(unpaired("Field restore no data")))
        val page = open(model, "Field restore no data")
        page.pick(erlang)

        model.removeCopyOf(erlang)

        assertNull(page.elixirSdk.sdkAdditionalData)
        assertFalse(page.configurable.isModified)
        assertNull(refusal(model))
    }

    fun testARemovedSecondPickRestoresThePairingBeforeTheFirst() {
        onProjectStructure()
        val (stored, elixir) = pairedInTable("Field second voided")
        val first = saved(SdkFixtures.withCodePaths(erlang("Field second voided first Erlang", "26", "26.2.5")))
        val second = saved(SdkFixtures.withCodePaths(erlang("Field second voided second Erlang", "25", "25.3.2")))
        val model = model(stored, first, second, elixir)
        val page = open(model, "Field second voided")
        page.pick(first)
        page.pick(second)

        model.removeCopyOf(second)

        page.assertRestored(stored, gone = second)
    }

    fun testARemovedPickRestoresThePairingAsRepairedSinceTheReset() {
        onProjectStructure()
        val (stored, elixir) = pairedInTable("Field repaired")
        val picked = saved(SdkFixtures.withCodePaths(erlang("Field repaired other Erlang", "26", "26.2.5")))
        val model = model(stored, picked, elixir)
        val page = open(model, "Field repaired")
        val movedHome = FileUtil.toSystemIndependentName(SdkFixtures.erlangHomeWithEbin("27", "27.3.5"))

        SdkFixtures.commit(model.findSdk(stored.name)!!) {
            name = "Field repaired renamed Erlang"
            homePath = movedHome
        }
        model.apply()
        SdkFixtures.settle()
        assertEquals("precondition: the repair reached the copy", "Field repaired renamed Erlang", liveErlangName(page.elixirSdk))
        page.pick(picked)
        model.removeCopyOf(picked)

        assertEquals("Field repaired renamed Erlang", liveErlangName(page.elixirSdk))
        assertEquals(movedHome, page.elixirSdk.elixirAdditionalData?.getErlangSdkHomePath())
    }

    fun testTheProjectRowIsAPick() {
        onProjectStructure()
        val erlang = SdkFixtures.withCodePaths(erlang("Field project row Erlang", "27", "27.3.4"))
        val model = model(erlang, unpaired("Field project row"))
        model.projectSdkIsCopyOf(erlang)
        val page = open(model, "Field project row")

        page.pickProjectRow()

        assertEquals(erlang.name, liveErlangName(page.elixirSdk))
        assertEquals("the page's paths with it", codePaths(erlang), page.codePathsUnder(erlang.homePath!!))
        page.assertDoesNotAskForAnErlang()
        assertTrue(page.configurable.isModified)
        assertNull("a pick answers it", refusal(model))
    }

    fun testTheProjectRowAfterAPickIsTheOneSaved() {
        onProjectStructure()
        val first = erlang("Field project row second first Erlang", "27", "27.3.4")
        val row = erlang("Field project row second row Erlang", "26", "26.2.5")
        val model = model(first, row, unpaired("Field project row second"))
        model.projectSdkIsCopyOf(row)
        val page = open(model, "Field project row second")
        page.pick(first)

        page.pickProjectRow()
        page.configurable.apply()

        assertEquals(row.name, liveErlangName(page.elixirSdk))
    }

    fun testTheProjectRowMovesASavedModelsCodePaths() {
        onProjectStructure()
        val (stored, elixir) = pairedInTable("Field project row paths")
        val row = saved(SdkFixtures.withCodePaths(erlang("Field project row paths row Erlang", "26", "26.2.5")))
        val model = model(stored, row, elixir)
        model.projectSdkIsCopyOf(row)
        val page = open(model, "Field project row paths")

        page.pickProjectRow()

        assertEquals(row.name, liveErlangName(page.elixirSdk))
        assertEquals("the row's code paths", codePaths(row), page.codePathsUnder(row.homePath!!))
        assertEquals("the stored pairing's code paths", emptyList<String>(), page.codePathsUnder(stored.homePath!!))
    }

    fun testLeavingTheProjectRowTakesItsCodePaths() {
        onProjectStructure()
        val row = SdkFixtures.withCodePaths(erlang("Field project row left row Erlang", "27", "27.3.4"))
        val next = erlang("Field project row left next Erlang", "26", "26.2.5")
        val model = model(row, next, unpaired("Field project row left"))
        model.projectSdkIsCopyOf(row)
        val page = open(model, "Field project row left")
        page.pickProjectRow()

        page.pick(next)

        assertEquals(emptyList<String>(), page.codePathsUnder(row.homePath!!))
    }

    fun testTheOtpWarningFollowsTheProjectRow() {
        onProjectStructure()
        val mismatching = installed("Field project row OTP Erlang", "26", "26.2.5")
        val model = model(mismatching, SdkFixtures.elixirSdk("Field project row OTP", elixirInstall("1.18.4", "27")))
        model.projectSdkIsCopyOf(mismatching)
        val page = open(model, "Field project row OTP")

        page.pickProjectRow()

        SdkFixtures.waitUntil("the warning shows for the row's Erlang") { page.otpWarning.isVisible }
    }

    fun testARemovedProjectRowPickVoidsANewModel() {
        onProjectStructure()
        val erlang = saved(erlang("Field project row void Erlang", "27", "27.3.4"))
        val model = model(erlang, unpaired("Field project row void"))
        model.projectSdkIsCopyOf(erlang)
        val page = open(model, "Field project row void")
        page.pickProjectRow()

        model.removeCopyOf(erlang)

        page.assertVoided()
        assertRefusedForNoErlang(model)
    }

    /** A pairing names an SDK, while the row follows the project's. */
    fun testTheProjectRowKeepsTheSdkItWasChosenFor() {
        onProjectStructure()
        val chosen = erlang("Field project row kept chosen Erlang", "27", "27.3.4")
        val later = erlang("Field project row kept later Erlang", "26", "26.2.5")
        val model = model(chosen, later, unpaired("Field project row kept"))
        model.projectSdkIsCopyOf(chosen)
        val page = open(model, "Field project row kept")
        page.pickProjectRow()

        model.projectSdkIsCopyOf(later)
        page.configurable.apply()

        assertEquals(chosen.name, liveErlangName(page.elixirSdk))
    }

    /** The row stays after the project's SDK goes, naming none, and no row of the field clears a pairing. */
    fun testAProjectRowNamingNoSdkLeavesThePickAsItWas() {
        onProjectStructure()
        val picked = SdkFixtures.withCodePaths(erlang("Field project row none picked Erlang", "27", "27.3.4"))
        val gone = erlang("Field project row none gone Erlang", "26", "26.2.5")
        val model = model(picked, gone, unpaired("Field project row none"))
        model.projectSdkIsCopyOf(gone)
        val page = open(model, "Field project row none")
        page.pick(picked)
        model.removeCopyOf(gone)

        page.pickProjectRow()
        page.configurable.apply()

        assertEquals(picked.name, liveErlangName(page.elixirSdk))
        assertEquals(codePaths(picked), page.codePathsUnder(picked.homePath!!))
    }

    fun testAProjectRowNamingNoSdkIsNoPick() {
        onProjectStructure()
        val gone = erlang("Field project row no pick gone Erlang", "26", "26.2.5")
        val model = model(gone, unpaired("Field project row no pick"))
        model.projectSdkIsCopyOf(gone)
        val page = open(model, "Field project row no pick")
        model.removeCopyOf(gone)

        page.pickProjectRow()

        page.assertAsksForAnErlang()
        assertFalse(page.configurable.isModified)
    }

    fun testThePreselectionIsTheNewestMatchingRelease() {
        onProjectStructure()
        val older = saved(installed("Preselect older Erlang", "29", "29.0.6"))
        val newer = saved(installed("Preselect newer Erlang", "29", "29.0.999"))
        val model = model(older, newer, built("Preselect newest"))

        val page = open(model, "Preselect newest")

        assertSame(model.findSdk(newer.name), page.shown)
        page.assertDoesNotAskForAnErlang()
        assertEquals("a pick, written to the copy", newer.name, liveErlangName(page.elixirSdk))
    }

    /** 29.0.9 sorts after 29.0.10 as text, so only a numeric order picks 29.0.10. */
    fun testThePreselectionOrdersReleasesAsNumbers() {
        onProjectStructure()
        val older = saved(installed("Preselect numeric older Erlang", "29", "29.0.9"))
        val newer = saved(installed("Preselect numeric newer Erlang", "29", "29.0.10"))
        val model = model(older, newer, built("Preselect numeric"))

        val page = open(model, "Preselect numeric")

        assertSame(model.findSdk(newer.name), page.shown)
    }

    fun testAPreselectionTieGoesToTheFirstRow() {
        onProjectStructure()
        val model = model(
            saved(installed("Preselect tie one Erlang", "29", "29.0.6")),
            saved(installed("Preselect tie two Erlang", "29", "29.0.6")),
            built("Preselect tie"),
        )

        val page = open(model, "Preselect tie")

        val firstRow = page.field.model.listModel.items.filterIsInstance<SdkListItem.SdkItem>().first().sdk
        assertSame(firstRow, page.shown)
    }

    /** An Elixir install inside WSL, picked from disk from a local project, can't run on a local Erlang. */
    fun testOnlyAnErlangOnTheElixirsMachineIsPreselected() {
        val elsewhere = installed("Preselect newer elsewhere Erlang", "29", "29.0.999")
        val here = installed("Preselect older here Erlang", "29", "29.0.6")
        val elixirHome = built("Preselect machine").homePath!!

        assertSame(here, preselection(listOf(elsewhere, here), elixirHome, inEnvironment = { it == here.homePath }))
        assertNull(preselection(listOf(elsewhere), elixirHome, inEnvironment = { false }))
    }

    fun testAnErlangOfAnotherOtpMajorIsNotPreselected() {
        onProjectStructure()
        val model = model(saved(installed("Preselect other major Erlang", "28", "28.3.1")), built("Preselect other major"))

        val page = open(model, "Preselect other major")

        assertNull(page.shown)
        page.assertAsksForAnErlang()
    }

    fun testAnUnknownBuildOtpPreselectsNothing() {
        onProjectStructure()
        val model = model(saved(installed("Preselect unknown Erlang", "29", "29.0.6")), unpaired("Preselect unknown"))

        val page = open(model, "Preselect unknown")

        assertNull(page.shown)
        page.assertAsksForAnErlang()
    }

    fun testNoErlangPreselectsNothing() {
        onProjectStructure()
        val model = model(built("Preselect none"))

        val page = open(model, "Preselect none")

        assertNull(page.shown)
        page.assertAsksForAnErlang()
    }

    fun testAHeldErlangIsPreselected() {
        onProjectStructure()
        val held = installed("Preselect held Erlang", "29", "29.0.6")
        val model = model(held, built("Preselect held"))

        val page = open(model, "Preselect held")

        assertSame(model.findSdk(held.name), page.shown)
        page.assertDoesNotAskForAnErlang()
    }

    fun testAPickNamesANewModelAfterItsErlang() {
        val projectStructure = onProjectStructure()
        val erlang = installed("Name pick Erlang", "28", "28.3.1")
        val model = model(erlang, built("Name pick"))
        val page = open(model, "Name pick")

        page.pick(erlang)

        assertEquals("Elixir 1.20.4-otp-29 (Erlang 28.3.1)", projectStructure.nameOf(page.elixirSdk))
    }

    fun testTheNameFollowsALaterPick() {
        val projectStructure = onProjectStructure()
        val first = installed("Name later first Erlang", "28", "28.3.1")
        val second = installed("Name later second Erlang", "27", "27.3.4")
        val model = model(first, second, built("Name later"))
        val page = open(model, "Name later")

        page.pick(first)
        page.pick(second)

        assertEquals("Elixir 1.20.4-otp-29 (Erlang 27.3.4)", projectStructure.nameOf(page.elixirSdk))
    }

    fun testANameTypedBeforeAnyPickIsKept() {
        val projectStructure = onProjectStructure()
        val erlang = installed("Name typed first Erlang", "28", "28.3.1")
        val model = model(erlang, built("Name typed first"))
        val page = open(model, "Name typed first")

        projectStructure.type(page.elixirSdk, "My Elixir")
        page.pick(erlang)

        assertEquals("My Elixir", projectStructure.nameOf(page.elixirSdk))
    }

    fun testANameTypedAfterThePreselectionIsKept() {
        val projectStructure = onProjectStructure()
        val other = installed("Name typed after other Erlang", "28", "28.3.1")
        val model = model(installed("Name typed after Erlang", "29", "29.0.6"), other, built("Name typed after"))
        val page = open(model, "Name typed after")
        assertEquals("named by the preselection", "Elixir 1.20.4-otp-29 (Erlang 29.0.6)", projectStructure.nameOf(page.elixirSdk))

        projectStructure.type(page.elixirSdk, "My Elixir")
        page.pick(other)

        assertEquals("My Elixir", projectStructure.nameOf(page.elixirSdk))
    }

    fun testRetypingTheWrittenNameStillFollows() {
        val projectStructure = onProjectStructure()
        val first = installed("Name retyped first Erlang", "28", "28.3.1")
        val second = installed("Name retyped second Erlang", "27", "27.3.4")
        val model = model(first, second, built("Name retyped"))
        val page = open(model, "Name retyped")
        page.pick(first)

        projectStructure.type(page.elixirSdk, "Elixir 1.20.4-otp-29 (Erlang 28.3.1)")
        page.pick(second)

        assertEquals("Elixir 1.20.4-otp-29 (Erlang 27.3.4)", projectStructure.nameOf(page.elixirSdk))
    }

    fun testATakenNameGetsANumber() {
        val projectStructure = onProjectStructure()
        val erlang = installed("Name taken Erlang", "28", "28.3.1")
        val model = model(erlang, built("Name taken"), unpaired("Name taken other"))
        val page = open(model, "Name taken")
        projectStructure.type(model.findSdk("Name taken other")!!, "Elixir 1.20.4-otp-29 (Erlang 28.3.1)")

        page.pick(erlang)

        assertEquals("Elixir 1.20.4-otp-29 (Erlang 28.3.1) (2)", projectStructure.nameOf(page.elixirSdk))
    }

    fun testASavedModelKeepsItsName() {
        val projectStructure = onProjectStructure()
        val first = saved(installed("Name saved first Erlang", "28", "28.3.1"))
        val second = saved(installed("Name saved second Erlang", "27", "27.3.4"))
        val model = model(first, second, saved(SdkFixtures.commitPairing(built("Name saved"), first)))
        val page = open(model, "Name saved")

        page.pick(second)
        dispatchForAWhile()

        assertEquals("Name saved", projectStructure.nameOf(page.elixirSdk))
        assertEquals(emptyList<String>(), projectStructure.renames)
    }

    fun testAMarkedSavedModelFollowsARePair() {
        val projectStructure = onProjectStructure()
        val (page, second) = openMarkedWithTwoErlangs("Follow re-pair")

        page.pick(second)

        assertFollows(projectStructure, page, "Elixir 1.20.4-otp-29 (Erlang 27.3.4)")
    }

    fun testAFollowedSavedModelStaysMarkedAtApply() {
        val projectStructure = onProjectStructure()
        val (page, second) = openMarkedWithTwoErlangs("Follow kept")
        page.pick(second)
        assertFollows(projectStructure, page, "Elixir 1.20.4-otp-29 (Erlang 27.3.4)")

        page.applyAsTheEditorDoes(projectStructure)

        assertTrue(page.elixirSdk.elixirAdditionalData!!.isNamedByPlugin())
    }

    fun testAMarkedSavedModelRenamedByTheUserIsUnmarkedAtApply() {
        val projectStructure = onProjectStructure()
        val (page, second) = openMarkedWithTwoErlangs("Follow typed")
        page.pick(second)
        assertFollows(projectStructure, page, "Elixir 1.20.4-otp-29 (Erlang 27.3.4)")

        projectStructure.type(page.elixirSdk, "My Elixir")
        page.applyAsTheEditorDoes(projectStructure)

        assertFalse(page.elixirSdk.elixirAdditionalData!!.isNamedByPlugin())
    }

    fun testAnApplyBeforeTheFollowLandsStillFollows() {
        val projectStructure = onProjectStructure()
        val (page, second) = openMarkedWithTwoErlangs("Follow pending at Apply")

        page.pick(second)
        page.applyAsTheEditorDoes(projectStructure)

        val followed = "Elixir 1.20.4-otp-29 (Erlang 27.3.4)"
        assertEquals("the copy", followed, page.elixirSdk.name)
        assertEquals("the Name field", followed, projectStructure.nameOf(page.elixirSdk))
        assertTrue(page.elixirSdk.elixirAdditionalData!!.isNamedByPlugin())
    }

    /** A follow made at Apply leaves IntelliJ IDEA's SDK editor modified, so OK applies it again, path lists included. */
    fun testARePairsCodePathsSurviveTheEditorsSecondApply() {
        val projectStructure = onProjectStructure()
        val first = saved(SdkFixtures.withCodePaths(erlang("Applied twice first Erlang", "28", "28.3.1")))
        val second = saved(SdkFixtures.withCodePaths(erlang("Applied twice second Erlang", "27", "27.3.4")))
        val elixir = marked("Applied twice", first)
        ElixirSdkPathConfigurator.configure(elixir, model(first, second, elixir))
        val page = open(model(first, second, saved(elixir)), "Applied twice")
        assertEquals("precondition: the editor's lists", codePaths(first), page.codePathsUnder(first.homePath!!))
        page.pick(second)
        page.applyAsTheEditorDoes(projectStructure)

        page.commitListsAsOkDoes()
        page.applyAsTheEditorDoes(projectStructure)

        assertEquals("the picked Erlang SDK's code paths", codePaths(second), codePathsUnder(page.elixirSdk, second.homePath!!))
        assertEquals("the old Erlang SDK's code paths", emptyList<String>(), codePathsUnder(page.elixirSdk, first.homePath!!))
    }

    fun testANameTypedBeforeAPendingFollowsApplyIsKept() {
        val projectStructure = onProjectStructure()
        val (page, second) = openMarkedWithTwoErlangs("Follow pending typed")

        page.pick(second)
        projectStructure.type(page.elixirSdk, "My Elixir")
        page.applyAsTheEditorDoes(projectStructure)

        assertEquals("the copy", "My Elixir", page.elixirSdk.name)
        assertEquals("the Name field", "My Elixir", projectStructure.nameOf(page.elixirSdk))
        assertFalse(page.elixirSdk.elixirAdditionalData!!.isNamedByPlugin())
    }

    fun testARemovedPickFollowsTheStoredPairingAgain() {
        val projectStructure = onProjectStructure()
        val (page, second) = openMarkedWithTwoErlangs("Follow removed pick")
        page.pick(second)
        assertFollows(projectStructure, page, "Elixir 1.20.4-otp-29 (Erlang 27.3.4)")

        (page.sdkModel as ProjectSdksModel).removeCopyOf(second)

        assertFollows(projectStructure, page, "Elixir 1.20.4-otp-29 (Erlang 28.3.1)")
    }

    fun testARemovedPickBeforeItsFollowLandsFollowsTheStoredPairing() {
        val projectStructure = onProjectStructure()
        val (page, second) = openMarkedWithTwoErlangs("Follow removed pending")

        page.pick(second)
        (page.sdkModel as ProjectSdksModel).removeCopyOf(second)
        dispatchForAWhile()

        assertEquals("Elixir 1.20.4-otp-29 (Erlang 28.3.1)", projectStructure.nameOf(page.elixirSdk))
    }

    fun testARemovedPickRenamesANewModelForNoErlang() {
        val projectStructure = onProjectStructure()
        val erlang = installed("Name removed pick Erlang", "28", "28.3.1")
        val model = model(erlang, built("Name removed pick"))
        val page = open(model, "Name removed pick")
        page.pick(erlang)
        assertEquals("precondition", "Elixir 1.20.4-otp-29 (Erlang 28.3.1)", projectStructure.nameOf(page.elixirSdk))

        model.removeCopyOf(erlang)

        assertEquals("Elixir 1.20.4-otp-29", projectStructure.nameOf(page.elixirSdk))
    }

    fun testANameTypedOverTheFollowIsKept() {
        val projectStructure = onProjectStructure()
        val (page, second) = openMarkedWithTwoErlangs("Follow typed over")

        page.pick(second)
        projectStructure.type(page.elixirSdk, "My Elixir")
        dispatchForAWhile()

        assertEquals("My Elixir", projectStructure.nameOf(page.elixirSdk))
        assertEquals(emptyList<String>(), projectStructure.renames)
    }

    fun testAMarkedSavedModelFollowsItsOwnHomeSelected() {
        val projectStructure = onProjectStructure()
        val erlang = saved(installed("Follow home Erlang", "28", "28.3.1"))
        val model = model(erlang, saved(marked("Follow home", erlang)))
        val page = open(model, "Follow home")

        page.browse(elixirInstall("1.19.5", "28"))

        assertFollows(projectStructure, page, "Elixir 1.19.5-otp-28 (Erlang 28.3.1)")
    }

    fun testAnotherPagesHomeSelectedLeavesThisName() {
        val projectStructure = onProjectStructure()
        val erlang = saved(installed("Other home Erlang", "28", "28.3.1"))
        val model = model(erlang, saved(marked("Other home this", erlang)), saved(marked("Other home that", erlang)))
        val page = open(model, "Other home this")

        model.selectHome("Other home that", elixirInstall("1.19.5", "28"))
        dispatchForAWhile()

        assertEquals("Other home this", projectStructure.nameOf(page.elixirSdk))
        assertEquals(emptyList<String>(), projectStructure.renames)
    }

    fun testTheOtpWarningReadsThePendingHome() {
        onProjectStructure()
        val erlang = saved(installed("Pending OTP Erlang", "29", "29.0.6"))
        val model = model(erlang, saved(SdkFixtures.commitPairing(built("Pending OTP"), erlang)))
        val page = open(model, "Pending OTP")
        dispatchForAWhile()
        assertFalse("precondition: its own home matches", page.otpWarning.isVisible)

        page.browse(elixirInstall("1.18.4", "27"))

        SdkFixtures.waitUntil("the warning shows for the pending home") { page.otpWarning.isVisible }
    }

    fun testAModelMadeInTheDialogIsMarkedWhenItsDataIsInstalled() {
        onProjectStructure()
        val model = model(installed("Marker made Erlang", "28", "28.3.1"), built("Marker made"))

        val page = open(model, "Marker made")

        assertTrue(page.elixirSdk.elixirAdditionalData!!.isNamedByPlugin())
    }

    fun testAModelMadeInTheDialogKeepsItsMarkerAtApply() {
        val projectStructure = onProjectStructure()
        val erlang = installed("Marker kept Erlang", "28", "28.3.1")
        val model = model(erlang, built("Marker kept"))
        val page = open(model, "Marker kept")
        page.pick(erlang)

        page.applyAsTheEditorDoes(projectStructure)

        assertTrue(page.elixirSdk.elixirAdditionalData!!.isNamedByPlugin())
    }

    fun testATypedNameIsUnmarkedAtApply() {
        val projectStructure = onProjectStructure()
        val erlang = installed("Marker typed Erlang", "28", "28.3.1")
        val model = model(erlang, built("Marker typed"))
        val page = open(model, "Marker typed")
        page.pick(erlang)
        assertTrue("precondition: marked", page.elixirSdk.elixirAdditionalData!!.isNamedByPlugin())

        projectStructure.type(page.elixirSdk, "My Elixir")
        page.applyAsTheEditorDoes(projectStructure)

        assertFalse(page.elixirSdk.elixirAdditionalData!!.isNamedByPlugin())
    }

    fun testAnEditedSavedSdkWithNoDataStaysUnmarked() {
        val projectStructure = onProjectStructure()
        val erlang = saved(installed("Marker saved Erlang", "28", "28.3.1"))
        val model = model(erlang, saved(built("Marker saved")))
        val page = open(model, "Marker saved")
        page.pick(erlang)

        page.applyAsTheEditorDoes(projectStructure)

        val data = page.elixirSdk.elixirAdditionalData
        assertNotNull("precondition: Apply gave it data", data)
        assertFalse(data!!.isNamedByPlugin())
    }

    fun testAnApplyAfterTheHomeMovedSetsUpItsPathsAndVersion() {
        val moved = openMovedHome("Moved home")

        moved.page.configurable.apply()

        val copy = moved.page.elixirSdk
        for (type in listOf(OrderRootType.CLASSES, OrderRootType.SOURCES)) {
            assertFalse("$type under the new home", SdkFixtures.pathsUnder(copy.rootProvider.getFiles(type), moved.homeB).isEmpty())
            assertEquals("$type under the old home", emptyList<String>(), SdkFixtures.pathsUnder(copy.rootProvider.getFiles(type), moved.homeA))
            assertEquals("the editor's $type list", paths(copy.rootProvider.getFiles(type)), paths(moved.page.roots(type)))
        }
        assertEquals("the Erlang SDK's code paths", codePaths(moved.erlang), codePathsUnder(copy, moved.erlang.homePath!!))
        assertEquals("the new home's version", versionAt(moved.homeB), copy.versionString)
    }

    fun testARootAddedAfterTheMovedHomesApplyIsKept() {
        val moved = openMovedHome("Moved home added root")
        moved.page.configurable.apply()
        val added = SdkFixtures.addedRoot()

        moved.page.addRoot(added)
        moved.page.commitListsAsOkDoes()
        moved.page.configurable.apply()

        val classes = moved.page.elixirSdk.rootProvider.getFiles(OrderRootType.CLASSES)
        assertTrue("the added root", added in classes)
        assertFalse("the new home's code paths", codePathsUnder(moved.page.elixirSdk, moved.homeB).isEmpty())
        assertEquals("the old home's code paths", emptyList<String>(), codePathsUnder(moved.page.elixirSdk, moved.homeA))
    }

    fun testARootAddedBeforeTheMovedHomesApplyIsKept() {
        val moved = openMovedHome("Moved home root added first")
        val added = SdkFixtures.addedRoot()

        moved.page.addRoot(added)
        moved.page.commitListsAsOkDoes()
        moved.page.configurable.apply()

        val classes = moved.page.elixirSdk.rootProvider.getFiles(OrderRootType.CLASSES)
        assertTrue("the added root", added in classes)
        assertTrue("the editor's list", added in moved.page.roots(OrderRootType.CLASSES))
        assertFalse("the new home's code paths", codePathsUnder(moved.page.elixirSdk, moved.homeB).isEmpty())
    }

    fun testARootRemovedBeforeTheMovedHomesApplyStaysRemoved() {
        val moved = openMovedHome("Moved home root removed first")
        val removed = moved.page.roots(OrderRootType.CLASSES).first { it.path.startsWith(moved.erlang.homePath!!) }

        moved.page.removeRoot(removed)
        moved.page.commitListsAsOkDoes()
        moved.page.configurable.apply()

        assertFalse("the copy", removed in moved.page.elixirSdk.rootProvider.getFiles(OrderRootType.CLASSES))
        assertFalse("the editor's list", removed in moved.page.roots(OrderRootType.CLASSES))
    }

    fun testAnApplyWithTheHomeUnchangedKeepsAnAddedRoot() {
        val (erlang, elixir) = setUpAt("Unmoved home", homeWithSources("1.18.4"))
        val page = open(model(erlang, elixir), "Unmoved home")
        val added = SdkFixtures.addedRoot()
        SdkFixtures.commit(page.elixirSdk) { addRoot(added, OrderRootType.CLASSES) }

        page.suppress.doClick()
        page.configurable.apply()

        assertTrue(added in page.elixirSdk.rootProvider.getFiles(OrderRootType.CLASSES))
    }

    fun testNoNameIsWrittenOffProjectStructure() {
        val list = onASmallIde()
        val erlang = installed("Name small Erlang", "28", "28.3.1")
        val model = model(erlang, built("Name small"))
        val page = open(model, "Name small")

        page.pick(erlang)

        assertEquals("Name small", list.nameOf(page.elixirSdk))
        assertEquals(emptyList<String>(), list.renames)
    }

    fun testASmallIdesPageIsUnchanged() {
        onASmallIde()
        assertPageIsThePlainCombo("Field small")
    }

    /** `ProjectJdksConfigurable`'s one-argument constructor creates the same service and takes its model, with no UI up. */
    fun testAPageOutsideProjectStructureKeepsTodaysCombo() {
        val model = ProjectStructureConfigurable.getInstance(project).projectJdksModel
        try {
            assertPageIsThePlainCombo("Field outside", model)
        } finally {
            model.reset(project)
        }
    }

    /**
     * That host adds a node only from its own +, and `apply` removes a model SDK with no node before the model's check. The
     * Elixir SDK leaves the table once the node is built, which is where a Model made by that + stands.
     */
    fun testAModelSdkWithNoNodeIsDroppedAndThePairingRefused() {
        val dropped = erlang("Host dropped Erlang", "27", "27.3.4")
        val elixir = saved(SdkFixtures.commitPairing(unpaired("Host Elixir"), dropped))
        val model = ProjectSdksModel()
        val host = ProjectJdksConfigurable(project, model)
        Disposer.register(testRootDisposable, host::disposeUIResources)
        host.reset()
        val table = ProjectJdkTable.getInstance()
        WriteAction.run<Throwable> { table.removeJdk(elixir) }
        model.addSdk(dropped)

        assertThrows(ConfigurationException::class.java) { host.apply() }

        assertNull(table.findJdk(dropped.name))
        assertNull(table.findJdk("Host Elixir"))
        assertEquals("the pairing stored, not picked", dropped.name, liveErlangName(model.findSdk("Host Elixir")!!))
    }

    private class Page(
        val sdkModel: SdkModel,
        val configurable: AdditionalDataConfigurable,
        val elixirSdk: Sdk,
        val combo: ComboBox<*>,
        val suppress: JBCheckBox,
        val modificator: SdkModificator,
        private val component: JComponent,
    ) {
        fun listedNames(): List<String> = (0 until combo.itemCount).map { (combo.getItemAt(it) as Sdk).name }

        /** The code paths under [home] the page's path editors hold, before any Apply. */
        fun codePathsUnder(home: String): List<String> = SdkFixtures.pathsUnder(modificator.getRoots(OrderRootType.CLASSES), home)

        val comboName: String? get() = (combo.selectedItem as Sdk?)?.name

        val field: SdkComboBox get() = assertInstanceOf(combo, SdkComboBox::class.java)

        /** The model's copy the platform's field shows. */
        val shown: Sdk? get() = shownInField(combo)

        /** The model's copy of [erlang] picked, in whichever field the page has. */
        fun pick(erlang: Sdk) = pickInField(combo, sdkModel.findSdk(erlang.name)!!)

        /** The row for the project's SDK, which the field lists when the model has one as it opens. */
        fun pickProjectRow() {
            field.selectedItem = field.model.listModel.findProjectSdkItem()!!
        }

        /** [erlang] added to [model] and picked, returning its copy. The platform's add rows pick inside `doAdd`'s callback. */
        fun holdAndPick(model: ProjectSdksModel, erlang: Sdk): Sdk = addAndPick(model, field, erlang)

        private val labels: List<JLabel> get() = UIUtil.findComponentsOfType(component, JLabel::class.java)
        val saveHint: JLabel get() = labels.single { it.text.startsWith(SAVE_HINT) }
        val otpWarning: JLabel get() = labels.single { it.icon === AllIcons.General.Warning && !it.text.startsWith("Erlang classpath") }

        /** As `SdkEditor.apply` does: the Name field committed onto the copy, then this page applied. */
        fun applyAsTheEditorDoes(list: SdkList) {
            SdkFixtures.commit(elixirSdk) { name = list.nameOf(elixirSdk) ?: elixirSdk.name }
            configurable.apply()
        }

        /** The editor's [type] list, which the page's modificator stands for. */
        fun roots(type: OrderRootType): Array<VirtualFile> = modificator.getRoots(type)

        /** [root] added to the editor's CLASSES list. */
        fun addRoot(root: VirtualFile) = modificator.addRoot(root, OrderRootType.CLASSES)

        /** [root] removed from the editor's CLASSES list. */
        fun removeRoot(root: VirtualFile) = modificator.removeRoot(root, OrderRootType.CLASSES)

        fun commitListsAsOkDoes() = commitEditorListsAsOkDoes(elixirSdk, modificator)

        fun assertAsksForAnErlang() = assertFieldAsksForAnErlang(combo, labels)

        fun assertDoesNotAskForAnErlang() = assertFieldDoesNotAskForAnErlang(combo, labels)

        fun assertVoided() {
            assertNull("the field is empty", shown)
            assertAsksForAnErlang()
            assertNull(elixirSdk.elixirAdditionalData?.getErlangSdkName())
        }

        fun assertRestored(stored: Sdk, gone: Sdk) {
            assertSame(sdkModel.findSdk(stored.name), shown)
            assertEquals(stored.name, elixirSdk.elixirAdditionalData?.getErlangSdkName())
            assertEquals("the stored pairing's code paths", codePaths(stored), codePathsUnder(stored.homePath!!))
            assertEquals("the removed pick's code paths", emptyList<String>(), codePathsUnder(gone.homePath!!))
            assertFalse(configurable.isModified)
        }
    }

    /** The page for the model's copy of the Elixir SDK named [elixirName], reset as the SDK editor shows it. */
    private fun open(model: SdkModel, elixirName: String): Page {
        val elixirSdk = model.findSdk(elixirName)!!
        val modificator = EditorLists(elixirSdk.sdkModificator)
        val configurable = AdditionalDataConfigurable(model, modificator)
        configurable.setSdk(elixirSdk)
        val component = configurable.createComponent()
        configurable.reset()
        opened += configurable
        SdkFixtures.showBesideTabs(component)

        return Page(
            model,
            configurable,
            elixirSdk,
            erlangSdkField(component),
            suppressCheckBox(component),
            modificator,
            component,
        )
    }

    /** The page answers that it is on a Project Structure over its model, as a bare `ProjectSdksModel` otherwise isn't. */
    private fun onProjectStructure(): ProjectStructureFake = ProjectStructureFake.install(project, testRootDisposable)

    /** On a small IDE, whose SDK pages have no Project Structure over their model, though the fake's list lists them. */
    private fun onASmallIde(): ProjectStructureFake {
        ProcessOutput.isSmallIdeOverride = true
        return ProjectStructureFake.install(null, testRootDisposable)
    }

    /** A new Model with no data is left so, the plain combo stays, and a pick shows the hint and writes nothing yet. */
    private fun assertPageIsThePlainCombo(name: String, model: ProjectSdksModel = model()) {
        val erlang = erlang("$name Erlang", "27", "27.3.4")
        model.addSdk(erlang)
        model.addSdk(unpaired(name))
        val page = open(model, name)

        assertFalse(page.combo is SdkComboBox)
        assertNull(page.elixirSdk.sdkAdditionalData)

        page.pick(erlang)

        assertTrue(page.saveHint.isVisible)
        assertNull(liveErlangName(page.elixirSdk))
    }

    private fun refusal(model: ProjectSdksModel): String? =
        try {
            model.apply()
            null
        } catch (e: ConfigurationException) {
            e.message
        }

    /**
     * The message the model's check refuses [elixir]'s copy with, once [edit] has run on a model over the table, where
     * homes at [elsewhere] are on another machine; null when it takes it.
     */
    private fun machineRefusal(elixir: Sdk, elsewhere: String, edit: (ProjectSdksModel) -> Unit): String? {
        val model = ProjectSdksModel().apply { reset(project) }
        try {
            edit(model)
            model.projectSdks[elixir]!!.elixirAdditionalData!!.checkAcrossMachines(model, elsewhere)
            return null
        } catch (e: ConfigurationException) {
            return e.message
        } finally {
            model.disposeUIResources()
        }
    }

    private fun assertRefusedForNoErlang(model: ProjectSdksModel) {
        val refusal = refusal(model)
        assertTrue("refused with the sentence, not: $refusal", refusal?.endsWith(NO_ERLANG) == true)
    }

    /** [sdk] in the table, as the table holds it. */
    private fun saved(sdk: Sdk): Sdk {
        SdkFixtures.register(sdk)
        return ProjectJdkTable.getInstance().findJdk(sdk.name)!!
    }

    /** A saved Erlang SDK and a saved Elixir SDK [name] paired with it, its code paths set up from it. */
    private fun pairedInTable(name: String): Pair<Sdk, Sdk> = SdkFixtures.pairedInTable(name, add = ::saved)

    private fun unpaired(name: String): Sdk = SdkFixtures.elixirSdk(name, SdkFixtures.elixirHome("1.18.4"))

    /** Names the model's [copy] [name] while its table SDK keeps its own, as a refused Apply leaves a page's Name field. */
    private fun renameCopy(copy: Sdk, name: String) = SdkFixtures.commit(copy) { this.name = name }

    /** An Erlang SDK whose OTP version is already read. */
    private fun installed(name: String, major: String, otpVersion: String): Sdk = SdkFixtures.erlangSdk(name, install(major, otpVersion))

    /** An Elixir 1.20.4 SDK built for OTP 29, its versions already read. */
    private fun built(name: String): Sdk = SdkFixtures.elixirSdk(name, elixirInstall("1.20.4", "29"))

    private fun erlang(name: String, major: String, otpVersion: String): Sdk =
        SdkFixtures.erlangSdk(name, SdkFixtures.erlangHomeWithEbin(major, otpVersion))

    private fun paired(name: String, erlangName: String, erlangHome: String): Sdk =
        SdkFixtures.commitPairing(SdkFixtures.elixirSdk(name, SdkFixtures.elixirHome("1.18.4")), erlangName, erlangHome)

    /** The Erlang SDK name the live additional data holds, unlike [SdkFixtures.storedErlangName]'s XML read. */
    private fun liveErlangName(sdk: Sdk): String? = sdk.elixirAdditionalData?.getErlangSdkName()

    private class MovedHome(val page: Page, val erlang: Sdk, val homeA: String, val homeB: String)

    /**
     * The page of a saved Elixir SDK [name] set up at one home, its copy then committed as `SdkEditor.apply` leaves it after
     * IntelliJ IDEA's browse to another: the other home, with the first home's paths and version, and the page's modificator,
     * standing for the editor's home field and lists, holding the other home and still the first one's paths.
     */
    private fun openMovedHome(name: String): MovedHome {
        val homeA = homeWithSources("1.18.4")
        val homeB = homeWithSources("1.19.5")
        val (erlang, elixir) = setUpAt(name, homeA)
        val page = open(model(erlang, elixir), name)
        assertFalse("the two homes' versions differ", versionAt(homeA) == versionAt(homeB))
        page.modificator.homePath = homeB
        SdkFixtures.commit(page.elixirSdk) { homePath = homeB }
        return MovedHome(page, erlang, homeA, homeB)
    }

    /** A saved Erlang SDK with its code paths, and a saved Elixir SDK [name] at [home] paired with it, its paths and version set up. */
    private fun setUpAt(name: String, home: String): Pair<Sdk, Sdk> {
        val erlang = SdkFixtures.withCodePaths(saved(installed("$name Erlang", "29", "29.0.6")))
        val elixir = saved(SdkFixtures.commitPairing(SdkFixtures.elixirSdk(name, home), erlang))
        ElixirSdkPathConfigurator.configure(elixir)
        SdkFixtures.commit(elixir) { versionString = versionAt(home) }
        return erlang to elixir
    }

    /** An Elixir install built for OTP 29, its versions read, with a SOURCES root beside its `ebin`. */
    private fun homeWithSources(vsn: String): String =
        elixirInstall(vsn, "29").also { check(File(it, "lib/elixir/lib").mkdirs()) }

    private fun versionAt(home: String): String = ElixirSdkType.instance.getVersionString(home)

    /** An Elixir 1.20.4 SDK built for OTP 29, paired with [erlang], which the plugin named. */
    private fun marked(name: String, erlang: Sdk): Sdk =
        SdkFixtures.commitPairing(built(name), erlang, namedByPlugin = true)

    /** The page of a saved [marked] SDK [name] paired with a saved OTP 28 Erlang SDK, and a second saved Erlang SDK, OTP 27. */
    private fun openMarkedWithTwoErlangs(name: String): Pair<Page, Sdk> {
        val first = saved(installed("$name first Erlang", "28", "28.3.1"))
        val second = saved(installed("$name second Erlang", "27", "27.3.4"))
        return open(model(first, second, saved(marked(name, first))), name) to second
    }

    private fun assertFollows(list: ProjectStructureFake, page: Page, name: String) =
        SdkFixtures.waitUntil("the name follows to $name, not ${list.nameOf(page.elixirSdk)}") { list.nameOf(page.elixirSdk) == name }

    /** As the page's own editor's browse to [home]: its home field holds it, and then it is reported. */
    private fun Page.browse(home: String) {
        modificator.homePath = home
        (sdkModel as ProjectSdksModel).selectHome(elixirSdk.name, home)
    }

    /** As an SDK editor's browse to [home] reports it: an Elixir SDK named as the copy named [copyName], at [home]. */
    private fun ProjectSdksModel.selectHome(copyName: String, home: String) =
        multicaster.sdkHomeSelected(SdkFixtures.elixirSdk(copyName, home), home)

    private fun ProjectSdksModel.removeCopyOf(sdk: Sdk) = removeSdk(findSdk(sdk.name)!!)

    private fun ProjectSdksModel.projectSdkIsCopyOf(sdk: Sdk) {
        projectSdk = findSdk(sdk.name)
    }
}
