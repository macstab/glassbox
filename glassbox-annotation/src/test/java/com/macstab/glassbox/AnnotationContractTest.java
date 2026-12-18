/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.Map;
import java.util.TreeMap;

import org.junit.jupiter.api.Test;

/** The annotation contract the transformer, the javac plugin and the IDE plugins read. */
class AnnotationContractTest {

  private static final ElementType[] TARGETS = {
    ElementType.TYPE,
    ElementType.FIELD,
    ElementType.METHOD,
    ElementType.CONSTRUCTOR,
    ElementType.RECORD_COMPONENT
  };

  @Test
  void glassBoxIsInTheClassFileButNotAtRuntime() {
    assertThat(GlassBox.class.getAnnotation(Retention.class).value())
        .isEqualTo(RetentionPolicy.CLASS);
    assertThat(GlassBox.class.getAnnotation(Target.class).value())
        .containsExactlyInAnyOrder(TARGETS);
  }

  @Test
  void glassBoxAuditNeverReachesAClassFile() {
    assertThat(GlassBoxAudit.class.getAnnotation(Retention.class).value())
        .isEqualTo(RetentionPolicy.SOURCE);
    assertThat(GlassBoxAudit.class.getAnnotation(Target.class).value())
        .containsExactlyInAnyOrder(TARGETS);
  }

  @Test
  void glassBoxOpensNothingByDefault() {
    assertThat(defaults(GlassBox.class))
        .containsExactly(
            Map.entry("accept", "[]"),
            Map.entry("all", "false"),
            Map.entry("allow", "[]"),
            Map.entry("constructors", "false"),
            Map.entry("deny", "[]"),
            Map.entry("denyTestClasses", "[]"),
            Map.entry("denyTestPackages", "[]"),
            Map.entry("fields", "false"),
            Map.entry("methods", "false"),
            Map.entry("testClasses", "[]"),
            Map.entry("testPackages", "[]"),
            Map.entry("types", "false"),
            Map.entry("unseal", "false"),
            Map.entry("until", ""),
            Map.entry("value", ""),
            Map.entry("visibility", "public"));
  }

  @Test
  void glassBoxAuditIsUnratedByDefault() {
    assertThat(defaults(GlassBoxAudit.class))
        .containsExactly(Map.entry("risk", "0"), Map.entry("ticket", ""));
    assertThat(
            new int[] {
              GlassBoxAudit.UNRATED,
              GlassBoxAudit.LOW,
              GlassBoxAudit.MEDIUM,
              GlassBoxAudit.HIGH,
              GlassBoxAudit.CRITICAL
            })
        .containsExactly(0, 1, 2, 3, 4);
  }

  @Test
  void theConstantsSpellWhatTheRulesParse() {
    assertThat(
            new String[] {
              GlassBox.PACKAGE,
              GlassBox.PROTECTED,
              GlassBox.PUBLIC,
              GlassBox.READ,
              GlassBox.WRITE,
              GlassBox.CALL,
              GlassBox.REFERENCE,
              GlassBox.NEW,
              GlassBox.EXTEND,
              GlassBox.OVERRIDE,
              GlassBox.FRAMEWORK
            })
        .containsExactly(
            "package",
            "protected",
            "public",
            "read",
            "write",
            "call",
            "reference",
            "new",
            "extend",
            "override",
            "framework");
  }

  private static Map<String, String> defaults(Class<?> annotation) {
    Map<String, String> result = new TreeMap<>();
    for (Method attribute : annotation.getDeclaredMethods()) {
      Object value = attribute.getDefaultValue();
      result.put(
          attribute.getName(),
          value instanceof Object[] array ? Arrays.toString(array) : String.valueOf(value));
    }
    return result;
  }
}
