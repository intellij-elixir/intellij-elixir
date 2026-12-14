package org.elixir_lang.heex.file;

import com.intellij.psi.tree.IStubFileElementType;
import org.elixir_lang.file.TemplateFileElementType;
import org.elixir_lang.heex.File;
import org.elixir_lang.heex.HeexLanguage;
import org.elixir_lang.heex.file.psi.Stub;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

public class ElementType extends TemplateFileElementType<File, Stub> {
    public static final IStubFileElementType<Stub> INSTANCE = new ElementType();

    public ElementType() {
        super("HEEX_FILE", HeexLanguage.INSTANCE, File.class);
    }

    @NotNull
    @Override
    public String getExternalId() {
        return "elixir.html_embedded.FILE";
    }

    @NotNull
    @Override
    protected Stub newStub(@Nullable File file) {
        return new Stub(file);
    }
}
