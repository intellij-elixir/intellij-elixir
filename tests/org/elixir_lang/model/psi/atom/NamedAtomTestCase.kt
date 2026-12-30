package org.elixir_lang.model.psi.atom

import com.intellij.openapi.vfs.VirtualFile
import org.elixir_lang.intellij_elixir.Quoter
import org.elixir_lang.model.psi.route.RouteReferenceTestCase
import java.io.File
import kotlin.time.Duration.Companion.seconds

/** What an atom that names a function does, in the generated Phoenix project and in the files laid beside it. */
abstract class NamedAtomTestCase : RouteReferenceTestCase() {
    /** The project's directory, its files the module's from the first time a test asks for one. */
    private val root: VirtualFile? by lazy { router("mix.exs")?.parent }

    override fun setUp() {
        // Before the platform counts the threads a test leaves, so the quoter's connection is already open.
        Quoter.compile(":ok", 60.seconds)
        super.setUp()
    }

    /** The project's file at [path]; `null` on a leg other than its lock's. */
    protected fun demo(path: String): VirtualFile? = root?.let { it.findFileByRelativePath(path)!! }

    /** The laid file at [path], beside the project's; `null` on a leg other than its lock's. */
    protected fun laid(path: String): VirtualFile? {
        root ?: return null

        return caller(File("testData/org/elixir_lang/expander/atom_names", path).readText().trimEnd(), path).virtualFile
    }

    /** The project's router, as `Laid.StoppedRouter`, whose run stops before it plugs `:fetch_live_flash`. */
    protected fun stoppedRouter(): VirtualFile? {
        val router = demo(DEMO_ROUTER) ?: return null
        val plug = "    plug :fetch_live_flash\n"
        val text = String(router.contentsToByteArray()).replaceFirst("DemoWeb.Router", "Laid.StoppedRouter")
        assertEquals("the plug, once", 2, text.split(plug).size)

        return caller(text.replace(plug, "    require NoSuchModule\n$plug").trimEnd(), "lib/laid/stopped_router.ex").virtualFile
    }

    protected companion object {
        const val PAGE_CONTROLLER = "lib/demo_web/controllers/page_controller.ex"
        const val BOOK_CONTROLLER = "lib/laid/book_controller.ex"
        const val NAMES = "lib/laid/names.ex"
        const val SHELF = "lib/laid/shelf.ex"
        const val SHELVES = "lib/laid/shelves.ex"
        const val GREETERS = "lib/laid/greeters.ex"
        const val PLUG_ROUTER = "lib/laid/plug_router.ex"
        const val SCOPES = "lib/laid/scopes.ex"
        const val CALLBACKS = "test/laid/callbacks_test.exs"
    }
}
