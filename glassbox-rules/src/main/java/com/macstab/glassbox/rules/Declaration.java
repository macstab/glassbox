/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.rules;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import org.jspecify.annotations.Nullable;

/**
 * One {@code @GlassBoxFor} found in test sources before they are compiled.
 *
 * @param testClass the binary name of the declaring test class
 * @param type the binary name of the type to open
 * @param attributes the raw attribute values ({@code String}, {@code Boolean} or {@code
 *     List<String>}), read by {@link GlassBoxForSpec#parse}
 * @param source the source file, relative to its source root, with {@code /} as separator
 * @param line the line of the annotation
 */
public record Declaration(
    String testClass, String type, Map<String, Object> attributes, String source, long line) {

  private static final long FORMAT = 1;

  /**
   * Creates a declaration, copying the attributes.
   *
   * @param testClass the declaring test class
   * @param type the type to open
   * @param attributes the raw attribute values
   * @param source the source file
   * @param line the line
   */
  public Declaration {
    Objects.requireNonNull(testClass, "testClass");
    Objects.requireNonNull(type, "type");
    Objects.requireNonNull(source, "source");
    attributes = new LinkedHashMap<>(attributes);
  }

  /**
   * Returns where the declaration is, for messages: {@code com/acme/ClientTest.java:12}.
   *
   * @return the location
   */
  public String location() {
    return source + ":" + line;
  }

  /**
   * Writes declarations as deterministic JSON.
   *
   * @param declarations the declarations
   * @return the JSON document
   */
  public static String toJson(List<Declaration> declarations) {
    Map<String, Object> root = new LinkedHashMap<>();
    root.put("format", FORMAT);
    List<Object> entries = new ArrayList<>();
    for (Declaration declaration : declarations) {
      Map<String, Object> entry = new LinkedHashMap<>();
      entry.put("testClass", declaration.testClass());
      entry.put("type", declaration.type());
      entry.put("source", declaration.source());
      entry.put("line", declaration.line());
      entry.put("attributes", declaration.attributes());
      entries.add(entry);
    }
    root.put("declarations", entries);
    return Json.write(root);
  }

  /**
   * Reads declarations written by {@link #toJson(List)}.
   *
   * @param json the JSON document
   * @return the declarations
   * @throws IllegalArgumentException if the document is invalid
   */
  public static List<Declaration> fromJson(String json) {
    if (!(Json.parse(json) instanceof Map<?, ?> root)) {
      throw new IllegalArgumentException("declarations must be a JSON object");
    }
    if (!Long.valueOf(FORMAT).equals(root.get("format"))) {
      throw new IllegalArgumentException(
          "Unsupported GlassBox declarations format "
              + root.get("format")
              + "; supported is "
              + FORMAT);
    }
    List<Declaration> result = new ArrayList<>();
    if (root.get("declarations") instanceof List<?> entries) {
      for (Object item : entries) {
        if (!(item instanceof Map<?, ?> entry)) {
          throw new IllegalArgumentException("a declaration must be a JSON object");
        }
        Map<String, Object> attributes = new LinkedHashMap<>();
        if (entry.get("attributes") instanceof Map<?, ?> values) {
          values.forEach((key, value) -> attributes.put(String.valueOf(key), value));
        }
        result.add(
            new Declaration(
                text(entry.get("testClass")),
                text(entry.get("type")),
                attributes,
                text(entry.get("source")),
                entry.get("line") instanceof Long line ? line : 0));
      }
    }
    return result;
  }

  private static String text(@Nullable Object value) {
    if (value instanceof String text) {
      return text;
    }
    throw new IllegalArgumentException("expected a string, found " + value);
  }
}
