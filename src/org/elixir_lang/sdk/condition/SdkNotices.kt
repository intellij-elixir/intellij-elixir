package org.elixir_lang.sdk.condition

import com.intellij.notification.Notification
import com.intellij.notification.NotificationAction
import com.intellij.notification.NotificationType
import com.intellij.notification.impl.NotificationFullContent
import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.actionSystem.ActionPlaces
import com.intellij.openapi.actionSystem.ActionUiKind
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.CommonDataKeys
import com.intellij.openapi.actionSystem.DataContext
import com.intellij.openapi.actionSystem.PlatformCoreDataKeys
import com.intellij.openapi.actionSystem.ex.ActionUtil
import com.intellij.openapi.actionSystem.impl.SimpleDataContext
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.EDT
import com.intellij.openapi.application.ModalityState
import com.intellij.openapi.application.ReadAction
import com.intellij.openapi.components.service
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.fileEditor.OpenFileDescriptor
import com.intellij.openapi.help.HelpManager
import com.intellij.openapi.module.Module
import com.intellij.openapi.module.ModuleManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.project.currentOrDefaultProject
import com.intellij.openapi.util.text.StringUtil
import com.intellij.openapi.wm.WindowManager
import com.intellij.ui.ComponentUtil
import com.intellij.util.concurrency.ThreadingAssertions
import com.intellij.util.concurrency.annotations.RequiresReadLock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.elixir_lang.action.refreshElixirSdks
import org.elixir_lang.help.HelpTopic
import org.elixir_lang.mix.project.ProjectModuleSetupValidator.FolderMarkIssue
import org.elixir_lang.mix.project.found.CreatedMixProjects
import org.elixir_lang.mix.project.found.OfferAnswer
import org.elixir_lang.mix.project.found.newestMade
import org.elixir_lang.notification.setup_sdk.DontAskAgain
import org.elixir_lang.sdk.SdkVersionsStore
import org.elixir_lang.sdk.choice.RowPick
import org.elixir_lang.sdk.choice.SdkChoice
import org.elixir_lang.sdk.choice.SdkRowsAnswer
import org.elixir_lang.sdk.choice.writeAnswer
import org.elixir_lang.sdk.condition.SdkCondition.Refused
import org.elixir_lang.sdk.elixir.ElixirSdkAssignment
import org.elixir_lang.sdk.elixir.ElixirSdkMutation
import org.elixir_lang.sdk.elixir.SdkPageInDialog
import org.elixir_lang.sdk.elixir.SdkRenames
import org.elixir_lang.sdk.elixir.SdkRenamesRepair
import org.elixir_lang.sdk.elixir.SdkSettingsOpener
import org.elixir_lang.sdk.elixir.SettingsPage
import org.elixir_lang.sdk.erlang.ErlangMoveRenames
import org.elixir_lang.sdk.wsl.wslCompat
import org.elixir_lang.tool_manager.BuiltInToolManagers
import org.elixir_lang.tool_manager.ElixirToolManager
import org.elixir_lang.tool_manager.PinsTarget
import org.elixir_lang.tool_manager.RefusedConfig
import org.elixir_lang.tool_manager.ToolManagerActions
import org.elixir_lang.tool_manager.ToolManagerAnalysisResult
import org.elixir_lang.tool_manager.ToolManagerOffers
import org.elixir_lang.tool_manager.ToolManagerSdkAnalyser
import org.elixir_lang.tool_manager.ToolManagerSdkCheckerService
import org.elixir_lang.tool_manager.ToolManagerUse
import org.elixir_lang.tool_manager.ToolManagerVersions
import org.elixir_lang.tool_manager.UnreadConfig
import org.elixir_lang.tool_manager.UseToolManager
import org.elixir_lang.tool_manager.configureFromLink
import org.elixir_lang.tool_manager.displayName
import org.elixir_lang.tool_manager.providesEnvironment
import org.elixir_lang.tool_manager.toolManager
import org.elixir_lang.util.ElixirCoroutineService
import org.elixir_lang.util.WriteActions
import org.elixir_lang.util.firstInSentence
import org.elixir_lang.util.inSentence
import java.awt.Component
import java.nio.file.Path

/**
 * What one notice is about: a condition, and for an OTP mismatch, its Elixir SDK. Its [title] names its notification
 * group too. "Don't ask again", and the platform's "Don't show again", silence every notice with its [doNotAskId], which
 * Settings > Notifications also lists it by.
 */
internal sealed class NoticeCause(val title: String, val doNotAskId: String = title) {
    data object ElixirSdkNotValid : NoticeCause("Elixir SDK not valid")

    data object ErlangSdkMissing : NoticeCause("Erlang SDK missing")

    data class OtpVersionMismatch(val elixirSdk: String) : NoticeCause("OTP version mismatch")

    data object UmbrellaSdksDiffer : NoticeCause("Umbrella SDKs differ")

    data object ElixirSdkWarning : NoticeCause("Elixir SDK Warning")

    data object ProjectStructureSuboptimal : NoticeCause("Elixir: Project Structure Suboptimal")

    data object MixProjectsWithoutModules : NoticeCause("Mix projects without modules")

    data object ToolManager : NoticeCause("Elixir SDK tool manager")

    data object PinDrift : NoticeCause("Elixir SDK tool manager", "Elixir SDK differs from the tool manager")

    data object ToolManagerConfigRefused : NoticeCause("Elixir SDK tool manager", "Elixir tool manager needs permission")

    data object ToolManagerConfigUnreadable :
        NoticeCause("Elixir SDK tool manager", "Elixir tool manager can't read its config")

    /** Told once per project session, even after it clears. */
    data object ToolManagerOffer : NoticeCause("Elixir", "Elixir tool manager offer")
}

