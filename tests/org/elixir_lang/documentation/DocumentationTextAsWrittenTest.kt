package org.elixir_lang.documentation

/** Quick Documentation shows the names and code it takes from source as they are written, never as markup. */
class DocumentationTextAsWrittenTest : QuickDocumentationTestCase() {
    fun testAModulesName() =
        assertShows(
            "<i>module</i> <b>:&quot;a&lt;i&gt;b&quot;</b>",
            "defmodule :\"a<i>b\" do\n  @moduledoc \"A module.\"\n  def f, do: :ok\nend\n\ndefmodule User do\n  def g, do: :\"a<<caret>i>b\".f()\nend\n"
        )

    fun testATypesHead() =
        assertLinkShows(
            "@type t :: &lt;&lt;_::8&gt;&gt;",
            "t:Reader.t/0",
            "defmodule Reader do\n  @moduledoc \"Reads.\"\n  @typedoc \"A byte.\"\n  @type t :: <<_::8>>\nend\n"
        )

    fun testACallbacksHead() =
        assertLinkShows(
            "@callback read(&lt;&lt;_::8&gt;&gt;) :: :ok",
            "c:Reader.read/1",
            "defmodule Reader do\n  @moduledoc \"Reads.\"\n  @doc \"Reads a byte.\"\n  @callback read(<<_::8>>) :: :ok\nend\n"
        )

    fun testADelegationsModule() =
        assertShows(
            "<i>module</i> <b>:&quot;a&lt;i&gt;b&quot;</b>",
            "defmodule Target do\n  @doc \"Target docs.\"\n  def f(x), do: x\nend\n\n" +
                "defmodule :\"a<i>b\" do\n  defdelegate f(x), to: Target\nend\n\n" +
                "defmodule User do\n  def g, do: :\"a<i>b\".<caret>f(1)\nend\n"
        )

    fun testAnImplementedBehaviour() =
        assertShows(
            "<code>:&quot;a&lt;i&gt;b&quot;.f/0</code>",
            "defmodule :\"a<i>b\" do\n  @callback f() :: :ok\nend\n\n" +
                "defmodule User do\n  @behaviour :\"a<i>b\"\n\n  @doc \"Own docs.\"\n  @impl :\"a<i>b\"\n  def <caret>f, do: :ok\nend\n"
        )

    fun testTheLineOfAnUndocumentedImplementation() =
        assertShows(
            "<code>:&quot;c&lt;i&gt;d&quot;.f/0</code> has no docs but is a callback for behaviour <code>:&quot;a&lt;i&gt;b&quot;</code>.",
            "defmodule :\"a<i>b\" do\n  @callback f() :: :ok\nend\n\n" +
                "defmodule :\"c<i>d\" do\n  @behaviour :\"a<i>b\"\n\n  @impl true\n  def <caret>f, do: :ok\nend\n"
        )

    private fun assertShows(expected: String, code: String) {
        val documentation = quickDocumentationIn("as_written.ex", code)

        assertTrue(documentation, expected in documentation)
    }

    /** [expected] is in what [link], followed from the documentation of [module]'s `Reader`, opens. */
    private fun assertLinkShows(expected: String, link: String, module: String) {
        myFixture.configureByText("as_written.ex", "$module\ndefmodule User do\n  def f, do: Rea<caret>der\nend\n")
        val opened = myFixture.followedLinkAtCaret(project, "psi_element://$link").orEmpty()

        assertTrue(opened, expected in opened)
    }
}
