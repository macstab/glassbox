/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.rules;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

/** Turns the textual settings of a build plugin into a validated {@link Policy}. */
class PolicySettingsTest {

  @Test
  void buildsAPolicyFromValidSettings() {
    PolicySettings settings =
        new PolicySettings(
            List.of("com\\.acme\\.internal\\..*"),
            List.of("password"),
            List.of("char\\[\\]"),
            List.of("com\\.acme\\..*"),
            List.of("{class}Test"),
            List.of(),
            List.of(),
            List.of("org.other."),
            Map.of("GB0102", "error"),
            true,
            true,
            List.of("value", "until"),
            "acme.main",
            "2.0.0");

    Policy policy = settings.toPolicy();

    assertThat(policy.denyTargets().templates()).containsExactly("com\\.acme\\.internal\\..*");
    assertThat(policy.denyMemberNames().templates()).containsExactly("password");
    assertThat(policy.denyMemberTypes().templates()).containsExactly("char\\[\\]");
    assertThat(policy.access().testPackages().templates()).containsExactly("com\\.acme\\..*");
    assertThat(policy.access().testClasses().templates()).containsExactly("{class}Test");
    assertThat(policy.frameworkPackages()).containsExactly("org.other.");
    assertThat(policy.allowAccept()).isTrue();
    assertThat(policy.closeExpired()).isTrue();
    assertThat(policy.requiredAttributes()).containsExactly("value", "until");
    assertThat(policy.moduleName()).isEqualTo("acme.main");
    assertThat(policy.projectVersion()).isEqualTo("2.0.0");
    assertThat(policy.severityOf(RuleId.GB0102)).isEqualTo(Severity.ERROR);
  }

  @Test
  void acceptsSeveritiesCaseInsensitively() {
    PolicySettings settings = empty(Map.of("gb0301", "WARN"));

    Policy policy = settings.toPolicy();

    assertThat(policy.severityOf(RuleId.GB0301)).isEqualTo(Severity.WARN);
  }

  @Test
  void collectsEveryProblemInOneException() {
    PolicySettings settings =
        new PolicySettings(
            List.of("(broken"),
            List.of(),
            List.of(),
            List.of(),
            List.of(),
            List.of(),
            List.of(),
            List.of(),
            Map.of("GB9999", "error", "GB0301", "loud"),
            false,
            false,
            List.of("value", "risk"),
            "",
            "");

    assertThatThrownBy(settings::toPolicy)
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("targets.deny")
        .hasMessageContaining("unknown rule id \"GB9999\"")
        .hasMessageContaining("unknown severity \"loud\" for GB0301")
        .hasMessageContaining("requiredAttributes: unknown attribute \"risk\"; use value or until");
  }

  @Test
  void theLeakCheckCannotBeWeakenedThroughASeverity() {
    // Only failOnLeak = false turns the leak check off, and it says so on every build (GB0602).
    for (String severity : List.of("none", "info", "warn")) {
      assertThatThrownBy(empty(Map.of("GB0601", severity))::toPolicy)
          .isInstanceOf(IllegalArgumentException.class)
          .hasMessageContaining("GB0601 cannot be set to " + severity)
          .hasMessageContaining("failOnLeak");
    }
    assertThat(empty(Map.of("GB0601", "error")).toPolicy().severityOf(RuleId.GB0601))
        .isEqualTo(Severity.ERROR);
  }

  @Test
  void requiredAuditNamesAreValidatedAndPassedOn() {
    PolicySettings valid =
        new PolicySettings(
            List.of(),
            List.of(),
            List.of(),
            List.of(),
            List.of(),
            List.of(),
            List.of(),
            List.of(),
            Map.of(),
            false,
            false,
            List.of(),
            List.of("risk", "ticket"),
            "",
            "");
    PolicySettings invalid =
        new PolicySettings(
            List.of(),
            List.of(),
            List.of(),
            List.of(),
            List.of(),
            List.of(),
            List.of(),
            List.of(),
            Map.of(),
            false,
            false,
            List.of(),
            List.of("owner"),
            "",
            "");

    assertThat(valid.toPolicy().requiredAudit()).containsExactly("risk", "ticket");
    assertThatThrownBy(invalid::toPolicy)
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("requiredAudit: unknown item \"owner\"; use risk or ticket");
  }

  @Test
  void theConstructorWithoutRequiredAuditDefaultsToNone() {
    PolicySettings settings =
        new PolicySettings(
            List.of(),
            List.of(),
            List.of(),
            List.of(),
            List.of(),
            List.of(),
            List.of(),
            List.of(),
            Map.of(),
            false,
            false,
            List.of("until"),
            "",
            "");

    assertThat(settings.requiredAudit()).isEmpty();
    assertThat(settings.toPolicy().requiredAudit()).isEmpty();
  }

  @Test
  void theConstructorWithoutRequiredAttributesDefaultsToNone() {
    PolicySettings settings =
        new PolicySettings(
            List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(),
            Map.of(), false, false, "", "");

    assertThat(settings.requiredAttributes()).isEmpty();
    assertThat(settings.toPolicy().requiredAttributes()).isEmpty();
  }

  private static PolicySettings empty(Map<String, String> severities) {
    return new PolicySettings(
        List.of(),
        List.of(),
        List.of(),
        List.of(),
        List.of(),
        List.of(),
        List.of(),
        List.of(),
        severities,
        false,
        false,
        List.of(),
        "",
        "");
  }
}
