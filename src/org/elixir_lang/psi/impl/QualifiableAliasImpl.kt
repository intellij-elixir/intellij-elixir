package org.elixir_lang.psi.impl

import com.intellij.psi.*
import com.intellij.psi.util.CachedValueProvider
import com.intellij.psi.util.CachedValuesManager
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.psi.util.isAncestor
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.Module.NO_VALUE
import org.elixir_lang.Module.nest
import org.elixir_lang.Module.partial
import org.elixir_lang.Module.split
import org.elixir_lang.beam.psi.Module as BeamModule
import org.elixir_lang.declaration.indexName
import org.elixir_lang.expander.LexicalAliases
import org.elixir_lang.psi.*
import org.elixir_lang.psi.call.Call
import org.elixir_lang.psi.call.SyntacticCall
import org.elixir_lang.psi.call.name.Module.KERNEL
import org.elixir_lang.psi.call.qualification.Qualified
import org.elixir_lang.psi.impl.call.CanonicallyNamedImpl
import org.elixir_lang.psi.impl.call.maybeModularNameToModulars
import org.elixir_lang.psi.operation.Normalized.operatorIndex
import org.elixir_lang.psi.operation.Operation
import org.elixir_lang.reference.Module
import org.elixir_lang.reference.resolver.Module as ModuleResolver
import org.jetbrains.annotations.Contract

@RequiresReadLock
fun QualifiableAlias.computeReference(): PsiPolyVariantReference? =
    if (declaresAName(this)) {
        null
    } else when (this.parent) {
        is QualifiableAlias ->
            // The outermost alias ending where this one ends represents the fully-qualified name.
            if (outermostEndingHere() === this) {
                // The range in the element though should only be the final to match the guidance in
                // `com.intellij.psi.PsiReference#getRangeInElement`, which appears necessary to make completion to
                // work
                Module(this)
            } else {
                // If the parent ends at the same offset, then the parent should supply the reference
                null
            }

        else -> if (namesNoDeclaredModule()) null else Module(this)
    }

/**
 * The outermost alias holding this one that ends where it ends, whose reference stands for the name to that end:
 * `Outer.In` in `Outer.In.Leaf` for `In`'s segment.
 */
fun QualifiableAlias.outermostEndingHere(): QualifiableAlias =
    generateSequence(this) { alias ->
        (alias.parent as? QualifiableAlias)?.takeIf { it.textRange.endOffset == alias.textRange.endOffset }
    }.last()

/**
 * The enclosing module declaration ([org.elixir_lang.psi.Module.isDeclaration]) whose declared name [name], an alias or an atom,
 * is (part of). Declaration names are anchored by `ModuleSymbolDeclarationProvider` and must not carry references -
 * an (even unresolving) reference over a declaration anchor shadows the declaration in the platform's
 * declaration-or-reference arbitration.
 */
@RequiresReadLock
internal fun declaringModuleCall(name: PsiElement): Call? {
    val moduleCall = generateSequence(name) { it.parent }
        .filterIsInstance<Call>()
        .firstOrNull { org.elixir_lang.psi.Module.isDeclaration(it) }
        ?: return null
    val firstPrimaryArgument = SyntacticCall.firstPrimaryArgument(moduleCall) ?: return null

    return moduleCall.takeIf { PsiTreeUtil.isAncestor(firstPrimaryArgument, name, false) }
}

/**
 * Whether [name] is, or is part of, the name a declaration gives: a module's in its declaration ([declaringModuleCall]),
 * or the `as:` value of an `alias` or `require`. It is that declaration's anchor, which a reference, even an unresolving
 * one, would shadow.
 */
@RequiresReadLock
internal fun declaresAName(name: PsiElement): Boolean = declaringModuleCall(name) != null || Alias.asValueOf(name) != null

fun QualifiableAlias.cachedReference(): PsiPolyVariantReference? =
    CachedValuesManager.getCachedValue(this) {
        CachedValueProvider.Result.create(computeReference(), this)
    }

