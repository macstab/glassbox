/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.rules;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;

/** The wording and heuristics the IDE plugins share when they suggest opening an element. */
class OpeningSuggestionsTest {

  @Test
  void theReasonNamesTheTestClass() {
    assertThat(OpeningSuggestions.usedDirectlyBy("CalcTest"))
        .isEqualTo("used directly by CalcTest");
  }

  @Test
  void aDeclarationNeedsTheAttributesItsConflictsAndThePolicyRequire() {
    Policy expiry = Policy.builder().requiredAttributes(List.of("until")).build();
    Policy strict = Policy.builder().requiredAttributes(List.of("until", "value")).build();

    assertThat(OpeningSuggestions.requiredAttributes(Policy.defaults(), false)).isEmpty();
    assertThat(OpeningSuggestions.requiredAttributes(Policy.defaults(), true))
        .containsExactly("value");
    assertThat(OpeningSuggestions.requiredAttributes(expiry, false)).containsExactly("until");
    assertThat(OpeningSuggestions.requiredAttributes(strict, false))
        .containsExactly("value", "until");
  }

  @Test
  void aNewGlassBoxGetsPlaceholdersInsteadOfAnInventedReason() {
    Policy strict = Policy.builder().requiredAttributes(List.of("value", "until")).build();
    Set<ConflictKind> none = Set.of();

    assertThat(OpeningSuggestions.glassBox("GlassBox", null, null, Policy.defaults(), none))
        .isEqualTo("@GlassBox");
    assertThat(
            OpeningSuggestions.glassBox(
                "GlassBox", "used directly by CalcTest", null, Policy.defaults(), none))
        .isEqualTo("@GlassBox(\"used directly by CalcTest\")");
    assertThat(
            OpeningSuggestions.glassBox(
                "GlassBox", "used directly by CalcTest", "CalcTest", Policy.defaults(), none))
        .isEqualTo("@GlassBox(value = \"used directly by CalcTest\", testClasses = \"CalcTest\")");
    assertThat(
            OpeningSuggestions.glassBox(
                "GlassBox", "used directly by CalcTest", "CalcTest", strict, none))
        .isEqualTo("@GlassBox(value = \"\", testClasses = \"CalcTest\", until = \"\")");
    assertThat(
            OpeningSuggestions.glassBox(
                "com.macstab.glassbox.GlassBox",
                null,
                null,
                Policy.defaults(),
                Set.of(ConflictKind.FRAMEWORK)))
        .isEqualTo(
            "@com.macstab.glassbox.GlassBox(value = \"\","
                + " accept = com.macstab.glassbox.GlassBox.FRAMEWORK)");
    assertThat(
            OpeningSuggestions.glassBox(
                "GlassBox",
                null,
                null,
                Policy.defaults(),
                Set.of(ConflictKind.FRAMEWORK, ConflictKind.OVERRIDE)))
        .isEqualTo("@GlassBox(value = \"\", accept = {GlassBox.OVERRIDE, GlassBox.FRAMEWORK})");
    assertThat(
            OpeningSuggestions.glassBox(
                "GlassBox",
                null,
                null,
                Policy.builder().requiredAttributes(List.of("value")).build(),
                none))
        .isEqualTo("@GlassBox(\"\")");
  }

  @Test
  void looksSecretMatchesNamesOfSecretsCaseInsensitively() {
    assertThat(OpeningSuggestions.looksSecret("apiToken")).isTrue();
    assertThat(OpeningSuggestions.looksSecret("PASSWORD")).isTrue();
    assertThat(OpeningSuggestions.looksSecret("privateKey")).isTrue();
    assertThat(OpeningSuggestions.looksSecret("size")).isFalse();
  }

  @Test
  void regexEscapesTheSameWayGlassBoxForSourceDoes() {
    assertThat(OpeningSuggestions.regex("a.b")).isEqualTo(GlassBoxForSource.exactly("a.b"));
    assertThat(OpeningSuggestions.regex("a.b")).isEqualTo("a\\.b");
  }

  @Test
  void theFixLabelsReadTheSameInEveryIde() {
    assertThat(OpeningSuggestions.openForTests("'Calc.state'"))
        .isEqualTo("Open 'Calc.state' for tests with @GlassBox");
    assertThat(OpeningSuggestions.openOnlyForTest("'Calc.state'", "CalcTest"))
        .isEqualTo("Open 'Calc.state' only for CalcTest with @GlassBox");
    assertThat(OpeningSuggestions.openForThisTestClass("'Client.reset()'"))
        .isEqualTo("Open 'Client.reset()' for this test class with @GlassBoxFor");
  }
}
