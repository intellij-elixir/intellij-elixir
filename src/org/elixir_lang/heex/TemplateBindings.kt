package org.elixir_lang.heex

import com.intellij.lang.html.HTMLLanguage
import com.intellij.openapi.progress.ProgressManager
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.SyntaxTraverser
import com.intellij.psi.search.LocalSearchScope
import com.intellij.psi.stubs.StubBuildCachedValuesManager
import com.intellij.psi.tree.ILazyParseableElementType
import com.intellij.psi.util.CachedValueProvider
import com.intellij.psi.util.CachedValuesManager
import com.intellij.psi.util.PsiModificationTracker
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.psi.util.startOffset
import com.intellij.psi.xml.XmlTag
import com.intellij.psi.xml.XmlTokenType
import com.intellij.util.concurrency.annotations.RequiresReadLock
import com.intellij.util.text.CharArrayUtil
import org.elixir_lang.ElixirLanguage
import org.elixir_lang.file.writesOutput
import org.elixir_lang.heex.xml.ComponentTagName
import org.elixir_lang.psi.ElixirDoBlock
import org.elixir_lang.psi.ElixirEex
import org.elixir_lang.psi.ElixirEexTag
import org.elixir_lang.psi.QuotableKeywordPair
import org.elixir_lang.psi.call.Call
import org.elixir_lang.psi.impl.call.blockCall
import org.elixir_lang.psi.impl.call.finalArguments
import org.elixir_lang.psi.impl.childExpressions
import org.elixir_lang.psi.impl.declarations.UseScopeImpl
import org.elixir_lang.psi.impl.stripAccessExpressionAndParentheses
import org.elixir_lang.psi.operation.Match
import org.elixir_lang.psi.scope.Variable

/**
 * Which statements of a template, each one `<% ... %>` or `{...}`, see the variables another binds, and which tag a tag is in.
 *
 * In plain EEx a statement sees those before it. HEEx gives a tag with `:for` or `:if`, and what is inside a component or
 * slot, a scope of its own, and runs a tag's `:for`, then its `:if`, before its other attributes wherever they are written.
 */
object TemplateBindings {
    /** The statements of [section] whose variables [reader] sees, or, where it is `null`, code after [section], nearest first. */
    @RequiresReadLock
    fun seenBy(section: ElixirEex, reader: ElixirEexTag?): Sequence<ElixirEexTag> {
        val statements = statements(section)
        val reading = if (reader == null) statements.end else statements.of(reader) ?: return emptySequence()

        return statements.latestFirst.asSequence().filter(reading::sees).mapNotNull { it.tag }
    }

    /** [binder] and the statements that see its variables. */
    @RequiresReadLock
    fun useScope(binder: ElixirEexTag): LocalSearchScope {
        val statements = (binder.parent as? ElixirEex)?.let(::statements)
        val binding = statements?.of(binder)
        val seeing = binding?.let { statements.all.filter { it.sees(binding) }.mapNotNull { it.tag } }.orEmpty()

        return LocalSearchScope((listOf(binder) + seeing).toTypedArray<PsiElement>())
    }

    /** Whether [reader] comes after [binding] in the file they share: where it is written, but for statements of a template. */
    @RequiresReadLock
    fun isBefore(binding: PsiElement, reader: PsiElement): Boolean {
        val section = PsiTreeUtil.findCommonParent(binding, reader) as? ElixirEex
            ?: return binding.textRange.startOffset < reader.textRange.startOffset
        val statements = statements(section)

        return statementHolding(section, binding)?.let(statements::of)
            ?.let { statementHolding(section, reader)?.let(statements::of)?.sees(it) } == true
    }

    /** What [tag] matches a component's or slot's content with, where it is a `:let`. */
    @RequiresReadLock
    fun letPattern(tag: ElixirEexTag): PsiElement? =
        (tag.parent as? ElixirEex)?.let(::statements)?.of(tag)?.takeIf { it.isLet }?.let { tag.childExpressions().singleOrNull() }

