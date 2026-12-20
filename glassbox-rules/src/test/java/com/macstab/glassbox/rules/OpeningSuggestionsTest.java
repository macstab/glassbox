/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.rules;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;

/** The wording and heuristics the IDE plugins share when they suggest opening an element. */
class OpeningSuggestionsTest {

  @Test
  void aDeclarationNeedsTheAttributesItsConflictsAndThePolicyRequire() {
    Policy expiry = Policy.builder().requiredAttributes(List.of("until")).build();
    Policy strict = Policy.builder().requiredAttributes(List.of("until", "value")).build();

    assertThat(OpeningSuggestions.requiredAttributes(Policy.defaults())).containsExactly("value");
    assertThat(OpeningSuggestions.requiredAttributes(expiry)).containsExactly("value", "until");
    assertThat(OpeningSuggestions.requiredAttributes(strict)).containsExactly("value", "until");
  }

  @Test
  void aGlassBoxForNeedsOnlyItsReasonBecauseItHasNoUntil() {
    assertThat(OpeningSuggestions.requiredAttributesForGlassBoxFor()).containsExactly("value");
  }

  @Test
  void aNewGlassBoxAlwaysGetsAnEmptyReasonPlaceholderAndNeverAnInventedOne() {
    Policy strict = Policy.builder().requiredAttributes(List.of("value", "until")).build();
    Set<ConflictKind> none = Set.of();

    assertThat(OpeningSuggestions.glassBox("GlassBox", null, Policy.defaults(), none))
        .isEqualTo("@GlassBox(\"\")");
    assertThat(OpeningSuggestions.glassBox("GlassBox", "CalcTest", Policy.defaults(), none))
        .isEqualTo("@GlassBox(value = \"\", testClasses = \"CalcTest\")");
    assertThat(OpeningSuggestions.glassBox("GlassBox", "CalcTest", strict, none))
        .isEqualTo("@GlassBox(value = \"\", testClasses = \"CalcTest\", until = \"\")");
    assertThat(
            OpeningSuggestions.glassBox(
                "com.macstab.glassbox.GlassBox",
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
                Policy.builder().requiredAttributes(List.of("value")).build(),
                none))
        .isEqualTo("@GlassBox(\"\")");
    assertThat(
            OpeningSuggestions.glassBox(
                "GlassBox",
                null,
                Policy.defaults(),
                Set.of(ConflictKind.FRAMEWORK, ConflictKind.OVERRIDE)))
        .isEqualTo("@GlassBox(value = \"\", accept = {GlassBox.OVERRIDE, GlassBox.FRAMEWORK})");
  }

  @Test
  void theAuditAnnotationIsSuggestedWithTheLowestRiskAndAnEmptyTicket() {
    assertThat(OpeningSuggestions.audit("GlassBoxAudit"))
        .isEqualTo("@GlassBoxAudit(risk = GlassBoxAudit.LOW, ticket = \"\")");
    assertThat(OpeningSuggestions.RISKS)
        .containsExactly("UNRATED", "LOW", "MEDIUM", "HIGH", "CRITICAL");
  }

  @Test
  void untilIsSuggestedAsTheReleaseOfThePrereleaseTheNextMinorAndTheNextMajor() {
    assertThat(OpeningSuggestions.untilVersions("1.2.0-SNAPSHOT"))
        .containsExactly("1.2.0", "1.3.0", "2.0.0");
    assertThat(OpeningSuggestions.untilVersions("1.2.3-rc.1+build.7"))
        .containsExactly("1.2.3", "1.3.0", "2.0.0");
    // A release is expired against its own version: only the later two are useful.
    assertThat(OpeningSuggestions.untilVersions("1.2.3")).containsExactly("1.3.0", "2.0.0");
    assertThat(OpeningSuggestions.untilVersions("2")).containsExactly("2.1.0", "3.0.0");
    assertThat(OpeningSuggestions.untilVersions("1.2.0+build-5")).containsExactly("1.3.0", "2.0.0");
    assertThat(OpeningSuggestions.untilVersions("1.2.3.4-SNAPSHOT"))
        .containsExactly("1.2.3.4", "1.3.0", "2.0.0");
    assertThat(OpeningSuggestions.untilVersions("1.2.0-rc-1"))
        .containsExactly("1.2.0", "1.3.0", "2.0.0");
    assertThat(OpeningSuggestions.untilVersions("1.2")).containsExactly("1.3.0", "2.0.0");
    assertThat(OpeningSuggestions.untilVersions("2-SNAPSHOT"))
        .containsExactly("2.0.0", "2.1.0", "3.0.0");
    // A qualifier that is no SemVer pre-release is cut: 1.2.0.Final counts as the release 1.2.0.
    assertThat(OpeningSuggestions.untilVersions("1.2.0.Final")).containsExactly("1.3.0", "2.0.0");
    assertThat(OpeningSuggestions.untilVersions("1.2.0.RELEASE")).containsExactly("1.3.0", "2.0.0");
    assertThat(OpeningSuggestions.untilVersions("1.2.0.RC1"))
        .containsExactly("1.2.0", "1.3.0", "2.0.0");
    assertThat(OpeningSuggestions.untilVersions("")).isEmpty();
    assertThat(OpeningSuggestions.untilVersions("unspecified")).isEmpty();
  }

  @Test
  void aVersionPartAtTheLargestNumberOffersOnlyTheVersionsThatExist() {
    assertThat(OpeningSuggestions.untilVersions("9223372036854775807"))
        .containsExactly("9223372036854775807.1.0");
    assertThat(OpeningSuggestions.untilVersions("1.9223372036854775807")).containsExactly("2.0.0");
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
