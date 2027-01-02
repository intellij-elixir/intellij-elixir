package org.elixir_lang.expander

import com.ericsson.otp.erlang.OtpErlangAtom
import com.ericsson.otp.erlang.OtpErlangBinary
import com.ericsson.otp.erlang.OtpErlangList
import com.ericsson.otp.erlang.OtpErlangMap
import com.ericsson.otp.erlang.OtpErlangObject
import com.ericsson.otp.erlang.OtpErlangTuple
import com.google.common.net.PercentEscaper
import com.intellij.lang.injection.InjectedLanguageManager
import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.project.DumbService
import com.intellij.openapi.util.TextRange
import com.intellij.psi.PsiFile
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.declaration.expanderPathOn
import org.elixir_lang.expander.interpreter.properElements
import org.elixir_lang.language_level.ElixirLanguageLevelResolver
import org.elixir_lang.lowering.Content
import org.elixir_lang.lowering.Part
import org.elixir_lang.lowering.content
import org.elixir_lang.lowering.sigilPieces
import org.elixir_lang.lowering.utf8
import org.elixir_lang.model.psi.config.CallModule
import org.elixir_lang.model.psi.config.KeyAtom
import org.elixir_lang.psi.ElixirFile
import org.elixir_lang.psi.Sigil
import org.elixir_lang.psi.SigilHeredocLiteral
import org.elixir_lang.psi.SigilLine
import org.elixir_lang.psi.call.Call
import org.elixir_lang.psi.impl.call.finalArguments
import org.elixir_lang.psi.impl.stripAccessExpressionAndParentheses

/** Which route of which router a `~p` path reaches, as `Phoenix.VerifiedRoutes` checks it. */
internal object VerifiedRoutes {
    /** What a path reaches. */
    sealed interface Reached {
        /**
         * @property routes the routes of the first pattern of [router] that matches, in the order it writes them
         * @property written where each piece of the path's text is in the sigil's file
         */
        class Routes(val router: ElixirFile, val routes: List<RouteReader.Route>, val written: List<TextRange>) : Reached

        /** A path the module's `statics:` cover, which Phoenix checks against no route. */
        data object Static : Reached

        /** Certainly no route, or only routes that `warn_on_verify: true` has Phoenix warn about. */
        data object None : Reached

        data object Unknown : Reached
    }

    /** What the path of [sigil] reaches: [Reached.Unknown] for any sigil but `~p`, and while what it needs isn't held. */
    @RequiresReadLock
    fun reached(sigil: Sigil): Reached {
        val texts = pathTexts(sigil) ?: return Reached.Unknown
        val checked = checked(sigil, sigil.containingFile) ?: return Reached.Unknown
        val path = checked.module.testPath(texts.map { it.text }) ?: return Reached.Unknown
        if (checked.module.isStatic(path)) return Reached.Static
        val located = checked.located() ?: return Reached.Unknown
        val result = located.result ?: return Reached.Unknown
        val isCertain = checked.module.isKnown && !located.lastComplete && result.certain && !result.assumed
        val none = if (isCertain) Reached.None else Reached.Unknown
        val (pattern, routes) = firstMatching(patterns(result) ?: return Reached.Unknown, segments(path)) ?: return none

        return when {
            pattern == null -> Reached.Unknown
            routes.all { it.warnsOnVerify } -> none
            else -> Reached.Routes(located.file, routes, texts.map { it.range }.filterNot(TextRange::isEmpty))
        }
    }

    /**
     * What may follow a path's text so far.
     *
     * @property slash the `/` typed before [segment], empty where each [Offer.rest] starts with its own
     * @property segment what is typed of the path's last segment
     * @property escapes how many more characters [segment] is written with than it reads as
     */
    class Offers(val slash: String, val segment: String, val escapes: Int, val offers: List<Offer>)

    /**
     * A route's path after the text so far.
     *
     * @property path the typed text up to its last `/`, then [rest]
     * @property rest the rest of the route's path, as the route writes it, which takes the place of [Offers.segment]
     */
    data class Offer(val path: String, val rest: String)

