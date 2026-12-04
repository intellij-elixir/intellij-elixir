package org.elixir_lang.debugger;

import com.intellij.execution.ExecutionException;
import com.intellij.execution.Executor;
import com.intellij.execution.executors.DefaultDebugExecutor;
import com.intellij.execution.runners.ExecutionEnvironment;
import com.intellij.execution.runners.ExecutionEnvironmentBuilder;
import com.intellij.xdebugger.XDebuggerManager;
import org.elixir_lang.junit.HeavyTestCase;
import org.elixir_lang.mix.Configuration;
import org.elixir_lang.mix.configuration.Factory;
import org.elixir_lang.trust.ProjectProcesses;
import org.elixir_lang.trust.TrustQuestion;
import org.elixir_lang.trust.UntrustedKt;

/**
 * Debug in an untrusted project asks first, and on Stay in Safe Mode starts no session. In this package because
 * {@link Runner#doExecute} is protected.
 */
public class RunnerTrustTest extends HeavyTestCase {
    public void testStayingInSafeModeStartsNoSession() throws ExecutionException {
        TrustQuestion question = new TrustQuestion(TrustQuestion.STAY, getTestRootDisposable());
        Configuration configuration = new Configuration("trust", getProject(), Factory.INSTANCE);
        configuration.getConfigurationModule().setModule(getModule());
        Executor executor = DefaultDebugExecutor.getDebugExecutorInstance();
        ExecutionEnvironment environment = ExecutionEnvironmentBuilder.create(getProject(), executor, configuration).build();
        Runner runner = (Runner) environment.getRunner();

        Throwable failure = UntrustedKt.untrusted(getProject(), () -> {
            try {
                runner.doExecute(configuration.getState(executor, environment), environment);
                return null;
            } catch (Throwable t) {
                return t;
            }
        });

        assertEquals("asked", 1, question.getAsked());
        assertTrue(String.valueOf(failure), failure instanceof ExecutionException);
        assertEquals(ProjectProcesses.REFUSAL, failure.getMessage());
        assertEquals(0, XDebuggerManager.getInstance(getProject()).getDebugSessions().length);
    }
}
