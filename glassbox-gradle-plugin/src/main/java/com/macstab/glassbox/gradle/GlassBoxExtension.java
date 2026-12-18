/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.gradle;

import java.util.Arrays;

import org.gradle.api.Action;
import org.gradle.api.provider.ListProperty;
import org.gradle.api.provider.MapProperty;
import org.gradle.api.provider.Property;
import org.gradle.api.tasks.Nested;

/**
 * The {@code glassbox} extension.
 *
 * <pre>{@code
 * glassbox {
 *     suites = listOf("test", "integrationTest")
 *     targets { deny(".*\\.api\\..*") }
 *     members { deny("(?i).*(password|secret|token).*"); denyTypes("char\\[\\]") }
 *     access { testClass("{class}(Test|IT)"); denyTestPackage("com.acme.legacy") }
 *     severity("GB0301", "warn")
 * }
 * }</pre>
 */
public abstract class GlassBoxExtension {

  /** Creates the extension; Gradle instantiates it. */
  public GlassBoxExtension() {}

  /**
   * The test suites (source sets with a test task of the same name) that see the opened classes.
   * Default: {@code test}.
   *
   * @return the suite names
   */
  public abstract ListProperty<String> getSuites();

  /**
   * Whether a leak of opened classes into a produced artifact fails the build. Default: {@code
   * true}. Setting it to {@code false} logs a warning on every build.
   *
   * @return the flag
   */
  public abstract Property<Boolean> getFailOnLeak();

  /**
   * Whether GlassBox's test API and engine may reach the main code (GB0212): on its runtime
   * classpath or in a produced archive. Default: {@code false}, also settable with the Gradle
   * property {@code glassbox.allowGlassBoxInMain} or the environment variable {@code
   * GLASSBOX_ALLOW_GLASSBOX_IN_MAIN}. Setting it to {@code true} turns the findings into warnings
   * and logs a warning on every build.
   *
   * @return the flag
   */
  public abstract Property<Boolean> getAllowGlassBoxInMain();

  /**
   * Whether the GlassBox javac plugin checks declarations while compiling. Default: {@code true}.
   *
   * @return the flag
   */
  public abstract Property<Boolean> getJavacPlugin();

  /**
   * Whether declarations may accept conflicts with {@code accept}. Default: {@code true}.
   *
   * @return the flag
   */
  public abstract Property<Boolean> getAllowAccept();

  /**
   * Whether expired declarations ({@code until}) stop opening instead of only being reported.
   * Default: {@code false}.
   *
   * @return the flag
   */
  public abstract Property<Boolean> getCloseExpired();

  /**
   * Attributes every {@code @GlassBox} must carry besides the reason, which is always required:
   * {@code until}. {@code value} is accepted and changes nothing. Default: none.
   *
   * @return the attribute names
   */
  public abstract ListProperty<String> getRequiredAttributes();

  /**
   * Audit data every {@code @GlassBox} element must carry in its own {@code @GlassBoxAudit}: {@code
   * risk} (a level above {@code UNRATED}) and {@code ticket} (non-blank). Checked by the javac
   * plugin only, since the annotation is not in the class files. Default: none.
   *
   * @return the audit items
   */
  public abstract ListProperty<String> getRequiredAudit();

  /**
   * Package prefixes whose annotations cause a framework conflict. Defaults to Spring, Jakarta
   * Persistence, Jackson, Micronaut, Quarkus, CDI and others.
   *
   * @return the prefixes
   */
  public abstract ListProperty<String> getFrameworkPackages();

  /**
   * Severity overrides by rule id, for example {@code GB0301 -> WARN}.
   *
   * @return the overrides
   */
  public abstract MapProperty<String, String> getSeverities();

  /**
   * Types that must never be opened.
   *
   * @return the target rules
   */
  @Nested
  public abstract Targets getTargets();

  /**
   * Members that must never be opened.
   *
   * @return the member rules
   */
  @Nested
  public abstract Members getMembers();

  /**
   * Which test classes may use opened elements.
   *
   * @return the access rules
   */
  @Nested
  public abstract Access getAccess();

