package org.elixir_lang.sdk.condition

import com.intellij.notification.NotificationType
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.io.FileUtil
import com.intellij.openapi.util.text.StringUtil
import com.intellij.util.xmlb.annotations.Attribute
import org.elixir_lang.tool_manager.ModuleSdk
import org.elixir_lang.tool_manager.NamedConfig
import org.elixir_lang.tool_manager.PinDrift
import org.elixir_lang.tool_manager.ToolEntry
import org.elixir_lang.tool_manager.ToolManagerActions
import org.elixir_lang.tool_manager.ToolManagerAnalysisResult
import org.elixir_lang.tool_manager.ToolManagerResult
import org.elixir_lang.tool_manager.ToolManagerUse
import org.elixir_lang.tool_manager.ToolManagerVersions
import org.elixir_lang.tool_manager.agreedOnVersions
import org.elixir_lang.tool_manager.allNotInstalled
import org.elixir_lang.tool_manager.displayName
import org.elixir_lang.tool_manager.entries
import org.elixir_lang.tool_manager.installCommand
import org.elixir_lang.tool_manager.notInstalled
import org.elixir_lang.tool_manager.offersOf
import org.elixir_lang.tool_manager.pinned
import org.elixir_lang.tool_manager.toolManagerDisplayName
import org.elixir_lang.tool_manager.versions
import org.elixir_lang.util.inSentence
import java.nio.file.Path
import kotlin.io.path.invariantSeparatorsPathString

/**
 * The notice of the modules [ProjectSdkAnswer.drift] names: how their SDKs differ from what their tool manager pins, or
 * the pins to install first. Its links are for the modules that differ, by what [analysis] says of them.
 */
internal fun pinDriftNotice(answer: ProjectSdkAnswer, analysis: ToolManagerAnalysisResult?): Notice? {
    val drifts = answer.drift.values.distinct().sortedWith(byName(PinDrift::module)).ifEmpty { return null }
    val (missing, differing) = drifts.partition { it.pins.notInstalled != null }
    val modules = differing.map(PinDrift::module)
    val differs = differing.singleOrNull()?.differs
        ?: differing.firstOrNull()?.let { "${modules.inSentence()}'s Elixir SDKs differ from the versions ${it.pins.displayName} specifies." }
    val toldAsTheirRoot = answer.splits.filter { answer.drift[it.app]?.module == it.root }.map(UmbrellaSplit::app)

    return Notice(
        NoticeCause.PinDrift,
        drifts.map(PinDrift::difference).toSet(),
        listOfNotNull(differs) + missing.groupBy { it.pins.displayName to it.pins.allNotInstalled }.values.map(::installLine),
        modules,
        ToolManagerActions.of(analysis, modules + toldAsTheirRoot, answer.splits.roots),
        quiets = (differing + toldAsTheirRoot.mapNotNull { analysis?.drift?.get(it) }).map(PinDrift::difference),
    )
}

/** A [module]'s SDKs and pins that differ, as [differing] says. */
internal data class PinDifference(
    @JvmField @field:Attribute val module: String = "",
    @JvmField @field:Attribute val differing: String = "",
)

/** What makes this drift another one: not the versions of its SDKs, which may be read only once it has been told. */
internal val PinDrift.difference: PinDifference
    get() = PinDifference(
        module,
        buildList {
            add(pins.toolManagerName)
            pins.entries.mapTo(this) { (tool, entry) ->
                "${tool.label} ${entry.version} ${entry.installPath}" + if (entry.installed) "" else " missing"
            }
            listOfNotNull(elixir, erlang).mapTo(this, ModuleSdk::home)
        }.joinToString("; "),
    )

/** How this module's SDKs differ from its pins: the versions of each, or its homes when no version says so. */
private val PinDrift.differs: String
    get() {
        val elixirVersion = elixir?.version
        val erlangVersion = erlang?.version
        if (elixirVersion != null && (tellsApart(elixir, pins.elixir) || tellsApart(erlang, pins.erlang))) {
            val configured = erlangVersion
                ?.let { "${if (otpMatches) elixirVersion.substringBefore(OTP_SUFFIX) else elixirVersion} (Erlang $it)" }
                ?: elixirVersion
            return "$module's Elixir SDK is $configured, but ${pins.displayName} specifies ${pins.versions.inSentence()}."
        }
        return listOfNotNull(
            elsewhere("Elixir SDK", elixir, pins.elixir),
            elsewhere("Internal Erlang SDK", erlang, pins.erlang),
        ).joinToString(" ")
    }

