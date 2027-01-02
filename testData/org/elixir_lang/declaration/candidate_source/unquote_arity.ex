defmodule Arities do
  def zero, do: 0
  def one(a), do: a
  def two(a, b), do: {a, b}

  defmacro dynamic(name) do
    quote do
      Arities.unquote(name)
      Arities.unquote(name)()
      Arities.unquote(name)(1, 2)
      Arities.unquote(name)(unquote_splicing(xs))
      Arities.unquote(name)(unquote_splicing([1, 2]))
    end
  end

  defmacro piped(piped) do
    quote do
      :x |> Arities.unquote(piped)
      :x |> Arities.unquote(piped)(1)
    end
  end

  defmacro blocks(block) do
    quote do
      Arities.unquote(block) do
        :ok
      end

      Arities.unquote(block)(1) do
        :ok
      end
    end
  end

  defmacro defined(defined) do
    quote do
      def call_it, do: Arities.unquote(defined)(1)
    end
  end
end

defmodule Unquoting do
  @spec spec(Arities.unquote(in_spec)()) :: :ok
  @type type :: Arities.unquote(in_type)()
  @callback callback(Arities.unquote(in_callback)()) :: :ok
  defguard guard(x) when x == Arities.unquote(in_defguard)()
  defdelegate delegate(x \\ Arities.unquote(in_defdelegate)()), to: Arities, as: :one

  def body, do: Arities.unquote(in_def)()
  defp private, do: Arities.unquote(in_defp)()
  defmacro macro, do: Arities.unquote(in_defmacro)()
  defmacrop private_macro, do: Arities.unquote(in_defmacrop)()
  def guarded(x) when x == Arities.unquote(in_a_guard)(), do: x
  def default(x \\ Arities.unquote(in_a_default)()), do: x
  def anonymous, do: fn -> Arities.unquote(in_an_fn)() end

  def in_place(x) do
    if x do
      Arities.unquote(in_an_if_in_a_def)()
    end

    for _ <- x do
      Arities.unquote(in_a_for_in_a_def)()
    end

    case x do
      _ -> Arities.unquote(in_a_case_in_a_def)()
    end
  end

  test "test" do
    Arities.unquote(in_a_test)()

    if true do
      Arities.unquote(in_an_if_in_a_test)()
    end
  end

  setup do
    Arities.unquote(in_a_setup)()
  end

  describe "describe" do
    test "test" do
      Arities.unquote(in_a_described_test)()
    end
  end
end

defmodule LeftAlone do
  defmacro bound(a) do
    quote bind_quoted: [a: a] do
      Arities.unquote(in_bind_quoted)()

      if a do
        Arities.unquote(in_an_if_in_bind_quoted)()
      end
    end
  end

  defmacro disabled(a) do
    quote unquote: false do
      Arities.unquote(in_unquote_false)()

      for _ <- a do
        Arities.unquote(in_a_for_in_unquote_false)()
      end

      case a do
        _ -> Arities.unquote(in_a_case_in_unquote_false)()
      end
    end
  end

  defmacro nested do
    quote do
      quote unquote: false do
        Arities.unquote(in_a_nested_unquote_false)()
      end

      quote(line: Arities.unquote(in_the_only_argument_of_a_nested_quote)(), do: :ok)

      quote do
        unquote(Arities.unquote(in_a_nested_unquote)())
      end
    end
  end

  defmacro template do
    quote do
      ~H"{Arities.unquote(in_a_sigil_in_a_quote)()}"
    end
  end
end

defmodule StillUnquoting do
  defmacro quoted(a) do
    quote do
      Arities.unquote(quoted_statement)()
      inspect(Arities.unquote(quoted_argument)())
      def quoted_def, do: Arities.unquote(in_a_quoted_def)()

      if a do
        Arities.unquote(in_a_quoted_if)()
      end

      quote line: Arities.unquote(in_a_nested_option)() do
        :ok
      end
    end
  end

  defmacro one_argument do
    quote(line: 1, do: Arities.unquote(in_the_do_of_a_quotes_only_argument)())
  end

  defmacro enabled(a) do
    quote bind_quoted: [a: a], unquote: true do
      Arities.unquote(in_unquote_true)()
    end
  end

  defmacro bound(a) do
    quote bind_quoted: [a: a] do
      @spec bound_spec(Arities.unquote(in_a_bound_spec)()) :: :ok
      def bound_def, do: Arities.unquote(in_a_bound_def)()
      defguard bound_guard(x) when x == Arities.unquote(in_a_bound_defguard)()
      defdelegate bound_delegate(x \\ Arities.unquote(in_a_bound_defdelegate)()), to: Arities, as: :one

      test "test" do
        Arities.unquote(in_a_bound_test)()
      end
    end
  end

  defmacro disabled do
    quote unquote: false do
      def disabled_def, do: Arities.unquote(in_a_disabled_def)()

      setup do
        Arities.unquote(in_a_disabled_setup)()
      end
    end
  end
end

defmodule StillLeftAlone do
  Arities.unquote(in_a_body)()
  @attribute Arities.unquote(in_an_attribute)()

  if Arities.unquote(in_a_condition)() do
    Arities.unquote(in_an_if_in_a_body)()
  end

  for x <- Arities.unquote(in_a_generator)() do
    Arities.unquote(in_a_for_in_a_body)()
  end

  case 1 do
    _ -> Arities.unquote(in_a_case_in_a_body)()
  end

  test Arities.unquote(in_a_tests_name)() do
    :ok
  end

  defmacro argument do
    quote do
      unquote(Arities.unquote(in_an_unquote)())
    end
  end

  def template(assigns), do: ~H"{Arities.unquote(in_a_sigil_in_a_def)()}"

  quote(line: Arities.unquote(in_the_only_argument_of_a_quote)(), do: :ok)

  def option do
    quote(line: Arities.unquote(in_the_only_argument_of_a_quote_in_a_def)(), do: :ok)
  end
end
