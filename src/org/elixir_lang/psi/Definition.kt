package org.elixir_lang.psi

import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.psi.call.Call
import org.elixir_lang.psi.call.SyntacticCall
import org.elixir_lang.psi.call.name.Function.*
import org.elixir_lang.psi.call.name.Module.KERNEL
import org.elixir_lang.psi.call.name.Module.MODULE

enum class Definition(val type: Type) {
    IMPLEMENTATION(Type.MODULAR),
    MODULE(Type.MODULAR),
    MODULE_ATTRIBUTE(Type.CALLABLE),
    PROTOCOL(Type.MODULAR),
    PUBLIC_FUNCTION(Type.CALLABLE),
    PRIVATE_FUNCTION(Type.CALLABLE),
    PUBLIC_GUARD(Type.CALLABLE),
    PRIVATE_GUARD(Type.CALLABLE),
    PUBLIC_MACRO(Type.CALLABLE),
    PRIVATE_MACRO(Type.CALLABLE),
    VARIABLE(Type.CALLABLE);

    enum class Type {
        CALLABLE,
        MODULAR
    }
}

/**
 * What kind of definition is defined by the [call]
 */
@RequiresReadLock
fun definition(call: Call): Definition? = definition(SyntacticCall.of(call))

@RequiresReadLock
fun definition(call: SyntacticCall): Definition? {
    val module = call.resolvedModuleName() ?: return null
    val name = call.functionName() ?: return null
    val arity = call.resolvedFinalArity()

    return definition(module, name, arity, call.hasDoBlockOrKeyword())
        ?.takeUnless { it.type == Definition.Type.MODULAR && !Module.isDefiningClause(call) }
        ?.takeIf { call.confirms(module, name, arity) }
}

/**
 * What an `@` [call] declares: a module attribute, except for a callback or spec, whose name is a function's
 * and sets no attribute of that name.
 */
@RequiresReadLock
fun moduleAttributeDefinition(call: SyntacticCall): Definition? =
    Definition.MODULE_ATTRIBUTE.takeUnless {
        call.moduleAttributeName()?.removePrefix("@")
            ?.let { ModuleAttribute.isCallbackName(it) || ModuleAttribute.isSpecificationName(it) } == true
    }

/**
 * What an unqualified no-arguments [call] declares: a variable in quoted code, else nothing.
 */
@RequiresReadLock
fun variableDefinition(call: SyntacticCall): Definition? =
    Definition.VARIABLE.takeIf { Variable.isDeclaration(call) && QuoteMacro.encloses(call) }

fun definition(resolvedModuleName: String?, functionName: String?, resolvedFinalArity: Int, hasDoBlockOrKeyword: Boolean) =
        when (resolvedModuleName) {
            KERNEL -> when (resolvedFinalArity) {
                3 if hasDoBlockOrKeyword -> {
                    when (functionName) {
                        DEFIMPL -> Definition.IMPLEMENTATION
                        else -> null
                    }
                }
                2 if hasDoBlockOrKeyword -> {
                    when (functionName) {
                        DEF -> Definition.PUBLIC_FUNCTION
                        DEFP -> Definition.PRIVATE_FUNCTION
                        DEFMACRO -> Definition.PUBLIC_MACRO
                        DEFMACROP -> Definition.PRIVATE_MACRO
                        DEFMODULE -> Definition.MODULE
                        DEFIMPL -> Definition.IMPLEMENTATION
                        DEFPROTOCOL -> Definition.PROTOCOL
                        else -> null
                    }
                }
                1 -> {
                    when (functionName) {
                        DEF -> Definition.PUBLIC_FUNCTION
                        DEFP -> Definition.PRIVATE_FUNCTION
                        DEFGUARD -> Definition.PUBLIC_GUARD
                        DEFGUARDP -> Definition.PRIVATE_GUARD
                        DEFMACRO -> Definition.PUBLIC_MACRO
                        DEFMACROP -> Definition.PRIVATE_MACRO
                        else -> null
                    }
                }
                else -> {
                    null
                }
            }
            MODULE -> if (resolvedFinalArity == 3 && !hasDoBlockOrKeyword &&
                    (functionName == "put_attribute" || functionName == "register_attribute")) {
                Definition.MODULE_ATTRIBUTE
            } else {
                null
            }
            else -> null
        }
