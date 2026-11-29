/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.maven;

import com.macstab.glassbox.core.GlassBoxTransformer;
import com.macstab.glassbox.core.Options;
import com.macstab.glassbox.core.Report;
import com.macstab.glassbox.core.Widening;
import com.macstab.glassbox.rules.Diagnostic;
import com.macstab.glassbox.rules.Severity;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;
import org.apache.maven.artifact.DependencyResolutionRequiredException;
import org.apache.maven.plugin.MojoExecutionException;
import org.apache.maven.plugin.MojoFailureException;
import org.apache.maven.plugins.annotations.LifecyclePhase;
import org.apache.maven.plugins.annotations.Mojo;
import org.apache.maven.plugins.annotations.ResolutionScope;

/**
 * Copies {@code target/classes} to {@code target/glassbox-classes} and opens every {@code @GlassBox}
 * element in the copy. The build extension then shows the copy to test compilation and test
 * execution only.
 */
@Mojo(
    name = "transform",
    defaultPhase = LifecyclePhase.PROCESS_CLASSES,
    requiresDependencyResolution = ResolutionScope.COMPILE,
    threadSafe = true)
public class TransformMojo extends AbstractGlassBoxMojo {

  /** Creates the mojo; Maven instantiates it. */
  public TransformMojo() {}

  @Override
  public void execute() throws MojoExecutionException, MojoFailureException {
    if (skip) {
      getLog().info("GlassBox is skipped");
      return;
    }
    if (!Boolean.TRUE.equals(project.getContextValue(GlassBoxExtension.ACTIVE))) {
      throw new MojoFailureException(
          "GlassBox needs its build extension to show the opened classes to the tests. Add"
              + " <extensions>true</extensions> to the glassbox-maven-plugin declaration.");
    }
    Path input = Path.of(project.getBuild().getOutputDirectory());
    Path output = openedClasses.toPath();
    Path report = workDirectory.toPath().resolve("report.json");
    try {
      Report result =
          GlassBoxTransformer.transform(input, output, new Options(policy(), classpath(input)));
      Files.createDirectories(report.getParent());
      Files.writeString(report, result.toJson(), StandardCharsets.UTF_8);
      Path access = accessDirectory().toPath().resolve("opened-main.json");
      Files.createDirectories(access.getParent());
      Files.writeString(access, result.opened().toJson(), StandardCharsets.UTF_8);
      log(result, report);
      if (result.hasErrors()) {
        throw new MojoFailureException(
            "GlassBox found "
                + result.diagnostics(Severity.ERROR).size()
                + " error(s):\n  "
                + result.diagnostics(Severity.ERROR).stream()
                    .map(Diagnostic::format)
                    .collect(Collectors.joining("\n  "))
                + "\nReport: "
                + report);
      }
      project.setContextValue(GlassBoxExtension.OPENED_CLASSES, output.toString());
    } catch (IOException e) {
      throw new MojoExecutionException("Cannot write the GlassBox report " + report, e);
    }
  }

  private List<Path> classpath(Path outputDirectory) throws MojoExecutionException {
    try {
      List<Path> classpath = new ArrayList<>();
      for (String element : project.getCompileClasspathElements()) {
        Path path = Path.of(element);
        if (!path.equals(outputDirectory)) {
          classpath.add(path);
        }
      }
      return classpath;
    } catch (DependencyResolutionRequiredException e) {
      throw new MojoExecutionException("The compile classpath is not resolved", e);
    }
  }

  private void log(Report result, Path report) {
    for (Diagnostic warning : result.diagnostics(Severity.WARN)) {
      getLog().warn("GlassBox: " + warning.format());
    }
    for (Diagnostic info : result.diagnostics(Severity.INFO)) {
      getLog().info("GlassBox: " + info.format());
    }
    for (Widening widening : result.widenings()) {
      getLog()
          .debug(
              "GlassBox: opened "
                  + widening.element()
                  + " ("
                  + widening.from().keyword()
                  + " -> "
                  + widening.to().keyword()
                  + ")");
    }
    getLog()
        .info(
            "GlassBox: "
                + result.widenings().size()
                + " element(s) opened in "
                + result.stats().rewritten()
                + " of "
                + result.stats().classes()
                + " classes in "
                + result.durationNanos() / 1_000_000
                + " ms, report "
                + report);
  }
}
