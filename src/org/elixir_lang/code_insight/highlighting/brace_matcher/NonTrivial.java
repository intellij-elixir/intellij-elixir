package org.elixir_lang.code_insight.highlighting.brace_matcher;

import com.intellij.codeInsight.highlighting.PairedBraceMatcherAdapter;
import com.intellij.lang.BracePair;
import com.intellij.openapi.editor.highlighter.HighlighterIterator;
import com.intellij.openapi.fileTypes.FileType;
import com.intellij.psi.TokenType;
import com.intellij.psi.tree.IElementType;
import org.elixir_lang.ElixirLanguage;
import org.elixir_lang.psi.ElixirTypes;
import org.jetbrains.annotations.Nullable;

public class NonTrivial extends PairedBraceMatcherAdapter {
  public NonTrivial() {
    super(new Paired(), ElixirLanguage.INSTANCE);
  }

  @Nullable
  @Override
  public BracePair findPair(boolean left, HighlighterIterator iterator, CharSequence fileText, FileType fileType) {
    BracePair pair = super.findPair(left, iterator, fileText, fileType);

    if ((pair == Paired.DO_END || pair == Paired.FN_END) && (isKeywordKey(iterator) || isAfterDot(iterator))) {
      pair = null;
    }

    return pair;
  }

  private static boolean isKeywordKey(HighlighterIterator iterator) {
    iterator.advance();
    boolean isKeywordKey = !iterator.atEnd() && iterator.getTokenType() == ElixirTypes.KEYWORD_PAIR_COLON;
    iterator.retreat();

    return isKeywordKey;
  }

  /** As the `end` of `p.end`, which names a field. White space, line breaks and comments may follow the dot. */
  private static boolean isAfterDot(HighlighterIterator iterator) {
    IElementType previous = null;
    int steps = 0;

    // A step back from the first token runs off the start.
    while (previous == null && iterator.getStart() > 0) {
      iterator.retreat();
      steps++;
      IElementType tokenType = iterator.getTokenType();

      if (tokenType != TokenType.WHITE_SPACE && tokenType != ElixirTypes.COMMENT) {
        previous = tokenType;
      }
    }

    for (; steps > 0; steps--) {
      iterator.advance();
    }

    return previous == ElixirTypes.DOT_OPERATOR;
  }
}
