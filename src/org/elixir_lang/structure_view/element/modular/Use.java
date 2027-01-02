package org.elixir_lang.structure_view.element.modular;

import com.intellij.navigation.ItemPresentation;
import org.jetbrains.annotations.NotNull;

public record Use(@NotNull org.elixir_lang.structure_view.element.Use use) implements Modular {
    @NotNull
    @Override
    public ItemPresentation getPresentation() {
        return new org.elixir_lang.navigation.item_presentation.modular.Use(use);
    }
}