/**
 * One cause's notice: its [members] (a module with its reason for [NoticeCause.ElixirSdkNotValid], an Elixir SDK with
 * its reason for [NoticeCause.ErlangSdkMissing], a module for [NoticeCause.OtpVersionMismatch], an [UmbrellaSplit] for
 * [NoticeCause.UmbrellaSdksDiffer], an Elixir SDK for [NoticeCause.ElixirSdkWarning], a folder for
 * [NoticeCause.ProjectStructureSuboptimal] and [NoticeCause.MixProjectsWithoutModules], an error for
 * [NoticeCause.ToolManager], a [PinDifference] for [NoticeCause.PinDrift], a config's path for
 * [NoticeCause.ToolManagerConfigRefused] and [NoticeCause.ToolManagerConfigUnreadable], itself for [NoticeCause.ToolManagerOffer]), its [lines], the [modules] its
 * links act on, what the [toolManager] offers them, the tool managers the open notice [offers], the Elixir SDK whose
 * [page] its links open, if any.
 * An Elixir SDK warning's links refresh its [members]. An OTP mismatch's links open its cause's Elixir SDK, so it has
 * no [page]. A [title] and an HTML [body], already escaped, replace its cause's title and its [lines]. An Elixir SDK
 * not valid offers [use], the one working Elixir SDK, if there is one. A pin drift's link quiets [quiets]: the
 * differences it tells but what to install, and the own ones of the apps told as their root. The Mix projects
 * [withoutModules] say which links that notice has.
 */
internal data class Notice(
    val cause: NoticeCause,
    val members: Set<Any>,
    val lines: List<String>,
    val modules: List<String> = emptyList(),
    val toolManager: ToolManagerActions = ToolManagerActions.NONE,
    val offers: ToolManagerOffers = emptyMap(),
    val page: String? = null,
    val title: String? = null,
    val body: String? = null,
    val use: String? = null,
    val quiets: List<PinDifference> = emptyList(),
    val withoutModules: MixProjectsWithoutModules = MixProjectsWithoutModules(),
    val type: NotificationType = NotificationType.WARNING,
)

/** A link a notice offers: its label, and what a click does. */
internal class SdkLink(val label: String, val click: (AnActionEvent) -> Unit)

/** Adds [links] as this notification's actions, in order. */
internal fun Notification.addLinks(links: List<SdkLink>): Notification = apply {
    for (link in links) addAction(NotificationAction.create(link.label) { event, _ -> link.click(event) })
}

/** The notices [answer] gives, with what the tool managers' latest [analysis] offers. */
internal fun noticesOf(answer: ProjectSdkAnswer, analysis: ToolManagerAnalysisResult?): List<Notice> {
    val refusals = answer.modules.values.filterIsInstance<Refused>().map(Refused::refusal)

    return buildList {
        addAll(noticesOf(refusals, analysis, answer.onlyWorkingElixirSdk, answer.deletions, answer.splits.roots))
        addAll(otpVersionMismatches(answer))
        umbrellaSdksDiffer(answer)?.let(::add)
        elixirSdkWarning(answer)?.let(::add)
        projectStructureSuboptimal(answer)?.let(::add)
        pinDriftNotice(answer, analysis)?.let(::add)
        mixProjectsWithoutModules(answer)?.let(::add)
    }
}

/**
 * The notices [refusals] give, one per cause, an Elixir SDK not valid offering [use], each telling [deletions]; [roots] are
 * those of the umbrella apps split from them.
 */
internal fun noticesOf(
    refusals: List<SdkRefusal>,
    analysis: ToolManagerAnalysisResult?,
    use: String? = null,
    deletions: Deletions = Deletions(),
    roots: Map<String, String> = emptyMap(),
): List<Notice> =
    listOfNotNull(elixirSdkNotValid(refusals, analysis, use, deletions, roots), erlangSdkMissing(refusals, deletions))

/** Whether this notice tells an SDK's deletion. */
internal val Notice.tellsADeletion: Boolean
    get() = members.any { (it as? ElixirMember)?.reason is ElixirReason.Deleted || (it as? ErlangMember)?.reason is ErlangReason.Deleted }

private fun elixirSdkNotValid(
    refusals: List<SdkRefusal>,
    analysis: ToolManagerAnalysisResult?,
    use: String?,
    deletions: Deletions,
    roots: Map<String, String>,
): Notice? {
    val members = refusals
        .mapNotNull { ElixirMember.of(it, deletions) }
        // An umbrella's condition is that of each of its apps it is named for.
        .distinct()
        .sortedWith(compareBy<ElixirMember> { it.reason.order }.then(byName { it.module }))
    // An Elixir SDK's home read through the SDK alone names no module, so it gets no line, only its page.
    val page = members.firstNotNullOfOrNull { (it.reason as? ElixirReason.HomeGone)?.sdk }
        ?: refusals.firstNotNullOfOrNull { (it as? ElixirSdkHomeGone)?.sdk }
    if (members.isEmpty() && page == null) return null
    val modules = members.map(ElixirMember::module)
    val toolManager = ToolManagerActions.of(analysis, modules, roots)
    val lines = members
        .groupBy({ it.reason to toolManager.clauses[it.module] }, ElixirMember::module)
        .map { (why, names) -> elixirLine(why.first, names).let { line -> why.second?.after(line, names.size) ?: line } } +
        listOfNotNull(toolManager.difference)

    return Notice(
        NoticeCause.ElixirSdkNotValid,
        members.toSet(),
        lines,
        modules,
        toolManager,
        page = page,
        use = use,
    )
}

/** Why modules have no working Elixir SDK, apart from which modules: those with one reason share a line, in [order]. */
private sealed class ElixirReason(val order: Int) {
    data class Deleted(val name: String) : ElixirReason(-1)

    data object None : ElixirReason(0)

    data class NotFound(val name: String) : ElixirReason(1)

    data class HomeGone(val sdk: String, val home: String?, val distribution: String?) : ElixirReason(2)
}

