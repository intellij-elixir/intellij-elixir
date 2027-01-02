package org.elixir_lang.psi.stub;

import com.intellij.psi.stubs.IStubElementType;
import com.intellij.psi.stubs.StubElement;
import org.elixir_lang.psi.Definition;
import org.elixir_lang.psi.ElixirUnmatchedAtUnqualifiedNoParenthesesCall;
import org.elixir_lang.psi.stub.call.Deserialized;
import org.elixir_lang.psi.stub.call.Stub;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Set;

public class UnmatchedAtUnqualifiedNoParenthesesCall extends Stub<ElixirUnmatchedAtUnqualifiedNoParenthesesCall> {
    public UnmatchedAtUnqualifiedNoParenthesesCall(StubElement parentStub,
                                                 IStubElementType elementType,
                                                 Deserialized deserialized) {
        super(parentStub, elementType, deserialized);
    }

    public UnmatchedAtUnqualifiedNoParenthesesCall(
            StubElement parent,
            @NotNull IStubElementType elementType,
            @Nullable String resolvedModuleName,
            @Nullable String resolvedFunctionName,
            int resolvedFinalArity,
            boolean hasDoBlockOrKeyword,
            boolean isWrittenHead,
            @NotNull String settledProtocol,
            @NotNull String name,
            @NotNull Set<String> canonicalNameSet,
            @Nullable Definition definition,
            @Nullable String implementedProtocolName,
            @NotNull Set<String> injectorTargets
    ) {
        super(
                parent,
                elementType,
                resolvedModuleName,
                resolvedFunctionName,
                resolvedFinalArity,
                hasDoBlockOrKeyword,
                isWrittenHead,
                settledProtocol,
                name,
                canonicalNameSet,
                definition,
                implementedProtocolName,
                injectorTargets
        );
    }
}
