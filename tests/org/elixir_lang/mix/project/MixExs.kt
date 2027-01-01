package org.elixir_lang.mix.project

/** A `mix.exs` of one app, [app]. */
internal fun mixExs(app: String): String = """
    defmodule App.MixProject do
      use Mix.Project

      def project do
        [app: :$app, version: "0.1.0"]
      end
    end
""".trimIndent()

/** A `mix.exs` of one app, `:test_app`. */
internal val MIX_EXS = mixExs("test_app")

/** A `mix.exs` whose `project/0` returns [keywords]. */
internal fun mixExsReturning(keywords: String): String =
    "defmodule Project.MixProject do\n  use Mix.Project\n\n  def project, do: $keywords\nend\n"

/** The `mix.exs` of an umbrella whose apps are under `apps`, as `mix new --umbrella` writes it. */
internal val UMBRELLA_MIX_EXS = mixExsReturning("[apps_path: \"apps\"]")

/** A `mix.exs` whose `project/0` gives [keyword], calling the functions [clauses] define. */
internal fun mixExsCalling(keyword: String, clauses: String): String =
    "defmodule Project.MixProject do\n  use Mix.Project\n\n  def project, do: [app: :a, $keyword]\n\n  $clauses\nend\n"

/** A `mix.exs` whose `elixirc_paths:` are those `mix phx.new` writes, with [keywords] beside them. */
internal fun phoenixMixExs(vararg keywords: String): String = mixExsCalling(
    (listOf("elixirc_paths: elixirc_paths(Mix.env())") + keywords).joinToString(),
    "defp elixirc_paths(:test), do: [\"lib\", \"test/support\"]\n  defp elixirc_paths(_), do: [\"lib\"]",
)

/** The files of the Mix project [app] in the folder [path], by path: its `mix.exs`, and the README and `lib` that `mix new` adds. */
internal fun mixProject(path: String, app: String = path.substringAfterLast('/'), mixExs: String = mixExs(app)): Array<Pair<String, String>> =
    arrayOf("$path/mix.exs" to mixExs, "$path/README.md" to "# $app\n", "$path/lib/$app.ex" to "")
