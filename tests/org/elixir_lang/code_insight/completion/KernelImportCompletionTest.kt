package org.elixir_lang.code_insight.completion

import org.elixir_lang.declaration.ExpanderSettingTestCase

/**
 * A module's own `import Kernel` decides which of Kernel's functions are visible in it, as Elixir's does: one its
 * `except:` names, or its `only:` leaves out, is not offered. With the expander on the env after the `import` says so.
 * The walk reads no `import Kernel` directive, so with it off `tuple_size` is still offered; its own package corrects
 * that.
 */
class KernelImportCompletionTest : ExpanderSettingTestCase() {
    fun testAFunctionExceptNamesIsOfferedOnTheWalk() = onTheWalk {
        assertContainsElements(offered(EXCEPT), "trunc", "tuple_size")
    }

    fun testAFunctionExceptNamesIsNotOfferedWithTheExpanderOn() = withTheExpanderOn {
        val offered = offered(EXCEPT)

        assertContainsElements(offered, "trunc")
        assertDoesntContain(offered, "tuple_size")
    }

    fun testAFunctionOnlyLeavesOutIsOfferedOnTheWalk() = onTheWalk {
        assertContainsElements(offered(ONLY), "trunc", "tuple_size")
    }

    fun testAFunctionOnlyLeavesOutIsNotOfferedWithTheExpanderOn() = withTheExpanderOn {
        val offered = offered(ONLY)

        assertContainsElements(offered, "trunc")
        assertDoesntContain(offered, "tuple_size")
    }

    /** What completion shows at `t|` in a module whose first line is [import], `trunc` among Kernel's names. */
    private fun offered(import: String): List<String> =
        myFixture.shownLookupStrings("kernel.ex", "defmodule M do\n  $import\n\n  def f(x), do: t<caret>\nend\n")

    private companion object {
        const val EXCEPT = "import Kernel, except: [tuple_size: 1]"
        const val ONLY = "import Kernel, only: [def: 2, trunc: 1]"
    }
}
