package org.elixir_lang.psi.stub.type;

import com.intellij.openapi.util.text.StringUtil;
import com.intellij.psi.stubs.StubElement;
import com.intellij.psi.stubs.StubInputStream;
import org.elixir_lang.psi.CallDefinitionClause;
import org.elixir_lang.psi.ElixirMatchedDotCall;
import org.elixir_lang.psi.Implementation;
import org.elixir_lang.psi.impl.ElixirMatchedDotCallImpl;
import org.elixir_lang.psi.call.SyntacticCall;
import org.elixir_lang.psi.stub.call.Deserialized;
import org.elixir_lang.psi.stub.type.call.Stub;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.util.Set;

public class MatchedDotCall extends Stub<org.elixir_lang.psi.stub.MatchedDotCall, ElixirMatchedDotCall> {
    /*
     * Constructors
     */

    public MatchedDotCall(@NotNull String debugName) {
        super(debugName);
    }

    /*
     * Instance Methods
     */

    @Override
    public ElixirMatchedDotCall createPsi(@NotNull org.elixir_lang.psi.stub.MatchedDotCall stub) {
        return new ElixirMatchedDotCallImpl(stub, this);
    }

    @NotNull
    @Override
    public org.elixir_lang.psi.stub.MatchedDotCall createStub(
            @NotNull SyntacticCall call,
            boolean nameable,
            @NotNull Set<String> injectorTargets,
            StubElement parentStub
    ) {
        return new org.elixir_lang.psi.stub.MatchedDotCall(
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
    public org.elixir_lang.psi.stub.MatchedDotCall deserialize(@NotNull StubInputStream dataStream,
                                                               @Nullable StubElement parentStub) throws IOException {
        Deserialized deserialized = Deserialized.deserialize(dataStream);
        return new org.elixir_lang.psi.stub.MatchedDotCall(parentStub, this, deserialized);
    }
}
