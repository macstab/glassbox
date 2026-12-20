/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.rules;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import java.util.Optional;
import java.util.Set;

import org.junit.jupiter.api.Test;

class DiagnosticsTest {

  private static final ElementInfo FIELD =
      new ElementInfo(
          ElementKind.FIELD,
          "com.acme.Calc",
          "cache",
          "Ljava/util/Map;",
          Visibility.PRIVATE,
          ElementKind.CLASS,
          Set.of());

  private static final SourceLocation CALC = new SourceLocation("/src/com/acme/Calc.java", 12);

  @Test
  void formatsTheLocationFirstLikeJavac() {
    Diagnostic diagnostic =
        new Diagnostic(RuleId.GB0301, Severity.ERROR, "com.acme.Calc.cache", "message", CALC);

    assertThat(diagnostic.format())
        .isEqualTo("/src/com/acme/Calc.java:12: [GB0301] com.acme.Calc.cache: message");
  }

  @Test
  void formatsAFileWithoutLineAndADiagnosticWithoutLocation() {
    assertThat(
            new Diagnostic(
                    RuleId.GB0301,
                    Severity.ERROR,
                    "e",
                    "m",
                    new SourceLocation("/src/com/acme/Calc.kt", 0))
                .format())
        .isEqualTo("/src/com/acme/Calc.kt: [GB0301] e: m");
    assertThat(new Diagnostic(RuleId.GB0301, Severity.ERROR, "e", "m").format())
        .isEqualTo("[GB0301] e: m");
  }

  @Test
  void locatesElementsWithTheLocator() {
    Diagnostics diagnostics = new Diagnostics(Policy.defaults(), element -> Optional.of(CALC));

    diagnostics.report(RuleId.GB0301, FIELD, "message");
    diagnostics.report(RuleId.GB0303, "com/acme/Calc.class", "no element, no location");

    assertThat(diagnostics.all()).extracting(Diagnostic::location).containsExactly(CALC, null);
    assertThat(diagnostics.locate(FIELD)).contains(CALC);
  }

  @Test
  void withoutLocatorNothingIsLocated() {
    Diagnostics diagnostics = new Diagnostics(Policy.defaults());

    diagnostics.report(RuleId.GB0301, FIELD, "message");

    assertThat(diagnostics.all()).singleElement().extracting(Diagnostic::location).isNull();
    assertThat(diagnostics.locate(FIELD)).isEmpty();
  }

  @Test
  void aCollectorAtALocationReportsThereIntoTheSameList() {
    Diagnostics diagnostics = new Diagnostics(Policy.defaults());
    SourceLocation test = new SourceLocation("/test/com/acme/CalcTest.java", 7);

    diagnostics.at(test).report(RuleId.GB0203, "@GlassBoxFor(com.acme.Calc)", "matches nothing");
    diagnostics.at(test).report(RuleId.GB0301, FIELD, "message");

    assertThat(diagnostics.all()).extracting(Diagnostic::location).containsExactly(test, test);
    assertThat(diagnostics.hasErrors()).isTrue();
  }

  @Test
  void rulesSetToNoneAreDroppedAlsoAtALocation() {
    Policy policy = Policy.builder().severity(RuleId.GB0203, Severity.NONE).build();
    Diagnostics diagnostics = new Diagnostics(policy);

    diagnostics.at(CALC).report(RuleId.GB0203, "e", "m");

    assertThat(diagnostics.all()).isEmpty();
  }

  @Test
  void reportAtMostCapsTheConfiguredSeverityAndKeepsARuleSwitchedOffSilent() {
    Policy policy =
        Policy.builder()
            .severity(RuleId.GB0301, Severity.ERROR)
            .severity(RuleId.GB0303, Severity.INFO)
            .severity(RuleId.GB0203, Severity.NONE)
            .build();
    Diagnostics diagnostics = new Diagnostics(policy);

    diagnostics.reportAtMost(RuleId.GB0301, Severity.WARN, "e", "capped");
    diagnostics.reportAtMost(RuleId.GB0303, Severity.WARN, "e", "milder than the ceiling");
    diagnostics.reportAtMost(RuleId.GB0203, Severity.WARN, "e", "off");

    assertThat(diagnostics.all())
        .extracting(Diagnostic::rule, Diagnostic::severity)
        .containsExactly(tuple(RuleId.GB0301, Severity.WARN), tuple(RuleId.GB0303, Severity.INFO));
  }

  @Test
  void reportAtLeastRaisesAMilderOrSwitchedOffRuleToTheFloor() {
    Policy policy =
        Policy.builder()
            .severity(RuleId.GB0301, Severity.ERROR)
            .severity(RuleId.GB0203, Severity.NONE)
            .build();
    Diagnostics diagnostics = new Diagnostics(policy);

    diagnostics.reportAtLeast(RuleId.GB0301, Severity.WARN, "e", "stricter than the floor");
    diagnostics.reportAtLeast(RuleId.GB0203, Severity.WARN, "e", "never silent");

    assertThat(diagnostics.all())
        .extracting(Diagnostic::rule, Diagnostic::severity)
        .containsExactly(tuple(RuleId.GB0301, Severity.ERROR), tuple(RuleId.GB0203, Severity.WARN));
  }
}
