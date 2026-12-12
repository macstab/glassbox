/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.rules;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * The project-wide GlassBox configuration that rules are evaluated against.
 *
 * <p>Build plugins create it from their configuration and pass it to the transformer and, as a JSON
 * file, to the javac plugin.
 *
 * @param denyTargets patterns on source names of types that must never be opened
 * @param denyMemberNames patterns on member names that must never be opened
 * @param denyMemberTypes patterns on field types that must never be opened, for example {@code
 *     char\[\]}
 * @param access global access rules for test classes
 * @param severities severity overrides per rule
 * @param frameworkPackages package prefixes whose annotations cause a framework conflict
 * @param allowAccept whether declarations may accept conflicts
 * @param closeExpired whether expired declarations stop opening instead of only being reported
 * @param requiredAttributes attributes every {@code @GlassBox} must carry non-blank, out of {@link
 *     #REQUIRABLE_ATTRIBUTES}; the reason ({@code value}, or {@code reason} of
 *     {@code @GlassBoxFor}) is always required, so listing {@code value} is redundant but accepted
 * @param requiredAudit the {@code @GlassBoxAudit} data every {@code @GlassBox} element must carry,
 *     out of {@link #REQUIRABLE_AUDIT}: {@code risk} (rated above {@code UNRATED}) and {@code
 *     ticket} (non-blank); empty keeps the audit optional
 * @param moduleName value of the {@code {module}} placeholder
 * @param projectVersion the project version used for expiry checks, empty if unknown
 * @param testSourceRoots the build's test source directories with {@code /}, relative to the
 *     project directory in {@code policy.json} and absolute once read by {@link PolicyFiles}; empty
 *     if the build did not name them (see {@link TestSources})
 */