/** A [module] the "Elixir SDK not valid" notice names, for [reason]. */
private data class ElixirMember(val reason: ElixirReason, val module: String) {
    companion object {
        /** [refusal]'s member, or null for one this notice doesn't tell; a module [deletions] holds names its deletion. */
        fun of(refusal: SdkRefusal, deletions: Deletions = Deletions()): ElixirMember? =
            when (refusal) {
                is NoElixirSdk -> ElixirMember(ElixirReason.None, refusal.module)
                is ElixirSdkNotFound -> ElixirMember(
                    if (deletions.modules[refusal.module] == refusal.name) ElixirReason.Deleted(refusal.name)
                    else ElixirReason.NotFound(refusal.name),
                    refusal.module,
                )
                is ElixirSdkHomeGone -> refusal.module?.let { module ->
                    ElixirMember(ElixirReason.HomeGone(refusal.sdk, refusal.home, refusal.distribution), module)
                }
                is NoErlangSdk -> null
            }
    }
}

/** Whether the "Elixir SDK not valid" notice tells this condition. */
internal val SdkCondition.isElixirSdkNotValid: Boolean
    get() = elixirSdkNotValidOf != null

/** The module the "Elixir SDK not valid" notice names for this condition, where it says what a tool manager offers it. */
internal val SdkCondition.elixirSdkNotValidOf: String?
    get() = (this as? Refused)?.refusal?.let(ElixirMember::of)?.module

/** This refusal's one sentence, then why its module's pins can't be used, if [notices], its own among them, say. */
internal fun SdkRefusal.sentenceIn(notices: List<Notice>): String {
    val module = ElixirMember.of(this)?.module
    return notices.firstNotNullOfOrNull { it.toolManager.clauses[module] }?.after(sentence) ?: sentence
}

private fun elixirLine(reason: ElixirReason, modules: List<String>): String {
    val subject = modules.firstInSentence()
    val uses = if (modules.size == 1) "uses" else "use"
    val noSdk = noSdk(subject, modules.size, "Elixir")

    return when (reason) {
        is ElixirReason.Deleted -> "Elixir SDK '${reason.name}' was deleted. $noSdk"
        ElixirReason.None -> noSdk
        is ElixirReason.NotFound -> "$subject $uses Elixir SDK '${reason.name}', which doesn't exist on this machine."
        is ElixirReason.HomeGone -> "$subject $uses Elixir SDK '${reason.sdk}', " +
            when {
                reason.distribution != null -> "whose home is in WSL distribution '${reason.distribution}', which is not installed."
                reason.home != null -> "whose home ${reason.home} doesn't exist. Was it uninstalled?"
                else -> "whose home doesn't exist."
            }
    }
}

private fun erlangSdkMissing(refusals: List<SdkRefusal>, deletions: Deletions): Notice? {
    val members = refusals
        .filterIsInstance<NoErlangSdk>()
        .map { refusal ->
            // Files gone name an Erlang SDK still in the table, which the deletion doesn't explain.
            val deleted = deletions.elixirSdks[refusal.elixirSdk]?.takeIf { refusal.reason !is NoErlangSdk.Reason.FilesGone }
            ErlangMember(if (deleted != null) ErlangReason.Deleted(deleted) else ErlangReason.Refused(refusal.reason), refusal.elixirSdk)
        }
        .distinct()
        .sortedWith(compareBy<ErlangMember> { it.reason.order }.then(byName { it.elixirSdk }))
        .ifEmpty { return null }
    val lines = members
        .groupBy(ErlangMember::reason, ErlangMember::elixirSdk)
        .map { (reason, sdks) -> erlangLine(reason, sdks) }

    return Notice(NoticeCause.ErlangSdkMissing, members.toSet(), lines, page = members.first().elixirSdk)
}

/** Why Elixir SDKs have no working Erlang SDK, apart from which: those with one reason share a line, in [order]. */
private sealed class ErlangReason(val order: Int) {
    data class Deleted(val name: String) : ErlangReason(-1)

    data class Refused(val reason: NoErlangSdk.Reason) : ErlangReason(
        when (reason) {
            NoErlangSdk.Reason.Unpaired -> 0
            is NoErlangSdk.Reason.NotFound -> 1
            is NoErlangSdk.Reason.FilesGone -> 2
        },
    )
}

/** An [elixirSdk] the "Erlang SDK missing" notice names, for [reason]. */
private data class ErlangMember(val reason: ErlangReason, val elixirSdk: String)

/** "[subject] has no <[language]> SDK.", or "have" where it is [count] holders. */
private fun noSdk(subject: String, count: Int, language: String): String =
    "$subject ${if (count == 1) "has" else "have"} no $language SDK."

private fun erlangLine(reason: ErlangReason, elixirSdks: List<String>): String =
    when (reason) {
        is ErlangReason.Deleted -> "Erlang SDK '${reason.name}' was deleted. ${noSdk(elixirSdks.inSentence(), elixirSdks.size, "Erlang")}"
        is ErlangReason.Refused -> erlangLine(reason.reason, elixirSdks)
    }

private fun erlangLine(reason: NoErlangSdk.Reason, elixirSdks: List<String>): String {
    val subject = elixirSdks.inSentence()

    return when (reason) {
        NoErlangSdk.Reason.Unpaired -> noSdk(subject, elixirSdks.size, "Erlang")
        is NoErlangSdk.Reason.NotFound -> "$subject's Erlang SDK '${reason.erlang}' doesn't exist."
        is NoErlangSdk.Reason.FilesGone -> "$subject's Erlang SDK '${reason.erlang}' has no files" +
            when {
                reason.distribution != null -> ": its home is in WSL distribution '${reason.distribution}', which is not installed."
                reason.home != null -> ": its home ${reason.home} doesn't exist."
                else -> "."
            }
    }
}

private fun otpVersionMismatches(answer: ProjectSdkAnswer): List<Notice> =
    answer.modules
        .mapNotNull { (module, condition) ->
            condition.otpMismatch?.let { module to it }
        }
        .groupBy({ it.second }, { it.first })
        .entries
        .sortedWith(byName { it.key.elixirSdk })
        .map { (mismatch, modules) ->
            val sorted = modules.sortedWith(byName { it })
            Notice(
                NoticeCause.OtpVersionMismatch(mismatch.elixirSdk),
                sorted.toSet(),
                listOf("${mismatch.sentence} Mix may fail to start."),
                sorted,
            )
        }