@Contract(pure = true)
fun QualifiableAlias.isOutermostQualifiableAlias(): Boolean {
    val parent = parent
    var outermost = false

    /* prevents individual Aliases or tail qualified aliases of qualified chain from having reference separate
           reference from overall chain */
    if (parent !is QualifiableAlias) {
        val grandParent = parent.parent

        // prevents first Alias of a qualified chain from having a separate reference from overall chain
        if (grandParent !is QualifiableAlias) {
            outermost = true
        }
    }

    return outermost
}

/**
 * Whether this alias node names a module: the outermost node of its chain, and neither a name a declaration gives
 * ([declaresAName]) nor a name no one module declares.
 */
@RequiresReadLock
fun QualifiableAlias.namesAModule(): Boolean =
    isOutermostQualifiableAlias() && !declaresAName(this) && !namesNoDeclaredModule()

/**
 * Whether the compiler requires the module this alias node names to exist: it [namesAModule], and it is not the `Foo`
 * of `alias Foo.{A}`, which is only the prefix of the members' names.
 */
@RequiresReadLock
fun QualifiableAlias.moduleMustExist(): Boolean = namesAModule() && qualifiedMultipleAliases() == null

/** The `Foo.{A, B}` whose `Foo` this element is, as written. */
internal fun PsiElement.qualifiedMultipleAliases(): QualifiedMultipleAliases? =
    (PsiTreeUtil.skipParentsOfType(this, ElixirAccessExpression::class.java) as? QualifiedMultipleAliases)
        ?.takeIf { it.qualifier() === this }

/** The `Foo.{A, B}` whose braces this element is written in, past access expressions. */
internal fun PsiElement.enclosingMultipleAliases(): QualifiedMultipleAliases? =
    PsiTreeUtil.skipParentsOfType(this, ElixirAccessExpression::class.java)
        ?.takeIf { it is ElixirMultipleAliases }
        ?.let { PsiTreeUtil.skipParentsOfType(it, ElixirAccessExpression::class.java, ElixirMultipleAliases::class.java) }
        as? QualifiedMultipleAliases

/**
 * Whether the whole name of this alias is one no module declares, read as the compiler does: a leading `Elixir.` is
 * absolute, so `Elixir.BitString` is `BitString`, while the `BitString` of `alias Foo.{BitString}` is `Foo.BitString`.
 * A call that qualifies the name has no name here, so such an alias is never undeclared. A name written so is still
 * the module the aliases in scope bind it to, as [LexicalAliases] reads them, where they bind it.
 *
 * - `Elixir` is only the implicit shared namespace of all aliases.
 * - `BitString` is the pseudo-module for bitstrings (`<<...>>`) of `defimpl ..., for: BitString`.
 */
@RequiresReadLock
private fun QualifiableAlias.namesNoDeclaredModule(): Boolean =
    partial(QualifiableAliasImpl.fullyQualifiedName(this) { NO_VALUE }) in UNDECLARED_MODULE_NAMES &&
        LexicalAliases.named(this)?.module?.let { partial(it) in UNDECLARED_MODULE_NAMES } ?: true

private val UNDECLARED_MODULE_NAMES = setOf("Elixir", "BitString")

/** A member of `Foo.{A, B}`: the [qualifier] `Foo` as written, and the member's own [name] under it. */
class MultipleAliasesMember(val qualifier: PsiElement, val name: String)

/**
 * The qualifier and the own name of this alias as a member of `Foo.{A, B}`, or `null` where it is no member or a call
 * qualifies its name.
 */
@RequiresReadLock
fun QualifiableAlias.multipleAliasesMember(): MultipleAliasesMember? {
    val qualifier =
        enclosingMultipleAliases()?.qualifier() ?: return null
    val name = QualifiableAliasImpl.selfQualifiedName(this) { NO_VALUE }

    return name.takeUnless { NO_VALUE in split(it) }?.let { MultipleAliasesMember(qualifier, it) }
}

/**
 * What this alias's module name is written under: the qualifier `Foo` of `Foo.{A}` for its member `A` (and for `A.B`),
 * the `Outer` of `Outer.Inner`; `null` where the name is not written under one.
 */
