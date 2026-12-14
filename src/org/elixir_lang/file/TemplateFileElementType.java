package org.elixir_lang.file;

import com.intellij.lang.Language;
import com.intellij.psi.PsiFile;
import com.intellij.psi.StubBuilder;
import com.intellij.psi.stubs.DefaultStubBuilder;
import com.intellij.psi.stubs.PsiFileStubImpl;
import com.intellij.psi.stubs.StubElement;
import com.intellij.psi.stubs.StubInputStream;
import com.intellij.psi.stubs.StubOutputStream;
import com.intellij.psi.tree.IStubFileElementType;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * The file element type of an EEx or HEEx template, whose file stub carries no data.
 *
 * @param <F> the template language's file
 * @param <S> the stub of {@code F}
 */
public abstract class TemplateFileElementType<F extends PsiFile, S extends PsiFileStubImpl<F>>
        extends IStubFileElementType<S> {
    @NotNull
    private final Class<F> fileClass;

    protected TemplateFileElementType(@NotNull String debugName,
                                      @NotNull Language language,
                                      @NotNull Class<F> fileClass) {
        super(debugName, language);
        this.fileClass = fileClass;
    }

    @NotNull
    protected abstract S newStub(@Nullable F file);

    @Override
    public StubBuilder getBuilder() {
        return new DefaultStubBuilder() {
            @Override
            @NotNull
            protected StubElement<?> createStubForFile(@NotNull PsiFile psiFile) {
                StubElement<?> stubElement;

                if (fileClass.isInstance(psiFile)) {
                    stubElement = newStub(fileClass.cast(psiFile));
                } else {
                    stubElement = super.createStubForFile(psiFile);
                }

                return stubElement;
            }
        };
    }

    @Override
    public void serialize(@NotNull S stub, @NotNull StubOutputStream dataStream) {
    }

    @NotNull
    @Override
    public S deserialize(@NotNull StubInputStream dataStream, StubElement parentStub) {
        return newStub(null);
    }
}
