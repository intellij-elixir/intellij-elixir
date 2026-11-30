# expo's PO parser

`expo_po_parser.yrl` is `src/expo_po_parser.yrl` of expo 1.1.1, as published on Hex (https://hex.pm/packages/expo/1.1.1,
source https://github.com/elixir-gettext/expo/tree/v1.1.1). expo is licensed under the Apache License, Version 2.0, the
licence of this repository (`LICENSE`).

The file is unchanged. `InterpreterTest` renames the modules it names, `Expo.Message.Singular` and
`Expo.Message.Plural`, in a copy it builds with `yecc`, so each test row builds its own parser.
