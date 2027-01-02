defmodule Shop.DocRows do
  use Phoenix.Component
  @doc "One line."
  attr :a, :string
  attr :b, :string, required: true, doc: "The b"
  attr :c, :string, default: "x"
  attr :d, :integer, default: 1, doc: "The d."
  attr :e, :string, values: ~w(plain bold)
  attr :f, :atom, values: [:one], default: :one, doc: "The f"
  attr :g, :integer, examples: [1, 2, 3]
  attr :h, :string, examples: ["only"], doc: "The h"
  attr :i, :list, default: [], doc: "Line one.\nLine two"
  attr :i2, :list, doc: "Line one.\nLine two"
  attr :j, :string, doc: false
  attr :k, URI
  attr :l, {:fun, 2}
  attr :rest, :global, include: ~w(href), doc: "The rest"
  def d1(assigns), do: ~H""
  @doc "Before [INSERT LVATTRDOCS] after [INSERT LVATTRDOCS] end."
  attr :a, :string
  slot :s
  def d2(assigns), do: ~H""
  attr :a, :string
  def d3(assigns), do: ~H""
  @doc false
  attr :a, :string
  def d4(assigns), do: ~H""
  @doc "Slots."
  slot :s1
  slot :s2, required: true
  slot :s3, doc: "The s3"
  slot :s4, doc: "The s4" do
    attr :x, :string, required: true, doc: "The x"
    attr :y, :string, doc: false
  end
  slot :s5 do
    attr :x, :string
  end
  slot :s6, doc: false
  slot :s7, required: true, doc: "The s7.\nMore" do
    attr :x, :string, values: ["a", "b"]
  end
  def d5(assigns), do: ~H""
  @doc "Global hidden."
  attr :rest, :global, doc: false
  def d6(assigns), do: ~H""
  @doc "All hidden."
  attr :a, :string, doc: false
  slot :s, doc: false
  def d7(assigns), do: ~H""
  attr :rest, :global
  attr :z, :string
  def d8(assigns), do: ~H""
  attr :p, :string
  def __hidden__(assigns), do: ~H""
  def d9(assigns), do: ~H""
  @doc "Head."
  attr :a, :string
  def d10(assigns)
  def d10(%{a: 1} = assigns), do: ~H""
  def d10(assigns), do: ~H""
  @doc "Clauses."
  attr :a, :string
  def d11(%{a: 1} = assigns), do: ~H""
  def d11(assigns), do: ~H""
  attr :a, :string, default: nil
  attr :b, :boolean, default: false
  attr :c, :any, default: %{x: 1}
  def d12(assigns), do: ~H""
  attr :q, :string
  def __two__(a, b), do: {a, b}
  def d19(assigns), do: ~H""
  attr :a, :boolean, default: false, values: [true, false]
  attr :b, :any, default: nil, examples: [1]
  attr :c, :boolean, default: true, values: [true, false]
  attr :d, :boolean, default: false, values: [true, false], doc: "The d."
  def d20(assigns), do: ~H""
  attr :a, :string, default: "x", doc: "One.\n\n  Two\nThree"
  attr :b, :string, doc: "One.\r\nTwo"
  slot :s, doc: "One.\n\nTwo" do
    attr :x, :string, values: ["a"], doc: "One.\n\nTwo"
  end
  def d21(assigns), do: ~H""
  attr :a, :string
  def d22(assigns \\ %{}), do: ~H""
  attr :a, :string
  def d23(assigns) when is_map(assigns), do: ~H""
  attr :a, :string
  def d24(%{a: _} = given), do: given
  def d25(_), do: 1
  attr :a, :string
  def __d26__(a, b), do: {a, b}
  def d27(%{a: _}), do: 1
  attr :a, :list, default: [10, 50, 100]
  attr :b, :list, values: [[10, 50], [1]]
  def d28(assigns), do: ~H""
end

