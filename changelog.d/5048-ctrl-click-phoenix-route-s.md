### Threading / Platform Hygiene

- **With "Run the expander" on, the expander keeps, for each route of a Phoenix router, the call in the router that wrote it and the nodes its module and action were written in, so that a later release can make Ctrl-Click on a route's controller, LiveView or action go to what it names.** Refs [#5048](https://github.com/intellij-elixir/intellij-elixir/issues/5048).
