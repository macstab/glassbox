/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.gradle.internal;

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
import com.macstab.glassbox.rules.SourceFingerprint;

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
   * The source directories of the main classes, to name the file and line of findings; the roots
   * {@link #getFingerprintFile()}'s snapshot was taken over. An input, relative paths only, so a
   * comment-only edit (the compiled bytecode is unchanged) still reruns the transformation, while
   * the cache entry stays relocatable.
   *
   * @return the source directories
   */
  @InputFiles
  @IgnoreEmptyDirectories
  @PathSensitive(PathSensitivity.RELATIVE)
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
   * The project version, which decides whether a declaration's {@code until} has expired. An input
   * of this task, not of the compilation: a new version re-checks the declarations here.
   *
   * @return the version
   */
  @Input
  public abstract Property<String> getProjectVersion();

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
   * The marker with {@link #getLocation()} and the fingerprint of this build, read by {@code
   * OpenedCopies} so an IDE finds the opened classes of a custom build directory too, and tells a
   * stale copy from a fresh one.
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

  /**
   * The snapshot {@link GlassBoxFingerprintTask} took of the main sources and the policy, before
   * compilation read them: this task writes that fingerprint into the marker unchanged, rather than
   * recomputing it now, after compilation, over whatever a save in between left on disk.
   *
   * @return the snapshot file
   */
  @InputFile
  @PathSensitive(PathSensitivity.NONE)
  public abstract RegularFileProperty getFingerprintFile();

  /**
   * The project directory, to make the source files of the report relative. Not an input: only the
   * relative paths it produces are.
   *
   * @return the project directory
   */
  @Internal
  public abstract DirectoryProperty getProjectDirectory();

  /** Runs the transformation and fails on errors. */
  @TaskAction
  public void transform() {
    List<Path> inputs = FileSupport.paths(getClassesDirs());
    List<Path> classpath = FileSupport.paths(getAnalysisClasspath());
    List<Path> sourceRoots = FileSupport.paths(getSourceRoots());
    Path report = getReportFile().get().getAsFile().toPath();
    Options options =
        new Options(
            PolicyJson.read(
                    FileSupport.read(getPolicyFile().get().getAsFile().toPath()),
                    warning -> getLogger().warn("{}", warning))
                .withProjectVersion(getProjectVersion().get()),
            classpath,
            sourceRoots);
    Path output = getOutputDirectory().get().getAsFile().toPath();
    Report result = GlassBoxTransformer.transform(inputs, output, options);
    Path projectDir = getProjectDirectory().get().getAsFile().toPath();
    FileSupport.write(report, ReportPaths.relativize(result.toJson(), projectDir.toFile()));
    FileSupport.write(getAccessFile().get().getAsFile().toPath(), result.opened().toJson());
    String snapshot = FileSupport.read(getFingerprintFile().get().getAsFile().toPath());
    SourceFingerprint.Fingerprint fingerprint = SourceFingerprint.read(snapshot).fingerprint();
    FileSupport.write(
        getLocationFile().get().getAsFile().toPath(),
        SourceFingerprint.write(getLocation().get(), fingerprint));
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
