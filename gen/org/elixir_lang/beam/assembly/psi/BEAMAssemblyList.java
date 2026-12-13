// This is a generated file. Not intended for manual editing.
package org.elixir_lang.beam.assembly.psi;

import java.util.List;
import org.jetbrains.annotations.*;
import com.intellij.psi.PsiElement;

public interface BEAMAssemblyList extends PsiElement {

  @Nullable
  BEAMAssemblyLastTail getLastTail();

  @NotNull
  List<BEAMAssemblyTerm> getTermList();

}
