package org.elixir_lang.lowering

import com.intellij.psi.PsiElement
import com.intellij.psi.impl.source.tree.CompositeElement
import com.intellij.psi.stubs.StubElement
import com.intellij.psi.tree.IElementType
import com.intellij.psi.util.PsiTreeUtil
import org.elixir_lang.Module
import org.elixir_lang.PlatformTestCase
import org.elixir_lang.language_level.ElixirLanguageLevel
import org.elixir_lang.language_level.ElixirLanguageLevelResolver
import org.elixir_lang.language_level.elixir
import org.elixir_lang.psi.AtOperation
import org.elixir_lang.psi.AtUnqualifiedBracketOperation
import org.elixir_lang.psi.ElixirAdditionInfixOperator
import org.elixir_lang.psi.ElixirAtIdentifier
import org.elixir_lang.psi.ElixirAtom
import org.elixir_lang.psi.ElixirAtomKeyword
import org.elixir_lang.psi.ElixirIdentifier
import org.elixir_lang.psi.ElixirKeywordKey
import org.elixir_lang.psi.ElixirRelativeIdentifier
import org.elixir_lang.psi.ElixirTypes
import org.elixir_lang.psi.ElixirVariable
import org.elixir_lang.psi.Operator
import org.elixir_lang.psi.UnqualifiedNoArgumentsCall
import org.elixir_lang.psi.stub.call.Stubbic
import org.elixir_lang.psi.stub.type.File
import java.lang.reflect.Modifier

/** [AtomName] gives each name the atom its full lowering builds, without lowering. */
class AtomNameTest : PlatformTestCase() {
    override fun tearDown() {
        try {
            ElixirLanguageLevelResolver.overrideLanguageLevel(project, null)
        } catch (e: Throwable) {
            addSuppressedException(e)
        } finally {
            super.tearDown()
        }
    }

    fun testPlainAtom() = assertLoweringsName(":foo", ElixirAtom::class.java, "foo")
    fun testPlainAtomWithQuestionMark() = assertLoweringsName(":foo?", ElixirAtom::class.java, "foo?")
    fun testPlainAtomWithAt() = assertLoweringsName(":foo@bar", ElixirAtom::class.java, "foo@bar")
    fun testAliasAtom() = assertLoweringsName(":Foo", ElixirAtom::class.java, "Foo")
    fun testOperatorAtom() = assertLoweringsName(":+", ElixirAtom::class.java, "+")
    fun testBitStringOperatorAtom() = assertLoweringsName(":<<>>", ElixirAtom::class.java, "<<>>")
    fun testQuotedAtom() = assertLoweringsName(":\"foo\"", ElixirAtom::class.java, "foo")
    fun testEmptyQuotedAtom() = assertLoweringsName(":\"\"", ElixirAtom::class.java, "")
    fun testEscapedAtom() = assertLoweringsName(":\"fo\\x6f\"", ElixirAtom::class.java, "foo")
    fun testEscapedByteAtom() = assertLoweringsName(":\"caf\\xC3\\xA9\"", ElixirAtom::class.java, "café")
    fun testNonUtf8ByteAtom() = assertLoweringsName(":\"\\xFF\"", ElixirAtom::class.java, null)
    fun testNonUtf8ByteAmongTextAtom() = assertLoweringsName(":\"a\\xFFb\"", ElixirAtom::class.java, null)
    fun testTruncatedUtf8SequenceAtom() = assertLoweringsName(":\"\\xC3\"", ElixirAtom::class.java, null)
    fun testNonUtf8ByteKeywordKey() = assertLoweringsName("[\"\\xFF\": 1]", ElixirKeywordKey::class.java, null)
    fun testSurrogateEscapeAtom() = assertLoweringsName(":\"\\u{D800}\"", ElixirAtom::class.java, null)
    fun testPastTheLastCodePointEscapeAtom() = assertLoweringsName(":\"\\u{110000}\"", ElixirAtom::class.java, null)
    fun testInterpolatedAtom() = assertLoweringsName(":\"a#{x}\"", ElixirAtom::class.java, null)
    fun testNonAsciiAtom() = assertLoweringsName(":café", ElixirAtom::class.java, "café")
    fun testMicroSignAtom() = assertLoweringsName(":duration_µs", ElixirAtom::class.java, "duration_μs")
    fun testOverlongAtom() = assertLoweringsName(":" + "a".repeat(256), ElixirAtom::class.java, null)
    fun testOverlongQuotedAtom() = assertLoweringsName(":\"" + "a".repeat(256) + "\"", ElixirAtom::class.java, null)

