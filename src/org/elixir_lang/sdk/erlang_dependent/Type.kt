package org.elixir_lang.sdk.erlang_dependent

import com.intellij.openapi.application.WriteAction
import com.intellij.openapi.projectRoots.*
import com.intellij.openapi.projectRoots.AdditionalDataConfigurable
import com.intellij.openapi.projectRoots.SdkAdditionalData
import com.intellij.openapi.projectRoots.impl.DependentSdkType
import com.intellij.openapi.projectRoots.impl.SdkConfigurationUtil
import com.intellij.openapi.roots.OrderRootType
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.util.use
import com.intellij.util.concurrency.annotations.RequiresEdt
import org.elixir_lang.sdk.ProcessOutput.isSmallIde
import org.elixir_lang.sdk.SdkHomeChooser
import org.elixir_lang.sdk.SdkHomeHolds
import org.elixir_lang.sdk.SdkVersionsFiller
import org.elixir_lang.sdk.elixir.ElixirSdkMutation
import org.elixir_lang.sdk.elixir.SdkPageInDialog
import org.elixir_lang.sdk.elixir.Type.Companion.erlangSdkType
import org.elixir_lang.sdk.erlang.PluginsNames
import org.jdom.Element
import java.util.function.Consumer
import javax.swing.JComponent

/**
 * An SDK that depends on an Erlang SDK, either
 * * org.intellij.erlang.sdk.ErlangSdkType when intellij-erlang IS installed
 * * org.elixir_lang.sdk.erlang.Type when intellij-erlang IS NOT installed
 */
abstract class Type protected constructor(name: String) : DependentSdkType(name) {
    override fun isValidDependency(sdk: Sdk): Boolean {
        return staticIsValidDependency(sdk)
    }

    override fun getUnsatisfiedDependencyMessage(): String {
        return "Before you can create your first $presentableName you need to select an ${dependencyType.presentableName}."
    }

    override fun getDependencyType(): SdkType {
        return erlangSdkType()
    }

    override fun createAdditionalDataConfigurable(
        sdkModel: SdkModel,
        sdkModificator: SdkModificator
    ): AdditionalDataConfigurable? {
        return null
    }

    override fun isRootTypeApplicable(type: OrderRootType): Boolean {
        // Small IDEs do not register JavadocOrderRootType, so calling getInstance() there throws.
        // documentationRootType() returns null instead. See
        // https://github.com/intellij-elixir/intellij-elixir/issues/976.
        return type === OrderRootType.CLASSES ||
                type === OrderRootType.SOURCES ||
                type === org.elixir_lang.sdk.Type.documentationRootType()
    }

    override fun saveAdditionalData(additionalData: SdkAdditionalData, additional: Element) {
        // intentionally left blank
    }

    /**
     * The Elixir install first, then the Erlang it runs on, from the Erlang step, which the SDK is named after. A pick
     * built for another OTP can go back to choose another Elixir install, opening at one built for the pick's OTP.
     *
     * Where [SdkPageInDialog.pairsOnItsPage], only the Elixir install: the SDK gets no Erlang and the type's own name, and its page
     * pairs and names it.
     */
    override fun showCustomCreateUI(
        sdkModel: SdkModel, parentComponent: JComponent, selectedSdk: Sdk?,
        sdkCreatedCallback: Consumer<in Sdk?>
    ) {
        val basePath = SdkHomeChooser.defaultBasePath(SdkHomeChooser.projectOf(parentComponent))

        @RequiresEdt
        fun create(preferredOtpMajor: Int?) {
            SdkHomeChooser.selectSdkHome(this, basePath, SdkHomeChooser.registeredHomes(sdkModel, this), preferredOtpMajor) { elixirHome ->
                val sdks = sdkModel.sdks.asList()
                if (SdkPageInDialog.pairsOnItsPage(sdkModel)) {
                    sdkCreatedCallback.accept(SdkConfigurationUtil.createSdk(sdks, elixirHome, this, null, null))
                    return@selectSdkHome
                }
                // Held until the name is read, because the step releases the homes it read as it returns.
                val (erlangSdk, name) = Disposer.newDisposable("Elixir SDK add homes").use { naming ->
                    SdkHomeHolds.getInstance().hold(naming, listOf(elixirHome))
                    val erlangSdk = ErlangStep.getInstance().ask(parentComponent, elixirHome, sdkModel, chooseAnotherInstall = ::create)
                        ?: return@selectSdkHome
                    SdkVersionsFiller.fillIfUnreadBlocking(listOfNotNull(erlangSdk.homePath), heldBy = naming)
                    erlangSdk to PluginsNames.name(elixirHome, erlangSdk.homePath, PluginsNames.taken(sdks, emptyList(), shownIn = emptyList()))
                }
                val elixirSdk = SdkConfigurationUtil.createSdk(sdks, elixirHome, this, null, name)
                // Before the callback's `setupSdkPaths`, which reads the pick from `ERLANG_SDK_KEY`.
                WriteAction.run<Throwable> { ElixirSdkMutation.applyDependencySelection(elixirSdk, erlangSdk, namedByPlugin = true) }
                sdkCreatedCallback.accept(elixirSdk)
            }
        }

        create(null)
    }

    companion object {
        private const val ERLANG_SDK_TYPE_CANONICAL_NAME = "org.intellij.erlang.sdk.ErlangSdkType"
        private val ERLANG_SDK_FOR_ELIXIR_SDK_TYPE_CANONICAL_NAME: String =
            org.elixir_lang.sdk.erlang.Type::class.java.canonicalName

        /**
         * intellij-erlang's Erlang SDK type, found by its class name, so the plugin compiles against none of it. None in
         * the small IDEs, where it does not work: it uses JavadocRoot for documentation, which they lack.
         */
        internal fun intellijErlangSdkType(): SdkType? =
            if (isSmallIde) null
            else EP_NAME.extensionList.firstOrNull { it.javaClass.canonicalName == ERLANG_SDK_TYPE_CANONICAL_NAME }

        @JvmStatic
        val ERLANG_SDK_KEY = com.intellij.openapi.util.Key.create<Sdk>("ERLANG_SDK_FOR_ELIXIR")

        fun staticIsValidDependency(sdk: Sdk): Boolean = staticIsValidDependency(sdk.sdkType)

        fun staticIsValidDependency(sdkType: SdkTypeId): Boolean {
            val sdkTypeCanonicalName = sdkType.javaClass.canonicalName

            return sdkTypeCanonicalName == ERLANG_SDK_FOR_ELIXIR_SDK_TYPE_CANONICAL_NAME ||
                    (!isSmallIde && sdkTypeCanonicalName == ERLANG_SDK_TYPE_CANONICAL_NAME)
        }
    }
}
