package org.elixir_lang.language_level

/** A read of the release versions an [ElixirLanguageLevel] holds. */
@RequiresOptIn(
    message = "@ReleaseVersionRead: only the language_level package reads a release version. Ask " +
        "ElixirLanguageFeature.isSufficient or ElixirLanguageLevelResolver.isAvailable instead.",
    level = RequiresOptIn.Level.ERROR,
)
@Retention(AnnotationRetention.BINARY)
@Target(AnnotationTarget.PROPERTY)
annotation class ReleaseVersionRead