# What `Code.fetch_docs/1` gives of each function above, but for two things Phoenix writes: no space before "Must be one of"
# and "Examples include" after a default of `false` or `nil`, and a heading with nothing below it.
defmodule Shop.DocTexts do
  use Phoenix.Component

  @doc ~S"""
  One line.
  ## Attributes

  * `a` (`:string`)
  * `b` (`:string`) (required) - The b.
  * `c` (`:string`) - Defaults to `"x"`.
  * `d` (`:integer`) - The d. Defaults to `1`.
  * `e` (`:string`) - Must be one of `"plain"`, or `"bold"`.
  * `f` (`:atom`) - The f. Defaults to `:one`. Must be one of `:one`.
  * `g` (`:integer`) - Examples include `1`, `2`, and `3`.
  * `h` (`:string`) - The h. Examples include `"only"`.
  * `i` (`:list`) - Line one.
    Line two

    Defaults to `[]`.
  * `i2` (`:list`) - Line one.
    Line two

  * `k` (`URI`)
  * `l` (`{:fun, 2}`)
  * Global attributes are accepted. The rest. Supports all globals plus: `["href"]`.
  """
  def d1(assigns), do: assigns

  @doc ~S"""
  Before 
  ## Attributes

  * `a` (`:string`)
  ## Slots

  * `s`
   after  end.
  """
  def d2(assigns), do: assigns

  @doc ~S"""
  ## Attributes

  * `a` (`:string`)
  """
  def d3(assigns), do: assigns

  @doc false
  def d4(assigns), do: assigns

  @doc ~S"""
  Slots.
  ## Slots

  * `s1`
  * `s2` (required)
  * `s3` - The s3.
  * `s4` - The s4. Accepts attributes:

    * `x` (`:string`) (required) - The x.
  * `s5` - Accepts attributes:

    * `x` (`:string`)
  * `s7` (required) - The s7.
    More

    Accepts attributes:

    * `x` (`:string`) - Must be one of `"a"`, or `"b"`.
  """
  def d5(assigns), do: assigns

  @doc ~S"""
  Global hidden.
  ## Attributes

  * Global attributes are accepted.
  """
  def d6(assigns), do: assigns

  @doc ~S"""
  All hidden.
  """
  def d7(assigns), do: assigns

  @doc ~S"""
  ## Attributes

  * `z` (`:string`)
  * Global attributes are accepted.
  """
  def d8(assigns), do: assigns

  def d9(assigns), do: assigns

  @doc ~S"""
  Head.
  ## Attributes

  * `a` (`:string`)
  """
  def d10(assigns), do: assigns

  @doc ~S"""
  Clauses.
  ## Attributes

  * `a` (`:string`)
  """
  def d11(assigns), do: assigns

  @doc ~S"""
  ## Attributes

  * `a` (`:string`) - Defaults to `nil`.
  * `b` (`:boolean`) - Defaults to `false`.
  * `c` (`:any`) - Defaults to `%{x: 1}`.
  """
  def d12(assigns), do: assigns

  @doc ~S"""
  ## Attributes

  * `q` (`:string`)
  """
  def d19(assigns), do: assigns

  @doc ~S"""
  ## Attributes

  * `a` (`:boolean`) - Defaults to `false`. Must be one of `true`, or `false`.
  * `b` (`:any`) - Defaults to `nil`. Examples include `1`.
  * `c` (`:boolean`) - Defaults to `true`. Must be one of `true`, or `false`.
  * `d` (`:boolean`) - The d. Defaults to `false`. Must be one of `true`, or `false`.
  """
  def d20(assigns), do: assigns

  @doc ~S"""
  ## Attributes

  * `a` (`:string`) - One.

      Two
    Three

    Defaults to `"x"`.
  * `b` (`:string`) - One.
    Two

  ## Slots

  * `s` - One.

    Two

    Accepts attributes:

    * `x` (`:string`) - One.

      Two
   Must be one of `"a"`.
  """
  def d21(assigns), do: assigns

  @doc ~S"""
  ## Attributes

  * `a` (`:string`)
  """
  def d22(assigns), do: assigns

  @doc ~S"""
  ## Attributes

  * `a` (`:string`)
  """
  def d23(assigns), do: assigns

  @doc ~S"""
  ## Attributes

  * `a` (`:string`)
  """
  def d24(assigns), do: assigns

  def d25(assigns), do: assigns

  @doc ~S"""
  ## Attributes

  * `a` (`:string`)
  """
  def d27(assigns), do: assigns

  @doc ~S"""
  ## Attributes

  * `a` (`:list`) - Defaults to `[10, 50, 100]`.
  * `b` (`:list`) - Must be one of `[10, 50]`, or `[1]`.
  """
  def d28(assigns), do: assigns

  @doc ~S"""
  ## Attributes

  * `p` (`:string`)
  """
  def __hidden__(assigns), do: assigns
end
