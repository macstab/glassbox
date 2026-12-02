/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.rules;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.jspecify.annotations.Nullable;

/**
 * Minimal JSON reader and writer for policies and reports, so that no JSON library has to be shaded
 * into the build plugins.
 *
 * <p>Objects map to {@link LinkedHashMap} (insertion order is kept), arrays to {@link List},
 * numbers to {@link Long} or {@link Double}. The writer is deterministic: it writes entries in map
 * order with two-space indentation and a trailing newline.
 */
public final class Json {

  private final String text;
  private int position;

  private Json(String text) {
    this.text = text;
  }

  /**
   * Parses a JSON document.
   *
   * @param text the document
   * @return the parsed value
   * @throws IllegalArgumentException if the document is not valid JSON
   */
  public static @Nullable Object parse(String text) {
    Json parser = new Json(text);
    Object value = parser.readValue();
    parser.skipWhitespace();
    if (parser.position != text.length()) {
      throw parser.error("unexpected trailing content");
    }
    return value;
  }

  /**
   * Writes a value as an indented JSON document.
   *
   * @param value a map, list, string, number, boolean or {@code null}
   * @return the document, ending with a newline
   */
  public static String write(@Nullable Object value) {
    StringBuilder out = new StringBuilder();
    writeValue(value, out, 0);
    return out.append('\n').toString();
  }

  private @Nullable Object readValue() {
    skipWhitespace();
    if (position >= text.length()) {
      throw error("unexpected end of document");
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
        expectWord("true");
        return Boolean.TRUE;
      case 'f':
        expectWord("false");
        return Boolean.FALSE;
      case 'n':
        expectWord("null");
        return null;
      default:
        return readNumber();
    }
  }

  private Map<String, @Nullable Object> readObject() {
    Map<String, @Nullable Object> result = new LinkedHashMap<>();
    position++;
    skipWhitespace();
    if (peek() == '}') {
      position++;
      return result;
    }
    while (true) {
      skipWhitespace();
      if (peek() != '"') {
        throw error("expected a string key");
      }
      String key = readString();
      skipWhitespace();
      expect(':');
      result.put(key, readValue());
      skipWhitespace();
      char next = next();
      if (next == '}') {
        return result;
      }
      if (next != ',') {
        throw error("expected ',' or '}'");
      }
    }
  }

  private List<@Nullable Object> readArray() {
    List<@Nullable Object> result = new ArrayList<>();
    position++;
    skipWhitespace();
    if (peek() == ']') {
      position++;
      return result;
    }
    while (true) {
      result.add(readValue());
      skipWhitespace();
      char next = next();
      if (next == ']') {
        return result;
      }
      if (next != ',') {
        throw error("expected ',' or ']'");
      }
    }
  }

  private String readString() {
    expect('"');
    StringBuilder result = new StringBuilder();
    while (true) {
      char c = next();
      if (c == '"') {
        return result.toString();
      }
      if (c == '\\') {
        char escaped = next();
        switch (escaped) {
          case '"', '\\', '/' -> result.append(escaped);
          case 'b' -> result.append('\b');
          case 'f' -> result.append('\f');
          case 'n' -> result.append('\n');
          case 'r' -> result.append('\r');
          case 't' -> result.append('\t');
          case 'u' -> {
            if (position + 4 > text.length()) {
              throw error("incomplete unicode escape");
            }
            try {
              result.append((char) Integer.parseInt(text.substring(position, position + 4), 16));
            } catch (NumberFormatException e) {
              throw error("invalid unicode escape");
            }
            position += 4;
          }
          default -> throw error("invalid escape \\" + escaped);
        }
      } else if (c < 0x20) {
        throw error("control character in string");
      } else {
        result.append(c);
      }
    }
  }

  private Object readNumber() {
    int start = position;
    while (position < text.length() && "+-0123456789.eE".indexOf(text.charAt(position)) >= 0) {
      position++;
    }
    String number = text.substring(start, position);
    if (number.isEmpty()) {
      throw error("unexpected character '" + text.charAt(start) + "'");
    }
    try {
      if (number.contains(".") || number.contains("e") || number.contains("E")) {
        return Double.parseDouble(number);
      }
      return Long.parseLong(number);
    } catch (NumberFormatException e) {
      throw error("invalid number " + number);
    }
  }

  private void expectWord(String word) {
    if (!text.startsWith(word, position)) {
      throw error("expected " + word);
    }
    position += word.length();
  }

  private void expect(char expected) {
    if (next() != expected) {
      throw error("expected '" + expected + "'");
    }
  }

  private char next() {
    if (position >= text.length()) {
      throw error("unexpected end of document");
    }
    return text.charAt(position++);
  }

  private char peek() {
    return position < text.length() ? text.charAt(position) : '\0';
  }

  private void skipWhitespace() {
    while (position < text.length() && Character.isWhitespace(text.charAt(position))) {
      position++;
    }
  }

  private IllegalArgumentException error(String message) {
    return new IllegalArgumentException("Invalid JSON at offset " + position + ": " + message);
  }

  private static void writeValue(@Nullable Object value, StringBuilder out, int indent) {
    if (value == null) {
      out.append("null");
    } else if (value instanceof String text) {
      writeString(text, out);
    } else if (value instanceof Boolean || value instanceof Number) {
      out.append(value);
    } else if (value instanceof Map<?, ?> map) {
      if (map.isEmpty()) {
        out.append("{}");
        return;
      }
      out.append("{\n");
      int index = 0;
      for (Map.Entry<?, ?> entry : map.entrySet()) {
        indent(out, indent + 1);
        writeString(String.valueOf(entry.getKey()), out);
        out.append(": ");
        writeValue(entry.getValue(), out, indent + 1);
        out.append(++index < map.size() ? ",\n" : "\n");
      }
      indent(out, indent);
      out.append('}');
    } else if (value instanceof List<?> list) {
      if (list.isEmpty()) {
        out.append("[]");
        return;
      }
      out.append("[\n");
      for (int i = 0; i < list.size(); i++) {
        indent(out, indent + 1);
        writeValue(list.get(i), out, indent + 1);
        out.append(i + 1 < list.size() ? ",\n" : "\n");
      }
      indent(out, indent);
      out.append(']');
    } else {
      throw new IllegalArgumentException("Cannot write " + value.getClass().getName() + " as JSON");
    }
  }

  private static void writeString(String text, StringBuilder out) {
    out.append('"');
    for (int i = 0; i < text.length(); i++) {
      char c = text.charAt(i);
      switch (c) {
        case '"' -> out.append("\\\"");
        case '\\' -> out.append("\\\\");
        case '\n' -> out.append("\\n");
        case '\r' -> out.append("\\r");
        case '\t' -> out.append("\\t");
        case '\b' -> out.append("\\b");
        case '\f' -> out.append("\\f");
        default -> {
          if (c < 0x20) {
            out.append(String.format("\\u%04x", (int) c));
          } else {
            out.append(c);
          }
        }
      }
    }
    out.append('"');
  }

  private static void indent(StringBuilder out, int level) {
    out.append("  ".repeat(level));
  }
}