/**
 * The split umbrellas' notice: a line for each of [ProjectSdkAnswer.splits], which is all its banner says,
 * then, in the notification, why that matters.
 */
private fun umbrellaSdksDiffer(answer: ProjectSdkAnswer): Notice? {
    val splits = answer.splits.sortedWith(byName { it.app }).ifEmpty { return null }
    val lines = splits.map(UmbrellaSplit::sentence)

    return Notice(
        NoticeCause.UmbrellaSdksDiffer,
        splits.toSet(),
        lines,
        splits.map(UmbrellaSplit::app),
        body = (lines + "An umbrella builds with one Elixir SDK.").joinToString("<br>", transform = StringUtil::escapeXmlEntities),
    )
}

/** The broken classpaths' notice: a line for each Elixir SDK whose classpath is broken. */
private fun elixirSdkWarning(answer: ProjectSdkAnswer): Notice? {
    val broken = answer.classpaths.entries.sortedWith(byName { it.key }).ifEmpty { return null }
    val lines = broken.map { (_, classpath) -> "Elixir SDK ${classpath.version}: ${classpath.issues.joinToString("; ")}." }

    return Notice(NoticeCause.ElixirSdkWarning, broken.mapTo(linkedSetOf()) { it.key }, lines)
}

/** The unmarked folders' notice: the one folder not marked as Mix marks it, else how many and in how many modules. */
private fun projectStructureSuboptimal(answer: ProjectSdkAnswer): Notice? {
    val issues = answer.folderMarks.ifEmpty { return null }
    val summary = issues.singleOrNull()
        ?.let { "${it.folderRelativePath}/ is not marked as ${it.folderMark.displayName} in module '${it.moduleName}'" }
        ?: run {
            val modules = issues.distinctBy(FolderMarkIssue::moduleName).size
            "${issues.size} folder mark ${StringUtil.pluralize("issue", issues.size)} across $modules ${StringUtil.pluralize("module", modules)}"
        }

    return Notice(
        NoticeCause.ProjectStructureSuboptimal,
        issues.toSet(),
        listOf("$summary. Some code insight features may not work correctly."),
    )
}

/** The notice of the Mix projects with no module: each umbrella's apps in its module, then the others. */
private fun mixProjectsWithoutModules(answer: ProjectSdkAnswer): Notice? {
    val without = answer.withoutModules
    if (without.folders.isEmpty()) return null

    return Notice(
        NoticeCause.MixProjectsWithoutModules,
        without.folders,
        lines = emptyList(),
        body = listOfNotNull(appsInTheirUmbrellas(without.inUmbrellas), othersWithoutModules(without)).joinToString("<br>"),
        withoutModules = without,
        type = NotificationType.INFORMATION,
    )
}

/** What [umbrellas]' modules hold as plain folders, and why each is better a module, as HTML; null for none. */
private fun appsInTheirUmbrellas(umbrellas: List<AppsWithoutModules>): String? {
    fun code(name: String) = "<code>${StringUtil.escapeXmlEntities(name)}</code>"
    if (umbrellas.isEmpty()) return null
    val each = umbrellas.map { (umbrella, apps) ->
        val are = if (apps.size == 1) "app %s is currently configured as a plain subfolder" else "apps %s are currently configured as plain subfolders"
        "${code(umbrella)} is an umbrella app; its child ${are.format(apps.map(::code).firstInSentence())} in ${code(umbrella)}'s IDE module."
    }
    return (each + "For the most accurate code intelligence, we recommend that child apps are configured with their own IDE modules.").joinToString(" ")
}

/** The Mix projects [without] has outside its umbrellas, as HTML; null for none. */
private fun othersWithoutModules(without: MixProjectsWithoutModules): String? {
    val paths = without.paths
    if (paths.isEmpty()) return null
    val other = if (without.inUmbrellas.isEmpty()) "" else "other "
    val have = if (paths.size == 1) "has" else "have"
    return "${paths.size} ${other}Mix ${StringUtil.pluralize("project", paths.size)} in this project $have no module:<br>" +
        StringUtil.escapeXmlEntities(paths.firstInSentence())
}

/** The latest analysis of what [project]'s tool managers pin, if any. */
internal fun toolManagerAnalysis(project: Project): ToolManagerAnalysisResult? =
    ToolManagerSdkAnalyser.getInstanceIfRegistered(project)?.latestAnalysisResult

/**
 * [notice]'s links, in the order shown, with [ask] asking the chooser for the modules found by name, on their pins first
 * or not; those that need a project are left out with no [project]. A tool manager's links, which can come later, lead,
 * so they never move the others in a banner; "Use <name>" is offered only without them. Each link acts, when clicked, on
 * the cause's notice [now]: a notification kept after its notice changed still holds the links made for the old one.
 * "Use <name>" acts on the SDK it names, and one that trusts a config on that config alone, which the user read.
 */
