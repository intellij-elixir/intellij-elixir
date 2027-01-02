# Compiles each row with Elixir and prints the protocol its `defimpl` persisted: `name<TAB>protocol`.
Code.compiler_options(ignore_module_conflict: true)
dir = __DIR__
preamble = File.read!(Path.join(dir, "preamble.ex"))
beam = fn modules -> for {module, binary} <- modules do
    {:ok, {_, [attributes: attributes]}} = :beam_lib.chunks(binary, [:attributes])
    {module, attributes[:__impl__] || attributes[:protocol_impl]}
  end
end
ExUnit.start(autorun: false)
only = System.argv()
File.read!(Path.join(dir, "rows.txt"))
|> String.split(~r/^### /m, trim: true)
|> Enum.map(fn row -> [name, code] = String.split(row, "\n", parts: 2); {String.trim_trailing(name, " ?"), code} end)
|> Enum.filter(fn {name, _} -> only == [] or name in only end)
|> Enum.each(fn {name, code} ->
  {result, output} = ExUnit.CaptureIO.with_io(:stderr, fn ->
    ExUnit.CaptureIO.with_io(fn ->
      try do
        Code.compile_file(Path.join(dir, "support.ex"))
        modules = Code.compile_string(preamble <> code, "row.ex")
        modules = modules ++ (if function_exported?(Row, :run, 0) do
          me = self()
          Row.run() |> case do {:module, m, b, _} -> [{m, b}]; other -> send(me, other); [] end
        else [] end)
        for {_, impl} when impl != nil <- beam.(modules), impl = List.flatten(impl), impl[:for] in [Here, Row], impl[:protocol] != nil, do: impl[:protocol]
      rescue e -> {:error, Exception.message(e)}
      end
    end) |> elem(0)
  end)
  text = case result do
    [one] -> inspect(one)
    {:error, m} -> "ERROR " <> String.replace(m <> " " <> output, "\n", " ") 
    other -> "ODD " <> inspect(other)
  end
  for m <- [Row, Caller, Row.P], do: (:code.purge(m); :code.delete(m))
  IO.puts(name <> "\t" <> text)
end)
