package org.elixir_lang.espec

import com.intellij.psi.PsiDirectory
import com.intellij.psi.PsiFile
import org.elixir_lang.file.containsFileWithSuffix
import org.elixir_lang.psi.ElixirFile

/** ESpec's convention for which files are specs. */
object Spec {
    private const val SUFFIX = "_spec.exs"

    fun isSpecFile(file: PsiFile): Boolean = file is ElixirFile && file.virtualFile?.name?.endsWith(SUFFIX) == true

    fun containsSpecFile(directory: PsiDirectory): Boolean = containsFileWithSuffix(directory, SUFFIX)
}