@RequiresReadLock
fun QualifiableAlias.nameQualifier(): PsiElement? =
    multipleAliasesMember()?.qualifier ?: (this as? QualifiedAlias)?.qualifier()

/**
 * The modulars this alias names as written. A route made of it is read only where the alias itself is asked about, as
 * [referredModulars]: reading one expands the whole file, and this is asked in every file a search visits.
 */
fun QualifiableAlias.maybeModularNameToModulars(maxScope: PsiElement): Set<PsiNamedElement> =
    if (!recursiveKernelImport(maxScope)) {
        writtenReference()?.toModulars()
    } else {
        null
    } ?: emptySet()

/** The modulars this alias refers to: those of each module a Phoenix route made of it goes to, else those it names as written. */
fun QualifiableAlias.referredModulars(): Set<PsiNamedElement> = reference?.toModulars() ?: emptySet()

/** This alias's [cachedReference], resolved to the module it names as written. */
internal fun QualifiableAlias.writtenReference(): PsiPolyVariantReference? =
    CachedValuesManager.getCachedValue(this) {
        CachedValueProvider.Result.create(cachedReference()?.let { Module(this, ModuleResolver.Written) }, this)
    }

@Contract(pure = true)
private fun QualifiableAlias.recursiveKernelImport(maxScope: PsiElement): Boolean =
    maxScope is ElixirFile && maxScope.name == "kernel.ex" && name == KERNEL

private fun PsiReference.toModulars(): Set<PsiNamedElement> =
    when (this) {
        is PsiPolyVariantReference -> {
            multiResolve(false).flatMap { resolveResult ->
                resolveResult
                    .takeIf(ResolveResult::isValidResult)
                    ?.element
                    ?.let { resolved -> toModulars(resolved) }
                    ?: emptySet()
            }.toSet()
        }

        else -> {
            resolve()
                ?.let { resolved -> toModulars(resolved) }
                ?: emptySet()
        }
    }

private fun PsiReference.toModulars(resolved: PsiElement): Set<PsiNamedElement> =
    when {
        Modular.`is`(resolved) -> setOfNotNull(resolved as? PsiNamedElement)
        // resolved to self, but not a modular, so stop looking
        resolved.isEquivalentTo(element) -> emptySet()
        else -> resolved.reference?.toModulars() ?: emptySet()
    }

object QualifiableAliasImpl {
    /**
     * The name of [qualifiableAlias] with the qualifiers around it, each call qualifier named by [nameOfCall]: by default
     * [callQualifierName], with a placeholder segment where it names no one module.
     */
    @Contract(pure = true)
    @JvmStatic
    @JvmOverloads
    fun fullyQualifiedName(
        qualifiableAlias: QualifiableAlias,
        nameOfCall: (Call) -> String = { callQualifierName(it) ?: "?" }
    ): String =
        prependQualifiers(
            qualifiableAlias.parent,
            qualifiableAlias,
            selfQualifiedName(qualifiableAlias, nameOfCall),
            nameOfCall
        )

    /**
     * The name of [qualifiableAlias] with each call qualifier, such as `__MODULE__` in `__MODULE__.Endpoint`, named by
     * [nameOfCall].
     *
     * [com.intellij.psi.PsiNamedElement.getName] of a [QualifiedAlias] whose qualifier is a call is its text, which
     * matches nothing in the module name index.
     */
    internal fun selfQualifiedName(qualifiableAlias: QualifiableAlias, nameOfCall: (Call) -> String): String {
        if (qualifiableAlias !is QualifiedAlias) {
            return qualifiableAlias.name ?: "?"
        }

        val children = qualifiableAlias.children
        val operatorIndex = operatorIndex(children)
        val qualifier = org.elixir_lang.psi.operation.infix.Normalized.leftOperand(children, operatorIndex)
        val relativeName = org.elixir_lang.psi.operation.infix.Normalized.rightOperand(children, operatorIndex)
            ?.let { it as? PsiNamedElement }
            ?.name

        return if (qualifier != null && relativeName != null) {
            under(qualifierName(qualifier, nameOfCall), relativeName)
        } else {
            qualifiableAlias.name ?: "?"
        }
    }