    /** The statement of [section] that [element] is in. */
    fun statementHolding(section: ElixirEex, element: PsiElement): ElixirEexTag? =
        generateSequence(element) { it.parent }.takeWhile { it !is PsiFile }.firstOrNull { it.parent == section } as? ElixirEexTag

    /** The tag [tag] is directly in; `null` where it is in none, or in a `<% ... do %>` block written inside that one. */
    @RequiresReadLock
    fun tagAround(tag: XmlTag): XmlTag? {
        val provider = tag.containingFile.viewProvider
        val template = provider.getPsi(ElixirLanguage) ?: return null
        val around = markup(template).tagAround(tag.startOffset)?.start ?: return null
        val (section, sectionAround) = listOf(tag.startOffset, around).map { offset ->
            PsiTreeUtil.getParentOfType(provider.findElementAt(offset, ElixirLanguage), ElixirEex::class.java)
        }

        return if (section == sectionAround) provider.findElementAt(around, HTMLLanguage.INSTANCE)?.parent as? XmlTag else null
    }

    // the file as well: a non-physical file's edits do not move MODIFICATION_COUNT
    private fun statements(section: ElixirEex): Statements =
        if (StubBuildCachedValuesManager.isBuildingStubs) {
            NONE
        } else {
            CachedValuesManager.getCachedValue(section) {
                val tags = section.eexTagList
                val markup = if (section.isInHeex()) markup(section.containingFile) else null

                CachedValueProvider.Result.create(
                    Statements(
                        tags.map { tag -> markup?.statement(tag) ?: Statement(tag, turn(tag.startOffset, Order.WRITTEN), PLAIN) },
                        Statement(null, Int.MAX_VALUE, markup?.scopeAt(section.startOffset) ?: PLAIN)
                    ),
                    PsiModificationTracker.MODIFICATION_COUNT,
                    section.containingFile
                )
            }
        }

    /** A section's statements, in the order they are written, and the [end] of it. */
    private class Statements(val all: List<Statement>, val end: Statement) {
        private val byTag = all.associateBy { it.tag }

        /** [all], the last to run first. */
        val latestFirst = all.sortedByDescending { it.turn }

        fun of(tag: ElixirEexTag): Statement? = byTag[tag]
    }

    /** Where a statement runs. */
    private class Scope(private val outer: Scope?) {
        fun isIn(scope: Scope): Boolean = generateSequence(this) { it.outer }.any { it === scope }
    }

    private val PLAIN = Scope(null)
    private val NONE = Statements(emptyList(), Statement(null, Int.MAX_VALUE, PLAIN))

    /** When a tag's statements run: its `:for`, its `:if`, then the others where they are written. */
    private enum class Order { FOR, IF, WRITTEN }

    private fun turn(offset: Int, order: Order): Int = offset * Order.entries.size + order.ordinal

    /** What is in [scope] and runs at the turn [from] or after it. */
    private class Reach(val scope: Scope, val from: Int)

    /**
     * One statement.
     *
     * @property turn when it runs.
     * @property scope where it runs.
     * @property reaches where its variables are seen, none where only it sees them.
     */
    private class Statement(
        val tag: ElixirEexTag?,
        val turn: Int,
        private val scope: Scope,
        private val reaches: List<Reach> = listOf(Reach(scope, turn + 1)),
        val isLet: Boolean = false,
    ) {
        fun sees(binding: Statement): Boolean = binding.reaches.any { it.from <= turn && scope.isIn(it.scope) }
    }

    /** [tag], run in [scope] where it is written. Its variables are seen in [reach], or nowhere else if it prints a condition. */
    private fun asWritten(tag: ElixirEexTag, scope: Scope, reach: Reach): Statement =
        Statement(tag, turn(tag.startOffset, Order.WRITTEN), scope, if (tag.isPrintedCondition()) emptyList() else listOf(reach))

    /** A tag of the markup, which ends where HEEx ends it: at the [end] of the template while nothing closes it. */
    private class MarkupTag(val name: String, val start: Int, var end: Int, val parent: MarkupTag?) {
        var contentStart = Int.MAX_VALUE

