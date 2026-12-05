package org.elixir_lang.psi.impl

import com.intellij.psi.PsiElement
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.util.IncorrectOperationException
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.Name
import org.elixir_lang.lowering.AtomName
import org.elixir_lang.module.PutAttribute
import org.elixir_lang.module.RegisterAttribute
import org.elixir_lang.psi.*
import org.elixir_lang.psi.call.Call
import org.elixir_lang.psi.call.SyntacticCall
import org.elixir_lang.psi.call.name.Function.UNQUOTE
import org.jetbrains.annotations.Contract

object PsiNamedElementImpl {
    @RequiresReadLock
    @JvmStatic
    fun getName(alias: ElixirAlias): String {
        return alias.text
    }

    @RequiresReadLock
    @JvmStatic
    fun getName(qualifiedAlias: QualifiedAlias): String =
        // A head with no value, such as `x.Inner`'s, keeps the text, which names no module.
        writtenModuleName(qualifiedAlias)?.name?.takeUnless { org.elixir_lang.Module.atom(it) == null }
            ?: qualifiedAlias.text

    @RequiresReadLock
    @JvmStatic
    fun getName(atom: ElixirAtom): String? = quotedAtomValue(atom)

    @RequiresReadLock
    @Contract(pure = true)
    @JvmStatic
    fun getName(namedElement: NamedElement): String? =
        if (namedElement is Call) {
            name(SyntacticCall.stubBuild(namedElement))
        } else {
            namedElement.nameIdentifier?.let { unquoteName(namedElement, identifierAtom(it)) }
                // a quoted key has no name identifier (renaming it is not supported), but it is named by its atom
                ?: (namedElement as? ElixirKeywordKey)?.let { AtomName.of(it) }
        }

    /** The atom [nameIdentifier] quotes to, led by the `@` of an attribute, or its text when it quotes to none. */
    @RequiresReadLock
    @JvmStatic
    fun identifierAtom(nameIdentifier: PsiElement): String =
        if (nameIdentifier is ElixirAtIdentifier) {
            ElixirPsiImplUtil.moduleAttributeName(nameIdentifier)
        } else {
            AtomName.of(nameIdentifier)
        } ?: nameIdentifier.text

    @RequiresReadLock
    @Contract(pure = true)
    @JvmStatic
    fun name(call: SyntacticCall): String? =
        if (RegisterAttribute.`is`(call)) {
            RegisterAttribute.name(call)
        } else if (PutAttribute.`is`(call)) {
            PutAttribute.name(call)
        } else if (Module.isDeclaration(call)) {
            Module.name(call)
        } else {
            call.nameIdentifierName() ?:
                /* The name of the module defined by {@code defimpl PROTOCOL[ for: MODULE]} is derived by combining the
               PROTOCOL and MODULE name into PROTOCOL.MODULE.  Neither piece is really the "name" or
               "nameIdentifier" element of the implementation because changing the PROTOCOL make the implementation
               just for that different Protocol and changing the MODULE makes the implementation for a different
               MODULE.  If `for:` isn't given, it's really the enclosing {@code defmodule MODULE} whose name should
               be changed. */
                if (Implementation.`is`(call)) {
                    Implementation.name(call)
                } else {
                    null
                }
        }

    @JvmStatic
    fun setName(
        @Suppress("UNUSED_PARAMETER") element: PsiElement,
        @Suppress("UNUSED_PARAMETER") newName: String
    ): PsiElement {
        TODO("Rename not implemented")
    }

    @JvmStatic
    fun setName(
        atUnqualifiedNoParenthesesCall: AtUnqualifiedNoParenthesesCall<*>,
        newName: String
    ): PsiElement {
        val newAtUnqualifiedNoParenthesesCall = ElementFactory.createModuleAttributeDeclaration(
            atUnqualifiedNoParenthesesCall.project,
            newName,
            "dummy_value"
        )

        val nameNode = atUnqualifiedNoParenthesesCall.atIdentifier.node
        val newNameNode = newAtUnqualifiedNoParenthesesCall.atIdentifier.node

        val node = atUnqualifiedNoParenthesesCall.node
        node.replaceChild(nameNode, newNameNode)

        return atUnqualifiedNoParenthesesCall
    }

    @JvmStatic
    fun setName(
        @Suppress("UNUSED_PARAMETER") variable: ElixirVariable,
        @Suppress("UNUSED_PARAMETER") newName: String
    ): PsiElement {
        TODO("Rename not implemented")
    }

    @RequiresReadLock
    @JvmStatic
    fun setName(
        named: org.elixir_lang.psi.call.Named,
        newName: String
    ): PsiElement {
        val view = SyntacticCall.stubBuild(named)

        if (Module.`is`(view)) {
            val moduleNameElement = org.elixir_lang.model.psi.module.ModuleSymbol.moduleNameElement(named)
                ?: throw IncorrectOperationException("Cannot rename module declaration without a module name element")
            val replacementAlias = PsiTreeUtil.findChildOfType(
                ElementFactory.createFile(named.project, newName),
                QualifiableAlias::class.java
            ) ?: throw IncorrectOperationException("Unable to parse module alias name: $newName")
            moduleNameElement.replace(replacementAlias)
        } else if (CallDefinitionClause.`is`(view)) {
            CallDefinitionClause.head(named)?.let { it as? org.elixir_lang.psi.call.Named }?.setName(newName)
        } else {
            val functionNameElement = named.functionNameElement()
            val nameNode = functionNameElement!!.node
            val nameElementType = nameNode.elementType

            val newNameNode = when (functionNameElement) {
                is ElixirIdentifier -> {
                    val newFunctionNameElementCall =
                        ElementFactory.createUnqualifiedNoArgumentsCall(named.project, newName)

                    newFunctionNameElementCall.functionNameElement().node
                }

                is ElixirRelativeIdentifier -> {
                    val newFunctionNameElementCall =
                        ElementFactory.createQualifiedNoArgumentsCall(named.project, "Qualifier", newName)

                    newFunctionNameElementCall.functionNameElement()!!.node
                }

                else -> throw IncorrectOperationException(
                    "Cannot rename a call named by ${functionNameElement.node.elementType}"
                )
            }

            val newNameElementType = newNameNode.elementType

            if (nameElementType != newNameElementType) {
                throw IncorrectOperationException(
                    "New name node elementType ($newNameElementType) does not match old name node elementType ($nameElementType)"
                )
            }

            nameNode.treeParent.replaceChild(nameNode, newNameNode)
        }

        return named
    }

    /**
     * If `name` is `"unquote"` then the [Call.primaryArguments] single argument is added to the
     * name.
     */
    @RequiresReadLock
    @JvmStatic
    fun unquoteName(named: PsiElement, name: Name): Name = if (named is Call && UNQUOTE == name) {
        val primaryArguments = named.primaryArguments()

        if (primaryArguments != null && primaryArguments.size == 1) {
            val primaryArgument = primaryArguments[0]!!

            primaryArgument
                .let { it as? ElixirAccessExpression }
                ?.children
                ?.singleOrNull()
                ?.let { it as? ElixirAtom }
                ?.let(::quotedAtomValue)
                ?: "${name}(${primaryArgument.text})"
        } else {
            null
        }
    } else {
        null
    } ?: name
}
