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
