package org.elixir_lang.psi.stub.type;

import com.intellij.psi.PsiFile;
import com.intellij.psi.StubBuilder;
import com.intellij.psi.stubs.DefaultStubBuilder;
import com.intellij.psi.stubs.StubElement;
import com.intellij.psi.stubs.StubInputStream;
import com.intellij.psi.stubs.StubOutputStream;
import com.intellij.psi.tree.IStubFileElementType;
import org.elixir_lang.ElixirLanguage;
import org.elixir_lang.lowering.AtomName;
import org.elixir_lang.psi.ElixirFile;
import org.jetbrains.annotations.NotNull;

import java.io.IOException;

public class File extends IStubFileElementType<org.elixir_lang.psi.stub.File> {
    /**
     * Bump whenever the parse tree can change shape or a stub can store a different value, so stubs built by an
     * earlier version are rebuilt. Parsing is version-aware, so that includes changes to how the language level is
     * resolved and not only changes to the grammar. {@link #getStubVersion()} also incorporates
     * {@link AtomName#VERSION}, because stored stub values such as {@code canonicalNameSet} and
     * {@code injectorTargets} depend on {@link AtomName}.
     */
    public static final int VERSION = 32;
    public static final IStubFileElementType<org.elixir_lang.psi.stub.File> INSTANCE = new File();

    public File() {
        super("ELIXIR_FILE", ElixirLanguage.INSTANCE);
    }

    @Override
    public StubBuilder getBuilder() {
        return new DefaultStubBuilder() {
            @NotNull
            @Override
            protected StubElement<?> createStubForFile(@NotNull PsiFile file) {
                if (file instanceof ElixirFile) {
                    return new org.elixir_lang.psi.stub.File((ElixirFile) file);
                }
                return super.createStubForFile(file);
            }
        };
    }

    @Override
    public int getStubVersion() {
        return VERSION * 1000 + AtomName.VERSION;
    }

    @Override
    public void serialize(@NotNull org.elixir_lang.psi.stub.File stub, @NotNull StubOutputStream dataStream) throws IOException {
    }

    @NotNull
    @Override
    public org.elixir_lang.psi.stub.File deserialize(@NotNull StubInputStream dataStream, StubElement parentStub) throws IOException {
        return new org.elixir_lang.psi.stub.File(null);
    }

    @NotNull
    @Override
    public String getExternalId() {
        return "elixir.FILE";
    }
}
