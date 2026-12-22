### Bug Fixes

- **A template's block no longer shows syntax errors because of how its tags follow each other, so names bound in it resolve.** Examples are `<% x = 1 %>` directly after `do %>`, and `<% else %>` followed by `<% _ -> %>`. Refs [#3956](https://github.com/intellij-elixir/intellij-elixir/issues/3956).
