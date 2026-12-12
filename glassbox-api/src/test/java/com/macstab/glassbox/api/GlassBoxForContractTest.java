/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.api;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.annotation.ElementType;
import java.lang.annotation.Repeatable;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.Map;
import java.util.TreeMap;

import org.junit.jupiter.api.Test;

/** The annotation contract the javac plugin, the build plugins and the IDE plugins read. */
class GlassBoxForContractTest {

  @Test
  void isInTheClassFileOnFieldsVariablesParametersAndTypes() {
    assertThat(GlassBoxFor.class.getAnnotation(Retention.class).value())
        .isEqualTo(RetentionPolicy.CLASS);
    assertThat(GlassBoxFor.class.getAnnotation(Target.class).value())
        .containsExactlyInAnyOrder(
            ElementType.FIELD, ElementType.LOCAL_VARIABLE, ElementType.PARAMETER, ElementType.TYPE);
  }

  @Test
  void isRepeatableOnATestClass() {
    assertThat(GlassBoxFor.class.getAnnotation(Repeatable.class).value())
        .isEqualTo(GlassBoxFor.List.class);
    assertThat(GlassBoxFor.List.class.getAnnotation(Target.class).value())
        .containsExactly(ElementType.TYPE);
    assertThat(GlassBoxFor.List.class.getAnnotation(Retention.class).value())
        .isEqualTo(RetentionPolicy.CLASS);
  }

  @Test
  void declaresOnlyAttributesThatDoSomethingWithTheseDefaults() {
    Map<String, String> defaults = new TreeMap<>();
    for (Method attribute : GlassBoxFor.class.getDeclaredMethods()) {
      Object value = attribute.getDefaultValue();
      defaults.put(
          attribute.getName(),
          value instanceof Object[] array ? Arrays.toString(array) : String.valueOf(value));
    }

    assertThat(defaults)
        .containsExactly(
            Map.entry("accept", "[]"),
            Map.entry("allow", "[]"),
            Map.entry("constructors", "[]"),
            Map.entry("deny", "[]"),
            Map.entry("fields", "[]"),
            Map.entry("inherited", "false"),
            Map.entry("methods", "[]"),
            Map.entry("reason", ""),
            Map.entry("type", "void"),
            Map.entry("typeName", ""),
            Map.entry("types", "[]"),
            Map.entry("visibility", "PUBLIC"));
  }

  @Test
  void theEnumsSpellWhatTheRulesParse() {
    assertThat(Access.values())
        .extracting(Enum::name)
        .containsExactly("READ", "WRITE", "CALL", "REFERENCE", "NEW", "EXTEND");
    assertThat(Conflict.values()).extracting(Enum::name).containsExactly("OVERRIDE", "FRAMEWORK");
    assertThat(Visibility.values())
        .extracting(Enum::name)
        .containsExactly("PACKAGE", "PROTECTED", "PUBLIC");
  }
}
