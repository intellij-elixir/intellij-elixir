package org.elixir_lang.injection

import com.intellij.lang.Language
import com.intellij.lang.LanguageParserDefinitions
import com.intellij.lang.injection.InjectedLanguageManager
import com.intellij.lang.injection.MultiHostInjector
import com.intellij.lang.injection.MultiHostRegistrar
import com.intellij.lexer.Lexer
import com.intellij.openapi.diagnostic.debug
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.progress.util.ProgressIndicatorUtils
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Key
import com.intellij.openapi.util.TextRange
import com.intellij.openapi.util.UserDataHolderEx
import com.intellij.psi.LanguageFileViewProviders
import com.intellij.psi.MultiplePsiFilesPerDocumentFileViewProvider
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiManager
import com.intellij.psi.templateLanguages.TemplateLanguageFileViewProvider
import com.intellij.testFramework.LightVirtualFile
import com.intellij.util.text.TextRangeUtil
import org.elixir_lang.heex.HeexLanguage
import org.elixir_lang.injection.markdown.decodedParts
import org.elixir_lang.injection.markdown.heredocLinesRangeInHost
import org.elixir_lang.psi.ElixirSigilModifiers
import org.elixir_lang.psi.Sigil
import org.elixir_lang.psi.SigilHeredocLiteral
import org.elixir_lang.psi.SigilLine
import org.intellij.lang.regexp.RegExpLanguage
import org.intellij.lang.regexp.RegExpTT
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock
import org.elixir_lang.eex.Language as EexLanguage

private val LOG = logger<ElixirSigilInjector>()

/** The language the injector fills a sigil named [sigilName] with, or `null` for a sigil it leaves alone. */
internal fun languageForSigil(sigilName: String): Language? {
    LOG.debug { "languageForSigil: sigilName='$sigilName'" }

    return when (sigilName) {
        "H" -> HeexLanguage.INSTANCE
        "E", "L" -> EexLanguage.INSTANCE
        "r" -> ElixirRegExpLanguage
        else -> null
    }
}

/** The language the injector fills [host] with, or `null` where it is no sigil the injector fills. */
internal fun sigilLanguage(host: PsiElement): Language? {
    val sigil = host as? Sigil ?: return null
    val language = languageForSigil(sigil.sigilName())

    // The last child, not `sigilModifiers`, which walks a heredoc's lines: a sigil's escaper asks once per place
    val modifiers = sigil.lastChild as? ElixirSigilModifiers

    return if (language == ElixirRegExpLanguage && modifiers?.textContains('x') == true) ExtendedRegExpLanguage else language
}

/**
 * Whether the platform gives a fragment of [language] a file with a single root, parsed from the text the escaper
 * decodes. The roots of a view provider that holds a file per language, as HEEx's, EEx's and Markdown's do, are parsed
 * from the injected window's text instead, the host's, and `InjectionRegistrarImpl.reparse` fails after an edit when the
 * two disagree. So the escaper may decode text away only where this is `true`.
 */
internal fun injectsSingleRoot(project: Project, language: Language): Boolean {
    val factory = LanguageFileViewProviders.INSTANCE.forLanguage(language) ?: return true

    return SINGLE_ROOT_BY_LANGUAGE_ID.computeIfAbsent(language.id) {
        val provider = factory.createFileViewProvider(
            LightVirtualFile("injected", language, ""), language, PsiManager.getInstance(project), false
        )

        // The two the platform's `InjectedFileViewProvider.create` gives several roots
        provider !is TemplateLanguageFileViewProvider && provider !is MultiplePsiFilesPerDocumentFileViewProvider
    }
}

/** Whether the platform's fragment of [host] is the text the escaper decodes, and not the host's own. */
internal fun injectsDecodedText(host: PsiElement): Boolean =
    sigilLanguage(host)?.let { injectsSingleRoot(host.project, it) } != false

private val SINGLE_ROOT_BY_LANGUAGE_ID = ConcurrentHashMap<String, Boolean>()

/** The languages the injector fills a sigil with that hold Elixir: HEEx and EEx. */
private val ELIXIR_LANGUAGES: Set<Language> = setOf(HeexLanguage.INSTANCE, EexLanguage.INSTANCE)

