package org.elixir_lang.expander

import com.intellij.openapi.vfs.VirtualFile

/**
 * The build a run's file is compiled in, decided once for the run.
 *
 * @property configEnv the env whose config the build reads, `null` where it isn't known
 * @property mixEnv what `Mix.env/0` answers, `null` where it isn't known: Mix compiles a dependency under an env of its
 *   own, which needn't be the `_build` env holding it
 * @property script whether the file is a script a task runs, as a config file and an `.exs` are, rather than a file the
 *   build compiles
 * @property app the app whose compile the file is part of, `null` for a script or where the project doesn't write it
 * @property mixExs the `mix.exs` of the project that builds the file, whose config the build reads: for a dependency, the
 *   project whose `_build` holds it, as Mix compiles a dependency with its parent's config loaded; `null` where it isn't
 *   known
 */
internal data class BuildTarget(
    val configEnv: String?,
    val mixEnv: String?,
    val target: String = HOST,
    val script: Boolean,
    val app: String? = null,
    val mixExs: VirtualFile? = null,
) {
    companion object {
        /** Every build's target: the plugin takes no outside `MIX_TARGET`. */
        const val HOST = "host"
    }
}
