/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.maven;

import java.io.File;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.apache.maven.plugin.AbstractMojo;
import org.apache.maven.plugin.MojoExecutionException;
import org.apache.maven.plugin.MojoFailureException;
import org.apache.maven.plugins.annotations.Parameter;
import org.apache.maven.project.MavenProject;

import com.macstab.glassbox.rules.Policy;
import com.macstab.glassbox.rules.PolicyFiles;
import com.macstab.glassbox.rules.PolicySettings;
import com.macstab.glassbox.rules.SourceFingerprint;

/**
 * Configuration shared by all GlassBox goals. Configure it once at plugin level:
 *
 * <pre>{@code
 * <configuration>
 *   <denyTargets><denyTarget>.*\.api\..*</denyTarget></denyTargets>
 *   <testClasses><testClass>{class}(Test|IT)</testClass></testClasses>
 *   <severities><GB0301>warn</GB0301></severities>
 * </configuration>
 * }</pre>
 */
public abstract class AbstractGlassBoxMojo extends AbstractMojo {

  /** The current project. */
  @Parameter(defaultValue = "${project}", readonly = true, required = true)
  protected MavenProject project;

  /** Directory with the opened classes. Never part of any artifact. */
  @Parameter(
      property = "glassbox.openedClasses",
      defaultValue = "${project.build.directory}/glassbox-classes")
  protected File openedClasses;

  /** Directory for the policy and the reports. */
  @Parameter(defaultValue = "${project.build.directory}/glassbox", readonly = true)
  protected File workDirectory;

  /** Skips all GlassBox goals. */
  @Parameter(property = "glassbox.skip", defaultValue = "false")
  protected boolean skip;

  /**
   * Whether the build extension adds the GlassBox javac plugin to the compiler. Read by the build
   * extension before any mojo runs, from {@code -Dglassbox.javacPlugin}, the project property or
   * the plugin-level configuration; declared here so Maven knows the parameter.
   */
  @Parameter(property = "glassbox.javacPlugin", defaultValue = "true")
  protected boolean javacPlugin;

  /**
   * Whether GlassBox's test API and engine may reach the main code (GB0212); their findings are
   * then warnings, and every build logs a warning. Unset, the environment variable {@code
   * GLASSBOX_ALLOW_GLASSBOX_IN_MAIN} decides, else {@code false}; a value set here beats it.
   */
  @Parameter(property = "glassbox.allowGlassBoxInMain")
  protected Boolean allowGlassBoxInMain;

  /** Types that must never be opened: regular expressions on source names, full match. */
  @Parameter protected List<String> denyTargets = List.of();

  /** Member names that must never be opened. */
  @Parameter protected List<String> denyMemberNames = List.of();

  /** Field types that must never be opened, for example {@code char\[\]}. */
  @Parameter protected List<String> denyMemberTypes = List.of();

  /** Allowed test packages. Empty does not restrict. */
  @Parameter protected List<String> testPackages = List.of();

  /** Allowed simple names of test classes. Empty does not restrict. */
  @Parameter protected List<String> testClasses = List.of();

  /** Denied test packages. Deny wins over allow. */
  @Parameter protected List<String> denyTestPackages = List.of();

  /** Denied simple names of test classes. Deny wins over allow. */
  @Parameter protected List<String> denyTestClasses = List.of();

  /** Package prefixes whose annotations cause a framework conflict; empty means the defaults. */
  @Parameter protected List<String> frameworkPackages = List.of();

  /** Severity overrides by rule id: {@code none}, {@code info}, {@code warn} or {@code error}. */
  @Parameter protected Map<String, String> severities = Map.of();

  /** Whether declarations may accept conflicts. */
  @Parameter(defaultValue = "true")
  protected boolean allowAccept = true;

  /** Whether expired declarations stop opening instead of only being reported. */
  @Parameter(defaultValue = "false")
  protected boolean closeExpired;

  /**
   * Attributes every {@code @GlassBox} must carry besides the reason, which is always required:
   * {@code until}. {@code value} is accepted and changes nothing. Empty requires none.
   */
  @Parameter protected List<String> requiredAttributes = List.of();

  /**
   * Audit data every {@code @GlassBox} element must carry in its own {@code @GlassBoxAudit}: {@code
   * risk} (a level above {@code UNRATED}) and {@code ticket} (non-blank). Checked by the javac
   * plugin only. Empty requires none.
   */
  @Parameter protected List<String> requiredAudit = List.of();

