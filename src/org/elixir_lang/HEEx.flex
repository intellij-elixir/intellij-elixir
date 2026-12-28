package org.elixir_lang.heex.lexer;

import com.intellij.psi.TokenType;
import com.intellij.psi.tree.IElementType;
import com.intellij.util.ArrayUtil;
import org.elixir_lang.heex.psi.Types;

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
  // Everything the lexer reads after a token has to be in the state `Adapter` reports for it, because the
  // editor restarts from a token's state alone (`LookAheadLexer.start` keeps 16 bits of it). The state packs
  // the lexical state (6 bits), `carried` (5 bits) and the no-curly depth (5 bits); the fields below `carried`
  // holds are back at their defaults whenever the lexical state is YYINITIAL.
  private static final int LEXICAL_STATE_MASK = 0x3F;
  private static final int CARRIED_SHIFT = 6;
  private static final int CARRIED_MASK = 0x1F;
  private static final int NO_CURLY_SHIFT = 11;
  private static final int NO_CURLY_MASK = 0x1F;

  // The kind of start tag being read: only `<script` and `<style` are followed by raw text.
  private static final int TAG_PLAIN = 0;
  private static final int TAG_SCRIPT = 1;
  private static final int TAG_STYLE = 2;
  private int tagKind = TAG_PLAIN;

  // The lexical state to return to once an embedded <% %>/<%= %> tag closes. Carried as an index into
  // TAG_RETURN_STATES.
  static final int[] TAG_RETURN_STATES =
      {YYINITIAL, SCRIPT_TAG, STYLE_TAG, OPEN_TAG, DQUOTED_VALUE, SQUOTED_VALUE, HTML_COMMENT, DOCTYPE};
  private int tagReturnIndex = 0;

  // Inside {...}: where the closing } goes back to (0 for YYINITIAL, else 1 + the start tag's kind) and the
  // nesting depth. Carried together, in place of the EEx fields, while the lexical state is BEGIN_MATCHED_BRACES
  // or MATCHED_BRACES. A depth past MAX_OPEN_BRACE_COUNT is read as MAX_OPEN_BRACE_COUNT.
  private static final int MAX_OPEN_BRACE_COUNT = 7;
  private int braceReturn = 0;
  private int openBraceCount = 0;

  // After a plain tag with `phx-no-curly-interpolation`, a `{` is text until Phoenix's tokenizer counter, which starts
  // at 0 on that tag, comes back to braces on: every start tag's `>` but `<script`'s and `<style`'s adds one, every
  // `</name>` takes one away (from 1 that turns braces on), and `/>` changes nothing, so a self-closing tag's depth
  // goes below 0 when it closes. The depth is held within the bounds below, and packs as 0 when braces are on, else
  // as the depth plus NO_CURLY_CODE_OFFSET.
  private static final int NO_CURLY_MIN_DEPTH = -4;
  private static final int NO_CURLY_MAX_DEPTH = 15;
  private static final int NO_CURLY_CODE_OFFSET = 1 - NO_CURLY_MIN_DEPTH;
  private boolean noCurly = false;
  private int noCurlyDepth = 0;

  int packedState() {
    int lexicalState = yystate();
    int carried;

    switch (lexicalState) {
      case BEGIN_MATCHED_BRACES:
      case MATCHED_BRACES:
        carried = braceReturn | openBraceCount << 2;
        break;
      default:
        carried = tagReturnIndex | tagKind << 3;
    }

    int noCurlyCode = noCurly ? noCurlyDepth + NO_CURLY_CODE_OFFSET : 0;

    return lexicalState | carried << CARRIED_SHIFT | noCurlyCode << NO_CURLY_SHIFT;
  }

  void resumeAt(CharSequence buffer, int start, int end, int packedState) {
    int lexicalState = packedState & LEXICAL_STATE_MASK;
    int carried = packedState >>> CARRIED_SHIFT & CARRIED_MASK;

    int noCurlyCode = packedState >>> NO_CURLY_SHIFT & NO_CURLY_MASK;

    reset(buffer, start, end, lexicalState);
    noCurly = noCurlyCode != 0;
    noCurlyDepth = noCurly ? noCurlyCode - NO_CURLY_CODE_OFFSET : 0;
    braceReturn = 0;
    openBraceCount = 0;
    tagKind = TAG_PLAIN;
    tagReturnIndex = 0;

    switch (lexicalState) {
      case BEGIN_MATCHED_BRACES:
      case MATCHED_BRACES:
        braceReturn = carried & 3;
        openBraceCount = carried >> 2;
        break;
      default:
        tagReturnIndex = carried & 7;
        tagKind = carried >> 3;
    }
  }

  private void openEexTag() {
    tagReturnIndex = ArrayUtil.indexOf(TAG_RETURN_STATES, yystate());
  }

  private void handleInState(int nextLexicalState) {
    yypushback(yylength());
    yybegin(nextLexicalState);
  }

  private void returnFromEexTag() {
    yybegin(TAG_RETURN_STATES[tagReturnIndex]);
    tagReturnIndex = 0;
  }

  private void openTag(int kind) {
    tagKind = kind;
    yybegin(OPEN_TAG);
  }

  private void startNoCurly() {
    if (!noCurly && tagKind == TAG_PLAIN) {
      noCurly = true;
      noCurlyDepth = 0;
    }
  }

  private void pushNoCurly() {
    if (noCurly) {
      noCurlyDepth = Math.min(NO_CURLY_MAX_DEPTH, noCurlyDepth + 1);
    }
  }

  private void popNoCurly() {
    if (noCurly) {
      if (noCurlyDepth == 1) {
        noCurly = false;
      } else {
        noCurlyDepth = Math.max(NO_CURLY_MIN_DEPTH, noCurlyDepth - 1);
      }
    }
  }

  private void closeTag(int nextLexicalState) {
    tagKind = TAG_PLAIN;
    yybegin(nextLexicalState);
  }

  private void openBraces(int returnTo) {
    braceReturn = returnTo;
    yybegin(BEGIN_MATCHED_BRACES);
  }

  private void closeBraces() {
    if (braceReturn == 0) {
      yybegin(YYINITIAL);
    } else {
      tagKind = braceReturn - 1;
      yybegin(OPEN_TAG);
    }

    braceReturn = 0;
  }