/** Whether the injector fills a sigil named [sigilName] with a language that holds Elixir: HEEx or EEx. */
internal fun sigilHoldsElixir(sigilName: String): Boolean = languageForSigil(sigilName) in ELIXIR_LANGUAGES

/**
 * What the injector fills a sigil with: [language], the [extension] it names the fragment with, and the [ranges] of the
 * sigil it injects.
 */
internal class SigilInjection(
    val language: Language,
    val extension: String?,
    val ranges: List<TextRange>,
)

/** The `\` before each escaped terminator, which Elixir drops before the template is compiled. */
private fun droppedBackslashes(sigil: Sigil): List<TextRange> =
    decodedParts(sigil)
        // A heredoc's indentation decodes to nothing, and the template's file keeps it
        .filter { (_, text) -> text.isNotEmpty() }
        .map { (range, text) -> TextRange(range.startOffset, range.endOffset - text.length) }

/** What the injector fills [sigil] with, or `null` for a sigil it leaves alone. */
internal fun sigilInjection(sigil: Sigil): SigilInjection? {
    val sigilName = sigil.sigilName()
    val language = sigilLanguage(sigil) ?: return null
    val escaper = PsiLanguageInjectionHost.createLiteralTextEscaper(sigil)
    val hostRanges = when (sigil) {
        is SigilLine -> listOf(escaper.relevantTextRange)
        // One range, not one per line: a character typed where two places meet would be in both
        is SigilHeredocLiteral -> listOfNotNull(heredocLinesRangeInHost(sigil))
        else -> emptyList()
    }
    // Interpolations like #{...} are excluded from a regex, or its parser treats `{` as a quantifier start and raises
    // false "Number expected" warnings.
    val ranges = when {
        language.isKindOf(RegExpLanguage.INSTANCE) -> {
            // The platform refuses the whole injection when a place decodes to nothing, as a line's indentation does
            hostRanges.flatMap { partsOutsideInterpolations(sigil, it) }
                .filter { range -> buildString { escaper.decode(range, this) }.isNotEmpty() }
        }
        else -> {
            val dropped = droppedBackslashes(sigil)

            hostRanges.flatMap { TextRangeUtil.excludeRanges(it, dropped) }
        }
    }

    return if (ranges.isEmpty()) null else SigilInjection(language, fileExtensionForSigil(sigilName), ranges)
}

private fun isInterpolatedRegex(sigil: Sigil): Boolean =
    sigilLanguage(sigil)?.isKindOf(RegExpLanguage.INSTANCE) == true && interpolationRanges(sigil).isNotEmpty()

/** Whether [injected] is what the injector fills a `~r` that has an interpolation with. */
internal fun isInterpolatedRegex(injected: PsiFile): Boolean {
    val host = InjectedLanguageManager.getInstance(injected.project).getInjectionHost(injected) as? Sigil

    return host != null && isInterpolatedRegex(host)
}

private val INJECTING = Key.create<ReentrantLock>("elixir.sigil.injecting")

/**
 * Ends the injection into [sigil] with every root attached. The platform shows a template before it has attached the
 * template's other roots, so a second thread, or a cancellation, would leave the sigil without them:
 * [IJPL-263808](https://youtrack.jetbrains.com/issue/IJPL-263808).
 */
private fun attachWhole(registrar: MultiHostRegistrar, sigil: PsiElement) {
    val lock = sigil.getUserData(INJECTING)
        ?: (sigil as UserDataHolderEx).putUserDataIfAbsent(INJECTING, ReentrantLock())

    ProgressIndicatorUtils.computeWithLockAndCheckingCanceled<Unit, RuntimeException>(lock, 50, TimeUnit.MILLISECONDS) {
        ProgressManager.getInstance().executeNonCancelableSection { registrar.doneInjecting() }
    }
}

internal class ElixirSigilInjector : MultiHostInjector {
    override fun getLanguagesToInject(registrar: MultiHostRegistrar, context: PsiElement) {
        val sigil = context as? Sigil ?: return
        if (!sigil.isValid) return
        val injection = sigilInjection(sigil) ?: return

        LOG.debug { "injecting ${injection.language.displayName} into ${injection.ranges}" }

        offerFragmentEditor(sigil, injection.ranges.size)
        registrar.startInjecting(injection.language, injection.extension)
        val affixes = if (isInterpolatedRegex(sigil)) readInterpolations(sigil, injection).affixes else emptyList()
        injection.ranges.forEachIndexed { index, range ->
            val (prefix, suffix) = affixes.getOrNull(index) ?: (null to null)
            registrar.addPlace(prefix, suffix, sigil, range)
        }
        attachWhole(registrar, sigil)
    }

