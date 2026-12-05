package org.elixir_lang.psi.stub.type.call;

import com.intellij.lang.ASTNode;
import com.intellij.psi.PsiElement;
import com.intellij.psi.stubs.IndexSink;
import com.intellij.psi.stubs.StubElement;
import com.intellij.psi.stubs.StubOutputStream;
import com.intellij.util.concurrency.annotations.RequiresReadLock;
import org.elixir_lang.module.PutAttribute;
import org.elixir_lang.module.RegisterAttribute;
import org.elixir_lang.psi.*;
import org.elixir_lang.psi.Module;
import org.elixir_lang.psi.call.Call;
import org.elixir_lang.psi.call.SyntacticCall;
import org.elixir_lang.psi.stub.InjectingCall;
import org.elixir_lang.psi.stub.call.Deserialized;
import org.elixir_lang.psi.stub.index.InjectorTarget;
import org.elixir_lang.structure_view.element.CallDefinitionHead;
import org.elixir_lang.structure_view.element.CallDefinitionSpecification;
import org.elixir_lang.structure_view.element.Callback;
import org.jetbrains.annotations.NotNull;

import java.io.IOException;
import java.util.Collections;
import java.util.Set;

public abstract class Stub<Stub extends org.elixir_lang.psi.stub.call.Stub<Psi>,
        Psi extends org.elixir_lang.psi.call.StubBased> extends org.elixir_lang.psi.stub.type.Named<Stub, Psi> {
    /*
     * Static Methods
     */

    public Stub(@NotNull String debugName) {
        super(debugName);
    }

    @RequiresReadLock
    public static boolean isModular(Call call) {
        return isModular(SyntacticCall.of(call));
    }

    @RequiresReadLock
    public static boolean isModular(SyntacticCall call) {
        return Implementation.is(call) || Module.is(call) || Protocol.is(call);
    }

    private static boolean hasNameOrCanonicalNames(SyntacticCall call) {
        return call.name() != null || !call.canonicalNameSet().isEmpty();
    }

    private static boolean isDelegationCallDefinitionHead(SyntacticCall call) {
        return CallDefinitionHead.Companion.is(call) && CallDefinitionHead.Companion.enclosingDelegationCall(call) != null;
    }

    private static boolean isEnclosableByModular(SyntacticCall call) {
        return CallDefinitionClause.is(call) ||
                /* skip CallDefinitionHead because there can be false positives the the ancestor calls need to be
                   checked */
                CallDefinitionSpecification.Companion.is(call) ||
                // skip CallDefinitionHead because it is covered by CallDefinitionClause
                Callback.Companion.is(call);
    }

    private static boolean isNameable(SyntacticCall call) {
        return isEnclosableByModular(call) || isDelegationCallDefinitionHead(call) || isModular(call) || isQuoted(call);
    }

    private static boolean isQuoted(SyntacticCall call) {
        return ((ModuleAttribute.isDeclaration(call) || RegisterAttribute.is(call) || PutAttribute.is(call)) &&
                QuoteMacro.encloses(call)) || DefinitionKt.variableDefinition(call) != null;
    }

    @Override
    public void indexStub(@NotNull Stub stub, @NotNull IndexSink sink) {
        super.indexStub(stub, sink);

        for (String injectorTarget : stub.getInjectorTargets()) {
            sink.occurrence(InjectorTarget.KEY, injectorTarget);
        }
    }

    @Override
    public void serialize(@NotNull Stub stub, @NotNull StubOutputStream stubOutputStream) throws IOException {
        Deserialized.serialize(stubOutputStream, stub);
    }

    @Override
    public final boolean shouldCreateStub(ASTNode node) {
        SyntacticCall call = SyntacticCall.stubBuild((Call) node.getPsi());

        return isNameableWithName(call) || !InjectingCall.targets(call).isEmpty();
    }

    @Override
    public final @NotNull Stub createStub(@NotNull Psi psi, StubElement<? extends PsiElement> parentStub) {
        SyntacticCall call = SyntacticCall.stubBuild(psi);
        Set<String> injectorTargets = InjectingCall.targets(call);
        // `shouldCreateStub` held, so a call with no targets is nameable.
        boolean nameable = injectorTargets.isEmpty() || isNameableWithName(call);

        return createStub(call, nameable, injectorTargets, parentStub);
    }

    /** A stub that is not {@code nameable} is kept only for its {@code injectorTargets}. */
    protected abstract Stub createStub(@NotNull SyntacticCall call,
                                       boolean nameable,
                                       @NotNull Set<String> injectorTargets,
                                       StubElement parentStub);

    /** A stub kept only for its injector targets has no names, so it is indexed by its targets alone. */
    protected static Set<String> canonicalNameSet(@NotNull SyntacticCall call, boolean nameable) {
        return nameable ? call.canonicalNameSet() : Collections.emptySet();
    }

    private static boolean isNameableWithName(SyntacticCall call) {
        return isNameable(call) && hasNameOrCanonicalNames(call);
    }
}
