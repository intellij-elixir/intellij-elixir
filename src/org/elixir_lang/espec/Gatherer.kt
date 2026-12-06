package org.elixir_lang.espec

import com.intellij.psi.PsiDirectory
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiFileSystemItem
import com.intellij.psi.search.PsiElementProcessor
import org.elixir_lang.run.ContextPath

class Gatherer(val workingDirectory: String?) : PsiElementProcessor<PsiFileSystemItem> {
    val relativePaths = mutableListOf<String>()

    override fun execute(element: PsiFileSystemItem): Boolean {
        when (element) {
            is PsiDirectory -> element.processChildren(this)
            is PsiFile -> {
                if (Spec.isSpecFile(element)) {
                    relativePaths.add(ContextPath.relative(element.virtualFile.path, workingDirectory))
                }
            }
        }

        return true
    }
}