    /**
     * What may follow the path of [sigil] before [offset], so that Phoenix finds a route for it: a typed segment may stand
     * for a dynamic one, and the last one starts what a route writes. `null` for any sigil but `~p`, and where the routes
     * aren't known, as while the router's expansion isn't held yet, which this starts. [original] is the file completion
     * copied.
     */
    @RequiresReadLock
    fun offers(sigil: Sigil, original: PsiFile, offset: Int): Offers? {
        val texts = texts(sigil, offset) ?: return null
        val last = texts.last().text
        val started = if (last.isEmpty()) texts.dropLast(1) else texts
        if (started.any { !it.text.startsWith('/') || '?' in it.text || '#' in it.text }) return null
        // Only now, as it may expand the file.
        val checked = checked(sigil, original) ?: return null
        val kept = last.substring(0, last.lastIndexOf('/') + 1)
        val slash = kept.takeLast(1)
        val segment = last.substring(kept.length)
        val escapes = texts.last().written(sigil).substringAfterLast('/').length - segment.length
        val written = texts.map { it.text }
        // Where a template's modules differ in prefixes, the routes are still offered, as if none had any.
        val typed = segments((checked.module.testPath(written) ?: written.joinToString(INTERPOLATED)).dropLast(segment.length))
        val isRoot = texts.size == 1 && last.length <= 1
        val patterns = patterns(checked.located()?.result ?: return null) ?: return null

        val offers = patterns.flatMap { (pattern, routes) ->
            ProgressManager.checkCanceled()
            val left = after(pattern?.filterNot { it == FORWARDED } ?: return null, typed)

            if (left == null || left.isEmpty() && !isRoot) {
                emptyList()
            } else {
                routes.mapNotNull { it.path }.map { path -> parts(path).takeLast(left.size).map { it.written } }
                    // A `#` or a `?` ends the path Phoenix checks, so a `~p` that writes one doesn't reach the route.
                    .filter { rest -> rest.firstOrNull().orEmpty().startsWith(segment) && rest.none { '#' in it || '?' in it } }
                    // Last, and once for the pattern, as it may try every pattern.
                    .takeIf { rests ->
                        rests.isNotEmpty() &&
                            firstMatching(patterns, typed + left.map(::checkedAs))?.value.orEmpty().any { !it.warnsOnVerify }
                    }.orEmpty()
                    .map { rest -> rest.joinToString("/", if (slash.isEmpty()) "/" else "").let { Offer(kept + it, it) } }
            }
        }

        return Offers(slash, segment, escapes, offers.distinct())
    }

    /** The path Phoenix checks [sigil], a `~p`, by, and the router it checks it in; `null` where one isn't known. */
    @RequiresReadLock
    fun testPath(sigil: Sigil): Pair<String, String>? =
        pathTexts(sigil)?.let { texts -> checked(sigil, sigil.containingFile)?.let { it.module.testPath(texts.map(Text::text))?.to(it.router) } }

