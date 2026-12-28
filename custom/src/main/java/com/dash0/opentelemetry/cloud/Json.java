/*
 * SPDX-FileCopyrightText: Copyright 2026 Dash0 Inc.
 * SPDX-License-Identifier: Apache-2.0
 */
package com.dash0.opentelemetry.cloud;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Parses JSON documents into {@link Map}, {@link List}, {@link String}, {@link BigDecimal}, {@link
 * Boolean} and null.
 */
public final class Json {

  private final String text;
  private int position;

  private Json(String text) {
    this.text = text;
  }

  /**
   * Returns the value {@code text} holds.
   *
   * @throws IllegalArgumentException if {@code text} is not one well-formed JSON value
   */
  public static Object parse(String text) {
    Json parser = new Json(text);
    Object value = parser.readValue();
    parser.skipWhitespace();
    if (parser.position != text.length()) {
      throw parser.error("trailing content");
    }
    return value;
  }

  /** Returns the member {@code name} of {@code value}, or null when it is not an object. */
  public static Object member(Object value, String name) {
    return value instanceof Map ? ((Map<?, ?>) value).get(name) : null;
  }

  /**
   * Returns {@code value} as a trimmed string when it is a string or a number that is not blank, or
   * null otherwise.
   */
  public static String string(Object value) {
    String result = null;
    if (value instanceof String) {
      result = ((String) value).trim();
    } else if (value instanceof BigDecimal) {
      result = ((BigDecimal) value).toPlainString();
    }
    return result == null || result.isEmpty() ? null : result;
  }

  private Object readValue() {
    skipWhitespace();
    if (position >= text.length()) {
      throw error("unexpected end");
    }
    char c = text.charAt(position);
    switch (c) {
      case '{':
        return readObject();
      case '[':
        return readArray();
      case '"':
        return readString();
      case 't':
        return readLiteral("true", Boolean.TRUE);
      case 'f':
        return readLiteral("false", Boolean.FALSE);
      case 'n':
        return readLiteral("null", null);
      default:
        return readNumber();
    }
  }

  private Map<String, Object> readObject() {
    Map<String, Object> object = new LinkedHashMap<>();
    position++;
    skipWhitespace();
    if (peek() == '}') {
      position++;
      return object;
    }
    while (true) {
      skipWhitespace();
      if (peek() != '"') {
        throw error("expected a member name");
      }
      String name = readString();
      skipWhitespace();
      expect(':');
      object.put(name, readValue());
      skipWhitespace();
      if (peek() == ',') {
        position++;
        continue;
      }
      expect('}');
      return object;
    }
  }

  private List<Object> readArray() {
    List<Object> array = new ArrayList<>();
    position++;
    skipWhitespace();
    if (peek() == ']') {
      position++;
      return array;
    }
    while (true) {
      array.add(readValue());
      skipWhitespace();
      if (peek() == ',') {
        position++;
        continue;
      }
      expect(']');
      return array;
    }
  }

  private String readString() {
    position++;
    StringBuilder builder = new StringBuilder();
    while (true) {
      if (position >= text.length()) {
        throw error("unterminated string");
      }
      char c = text.charAt(position++);
      if (c == '"') {
        return builder.toString();
      }
      if (c != '\\') {
        builder.append(c);
        continue;
      }
      if (position >= text.length()) {
        throw error("unterminated escape");
      }
      char escaped = text.charAt(position++);
      switch (escaped) {
        case '"':
        case '\\':
        case '/':
          builder.append(escaped);
          break;
        case 'b':
          builder.append('\b');
          break;
        case 'f':
          builder.append('\f');
          break;
        case 'n':
          builder.append('\n');
          break;
        case 'r':
          builder.append('\r');
          break;
        case 't':
          builder.append('\t');
          break;
        case 'u':
          if (position + 4 > text.length()) {
            throw error("short unicode escape");
          }
          try {
            builder.append((char) Integer.parseInt(text.substring(position, position + 4), 16));
          } catch (NumberFormatException e) {
            throw error("malformed unicode escape");
          }
          position += 4;
          break;
        default:
          throw error("unknown escape");
      }
    }
  }

  private Object readLiteral(String literal, Object value) {
    if (!text.startsWith(literal, position)) {
      throw error("unknown literal");
    }
    position += literal.length();
    return value;
  }

  private BigDecimal readNumber() {
    int start = position;
    while (position < text.length() && "+-0123456789.eE".indexOf(text.charAt(position)) >= 0) {
      position++;
    }
    try {
      return new BigDecimal(text.substring(start, position));
    } catch (NumberFormatException e) {
      throw error("malformed number");
    }
  }

  private void skipWhitespace() {
    while (position < text.length() && Character.isWhitespace(text.charAt(position))) {
      position++;
    }
  }

  private char peek() {
    if (position >= text.length()) {
      throw error("unexpected end");
    }
    return text.charAt(position);
  }

  private void expect(char c) {
    if (peek() != c) {
      throw error("expected '" + c + "'");
    }
    position++;
  }

  private IllegalArgumentException error(String problem) {
    return new IllegalArgumentException(problem + " at offset " + position);
  }
}