    /** A quoted name's limit is its unescaped UTF-8 byte size, not its code points. */
    fun testQuotedAtomPastTheByteLimit() =
        assertLoweringsName(":\"" + "é".repeat(128) + "\"", ElixirAtom::class.java, null)

    fun testQuotedAtomAtTheByteLimit() =
        assertLoweringsName(":\"" + "é".repeat(127) + "a\"", ElixirAtom::class.java, "é".repeat(127) + "a")

    fun testEscapedByteQuotedAtomPastTheByteLimit() =
        assertLoweringsName(":\"" + "\\xC3\\xA9".repeat(128) + "\"", ElixirAtom::class.java, null)

    fun testPlainKeywordKey() = assertLoweringsName("[foo: 1]", ElixirKeywordKey::class.java, "foo")
    fun testQuotedKeywordKey() = assertLoweringsName("[\"foo\": 1]", ElixirKeywordKey::class.java, "foo")
    fun testEscapedKeywordKey() = assertLoweringsName("[\"fo\\x6f\": 1]", ElixirKeywordKey::class.java, "foo")
    fun testInterpolatedKeywordKey() = assertLoweringsName("[\"a#{x}\": 1]", ElixirKeywordKey::class.java, null)
    fun testPlainIdentifier() = assertLoweringsName("foo(1)", ElixirIdentifier::class.java, "foo")
    fun testNonAsciiIdentifier() = assertLoweringsName("café(1)", ElixirIdentifier::class.java, "café")
    fun testPlainRemoteCallName() = assertLoweringsName("M.foo(1)", ElixirRelativeIdentifier::class.java, "foo")
    fun testOperatorRemoteCallName() = assertLoweringsName("M.+(1, 2)", ElixirRelativeIdentifier::class.java, "+")
    fun testQuotedRemoteCallName() = assertLoweringsName("M.\"foo\"(1)", ElixirRelativeIdentifier::class.java, "foo")
    fun testEscapedRemoteCallName() = assertLoweringsName("M.\"fo\\x6f\"(1)", ElixirRelativeIdentifier::class.java, "foo")
    fun testInterpolatedRemoteCallName() = assertLoweringsName("M.\"a#{x}\"(1)", ElixirRelativeIdentifier::class.java, null)
    fun testEscapedRemoteCallNameBefore1_18() =
        assertLoweringsName("M.\"a\\x62\"(1)", ElixirRelativeIdentifier::class.java, "a\\x62", elixir("1.17.0"))

    fun testEscapedRemoteCallNameFrom1_18() =
        assertLoweringsName("M.\"a\\x62\"(1)", ElixirRelativeIdentifier::class.java, "ab", elixir("1.18.0"))

    fun testQuotedRemoteCallNamePastTheByteLimitFrom1_18() =
        assertLoweringsName("M.\"" + "é".repeat(128) + "\"(1)", ElixirRelativeIdentifier::class.java, null, elixir("1.18.0"))

    /** Before 1.18 a quoted call name is limited by characters, so the same name still names the call. */
    fun testQuotedRemoteCallNamePastTheByteLimitBefore1_18() =
        assertLoweringsName("M.\"" + "é".repeat(128) + "\"(1)", ElixirRelativeIdentifier::class.java, "é".repeat(128), elixir("1.17.0"))

    fun testOperator() = assertLoweringsName("a + b", ElixirAdditionInfixOperator::class.java, "+")
    fun testOverlongKeywordKey() = assertLoweringsName("[" + "a".repeat(256) + ": 1]", ElixirKeywordKey::class.java, null)
    fun testOverlongQuotedKeywordKey() =
        assertLoweringsName("[\"" + "a".repeat(256) + "\": 1]", ElixirKeywordKey::class.java, null)

