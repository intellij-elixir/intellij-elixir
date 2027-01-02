package org.elixir_lang.psi.stub.type;

import com.intellij.openapi.util.text.StringUtil;
import com.intellij.psi.stubs.StubElement;
import com.intellij.psi.stubs.StubInputStream;
import org.elixir_lang.psi.CallDefinitionClause;
import org.elixir_lang.psi.ElixirMatchedUnqualifiedParenthesesCall;
import org.elixir_lang.psi.Implementation;
import org.elixir_lang.psi.impl.ElixirMatchedUnqualifiedParenthesesCallImpl;
import org.elixir_lang.psi.call.SyntacticCall;
import org.elixir_lang.psi.stub.call.Deserialized;
import org.elixir_lang.psi.stub.type.call.Stub;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.util.Set;

public class MatchedUnqualifiedParenthesesCall extends Stub<org.elixir_lang.psi.stub.MatchedUnqualifiedParenthesesCall, ElixirMatchedUnqualifiedParenthesesCall> {
    /*
     * Constructors
     */

    public MatchedUnqualifiedParenthesesCall(@NotNull String debugName) {
        super(debugName);
    }

    /*
     * Instance Methods
     */

    @Override
    public ElixirMatchedUnqualifiedParenthesesCall createPsi(@NotNull org.elixir_lang.psi.stub.MatchedUnqualifiedParenthesesCall stub) {
        return new ElixirMatchedUnqualifiedParenthesesCallImpl(stub, this);
    }

    @Override
    public org.elixir_lang.psi.stub.MatchedUnqualifiedParenthesesCall createStub(
            @NotNull SyntacticCall call,
            boolean nameable,
            @NotNull Set<String> injectorTargets,
            StubElement parentStub
    ) {
        return new org.elixir_lang.psi.stub.MatchedUnqualifiedParenthesesCall(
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
    public org.elixir_lang.psi.stub.MatchedUnqualifiedParenthesesCall deserialize(@NotNull StubInputStream dataStream,
                                                                                  @Nullable StubElement parentStub)
            throws IOException {
        Deserialized deserialized = Deserialized.deserialize(dataStream);
        return new org.elixir_lang.psi.stub.MatchedUnqualifiedParenthesesCall(parentStub, this, deserialized);
    }
}
