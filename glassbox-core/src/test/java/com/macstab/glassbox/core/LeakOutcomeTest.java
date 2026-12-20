/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.core;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.Test;

import com.macstab.glassbox.rules.Diagnostic;
import com.macstab.glassbox.rules.RuleId;
import com.macstab.glassbox.rules.Severity;

class LeakOutcomeTest {

  private static Diagnostic finding(RuleId rule, Severity severity) {
    return new Diagnostic(rule, severity, "shop.jar!/com/acme/Foo.class", "a finding");
  }

  @Test
  void noFindingsSayNothingAndFailNothing() {
    LeakOutcome outcome = LeakOutcome.of(List.of(), true);

    assertThat(outcome.messages()).isEmpty();
    assertThat(outcome.fails()).isFalse();
  }

  @Test
  void aLeakFailsOnlyWhileFailOnLeakIsSet() {
    List<Diagnostic> findings = List.of(finding(RuleId.GB0601, Severity.ERROR));

    assertThat(LeakOutcome.of(findings, true).fails()).isTrue();
    LeakOutcome off = LeakOutcome.of(findings, false);
    assertThat(off.fails()).isFalse();
    assertThat(off.messages()).singleElement().asString().contains("GB0601");
  }

  @Test
  void anArtifactNotCheckedHasItsOwnHeaderAndIsNoLeak() {
    LeakOutcome outcome = LeakOutcome.of(List.of(finding(RuleId.GB0603, Severity.WARN)), true);

    assertThat(outcome.fails()).isFalse();
    assertThat(outcome.messages())
        .singleElement()
        .asString()
        .startsWith("GlassBox: artifacts not checked:")
        .contains("GB0603");
  }

  @Test
  void anotherVersionOfAClassIsAWarningUnderItsOwnHeaderUnlessSetToError() {
    LeakOutcome warned = LeakOutcome.of(List.of(finding(RuleId.GB0604, Severity.WARN)), true);

    assertThat(warned.fails()).isFalse();
    assertThat(warned.messages())
        .singleElement()
        .asString()
        .startsWith("GlassBox: the archive packs another version of a class than the tests use:")
        .contains("GB0604");
    List<Diagnostic> error = List.of(finding(RuleId.GB0604, Severity.ERROR));
    assertThat(LeakOutcome.of(error, true).fails()).isTrue();
    assertThat(LeakOutcome.of(error, false).fails()).isFalse();
  }

  @Test
  void anArtifactNotCheckedAsAnErrorFailsOnlyWhileFailOnLeakIsSet() {
    List<Diagnostic> findings = List.of(finding(RuleId.GB0603, Severity.ERROR));

    assertThat(LeakOutcome.of(findings, true).fails()).isTrue();
    assertThat(LeakOutcome.of(findings, false).fails()).isFalse();
  }

  @Test
  void theTestApiInTheMainCodeFailsWhateverFailOnLeakSays() {
    List<Diagnostic> findings = List.of(finding(RuleId.GB0212, Severity.ERROR));

    for (boolean failOnLeak : List.of(true, false)) {
      LeakOutcome outcome = LeakOutcome.of(findings, failOnLeak);

      assertThat(outcome.fails()).isTrue();
      assertThat(outcome.messages())
          .singleElement()
          .asString()
          .startsWith("GlassBox: GlassBox's test API or engine is in the main code:")
          .contains("GB0212")
          .doesNotContain("leaked");
    }
  }

  @Test
  void aTestApiFindingAllowedAsAWarningDoesNotFail() {
    LeakOutcome outcome = LeakOutcome.of(List.of(finding(RuleId.GB0212, Severity.WARN)), true);

    assertThat(outcome.fails()).isFalse();
    assertThat(outcome.messages()).hasSize(1);
  }

  @Test
  void aLeakAndATestApiFindingAreBothReportedUnderTheirOwnHeaders() {
    LeakOutcome outcome =
        LeakOutcome.of(
            List.of(
                finding(RuleId.GB0212, Severity.ERROR),
                finding(RuleId.GB0601, Severity.ERROR),
                finding(RuleId.GB0603, Severity.WARN)),
            false);

    assertThat(outcome.fails()).isTrue();
    assertThat(outcome.messages()).hasSize(3);
    assertThat(outcome.messages().get(0)).contains("GB0601");
    assertThat(outcome.messages().get(1)).startsWith("GlassBox: artifacts not checked:");
    assertThat(outcome.messages().get(2)).contains("GB0212");
  }
}
