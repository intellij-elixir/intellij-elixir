# Regenerates resources/org/elixir_lang/annotator/unicode_security/identifiers-<unicode version>.tsv: which code points
# above 127 Elixir's tokenizer accepts in an identifier, and their augmented script sets, for every Unicode version
# the elixir-lang/elixir corpora in .github/ci-versions.json that ship IdentifierType.txt were built with. For every
# Unicode version a corpus without it was built with, it writes identifiers-<unicode version>-unrestricted.tsv, its
# classes without UTS #39's restriction and without script sets, which those releases do not check. Run it from the
# repository root:
#
#     mise exec -- elixir src/org/elixir_lang/annotator/unicode_security/generate.exs
#
# The tables are built the way lib/elixir/unicode/tokenizer.ex builds them, from that release's own Unicode files.
# verify.exs then checks each table against String.Tokenizer.tokenize/1 of every release that uses it, through
# `mise exec`, so every pair in the declaration must be installed in mise, Elixir as its build for that OTP release.
#
# It also writes gen/org/elixir_lang/annotator/unicode_security/IdentifierTables.kt, naming for each Unicode version
# after the oldest the ElixirLanguageFeature from which releases are built with it, which is how the plugin picks the
# table for a language level, and testData/org/elixir_lang/annotator/unicode_security/releases.tsv, the table each
# declared release reads. The union of every table's classes it writes twice, for the lexer: as identifiers-union.tsv
# and as gen/org/elixir_lang/annotator/unicode_security/IdentifierClasses.flex, which Elixir.flex includes.
#
# The table-building code is ported from lib/elixir/unicode/tokenizer.ex of elixir-lang/elixir, licensed under the
# Apache License, Version 2.0:
#
#     SPDX-FileCopyrightText: 2021 The Elixir Team
#     SPDX-FileCopyrightText: 2012 Plataformatec
unless Version.match?(System.version(), ">= 1.18.0") do
  raise "generate.exs needs Elixir 1.18 or later for JSON; this is #{System.version()}"
end

here = __DIR__
root = Path.expand("../../../../..", here)
declaration_path = List.first(System.argv()) || Path.join(root, ".github/ci-versions.json")
output_directory = Path.join(root, "resources/org/elixir_lang/annotator/unicode_security")
generated_directory = Path.join(root, "gen/org/elixir_lang/annotator/unicode_security")
verifier = Path.join(here, "verify.exs")
releases_path = Path.join(root, "testData/org/elixir_lang/annotator/unicode_security/releases.tsv")
elixir_git = "https://github.com/elixir-lang/elixir"
class_files = ~w(UnicodeData.txt PropList.txt)
# A release that restricts identifiers by UTS #39 ships these beside IdentifierType.txt, the restriction itself.
script_files = ~w(Scripts.txt ScriptExtensions.txt PropertyValueAliases.txt)

beam = declaration_path |> File.read!() |> JSON.decode!() |> Map.fetch!("beam")

releases =
  [beam["baseline"] | beam["additional"] || []]
  |> Enum.flat_map(fn pair ->
    for %{"git" => ^elixir_git, "sha" => sha} <- pair["corpus"] || [], do: {pair["elixir"], pair["otp"], sha}
  end)
  |> Enum.uniq_by(fn {elixir, _, _} -> elixir end)
  |> Enum.sort_by(fn {elixir, _, _} -> elixir end, Version)

{:ok, _} = Application.ensure_all_started(:inets)
{:ok, _} = Application.ensure_all_started(:ssl)

# The file's content, or nil when the release does not ship it.
download_shipped = fn sha, file ->
  url = ~c"https://raw.githubusercontent.com/elixir-lang/elixir/#{sha}/lib/elixir/unicode/#{file}"

  ssl = [
    verify: :verify_peer,
    cacerts: :public_key.cacerts_get(),
    customize_hostname_check: [match_fun: :public_key.pkix_verify_hostname_match_fun(:https)]
  ]

  case :httpc.request(:get, {url, []}, [ssl: ssl, timeout: 300_000], body_format: :binary) do
    {:ok, {{_, 200, _}, _, body}} -> body
    {:ok, {{_, 404, _}, _, _}} -> nil
    other -> raise "could not download #{url}: #{inspect(other)}"
  end
