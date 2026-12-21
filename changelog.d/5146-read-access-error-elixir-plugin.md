### Bug Fixes

- **Running JetBrains AI's next edits after an editor action no longer raises a read access error from the Elixir plugin.** Refs [#5146](https://github.com/intellij-elixir/intellij-elixir/issues/5146).
- **A dependency option in `mix.exs` that the plugin doesn't use, such as `version:`, is no longer reported as an IDE error.** Refs [#5147](https://github.com/intellij-elixir/intellij-elixir/issues/5147).
- **Deleting or moving a project folder while the plugin is reading it no longer raises an error.** Refs [#5148](https://github.com/intellij-elixir/intellij-elixir/issues/5148).
- **Adding or removing a breakpoint in an EEx file while debugging no longer raises a read access error.** Refs [#5149](https://github.com/intellij-elixir/intellij-elixir/issues/5149).
- **A breakpoint in an EEx template now finds its module when the template is in a subfolder on Windows, or outside its module's folder.** Refs [#5149](https://github.com/intellij-elixir/intellij-elixir/issues/5149).
