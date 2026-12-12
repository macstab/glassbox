/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.rules;

import static org.assertj.core.api.Assertions.assertThat;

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
    Policy policy = Policy.builder().frameworkPackages(java.util.List.of("com.acme.fw.")).build();

    assertThat(policy.isFrameworkAnnotation("com.acme.fw.Marker")).isTrue();
    assertThat(policy.isFrameworkAnnotation("jakarta.persistence.Entity")).isFalse();
  }

  @Test
  void theConstructorWithoutRequiredAttributesDefaultsToNone() {
    Policy policy =
        new Policy(
            PatternList.EMPTY,
            PatternList.EMPTY,
            PatternList.EMPTY,
            AccessRules.UNRESTRICTED,
            java.util.Map.of(),
            Policy.DEFAULT_FRAMEWORK_PACKAGES,
            true,
            false,
            "acme.main",
            "1.0.0",
            java.util.List.of());

    assertThat(policy.requiredAttributes()).isEmpty();
    assertThat(policy.requires("value")).isFalse();
  }

  @Test
  void auditDataIsNotRequiredByDefault() {
    Policy defaults = Policy.defaults();
    Policy strict = Policy.builder().requiredAudit(java.util.List.of("risk")).build();

    assertThat(defaults.requiredAudit()).isEmpty();
    assertThat(defaults.requiresAudit("risk")).isFalse();
    assertThat(strict.requiresAudit("risk")).isTrue();
    assertThat(strict.requiresAudit("ticket")).isFalse();
  }

  @Test
  void theConstructorWithoutRequiredAuditDefaultsToNone() {
    Policy policy =
        new Policy(
            PatternList.EMPTY,
            PatternList.EMPTY,
            PatternList.EMPTY,
            AccessRules.UNRESTRICTED,
            java.util.Map.of(),
            Policy.DEFAULT_FRAMEWORK_PACKAGES,
            true,
            false,
            java.util.List.of("until"),
            "acme.main",
            "1.0.0",
            java.util.List.of());

    assertThat(policy.requiredAttributes()).containsExactly("until");
    assertThat(policy.requiredAudit()).isEmpty();
  }
}
