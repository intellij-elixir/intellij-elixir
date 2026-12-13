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

public class BEAMAssemblyTermImpl extends ASTWrapperPsiElement implements BEAMAssemblyTerm {

  public BEAMAssemblyTermImpl(@NotNull ASTNode node) {
    super(node);
  }

  public void accept(@NotNull BEAMAssemblyVisitor visitor) {
    visitor.visitTerm(this);
  }

  @Override
  public void accept(@NotNull PsiElementVisitor visitor) {
    if (visitor instanceof BEAMAssemblyVisitor) accept((BEAMAssemblyVisitor)visitor);
    else super.accept(visitor);
  }

  @Override
  @Nullable
  public BEAMAssemblyBitString getBitString() {
    return findChildByClass(BEAMAssemblyBitString.class);
  }

  @Override
  @Nullable
  public BEAMAssemblyFunctionReference getFunctionReference() {
    return findChildByClass(BEAMAssemblyFunctionReference.class);
  }

  @Override
  @Nullable
  public BEAMAssemblyList getList() {
    return findChildByClass(BEAMAssemblyList.class);
  }

  @Override
  @Nullable
  public BEAMAssemblyMap getMap() {
    return findChildByClass(BEAMAssemblyMap.class);
  }

  @Override
  @Nullable
  public BEAMAssemblyStruct getStruct() {
    return findChildByClass(BEAMAssemblyStruct.class);
  }

  @Override
  @Nullable
  public BEAMAssemblyTuple getTuple() {
    return findChildByClass(BEAMAssemblyTuple.class);
  }

  @Override
  @Nullable
  public BEAMAssemblyValues getValues() {
    return findChildByClass(BEAMAssemblyValues.class);
  }

}