  /**
   * Configures the target rules.
   *
   * @param action the configuration
   */
  public void targets(Action<? super Targets> action) {
    action.execute(getTargets());
  }

  /**
   * Configures the member rules.
   *
   * @param action the configuration
   */
  public void members(Action<? super Members> action) {
    action.execute(getMembers());
  }

  /**
   * Configures the access rules.
   *
   * @param action the configuration
   */
  public void access(Action<? super Access> action) {
    action.execute(getAccess());
  }

  /**
   * Overrides the severity of a rule.
   *
   * @param rule the rule id, for example {@code GB0301}
   * @param severity {@code none}, {@code info}, {@code warn} or {@code error}
   */
  public void severity(String rule, String severity) {
    getSeverities().put(rule, severity);
  }

  /** Types that must never be opened: regular expressions on source names, full match. */
  public abstract static class Targets {
    /** Creates the rules; Gradle instantiates them. */
    public Targets() {}

    /**
     * The denied type patterns.
     *
     * @return the patterns
     */
    public abstract ListProperty<String> getDeny();

    /**
     * Adds denied type patterns.
     *
     * @param patterns regular expressions, for example {@code .*\.api\..*}
     */
    public void deny(String... patterns) {
      getDeny().addAll(Arrays.asList(patterns));
    }
  }

  /** Members that must never be opened. */
  public abstract static class Members {
    /** Creates the rules; Gradle instantiates them. */
    public Members() {}

    /**
     * The denied member-name patterns.
     *
     * @return the patterns
     */
    public abstract ListProperty<String> getDeny();

    /**
     * The denied field-type patterns.
     *
     * @return the patterns
     */
    public abstract ListProperty<String> getDenyTypes();

    /**
     * Adds denied member-name patterns.
     *
     * @param patterns regular expressions, for example {@code (?i).*token.*}
     */
    public void deny(String... patterns) {
      getDeny().addAll(Arrays.asList(patterns));
    }

    /**
     * Adds denied field-type patterns.
     *
     * @param patterns regular expressions on Java types, for example {@code char\[\]}
     */
    public void denyTypes(String... patterns) {
      getDenyTypes().addAll(Arrays.asList(patterns));
    }
  }

  /**
   * Which test classes may use opened elements. Empty lists do not restrict; deny wins over allow.
   * Placeholders: {@code {package}}, {@code {class}}, {@code {outer}}, {@code {fqcn}}, {@code
   * {member}}, {@code {module}}.
   */
  public abstract static class Access {
    /** Creates the rules; Gradle instantiates them. */
    public Access() {}

    /**
     * Allowed test packages.
     *
     * @return the patterns
     */
    public abstract ListProperty<String> getTestPackages();

    /**
     * Allowed simple names of test classes.
     *
     * @return the patterns
     */
    public abstract ListProperty<String> getTestClasses();

    /**
     * Denied test packages.
     *
     * @return the patterns
     */
    public abstract ListProperty<String> getDenyTestPackages();

    /**
     * Denied simple names of test classes.
     *
     * @return the patterns
     */
    public abstract ListProperty<String> getDenyTestClasses();

    /**
     * Adds allowed test packages; the same list as {@link #getTestPackages()}.
     *
     * @param patterns the patterns, for example {@code com.acme.{module}.*}
     */
    public void testPackage(String... patterns) {
      getTestPackages().addAll(Arrays.asList(patterns));
    }

    /**
     * Adds allowed simple names of test classes; the same list as {@link #getTestClasses()}.
     *
     * @param patterns the patterns, for example {@code {class}(Test|IT)}
     */
    public void testClass(String... patterns) {
      getTestClasses().addAll(Arrays.asList(patterns));
    }

    /**
     * Adds denied test packages; the same list as {@link #getDenyTestPackages()}.
     *
     * @param patterns the patterns
     */
    public void denyTestPackage(String... patterns) {
      getDenyTestPackages().addAll(Arrays.asList(patterns));
    }

    /**
     * Adds denied simple names of test classes; the same list as {@link #getDenyTestClasses()}.
     *
     * @param patterns the patterns
     */
    public void denyTestClass(String... patterns) {
      getDenyTestClasses().addAll(Arrays.asList(patterns));
    }
  }
}
