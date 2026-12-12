/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.maven;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;
import java.util.zip.ZipFile;

import org.apache.maven.artifact.Artifact;
import org.apache.maven.plugin.MojoExecutionException;
import org.apache.maven.plugin.MojoFailureException;
import org.apache.maven.plugins.annotations.LifecyclePhase;
import org.apache.maven.plugins.annotations.Mojo;
import org.apache.maven.plugins.annotations.Parameter;
import org.apache.maven.plugins.annotations.ResolutionScope;

import com.macstab.glassbox.core.LeakVerifier;
import com.macstab.glassbox.core.TestApiVerifier;
import com.macstab.glassbox.rules.Diagnostic;
import com.macstab.glassbox.rules.RuleId;
import com.macstab.glassbox.rules.Severity;

/**
 * Proves that no opened class reached the main artifact or any attached artifact, such as the
 * {@code test-jar}. Fails the build unless {@code failOnLeak} is set to {@code false}, which logs a
 * warning on every build.
 */
@Mojo(
    name = "verify",
    defaultPhase = LifecyclePhase.VERIFY,
    requiresDependencyResolution = ResolutionScope.RUNTIME,
    threadSafe = true)
public class VerifyMojo extends AbstractGlassBoxMojo {

  private static final String TEST_API_HEADER =
      "GlassBox: GlassBox's test API or engine is in the main code:";

  /**
   * Whether a leak fails the build; GB0212 is not a leak, only {@code allowGlassBoxInMain} governs
   * it.
   */
  @Parameter(property = "glassbox.failOnLeak", defaultValue = "true")
  private boolean failOnLeak;

  /** Further archives to check, for example assemblies that are not attached to the project. */
  @Parameter private List<File> additionalArtifacts = List.of();

  /**
   * Whether GlassBox's test API and engine may reach the main code (GB0212); their findings are
   * then warnings, and every build logs a warning. Also set by the environment variable {@code
   * GLASSBOX_ALLOW_GLASSBOX_IN_MAIN}.
   */
  @Parameter(property = "glassbox.allowGlassBoxInMain", defaultValue = "false")
  private boolean allowGlassBoxInMain;

  /** Creates the mojo; Maven instantiates it. */
  public VerifyMojo() {}

  @Override
  public void execute() throws MojoExecutionException, MojoFailureException {
    if (skip) {
      getLog().info("GlassBox: skipped (glassbox.skip)");
      return;
    }
    project.setContextValue(GlassBoxExtension.VERIFIED, Boolean.TRUE);
    if (!failOnLeak) {
      getLog()
          .warn(
              "GlassBox: ["
                  + RuleId.GB0602
                  + "] leak verification is disabled (glassbox.failOnLeak = false)");
    }
    List<Path> artifacts = new ArrayList<>();
    Path main = file(project.getArtifact());
    if (main != null) {
      artifacts.add(main);
    }
    for (Artifact attached : project.getAttachedArtifacts()) {
      Path file = file(attached);
      if (file != null) {
        artifacts.add(file);
      }
    }
    if (additionalArtifacts != null) {
      additionalArtifacts.stream()
          .map(File::toPath)
          .filter(Files::isRegularFile)
          .forEach(artifacts::add);
    }
    Path libraries = workDirectory.toPath().resolve("libraries");
    // The location transform recorded wins: openedClasses may be set on its execution only.
    Path opened =
        project.getContextValue(GlassBoxExtension.OPENED_CLASSES) instanceof String recorded
            ? Path.of(recorded)
            : openedClasses.toPath();
    List<Diagnostic> leaks =
        LeakVerifier.verify(
            List.of(
                Path.of(project.getBuild().getOutputDirectory()), libraries.resolve("original")),
            List.of(opened, libraries.resolve("opened")),
            artifacts,
            main,
            policy());
    List<Path> mainRuntime = new ArrayList<>();
    for (Artifact dependency : project.getArtifacts()) {
      String scope = dependency.getScope();
      if (dependency.getFile() != null
          && ("compile".equals(scope) || "runtime".equals(scope) || "system".equals(scope))) {
        mainRuntime.add(dependency.getFile().toPath());
      }
    }
    List<Diagnostic> testApi = TestApiVerifier.verify(mainRuntime, artifacts, policy());
    if (allowGlassBoxInMain || Settings.allowedByEnvironment()) {
      getLog()
          .warn(
              "GlassBox: ["
                  + RuleId.GB0212
                  + "] the check that GlassBox's test API and engine stay out of the main code is"
                  + " disabled (glassbox.allowGlassBoxInMain = true)");
      testApi = TestApiVerifier.asWarnings(testApi);
    }
    // Files that are no zip archive (the Maven 4 consumer POM, signatures) were looked at, not
    // verified.
    long archives = artifacts.stream().filter(VerifyMojo::isVerifiedArchive).count();
    getLog().info("GlassBox: verified " + archives + " archive(s)");
    // GB0603 (an artifact not checked) is not a leak: it gets its own header, so a result that
    // holds only GB0603 never reads as "opened classes leaked" when none did.
    List<Diagnostic> findings = leaks.stream().filter(d -> d.rule() != RuleId.GB0603).toList();
    List<Diagnostic> notChecked = leaks.stream().filter(d -> d.rule() == RuleId.GB0603).toList();
    List<String> messages = new ArrayList<>();
    messages.addAll(LeakVerifier.describeFindings(findings));
    if (!notChecked.isEmpty()) {
      messages.add(
          "GlassBox: artifacts not checked:\n  "
              + notChecked.stream().map(Diagnostic::format).collect(Collectors.joining("\n  ")));
    }
    // GB0212 is no leak either: failOnLeak does not govern it, only allowGlassBoxInMain does (which
    // has turned the findings into warnings above).
    if (!testApi.isEmpty()) {
      messages.add(
          TEST_API_HEADER
              + testApi.stream().map(d -> "\n  " + d.format()).collect(Collectors.joining()));
    }
    // A coverage translation failure of this project is not a leak, so failOnLeak does not excuse
    // it.
    Object coverage = project.getContextValue(GlassBoxExtension.COVERAGE_FAILURE);
    if (coverage != null) {
      messages.add(coverage.toString());
    }
    if (!messages.isEmpty()) {
      // Both messages are built before either is logged or thrown, so a leak that fails the
      // build never hides a not-checked artifact reported in the same run, or the other way
      // around.
      String message = String.join("\n", messages);
      if (coverage != null
          || testApi.stream().anyMatch(d -> d.severity() == Severity.ERROR)
          || (failOnLeak && leaks.stream().anyMatch(d -> d.severity() == Severity.ERROR))) {
        throw new MojoFailureException(message);
      }
      getLog().warn(message);
    }
  }

  /**
   * Whether {@link LeakVerifier} read this file as an archive: one that starts with a zip
   * signature, or a fully executable jar, war or ear with a launch script before the zip data,
   * which only opens as a zip.
   */
  static boolean isVerifiedArchive(Path file) {
    if (LeakVerifier.isArchive(file)) {
      return true;
    }
    try (ZipFile ignored = new ZipFile(file.toFile())) {
      return true;
    } catch (IOException e) {
      return false;
    }
  }

  private static Path file(Artifact artifact) {
    if (artifact == null) {
      return null;
    }
    File file = artifact.getFile();
    return file != null && file.isFile() ? file.toPath() : null;
  }
}