end

download = fn sha, file ->
  download_shipped.(sha, file) || raise "elixir-lang/elixir@#{sha} does not ship lib/elixir/unicode/#{file}"
end

# The Unicode version a release was built with, from its PropList.txt, which every release ships.
unicode_version = fn prop_list ->
  [_, unicode] = Regex.run(~r/^# PropList-(\d+\.\d+)\.\d+\.txt/, prop_list)
  unicode
end

# A Unicode version as a Version, to sort by with the Version sorter.
unicode_order = &Version.parse!(&1 <> ".0")

lines = fn content -> String.split(content, ["\r\n", "\n"], trim: true) end

range_to_codepoints = fn range ->
  case :binary.split(String.trim(range), "..") do
    [a] -> [String.to_integer(a, 16)]
    [a, b] -> Enum.to_list(String.to_integer(a, 16)..String.to_integer(b, 16))
  end
end

# Each script and each of `all`'s code points' augmented script set, as indexes into the scripts; a code point with
# none is in every script.
script_sets = fn sources, all ->
  script_aliases =
    sources["PropertyValueAliases.txt"]
    |> lines.()
    |> Enum.flat_map(fn line ->
      case String.split(line, [";", " "], trim: true) do
        ["sc", short, long | _] -> [{short, long}]
        _ -> []
      end
    end)
    |> Map.new()

  codepoints_to_scripts = fn file, aliases ->
    sources[file]
    |> lines.()
    |> Enum.flat_map(fn line ->
      with [range, scripts_with_comments] <- :binary.split(line, ";"),
           [scripts, _comments] <- :binary.split(scripts_with_comments, "#"),
           scripts = scripts |> String.split(" ", trim: true) |> Enum.map(&Map.get(aliases, &1, &1)) do
        for codepoint <- range_to_codepoints.(range),
            MapSet.member?(all, codepoint) and "Common" not in scripts and "Inherited" not in scripts,
            do: {codepoint, scripts}
      else
        _ -> []
      end
    end)
  end

  all_codepoints_to_scripts =
    codepoints_to_scripts.("Scripts.txt", %{}) ++ codepoints_to_scripts.("ScriptExtensions.txt", script_aliases)

  all_scripts =
    all_codepoints_to_scripts
    |> Enum.flat_map(&elem(&1, 1))
    |> Enum.uniq()
    |> then(&(["Han with Bopomofo", "Japanese", "Korean"] ++ &1))

  sorted_scripts = ["Latin" | all_scripts |> List.delete("Latin") |> Enum.sort()]
  index = sorted_scripts |> Enum.with_index() |> Map.new()
  script_mask = fn script -> MapSet.new([Map.fetch!(index, script)]) end

  augmentation_rules = %{
    "Han" => ["Han with Bopomofo", "Japanese", "Korean"],
    "Hiragana" => ["Japanese"],
    "Katakana" => ["Japanese"],
    "Hangul" => ["Korean"],
    "Bopomofo" => ["Han with Bopomofo"]
  }

  masks =
    Map.new(sorted_scripts, fn script ->
      additions = Map.get(augmentation_rules, script, [])
      {script, Enum.reduce(additions, script_mask.(script), &MapSet.union(script_mask.(&1), &2))}
    end)

  codepoint_masks =
    for {codepoint, scripts} <- all_codepoints_to_scripts, into: %{} do
      {codepoint, scripts |> Enum.map(&Map.fetch!(masks, &1)) |> Enum.reduce(MapSet.new(), &MapSet.union/2)}
    end

  # The µ => μ normalization: the union with Common µ makes μ's script set the top.
  union = fn
    :top, _ -> :top
    _, :top -> :top
    left, right -> MapSet.union(left, right)
  end

  codepoint_masks = Map.put(codepoint_masks, ?μ, union.(Map.get(codepoint_masks, ?µ, :top), Map.get(codepoint_masks, ?μ, :top)))

  {sorted_scripts, codepoint_masks}
end

# Consecutive code points with the same classes and script set as `{first, last, classes, scriptset}` rows.
ranges = fn codepoint_rows ->
  Enum.chunk_while(
    codepoint_rows,
    nil,
    fn
      {codepoint, classes, scriptset}, {first, last, classes, scriptset} when codepoint == last + 1 ->
        {:cont, {first, codepoint, classes, scriptset}}

      {codepoint, classes, scriptset}, nil ->
        {:cont, {codepoint, codepoint, classes, scriptset}}

      {codepoint, classes, scriptset}, range ->
        {:cont, range, {codepoint, codepoint, classes, scriptset}}
    end,
    fn
      nil -> {:cont, nil}
      range -> {:cont, range, nil}
    end
  )
end

# Mirrors the table-building half of lib/elixir/unicode/tokenizer.ex. Its classes are built the same way from 1.11 to
# 1.20; from 1.14 restricted characters are dropped and script sets added.
build = fn sources, restrict? ->
  {letter_uptitlecase, start, continue, _} =
    sources["UnicodeData.txt"]
    |> lines.()
    |> Enum.reduce({[], [], [], nil}, fn line, {letter_uptitlecase, start, continue, first} ->
      [codepoint, line] = :binary.split(line, ";")
      [name, line] = :binary.split(line, ";")
      [category, _] = :binary.split(line, ";")

      {codepoints, first} =
        case name do
          "<" <> _ when is_integer(first) ->
            last = String.to_integer(codepoint, 16)
            {Enum.to_list(last..first//-1), nil}

          "<" <> _ ->
            first = String.to_integer(codepoint, 16)
            {[first], first + 1}

          _ ->
            {[String.to_integer(codepoint, 16)], nil}
        end

      cond do
        category in ~w(Lu Lt) -> {codepoints ++ letter_uptitlecase, start, continue, first}
        category in ~w(Ll Lm Lo Nl) -> {letter_uptitlecase, codepoints ++ start, continue, first}
        category in ~w(Mn Mc Nd Pc) -> {letter_uptitlecase, start, codepoints ++ continue, first}
        true -> {letter_uptitlecase, start, continue, first}
      end
    end)

  {start, continue, patterns} =
    sources["PropList.txt"]
    |> lines.()
    |> Enum.reduce({start, continue, []}, fn line, acc ->
      [range | category] = :binary.split(line, ";")

      pos =
        case category do
          [" Other_ID_Start" <> _] -> 0
          [" Other_ID_Continue" <> _] -> 1
          [" Pattern_White_Space" <> _] -> 2
          [" Pattern_Syntax" <> _] -> 2
          _ -> -1
        end

      if pos >= 0, do: put_elem(acc, pos, range_to_codepoints.(range) ++ elem(acc, pos)), else: acc
    end)

  restricted =
    if restrict? do
      sources["IdentifierType.txt"]
      |> lines.()
      |> Enum.flat_map(fn line ->
        with [range, type_with_comments] <- :binary.split(line, ";"),
             [types, _comments] <- :binary.split(type_with_comments, "#"),
             types = String.split(types, " ", trim: true),
             false <- "Inclusion" in types or "Recommended" in types do
          range_to_codepoints.(range)
        else
          _ -> []
        end
      end)
      |> MapSet.new()
    else
      MapSet.new()
    end

  keep = fn codepoints ->
    patterns = MapSet.new(patterns)
    codepoints |> Enum.reject(&(&1 <= 127 or MapSet.member?(patterns, &1) or MapSet.member?(restricted, &1))) |> MapSet.new()
  end

  upper = keep.(letter_uptitlecase)
  start = keep.(start)
  continue = keep.(continue)
  all = upper |> MapSet.union(start) |> MapSet.union(continue)

  {sorted_scripts, codepoint_masks} = if restrict?, do: script_sets.(sources, all), else: {[], %{}}

  rows =
    all
    |> Enum.sort()
    |> Enum.map(fn codepoint ->
      classes =
        [{upper, "u"}, {start, "s"}, {continue, "c"}]
        |> Enum.filter(fn {set, _} -> MapSet.member?(set, codepoint) end)
        |> Enum.map_join(fn {_, letter} -> letter end)

      scriptset =
        case Map.get(codepoint_masks, codepoint, :top) do
          :top -> "*"
          set -> set |> Enum.sort() |> Enum.join(",")
        end

      {codepoint, classes, scriptset}
    end)
    |> ranges.()

  {sorted_scripts, rows}
end

# Each table as {name, Unicode version, restricted?, releases}: the releases that ship IdentifierType.txt or not, by the
# Unicode version in their own PropList.txt, unrestricted first, then oldest first.
named_tables =
  releases
  |> Enum.map(fn {elixir, otp, sha} ->
    class_sources = Map.new(class_files, &{&1, download.(sha, &1)})

    {restrict?, sources} =
      case download_shipped.(sha, "IdentifierType.txt") do
        nil ->
          {false, class_sources}

        identifier_type ->
          script_sources = Map.new(script_files, &{&1, download.(sha, &1)})
          {true, class_sources |> Map.merge(script_sources) |> Map.put("IdentifierType.txt", identifier_type)}
      end

    {{restrict?, unicode_version.(sources["PropList.txt"])}, {elixir, otp, sha, sources}}
  end)
  |> Enum.group_by(&elem(&1, 0), &elem(&1, 1))
  |> Enum.sort_by(fn {{_, unicode}, _} -> unicode_order.(unicode) end, Version)
  |> Enum.sort_by(fn {{restrict?, _}, _} -> restrict? end)
  |> Enum.map(fn {{restrict?, unicode}, users} ->
    {if(restrict?, do: unicode, else: "#{unicode}-unrestricted"), unicode, restrict?, users}
  end)

File.mkdir_p!(output_directory)

write_rows = fn path, header, scripts, rows ->
  File.write!(path, [
    header,
    "#\n",
    "#     <first code point>\\t<last code point>\\t<u upper, s start, c continue>\\t<script set: indexes into scripts, or * for all>\n",
    Enum.join(["scripts" | scripts], "\t"),
    "\n",
    Enum.map(rows, fn {first, last, classes, scriptset} ->
      [Integer.to_string(first, 16), ?\t, Integer.to_string(last, 16), ?\t, classes, ?\t, scriptset, ?\n]
    end)
  ])
end

# Writes the table of `users`' sources, restricted or not, as `name`, checks it under each of them, and returns its rows.
write_table = fn name, [{_, _, sha, sources} | _] = users, restrict? ->
  if users |> Enum.map(fn {_, _, _, sources} -> sources end) |> Enum.uniq() |> length() > 1 do
    raise "the releases of table #{name} ship different Unicode files: #{Enum.map_join(users, ", ", &elem(&1, 0))}"
  end

  {scripts, rows} = build.(sources, restrict?)
  path = Path.join(output_directory, "identifiers-#{name}.tsv")

  write_rows.(
    path,
    [
      "# Generated by src/org/elixir_lang/annotator/unicode_security/generate.exs from #{elixir_git}/tree/#{sha}/lib/elixir/unicode\n",
      "# for Elixir #{Enum.map_join(users, ", ", &elem(&1, 0))}. Do not edit.\n"
    ],
    scripts,
    rows
  )

  IO.puts("Unicode #{name}: #{length(rows)} ranges, #{length(scripts)} scripts -> #{Path.relative_to(path, root)}")

  for {elixir, otp, _sha, _sources} <- users do
    # A bare elixir@<version> is whichever build mise picks, which may need a newer OTP than the pair's.
    elixir_build = "elixir@#{elixir}-otp-#{otp |> String.split(".") |> hd()}"

    case System.cmd("mise", ["exec", elixir_build, "erlang@#{otp}", "--", "elixir", verifier, path], stderr_to_stdout: true) do
      {log, 0} -> IO.write("  Elixir #{elixir}: " <> log)
      {log, status} -> raise "verify.exs under Elixir #{elixir} / OTP #{otp} exited #{status}:\n#{log}"
    end
  end

  rows
end

tables = for {name, _unicode, restrict?, users} <- named_tables, do: write_table.(name, users, restrict?)

# The lexer's classes: each code point with every class any table gives it, so that the lexer reads every name some
# release accepts as one token and leaves each release's own classes to the annotators.
union =
  for rows <- tables, {first, last, classes, _} <- rows, codepoint <- first..last do
    {codepoint, classes}
  end
  |> Enum.group_by(&elem(&1, 0), &elem(&1, 1))
  |> Enum.sort()
  |> Enum.map(fn {codepoint, classes} ->
    letters = Enum.join(classes)
    {codepoint, ~w(u s c) |> Enum.filter(&String.contains?(letters, &1)) |> Enum.join(), "*"}
  end)
  |> ranges.()

union_path = Path.join(output_directory, "identifiers-union.tsv")

write_rows.(
  union_path,
  [
    "# Generated by src/org/elixir_lang/annotator/unicode_security/generate.exs: each code point with every class any\n",
    "# table beside this file gives it, which the lexer reads. Do not edit.\n"
  ],
  [],
  union
)

IO.puts("Union: #{length(union)} ranges -> #{Path.relative_to(union_path, root)}")

File.mkdir_p!(Path.dirname(releases_path))

File.write!(releases_path, [
  "# Generated by src/org/elixir_lang/annotator/unicode_security/generate.exs from .github/ci-versions.json. Do not edit.\n",
  "#\n",
  "#     <Elixir release>\\t<Unicode version of its table>\\t<restricted, or unrestricted before UTS #39's restriction>\n",
  for {_name, unicode, restrict?, users} <- named_tables, {elixir, _otp, _sha, _sources} <- users do
    "#{elixir}\t#{unicode}\t#{if restrict?, do: "restricted", else: "unrestricted"}\n"
  end
])

[oldest | newer] =
  named_tables
  |> Enum.map(&elem(&1, 1))
  |> Enum.uniq()
  |> Enum.sort_by(unicode_order, Version)

File.mkdir_p!(generated_directory)

File.write!(Path.join(generated_directory, "IdentifierTables.kt"), [
  "// Generated by src/org/elixir_lang/annotator/unicode_security/generate.exs. Do not edit.\n",
  "package org.elixir_lang.annotator.unicode_security\n",
  "\n",
  "import org.elixir_lang.language_level.ElixirLanguageFeature\n",
  "\n",
  "/** Each Unicode version after the oldest, newest first, by the feature from which releases are built with it. */\n",
  "internal val IDENTIFIER_TABLE_UNICODE_VERSIONS: List<Pair<ElixirLanguageFeature, String>> = listOf(\n",
  for unicode <- Enum.reverse(newer) do
    "    ElixirLanguageFeature.UNICODE_#{String.replace(unicode, ".", "_")}_TABLES to \"#{unicode}\",\n"
  end,
  ")\n",
  "\n",
  "/** The Unicode version a release before every feature above reads: the oldest declared release's. */\n",
  "internal const val OLDEST_IDENTIFIER_TABLE_UNICODE_VERSION = \"#{oldest}\"\n"
])

flex_character = fn codepoint -> "\\u{" <> (codepoint |> Integer.to_string(16) |> String.pad_leading(4, "0")) <> "}" end

File.write!(Path.join(generated_directory, "IdentifierClasses.flex"), [
  "/* Generated by src/org/elixir_lang/annotator/unicode_security/generate.exs from identifiers-union.tsv. Do not edit. */\n",
  for {macro, letter} <- [{"IDENTIFIER_UPPER", "u"}, {"IDENTIFIER_START", "s"}, {"IDENTIFIER_CONTINUE", "c"}] do
    members =
      for {first, last, classes, _} <- union, String.contains?(classes, letter), codepoint <- first..last do
        {codepoint, letter, "*"}
      end
      |> ranges.()
      |> Enum.map(fn
        {codepoint, codepoint, _, _} -> flex_character.(codepoint)
        {first, last, _, _} -> [flex_character.(first), ?-, flex_character.(last)]
      end)

    [macro, " = [", members, "]\n"]
  end
])

copyrights = fn sources ->
  sources
  |> Map.values()
  |> Enum.flat_map(&Regex.scan(~r/^# (© \d{4} Unicode®, Inc\.)\r?$/mu, &1, capture: :all_but_first))
  |> List.flatten()
  |> Enum.uniq()
  |> Enum.join(", ")
end

unicode_license = """
UNICODE LICENSE V3

COPYRIGHT AND PERMISSION NOTICE

Copyright © 1991-2026 Unicode, Inc.

NOTICE TO USER: Carefully read the following legal agreement. BY
DOWNLOADING, INSTALLING, COPYING OR OTHERWISE USING DATA FILES, AND/OR
SOFTWARE, YOU UNEQUIVOCALLY ACCEPT, AND AGREE TO BE BOUND BY, ALL OF THE
TERMS AND CONDITIONS OF THIS AGREEMENT. IF YOU DO NOT AGREE, DO NOT
DOWNLOAD, INSTALL, COPY, DISTRIBUTE OR USE THE DATA FILES OR SOFTWARE.

Permission is hereby granted, free of charge, to any person obtaining a
copy of data files and any associated documentation (the "Data Files") or
software and any associated documentation (the "Software") to deal in the
Data Files or Software without restriction, including without limitation
the rights to use, copy, modify, merge, publish, distribute, and/or sell
copies of the Data Files or Software, and to permit persons to whom the
Data Files or Software are furnished to do so, provided that either (a)
this copyright and permission notice appear with all copies of the Data
Files or Software, or (b) this copyright and permission notice appear in
associated Documentation.

THE DATA FILES AND SOFTWARE ARE PROVIDED "AS IS", WITHOUT WARRANTY OF ANY
KIND, EXPRESS OR IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF
MERCHANTABILITY, FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT OF
THIRD PARTY RIGHTS.

IN NO EVENT SHALL THE COPYRIGHT HOLDER OR HOLDERS INCLUDED IN THIS NOTICE
BE LIABLE FOR ANY CLAIM, OR ANY SPECIAL INDIRECT OR CONSEQUENTIAL DAMAGES,
OR ANY DAMAGES WHATSOEVER RESULTING FROM LOSS OF USE, DATA OR PROFITS,
WHETHER IN AN ACTION OF CONTRACT, NEGLIGENCE OR OTHER TORTIOUS ACTION,
ARISING OUT OF OR IN CONNECTION WITH THE USE OR PERFORMANCE OF THE DATA
FILES OR SOFTWARE.

Except as contained in this notice, the name of a copyright holder shall
not be used in advertising or otherwise to promote the sale, use or other
dealings in these Data Files or Software without prior written
authorization of the copyright holder.
"""

File.write!(Path.join(output_directory, "NOTICE.md"), [
  """
  # Unicode data for Elixir's identifier rules

  Each `identifiers-<Unicode version>.tsv` beside this file lists the code points above 127 that Elixir's tokenizer
  accepts in an identifier, with their script sets, for one Unicode version. Each
  `identifiers-<Unicode version>-unrestricted.tsv` lists them without UTS #39's restriction or script sets, as releases
  before 1.14 accept them. `identifiers-union.tsv` gives each code point every class any of those tables gives it,
  without script sets, for the lexer. They were derived by
  `src/org/elixir_lang/annotator/unicode_security/generate.exs`, which also writes this file, from the Unicode
  Character Database files in `lib/elixir/unicode/` of
  #{elixir_git},
  with a port of the table-building part of that repository's `lib/elixir/unicode/tokenizer.ex`. That file is
  copyright 2021 The Elixir Team and 2012 Plataformatec, and licensed under the Apache License, Version 2.0, the
  licence of this repository (`LICENSE`). The Unicode data is licensed under the Unicode License v3 below.

  ## Sources

  | Table | Elixir | Commit | Copyright |
  |---|---|---|---|
  """,
  for {name, _unicode, _restrict?, [{_, _, sha, sources} | _] = users} <- named_tables do
    "| `identifiers-#{name}.tsv` | #{Enum.map_join(users, ", ", &elem(&1, 0))} | [`#{sha}`](#{elixir_git}/tree/#{sha}) | #{copyrights.(sources)} |\n"
  end,
  "\n## Unicode License v3\n\n",
  unicode_license |> String.trim_trailing() |> String.split("\n") |> Enum.map_join("\n", &String.trim_trailing("    " <> &1)),
  "\n"
])
