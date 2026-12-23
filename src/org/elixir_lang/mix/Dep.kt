package org.elixir_lang.mix

import com.intellij.openapi.util.io.FileUtil
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.PsiElement
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.lowering.AtomName
import org.elixir_lang.mix.project.found.Umbrellas
import org.elixir_lang.psi.*
import org.elixir_lang.psi.impl.completeKeywordEntries
import org.elixir_lang.psi.impl.elements
import org.elixir_lang.psi.impl.quotedAtomValue
import org.elixir_lang.psi.impl.writtenAtomText
import org.elixir_lang.sdk.wsl.wslCompat

/**
 * `Mix.Dep`. A [fetched] dep is checked out into its project's deps path, at [path] under `deps/`; any other is at
 * [path] as written, from the folder of the `mix.exs` declaring it.
 */
data class Dep(val application: String, val path: String, val fetched: Boolean, val type: Type = Type.LIBRARY) {
    /**
     * Resolves the virtual file for this dependency relative to [moduleRoot].
     *
     * [path] is relative, or absolute from a `path:` option. Relative paths (including ones with `../` traversal like `"../../../exc1"`) are first
     * resolved via [VirtualFile.findFileByRelativePath]; if that fails (e.g. because parent
     * directories above the content root are not yet in the VFS), the path is resolved against
     * [moduleRoot]'s filesystem path using [java.nio.file.Path] before attempting a
     * refreshing [org.elixir_lang.sdk.wsl.WslCompatService.findFileByPath] lookup.
     *
     * @param moduleRoot The content root of the module that declared this dependency.
     * @param refresh Whether that lookup may refresh the VFS, which a caller under the read lock can't.
     * @return The VirtualFile for the dep directory, or null if not found.
     */
    fun virtualFile(moduleRoot: VirtualFile, refresh: Boolean): VirtualFile? = virtualFile(moduleRoot, path, refresh)

    /** The [Umbrellas.folderKey] of the folder [writtenPathFrom] gives, the key `path:` deps are matched to folders by. */
    private fun writtenFolderKeyFrom(moduleRoot: VirtualFile): String? =
        writtenPathFrom(moduleRoot, path)?.let { Umbrellas.folderKey(FileUtil.toSystemIndependentName(it)) }

    enum class Type {
        LIBRARY,
        MODULE
    }

