/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.rules;

import java.util.ArrayList;
import java.util.List;

/**
 * Collects diagnostics, applying the severities of a {@link Policy}. Rules set to {@link
 * Severity#NONE} are dropped.
 */
public final class Diagnostics {

  private final Policy policy;
  private final List<Diagnostic> reported = new ArrayList<>();

  /**
   * Creates an empty collector.
   *
   * @param policy the policy that decides the severities
   */
  public Diagnostics(Policy policy) {
    this.policy = policy;
  }

  /**
   * Reports a finding with the severity configured for its rule.
   *
   * @param rule the rule
   * @param element the element the finding is about
   * @param message the explanation
   */
  public void report(RuleId rule, ElementInfo element, String message) {
    report(rule, element.displayName(), message);
  }

  /**
   * Reports a finding with the severity configured for its rule.
   *
   * @param rule the rule
   * @param element the display name of the element
   * @param message the explanation
   */
  public void report(RuleId rule, String element, String message) {
    Severity severity = policy.severityOf(rule);
    if (severity != Severity.NONE) {
      reported.add(new Diagnostic(rule, severity, element, message));
    }
  }

  /**
   * Returns all reported diagnostics in reporting order.
   *
   * @return the diagnostics
   */
  public List<Diagnostic> all() {
    return List.copyOf(reported);
  }

  /**
   * Tells whether an error was reported.
   *
   * @return {@code true} if any diagnostic has severity {@link Severity#ERROR}
   */
  public boolean hasErrors() {
    return reported.stream().anyMatch(d -> d.severity() == Severity.ERROR);
  }

  /**
   * Returns the policy of this collector.
   *
   * @return the policy
   */
  public Policy policy() {
    return policy;
  }
}
