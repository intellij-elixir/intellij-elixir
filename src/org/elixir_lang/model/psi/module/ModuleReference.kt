package org.elixir_lang.model.psi.module

import com.intellij.model.Symbol
import com.intellij.model.psi.PsiSymbolReference
import com.intellij.openapi.util.TextRange
import com.intellij.psi.PsiElement
import com.intellij.psi.ResolveResult
import com.intellij.util.concurrency.ThreadingAssertions
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.beam.psi.Module as BeamModule
import org.elixir_lang.psi.Modular
import org.elixir_lang.psi.QualifiableAlias
import org.elixir_lang.psi.call.Call
import org.elixir_lang.psi.impl.ModuleName
import org.elixir_lang.reference.resolver.Module as ModuleResolver

/**
 * A module reference hosted on the outermost [QualifiableAlias] of a usage site, resolving [alias]
 * (the chain node this reference's range covers - the whole chain or one of its prefixes).
 */
@Suppress("UnstableApiUsage")
class ModuleReference(
    private val host: QualifiableAlias,
    private val alias: QualifiableAlias,
    private val rangeInElement: TextRange
) : PsiSymbolReference {
    override fun getElement(): PsiElement = host

    override fun getRangeInElement(): TextRange = rangeInElement

    @RequiresReadLock
    override fun resolveReference(): Collection<Symbol> =
        ModuleResolver.referredNames(alias).flatMap { resolve(alias, it) }.distinct()

    companion object {
        /** The modules [name] names as seen from [entrance], as an alias written there would resolve ([writtenName]). */
        @RequiresReadLock
        fun resolve(entrance: PsiElement, name: String): List<ModuleSymbol> = resolve(entrance, writtenName(name))

        /**
         * The module an alias spelled [name] in text names: one written `Elixir.`-rooted is the module it says, which no
         * `alias` in scope applies to.
         */
        fun writtenName(name: String): ModuleName {
            val rooted = org.elixir_lang.Module.inspectedAlias(name)

            return ModuleName(rooted ?: name, absolute = rooted != null)
        }

        /** The module [atom] is, as [org.elixir_lang.expander.LexicalAliases] names one, which no `alias` applies to. */
        fun moduleName(atom: String): ModuleName = ModuleName(org.elixir_lang.Module.indexName(atom), absolute = true)

        /** The modules [module] names as seen from [entrance]: the aliases in scope apply to it unless it is absolute. */
        @RequiresReadLock
        fun resolve(entrance: PsiElement, module: ModuleName): List<ModuleSymbol> {
            ThreadingAssertions.assertReadAccess()

            return declared(entrance, module).mapNotNull(::symbol).distinct()
        }

        /** The valid [declarations] of [module] as seen from [entrance]. */
        @RequiresReadLock
        fun declared(entrance: PsiElement, module: ModuleName): List<PsiElement> =
            declarations(entrance, module).filter(ResolveResult::isValidResult).mapNotNull(ResolveResult::getElement)

        /**
         * The modules [module] names as seen from [entrance], as declared in source or a `.beam`, ranked as
         * [ModuleResolver.resolvePreferred] ranks them. A `.beam` is decompiled only when a reader asks for its
         * [declaration].
         */
        @RequiresReadLock
        fun declarations(entrance: PsiElement, module: ModuleName): List<ResolveResult> =
            ModuleResolver.resolvePreferred(entrance, module, incompleteCode = false).filter { Modular.`is`(it.element) }

        /** The module [element], a module's declaration in source or its `.beam`, declares; `null` for any other element. */
        @RequiresReadLock
        fun symbol(element: PsiElement?): ModuleSymbol? = declaration(element)?.let(ModuleSymbol::fromModular)

        /** The call that declares [element], a module's declaration in source or its `.beam`; `null` for any other element. */
        @RequiresReadLock
        fun declaration(element: PsiElement?): Call? =
            // A module that exists only as compiled `.beam` resolves to the coarse stub element;
            // its navigationElement is the `defmodule` Call in the decompiled mirror
            // (same pattern as TypeReference/FunctionCallReference).
            when {
                element == null || !Modular.`is`(element) -> null
                element is BeamModule -> element.navigationElement as? Call
                else -> element as Call
            }
    }
}