    companion object {
        /** [Dep.virtualFile] of a dep at [path]. */
        fun virtualFile(moduleRoot: VirtualFile, path: String, refresh: Boolean): VirtualFile? {
            // First try VFS traversal - VirtualFile.findFileByRelativePath handles ../ by walking up
            // via getParent(), so this works whenever the ancestor directories are in the VFS.
            moduleRoot.findFileByRelativePath(path)?.let { return it }

            return writtenPathFrom(moduleRoot, path)?.let { wslCompat.findFileByPath(it, refresh) }
        }

        /**
         * Where [path] names, as the `mix.exs` in [moduleRoot] writes it: itself where absolute (Unix "/" or Windows "C:\"),
         * else resolved against [moduleRoot]'s *filesystem* path, so that directories above the content root (not tracked by
         * the VFS) can still be found, either way with its `.` and `..` segments removed. A bare relative path like
         * "../../../exc1" means nothing to a refresh, which has no working directory. Null where [path] can't be joined.
         */
        internal fun writtenPathFrom(moduleRoot: VirtualFile, path: String): String? =
            try {
                val written = java.nio.file.Path.of(path)
                (if (java.io.File(path).isAbsolute) written else java.nio.file.Path.of(moduleRoot.path).resolve(written)).normalize().toString()
            } catch (_: Throwable) {
                null
            }

        /**
         * The app Mix builds the dependency checked out at [checkout] as: the `app:` the `mix.exs` of [projectFolder], the
         * folder Mix builds it from (a `subdir:` of the checkout, or one of an umbrella's apps), writes, as [writtenApp]
         * reads it. Where it writes none readably, the app the project keeping the deps declares for it ([declaredApp]); else an
         * app of an umbrella at or below the checkout ([isUmbrellaApp]) is built under its folder's name, and anything else under
         * the checkout's, the name the parent declares it by. Each fallback is read only where the ones before it give none.
         */
        fun builtAppOf(
            checkout: VirtualFile,
            projectFolder: VirtualFile = checkout,
            isUmbrellaApp: () -> Boolean = { false },
            declaredApp: () -> String? = { null },
            writtenApp: (mixExs: VirtualFile) -> String?,
        ): String =
            projectFolder.findChild(Project.MIX_EXS)?.let(writtenApp) ?: declaredApp() ?: (if (isUmbrellaApp()) projectFolder else checkout).name

        /**
         * The folder key ([writtenFolderKeyFrom]) of each `path:` dep among [deps], which the `mix.exs` in [moduleRoot]
         * declares, with the app it is declared as, the name Mix builds it under.
         */
        fun declaredPathApps(moduleRoot: VirtualFile, deps: Iterable<Dep>): Sequence<Pair<String, String>> =
            deps.asSequence().filterNot(Dep::fetched).mapNotNull { dep -> dep.writtenFolderKeyFrom(moduleRoot)?.let { it to dep.application } }

        @RequiresReadLock
        fun from(depsListElement: ElixirTuple): Dep? = from(depsListElement, isDependency = false)

        /**
         * @param isDependency whether the `mix.exs` being read belongs to a dependency rather than to
         *   a project the IDE is building. Mix checks a dependency's own deps against `:prod` rather
         *   than the current `MIX_ENV`, and does not force a dependency's optional deps on the project
         *   using it, so under this flag either option can drop the dep.
         */
        @RequiresReadLock
        fun from(depsListElement: ElixirTuple, isDependency: Boolean): Dep? = read(depsListElement, isDependency).dep

        /**
         * A dep tuple as read: the [dep] it describes ([from]), and whether its options, or one that says where Mix places
         * it, `git:`, `github:`, `path:` or `in_umbrella:`, [can't be read][placementUnknown].
         */
        data class Read(val dep: Dep?, val placementUnknown: Boolean)

        /** [depsListElement] as read: see [from] for [isDependency]. */
        @RequiresReadLock
        fun read(depsListElement: ElixirTuple, isDependency: Boolean): Read {
            val name = nameAtom(depsListElement)?.let(::name) ?: return Read(null, placementUnknown = false)
            val written = depsListElement.elements().drop(1)
            val entries = written.lastOrNull()?.completeKeywordEntries()
            // Mix takes `{app, opts}` for any list, so options that can't be read may place the dep anywhere. A string is a
            // requirement.
            val unread = entries == null && written.isNotEmpty() && (written.size > 1 || (written.last() as? Quote)?.isCharList != false)
            // Mix reads each option with `opts[:key]`, the first pair naming it.
            val options = entries.orEmpty().distinctBy { it.name }
                .fold(Options(name)) { acc, (option, _, value) ->
                    when (option) {
                        // Only `Mix.SCM.Git` joins `sparse`/`subdir` onto the destination, and it takes a dep only
                        // when its `git:` or `github:` is truthy. One that can't be read is taken as a Git dep.
                        "git", "github" -> truthy(value).let { acc.copy(hasGitScm = acc.hasGitScm || it != false, placementUnknown = acc.placementUnknown || it == null) }
                        "sparse" -> acc.copy(sparse = ProjectKeywords.literalText(value))
                        "subdir" -> acc.copy(subdir = ProjectKeywords.literalText(value))

                        "only" -> acc.copy(only = environments(value))
                        // A flag that can't be read is taken as not optional.
                        "optional" -> acc.copy(optional = truthy(value) == true)

                        // A flag that can't be read is taken as an umbrella dependency.
                        "in_umbrella" -> truthy(value).let { acc.copy(inUmbrella = it != false, placementUnknown = acc.placementUnknown || it == null) }
                        // A `path:` that isn't a string, as `path: helper()` isn't, leaves the dep where it was.
                        "path" -> ProjectKeywords.literalText(value).let { acc.copy(path = it, placementUnknown = acc.placementUnknown || it == null) }
                        else -> acc
                    }
                }

            // Accumulate first and resolve once: an elvis on the resolved dep would read a
            // deliberate null as "this tuple had no options" and hand back the unfiltered dep.
            return Read(options.resolve(isDependency), unread || options.placementUnknown)
        }

        /**
         * The options of one dep tuple, accumulated across the whole fold before any is acted on.
         *
         * An option cannot always be applied where it is read. Two can combine into one path, Mix can
         * apply a pair in a fixed order that need not match the order they are written, one can gate
         * whether another applies at all and may appear after it, and one can mean different things
         * depending on which `mix.exs` the tuple came from. Deciding once, at the end, is the only
         * shape that accommodates any of that.
         */
        private data class Options(
            val application: String,
            val sparse: String? = null,
            val subdir: String? = null,
            val only: List<String>? = null,
            val optional: Boolean = false,
            val hasGitScm: Boolean = false,
            val inUmbrella: Boolean = false,
            val path: String? = null,
            val placementUnknown: Boolean = false,
        )

        /**
         * The dep this tuple describes, or `null` when Mix would not fetch it here. Mix tries `Mix.SCM.Git` before
         * `Mix.SCM.Path`: Git checks the dep out under the deps path whatever its `path:` or `in_umbrella:`, and Path takes
         * a written `path:` before `in_umbrella:`, whichever is written first.
         */
        private fun Options.resolve(isDependency: Boolean): Dep? {
            if (isDependency && (optional || (only != null && PROD_ENVIRONMENT !in only))) return null

            return when {
                hasGitScm -> Dep(application, listOfNotNull("deps/$application", sparse, subdir).joinToString("/"), fetched = true)
                // An `in_umbrella:` dep of a dependency is an app of *that* umbrella, never a module
                // of this project, so only a written `path:` wires it here.
                inUmbrella && isDependency -> path?.let { Dep(application, it, fetched = false) }
                inUmbrella -> Dep(application, path ?: "../$application", fetched = false, Type.MODULE)
                else -> Dep(application, path ?: "deps/$application", fetched = path == null)
            }
        }

        /**
         * The environments an `only:` names, or `null` when the value cannot be read.
         *
         * Unreadable means unrestricted. Dropping a dep that is physically present costs resolution
         * and completion, while keeping one Mix never fetches costs an empty placeholder library -
         * so every shape this cannot parse keeps the dep.
         */
        private fun environments(keywordValue: PsiElement): List<String>? =
            when (keywordValue) {
                is ElixirAtom -> keywordValue.name?.let { listOf(it) }
                is ElixirList ->
                    keywordValue.elements().map { element ->
                        (element as? ElixirAtom)?.name ?: return null
                    }
                else -> null
            }

        /**
         * Whether [keywordValue], a flag, is true as Mix reads it: a literal `false` or `nil` is not, and any other literal
         * is; `null` where it isn't a literal.
         */
        private fun truthy(keywordValue: PsiElement): Boolean? =
            when (keywordValue) {
                is ElixirAtom, is ElixirAtomKeyword -> AtomName.of(keywordValue)?.let { it != "false" && it != "nil" }
                is WholeNumber, is ElixirDecimalFloat, is ElixirCharToken, is Quote, is ElixirList, is ElixirTuple,
                is ElixirMapOperation, is ElixirStructOperation, is ElixirBitString -> true
                else -> null
            }

        private const val PROD_ENVIRONMENT = "prod"

        /** The atom [tuple], a dependency, names its app with: its first element, read through parentheses. */
        @RequiresReadLock
        internal fun nameAtom(tuple: ElixirTuple): ElixirAtom? = tuple.elements().firstOrNull() as? ElixirAtom

        // A name only known when the code runs keeps its written text, as Mix still reads the dep's `path:`.
        private fun name(atom: ElixirAtom): String = quotedAtomValue(atom) ?: writtenAtomText(atom)
    }
}
