/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.rules;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;

import org.jspecify.annotations.Nullable;

/**
 * Collects diagnostics, applying the severities of a {@link Policy}. Rules set to {@link
 * Severity#NONE} are dropped.
 *
 * <p>A finding about an element gets the element's {@link SourceLocation} from the locator; an
 * element named in a message is located by the declaration locator, the locator unless given; a
 * collector created with {@link #at} gives all its findings one fixed location instead.
 */
public final class Diagnostics {

  private final Policy policy;
  private final List<Diagnostic> reported;
  private final Function<ElementInfo, Optional<SourceLocation>> locator;
  private final Function<ElementInfo, Optional<SourceLocation>> declarationLocator;
  private final @Nullable SourceLocation fixed;

  /**
   * Creates an empty collector that locates nothing.
   *
   * @param policy the policy that decides the severities
   */
  public Diagnostics(Policy policy) {
    this(policy, element -> Optional.empty());
  }

  /**
   * Creates an empty collector.
   *
   * @param policy the policy that decides the severities
   * @param locator finds the source location of an element; called only for reported findings
   */
  public Diagnostics(Policy policy, Function<ElementInfo, Optional<SourceLocation>> locator) {
    this(policy, locator, locator);
  }

  /**
   * Creates an empty collector.
   *
   * @param policy the policy that decides the severities
   * @param locator finds the source location of a finding about an element; called only for
   *     reported findings
   * @param declarationLocator finds the source location of an element named in a message
   */
  public Diagnostics(
      Policy policy,
      Function<ElementInfo, Optional<SourceLocation>> locator,
      Function<ElementInfo, Optional<SourceLocation>> declarationLocator) {
    this(policy, new ArrayList<>(), locator, declarationLocator, null);
  }

  private Diagnostics(
      Policy policy,
      List<Diagnostic> reported,
      Function<ElementInfo, Optional<SourceLocation>> locator,
      Function<ElementInfo, Optional<SourceLocation>> declarationLocator,
      @Nullable SourceLocation fixed) {
    this.policy = policy;
    this.reported = reported;
    this.locator = locator;
    this.declarationLocator = declarationLocator;
    this.fixed = fixed;
  }

  /**
   * Returns a collector that reports into this one, with every finding at the given location, for
   * findings about a declaration rather than an element, such as a {@code @GlassBoxFor}.
   *
   * @param location the location of all findings
   * @return the collector
   */
  public Diagnostics at(SourceLocation location) {
    return new Diagnostics(policy, reported, locator, declarationLocator, location);
  }

  /**
   * Finds the source location of an element, to name it in a message.
   *
   * @param element the element
   * @return the location, empty if the source is unknown
   */
  public Optional<SourceLocation> locate(ElementInfo element) {
    return declarationLocator.apply(element);
  }

  /**
   * Reports a finding with the severity configured for its rule.
   *
   * @param rule the rule
   * @param element the element the finding is about
   * @param message the explanation
   */
  public void report(RuleId rule, ElementInfo element, String message) {
    // Locating may parse a source file: never for a finding that is dropped.
    if (policy.severityOf(rule) != Severity.NONE) {
      add(
          rule,
          element.displayName(),
          message,
          fixed != null ? fixed : locator.apply(element).orElse(null));
    }
  }

  /**
   * Reports a finding with the severity configured for its rule.
   *
   * @param rule the rule
   * @param element the display name of the element
   * @param message the explanation
   */
  public void report(RuleId rule, String element, String message) {
    add(rule, element, message, fixed);
  }

  /**
   * Reports a finding with the severity configured for its rule, but at most {@code ceiling}: a
   * rule configured as an error is reported as {@code ceiling}, a rule switched off stays off. For
   * a finding that is milder than what the rule usually means.
   *
   * @param rule the rule
   * @param ceiling the highest severity the finding gets
   * @param element the display name of the element
   * @param message the explanation
   */
  public void reportAtMost(RuleId rule, Severity ceiling, String element, String message) {
    Severity configured = policy.severityOf(rule);
    if (configured != Severity.NONE) {
      add(rule, min(configured, ceiling), element, message, fixed);
    }
  }

  /**
   * Reports a finding with the severity configured for its rule, but at least {@code floor}: a rule
   * switched off is reported as {@code floor} anyway. For a finding that must never be silent, such
   * as a declaration that opens nothing.
   *
   * @param rule the rule
   * @param floor the lowest severity the finding gets
   * @param element the display name of the element
   * @param message the explanation
   */
  public void reportAtLeast(RuleId rule, Severity floor, String element, String message) {
    Severity configured = policy.severityOf(rule);
    add(rule, configured.compareTo(floor) < 0 ? floor : configured, element, message, fixed);
  }

  private static Severity min(Severity a, Severity b) {
    return a.compareTo(b) <= 0 ? a : b;
  }

  private void add(RuleId rule, String element, String message, @Nullable SourceLocation location) {
    Severity severity = policy.severityOf(rule);
    if (severity != Severity.NONE) {
      add(rule, severity, element, message, location);
    }
  }

  private void add(
      RuleId rule,
      Severity severity,
      String element,
      String message,
      @Nullable SourceLocation location) {
    reported.add(new Diagnostic(rule, severity, element, message, location));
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
