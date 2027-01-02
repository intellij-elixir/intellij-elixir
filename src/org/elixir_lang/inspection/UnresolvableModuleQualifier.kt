package org.elixir_lang.inspection

import com.intellij.codeInspection.LocalInspectionTool
import com.intellij.codeInspection.LocalInspectionToolSession
import com.intellij.codeInspection.LocalQuickFix
import com.intellij.codeInspection.ProblemHighlightType
import com.intellij.codeInspection.ProblemsHolder
import com.intellij.openapi.roots.ProjectRootManager
import com.intellij.psi.PsiElementVisitor
import org.elixir_lang.annotator.Injection
import org.elixir_lang.declaration.Feature
import org.elixir_lang.declaration.QualifiedModule
import org.elixir_lang.declaration.sourceFor
import org.elixir_lang.mix.UndeclaredSibling
import org.elixir_lang.psi.*
import org.elixir_lang.psi.call.qualification.Qualified

class UnresolvableModuleQualifier : LocalInspectionTool() {
    override fun buildVisitor(
        holder: ProblemsHolder,
        isOnTheFly: Boolean,
        session: LocalInspectionToolSession
    ): PsiElementVisitor {
        // Only inspect files under Source or Test Source roots.  Files in unmarked
        // directories (e.g. config/, priv/) are not indexed as source and their module
        // resolution scope is narrower -- flagging errors there produces false positives.
        val virtualFile = holder.file.virtualFile
        if (virtualFile == null ||
            !ProjectRootManager.getInstance(holder.project).fileIndex.isInSourceContent(virtualFile)
        ) {
            return PsiElementVisitor.EMPTY_VISITOR
        }

        if (Injection.of(holder.file) == Injection.UNCOMPILED) return PsiElementVisitor.EMPTY_VISITOR

        val source = sourceFor(Feature.REFERENCES_INSPECTION)

        return object : ElixirVisitor() {
            override fun visitMatchedQualifiedNoArgumentsCall(o: ElixirMatchedQualifiedNoArgumentsCall) =
                checkQualifier(o)

            override fun visitUnmatchedQualifiedNoArgumentsCall(o: ElixirUnmatchedQualifiedNoArgumentsCall) =
                checkQualifier(o)

            override fun visitMatchedQualifiedNoParenthesesCall(o: ElixirMatchedQualifiedNoParenthesesCall) =
                checkQualifier(o)

            override fun visitUnmatchedQualifiedNoParenthesesCall(o: ElixirUnmatchedQualifiedNoParenthesesCall) =
                checkQualifier(o)

            override fun visitMatchedQualifiedParenthesesCall(o: ElixirMatchedQualifiedParenthesesCall) =
                checkQualifier(o)

            override fun visitUnmatchedQualifiedParenthesesCall(o: ElixirUnmatchedQualifiedParenthesesCall) =
                checkQualifier(o)

            private fun checkQualifier(qualified: Qualified) {
                if (Unquote.isQualified(qualified) && QuoteMacro.encloses(qualified)) {
                    return
                }

                val qualifier = qualified.qualifier() as? QualifiableAlias ?: return

                when (val module = source.qualifiedModule(qualified)) {
                    is QualifiedModule.Absent -> {
                        val sibling = UndeclaredSibling.of(qualifier, module)
                        val why = sibling?.let { "unavailable because ${it.reason}" } ?: "not defined or aliased in this scope"

                        holder.registerProblem(
                            qualifier,
                            "Module '${qualifier.text}' is $why",
                            ProblemHighlightType.ERROR,
                            *LocalQuickFix.notNullElements(sibling?.fix()),
                        )
                    }
                    is QualifiedModule.Held, QualifiedModule.Unknown -> Unit
                }
            }
        }
    }
}