        /** The names of its attributes, by where the value of each starts. */
        val attributes = mutableMapOf<Int, String>()

        private val component = ComponentTagName.parse(name)
        val hasContentScope: Boolean get() = component != null

        /** The component this is or is a slot of, else this. */
        private val owner: MarkupTag get() = parent?.takeIf { component is ComponentTagName.Slot && it.hasContentScope } ?: this

        private val around: Scope by lazy { if (owner === this) parent?.contentScope ?: PLAIN else owner.scope }
        private val scope: Scope by lazy {
            if (attributes.values.any { it == FOR_ATTRIBUTE || it == IF_ATTRIBUTE }) Scope(around) else around
        }
        val contentScope: Scope by lazy { if (hasContentScope) Scope(scope) else scope }

        fun containing(offset: Int): MarkupTag? = generateSequence(this) { it.parent }.firstOrNull { offset < it.end }

        /** The attribute value [tag] as one of this tag's statements. */
        fun statement(tag: ElixirEexTag): Statement {
            val written = turn(tag.startOffset, Order.WRITTEN)

            return when (attributes[tag.startOffset]) {
                FOR_ATTRIBUTE -> Statement(tag, turn(start, Order.FOR), scope)
                IF_ATTRIBUTE -> {
                    val turn = turn(start, Order.IF)
                    val leaves = FOR_ATTRIBUTE !in attributes.values && !tag.childExpressions().singleOrNull().isOneMatch()

                    Statement(tag, turn, scope, listOfNotNull(Reach(scope, turn + 1), afterwards(around).takeIf { leaves }))
                }
                LET_ATTRIBUTE if hasContentScope ->
                    Statement(tag, written, scope, listOf(Reach(contentScope, written + 1)), isLet = true)
                else -> asWritten(tag, scope, if (hasContentScope) afterwards(scope) else Reach(scope, written + 1))
            }
        }

        /** What is in [scope] after this tag, and after the whole component where this is a slot. */
        private fun afterwards(scope: Scope) = Reach(scope, turn(owner.end, Order.FOR))
    }

    private const val FOR_ATTRIBUTE = ":for"
    private const val IF_ATTRIBUTE = ":if"
    private const val LET_ATTRIBUTE = ":let"

    /** The tags of a template's markup, in the order they are written. */
    private class Markup(private val tags: List<MarkupTag>) {
        /** The innermost tag [offset] is in, or `null` outside them all. */
        private fun tagAt(offset: Int): MarkupTag? {
            val following = tags.binarySearch { if (it.start < offset) -1 else 1 }.inv()

            return tags.getOrNull(following - 1)?.containing(offset)
        }

        /** The tag that the one which starts at [start] is directly in. */
        fun tagAround(start: Int): MarkupTag? = tags.getOrNull(tags.binarySearchBy(start) { it.start })?.parent

        fun scopeAt(offset: Int): Scope = tagAt(offset)?.contentScope ?: PLAIN

        fun statement(tag: ElixirEexTag): Statement {
            ProgressManager.checkCanceled()
            val offset = tag.startOffset
            val scope = scopeAt(offset)

            return tagAt(offset)?.takeIf { offset < it.contentStart }?.statement(tag)
                ?: asWritten(tag, scope, Reach(scope, turn(offset, Order.WRITTEN) + 1))
        }
    }

    /**
     * The markup of [template]'s HTML, by HEEx's rules, not HTML's: a tag ends at the closing tag of its name, and only a
     * void tag, or one written `/>`, has none.
     */
    private fun markup(template: PsiFile): Markup =
        CachedValuesManager.getCachedValue(template) {
            CachedValueProvider.Result.create(
                Markup(template.viewProvider.getPsi(HTMLLanguage.INSTANCE)?.let(::tags).orEmpty()),
                PsiModificationTracker.MODIFICATION_COUNT,
                template
            )
        }

