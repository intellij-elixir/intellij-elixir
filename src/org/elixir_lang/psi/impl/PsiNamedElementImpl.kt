package org.elixir_lang.psi.impl

import com.intellij.psi.PsiElement
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.util.IncorrectOperationException
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.Name
import org.elixir_lang.code.InspectAtom
import org.elixir_lang.lowering.AtomName
import org.elixir_lang.model.psi.module.ModuleSymbol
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
        when {
            RegisterAttribute.`is`(call) -> RegisterAttribute.name(call)
            PutAttribute.`is`(call) -> PutAttribute.name(call)
            Module.isDeclaration(call) -> Module.name(call)
            else -> call.nameIdentifierName()
                /* The name of the module defined by {@code defimpl PROTOCOL[ for: MODULE]} is derived by combining the
                   PROTOCOL and MODULE name into PROTOCOL.MODULE.  Neither piece is really the "name" or
                   "nameIdentifier" element of the implementation because changing the PROTOCOL make the implementation
                   just for that different Protocol and changing the MODULE makes the implementation for a different
                   MODULE.  If `for:` isn't given, it's really the enclosing {@code defmodule MODULE} whose name should
                   be changed. */
                ?: if (Implementation.`is`(call)) Implementation.name(call) else null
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
        @Suppress("UNUSED_PARAMETER") variable: ElixirVariable,
        @Suppress("UNUSED_PARAMETER") newName: String
    ): PsiElement {
        TODO("Rename not implemented")
    }

    /** Renames [named] by replacing its name identifier, the element that writes its name, with [newName] written as one. */
    @RequiresReadLock
    @JvmStatic
    fun setName(
        named: org.elixir_lang.psi.call.Named,
        newName: String
    ): PsiElement {
        val nameIdentifier = named.nameIdentifier
            ?: throw IncorrectOperationException("Cannot rename a call that has no name identifier")

        nameIdentifier.replace(replacement(named, nameIdentifier, newName))

        return named
    }

    /** [newName] written as an element of [nameIdentifier]'s type. */
    private fun replacement(
        named: org.elixir_lang.psi.call.Named,
        nameIdentifier: PsiElement,
        newName: String
    ): PsiElement {
        val project = named.project

        return when (nameIdentifier) {
            is QualifiableAlias ->
                PsiTreeUtil.findChildOfType(
                    ElementFactory.createFile(project, moduleText(nameIdentifier, newName)),
                    QualifiableAlias::class.java
                ) ?: throw IncorrectOperationException("Unable to parse module alias name: $newName")

            is ElixirAtIdentifier ->
                ElementFactory.createModuleAttributeDeclaration(project, newName, "dummy_value").atIdentifier

            is ElixirIdentifier -> ElementFactory.createUnqualifiedNoArgumentsCall(project, newName).functionNameElement()

            is ElixirRelativeIdentifier ->
                ElementFactory.createQualifiedNoArgumentsCall(project, "Qualifier", newName).functionNameElement()!!

            is ElixirAtom -> {
                val text = atomText(named.name, nameIdentifier, newName)
                    ?: throw IncorrectOperationException("Cannot rename a call whose atom has no value")

                PsiTreeUtil.findChildOfType(ElementFactory.createFile(project, text), ElixirAtom::class.java)
                    ?: throw IncorrectOperationException("Unable to write $newName as an atom")
            }

            else -> throw IncorrectOperationException("Cannot rename a call named by ${nameIdentifier.node.elementType}")
        }
    }

    /** [newName] written in place of [written], a module's declared name, as a rename writes it at the module's usages. */
    private fun moduleText(written: PsiElement, newName: String): String =
        ModuleSymbol.textAt(written.text, null)?.invoke(newName) ?: newName

    /**
     * [newName] written as an atom in place of [atom], read back as [name] reads [atom]: a module's name where [name] is
     * [atom]'s index name, else the atom [newName] names less what [name] writes ahead of [atom], as an attribute's `@`.
     * `null` where [atom] has no value.
     */
    private fun atomText(name: String?, atom: ElixirAtom, newName: String): String? {
        val value = quotedAtomValue(atom) ?: return null

        return if (name == org.elixir_lang.Module.indexName(value)) {
            moduleText(atom, newName)
        } else {
            atomLiteral(newName.removePrefix(name.orEmpty().removeSuffix(value)))
        }
    }

    /** [atom] as `inspect` writes it, quoted where it would write an alias or a bare word instead. */
    private fun atomLiteral(atom: String): String =
        InspectAtom.literal(atom).takeIf { it.startsWith(":") } ?: ":\"${InspectAtom.escape(atom)}\""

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
