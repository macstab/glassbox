/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.gradle.internal;

import org.gradle.api.DefaultTask;
import org.gradle.api.GradleException;
import org.gradle.api.file.RegularFileProperty;
import org.gradle.api.provider.ListProperty;
import org.gradle.api.provider.MapProperty;
import org.gradle.api.provider.Property;
import org.gradle.api.tasks.Input;
import org.gradle.api.tasks.OutputFile;
import org.gradle.api.tasks.TaskAction;
import org.gradle.work.DisableCachingByDefault;

import com.macstab.glassbox.rules.Policy;
import com.macstab.glassbox.rules.PolicyFiles;
import com.macstab.glassbox.rules.PolicyJson;
import com.macstab.glassbox.rules.PolicySettings;

/**
 * Writes the project policy as JSON. The file is an input of the transformation and of every
 * compile task that runs the GlassBox javac plugin.
 */
@DisableCachingByDefault(because = "Writes a tiny file faster than a cache entry is restored")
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
   * Whether GlassBox's test API and engine may reach the main code; the policy then lists GB0212 as
   * a warning, so the IDEs, which read only the policy, agree with the build.
   *
   * @return the flag
   */
  @Input
  public abstract Property<Boolean> getAllowGlassBoxInMain();

  /**
   * Attributes every declaration must carry non-blank.
   *
   * @return the attribute names
   */
  @Input
  public abstract ListProperty<String> getRequiredAttributes();

  /**
   * Audit data every opened element must carry.
   *
   * @return the audit items
   */
  @Input
  public abstract ListProperty<String> getRequiredAudit();

  /**
   * The module name for the {@code {module}} placeholder.
   *
   * @return the name
   */
  @Input
  public abstract Property<String> getModuleName();

  /**
   * The project version for expiry checks; written to {@link #getVersionFile()}, not to the policy,
   * so that a version change leaves the policy file, an input of every compilation, as it is.
   *
   * @return the version
   */
  @Input
  public abstract Property<String> getProjectVersion();

  /**
   * The test source directories of the configured suites, relative to the project directory: the
   * single source of truth for which code is test code (see {@code TestSources}).
   *
   * @return the directories
   */
  @Input
  public abstract ListProperty<String> getTestSourceRoots();

  /**
   * The policy file to write.
   *
   * @return the file
   */
  @OutputFile
  public abstract RegularFileProperty getPolicyFile();

  /**
   * The file the project version is written to, beside the policy (see {@link
   * PolicyFiles#VERSION_FILE}).
   *
   * @return the file
   */
  @OutputFile
  public abstract RegularFileProperty getVersionFile();

  /** Validates the configuration and writes the policy and the project version. */
  @TaskAction
  public void write() {
    Policy policy;
    try {
      policy =
          new PolicySettings(
                  getDenyTargets().get(),
                  getDenyMemberNames().get(),
                  getDenyMemberTypes().get(),
                  getTestPackages().get(),
                  getTestClasses().get(),
                  getDenyTestPackages().get(),
                  getDenyTestClasses().get(),
                  getFrameworkPackages().get(),
                  getSeverities().get(),
                  getAllowAccept().get(),
                  getCloseExpired().get(),
                  getRequiredAttributes().get(),
                  getRequiredAudit().get(),
                  getModuleName().get(),
                  getProjectVersion().get())
              .toPolicy();
    } catch (IllegalArgumentException e) {
      throw new GradleException(e.getMessage(), e);
    }
    if (getAllowGlassBoxInMain().get()) {
      policy = policy.withTestApiInMainAllowed();
    }
    policy = policy.withTestSourceRoots(getTestSourceRoots().get());
    FileSupport.write(getPolicyFile().get().getAsFile().toPath(), PolicyJson.write(policy));
    FileSupport.write(getVersionFile().get().getAsFile().toPath(), policy.projectVersion() + "\n");
  }
}