    private fun tags(html: PsiFile): List<MarkupTag> {
        val text = html.viewProvider.contents
        val tags = mutableListOf<MarkupTag>()
        val open = ArrayDeque<MarkupTag>()
        var tagStart: Int? = null
        var closing = false
        // the tag whose attributes are being read
        var opening: MarkupTag? = null
        var attribute = ""

        // a `<script>`'s or `<style>`'s content is no markup, and parses only when read
        val leaves = SyntaxTraverser.astTraverser(html.node)
            .expand { it === html.node || it.elementType !is ILazyParseableElementType }
            .filter { it.elementType !is ILazyParseableElementType && it.firstChildNode == null }

        for (leaf in leaves) {
            ProgressManager.checkCanceled()
            val end = leaf.startOffset + leaf.textLength

            when (leaf.elementType) {
                XmlTokenType.XML_START_TAG_START, XmlTokenType.XML_END_TAG_START -> {
                    tagStart = leaf.startOffset
                    closing = leaf.elementType == XmlTokenType.XML_END_TAG_START
                    opening = null
                }
                XmlTokenType.XML_NAME, XmlTokenType.XML_TAG_NAME -> {
                    val start = tagStart
                    tagStart = null

                    if (start == null) {
                        attribute = leaf.text
                    } else if (!closing) {
                        opening = MarkupTag(leaf.text, start, text.length, open.lastOrNull()).also(tags::add)
                    } else if (open.any { it.name == leaf.text }) {
                        do {
                            val closed = open.removeLast()
                            closed.end = start
                        } while (closed.name != leaf.text)
                    }
                }
                XmlTokenType.XML_EQ -> opening?.attributes?.put(CharArrayUtil.shiftForward(text, end, " \t\r\n"), attribute)
                XmlTokenType.XML_EMPTY_ELEMENT_END -> {
                    opening?.end = end
                    opening = null
                }
                XmlTokenType.XML_TAG_END -> {
                    opening?.let {
                        if (it.name in VOID || text[leaf.startOffset - 1] == '/') {
                            it.end = end
                        } else {
                            it.contentStart = end
                            open += it
                        }
                    }
                    opening = null
                }
            }
        }

        return tags
    }

    /** `Phoenix.LiveView.TagEngine`'s. */
    private val VOID = setOf(
        "area", "base", "br", "col", "hr", "img", "input", "link", "meta", "param", "command", "keygen", "source"
    )

    /**
     * Whether [this] prints an `if`, `unless` or `case` whose condition is one match. LiveView prints it from a function
     * of its own, which its variables don't leave.
     */
    private fun ElixirEexTag.isPrintedCondition(): Boolean =
        condition(childExpressions().singleOrNull()?.stripAccessExpressionAndParentheses()).isOneMatch() && writesOutput(this)

    /** The condition of [element], where that is an `if`, an `unless` or a `case`. */
    private fun condition(element: PsiElement?): PsiElement? =
        (element as? Call)?.takeIf { Variable.hasCondition(it) }?.finalArguments()?.firstOrNull()

    /** Whether [this] is a match and its value makes no other that LiveView would let out with it. */
    private fun PsiElement?.isOneMatch(): Boolean =
        (this?.stripAccessExpressionAndParentheses() as? Match)?.let { match -> match.rightOperand()?.let(::makesMatch) != true } == true

    /** [innerCondition] is that of the `if`, `unless` or `case` around [value], where a match counts only by its own value. */
    private fun makesMatch(value: PsiElement, innerCondition: PsiElement? = null): Boolean {
        ProgressManager.checkCanceled()
        if (value == innerCondition && value.stripAccessExpressionAndParentheses() is Match) return !value.isOneMatch()

        return value is Match ||
            !isBlock(value) && value.childExpressions().any { makesMatch(it, condition(value) ?: innerCondition) }
    }

    private fun isBlock(value: PsiElement): Boolean =
        UseScopeImpl.runsInOwnScope(value) || value is ElixirDoBlock ||
            value is QuotableKeywordPair && value.blockCall() != null
}
