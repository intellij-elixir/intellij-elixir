package org.elixir_lang.injection

import com.intellij.lang.DependentLanguage
import com.intellij.lang.Language
import com.intellij.openapi.project.Project
import com.intellij.psi.FileViewProvider
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.tree.IFileElementType
import org.intellij.lang.regexp.RegExpCapabilitiesProvider
import org.intellij.lang.regexp.RegExpCapability
import org.intellij.lang.regexp.RegExpCapability.*
import org.intellij.lang.regexp.RegExpFile
import org.intellij.lang.regexp.RegExpLanguage
import org.intellij.lang.regexp.RegExpLexer
import org.intellij.lang.regexp.RegExpParser
import org.intellij.lang.regexp.RegExpParserDefinition
import java.util.EnumSet

/** What the regular expressions Elixir compiles accept, PCRE's up to OTP 27 and PCRE2's from OTP 28, from the platform's [default] set. */
private fun elixirCapabilities(default: Set<RegExpCapability>): EnumSet<RegExpCapability> = EnumSet.copyOf(default).apply {
    remove(NESTED_CHARACTER_CLASSES)
    addAll(
        listOf(
            DANGLING_METACHARACTERS, OCTAL_NO_LEADING_ZERO, MIN_OCTAL_2_DIGITS, POSIX_BRACKET_EXPRESSIONS,
            CARET_NEGATED_PROPERTIES, ONE_HEX_CHAR_ESCAPE, PCRE_BACK_REFERENCES, PCRE_NUMBERED_GROUP_REF, PCRE_CONDITIONS,
        )
    )
}

/**
 * Answers for a regular expression injected into Elixir by hand, as [RegExpLanguage]. A `~r`'s own languages have their
 * capabilities from their parser definitions.
 */
internal class ElixirRegExpCapabilitiesProvider : RegExpCapabilitiesProvider {
    override fun setup(host: PsiElement, def: Set<RegExpCapability>): Set<RegExpCapability> = elixirCapabilities(def)
}

/** The regular expression of a `~r`: the platform's language, and PCRE's own forms. */
internal object ElixirRegExpLanguage : Language(RegExpLanguage.INSTANCE, "ElixirRegExp"), DependentLanguage {
    @Suppress("unused")
    private fun readResolve(): Any = ElixirRegExpLanguage
}

internal open class ElixirRegExpParserDefinition : RegExpParserDefinition() {
    // Only `RegExpFileElementType`, which is `RegExpLanguage`'s alone, asks the provider.
    override fun getCapabilities(): EnumSet<RegExpCapability> = elixirCapabilities(super.getCapabilities())

    override fun createLexer(project: Project?, capabilities: EnumSet<RegExpCapability>): RegExpLexer = PcreLexer(capabilities)

    override fun createParser(project: Project?, capabilities: EnumSet<RegExpCapability>): RegExpParser = PcreParser(capabilities)

    override fun getFileNodeType(): IFileElementType = ELIXIR_REGEXP_FILE

    override fun createFile(viewProvider: FileViewProvider): PsiFile = RegExpFile(viewProvider, ElixirRegExpLanguage)
}

private val ELIXIR_REGEXP_FILE = IFileElementType("ELIXIR_REGEXP_FILE", ElixirRegExpLanguage)

/**
 * The regular expression of a `~r` with the `x` modifier, whose white space and comments aren't part of it. It is a
 * language of its own because the platform keeps an injected file until its language, text or ranges change, and typing
 * the `x` changes neither its text nor its ranges.
 */
internal object ExtendedRegExpLanguage : Language(RegExpLanguage.INSTANCE, "ElixirExtendedRegExp"), DependentLanguage {
    @Suppress("unused")
    private fun readResolve(): Any = ExtendedRegExpLanguage
}

internal class ExtendedRegExpParserDefinition : ElixirRegExpParserDefinition() {
    override fun getCapabilities(): EnumSet<RegExpCapability> = super.getCapabilities().apply { add(COMMENT_MODE) }

    override fun getFileNodeType(): IFileElementType = EXTENDED_REGEXP_FILE

    override fun createFile(viewProvider: FileViewProvider): PsiFile = RegExpFile(viewProvider, ExtendedRegExpLanguage)
}

private val EXTENDED_REGEXP_FILE = IFileElementType("ELIXIR_EXTENDED_REGEXP_FILE", ExtendedRegExpLanguage)
