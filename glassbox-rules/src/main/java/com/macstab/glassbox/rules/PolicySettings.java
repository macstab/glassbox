/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.rules;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;

/**
 * The textual configuration of a build plugin, turned into a {@link Policy} with one shared set of
 * validation messages for Gradle and Maven.
 *
 * @param denyTargets denied type patterns
 * @param denyMemberNames denied member-name patterns
 * @param denyMemberTypes denied field-type patterns
 * @param testPackages allowed test packages
 * @param testClasses allowed test class names
 * @param denyTestPackages denied test packages
 * @param denyTestClasses denied test class names
 * @param frameworkPackages framework package prefixes
 * @param severities severity overrides by rule id, values {@code none|info|warn|error}
 * @param allowAccept whether conflicts may be accepted
 * @param closeExpired whether expired declarations stop opening
 * @param requiredAttributes attributes every declaration must carry, {@code until} ({@code value}
 *     is accepted but redundant: the reason is always required)
 * @param requiredAudit {@code @GlassBoxAudit} data every opened element must carry, {@code risk} or
 *     {@code ticket}
 * @param moduleName the module name
 * @param projectVersion the project version
 */
public record PolicySettings(
    List<String> denyTargets,
    List<String> denyMemberNames,
    List<String> denyMemberTypes,
    List<String> testPackages,
    List<String> testClasses,
    List<String> denyTestPackages,
    List<String> denyTestClasses,
    List<String> frameworkPackages,
    Map<String, String> severities,
    boolean allowAccept,
    boolean closeExpired,
    List<String> requiredAttributes,
    List<String> requiredAudit,
    String moduleName,
    String projectVersion) {

  /**
   * Creates settings, copying all collections.
   *
   * @param denyTargets denied type patterns
   * @param denyMemberNames denied member-name patterns
   * @param denyMemberTypes denied field-type patterns
   * @param testPackages allowed test packages
   * @param testClasses allowed test class names
   * @param denyTestPackages denied test packages
   * @param denyTestClasses denied test class names
   * @param frameworkPackages framework package prefixes
   * @param severities severity overrides
   * @param allowAccept whether conflicts may be accepted
   * @param closeExpired whether expired declarations stop opening
   * @param requiredAttributes attributes every declaration must carry
   * @param requiredAudit audit data every opened element must carry
   * @param moduleName the module name
   * @param projectVersion the project version
   */
  public PolicySettings {
    denyTargets = List.copyOf(denyTargets);
    denyMemberNames = List.copyOf(denyMemberNames);
    denyMemberTypes = List.copyOf(denyMemberTypes);
    testPackages = List.copyOf(testPackages);
    testClasses = List.copyOf(testClasses);
    denyTestPackages = List.copyOf(denyTestPackages);
    denyTestClasses = List.copyOf(denyTestClasses);
    frameworkPackages = List.copyOf(frameworkPackages);
    requiredAttributes = List.copyOf(requiredAttributes);
    requiredAudit = List.copyOf(requiredAudit);
    severities = Map.copyOf(new TreeMap<>(severities));
  }

  /**
   * Creates settings that require no audit data: binary compatibility for callers built before
   * {@link #requiredAudit()} existed.
   *
   * @param denyTargets denied type patterns
   * @param denyMemberNames denied member-name patterns
   * @param denyMemberTypes denied field-type patterns
   * @param testPackages allowed test packages
   * @param testClasses allowed test class names
   * @param denyTestPackages denied test packages
   * @param denyTestClasses denied test class names
   * @param frameworkPackages framework package prefixes
   * @param severities severity overrides
   * @param allowAccept whether conflicts may be accepted
   * @param closeExpired whether expired declarations stop opening
   * @param requiredAttributes attributes every declaration must carry
   * @param moduleName the module name
   * @param projectVersion the project version
   */
  public PolicySettings(
      List<String> denyTargets,
      List<String> denyMemberNames,
      List<String> denyMemberTypes,
      List<String> testPackages,
      List<String> testClasses,
      List<String> denyTestPackages,
      List<String> denyTestClasses,
      List<String> frameworkPackages,
      Map<String, String> severities,
      boolean allowAccept,
      boolean closeExpired,
      List<String> requiredAttributes,
      String moduleName,
      String projectVersion) {
    this(
        denyTargets,
        denyMemberNames,
        denyMemberTypes,
        testPackages,
        testClasses,
        denyTestPackages,
        denyTestClasses,
        frameworkPackages,
        severities,
        allowAccept,
        closeExpired,
        requiredAttributes,
        List.of(),
        moduleName,
        projectVersion);
  }

  /**
   * Creates settings with no required attributes: binary compatibility for callers built before
   * {@link #requiredAttributes()} existed.
   *
   * @param denyTargets denied type patterns
   * @param denyMemberNames denied member-name patterns
   * @param denyMemberTypes denied field-type patterns
   * @param testPackages allowed test packages
   * @param testClasses allowed test class names
   * @param denyTestPackages denied test packages
   * @param denyTestClasses denied test class names
   * @param frameworkPackages framework package prefixes
   * @param severities severity overrides
   * @param allowAccept whether conflicts may be accepted
   * @param closeExpired whether expired declarations stop opening
   * @param moduleName the module name
   * @param projectVersion the project version
   */
  public PolicySettings(
      List<String> denyTargets,
      List<String> denyMemberNames,
      List<String> denyMemberTypes,
      List<String> testPackages,
      List<String> testClasses,
      List<String> denyTestPackages,
      List<String> denyTestClasses,
      List<String> frameworkPackages,
      Map<String, String> severities,
      boolean allowAccept,
      boolean closeExpired,
      String moduleName,
      String projectVersion) {
    this(
        denyTargets,
        denyMemberNames,
        denyMemberTypes,
        testPackages,
        testClasses,
        denyTestPackages,
        denyTestClasses,
        frameworkPackages,
        severities,
        allowAccept,
        closeExpired,
        List.of(),
        List.of(),
        moduleName,
        projectVersion);
  }

  /**
   * Validates the settings and builds the policy.
   *
   * @return the policy
   * @throws IllegalArgumentException with one line per problem if anything is invalid
   */
  public Policy toPolicy() {
    List<String> problems = new ArrayList<>();
    Policy.Builder builder =
        Policy.builder()
            .denyTargets(patterns("targets.deny", denyTargets, problems))
            .denyMemberNames(patterns("members.deny", denyMemberNames, problems))
            .denyMemberTypes(patterns("members.denyTypes", denyMemberTypes, problems))
            .access(
                new AccessRules(
                    patterns("access.testPackages", testPackages, problems),
                    patterns("access.testClasses", testClasses, problems),
                    patterns("access.denyTestPackages", denyTestPackages, problems),
                    patterns("access.denyTestClasses", denyTestClasses, problems)))
            .frameworkPackages(frameworkPackages)
            .allowAccept(allowAccept)
            .closeExpired(closeExpired)
            .requiredAttributes(requiredAttributes)
            .requiredAudit(requiredAudit)
            .moduleName(moduleName)
            .projectVersion(projectVersion);
    for (String attribute : requiredAttributes) {
      if (!Policy.REQUIRABLE_ATTRIBUTES.contains(attribute)) {
        problems.add(
            "requiredAttributes: unknown attribute \"" + attribute + "\"; use value or until");
      }
    }
    for (String item : requiredAudit) {
      if (!Policy.REQUIRABLE_AUDIT.contains(item)) {
        problems.add("requiredAudit: unknown item \"" + item + "\"; use risk or ticket");
      }
    }
    for (Map.Entry<String, String> entry : new TreeMap<>(severities).entrySet()) {
      Optional<RuleId> rule = parse(RuleId.class, entry.getKey());
      Optional<Severity> severity = parse(Severity.class, entry.getValue());
      if (rule.isEmpty()) {
        problems.add("unknown rule id \"" + entry.getKey() + "\" in severities");
      } else if (severity.isEmpty()) {
        problems.add(
            "unknown severity \""
                + entry.getValue()
                + "\" for "
                + entry.getKey()
                + "; use none, info, warn or error");
      } else if (rule.get() == RuleId.GB0601 && severity.get() != Severity.ERROR) {
        // A severity would silence leaks without a trace; failOnLeak = false logs GB0602.
        problems.add(
            "GB0601 cannot be set to "
                + entry.getValue()
                + "; a leak always fails the build unless failOnLeak = false");
      } else {
        builder.severity(rule.get(), severity.get());
      }
    }
    if (!problems.isEmpty()) {
      throw new IllegalArgumentException(
          "Invalid glassbox configuration:\n  - " + String.join("\n  - ", problems));
    }
    return builder.build();
  }

  private static PatternList patterns(
      String property, List<String> templates, List<String> problems) {
    List<NamePattern> patterns = new ArrayList<>();
    for (String template : templates) {
      Optional<String> error = NamePattern.validate(template);
      if (error.isPresent()) {
        problems.add(
            property + ": \"" + template + "\" is not a valid regular expression: " + error.get());
      } else {
        patterns.add(NamePattern.of(template));
      }
    }
    return new PatternList(patterns);
  }

  private static <E extends Enum<E>> Optional<E> parse(Class<E> type, String value) {
    try {
      return Optional.of(Enum.valueOf(type, value.trim().toUpperCase(Locale.ROOT)));
    } catch (IllegalArgumentException e) {
      return Optional.empty();
    }
  }
}