/** Whether [sdk]'s version tells it from [pin]; an Elixir version that names no OTP release may be of any. */
private fun tellsApart(sdk: ModuleSdk?, pin: ToolEntry?): Boolean {
    val version = sdk?.takeUnless { it.isPinned }?.version ?: return false
    if (pin == null || version == pin.version) return false
    val bothNameOtp = OTP_SUFFIX in version && OTP_SUFFIX in pin.version
    return bothNameOtp || version.substringBefore(OTP_SUFFIX) != pin.version.substringBefore(OTP_SUFFIX)
}

private const val OTP_SUFFIX = "-otp-"

private fun PinDrift.elsewhere(what: String, sdk: ModuleSdk?, pin: ToolEntry?): String? =
    if (sdk == null || pin == null || sdk.isPinned) null
    else "$module's $what at ${sdk.home} is not ${pins.displayName}'s ${pin.version} at ${pin.installPath}."

/** What to install, and in which folder, for the modules of [drifts], which miss the same versions of one tool manager. */
private fun installLine(drifts: List<PinDrift>): String {
    val (_, pins, folder) = drifts.first()
    val (tool, version) = pins.notInstalled!!
    return "${pins.displayName} specifies ${tool.label} $version for ${drifts.map(PinDrift::module).inSentence()}, which isn't installed: " +
        "run `${pins.installCommand}` in ${folder.fileName ?: folder}."
}

/**
 * The notice of the errors of the chosen tool manager in [analysis], but for a config to trust or mend, while no module of
 * [answer] names an Elixir SDK. Its members are the errors, so a changed one tells it again.
 */
internal fun toolManagerNotice(answer: ProjectSdkAnswer, analysis: ToolManagerAnalysisResult): Notice? {
    if (analysis.use.chosen == null) return null
    val errors = analysis.pins.values.flatten().filterIsInstance<ToolManagerResult.Error>()
        .filter { it.untrustedConfig == null && it.unreadableConfig == null }.distinct()
    // The first scan of a project being opened can end before its modules load.
    if (errors.isEmpty() || answer.modules.isEmpty() || answer.modules.values.any(SdkCondition::namesAnElixirSdk)) return null

    return Notice(
        NoticeCause.ToolManager,
        errors.toSet(),
        emptyList(),
        title = "Elixir SDK Not Configured",
        body = "No Elixir SDK is configured for this project. Code insight will not work." +
            "<br><br><b>Tool manager errors:</b><br>${toolManagerErrorLines(errors)}",
    )
}

/**
 * The notice offering each tool manager that pins an Elixir in [analysis], before the user has chosen one; none while a
 * module of [answer] is told as having no valid Elixir SDK. An umbrella's app that isn't split from it takes the umbrella's
 * SDK, so its own pins offer nothing; nor are those told of a split app that a tool manager's link gives its root's SDK.
 */
internal fun toolManagerOffer(project: Project, answer: ProjectSdkAnswer, analysis: ToolManagerAnalysisResult): Notice? {
    if (analysis.use != ToolManagerUse.Undecided) return null
    if (answer.modules.values.any(SdkCondition::isElixirSdkNotValid)) return null
    val offers = offersOf(analysis.pins.filterKeys { answer.subjects[it] == it }.mapValues { (_, answers) -> answers.pinned }).ifEmpty { return null }
    val told = offers.values.map { pins -> pins.filterKeys { SdkConditions.rootGiven(it, answer.splits.roots, pins.keys) == null } }
    val pins = told.flatMap { it.values }
    val specify = "${offers.keys.map { it.displayName }.inSentence()} ${if (offers.size == 1) "specifies" else "specify"}"
    val offer = pins.agreedOnVersions?.let { "$specify ${it.versions.inSentence()} for this project." }
        ?: "$specify different ${if (pins.any { it.erlang != null }) "Elixir and Erlang" else "Elixir"} versions for this project's Mix projects."
    val missing = told.flatMap { installLines(project, analysis, it) }

    return Notice(
        NoticeCause.ToolManagerOffer,
        setOf(NoticeCause.ToolManagerOffer),
        listOf((listOf(offer) + missing).joinToString(" ")),
        offers = offers,
        type = NotificationType.INFORMATION,
    )
}