    /**
     * What a module has Phoenix check its `~p` paths against, as its body leaves it.
     *
     * @property router what it names in `@router`, `null` where it names none or isn't known
     * @property statics what starts a path it has Phoenix check against no route; of several modules, what each has
     * @property prefixes how many prefixes it names, `null` where that isn't known; of several modules, what each does
     * @property isKnown whether [statics] and [prefixes] are known, and the module compiled; of several modules, also whether
     *   their statics are the same
     */
    class Configuration private constructor(
        val router: String?,
        private val statics: Set<List<String>>,
        private val prefixes: Set<Int?>,
        val isKnown: Boolean,
    ) {
        /** What the modules this and [other] are of share, `null` where their routers differ. */
        fun sharedWith(other: Configuration): Configuration? {
            if (router != other.router) return null

            return Configuration(
                router,
                statics + other.statics,
                prefixes + other.prefixes,
                isKnown = isKnown && other.isKnown && statics == other.statics,
            )
        }

        /**
         * The path Phoenix checks a `~p` by, whose path is [texts], with an interpolation between each two; `null` where
         * modules this is of are known to differ in how many prefixes they put before it.
         */
        fun testPath(texts: List<String>): String? {
            val path = texts.joinToString(INTERPOLATED)

            return when {
                isStatic(texts.first()) -> path
                prefixes.filterNotNull().size > 1 -> null
                else -> "/$INTERPOLATED".repeat(prefixes.singleOrNull() ?: 0) + path
            }
        }

        /** Phoenix compares the path as `URI.encode/1` writes it with each of `statics:` as it is. */
        fun isStatic(path: String): Boolean {
            val encoded = URI_ENCODE.escape(path)

            return statics.all { starts -> starts.any { encoded.startsWith("/$it") } }
        }

        companion object {
            /** The configuration of the module [result] is of, [result] being `null` where it isn't known. */
            fun of(result: ExpansionResult?): Configuration {
                val attributes = result?.attributes ?: return Configuration(null, setOf(emptyList()), setOf(null), isKnown = false)
                // Phoenix 1.7 keeps the statics alone, and has no prefixes.
                val config = valueOf(attributes, "phoenix_verified_config") as? OtpErlangMap
                val statics = (config?.get(STATICS) ?: valueOf(attributes, "phoenix_verified_statics")).listed { text(it) }
                val prefixes = if (config == null) statics?.let { emptyList() } else config.get(PATH_PREFIXES).listed { it.takeIf(::isPrefix) }

                return Configuration(
                    (valueOf(attributes, "router") as? OtpErlangAtom)?.atomValue(),
                    setOf(statics.orEmpty()),
                    setOf(prefixes?.size),
                    isKnown = statics != null && prefixes != null && result.ended == ExpansionResult.Ended.Compiled,
                )
            }

            /** What [name] holds wherever the module reads it: its value, where each write of it gave that one. */
            private fun valueOf(attributes: AttributeLog, name: String): OtpErlangObject? =
                attributes.final[name]?.otp()?.takeIf { value ->
                    attributes.effects.all { (effect) ->
                        when (effect) {
                            is Effect.Write -> effect.name != name || AttributeValue.of(effect.value, effect.held).otp() == value
                            is Effect.Delete -> effect.name != name
                            else -> true
                        }
                    }
                }

            private fun isPrefix(term: OtpErlangObject): Boolean =
                term is OtpErlangTuple && term.arity() == 3 &&
                    term.elementAt(0) is OtpErlangAtom && term.elementAt(1) is OtpErlangAtom && term.elementAt(2) is OtpErlangList

            /** What [read] gives for each element of this list, `null` where this isn't a proper one or [read] gives none. */
            private fun <T : Any> OtpErlangObject?.listed(read: (OtpErlangObject) -> T?): List<T>? =
                this?.let(::properElements)?.map { read(it) ?: return null }

            private fun text(term: OtpErlangObject): String? = (term as? OtpErlangBinary)?.binaryValue()?.let(::decodeUtf8)

            /** `URI.encode/1`, which leaves letters, digits and these as they are. */
            private val URI_ENCODE = PercentEscaper("-._~:/?#[]@!$&'()*+,;=", false)
            private val STATICS = OtpErlangAtom("statics")
            private val PATH_PREFIXES = OtpErlangAtom("path_prefixes")
        }
    }

    /** A `~p`'s text up to an interpolation or its end, and where it is. */
    private class Text(val text: String, val range: TextRange) {
        /** This as [sigil] writes it, its escapes included. */
        fun written(sigil: Sigil): String = range.shiftLeft(sigil.textRange.startOffset).substring(sigil.text)

        /** This up to its first `?`. */
        fun path(sigil: Sigil): Text {
            val at = written(sigil).indexOf('?')

            return if (at < 0) this else Text(text.substringBefore('?'), TextRange.from(range.startOffset, at))
        }
    }

    /** The texts of [sigil]'s path, which a `?` ends, with an interpolation between each two; `null` where Phoenix raises on it. */
    private fun pathTexts(sigil: Sigil): List<Text>? {
        val texts = texts(sigil) ?: return null
        val path = ArrayList<Text>()

        for ((index, text) in texts.withIndex()) {
            val queries = text.text.count { it == '?' }
            val afterInterpolation = index > 0
            path += text.path(sigil)

            when {
                afterInterpolation && (text.text.startsWith('?') || text.text.isEmpty() && index == texts.lastIndex) -> return path
                !text.text.startsWith('/') || queries > 1 -> return null
                queries == 1 -> return path
            }
        }

        return path
    }

