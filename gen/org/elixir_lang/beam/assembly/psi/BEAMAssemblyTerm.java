// This is a generated file. Not intended for manual editing.
package org.elixir_lang.beam.assembly.psi;

import java.util.List;
import org.jetbrains.annotations.*;
import com.intellij.psi.PsiElement;

public interface BEAMAssemblyTerm extends PsiElement {

  @Nullable
  BEAMAssemblyBitString getBitString();

  @Nullable
  BEAMAssemblyFunctionReference getFunctionReference();

  @Nullable
  BEAMAssemblyList getList();

  @Nullable
  BEAMAssemblyMap getMap();

  @Nullable
  BEAMAssemblyStruct getStruct();

  @Nullable
  BEAMAssemblyTuple getTuple();

  @Nullable
  BEAMAssemblyValues getValues();

}
