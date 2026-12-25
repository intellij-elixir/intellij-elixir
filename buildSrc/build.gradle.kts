/*
 * buildSrc Configuration
 * Purpose: Enables Kotlin DSL support for the code inside `buildSrc`.
 * This allows `VersionFetcher.kt` to be compiled and available to the main build script.
 */
plugins {
    `kotlin-dsl`
}

repositories {
    mavenCentral()
    // The threading instrumenter's API, compile-only.
    maven("https://www.jetbrains.com/intellij-repository/releases")
    maven("https://cache-redirector.jetbrains.com/intellij-dependencies")
}

dependencies {
    // Available memory for sizing the test forks, which the JDK undercounts on macOS. Build-only: never in the plugin.
    implementation(libs.oshi.core)
    // At build time these load only in the instrumenting worker's isolated class loader.
    compileOnly(libs.threading.instrumenter.devkit.jps) { isTransitive = false }
    compileOnly(libs.threading.instrumenter.util) { isTransitive = false }
    compileOnly(libs.threading.instrumenter.asm) { isTransitive = false }
    testImplementation(libs.junit)
}
