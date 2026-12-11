/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.gradle;

import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Collectors;

import org.gradle.api.DefaultTask;
import org.gradle.api.GradleException;
import org.gradle.api.file.ConfigurableFileCollection;
import org.gradle.api.file.DirectoryProperty;
import org.gradle.api.file.RegularFileProperty;
import org.gradle.api.provider.Property;
import org.gradle.api.tasks.CacheableTask;
import org.gradle.api.tasks.Classpath;
import org.gradle.api.tasks.IgnoreEmptyDirectories;
import org.gradle.api.tasks.Input;
import org.gradle.api.tasks.InputFile;
import org.gradle.api.tasks.InputFiles;
import org.gradle.api.tasks.Internal;
import org.gradle.api.tasks.OutputDirectory;
import org.gradle.api.tasks.OutputFile;
import org.gradle.api.tasks.PathSensitive;
import org.gradle.api.tasks.PathSensitivity;
import org.gradle.api.tasks.TaskAction;

import com.macstab.glassbox.core.GlassBoxTransformer;
import com.macstab.glassbox.core.Options;
import com.macstab.glassbox.core.Report;
import com.macstab.glassbox.core.Widening;
import com.macstab.glassbox.rules.Diagnostic;
import com.macstab.glassbox.rules.PolicyJson;
import com.macstab.glassbox.rules.Severity;

/**
 * Copies the compiled main classes into a separate directory and opens every {@code @GlassBox}
 * element there. The directory is never an output of the main source set.
 *
 * <p>The transformation is global (an opened nested class changes the {@code InnerClasses} entries
 * of other classes), so every run processes all classes; it is fast and the task is cacheable.
 */
@CacheableTask
public abstract class GlassBoxClassesTask extends DefaultTask {

  /** Creates the task; Gradle instantiates it. */
  public GlassBoxClassesTask() {}

  /**
   * The compiled main classes.
   *
   * @return the class directories
   */
  @InputFiles
  @IgnoreEmptyDirectories
  @PathSensitive(PathSensitivity.RELATIVE)
  public abstract ConfigurableFileCollection getClassesDirs();

  /**
   * The main compile classpath, used to resolve supertypes outside the project.
   *
   * @return the classpath
   */
  @Classpath
  public abstract ConfigurableFileCollection getAnalysisClasspath();

  /**
   * The source directories of the main classes, to name the file and line of findings. Not an
   * input, so the cache entry stays relocatable: only the location of findings depends on them.
   *
   * @return the source directories
   */
  @Internal
  public abstract ConfigurableFileCollection getSourceRoots();

  /**
   * The policy written by {@link GlassBoxPolicyTask}.
   *
   * @return the policy file
   */
  @InputFile
  @PathSensitive(PathSensitivity.NONE)
  public abstract RegularFileProperty getPolicyFile();

  /**
   * The directory with the opened classes.
   *
   * @return the output directory
   */
  @OutputDirectory
  public abstract DirectoryProperty getOutputDirectory();

  /**
   * The JSON report.
   *
   * @return the report file
   */
  @OutputFile
  public abstract RegularFileProperty getReportFile();

  /**
   * The opened elements, read by the javac plugin while the tests compile.
   *
   * @return the access file
   */
  @OutputFile
  public abstract RegularFileProperty getAccessFile();

  /**
   * The marker with {@link #getLocation()}, read by {@code OpenedCopies} so an IDE finds the opened
   * classes of a custom build directory too.
   *
   * @return the location file
   */
  @OutputFile
  public abstract RegularFileProperty getLocationFile();

  /**
   * {@link #getOutputDirectory()}, relative to the project directory where that is possible: the
   * marker's content does not depend on where the project is checked out, so the cache entry stays
   * relocatable.
   *
   * @return the location to write
   */
  @Input
  public abstract Property<String> getLocation();

  /** Runs the transformation and fails on errors. */
  @TaskAction
  public void transform() {
    List<Path> inputs = getClassesDirs().getFiles().stream().map(File::toPath).toList();
    List<Path> classpath = getAnalysisClasspath().getFiles().stream().map(File::toPath).toList();
    List<Path> sourceRoots = getSourceRoots().getFiles().stream().map(File::toPath).toList();
    Path report = getReportFile().get().getAsFile().toPath();
    try {
      Options options =
          new Options(
              PolicyJson.read(Files.readString(getPolicyFile().get().getAsFile().toPath())),
              classpath,
              sourceRoots);
      Path output = getOutputDirectory().get().getAsFile().toPath();
      Report result = GlassBoxTransformer.transform(inputs, output, options);
      Files.createDirectories(report.getParent());
      Files.writeString(report, result.toJson(), StandardCharsets.UTF_8);
      Path access = getAccessFile().get().getAsFile().toPath();
      Files.createDirectories(access.getParent());
      Files.writeString(access, result.opened().toJson(), StandardCharsets.UTF_8);
      Path location = getLocationFile().get().getAsFile().toPath();
      Files.createDirectories(location.getParent());
      Files.writeString(location, getLocation().get(), StandardCharsets.UTF_8);
      log(result, report);
      if (result.hasErrors()) {
        throw new GradleException(
            "GlassBox found "
                + result.diagnostics(Severity.ERROR).size()
                + " error(s):\n  "
                + result.diagnostics(Severity.ERROR).stream()
                    .map(Diagnostic::format)
                    .collect(Collectors.joining("\n  "))
                + "\nReport: "
                + report.toUri());
      }
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  private void log(Report result, Path report) {
    for (Diagnostic warning : result.diagnostics(Severity.WARN)) {
      getLogger().warn("GlassBox: {}", warning.format());
    }
    for (Diagnostic info : result.diagnostics(Severity.INFO)) {
      getLogger().info("GlassBox: {}", info.format());
    }
    for (Widening widening : result.widenings()) {
      getLogger()
          .info(
              "GlassBox: opened {} ({} -> {})",
              widening.element(),
              widening.from().keyword(),
              widening.to().keyword());
    }
    getLogger()
        .info(
            "GlassBox: {} element(s) opened in {} of {} classes in {} ms, report {}",
            result.widenings().size(),
            result.stats().rewritten(),
            result.stats().classes(),
            result.durationNanos() / 1_000_000,
            report);
  }
}
