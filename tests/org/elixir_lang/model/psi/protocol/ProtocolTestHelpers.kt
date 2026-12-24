package org.elixir_lang.model.psi.protocol

import com.intellij.codeInsight.daemon.LineMarkerInfo
import com.intellij.codeInsight.daemon.LineMarkerProvider
import com.intellij.codeInsight.daemon.RelatedItemLineMarkerInfo
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.project.Project
import com.intellij.psi.PsiDocumentManager
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.util.PsiTreeUtil
import org.elixir_lang.code_insight.lineAt
import org.elixir_lang.code_insight.location

internal fun PsiElement.location(): String = lineAt(containingFile, textOffset).location

/** The line the caret is on in [this]'s selected editor, as `file:line`. */
internal fun Project.caretLocation(): String =
    FileEditorManager.getInstance(this).selectedTextEditor!!.let { editor ->
        lineAt(PsiDocumentManager.getInstance(this).getPsiFile(editor.document)!!, editor.caretModel.offset).location
    }

/** The elements [info], a gutter icon's, leads to. */
internal fun markerTargets(info: LineMarkerInfo<*>?): List<PsiElement> =
    (info as? RelatedItemLineMarkerInfo<*>)?.createGotoRelatedItems()?.mapNotNull { it.element }.orEmpty()

/** The elements [provider]'s gutter icons on [file]'s leaves, those [leaf] accepts, lead to. */
internal fun gutterTargets(file: PsiFile, provider: LineMarkerProvider, leaf: (PsiElement) -> Boolean = { true }): List<PsiElement> =
    PsiTreeUtil.collectElements(file) { it.firstChild == null && leaf(it) }.flatMap { markerTargets(provider.getLineMarkerInfo(it)) }

/** `X.P`, a protocol nested in `X`. */
internal const val ALIASED_PROTOCOL = "defmodule X do\n  defprotocol P do\n    def p(x)\n  end\nend\n"

/** `Y`'s `defimpl P` under `alias X.P`. */
internal const val ALIASED_IMPLEMENTATION = "defmodule Y do\n  alias X.P\n\n  defimpl P, for: Map do\n    def p(_), do: 1\n  end\nend\n"

/** A top-level protocol `P`. */
internal const val TOP_LEVEL_PROTOCOL = "defprotocol P do\n  def p(x)\nend\n"

/** `Outer.P` and, beside it, `defimpl P`. */
internal const val NESTED_PROTOCOL_AND_IMPLEMENTATION =
    "defmodule Outer do\n  defprotocol P do\n    def p(x)\n  end\n\n  defimpl P, for: Map do\n    def p(_), do: 1\n  end\nend\n"

/** `P.foo/1`, implemented for `List` by a head whose defaults leave one argument, and clauses that take two. */
internal const val CLAUSE_BEHIND_A_DEFAULTS_HEAD =
    "defprotocol P do\n  def foo(t)\nend\n\n" +
        "defimpl P, for: List do\n  def foo(t, n \\\\ 0)\n  def foo([], n), do: n\n" +
        "  def foo([_ | t], n), do: foo(t, n + 1)\nend\n"

/** A protocol `Str.Chars`. */
internal const val STR_CHARS_PROTOCOL = "defprotocol Str.Chars do\n  def to_s(x)\nend\n"

/** `Z`'s `defimpl SC` under `alias Str.Chars, as: SC`. */
internal const val SC_IMPLEMENTATION =
    "defmodule Z do\n  alias Str.Chars, as: SC\n\n  defimpl SC, for: Atom do\n    def to_s(_), do: \"\"\n  end\nend\n"