    /** The texts of [sigil] before [end], with an interpolation between each two; `null` for any sigil but `~p`. */
    private fun texts(sigil: Sigil, end: Int = sigil.textRange.endOffset): List<Text>? {
        if (sigil.sigilName() != "p") return null
        val bodies = when (sigil) {
            is SigilHeredocLiteral -> sigil.heredocLineList.map { it.body }
            is SigilLine -> listOf(sigil.body)
            else -> return null
        }.ifEmpty { return null }
        val parts = when (val content = content(sigil, sigilPieces(sigil, end) ?: return null, ElixirLanguageLevelResolver.languageLevelFor(sigil))) {
            null -> return null
            is Content.Empty -> emptyList()
            is Content.Literal -> listOf(Part.Text(content.codePoints))
            is Content.Interpolated -> content.parts
        }
        val texts = ArrayList<Text>()
        val codePoints = ArrayList<Int>()
        var start = bodies.first().textRange.startOffset
        fun endAt(end: Int) {
            texts += Text(String(utf8(codePoints), Charsets.UTF_8), TextRange(start, end))
            codePoints.clear()
        }

        for (part in parts) {
            when (part) {
                is Part.Text -> codePoints += part.codePoints
                is Part.Interpolation -> {
                    endAt(part.interpolation.textRange.startOffset)
                    start = part.interpolation.textRange.endOffset
                }
            }
        }
        endAt(minOf(end, bodies.last().textRange.endOffset))

        return texts
    }

    /** What Phoenix checks a `~p` with: its [module]'s configuration, and the [router] it checks it in. */
    private class Checked(
        private val asker: PsiFile,
        private val inputs: ProjectModules.Inputs,
        val module: Configuration,
        val router: String,
    ) {
        @RequiresReadLock
        fun located(): ProjectModules.Located.Source? =
            ExpanderWarmUp.getInstance(asker.project).locateHeld(asker, router, inputs, ExpanderWarmUp.askedIn(asker)) as? ProjectModules.Located.Source
    }

    /** How [sigil], a `~p` in [file] or completion's copy of it, is checked; `null` where its router isn't known. */
    private fun checked(sigil: Sigil, file: PsiFile): Checked? {
        val project = sigil.project
        if (!expanderPathOn() || DumbService.isDumb(project)) return null
        // The file a fragment is injected into, which is on disk, not the fragment's window onto it.
        val asker = InjectedLanguageManager.getInstance(project).getTopLevelFile(file)
        val (module, inputs) = moduleOf(sigil, asker) ?: return null

        return routerOf(sigil, module)?.let { Checked(asker, inputs, module, it) }
    }

    /**
     * The configuration of the module [sigil] is in, and the inputs its file is read with. A [sigil] injected into a
     * template sigil such as `~H` is the template sigil's module's, as Phoenix expands it there.
     */
    private fun moduleOf(sigil: Sigil, asker: PsiFile): Pair<Configuration, ProjectModules.Inputs>? {
        val project = sigil.project
        val host = KeyAtom.injectedSigil(sigil)
        if (host != null) {
            if (InjectedLanguageManager.getInstance(project).getInjectionHost(host) != null) return null

            return TemplateRun.of(host)?.let { Configuration.of(it.result) to it.inputs }
        }
        val file = sigil.containingFile as? ElixirFile ?: return null
        val warmUp = ExpanderWarmUp.getInstance(project)

        return when (val answer = SdkInputs.getInstance(project).inputsFor(file)) {
            is SdkInputs.Answer.Ready ->
                warmUp.indexed(file, answer.inputs)?.let { Configuration.of(it.resultAt(sigil.textRange)) to answer.inputs }
            SdkInputs.Answer.Template ->
                (warmUp.ownerHeld(asker) as? ProjectModules.TemplateOwner.Module)?.let { it.routes to it.inputs }
            else -> null
        }
    }