    fun testQuotedKeywordKeyPastTheByteLimit() =
        assertLoweringsName("[\"" + "é".repeat(128) + "\": 1]", ElixirKeywordKey::class.java, null)

    fun testAtomKeywordRemoteCallName() = assertLoweringsName("M.true(1)", ElixirRelativeIdentifier::class.java, "true")
    fun testAtomKeyword() = assertLoweringsName("true", ElixirAtomKeyword::class.java, "true")

    /*
     * Elixir 1.20.4's `Code.string_to_quoted` accepts a 255-character variable, call name and attribute name, and
     * rejects 256 with "atom length must be less than system limit: " (`elixir_tokenizer.erl`).
     */
    fun testLongestVariable() = assertLoweringsName("a".repeat(255) + " = 1", ElixirIdentifier::class.java, "a".repeat(255))
    fun testOverlongVariable() = assertLoweringsName("a".repeat(256) + " = 1", ElixirIdentifier::class.java, null)
    fun testOverlongIdentifier() = assertLoweringsName("a".repeat(256) + "(1)", ElixirIdentifier::class.java, null)

    /** An attribute name lowers to no atom of its own, so only its name is pinned. */
    fun testAttributeName() {
        assertName("@foo 1", ElixirAtIdentifier::class.java, "foo")
    }

    fun testLongestAttributeName() {
        assertName("@" + "a".repeat(255) + " 1", ElixirAtIdentifier::class.java, "a".repeat(255))
    }

    fun testOverlongAttributeName() {
        assertName("@" + "a".repeat(256) + " 1", ElixirAtIdentifier::class.java, null)
    }

    /** A new operator rule fails here until [AtomName] names it. */
    fun testEveryOperatorElementTypeIsNamed() {
        val operatorTypes = ElixirTypes::class.java.fields
            .filter { Modifier.isStatic(it.modifiers) && IElementType::class.java.isAssignableFrom(it.type) }
            .map { it.get(null) as IElementType }
            .filter { type ->
                try {
                    ElixirTypes.Factory.createElement(CompositeElement(type)) is Operator
                } catch (_: AssertionError) {
                    false
                }
            }

        assertFalse("no operator element type found", operatorTypes.isEmpty())
        assertEquals(
            "operator element types AtomName does not name",
            emptyList<IElementType>(),
            operatorTypes.filterNot { AtomName.NAMED.contains(it) }
        )
    }

    /** `%x{}` names its struct with a variable, which is a name like any other. */
    fun testStructVariableName() {
        myFixture.configureByText("atom_name.ex", "%x{}")
        val element = PsiTreeUtil.findChildOfType(myFixture.file, ElixirVariable::class.java)

        assertNotNull("no ElixirVariable in `%x{}`", element)
        assertEquals("AtomName of `%x{}`", "x", AtomName.of(element!!))
    }

    /** `@x[:k]` reads the attribute `x`, named by the `@x` it applies the brackets to, as every `@x` is. */
    fun testAttributeBracketReadName() =
        assertAttributeBracketReadNames("foo @x[:k]", ElixirTypes.MATCHED_AT_UNQUALIFIED_BRACKET_OPERATION)

    /** Alone in a statement the read parses as the unmatched variant. */
    fun testUnmatchedAttributeBracketReadName() =
        assertAttributeBracketReadNames("@x[:k]", ElixirTypes.UNMATCHED_AT_UNQUALIFIED_BRACKET_OPERATION)

    fun testAttributeBracketReadAsAStructNameName() =
        assertAttributeBracketReadNames("%@x[:k]{}", ElixirTypes.MATCHED_AT_UNQUALIFIED_BRACKET_OPERATION)

    /** The second brackets apply to the first read, whose receiver is `@x`. */
    fun testAttributeBracketReadOfABracketReadName() {
        myFixture.configureByText("atom_name.ex", "@x[:k][:b]")

        assertAttributeNamed(
            "@x[:k][:b]",
            PsiTreeUtil.findChildrenOfType(myFixture.file, AtOperation::class.java).single()
        )
    }

