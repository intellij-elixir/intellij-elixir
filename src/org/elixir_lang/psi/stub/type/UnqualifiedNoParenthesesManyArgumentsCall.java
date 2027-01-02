package org.elixir_lang.psi.stub.type;

import com.intellij.openapi.util.text.StringUtil;
import com.intellij.psi.stubs.StubElement;
import com.intellij.psi.stubs.StubInputStream;
import org.elixir_lang.psi.CallDefinitionClause;
import org.elixir_lang.psi.ElixirUnqualifiedNoParenthesesManyArgumentsCall;
import org.elixir_lang.psi.Implementation;
import org.elixir_lang.psi.impl.ElixirUnqualifiedNoParenthesesManyArgumentsCallImpl;
import org.elixir_lang.psi.call.SyntacticCall;
import org.elixir_lang.psi.stub.call.Deserialized;
import org.elixir_lang.psi.stub.type.call.Stub;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.util.Set;

public class UnqualifiedNoParenthesesManyArgumentsCall extends Stub<org.elixir_lang.psi.stub.UnqualifiedNoParenthesesManyArgumentsCall, ElixirUnqualifiedNoParenthesesManyArgumentsCall> {
    /*
     * Constructors
     */

    public UnqualifiedNoParenthesesManyArgumentsCall(@NotNull String debugName) {
        super(debugName);
    }

    /*
     * Instance Methods
     */

    @Override
    public ElixirUnqualifiedNoParenthesesManyArgumentsCall createPsi(@NotNull org.elixir_lang.psi.stub.UnqualifiedNoParenthesesManyArgumentsCall stub) {
        return new ElixirUnqualifiedNoParenthesesManyArgumentsCallImpl(stub, this);
    }

    @Override
    public org.elixir_lang.psi.stub.UnqualifiedNoParenthesesManyArgumentsCall createStub(
            @NotNull SyntacticCall call,
            boolean nameable,
            @NotNull Set<String> injectorTargets,
            StubElement parentStub
    ) {
        return new org.elixir_lang.psi.stub.UnqualifiedNoParenthesesManyArgumentsCall(
                parentStub,
                this,
                call.resolvedModuleName(),
                call.functionName(),
                call.resolvedFinalArity(),
                call.hasDoBlockOrKeyword(),
                CallDefinitionClause.isWrittenHead(call),
                Implementation.settledProtocol(call),
                StringUtil.notNullize(call.name(), "?"),
                canonicalNameSet(call, nameable),
                call.implementedProtocolName(),
                injectorTargets
        );
    }

    @NotNull
    @Override
    public org.elixir_lang.psi.stub.UnqualifiedNoParenthesesManyArgumentsCall deserialize(
            @NotNull StubInputStream dataStream,
            @Nullable StubElement parentStub
    ) throws IOException {
        Deserialized deserialized = Deserialized.deserialize(dataStream);
        return new org.elixir_lang.psi.stub.UnqualifiedNoParenthesesManyArgumentsCall(parentStub, this, deserialized);
    }
}