    /**
     * The router [sigil] is checked in: the one its `path/3` or `url/3` is given, else [module]'s. `null` where it isn't
     * known, and where Phoenix raises on a modifier, which it reads in a `url` alone.
     */
    private fun routerOf(sigil: Sigil, module: Configuration): String? {
        val isModified = sigil.sigilModifiers.textLength > 0
        val call = PsiTreeUtil.getParentOfType(sigil, Call::class.java)
            ?.takeIf { it.finalArguments()?.lastOrNull()?.stripAccessExpressionAndParentheses() == sigil }
        val called = call?.let(CallModule::of)?.takeIf { it.name == "path" || it.name == "url" }
            ?: return module.router.takeUnless { isModified }
        if (isModified && called.name != "url") return null
        if (!isModified && called.arity != 3) return module.router
        // Only now, as it may expand the template's own code.
        val host = KeyAtom.injectedSigil(sigil)
        val answer = called.reachesExpanded(call, PHOENIX, host)
        val isPhoenixs = answer == CallModule.Answer.REACHES
        if (isModified && !isPhoenixs) return null
        if (called.arity != 3 || answer == CallModule.Answer.ELSEWHERE) return module.router
        val router = call.finalArguments()?.takeIf { isPhoenixs }?.let { it.getOrNull(it.lastIndex - 1) } ?: return null

        return (KeyAtom.place(router, host)?.let { KeyAtom.receiver(router, it) } as? KeyAtom.Named.Module)?.name
    }

    /** A `forward`'s own glob, which Phoenix names, so that its pattern is no other route's. */
    private val FORWARDED = RouteReader.Segment("", "forwarded", glob = true, written = "")

    /**
     * The routes of each distinct pattern [router] writes, in the order Phoenix tries them, `null` for the pattern of those
     * whose path isn't known. A dynamic part's name is left empty, as it tells no two patterns apart. `null` where the
     * routes aren't known.
     */
    private fun patterns(router: ExpansionResult): Map<List<RouteReader.Segment>?, List<RouteReader.Route>>? =
        router.routes?.asReversed()?.groupBy { route ->
            route.path?.let { path ->
                parts(path).map { part -> part.copy(name = part.name?.let { "" }, written = "") } +
                    listOfNotNull(FORWARDED.takeIf { route.forwards })
            }
        }

    /** The parts of a route's [path] that Phoenix matches a path's segments with. */
    private fun parts(path: String): List<RouteReader.Segment> = RouteReader.segments(path).filter { it.written.isNotEmpty() }

    /** The segments of [path] that Phoenix has the router match. */
    private fun segments(path: String): List<String> = path.substringBefore('#').split('/').filter(String::isNotEmpty)

    /**
     * The first of [patterns] to match [segments], which alone says what Phoenix answers for them, or the one before it
     * that isn't known; `null` where none matches.
     */
    private fun firstMatching(
        patterns: Map<List<RouteReader.Segment>?, List<RouteReader.Route>>,
        segments: List<String>,
    ): Map.Entry<List<RouteReader.Segment>?, List<RouteReader.Route>>? =
        patterns.entries.firstOrNull { (pattern) ->
            ProgressManager.checkCanceled()
            if (pattern == null) return@firstOrNull true
            val left = after(pattern, segments) ?: return@firstOrNull false

            // A glob matches where no segment is left, unless it has a literal.
            left.isEmpty() || left.first().let { it.glob && it.literal.isEmpty() }
        }

    /** The segment Phoenix checks for a `~p`'s that writes [part], a dynamic one as an interpolation. */
    private fun checkedAs(part: RouteReader.Segment): String = if (part.name == null) part.literal else part.literal + INTERPOLATED

    /** What is left of [pattern] once its first parts match [segments], `null` where they don't. */
    private fun after(pattern: List<RouteReader.Segment>, segments: List<String>): List<RouteReader.Segment>? {
        for ((index, segment) in segments.withIndex()) {
            val part = pattern.getOrNull(index)?.takeIf { segment.startsWith(it.literal) } ?: return null

            if (part.glob) return emptyList()
            if (part.name == null && segment != part.literal) return null
        }

        return pattern.drop(segments.size)
    }

    private val PHOENIX = setOf("Elixir.Phoenix.VerifiedRoutes")

    /** What Phoenix checks a path by in place of an interpolation. */
    private const val INTERPOLATED = "1"
}
