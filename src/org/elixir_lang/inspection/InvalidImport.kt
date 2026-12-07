package org.elixir_lang.inspection

import com.intellij.codeInspection.LocalInspectionTool
import com.intellij.codeInspection.ProblemsHolder
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiElementVisitor
import org.elixir_lang.annotator.Injection
import org.elixir_lang.code.InspectAtom
import org.elixir_lang.declaration.Feature
import org.elixir_lang.declaration.sourceFor
import org.elixir_lang.model.psi.FunctionArityKeywordPair
import org.elixir_lang.model.psi.FunctionArityKeywordPair.Host
import org.elixir_lang.psi.call.Call
import org.elixir_lang.psi.call.name.Function.IMPORT

/**
 * Each `import ... only:` key that names nothing the module lets the `import` import, reported as Elixir's
 * `invalid_import` at the first keyword pair written for it, or at the `import` where it has none, where the source
 * answers what the `import` did.
 */
// It reads the stub indexes, through the source.
@Suppress("CanBeDumbAware")
internal class InvalidImport : LocalInspectionTool() {
    override fun buildVisitor(holder: ProblemsHolder, isOnTheFly: Boolean): PsiElementVisitor {
        if (Injection.of(holder.file) == Injection.UNCOMPILED) return PsiElementVisitor.EMPTY_VISITOR

        val source = sourceFor(Feature.IMPORT_INSPECTION)

        return object : PsiElementVisitor() {
            override fun visitElement(element: PsiElement) {
                if (element !is Call || element.functionName() != IMPORT) return

                val invalid = source.invalidImports(element)?.ifEmpty { null } ?: return
                val keys = FunctionArityKeywordPair.occurrencesIn(element).filter { it.host == Host.IMPORT_ONLY }

                for ((module, nameArity) in invalid) {
                    val key = keys.firstOrNull { it.name == nameArity.name && it.arity == nameArity.arity }

                    holder.registerProblem(
                        key?.pair ?: element,
                        "cannot import ${InspectAtom.literal(module)}.${nameArity.name}/${nameArity.arity} because it is undefined or private",
                    )
                }
            }
        }
    }
}