internal fun linksOf(
    project: Project?,
    notice: Notice,
    now: () -> Notice = { notice },
    ask: ((modules: List<Module>, pinsFirst: Boolean) -> Unit)? = null,
): List<SdkLink> {
    val choose = project?.let { choose(it, notice.modules, { now().modules }, pinsFirst = notice.cause == NoticeCause.PinDrift, ask) }
    val toolManager = project?.let { toolManagerLinks(it, notice.toolManager) { now().toolManager } }.orEmpty()

    return when (val cause = notice.cause) {
        NoticeCause.ElixirSdkNotValid -> toolManager + listOfNotNull(
            notice.use?.takeIf { toolManager.isEmpty() }?.let { name ->
                project?.let { use(it, name) { now().modules } }
            },
            choose,
            notice.page?.let { editSdk(project) { now().page } },
        )
        NoticeCause.ErlangSdkMissing -> listOf(chooseErlang(project) { now().page })
        is NoticeCause.OtpVersionMismatch ->
            listOfNotNull(choose, chooseErlang(project) { cause.elixirSdk }, dontWarn(cause.elixirSdk))
        NoticeCause.UmbrellaSdksDiffer -> listOfNotNull(choose)
        NoticeCause.ElixirSdkWarning -> listOfNotNull(project?.let { refresh(it) { now().members.filterIsInstance<String>() } })
        NoticeCause.ProjectStructureSuboptimal -> project?.let { listOf(reconfigureNow(it), dontAskAgain(it, cause)) }.orEmpty()
        NoticeCause.MixProjectsWithoutModules -> project?.let { answersTo(it, notice.withoutModules) }.orEmpty()
        NoticeCause.ToolManager -> listOf(openModuleSdks())
        NoticeCause.PinDrift -> toolManager + listOfNotNull(choose, project?.let { dontWarn(it, notice.quiets) { now().quiets } })
        NoticeCause.ToolManagerConfigRefused, NoticeCause.ToolManagerConfigUnreadable ->
            toolManager + listOfNotNull(project?.let { dontAskAgain(it, cause) })
        NoticeCause.ToolManagerOffer -> project?.let { offerLinks(it, notice.offers) { now().offers } + dontAskAgain(it, cause) }.orEmpty()
    }
}

/** A link opening the settings page where each module's SDK is picked when clicked. */
private fun openModuleSdks() =
    SdkLink("Open ${SdkSettingsOpener.getInstance().targetName()}...") { SdkSettingsOpener.getInstance().open(it, SettingsPage.MODULE_SDKS) }

/** An event at [place] in [project], from the context [parent]. */
internal fun eventIn(project: Project, parent: DataContext, place: String): AnActionEvent {
    val context = SimpleDataContext.builder().setParent(parent).add(CommonDataKeys.PROJECT, project).build()

    return AnActionEvent.createEvent(context, null, place, ActionUiKind.NONE, null)
}

/** A link adding every Mix module's missing folder marks when clicked, then scanning again. */
private fun reconfigureNow(project: Project) =
    SdkLink("Reconfigure Now") { event ->
        ActionManager.getInstance().getAction("Elixir.ReconfigureModuleSetup")?.let { reconfigure ->
            ActionUtil.performAction(reconfigure, eventIn(project, event.dataContext, ActionPlaces.NOTIFICATION))
        }
        project.service<ProjectSdkConditions>().request()
    }

/** The links that answer for [project]'s Mix projects [without] modules, and what an umbrella's are for where one is named. */
private fun answersTo(project: Project, without: MixProjectsWithoutModules): List<SdkLink> = listOfNotNull(
    answerOffer(project, if (without.paths.isEmpty()) "Configure child app modules" else "Add modules", OfferAnswer.ADD_MODULES),
    answerOffer(project, "Leave as they are", OfferAnswer.LEAVE_AS_THEY_ARE),
    SdkLink("Learn more") { HelpManager.getInstance().invokeHelp(HelpTopic.UMBRELLA_PROJECTS.id) }.takeIf { without.inUmbrellas.isNotEmpty() },
)

/** A link giving [answer] about [project]'s Mix projects with no module when clicked. */
private fun answerOffer(project: Project, label: String, answer: OfferAnswer) =
    SdkLink(label) { project.service<CreatedMixProjects>().answer(answer) }

/** A link telling [cause] no more in [project] for this user when clicked. */
private fun dontAskAgain(project: Project, cause: NoticeCause) =
    SdkLink(DontAskAgain.LABEL) { project.service<ProjectSdkConditions>().dontAskAgain(cause) }

/**
 * A link quieting the differences [now] gives in [project] when clicked, then scanning again, shown while there are
 * [differences]: none when all the notice tells is what to install.
 */
private fun dontWarn(project: Project, differences: List<PinDifference>, now: () -> List<PinDifference>): SdkLink? {
    if (differences.isEmpty()) return null

    return SdkLink("Don't warn about this difference") {
        project.service<QuietedDifferences>().quiet(now())
        project.service<ProjectSdkConditions>().request()
    }
}

/** A link setting [sdks]' paths up again from their homes when clicked, then scanning again. */
private fun refresh(project: Project, sdks: () -> List<String>) =
    SdkLink("Refresh Elixir SDK") {
        // A notice keeps the names it was posted with, so an SDK may have been renamed since.
        val found = sdks().mapNotNullTo(mutableSetOf(), SdkRenames.getInstance()::sdkNamed)
        if (found.isNotEmpty()) refreshElixirSdks(project, found)
        project.service<ProjectSdkConditions>().request()
    }

/** The links of what [actions] offers, acting, when clicked, on what [now] gives. */
private fun toolManagerLinks(project: Project, actions: ToolManagerActions, now: () -> ToolManagerActions): List<SdkLink> =
    pinLinks(project, actions) { now().linked } + actions.toTrust?.let { trustLinks(project, it) { now().refused } }.orEmpty() +
        listOfNotNull(actions.unreadable.values.firstOrNull()?.let { openLink(project, it) { now().unreadable.values } })

private fun pinLinks(
    project: Project,
    actions: ToolManagerActions,
    now: () -> Map<String, ToolManagerVersions>,
): List<SdkLink> {
    val pins = actions.pins.values.ifEmpty { return emptyList() }
    if (actions.use != ToolManagerUse.Undecided) return listOf(configureFrom(project, pins.first(), now))
    val manager = pins.first().toolManager ?: return emptyList()

    return useLinks(project, manager, actions.agreedVersions?.let { " ($it)" }.orEmpty(), now)
}

/** The links that use each of [offers]' tool managers, in order, the first with its environment too. */
private fun offerLinks(
    project: Project,
    offers: ToolManagerOffers,
    now: () -> ToolManagerOffers,
): List<SdkLink> =
    offers.keys.flatMapIndexed { index, manager ->
        val pins = { now()[manager].orEmpty() }
        if (index == 0) useLinks(project, manager, "", pins) else listOf(use(project, manager, environment = false, pins))
    }

