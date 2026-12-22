// This is a generated file. Not intended for manual editing.
package org.elixir_lang.psi;

import java.util.List;
import org.jetbrains.annotations.*;
import com.intellij.psi.PsiElement;
import com.intellij.model.psi.PsiExternalReferenceHost;
import com.ericsson.otp.erlang.OtpErlangObject;
import com.intellij.util.concurrency.annotations.RequiresReadLock;

public interface ElixirVariable extends NamedElement, Quotable, PsiExternalReferenceHost {

  @RequiresReadLock
  @Nullable String getName();

  @NotNull PsiElement getNameIdentifier();

  @RequiresReadLock
  @NotNull OtpErlangObject quote();

  @NotNull PsiElement setName(@NotNull String newName);

}
