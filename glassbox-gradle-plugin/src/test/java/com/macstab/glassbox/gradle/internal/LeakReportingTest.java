/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.gradle.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;

import org.gradle.api.GradleException;
import org.gradle.api.logging.Logger;
import org.gradle.api.logging.Logging;
import org.junit.jupiter.api.Test;

import com.macstab.glassbox.rules.Diagnostic;
import com.macstab.glassbox.rules.RuleId;
import com.macstab.glassbox.rules.Severity;

class LeakReportingTest {

  private final Logger logger = Logging.getLogger(LeakReportingTest.class);

  private static Diagnostic finding(RuleId rule, Severity severity) {
    return new Diagnostic(rule, severity, "shop.jar!/com/acme/Foo.class", "a finding");
  }

  @Test
  void noFindingsNeitherFailNorWarn() {
    assertThatCode(() -> LeakReporting.reportOrFail(logger, true, List.of()))
        .doesNotThrowAnyException();
  }

  @Test
  void anErrorFailsTheBuildWhenFailOnLeakIsSet() {
    List<Diagnostic> leaks = List.of(finding(RuleId.GB0601, Severity.ERROR));

    assertThatThrownBy(() -> LeakReporting.reportOrFail(logger, true, leaks))
        .isInstanceOf(GradleException.class)
        .hasMessageContaining("GB0601");
  }

  @Test
  void anErrorOnlyWarnsWhenFailOnLeakIsOff() {
    List<Diagnostic> leaks = List.of(finding(RuleId.GB0601, Severity.ERROR));

    assertThatCode(() -> LeakReporting.reportOrFail(logger, false, leaks))
        .doesNotThrowAnyException();
  }

  @Test
  void theEngineInTheMainCodeFailsTheBuildEvenWithFailOnLeakOff() {
    List<Diagnostic> findings = List.of(finding(RuleId.GB0212, Severity.ERROR));

    assertThatThrownBy(() -> LeakReporting.reportOrFail(logger, false, findings))
        .isInstanceOf(GradleException.class)
        .hasMessageContaining("test API or engine is in the main code")
        .hasMessageContaining("GB0212");
  }

  @Test
  void anArtifactThatWasNotCheckedIsNamedAndIsNotALeak() {
    List<Diagnostic> leaks = List.of(finding(RuleId.GB0603, Severity.WARN));

    assertThatCode(() -> LeakReporting.reportOrFail(logger, true, leaks))
        .doesNotThrowAnyException();
    assertThat(leaks).hasSize(1);
  }

  @Test
  void theNotCheckedFindingOfAnArchiveItselfCanBeDroppedButNotOfAnEntryOrALeak() {
    Diagnostic tar = new Diagnostic(RuleId.GB0603, Severity.WARN, "app.tar", "not checked");
    Diagnostic other = new Diagnostic(RuleId.GB0603, Severity.WARN, "other.tar", "not checked");
    Diagnostic nested =
        new Diagnostic(RuleId.GB0603, Severity.WARN, "app.zip!/lib/x.tar", "not checked");
    Diagnostic leak = new Diagnostic(RuleId.GB0601, Severity.ERROR, "app.tar", "leaked");

    assertThat(
            LeakReporting.withoutNotChecked(List.of(tar, other, nested, leak), List.of("app.tar")))
        .containsExactly(other, nested, leak);
  }

  @Test
  void aNotCheckedFindingIsOnlyReportedForAnArchiveOfTheList() {
    Diagnostic tar = new Diagnostic(RuleId.GB0603, Severity.WARN, "app.tar", "not checked");
    Diagnostic leak = new Diagnostic(RuleId.GB0601, Severity.ERROR, "app.tar", "leaked");
    Diagnostic other = new Diagnostic(RuleId.GB0603, Severity.WARN, "other.tar", "not checked");

    assertThat(LeakReporting.hasNotChecked(List.of(tar, leak), List.of("app.tar"))).isTrue();
    assertThat(LeakReporting.hasNotChecked(List.of(leak, other), List.of("app.tar"))).isFalse();
    assertThat(LeakReporting.hasNotChecked(List.of(), List.of("app.tar"))).isFalse();
  }
}