/**
 * The links that trust [refused] and open it, from the folder [now] refuses that same config in, if it still does. They
 * keep to the config they were made for, which is the one the notice names: the user must not trust another, unread.
 */
private fun trustLinks(project: Project, refused: RefusedConfig, now: () -> List<RefusedConfig>): List<SdkLink> {
    val manager = BuiltInToolManagers.getInstance().named(refused.toolManagerName) ?: return emptyList()
    val trust = "Trust folder in ${manager.displayName}"
    val latest = { now().find { it.config.path == refused.config.path } ?: refused }

    return listOfNotNull(
        SdkLink(trust) {
            val clicked = latest()
            ToolManagerSdkCheckerService.getInstance(project).trust(manager, clicked.folder, clicked.config, trust)
        },
        refused.file?.let { file -> SdkLink("Open ${refused.nameIn(project)}") { open(project, latest().file ?: file) } },
    )
}

/**
 * A link opening [unread] at its mistake, or, when clicked after that has moved, the first of [now] its label names at
 * its own; none with no file to open.
 */
private fun openLink(project: Project, unread: UnreadConfig, now: () -> Collection<UnreadConfig>): SdkLink? {
    if (unread.file == null) return null
    val name = unread.nameIn(project)

    return SdkLink("Open $name") {
        val opened = now().firstOrNull { it.file != null && it.nameIn(project) == name } ?: unread
        opened.file?.let { open(project, it, opened.config.line ?: 1) }
    }
}

/** Opens [file] in [project]'s editor, if it is still there, at the start of [line], from 1, where given. */
private fun open(project: Project, file: Path, line: Int? = null) {
    project.service<ElixirCoroutineService>().scope.launch {
        val found = withContext(Dispatchers.IO) { wslCompat.findFileByPath(file.toString(), refresh = true) } ?: return@launch
        withContext(Dispatchers.EDT) {
            if (line == null) FileEditorManager.getInstance(project).openFile(found, true)
            else OpenFileDescriptor(project, found, line - 1, 0).navigate(true)
        }
    }
}

/** A link configuring the modules [now] gives when clicked, from their pins there of [pins]' tool manager. */
private fun configureFrom(project: Project, pins: ToolManagerVersions, now: () -> Map<String, ToolManagerVersions>): SdkLink {
    val link = configureFromLink(pins.displayName)

    return SdkLink(link) { event ->
        withTargets(project, pins.toolManagerName, now(), event) { targets, acting ->
            ToolManagerSdkCheckerService.getInstance(project).configure(targets, acting, link)
        }
    }
}

/** "Use [manager] with its environment", its label ending in [versions], if it has one, then "Use [manager]". */
private fun useLinks(
    project: Project,
    manager: ElixirToolManager,
    versions: String,
    now: () -> Map<String, ToolManagerVersions>,
): List<SdkLink> = listOfNotNull(
    if (providesEnvironment(manager)) use(project, manager, environment = true, now, " with its environment$versions") else null,
    use(project, manager, environment = false, now),
)

/**
 * A link making [manager] the project's tool manager when clicked, its [environment] applied or not, and configuring the
 * modules it pins of those [now] gives then.
 */
private fun use(
    project: Project,
    manager: ElixirToolManager,
    environment: Boolean,
    now: () -> Map<String, ToolManagerVersions>,
    how: String = "",
): SdkLink {
    val link = "Use ${manager.displayName}$how"

    return SdkLink(link) { event ->
        withTargets(project, manager.name, now(), event) { targets, acting ->
            UseToolManager.use(project, manager, environment, targets, acting, link)
        }
    }
}

/**
 * Gives [act] the modules of [told] still there that the tool manager named [toolManager] pins, with their pins, and the
 * window [event] came from; nothing with none.
 */
private fun withTargets(
    project: Project,
    toolManager: String,
    told: Map<String, ToolManagerVersions>,
    event: AnActionEvent,
    act: (List<PinsTarget>, Component) -> Unit,
) {
    // The link of a notice kept after the project's pins changed may find another tool manager's.
    val pins = told.filterValues { it.toolManagerName == toolManager }
    val modules = pins.keys.mapNotNull(ModuleManager.getInstance(project)::findModuleByName)
    val targets = ReadAction
        .computeBlocking<Map<Module, List<Module>>, Throwable> { withApps(SdkConditions.umbrellaRoots(project), modules) }
        .map { (module, apps) -> PinsTarget.OfModule(module, pins.getValue(module.name), apps) }
    val acting = actingWindow(project, event)
    if (targets.isNotEmpty() && acting != null) act(targets, acting)
}

/**
 * Those of [modules] to write an Elixir SDK to, each with its umbrella apps in [roots], which take its entry: an app that
 * isn't split from it, as the notice names only it, and an app in [modules] itself, which is then written nothing of its own.
 */
@RequiresReadLock
private fun withApps(roots: Map<Module, Module>, modules: List<Module>): Map<Module, List<Module>> =
    modules.filter { SdkConditions.rootGiven(it, roots, modules) == null }.associateWith { module ->
        roots.filterValues(module::equals).keys.filter { it in modules || ElixirSdkAssignment.splitFrom(it, module) == null }
    }

/**
 * A link asking the chooser for [named]'s modules when clicked, on their pins first when [pinsFirst], through [ask] if
 * given, shown while [modules] names one.
 */
internal fun choose(
    project: Project,
    modules: List<String>,
    named: () -> List<String>,
    pinsFirst: Boolean = false,
    ask: ((modules: List<Module>, pinsFirst: Boolean) -> Unit)? = null,
): SdkLink? {
    // With no module named, a click would find nothing to ask for.
    if (modules.isEmpty()) return null

    return SdkLink("Choose Elixir SDK...") { event ->
        val found = named().mapNotNull(ModuleManager.getInstance(project)::findModuleByName)
        if (found.isEmpty()) return@SdkLink
        if (ask != null) ask(found, pinsFirst)
        else SdkChoice.getInstance().ask(project, found, actingWindow(project, event), focus = newestMade(found), pinsFirst = pinsFirst)
    }
}

