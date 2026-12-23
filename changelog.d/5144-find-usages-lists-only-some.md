### Bug Fixes
- **Find Usages lists every call written in a documentation example without logging "Injected range outside the file", and Rename writes the new name at each one, not elsewhere in the doc.** Refs [#5144](https://github.com/intellij-elixir/intellij-elixir/issues/5144).
- **Shift+F6 inside a documentation example, a `~H` template or another injected fragment opens the Rename dialog, since renaming in place there wrote the wrong text.** Refs [#5144](https://github.com/intellij-elixir/intellij-elixir/issues/5144).
- **A function, module or variable declared in a documentation example no longer stops being found after the file is edited.** Refs [#5144](https://github.com/intellij-elixir/intellij-elixir/issues/5144).
