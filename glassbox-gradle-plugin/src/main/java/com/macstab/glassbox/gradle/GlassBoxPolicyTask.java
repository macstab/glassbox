/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.gradle;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

import org.gradle.api.DefaultTask;
import org.gradle.api.GradleException;
import org.gradle.api.file.RegularFileProperty;
import org.gradle.api.provider.ListProperty;
import org.gradle.api.provider.MapProperty;
import org.gradle.api.provider.Property;
import org.gradle.api.tasks.CacheableTask;
import org.gradle.api.tasks.Input;
import org.gradle.api.tasks.OutputFile;
import org.gradle.api.tasks.TaskAction;

import com.macstab.glassbox.rules.AccessRules;
import com.macstab.glassbox.rules.NamePattern;
import com.macstab.glassbox.rules.PatternList;
import com.macstab.glassbox.rules.Policy;
import com.macstab.glassbox.rules.PolicyJson;
import com.macstab.glassbox.rules.RuleId;
import com.macstab.glassbox.rules.Severity;

/**
 * Writes the project policy as JSON. The file is an input of the transformation and of every
 * compile task that runs the GlassBox javac plugin.
 */
@CacheableTask
public abstract class GlassBoxPolicyTask extends DefaultTask {

  /** Creates the task; Gradle instantiates it. */
  public GlassBoxPolicyTask() {}

  /**
   * Denied type patterns.
   *
   * @return the patterns
   */
  @Input
  public abstract ListProperty<String> getDenyTargets();

  /**
   * Denied member-name patterns.
   *
   * @return the patterns
   */
  @Input
  public abstract ListProperty<String> getDenyMemberNames();

  /**
   * Denied field-type patterns.
   *
   * @return the patterns
   */
  @Input
  public abstract ListProperty<String> getDenyMemberTypes();

  /**
   * Allowed test packages.
   *
   * @return the patterns
   */
  @Input
  public abstract ListProperty<String> getTestPackages();

  /**
   * Allowed test class names.
   *
   * @return the patterns
   */
  @Input
  public abstract ListProperty<String> getTestClasses();

  /**
   * Denied test packages.
   *
   * @return the patterns
   */
  @Input
  public abstract ListProperty<String> getDenyTestPackages();

  /**
   * Denied test class names.
   *
   * @return the patterns
   */
  @Input
  public abstract ListProperty<String> getDenyTestClasses();

  /**
   * Framework package prefixes.
   *
   * @return the prefixes
   */
  @Input
  public abstract ListProperty<String> getFrameworkPackages();

  /**
   * Severity overrides by rule id.
   *
   * @return the overrides
   */
  @Input
  public abstract MapProperty<String, String> getSeverities();

  /**
   * Whether conflicts may be accepted.
   *
   * @return the flag
   */
  @Input
  public abstract Property<Boolean> getAllowAccept();

  /**
   * Whether expired declarations stop opening.
   *
   * @return the flag
   */
  @Input
  public abstract Property<Boolean> getCloseExpired();

  /**
   * The module name for the {@code {module}} placeholder.
   *
   * @return the name
   */
  @Input
  public abstract Property<String> getModuleName();

  /**
   * The project version for expiry checks.
   *
   * @return the version
   */
  @Input
  public abstract Property<String> getProjectVersion();

  /**
   * The policy file to write.
   *
   * @return the file
   */
  @OutputFile
  public abstract RegularFileProperty getPolicyFile();

  /** Validates the configuration and writes the policy. */
  @TaskAction
  public void write() {
    List<String> problems = new ArrayList<>();
    Policy.Builder builder =
        Policy.builder()
            .denyTargets(patterns("targets.deny", getDenyTargets().get(), problems))
            .denyMemberNames(patterns("members.deny", getDenyMemberNames().get(), problems))
            .denyMemberTypes(patterns("members.denyTypes", getDenyMemberTypes().get(), problems))
            .access(
                new AccessRules(
                    patterns("access.testPackages", getTestPackages().get(), problems),
                    patterns("access.testClasses", getTestClasses().get(), problems),
                    patterns("access.denyTestPackages", getDenyTestPackages().get(), problems),
                    patterns("access.denyTestClasses", getDenyTestClasses().get(), problems)))
            .frameworkPackages(getFrameworkPackages().get())
            .allowAccept(getAllowAccept().get())
            .closeExpired(getCloseExpired().get())
            .moduleName(getModuleName().get())
            .projectVersion(getProjectVersion().get());
    for (Map.Entry<String, String> entry : getSeverities().get().entrySet()) {
      Optional<RuleId> rule = parse(RuleId.class, entry.getKey());
      Optional<Severity> severity = parse(Severity.class, entry.getValue());
      if (rule.isEmpty()) {
        problems.add("unknown rule id \"" + entry.getKey() + "\" in glassbox.severities");
      } else if (severity.isEmpty()) {
        problems.add(
            "unknown severity \""
                + entry.getValue()
                + "\" for "
                + entry.getKey()
                + "; use none, info, warn or error");
      } else {
        builder.severity(rule.get(), severity.get());
      }
    }
    if (!problems.isEmpty()) {
      throw new GradleException(
          "Invalid glassbox configuration:\n  - " + String.join("\n  - ", problems));
    }
    Path file = getPolicyFile().get().getAsFile().toPath();
    try {
      Files.createDirectories(file.getParent());
      Files.writeString(file, PolicyJson.write(builder.build()), StandardCharsets.UTF_8);
    } catch (IOException e) {
      throw new UncheckedIOException("Cannot write " + file, e);
    }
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
