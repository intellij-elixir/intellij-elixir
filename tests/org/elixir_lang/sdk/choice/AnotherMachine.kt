package org.elixir_lang.sdk.choice

import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.platform.eel.EelDescriptor
import com.intellij.platform.eel.EelMachine
import com.intellij.platform.eel.EelOsFamily
import com.intellij.platform.eel.provider.EelMachineResolver
import org.mockito.Mockito

/** An environment on a machine that no SDK's home in a test is on, until [disposable] is disposed. */
@Suppress("UnstableApiUsage") // EelDescriptor is the platform's only name for an environment.
internal fun anotherMachine(disposable: Disposable): EelDescriptor {
    val machine = Mockito.mock(EelMachine::class.java)
    // Answered for whichever method asks, as the resolver's own are internal.
    val resolver = Mockito.mock(EelMachineResolver::class.java) { call -> machine.takeIf { AnotherMachine in call.arguments } }
    ApplicationManager.getApplication().extensionArea
        .getExtensionPoint<EelMachineResolver>("com.intellij.eelMachineResolver")
        .registerExtension(resolver, disposable)
    return AnotherMachine
}

@Suppress("UnstableApiUsage")
private object AnotherMachine : EelDescriptor {
    override val name = "another machine"
    override val osFamily = EelOsFamily.Posix
}