  /** Creates the mojo; Maven instantiates it. */
  protected AbstractGlassBoxMojo() {}

  /**
   * Builds the policy from the configuration.
   *
   * @return the policy
   * @throws MojoExecutionException if the configuration is invalid
   */
  protected Policy policy() throws MojoExecutionException {
    try {
      Policy policy =
          new PolicySettings(
                  nonNull(denyTargets),
                  nonNull(denyMemberNames),
                  nonNull(denyMemberTypes),
                  nonNull(testPackages),
                  nonNull(testClasses),
                  nonNull(denyTestPackages),
                  nonNull(denyTestClasses),
                  frameworkPackages == null || frameworkPackages.isEmpty()
                      ? Policy.DEFAULT_FRAMEWORK_PACKAGES
                      : frameworkPackages,
                  severities == null ? Map.of() : severities,
                  allowAccept,
                  closeExpired,
                  nonNull(requiredAttributes),
                  nonNull(requiredAudit),
                  project.getArtifactId(),
                  project.getVersion())
              .toPolicy();
      if (allowedInMain()) {
        // The IDEs read only the policy, so GB0212 has to be a warning in it, as in the build.
        policy = policy.withTestApiInMainAllowed();
      }
      // Relative to the project, like the Gradle plugin writes them: readers resolve them against
      // the project directory of the policy file.
      Path basedir = project.getBasedir().toPath();
      return policy.withTestSourceRoots(
          project.getTestCompileSourceRoots().stream()
              .map(root -> location(basedir, Path.of(root)))
              .toList());
    } catch (IllegalArgumentException e) {
      throw new MojoExecutionException(e.getMessage(), e);
    }
  }

  /**
   * Fails a goal that runs with {@code skip = false} although the build extension resolved {@code
   * skip = true} for every execution and left the project alone: the goal would work without the
   * opened classes, the javac plugin and the binding checks the extension adds.
   *
   * @param goal the goal, for the message
   * @throws MojoFailureException if the extension left the project alone
   */
  protected void requireNotSkippedByTheExtension(String goal) throws MojoFailureException {
    if (Boolean.TRUE.equals(project.getContextValue(ContextKeys.SKIPPED))) {
      throw new MojoFailureException(
          "GlassBox: glassbox:"
              + goal
              + " runs with skip = false, but the build extension resolved skip = true for every"
              + " glassbox-maven-plugin execution of "
              + project.getArtifactId()
              + " (the execution's <skip>, then the plugin's, then -Dglassbox.skip, the system and"
              + " the project properties) and left the project alone. Make the skip settings"
              + " agree: give <skip> a value Maven resolves from the POM and the properties, or"
              + " leave it unset and use -Dglassbox.skip.");
    }
  }

  /** Whether GlassBox may be used in the main code: the parameter, else the environment. */
  protected boolean allowedInMain() {
    return Settings.allowGlassBoxInMain(
        allowGlassBoxInMain, System.getenv(Settings.ALLOW_IN_MAIN_ENVIRONMENT));
  }

  /**
   * Returns the policy file used by the javac plugin.
   *
   * @return the file
   */
  protected File policyFile() {
    return new File(workDirectory, "policy.json");
  }

  /**
   * Returns the bytes the marker of the opened classes digests: the policy file and the project
   * version file beside it, as {@code OpenedCopies} reads them to decide staleness.
   *
   * @return the bytes, see {@link SourceFingerprint#policyBytes(Path, Path)}
   */
  protected byte[] openedPolicyBytes() {
    Path policy = policyFile().toPath();
    return SourceFingerprint.policyBytes(policy, policy.resolveSibling(PolicyFiles.VERSION_FILE));
  }

  /**
   * Returns the directory with the opened elements read by the javac plugin.
   *
   * @return the directory
   */
  protected File accessDirectory() {
    return new File(workDirectory, "access");
  }

  /**
   * A path as {@code OpenedCopies} reads the location marker and the fingerprint's roots: relative
   * to the project directory where that is possible, else absolute ({@code glassbox.openedClasses}
   * set outside it, a source root outside the project, or one on another Windows drive), always
   * with {@code /}.
   */
  static String location(Path basedir, Path path) {
    try {
      return basedir.relativize(path).toString().replace('\\', '/');
    } catch (IllegalArgumentException e) {
      return path.toAbsolutePath().toString().replace('\\', '/');
    }
  }

  private static List<String> nonNull(List<String> values) {
    return values == null ? List.of() : values;
  }
}
