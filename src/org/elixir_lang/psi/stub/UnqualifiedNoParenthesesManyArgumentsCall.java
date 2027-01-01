package org.elixir_lang.psi.stub;

import com.intellij.psi.stubs.IStubElementType;
import com.intellij.psi.stubs.StubElement;
import org.elixir_lang.psi.ElixirUnqualifiedNoParenthesesManyArgumentsCall;
import org.elixir_lang.psi.stub.call.Deserialized;
import org.elixir_lang.psi.stub.call.Stub;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Set;

public class UnqualifiedNoParenthesesManyArgumentsCall extends Stub<ElixirUnqualifiedNoParenthesesManyArgumentsCall> {
    public UnqualifiedNoParenthesesManyArgumentsCall(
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
                implementedProtocolName,
                injectorTargets
        );
    }

    public UnqualifiedNoParenthesesManyArgumentsCall(
            StubElement parent,
            @NotNull IStubElementType elementType,
            @NotNull Deserialized deserialized) {
        super(parent, elementType, deserialized);
    }
}