public record Policy(
    PatternList denyTargets,
    PatternList denyMemberNames,
    PatternList denyMemberTypes,
    AccessRules access,
    Map<RuleId, Severity> severities,
    List<String> frameworkPackages,
    boolean allowAccept,
    boolean closeExpired,
    List<String> requiredAttributes,
    List<String> requiredAudit,
    String moduleName,
    String projectVersion,
    List<String> testSourceRoots) {

  /**
   * The attributes a policy can name: the expiry version, and the reason, which is required anyway.
   */
  public static final List<String> REQUIRABLE_ATTRIBUTES = List.of("value", "until");

  /** The audit data a policy can require of every opened element. */
  public static final List<String> REQUIRABLE_AUDIT = List.of("risk", "ticket");

  /** Package prefixes of frameworks that treat public members differently from private ones. */
  public static final List<String> DEFAULT_FRAMEWORK_PACKAGES =
      List.of(
          "org.springframework.",
          "jakarta.persistence.",
          "javax.persistence.",
          "jakarta.transaction.",
          "javax.transaction.",
          "jakarta.ejb.",
          "jakarta.json.bind.",
          "com.fasterxml.jackson.",
          "tools.jackson.",
          "io.micronaut.",
          "io.quarkus.",
          "jakarta.enterprise.",
          "jakarta.inject.",
          "javax.inject.");

  /**
   * Creates a policy, copying all collections.
   *
   * @param denyTargets denied types
   * @param denyMemberNames denied member names
   * @param denyMemberTypes denied field types
   * @param access global access rules
   * @param severities severity overrides
   * @param frameworkPackages framework package prefixes
   * @param allowAccept whether conflicts may be accepted
   * @param closeExpired whether expired declarations stop opening
   * @param requiredAttributes the attributes every declaration must carry
   * @param requiredAudit the audit data every declaration must carry
   * @param moduleName the module name
   * @param projectVersion the project version
   * @param testSourceRoots the build's test source directories
   */
  public Policy {
    Objects.requireNonNull(denyTargets, "denyTargets");
    Objects.requireNonNull(denyMemberNames, "denyMemberNames");
    Objects.requireNonNull(denyMemberTypes, "denyMemberTypes");
    Objects.requireNonNull(access, "access");
    severities = severities.isEmpty() ? Map.of() : Map.copyOf(new EnumMap<>(severities));
    frameworkPackages = List.copyOf(frameworkPackages);
    requiredAttributes = List.copyOf(requiredAttributes);
    requiredAudit = List.copyOf(requiredAudit);
    Objects.requireNonNull(moduleName, "moduleName");
    Objects.requireNonNull(projectVersion, "projectVersion");
    testSourceRoots = List.copyOf(testSourceRoots);
  }

  /**
   * Creates a policy that requires no audit data: binary compatibility for callers built before
   * {@link #requiredAudit()} existed.
   *
   * @param denyTargets denied types
   * @param denyMemberNames denied member names
   * @param denyMemberTypes denied field types
   * @param access global access rules
   * @param severities severity overrides
   * @param frameworkPackages framework package prefixes
   * @param allowAccept whether conflicts may be accepted
   * @param closeExpired whether expired declarations stop opening
   * @param requiredAttributes the attributes every declaration must carry
   * @param moduleName the module name
   * @param projectVersion the project version
   * @param testSourceRoots the build's test source directories
   */
  public Policy(
      PatternList denyTargets,
      PatternList denyMemberNames,
      PatternList denyMemberTypes,
      AccessRules access,
      Map<RuleId, Severity> severities,
      List<String> frameworkPackages,
      boolean allowAccept,
      boolean closeExpired,
      List<String> requiredAttributes,
      String moduleName,
      String projectVersion,
      List<String> testSourceRoots) {
    this(
        denyTargets,
        denyMemberNames,
        denyMemberTypes,
        access,
        severities,
        frameworkPackages,
        allowAccept,
        closeExpired,
        requiredAttributes,
        List.of(),
        moduleName,
        projectVersion,
        testSourceRoots);
  }

  /**
   * Creates a policy with no required attributes: binary compatibility for callers built before
   * {@link #requiredAttributes()} existed.
   *
   * @param denyTargets denied types
   * @param denyMemberNames denied member names
   * @param denyMemberTypes denied field types
   * @param access global access rules
   * @param severities severity overrides
   * @param frameworkPackages framework package prefixes
   * @param allowAccept whether conflicts may be accepted
   * @param closeExpired whether expired declarations stop opening
   * @param moduleName the module name
   * @param projectVersion the project version
   * @param testSourceRoots the build's test source directories
   */
  public Policy(
      PatternList denyTargets,
      PatternList denyMemberNames,
      PatternList denyMemberTypes,
      AccessRules access,
      Map<RuleId, Severity> severities,
      List<String> frameworkPackages,
      boolean allowAccept,
      boolean closeExpired,
      String moduleName,
      String projectVersion,
      List<String> testSourceRoots) {
    this(
        denyTargets,
        denyMemberNames,
        denyMemberTypes,
        access,
        severities,
        frameworkPackages,
        allowAccept,
        closeExpired,
        List.of(),
        List.of(),
        moduleName,
        projectVersion,
        testSourceRoots);
  }

  /**
   * Returns the policy used without any configuration.
   *
   * @return the default policy
   */
  public static Policy defaults() {
    return builder().build();
  }

  /**
   * Starts a builder with default values.
   *
   * @return a new builder
   */
  public static Builder builder() {
    return new Builder();
  }

  /**
   * Returns this policy with other test source roots, the one setting the build itself knows rather
   * than its configuration.
   *
   * @param roots test source directories, relative to the project directory or absolute
   * @return the policy
   */
  public Policy withTestSourceRoots(List<String> roots) {
    return new Policy(
        denyTargets,
        denyMemberNames,
        denyMemberTypes,
        access,
        severities,
        frameworkPackages,
        allowAccept,
        closeExpired,
        requiredAttributes,
        requiredAudit,
        moduleName,
        projectVersion,
        roots.stream().map(TestSources::normalize).toList());
  }

  /**
   * Tells whether the policy lists an attribute as required. The reason is required whether or not
   * {@code value} is listed.
   *
   * @param attribute an attribute of {@code @GlassBox}, for example {@code until}
   * @return {@code true} if listed in {@link #requiredAttributes()}
   */
  public boolean requires(String attribute) {
    return requiredAttributes.contains(attribute);
  }

  /**
   * Tells whether the policy requires an item of the {@code @GlassBoxAudit} data.
   *
   * @param item {@code risk} or {@code ticket}
   * @return {@code true} if listed in {@link #requiredAudit()}
   */
  public boolean requiresAudit(String item) {
    return requiredAudit.contains(item);
  }

  /**
   * Returns the effective severity of a rule.
   *
   * @param rule the rule
   * @return the configured severity, or the rule's default
   */
  public Severity severityOf(RuleId rule) {
    return severities.getOrDefault(rule, rule.defaultSeverity());
  }

  /**
   * Tells whether an annotation type belongs to a known framework.
   *
   * @param annotationType the binary name of the annotation type
   * @return {@code true} if it starts with one of the framework prefixes
   */
  public boolean isFrameworkAnnotation(String annotationType) {
    for (String prefix : frameworkPackages) {
      if (annotationType.startsWith(prefix)) {
        return true;
      }
    }
    return false;
  }

  /** Builder for {@link Policy}. */
  public static final class Builder {
    private PatternList denyTargets = PatternList.EMPTY;
    private PatternList denyMemberNames = PatternList.EMPTY;
    private PatternList denyMemberTypes = PatternList.EMPTY;
    private AccessRules access = AccessRules.UNRESTRICTED;
    private final Map<RuleId, Severity> severities = new EnumMap<>(RuleId.class);
    private List<String> frameworkPackages = DEFAULT_FRAMEWORK_PACKAGES;
    private boolean allowAccept = true;
    private boolean closeExpired;
    private List<String> requiredAttributes = List.of();
    private List<String> requiredAudit = List.of();
    private String moduleName = "";
    private String projectVersion = "";
    private List<String> testSourceRoots = List.of();

    private Builder() {}

    /**
     * Sets the build's test source directories: the single source of truth for which code is test
     * code (see {@link TestSources}).
     *
     * @param roots absolute directories
     * @return this builder
     */
    public Builder testSourceRoots(List<String> roots) {
      this.testSourceRoots = roots.stream().map(TestSources::normalize).toList();
      return this;
    }

    /**
     * Sets the denied types.
     *
     * @param patterns patterns on type source names
     * @return this builder
     */
    public Builder denyTargets(PatternList patterns) {
      this.denyTargets = patterns;
      return this;
    }

    /**
     * Sets the denied member names.
     *
     * @param patterns patterns on member names
     * @return this builder
     */
    public Builder denyMemberNames(PatternList patterns) {
      this.denyMemberNames = patterns;
      return this;
    }

    /**
     * Sets the denied field types.
     *
     * @param patterns patterns on Java field types
     * @return this builder
     */
    public Builder denyMemberTypes(PatternList patterns) {
      this.denyMemberTypes = patterns;
      return this;
    }

    /**
     * Sets the global access rules.
     *
     * @param rules the rules
     * @return this builder
     */
    public Builder access(AccessRules rules) {
      this.access = rules;
      return this;
    }

    /**
     * Overrides the severity of a rule.
     *
     * @param rule the rule
     * @param severity the severity
     * @return this builder
     */
    public Builder severity(RuleId rule, Severity severity) {
      severities.put(rule, severity);
      return this;
    }

    /**
     * Replaces the framework package prefixes.
     *
     * @param prefixes package prefixes ending with a dot
     * @return this builder
     */
    public Builder frameworkPackages(List<String> prefixes) {
      this.frameworkPackages = List.copyOf(prefixes);
      return this;
    }

    /**
     * Sets whether conflicts may be accepted.
     *
     * @param allow {@code true} to allow {@code accept}
     * @return this builder
     */
    public Builder allowAccept(boolean allow) {
      this.allowAccept = allow;
      return this;
    }

    /**
     * Sets whether expired declarations stop opening.
     *
     * @param close {@code true} to stop opening expired elements
     * @return this builder
     */
    public Builder closeExpired(boolean close) {
      this.closeExpired = close;
      return this;
    }

    /**
     * Sets the attributes every declaration must carry non-blank.
     *
     * @param attributes names out of {@link Policy#REQUIRABLE_ATTRIBUTES}
     * @return this builder
     */
    public Builder requiredAttributes(List<String> attributes) {
      this.requiredAttributes = List.copyOf(attributes);
      return this;
    }

    /**
     * Sets the audit data every opened element must carry.
     *
     * @param items names out of {@link Policy#REQUIRABLE_AUDIT}
     * @return this builder
     */
    public Builder requiredAudit(List<String> items) {
      this.requiredAudit = List.copyOf(items);
      return this;
    }

    /**
     * Sets the module name.
     *
     * @param name the Gradle project or Maven artifact name
     * @return this builder
     */
    public Builder moduleName(String name) {
      this.moduleName = name;
      return this;
    }

    /**
     * Sets the project version.
     *
     * @param version the project version, empty if unknown
     * @return this builder
     */
    public Builder projectVersion(String version) {
      this.projectVersion = version;
      return this;
    }

    /**
     * Builds the policy.
     *
     * @return the policy
     */
    public Policy build() {
      return new Policy(
          denyTargets,
          denyMemberNames,
          denyMemberTypes,
          access,
          severities,
          frameworkPackages,
          allowAccept,
          closeExpired,
          requiredAttributes,
          requiredAudit,
          moduleName,
          projectVersion,
          testSourceRoots);
    }
  }
}