%}

OPENING = "<%"
CLOSING = "%>"
LONG_COMMENT_OPENING = "<%!--"
LONG_COMMENT_CLOSING = "--%>"

BRACE_OPENING = "{"
BRACE_CLOSING = "}"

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

END_SCRIPT_TAG = "</script>"
END_STYLE_TAG = "</style>"

// Phoenix's tokenizer ends a tag name or attribute name at any of these (tag_engine/tokenizer.ex @stop_chars). A
// name that starts with `{` is not an attribute name but a root attribute, and a tag name does not start with `%`
// or `!`, which belong to EEx and a doctype or comment.
NAME_CHAR = [^<>/=\"' \t\f\r\n]
TAG_NAME = [^<>/=\"' \t\f\r\n%!] {NAME_CHAR}*
ATTRIBUTE_NAME = [^<>/=\"' \t\f\r\n{] {NAME_CHAR}*

%state WHITESPACE_MAYBE
%state COMMENT
%state ELIXIR
%state MARKER_MAYBE
%state BEGIN_MATCHED_BRACES, MATCHED_BRACES
%state STYLE_TAG,SCRIPT_TAG
%state LONG_COMMENT_MARKER, LONG_COMMENT
%state OPEN_TAG, DQUOTED_VALUE, SQUOTED_VALUE
%state HTML_COMMENT, DOCTYPE
%state END_TAG

%%

<YYINITIAL> {
  {BRACE_OPENING}   { if (noCurly) {
                        return Types.DATA;
                      }
                      openBraces(0);
                      return Types.BRACE_OPENING; }
  "</" {NAME_CHAR}+ { yybegin(END_TAG); return Types.DATA; }
  // `<script` and `<style`, spelled so, are the only tags followed by raw text. The case matters: `<Script>`
  // and `<STYLE>` are components. A longer name such as `<scripts` is `{TAG_NAME}`'s longer match.
  "<script"         { openTag(TAG_SCRIPT);
                      return Types.DATA; }
  "<style"          { openTag(TAG_STYLE);
                      return Types.DATA; }
  "<" {TAG_NAME}    { openTag(TAG_PLAIN);
                      return Types.DATA; }
  "<!--"            { yybegin(HTML_COMMENT); return Types.DATA; }
  "<!doctype" | "<!DOCTYPE" { yybegin(DOCTYPE); return Types.DATA; }
}

// Raw text, but an EEx tag in it is still EEx: Phoenix runs EEx before its tokenizer.
<HTML_COMMENT> {
  "-->"             { yybegin(YYINITIAL); return Types.DATA; }
}

<DOCTYPE> {
  ">"               { yybegin(YYINITIAL); return Types.DATA; }
}

<END_TAG> {
  ">"               { popNoCurly();
                      yybegin(YYINITIAL);
                      return Types.DATA; }
  {ANY}             { handleInState(YYINITIAL); }
}

<SCRIPT_TAG> {
  {END_SCRIPT_TAG}  { yybegin(YYINITIAL); return Types.DATA; }
}

<STYLE_TAG> {
  {END_STYLE_TAG}  { yybegin(YYINITIAL); return Types.DATA; }
}

// A start tag is read as Phoenix's tokenizer reads it: a {...} value or root attribute is Elixir, a quoted value
// is literal text, and `>` or `/>` outside both ends the tag.
<OPEN_TAG> {
  {BRACE_OPENING}   { openBraces(1 + tagKind);
                      tagKind = TAG_PLAIN;
                      return Types.BRACE_OPENING; }
  "\""              { yybegin(DQUOTED_VALUE); return Types.DATA; }
  "'"               { yybegin(SQUOTED_VALUE); return Types.DATA; }
  "/>"              { closeTag(YYINITIAL); return Types.DATA; }
  ">"               { if (tagKind == TAG_PLAIN) {
                        pushNoCurly();
                      }
                      closeTag(tagKind == TAG_SCRIPT ? SCRIPT_TAG : tagKind == TAG_STYLE ? STYLE_TAG : YYINITIAL);
                      return Types.DATA; }
  "phx-no-curly-interpolation" { startNoCurly();
                      return Types.DATA; }
  {ATTRIBUTE_NAME}  { return Types.DATA; }
}

<DQUOTED_VALUE> {
  "\""              { yybegin(OPEN_TAG); return Types.DATA; }
}

<SQUOTED_VALUE> {
  "'"               { yybegin(OPEN_TAG); return Types.DATA; }
}

<YYINITIAL,SCRIPT_TAG,STYLE_TAG,OPEN_TAG,DQUOTED_VALUE,SQUOTED_VALUE,HTML_COMMENT,DOCTYPE> {
  {ESCAPED_OPENING}      { return Types.ESCAPED_OPENING; }
  {LONG_COMMENT_OPENING} { openEexTag();
                           yypushback(3);
                           yybegin(LONG_COMMENT_MARKER);
                           return Types.OPENING; }
  {OPENING}              { openEexTag();
                           yybegin(MARKER_MAYBE);
                           return Types.OPENING; }
  {ANY}                  { return Types.DATA; }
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

<BEGIN_MATCHED_BRACES> {
  // We pretend there is an equals marker so it looks like a <%= tag to the Elixir parser
  {ANY}                  { handleInState(MATCHED_BRACES);
                           return Types.EQUALS_MARKER; }
}

<MATCHED_BRACES> {
  // `\{` and `\}` are opaque two-character escapes: they do not open or close nesting.
  // See https://github.com/phoenixframework/phoenix_live_view/blob/main/lib/phoenix_live_view/tag_engine/tokenizer.ex
  "\\" [{}]              { return Types.ELIXIR; }
  {BRACE_OPENING}        { if (openBraceCount < MAX_OPEN_BRACE_COUNT) {
                             openBraceCount++;
                           }
                           return Types.ELIXIR; }
  {BRACE_CLOSING}        {
                           if (openBraceCount > 0) {
                             openBraceCount--;
                             return Types.ELIXIR;
                           } else {
                             closeBraces();
                             return Types.BRACE_CLOSING;
                           }
                         }
  {ANY}                  { return Types.ELIXIR; }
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
  {WHITE_SPACE} / {PROCEDURAL_OPENING} { return TokenType.WHITE_SPACE; }
  {ANY}                                { yypushback(yylength());
                                         returnFromEexTag(); }
}
