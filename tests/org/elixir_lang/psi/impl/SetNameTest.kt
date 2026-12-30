package org.elixir_lang.psi.impl

import com.intellij.openapi.command.WriteCommandAction
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.util.IncorrectOperationException
import org.elixir_lang.PlatformTestCase
import org.elixir_lang.psi.AtUnqualifiedNoParenthesesCall
import org.elixir_lang.psi.call.Call
import org.elixir_lang.psi.call.Named
import org.elixir_lang.psi.operation.Addition

class SetNameTest : PlatformTestCase() {
    /**
     * A rename that cannot be carried out must say so, as the platform setName contract requires,
     * rather than report an error and leave the name unchanged. An operator is named by its operator
     * token, which is not an identifier the rename knows how to replace.
     */
    fun testRenamingAnOperatorReportsItCannotRename() {
        myFixture.configureByText("operation.ex", "a + b\n")
        val addition = PsiTreeUtil.findChildOfType(myFixture.file, Addition::class.java) as Named

        val (thrown, errors) = captureLoggedErrors {
            try {
                addition.setName("x")
                null
            } catch (incorrectOperation: IncorrectOperationException) {
                incorrectOperation
            }
        }

        assertEmpty("a refused rename is reported through the exception, not the log", errors)
        assertNotNull("renaming an operator must be refused", thrown)
    }

    fun testRenamingAProtocolRenamesItsAlias() {
        assertRenamed("defprotocol Foo do\nend\n", "defprotocol", "Bar", "defprotocol Bar do\nend\n")
    }

    fun testRenamingADelegationRenamesItsIdentifier() {
        assertRenamed("defdelegate foo(a), to: B\n", "defdelegate", "bar", "defdelegate bar(a), to: B\n")
    }

    fun testRenamingAnAttributeRenamesItsAtIdentifier() {
        assertAttributeRenamed("defmodule Foo do\n  @foo 1\nend\n", "@bar", "defmodule Foo do\n  @bar 1\nend\n")
    }

    fun testRenamingASpecificationRenamesItsIdentifier() {
        assertAttributeRenamed(
            "defmodule Foo do\n  @spec foo(a) :: t\nend\n",
            "bar",
            "defmodule Foo do\n  @spec bar(a) :: t\nend\n"
        )
    }

    fun testRenamingAQualifiedCallRenamesItsRelativeIdentifier() {
        assertRenamed("Foo.bar()\n", "bar", "baz", "Foo.baz()\n")
    }

    fun testRenamingARegisteredAttributeRenamesItsAtom() {
        assertRenamed(
            "Module.register_attribute(__MODULE__, :foo, accumulate: true)\n",
            "register_attribute",
            "@bar",
            "Module.register_attribute(__MODULE__, :bar, accumulate: true)\n"
        )
    }

    fun testRenamingAModuleDeclaredByAnAtomKeepsItAnAtom() {
        assertRenamed(
            "defmodule :\"Elixir.Foo\" do\nend\n",
            "defmodule",
            "Bar",
            "defmodule :\"Elixir.Bar\" do\nend\n"
        )
    }

    fun testRenamingAModuleDeclaredAbsolutelyKeepsItAbsolute() {
        assertRenamed("defmodule Elixir.Foo do\nend\n", "defmodule", "Bar", "defmodule Elixir.Bar do\nend\n")
        assertRenamed("defmodule Elixir . Foo do\nend\n", "defmodule", "Bar", "defmodule Elixir.Bar do\nend\n")
    }

    fun testRenamingAnAttributeRegisteredByAnAliasAtomKeepsItAnAtom() {
        assertRenamed(
            "Module.register_attribute(__MODULE__, :\"Elixir.Foo\", accumulate: true)\n",
            "register_attribute",
            "@Elixir.Bar",
            "Module.register_attribute(__MODULE__, :\"Elixir.Bar\", accumulate: true)\n"
        )
    }

    fun testRenamingAModuleDeclaredByAnInterpolatedAtomReportsItCannotRename() {
        assertRefused("defmodule :\"Elixir.#{x}\" do\nend\n", "defmodule", "Bar")
    }

    fun testRenamingAnImplementationReportsItCannotRename() {
        assertRefused("defimpl Foo, for: Bar do\nend\n", "defimpl", "baz")
    }

    private fun assertRenamed(text: String, functionName: String, newName: String, renamed: String) {
        val call = named(text, functionName)

        WriteCommandAction.runWriteCommandAction(project) { call.setName(newName) }

        assertEquals(renamed, myFixture.file.text)
    }

    private fun assertAttributeRenamed(text: String, newName: String, renamed: String) {
        myFixture.configureByText("named.ex", text)
        val attribute = PsiTreeUtil.findChildOfType(myFixture.file, AtUnqualifiedNoParenthesesCall::class.java)!!

        WriteCommandAction.runWriteCommandAction(project) { attribute.setName(newName) }

        assertEquals(renamed, myFixture.file.text)
    }

    private fun assertRefused(text: String, functionName: String, newName: String) {
        val call = named(text, functionName)

        assertThrows(IncorrectOperationException::class.java) {
            WriteCommandAction.runWriteCommandAction(project) { call.setName(newName) }
        }
    }

    private fun named(text: String, functionName: String): Named {
        myFixture.configureByText("named.ex", text)

        return PsiTreeUtil.findChildrenOfType(myFixture.file, Call::class.java)
            .single { it.functionName() == functionName } as Named
    }
}
