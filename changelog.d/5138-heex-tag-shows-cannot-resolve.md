### Bug Fixes

- **HEEx reads `{` as Phoenix does in start tags, comments, doctypes and `phx-no-curly-interpolation` bodies, so `<script src={~p"/assets/js/app.js"}>` no longer reports "Cannot resolve file".** Refs [#5138](https://github.com/intellij-elixir/intellij-elixir/issues/5138).
