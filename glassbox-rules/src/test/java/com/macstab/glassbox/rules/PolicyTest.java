/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.rules;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.Test;

class PolicyTest {

  @Test
  void severityOfFallsBackToTheRuleDefault() {
    Policy defaults = Policy.defaults();

    assertThat(defaults.severityOf(RuleId.GB0106)).isEqualTo(RuleId.GB0106.defaultSeverity());

    Policy overridden = Policy.builder().severity(RuleId.GB0106, Severity.WARN).build();
    assertThat(overridden.severityOf(RuleId.GB0106)).isEqualTo(Severity.WARN);
  }

  @Test
  void recognizesFrameworkAnnotationsByPackagePrefix() {
    Policy policy = Policy.defaults();

    assertThat(policy.isFrameworkAnnotation("jakarta.persistence.Entity")).isTrue();
    assertThat(policy.isFrameworkAnnotation("com.acme.Marker")).isFalse();
  }

  @Test
  void customFrameworkPackagesReplaceTheDefaults() {
    Policy policy = Policy.builder().frameworkPackages(List.of("com.acme.fw.")).build();

    assertThat(policy.isFrameworkAnnotation("com.acme.fw.Marker")).isTrue();
    assertThat(policy.isFrameworkAnnotation("jakarta.persistence.Entity")).isFalse();
  }

  @Test
  void auditDataIsNotRequiredByDefault() {
    Policy defaults = Policy.defaults();
    Policy strict = Policy.builder().requiredAudit(List.of("risk")).build();

    assertThat(defaults.requiredAudit()).isEmpty();
    assertThat(defaults.requiresAudit("risk")).isFalse();
    assertThat(strict.requiresAudit("risk")).isTrue();
    assertThat(strict.requiresAudit("ticket")).isFalse();
  }

  @Test
  void allowingTheTestApiInMainSoftensGb0212ToAWarningAndKeepsNone() {
    assertThat(Policy.defaults().withTestApiInMainAllowed().severityOf(RuleId.GB0212))
        .isEqualTo(Severity.WARN);
    assertThat(
            Policy.builder()
                .severity(RuleId.GB0212, Severity.INFO)
                .build()
                .withTestApiInMainAllowed()
                .severityOf(RuleId.GB0212))
        .isEqualTo(Severity.WARN);
    assertThat(
            Policy.builder()
                .severity(RuleId.GB0212, Severity.NONE)
                .build()
                .withTestApiInMainAllowed()
                .severityOf(RuleId.GB0212))
        .isEqualTo(Severity.NONE);
  }

  @Test
  void allowingTheTestApiInMainChangesNothingElse() {
    Policy policy = Policy.builder().severity(RuleId.GB0301, Severity.INFO).build();

    assertThat(policy.withTestApiInMainAllowed().severityOf(RuleId.GB0301))
        .isEqualTo(Severity.INFO);
  }
}
