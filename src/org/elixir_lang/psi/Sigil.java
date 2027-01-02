package org.elixir_lang.psi;

import com.intellij.model.psi.PsiExternalReferenceHost;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Created by kadie.enheduanna.inanna on 2/16/15.
 */
@SuppressWarnings("UnstableApiUsage")
public interface Sigil extends Parent, PsiExternalReferenceHost, Quotable {
    @Nullable
    Integer indentation();
    @NotNull
    String sigilDelimiter();
    @NotNull
    String sigilName();

    ElixirSigilModifiers getSigilModifiers();
}
