package org.elixir_lang.eex.lexer;

import com.intellij.psi.TokenType;
import com.intellij.psi.tree.IElementType;
import org.elixir_lang.eex.psi.Types;

%%

// public instead of package-local to make testing easier.
%public
%class Flex
%implements com.intellij.lexer.FlexLexer
%unicode
%function advance
%type IElementType
%eof{  return;
%eof}

%{
  private void handleInState(int nextLexicalState) {
    yypushback(yylength());
    yybegin(nextLexicalState);
  }
%}

OPENING = "<%"
CLOSING = "%>"
LONG_COMMENT_OPENING = "<%!--"
LONG_COMMENT_CLOSING = "--%>"

COMMENT_MARKER = "#"
EQUALS_MARKER = "="
// See https://github.com/elixir-lang/elixir/pull/6281
FORWARD_SLASH_MARKER = "/"
PIPE_MARKER = "|"
ESCAPED_OPENING = "<%%"
// Every tag with no marker, whatever follows it
PROCEDURAL_OPENING = {OPENING} ([^#=/|%!] | "!" [^\-] | "!-" [^\-])

WHITE_SPACE = [\ \t\f\r\n]+
ANY = [^]

%state WHITESPACE_MAYBE
%state COMMENT
%state ELIXIR
%state MARKER_MAYBE
%state LONG_COMMENT_MARKER, LONG_COMMENT

%%

<YYINITIAL> {
  {ESCAPED_OPENING} { return Types.ESCAPED_OPENING; }
  {LONG_COMMENT_OPENING} { yypushback(3);
                           yybegin(LONG_COMMENT_MARKER);
                           return Types.OPENING; }
  {OPENING}         { yybegin(MARKER_MAYBE);
                      return Types.OPENING; }
  {ANY}             { return Types.DATA; }
}

<LONG_COMMENT_MARKER> {
  "!--" { yybegin(LONG_COMMENT);
          return Types.COMMENT_MARKER; }
}

<LONG_COMMENT> {
  {LONG_COMMENT_CLOSING} { yybegin(WHITESPACE_MAYBE);
                           return Types.CLOSING; }
  {ANY}                  { return Types.COMMENT; }
}

<MARKER_MAYBE> {
  {COMMENT_MARKER}       { yybegin(COMMENT);
                           return Types.COMMENT_MARKER; }
  {EQUALS_MARKER}        { yybegin(ELIXIR);
                           return Types.EQUALS_MARKER; }
  {FORWARD_SLASH_MARKER} { yybegin(ELIXIR);
                           return Types.FORWARD_SLASH_MARKER; }
  {PIPE_MARKER}          { yybegin(ELIXIR);
                           return Types.PIPE_MARKER; }
  {ANY}                  { handleInState(ELIXIR);
                           return Types.EMPTY_MARKER; }
}

<COMMENT, ELIXIR> {
  {CLOSING} { yybegin(WHITESPACE_MAYBE);
              return Types.CLOSING; }
}

<COMMENT> {
  {ANY} { return Types.COMMENT; }
}

<ELIXIR> {
  {ANY} { return Types.ELIXIR; }
}

<WHITESPACE_MAYBE> {
  // Only completely whitespace before a procedural tag counts as whitespace
  {WHITE_SPACE} / {PROCEDURAL_OPENING} { yybegin(YYINITIAL);
                                         return TokenType.WHITE_SPACE; }
  {ANY}                                { handleInState(YYINITIAL); }
}