/**
 * A link giving [named]'s modules the Elixir SDK [name] when clicked, while it is still the one working Elixir SDK; else
 * writing nothing and scanning again, which no change source may have asked for, as when the SDK's WSL distribution is
 * removed. A notification whose link is refused is told again with the links it has now.
 */
private fun use(project: Project, name: String, named: () -> List<String>) =
    SdkLink("Use $name") { event ->
        val answer = ReadAction.computeBlocking<SdkRowsAnswer?, Throwable> { useAnswer(project, name, named()) }
        if (answer != null) writeAnswer(project, answer)
        else project.service<ProjectSdkConditions>().tellAgain(event.getData(Notification.KEY))
    }

/**
 * The chooser's answer giving those of [named]'s modules whose Elixir SDK is still not valid the Elixir SDK [name], found
 * as a stored name is, renames followed; null unless it is [SdkConditions.onlyWorkingElixirSdk], or with no such module.
 * A module reading its facet, or naming an SDK of its own, is given it there; the rest read the project SDK. [withApps]
 * says which umbrella apps take their root's.
 */
@RequiresReadLock
private fun useAnswer(project: Project, name: String, named: List<String>): SdkRowsAnswer? {
    val sdk = SdkRenames.getInstance().sdkNamed(name)
        ?.takeIf { it.name == SdkConditions.onlyWorkingElixirSdk(project) }
        ?: return null
    val roots = SdkConditions.umbrellaRoots(project)
    // The notice can be older than a change the scan hasn't answered yet, as a facet removed.
    val found = named
        .mapNotNull(ModuleManager.getInstance(project)::findModuleByName)
        .filter { SdkConditions.covers(it) && SdkConditions.of(it, roots).isElixirSdkNotValid }
        .ifEmpty { return null }
    val targets = withApps(roots, found)
    val (own, inheriting) = targets.keys.partition { ElixirSdkAssignment.entry(it) != ElixirSdkAssignment.Entry.Inherited }

    return SdkRowsAnswer(sdk.takeIf { inheriting.isNotEmpty() }, own.associateWith { RowPick.Own(sdk) }, null, targets)
}

private fun chooseErlang(project: Project?, elixirSdk: () -> String?) = openPage("Choose Erlang SDK...", project, elixirSdk)

private fun editSdk(project: Project?, elixirSdk: () -> String?) = openPage("Edit SDK...", project, elixirSdk)

/** A link opening [elixirSdk]'s page in the SDK dialog, while it names one; with no project, in the default project. */
private fun openPage(label: String, project: Project?, elixirSdk: () -> String?) =
    SdkLink(label) { event ->
        // A report keeps the name it was posted with, so the SDK may have been renamed since.
        val sdk = elixirSdk()?.let(SdkRenames.getInstance()::sdkNamed) ?: return@SdkLink
        val over = currentOrDefaultProject(event.project ?: project)
        val parent = actingWindow(over, event) ?: return@SdkLink
        SdkPageInDialog.getInstance().editInSdkDialog(over, sdk, parent, made = false)
    }

private fun actingWindow(project: Project, event: AnActionEvent): Component? =
    actingWindow(project, event.getData(PlatformCoreDataKeys.CONTEXT_COMPONENT))

/**
 * The window [component], where the user clicked, is in, which outlives a balloon the click closes; else [project]'s
 * window, else [component].
 */
internal fun actingWindow(project: Project, component: Component?): Component? =
    ComponentUtil.getWindow(component) ?: WindowManager.getInstance().suggestParentWindow(project) ?: component

private fun dontWarn(elixirSdk: String) =
    SdkLink("Don't warn for this SDK") {
        SdkRenames.getInstance().sdkNamed(elixirSdk)?.let { sdk ->
            // An SDK change the service follows, so every open project's next scan drops the warning.
            WriteActions.runWriteAction { ElixirSdkMutation.setOtpMismatchWarningSuppressed(sdk, true) }
        }
    }

/**
 * Tells each cause once per project session. While its balloon is on screen, a notice that changes replaces it only when
 * what it shows does ([Shown]); its links act on the latest. Dismissed, it is told again when its cause gains a member, or
 * its config to trust is out of date. One whose cause clears is expired and forgotten, but for the tool managers' offer,
 * which is told once. A pin drift dismissed for a module whose config then can't be read stays dismissed.
 */
internal class SdkNotices(private val project: Project) {
    /**
     * A cause's latest [notice], and the [notification] that told it, which says what is [shown] and whose links are those of
     * the notice it was [made] with; and the [dismissed] differences of modules whose config can't be read, which the
     * notice leaves out meanwhile.
     */
    private class Told(
        val notice: Notice,
        val notification: Notification,
        val shown: Shown,
        val dismissed: Set<PinDifference>,
        val made: Notice = notice,
    ) {
        /** Its balloon is closed, timed out or was never shown. */
        val isDismissed: Boolean get() = notification.balloon == null

        /** This notification, kept for [now], or for no notice but the [dismissed] differences. */
        fun keptFor(now: Notice, dismissed: Set<PinDifference>): Told = Told(now, notification, shown, dismissed, made)

        /** Whether each of [now]'s members was told, or is one of [dismissed]. */
        fun holds(now: Notice): Boolean = (notice.members + dismissed).containsAll(now.members)

        /** The differences the user has dismissed of [unreadable], the modules whose config can't be read. */
        fun dismissedOf(unreadable: Set<String>): Set<PinDifference> {
            val told = if (isDismissed) notice.members.filterIsInstance<PinDifference>() else emptyList()
            return (dismissed + told).filterTo(mutableSetOf()) { it.module in unreadable }
        }

        /**
         * Whether [now] has another config to trust than [notification], or has none and, of some module, offers pins or says a
         * version isn't installed where it doesn't.
         */
        fun isTrustOutOfDate(now: Notice): Boolean {
            val toTrust = now.toolManager.toTrust?.config?.path
            if (toTrust == made.toolManager.toTrust?.config?.path) return false

            return toTrust != null || !made.toolManager.linked.keys.containsAll(now.toolManager.linked.keys) ||
                !made.toolManager.clauses.entries.containsAll(now.toolManager.clauses.entries)
        }
    }

