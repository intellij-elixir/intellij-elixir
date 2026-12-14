package org.elixir_lang.heex.file;

import com.intellij.psi.PsiFile;
import com.intellij.psi.StubBuilder;
import com.intellij.psi.stubs.DefaultStubBuilder;
import com.intellij.psi.stubs.StubElement;
import com.intellij.psi.stubs.StubInputStream;
import com.intellij.psi.stubs.StubOutputStream;
import com.intellij.psi.tree.IStubFileElementType;
import org.elixir_lang.heex.File;
import org.elixir_lang.heex.HeexLanguage;
import org.elixir_lang.heex.file.psi.Stub;
import org.jetbrains.annotations.NotNull;

import java.io.IOException;

public class ElementType extends IStubFileElementType<Stub> {
    public static final IStubFileElementType<Stub> INSTANCE = new ElementType();

    public ElementType() {
        super("HEEX_FILE", HeexLanguage.INSTANCE);
    }

    @Override
    public StubBuilder getBuilder() {
        return new DefaultStubBuilder() {
            @Override
            @NotNull
            protected StubElement<?> createStubForFile(@NotNull PsiFile psiFile) {
                StubElement<?> stubElement;

                if (psiFile instanceof File) {
                    stubElement = new Stub((File) psiFile);
                } else {
                    stubElement = super.createStubForFile(psiFile);
                }

                return stubElement;
            }
        };
    }

    @NotNull
    @Override
    public String getExternalId() {
        return "elixir.html_embedded.FILE";
    }

    @Override
    public void serialize(@NotNull Stub stub, @NotNull StubOutputStream dataStream) {
    }

    @NotNull
    @Override
    public Stub deserialize(@NotNull StubInputStream dataStream, StubElement parentStub) throws IOException {
        return new Stub(null);
    }

}