    override fun elementsToInjectIn() = listOf(SigilHeredocLiteral::class.java, SigilLine::class.java)
}

/**
 * How the interpolations of a regex are read: the prefix and suffix of each range of its injection, which stand for them
 * and which the platform shows and writes nothing on, and whether one [isInsideAPart] of the regex.
 */
private class ReadInterpolations(val affixes: List<Pair<String, String>>, val isInsideAPart: Boolean)

private fun readInterpolations(sigil: Sigil, injection: SigilInjection): ReadInterpolations {
    val ranges = injection.ranges
    val escaper = PsiLanguageInjectionHost.createLiteralTextEscaper(sigil)
    val lexer = LanguageParserDefinitions.INSTANCE.forLanguage(injection.language).createLexer(sigil.project)
    // What stands before the first range, and after each
    val affixes = List(ranges.size + 1) { StringBuilder() }
    // The regex ahead of the interpolation, which says where it stands
    val regex = StringBuilder()
    var next = 0
    var isInsideAPart = false

    interpolationRanges(sigil).forEachIndexed { index, interpolation ->
        while (next < ranges.size && ranges[next].endOffset <= interpolation.startOffset) escaper.decode(ranges[next++], regex)
        isInsideAPart = isInsideAPart || isAtInsideOfAPart(regex, lexer)
        val placeholder = if (FLAGS.containsMatchIn(regex)) "i" else "interpolation$index"
        regex.append(placeholder)
        affixes[next].append(placeholder)
    }

    return ReadInterpolations(
        ranges.indices.map { (if (it == 0) affixes[0].toString() else "") to affixes[it + 1].toString() },
        isInsideAPart,
    )
}

/**
 * Whether an interpolation of the `~r` that [injected] is filled with is inside a class, braces, an escape that takes an
 * argument or a verb, where only the running code knows what the grammar wants.
 */
internal fun hasInterpolationInsideAPart(injected: PsiFile): Boolean {
    val sigil = InjectedLanguageManager.getInstance(injected.project).getInjectionHost(injected) as? Sigil ?: return false
    val injection = sigilInjection(sigil) ?: return false

    return readInterpolations(sigil, injection).isInsideAPart
}

/** Whether what follows [regex] is inside a part of it. What a class holds opens nothing once the class is closed. */
private fun isAtInsideOfAPart(regex: CharSequence, lexer: Lexer): Boolean {
    var inClass = false
    var classEnd = 0
    lexer.start(regex)
    while (true) {
        when (lexer.tokenType ?: break) {
            RegExpTT.CLASS_BEGIN -> inClass = true
            RegExpTT.CLASS_END -> {
                inClass = false
                classEnd = lexer.tokenEnd
            }
        }
        lexer.advance()
    }

    return inClass || PART_LEFT_OPEN.containsMatchIn(regex.subSequence(classEnd, regex.length))
}

/** Not itself escaped: an even number of `\` before it. */
private const val UNESCAPED = """(?<!\\)(?:\\\\)*"""
private val FLAGS = Regex("""$UNESCAPED\(\?[a-zA-Z-]*\z""")

/** Braces or a verb not yet closed, or an escape that PCRE reads an argument for. */
private val PART_LEFT_OPEN = Regex("""$UNESCAPED(?:\{[^}]*|\(\*[^)]*|\\[cgkNoupPx0-9][0-9a-zA-Z+-]*)\z""")

// EEx guesses an injected fragment's template-data language from a double extension, the way a
// real `.html.eex` file carries one; with no extension the guess falls through to plain text and
// the markup gets no HTML highlighting. Phoenix.HTML's ~E and LiveView's ~L are HTML by
// definition, so name the fragment to say so. HEEx defaults to HTML without help, and a regex is
// not a template.
private fun fileExtensionForSigil(sigilName: String): String? = when (sigilName) {
    "E", "L" -> "html.eex"
    else -> null
}
