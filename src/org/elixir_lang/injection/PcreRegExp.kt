package org.elixir_lang.injection

import com.intellij.lang.PsiBuilder
import com.intellij.lang.impl.DelegateMarker
import com.intellij.lang.impl.PsiBuilderAdapter
import com.intellij.openapi.editor.colors.TextAttributesKey
import com.intellij.openapi.fileTypes.SingleLazyInstanceSyntaxHighlighterFactory
import com.intellij.openapi.fileTypes.SyntaxHighlighter
import com.intellij.openapi.project.Project
import com.intellij.psi.tree.IElementType
import org.intellij.lang.regexp.DefaultRegExpPropertiesProvider
import org.intellij.lang.regexp.RegExpCapability
import org.intellij.lang.regexp.RegExpElementTypes
import org.intellij.lang.regexp.RegExpHighlighter
import org.intellij.lang.regexp.RegExpLanguageHost
import org.intellij.lang.regexp.RegExpLexer
import org.intellij.lang.regexp.RegExpParser
import org.intellij.lang.regexp.RegExpParserDefinition
import org.intellij.lang.regexp.RegExpTT
import org.intellij.lang.regexp.psi.RegExpBoundary
import org.intellij.lang.regexp.psi.RegExpChar
import org.intellij.lang.regexp.psi.RegExpElement
import org.intellij.lang.regexp.psi.RegExpGroup
import org.intellij.lang.regexp.psi.RegExpNamedCharacter
import org.intellij.lang.regexp.psi.RegExpNamedGroupRef
import java.util.EnumSet

/** What PCRE has and the platform has no token for: a verb, `(*FAIL)`, an option at the start, `(*UTF)`, `\N` and `(?R)`. */
private val PCRE_ATOM_TOKEN = IElementType("ELIXIR_REGEXP_PCRE_ATOM_TOKEN", ElixirRegExpLanguage)

private const val VERBS = """\(\*(?:(?:MARK)?:[^)]+|(?:ACCEPT|COMMIT|FAIL|F|PRUNE|SKIP|THEN)(?::[^)]*)?)\)"""
private const val START_OPTIONS =
    """\(\*(?:UTF8?|UCP|NOTEMPTY(?:_ATSTART)?|NO_(?:AUTO_POSSESS|DOTSTAR_ANCHOR|JIT|START_OPT)|CASELESS_RESTRICT|""" +
        """TURKISH_CASING|LIMIT_(?:HEAP|MATCH|DEPTH|RECURSION)=\d+|CR|LF|CRLF|ANY|NUL|ANYCRLF|BSR_(?:ANYCRLF|UNICODE))\)"""

private val START = Regex("(?:$START_OPTIONS)*")
private val VERB = Regex(VERBS)
private val START_OPTION = Regex(START_OPTIONS)
private val PROPERTY = Regex("""\\[pP]\{(?![\s_-]*\^[\s_-]*\^)\^?([\w\s&^=:-]+)}""")
private val ANY_BUT_NEWLINE = Regex("""\\N(?!\{(?:U\+|[A-Za-z]))""")
private val RELATIVE_REF = Regex("""\\g-(?!0+(?!\d))\d{1,2}(?!\d)""")
private val NAMED_REF = Regex("""\\[gk]\{[A-Za-z_]\w*}""")
private val RECURSION = Regex("""\(\?[R0]\)""")
private val FORWARD_REF = Regex("""\\[1-9]""")

/**
 * The platform's lexer, given PCRE's own forms in a spelling it knows. Each is as long as the original, so every token
 * keeps its place, and the lexer keeps its own count of groups and its nested states.
 */
internal class PcreLexer(capabilities: EnumSet<RegExpCapability>) : RegExpLexer(capabilities) {
    private var text: CharSequence = ""
    private val spelling = StringBuilder()
    private var optionsEnd = 0

    override fun start(buffer: CharSequence, startOffset: Int, endOffset: Int, initialState: Int) {
        text = buffer
        spelling.setLength(0)
        spelling.append(buffer)
        optionsEnd = START.matchAt(buffer, 0)?.range?.last?.plus(1) ?: 0
        super.start(spelling, startOffset, endOffset, initialState)
        respell()
    }

    override fun advance() {
        super.advance()
        respell()
    }

    override fun getBufferSequence(): CharSequence = text

    override fun getTokenType(): IElementType? {
        val type = super.getTokenType()

        return when {
            (type == RegExpTT.HEX_CHAR || type == RegExpTT.CHAR_CLASS) && spelling[tokenStart + 1] != text[tokenStart + 1] ->
                PCRE_ATOM_TOKEN
            type == RegExpTT.BAD_OCT_VALUE && FORWARD_REF.matches(text.subSequence(tokenStart, tokenEnd)) -> RegExpTT.BACKREF
            else -> type
        }
    }

    /** Spells the next token, before it is read. */
    private fun respell() {
        val at = flex.tokenEnd
        if (at >= bufferEnd) return

        PROPERTY.matchAt(text, at)?.let { match ->
            val name = match.groups[1]!!.range
            return put(name.first, "x".repeat(name.count()))
        }
        // Not in a class, a quotation or a comment
        if (flex.yystate() != 0) return

        when (text[at]) {
            '(' -> {
                val atom = (if (at < optionsEnd) START_OPTION else VERB).matchAt(text, at) ?: RECURSION.matchAt(text, at)
                if (atom != null) {
                    val length = atom.value.length
                    put(at, if (length == 4) "\\x41" else "\\x{" + "4".repeat(length - 4) + "}")
                }
            }
            '\\' -> when {
                ANY_BUT_NEWLINE.matchesAt(text, at) -> put(at + 1, "w")
                RELATIVE_REF.matchesAt(text, at) -> put(at + 2, "1")
                else -> NAMED_REF.matchAt(text, at)?.let {
                    put(at + 1, "k<")
                    put(it.range.last, ">")
                }
            }
        }
    }

