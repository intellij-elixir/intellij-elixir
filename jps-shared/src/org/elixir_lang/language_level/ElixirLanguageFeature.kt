@file:OptIn(ReleaseVersionRead::class)

package org.elixir_lang.language_level

import com.intellij.util.text.SemVer
import org.elixir_lang.sdk.erlang.Release

/**
 * What Elixir does in a window of releases that the plugin has to follow when parsing, quoting, checking or expanding
 * code, or running Elixir's tools.
 *
 * Code outside this enum and [ElixirLanguageLevel] asks [isSufficient], or `ElixirLanguageLevelResolver.isAvailable`
 * for an element, rather than comparing versions. A window is half-open: an entry applies from [sinceElixir] up to, but
 * not including, [removedInElixir], and from [sinceOtp] on the Erlang/OTP running Elixir. Each Elixir boundary is the
 * first Elixir tag that shipped the change, pre-releases included, since a pre-release sorts before its release. A
 * behaviour that is not one window is two entries.
 */
enum class ElixirLanguageFeature(
    sinceElixir: String? = null,
    removedInElixir: String? = null,
    sinceOtp: String? = null,
) {
    /**
     * A `\` ending a line survives extraction into the buffer: a sigil then keeps the backslash and newline, since
     * sigil parts skip `unescape_tokens`, while a plain string or heredoc unescapes them away and is left with an empty
     * segment. Before it, `\<newline>` in an interpolating sigil or a quoted remote call name was consumed; `~S` is
     * unaffected.
     *
     * `elixir-lang/elixir@8c29984ed`, first released in v1.12.0-rc.0.
     */
    ESCAPED_NEWLINE_KEPT_IN_EXTRACTED_BUFFER(sinceElixir = "1.12.0-rc.0"),

    /**
     * A `\` ending a line in a non-interpolating sigil line advances the line of what follows, so in `~S(a\` +
     * newline + `b) in x` everything after the sigil is one line lower.
     *
     * `elixir-lang/elixir@51d90f193`, first released in v1.12.0-rc.0.
     */
    ESCAPED_NEWLINE_COUNTED_IN_LITERAL_SIGIL_LINE(sinceElixir = "1.12.0-rc.0"),

    /**
     * A heredoc whose first content is `#{...}` quotes with a leading `""`, since the tokenizer strips a heredoc's
     * artificial leading newline after extraction rather than before.
     *
     * `elixir-lang/elixir@51d90f193`, first released in v1.12.0-rc.0.
     */
    EMPTY_LEADING_HEREDOC_SEGMENT(sinceElixir = "1.12.0-rc.0"),

    /**
     * `//` is the step operator, `first..last//step`. Before it `//` is two divisions, and an operator before `/` lexes
     * as an identifier, so `x..y//1` is `x..y((/)/1)` and `[..//: 1]` is `[..(/([/: 1]))]`.
     *
     * `elixir-lang/elixir@bc187f37d` (#10810), first released in v1.12.0-rc.0.
     */
    STEP_OPERATOR(sinceElixir = "1.12.0-rc.0"),

    /**
     * A decimal number ends before letters that follow it, as a based number does on every release, so `1and 2` is
     * `1 and 2`.
     *
     * Removed by `elixir-lang/elixir@6b2cc2332` ("Raise clearer error message on number followed by identifiers"),
     * first released in v1.12.0-rc.0.
     */
    DECIMAL_NUMBER_ENDS_BEFORE_WORD(removedInElixir = "1.12.0-rc.0"),

    /**
     * A remote call carries its name's location rather than the dot's, so `:erlang.` + newline + `get(1)` is a call on
     * line 2, and with `columns: true` a call's column is its name's; the `.` node keeps the dot's location on every
     * release.
     *
     * `elixir-lang/elixir@376ff1e51` ("Add more token metadata to aliases and remote calls", #11038), first released in
     * v1.13.0-rc.0.
     */
    REMOTE_CALL_ON_NAME_LINE(sinceElixir = "1.13.0-rc.0"),

    /**
     * With `token_metadata: true`, an alias such as `Foo.Bar` carries `last:`, the location of its last segment.
     *
     * `elixir-lang/elixir@376ff1e51` ("Add more token metadata to aliases and remote calls", #11038), first released in
     * v1.13.0-rc.0.
     */
    LAST_ON_ALIAS(sinceElixir = "1.13.0-rc.0"),

    /**
     * `\"""` inside a sigil heredoc quotes as `"""`, where earlier releases keep the backslash, in `~s` and `~S` alike.
     * A plain heredoc reaches the same text through `unescape_tokens`, and a sigil line's terminator was already
     * unescaped before.
     *
     * `elixir-lang/elixir@ffd891a34`, first released in v1.13.0-rc.1.
     */
    UNESCAPED_SIGIL_HEREDOC_TERMINATOR(sinceElixir = "1.13.0-rc.1"),

    /**
     * An identifier token - a variable, call, remote name, unquoted atom or keyword key - is normalised to NFC, with
     * MICRO SIGN (U+00B5) as GREEK SMALL LETTER MU (U+03BC), but a quoted atom or name is not. Before it, an identifier
     * that is not NFC is rejected.
     *
     * `elixir-lang/elixir@e7001455d` ("nfc and additional normalizations for identifiers", #11859), first released in
     * v1.14.0-rc.0.
     */
    NORMALIZED_IDENTIFIERS(sinceElixir = "1.14.0-rc.0"),

    /**
     * `from_brackets: true` in the `Access.get/2` metadata of bracket access on an expression, `[1, 2][0]`, Elixir's
     * `bracket_expr -> access_expr bracket_arg`. The other four bracket forms follow in
     * [FROM_BRACKETS_ON_EVERY_BRACKET_FORM]. `Macro.pipe/3` raises for a pipe into bracket access with `from_brackets`,
     * and otherwise gives the call with the `.`'s arguments as its head.
     *
     * `elixir-lang/elixir@aa8e6d3fe` ("Add error message when piping into an expression ending in bracket-based
     * access", #12359), first released in v1.15.0-rc.0.
     */
    FROM_BRACKETS_ON_BRACKETED_EXPRESSION(sinceElixir = "1.15.0-rc.0"),

    /**
     * `&` must be immediately followed by its digit for the two to be one capture argument. `&1` always is, and `& 1`
     * was too, but now it is `&` applied to `1`, which binds the rest of the expression: `& & 1 + & 2` is
     * `&((&1) + (&2))` up to 1.14.5 and `&(&(1 + &2))` from 1.15.0. Read by the parser, since the difference is in how
     * the tokens bind.
     *
     * `elixir-lang/elixir@9fb3cf603` ("Fix ambiguity in &INT with brackets"), first released in v1.15.0-rc.0.
     */
    ADJACENT_CAPTURE_ARGUMENT(sinceElixir = "1.15.0-rc.0"),

    /**
     * A solitary `not` or `!` gets a `__block__` wrapper in every block position - a stab body, a file, an
     * interpolation - so `( -> ! one )` and `a not in b` are wrapped. From 1.15.0 only a parenthesised single unary
     * expression is wrapped, with empty metadata rather than the parentheses' own. A solitary `unquote_splicing` is
     * wrapped on every release.
     *
     * Removed by `elixir-lang/elixir@318681950` ("Apply rearrange ops only inside parens", #12296), first released in
     * v1.15.0-rc.0.
     */
    SOLITARY_UNARY_WRAPPED_IN_EVERY_BLOCK(removedInElixir = "1.15.0-rc.0"),

    /**
     * `=` carries `newlines:` for the newlines after it, as every other binary operator does; before, only those
     * before it counted.
     *
     * `elixir-lang/elixir@7b73407af` ("Respect line breaks after ="), first released in v1.15.0-rc.0.
     */
    NEWLINES_AFTER_MATCH_OPERATOR(sinceElixir = "1.15.0-rc.0"),

    /**
     * `from_interpolation: true` in the metadata of the `Kernel.to_string/1` call that `"a#{b}c"` quotes to.
     *
     * `elixir-lang/elixir@5225b33ba` ("Add interpolation token metadata"), first released in v1.16.0-rc.0.
     */
    FROM_INTERPOLATION(sinceElixir = "1.16.0-rc.0"),

    /**
     * `from_brackets: true` on the remaining four bracket productions: `bracket_expr -> dot_bracket_identifier`
     * (`foo[:a]` and `Foo.bar[:a]`) and both `bracket_at_expr` forms (`@foo[:a]` and `@1[:a]`).
     *
     * `elixir-lang/elixir@d8cc841ab` ("Include from_brackets metadata in all cases", #13317), first released in
     * v1.16.2.
     */
    FROM_BRACKETS_ON_EVERY_BRACKET_FORM(sinceElixir = "1.16.2"),

    /**
     * `...` quotes as the nullary call `{:..., meta, []}` rather than the variable `{:..., meta, nil}`, and before an
     * operand as the unary operator `{:..., meta, [operand]}` rather than a call.
     *
     * `elixir-lang/elixir@d68c8d6cd` ("Unify handling of .. and ..."), first released in v1.17.0-rc.0.
     */
    ELLIPSIS_NULLARY_CALL(sinceElixir = "1.17.0-rc.0"),

    /**
     * `one +(two)` is the call `one(+two)` rather than the operation `one + two`: a container, `%` or the opposite sign
     * after a spaced dual operator. `one +two` is a call on every release, and `one ++two` and `one +/two` are
     * operations on every release.
     *
     * `elixir-lang/elixir@b8f069d08` ("Fix parsing of ambiguous operators followed by containers"), first released in
     * v1.17.0-rc.0.
     */
    AMBIGUOUS_DUAL_OPERATOR_CALL(sinceElixir = "1.17.0-rc.0"),

    /**
     * With `columns: true`, a map's column is its `%` rather than its `{`. A struct's inner `%{}` still takes its `{`.
     *
     * `elixir-lang/elixir@fd4e6b530` ("Fix column marker for maps") and `elixir-lang/elixir@ba579f141`, first released
     * in v1.17.0-rc.0.
     */
    MAP_COLUMN_AT_PERCENT(sinceElixir = "1.17.0-rc.0"),

    /**
     * A plain pair of parentheses around an expression that already quotes to a `__block__` - a solitary `not` or `!`
     * rearranged by an inner pair, `unquote_splicing`, or several expressions - appends its own `line` to that block's
     * metadata, once per layer, so `&(((&1 not in ?0..?9)))` carries `[line: N, line: N]` on that block. Since then
     * only the innermost `__block__`'s own metadata survives.
     *
     * Removed by `elixir-lang/elixir@80af632a7` ("Wrap (a -> b) into literals instead of plain lists"), first released
     * in v1.17.0-rc.0.
     */
    ENCLOSING_PARENS_MERGE_BLOCK_METADATA(removedInElixir = "1.17.0-rc.0"),

    /**
     * The name of a quoted remote call is unescaped, so `foo."bar\nbaz"()` calls `:"bar\nbaz"` where earlier releases
     * keep the backslash; an invalid escape there, as in `a.'\xg'`, raises `MatchError` on 1.18 and is an error from
     * 1.19 (`elixir-lang/elixir@41151190e`, #14587).
     *
     * `elixir-lang/elixir@e54b87c18` ("Fix formatter adding extra escapes to remote call functions", #13960), first
     * released in v1.18.0-rc.0.
     */
    UNESCAPED_QUOTED_REMOTE_CALL_NAME(sinceElixir = "1.18.0-rc.0"),

    /**
     * With `token_metadata: true`, the key of a `=>` pair carries `assoc:`, the location of the `=>`, when the key is a
     * node with metadata.
     *
     * `elixir-lang/elixir@5b221a554` ("Add AST metadata about assoc operator location", #13978), first released in
     * v1.18.0-rc.0.
     */
    ASSOC_ON_MAP_KEY(sinceElixir = "1.18.0-rc.0"),

    /**
     * A column inside a heredoc's body counts its indentation, where 1.11 counted from the end of the indentation it
     * had already removed.
     *
     * `elixir-lang/elixir@51d90f193` ("Allow heredoc inside heredoc interpolation"), first released in v1.12.0-rc.0.
     */
    HEREDOC_INDENTATION_IN_COLUMNS(sinceElixir = "1.12.0-rc.0"),

    /**
     * Inside quoted text - a string, charlist, heredoc, sigil, quoted atom or quoted keyword key - a column counts
     * grapheme clusters as the running OTP's `unicode_util:gc/1` splits them, not code points; an escape is its `\` and
     * one cluster, except an escaped terminator, or in interpolating text an escaped `#{`, which is one column per
     * character. Everywhere else a column counts code points on every release.
     *
     * `elixir-lang/elixir@f429a27e2` ("Fix nfd cluster columns", #11231) and `elixir-lang/elixir@8f96b9a11`, first
     * released in v1.13.0-rc.0.
     */
    CLUSTER_COLUMNS_IN_QUOTED_TEXT(sinceElixir = "1.13.0-rc.0"),

    /**
     * With `token_metadata: true`, an interpolated quoted atom's `:erlang.binary_to_atom` call carries `delimiter:`.
     *
     * `elixir-lang/elixir@f10c90c30` ("Do not assume that literals in blocks have been normalized"), first released in
     * v1.13.0-rc.0.
     */
    DELIMITER_ON_QUOTED_ATOM(sinceElixir = "1.13.0-rc.0"),

    /**
     * With `token_metadata: true`, an interpolated string or charlist heredoc carries `indentation:`, as a sigil
     * heredoc always has.
     *
     * `elixir-lang/elixir@d1223e11f` (#11128), first released in v1.13.0-rc.0.
     */
    INDENTATION_ON_HEREDOC(sinceElixir = "1.13.0-rc.0"),

    /**
     * An escaped interpolation, `\#{`, advances the column by its three characters, where earlier releases advanced it
     * by one.
     *
     * `elixir-lang/elixir@f026cb375`, a backport of `elixir-lang/elixir@2d65a4613`, first released in v1.14.4.
     */
    ESCAPED_INTERPOLATION_COLUMNS(sinceElixir = "1.14.4"),

    /**
     * With `token_metadata: true`, the last expression of a block - the file, a stab body, parentheses, an
     * interpolation - carries `end_of_expression:` when an end of expression follows it, as every earlier one does.
     *
     * `elixir-lang/elixir@514615d03` ("Apply end of expression more consistently", #13355), first released in
     * v1.17.0-rc.0.
     */
    END_OF_EXPRESSION_ON_LAST_EXPRESSION(sinceElixir = "1.17.0-rc.0"),

    /**
     * With `token_metadata: true`, an end of expression after a `->` clause's first body expression goes on the `->`
     * itself when that expression has no metadata, as after `2` in `fn 1 -> 2; 3 -> 4 end`, and one after a clause with
     * no body does too, as after the first `->` in `fn 1 -> ; 2 -> 3 end`.
     *
     * Removed by `elixir-lang/elixir@d244eaf8b` ("Remove end_of_expression from ->", #13318), first released in
     * v1.17.0-rc.0.
     */
    END_OF_EXPRESSION_ON_STAB_OPERATOR(removedInElixir = "1.17.0-rc.0"),

    /**
     * With `token_metadata: true`, parentheses around one expression that has metadata add `parens:` to it, empty
     * parentheses add it to their empty `__block__`, and a `->` head of no, several or keyword arguments in
     * parentheses adds it to the `->`.
     *
     * `elixir-lang/elixir@bd7d428ca` (#13940), `elixir-lang/elixir@7d421b197` (#13973) and
     * `elixir-lang/elixir@3b01b2a63` (#13996), first released in v1.18.0-rc.0.
     */
    PARENS_ON_PARENTHESIZED_EXPRESSION(sinceElixir = "1.18.0-rc.0"),

    /**
     * An interpolated charlist atom, `:'a#{b}'`, carries `delimiter: "'"`, where earlier releases reported `"`.
     *
     * `elixir-lang/elixir@d0f7c0374` ("Fix delimiter metadata for single quote atoms and remote calls", #13966), first
     * released in v1.18.0-rc.0.
     */
    DELIMITER_OF_SINGLE_QUOTED_ATOM(sinceElixir = "1.18.0-rc.0"),

    /**
     * With `token_metadata: true`, an interpolated quoted keyword key, `"a#{b}": c`, carries `delimiter:`.
     *
     * `elixir-lang/elixir@d0f7c0374` (#13966), first released in v1.18.0-rc.0.
     */
    DELIMITER_ON_QUOTED_KEYWORD_KEY(sinceElixir = "1.18.0-rc.0"),

    /**
     * `parens:` lists `closing:` before the opening's `line` and `column`, as a parenthesised block's own metadata
     * always has, where it listed it after them.
     *
     * `elixir-lang/elixir@90e1826c7` ("Include meta information in blocks from do-end blocks"), first released in
     * v1.20.0-rc.0.
     */
    CLOSING_FIRST_IN_PARENS(sinceElixir = "1.20.0-rc.0"),

    /**
     * A character literal that is a newline, `?` + newline or `?\` + newline, advances the line of what follows, where
     * earlier releases counted only columns.
     *
     * `elixir-lang/elixir@6fbc6e08a` ("Advance line when processing ? followed by <LF> and \<LF>"), first released in
     * v1.19.0-rc.1.
     */
    NEWLINE_COUNTED_IN_CHARACTER(sinceElixir = "1.19.0-rc.1"),

    /**
     * The `in` of `not in` carries its own location rather than the location of `not`; the two differ when a line
     * continuation separates them.
     *
     * `elixir-lang/elixir@8ac8230e1` ("Properly handle column for 'in' in 'not in' operator") and
     * `elixir-lang/elixir@a2baac915`, first released in v1.19.0-rc.1.
     */
    IN_OF_NOT_IN_ON_ITS_OWN_LINE(sinceElixir = "1.19.0-rc.1"),

    /**
     * The `not` of `not in` carries `newlines:` for the newlines before `not` or after `in`, as a binary operator does.
     *
     * `elixir-lang/elixir@a2baac915` ("Address regressions on 'not in' operator"), first released in v1.19.0-rc.1.
     */
    NEWLINES_ON_NOT_IN(sinceElixir = "1.19.0-rc.1"),

    /**
     * With token metadata, the `not` of `not in` carries `operator: :"not in"`.
     *
     * Removed by `elixir-lang/elixir@5b3ae1b8c` ("Rewrite not (foo in bar) to foo not in bar"), first released in
     * v1.12.0-rc.0.
     */
    OPERATOR_ON_NOT_IN(removedInElixir = "1.12.0-rc.0"),

    /**
     * A `do`-`end` block's `__block__`, which carried no metadata, carries the position of its own `do` token, and an
     * empty file or interpolation's block is at line 1, column 1 rather than at its first end of expression, if any;
     * either carries `column` only with `columns: true`. With token metadata, a lone expression that has metadata
     * carries its `do`'s position as `parens:`. `elixir-lang/elixir@90e1826c7` and `elixir-lang/elixir@7da1b76b6`,
     * first released in v1.20.0-rc.0.
     */
    LINE_METADATA_ON_BLOCK(sinceElixir = "1.20.0-rc.0"),

    /**
     * With `token_metadata: true`, bracket access's `Access.get/2` call and its `.` carry `closing:`, and `newlines:`
     * for newlines straight after the `[`.
     *
     * `elixir-lang/elixir@480c19cb5` ("Respect keywords in access in code formatter"), first released in v1.12.0.
     */
    CLOSING_ON_BRACKET_ACCESS(sinceElixir = "1.12.0"),

    /**
     * With `token_metadata: true`, a remote call whose name is quoted, `Foo."a b"()`, carries `delimiter:`.
     *
     * `elixir-lang/elixir@d0f7c0374` ("Fix delimiter metadata for single quote atoms and remote calls", #13966), first
     * released in v1.18.0-rc.0.
     */
    DELIMITER_ON_QUOTED_REMOTE_CALL(sinceElixir = "1.18.0-rc.0"),

    /**
     * A call with a second set of parentheses, `foo(1)(2)`, keeps only the first call's `line` and `column` after its
     * own `newlines:` and `closing:`, where earlier releases appended all of the first call's metadata.
     *
     * `elixir-lang/elixir@3ee2ecabf` ("Remove duplicated metadata in nested call AST", #14122), first released in
     * v1.19.0-rc.0.
     */
    NESTED_PARENTHESES_DROP_INNER_METADATA(sinceElixir = "1.19.0-rc.0"),

    /**
     * With `token_metadata: true`, empty multiple aliases, `A.{}`, carry `closing:` and `newlines:`, as non-empty ones
     * always have.
     *
     * `elixir-lang/elixir@f56139aa2`, a cherry-pick of `elixir-lang/elixir@02968a46f` ("Add closing token metadata to
     * a.{}"), first released in v1.19.0-rc.1.
     */
    CLOSING_ON_EMPTY_MULTIPLE_ALIASES(sinceElixir = "1.19.0-rc.1"),

    /**
     * A `\` + newline next to a spaced `+` or `-` after an identifier counts as space, so `f -\` + newline + `var` is a
     * subtraction and `f \` + newline + `-var` the call `f(-var)`; before, both read the other way round. Likewise an
     * operator before `\` + newline + `/` is an identifier, as `...` is in `... \` + newline + `/0`.
     *
     * `elixir-lang/elixir@78fb31201` ("Consistently treat \ followed by newlines as horizontal space"), first released
     * in v1.20.0-rc.0.
     */
    ESCAPED_NEWLINE_AS_SPACE(sinceElixir = "1.20.0-rc.0"),

    /**
     * The `not` or `!` that `not a in b` and `!a in b` move outside the `in` keeps its own metadata, where it took the
     * `in`'s.
     *
     * `elixir-lang/elixir@e1ff7819b` ("Fix deprecation warning on !left in right"), first released in v1.20.0-rc.0.
     */
    REARRANGED_UNARY_KEEPS_ITS_METADATA(sinceElixir = "1.20.0-rc.0"),

    /**
     * A heredoc terminator after content on its line is content, where 1.11 rejects it there ("invalid location for
     * heredoc terminator") and scans a heredoc's lines for its terminator before reading its interpolations.
     *
     * `elixir-lang/elixir@51d90f193` ("Allow heredoc inside heredoc interpolation"), first released in v1.12.0-rc.0.
     */
    HEREDOC_TERMINATOR_AFTER_CONTENT_IS_CONTENT(sinceElixir = "1.12.0-rc.0"),

    /**
     * A reserved word followed by `::` is still that word, where 1.11 reads it as a keyword key: `end::` closes its
     * block, and `not in::x` is `not in`.
     *
     * `elixir-lang/elixir@01f5196bf` ("Properly handle keywords followed by ::"), first released in v1.12.0-rc.0.
     */
    RESERVED_WORD_BEFORE_TYPE_OPERATOR(sinceElixir = "1.12.0-rc.0"),

    /**
     * `+:` or `-:` after a call name and a space is a keyword key, where 1.11 rejects it as it does an identifier.
     *
     * `elixir-lang/elixir@8df17a089`, first released in v1.12.0-rc.0.
     */
    SIGN_KEYWORD_KEY_AFTER_CALL(sinceElixir = "1.12.0-rc.0"),

    /**
     * `:..//` is an atom, where 1.11 rejects it before `'/'`.
     *
     * `elixir-lang/elixir@bc187f37d` (#10810), with [STEP_OPERATOR], first released in v1.12.0-rc.0.
     */
    STEP_ATOM(sinceElixir = "1.12.0-rc.0"),

    /**
     * A based number followed by a digit continues as a decimal number, where 1.11 reports the digit.
     *
     * `elixir-lang/elixir@6b2cc2332`, with the end of [DECIMAL_NUMBER_ENDS_BEFORE_WORD], first released in
     * v1.12.0-rc.0.
     */
    BASED_NUMBER_CONTINUES_INTO_DIGITS(sinceElixir = "1.12.0-rc.0"),

    /**
     * `**` is one token. Before it the tokenizer reads two `*`, so `x.**` is `x.*` followed by `*`, `:**` is rejected,
     * and an operator directly before `/` starts the `*`'s operand.
     *
     * `elixir-lang/elixir@af55ee589` (#11241), first released in v1.13.0-rc.0.
     */
    POWER_OPERATOR(sinceElixir = "1.13.0-rc.0"),

    /**
     * `inspect/1` quotes `:^^^`, `:~~~` and `:<|>`, which it wrote bare before.
     *
     * `elixir-lang/elixir@c4527b3ff` ("Add Macro.classify_atom/1 and Macro.inspect_atom/2", #11446) and
     * `elixir-lang/elixir@1a9e59cd4` ("Deprecate use Bitwise and ~~~"), first released in v1.14.0-rc.0.
     */
    DEPRECATED_OPERATORS_INSPECTED_QUOTED(sinceElixir = "1.14.0-rc.0"),

    /**
     * `Macro.inspect_atom(:remote_call, name)` writes a remote call's name where `Code.Identifier.inspect_as_function/1`
     * did, which differs on `**` and `//`: in each name the undefined-function hint suggests, and in `inspect/1`'s
     * `&Mod.fun/arity`.
     *
     * `elixir-lang/elixir@c4527b3ff` ("Add Macro.classify_atom/1 and Macro.inspect_atom/2", #11446), first released in
     * v1.14.0-rc.0.
     */
    UNDEFINED_FUNCTION_HINT_INSPECTS_REMOTE_CALL(sinceElixir = "1.14.0-rc.0"),

    /**
     * The undefined-function hint reads a module's exports as `__info__(:macros)` then `__info__(:functions)`. Before
     * it, it reads the checker's cached exports, sorted by name then arity, macros among the functions, with
     * `__info__/1` and a behaviour's `behaviour_info/1`.
     *
     * `elixir-lang/elixir@3146c4a71` ("Simplify metadata stored in ExCk chunk"), first released in v1.18.0-rc.0.
     */
    UNDEFINED_FUNCTION_HINT_READS_MODULE_EXPORTS(sinceElixir = "1.18.0-rc.0"),

    /**
     * The undefined-function hint for a macro called where its module isn't required reads "However, there is a macro
     * with the same name and arity. Be sure to require Mod if you intend to invoke this macro". Before it, it reads
     * "you must require Mod before invoking the macro Mod.mac/1".
     *
     * `elixir-lang/elixir@3146c4a71` ("Simplify metadata stored in ExCk chunk"), first released in v1.18.0-rc.0.
     */
    UNREQUIRED_MACRO_NAMED_IN_UNDEFINED_FUNCTION_HINT(sinceElixir = "1.18.0-rc.0"),

    /**
     * `inspect/1` writes an atom with a code point above 127 as `org.elixir_lang.code.InspectAtom` does, by Unicode
     * 17.0's tables. Before it, the Unicode tables, the identifier checks and the escapes in a quoted atom changed on
     * many releases.
     *
     * `elixir-lang/elixir@fd9dbf849` ("Update Unicode to version 17.0.0", #14760), first released in v1.19.0-rc.1.
     */
    UNICODE_17_ATOMS_INSPECTED(sinceElixir = "1.19.0-rc.1"),

    /**
     * `Range` gains a step: `inspect/1` writes a range with a step other than 1 as `first..last//step`. Before it a
     * range has no step, and is `first..last`.
     *
     * `elixir-lang/elixir@b84923547` ("Support stepped ranges", #10810), first released in v1.12.0-rc.0.
     */
    STEPPED_RANGE_INSPECTED(sinceElixir = "1.12.0-rc.0"),

    /**
     * `inspect/1` writes a range whose last is below its first with its step, `10..1//1`, where it was `10..1`.
     *
     * `elixir-lang/elixir@c6c473de2` ("Always show step when range is descending", #11290), first released in
     * v1.13.0-rc.0.
     */
    DESCENDING_RANGE_INSPECTED_WITH_STEP(sinceElixir = "1.13.0-rc.0"),

    /**
     * `Range`'s `Enumerable` and `Inspect` take a range built before ranges had steps, with only `first` and `last`, and
     * step it by 1 toward its last. From [STEPPED_RANGE_INSPECTED] until this release they matched only a range with a
     * step, and raised for one without.
     *
     * `elixir-lang/elixir@13ba96be3` ("Keep backwards compatibility on range usage", closes #11110), first released in
     * v1.12.3.
     */
    STEPLESS_RANGE_READ(sinceElixir = "1.12.3"),

    /**
     * `inspect/1` writes a struct whose keys are not its module's fields as a map, `%{first: 1, last: 3, __struct__:
     * Range}`, where the struct's own `Inspect` implementation wrote it.
     *
     * `elixir-lang/elixir@d4ba7ee92` ("Inspect ill-formed structs as maps", #14718), first released in v1.20.0-rc.0.
     */
    ILL_FORMED_STRUCT_INSPECTED_AS_MAP(sinceElixir = "1.20.0-rc.0"),

    /**
     * `inspect/1` writes an integral float of at least 1.0 and below 1.0e16 as its integer and `.0`,
     * `1000000000000000.0`, where it was the float's shortest text, `1.0e15`.
     *
     * `elixir-lang/elixir@d9e095625` ("Do not collapse small floats"), first released in v1.14.0-rc.0.
     */
    INTEGRAL_FLOAT_INSPECTED_WHOLE(sinceElixir = "1.14.0-rc.0"),

    /**
     * `inspect/1` writes a printable charlist as `~c"abc"`, where it was `'abc'`.
     *
     * `elixir-lang/elixir@890833404` ("Inspect charlists as ~c sigils", #12074), first released in v1.15.0-rc.0.
     */
    CHARLIST_INSPECTED_AS_SIGIL(sinceElixir = "1.15.0-rc.0"),

    /**
     * `inspect/1` writes the special-purpose characters `InspectAtom.escape` escapes (bidi
     * controls, zero-width characters, no-break and other spaces) as `\uXXXX`. Before it only the byte order mark
     * was escaped so.
     *
     * `elixir-lang/elixir@0793fc91b` ("Inspect special purpose chars using their unicode representation", #13676),
     * first released in v1.18.0-rc.0.
     */
    SPECIAL_CHARACTERS_INSPECTED_ESCAPED(sinceElixir = "1.18.0-rc.0"),

    /**
     * `.:` is a keyword key.
     *
     * `elixir-lang/elixir@1d56b11f0`, first released in v1.13.0-rc.0.
     */
    DOT_KEYWORD_KEY(sinceElixir = "1.13.0-rc.0"),

    /**
     * A map entry may be a call without parentheses, or `...` applied to an operand.
     *
     * `elixir-lang/elixir@4917b9681`, first released in v1.13.0-rc.0.
     */
    CALL_AND_ELLIPSIS_MAP_ENTRIES(sinceElixir = "1.13.0-rc.0"),

    /**
     * A unary operator directly before `/` is an operator reference without `&`.
     *
     * `elixir-lang/elixir@bbde3cb98`, first released in v1.13.0-rc.0.
     */
    UNARY_OPERATOR_REFERENCE(sinceElixir = "1.13.0-rc.0"),

    /**
     * Turning a quoted call name into an atom crashes with `ArgumentError` when a grapheme cluster in it has several
     * code points, as `list_to_atom` is handed a cluster.
     *
     * Appears with `elixir-lang/elixir@f429a27e2` (#11231), first released in v1.13.0-rc.0; fixed by
     * `elixir-lang/elixir@09c602d10`, first released in v1.18.0-rc.0.
     */
    GRAPHEME_CLUSTER_CRASH_IN_QUOTED_CALL_NAME(sinceElixir = "1.13.0-rc.0", removedInElixir = "1.18.0-rc.0"),

    /**
     * `..` without operands is the nullary range.
     *
     * `elixir-lang/elixir@6447f440d` (#11623), first released in v1.14.0-rc.0.
     */
    NULLARY_RANGE(sinceElixir = "1.14.0-rc.0"),

    /**
     * A sigil name may have several letters, where earlier releases reject the second.
     *
     * `elixir-lang/elixir@c402e8336` (#12448), first released in v1.15.0-rc.0.
     */
    MULTI_LETTER_SIGIL_NAMES(sinceElixir = "1.15.0-rc.0"),

    /**
     * A sigil name may hold digits after its first letter.
     *
     * `elixir-lang/elixir@496cb2c89` (#13448), first released in v1.17.0-rc.0.
     */
    DIGITS_IN_SIGIL_NAMES(sinceElixir = "1.17.0-rc.0"),

    /**
     * `import M, only: :sigils` brings in `M`'s sigils. Before it the option is invalid.
     *
     * `elixir-lang/elixir@480d64042` (#11284), first released in v1.13.0-rc.0.
     */
    IMPORT_ONLY_SIGILS(sinceElixir = "1.13.0-rc.0"),

    /**
     * `import M, only: :sigils` brings in the arity-2 `sigil_` functions and macros whose suffix is a sigil name, as
     * [MULTI_LETTER_SIGIL_NAMES] and [DIGITS_IN_SIGIL_NAMES] read one. Before it, `sigil_` and one letter of either case
     * at any arity.
     *
     * `elixir-lang/elixir@aef087966` (#12626), first released in v1.15.0-rc.2.
     */
    IMPORT_ONLY_SIGILS_READS_SIGIL_NAMES(sinceElixir = "1.15.0-rc.2"),

    /**
     * A map entry may be an expression without `=>`, Elixir's `map_base_expr`.
     *
     * `elixir-lang/elixir@d68c8d6cd`, first released in v1.17.0-rc.0.
     */
    MAP_ENTRY_WITHOUT_ASSOCIATION(sinceElixir = "1.17.0-rc.0"),

    /**
     * An operator, a line continuation and `/ARITY` is an operator reference, where earlier releases reject it.
     *
     * `elixir-lang/elixir@78fb31201`, with [ESCAPED_NEWLINE_AS_SPACE], first released in v1.20.0-rc.0.
     */
    ESCAPED_NEWLINE_BEFORE_ARITY(sinceElixir = "1.20.0-rc.0"),

    /**
     * `\x` takes exactly two hexadecimal digits: the deprecated `\xH` and `\x{H*}` are errors.
     *
     * `elixir-lang/elixir@4b48982da`, first released in v1.20.0-rc.0.
     */
    HEXADECIMAL_ESCAPE_NEEDS_TWO_DIGITS(sinceElixir = "1.20.0-rc.0"),

    /**
     * `Module.reserved_attributes/0` lists the attributes Elixir reserves.
     *
     * `elixir-lang/elixir@c13335ffd` (#10926), first released in v1.12.0-rc.1.
     */
    RESERVED_ATTRIBUTES(sinceElixir = "1.12.0-rc.1"),

    /**
     * `Module.reserved_attributes/0` names `enforce_keys`.
     *
     * `elixir-lang/elixir@c13335ffd` (#10926), first released in v1.12.0-rc.1, and no longer from
     * `elixir-lang/elixir@562113720` ("Lazily expand module attributes to avoid compile-time deps"), first released in
     * v1.14.0-rc.0, until [PROTOCOL_ATTRIBUTES_RESERVED] names it again.
     */
    ENFORCE_KEYS_RESERVED(sinceElixir = "1.12.0-rc.1", removedInElixir = "1.14.0-rc.0"),

    /**
     * `Module.reserved_attributes/0` names `after_verify`.
     *
     * `elixir-lang/elixir@4056be1d4` ("Add @after_verify callback"), first released in v1.14.0-rc.0.
     */
    AFTER_VERIFY_RESERVED(sinceElixir = "1.14.0-rc.0"),

    /**
     * `Module.reserved_attributes/0` names `enforce_keys`, `fallback_to_any`, `for` and `protocol`.
     *
     * `elixir-lang/elixir@14c55d15a` ("Add missing reserved attributes", #12546), first released in v1.15.0-rc.0.
     */
    PROTOCOL_ATTRIBUTES_RESERVED(sinceElixir = "1.15.0-rc.0"),

    /**
     * `Module.reserved_attributes/0` names `undefined_impl_description`.
     *
     * `elixir-lang/elixir@1f9870864` ("Add @undefined_impl_description"), first released in v1.18.0-rc.0.
     */
    UNDEFINED_IMPL_DESCRIPTION_RESERVED(sinceElixir = "1.18.0-rc.0"),

    /**
     * `maybe` and `else` are reserved words, which Erlang prints quoted, once OTP enables the `maybe_expr` feature by
     * default from OTP 27.0-rc1 (`erlang/otp@5d45a0d9c`). The OTP running Elixir decides, not the Elixir release or the
     * OTP its build targeted.
     */
    MAYBE_RESERVED(sinceOtp = "27.0-rc1"),

    /**
     * `unicode_util:gc/1`, which splits quoted text into the grapheme clusters [CLUSTER_COLUMNS_IN_QUOTED_TEXT] counts,
     * reads Unicode 14.0's properties instead of 13.0's.
     *
     * `erlang/otp@20c89ed71f`, first released in OTP 25.0-rc1.
     */
    UNICODE_14_GRAPHEME_CLUSTERS(sinceOtp = "25.0-rc1"),

    /**
     * `unicode_util:gc/1` reads Unicode 15.0's properties.
     *
     * `erlang/otp@020d1d44e2`, first released in OTP 26.0-rc2.
     */
    UNICODE_15_GRAPHEME_CLUSTERS(sinceOtp = "26.0-rc2"),

    /**
     * `unicode_util:gc/1` reads Unicode 16.0's properties and keeps a consonant, a virama and the next consonant in one
     * cluster. It takes every script's consonants and viramas from `IndicSyllabicCategory.txt`, where Unicode's
     * `Indic_Conjunct_Break` takes a few scripts', and lets a spacing mark stand between them.
     *
     * `erlang/otp@6119a85ff1` and `erlang/otp@47655d1ff6`, first released in OTP 28.0-rc2.
     */
    INDIC_CONJUNCT_GRAPHEME_CLUSTERS(sinceOtp = "28.0-rc2"),

    /**
     * `unicode_util:gc/1` reads Unicode 17.0's properties, and joins independent vowels and U+1B0B and U+1B0C as
     * consonants and invisible stackers as viramas.
     *
     * `erlang/otp@a9c19d4b5c` and `erlang/otp@8de68766bb`, first released in OTP 29.0-rc1.
     */
    WIDER_INDIC_CONJUNCT_GRAPHEME_CLUSTERS(sinceOtp = "29.0-rc1"),

    /**
     * `unicode_util:gc/1` of a binary whose first cluster runs to its end keeps the empty binary as the tail, as it
     * already did after a control: `[112|<<>>]` for `<<"p">>`, which was `[112]`. A cluster of Prepends still drops it.
     *
     * `erlang/otp@2f0bf4fbd4` and `erlang/otp@52c36fa7a6`, first released in OTP 25.0-rc3.
     */
    GRAPHEME_CLUSTER_KEEPS_EMPTY_TAIL(sinceOtp = "25.0-rc3"),

    /**
     * Bidirectional formatting characters, U+202A to U+202E and U+2066 to U+2069, are rejected in comments and quoted
     * text.
     *
     * `elixir-lang/elixir@6d408bb0c` (#11391), first released in v1.13.0-rc.1.
     */
    BIDI_CHARACTERS_REJECTED(sinceElixir = "1.13.0-rc.1"),

    /**
     * An identifier may hold only the characters UTS #39 allows in one, and must resolve to a single script or a highly
     * restrictive set of scripts.
     *
     * `elixir-lang/elixir@4a5fcbe04` ("Don't allow restricted characters in identifiers (UTS 39, C1)", #11580) and
     * `elixir-lang/elixir@9e0ae6140` ("Allow only single- and highly restricted mixed-scripts in identifiers (UTS39
     * C3)", #11621), first released in v1.14.0-rc.0.
     */
    RESTRICTED_IDENTIFIERS(sinceElixir = "1.14.0-rc.0"),

    /**
     * The tokenizer's identifier tables are built from Unicode 13.0's character database.
     *
     * `elixir-lang/elixir@b2a04575c` ("Update Unicode to version 13.0.0", #10861), first released in v1.12.0-rc.1.
     */
    UNICODE_13_0_TABLES(sinceElixir = "1.12.0-rc.1"),

    /**
     * The tokenizer's identifier tables are built from Unicode 14.0's character database.
     *
     * `elixir-lang/elixir@d962ddb5b` ("Upgrade Unicode database to v14.0.0", #11308), first released in v1.13.0-rc.0.
     */
    UNICODE_14_0_TABLES(sinceElixir = "1.13.0-rc.0"),

    /**
     * The tokenizer's identifier tables are built from Unicode 15.0's character database.
     *
     * `elixir-lang/elixir@e8d8e7d69` ("Update Unicode to version 15.0.0", #12143), first released in v1.15.0-rc.0.
     */
    UNICODE_15_0_TABLES(sinceElixir = "1.15.0-rc.0"),

    /**
     * The tokenizer's identifier tables are built from Unicode 15.1's character database.
     *
     * `elixir-lang/elixir@a6b68dd68` ("Update Unicode to version 15.1.0", #12947), first released in v1.16.0-rc.0.
     */
    UNICODE_15_1_TABLES(sinceElixir = "1.16.0-rc.0"),

    /**
     * The tokenizer's identifier tables are built from Unicode 16.0's character database.
     *
     * `elixir-lang/elixir@13d3cc0a3` ("Update Unicode to version 16.0.0", #14024), first released in v1.18.0-rc.0.
     */
    UNICODE_16_0_TABLES(sinceElixir = "1.18.0-rc.0"),

    /**
     * The tokenizer's identifier tables are built from Unicode 17.0's character database.
     *
     * `elixir-lang/elixir@fd9dbf849` ("Update Unicode to version 17.0.0", #14760), first released in v1.19.0-rc.1.
     */
    UNICODE_17_0_TABLES(sinceElixir = "1.19.0-rc.1"),

    /**
     * Each underscore-separated chunk of an identifier must be single-script, where before the whole identifier had to
     * resolve to one script or a highly restrictive set.
     *
     * `elixir-lang/elixir@c83334e5f` (#13693) and `elixir-lang/elixir@9924afff5`, first released in v1.18.0-rc.0.
     */
    MIXED_SCRIPT_BY_UNDERSCORE_CHUNK(sinceElixir = "1.18.0-rc.0"),

    /**
     * Line-break characters are rejected in comments.
     *
     * `elixir-lang/elixir@d507502ec`, first released in v1.19.0-rc.1.
     */
    LINE_BREAKS_REJECTED_IN_COMMENTS(sinceElixir = "1.19.0-rc.1"),

    /**
     * Line-break characters are rejected in quoted text, where 1.19 only warns (`elixir-lang/elixir@cb15a3dd4`).
     *
     * `elixir-lang/elixir@54321de13`, first released in v1.20.0-rc.0.
     */
    LINE_BREAKS_REJECTED_IN_QUOTED_TEXT(sinceElixir = "1.20.0-rc.0"),

    /**
     * An invalid escape's error names the invalid character ("invalid hex escape character", `\u{...}` for a code
     * point), where 1.11 says "missing hex sequence" or raises "invalid or reserved Unicode code point" with the
     * decimal value.
     *
     * `elixir-lang/elixir@7d3a33698`, first released in v1.12.0-rc.0.
     */
    ESCAPE_ERRORS_NAME_THE_INVALID_CHARACTER(sinceElixir = "1.12.0-rc.0"),

    /**
     * A non-ASCII or punctuated alias gets one error, "only ASCII characters, without punctuation, are allowed", naming
     * the first character that is not an ASCII letter, where earlier releases word the two cases apart.
     *
     * `elixir-lang/elixir@5deafbdc8`, first released in v1.14.0-rc.0.
     */
    ALIAS_ERROR_COVERS_PUNCTUATION(sinceElixir = "1.14.0-rc.0"),

    /**
     * The error for a letter after a decimal number quotes the character and rewords its advice.
     *
     * `elixir-lang/elixir@b53fb305a`, first released in v1.14.0-rc.0.
     */
    NUMBER_ERROR_QUOTES_THE_CHARACTER(sinceElixir = "1.14.0-rc.0"),

    /**
     * The error for content after a heredoc's opening says "after opening", at the column after the opening.
     *
     * `elixir-lang/elixir@207350fb4`, first released in v1.15.0-rc.2.
     */
    HEREDOC_OPENING_ERROR_SAYS_OPENING(sinceElixir = "1.15.0-rc.2"),

    /**
     * The mixed-script error's guidance says that scripts must be separated by underscore.
     *
     * `elixir-lang/elixir@9924afff5`, first released in v1.18.0-rc.0.
     */
    MIXED_SCRIPT_GUIDANCE_REQUIRES_UNDERSCORES(sinceElixir = "1.18.0-rc.0"),

    /**
     * `Kernel.Typespec` is required in every env, beside `Application` and `Kernel`
     * (`elixir_dispatch:default_requires/0`).
     *
     * Removed by `elixir-lang/elixir@9973a2ede` ("Remove typespec from default requires"), first released in
     * v1.17.0-rc.0.
     */
    KERNEL_TYPESPEC_REQUIRED_BY_DEFAULT(removedInElixir = "1.17.0-rc.0"),

    /**
     * `Kernel.tap/2` and `Kernel.then/2` are macros.
     *
     * `elixir-lang/elixir@c39455a7b` (#10658), first released in v1.12.0-rc.0.
     */
    TAP_AND_THEN_MACROS(sinceElixir = "1.12.0-rc.0"),

    /**
     * `Kernel.dbg/0,1,2` are macros.
     *
     * `elixir-lang/elixir@7ef0f4d0f` (#11974), first released in v1.14.0-rc.0.
     */
    DBG_MACRO(sinceElixir = "1.14.0-rc.0"),

    /**
     * `Kernel.get_in/1` is a macro, reading a path through `nil` and structs.
     *
     * `elixir-lang/elixir@9dcdc1a5b` (#13370), first released in v1.17.0-rc.0.
     */
    NIL_SAFE_GET_IN(sinceElixir = "1.17.0-rc.0"),

    /**
     * `Kernel.is_non_struct_map/1` is a guard macro.
     *
     * `elixir-lang/elixir@27164e33b` (#13534), first released in v1.17.0-rc.0.
     */
    IS_NON_STRUCT_MAP_GUARD(sinceElixir = "1.17.0-rc.0"),

    /**
     * A map key in a pattern may hold a pinned variable at any depth. Before it, `elixir_map:validate_kv/4` skips a key
     * that is a pin, and a pin nested inside a key raises `invalid_pin_in_map_key_match`.
     *
     * `elixir-lang/elixir@953c730cc` ("EEP 52: Allow pins inside map keys in matches", #11544), first released
     * in v1.14.0-rc.0.
     */
    PIN_IN_MAP_KEY_PATTERN(sinceElixir = "1.14.0-rc.0"),

    /**
     * `0.0` in a pattern has a clause of its own, ahead of the other literals, which warns.
     *
     * `elixir-lang/elixir@9c0fa3cfe` ("Warn when matching on 0.0 and generate erl AST for +/-0.0", #12949), first
     * released in v1.16.0-rc.0.
     */
    ZERO_FLOAT_MATCH_WARNS(sinceElixir = "1.16.0-rc.0"),

    /**
     * A `=` inside a pattern is unpacked into its sides (`elixir_clauses:parallel_match/4`), each expanded with a write
     * half of its own, and a pattern whose variables depend on each other raises `recursive`.
     *
     * `elixir-lang/elixir@860f485bd` ("Inference of patterns", #13909), first released in v1.18.0-rc.0.
     */
    PARALLEL_MATCH(sinceElixir = "1.18.0-rc.0"),

    /**
     * A `=` inside a pattern whose two sides are the same 3-tuple, metadata and all, as only a macro's result can give,
     * warns and is unpacked as the one side.
     *
     * `elixir-lang/elixir@c7f78e801` ("Emit warnings for duplicate patterns instead of errors"), first released in
     * v1.18.0.
     */
    DUPLICATE_MATCH_UNPACKED_ONCE(sinceElixir = "1.18.0"),

    /**
     * A variable that the pattern being expanded has already bound is written to the write half at the version the
     * next new variable will take, not at its own. So inside a tuple or list element, `{x, x} = {1, 1}` leaves `x`,
     * once the element's scope closes, at the version the next variable bound is given.
     *
     * `elixir-lang/elixir@860f485bd` ("Inference of patterns", #13909), first released in v1.18.0-rc.0. Removed by
     * `elixir-lang/elixir@603602e67` ("Implement reverse arrows for case", #15260), first released in v1.20.0-rc.5.
     */
    REPEATED_PATTERN_VARIABLE_WRITTEN_AT_NEXT_VERSION(sinceElixir = "1.18.0-rc.0", removedInElixir = "1.20.0-rc.5"),

    /**
     * `_` in a pattern takes a version, which advances the next variable's.
     *
     * `elixir-lang/elixir@603602e67` ("Implement reverse arrows for case", #15260), first released in v1.20.0-rc.5.
     */
    UNDERSCORE_TAKES_VERSION(sinceElixir = "1.20.0-rc.5"),

    /**
     * Outside a pattern, an undefined variable raises `undefined_var`, as the `on_undefined_variable` compiler option
     * defaults to. Before it, the variable warns and is expanded as a local call of no arguments.
     *
     * `elixir-lang/elixir@4b5097ca6` ("Add :on_undefined_variable compiler option", #12279), first released in
     * v1.15.0-rc.0.
     */
    UNDEFINED_VARIABLE_RAISES(sinceElixir = "1.15.0-rc.0"),

    /**
     * An error reported through `elixir_errors:function_error/4` inside a function, or `module_error/4` inside a module,
     * is logged and compilation carries on, failing the module once it ends. Before it, every such error raises.
     *
     * `elixir-lang/elixir@b24869687` ("Introduce mechanism to collect several errors in a module", #12275), first
     * released in v1.15.0-rc.0.
     */
    FUNCTION_ERRORS_CONTINUE(sinceElixir = "1.15.0-rc.0"),

    /**
     * A name `elixir_module:validate_module_name/1` refuses raises an `ArgumentError`. Before it, a `CompileError`.
     *
     * `elixir-lang/elixir@b24869687` ("Introduce mechanism to collect several errors in a module", #12275), first
     * released in v1.15.0-rc.0.
     */
    INVALID_MODULE_NAME_IS_ARGUMENT_ERROR(sinceElixir = "1.15.0-rc.0"),

    /**
     * `@` builds `Module.__put_attribute__/5` and `Module.__get_attribute__/4`, `@behavior` raises rather than warns,
     * and a doc attribute's `{line, list}` is metadata before the doc is checked, so `@doc []` is empty metadata, and
     * `Kernel` builds the `@` of the attributes it writes, such as `defguard`'s `@doc guard: true`, as `Elixir.Kernel.@`.
     * Before it, a doc's list must start with a pair whose key is an atom, and that `@` is the one `Kernel` imports from
     * `elixir_bootstrap` while it compiles.
     *
     * `elixir-lang/elixir@562113720` ("Lazily expand module attributes to avoid compile-time deps"), first released in
     * v1.14.0-rc.0.
     */
    ATTRIBUTES_EXPANDED_LAZILY(sinceElixir = "1.14.0-rc.0"),

    /**
     * `Application.compile_env/3` calls `Application.compile_env/4`, and `compile_env!/2` calls `compile_env!/3`, the
     * env first. Before it, they call `Application.__compile_env__/4` and `__compile_env__!/3`, the env last.
     *
     * `elixir-lang/elixir@d12326ed5` ("Add Application.compile_env/4 and Application.compile_env!/3"), first released in
     * v1.14.0-rc.0.
     */
    COMPILE_ENV_TAKES_ENV_FIRST(sinceElixir = "1.14.0-rc.0"),

    /**
     * `String.split/3` with `trim: true` and no `:parts` splits with `:binary.split/3` and `:trim_all`. Before it, it
     * compiles the pattern with `:binary.compile_pattern/1` and splits one part at a time.
     *
     * `elixir-lang/elixir@0ce9b18f5` ("`String.split/3`: special case some additional arguments (#11154)"), first
     * released in v1.13.0-rc.0.
     */
    STRING_SPLIT_TRIMS_IN_BINARY_SPLIT(sinceElixir = "1.13.0-rc.0"),

    /**
     * `Config.read_config/1` reads a root key the config read has set so far.
     *
     * `elixir-lang/elixir@14595bb63` ("Add Config.read_config/1 (#13754)"), first released in v1.18.0-rc.0.
     */
    CONFIG_READ_CONFIG(sinceElixir = "1.18.0-rc.0"),

    /**
     * A config file's keyword list result raises on any entry that isn't an `{atom, keyword}` pair. Before it, the check
     * ends at the first entry that isn't an `{atom, _}` pair, and that entry and any after it stand.
     *
     * `elixir-lang/elixir@a5435a6ea` ("Reject invalid config shapes in Config.validate!/2 (#15349)"), first released in
     * v1.20.0-rc.5.
     */
    CONFIG_VALIDATES_EVERY_ENTRY(sinceElixir = "1.20.0-rc.5"),

    /**
     * `Module.delete_definition/2` takes a definition out of the module being compiled. Before it, a module body that
     * calls it raises `UndefinedFunctionError`.
     *
     * `elixir-lang/elixir@205d20f56` ("Add Module.get_definition/2 and Module.delete_definition/2"), first released in
     * v1.12.0-rc.0.
     */
    MODULE_DELETE_DEFINITION(sinceElixir = "1.12.0-rc.0"),

    /**
     * `Module.attributes_in/1` exists.
     *
     * `elixir-lang/elixir@a861af39d` ("Add Module.attributes_in/1, see #11145"), first released in v1.13.0-rc.0.
     */
    MODULE_ATTRIBUTES_IN(sinceElixir = "1.13.0-rc.0"),

    /**
     * `Module.overridables_in/1` exists.
     *
     * `elixir-lang/elixir@2eb9f1c04` ("Add Module.overridables_in/1, see #11145"), first released in v1.13.0-rc.0.
     */
    MODULE_OVERRIDABLES_IN(sinceElixir = "1.13.0-rc.0"),

    /**
     * A doc attribute read in the module body binds what isn't `{line, doc}` to `value`. Before it, to `other`.
     *
     * `elixir-lang/elixir@76c64a0f3` ("Recompile regexes when escaped from module attributes"), first released in
     * v1.18.4.
     */
    MODULE_BODY_DOC_READ_BINDS_VALUE(sinceElixir = "1.18.4"),

    /**
     * `Module.get_attribute/3` gives its default only for an attribute that isn't set, and an attribute registered and
     * never written gives `nil`. Before it, it gives its default for any `nil`.
     *
     * `elixir-lang/elixir@ea185b82f` ("Add `Module.get_last_attribute/3`"), first released in v1.15.0-rc.1.
     */
    GET_ATTRIBUTE_DEFAULT_ONLY_UNSET(sinceElixir = "1.15.0-rc.1"),

    /**
     * `Module.get_last_attribute/2,3` exists.
     *
     * `elixir-lang/elixir@ea185b82f` ("Add `Module.get_last_attribute/3`"), first released in v1.15.0-rc.1.
     */
    MODULE_GET_LAST_ATTRIBUTE(sinceElixir = "1.15.0-rc.1"),

    /**
     * `Module.overridable?/2` guards its module with `is_atom/1`, so one that isn't an atom raises `FunctionClauseError`.
     *
     * `elixir-lang/elixir@b77e65dd8` ("Improve funcion signatures and guard consistency in Module"), first released in
     * v1.20.0-rc.4.
     */
    OVERRIDABLE_GUARDS_MODULE(sinceElixir = "1.20.0-rc.4"),

    /**
     * `Module.defines_type?/2` guards its module with `is_atom/1`, which `Kernel.Typespec.defines_type?/2` refused before.
     *
     * `elixir-lang/elixir@f7cbee5e7` ("Export types in Module", #11464), first released in v1.14.0-rc.0.
     */
    DEFINES_TYPE_GUARDS_MODULE(sinceElixir = "1.14.0-rc.0"),

    /**
     * `Module.defines_type?/2` guards the type's name and arity, which `Kernel.Typespec.defines_type?/2` refused before.
     *
     * `elixir-lang/elixir@b77e65dd8` ("Improve funcion signatures and guard consistency in Module", #15215), first
     * released in v1.20.0-rc.4.
     */
    DEFINES_TYPE_GUARDS_DEFINITION(sinceElixir = "1.20.0-rc.4"),

    /**
     * `Module.get_attribute/3` gives its default for an attribute registered and never written.
     *
     * `elixir-lang/elixir@fb0356372` ("Return default value for persisted attributes"), first released in v1.17.0-rc.0.
     */
    GET_ATTRIBUTE_DEFAULT_FOR_REGISTERED(sinceElixir = "1.17.0-rc.0"),

    /**
     * `@after_verify` accumulates, and a module given to it is called as `__after_verify__/1`. Before it, it is an
     * ordinary attribute.
     *
     * `elixir-lang/elixir@4056be1d4` ("Add @after_verify callback"), first released in v1.14.0-rc.0.
     */
    AFTER_VERIFY_ACCUMULATES(sinceElixir = "1.14.0-rc.0"),

    /**
     * `@nifs` must be a list of `{name, arity}` pairs, and each one must name a function the module defines;
     * `@compile inline:` refuses a macro.
     *
     * `elixir-lang/elixir@08f315016` ("Add @nifs attributes"), first released in v1.16.0-rc.0.
     */
    NIFS_ATTRIBUTE_CHECKED(sinceElixir = "1.16.0-rc.0"),

    /**
     * `@nifs` accumulates. Before it, a second `@nifs` replaces the first.
     *
     * `elixir-lang/elixir@27a825aaf` ("Annotate nifs to accumulate"), first released in v1.19.0-rc.0.
     */
    NIFS_ACCUMULATES(sinceElixir = "1.19.0-rc.0"),

    /**
     * `@behaviour` must be a module. Before it, any value is kept.
     *
     * `elixir-lang/elixir@2eb03e4a3` ("Reduce the amount of module map copies when compiling"), first released in
     * v1.13.0-rc.0.
     */
    BEHAVIOUR_VALUE_CHECKED(sinceElixir = "1.13.0-rc.0"),

    /**
     * `@dialyzer` must name dialyzer options, and each function it names must be defined. Before it, any value is
     * kept.
     *
     * `elixir-lang/elixir@c537c39c5` ("Validate dialyzer attributes, closes #10534"), first released in v1.12.0-rc.0.
     */
    DIALYZER_ATTRIBUTE_CHECKED(sinceElixir = "1.12.0-rc.0"),

    /**
     * `@` in a guard outside a function raises, as it does in a pattern. Before it, only a pattern raises, and a guard
     * reads the attribute through a remote call the guard refuses.
     *
     * `elixir-lang/elixir@b8732bd24` ("Improve error message for invalid module attribute usage, closes #12656"),
     * first released in v1.15.0.
     */
    ATTRIBUTE_REFUSED_IN_GUARD(sinceElixir = "1.15.0"),

    /**
     * `@on_load` may name a private function, and is checked before the module's local calls. Before it, the function
     * must be a `def`, and is checked after them.
     *
     * `elixir-lang/elixir@aa78b3229` ("Allow @on_load to be private, closes #10438"), first released in v1.12.0-rc.0.
     */
    ON_LOAD_ALLOWS_PRIVATE(sinceElixir = "1.12.0-rc.0"),

    /**
     * A macro named by `@dialyzer` is an error. Before it, only a function that isn't defined is.
     *
     * `elixir-lang/elixir@d4d7c8bcf` ("Raise when macros are given to dialyzer, closes #12597"), first released in
     * v1.15.0-rc.1.
     */
    DIALYZER_REFUSES_MACROS(sinceElixir = "1.15.0-rc.1"),

    /**
     * A bodiless head is an error even when its last head was generated: an `unquote` in it, or `context` in its meta,
     * and in `Module` itself. Before it, such a head is skipped.
     *
     * `elixir-lang/elixir@7e2b22402` ("Do not ignore unimplemented function headers from used modules"), first
     * released in v1.12.0-rc.1.
     */
    GENERATED_HEADS_CHECKED(sinceElixir = "1.12.0-rc.1"),

    /**
     * `::` and `|` outside a bitstring or a list have clauses of their own, which raise `unhandled_type_op` and
     * `unhandled_cons_op`. Before it, they reach local dispatch.
     *
     * `elixir-lang/elixir@d716c72f6` ("More error handling adjustments"), first released in v1.15.0-rc.0.
     */
    MISPLACED_TYPE_AND_CONS_OPERATORS(sinceElixir = "1.15.0-rc.0"),

    /**
     * `__cursor__(...)` left in the AST raises `'__cursor__'`, and is a special form. Before it, it is a local call.
     *
     * `elixir-lang/elixir@203baf36a` ("Raise on left-over __cursor__"), first released in v1.17.0-rc.0.
     */
    CURSOR_RAISES(sinceElixir = "1.17.0-rc.0"),

    /**
     * A bitstring size in a pattern is expanded as a guard, reading only the variables bound before the pattern or by
     * the bitstring itself, and an expression other than a variable or integer is allowed. Before it, the size is
     * expanded outside any match, and `elixir_bitstring` then rejects anything but a variable or integer
     * (`bad_size_argument`) and a variable the pattern bound outside the bitstring (`undefined_var_in_spec`). The
     * `<<>>` a bitstring generator expands to also keeps the generator's meta from it, where it had none.
     *
     * `elixir-lang/elixir@c92724d9b` ("EEP 52: Support for size expression in bitstring matching", #11558) and
     * `elixir-lang/elixir@00c35ad4d` ("Allow any expression in bitstring size outside of matches/guards"), first
     * released in v1.14.0-rc.0.
     */
    BITSTRING_SIZE_EXPANDED_AS_GUARD(sinceElixir = "1.14.0-rc.0"),

    /**
     * `^` reads the variables from before the pattern wherever a pattern is being expanded, a bitstring size
     * included. Before it, `^` needs the `match` context, which a size doesn't have, so `^` in a size raises
     * `pin_outside_of_match`.
     *
     * `elixir-lang/elixir@7454333fd` ("Require pin variable when accessing variable inside binary size in match",
     * #12588), first released in v1.15.0-rc.1.
     */
    PIN_IN_BITSTRING_SIZE(sinceElixir = "1.15.0-rc.1"),

    /**
     * A map key in a pattern may hold a variable on the right of `::`, as a bitstring size does. Before it, a variable
     * in the key's values or in a segment's size or unit raises `invalid_variable_in_map_key_match`.
     *
     * `elixir-lang/elixir@90c832788` ("Support bitstring specifies as map keys in pattern", #12586), first released in
     * v1.15.0-rc.1. In v1.15.0-rc.0 alone, `elixir-lang/elixir@7dc718b29` ("Replace inner AST for bitstring
     * modifiers", #12055) made every expanded spec read as a variable, so any bitstring key raised.
     */
    BITSTRING_SIZE_IN_MAP_KEY_PATTERN(sinceElixir = "1.15.0-rc.1"),

    /**
     * A float segment may be 16 bits wide. Before it, `float-size(16)` raises `bittype_float_size`.
     *
     * `elixir-lang/elixir@68661dfa9` ("Support 16bit floats in bitstrings", #10740), backported to v1.11.4 by
     * `elixir-lang/elixir@99ec7522d`. Elixir checks the OTP it runs on, which supports them from 24; from v1.15.0-rc.0
     * Elixir requires OTP 24.
     */
    HALF_FLOAT_SEGMENT(sinceElixir = "1.11.4", sinceOtp = "24.0-rc1"),

    /**
     * A pinned `binary` or `bitstring` segment followed by another in a pattern takes its size from the pinned value,
     * and a pinned variable on the left of `<>` in a match is allowed. Before it, both raise.
     *
     * `elixir-lang/elixir@58b8b93ee` ("Auto infer size of matched variable in bitstrings", #13106), first released in
     * v1.16.0-rc.1.
     */
    PINNED_BINARY_SEGMENT_INFERS_SIZE(sinceElixir = "1.16.0-rc.1"),

    /**
     * A pinned segment infers its size only when another segment follows it in a pattern. Before it, a pinned segment
     * last in a nested bitstring pattern inferred one too, so that bitstring's last part was sized.
     *
     * `elixir-lang/elixir@aea1a47b8` ("Only infer size in pinned variable when needed", #13423), first released in
     * v1.16.3.
     */
    PINNED_SEGMENT_INFERS_SIZE_ONLY_WHEN_SIZED(sinceElixir = "1.16.3"),

    /**
     * Each segment of a bitstring pattern must be a variable, a bitstring, a pin, a number or a binary, or it raises
     * `unknown_match` at the segment. Before it, only a `=` anywhere in the pattern's segments raises, as
     * `nested_match`, at the bitstring.
     *
     * `elixir-lang/elixir@e4f7ee448` ("Perform type inference using reverse arrows on all non-branching constructs",
     * #14145), first released in v1.19.0-rc.0.
     */
    BITSTRING_PATTERN_SEGMENT_VALIDATED(sinceElixir = "1.19.0-rc.0"),

    /**
     * A segment's specs read the variables from before the segment's value, so `<<n::size(n)>>` can't read the `n` it
     * binds, and a binding in a size outside a pattern is dropped after the segment.
     *
     * `elixir-lang/elixir@b3e3e8c6a` ("Do not consider variables from pattern in bitstring modifier", #14738), first
     * released in v1.19.0-rc.1.
     */
    BITSTRING_SIZE_HIDES_ITS_OWN_SEGMENT(sinceElixir = "1.19.0-rc.1"),

    /**
     * A segment without `::` reports an error at the bitstring when it has no metadata of its own. Before it, at the
     * last such segment before it that has metadata.
     *
     * `elixir-lang/elixir@5d794ab17` ("Pass correct bitstring meta during expansion"), first released in v1.20.0-rc.5.
     */
    BARE_SEGMENT_PASSES_BITSTRING_META(sinceElixir = "1.20.0-rc.5"),

    /**
     * `__STACKTRACE__`, `__CALLER__`, `__ENV__` and `__ENV__.field` in a pattern raise `invalid_pattern_in_match`.
     * Before it, `__STACKTRACE__` is read there as anywhere else: it raises `stacktrace_not_allowed` outside a `catch`
     * or `rescue` clause, and binds nothing inside one. `__CALLER__` raises `caller_not_allowed` as it does outside a
     * pattern, `__ENV__` raises `env_not_allowed`, and `__ENV__.field` is the field's value.
     *
     * `elixir-lang/elixir@e4d8b3a31` ("Raise on invalid use of compiler vars in match", #11189), first released in
     * v1.13.0-rc.0.
     */
    COMPILER_VARIABLES_REFUSED_IN_PATTERN(sinceElixir = "1.13.0-rc.0"),

    /**
     * A `catch` clause of three or more arguments and a guard raises `wrong_number_of_args_for_clause`, and a `for`
     * `reduce:` clause of two or more arguments and a guard raises `for_with_reduce_bad_block`. Before it, each head
     * expands as those arguments, and Elixir fails after expansion.
     *
     * `elixir-lang/elixir@0e4aaf00c` ("Correctly validate number of args for clauses with when in for and catch",
     * #13785), first released in v1.18.0-rc.0.
     */
    CATCH_WHEN_ARITY_CHECKED(sinceElixir = "1.18.0-rc.0"),

    /**
     * A `catch` clause of one argument, guarded or not, expands as `:throw` and that argument. Before it, the head
     * expands as written.
     *
     * `elixir-lang/elixir@01474e0cd` ("Type checking of try") and `elixir-lang/elixir@a7c8be77e` ("Ensure one arity
     * catch is always expanded to :throw"), first released in v1.18.0-rc.0.
     */
    CATCH_VALUE_THROWN(sinceElixir = "1.18.0-rc.0"),

    /**
     * What the right side of a `<-` in `with` or `for` binds is not visible to its pattern or anything after it, and its
     * pattern sees the env the right side left. Before it, the variables are visible to both, and the pattern sees the
     * env from before the right side. Before it, `with var <- e` is also rewritten to `var = e`, so a value that
     * doesn't match raises `MatchError`.
     *
     * `elixir-lang/elixir@82a9aa3ef` ("Make right side of <- behaviour consistent across for and with"), first released
     * in v1.13.0-rc.0.
     */
    GENERATOR_RIGHT_SIDE_SCOPED(sinceElixir = "1.13.0-rc.0"),

    /**
     * A `for` that `elixir_erl_for` builds as a reduce gives a bitstring generator the clause that skips a run its
     * pattern doesn't match only where every segment has the default size, as `no_var_size/1` throws for any other.
     * Before it, only a variable size throws.
     *
     * `elixir-lang/elixir@8fdef5c48` ("Properly track variables inside comprehensions size", #15247), first released in
     * v1.20.0-rc.5; `elixir-lang/elixir@b098c0406` ("Fix bin comprehensions when option is used", #15473), first
     * released in v1.20.2, replaces it with [BIT_GENERATOR_SKIP_KEEPS_OUTER_SIZES].
     */
    BIT_GENERATOR_SKIP_KEEPS_DEFAULT_SIZE_ONLY(sinceElixir = "1.20.0-rc.5", removedInElixir = "1.20.2"),

    /**
     * The reduce's skip clause is built where `no_unbound_var_size/2` keeps every size: the default, an integer, a
     * variable bound before the `for`, or an operator of them.
     *
     * `elixir-lang/elixir@b098c0406` ("Fix bin comprehensions when option is used", #15473), first released in v1.20.2.
     */
    BIT_GENERATOR_SKIP_KEEPS_OUTER_SIZES(sinceElixir = "1.20.2"),

    /**
     * `with` takes a list before its last argument as options, as `for` always has, so `with x <- y, [else: e] do`
     * has an `else`. Before it, that list is a clause.
     *
     * `elixir-lang/elixir@bc354c3a6` ("Handle options consistently in with/1 and for/1", #12223), first released in
     * v1.15.0-rc.0.
     */
    WITH_OPTIONS_BEFORE_LAST_ARGUMENT(sinceElixir = "1.15.0-rc.0"),

    /**
     * `&0`, or any `&N` below 1, inside a capture raises `invalid_arity_for_capture`, not `unallowed_capture_arg`.
     *
     * `elixir-lang/elixir@3827a319d` ("Improve error messages from bad capture operator usage", #11656), first released
     * in v1.14.0-rc.0.
     */
    CAPTURE_ARGUMENT_BELOW_ONE_IS_INVALID_ARITY(sinceElixir = "1.14.0-rc.0"),

    /**
     * A capture of a remote call whose module part has no `&N` reports its errors at the call, not at the `&`, and
     * `&f/a` and `&M.f/a` trace their lookup at `f` or `M.f`.
     *
     * `elixir-lang/elixir@6c068176d` ("Emit consistent position meta on fn capture traces", #12033), first released in
     * v1.14.0-rc.1.
     */
    REMOTE_CAPTURE_REPORTED_AT_CALL(sinceElixir = "1.14.0-rc.1"),

    /**
     * A capture of a local call, an operator or a special form, or of a remote call whose module part has an `&N`,
     * reports its errors at the call, not at the `&`.
     *
     * `elixir-lang/elixir@a4c700b23` ("Unify caret position in diagnostics"), first released in v1.16.0-rc.0.
     */
    CAPTURE_REPORTED_AT_CALL(sinceElixir = "1.16.0-rc.0"),

    /**
     * The variable for an `&N` is named `&N`, in the `nil` context, not `xN` in `elixir_fn`'s.
     *
     * `elixir-lang/elixir@4411dbe3f` ("Expand captured args with regular context", #12763), first released in
     * v1.16.0-rc.0.
     */
    CAPTURE_ARGUMENT_IN_NIL_CONTEXT(sinceElixir = "1.16.0-rc.0"),

    /**
     * Each distinct `&N` in a capture takes a hygiene counter, which its variable, named `capture`, carries, so the
     * variable is apart from every other.
     *
     * `elixir-lang/elixir@53c93b91d` ("Avoid nesting of capture inside macros"), first released in v1.17.0-rc.1.
     */
    CAPTURE_ARGUMENT_COUNTER(sinceElixir = "1.17.0-rc.1"),

    /**
     * A capture argument's variable records its position, as `capture` metadata after its counter.
     *
     * `elixir-lang/elixir@59a1ad913` ("Allow captures to be reconstructed on type system pretty printing"), first
     * released in v1.19.0-rc.1.
     */
    CAPTURE_ARGUMENT_POSITION_META(sinceElixir = "1.19.0-rc.1"),

    /**
     * The variable for an `&N` is named `_&`, in `elixir_fn`'s context, not `capture`.
     *
     * `elixir-lang/elixir@aae39c87d` ("Fix warnings"), first released in v1.20.0-rc.5.
     */
    CAPTURE_ARGUMENT_IN_ELIXIR_FN_CONTEXT(sinceElixir = "1.20.0-rc.5"),

    /**
     * `case`, `cond`, `receive`, `try`, `fn`, `with` and `for` each take a version once their clauses are expanded,
     * which advances the next variable's.
     *
     * `elixir-lang/elixir@603602e67` ("Implement reverse arrows for case", #15260), first released in v1.20.0-rc.5,
     * which adds the `{version, Counter}` metadata to each of them.
     */
    CLAUSES_TAKE_VERSION(sinceElixir = "1.20.0-rc.5"),

    /**
     * `alias` without `:as` of a module whose name isn't an Elixir alias, such as `alias :lists`, raises
     * `invalid_alias_module`. Before it, the alias is `Elixir.` and the text after the module's last dot.
     *
     * `elixir-lang/elixir@50579b41d` ("Compile time error when aliasing non-Elixir modules without :as", #11008),
     * first released in v1.13.0-rc.0.
     */
    IMPLICIT_ALIAS_NEEDS_ELIXIR_MODULE(sinceElixir = "1.13.0-rc.0"),

    /**
     * The pattern of `=` is expanded in the env the right side leaves, so it sees an alias, `require` or `import` made
     * there. Before it, the pattern sees the env from before the right side; the env after the `=` is the right
     * side's either way.
     *
     * `elixir-lang/elixir@739ad53fe` ("Break Macro.Env apart", #11164), first released in v1.13.0-rc.0.
     */
    PATTERN_SEES_RIGHT_SIDE_ENV(sinceElixir = "1.13.0-rc.0"),

    /**
     * `var!` marks its variable `if_undefined: :raise`, and an undefined variable honours `if_undefined` (`:apply`
     * makes it a local call). Before it, `var!` marks `var: true`, which raises `undefined_var_bang`, and `if_undefined`
     * is ignored.
     *
     * `elixir-lang/elixir@739ad53fe` ("Break Macro.Env apart", #11164), first released in v1.13.0-rc.0.
     */
    VAR_BANG_IF_UNDEFINED(sinceElixir = "1.13.0-rc.0"),

    /**
     * `as: nil` raises `invalid_alias_for_as`, and a `require` or `import` without `:as` leaves the aliases alone.
     * Before it, `as: nil` and a missing `:as` both alias the module to itself, which removes any alias named after it.
     *
     * `elixir-lang/elixir@69255ecbc` ("Do not leak alias from Elixir root and simplify defmodule implementation"),
     * first released in v1.16.0-rc.0.
     */
    ALIAS_AS_NIL_REJECTED(sinceElixir = "1.16.0-rc.0"),

    /**
     * An alias expands one step, to the module it was stored with. Before it, the module is looked up again among the
     * aliases, and so on until it names none.
     *
     * `elixir-lang/elixir@bc45fabd9` ("Do not expand aliases recursively", #12822), first released in v1.16.0-rc.0.
     */
    ALIAS_EXPANDS_ONE_STEP(sinceElixir = "1.16.0-rc.0"),

    /**
     * An `import`'s `only:` naming a definition the module doesn't export, or an `only:` or `except:` list naming one
     * twice, warns, and the duplicate is dropped. Before it, they raise `invalid_import` and `duplicated_import`.
     *
     * `elixir-lang/elixir@b24869687` ("Introduce mechanism to collect several errors in a module", #12275), first
     * released in v1.15.0-rc.0.
     */
    IMPORT_OPTION_MISTAKES_WARN(sinceElixir = "1.15.0-rc.0"),

    /**
     * An `import` of a module without `__info__/1` leaves out its `behaviour_info/1` and `module_info/0,1` before the
     * options apply. Before it, only `module_info/0,1` is left out, and only after them.
     *
     * `elixir-lang/elixir@90dd12a5b` ("Do not import _info functions from Erlang"), first released in v1.15.0-rc.0.
     */
    ERLANG_IMPORT_DROPS_BEHAVIOUR_INFO(sinceElixir = "1.15.0-rc.0"),

    /**
     * An `import`'s `only:` list warns of each key it didn't import, once what it imports is computed, so a special form
     * that raises the conflict raises first. Before it, from [IMPORT_OPTION_MISTAKES_WARN], it warns of each key the
     * module doesn't export, before the conflict is checked.
     *
     * `elixir-lang/elixir@d13f4155a` ("Do not warn unused imports twice, closes #13178"), first released in v1.16.0.
     */
    INVALID_IMPORT_READS_WHAT_IS_IMPORTED(sinceElixir = "1.16.0"),

    /**
     * An `import` that would bring in a special form warns and leaves it out, keeping the module's entry even when
     * nothing else is left. Before it, it raises `special_form_conflict`.
     *
     * `elixir-lang/elixir@206a81bc6` ("Refactor elixir_import to work with ok/error tuples"), first released in
     * v1.17.0-rc.0.
     */
    IMPORT_DISCARDS_SPECIAL_FORMS(sinceElixir = "1.17.0-rc.0"),

    /**
     * An `import`'s `except:` is checked before its `only:`. Before it, `only:` is checked first, and an `except:`
     * beside an `only:` list is `only_and_except_given` whatever its value.
     *
     * `elixir-lang/elixir@206a81bc6` ("Refactor elixir_import to work with ok/error tuples"), first released in
     * v1.17.0-rc.0.
     */
    IMPORT_VALIDATES_EXCEPT_FIRST(sinceElixir = "1.17.0-rc.0"),

    /**
     * `import M, only: :macros` of a module without `__info__/1` brings in no macros. Before it, it raises
     * `no_macros`.
     *
     * `elixir-lang/elixir@ac844f4db` ("Add Macro.Env.define_import/4"), first released in v1.17.0-rc.0.
     */
    IMPORT_ONLY_MACROS_WITHOUT_INFO(sinceElixir = "1.17.0-rc.0"),

    /**
     * The base of a multi-alias call (`alias base.{A, B}`) that doesn't expand to an atom raises `invalid_alias`.
     * Before it, the expander crashes.
     *
     * `elixir-lang/elixir@764235f1d` ("Fix expand crash on invalid multialias root", #14698), first released in
     * v1.19.0-rc.1.
     */
    INVALID_MULTI_ALIAS_BASE_RAISES(sinceElixir = "1.19.0-rc.1"),

    /**
     * A `require` or `import` of the module being defined raises `circular_module` before the module is looked for.
     * Before it, only a module that can't be loaded and is among the context modules raises it.
     *
     * `elixir-lang/elixir@44bdc7af2` ("Consistently raise for circular module requires", #12225), first released in
     * v1.15.0-rc.0.
     */
    CIRCULAR_MODULE_CHECKED_FIRST(sinceElixir = "1.15.0-rc.0"),

    /**
     * `import M, only: :sigils` passes over an arity-2 `sigil_` export whose letters are neither one lower-case letter
     * nor start with an upper-case one. From [DIGITS_IN_SIGIL_NAMES] until it, `is_sigil/1` crashes on one.
     *
     * `elixir-lang/elixir@b7a832ea3` ("Add missing catch-all in :elixir_import.is_sigil/1", #15264), first released in
     * v1.20.0-rc.5.
     */
    SIGIL_FILTER_TOLERATES_ANY_NAME(sinceElixir = "1.20.0-rc.5"),

    /**
     * The compiler parses source with `columns: true`, so a node's metadata carries its `column`.
     *
     * `elixir-lang/elixir@f632fc648` ("Set parser_options[:columns] to true by default", #12941), first released in
     * v1.16.0-rc.0.
     */
    COMPILER_PARSES_COLUMNS(sinceElixir = "1.16.0-rc.0"),

    /**
     * `Code.string_to_quoted/2`'s `column:` starts every line, not only the first: a line after it starts at that
     * column, past its own whitespace, except a line inside a heredoc, which starts at 1.
     *
     * `elixir-lang/elixir@dfafea092` ("Consider column in snippets", #13199), first released in v1.16.0.
     */
    CODE_COLUMN_STARTS_EVERY_LINE(sinceElixir = "1.16.0"),

    /**
     * `Code.string_to_quoted/2`'s `column:` starts the first line only again, and `indentation:` starts the lines after
     * it. From [CODE_COLUMN_STARTS_EVERY_LINE] until it, `column:` starts them.
     *
     * `elixir-lang/elixir@468228a23` ("Add :indentation to Code.string_to_quoted/2", #14406), first released in
     * v1.19.0-rc.0.
     */
    CODE_INDENTATION_STARTS_LATER_LINES(sinceElixir = "1.19.0-rc.0"),

    /**
     * `elixir_tokenizer:tokenize/3` answers `{ok, Line, Column, Warnings, Tokens}` from 1.13 until 1.17, where it ended
     * beside the warnings and the tokens. Before it, `{ok, Tokens}`, and the tokenizer printed its warnings through
     * `elixir_errors:erl_warn/3`.
     *
     * `elixir-lang/elixir@23bb08885` ("Add Code.Fragment.container_cursor_to_quoted/2", #11315) and
     * `elixir-lang/elixir@cc99995f7` ("Add operator handling to Code.cursor_context"), both first released in
     * v1.13.0-rc.0.
     */
    TOKENIZER_ANSWERS_ITS_END(sinceElixir = "1.13.0-rc.0"),

    /**
     * `elixir_tokenizer` warns that `^^^` is deprecated.
     *
     * `elixir-lang/elixir@d9a23d0d3` ("Deprecate ^^^"), first released in v1.12.0-rc.0.
     */
    TRIPLE_CARET_WARNS(sinceElixir = "1.12.0-rc.0"),

    /**
     * A quoted `Left.unquote(Expr)` call keeps its metadata as it is. Before it, the metadata is quoted ahead of the
     * call's other parts, so a variable in it, such as the line a `quote`'s prelude binds, is quoted as a variable.
     *
     * `elixir-lang/elixir@f2c4f9f9f` ("Do not escape metadata in unquote with dynamic expression"), first released in
     * v1.13.0-rc.0.
     */
    UNQUOTE_CALL_META_KEPT(sinceElixir = "1.13.0-rc.0"),

    /**
     * A name `quote` finds imported is marked `imports: [{arity, module}]`, for every arity imported under that name,
     * and a name two modules import at one arity raises `ambiguous_call` whatever the quoted arity. Before it, it is
     * marked `import: module` for the quoted arity only.
     *
     * `elixir-lang/elixir@169595f53` ("Change import metadata to imports as a list") and `elixir-lang/elixir@c47b731f7`
     * ("Track all arities in imports inside quotes", #11651), first released in v1.14.0-rc.0.
     */
    QUOTE_IMPORTS_EVERY_ARITY(sinceElixir = "1.14.0-rc.0"),

    /**
     * A node whose meta already has `imports:` keeps it when quoted. Before it, `import_meta/5` looks for `import:`,
     * which from [QUOTE_IMPORTS_EVERY_ARITY] no quote writes, so the name's imports are found again.
     *
     * `elixir-lang/elixir@64d6d3d34` ("Fix typo in meta key name in elixir_quote", #13570), first released in
     * v1.17.0-rc.0.
     */
    QUOTE_KEEPS_IMPORTS_META(sinceElixir = "1.17.0-rc.0"),

    /**
     * An `imports:` in a call's meta that isn't a non-empty list is no recorded import, so the call is looked up in the
     * env's imports. Before it, from [QUOTE_IMPORTS_EVERY_ARITY], one beside `context:` crashes the dispatch.
     *
     * `elixir-lang/elixir@f9263fdc5` ("Do not crash on invalid imports metadata"), first released in v1.17.0-rc.0.
     */
    QUOTE_IMPORTS_NON_LIST_FALLS_THROUGH(sinceElixir = "1.17.0-rc.0"),

    /**
     * An imported function is handed to the dispatch's callback as it is. Before it, it was expanded again as a remote
     * call, which traced `remote_function`: the only trace of a function a quoted import names, until
     * [QUOTED_IMPORT_FUNCTION_TRACED].
     *
     * `elixir-lang/elixir@1b6c31a0e` ("Avoid the number of duplicate traces on imports"), first released in
     * v1.18.0-rc.0.
     */
    IMPORTED_FUNCTION_NOT_REEXPANDED(sinceElixir = "1.18.0-rc.0"),

    /**
     * A function a quoted import names traces `remote_function` where it is found, in the dispatch and in
     * `Macro.expand/2`.
     *
     * `elixir-lang/elixir@bb8761a3c` ("Properly track imported function calls in tracer"), first released in
     * v1.19.0-rc.0, and its backport `ef002e2b1`, first released in v1.18.4.
     */
    QUOTED_IMPORT_FUNCTION_TRACED(sinceElixir = "1.18.4"),

    /**
     * `quote location: :keep` stores the file whole. Before it, the file is relative to the working directory it was
     * compiled in.
     *
     * `elixir-lang/elixir@e67a61108` ("Store complete path on quote keep"), first released in v1.15.0-rc.0,
     * and its backport `7535c0c40`, first released in v1.14.4.
     */
    QUOTE_KEEP_STORES_FULL_PATH(sinceElixir = "1.14.4"),

    /**
     * A `quote` given `file:` keeps the `line:` option in `keep: {file, line}`: a node's own line for `line: true`,
     * and 0 by default. Before it, `file:` keeps every node's own line whatever `line:` says.
     *
     * `elixir-lang/elixir@92e0e34a1` ("Respect line property when file is given", #13542), first released in
     * v1.17.0-rc.0.
     */
    QUOTE_KEEP_READS_LINE_OPTION(sinceElixir = "1.17.0-rc.0"),

    /**
     * A `quote` expands its prelude, the bindings of a dynamic `line:`, `file:` or `context:`, before it quotes its
     * body, and gives `bind_quoted:`'s values as the options expanded them. Before it, the body is quoted first, and
     * the prelude and the values are expanded with it, the values a second time.
     *
     * `elixir-lang/elixir@f0e97d0be` ("Solve bootstrap issues on dynamic options to quote"), first released in
     * v1.17.0-rc.0.
     */
    QUOTE_OPTIONS_EXPANDED_FIRST(sinceElixir = "1.17.0-rc.0"),

    /**
     * The head of a guarded definition, not its `when`, takes the `context:` a quoted `def`, `defp`, `defmacro`,
     * `defmacrop` or `@` gives its first argument.
     *
     * `elixir-lang/elixir@9581ba791` ("Annotate function definition and not when guard"), first released in
     * v1.16.0-rc.0.
     */
    QUOTED_DEF_CONTEXT_SKIPS_GUARD(sinceElixir = "1.16.0-rc.0"),

    /**
     * `elixir_def:store_definition/5` keeps the metadata of the head under a guard's `when`, as `extract_guards` takes
     * it. Before it, the whole head's, which for a guarded head is the `when`'s.
     *
     * `elixir-lang/elixir@c35d002dc` ("Fix column information in tests"), first released in v1.16.0-rc.0.
     */
    STORED_HEAD_SKIPS_GUARD(sinceElixir = "1.16.0-rc.0"),

    /**
     * `elixir_def:store_definition/10` stores each default arity of a definition with `context: :elixir_def` first in
     * its head's metadata. Before it, a default arity's metadata is the head's as written.
     *
     * `elixir-lang/elixir@f1bbb2cd3` ("Infer types from guards and do post-inference on stdlib", #15032), first
     * released in v1.20.0-rc.0.
     */
    DEFAULT_ARITY_STORED_WITH_CONTEXT(sinceElixir = "1.20.0-rc.0"),

    /**
     * A quoted node's metadata leaves out the `column` of its source. Before it, a `column` the parser gave is kept.
     *
     * `elixir-lang/elixir@cb9de080e` ("Strip column information on quote"), first released in v1.16.0-rc.0.
     */
    QUOTE_META_DROPS_COLUMN(sinceElixir = "1.16.0-rc.0"),

    /**
     * An `unquote` inside a `quote` is passed to the remote call `:elixir_quote.shallow_validate_ast/1`. Before it,
     * the unquoted expression is used as it is.
     *
     * `elixir-lang/elixir@cc68ad91c` ("Add shallow validation when unquoting AST", #13950), first released in
     * v1.18.0-rc.0.
     */
    UNQUOTE_SHALLOW_VALIDATED(sinceElixir = "1.18.0-rc.0"),

    /**
     * `Macro.escape/2` quotes the metadata of a `quote` it escapes, and the metadata argument of an unquoted call, as
     * it quotes any other term, and a `quote`'s `bind_quoted` bindings leave out the `column` of the `quote`'s
     * metadata. Before it, from [QUOTE_META_DROPS_COLUMN], the escaped metadata's `column` is dropped and the rest kept
     * as it is; before both, all of it is kept as it is. From it, the first element of a list it escapes is escaped as
     * a term, so a `quote` there is escaped as any other tuple.
     *
     * `elixir-lang/elixir@dea845602` ("Escape meta within existing quote extensions", #14832), first released in
     * v1.19.0.
     */
    QUOTE_EXTENSION_META_ESCAPED(sinceElixir = "1.19.0"),

    /**
     * `Macro.escape/2` reads a tuple as a `quote`, an `unquote` or an unquoted call, or prunes its metadata, only where
     * its metadata is a list. Before it, any metadata matches.
     *
     * `elixir-lang/elixir@4e478b375` ("Correctly Macro.escape :quote triplet without meta", #13594), first released in
     * v1.17.0-rc.0.
     */
    ESCAPE_HEADS_NEED_LIST_META(sinceElixir = "1.17.0-rc.0"),

    /**
     * `Macro.escape(_, prune_metadata: true)` keeps a node's `delimiter` with its `line` and `no_parens`.
     *
     * `elixir-lang/elixir@e7ec9a0d0` ("prune_metadata keeps delimiters", #13911), first released in v1.18.0-rc.0.
     */
    ESCAPE_PRUNE_KEEPS_DELIMITER(sinceElixir = "1.18.0-rc.0"),

    /**
     * An `unquote` inside a `quote` is passed to `:elixir_quote.unquote/1` in place of `shallow_validate_ast/1`, and a
     * `quote` outside a pattern or guard is wrapped in `:elixir_quote.validate_quote/1`.
     *
     * `elixir-lang/elixir@3a038d176` ("Wrap quote in a function that will implement recursive types"), first released
     * in v1.20.0.
     */
    UNQUOTE_VALIDATED_BY_UNQUOTE(sinceElixir = "1.20.0"),

    /**
     * A `quote` with `unquote` in a pattern or guard raises `quote_in_pattern_with_unquote`.
     *
     * `elixir-lang/elixir@0f9072a1d` ("Cleaner error message for unquote when quote is used in a pattern", #15469),
     * first released in v1.20.2.
     */
    QUOTE_IN_PATTERN_WITH_UNQUOTE_RAISES(sinceElixir = "1.20.2"),

    /**
     * In a module body, an `alias` that defines a name or an `import` that imports something expands to a call that
     * warns of it at run time, unless `warn: false` or a quote's `context` says not to. Before it, each expands to the
     * module.
     *
     * `elixir-lang/elixir@f44aa8d71` ("Allow aliases and imports to be enabled conditionally in module body", #13975),
     * first released in v1.18.0-rc.0.
     */
    DIRECTIVE_WARNS_AT_RUN_TIME(sinceElixir = "1.18.0-rc.0"),

    /**
     * In a module body, a `require` expands to a call that warns of it at run time, as [DIRECTIVE_WARNS_AT_RUN_TIME]'s
     * directives do. Before it, it expands to the module.
     *
     * `elixir-lang/elixir@bba554239` ("Do not warn on conditional requires or requires from quote"), first released in
     * v1.20.0-rc.0.
     */
    REQUIRE_WARNS_AT_RUN_TIME(sinceElixir = "1.20.0-rc.0"),

    /**
     * In a module body, a remote call of a macro whose module isn't required sees the macro only when its module is
     * already loaded on the node, since the deprecation check, which loads it, now runs after the macro check. Before
     * it, the check loads the module first, so the call raises `unrequired_module`.
     *
     * `elixir-lang/elixir@8fca53ad3` ("Ensure deprecated macros emit warnings"), first released in v1.12.2.
     */
    UNREQUIRED_MACRO_SEEN_ONLY_WHEN_LOADED(sinceElixir = "1.12.2"),

    /**
     * A remote call of a macro whose module isn't required is a call of a function, which fails at run time. Before it,
     * it raises `unrequired_module` when the macro is seen.
     *
     * `elixir-lang/elixir@a3b12428f` ("Let runtime pass check for unrequired macros"), first released in v1.13.0-rc.0.
     */
    UNREQUIRED_MACRO_CALLED_AS_FUNCTION(sinceElixir = "1.13.0-rc.0"),

    /**
     * A struct key that doesn't expand to an atom raises `invalid_key_for_struct` before the struct is read. Before it,
     * a build raises the struct function's `KeyError`, and an update or a match raises `unknown_key_for_struct`.
     *
     * `elixir-lang/elixir@514355f3d` ("Type inference for structs and type checking for dot/remote", #13518), first
     * released in v1.17.0-rc.0.
     */
    STRUCT_KEYS_MUST_BE_ATOMS(sinceElixir = "1.17.0-rc.0"),

    /**
     * Inside a function, a struct update or match reads no struct, so an undefined struct or an unknown key is left to
     * the type checker.
     *
     * `elixir-lang/elixir@a0ef7f0c3` ("Move struct validation in patterns and updates to type checker"), first released
     * in v1.20.0-rc.2.
     */
    STRUCT_KEYS_IN_FUNCTIONS_LEFT_TO_TYPES(sinceElixir = "1.20.0-rc.2"),

    /**
     * In its own body, the module being defined has no struct until it defines `__struct__`, so `%__MODULE__{}` is
     * `inaccessible_struct`. Before it, Elixir calls the `__struct__` of a loaded module of the same name, if there is
     * one, so the answer depends on what the compiling node has loaded.
     *
     * `elixir-lang/elixir@b78b48058`, a backport of `elixir-lang/elixir@904072081` ("Raise on missing struct for module
     * conflict", #12113), first released in v1.14.1.
     */
    STRUCT_OF_MODULE_BEING_DEFINED_NEVER_LOADED(sinceElixir = "1.14.1"),

    /**
     * Inside a `catch` or `rescue` clause, `System.stacktrace()` expands to `__STACKTRACE__`, with no dispatch.
     *
     * Removed by `elixir-lang/elixir@011e25fe8` ("Consistently return an empty list for System.stacktrace"), first
     * released in v1.14.0-rc.0.
     */
    SYSTEM_STACKTRACE_REWRITTEN(removedInElixir = "1.14.0-rc.0"),

    /**
     * An anonymous call whose function expands to an atom, such as `:a.()`, raises `invalid_function_call`.
     *
     * Removed by `elixir-lang/elixir@a52133fdf` ("Remove more checks that can now be performed by the type system"),
     * first released in v1.18.0-rc.0.
     */
    ANONYMOUS_CALL_OF_ATOM_REFUSED(removedInElixir = "1.18.0-rc.0"),

    /**
     * A remote call whose last argument is a keyword list with `->` clauses as a value raises `invalid_clauses` at the
     * call. After it, the `->` raises `unhandled_arrow_op` when the argument is expanded.
     *
     * Removed by `elixir-lang/elixir@150849476` ("Remove assert_no_clauses check as we already handle ->"), first
     * released in v1.18.0-rc.0.
     */
    CLAUSES_REFUSED_IN_CALL(removedInElixir = "1.18.0-rc.0"),

    /**
     * A map lookup with parentheses in a guard, such as `m.a()`, raises `parens_map_lookup`. Before it, the reason is
     * `parens_map_lookup_guard`.
     *
     * `elixir-lang/elixir@00c35ad4d` ("Allow any expression in bitstring size outside of matches/guards"), first
     * released in v1.14.0-rc.0.
     */
    PARENS_MAP_LOOKUP_ATOM(sinceElixir = "1.14.0-rc.0"),

    /**
     * `+` or `-` of a number expands to the signed number in every context. Before it, only a pattern folds it, and
     * elsewhere it stays a call of `:erlang.+/1` or `:erlang.-/1`.
     *
     * `elixir-lang/elixir@55fbc528f` ("Always rewrite signed numbers during expansion", #12955), first released in
     * v1.16.0-rc.0.
     */
    SIGNED_NUMBER_REWRITTEN_EVERYWHERE(sinceElixir = "1.16.0-rc.0"),

    /**
     * In a pattern or a guard, a remote call's receiver is expanded without `prepare_write`, its arguments are expanded
     * in turn from the receiver's state, and `+` or `-` folds only an argument written as a number. Before it, the
     * receiver is expanded after `prepare_write` and each argument from the state before the call, as outside a
     * pattern, and the fold reads the expanded argument.
     *
     * `elixir-lang/elixir@860f485bd` ("Inference of patterns", #13909), first released in v1.18.0-rc.0.
     */
    REMOTE_CALL_IN_PATTERN_EXPANDS_ARGUMENTS_IN_TURN(sinceElixir = "1.18.0-rc.0"),

    /**
     * `Atom.to_string/1` is inlined as `:erlang.atom_to_binary/1`. Before it, it is rewritten to
     * `:erlang.atom_to_binary/2`.
     *
     * `elixir-lang/elixir@8c09306ee` ("Use :erlang.atom_to_binary/1", #11541), first released in v1.14.0-rc.0.
     */
    ATOM_TO_STRING_INLINED(sinceElixir = "1.14.0-rc.0"),

    /**
     * `Node.spawn_monitor/2,4` are inlined as `:erlang.spawn_monitor/2,4`.
     *
     * `elixir-lang/elixir@5a5e5d244` ("Add Node.spawn_link", #11540), first released in v1.14.0-rc.0.
     */
    NODE_SPAWN_MONITOR_INLINED(sinceElixir = "1.14.0-rc.0"),

    /**
     * `Map.intersect/2` is inlined as `:maps.intersect/2`.
     *
     * `elixir-lang/elixir@2fdec6329` ("Inline Map.intersect/2 and delegate to :maps.merge_with/2"), first released in
     * v1.15.0-rc.0.
     */
    MAP_INTERSECT_INLINED(sinceElixir = "1.15.0-rc.0"),

    /**
     * `Process.alias/0,1` and `Process.unalias/1` are inlined as `:erlang.alias/0,1` and `:erlang.unalias/1`, and
     * `Process.monitor/2` is rewritten to `:erlang.monitor/3`.
     *
     * `elixir-lang/elixir@65829ef4e` ("Add Process.alias/0,1 and Process.unalias/1", #12020), first released in
     * v1.15.0-rc.0.
     */
    PROCESS_ALIAS_INLINED(sinceElixir = "1.15.0-rc.0"),

    /**
     * `Map.from_keys/2` is inlined as `:maps.from_keys/2`, and `Float.to_charlist/1` and `Float.to_string/1` are
     * rewritten to `:erlang.float_to_list/2` and `:erlang.float_to_binary/2`.
     *
     * `elixir-lang/elixir@f0fcd64f9` ("Inline more functions", #13692), first released in v1.18.0-rc.0.
     */
    MAP_FROM_KEYS_INLINED(sinceElixir = "1.18.0-rc.0"),

    /**
     * `String.to_atom/1` and `String.to_existing_atom/1` are inlined as `:erlang.binary_to_atom/1` and
     * `:erlang.binary_to_existing_atom/1`, and `Tuple.append/2` is no longer inlined as `:erlang.append_element/2`.
     * Before it, the two are rewritten to `:erlang.binary_to_atom/2` and `:erlang.binary_to_existing_atom/2`.
     *
     * `elixir-lang/elixir@8e455b766` ("More type checking"), first released in v1.18.0-rc.0.
     */
    STRING_TO_ATOM_INLINED(sinceElixir = "1.18.0-rc.0"),

    /**
     * `Kernel.elem/2`, `Kernel.is_map_key/2` and `Kernel.put_elem/3` are rewritten in a guard only, where each is
     * allowed, and the `Map`, `Tuple` and `Process.group_leader/2`, `send_after/3,4` rewrites are dropped. Before it,
     * they are rewritten in a body as well, and in a guard `Kernel.put_elem/3` becomes `:erlang.setelement/3`, which
     * isn't a guard function, and raises `invalid_guard`.
     *
     * `elixir-lang/elixir@87582af54` ("Preserve evaluation order when rewriting", #15389), first released in
     * v1.20.0-rc.6.
     */
    PUT_ELEM_IN_GUARD(sinceElixir = "1.20.0-rc.6"),

    /**
     * `Macro.escape/1` writes a bitstring's trailing `binary` specifier as the name `{binary, [], nil}`, where it wrote
     * the call `binary()`.
     *
     * `elixir-lang/elixir@c64606b76` ("Warn on missing parentheses in bitstring modifiers", #11862), first released in
     * v1.15.0-rc.0.
     */
    ESCAPED_BINARY_SPEC_IS_A_NAME(sinceElixir = "1.15.0-rc.0"),

    /**
     * `Macro.quoted_literal?/1` takes `__MODULE__` for a literal, and so an alias starting with it. Before it, both are
     * calls.
     *
     * `elixir-lang/elixir@3d2c3101c` ("Add Macro.expand_literals/2 and do partial literal expansion in @"), first
     * released in v1.14.1.
     */
    QUOTED_LITERAL_MODULE(sinceElixir = "1.14.1"),

    /**
     * `Macro.quoted_literal?/1` takes a bitstring for a literal when each segment is an integer or a binary, sized or
     * typed only by literal modifiers. Before it, every bitstring is a call.
     *
     * `elixir-lang/elixir@3b41b84a3` ("Macro.quoted_literal?/1 supports bitstring literals", #12270), first released
     * in v1.15.0-rc.0.
     */
    QUOTED_LITERAL_BITSTRING(sinceElixir = "1.15.0-rc.0"),

    /**
     * A `rescue` clause whose argument is a call, a block or a tuple other than a pair is macro-expanded once, and is
     * invalid unless that expands it. Before it, the argument is what `_ in` reads.
     *
     * `elixir-lang/elixir@d739957b3` ("Expand left side of -> in rescue, closes #12209"), first released in
     * v1.15.0-rc.0.
     */
    RESCUE_CALL_EXPANDED_AS_MACRO(sinceElixir = "1.15.0-rc.0"),

    /**
     * `__ENV__` has `versioned_vars` where it had `vars`, `current_vars`, `unused_vars`, `prematch_vars` and
     * `contextual_vars`.
     *
     * `elixir-lang/elixir@739ad53fe` ("Break Macro.Env apart", #11164) and, for `vars`, `elixir-lang/elixir@6ba365df0`
     * ("Remove Mix.Env.vars from elixir_env.erl as well"), both first released in v1.13.0-rc.0.
     */
    MACRO_ENV_VERSIONED_VARS(sinceElixir = "1.13.0-rc.0"),

    /**
     * A remote macro is called, and its output expanded, from the state before its receiver. Before it, from the state
     * after, whose write `elixir_env:prepare_write/1` opened, so `__CALLER__.current_vars` writes the caller's variables.
     *
     * `elixir-lang/elixir@739ad53fe` ("Break Macro.Env apart", #11164), first released in v1.13.0-rc.0.
     */
    REMOTE_MACRO_FROM_STATE_BEFORE_RECEIVER(sinceElixir = "1.13.0-rc.0"),

    /**
     * Elixir's static options, `bootstrap` and `identifier_tokenizer`, are in `persistent_term`, read by
     * `elixir_config:is_bootstrap/0` and `identifier_tokenizer/0`. Before it they are in the config table, read by
     * `elixir_config:get/1,2`.
     *
     * `elixir-lang/elixir@f97137894` ("Assume Elixir is not started when accessing configs"), first released in
     * v1.13.0-rc.0.
     */
    STATIC_OPTIONS_IN_PERSISTENT_TERM(sinceElixir = "1.13.0-rc.0"),

    /**
     * `erlang:max/2` and `erlang:min/2` are guard functions.
     *
     * `erlang/otp@5da4b90d86` ("Allow max/2 and min/2 to be used in guards"), first released in OTP 26.0-rc1.
     */
    MAX_AND_MIN_GUARDS(sinceOtp = "26.0-rc1"),

    /**
     * `application:load/1` refuses an application whose env has an entry other than `{Key, Value}` with an atom key no
     * other entry has. Before it, any key is taken, and a later entry for a key replaces an earlier one.
     *
     * `erlang/otp@753c719a43` ("kernel: Reject .app files with invalid parameters"), first released in OTP 26.0-rc1.
     */
    APP_ENV_PARAMETERS_CHECKED(sinceOtp = "26.0-rc1"),

    /**
     * `erl_scan` takes a caret escape only of `?`, which is DEL, `@` to `_` and `a` to `z`. Before it, `\^C` is any
     * character's code with all but its five low bits cleared, so `\^?` is 31.
     *
     * `erlang/otp@b0b36babf2` ("Reject invalid use of caret notation"), first released in OTP 26.0-rc1.
     */
    CARET_NOTATION_CHECKED(sinceOtp = "26.0-rc1"),

    /**
     * `erlang:make_fun/3` takes an arity only up to 255. Before it, any small arity is taken whole.
     *
     * `erlang/otp@04b85c6580` ("erts: Shrink ErlFunThing structure"), first released in OTP 25.0-rc3.
     */
    MAKE_FUN_ARITY_CHECKED(sinceOtp = "25.0-rc3"),

    /**
     * `erl_scan` reads `"""` as the start of a triple-quoted string. Before it, `"""` is an empty string and the start of
     * another, which `erl_parse` joins.
     *
     * `erlang/otp@ff367d9f56` ("Implement triple-quoted strings"), first released in OTP 27.0-rc1.
     */
    TRIPLE_QUOTED_STRINGS(sinceOtp = "27.0-rc1"),

    /**
     * `erl_scan` refuses two adjacent string literals with no white space between them. Before it, `erl_parse` joins
     * them.
     *
     * `erlang/otp@e82b029542` ("Make an error of adjacent string literals without intervening white space"), first
     * released in OTP 27.0-rc1.
     */
    ADJACENT_STRINGS_NEED_WHITE_SPACE(sinceOtp = "27.0-rc1"),

    /**
     * `erlang:is_integer/3` is a guard function.
     *
     * `erlang/otp@64b2fde4e5` ("erts: Add guard BIF `erlang:is_integer/3`"), first released in OTP 29.0-rc1.
     */
    IS_INTEGER_RANGE_GUARD(sinceOtp = "29.0-rc1"),

    /**
     * `erlang:is_record/1` is a guard function.
     *
     * `erlang/otp@5b5f2d7463` ("Implement native records"), first released in OTP 29.0-rc1.
     */
    IS_RECORD_GUARD(sinceOtp = "29.0-rc1"),

    /**
     * Once a module's body has run, its functions' local calls are checked by the type checker, which walks the
     * definitions and reports each bad call where it reaches it, and only if no error was reported before. Before it,
     * every bad call is reported, sorted by the calling definition and the call's position.
     *
     * `elixir-lang/elixir@cb2e03688` ("Perform return type inference and application across local calls", #13984),
     * first released in v1.18.0-rc.0.
     */
    POST_MODULE_LOCAL_CHECKS_TYPED(sinceElixir = "1.18.0-rc.0"),

    /**
     * The type checker checks a local call, visiting the function it calls, before the call's arguments. Before it,
     * the arguments come first.
     *
     * `elixir-lang/elixir@e4f7ee448` ("Perform type inference using reverse arrows on all non-branching constructs",
     * #14145), first released in v1.19.0-rc.0.
     */
    LOCAL_CALL_CHECKED_BEFORE_ARGUMENTS(sinceElixir = "1.19.0-rc.0"),

    /**
     * The type checker visits a module's public definitions in ascending name and arity. Before it, they are visited
     * descending, as the definition table lists them. `in` joins its comparisons with `Kernel.and/2` and
     * `Kernel.or/2`, where it used `:erlang.andalso/2` and `:erlang.orelse/2`, and its `:erlang.is_integer/1` checks
     * are generated.
     *
     * `elixir-lang/elixir@f1bbb2cd3` ("Infer types from guards and do post-inference on stdlib", #15032), first
     * released in v1.20.0-rc.0.
     */
    GUARDS_INFER_TYPES(sinceElixir = "1.20.0-rc.0"),

    /**
     * A file whose top-level forms are all `defmodule Name, do: block` compiles each module directly, with no
     * `Kernel.defmodule/2` dispatch, no alias or `require` of the module where it is defined, and no module variables.
     *
     * `elixir-lang/elixir@11d5c33bb` ("Bypass evaluator on fast compile"), first released in v1.13.0-rc.0.
     */
    DEFMODULE_FAST_PATH(sinceElixir = "1.13.0-rc.0"),

    /**
     * A module compiled directly in a file of only modules is put first in its own `context_modules`. Before it, they
     * are the file's.
     *
     * `elixir-lang/elixir@6549b00eb` ("Ensure context modules are handled in optimized defmodule"), first released in
     * v1.13.2.
     */
    FAST_PATH_ADDS_CONTEXT_MODULE(sinceElixir = "1.13.2"),

    /**
     * `defmodule` records the module it defines with a `require` of it, which aliases only a nested name. Before it,
     * it uses an `alias` with `as: nil` for a root name, which removes any alias of that name.
     *
     * `elixir-lang/elixir@69255ecbc` ("Do not leak alias from Elixir root and simplify defmodule implementation"),
     * first released in v1.16.0-rc.0.
     */
    DEFMODULE_ALIASES_THROUGH_REQUIRE(sinceElixir = "1.16.0-rc.0"),

    /**
     * `defmodule` and the `def*` macros raise inside a pattern or a guard. Before it, a `def*` there raises as one
     * inside a function, and `defmodule` isn't checked.
     *
     * `elixir-lang/elixir@9d32d1535` ("Raise for def* inside pattern/guard"), first released in v1.15.0-rc.0.
     */
    DEFINER_REFUSED_IN_MATCH_OR_GUARD(sinceElixir = "1.15.0-rc.0"),

    /**
     * The modules `True`, `False` and `Nil` are reserved, as `Any` and `Elixir` are, so defining one raises.
     *
     * `elixir-lang/elixir@873b7c2e2` ("Warn if any of True, False, and Nil aliases are used", #11731), first released
     * in v1.14.0-rc.0.
     */
    BOOLEAN_AND_NIL_MODULES_RESERVED(sinceElixir = "1.14.0-rc.0"),

    /**
     * A bodiless function head with a guard reports `invalid_function_head` and compilation carries on. Before it, it
     * raises `missing_option`.
     *
     * `elixir-lang/elixir@5abcc3326` ("Improve error message and docs for headless clauses, closes #15104"), first
     * released in v1.20.0-rc.2.
     */
    FUNCTION_HEAD_GUARDS_CONTINUE(sinceElixir = "1.20.0-rc.2"),

    /**
     * A module name holding `/` or `\` is invalid.
     *
     * `elixir-lang/elixir@9fb7c9f9e` ("Do not allow slashes in module names"), first released in v1.13.0-rc.0.
     */
    MODULE_NAME_REJECTS_SLASHES(sinceElixir = "1.13.0-rc.0"),

    /**
     * `elixir_quote:linify_with_context_counter/3` is given its caller's metadata, and where that holds
     * `generated: true` it marks every node so: a macro's output from the call, `Macro.expand_once/2`'s from the
     * expression, and `Module.create/3`'s body from its options. Before it, it is given only a line.
     *
     * `elixir-lang/elixir@824f81010` ("Automatically cascade generated: true on macro expansion", #11976), first
     * released in v1.15.0-rc.0, and its backport `7a90dbf9d`, first released in v1.14.0-rc.0.
     */
    LINIFY_CASCADES_GENERATED(sinceElixir = "1.14.0-rc.0"),

    /**
     * `elixir_quote:linify_with_context_counter/3` marks a node `generated: true` only where its metadata doesn't
     * start with that entry already. Before it, it adds the entry to every node.
     *
     * `elixir-lang/elixir@a7b208535` ("Avoid adding several generated annotations"), first released in v1.15.0-rc.0.
     */
    LINIFY_GENERATED_ONCE(sinceElixir = "1.15.0-rc.0"),

    /**
     * `elixir:env_for_eval/1` keeps a `Macro.Env`'s `context_modules`. Before it, it clears them.
     *
     * `elixir-lang/elixir@71441623c` ("Update CHANGELOG and TODOs"), first released in v1.18.0-rc.0.
     */
    EVAL_ENV_KEEPS_CONTEXT_MODULES(sinceElixir = "1.18.0-rc.0"),

    /**
     * `Code`'s evaluations give the binding by `elixir_erl_var:dump_binding`'s fold over a map of the variables: by
     * `{name, context}` descending, up to the 32 variables a map keeps in order, and a name given twice takes the
     * value given last. Before it, the binding is sorted, a variable without a context named by its name alone, and
     * a name given twice takes the value given first.
     *
     * `elixir-lang/elixir@37b6b03ef` ("Use maps as bindings on Erlang/OTP 24 for faster evaluation") and
     * `elixir-lang/elixir@f0b227d40` ("No longer auto-sort bindings"), first released in v1.12.0-rc.0.
     */
    EVAL_BINDING_DESCENDS(sinceElixir = "1.12.0-rc.0"),

    /**
     * `Code`'s evaluation of what compiles to an atom gives back the binding it was given. Before it, it gives the
     * binding as it loads it: reversed, a name without a context as `{name, nil}`.
     *
     * `elixir-lang/elixir@9137fd1cb` ("Do not return context tuples on optimized eval"), first released in v1.12.3.
     */
    EVAL_ATOM_GIVES_ITS_BINDING(sinceElixir = "1.12.3"),

    /**
     * `Code`'s evaluation of an integer or a float gives back the binding it was given, as an atom's does. Before it,
     * it gives the binding the evaluation leaves.
     *
     * `elixir-lang/elixir@fdf96ad48` ("Prune binding from env and on literals"), first released in v1.14.2.
     */
    EVAL_NUMBER_GIVES_ITS_BINDING(sinceElixir = "1.14.2"),

    /**
     * A parallel compile loads a module it compiles only once code asks for it, so where the code path already holds a
     * compiled copy of the module, that copy is the one code sees. Before it, the module compiled is loaded as it
     * compiles.
     *
     * `elixir-lang/elixir@64a387da8` ("Load modules lazily and only if needed", #14453), first released in
     * v1.19.0-rc.0.
     */
    LAZY_MODULE_LOADING(sinceElixir = "1.19.0-rc.0"),

    /**
     * `Code.ensure_compiled!/1` is defined. Before it, a call of it raises `UndefinedFunctionError`.
     *
     * `elixir-lang/elixir@bc63b5fb8` ("Add ensure_compiled! to better handle deadlocks, closes #10802"), first released
     * in v1.12.0-rc.0.
     */
    ENSURE_COMPILED_BANG(sinceElixir = "1.12.0-rc.0"),

    /**
     * `Code.eval_string/3` raises `ArgumentError` for a binding that isn't a list. Before it, `elixir_erl_var:load_binding`
     * raises `FunctionClauseError`.
     *
     * `elixir-lang/elixir@d61ba915b` ("Raise `ArgumentError` on invalid binding in `Code.eval_string/3` (#15146)"),
     * first released in v1.20.0-rc.3.
     */
    EVAL_STRING_CHECKS_THE_BINDING(sinceElixir = "1.20.0-rc.3"),

    /**
     * `Code.require_file/2` releases a file whose code raised, so a later require of it runs it again. Before it, the file
     * stays acquired, and a later require waits for it without end.
     *
     * `elixir-lang/elixir@d33ea6e96` ("require_file releases the file if compilation fails"), first released in v1.20.1.
     */
    REQUIRE_FILE_RELEASES_A_RAISED_FILE(sinceElixir = "1.20.1"),

    /**
     * An evaluated file's stacktrace starts with a frame naming the file and the line that raised. Before it, the
     * stacktrace starts at `erl_eval`'s frames, the same for every line.
     *
     * `elixir-lang/elixir@57ee3e811` ("Improve eval stacktraces on Erlang/OTP 25+", #11665), first released in
     * v1.14.0-rc.0, on OTP 25 and later.
     */
    EVAL_STACKTRACE_NAMES_THE_FILE(sinceElixir = "1.14.0-rc.0", sinceOtp = "25.0-rc1"),

    /**
     * A function's default arguments are expanded in turn, each seeing the variables the ones before it bound. Before
     * it, each is expanded from the state before the defaults.
     *
     * `elixir-lang/elixir@4cc92a75b` ("Fix variable declaration in default argument block", #11758), first released
     * in v1.14.0-rc.0.
     */
    DEFAULT_ARGUMENTS_THREAD_STATE(sinceElixir = "1.14.0-rc.0"),

    /**
     * Whether a definition has unquote fragments counts quote levels: an `unquote` inside a `quote` in the body isn't
     * one, and neither is anything in a `quote`'s options. Before it, any `unquote` anywhere in the definition is.
     *
     * `elixir-lang/elixir@146fb4e3f` ("Make has_unquote/1 quote-aware", #12836), first released in v1.16.0-rc.0.
     */
    HAS_UNQUOTES_QUOTE_AWARE(sinceElixir = "1.16.0-rc.0"),

    /**
     * Whether a definition has unquote fragments reads a call's name at the call's quote level. Before it, the name
     * is read outside any `quote`.
     *
     * `elixir-lang/elixir@4d56bdd89` ("Do not reset quote level on calls in `has_unquotes/2`"), first released in
     * v1.20.0-rc.5.
     */
    HAS_UNQUOTES_NAME_AT_QUOTE_LEVEL(sinceElixir = "1.20.0-rc.5"),

    /**
     * A definition's head and body are escaped together, as one tuple, when either has unquote fragments. Before it,
     * the head is always escaped and the body only when the body itself has them.
     *
     * `elixir-lang/elixir@ee4e0be94` ("Reduce AST metadata compiled in definitions"), first released in v1.15.0-rc.0.
     */
    DEFINITION_ESCAPES_HEAD_AND_BODY_TOGETHER(sinceElixir = "1.15.0-rc.0"),

    /**
     * A bitstring segment whose value expands to a list or an atom raises `invalid_literal`.
     *
     * Removed by `elixir-lang/elixir@860f485bd` ("Inference of patterns", #13909), first released in v1.18.0-rc.0.
     */
    BITSTRING_LIST_OR_ATOM_SEGMENT_REJECTED(removedInElixir = "1.18.0-rc.0"),

    /**
     * `elixir_utils:returns_boolean/1` holds of `lists:member/2`.
     *
     * `elixir-lang/elixir@a37120810` ("Tag lists member as returning boolean"), first released in v1.20.1.
     */
    RETURNS_BOOLEAN_LISTS_MEMBER(sinceElixir = "1.20.1"),

    /**
     * The `case` of `if`, `!`, `and` and `or` has `type_check: :expr` after `optimize_boolean: true`, and that of `&&`
     * and `||` has it alone. The `false` and `true` clauses `rewrite_case_clauses` builds are no longer
     * `generated: true`.
     *
     * `elixir-lang/elixir@c3dc6c86d` ("Detect never matching clauses and patterns", #13968), first released in
     * v1.18.0-rc.0.
     */
    ANNOTATE_CASE(sinceElixir = "1.18.0-rc.0"),

    /**
     * The `false`-or-`nil` guard of `if`, `unless`, `!`, `&&` and `||` is `:erlang.orelse/2` of two `:erlang.=:=/2`,
     * generated, where it was `Kernel.in(x, [false, nil])`; `rewrite_case_clauses` reads the variable by name.
     *
     * `elixir-lang/elixir@19c628ae2` ("Mark invididual guards of ||, &&, if, and unless as generated"), first released
     * in v1.20.0-rc.0.
     */
    FALSE_OR_NIL_INLINE(sinceElixir = "1.20.0-rc.0"),

    /**
     * The `badbool` clause of `and` and `or` is generated.
     *
     * `elixir-lang/elixir@30b59edf3` ("Track types across case clauses", #15080), first released in v1.20.0-rc.2.
     */
    BOOLEAN_CHECK_ERROR_GENERATED(sinceElixir = "1.20.0-rc.2"),

    /**
     * `unless` gives a `case` of its own, where it gave `if` with its clauses swapped; and the `type_check` of the
     * boolean macros' `case` is `{:case, operator}`.
     *
     * `elixir-lang/elixir@a2a669eb7` ("Improve error messages in many Kernel operations"), first released in
     * v1.20.0-rc.2.
     */
    UNLESS_DIRECT_CASE(sinceElixir = "1.20.0-rc.2"),

    /**
     * `raise/1` gives `:erlang.error(exception, :none, error_info: %{module: Exception})`, where it gave
     * `:erlang.error(exception)`.
     *
     * `elixir-lang/elixir@4b6e92833` ("Better format Elixir exceptions in Erlang", #10977), first released in
     * v1.13.0-rc.0. Elixir checks the OTP it runs on, from 24; from v1.15.0-rc.0 Elixir requires OTP 24.
     */
    RAISE_ERROR_INFO(sinceElixir = "1.13.0-rc.0", sinceOtp = "24.0-rc1"),

    /**
     * `reraise/2` gives `:erlang.raise/3` alone, where it wrapped it in `:erlang.error/1`.
     *
     * `elixir-lang/elixir@1ca06361b` ("Type checking of stacktrace and error/raise functions"), first released in
     * v1.18.0-rc.0.
     */
    RERAISE_RAISES_ALONE(sinceElixir = "1.18.0-rc.0"),

    /**
     * `|>` pipes its left operand as written into its right, where it unpiped the left operand and the right.
     *
     * `elixir-lang/elixir@263fb5320` ("Do not eagerly unpipe"), first released in v1.14.0-rc.0.
     */
    PIPE_ONE_OPERAND(sinceElixir = "1.14.0-rc.0"),

    /**
     * From [PIPE_ONE_OPERAND], `|>` pipes its left operand into each call of its right, where it piped it into its
     * right as written.
     *
     * `elixir-lang/elixir@42ecc84e8` ("Expand pipelines on right-hand side of |>", #12070), first released in
     * v1.14.0-rc.1.
     */
    PIPE_RIGHT_UNPIPED(sinceElixir = "1.14.0-rc.1"),

    /**
     * The step of a range without one in a guard is `:erlang.map_get(:erlang.>(first, last), %{false: 1, true: -1})`,
     * where it was `nil`.
     *
     * `elixir-lang/elixir@2ab108d1c` ("Do not set step to nil in ranges"), first released in v1.14.0-rc.1.
     */
    RANGE_GUARD_STEP_COMPUTED(sinceElixir = "1.14.0-rc.1"),

    /**
     * A range without a step in a function body is `Function.identity(Range.new(first, last))`, where it is
     * `Range.new(first, last)`.
     *
     * `elixir-lang/elixir@8e8c9a733` ("Wrap Range.new in Function.identity to avoid tail call optimization"), first
     * released in v1.18.0, on the v1.18 branch only.
     */
    RANGE_NEW_WRAPPED_IN_IDENTITY(sinceElixir = "1.18.0", removedInElixir = "1.19.0-rc.0"),

    /**
     * A literal range is `%Range{}`, where it was a map with a `__struct__` key, and `in` reads either.
     *
     * `elixir-lang/elixir@c1c2cf8a6` ("Type checking of protocol dispatch", #14117), first released in v1.19.0-rc.0.
     */
    RANGE_STRUCT_SYNTAX(sinceElixir = "1.19.0-rc.0"),

    /**
     * The variables `in` binds a body list's non-literal elements to are numbered from `arg1`, where they were from
     * `arg0`.
     *
     * `elixir-lang/elixir@e0ba78a76` ("Use one-based generated arguments everywhere", #10523), first released in
     * v1.12.0-rc.0.
     */
    GENERATED_ARGUMENTS_ONE_BASED(sinceElixir = "1.12.0-rc.0"),

    /**
     * `in` compares a list in a body element by element only when it is written as at most 32 binaries, atoms and
     * numbers, and is `:lists.member/2` of it as written otherwise, where every element not a literal was bound to a
     * variable first.
     *
     * `elixir-lang/elixir@2ae25014c` ("Only expand the right side of in/2 in bodies for small and simple literals"),
     * first released in v1.13.0-rc.0.
     */
    IN_SMALL_LITERAL_LIST(sinceElixir = "1.13.0-rc.0"),

    /**
     * `in` reads a range map's fields in any order, where `__struct__`, `first`, `last` and `step` had to come in that
     * order. From [RANGE_STRUCT_SYNTAX] `__struct__` must come first again. The same commit raises for a map value on
     * the right, which only a macro returning an unescaped map can give.
     *
     * `elixir-lang/elixir@4d35b7ce3` ("Do not assert order on struct fields"), first released in v1.14.0-rc.0.
     */
    IN_RANGE_FIELDS_ANY_ORDER(sinceElixir = "1.14.0-rc.0"),

    /**
     * `in` in a body compares a literal left side as it is, where it bound it to a variable first.
     *
     * `elixir-lang/elixir@2da3300bf` ("Do not wrap literals in variable when expanding in/2"), first released in
     * v1.18.2, from `elixir-lang/elixir@cd68d64fd` in v1.19.0-rc.0.
     */
    IN_LITERAL_UNWRAPPED(sinceElixir = "1.18.2"),

    /**
     * `in` over a literal range gives its outer `Kernel.and/2` generated.
     *
     * `elixir-lang/elixir@ad67ac0a1` ("Mark arg in range as generated", #15037), first released in v1.20.0-rc.0.
     */
    IN_RANGE_LITERAL_GENERATED(sinceElixir = "1.20.0-rc.0"),

    /**
     * `in` in a body is `:lists.member/2` of any non-empty list as written.
     *
     * `elixir-lang/elixir@34a50002f` ("Keep Kernel.in/2 as :lists.member/2 and optimize in type checker and Erlang
     * pass"), first released in v1.20.0-rc.2.
     */
    IN_LIST_LISTS_MEMBER(sinceElixir = "1.20.0-rc.2"),

    /**
     * `in` in a body is `Enum.__in__(left, right)` where the right side is neither a list nor a range, where it was
     * `Enum.member?(right, left)`.
     *
     * `elixir-lang/elixir@c5332235a` ("Perform all side-effect in order in in/2"), first released in v1.20.0-rc.5.
     */
    IN_ENUM_IN(sinceElixir = "1.20.0-rc.5"),

    /**
     * `in []` in a body is `:lists.member(left, [])`, where it was `_ = left; false`.
     *
     * `elixir-lang/elixir@766ece7e3` ("Inline in empty list in erlang pass", #15413), first released in v1.20.0.
     */
    IN_EMPTY_LISTS_MEMBER(sinceElixir = "1.20.0"),

    /**
     * `super` traces a `local_function` event for the definition it stores, and `&super/arity` is expanded as a
     * capture of it. Before it, `super` traces none and `&super/arity` is returned renamed, unexpanded.
     *
     * `elixir-lang/elixir@ab17a3c05` ("Emit trace events for super calls", #14395), first released in v1.18.4.
     */
    SUPER_TRACES_LOCAL_FUNCTION(sinceElixir = "1.18.4"),

    /**
     * `defstruct/1` binds its fields with `quote`'s `bind_quoted`, and `Kernel.Utils.defstruct` builds the `__struct__/1`
     * clause. Before it, the macro's output holds the check for a second call and the attribute writes, and chooses the
     * clause with a `case` on `@enforce_keys`.
     *
     * `elixir-lang/elixir@bd49ad6ef` ("Generate less code in defstruct"), first released in v1.14.0-rc.0. The same
     * release reads `@enforce_keys` as its raw row, not through `List.wrap/1` (`elixir-lang/elixir@396f14883`, "Fix
     * inspection of Macro.Env").
     */
    DEFSTRUCT_BIND_QUOTED(sinceElixir = "1.14.0-rc.0"),

    /**
     * `defstruct/1` keeps the struct in the `@__struct__` attribute. Before it, it is `@struct`.
     *
     * `elixir-lang/elixir@7dc2dd2e8` ("Rename struct attribute in defstruct", #10354), first released in v1.12.0-rc.0.
     */
    STRUCT_ATTRIBUTE_RENAMED(sinceElixir = "1.12.0-rc.0"),

    /**
     * `defstruct/1` raises when `@enforce_keys` holds a key that is not a field. Before it, it takes the keys as given.
     *
     * `elixir-lang/elixir@98bab93b4` ("Raise if @enforce_keys keys are not found in defstruct"), first released in
     * v1.12.0-rc.0.
     */
    ENFORCE_KEYS_MUST_BE_FIELDS(sinceElixir = "1.12.0-rc.0"),

    /**
     * `defstruct/1` gives `Kernel.Utils.defstruct` the macro's `__ENV__`, so a duplicate field warns at its position.
     * Before it, the function takes no environment.
     *
     * `elixir-lang/elixir@79c90bf8e` ("Report correct position for duplicate struct fields diagnostic", #12718), first
     * released in v1.16.0-rc.0.
     */
    DEFSTRUCT_PASSES_ENV(sinceElixir = "1.16.0-rc.0"),

    /**
     * `Kernel.Utils.defstruct` gives the struct escaped, `__struct__/0` returns it, and a field named `__struct__` raises.
     * Before it, the struct is in the `@__struct__` attribute, `__struct__/0` reads it, and the module's name replaces
     * the default of a field named `__struct__`.
     *
     * `elixir-lang/elixir@c7fa5f95f` ("Add Macro.struct_info!"), first released in v1.18.0-rc.0.
     */
    DEFSTRUCT_ESCAPES_STRUCT(sinceElixir = "1.18.0-rc.0"),

    /**
     * `defexception/1` defines `exception/1` for a list as `struct!(__MODULE__, args)`. Before it, the body takes the
     * keys that are not fields out, warns of them, and gives `struct!/2` the rest.
     *
     * `elixir-lang/elixir@90f504e9c` ("Deprecate usage around __struct__/0"), first released in v1.18.0-rc.0.
     */
    DEFEXCEPTION_STRUCT_BANG(sinceElixir = "1.18.0-rc.0"),

    /**
     * `@derive` expands the `__deriving__/2` macro of the protocol when it has one. Before it, it expands the
     * `__deriving__/3` macro of the protocol's `Any` implementation.
     *
     * `elixir-lang/elixir@e3bad8323` ("Move __deriving__ callback to the protocol"), first released in v1.18.0-rc.0.
     */
    PROTOCOL_DERIVING_MACRO(sinceElixir = "1.18.0-rc.0"),

    /**
     * `defguard` and `defguardp` take a name written as `unquote(name)`. Before it, `Macro.decompose_call/1` finds no
     * call in the head, and they raise.
     *
     * `elixir-lang/elixir@7a90b59b1` ("Enable use of unquote in defguard(p)", #13716), first released in v1.18.0-rc.0.
     */
    DEFGUARD_UNQUOTE_NAMES(sinceElixir = "1.18.0-rc.0"),

    /**
     * `Kernel.Utils.defguard/3` names the variables of its outside-a-guard template `arg1`, `arg2`, ...; before, `arg0`,
     * `arg1`, ....
     *
     * `elixir-lang/elixir@30373382e`, first released in v1.12.0-rc.0.
     */
    DEFGUARD_ARGS_FROM_ONE(sinceElixir = "1.12.0-rc.0"),

    /**
     * `Kernel.Utils.defguard/3` makes those variables with `Macro.unique_var(_, Elixir)`, which draws a counter; before,
     * `Macro.var(_, Elixir)`.
     *
     * `elixir-lang/elixir@123034569`, first released in v1.14.2.
     */
    DEFGUARD_UNIQUE_ARGS(sinceElixir = "1.14.2"),

    /**
     * `Kernel.Utils.defguard/3` makes those variables with `Macro.unique_var(_, module)`, the defining module's counter.
     *
     * `elixir-lang/elixir@e3fc947b9`, first released in v1.14.3.
     */
    DEFGUARD_ARGS_IN_MODULE(sinceElixir = "1.14.3"),

    /**
     * `Kernel.Utils.defguard/3`'s two `quote`s take options, `[]` in a guard and `generated: true` outside one; before,
     * none.
     *
     * `elixir-lang/elixir@8c78a0ea9`, first released in v1.18.0-rc.0.
     */
    DEFGUARD_QUOTE_OPTIONS(sinceElixir = "1.18.0-rc.0"),

    /**
     * `~r` leaves every escape but a line continuation as written, for the regular expression engine to read. Before
     * it, `\a`, `\f`, `\n`, `\r`, `\t` and `\v` are replaced by their control characters.
     *
     * `elixir-lang/elixir@b710c8822` ("Delegate escape characters to regex"), first released in v1.16.0-rc.0.
     */
    REGEX_KEEPS_ESCAPES(sinceElixir = "1.16.0-rc.0"),

    /**
     * A `Regex` struct holds its options as the list of PCRE options the modifiers translate to. Before it, it holds
     * the modifiers as written.
     *
     * `elixir-lang/elixir@61cc5f6fc` ("Simplify internal storage of regex options"), first released in v1.17.0-rc.0.
     */
    REGEX_OPTIONS_AS_LIST(sinceElixir = "1.17.0-rc.0"),

    /**
     * A `Regex` struct has a `re_version` field, the PCRE version that compiled it.
     *
     * Removed by `elixir-lang/elixir@c1e79d189` ("Support Erlang/OTP 28"), first released in v1.19.0-rc.0.
     */
    RE_VERSION_IN_REGEX(removedInElixir = "1.19.0-rc.0"),

    /**
     * On OTP 28, `~r` of a pattern with no interpolation expands to a `Regex.compile!/2` call, as an interpolated one
     * does, since a compiled pattern there cannot be written in the AST.
     *
     * `elixir-lang/elixir@f29e18bca` ("Do not precompile regexes on Erlang/OTP 28"), first released in v1.18.2.
     * Removed by [ESCAPED_REGEX_RECOMPILES_ON_OTP_28].
     */
    REGEX_COMPILED_AT_RUN_TIME_ON_OTP_28(sinceElixir = "1.18.2", removedInElixir = "1.19.0-rc.1", sinceOtp = "28.0-rc1"),

    /**
     * On OTP 28, `Regex.__escape__/1` writes a `Regex` struct into the AST with a pattern that compiles again from its
     * source when it runs, since a compiled pattern there cannot be written in the AST. From OTP 28.1 it is
     * [ESCAPED_REGEX_IMPORTS_ON_OTP_28_1] instead.
     *
     * `elixir-lang/elixir@ff21a9d60` ("Add __escape__/1 and use it to fix Regex escaping in OTP28.1+"), first
     * released in v1.19.0-rc.1.
     */
    ESCAPED_REGEX_RECOMPILES_ON_OTP_28(sinceElixir = "1.19.0-rc.1", sinceOtp = "28.0-rc1"),

    /**
     * From OTP 28.1, `Regex.__escape__/1` writes a `Regex` struct's pattern as a `Regex.__import_pattern__/1` call on
     * the bytes `:re.compile/2` exports, with `required: true` in its metadata.
     *
     * `elixir-lang/elixir@ff21a9d60` and `elixir-lang/elixir@bfbd7658b` ("Assert scope is not match/guard when using
     * escaped regexes", #14780, which wraps the import in `Regex.__import_pattern__/1`), first released in
     * v1.19.0-rc.1, and `erlang/otp@efd5ef0c6c`, first released in OTP 28.1.
     */
    ESCAPED_REGEX_IMPORTS_ON_OTP_28_1(sinceElixir = "1.19.0-rc.1", sinceOtp = "28.1"),

    /**
     * `~r` takes the `E` modifier, which adds `:export` to the options where `:re.import/1` exists and otherwise does
     * nothing.
     *
     * `elixir-lang/elixir@b45853f04` ("Add 'E' modifier to Regex for :export option", #14907), first released in v1.19.3.
     */
    REGEX_EXPORT_MODIFIER(sinceElixir = "1.19.3"),

    /**
     * `Regex.__escape__/1` writes a `Regex` struct into the AST with its fields in one fixed order, `__struct__`,
     * `re_pattern`, `source`, `opts`. Before it, `Macro.escape/1` lists the map's entries in term order, bar the window of
     * [ESCAPED_MAP_IN_VM_ORDER]. From it, `Macro.escape/1` escapes any struct whose module exports `__escape__/1` by
     * calling it, and from v1.19.0-rc.2 raises on one in a struct's defaults.
     *
     * `elixir-lang/elixir@ff21a9d60` ("Add __escape__/1 and use it to fix Regex escaping in OTP28.1+"), first released
     * in v1.19.0-rc.1, and the raise `elixir-lang/elixir@64f69cfee` ("Improve error message when escaping default values
     * with custom rules in structs"), first released in v1.19.0-rc.2.
     */
    REGEX_ESCAPED_IN_FIXED_FIELD_ORDER(sinceElixir = "1.19.0-rc.1"),

    /**
     * `Macro.escape/2` takes a `generated: true` option, which puts `generated: true` first in the metadata of a
     * result that is a three-element tuple with list metadata. Before it, the option is ignored.
     *
     * `elixir-lang/elixir@c8f8d02cc` ("Fix dialyzer opaqueness warnings on module attrs in OTP28", #14755), first
     * released in v1.19.0-rc.1.
     */
    MACRO_ESCAPE_MARKS_GENERATED(sinceElixir = "1.19.0-rc.1"),

    /**
     * `Macro.escape/1` of a map lists its entries in the order the Erlang VM keeps them, which from OTP 26 is the
     * atoms' index in the VM, not term order. Elixir sorts the entries from [ESCAPED_MAP_ENTRIES_SORTED], so only before
     * it does the order show. The port writes the keys in term order, which no release or probe can pin in this window.
     *
     * `elixir-lang/elixir@ad3f7d20b` ("Sort maps and environment when escaping"), first released in v1.15.0-rc.1, and
     * `erlang/otp@c013d3ad41` ("erts: Optimize flatmap internal ordering of atoms"), first released in OTP 26.0-rc1.
     */
    ESCAPED_MAP_IN_VM_ORDER(removedInElixir = "1.15.0-rc.1", sinceOtp = "26.0-rc1"),

    /**
     * `Macro.escape/1` sorts a map's entries as `{Key, Value}` pairs. Before it, they are in the order the VM keeps
     * them ([ESCAPED_MAP_IN_VM_ORDER]), which for a map of more than 32 keys is their hashes'.
     *
     * `elixir-lang/elixir@ad3f7d20b` ("Sort maps and environment when escaping"), first released in v1.15.0-rc.1.
     */
    ESCAPED_MAP_ENTRIES_SORTED(sinceElixir = "1.15.0-rc.1"),

    /**
     * `Macro.escape/1` quotes each of a map's keys and values on its own. Before it, the entries are quoted as one list
     * of pairs, so a pair with an `unquote_splicing` side splices as a tuple does.
     *
     * `elixir-lang/elixir@8de98a8a8` ("Raise nice error message when escaping maps/structs with references", #14497),
     * first released in v1.19.0-rc.0, and its backport `14d406fcd`, first released in v1.18.4.
     */
    ESCAPED_MAP_ENTRIES_QUOTED_APART(sinceElixir = "1.18.4"),

    /**
     * `~r` is refused in a pattern and a guard, whatever its pattern. Before it, it is only a `Regex.compile!/2` call
     * there when it interpolates.
     *
     * `elixir-lang/elixir@59c0a38bb` ("Raise if using ~r sigil in patterns or guards", #14767), first released in
     * v1.20.0-rc.0.
     */
    REGEX_REFUSED_IN_MATCH_AND_GUARD(sinceElixir = "1.20.0-rc.0"),

    /**
     * Unescaping a sigil's text drops a `\` together with the newline or `\r\n` after it. Before it, the sigils keep
     * the newline and drop only the `\`, and `~r` keeps both. The tokenizer already drops the `\` and the
     * newline of a sigil written in source, so only a direct `sigil_*` call reaches this.
     *
     * `elixir-lang/elixir@8c29984ed` ("Add :newline to unescape_map"), first released in v1.12.0-rc.0.
     */
    UNESCAPE_DROPS_ESCAPED_NEWLINE(sinceElixir = "1.12.0-rc.0"),

    /**
     * `Calendar.ISO` applies a datetime's offset only to a date inside the years -9999 to 9999, and raises a
     * `FunctionClauseError` in `Calendar.ISO.date_from_iso_days/1` where the offset moves the date out of them. From it
     * the date is not limited, so a `~U` with an offset is refused for the offset alone.
     *
     * `elixir-lang/elixir@3d7f4dddb` ("Allow `Date` to accept year outside of -9999..9999 range", #13551), first released
     * in v1.17.0-rc.0.
     */
    ISO_DATE_UNBOUNDED(sinceElixir = "1.17.0-rc.0"),

    /**
     * A calendar sigil expands to `%Date{...}`, the struct named in a `%` call with the fields in a map. Before it, a
     * map with `__struct__` as its first entry.
     *
     * `elixir-lang/elixir@b087a7501` ("Keep struct fields in calendar sigil for better pretty printing"), first
     * released in v1.18.0-rc.0.
     */
    CALENDAR_SIGIL_STRUCT_SYNTAX(sinceElixir = "1.18.0-rc.0"),

    /**
     * `Calendar.ISO` parses a `+` before a year, `+2015-01-13`, as it does a `-`. Before it, the `+` is invalid.
     *
     * `elixir-lang/elixir@6af4565de` ("Improve Calendar.ISO documentation", #10689), first released in v1.12.0-rc.0.
     */
    ISO_PARSES_SIGNED_YEAR(sinceElixir = "1.12.0-rc.0"),

    /**
     * `Application.get_env/2,3`, `fetch_env/2` and `fetch_env!/2` in a module body warn that `compile_env` is meant. Before
     * it, `Application` has no check of its own.
     *
     * `elixir-lang/elixir@f0b81e820` ("Deprecate features pending for v1.14"), first released in v1.14.0-rc.0.
     */
    APPLICATION_ENV_IN_BODY(sinceElixir = "1.14.0-rc.0"),

    /**
     * `Macro.expand/2` and `Macro.expand_once/2` check a remote function they expand for a deprecation, as the remote
     * call they stand for does. From it they check only the macros they expand, in `Macro.Env`.
     *
     * `elixir-lang/elixir@097eee9d5` ("Add Macro.Env.expand_import/5 and Macro.Env.expand_require/6", #13421), first
     * released in v1.17.0-rc.0.
     */
    MACRO_EXPAND_CHECKS_REMOTE_FUNCTION_DEPRECATION(removedInElixir = "1.17.0-rc.0"),

    /**
     * A macro that `Macro.expand/2` or `Macro.expand_once/2` expands runs at the env's line, its `__CALLER__` being the
     * env given; before, at its call's line, as on the compile path.
     *
     * `elixir-lang/elixir@097eee9d5` ("Add Macro.Env.expand_import/5 and Macro.Env.expand_require/6", #13421), first
     * released in v1.17.0-rc.0.
     */
    MACRO_EXPAND_CALLER_AT_ENV_LINE(sinceElixir = "1.17.0-rc.0"),

    /**
     * A call of a macro the module defines itself checks it for a deprecation, as a call of an imported or remote
     * macro does. Before it, `expand_import` answered a local macro without the check.
     *
     * `elixir-lang/elixir@097eee9d5` ("Add Macro.Env.expand_import/5 and Macro.Env.expand_require/6", #13421), first
     * released in v1.17.0-rc.0.
     */
    LOCAL_MACRO_CHECKED_FOR_DEPRECATION(sinceElixir = "1.17.0-rc.0"),

    /**
     * `defdelegate` defines each head with `def unquote({name, [line: __ENV__.line], args})`, a call built by hand so
     * that it has no context. Before it, the output is `def unquote(name)(unquote_splicing(args))`.
     *
     * `elixir-lang/elixir@2e3011bbe` ("Fix context in defdelagate/2 AST", #10682), first released in v1.12.0-rc.0.
     */
    DEFDELEGATE_HEAD_BUILT_BY_HAND(sinceElixir = "1.12.0-rc.0"),

    /**
     * `defdelegate` with a head that has a `when` raises "guards are not allowed in defdelegate/2". Before it, `when`
     * is decomposed as a call of two arguments, and the first, a call, is refused as a parameter.
     *
     * `elixir-lang/elixir@32849ce3b` ("Raise with specific erorr message when guards used in defdelegate/2", #11152),
     * first released in v1.13.0-rc.0.
     */
    DEFDELEGATE_GUARD_ERROR(sinceElixir = "1.13.0-rc.0"),

    /**
     * `defdelegate` checks its options and warns in `Kernel.Utils.defdelegate_all/3`, and takes each head apart in
     * `defdelegate_each/2`, where the output used to hold the checks and call `Kernel.Utils.defdelegate/2`.
     *
     * `elixir-lang/elixir@f78e43b54` ("Reduce the amount of generated code for defdelegate"), first released in
     * v1.14.0-rc.0.
     */
    DEFDELEGATE_ALL_EACH(sinceElixir = "1.14.0-rc.0"),

    /**
     * `defdelegate` raises where `to:` is the module being defined and `as:` is not given, which would loop.
     *
     * `elixir-lang/elixir@27b53b8be` ("Raise ArgumentError when defdelegating points to the delegating module",
     * #11545), first released in v1.14.0-rc.0.
     */
    DEFDELEGATE_SELF_CHECK(sinceElixir = "1.14.0-rc.0"),

    /**
     * `defprotocol` stores the protocol's information in `@__protocol__`, and `defimpl` an implementation's in
     * `@__impl__`. Before it they were `@protocol` and `@protocol_impl`.
     *
     * `elixir-lang/elixir@b7f65bb8e` ("Skip application boundary warnings for protocols"), first released in
     * v1.12.0-rc.0.
     */
    PROTOCOL_METADATA_ATTRIBUTES(sinceElixir = "1.12.0-rc.0"),

    /**
     * `defprotocol` imports `Kernel` without `defguard/1` and `defguardp/1`, so a protocol body that calls one finds
     * no such import. The same commit lists `defdelegate/2` and `defexception/1` in v1.12.0-rc.0 only, which no
     * release since has.
     *
     * `elixir-lang/elixir@54886279b` ("Extend functions/macros not allowed inside Protocols", #10605), first released
     * in v1.12.0-rc.0, and no longer from v1.20.0-rc.0 (`elixir-lang/elixir@4a8d4f29a`, "Warn if non-protocol
     * functions are defined in protocol modules").
     */
    PROTOCOL_EXCLUDES_GUARDS(sinceElixir = "1.12.0-rc.0", removedInElixir = "1.20.0-rc.0"),

    /**
     * `defprotocol` imports `Kernel` without `defdelegate/2`.
     *
     * Listed by `elixir-lang/elixir@54886279b` in v1.12.0-rc.0, not in v1.12.0-rc.1 to v1.12.3, and listed again from
     * v1.13.0-rc.0. No longer from v1.20.0-rc.0 (`elixir-lang/elixir@4a8d4f29a`, "Warn if non-protocol functions are
     * defined in protocol modules").
     */
    PROTOCOL_EXCLUDES_DEFDELEGATE(sinceElixir = "1.13.0-rc.0", removedInElixir = "1.20.0-rc.0"),

    /**
     * `defprotocol` imports `Kernel` without `defp/1,2`, `defmacro/1,2` and `defmacrop/1,2`, so a protocol body that
     * calls one finds no such import. From v1.18.0-rc.0 it is left with `def/1,2`, [PROTOCOL_EXCLUDES_DEFDELEGATE]
     * and [PROTOCOL_EXCLUDES_GUARDS].
     *
     * `elixir-lang/elixir@e3bad8323` ("Move __deriving__ callback to the protocol") removed them in v1.18.0-rc.0.
     */
    PROTOCOL_EXCLUDES_PRIVATE_AND_MACROS(removedInElixir = "1.18.0-rc.0"),

    /**
     * `defprotocol` sets `@before_compile Protocol`, and the module's `@__functions__` holds the functions declared
     * with `def/1`. Before it the attribute was `@functions` and nothing ran at the end of the module.
     *
     * `elixir-lang/elixir@485cc1394` ("Warn if @callback, @macrocallback and @optional_callbacks defined inside
     * protocol", #10912) and `elixir-lang/elixir@fb9435d94` ("Make functions attribute in protocols private", #10935),
     * first released in v1.13.0-rc.0.
     */
    PROTOCOL_BEFORE_COMPILE(sinceElixir = "1.13.0-rc.0"),

    /**
     * `defprotocol` documents the `t/0` type it defines when the body defines none, with an `@typedoc`.
     *
     * `elixir-lang/elixir@a53c70512` ("Add docs to autogenerated t/0 type in protocols", #12470), first released in
     * v1.15.0-rc.0.
     */
    PROTOCOL_TYPE_DOC(sinceElixir = "1.15.0-rc.0"),

    /**
     * A protocol finds the module that implements it for a type by `try`ing `Implementation.__impl__(:target)` and
     * rescuing `UndefinedFunctionError`, and an implementation defines `__impl__(:target)`. From v1.16.0-rc.0 it
     * asks `Code.ensure_compiled/1` and an implementation defines `__impl__(:for)` and `__impl__(:protocol)` only.
     *
     * `elixir-lang/elixir@8dfc35383` ("Use Code.ensure_compiled/1 when loading protocol implementations"), no longer
     * from v1.16.0-rc.0.
     */
    PROTOCOL_DISPATCHES_BY_IMPL_TARGET(removedInElixir = "1.16.0-rc.0"),

    /**
     * `defimpl` starts the implementation module with `@moduledoc false`.
     *
     * `elixir-lang/elixir@3c8a005a0` ("Default `defimpl` to `@moduledoc false`", #13295), first released in
     * v1.17.0-rc.0.
     */
    DEFIMPL_MODULEDOC_FALSE(sinceElixir = "1.17.0-rc.0"),

    /**
     * `defprotocol` sets `@behaviour Protocol`.
     *
     * `elixir-lang/elixir@e3bad8323` ("Move __deriving__ callback to the protocol"), first released in v1.18.0-rc.0.
     */
    PROTOCOL_BEHAVIOUR(sinceElixir = "1.18.0-rc.0"),

    /**
     * `defprotocol` reads `@undefined_impl_description` with `Module.get_attribute/3` and `impl_for!/1` raises with it as
     * the error's `description`.
     *
     * `elixir-lang/elixir@1f9870864` ("Add @undefined_impl_description"), first released in v1.18.0-rc.0.
     */
    PROTOCOL_UNDEFINED_IMPL_DESCRIPTION(sinceElixir = "1.18.0-rc.0"),

    /**
     * `defprotocol` computes the `@spec` of `__protocol__(:functions)` from the functions declared, with
     * `Protocol.__functions_spec__/1`, and spells `boolean` and `[module]` in the specs of `__protocol__/1` as
     * variables. From v1.18.0-rc.0 the spec is `[{atom(), arity()}]`, and the types are calls.
     *
     * `elixir-lang/elixir@485ca72ae` ("Infer types and use them across remote calls", #13981), no longer from
     * v1.18.0-rc.0.
     */
    PROTOCOL_FUNCTIONS_SPEC_COMPUTED(removedInElixir = "1.18.0-rc.0"),

    /**
     * `defprotocol` defines the default `t/0` type under `unless`. From v1.18.0-rc.0 it is `if not`.
     *
     * `elixir-lang/elixir@1286a6257` ("Replace unless/2 usages in the codebase", #13808), no longer from
     * v1.18.0-rc.0.
     */
    PROTOCOL_TYPE_UNLESS(removedInElixir = "1.18.0-rc.0"),

    /**
     * The module of an implementation is named by `Protocol.__concat__/2`, where it was `Module.concat/2`, and
     * `defprotocol` looks implementations up by it.
     *
     * `elixir-lang/elixir@178643f9e` ("Do not discard nil on protocol concat", #14314), first released in v1.18.3.
     */
    PROTOCOL_CONCAT(sinceElixir = "1.18.3"),

    /**
     * `defprotocol` asks `Protocol.__concat__/2` for the `Any` implementation `@fallback_to_any` makes `impl_for/1`
     * answer, where it wrote `__MODULE__.Any`.
     *
     * `elixir-lang/elixir@e17069e55` ("Protocol should not add deps on implementations", #15202), first released in
     * v1.20.0-rc.4.
     */
    PROTOCOL_ANY_CONCAT(sinceElixir = "1.20.0-rc.4"),

    /**
     * `defprotocol` binds what its body returns to `res` and returns it after the functions it defines, where the body
     * ran as `_ = body`.
     *
     * `elixir-lang/elixir@e17069e55` ("Protocol should not add deps on implementations", #15202), first released in
     * v1.20.0-rc.4.
     */
    PROTOCOL_BLOCK_RESULT(sinceElixir = "1.20.0-rc.4"),

    /**
     * `defprotocol` sets `@undefined_impl_description ""` before its body, and `impl_for!/1` raises with the
     * attribute, read where the function is defined, and not with a value read when the protocol ends. It defines
     * `impl_for(_)` and `impl_for!/1` after `struct_impl_for/1`, `t/0` and `__protocol__/1`, where they came before
     * them.
     *
     * `elixir-lang/elixir@30b59edf3` ("Track types across case clauses", #15080) and `elixir-lang/elixir@0ea809e72`
     * ("Check redundant clauses for definitions", #15124), first released together in v1.20.0-rc.2.
     */
    PROTOCOL_UNDEFINED_IMPL_DESCRIPTION_DEFAULT(sinceElixir = "1.20.0-rc.2"),

    /**
     * `defimpl` fails with an `ArgumentError` when it has no `for:` option outside a module, where it had `nil` for
     * the type. `Kernel.defimpl/3` raises it up to v1.13, and `Protocol.__impl__/4` from v1.14.
     *
     * `elixir-lang/elixir@4b6698c3f` ("Fix cryptic error when defimpl is defined without :for option", #10620), first
     * released in v1.12.0-rc.0.
     */
    DEFIMPL_FOR_REQUIRED(sinceElixir = "1.12.0-rc.0"),

    /**
     * `Kernel.defimpl/3` hands its options to `Protocol.__impl__/4`, which merges them, expands `for:` as a literal and
     * rejects a missing block or an unknown option with an `ArgumentError`. Up to v1.13 `Kernel.defimpl/3` merged the
     * options, `Protocol.__impl__/2` sorted them and a missing block or an unknown option was a `FunctionClauseError`,
     * `for:` was left to run in the module body, and the implementation module did not return what its block did.
     *
     * `elixir-lang/elixir@828c6026a` ("Remove compile-time dependency from defimpl :for", #11706), first released in
     * v1.14.0-rc.0.
     */
    DEFIMPL_IMPL4(sinceElixir = "1.14.0-rc.0"),

    /**
     * `defimpl` expands `for:` as literals in the env of `defimpl/3`, in `Kernel`, where `__MODULE__` is `Kernel`. Before
     * it, v1.14.0's `Macro.expand_literal/2` leaves `__MODULE__` for the body to evaluate, which names the enclosing
     * module; from v1.14.2 the env is that of `__impl__/1`, in the enclosing module.
     *
     * `elixir-lang/elixir@5f20a9489` ("expand_literal -> expand_literals"), first released in v1.14.1, and
     * `elixir-lang/elixir@32c2a2db6` ("Expand :for in protocols with the appropriate env"), first released in v1.14.2.
     */
    DEFIMPL_FOR_EXPANDED_IN_KERNEL(sinceElixir = "1.14.1", removedInElixir = "1.14.2"),

    /**
     * An implementation defines `__impl__(:target)` before `__impl__(:for)`, where it came after it.
     *
     * `elixir-lang/elixir@0e5ceb343` ("Do not reset the lexical tracker"), first released in v1.14.0-rc.0 and no longer
     * from v1.16.0-rc.0, when `__impl__(:target)` went.
     */
    DEFIMPL_TARGET_FIRST(sinceElixir = "1.14.0-rc.0", removedInElixir = "1.16.0-rc.0"),

    /**
     * `defimpl` expands the protocol as a literal, as it does `for:`, and an implementation of an atom protocol sets
     * `@behaviour require(Protocol)`, where it set `@behaviour` to the variable holding the protocol.
     *
     * `elixir-lang/elixir@e8df03151` ("Ensure defimpl add export definition on protocols"), first released in
     * v1.19.0-rc.0.
     */
    DEFIMPL_EXPANDS_PROTOCOL(sinceElixir = "1.19.0-rc.0"),

    /**
     * `defimpl` checks an implementation with `Protocol.__impl__!/3`, where it called `Protocol.__ensure_defimpl__/3`.
     *
     * `elixir-lang/elixir@30764fe67` ("Add type checking of protocol implementations", #14115), first released in
     * v1.19.0-rc.0.
     */
    DEFIMPL_CHECKED_BY_IMPL_BANG(sinceElixir = "1.19.0-rc.0"),

    /**
     * A typespec attribute caches its caller's env with `:elixir_module.cache_env/1`, where it called
     * `:elixir_locals.cache_env/1` (`kernel.ex`, `Kernel.@/1`, `:3652` at v1.17.3, `:3645` at v1.18.0).
     *
     * `elixir-lang/elixir@cb2e03688` ("Perform return type inference and application across local calls", #13984),
     * first released in v1.18.0-rc.0.
     */
    CACHE_ENV_IN_ELIXIR_MODULE(sinceElixir = "1.18.0-rc.0"),

    /**
     * A rescued Erlang error's message is the one its stacktrace's `error_info` formats; `:badarg` with none is
     * "argument error", and a rescue of an `ArgumentError` or a `SystemLimitError` passes `Exception.normalize/3` the
     * stacktrace. Before it, a rescued `:badarg` is always "argument error".
     *
     * `elixir-lang/elixir@251413a7b` ("Adopt EEP 54"), first released in v1.12.0-rc.0.
     */
    RESCUED_ERROR_MESSAGE_FROM_ERROR_INFO(sinceElixir = "1.12.0-rc.0"),

    /**
     * `x.key`, with no parentheses, on an `x` that isn't a map raises `{badkey, key, x}`, unless `x` is an atom other
     * than `nil`, `true` or `false`, which is called as a module. Before it, every `x` that isn't a map is called as
     * `x:key()`.
     *
     * `elixir-lang/elixir@c84c65710` ("Improve error messages for dot syntax", #12003), first released in
     * v1.15.0-rc.0, and its backport `1184fcaad`, first released in v1.14.0-rc.0.
     */
    FIELD_OF_NON_MAP_RAISES_BADKEY(sinceElixir = "1.14.0-rc.0"),

    /**
     * `x.key`, with no parentheses, on an `x` that isn't a map or an atom other than `nil`, `true` or `false` raises
     * `{badmap, x}`, where from [FIELD_OF_NON_MAP_RAISES_BADKEY] it raised `{badkey, key, x}`.
     *
     * `elixir-lang/elixir@1f9433fea` ("not_a_map.key should raise BadMapError for consistency"), first released in
     * v1.19.0-rc.0.
     */
    FIELD_OF_NON_MAP_RAISES_BADMAP(sinceElixir = "1.19.0-rc.0"),

    /**
     * `Exception.normalize/2` writes the message of a `{badkey, key, x}` whose `x` isn't a map with
     * `inspect(x, pretty: true, limit: :infinity)`, where before it wrote `inspect(x)`. The evaluator declines those
     * options, so only before it does a macro's `KeyError` from [FIELD_OF_NON_MAP_RAISES_BADKEY] get its answer.
     *
     * `elixir-lang/elixir@8c69850ad` ("Always show maps as multiline if they cannot fit a single line"), first released
     * in v1.15.0-rc.0.
     */
    KEY_ERROR_MESSAGE_INSPECTED_WITH_OPTIONS(sinceElixir = "1.15.0-rc.0"),

    /**
     * A `rescue` of a list of exceptions passes the stacktrace to `Exception.normalize/3` whenever one of them needs
     * it. Before it, it passed one only where the list's first exception needed it.
     *
     * `elixir-lang/elixir@03ef7a105` ("Always pass stracktrace when necessary"), first released in v1.16.0-rc.0, and
     * its backport `84c8d2371`, first released in v1.15.5.
     */
    RESCUE_LIST_STACKTRACE_FOR_ANY(sinceElixir = "1.15.5"),

    /**
     * A `with` whose `else` matches none of its clauses raises `{else_clause, value}`, where it raised
     * `{with_clause, value}`.
     *
     * `elixir-lang/elixir@2c03d5fd9` ("Follow-up for Erlang `maybe`", #12430), first released in v1.15.0-rc.0.
     */
    WITH_ELSE_CLAUSE_ERROR(sinceElixir = "1.15.0-rc.0"),

    /**
     * `%Struct{x | key: value}` updates `x` as `%{x | key: value}` does, whatever struct `x` is. Before it, an `x`
     * that isn't a `Struct` raises `{badstruct, Struct, x}`.
     *
     * `elixir-lang/elixir@08d3865fa` ("Transform the struct update syntax into a type assertion"), first released in
     * v1.20.0-rc.0.
     */
    STRUCT_UPDATE_IS_MAP_UPDATE(sinceElixir = "1.20.0-rc.0"),

    /**
     * `in/2` raises an `ArgumentError` ("found unescaped value on the right side of in/2") where its right side is a
     * term that isn't AST, such as a map a macro unquoted.
     *
     * `elixir-lang/elixir@4d35b7ce3` ("Do not assert order on struct fields"), first released in v1.14.0-rc.0.
     */
    IN_REFUSES_UNESCAPED_RIGHT_SIDE(sinceElixir = "1.14.0-rc.0"),

    /**
     * A `rescue` takes a map as an exception where its `__exception__` key is present, and rescues it as an
     * `ErlangError` only where it has no `__struct__` or no `__exception__`. Before it, `__exception__` had to be
     * `true`, and an `ErlangError` was any map without `__exception__`.
     *
     * `elixir-lang/elixir@245066b40` ("Relax handling of __exception__"), first released in v1.20.0-rc.5.
     */
    RESCUE_EXCEPTION_KEY_PRESENT(sinceElixir = "1.20.0-rc.5"),

    /**
     * `elixir_module:compile/6` purges and deletes the module where compiling it raises, whatever raised, so a module
     * loaded under that name before is gone. Before it, that module stays loaded.
     *
     * `elixir-lang/elixir@a58a40ce4` ("Purge and delete modules if after_verify/2 callback fails", #15220), first
     * released in v1.20.0-rc.4.
     */
    FAILED_COMPILE_PURGES_MODULE(sinceElixir = "1.20.0-rc.4"),

    /**
     * `:elixir_quote.tail_list/3` raises an `ArgumentError` where the list spliced before a tail is empty. Before it, it
     * raised `{badmatch, []}`.
     *
     * `elixir-lang/elixir@2e9981d98` ("Raise when splicing cons without head", #15282), first released in
     * v1.20.0-rc.5.
     */
    SPLICE_EMPTY_BEFORE_TAIL_RAISES(sinceElixir = "1.20.0-rc.5"),

    /**
     * `String.to_atom/1` and `String.to_existing_atom/1` take only a binary, raising `FunctionClauseError` for any
     * other term. Before it, the term went to `:erlang.binary_to_atom/2`, which raises `badarg`.
     *
     * `elixir-lang/elixir@b3e9c2a37` ("Add guard clause on functions in string module", #10506), first released in
     * v1.12.0-rc.0.
     */
    STRING_TO_ATOM_REQUIRES_BINARY(sinceElixir = "1.12.0-rc.0"),

    /**
     * `IO.warn/2` takes a `Macro.Env` or options for where the warning is, as well as `[]` or a stacktrace. Before it,
     * an env or options raises `FunctionClauseError` before the message is read.
     *
     * `elixir-lang/elixir@3ee4e78cf` ("Support more stacktrace formats in IO.warn/2"), first released in v1.14.0-rc.0.
     */
    IO_WARN_TAKES_AN_ENV_OR_OPTIONS(sinceElixir = "1.14.0-rc.0"),

    /**
     * `IO.warn/2` makes its message a string before the stacktrace of an env, or of one built from the options. Before
     * it, that stacktrace is made first.
     *
     * `elixir-lang/elixir@3509fd963` ("Optimize IO.warn with Macro.Env"), first released in v1.16.0-rc.0.
     */
    IO_WARN_READS_THE_MESSAGE_FIRST(sinceElixir = "1.16.0-rc.0"),

    /**
     * `IO.warn/2` reads the `:line` and `:column` of options naming a file, then makes its message a string. Before it,
     * the options' `:module`, `:function` and `:line` are read into an env, which `IO.warn/2` then takes as it takes
     * any env ([IO_WARN_READS_THE_MESSAGE_FIRST]).
     *
     * `elixir-lang/elixir@1878e30bd` ("Improve docs and support column in IO.warn"), first released in v1.16.0.
     */
    IO_WARN_OPTIONS_TAKE_A_COLUMN(sinceElixir = "1.16.0"),

    /**
     * A macro's arguments that are calls or variables are marked `stop_generated: true` where an import dispatches the
     * macro, or `Macro.expand/2` or `expand_once/2` expands it, and `generated: true` stops there in its expansion. A
     * remote call to the macro doesn't mark them. Linifying a macro's result looks the mark up in each node's metadata
     * before anything else.
     *
     * `elixir-lang/elixir@67042e877` ("Stop propagating generated on macro arguments", #14696), first released in
     * v1.20.0-rc.0.
     */
    MACRO_ARGUMENTS_STOP_GENERATED(sinceElixir = "1.20.0-rc.0"),

    /**
     * A pid that a macro's result holds inside a function's body warns and expands to a pair, not the triple its
     * caller matches, so the caller raises `MatchError`.
     *
     * `elixir-lang/elixir@739ad53fe` ("Break Macro.Env apart", #11164), first released in v1.13.0-rc.0. Fixed by
     * `elixir-lang/elixir@2a7948a47` ("Fix warn case return value in pid expansion", #13526), first released in
     * v1.17.0-rc.0.
     */
    PID_IN_FUNCTION_RAISES_MATCH_ERROR(sinceElixir = "1.13.0-rc.0", removedInElixir = "1.17.0-rc.0"),

    /**
     * A 3-tuple that no call clause of `elixir_expand:expand/2` takes is `invalid_quoted_expr` at a clause of its own,
     * ahead of the pair, list and literal clauses.
     *
     * Removed by `elixir-lang/elixir@739ad53fe` ("Break Macro.Env apart", #11164), first released in v1.13.0-rc.0.
     */
    INVALID_TUPLE_CLAUSE(removedInElixir = "1.13.0-rc.0"),

    /**
     * A function's `Docs` signature names a `var!(name)` argument `name`. Before it, the argument is `arg`.
     *
     * `elixir-lang/elixir@bd49ad6ef` ("Generate less code in defstruct"), first released in v1.14.0-rc.0.
     */
    DOCS_SIGNATURE_NAMES_VAR_BANG(sinceElixir = "1.14.0-rc.0"),

    /**
     * The `Docs` signature of a function named `fn` is `fn(clauses)`. Before it, it is `fn`.
     *
     * `elixir-lang/elixir@5368761ed` ("Include clauses in fn definition", #10998), first released in v1.13.0-rc.0.
     */
    DOCS_SIGNATURE_OF_FN_NAMES_CLAUSES(sinceElixir = "1.13.0-rc.0"),

    /**
     * `Macro.to_string/1` prints as the formatter does, `not a` and `&a`. Before it, those are `not(a)` and `&(a)`.
     *
     * `elixir-lang/elixir@4ae5d5d3d` ("Use Code.quoted_to_algebra on Macro.to_string", #11003), first released in
     * v1.13.0-rc.0.
     */
    MACRO_TO_STRING_FORMATS(sinceElixir = "1.13.0-rc.0"),

    /**
     * `@file`, and a `keep:` location, move a definition to the file `filename:absname/1` makes of the path, and the
     * env's file is that. Before it, they move it to the path relative to the working directory, as
     * `Path.relative_to_cwd/1` makes it, compared with the env's file as given.
     *
     * `elixir-lang/elixir@05a6eb3e1` ("Keep file env consistently as an absolute path, closes #11964"), first released
     * in v1.14.0-rc.0.
     */
    DEFINITION_FILE_ABSOLUTE(sinceElixir = "1.14.0-rc.0"),

    /**
     * `Path.relative_to/2` of a path to itself is `"."`. Before it, it is the path.
     *
     * `elixir-lang/elixir@952c9c175` ("Fix `Path.relative_to/2` when referencing self", #10601), first released in
     * v1.12.0-rc.0.
     */
    RELATIVE_TO_ITSELF_IS_DOT(sinceElixir = "1.12.0-rc.0"),

    /**
     * `Path.relative_to/2` takes each path's `.` and `..` out before it compares them, and gives a path that isn't
     * absolute back with its own taken out. Before it, the paths are compared as they are split, and a path that isn't
     * absolute is given back as it is.
     *
     * `elixir-lang/elixir@e624c9c25` ("Expand dots in relative_to and deprecate relative cwd", #12632), first released
     * in v1.16.0-rc.0.
     */
    RELATIVE_TO_EXPANDS_DOTS(sinceElixir = "1.16.0-rc.0"),

    /**
     * An `fn` whose clauses match no argument raises `FunctionClauseError`. Before it, OTP 24's compiler raises
     * `CaseClauseError` instead for a fun it inlines where it is applied, which only the compiled code shows.
     *
     * `erlang/otp@fe244ad80c` ("Eliminate confusing `case_clause` exception", OTP-17860), first released in
     * OTP 25.0-rc1.
     */
    FN_CLAUSE_ERROR_IS_FUNCTION_CLAUSE(sinceOtp = "25.0-rc1"),

    /**
     * An Erlang record field read or update of a term not of its record raises `{badrecord, Term}`. Before it, it raises
     * `{badrecord, Name}`, the record's name.
     *
     * `erlang/otp@1ee6eda07d` ("Provide more information for failed record operations"), first released in OTP 25.0-rc1.
     */
    BADRECORD_HOLDS_THE_TERM(sinceOtp = "25.0-rc1"),

    /**
     * `lists:map/2`, `foldl/3`, `mapfoldl/3` and `all/2` check their fun before the list, and walk the list in a helper,
     * `map_1/2`, `foldl_1/3`, `mapfoldl_1/3` or `all_1/2`, so a bad list raises `function_clause` in the helper. Before
     * it, the fun was checked only at the list's end, and a bad fun or list raised wherever the walk met it.
     *
     * `erlang/otp@3346acf491` ("stdlib: Optimize fun usage"), first released in OTP 25.0-rc1.
     */
    LISTS_CHECK_THE_FUN_FIRST(sinceOtp = "25.0-rc1"),

    /**
     * `lists:sort/1` keeps elements that compare equal, such as `1` and `1.0`, in their order. Before it, its descending
     * split took equal elements as descending, so a later one could come first, and its split walk's clauses differ.
     *
     * `erlang/otp@ef70fb039e` ("Fix stability in sort/1"), released in OTP 26.2.5.14, 27.3.4.2 and 28.0.2, and from
     * 29.0-rc1. The patch releases are taken as without it, so they decline where they could answer.
     */
    LISTS_SORT_KEEPS_EQUAL_ORDER(sinceOtp = "29.0-rc1"),

    /**
     * `=:=` and matching tell `-0.0` from `0.0`, so a map holds both as keys, `-0.0` first.
     *
     * `erlang/otp@e3e6efef05` ("erts: Fix term equivalence comparisons on floating-point zero"), first released in OTP
     * 27.0-rc1.
     */
    NEGATIVE_ZERO_IS_DISTINCT(sinceOtp = "27.0-rc1"),

    /**
     * `erlang:binary_part/3` of a bitstring that isn't a binary raises `badarg`, where it took the part from its whole
     * bytes: `<<1>>` for `binary_part(<<1, 2::4>>, 0, 1)`.
     *
     * `erlang/otp@0eb56f4fe8` ("binary module: Always reject bitstrings"), first released in OTP 27.0-rc1.
     */
    BINARY_PART_REJECTS_BITSTRINGS(sinceOtp = "27.0-rc1"),

    /**
     * A map update that lacks a key it updates raises `badkey` even where nothing reads its value. Before it, the
     * compiler dropped such an update, keeping only its check that the map is one, so it raised `badmap` but never
     * `badkey`.
     *
     * `erlang/otp@a5cb4f6fbc` ("Fix lost exception from map update", erlang/otp#6960), first released in OTP 25.3.1 and
     * 26.0-rc2. 26.0-rc1, which lacks it, reads as having it.
     */
    MAP_UPDATE_RAISES_WHERE_DISCARDED(sinceOtp = "25.3.1"),

    /**
     * An integer holds at most 65,535 words, about 4 Mbit, where it held 524,287, and arithmetic past it raises
     * `system_limit`.
     *
     * `erlang/otp@08334117c9` ("Lower size limit for integers to 4 Mbit"), first released in OTP 26.0.2. It was also
     * released in OTP 24.3.4.13 and 25.3.2.3, which no single release bound admits. The same releases read
     * `list_to_integer/1,2` and `binary_to_integer/1,2` past a small integer's digits in Erlang, segment by segment:
     * `erlang/otp@be186ec07d` and `166c920c63` (OTP-18659).
     */
    INTEGERS_UP_TO_4_MBIT(sinceOtp = "26.0.2"),

    /**
     * `erlang:error/3` exists: it raises as `error/2` does, and puts the `error_info` map its options give in the
     * raising function's frame.
     *
     * `erlang/otp@c8b494a80f` ("Implement EEP-54 (extended error information)"), first released in OTP 24.0-rc1.
     */
    ERLANG_ERROR_3(sinceOtp = "24.0-rc1"),

    /**
     * `erlang:raise/3` takes a remote capture (`&List.first/1`) as a stacktrace frame's fun.
     *
     * `erlang/otp@0685f97a78` ("erts: Optimize fun calls"), first released in OTP 25.0-rc1.
     */
    RAISE_FRAME_TAKES_A_CAPTURE(sinceOtp = "25.0-rc1"),

    /**
     * A map orders its atom keys by their index in the VM's atom table, not in term order, so the order
     * `:maps.to_list/1` lists two atom keys in depends on when each atom was made.
     *
     * `erlang/otp@c013d3ad41` ("erts: Optimize flatmap internal ordering of atoms"), first released in OTP 26.0-rc1.
     */
    MAP_ATOM_KEYS_IN_ATOM_INDEX_ORDER(sinceOtp = "26.0-rc1"),

    /**
     * `io_lib_format:fwrite_g/1`, which `inspect/1` writes a float through, finds its shortest digits by Ryu and lays
     * them out as OTP 24 does: `1.0e-4`, `5.0e-4`, `1.0e15`.
     *
     * `erlang/otp@c7614bca94` ("Change io_lib_format:fwrite_g/1 to use Ryu"), first released in OTP 24.0-rc1.
     */
    FLOAT_INSPECTED_BY_RYU(sinceOtp = "24.0-rc1"),

    /**
     * A float's text is `float_to_list(Float, [short])`'s, which lays the shortest digits out fixed or in `e` notation by
     * their count and exponent: `0.0001`, `0.0005`, `1.0e15`. `io_lib_format:fwrite_g/1` gives it from here, and
     * `Float.to_charlist/1` reads it directly from Elixir 1.17, which needs this OTP.
     *
     * `erlang/otp@c4d9b08daf` ("add option short to float_to_list/2 and float_to_binary/2"), first released in OTP
     * 25.0-rc1.
     */
    FLOAT_INSPECTED_SHORT(sinceOtp = "25.0-rc1"),

    /**
     * `erlang:term_to_binary/1` writes every atom in UTF-8, as minor version 2. Before it, an atom whose characters are
     * all Latin-1 is written in Latin-1, `ATOM_EXT`.
     *
     * `erlang/otp@77d3f52aed` ("erts: Make term_to_binary encode atoms as UTF-8 by default"), first released in
     * OTP 26.0-rc2.
     */
    TERM_TO_BINARY_UTF8_ATOMS(sinceOtp = "26.0-rc2"),

    /**
     * `binary:copy/2` raises `badarg` for a bitstring not of whole bytes before it reads its count, and `system_limit`
     * for a copy past the largest size. Before it, a count of 0 gives `<<>>` whatever the bitstring.
     *
     * `erlang/otp@0eb56f4fe8` ("binary module: Always reject bitstrings"), first released in OTP 27.0-rc1.
     */
    BINARY_COPY_CHECKS_WHOLE_BYTES_FIRST(sinceOtp = "27.0-rc1"),

    /**
     * `file:read_file/2` reads a file with options. Before it, there is only `read_file/1`.
     *
     * `erlang/otp@b4230bea4d` ("kernel/file: Add read_file/2"), first released in OTP 27.0-rc1.
     */
    READ_FILE_TAKES_OPTIONS(sinceOtp = "27.0-rc1"),

    /**
     * `re:compile/2` and `re:run/3` take the option `{newline, nul}`. Before it, they raise `badarg` on it.
     *
     * `erlang/otp@f326983e5b` ("Add support for option {newline, nul}"), first released in OTP 28.0-rc1.
     */
    RE_NEWLINE_NUL(sinceOtp = "28.0-rc1"),

    /**
     * `re:import/1` makes a compiled pattern of a `re_exported_pattern`, which `re:compile/2`'s `export` option gives.
     * Before it, there is no `re:import/1`.
     *
     * `erlang/otp@efd5ef0c6c` ("erts: Add re:import/1 and export option to re:compile"), first released in OTP 28.1.
     */
    RE_IMPORTS_EXPORTED_PATTERNS(sinceOtp = "28.1"),

    /**
     * A map comprehension's template `Key => Value` runs its value before its key. Before it, it runs the key first.
     *
     * `erlang/otp@7a16eba992` ("compiler: Optimize map comprehensions to use maps:from_keys/2"), first released in OTP
     * 29.0-rc1.
     */
    MC_TEMPLATE_VALUE_FIRST(sinceOtp = "29.0-rc1"),

    /**
     * `Path.Wildcard` reads a file's info, which `filelib:wildcard/2` reads at a `..` after a part with a wildcard.
     * Before it, `Path.wildcard/2` there raises `undef`, as `Path.Wildcard.read_file_info/1` isn't defined.
     *
     * `elixir-lang/elixir@abe2af477` ("Fix wildcard edge case", the backport of #12255), first released in v1.14.3.
     */
    PATH_WILDCARD_READS_FILE_INFO(sinceElixir = "1.14.3"),

    /**
     * `bin/elixir` boots `erl` from `-elixir_root` with only `lib/elixir/ebin` on the code path, and `bin/iex` makes
     * `elixir` the user. Before it, each app's `lib/<app>/ebin` is on the code path and the user is `Elixir.IEx.CLI`.
     *
     * `elixir-lang/elixir@e1eecb8ca` ("Move path loading and IEx booting to Elixir", #12375), first released in
     * v1.15.0-rc.0.
     */
    ELIXIR_ROOT_BOOT(sinceElixir = "1.15.0-rc.0"),

    /**
     * `bin/iex` starts IEx by evaluating `:elixir.start_iex()`, which v1.15.0-rc.0 does not export.
     *
     * `elixir-lang/elixir@c28b5969e` ("Fix prompt handling in Erlang/OTP 26, closes #12584"), first released in
     * v1.15.0-rc.1, and no longer from `elixir-lang/elixir@cc2d05654` ("Fix dbg on Erlang/OTP 25-", #12697), first
     * released in v1.15.1.
     */
    IEX_STARTED_BY_START_IEX_EVAL(sinceElixir = "1.15.0-rc.1", removedInElixir = "1.15.1"),

    /**
     * `bin/elixir` starts IEx with `-s elixir start_iex`, where it started everything with `-s elixir start_cli`.
     *
     * `elixir-lang/elixir@cc2d05654` ("Fix dbg on Erlang/OTP 25-", #12697), first released in v1.15.1, and no longer
     * from `elixir-lang/elixir@b3710dea9` ("Always start IEx shell via -user"), first released in v1.17.0-rc.0.
     */
    CLI_STARTED_BY_MODE(sinceElixir = "1.15.1", removedInElixir = "1.17.0-rc.0"),

    /**
     * `bin/elixir` starts IEx through `-user elixir` alone, with no `-s`.
     *
     * `elixir-lang/elixir@b3710dea9` ("Always start IEx shell via -user") and `elixir-lang/elixir@56768edb5` ("Always
     * pass -noshell when starting iex, fix Erlang/OTP 25"), first released in v1.17.0-rc.0.
     */
    IEX_STARTED_AS_USER_ALONE(sinceElixir = "1.17.0-rc.0"),

    /**
     * `bin/elixir` puts `-elixir ansi_enabled true` after the `-s` that starts Elixir, where it went before it.
     *
     * `elixir-lang/elixir@e1eecb8ca` ("Move path loading and IEx booting to Elixir", #12375), first released in
     * v1.15.0-rc.0, and no longer from `elixir-lang/elixir@b3710dea9` ("Always start IEx shell via -user"), first
     * released in v1.17.0-rc.0.
     */
    ANSI_ENABLED_AFTER_START(sinceElixir = "1.15.0-rc.0", removedInElixir = "1.17.0-rc.0"),

    /**
     * `bin/elixir` passes `-elixir ansi_enabled true` when stdout and stderr are a TTY. Once it is removed,
     * `elixir.erl` sets `:ansi_enabled` from whether stdout is a TTY, and `--color` and `--no-color` set it either way.
     *
     * Removed by `elixir-lang/elixir@ef7c11814` ("Require Erlang/OTP 26+", #14045), with `--color` added by
     * `elixir-lang/elixir@2f8311b7a` ("Add --color for easy enabling and disabling of coloring", #14183), both first
     * released in v1.19.0-rc.0.
     */
    ANSI_ENABLED_FLAG(removedInElixir = "1.19.0-rc.0");


    /** The first Elixir release with this behaviour, or `null` when every supported release has it. */
    val sinceElixir: SemVer? = sinceElixir?.let(::release)

    /** The first Elixir release without this behaviour, or `null` while Elixir still has it. */
    val removedInElixir: SemVer? = removedInElixir?.let(::release)

    /** The first Erlang/OTP release with this behaviour, or `null` when it does not depend on OTP. */
    val sinceOtp: Release? = sinceOtp?.let { Release.parse(it) ?: error("not an OTP release: $it") }

    /** An OTP that cannot be determined is taken as the newest, as [ElixirLanguageLevel.FALLBACK] takes Elixir. */
    fun isSufficient(languageLevel: ElixirLanguageLevel): Boolean =
        (sinceElixir == null || languageLevel.elixir >= sinceElixir) &&
            (removedInElixir == null || languageLevel.elixir < removedInElixir) &&
            (sinceOtp == null || languageLevel.otp == null || languageLevel.otp >= sinceOtp)
}

private fun release(text: String): SemVer = SemVer.parseFromText(text) ?: error("not an Elixir release: $text")
