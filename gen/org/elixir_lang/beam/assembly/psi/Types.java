// This is a generated file. Not intended for manual editing.
package org.elixir_lang.beam.assembly.psi;

import com.intellij.psi.tree.IElementType;
import com.intellij.psi.PsiElement;
import com.intellij.lang.ASTNode;
import org.elixir_lang.beam.assembly.psi.impl.*;

public interface Types {

  IElementType BIT_STRING = new ElementType("BIT_STRING");
  IElementType FUNCTION_REFERENCE = new ElementType("FUNCTION_REFERENCE");
  IElementType LAST_TAIL = new ElementType("LAST_TAIL");
  IElementType LIST = new ElementType("LIST");
  IElementType MAP = new ElementType("MAP");
  IElementType OPERANDS = new ElementType("OPERANDS");
  IElementType OPERATION = new ElementType("OPERATION");
  IElementType QUALIFIER = new ElementType("QUALIFIER");
  IElementType RELATIVE = new ElementType("RELATIVE");
  IElementType STRUCT = new ElementType("STRUCT");
  IElementType TERM = new ElementType("TERM");
  IElementType TUPLE = new ElementType("TUPLE");
  IElementType VALUES = new ElementType("VALUES");

  IElementType ATOM = new TokenType("ATOM");
  IElementType ATOM_KEYWORD = new TokenType("ATOM_KEYWORD");
  IElementType CHARLIST = new TokenType("CHARLIST");
  IElementType CLOSING_BIT = new TokenType("CLOSING_BIT");
  IElementType CLOSING_BRACKET = new TokenType("CLOSING_BRACKET");
  IElementType CLOSING_CURLY = new TokenType("CLOSING_CURLY");
  IElementType CLOSING_PARENTHESIS = new TokenType("CLOSING_PARENTHESIS");
  IElementType COMMA = new TokenType("COMMA");
  IElementType DOT_OPERATOR = new TokenType("DOT_OPERATOR");
  IElementType INTEGER = new TokenType("INTEGER");
  IElementType KEY = new TokenType("KEY");
  IElementType MAP_OPERATOR = new TokenType("MAP_OPERATOR");
  IElementType NAME = new TokenType("NAME");
  IElementType NAME_ARITY_SEPARATOR = new TokenType("NAME_ARITY_SEPARATOR");
  IElementType OPENING_BIT = new TokenType("OPENING_BIT");
  IElementType OPENING_BRACKET = new TokenType("OPENING_BRACKET");
  IElementType OPENING_CURLY = new TokenType("OPENING_CURLY");
  IElementType OPENING_PARENTHESIS = new TokenType("OPENING_PARENTHESIS");
  IElementType PIPE_OPERATOR = new TokenType("PIPE_OPERATOR");
  IElementType QUALIFIED_ALIAS = new TokenType("QUALIFIED_ALIAS");
  IElementType REFERENCE_OPERATOR = new TokenType("REFERENCE_OPERATOR");
  IElementType STRING = new TokenType("STRING");
  IElementType SYMBOLIC_OPERATOR = new TokenType("SYMBOLIC_OPERATOR");

  class Factory {
    public static PsiElement createElement(ASTNode node) {
      IElementType type = node.getElementType();
      if (type == BIT_STRING) {
        return new BEAMAssemblyBitStringImpl(node);
      }
      else if (type == FUNCTION_REFERENCE) {
        return new BEAMAssemblyFunctionReferenceImpl(node);
      }
      else if (type == LAST_TAIL) {
        return new BEAMAssemblyLastTailImpl(node);
      }
      else if (type == LIST) {
        return new BEAMAssemblyListImpl(node);
      }
      else if (type == MAP) {
        return new BEAMAssemblyMapImpl(node);
      }
      else if (type == OPERANDS) {
        return new BEAMAssemblyOperandsImpl(node);
      }
      else if (type == OPERATION) {
        return new BEAMAssemblyOperationImpl(node);
      }
      else if (type == QUALIFIER) {
        return new BEAMAssemblyQualifierImpl(node);
      }
      else if (type == RELATIVE) {
        return new BEAMAssemblyRelativeImpl(node);
      }
      else if (type == STRUCT) {
        return new BEAMAssemblyStructImpl(node);
      }
      else if (type == TERM) {
        return new BEAMAssemblyTermImpl(node);
      }
      else if (type == TUPLE) {
        return new BEAMAssemblyTupleImpl(node);
      }
      else if (type == VALUES) {
        return new BEAMAssemblyValuesImpl(node);
      }
      throw new AssertionError("Unknown element type: " + type);
    }
  }
}
