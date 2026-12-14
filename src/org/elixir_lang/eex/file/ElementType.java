package org.elixir_lang.eex.file;

import com.intellij.psi.tree.IStubFileElementType;
import org.elixir_lang.eex.File;
import org.elixir_lang.eex.Language;
import org.elixir_lang.eex.file.psi.Stub;
import org.elixir_lang.file.TemplateFileElementType;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

public class ElementType extends TemplateFileElementType<File, Stub> {
    public static final IStubFileElementType<Stub> INSTANCE = new ElementType();

    public ElementType() {
        super("EEX_FILE", Language.INSTANCE, File.class);
    }

    @NotNull
    @Override
    public String getExternalId() {
        return "elixir.embedded.FILE";
    }

    @NotNull
    @Override
    protected Stub newStub(@Nullable File file) {
        return new Stub(file);
    }
}