    /** The module name contributed by [qualifier], the left operand of a qualified alias or qualified call. */
    private fun qualifierName(qualifier: PsiElement, nameOfCall: (Call) -> String): String =
        when (val strippedQualifier = qualifier.stripAccessExpression()) {
            is QualifiedAlias -> selfQualifiedName(strippedQualifier, nameOfCall)
            is QualifiableAlias -> strippedQualifier.name ?: "?"
            is Call -> nameOfCall(strippedQualifier)
            else -> "?"
        }

    /**
     * The module [call] names as a qualifier, null where it names no one module. `__MODULE__` is the module
     * [CanonicallyNamedImpl.enclosingModuleNames] gives: at the top level the empty segment, since Elixir drops `nil`,
     * and none in a `defimpl` for a list. Any other call is the module it resolves to, by its canonical names, so one
     * that resolves to a `defimpl` for a list names none either.
     */
    @RequiresReadLock
    fun callQualifierName(call: Call): String? =
        if (__MODULE__.`is`(call)) {
            when (val names = CanonicallyNamedImpl.enclosingModuleNames(SyntacticCall.of(call))) {
                null -> ""
                else -> names.singleOrNull()
            }
        } else {
            call.maybeModularNameToModulars()
                .flatMapTo(mutableSetOf()) { modular ->
                    when (modular) {
                        is Call -> SyntacticCall.of(modular).canonicalNameSet()
                        is BeamModule -> setOfNotNull(indexName(modular))
                        else -> setOfNotNull(modular.name)
                    }
                }
                .singleOrNull()
        }

    /** [relative] under [qualifier], or alone under the empty segment a top-level `__MODULE__` gives. */
    private fun under(qualifier: String, relative: String): String =
        if (qualifier.isEmpty()) relative else nest(qualifier, relative)

    private fun prependQualifiers(
        ancestor: PsiElement,
        previousAncestor: PsiElement,
        accumulator: String,
        nameOfCall: (Call) -> String
    ): String =
        when (ancestor) {
            // being inside arguments to a call end qualifiers
            is Arguments,
                // Typing a qualified call before the function name is written
                // `Alias.(arg1)` when the full line is `Alias.f(arg1)
            is DotCall<*>,
                // function call with no parentheses like `raise ArgumentError, ...`
            is ElixirUnqualifiedNoParenthesesManyArgumentsCall,
            is Operation,
            is QuotableKeywordPair,
                // containers
            is ElixirAssociationsBase, is ElixirContainerAssociationOperation, is ElixirList, is ElixirStructOperation, is ElixirTuple,
            is ElixirEexTag,
                // Top of file
            is ElixirFile,
                // Top of expression inside of interpolation
            is ElixirInterpolation,
                // Typing an alias on a new line in the body of function
            is ElixirStabBody,
                // https://github.com/intellij-elixir/intellij-elixir/issues/2839
                //
                // params do
                //   requires :keys, type: List[String], default: []
                // end
                // `List[String]` in above or bracket like `Alias.function[key]`
            is BracketOperation,
                // like `[String]` in above
            is ElixirBracketArguments -> accumulator

            is ElixirAccessExpression, is ElixirMultipleAliases ->
                prependQualifiers(ancestor.parent, ancestor, accumulator, nameOfCall)

            is QualifiedAlias, is Qualified, is QualifiedMultipleAliases -> {
                val children = ancestor.children
                val operatorIndex = operatorIndex(children)
                val qualifier = org.elixir_lang.psi.operation.infix.Normalized.leftOperand(children, operatorIndex)

                if (qualifier != null) {
                    if (qualifier.isAncestor(previousAncestor)) {
                        // ancestor was qualifier, so it is only the qualifier's name
                        accumulator
                    } else {
                        under(qualifierName(qualifier, nameOfCall), accumulator)
                    }
                } else {
                    // A qualified alias still missing its qualifier while being typed
                    "?.${accumulator}"
                }
            }

            // Any other container ends qualification, as every container named above does
            else -> accumulator
        }
}
