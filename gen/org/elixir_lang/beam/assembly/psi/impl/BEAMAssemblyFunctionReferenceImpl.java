// This is a generated file. Not intended for manual editing.
package org.elixir_lang.beam.assembly.psi.impl;

import java.util.List;
import org.jetbrains.annotations.*;
import com.intellij.lang.ASTNode;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiElementVisitor;
import com.intellij.psi.util.PsiTreeUtil;
import static org.elixir_lang.beam.assembly.psi.Types.*;
import com.intellij.extapi.psi.ASTWrapperPsiElement;
import org.elixir_lang.beam.assembly.psi.*;

public class BEAMAssemblyFunctionReferenceImpl extends ASTWrapperPsiElement implements BEAMAssemblyFunctionReference {

  public BEAMAssemblyFunctionReferenceImpl(@NotNull ASTNode node) {
    super(node);
  }

  public void accept(@NotNull BEAMAssemblyVisitor visitor) {
    visitor.visitFunctionReference(this);
  }

  @Override
  public void accept(@NotNull PsiElementVisitor visitor) {
    if (visitor instanceof BEAMAssemblyVisitor) accept((BEAMAssemblyVisitor)visitor);
    else super.accept(visitor);
  }

  @Override
  @NotNull
  public BEAMAssemblyQualifier getQualifier() {
    return findNotNullChildByClass(BEAMAssemblyQualifier.class);
  }

  @Override
  @NotNull
  public BEAMAssemblyRelative getRelative() {
    return findNotNullChildByClass(BEAMAssemblyRelative.class);
  }

}
