// This is a generated file. Not intended for manual editing.
package org.elixir_lang.psi;

import java.util.List;
import org.jetbrains.annotations.*;
import com.intellij.psi.PsiElement;
import com.ericsson.otp.erlang.OtpErlangObject;
import com.intellij.util.concurrency.annotations.RequiresReadLock;

public interface ElixirBlockItem extends Quotable {

  @NotNull
  ElixirBlockIdentifier getBlockIdentifier();

  @NotNull
  List<ElixirEexTag> getEexTagList();

  @NotNull
  List<ElixirEndOfExpression> getEndOfExpressionList();

  @Nullable
  ElixirStab getStab();

  @RequiresReadLock
  @NotNull OtpErlangObject quote();

}
