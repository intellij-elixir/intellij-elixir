package org.elixir_lang.sdk

import com.intellij.openapi.application.ApplicationInfo
import com.intellij.openapi.diagnostic.Logger
import java.util.Locale

/**
 * Created by zyuyou on 2015/5/27.
 *
 */
object ProcessOutput {
    private val LOGGER = Logger.getInstance(ProcessOutput::class.java)

    /**
     * Indicates whether the current IntelliJ Platform-based IDE is a "small IDE."
     *
     * A "small IDE" is determined by comparing the product code of the running application
     * against a predefined list of product codes for full IntelliJ IDEA editions.
     * If the IDE is not one of these editions, it is considered a "small IDE."
     *
     * This property is primarily used to adjust behavior for lightweight or simplified IDEs
     * (e.g., excluding advanced features or configurations available in full editions).
     *
     * If an exception occurs during the product code retrieval or verification process,
     * a default value of `true` is used, and a warning is logged.
     *
     * This sort of thing appears to be frowned upon by JB. Originally it used `PlatformUtils.isIntelliJ()`
     * but that was internal and prevented submission of the plugin. Then we tried detecting if
     * `Class.forName("com.intellij.openapi.roots.JavadocOrderRootType")` returned anything, but at least
     * since 2026.1 that returns a class in RubyMine etc, so became unreliable.
     *
     * Ideally you should prefer to implement the suggestion below from JB's PlatformUtils class, but if that's
     * not possible, this can be used instead.
     *
     * _"If you need to customize behavior of the platform somewhere, you should create a special application service
     * for that and override it in a specific IDE (look at_ {@link com.intellij.lang.IdeLanguageCustomization} _and_
     * {@link com.intellij.openapi.updateSettings.UpdateStrategyCustomization} _for example)."_
     *
     */
    /**
     * Test-only override for [isSmallIde]. Tests run on the full IntelliJ platform (product code
     * `IC`/`IU`), so small-IDE-gated behavior cannot otherwise be exercised. When non-null, [isSmallIde]
     * returns this value. Set it in a test and reset to null in teardown.
     *
     * Only the setter is [org.jetbrains.annotations.TestOnly] - the getter is read by the
     * production [isSmallIde] accessor, so annotating it would be a TestOnly-API-in-production
     * violation.
     */
    @Volatile
    @set:org.jetbrains.annotations.TestOnly
    var isSmallIdeOverride: Boolean? = null

    @JvmStatic
    val isSmallIde: Boolean
        get() {
            isSmallIdeOverride?.let { return it }
            return try {
                val productCode = ApplicationInfo.getInstance().build.productCode.uppercase(Locale.US)
                productCode !in INTELLIJ_IDEA_PRODUCT_CODES
            } catch (throwable: Throwable) {
                LOGGER.warn("Unable to detect IDE product; defaulting to small IDE behavior", throwable)
                true
            }
        }

    private val INTELLIJ_IDEA_PRODUCT_CODES: Set<String> = setOf("IC", "IU", "IE")
}