    /** Persisted PSI file stubs depend on [AtomName], so bumping [AtomName.VERSION] must invalidate them. */
    fun testFileStubVersionIncludesAtomNameVersion() {
        assertEquals(
            "File stub version must include AtomName.VERSION",
            File.VERSION * 1000 + AtomName.VERSION,
            File.INSTANCE.stubVersion,
        )
    }

    /** A quoted atom over 255 UTF-8 bytes produces neither a module canonical name nor an injector target stub. */
    fun testQuotedAtomPastTheByteLimitDoesNotPersistStubNamesOrInjectorTargets() {
        val overlong = "é".repeat(128)
        val atLimit = "é".repeat(127) + "a"

        assertEquals(
            listOf(setOf(Module.NO_VALUE)),
            stubbics("defmodule :\"$overlong\" do\nend\n").map { it.canonicalNameSet() },
        )
        assertEquals(
            listOf(setOf(":$atLimit")),
            stubbics("defmodule :\"$atLimit\" do\nend\n").map { it.canonicalNameSet() },
        )
        assertEquals(
            emptyList<Set<String>>(),
            stubbics("use :\"$overlong\"\n").map { it.injectorTargets },
        )
        assertEquals(
            listOf(setOf(":$atLimit")),
            stubbics("use :\"$atLimit\"\n").map { it.injectorTargets },
        )
    }

    private fun stubbics(source: String): List<Stubbic> =
        stubbics(File.INSTANCE.builder.buildStubTree(myFixture.configureByText("atom_name.ex", source)))

    private fun stubbics(stub: StubElement<*>): List<Stubbic> =
        stub.childrenStubs.flatMap { child -> listOfNotNull(child as? Stubbic) + stubbics(child) }

    private fun assertAttributeBracketReadNames(text: String, operationType: IElementType) {
        myFixture.configureByText("atom_name.ex", text)
        val operation = PsiTreeUtil.findChildOfType(myFixture.file, AtUnqualifiedBracketOperation::class.java)

        assertNotNull("no AtUnqualifiedBracketOperation in `$text`", operation)
        assertEquals("the operation in `$text`", operationType, operation!!.node.elementType)
        assertAttributeNamed(text, operation.matchedAtOperation)
    }

    /** [atOperation] is `@x`, whose operand is the no-arguments call `x`, named by its identifier. */
    private fun assertAttributeNamed(text: String, atOperation: AtOperation) {
        val operand = atOperation.operand()

        assertInstanceOf(operand, UnqualifiedNoArgumentsCall::class.java)

        val identifier = PsiTreeUtil.getChildOfType(operand, ElixirIdentifier::class.java)!!
        val occurrence = AtomName.occurrence(identifier, ElixirLanguageLevelResolver.languageLevelFor(identifier))

        assertEquals("AtomName of `$text`", "x", occurrence?.name)
        assertEquals("the element naming `$text`", ElixirTypes.IDENTIFIER, occurrence?.element?.node?.elementType)
    }

    private fun assertLoweringsName(
        text: String,
        elementClass: Class<out PsiElement>,
        expected: String?,
        languageLevel: ElixirLanguageLevel? = null
    ) {
        val element = assertName(text, elementClass, expected, languageLevel)

        assertEquals("the full lowering of `$text`", expected, (ElementLowering.lower(element) as? ElixirAst.Literal.Atom)?.name)
    }

    private fun assertName(
        text: String,
        elementClass: Class<out PsiElement>,
        expected: String?,
        languageLevel: ElixirLanguageLevel? = null
    ): PsiElement {
        ElixirLanguageLevelResolver.overrideLanguageLevel(project, languageLevel)
        myFixture.configureByText("atom_name.ex", text)
        val element = PsiTreeUtil.findChildOfType(myFixture.file, elementClass)
        assertNotNull("no ${elementClass.simpleName} in `$text`", element)

        LoweringCounters.reset()
        LoweringCounters.counting = true
        val name = try {
            AtomName.of(element!!)
        } finally {
            LoweringCounters.counting = false
        }

        assertEquals("AtomName of `$text`", expected, name)
        assertEquals("lowering requests for `$text`", 0L, LoweringCounters.requests.sum())

        return element
    }
}