    private fun put(at: Int, replacement: String) {
        spelling.replace(at, at + replacement.length, replacement)
    }
}

/** The platform's parser, for which a [PCRE_ATOM_TOKEN] is one more atom: a `\p` with no name, which every reader skips. */
internal class PcreParser(capabilities: EnumSet<RegExpCapability>) : RegExpParser(capabilities) {
    override fun parseLight(root: IElementType, builder: PsiBuilder) = super.parseLight(root, PcreAtomBuilder(builder))
}

private class PcreAtomBuilder(delegate: PsiBuilder) : PsiBuilderAdapter(delegate) {
    override fun getTokenType(): IElementType? = super.getTokenType().let { if (it == PCRE_ATOM_TOKEN) RegExpTT.CHAR_CLASS else it }

    override fun mark(): PsiBuilder.Marker {
        // Marked first: asking for the token steps over white space, which the file's own marker has to hold
        val marker = super.mark()
        return if (super.getTokenType() == PCRE_ATOM_TOKEN) AtomMarker(marker) else marker
    }

    private class AtomMarker(delegate: PsiBuilder.Marker) : DelegateMarker(delegate) {
        override fun done(type: IElementType) = super.done(if (type == RegExpElementTypes.SIMPLE_CLASS) RegExpElementTypes.PROPERTY else type)
    }
}

internal class PcreHighlighter(project: Project?, definition: RegExpParserDefinition) : RegExpHighlighter(project, definition) {
    override fun getTokenHighlights(tokenType: IElementType): Array<TextAttributesKey> =
        super.getTokenHighlights(if (tokenType == PCRE_ATOM_TOKEN) RegExpTT.CHAR_CLASS else tokenType)
}

internal class ElixirRegExpSyntaxHighlighterFactory : SingleLazyInstanceSyntaxHighlighterFactory() {
    override fun createHighlighter(): SyntaxHighlighter = PcreHighlighter(null, ElixirRegExpParserDefinition())
}

internal class ExtendedRegExpSyntaxHighlighterFactory : SingleLazyInstanceSyntaxHighlighterFactory() {
    override fun createHighlighter(): SyntaxHighlighter = PcreHighlighter(null, ExtendedRegExpParserDefinition())
}

/** The only names `\p{sc=...}` and `\p{scx=...}` take. */
private val SCRIPT_NAMES: Set<String> by lazy { names("pcre-script-names.txt") }

/** The names `\p{...}` takes, as PCRE2 compares them: lower case, with no `_`, `-` or space. */
private val PROPERTY_NAMES: Set<String> by lazy { SCRIPT_NAMES + names("pcre-property-names.txt") }

private fun names(file: String): Set<String> =
    PcreRegExpHost::class.java.getResource("/org/elixir_lang/injection/$file")!!.readText().lines().filterTo(HashSet()) { it.isNotEmpty() }

/** What PCRE takes in a `~r`, where the platform asks. Without a host it answers for Java's regular expressions. */
internal class PcreRegExpHost : RegExpLanguageHost {
    override fun isValidCategory(category: String): Boolean {
        val name = category.lowercase().filterNot { it in "_- \t\n\u000b\u000c\r" }.removePrefix("^")
        val value = name.substringAfter('=', name.substringAfter(':', ""))

        return when (if (value.isEmpty()) "" else name.removeSuffix(value).dropLast(1)) {
            "" -> name in PROPERTY_NAMES
            "bc", "bidiclass" -> "bidi$value" in PROPERTY_NAMES
            "sc", "script", "scx", "scriptextensions" -> value in SCRIPT_NAMES
            else -> false
        }
    }

    private val default = DefaultRegExpPropertiesProvider.getInstance()

    override fun getAllKnownProperties(): Array<Array<String>> =
        default.allKnownProperties.filter { isValidCategory(it[0]) }.toTypedArray()

    override fun getPropertyDescription(name: String?): String? = default.getPropertyDescription(name)
    override fun getKnownCharacterClasses(): Array<Array<String>> = default.knownCharacterClasses

    // As the platform has it with no host, and `\#`, which keeps `#{` from starting an interpolation
    override fun characterNeedsEscaping(c: Char, isInClass: Boolean): Boolean = c == ']' || c == '}' || c == '#'
    override fun supportsPerl5EmbeddedComments(): Boolean = true
    override fun supportsPossessiveQuantifiers(context: RegExpElement?): Boolean = true
    override fun supportsPythonConditionalRefs(): Boolean = true
    override fun supportsNamedGroupSyntax(group: RegExpGroup?): Boolean = true
    override fun supportsNamedGroupRefSyntax(ref: RegExpNamedGroupRef?): Boolean = true
    override fun supportsExtendedHexCharacter(regExpChar: RegExpChar?): Boolean = true
    override fun supportsBoundary(boundary: RegExpBoundary?): Boolean = true
    override fun supportsNamedCharacters(namedCharacter: RegExpNamedCharacter?): Boolean = true
    override fun isDuplicateGroupNamesAllowed(group: RegExpGroup): Boolean = true
    override fun isValidGroupName(name: String?, group: RegExpGroup): Boolean = true
}
