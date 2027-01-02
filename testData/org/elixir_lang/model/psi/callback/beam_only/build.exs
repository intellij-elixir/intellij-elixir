# Behaviours and their implementations, read as `.beam`s with no source. `ebin` is one library; `source` is that
# library's source folder for the tests that attach the source of the behaviours it holds.
# `BeamOnly.Before115` is compiled before debug info had `impls`, and `ebin_protocol_impl` holds a `defimpl` as Elixir
# recorded it before 1.12, under `protocol_impl`.
#
# Run in a copy of this folder at `/tmp/beam_only`, as a `.beam` holds the path it was compiled in, each line with the
# Elixir the checked-in beams were compiled with:
#
#     mise exec elixir@1.20.4-otp-29 erlang@29.0.6 -- elixir build.exs ebin source/behaviour.ex source/written.ex implementations.ex shown.ex
#     mise exec elixir@1.14.5-otp-26 erlang@26.2.5.21 -- elixir build.exs ebin before_115.ex
#     mise exec elixir@1.11.4-otp-24 erlang@24.3.4.17 -- elixir build.exs ebin_protocol_impl shown.ex
#
# then delete `ebin_protocol_impl/Elixir.BeamOnly.Shown.beam`.
[directory | sources] = System.argv()

for source <- sources, {module, binary} <- Code.compile_string(File.read!(source), source) do
  File.write!(Path.join(directory, "#{module}.beam"), binary)
end
