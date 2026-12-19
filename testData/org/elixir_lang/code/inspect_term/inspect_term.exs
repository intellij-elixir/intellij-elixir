# Prints InspectTermTest's rows for the running Elixir: each row's name, its term as base 64 external term format, and
# what `inspect/1` writes for it, in base 64 too, since some rows write invisible characters. Run from the repository
# root, once per leg, into the file the test reads:
#
#     mise exec elixir@1.20.4-otp-29 erlang@29.0.6 -- elixir testData/org/elixir_lang/code/inspect_term/inspect_term.exs > testData/org/elixir_lang/code/inspect_term/1.20.4-otp-29.tsv
#     mise exec elixir@1.11.4-otp-24 erlang@24.3.4.6 -- elixir testData/org/elixir_lang/code/inspect_term/inspect_term.exs > testData/org/elixir_lang/code/inspect_term/1.11.4-otp-24.tsv
#
# A row whose syntax an older Elixir lacks is built through `Code.eval_string/1`, and left out there.

defmodule InspectTerm.User do
  defstruct [:b, :a]
end

since = fn name, version, source ->
  if Version.match?(System.version(), ">= #{version}") do
    {term, _} = Code.eval_string(source)
    [{name, term}]
  else
    []
  end
end

rows =
  [
    integer: 42,
    big_integer: 123_456_789_012_345_678_901_234_567_890,
    negative_integer: -7,
    float: 0.1,
    float_exponent: 1.0e-5,
    float_small_fixed: 1.0e-4,
    float_small_two_digits: 5.0e-4,
    float_fraction: 123_456.789,
    negative_float: -2.5,
    zero_float: 0.0,
    negative_zero_float: -0.0,
    integral_float: 3.0,
    integral_float_big: 1.0e15,
    integral_float_2_53: 9_007_199_254_740_992.0,
    float_1e16: 1.0e16,
    float_1_5e16: 1.5e16,
    float_1e21: 1.0e21,
    float_e19: 12_345_678_901_234_567_890.0,
    float_sum: 0.1 + 0.2,
    float_min: 5.0e-324,
    float_max: 1.7976931348623157e308,
    float_hundred_and_half: 100.5,
    float_1e_minus_10: 1.0e-10,
    atom: :foo,
    quoted_atom: :"foo bar",
    alias: String,
    nested_alias: InspectTerm.User,
    erlang_module: :erlang,
    nil_atom: nil,
    true_atom: true,
    operator: :+,
    binary: "hello",
    binary_escapes: "a\nb\"c\\d\e",
    binary_special: "a\u00A0b\u200Bc\uFEFF",
    binary_interpolation: "\#{x}",
    binary_unicode: "héllo ✓",
    non_utf8_binary: <<255, 1>>,
    overlong_utf8_binary: <<0xC0, 0x80>>,
    surrogate_utf8_binary: <<0xED, 0xA0, 0x80>>,
    truncated_utf8_binary: <<0xE2, 0x82>>,
    empty_binary: "",
    bitstring: <<1::3>>,
    bitstring_bytes: <<1, 2::4>>,
    charlist: [?a, ?b, ?c],
    charlist_escapes: [?a, ?\n, ?", ?'],
    charlist_interpolation: [?#, ?{, ?x, ?}],
    non_printable_list: [0, 1],
    unicode_list: [0xE9],
    empty_list: [],
    list: [1, 2, 3],
    nested_list: [[1], [2, [3]]],
    improper_list: [1 | 2],
    improper_charlist: [?a | ?b],
    keyword: [a: 1, b: 2],
    keyword_quoted_key: ["foo bar": 1, "a-b": 2],
    alias_key_tuple: [{Foo, 1}],
    keyword_operator_key: ["+": 1],
    keyword_dot_key: [{:., 1}],
    tuple: {1, :a},
    empty_tuple: {},
    pair_list: [{1, 2}],
    map_atom_key: %{a: 1},
    map_atom_keys: %{a: 1, b: 2},
    map_mixed_keys: %{1 => :a, "b" => 2},
    map_number_keys: %{2 => 1, 1.0 => 2, 1 => 3},
    map_one_atom_among_others: %{:a => 1, 2 => 3, "c" => 4},
    map_tuple_keys: %{{:b, 1} => 1, {:a, 2} => 2},
    map_alias_key: %{Foo => 1},
    empty_map: %{},
    map_33_keys: Map.new(1..33, &{&1, &1}),
    nested_map: %{a: %{b: [1]}},
    range: 1..10,
    range_descending_legacy: Range.new(10, 1),
    range_extra_key: Map.put(1..3, :extra, 0),
    capture: &:erlang.abs/1,
    capture_elixir: &String.upcase/1,
    capture_operator: &Kernel.+/2,
    anonymous_fun: fn -> :ok end,
    user_struct: struct(InspectTerm.User, b: 1, a: 2),
    regex: ~r/a+/,
    mapset: MapSet.new([1, 2]),
    date: ~D[2024-01-02],
    list_51: Enum.to_list(1..51),
    list_201: Enum.to_list(1..201),
    deep_list_60: Enum.reduce(1..60, [], fn _, acc -> [acc] end),
    long_binary: String.duplicate("a", 5000)
  ] ++
    since.(:range_step, "1.12.0", "1..10//2") ++
    since.(:range_descending, "1.12.0", "10..1//-1") ++
    since.(:range_empty_ascending_step, "1.12.0", "10..1//1")

# Floats from random bits, every exponent alike, and short decimals at every scale, from a fixed seed.
:rand.seed(:exsss, {4708, 12, 2})

random_bits =
  Stream.repeatedly(fn -> <<:rand.uniform(0xFFFFFFFFFFFFFFFF)::64>> end)
  |> Stream.flat_map(fn
    <<float::float-64>> -> [float]
    _not_finite -> []
  end)
  |> Enum.take(300)

short_decimals =
  for _ <- 1..300 do
    :rand.uniform(99_999) * :math.pow(10, :rand.uniform(60) - 30)
  end

rows =
  rows ++
    Enum.map(Enum.with_index(random_bits ++ short_decimals), fn {float, index} -> {:"random_float_#{index}", float} end)

for {name, term} <- rows do
  IO.puts("#{name}\t#{Base.encode64(:erlang.term_to_binary(term))}\t#{Base.encode64(inspect(term))}")
end
