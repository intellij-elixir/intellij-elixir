package org.elixir_lang.heex.reference

/** A variable of the function around a `~H`, from its binding there and from each use in the sigil. */
class TemplateHostVariableTest : TemplateVariableTestCase() {
    fun testHostVariable() = assertModules(
        "def show(1!) do\n  ~H\"{1}\"\nend",
        "def show(1!) do\n  ~H\"<% y = 1 %>\"\nend",
        "def show(1!) do\n  ~H\"<p class={y = 1}></p>\"\nend",
        "def show(1!) do\n  ~H\"<.t :let={^1}></.t>\"\nend",
        "def show(1!) do\n  first = ~H\"{1}\"\n  second = ~H\"<p>{1}</p>\"\n  {first, second}\nend",
        "def show(1!) do\n  ~L\"<p><%= 1 %></p>\"\nend",
        "def show(1!) do\n  ~E\"<p><%= 1 %></p>\"\nend",
        "def show(assigns) do\n  1! = :a\n  ~H\"{1}\"\nend",
        "def show(assigns) do\n  Enum.map([], fn 1! -> ~H\"{1}\" end)\nend",
        "def show(assigns) do\n  case assigns do\n    1! -> ~H\"{1}\"\n  end\nend",
        "defp show(1!), do: ~H\"{1}\"",
        "def show(1!) do\n  ~H\"{1}\"\nend\n\ndef other(2!) do\n  ~H\"{2}\"\nend",
    )

    fun testAssigns() = assertSources(
        listOf("page_live.ex" to inModule("def show(1!) do\n  ~H\"{1.x}\"\nend")),
        nameOf = { "assigns" },
        renames = false
    )

    fun testFunctionOfThatName() {
        myFixture.addFileToProject("lib/other.ex", "defmodule Other do\n  def title(id), do: id\nend\n")

        assertModules("def show(assigns) do\n  1! = :a\n  ~H\"<h1>{1}</h1>\"\nend", nameOf = { "title" })
    }

    fun testHostVariableShadowed() = assertModules(
        "def show(1!) do\n  ~H\"<p :for={2! <- 1}>{2}</p>{1}\"\nend",
        "def show(1!) do\n  ~H\"<%= for 2! <- 1 do %>{2}<% end %>{1}\"\nend",
        "def show(1!) do\n  ~H\"<.t :let={2!} v={1}>{2}</.t>{1}\"\nend",
    )

    fun testHostVariableRebound() = assertModules(
        "def show(1!) do\n  ~H\"<% 1b! = 1 + 1 %>{1b}\"\nend",
        "def show(1!) do\n  ~H\"<li :if={1b! = @x}>{1b}</li>{1}\"\nend",
        "def show(assigns) do\n  1! = :a\n  page = ~H\"{1}\"\n  1b! = :b\n  {1b, page}\nend",
    )

    fun testNotBoundYet() = assertModules(
        "def show(assigns) do\n  page = ~H\"{0}\"\n  1! = :a\n  {1, page}\nend",
        "def show(assigns) do\n  1! = ~H\"{0}\"\n  1\nend",
        "def show(assigns) do\n  page = ~H\"<% 1! = :a %>{1}\"\n  2! = :b\n  {2, page}\nend",
    )

    fun testDocumentationExample() = assertModules(
        "@doc \"\"\"\nExample:\n\n    iex> 1! = :a\n    iex> 1 + 1\n\nProse.\n\"\"\"\ndef render(2!), do: 2"
    )

    fun testIssueFile() = assertSources(
        listOf(
            "task_list.ex" to
                """
                defmodule MyAppWeb.TaskList do
                  use Phoenix.Component

                  def lists(assigns) do
                    3! = "Tasks"

                    ~H'''
                    <h1>{3}</h1>
                    <ul>
                      <li :for={1! <- @open} class={1.status}>{1.name}</li>
                    </ul>
                    <ul>
                      <li :for={2! <- @done}>{2.name}</li>
                    </ul>
                    '''
                  end

                  def search(assigns) do
                    ~H'''
                    <.form :let={4!} for={@form}>{4.id}</.form>
                    '''
                  end
                end
                """.trimIndent() + "\n"
        ),
        nameOf = {
            when (it) {
                '3' -> "title"
                '4' -> "f"
                else -> TASK
            }
        }
    )

    /** Asserts a module of each of [bodies]. */
    private fun assertModules(vararg bodies: String, nameOf: (Char) -> String = { TASK }) =
        assertSources(bodies.map { "page_live.ex" to inModule(it) }, nameOf)
}
