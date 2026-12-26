package org.elixir_lang.injection

import com.intellij.lang.Language
import com.intellij.lang.injection.MultiHostInjector
import com.intellij.lang.injection.MultiHostRegistrar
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

private val SINGLE_ROOT_BY_LANGUAGE_ID = ConcurrentHashMap<String, Boolean>()

/** The languages the injector fills a sigil with that hold Elixir: HEEx and EEx. */
private val ELIXIR_LANGUAGES: Set<Language> = setOf(HeexLanguage.INSTANCE, EexLanguage.INSTANCE)

/** Whether the injector fills a sigil named [sigilName] with a language that holds Elixir: HEEx or EEx. */
internal fun sigilHoldsElixir(sigilName: String): Boolean = languageForSigil(sigilName) in ELIXIR_LANGUAGES

/**
 * What the injector fills a sigil with: [language], the [extension] it names the fragment with, and the [ranges] of the
 * sigil it injects. [interpolated] is `true` where those ranges leave out an interpolation that the language can't be
 * read without.
 */
internal class SigilInjection(
    val language: Language,
    val extension: String?,
    val ranges: List<TextRange>,
    val interpolated: Boolean = false,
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
    val hostRanges = when (sigil) {
        is SigilLine -> listOfNotNull(sigil.body?.textRangeInParent)
        // One range, not one per line: a character typed where two places meet would be in both
        is SigilHeredocLiteral -> listOfNotNull(heredocLinesRangeInHost(sigil))
        else -> emptyList()
    }
    // Interpolations like #{...} are excluded from a regex, or its parser treats `{` as a quantifier start and raises
    // false "Number expected" warnings.
    val ranges = when {
        language.isKindOf(RegExpLanguage.INSTANCE) -> {
            val escaper = PsiLanguageInjectionHost.createLiteralTextEscaper(sigil)

            // The platform refuses the whole injection when a place decodes to nothing, as a line's indentation does
            hostRanges.flatMap { partsOutsideInterpolations(sigil, it) }
                .filter { range -> buildString { escaper.decode(range, this) }.isNotEmpty() }
        }
        else -> {
            val dropped = droppedBackslashes(sigil)

            hostRanges.flatMap { TextRangeUtil.excludeRanges(it, dropped) }
        }
    }

    val interpolated = language.isKindOf(RegExpLanguage.INSTANCE) && interpolationRanges(sigil).isNotEmpty()

    return if (ranges.isEmpty()) null else SigilInjection(language, fileExtensionForSigil(sigilName), ranges, interpolated)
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

        registrar.startInjecting(injection.language, injection.extension)
        for (range in injection.ranges) {
            registrar.addPlace(null, null, sigil, range)
        }
        attachWhole(registrar, sigil)
    }

    override fun elementsToInjectIn() = listOf(SigilHeredocLiteral::class.java, SigilLine::class.java)
}

// EEx guesses an injected fragment's template-data language from a double extension, the way a
// real `.html.eex` file carries one; with no extension the guess falls through to plain text and
// the markup gets no HTML highlighting. Phoenix.HTML's ~E and LiveView's ~L are HTML by
// definition, so name the fragment to say so. HEEx defaults to HTML without help, and a regex is
// not a template.
private fun fileExtensionForSigil(sigilName: String): String? = when (sigilName) {
    "E", "L" -> "html.eex"
    else -> null
}