/**
 * What to install and where, for the modules of [pins], a tool manager's by module: in the project's main folder where its
 * answer for that folder has the version too, else in each module's folder, from the main one.
 */
private fun installLines(project: Project, analysis: ToolManagerAnalysisResult, pins: Map<String, ToolManagerVersions>): List<String> {
    val command = pins.values.first().installCommand
    val inMainFolder = analysis.mainFolder.filterIsInstance<ToolManagerResult.Success>()
        .map { it.versions }.filter { it.toolManagerName == pins.values.first().toolManagerName }.flatMap { it.versions }
    val notInstalled = pins.values.flatMap { it.allNotInstalled }.sortedBy { (tool) -> tool }
    return notInstalled.map { (tool, version) -> "${tool.label} $version" }.distinct().map { missing ->
        val folders = pins.filterValues { missing in it.versions }.keys.map { project.fromMainFolder(analysis.folders.getValue(it)) }
        val where = if (missing in inMainFolder) "the project directory" else folders.distinct().sortedWith(byName { it }).inSentence()
        "$missing isn't installed: run `$command` in $where."
    }
}

/** "apps/web", or "../web" for a folder beside this project's main one. */
private fun Project.fromMainFolder(folder: Path): String {
    val path = folder.invariantSeparatorsPathString
    return basePath?.let { FileUtil.getRelativePath(it, path, '/') } ?: path
}

/**
 * The notice of the first config a tool manager refuses to read in [analysis] for the modules of [answer], but for one the
 * "Elixir SDK not valid" notice tells; once that one is trusted, a next one is told.
 */
internal fun refusedConfigNotice(project: Project, answer: ProjectSdkAnswer, analysis: ToolManagerAnalysisResult): Notice? {
    val refused = firstUntold(answer, analysis, ToolManagerActions::refused) ?: return null

    return Notice(
        NoticeCause.ToolManagerConfigRefused,
        setOf(refused.config.path),
        listOf(
            "This file can run code or change your environment, so ${refused.displayName} won't use it until you trust its folder. " +
                "Until then, the plugin can't tell which Elixir and Erlang versions the project needs.",
        ),
        toolManager = ToolManagerActions.NONE.copy(refused = listOf(refused)),
        title = "${refused.displayName} needs your permission to read ${refused.nameIn(project)}",
    )
}

/**
 * The notice of the first config with a mistake a tool manager can't read past in [analysis] for the modules of [answer],
 * but for one the "Elixir SDK not valid" notice tells; once that one is mended, a next one is told.
 */
internal fun unreadableConfigNotice(project: Project, answer: ProjectSdkAnswer, analysis: ToolManagerAnalysisResult): Notice? {
    val unread = firstUntold(answer, analysis) { it.unreadable.values } ?: return null
    val config = unread.config
    val unreadable = ToolManagerActions.of(analysis, answer.modules.keys).unreadable.filterValues { it.config.path == config.path }

    return Notice(
        NoticeCause.ToolManagerConfigUnreadable,
        setOf(config.path),
        listOf("${StringUtil.capitalize(unread.mistake)}. Until this is fixed, the plugin can't tell which Elixir and Erlang versions the project needs."),
        toolManager = ToolManagerActions.NONE.copy(unreadable = unreadable),
        title = "${unread.displayName} can't read ${unread.nameIn(project)}",
    )
}

/** The first of [configs], given what [analysis] offers the modules of [answer], that no "Elixir SDK not valid" tells. */
private fun <C : NamedConfig> firstUntold(
    answer: ProjectSdkAnswer,
    analysis: ToolManagerAnalysisResult,
    configs: (ToolManagerActions) -> Collection<C>,
): C? {
    val told = configs(ToolManagerActions.of(analysis, answer.modules.values.mapNotNull(SdkCondition::elixirSdkNotValidOf).toSet()))
        .map { it.config.path }
    return configs(ToolManagerActions.of(analysis, answer.modules.keys)).firstOrNull { it.config.path !in told }
}

/** A description is its tool manager's own HTML; see [ToolManagerResult.Error]. */
internal fun toolManagerErrorLines(errors: List<ToolManagerResult.Error>): String =
    errors.joinToString("<br>") { "&#8226; [${StringUtil.escapeXmlEntities(toolManagerDisplayName(it.toolManagerName))}] ${it.description}" }
