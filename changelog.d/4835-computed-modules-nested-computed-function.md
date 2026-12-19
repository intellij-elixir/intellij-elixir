### Bug Fixes

- **Go To Implementation at a call of a protocol's function, or at a compiled protocol's decompiled `def`, finds its implementations; completion and Go to Symbol offer `Kernel`'s `..//`, where completion after `Kernel.` offered `//`, and Go To Declaration at the `//` of `first..last//step` lands on it, the structure view lists a computed `@spec` with the function it specifies, and `defmacro @expr`'s `@` and `defmacro (..)`'s `..` are highlighted as the macro's name.** Fixes [#4835](https://github.com/intellij-elixir/intellij-elixir/issues/4835).
