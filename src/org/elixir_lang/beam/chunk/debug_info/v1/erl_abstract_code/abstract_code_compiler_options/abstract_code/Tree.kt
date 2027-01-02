package org.elixir_lang.beam.chunk.debug_info.v1.erl_abstract_code.abstract_code_compiler_options.abstract_code

import org.elixir_lang.beam.chunk.debug_info.v1.erl_abstract_code.AbstractCodeCompileOptions
import org.elixir_lang.beam.chunk.debug_info.v1.erl_abstract_code.abstract_code_compiler_options.abstract_code.attribute.Callback
import org.elixir_lang.beam.chunk.debug_info.v1.erl_abstract_code.abstract_code_compiler_options.abstract_code.attribute.Spec
import org.elixir_lang.beam.chunk.debug_info.v1.erl_abstract_code.abstract_code_compiler_options.abstract_code.attribute.Type
import org.elixir_lang.beam.chunk.debug_info.v1.erl_abstract_code.abstract_code_compiler_options.abstract_code.function.Clause
import javax.swing.JTree
import javax.swing.tree.TreeModel
import javax.swing.tree.TreeSelectionModel.SINGLE_TREE_SELECTION

class Tree(model: TreeModel): JTree(model) {
    init {
        selectionModel.selectionMode = SINGLE_TREE_SELECTION
    }

    override fun convertValueToText(
            value: Any?,
            selected: Boolean,
            expanded: Boolean,
            leaf: Boolean,
            row: Int,
            hasFocus: Boolean
    ): String =
        when (value) {
            is AbstractCodeCompileOptions -> value.inspectedModule ?: "?"
            is Attributes -> "Attributes"
            is Callback -> value.specification
                ?.let { "@${it.attributeName} ${it.nameArity.name}/${it.nameArity.arity}" }
                ?: "@callback ?"
            is Clause -> value.head
            is Function -> "${value.name}/${value.arity}"
            is Functions -> "Functions"
            is Spec -> value.nameArity?.let { (name, arity) -> "@spec $name/$arity" } ?: "@spec ?"
            is Type -> "@${value.elixirAttributeName} ${value.name}"
            else -> super.convertValueToText(value, selected, expanded, leaf, row, hasFocus)
        }
}
