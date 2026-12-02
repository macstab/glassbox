/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.rules;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** The hand-rolled JSON reader and writer shared by the policy file and the report. */
class JsonTest {

  @Test
  void parsesEveryValueType() {
    Object value =
        Json.parse(
            "{\"s\": \"a\\n\\t\\\"\\u0041\", \"n\": 2, \"d\": 2.5, \"b\": true, \"f\": false,"
                + " \"nil\": null, \"arr\": [1, 2]}");

    @SuppressWarnings("unchecked")
    Map<String, Object> map = (Map<String, Object>) value;
    assertThat(map.get("s")).isEqualTo("a\n\t\"A");
    assertThat(map.get("n")).isEqualTo(2L);
    assertThat(map.get("d")).isEqualTo(2.5);
    assertThat(map.get("b")).isEqualTo(Boolean.TRUE);
    assertThat(map.get("f")).isEqualTo(Boolean.FALSE);
    assertThat(map.get("nil")).isNull();
    assertThat(map.get("arr")).isEqualTo(List.of(1L, 2L));
  }

  @Test
  void parsesEmptyObjectsAndArrays() {
    assertThat(Json.parse("{}")).isEqualTo(Map.of());
    assertThat(Json.parse("[]")).isEqualTo(List.of());
  }

  @Test
  void parsesNegativeAndExponentNumbers() {
    assertThat(Json.parse("-3")).isEqualTo(-3L);
    assertThat(Json.parse("1e2")).isEqualTo(100.0);
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "", // unexpected end of document
        "{", // unterminated object
        "[1 2]", // missing comma
        "{\"a\" 1}", // missing colon
        "{a: 1}", // key not a string
        "nul", // bad literal
        "\"abc", // unterminated string
        "\"\\x\"", // invalid escape
        "\"\\u12\"", // incomplete unicode escape
        "\"\\uZZZZ\"", // invalid unicode escape
        "\"a\nb\"", // control character in string
        "@", // unexpected character
        "1 2" // trailing content
      })
  void rejectsInvalidDocuments(String text) {
    assertThatThrownBy(() -> Json.parse(text)).isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void writesAnIndentedDeterministicDocument() {
    Map<String, Object> map = new LinkedHashMap<>();
    map.put("name", "a\"b\\c\n\t\r\b\f\u0001");
    map.put("list", List.of(1L, "x"));
    map.put("empty", Map.of());
    map.put("emptyList", List.of());
    map.put("flag", true);
    map.put("nil", null);

    String json = Json.write(map);

    assertThat(json)
        .isEqualTo(
            """
            {
              "name": "a\\"b\\\\c\\n\\t\\r\\b\\f\\u0001",
              "list": [
                1,
                "x"
              ],
              "empty": {},
              "emptyList": [],
              "flag": true,
              "nil": null
            }
            """);
    assertThat(Json.parse(json)).isEqualTo(map);
  }

  @Test
  void rejectsUnwritableValues() {
    assertThatThrownBy(() -> Json.write(new Object()))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("Cannot write");
  }
}