    /**
     * What a notice's notification says and offers the user. The path of the config [toTrust] is here because two configs
     * can have one short name.
     */
    private data class Shown(
        val title: String,
        val content: String,
        val isWhole: Boolean,
        val type: NotificationType,
        val links: List<String>,
        val toTrust: String?,
    )

    private fun shown(notice: Notice, links: List<SdkLink>): Shown =
        Shown(
            notice.title?.let(StringUtil::escapeXmlEntities) ?: notice.cause.title,
            notice.body ?: notice.lines.joinToString("<br>", transform = StringUtil::escapeXmlEntities),
            // A body's own markup cut short loses its end.
            isWhole = notice.body != null,
            notice.type,
            links.map(SdkLink::label),
            notice.toolManager.toTrust?.config?.path,
        )

    private val told = mutableMapOf<NoticeCause, Told>()

    /**
     * Posts and expires notices for [notices], the causes the latest scan found, neither telling nor expiring those
     * [held]; [unreadable] are the modules whose pins aren't known, for a mistake in their config. Called on the EDT.
     */
    fun post(notices: List<Notice>, unreadable: Set<String>, held: Set<NoticeCause> = emptySet()) {
        ThreadingAssertions.assertEventDispatchThread()
        val now = notices.associateBy(Notice::cause) - held
        for (cause in told.keys.filter { it !in now && it !in held }) {
            val old = told.getValue(cause)
            val dismissed = old.dismissedOf(unreadable)
            old.notification.expire()
            when {
                dismissed.isNotEmpty() -> told[cause] = old.keptFor(old.notice.copy(members = emptySet()), dismissed)
                cause != NoticeCause.ToolManagerOffer -> told -= cause
            }
        }
        for ((cause, notice) in now) {
            val old = told[cause]
            val dismissed = old?.dismissedOf(unreadable).orEmpty()
            val isTold = when {
                old == null -> false
                old.isDismissed -> old.holds(notice) && !old.isTrustOutOfDate(notice)
                else -> old.shown == shown(notice, linksOf(project, notice))
            }
            if (old != null && isTold) told[cause] = old.keptFor(notice, dismissed) else tell(notice, old, dismissed)
        }
    }

    /** Whether the user asked not to be told [cause], in this project or in any. */
    fun isSilenced(cause: NoticeCause): Boolean = DontAskAgain.isAsked(project, cause.doNotAskId)

    /** Silences [cause] in this project for this user, and expires its notice. Called on the EDT. */
    fun dontAskAgain(cause: NoticeCause) {
        ThreadingAssertions.assertEventDispatchThread()
        DontAskAgain.ask(project, cause.doNotAskId)
        told[cause]?.notification?.expire()
    }

    /** Expires [notification] and forgets its notice, so the next scan tells its cause afresh. Called on the EDT. */
    fun forget(notification: Notification) {
        ThreadingAssertions.assertEventDispatchThread()
        told.entries.removeIf { (_, told) -> told.notification === notification }
        notification.expire()
    }

    /**
     * Tells [repairs] in one information notice, apart from the scan's: a line per rename, by its old name, naming each
     * holder once.
     */
    fun tellRenamed(repairs: List<SdkRenamesRepair.Repair>) {
        val lines = repairs.groupBy { it.old to it.new }.entries.sortedWith(byName { it.key.first }).map { (names, renames) ->
            val holders = renames.map { it.holder }.distinct().sortedWith(byName { it }).inSentence()
            "$holders's Elixir SDK '${names.first}' was renamed to '${names.second}'; updated."
        }
        renamedNotice(lines).notify(project)
    }

    private fun tell(notice: Notice, old: Told?, dismissed: Set<PinDifference>) {
        old?.notification?.expire()
        val group = notice.cause.title
        val links = linksOf(project, notice, now = { told[notice.cause]?.notice ?: notice })
        val shown = shown(notice, links)
        val notification =
            if (shown.isWhole) object : Notification(group, shown.title, shown.content, shown.type), NotificationFullContent {}
            else Notification(group, shown.title, shown.content, shown.type)
        notification.configureDoNotAskOption(notice.cause.doNotAskId, notice.cause.doNotAskId)
        notification.setRemoveWhenExpired(true).addLinks(links)
        told[notice.cause] = Told(notice, notification, shown, dismissed)
        notification.notify(project)
    }

    companion object {
        /**
         * Tells [moves], each of an Erlang SDK of intellij-erlang's type and the Elixir SDKs it renamed, in one information
         * notice with no project, once any dialog has closed.
         */
        fun tellMoved(moves: List<ErlangMoveRenames.Moved>) {
            val lines = moves.map { move ->
                val to = SdkVersionsStore.getInstance().otpVersion(move.home) ?: move.home
                val renames = move.renames.map { (old, new) -> "'$old' is now '$new'" }.inSentence()
                "Erlang SDK '${move.erlangSdk}' moved to $to, so $renames."
            }
            val notification = renamedNotice(lines)
            ApplicationManager.getApplication().invokeLater({ notification.notify(null) }, ModalityState.nonModal())
        }
    }
}

/** The group, and title, of the notices telling Elixir SDKs renamed. */
private const val RENAMED = "Elixir SDK renamed"

/** An information notice of Elixir SDKs renamed, telling [lines], with no links. */
private fun renamedNotice(lines: List<String>) =
    Notification(RENAMED, RENAMED, lines.joinToString("<br>", transform = StringUtil::escapeXmlEntities), NotificationType.INFORMATION)
